#!/usr/bin/env bash
# Run digitalhub-core on the host, wired to the local Kind cluster and SeaweedFS.
# Usage: deploy/local/run-core.sh [spring-profile]
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "${DIR}/../.." && pwd)"
PROFILE="${1:-default}"

cd "${ROOT}"

[[ -f "${DIR}/.kubeconfig" ]] || { echo "missing ${DIR}/.kubeconfig: run deploy/local/up.sh first"; exit 1; }
[[ -d "${ROOT}/application/target" ]] || ./build.sh

# Console: the dh-console jar is built from frontend/console alone, without the
# extensions under modules|runtimes|extensions|providers/*/src/main/console.
# Build the integrated console with the root vite.config.mts and put it first on
# the classpath, so it shadows classpath:/console/ from the jar.
CONSOLE_CP="${ROOT}/target/console-classpath"
CONSOLE_INDEX="${CONSOLE_CP}/console/index.html"
console_sources() {
  find "${ROOT}/vite.config.mts" "${ROOT}/frontend/console/src" "${ROOT}/frontend/console/index.html" \
    "${ROOT}"/{modules,runtimes,extensions,providers}/*/src/main/console \
    -type f "$@" 2>/dev/null
}
if [[ "${SKIP_CONSOLE_BUILD:-false}" != "true" ]] \
  && { [[ ! -f "${CONSOLE_INDEX}" ]] || [[ -n "$(console_sources -newer "${CONSOLE_INDEX}" | head -1)" ]]; }; then
  [[ -x "${ROOT}/node_modules/.bin/vite" ]] || { echo "missing root node_modules: run 'yarn install' in ${ROOT}"; exit 1; }
  echo ">> building integrated console (with extensions)"
  # clean env: vite.config.mts inlines process.env into the bundle
  env -i PATH="${PATH}" HOME="${HOME}" \
    "${ROOT}/node_modules/.bin/env-cmd" -f frontend/console/.env.production \
    "${ROOT}/node_modules/.bin/vite" build --base=/console --outDir "${CONSOLE_CP}/console" --logLevel warn
fi

set -a; source "${DIR}/core.env"; set +a
export KUBECONFIG="${DIR}/.kubeconfig"

echo ">> running core (profile ${PROFILE}) at ${DH_ENDPOINT}"
./mvnw spring-boot:run -pl application \
  -Dspring-boot.run.profiles="${PROFILE}" \
  -Dspring-boot.run.additional-classpath-elements="${CONSOLE_CP}"
