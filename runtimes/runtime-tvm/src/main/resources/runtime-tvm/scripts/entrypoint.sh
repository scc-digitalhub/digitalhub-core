#!/usr/bin/env bash
# SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
#
# SPDX-License-Identifier: Apache-2.0

set -euo pipefail

cd "${TVM_HOME_DIR:-/shared}"
mkdir -p "${TVM_INPUT_DIR:-input}" "${TVM_OUTPUT_DIR:-output}"

echo "==> ${TVM_TASK_KIND:-tvm task}: python ${TVM_TASK_SCRIPT:?TVM_TASK_SCRIPT is required}"
if [[ "${TVM_TASK_SCRIPT}" == "compile_model.py" && "${TVM_OFFLINE_CUDA_COMPILE:-}" == "true" ]]; then
    stub_dir="${TVM_CUDA_DRIVER_STUB_DIR:-/opt/tvm/cuda-driver-stubs}"
    if [[ -f "${stub_dir}/libcuda.so.1" ]]; then
        export LD_LIBRARY_PATH="${LD_LIBRARY_PATH:+${LD_LIBRARY_PATH}:}${stub_dir}"
    fi
fi
exec python "${TVM_TASK_SCRIPT}"
