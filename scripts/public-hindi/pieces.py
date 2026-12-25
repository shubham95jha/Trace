"""Hindi text -> the model's own word pieces, without the sentencepiece package (decisions 940-954).

The model's tokenizer is a BPE of 256 pieces per language; Hindi is 1536-1791 in tokens.txt, in the order the merges were
learnt. SentencePiece's rule is: start from letters, always join the neighbours whose joined piece comes first in that
list. That is all this does.
"""
import re
import unicodedata
from pathlib import Path

FIRST, COUNT, BLANK = 1536, 256, 5632
CLASSES = [*range(FIRST, FIRST + COUNT), BLANK]  # what training scores: the Hindi pieces and the blank


class Pieces:
    def __init__(self, tokens_txt):
        self.text = {}
        for line in Path(tokens_txt).read_text(encoding="utf-8").splitlines():
            if line.strip():
                t, i = line.rsplit(" ", 1)
                self.text[int(i)] = t
        self.rank = {self.text[i]: i for i in range(FIRST + 1, FIRST + COUNT)}

    def encode(self, text):
        """Piece ids, or None if a letter isn't in the list (a digit, a Latin letter)."""
        parts = list("▁" + "▁".join(text.split()))
        while len(parts) > 1:
            best = min(range(len(parts) - 1), key=lambda i: self.rank.get(parts[i] + parts[i + 1], 1 << 30))
            joined = parts[best] + parts[best + 1]
            if joined not in self.rank:
                break
            parts[best: best + 2] = [joined]
        return [self.rank[p] for p in parts] if all(p in self.rank for p in parts) else None

    def decode(self, ids):
        return "".join(self.text[i] for i in ids).replace("▁", " ").strip()


def clean(text):
    """A transcript as the model writes it: no tags, no punctuation, no invisible joiners, Unicode NFC-neutral nuqtas left as they are."""
    text = re.sub(r"\[[^\]]*\]|<[^>]*>|\{[^}]*\}", " ", unicodedata.normalize("NFC", text).replace("\u200d", "").replace("\u200c", ""))
    return " ".join(re.sub(r"[।॥,.?!;:\"'“”‘’()\-–—…]", " ", text).split())
