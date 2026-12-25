"""A tiny ONNX Runtime binding through ctypes, for the PC only (decisions 500-509).

Why: sherpa-onnx 2.0.3 gives no per-token scores for IndicConformer (NeMo CTC: `ys_log_probs` is empty) and
ignores `blank_penalty` for it. To measure "unsure words" and other CTC decodings we need the model's raw
log-probabilities. The onnxruntime Python package isn't installed and installing it would be a download, but
sherpa-onnx already ships `onnxruntime.dll` (1.28.2). This file calls its C API directly.

The C API is a table of function pointers (`OrtApi`) whose order never changes between versions (new entries
are only appended), so the indices below are fixed. `selftest()` checks the ones it can before anything runs.
Only float32 / int32 / int64 inputs and float32 or length outputs are supported: enough for the NeMo CTC model.
"""
import ctypes
import os
from ctypes import POINTER, byref, c_char_p, c_int, c_int64, c_size_t, c_uint32, c_void_p
from pathlib import Path

import numpy as np

# Indices into OrtApi (onnxruntime_c_api.h, stable since 1.0).
CREATE_STATUS, GET_ERROR_MESSAGE = 0, 2
CREATE_ENV, CREATE_SESSION, RUN, CREATE_SESSION_OPTIONS = 3, 7, 9, 10
SET_INTRA_OP_THREADS = 24
SESSION_INPUT_COUNT, SESSION_OUTPUT_COUNT = 30, 31
SESSION_INPUT_NAME, SESSION_OUTPUT_NAME = 36, 37
CREATE_TENSOR_WITH_DATA, GET_TENSOR_MUTABLE_DATA = 49, 51
GET_DIMENSIONS_COUNT, GET_DIMENSIONS, GET_TENSOR_TYPE_AND_SHAPE = 61, 62, 65
CREATE_CPU_MEMORY_INFO, GET_DEFAULT_ALLOCATOR = 69, 78
RELEASE_VALUE, RELEASE_TENSOR_TYPE_AND_SHAPE = 96, 99

FLOAT, INT32, INT64 = 1, 6, 7  # ONNXTensorElementDataType


def _dll_path():
    import sherpa_onnx
    return Path(sherpa_onnx.__file__).parent / "lib" / "onnxruntime.dll"


class Ort:
    def __init__(self):
        self.dll = ctypes.WinDLL(str(_dll_path())) if os.name == "nt" else ctypes.CDLL(str(_dll_path()))
        self.dll.OrtGetApiBase.restype = c_void_p
        base = (c_void_p * 2).from_address(self.dll.OrtGetApiBase())
        get_api = ctypes.CFUNCTYPE(c_void_p, c_uint32)(base[0])
        self.api = ctypes.cast(get_api(17), POINTER(c_void_p))  # any version >= the functions used
        self._fn = {}
        env = c_void_p()
        self.check(self.f(CREATE_ENV, c_int, c_char_p, POINTER(c_void_p))(3, b"trace-eval", byref(env)))  # 3 = errors only
        self.env = env
        mem = c_void_p()
        self.check(self.f(CREATE_CPU_MEMORY_INFO, c_int, c_int, POINTER(c_void_p))(0, 0, byref(mem)))
        self.mem = mem
        alloc = c_void_p()
        self.check(self.f(GET_DEFAULT_ALLOCATOR, POINTER(c_void_p))(byref(alloc)))
        self.alloc = alloc

    def f(self, index, *argtypes, restype=c_void_p):
        key = (index, argtypes, restype)
        if key not in self._fn:
            self._fn[key] = ctypes.CFUNCTYPE(restype, *argtypes)(self.api[index])
        return self._fn[key]

    def check(self, status):
        if status:
            msg = self.f(GET_ERROR_MESSAGE, c_void_p, restype=c_char_p)(status)
            raise RuntimeError(f"onnxruntime: {msg.decode(errors='replace')}")

    def selftest(self):
        """CreateStatus then GetErrorMessage must round-trip: proves the table and two indices are right."""
        status = self.f(CREATE_STATUS, c_int, c_char_p)(1, b"hello")
        msg = self.f(GET_ERROR_MESSAGE, c_void_p, restype=c_char_p)(status)
        assert msg == b"hello", msg


class Session:
    def __init__(self, ort: Ort, model: str, threads: int = 4):
        self.ort = ort
        opts = c_void_p()
        ort.check(ort.f(CREATE_SESSION_OPTIONS, POINTER(c_void_p))(byref(opts)))
        ort.check(ort.f(SET_INTRA_OP_THREADS, c_void_p, c_int)(opts, threads))
        sess = c_void_p()
        path = ctypes.c_wchar_p(str(model)) if os.name == "nt" else c_char_p(str(model).encode())
        ort.check(ort.f(CREATE_SESSION, c_void_p, type(path), c_void_p, POINTER(c_void_p))(ort.env, path, opts, byref(sess)))
        self.sess = sess
        self.inputs = self._names(SESSION_INPUT_COUNT, SESSION_INPUT_NAME)
        self.outputs = self._names(SESSION_OUTPUT_COUNT, SESSION_OUTPUT_NAME)

    def _names(self, count_fn, name_fn):
        n = c_size_t()
        self.ort.check(self.ort.f(count_fn, c_void_p, POINTER(c_size_t))(self.sess, byref(n)))
        names = []
        for i in range(n.value):
            p = c_char_p()
            self.ort.check(self.ort.f(name_fn, c_void_p, c_size_t, c_void_p, POINTER(c_char_p))(self.sess, i, self.ort.alloc, byref(p)))
            names.append(p.value.decode())
        return names

    def _tensor(self, arr):
        arr = np.ascontiguousarray(arr)
        kind = {np.dtype(np.float32): FLOAT, np.dtype(np.int32): INT32, np.dtype(np.int64): INT64}[arr.dtype]
        shape = (c_int64 * arr.ndim)(*arr.shape)
        val = c_void_p()
        self.ort.check(self.ort.f(CREATE_TENSOR_WITH_DATA, c_void_p, c_void_p, c_size_t, POINTER(c_int64), c_size_t, c_int, POINTER(c_void_p))(
            self.ort.mem, arr.ctypes.data, arr.nbytes, shape, arr.ndim, kind, byref(val)))
        return val, arr  # keep arr alive while the tensor is used

    def run(self, feeds: dict):
        """feeds: input name -> numpy array (float32/int64). Returns {output name: float32 array}."""
        held = [self._tensor(feeds[n]) for n in self.inputs]
        in_names = (c_char_p * len(self.inputs))(*[n.encode() for n in self.inputs])
        out_names = (c_char_p * len(self.outputs))(*[n.encode() for n in self.outputs])
        ins = (c_void_p * len(held))(*[h[0] for h in held])
        outs = (c_void_p * len(self.outputs))()
        self.ort.check(self.ort.f(RUN, c_void_p, c_void_p, POINTER(c_char_p), POINTER(c_void_p), c_size_t, POINTER(c_char_p), c_size_t, POINTER(c_void_p))(
            self.sess, None, in_names, ins, len(held), out_names, len(self.outputs), outs))
        result = {}
        for name, val in zip(self.outputs, outs):
            info = c_void_p()
            self.ort.check(self.ort.f(GET_TENSOR_TYPE_AND_SHAPE, c_void_p, POINTER(c_void_p))(val, byref(info)))
            nd = c_size_t()
            self.ort.check(self.ort.f(GET_DIMENSIONS_COUNT, c_void_p, POINTER(c_size_t))(info, byref(nd)))
            dims = (c_int64 * nd.value)()
            self.ort.check(self.ort.f(GET_DIMENSIONS, c_void_p, POINTER(c_int64), c_size_t)(info, dims, nd.value))
            self.ort.f(RELEASE_TENSOR_TYPE_AND_SHAPE, c_void_p, restype=None)(info)
            ptr = c_void_p()
            self.ort.check(self.ort.f(GET_TENSOR_MUTABLE_DATA, c_void_p, POINTER(c_void_p))(val, byref(ptr)))
            shape = tuple(dims)
            count = int(np.prod(shape)) if shape else 1
            if name == "length" or name.endswith("_len") or name.endswith("lens"):
                data = np.ctypeslib.as_array(ctypes.cast(ptr, POINTER(c_int64)), shape=(count,)).copy().reshape(shape)
            elif name.endswith("_lengths"):  # int32, in the RNNT decoder
                data = np.ctypeslib.as_array(ctypes.cast(ptr, POINTER(c_int)), shape=(count,)).copy().reshape(shape)
            else:
                data = np.ctypeslib.as_array(ctypes.cast(ptr, POINTER(ctypes.c_float)), shape=(count,)).copy().reshape(shape)
            self.ort.f(RELEASE_VALUE, c_void_p, restype=None)(val)
            result[name] = data
        for h in held:
            self.ort.f(RELEASE_VALUE, c_void_p, restype=None)(h[0])
        return result
