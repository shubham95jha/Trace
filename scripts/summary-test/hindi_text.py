"""The app's HindiText.format in Python: sentence ends, and digits for times and money.

    tidy(["तीन बजे आना है", "कितने पैसे लगेंगे"]) -> "3 बजे आना है। कितने पैसे लगेंगे?"        the pieces of one line, cut at its pauses

The word lists are read out of HindiText.kt, the rules are ported. Checked against the compiled Kotlin: 60,000 made-up lines, all the same.
"""
import re
import unicodedata
from pathlib import Path

KOTLIN = (Path(__file__).resolve().parents[2] / "speech/src/main/kotlin/app/trace/speech/HindiText.kt").read_text(encoding="utf-8")


def key(w):
    return unicodedata.normalize("NFC", w).replace("\u093c", "").replace("\u0901", "\u0902")


def listed(name):
    """A word list of the Kotlin file: {word: its number}, or {word: None}."""
    body = re.search(rf"val {name}\b.*?= (.*?)(?=\n\s*(?:\n|private|/\*\*|\}}))", KOTLIN, re.S).group(1)
    pairs = [(w, n) for n, w in re.findall(r'(\d+) to "([^"]+)"', body)] or re.findall(r'"([^"]+)"\) to "?([\d_:]+)', body)
    return {key(w): n if ":" in n else int(n) for w, n in pairs} or dict.fromkeys(map(key, re.findall(r'"([^"]+)"', body)))


UNITS, FRACTIONS, QUARTER, HALF_PAST, MULTIPLIERS, RUPEES, BAJE = map(
    listed, ("UNITS", "FRACTIONS", "QUARTER", "HALF_PAST", "MULTIPLIERS", "RUPEES", "BAJE"))
BAJKAR, MINUTE, AFTER_TIME, KYA, ASKING, RELATIVES, NOT_KNOWING = map(
    listed, ("BAJKAR", "MINUTE", "TIME_POSTPOSITIONS", "KYA", "QUESTION_WORDS", "RELATIVES", "NOT_KNOWING"))
SIGN = "[\u093a\u093b\u093e-\u094c\u094e\u094f\u0955-\u0957\u0962\u0963]"  # vowel signs
STRAY = re.compile(rf"(?<!\S)(?:{SIGN}|[\u0900-\u0903\u093c\u094d])+|(?<={SIGN}){SIGN}+|(?<=\u0901)\u0901+|(?<=\u0902)\u0902+")


def clock(w, k):
    """(what to write, words used) if the words w (k: their keys) start with a time of day."""
    hour, minutes = UNITS.get(k[0], 99), QUARTER.get(k[0])
    if k[0] in HALF_PAST and k[1] in BAJE:
        return [HALF_PAST[k[0]], w[1]], 2
    if minutes and UNITS.get(k[1], 99) <= 12 and (k[2] in BAJE or k[2] in AFTER_TIME):
        return [f"{(UNITS[k[1]] - 1 or 12) if minutes == 45 else UNITS[k[1]]}:{minutes:02d}", w[2]], 3
    if hour <= 12 and k[1] in BAJE:
        return [str(hour), w[1]], 2
    if hour <= 12 and k[1] in BAJKAR and UNITS.get(k[2], 99) <= 59 and k[3] in MINUTE:
        return [f"{hour}:{UNITS[k[2]]:02d}"], 4


def quarters(k):
    """(value in quarters, words used): five = 20, one and a half = 6, three and a half = 14."""
    if k[0] in QUARTER:
        more = {30: 2, 15: 1, 45: -1}[QUARTER[k[0]]]
        return (4 * UNITS[k[1]] + more, 2) if k[1] in UNITS else (4 + more, 1) if more != 2 else None
    return (4 * UNITS[k[0]], 1) if k[0] in UNITS else (FRACTIONS[k[0]], 1) if k[0] in FRACTIONS else None


def money(k):
    """(what to write, words used) if the words start with whole rupees."""
    j, total, last = 0, 0, float("inf")
    while q := quarters(k[j:]):
        times = MULTIPLIERS.get(k[j + q[1]])
        if times and times >= last or not times and q[0] % 4:
            break
        total, last, j = total + q[0] * (times or 1), times, j + q[1] + bool(times)
        if not times:
            break
    if j == 0 and k[0] in MULTIPLIERS:
        j, total = 1, 4 * MULTIPLIERS[k[0]]
    return ([f"₹{total // 4}"], j + 1) if total and total % 4 == 0 and k[j] in RUPEES else None


def asks(ws):
    k = [key(w.rstrip("।?.!,")) for w in ws]
    if any(w in RELATIVES for w in k) or any(n in " ".join(k) for n in NOT_KNOWING):
        return False
    return k[-1] in KYA or any(w in ASKING for w in k[-4:]) or len(k) <= 6 and k[0] in ASKING


def sentence(piece):
    """HindiText.formatPiece."""
    if not re.search("[\u0900-\u097f]", piece):
        piece = " ".join(piece.split())
        return piece if not piece or piece[-1] in ".?!…,;:\"')" else piece + "."
    ws, out, i = STRAY.sub("", unicodedata.normalize("NFC", piece)).split(), [], 0
    k = [key(w) for w in ws] + [""] * 4
    while i < len(ws):
        inside = i and any(k[i - 1] in d for d in (UNITS, FRACTIONS, QUARTER, MULTIPLIERS))
        new, used = not inside and (clock(ws[i:], k[i:]) or money(k[i:])) or ([ws[i]], 1)
        out, i = out + new, i + used
    return " ".join(out) + ("" if not out or out[-1][-1] in "।?.!" else "?" if asks(out) else "।")


def tidy(pieces):
    """HindiText.format."""
    return " ".join(filter(None, map(sentence, pieces)))
