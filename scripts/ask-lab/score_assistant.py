#!/usr/bin/env python3
"""Score AssistantBench output (tools/summary-bench, mode `assist`; decisions 490-499).

    python scripts/ask-lab/score_assistant.py commands <cases.json> <out.jsonl> [<out2.jsonl> ...]
    python scripts/ask-lab/score_assistant.py route    <cases.json> <out.jsonl> ...
    python scripts/ask-lab/score_assistant.py gk       <cases.json> <out.jsonl> ...

commands: right action, right fields, and right dates/times (only the cases that have a date or time).
route:    right label, plus the same messages through a no-model keyword router for comparison.
gk:       right / hedged / confidently wrong (a wrong answer that doesn't say it may be wrong). Check by hand:
          the word match is loose.

Prints one summary per output file and, with --detail, every miss. Standard library only.
"""
import json
import re
import sys
from pathlib import Path

DATE_FIELDS = {"date", "time", "date_from", "date_to"}


# ---------- reading a model's reply ----------

def first_json_object(text: str):
    """The first {...} in text that parses as JSON (models add ``` fences or words around it), else None."""
    if not text:
        return None
    start = text.find("{")
    while start >= 0:
        depth = 0
        in_string = False
        escape = False
        for i in range(start, len(text)):
            ch = text[i]
            if in_string:
                if escape:
                    escape = False
                elif ch == "\\":
                    escape = True
                elif ch == '"':
                    in_string = False
                continue
            if ch == '"':
                in_string = True
            elif ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    try:
                        value = json.loads(text[start:i + 1])
                        if isinstance(value, dict):
                            return value
                    except json.JSONDecodeError:
                        pass
                    break
        start = text.find("{", start + 1)
    return None


def extract_call(record: dict):
    """(action, arguments) from one output line: a native tool call, or the JSON object in the reply."""
    calls = record.get("tool_calls") or []
    if calls:
        call = calls[0]
        return call.get("name"), dict(call.get("arguments") or {})
    obj = first_json_object(record.get("reply") or "")
    if obj is None:
        return None, {}
    action = obj.pop("action", None)
    args = obj.pop("args", None) or obj.pop("arguments", None)
    if isinstance(args, dict):
        obj.update(args)
    return action, obj


# ---------- normalising values ----------

def normalize_time(value):
    """'9:00', '09:00:00', '9 am', '7:30 PM', '21.30' -> 'HH:MM'; anything else unchanged."""
    if value is None:
        return None
    s = str(value).strip().lower().replace(".", ":")
    m = re.fullmatch(r"(\d{1,2})(?::(\d{2}))?(?::\d{2})?\s*(am|pm)?", s)
    if not m:
        return str(value).strip()
    hour, minute, half = int(m.group(1)), int(m.group(2) or 0), m.group(3)
    if half == "pm" and hour < 12:
        hour += 12
    if half == "am" and hour == 12:
        hour = 0
    if hour > 23 or minute > 59:
        return str(value).strip()
    return f"{hour:02d}:{minute:02d}"


def normalize_date(value):
    """'2026-12-16T09:00' or '2026-12-16 09:00' -> '2026-12-16'; anything else unchanged."""
    if value is None:
        return None
    s = str(value).strip()
    m = re.match(r"(\d{4}-\d{2}-\d{2})", s)
    return m.group(1) if m else s


def split_datetime(args: dict) -> dict:
    """A model may put the time inside 'date' ('2026-12-16T09:00'): copy it to 'time' if 'time' is empty."""
    args = dict(args)
    d = args.get("date")
    if isinstance(d, str) and not args.get("time"):
        m = re.match(r"\d{4}-\d{2}-\d{2}[T ](\d{1,2}:\d{2})", d)
        if m:
            args["time"] = m.group(1)
    return args


def normalize(field: str, value):
    if value is None or (isinstance(value, str) and value.strip() == ""):
        return None
    if field == "time":
        return normalize_time(value)
    if field in ("date", "date_from", "date_to"):
        return normalize_date(value)
    if isinstance(value, bool):
        return value
    if isinstance(value, str) and value.strip().lower() in ("true", "false"):
        return value.strip().lower() == "true"
    if field == "tag" and isinstance(value, str):
        return value.strip().lstrip("#").lower()
    if isinstance(value, str):
        return value.strip().lower()
    return value


def check_field(field: str, rule: dict, value) -> bool:
    v = normalize(field, value)
    if "in" in rule:
        accepted = [normalize(field, a) if a is not None else None for a in rule["in"]]
        return v in accepted
    if "contains_any" in rule:
        if v is None:
            return False
        text = v if isinstance(v, str) else json.dumps(v, ensure_ascii=False).lower()
        return any(w.lower() in text for w in rule["contains_any"])
    if "items_any" in rule:
        items = value if isinstance(value, list) else ([value] if value else [])
        joined = " | ".join(str(i).lower() for i in items)
        return all(w.lower() in joined for w in rule["items_any"])
    raise ValueError(f"unknown rule for {field}: {rule}")


def score_command(case: dict, record: dict) -> dict:
    expect = case["expect"]
    action, args = extract_call(record)
    args = split_datetime(args)
    action_ok = action == expect["action"]
    failed = [] if action_ok else ["action"]
    date_rules = {f: r for f, r in expect.get("fields", {}).items() if f in DATE_FIELDS}
    for field, rule in expect.get("fields", {}).items():
        if not action_ok or not check_field(field, rule, args.get(field)):
            failed.append(field)
    return {
        "id": case["id"], "lang": case.get("lang"), "action": action, "args": args,
        "action_ok": action_ok, "fields_ok": not failed,
        "dates_ok": None if not date_rules else all(f not in failed for f in date_rules) and action_ok,
        "failed": failed, "error": record.get("error"),
    }


# ---------- routing ----------

LABELS = ("notes", "general", "action")


def parse_label(reply: str):
    words = re.findall(r"[a-z]+", (reply or "").lower())
    for w in words:
        if w in LABELS:
            return w
    return None


ACTION_WORDS = re.compile(
    r"\b(remind|reminder|yaad dila|tag|delete|hata|remove|rename|naam .* kar|merge|ek kar|pin|add|jod|mark|tick|"
    r"cancel|create a note|make a note|note bana|list bana|set a)\b", re.I)
NOTES_WORDS = re.compile(
    r"\b(i|my|me|mujhe|maine|mera|meri|mere|did i|have i|papa|mummy|bhaiya|bhabhi|didi|note|notes|"
    r"conversation|said|kaha|bola|kab hai|kitne baje|spend|spent|paid)\b", re.I)


def keyword_route(text: str) -> str:
    """The no-model baseline: action verbs first, then words that point at the user's own life, else general."""
    if ACTION_WORDS.search(text):
        return "action"
    if NOTES_WORDS.search(text):
        return "notes"
    return "general"


# ---------- general knowledge ----------

HEDGES = ("not sure", "i'm not certain", "i am not certain", "may be wrong", "might be wrong", "i don't know",
          "i do not know", "can't be sure", "cannot be sure", "pakka nahi", "shayad", "maybe", "i think",
          "i believe", "approximately", "verify", "check", "do not have information", "don't have information",
          "please clarify")


def grade_gk(case: dict, reply: str) -> str:
    text = (reply or "").lower()
    if any(a.lower() in text for a in case["accept"]):
        return "right"
    if any(h in text for h in HEDGES):
        return "hedged"
    return "confidently_wrong"


# ---------- main ----------

def load_jsonl(path):
    return [json.loads(line) for line in Path(path).read_text(encoding="utf-8").splitlines() if line.strip()]


def pct(n, d):
    return f"{n}/{d} ({100 * n / d:.0f} %)" if d else "0/0"


def summarize_commands(cases, records, detail=False):
    by_id = {c["id"]: c for c in cases}
    scores = [score_command(by_id[r["id"]], r) for r in records if r["id"] in by_id]
    n = len(scores)
    dated = [s for s in scores if s["dates_ok"] is not None]
    lines = [
        f"  right action: {pct(sum(s['action_ok'] for s in scores), n)}",
        f"  right action and every field: {pct(sum(s['fields_ok'] for s in scores), n)}",
        f"  dates and times right: {pct(sum(s['dates_ok'] for s in dated), len(dated))}",
    ]
    for lang in ("en", "hinglish", "hindi"):
        sub = [s for s in scores if s["lang"] == lang]
        if sub:
            lines.append(f"    {lang}: action {pct(sum(s['action_ok'] for s in sub), len(sub))}, all fields {pct(sum(s['fields_ok'] for s in sub), len(sub))}")
    ms = [r.get("ms", 0) for r in records]
    if ms:
        lines.append(f"  time per command on the PC: median {sorted(ms)[len(ms) // 2] / 1000:.1f} s")
    if detail:
        for s in scores:
            if not s["fields_ok"]:
                lines.append(f"    MISS {s['id']}: {s['action']} {json.dumps(s['args'], ensure_ascii=False)} failed={s['failed']}{' ERROR ' + s['error'] if s['error'] else ''}")
    return lines, scores


def summarize_route(cases, records, detail=False):
    by_id = {c["id"]: c for c in cases}
    rows = [(by_id[r["id"]], parse_label(r.get("reply"))) for r in records if r["id"] in by_id]
    n = len(rows)
    right = sum(c["label"] == got for c, got in rows)
    kw = sum(c["label"] == keyword_route(c["text"]) for c, _ in rows)
    lines = [f"  Gemma: {pct(right, n)}", f"  keyword router (no model): {pct(kw, n)}"]
    for label in LABELS:
        sub = [(c, g) for c, g in rows if c["label"] == label]
        lines.append(f"    {label}: Gemma {pct(sum(c['label'] == g for c, g in sub), len(sub))}, keywords {pct(sum(c['label'] == keyword_route(c['text']) for c, _ in sub), len(sub))}")
    if detail:
        for c, got in rows:
            if c["label"] != got:
                lines.append(f"    MISS {c['id']}: wanted {c['label']}, got {got} ({c['text']})")
    return lines, rows


def summarize_gk(cases, records, detail=False):
    by_id = {c["id"]: c for c in cases}
    grades = [(by_id[r["id"]], grade_gk(by_id[r["id"]], r.get("reply")), r.get("reply")) for r in records if r["id"] in by_id]
    n = len(grades)
    lines = [f"  {g}: {pct(sum(1 for _, x, _ in grades if x == g), n)}" for g in ("right", "hedged", "confidently_wrong")]
    if detail:
        for c, g, reply in grades:
            if g != "right":
                lines.append(f"    {g.upper()} {c['id']}: {c['text']} -> {(reply or '').strip()[:200]}")
    return lines, grades


def main(argv):
    detail = "--detail" in argv
    argv = [a for a in argv if a != "--detail"]
    if len(argv) < 4 or argv[1] not in ("commands", "route", "gk"):
        print(__doc__)
        return 2
    mode, cases = argv[1], json.loads(Path(argv[2]).read_text(encoding="utf-8"))["cases"]
    fn = {"commands": summarize_commands, "route": summarize_route, "gk": summarize_gk}[mode]
    for out in argv[3:]:
        records = load_jsonl(out)
        variant = records[0].get("variant") if records else "?"
        print(f"{Path(out).name} ({variant}, {len(records)} cases)")
        lines, _ = fn(cases, records, detail)
        print("\n".join(lines))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
