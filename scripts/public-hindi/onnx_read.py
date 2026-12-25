"""Reads an ONNX file without the onnx package: a minimal protobuf reader (decisions 940-954).

Only what we need: the graph's nodes, initializers (as numpy arrays, read lazily from a memory map, so a 200 MB model
costs almost no memory), inputs, outputs and metadata.

    python -I scripts/public-hindi/onnx_read.py <model.onnx>              a summary
    python -I scripts/public-hindi/onnx_read.py <model.onnx> nodes 0 80   nodes 0..79 with their shapes
"""
import mmap
import struct
import sys
from collections import Counter
from dataclasses import dataclass, field

import numpy as np

TYPES = {1: np.float32, 2: np.uint8, 3: np.int8, 4: np.uint16, 5: np.int16, 6: np.int32, 7: np.int64, 9: np.bool_,
         10: np.float16, 11: np.float64, 12: np.uint32, 13: np.uint64}


def varint(b, i):
    out = shift = 0
    while True:
        c = b[i]
        i += 1
        out |= (c & 127) << shift
        if c < 128:
            return out, i
        shift += 7


def fields(b, i, end):
    """(field number, wire type, value) with value = int, or (start, end) for length-delimited fields."""
    for no, wire, v, _, _ in spans(b, i, end):
        yield no, wire, v


def spans(b, i, end):
    """As fields(), plus where the whole field starts and ends in the file."""
    while i < end:
        start = i
        tag, i = varint(b, i)
        no, wire = tag >> 3, tag & 7
        if wire == 0:
            v, i = varint(b, i)
        elif wire == 2:
            n, i = varint(b, i)
            v, i = (i, i + n), i + n
        elif wire == 5:
            v, i = b[i:i + 4], i + 4
        elif wire == 1:
            v, i = b[i:i + 8], i + 8
        else:
            raise ValueError(f"wire type {wire} at {i}")
        yield no, wire, v, start, i


def signed(v):
    return v - (1 << 64) if v >= 1 << 63 else v


def ints(b, wire, v):
    if wire == 0:
        return [signed(v)]
    i, end = v
    out = []
    while i < end:
        x, i = varint(b, i)
        out.append(signed(x))
    return out


@dataclass
class Node:
    op: str = ""
    name: str = ""
    inputs: list = field(default_factory=list)
    outputs: list = field(default_factory=list)
    attrs: dict = field(default_factory=dict)


class Onnx:
    def __init__(self, path):
        self.file = open(path, "rb")
        self.b = mmap.mmap(self.file.fileno(), 0, access=mmap.ACCESS_READ)
        self.nodes, self.inits, self.inputs, self.outputs, self.meta, self.opsets = [], {}, [], [], {}, {}
        b = self.b
        s = lambda v: b[v[0]:v[1]].decode("utf-8", "replace")
        for no, wire, v in fields(b, 0, len(b)):
            if no == 7:
                for n2, w2, v2 in fields(b, *v):
                    if n2 == 1:
                        self.nodes.append(self._node(v2))
                    elif n2 == 5:
                        name, t = self._tensor(v2)
                        self.inits[name] = t
                    elif n2 in (11, 12):
                        (self.inputs if n2 == 11 else self.outputs).append(next(s(x) for f, _, x in fields(b, *v2) if f == 1))
            elif no == 14:
                kv = {f: s(x) for f, _, x in fields(b, *v)}
                self.meta[kv.get(1, "")] = kv.get(2, "")
            elif no == 8:
                kv = {f: x for f, _, x in fields(b, *v)}
                self.opsets[s(kv[1]) if 1 in kv else ""] = kv.get(2)

    def _node(self, span):
        b, n = self.b, Node()
        for no, wire, v in fields(b, *span):
            if no == 5:
                k, val = self._attr(v)
                n.attrs[k] = val
            elif no in (1, 2, 3, 4):
                t = b[v[0]:v[1]].decode()
                if no == 1:
                    n.inputs.append(t)
                elif no == 2:
                    n.outputs.append(t)
                elif no == 3:
                    n.name = t
                else:
                    n.op = t
        return n

    def _attr(self, span):
        b, name, val, many = self.b, "", None, []
        for no, wire, v in fields(b, *span):
            if no == 1:
                name = b[v[0]:v[1]].decode()
            elif no == 2:
                val = struct.unpack("<f", v)[0]
            elif no == 3:
                val = signed(v)
            elif no == 4:
                val = b[v[0]:v[1]]
            elif no == 5:
                val = self.array(self._tensor(v)[1])
            elif no == 6:
                val = "<graph>"
            elif no == 7:
                many += list(np.frombuffer(b[v[0]:v[1]], "<f4")) if wire == 2 else [struct.unpack("<f", v)[0]]
            elif no == 8:
                many += ints(b, wire, v)
        return name, many if many else val

    def _tensor(self, span):
        """(name, (type, dims, raw span or inline values)): the data isn't read yet."""
        b, dims, dtype, name, raw, inline = self.b, [], 1, "", None, None
        for no, wire, v in fields(b, *span):
            if no == 1:
                dims += ints(b, wire, v)
            elif no == 2:
                dtype = v
            elif no == 8:
                name = b[v[0]:v[1]].decode()
            elif no == 9:
                raw = v
            elif no in (4, 5, 7):
                if no == 4:
                    part = list(np.frombuffer(b[v[0]:v[1]], "<f4")) if wire == 2 else [struct.unpack("<f", v)[0]]
                else:
                    part = ints(b, wire, v)
                inline = (inline or []) + part
            elif no == 14 and v == 1:
                raise ValueError(f"{name}: data in another file, not supported")
        return name, (TYPES[dtype], tuple(dims), raw, inline)

    def array(self, t):
        dtype, dims, raw, inline = self.inits[t] if isinstance(t, str) else t
        if raw is not None:
            return np.frombuffer(self.b[raw[0]:raw[1]], dtype=np.dtype(dtype).newbyteorder("<")).reshape(dims)
        return np.array(inline or [], dtype=dtype).reshape(dims)


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    m = Onnx(sys.argv[1])
    if len(sys.argv) > 2:
        for n in m.nodes[int(sys.argv[3]):int(sys.argv[4])]:
            show = [f"{i}{list(m.inits[i][1])}" if i in m.inits else i for i in n.inputs]
            print(n.op, "|", ", ".join(show), "->", ", ".join(n.outputs),
                  {k: (v if not isinstance(v, np.ndarray) or v.size < 8 else v.shape) for k, v in n.attrs.items()})
        return
    print("inputs", m.inputs, "outputs", m.outputs, "opsets", m.opsets)
    print("metadata", {k: v[:200] for k, v in m.meta.items()})
    print(len(m.nodes), "nodes:", Counter(n.op for n in m.nodes).most_common())
    print(len(m.inits), "weights:", Counter(np.dtype(t[0]).name for t in m.inits.values()))
    for k, t in m.inits.items():
        if "layers." not in k or "layers.0." in k:
            print("  ", k, np.dtype(t[0]).name, t[1])


if __name__ == "__main__":
    main()
