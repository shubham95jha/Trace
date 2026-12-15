"""Dates and times from the user's own words, by rules instead of by Gemma (decision 494). Bench prototype, not app code.

Gemma 4 E2B picks the right action for a command but gets the date wrong more often than right, even with a
calendar in the prompt ("2026-16-12", "this Saturday" -> the Saturday after). This resolver reads the date and time
straight from the message (English, Hinglish, Hindi in Devanagari) relative to "now". In the app it would be a small
Kotlin class with unit tests; the action card always shows the date it found, so a wrong guess is seen and edited.

    python scripts/ask-lab/when.py <commands.json> [<model-output.jsonl> ...]

prints how many of the commands' dates and times the rules get right, and, for each model output, how many
commands would be fully right if the model's action and other fields were kept and the dates came from the rules.
"""
import json
import re
import sys
from datetime import date, datetime, time, timedelta

# Devanagari -> the romanized words the rules below know. Only date and time words; everything else is left alone.
DEVANAGARI = {
    "कल": "kal", "परसों": "parso", "परसो": "parso", "आज": "aaj", "सुबह": "subah", "सवेरे": "subah",
    "शाम": "shaam", "रात": "raat", "दोपहर": "dopahar", "बजे": "baje", "हर": "har", "महीने": "mahine",
    "महीना": "mahina", "तारीख": "tarikh", "तारीख़": "tarikh", "अगले": "agle", "अगला": "agle", "पिछले": "pichle",
    "हफ्ते": "hafte", "हफ़्ते": "hafte", "हफ्ता": "hafte", "घंटे": "ghante", "घंटा": "ghante", "मिनट": "minute",
    "बाद": "baad", "आधे": "aadhe", "साढ़े": "saadhe", "सवा": "sava", "पौने": "paune", "रोज़": "roz", "रोज": "roz",
    "दिन": "din", "सोमवार": "somvar", "मंगलवार": "mangalvar", "बुधवार": "budhvar", "गुरुवार": "guruvar",
    "शुक्रवार": "shukravar", "शनिवार": "shanivar", "रविवार": "ravivar", "इस": "is", "को": "ko", "की": "ki",
}
DEVANAGARI_DIGITS = str.maketrans("०१२३४५६७८९", "0123456789")

WEEKDAYS = {
    0: ("monday", "mon", "somvar", "somwar"),
    1: ("tuesday", "tue", "tues", "mangalvar", "mangalwar"),
    2: ("wednesday", "wed", "budhvar", "budhwar"),
    3: ("thursday", "thu", "thurs", "guruvar", "guruwar", "brihaspativar"),
    4: ("friday", "fri", "shukravar", "shukrawar"),
    5: ("saturday", "sat", "shanivar", "shaniwar"),
    6: ("sunday", "sun", "ravivar", "raviwar", "itvaar", "itwar"),
}
WEEKDAY_WORD = {w: d for d, words in WEEKDAYS.items() for w in words}
MONTHS = {m: i + 1 for i, names in enumerate([
    ("january", "jan"), ("february", "feb"), ("march", "mar"), ("april", "apr"), ("may",), ("june", "jun"),
    ("july", "jul"), ("august", "aug"), ("september", "sep", "sept"), ("october", "oct"), ("november", "nov"),
    ("december", "dec")]) for m in names}
NUMBER_WORDS = {"a": 1, "an": 1, "one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "ten": 10, "ek": 1, "do": 2,
                "teen": 3, "char": 4, "chaar": 4, "paanch": 5, "das": 10}

WD = "|".join(sorted(WEEKDAY_WORD, key=len, reverse=True))
MO = "|".join(sorted(MONTHS, key=len, reverse=True))


def normalize(text: str) -> str:
    t = text.translate(DEVANAGARI_DIGITS)
    for dev, rom in sorted(DEVANAGARI.items(), key=lambda kv: -len(kv[0])):
        t = re.sub(rf"(?<![ऀ-ॿ]){dev}(?![ऀ-ॿ])", f" {rom} ", t)
    t = t.lower().replace("a.m.", "am").replace("p.m.", "pm")
    t = re.sub(r"(\d)(st|nd|rd|th)\b", r"\1", t)
    return re.sub(r"\s+", " ", t).strip()


def _num(s: str) -> int:
    return int(s) if s.isdigit() else NUMBER_WORDS[s]


def _time_of_day(t: str):
    """(hour, minute) said in the message, or None; also the daypart word if one was said."""
    part = None
    if re.search(r"\b(morning|subah|savere)\b", t):
        part = "morning"
    elif re.search(r"\b(afternoon|dopahar)\b", t):
        part = "afternoon"
    elif re.search(r"\b(evening|shaam|sham)\b", t):
        part = "evening"
    elif re.search(r"\b(tonight|night|raat)\b", t):
        part = "night"

    m = re.search(r"\b(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b", t)
    if m:
        h, mi = int(m.group(1)) % 12, int(m.group(2) or 0)
        return (h + 12 if m.group(3) == "pm" else h, mi), part

    m = re.search(r"\b(saadhe|sava|paune)\s+(\d{1,2})\s*baje\b", t)
    if m:
        h = int(m.group(2))
        h, mi = {"saadhe": (h, 30), "sava": (h, 15), "paune": (h - 1, 45)}[m.group(1)]
    else:
        m = re.search(r"\b(dedh|dhai)\s*baje\b", t)
        if m:
            h, mi = (1, 30) if m.group(1) == "dedh" else (2, 30)
        else:
            m = re.search(r"\b(\d{1,2})(?::(\d{2}))?\s*baje\b", t) or re.search(r"\bat (\d{1,2})(?::(\d{2}))?\b(?!\s*(?:" + MO + r"))", t)
            if not m:
                return (None, part)
            h, mi = int(m.group(1)), int(m.group(2) or 0)
    # A bare hour: the daypart decides; without one, 1-6 means afternoon or evening, 7-11 morning.
    if part in ("afternoon", "evening") and h < 12:
        h += 12
    elif part == "night":
        h = 0 if h == 12 else (h + 12 if 6 <= h < 12 else h)
    elif part is None and 1 <= h <= 6:
        h += 12
    return (h % 24, mi), part


DAYPART_DEFAULT = {"morning": (9, 0), "afternoon": (14, 0), "evening": (18, 0), "night": (21, 0)}


def _next_weekday(today: date, wd: int, include_today: bool) -> date:
    ahead = (wd - today.weekday()) % 7
    if ahead == 0 and not include_today:
        ahead = 7
    return today + timedelta(days=ahead)


def _month_day(today: date, day: int, months_ahead: int = 0) -> date:
    y, m = today.year, today.month + months_ahead
    while m > 12:
        y, m = y + 1, m - 12
    return date(y, m, day)


def _next_month_day(today: date, day: int) -> date:
    """The next date (today counts) whose day of month is `day`."""
    return _month_day(today, day) if day >= today.day else _month_day(today, day, 1)


def resolve(text: str, now: datetime, past: bool = False) -> dict:
    """Date and time fields said in `text`, relative to `now`.

    past=True for commands that look back (search, delete, tag): "kal" is yesterday, a month name or "last week"
    is a range. Returns any of: date, time ("HH:MM"), repeat (none/daily/weekly/monthly), date_from, date_to.
    """
    t = normalize(text)
    today = now.date()
    out = {}

    # Ranges, for commands that look back.
    if re.search(r"\b(last week|pichle hafte|pichhle hafte|previous week)\b", t):
        start = today - timedelta(days=today.weekday() + 7)
        return {"date_from": start.isoformat(), "date_to": (start + timedelta(days=6)).isoformat()}
    if re.search(r"\b(this week|is hafte|iss hafte)\b", t) and past:
        return {"date_from": (today - timedelta(days=today.weekday())).isoformat(), "date_to": today.isoformat()}
    if re.search(r"\b(last month|pichle mahine|pichhle mahine)\b", t):
        first = date(today.year, today.month, 1)
        end = first - timedelta(days=1)
        return {"date_from": date(end.year, end.month, 1).isoformat(), "date_to": end.isoformat()}
    m = re.search(r"\b(" + MO + r")\b", t)
    if m and past and not re.search(r"\b\d{1,2}\s+(" + MO + r")\b|\b(" + MO + r")\s+\d{1,2}\b", t):
        mo = MONTHS[m.group(1)]
        y = today.year if mo <= today.month else today.year - 1
        end = (date(y + (mo == 12), mo % 12 + 1, 1) - timedelta(days=1))
        return {"date_from": date(y, mo, 1).isoformat(), "date_to": end.isoformat()}

    hm, part = _time_of_day(t)
    repeat = "none"
    d = None

    # Relative: "in 2 hours", "aadhe ghante baad", "45 minute mein", "in 3 days", "2 din baad".
    m = re.search(r"\bin (\d+|an?|one|two|three|half an?) (hours?|hrs?|minutes?|mins?)\b", t)
    m2 = re.search(r"\b(\d+|aadhe|dedh|ek|do|teen) (ghante|ghanta|minute|minat|min)\s*(baad|mein|me)\b", t)
    if m or m2:
        if m:
            n, unit = m.group(1), m.group(2)
            minutes = 30 if n.startswith("half") else _num(n) * (60 if unit.startswith("h") else 1)
        else:
            n, unit = m2.group(1), m2.group(2)
            if n == "aadhe":
                minutes = 30
            elif n == "dedh":
                minutes = 90
            else:
                minutes = _num(n) * (60 if unit.startswith("gh") else 1)
        at = now + timedelta(minutes=minutes)
        return {"date": at.date().isoformat(), "time": at.strftime("%H:%M"), "repeat": "none"}
    m = re.search(r"\b(?:in (\d+|two|three) days|(\d+|do|teen) din baad)\b", t)
    if m:
        d = today + timedelta(days=_num(m.group(1) or m.group(2)))

    # Repeats.
    m = re.search(r"\b(?:every|har)\s+(" + WD + r")\b", t)
    if m:
        repeat = "weekly"
        wd = WEEKDAY_WORD[m.group(1)]
        d = _next_weekday(today, wd, include_today=hm is not None and time(*hm) > now.time())
    elif re.search(r"\b(every month|monthly|har mahine|har mahina)\b", t):
        repeat = "monthly"
        m = re.search(r"\b(\d{1,2})\s*(?:tarikh|of every month|of the month)\b", t) or \
            re.search(r"\bon the (\d{1,2})\b", t) or re.search(r"\b(first|1)\b", t)
        day = 1 if m is None or m.group(1) in ("first", "1") else int(m.group(1))
        d = _next_month_day(today + timedelta(days=1), day)
    elif re.search(r"\b(every day|daily|roz|har roz|har din|everyday)\b", t):
        repeat = "daily"

    if d is None:
        if re.search(r"\b(day after tomorrow|parso|parson)\b", t):
            d = today + timedelta(days=-2 if past else 2)
        elif re.search(r"\b(tomorrow|tmrw)\b", t):
            d = today + timedelta(days=1)
        elif re.search(r"\byesterday\b", t):
            d = today - timedelta(days=1)
        elif re.search(r"\bkal\b", t):
            d = today + timedelta(days=-1 if past else 1)
        elif re.search(r"\b(today|aaj|tonight)\b", t):
            d = today
        else:
            m = re.search(r"\b(this|next|is|iss|agle|coming|on)?\s*(" + WD + r")\b", t)
            if m:
                wd = WEEKDAY_WORD[m.group(2)]
                upcoming = _next_weekday(today, wd, include_today=m.group(1) in ("this", "is", "iss"))
                if m.group(1) in ("next", "agle"):
                    # "next Friday": the one in next week (Mon-Sun). Ambiguous in speech; the card shows the date.
                    next_monday = today + timedelta(days=7 - today.weekday())
                    d = next_monday + timedelta(days=wd)
                elif past:
                    d = upcoming - timedelta(days=7)
                else:
                    d = upcoming
        if d is None:
            m = re.search(r"\b(\d{1,2})\s+(" + MO + r")\b", t) or re.search(r"\b(" + MO + r")\s+(\d{1,2})\b", t)
            if m:
                a, b = m.group(1), m.group(2)
                day, mo = (int(a), MONTHS[b]) if a.isdigit() else (int(b), MONTHS[a])
                d = date(today.year, mo, day)
                if d < today and not past:
                    d = date(today.year + 1, mo, day)
                elif d > today and past:
                    d = date(today.year - 1, mo, day)
        if d is None:
            m = re.search(r"\b(?:agle mahine|next month)\b.*?\b(\d{1,2})\b(?!\s*(?:baje|am|pm|:))", t) or \
                re.search(r"\b(\d{1,2})\s*tarikh\b.*\b(?:agle mahine|next month)\b", t)
            if m:
                d = _month_day(today, int(m.group(1)), 1)
            else:
                m = re.search(r"\b(\d{1,2})\s*tarikh\b", t) or re.search(r"\bon the (\d{1,2})\b", t)
                if m:
                    d = _next_month_day(today, int(m.group(1)))

    if hm is None and part is not None and (d is not None or repeat != "none"):
        hm = DAYPART_DEFAULT[part]
    if d is None and hm is not None:
        # Only a time: today if it is still ahead, else tomorrow.
        d = today if time(*hm) > now.time() else today + timedelta(days=1)
    if d is None and repeat == "daily":
        d = today

    if d is not None and past and hm is None and repeat == "none":
        return {"date_from": d.isoformat(), "date_to": d.isoformat()}  # looking back, a day is a one-day range
    if d is not None:
        out["date"] = d.isoformat()
    if hm is not None:
        out["time"] = f"{hm[0]:02d}:{hm[1]:02d}"
    if out or repeat != "none":
        out["repeat"] = repeat
    return out


LOOKS_BACK = {"search_notes", "delete_notes", "tag_notes"}


def main(argv):
    if len(argv) < 2:
        print(__doc__)
        return 2
    sys.stdout.reconfigure(encoding="utf-8")
    from score_assistant import check_field, extract_call, score_command, DATE_FIELDS  # same folder

    cases = json.load(open(argv[1], encoding="utf-8"))
    now = datetime.fromisoformat(cases["now"])
    dated = [c for c in cases["cases"] if any(f in DATE_FIELDS for f in c["expect"].get("fields", {}))]
    right = 0
    for c in dated:
        fields = c["expect"]["fields"]
        got = resolve(c["text"], now, past=c["expect"]["action"] in LOOKS_BACK)
        bad = [f for f in fields if f in DATE_FIELDS | {"repeat"} and not check_field(f, fields[f], got.get(f))]
        right += not bad
        if bad:
            print(f"  rules MISS {c['id']}: {c['text']} -> {got} failed={bad}")
    print(f"rules: dates, times and repeat right in {right}/{len(dated)} commands")

    by_id = {c["id"]: c for c in cases["cases"]}
    for path in argv[2:]:
        rows = [json.loads(line) for line in open(path, encoding="utf-8") if line.strip()]
        full = 0
        for r in rows:
            case = by_id[r["id"]]
            action, args = extract_call(r)
            args = dict(args or {})
            for f in DATE_FIELDS | {"repeat"}:
                args.pop(f, None)
            args.update(resolve(case["text"], now, past=(action or "") in LOOKS_BACK))
            patched = {"id": r["id"], "tool_calls": [{"name": action, "arguments": args}]} if action else r
            full += score_command(case, patched)["fields_ok"]
        print(f"{path}: action and every field right with the rules' dates: {full}/{len(rows)}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
