"""IndicConformer (hindi, CTC) in plain PyTorch, loaded from Trace's own ONNX file or from a .nemo file (decisions 940-954).

17 Conformer blocks, 512 wide, 8 heads, relative positions, 4x subsampling, batch norms folded into the convolutions
before them. Names follow NeMo, so weights.py can write a trained model straight back into the app's file.

    python scripts/public-hindi/model.py <model folder> <audio file> [<audio file> ...]
        the proof before any training: compares this network with the ONNX model on the same audio, frame by frame
"""
import math
import sys
from pathlib import Path

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F
import torch.utils.checkpoint

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE.parent / "transcript-eval")]
from pieces import CLASSES  # noqa: E402
from weights import Weights, from_nemo  # noqa: E402

D, HEADS, LAYERS, KERNEL = 512, 8, 17, 31


class FeedForward(nn.Module):
    def __init__(self):
        super().__init__()
        self.linear1, self.linear2 = nn.Linear(D, 4 * D), nn.Linear(4 * D, D)

    def forward(self, x, drop):
        return self.linear2(F.dropout(F.silu(self.linear1(x)), drop, self.training))


class Attention(nn.Module):
    def __init__(self):
        super().__init__()
        self.linear_q, self.linear_k, self.linear_v, self.linear_out = (nn.Linear(D, D) for _ in range(4))
        self.linear_pos = nn.Linear(D, D, bias=False)
        self.pos_bias_u, self.pos_bias_v = nn.Parameter(torch.zeros(HEADS, D // HEADS)), nn.Parameter(torch.zeros(HEADS, D // HEADS))

    def forward(self, x, pos, pad, drop):
        B, T, _ = x.shape
        split = lambda v: v.view(v.shape[0], -1, HEADS, D // HEADS).transpose(1, 2)
        q, k, v, p = split(self.linear_q(x)), split(self.linear_k(x)), split(self.linear_v(x)), split(self.linear_pos(pos))
        content = (q + self.pos_bias_u[:, None]) @ k.transpose(-1, -2)
        place = (q + self.pos_bias_v[:, None]) @ p.transpose(-1, -2)
        place = F.pad(place, (1, 0)).view(B, HEADS, 2 * T, T)[:, :, 1:].reshape(B, HEADS, T, 2 * T - 1)[..., :T]
        s = (content + place) / math.sqrt(D // HEADS)
        if pad is not None:
            s = s.masked_fill(pad[:, None, None], -1e4)
        a = F.dropout(s.softmax(-1), drop, self.training)
        return self.linear_out((a @ v).transpose(1, 2).reshape(B, T, D))


class Convolution(nn.Module):
    def __init__(self):
        super().__init__()
        self.pointwise_conv1, self.pointwise_conv2 = nn.Conv1d(D, 2 * D, 1), nn.Conv1d(D, D, 1)
        self.depthwise_conv = nn.Conv1d(D, D, KERNEL, padding=KERNEL // 2, groups=D)

    def forward(self, x, pad):
        x = F.glu(self.pointwise_conv1(x.transpose(1, 2)), dim=1)
        if pad is not None:
            x = x.masked_fill(pad[:, None], 0.0)
        return self.pointwise_conv2(F.silu(self.depthwise_conv(x))).transpose(1, 2)


class Block(nn.Module):
    def __init__(self):
        super().__init__()
        self.norm_feed_forward1, self.norm_self_att, self.norm_conv, self.norm_feed_forward2, self.norm_out = (nn.LayerNorm(D) for _ in range(5))
        self.feed_forward1, self.feed_forward2, self.self_attn, self.conv = FeedForward(), FeedForward(), Attention(), Convolution()

    def forward(self, x, pos, pad, drop):
        d = lambda v: F.dropout(v, drop, self.training)
        x = x + 0.5 * d(self.feed_forward1(self.norm_feed_forward1(x), drop))
        x = x + d(self.self_attn(self.norm_self_att(x), pos, pad, drop))
        x = x + d(self.conv(self.norm_conv(x), pad))
        return self.norm_out(x + 0.5 * d(self.feed_forward2(self.norm_feed_forward2(x), drop)))


class PreEncode(nn.Module):
    def __init__(self):
        super().__init__()
        self.conv = nn.Sequential(nn.Conv2d(1, D, 3, 2, 1), nn.ReLU(), nn.Conv2d(D, D, 3, 2, 1), nn.ReLU())
        self.out = nn.Linear(D * 20, D)

    def forward(self, x):
        return self.out(self.conv(x[:, None]).transpose(1, 2).flatten(2))


class Encoder(nn.Module):
    def __init__(self):
        super().__init__()
        self.pre_encode, self.layers = PreEncode(), nn.ModuleList(Block() for _ in range(LAYERS))


class IndicConformer(nn.Module):
    def __init__(self):
        super().__init__()
        self.encoder = Encoder()
        self.ctc_decoder = nn.Module()
        self.ctc_decoder.decoder_layers = nn.ModuleList([nn.Conv1d(D, 5633, 1)])
        self.drop, self.checkpoint = 0.1, False
        self.register_buffer("classes", torch.tensor(CLASSES), persistent=False)

    def forward(self, feats, lengths=None):
        """feats (batch, frames, 80), normalised per piece; -> log-probabilities over CLASSES (blank last), lengths."""
        x = self.encoder.pre_encode(feats) * math.sqrt(D)
        T, pad = x.shape[1], None
        if lengths is not None:
            for _ in range(2):
                lengths = (lengths - 1) // 2 + 1
            pad = torch.arange(T, device=x.device)[None] >= lengths[:, None]
        at = torch.arange(T - 1, -T, -1, device=x.device, dtype=torch.float32)[:, None]
        div = torch.exp(torch.arange(0, D, 2, device=x.device, dtype=torch.float32) * -(math.log(10000.0) / D))
        pos = torch.stack([torch.sin(at * div), torch.cos(at * div)], -1).flatten(1)[None]
        for block in self.encoder.layers:
            if self.checkpoint and self.training and any(p.requires_grad for p in block.parameters()):
                x = torch.utils.checkpoint.checkpoint(block, x, pos, pad, self.drop, use_reentrant=False)  # less memory, more time
            else:
                x = block(x, pos, pad, self.drop)
        head = self.ctc_decoder.decoder_layers[0]
        return F.linear(x, head.weight[self.classes, :, 0], head.bias[self.classes]).log_softmax(-1), lengths


def load(source):
    """source: the app's model.int8.onnx, or a .nemo / .ckpt file (read as plain tensors only)."""
    source = Path(source)
    if source.suffix == ".onnx":
        w = Weights(source)
        state = {n: torch.from_numpy(w.get(n)) for n in w.names()}
    else:
        state = {k: torch.from_numpy(v) for k, v in from_nemo({k: v.numpy() for k, v in checkpoint(source).items()}).items()}
    net = IndicConformer()
    net.load_state_dict(state, strict=True)
    return net.eval()


def checkpoint(path):
    """The weights in a NeMo archive. weights_only=True: tensors and nothing else, so no code in the file can run."""
    import io
    import tarfile
    if path.suffix == ".ckpt":
        return torch.load(path, map_location="cpu", weights_only=True)
    with tarfile.open(path) as tar:
        member = next(m for m in tar if m.isreg() and m.name.endswith(".ckpt"))
        return torch.load(io.BytesIO(tar.extractfile(member).read()), map_location="cpu", weights_only=True)


def main():
    root = next(p for p in HERE.parents if (p / "speech-test" / "models").exists())
    sys.path.append(str(root / "speech-test" / ".venv" / "Lib" / "site-packages"))  # only for sherpa-onnx's onnxruntime.dll
    import ctc
    from harder import load as audio
    folder = Path(sys.argv[1])
    clips = [audio(p) for p in sys.argv[2:]]
    ort = ctc.Model(folder, 4)
    ref = [ort.logprobs(x)[:, CLASSES] for x in clips]
    ref = [r - np.log(np.exp(r).sum(1, keepdims=True)) for r in ref]  # the file scores all 5,633 pieces, we only Hindi's
    del ort
    net, same, frames, gap = load(folder / "model.int8.onnx"), 0, 0, 0.0
    with torch.inference_mode():
        for x, r in zip(clips, ref):
            mine = net(torch.from_numpy(ctc.normalize(ctc.fbank(x)))[None])[0][0].numpy()
            same += int((mine.argmax(1) == r.argmax(1)).sum())
            frames += len(r)
            gap += float(np.abs(np.exp(mine.max(1)) - np.exp(r.max(1))).sum())
    print(f"{frames} frames: same best token in {100 * same / frames:.1f} %, its probability off by {gap / frames:.4f} on average")


if __name__ == "__main__":
    main()
