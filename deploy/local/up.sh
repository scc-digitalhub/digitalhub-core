#!/usr/bin/env bash
# Create a local Kind cluster + SeaweedFS + a container registry + the DigitalHub
# proxy for running digitalhub-core on the host.
# Idempotent: safe to re-run.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLUSTER_NAME="${CLUSTER_NAME:-dhcore}"
CORE_HOST="${CORE_HOST:-host.docker.internal}"
# local registry: one container shared by the clusters on the kind network,
# published on the host at localhost:${REGISTRY_PORT}, reached by pods and
# nodes at ${REGISTRY_NAME}:5000 (core IMAGE_REGISTRY)
REGISTRY_NAME="${REGISTRY_NAME:-kind-registry}"
REGISTRY_PORT="${REGISTRY_PORT:-5001}"
REGISTRY_IMAGE="${REGISTRY_IMAGE:-docker.io/library/registry:2}"
KIND_NETWORK="${KIND_EXPERIMENTAL_DOCKER_NETWORK:-kind}"
# DigitalHub proxy chart (github.com/scc-digitalhub/envoy-proxy): the published OCI
# chart at PROXY_CHART_VERSION, or a local chart directory as PROXY_CHART
PROXY_CHART="${PROXY_CHART:-oci://ghcr.io/scc-digitalhub/charts/digitalhub-proxy}"
PROXY_CHART_VERSION="${PROXY_CHART_VERSION:-1.0.0}"
PROXY_NODE_PORT=30890
KUBECONFIG_FILE="${DIR}/.kubeconfig"

# load namespace / bucket from core.env
set -a; source "${DIR}/core.env"; set +a
export KUBECONFIG="${KUBECONFIG_FILE}"
KCTX="kind-${CLUSTER_NAME}"
k() { kubectl --context "${KCTX}" "$@"; }

for bin in kind kubectl docker helm; do
  command -v "$bin" >/dev/null || { echo "missing required tool: $bin"; exit 1; }
done

# 0. registry container
REGISTRY_STATE="$(docker inspect -f '{{.State.Running}}' "${REGISTRY_NAME}" 2>/dev/null || true)"
if [[ "${REGISTRY_STATE}" == "true" ]]; then
  echo ">> registry '${REGISTRY_NAME}' already running"
elif [[ -n "${REGISTRY_STATE}" ]]; then
  echo ">> starting registry '${REGISTRY_NAME}'"
  docker start "${REGISTRY_NAME}" >/dev/null
else
  echo ">> creating registry '${REGISTRY_NAME}' on localhost:${REGISTRY_PORT}"
  docker run -d --restart=always -p "127.0.0.1:${REGISTRY_PORT}:5000" --name "${REGISTRY_NAME}" "${REGISTRY_IMAGE}" >/dev/null
fi

# 1. cluster
if kind get clusters 2>/dev/null | grep -qx "${CLUSTER_NAME}"; then
  echo ">> kind cluster '${CLUSTER_NAME}' already exists"
  kind export kubeconfig --name "${CLUSTER_NAME}" --kubeconfig "${KUBECONFIG_FILE}"
else
  echo ">> creating kind cluster '${CLUSTER_NAME}'"
  kind create cluster --name "${CLUSTER_NAME}" --config "${DIR}/kind-config.yaml" --kubeconfig "${KUBECONFIG_FILE}" --wait 120s
fi

NODE="${CLUSTER_NAME}-control-plane"

# 1b. registry on the kind network, pulled by containerd over plain http
if [[ "$(docker inspect -f "{{json .NetworkSettings.Networks.${KIND_NETWORK}}}" "${REGISTRY_NAME}")" == "null" ]]; then
  docker network connect "${KIND_NETWORK}" "${REGISTRY_NAME}"
fi
REGISTRY_IP="$(docker inspect -f "{{(index .NetworkSettings.Networks \"${KIND_NETWORK}\").IPAddress}}" "${REGISTRY_NAME}")"
[[ -n "${REGISTRY_IP}" ]] || { echo "could not determine the registry IP on network ${KIND_NETWORK}"; exit 1; }
echo ">> registry '${REGISTRY_NAME}' is ${REGISTRY_IP} on network ${KIND_NETWORK}"
for node in $(kind get nodes --name "${CLUSTER_NAME}"); do
  if ! docker exec "${node}" grep -q 'config_path = "/etc/containerd/certs.d"' /etc/containerd/config.toml; then
    echo "!! node ${node} was created without the registry config of kind-config.yaml:"
    echo "   pulling from ${REGISTRY_NAME}:5000 will fail, recreate the cluster (down.sh, up.sh)"
  fi
  # the node may not resolve container names (ex. podman networks without dns)
  REGISTRY_HOST="${REGISTRY_NAME}"
  docker exec "${node}" getent hosts "${REGISTRY_NAME}" >/dev/null 2>&1 || REGISTRY_HOST="${REGISTRY_IP}"
  for reg in "localhost:${REGISTRY_PORT}" "${REGISTRY_NAME}:5000"; do
    docker exec "${node}" mkdir -p "/etc/containerd/certs.d/${reg}"
    printf '[host."http://%s:5000"]\n' "${REGISTRY_HOST}" |
      docker exec -i "${node}" cp /dev/stdin "/etc/containerd/certs.d/${reg}/hosts.toml"
  done
done

# 1c. clusters created before a port mapping was added to kind-config.yaml lack it
if [[ -z "$(docker port "${NODE}" "${PROXY_NODE_PORT}/tcp" 2>/dev/null)" ]]; then
  echo "!! node ${NODE} was created without the proxy port mapping of kind-config.yaml:"
  echo "   ${PROXY_URL} will not answer on the host, recreate the cluster (down.sh, up.sh)"
fi

# 2. resolve the host IP as seen from the kind node
# Ignore loopback answers: on Linux the node's DNS (docker embedded DNS -> host
# systemd-resolved) can return the host's own /etc/hosts entry "127.0.0.1 ${CORE_HOST}",
# which from a pod points to the pod itself.
HOST_IP="$(docker exec "${NODE}" getent ahostsv4 "${CORE_HOST}" 2>/dev/null | awk '$1 !~ /^127\./ {print $1; exit}' || true)"
if [[ -z "${HOST_IP}" ]]; then
  # linux native docker: fall back to the IPv4 gateway of the kind network
  HOST_IP="$(docker network inspect kind --format '{{range .IPAM.Config}}{{.Gateway}} {{end}}' | tr ' ' '\n' | grep -E '^[0-9]+\.' | head -1)"
fi
[[ -n "${HOST_IP}" ]] || { echo "could not determine host IP from kind node"; exit 1; }
echo ">> host '${CORE_HOST}' is ${HOST_IP} from inside the cluster"

# 3. CoreDNS: make pods resolve CORE_HOST to the host, and the registry (image builds push to it)
COREFILE="$(k -n kube-system get configmap coredns -o jsonpath='{.data.Corefile}')"
COREFILE="$(printf '%s\n' "${COREFILE}" | awk '
  /# dhcore-local-begin/ {skip=1}
  !skip {print}
  /# dhcore-local-end/ {skip=0}
')"
COREFILE="$(printf '%s\n' "${COREFILE}" | awk -v ip="${HOST_IP}" -v host="${CORE_HOST}" \
  -v regip="${REGISTRY_IP}" -v reg="${REGISTRY_NAME}" '
  /^[[:space:]]*kubernetes / && !done {
    print "    # dhcore-local-begin"
    print "    hosts {"
    print "       " ip " " host
    print "       " regip " " reg
    print "       fallthrough"
    print "    }"
    print "    # dhcore-local-end"
    done=1
  }
  {print}
')"
k -n kube-system create configmap coredns --from-literal=Corefile="${COREFILE}" --dry-run=client -o yaml | k apply -f -
k -n kube-system rollout restart deployment coredns
k -n kube-system rollout status deployment coredns --timeout=120s

# 4. namespace for runs
k create namespace "${K8S_NAMESPACE}" --dry-run=client -o yaml | k apply -f -

# 5. SeaweedFS + bucket
k apply -f "${DIR}/seaweedfs.yaml"
k -n seaweedfs rollout status deployment seaweedfs --timeout=300s
echo ">> ensuring bucket '${S3_BUCKET}'"
weed_shell() { k -n seaweedfs exec deploy/seaweedfs -- sh -c "echo '$1' | weed shell" 2>/dev/null; }
for i in $(seq 1 30); do
  weed_shell "s3.bucket.list" | grep -qw "${S3_BUCKET}" && break
  weed_shell "s3.bucket.create -name ${S3_BUCKET}" >/dev/null || true
  [[ $i == 30 ]] && { echo "failed to create bucket ${S3_BUCKET}"; exit 1; }
  sleep 2
done

# 6. DigitalHub proxy, in the runs namespace, its values derived from core.env
# (see proxy-values.yaml). It validates tokens with core's JWKS, fetched from core on
# the host through the CoreDNS entry above.
url_hostport() { local u="${1#*://}"; printf '%s' "${u%%/*}"; }
PROXY_SCHEME="${PROXY_URL%%://*}"
PROXY_ENDPOINT="$(url_hostport "${PROXY_URL}")"
CORE_SCHEME="${DH_ENDPOINT%%://*}"
CORE_HOSTPORT="$(url_hostport "${DH_ENDPOINT}")"
CORE_EP_HOST="${CORE_HOSTPORT%%:*}"
if [[ "${CORE_HOSTPORT}" == *:* ]]; then CORE_EP_PORT="${CORE_HOSTPORT##*:}"
elif [[ "${CORE_SCHEME}" == "https" ]]; then CORE_EP_PORT=443
else CORE_EP_PORT=80; fi
PROXY_CHART_ARGS=("${PROXY_CHART}")
[[ "${PROXY_CHART}" == oci://* ]] && PROXY_CHART_ARGS+=(--version "${PROXY_CHART_VERSION}")
echo ">> installing the DigitalHub proxy (${PROXY_CHART} ${PROXY_CHART_VERSION}) at ${PROXY_URL}"
helm upgrade --install platform-proxy "${PROXY_CHART_ARGS[@]}" \
  --kube-context "${KCTX}" -n "${K8S_NAMESPACE}" \
  -f "${DIR}/proxy-values.yaml" \
  --set-string proxyEndpoint="${PROXY_ENDPOINT}" \
  --set-string publicScheme="${PROXY_SCHEME}" \
  --set-string localDomain="${K8S_NAMESPACE}" \
  --set-json "cors.exactOrigins=[\"${CORE_SCHEME}://${CORE_HOSTPORT}\"]" \
  --set-string jwt.issuer="${DH_ENDPOINT}" \
  --set-string jwt.audience="${DH_NAME}" \
  --set-string core.host="${CORE_EP_HOST}" \
  --set core.port="${CORE_EP_PORT}"
k -n "${K8S_NAMESPACE}" apply -f "${DIR}/proxy-nodeport.yaml"
k -n "${K8S_NAMESPACE}" rollout status deployment platform-proxy --timeout=300s

# 7. registry hosting (KEP-1755), for tools discovering the local registry
cat <<EOF | k apply -f -
apiVersion: v1
kind: ConfigMap
metadata:
  name: local-registry-hosting
  namespace: kube-public
data:
  localRegistryHosting.v1: |
    host: "localhost:${REGISTRY_PORT}"
    hostFromContainerRuntime: "${REGISTRY_NAME}:5000"
    hostFromClusterNetwork: "${REGISTRY_NAME}:5000"
    help: "https://kind.sigs.k8s.io/docs/user/local-registry/"
EOF

# 8. host-side name resolution check
if ! grep -Eq "^[[:space:]]*127\.0\.0\.1[[:space:]].*\b${CORE_HOST}\b" /etc/hosts; then
  echo
  echo "!! '${CORE_HOST}' is not mapped in /etc/hosts. Core (and your browser) need it:"
  echo "     echo '127.0.0.1 ${CORE_HOST}' | sudo tee -a /etc/hosts"
fi

cat <<EOF

>> ready
   kubeconfig : ${KUBECONFIG_FILE}
   namespace  : ${K8S_NAMESPACE}
   S3         : ${S3_ENDPOINT_URL}  (bucket ${S3_BUCKET})
   registry   : localhost:${REGISTRY_PORT} from the host, ${REGISTRY_NAME}:5000 in the cluster
   proxy      : ${PROXY_URL}  (PROXY_URL)
   core       : ${DH_ENDPOINT}       -> start with deploy/local/run-core.sh
EOF
