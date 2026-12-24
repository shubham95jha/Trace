# For the lead chat (the coordinator)

The lead chat merges, installs, plans and starts sessions. Other chats don't need this file.

## Merging a side session
1. Read its report and `git diff main...<branch> --stat`. Look closely at anything in `data/`, `backup/`, `lock/` and the
   manifest.
2. Merge on main, one branch at a time. A conflict in `docs/DECISIONS-INDEX.md`: run `scripts/decision-index.sh`. A conflict in
   `docs/DECISIONS.md`: keep both blocks.
3. Run the full check (`CLAUDE.md`, "Before you commit code") `python scripts/check-shrunk.py` (808) and `python scripts/check-docs.py`.
4. Run `scripts/decision-index.sh`, update `docs/STATUS.md` (replace lines, don't add a log), commit.
5. Push main and unfinished branches only, never `push --all`. Delete a branch on GitHub once it's merged.

**Did the map change too?** If a session changed how something works and its `docs/map/` file didn't change, ask it for the line
or write it yourself. That is what keeps new chats cheap.

## Starting a session
At most 4 chats work at once. A brief of about 15 lines is enough, because `CLAUDE.md` loads by itself:
```
Goal: <what and why, in 2–3 sentences; the user's own words if it's their request>
Read: docs/map/<area>.md. Not STATUS.md or DECISIONS.md, except decisions <numbers>.
Start in: <files and functions>
Already ruled out: <what was tried, with decision numbers>
Bar: <what must be better, by how much, on which test set>, written down before measuring
Decisions: <range>. Schema: no | yes, you own version <N>. Phone: no | yes, rules in docs/PHONE.md
Done means: tests green, map updated, committed on your branch; report branch, hash, result, open phone checks
```
- Don't paste history or design docs into a brief. Name the section.
- Only one session owns the schema at a time. Give each session its own range of decision numbers, and put it under "On
  branches" in STATUS.md with its full branch name and what it changes. Chats the user opens look there for overlaps.
- Two sessions never work on the same files.

## Night routine (the review inbox)
Trace dev is also the user's inbox. Notes tagged `#review` (answer "OK" / "change: …"), `#task` (minutes and where), `#result` and
`#correct mm:ss–mm:ss`. When the user says "plugged in":
1. `python scripts/review-sync.py pull <out.json>` (also copies the error log and the 👍/👎 ratings). Act on the answers, fix
   what `errors.txt` shows, `clear` the notes that are done, then `push` the next batch: at most about 8 reviews a night, phone
   tests as 10-minute missions. Batches are written in `local-audio/review-outbox/<date>/`.
2. Install the newest Trace dev the safe way (`docs/PHONE.md`) and check it.
3. Put results back as `#result` notes by morning.

In notes and in chat: call a note by its title and write "Decision 101", never "note 95" or "#101".

## Files only the lead chat keeps (not in git)
- `MY-TASKS.md`: what only the user can do. Update it on every message and every session's report. Read it again before
  editing: other chats edit it too.
- `NIGHT-PLAN.md`: the running log of nights. Long; read only its end.
- A new lead chat starts from `docs/STATUS.md`, `MY-TASKS.md` and the last lines of `NIGHT-PLAN.md`. Not from old chats.

## Keeping the docs small
STATUS.md at most 5 KB, each map at most 5 KB, `CLAUDE.md` at most 8 KB. When STATUS.md grows, delete what's finished: git and the
decisions remember it. Finished investigations belong in `docs/DECISIONS.md`, one line in the map's "Dead ends".
