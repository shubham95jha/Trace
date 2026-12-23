#!/usr/bin/env python3
"""Capture test, last step (decisions 710-719): search ranks and Ask grades, per capture kind and question type.

    python scripts/capture-test/score.py <run-folder> [--ask ask-app.jsonl] [--labels labels.json] [--detail]

<run-folder> holds build.py's keys.json and testset.json, the bench's search.jsonl and (optionally) an asktest
output. Prints Markdown tables.

Search, per question that has search words and at least one expected NOTE:
  top 3 / top 10  some expected note is that high in what the notes screen shows (exact matches, then Related);
  keyword         ... in the keyword matches alone;   meaning   ... in the meaning matches alone (top 10).
  Questions whose answer is only in Tasks/reminders count when the "Tasks" group has it that high (decision 736).

Ask, per question: right = every key fact is in the shown answer, partly = some, wrong = none. Matching ignores
case, commas inside numbers and "Rs"; "December 26" also matches "26 dec". --labels overrides a grade by hand
({"c012": "right", …}), for answers the facts can't judge (a "no" that is right, a fact said in other words).
Standard library only.
"""
import argparse
import json
import re
import sys
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
MONTHS = ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"]
MONTH_RE = r"(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?"


def norm(text):
    t = re.sub(r"\brs\.?(?=\s|\d)", " ", text.lower().replace("₹", " "))
    t = re.sub(r"(?<=\d),(?=\d)", "", t)
    t = re.sub(r"\b" + MONTH_RE + r"\s+(\d{1,2})(?:st|nd|rd|th)?\b", r"\2 \1", t)   # "december 26" -> "26 dec"
    t = re.sub(r"\b(\d{1,2})(?:st|nd|rd|th)?\s+" + MONTH_RE, r"\1 \2", t)  # "26th december" -> "26 dec"
    return re.sub(r"\s+", " ", t)


def fact_found(fact, answer):
    a = norm(answer)
    return any(norm(alt).strip() in a for alt in fact.split("|"))


def grade(facts, answer):
    if not answer:
        return "wrong"
    found = sum(fact_found(f, answer) for f in facts)
    return "right" if found == len(facts) else "partly" if found else "wrong"


def rank(ids, wanted):
    ranks = [ids.index(w) + 1 for w in wanted if w in ids]
    return min(ranks) if ranks else None


def load_jsonl(path):
    return {r["id"]: r for r in (json.loads(l) for l in Path(path).read_text(encoding="utf-8").splitlines() if l.strip())}


def pct(n, d):
    return f"{n}/{d} ({round(100 * n / d)} %)" if d else "–"


def main(argv=None):
    p = argparse.ArgumentParser()
    p.add_argument("run")
    p.add_argument("--ask")
    p.add_argument("--labels")
    p.add_argument("--detail", action="store_true")
    a = p.parse_args(argv)
    run = Path(a.run)
    keys = json.loads((run / "keys.json").read_text(encoding="utf-8"))
    questions = json.loads((HERE / "questions.json").read_text(encoding="utf-8"))["questions"]
    search = load_jsonl(run / "search.jsonl") if (run / "search.jsonl").exists() else {}
    ask = load_jsonl(run / a.ask) if a.ask else {}
    labels = {k: v for k, v in json.loads(Path(a.labels).read_text(encoding="utf-8")).items() if not k.startswith("_")} if a.labels else {}

    rows = []
    for q in questions:
        kind = keys[q["expect"][0]]["kind"]  # the capture that holds the answer first
        notes = [keys[k]["id"] for k in q["expect"] if keys[k]["table"] == "notes"]
        row = {"id": q["id"], "kind": kind, "qtype": q["qtype"], "q": q["q"], "search": q.get("search")}
        if q.get("search"):
            s = search.get(q["id"])
            tasks = [keys[k]["id"] for k in q["expect"] if keys[k]["table"] == "tasks"]
            if not notes:
                # Found = in the "Tasks" group (decision 736); search.jsonl files from before it have none.
                row.update(shown=rank((s or {}).get("tasks", []), tasks), kw=None, mn=None, tasks_only=True)
            elif s:
                row.update(shown=rank(s["shown"], notes), kw=rank(s["keyword"], notes), mn=rank(s["meaning"], notes),
                           sim=max((v for v in s["best_similarity"].values() if v is not None), default=None))
        if q["id"] in ask:
            r = ask[q["id"]]
            shown = r.get("shown", "")
            row["answer"] = shown
            row["path"] = r.get("code") or ("gate" if r.get("gate") else "gemma")
            got = [src["noteId"] for src in r.get("sources", [])]
            row["retrieved"] = bool(set(notes) & set(got)) if notes else None
            row["grade"] = labels.get(q["id"], grade(q["facts"], shown))
            row["auto"] = grade(q["facts"], shown)
        rows.append(row)

    def search_table(group):
        out = [f"| {group} | questions | top 3 | top 10 | keyword alone (top 10) | meaning alone (top 3) | meaning alone (top 10) |",
               "|---|---|---|---|---|---|---|"]
        groups = defaultdict(list)
        for r in rows:
            if "shown" in r or r.get("tasks_only"):
                groups[r[group]].append(r)
        groups["all"] = [r for g in list(groups.values()) for r in g]
        for g, rs in groups.items():
            n = len(rs)
            t3 = sum(1 for r in rs if r.get("shown") and r["shown"] <= 3)
            t10 = sum(1 for r in rs if r.get("shown") and r["shown"] <= 10)
            kw = sum(1 for r in rs if r.get("kw") and r["kw"] <= 10)
            m3 = sum(1 for r in rs if r.get("mn") and r["mn"] <= 3)
            m10 = sum(1 for r in rs if r.get("mn") and r["mn"] <= 10)
            out.append(f"| {g} | {n} | {pct(t3, n)} | {pct(t10, n)} | {pct(kw, n)} | {pct(m3, n)} | {pct(m10, n)} |")
        return "\n".join(out)

    def ask_table(group):
        out = [f"| {group} | questions | right | partly | wrong | right note read |", "|---|---|---|---|---|---|"]
        groups = defaultdict(list)
        for r in rows:
            if "grade" in r:
                groups[r[group]].append(r)
        groups["all"] = [r for g in list(groups.values()) for r in g]
        for g, rs in groups.items():
            n = len(rs)
            c = {k: sum(1 for r in rs if r["grade"] == k) for k in ("right", "partly", "wrong")}
            withnotes = [r for r in rs if r["retrieved"] is not None]
            read = sum(1 for r in withnotes if r["retrieved"])
            out.append(f"| {g} | {n} | {c['right']} | {c['partly']} | {c['wrong']} | {pct(read, len(withnotes))} |")
        return "\n".join(out)

    print("## Search by capture kind\n\n" + search_table("kind") + "\n")
    print("## Search by question type\n\n" + search_table("qtype") + "\n")
    if ask:
        print("## Ask by capture kind\n\n" + ask_table("kind") + "\n")
        print("## Ask by question type\n\n" + ask_table("qtype") + "\n")
    if a.detail:
        print("## Every question\n\n| id | kind | type | search | shown / keyword / meaning rank | Ask | path | answer |\n|---|---|---|---|---|---|---|---|")
        for r in rows:
            ranks = (f"Tasks group {r['shown']}" if r.get("shown") else "not in Tasks group") if r.get("tasks_only") else (
                "/".join(str(r.get(k) or "–") for k in ("shown", "kw", "mn")) if "shown" in r else "")
            ans = (r.get("answer") or "").replace("\n", " ").replace("|", "/")[:160]
            g = r.get("grade", "")
            if g and r.get("auto") != g:
                g += " (by hand)"
            print(f"| {r['id']} | {r['kind']} | {r['qtype']} | {r.get('search') or ''} | {ranks} | {g} | {r.get('path', '')} | {ans} |")
    return 0


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())
