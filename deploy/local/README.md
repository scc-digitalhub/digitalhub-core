# Local development environment

Run digitalhub-core **on the host** (IDE / `mvnw`) against a local **Kind** cluster, with **SeaweedFS** as S3,
a local **container registry** for image builds, and the **DigitalHub proxy** for access to the services of the runs.
Run pods created by core can reach core, S3 and the registry.

```
           host                                     kind cluster "dhcore"
 ┌───────────────────────────┐            ┌─────────────────────────────────────┐
 │ core :8080                │──kubeconfig──▶ API server                        │
 │   KUBECONFIG=.kubeconfig  │            │                                     │
 │                           │◀──────────────── run pods (ns digitalhub)        │
 │ :8333 ── extraPortMapping ────────────────▶ SeaweedFS (ns seaweedfs, :30833)│
 │ :8090 ── extraPortMapping ────────────────▶ proxy (ns digitalhub, :30890)   │
 │   dhcli, browser          │            │        └──▶ run services s-<name>   │
 │ :5001 ── registry container "kind-registry" (network kind) ◀── builds, pulls │
 └───────────────────────────┘            └─────────────────────────────────────┘
```

Core and the pods both use the same hostname, `host.docker.internal`, for core (`:8080`) and S3 (`:8333`).
This matters because core passes its own URLs (`DHCORE_ENDPOINT`, `aws_endpoint_url`) to the pods.

- **On the host**, the name resolves to `127.0.0.1` through `/etc/hosts`.
- **In the cluster**, `up.sh` adds a CoreDNS `hosts` entry. It points the name at the host's IP as seen from the Kind node: the node's `host.docker.internal` entry (Docker Desktop / Podman), or else the IPv4 gateway of the `kind` network (native Docker on Linux). Loopback answers are ignored. On Linux the node's DNS can return the host's own `/etc/hosts` mapping (`127.0.0.1`), which would make the pods connect to themselves.

## Prerequisites

- `docker` (Docker Desktop, Podman or native), `kind`, `kubectl`, `helm` (installs the proxy chart), Java 21
- A one-time host mapping:
  ```sh
  echo '127.0.0.1 host.docker.internal' | sudo tee -a /etc/hosts
  ```

## Usage

```sh
deploy/local/up.sh          # create the registry and the cluster, patch CoreDNS, deploy SeaweedFS, create the bucket, install the proxy (idempotent)
deploy/local/run-core.sh    # build if needed, then run core with deploy/local/core.env
deploy/local/down.sh        # delete the cluster (S3 data included); DELETE_REGISTRY=true also deletes the registry and its images
```

`run-core.sh` also builds the **integrated console** (root `vite.config.mts`, which bundles the extensions under `modules|runtimes|extensions|providers/*/src/main/console`) into `target/console-classpath/console`, and puts that folder first on core's classpath, so it replaces the extension-less console in the `dh-console` jar. The console is rebuilt only when its sources change; set `SKIP_CONSOLE_BUILD=true` to skip it. This requires the root `node_modules` (`yarn install` at the repository root).

To run core from the IDE, load `deploy/local/core.env` as the env file and set `KUBECONFIG` to the absolute path of `deploy/local/.kubeconfig`.

| What | Value |
| --- | --- |
| Core / console | http://host.docker.internal:8080 (basic auth `admin` / `admin`) |
| S3 endpoint | http://host.docker.internal:8333, bucket `datalake` |
| S3 credentials | `dhcore` / `dhcore-secret`. These are static and shared with the pods through the S3 credentials provider. |
| Registry | `localhost:5001` from the host, `kind-registry:5000` from pods and nodes (core `IMAGE_REGISTRY`), plain http |
| Proxy | http://proxy.localtest.me:8090 (core `PROXY_URL`), from the host only |
| Runs namespace | `digitalhub` |
| kubectl | `kubectl --kubeconfig deploy/local/.kubeconfig ...` |

The cluster name and hostname can be overridden with `CLUSTER_NAME=... CORE_HOST=... deploy/local/up.sh`,
the registry with `REGISTRY_NAME=... REGISTRY_PORT=...` (update `IMAGE_REGISTRY` in `core.env` to match).

### Image builds

Build tasks (`python+build`, `mlflowserve+build`, ...) push to the registry and the runs pull from it, both as
`kind-registry:5000/<image>`. The registry is plain http: `core.env` sets `KANIKO_ARGS=--insecure,--skip-tls-verify`
(and `BUILDKIT_REGISTRY_INSECURE=true` for `BUILDER_FRAMEWORK=buildkit`), and `up.sh` configures containerd in the
nodes through `/etc/containerd/certs.d` (enabled by `kind-config.yaml` when the cluster is created: a cluster created
before needs `down.sh` and `up.sh`). Pods resolve `kind-registry` through the CoreDNS `hosts` entry.

Inspect the registry from the host: `curl http://localhost:5001/v2/_catalog`.
If you change the hostname, update `core.env` to match.

### Proxy

The [DigitalHub proxy](https://github.com/scc-digitalhub/envoy-proxy) gives authenticated access to the services
that serve runs start (Kubernetes Services `s-<name>`): it is what `dhcli port-forward`, `dhcli proxy` and the
console use. `up.sh` installs its Helm chart (`oci://ghcr.io/scc-digitalhub/charts/digitalhub-proxy`, version
`PROXY_CHART_VERSION`, or a local chart directory as `PROXY_CHART`) in the runs namespace, as `platform-proxy`, with
`proxy-values.yaml` and values derived from `core.env`, then publishes it on the host through `proxy-nodeport.yaml`
and the port mapping of `kind-config.yaml` (127.0.0.1:8090; a cluster created before needs `down.sh` and `up.sh`).

- **Core** hands `PROXY_URL` to dhcli (`dhcore_proxy`) and to the console (`REACT_APP_DHCORE_PROXY`).
- **Tokens**: the proxy accepts core tokens only, checking their issuer (`DH_ENDPOINT`) and audience (`DH_NAME`)
  with core's JWKS, which it fetches from core on the host through the CoreDNS entry. Without core running,
  requests get `401`.
- **Host name**: `*.localtest.me` resolves to `127.0.0.1` in public DNS; workloads are also served on
  `http://<service>--<port>.proxy.localtest.me:8090/`. The port of `PROXY_URL` must stay the host port of `kind-config.yaml`.
- **Console**: the console (`host.docker.internal`) and the proxy (`localtest.me`) are different sites, and in
  plain http the proxy's cookie is `SameSite=Lax`: services open in new tabs, embedded views don't work.
- TCP tunnels (`tunnel.enabled`) are off.

With core running, connect dhcli and reach a service:

```sh
dhcli register -e local http://host.docker.internal:8080   # reads dhcore_proxy from core
dhcli login -e local -u admin                              # password admin (basic user)
dhcli port-forward -e local -p <project> <run-id> -l 9000  # then http://localhost:9000/
```

Check the proxy from the host: `curl -si -X POST http://proxy.localtest.me:8090/auth -H 'X-Proxy-Host: s-x-y'` answers
`303` to `http://s-x-y--80.proxy.localtest.me:8090/`.

## Notes

- Core and S3 must be reachable on the host interface the pods route to. Core listens on all interfaces by default, and the Kind port mapping binds `0.0.0.0:8333`. On Linux, a host firewall may need to allow traffic from the `kind` network.
- The database is the embedded H2 (`./data/db`).
- Metrics are disabled (`K8S_ENABLE_METRICS=false`) because there is no metrics-server.

### Optional additions (not included)

| Need | Add |
| --- | --- |
| Run metrics | Install metrics-server (with `--kubelet-insecure-tls` on Kind) and set `K8S_ENABLE_METRICS=true`. |
| Logs / metrics stack | Loki / Prometheus via their Helm charts. |
| KFP / Ray / Argo / KubeAI / Flower runtimes | Install the corresponding operator into the cluster. |
| External OIDC | Set the `DH_AUTH_OIDC_*` variables (see `CONFIGURATION.md`). |
| PostgreSQL | Set `JDBC_PLATFORM`, `JDBC_URL`, `JDBC_DRIVER`, `JDBC_USER` and `JDBC_PASS`. |
