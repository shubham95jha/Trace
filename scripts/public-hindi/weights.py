"""IndicConformer's weights, in and out of Trace's own ONNX file, without the onnx package (decisions 940-954).

The app's file (model.int8.onnx) holds the whole network: norms, convolutions and biases as float32, the big matrices as
uint8 with a scale and a zero point per output channel. So it can be read as a trainable model, and a trained model
can be written back by replacing those numbers: same graph, same size, same speed, nothing to export.

  Weights(path).get(name)     one weight by its NeMo name, as float32 (matrices already as nn.Linear wants them: out x in)
  names()                     every trainable name
  write(src, dst, new)        a copy of src with the arrays in `new` ({name: float32 array}) in their place

In this file each batch norm is already folded into the depthwise convolution before it (the names conv.depthwise_conv.*).
Training keeps it that way: no batch statistics, which small batches would spoil anyway.

    python -I scripts/public-hindi/weights.py <model.int8.onnx> <copy.onnx>
        writes every weight back unchanged and says how far the copy is from the original (should be ~0)
"""
import re
import shutil
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from onnx_read import Onnx, fields, spans  # noqa: E402


class Weights:
    def __init__(self, path):
        self.m = Onnx(path)
        self.floats, self.quant = {}, {}  # NeMo name -> initializer name; NeMo name -> (weight, scale, zero point)
        scale_of = {}
        for n in self.m.nodes:
            if n.op == "Mul" and n.outputs[0].endswith("_quant_scales_mul:0"):
                scale_of[n.outputs[0][: -len("_quant_scales_mul:0")]] = n.inputs[1]
        for n in self.m.nodes:
            if n.op == "MatMulInteger":
                node = n.outputs[0].replace("_output_0_output_quantized", "")  # /layers.3/self_attn/linear_q/MatMul
                name = "encoder" + node[: -len("/MatMul")].replace("/", ".") + ".weight"
                self.quant[name] = (n.inputs[1], scale_of[node], n.inputs[3])
            elif n.op == "Conv" and "depthwise_conv" in n.outputs[0]:
                base = "encoder" + n.outputs[0][: -len("/Conv_output_0")].replace("/", ".")
                self.floats[base + ".weight"], self.floats[base + ".bias"] = n.inputs[1], n.inputs[2]
        for k, t in self.m.inits.items():
            if k.startswith("model."):
                self.floats[k[len("model."):]] = k
        self.mask = self.m.array("mask")

    def names(self):
        return list(self.floats) + list(self.quant)

    def get(self, name):
        if name in self.floats:
            return np.array(self.m.array(self.floats[name]), dtype=np.float32)
        w, s, z = (self.m.array(x) for x in self.quant[name])  # MatMul keeps in x out, one scale per out column
        return ((w.astype(np.int32) - z.astype(np.int32)).astype(np.float32) * s).T.copy()


def quantize(w):
    """float (in x out) -> uint8, scale, zero point per out column, the way onnxruntime's quantizer does it."""
    lo, hi = np.minimum(w.min(0), 0.0), np.maximum(w.max(0), 0.0)
    scale = np.maximum((hi - lo) / 255.0, 1e-12).astype(np.float32)
    zero = np.clip(np.rint(-lo / scale), 0, 255).astype(np.uint8)
    return np.clip(np.rint(w / scale) + zero, 0, 255).astype(np.uint8), scale, zero


def _varint(n):
    out = bytearray()
    while True:
        out.append((n & 127) | (128 if n > 127 else 0))
        n >>= 7
        if not n:
            return bytes(out)


def _field(no, data):
    return _varint(no << 3 | 2) + _varint(len(data)) + data


def write(src, dst, new):
    """A copy of src with new arrays. Only the changed tensors are rebuilt (as raw bytes), the rest is copied as it is."""
    if Path(dst).resolve() == Path(src).resolve():
        raise ValueError("never overwrite the source model")
    m = Weights(src)
    b, change = m.m.b, {}
    for name in new:
        if name in m.floats:
            change[m.floats[name]] = (name, None)
        else:
            for part, init in enumerate(m.quant[name]):
                change[init] = (name, part)
    done = {}

    def tensor(init):
        name, part = change[init]
        arr = np.asarray(new[name], dtype=np.float32)
        assert np.isfinite(arr).all(), f"{name} has NaN or infinity"
        if part is not None:
            if done.get("name") != name:
                done.update(name=name, q=quantize(arr.T))
            arr = done["q"][part]
        dtype, dims, _, _ = m.m.inits[init]
        assert arr.shape == dims, (name, arr.shape, dims)
        head = b"".join(_varint(1 << 3) + _varint(d) for d in dims) + _varint(2 << 3) + _varint({np.float32: 1, np.uint8: 2}[dtype])
        return _field(5, head + _field(8, init.encode()) + _field(9, np.ascontiguousarray(arr, dtype).tobytes()))

    tmp = Path(str(dst) + ".graph")
    with open(tmp, "wb") as g, open(dst, "wb") as f:
        for no, wire, v, start, stop in spans(b, 0, len(b)):
            if no != 7:
                continue
            for n2, _, v2, s2, e2 in spans(b, *v):
                init = next((b[x[0]:x[1]].decode() for k, _, x in fields(b, *v2) if k == 8), "") if n2 == 5 else ""
                g.write(tensor(init) if init in change else b[s2:e2])
        size = g.tell()
        g.close()
        for no, wire, v, start, stop in spans(b, 0, len(b)):
            if no == 7:
                f.write(_varint(7 << 3 | 2) + _varint(size))
                with open(tmp, "rb") as part:
                    shutil.copyfileobj(part, f, 1 << 22)
            else:
                f.write(b[start:stop])
    tmp.unlink()


def from_nemo(state):
    """{name: array} from a NeMo checkpoint's state dict (numpy arrays), with each batch norm folded into its convolution."""
    out = {}
    for k, v in state.items():
        if re.match(r"encoder\.(pre_encode|layers)\.|ctc_decoder\.", k) and ".batch_norm." not in k and v.dtype.kind == "f":
            out[k] = np.asarray(v, np.float32)
    for k in [k for k in state if k.endswith("batch_norm.running_mean")]:
        bn, dw = k[: -len("running_mean")], k[: -len("batch_norm.running_mean")] + "depthwise_conv."
        gain = state[bn + "weight"] / np.sqrt(state[bn + "running_var"] + 1e-5)
        bias = state[dw + "bias"] if dw + "bias" in state else 0.0
        out[dw + "weight"] = (state[dw + "weight"] * gain[:, None, None]).astype(np.float32)
        out[dw + "bias"] = (state[bn + "bias"] + (bias - state[bn + "running_mean"]) * gain).astype(np.float32)
    return out


def main():
    src, dst = sys.argv[1:3]
    a = Weights(src)
    worst = 0.0
    write(src, dst, {n: a.get(n) for n in a.names()})
    b = Weights(dst)
    count = 0
    for n in a.names():
        x, y = a.get(n), b.get(n)
        count += x.size
        worst = max(worst, float(np.abs(x - y).max() / (np.abs(x).max() + 1e-12)))
    print(f"{len(a.names())} weights, {count / 1e6:.1f} M numbers, largest relative change {worst:.2e}, "
          f"sizes {Path(src).stat().st_size} / {Path(dst).stat().st_size}")


if __name__ == "__main__":
    main()
