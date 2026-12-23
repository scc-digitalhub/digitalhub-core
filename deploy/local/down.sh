#!/usr/bin/env bash
# Delete the local Kind cluster (including SeaweedFS data).
# The registry container is kept, with its images, unless DELETE_REGISTRY=true.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLUSTER_NAME="${CLUSTER_NAME:-dhcore}"
REGISTRY_NAME="${REGISTRY_NAME:-kind-registry}"

kind delete cluster --name "${CLUSTER_NAME}" --kubeconfig "${DIR}/.kubeconfig"
rm -f "${DIR}/.kubeconfig"

if [[ "${DELETE_REGISTRY:-false}" == "true" ]]; then
  docker rm -f "${REGISTRY_NAME}" >/dev/null 2>&1 && echo ">> deleted registry '${REGISTRY_NAME}'" || true
fi
