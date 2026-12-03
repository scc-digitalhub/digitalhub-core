#!/usr/bin/env python3
# SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
#
# SPDX-License-Identifier: Apache-2.0

"""Convert ONNX to Relax IR and publish a tvm-ir Model."""

from __future__ import annotations

import argparse
from pathlib import Path

from common import (
    INPUT_DIR,
    OUTPUT_DIR,
    fail,
    option,
    print_signature,
    save_relax_ir,
    sha256_of,
    source_model_file,
    step,
    to_bool,
    write_json,
)

STEPS = 6

# ONNX TensorProto.DataType -> dtype name
ONNX_DTYPES: dict[int, str] = {
    1: "float32",
    2: "uint8",
    3: "int8",
    4: "uint16",
    5: "int16",
    6: "int32",
    7: "int64",
    9: "bool",
    10: "float16",
    11: "float64",
    12: "uint32",
    13: "uint64",
    16: "bfloat16",
}


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="ONNX -> Relax IR (Model tvm-ir)")
    option(
        parser,
        "--input",
        "TVM_INPUT_FILE",
        default="model.onnx",
        help="ONNX file, a path or a name in the input folder",
    )
    option(
        parser,
        "--output",
        "TVM_OUTPUT_DIR",
        default=str(OUTPUT_DIR),
        help="folder that receives the IR",
    )
    option(
        parser,
        "--name",
        "TVM_FUNCTION_NAME",
        default="model",
        help="function name; the Model is <name>-ir",
    )

    conversion = parser.add_argument_group("ONNX conversion")
    option(
        conversion,
        "--target-opset",
        "TVM_TARGET_OPSET",
        type=int,
        help="convert the model to this opset first",
    )
    option(
        conversion,
        "--simplify",
        "TVM_SIMPLIFY",
        type=to_bool,
        default=False,
        help="simplify the graph with onnxsim",
    )
    option(
        conversion,
        "--sort-onnx",
        "TVM_SORT_ONNX",
        type=to_bool,
        default=False,
        help="sort the ONNX graph nodes topologically",
    )
    option(
        conversion,
        "--strict-shape-inference",
        "TVM_STRICT_SHAPE_INFER",
        type=to_bool,
        default=False,
        help="strict mode of the ONNX shape inference",
    )
    option(
        conversion,
        "--data-prop",
        "TVM_DATA_PROP",
        type=to_bool,
        default=False,
        help="data propagation in the ONNX shape inference",
    )
    option(
        conversion,
        "--opset",
        "TVM_OPSET_OVERRIDE",
        type=int,
        help="opset the TVM importer assumes",
    )
    option(
        conversion,
        "--keep-params-in-input",
        "TVM_KEEP_PARAMS_IN_INPUT",
        type=to_bool,
        default=False,
        help="keep the weights apart in params.bin",
    )
    option(
        conversion,
        "--sanitize-input-names",
        "TVM_SANITIZE_INPUT_NAMES",
        type=to_bool,
        default=True,
        help="rewrite the input names into valid identifiers",
    )
    return parser.parse_args(argv)


def tensor_spec(value_info) -> dict:
    """name, shape and dtype of a graph input or output; unknown dims become -1."""
    tensor_type = value_info.type.tensor_type
    if tensor_type.elem_type not in ONNX_DTYPES:
        raise ValueError(
            f"Unsupported ONNX tensor dtype {tensor_type.elem_type} for {value_info.name}"
        )
    return {
        "name": value_info.name,
        "shape": [
            dim.dim_value if dim.HasField("dim_value") else -1
            for dim in tensor_type.shape.dim
        ],
        "dtype": ONNX_DTYPES[tensor_type.elem_type],
    }


def quantization(model, tensor_name: str, is_output: bool) -> dict:
    """Read boundary quantization from the adjacent Q/DQ node, not the tensor."""
    from onnx import numpy_helper

    op_type = "QuantizeLinear" if is_output else "DequantizeLinear"
    initializers = {init.name: init for init in model.graph.initializer}
    for node in model.graph.node:
        edge = node.output[0] if is_output else (node.input[0] if node.input else None)
        if (
            node.op_type != op_type
            or edge != tensor_name
            or len(node.input) < 2
            or node.input[1] not in initializers
        ):
            continue
        params = {
            "scale": [
                float(v)
                for v in numpy_helper.to_array(initializers[node.input[1]]).reshape(-1)
            ]
        }
        if len(node.input) > 2 and node.input[2] in initializers:
            params["zero_point"] = [
                int(v)
                for v in numpy_helper.to_array(initializers[node.input[2]]).reshape(-1)
            ]
        axis = next((attr.i for attr in node.attribute if attr.name == "axis"), 0)
        if axis:
            params["quantized_dimension"] = int(axis)
        return params
    return {}


def signature(model) -> tuple[list[dict], list[dict]]:
    """Exclude weights from inputs and preserve dynamic dimensions in metadata."""
    weights = {init.name for init in model.graph.initializer}
    inputs = []
    for graph_input in model.graph.input:
        if graph_input.name in weights:
            continue
        spec = tensor_spec(graph_input)
        inputs.append(spec)
    outputs = [tensor_spec(output) for output in model.graph.output]
    for specs, is_output in ((inputs, False), (outputs, True)):
        for spec in specs:
            if spec["dtype"] in ("int8", "uint8"):
                spec.update(quantization(model, spec["name"], is_output))
    return inputs, outputs


class SimplifyError(Exception):
    """onnxsim is missing or could not simplify the graph."""


def simplify_graph(model):
    """Simplify with onnxsim, including constant shape arithmetic."""
    try:
        from onnxsim import simplify
    except ImportError as error:
        raise SimplifyError("simplify needs onnxsim in the builder image") from error
    try:
        simplified, valid = simplify(model)
    except Exception as error:
        raise SimplifyError(f"ONNX simplification failed: {error}") from error
    if not valid:
        raise SimplifyError("onnxsim could not validate the simplified graph")
    return simplified


def standard_opset(model) -> int | None:
    return next((op.version for op in model.opset_import if op.domain in ("", "ai.onnx")), None)


def prepare(model, args: argparse.Namespace, simplify: bool):
    """Convert the opset before simplification and shape inference, which depend on it."""
    from onnx import shape_inference, version_converter

    model = normalize_graph(model, sort_onnx=args.sort_onnx)

    if args.target_opset is not None:
        print(
            f"      converting opset {standard_opset(model)} -> {args.target_opset}"
        )
        try:
            model = version_converter.convert_version(model, args.target_opset)
        except Exception as error:  # noqa: BLE001
            fail(f"opset conversion to {args.target_opset} failed: {error}", code=3)

    if simplify:
        print("      simplifying the graph with onnxsim")
        model = simplify_graph(model)
        print(f"      simplified graph: {len(model.graph.node)} nodes")

    print(
        f"      shape inference (strict={args.strict_shape_inference}, data_prop={args.data_prop})"
    )
    try:
        model = shape_inference.infer_shapes(
            model,
            check_type=False,
            strict_mode=args.strict_shape_inference,
            data_prop=args.data_prop,
        )
    except Exception as error:  # noqa: BLE001
        # The importer may still succeed without inferred shapes.
        print(f"WARN: shape inference skipped: {error}")
    return normalize_graph(model, sort_onnx=args.sort_onnx)


def normalize_graph(model, sort_onnx: bool = False):
    """Optionally sort the graph, then validate without rewriting the source."""
    import onnx

    def sorted_graph():
        import onnx_ir as ir
        from onnx_ir.passes.common import TopologicalSortPass

        return ir.to_proto(TopologicalSortPass()(ir.from_proto(model)).model)

    if sort_onnx:
        model = sorted_graph()

    try:
        onnx.checker.check_model(model)
    except onnx.checker.ValidationError as error:
        if not sort_onnx and "must be topologically sorted" in str(error):
            # Suggest sorting only if it fixes the model; missing inputs and cycles also fail this check.
            try:
                onnx.checker.check_model(sorted_graph())
            except Exception:
                pass
            else:
                raise onnx.checker.ValidationError(
                    "The ONNX graph is not topologically sorted. "
                    "Set sort_onnx=True in the tvm+build Run (CLI: --sort-onnx true), "
                    f"then retry the build. ONNX checker: {error}"
                ) from error
        raise
    return model


def convert(model, args: argparse.Namespace):
    """Return (Relax module, optional detached weights)."""
    from tvm import relax
    from tvm.relax.frontend.onnx import from_onnx

    mod = from_onnx(
        model,
        shape_dict=None,
        dtype_dict={spec["name"]: spec["dtype"] for spec in signature(model)[0]},
        opset=args.opset,
        keep_params_in_input=args.keep_params_in_input,
        sanitize_input_names=args.sanitize_input_names,
    )
    if not args.keep_params_in_input:
        return mod, None
    try:
        return relax.frontend.detach_params(mod)
    except Exception as error:  # noqa: BLE001
        print(f"WARN: cannot detach the weights, they stay in the IR: {error}")
        return mod, None


def outputs_without_shape(mod) -> list[int]:
    """Find rank-only outputs whose producers TVM cannot compile."""
    from tvm import relax

    returned = mod["main"].ret_ty
    outputs = (
        list(returned.fields) if isinstance(returned, relax.TupleType) else [returned]
    )
    return [
        index
        for index, output in enumerate(outputs)
        if isinstance(output, relax.TensorType) and output.shape is None
    ]


def convert_with_fallback(source: Path, prepared, args: argparse.Namespace):
    """Return the prepared graph, IR, weights and final simplification flag."""
    import onnx

    mod, weights = convert(prepared, args)
    simplified = args.simplify
    if not simplified and outputs_without_shape(mod):
        # Fold shape arithmetic (e.g. YOLOv8 decoding) that TVM 0.26 imports as dynamic slices.
        print(
            "      some outputs have no shape: simplifying the graph with onnxsim and converting again"
        )
        try:
            prepared = prepare(onnx.load(str(source)), args, simplify=True)
        except SimplifyError as error:
            print(f"WARN: {error}; keeping the first conversion")
        else:
            mod, weights = convert(prepared, args)
            simplified = True
    missing = outputs_without_shape(mod)
    if missing:
        print(
            f"WARN: outputs {missing} still have no shape: tvm+compile will probably fail on them"
        )
    return prepared, mod, weights, simplified


def build_metadata(
    source: Path, prepared, args: argparse.Namespace, simplified: bool, tvm_version: str
) -> dict:
    inputs, outputs = signature(prepared)
    return {
        "entry": "main",
        "source_format": "onnx",
        "source_sha256": sha256_of(source),
        "tvm_version": tvm_version,
        "opset": standard_opset(prepared),
        "model_name": args.name,
        "keep_params_in_input": args.keep_params_in_input,
        "sanitize_input_names": args.sanitize_input_names,
        "simplify": simplified,
        "sort_onnx": args.sort_onnx,
        "simplified_automatically": simplified and not args.simplify,
        "inputs": inputs,
        "outputs": outputs,
    }


def main(argv: list[str] | None = None) -> None:
    args = parse_args(argv)
    import onnx
    import tvm

    source = source_model_file(INPUT_DIR, args.input, ".onnx")
    out_dir = Path(args.output)
    out_dir.mkdir(parents=True, exist_ok=True)

    step(1, STEPS, f"loading {source}")
    model = onnx.load(str(source))
    print(f"      {len(model.graph.node)} nodes, opset {standard_opset(model)}")

    step(2, STEPS, "preparing the ONNX graph")
    try:
        prepared = prepare(model, args, simplify=args.simplify)
    except SimplifyError as error:
        fail(str(error), code=4)
    except onnx.checker.ValidationError as error:
        fail(f"ONNX validation failed: {error}", code=3)

    step(
        3,
        STEPS,
        f"converting to Relax IR (opset={args.opset}, keep_params_in_input={args.keep_params_in_input}, "
        f"sanitize_input_names={args.sanitize_input_names})",
    )
    try:
        prepared, mod, weights, simplified = convert_with_fallback(source, prepared, args)
    except onnx.checker.ValidationError as error:
        fail(f"ONNX validation failed: {error}", code=3)

    step(4, STEPS, "writing the IR")
    save_relax_ir(mod, out_dir, weights)

    step(5, STEPS, "writing metadata.json")
    metadata = build_metadata(source, prepared, args, simplified, tvm.__version__)
    write_json(out_dir / "metadata.json", metadata)
    print_signature(metadata["inputs"], metadata["outputs"])

    step(6, STEPS, "publishing the Model (kind tvm-ir)")
    from publish import publish_ir_model

    publish_ir_model(
        out_dir,
        args.name,
        metadata,
        parameters={
            "opset": metadata["opset"],
            "model_name": args.name,
            "simplify": simplified,
        },
    )
    print("Done")


if __name__ == "__main__":
    main()
