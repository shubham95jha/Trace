# Making Trace 100x better: the plan (22 Dec 2026)

**Honest framing.** No single feature makes Trace 100x better. What would feel like 100x is an app you **trust to
remember**: you capture without thinking, and every answer is right and instant. Today Trace is useful sometimes.
Four loops multiply each other, so a 2–3x gain in each compounds:

**hear → understand → answer → surface**

Today the weakest link is "hear":
- roughly 1 word in 4 is wrong on real family conversations (26.9% WER on the user's corrected lines);
- every later step inherits those errors: open loops 14/33 right, Ask misses caused by transcripts.

## Where we stand (measured)
| Loop | Today | Evidence |
|---|---|---|
| Hear | 26.9–34.6% WER on Hindi conversations | eval 500–509 |
| Hear: dead ends | denoisers, loudness and cutting tweaks, Nemotron 3.5, Hinglish Swift | 500–509, 509 update |
| Understand | summaries good; suggested reminders 8/9 right; open loops 14/33 (failed) | 481 |
| Answer | Ask 31/45 right (from 22); task questions 9/9; general facts 14/18, 2 confidently wrong | 520–566, 490s |
| Answer: dead ends | Gemma 4 E4B (same score, 2–3x slower), piece-picking variants | 499, 528, 530 |
| Foundation | crash fixes 550–556; backups on; error log | 450s, 550s |

## The plan, in order

### 1. Hear better (biggest multiplier)
1. **Unsure words**, in progress (540s). The corrections the user makes are the fuel for everything below, so
   correcting faster matters most.
2. **Capture test, no code.**
   - Compare the phone in the middle, the phone near the quiet speakers, and a cheap wired or USB-C clip-on mic, on
     the same eval.
   - Errors cluster in quiet, short turns, and they fail on signal-to-noise, not loudness.
   - Better audio is the only lever left that no model change can replace.
   - In the app: a one-line placement tip when a recording starts.
3. **Fine-tune IndicConformer on the user's corrections**, once there are about 2 hours of corrected audio. The lab
   estimates a 2–6 point gain.
   - The trainable model needs a login and licence click that only the user can do.
   - Unsure words plus "correct only the marked words" keeps the cost of the 2 hours down.
4. **A watch list:** re-run the eval on each new open Hindi speech model; the eval makes that about an hour of work.

### 2. Understand: turn raw capture into clean memory (new)
1. **Memory cards, made at night while charging.**
   - For each typed note and each corrected conversation, extract people, dates, amounts, tasks and decisions.
   - Each card links to its source line, and the user can fix one with a tap.
   - Ask reads the cards first: Gemma E2B reads clean summaries well and raw Hinglish transcript badly (491).
   - **Measure first.** Never build cards from uncorrected conversations; that is exactly where open loops failed.
   - **Measured 22 Dec (Decisions 590–592): failed, not built.** Ask got worse (29 right → 26 with cards added, 28
     with cards first), and 16 % of cards were wrong (typed notes 12 %, corrected conversations 30 %). Retry only
     with a bigger model (E4B) or after fine-tuning.
2. **Tasks → checklist suggestions** in typed notes (the user's request, 16 Dec).
3. **Speaker names everywhere:** people pages exist (v12). Use the names in Ask prompts, then re-run the bench with
   named speakers.

### 3. Answer better
1. **👍 / 👎 on every Ask and General-chat answer**, kept private.
   - Each 👎, plus the right answer if the user types it, becomes a new bench question automatically.
   - Grow the bench from 45 to about 100 real questions. This turns daily use into test data.
2. **Ask target: 40/45** through the cards (2.1), names in lines (2.3) and follow-up questions in Ask.
3. **General chat**, in progress (570s). Later, **actions** (reminders, lists): Gemma's tool calls were measured right
   38/40, with dates parsed by code (37/40). Every action shows a confirm card with Undo.

### 4. Surface: Trace comes to you
1. **A morning card:** today's tasks (from 560s), reminders due, "on this day".
2. **Notification triage** (the user's request, 17 Dec): every so often, Gemma sorts the watcher's waiting items into
   "for you" and "just chat". Measure it on real items first.

### 5. Trust and foundation
- **Error log** read at every plug-in; the target is zero crashes per week.
- **One app:** upgrade the real Trace from its 5 Dec build (MY-TASKS item 13, still open), so daily notes live in the
  release build with automatic backups.

## Not doing (and why)
- **A bigger model (E4B):** no gain (499).
- **More denoisers or processing tweaks:** measured worse (500–509).
- **Cloud anything:** no INTERNET, by design.
- **Knowledge graph, flashcards, the rest of Decision 480's cut list.**
- **Open loops from raw conversations:** failed (481). It only comes back via cards from corrected text.

## What the user provides
1. **Corrected conversations:** the fuel for 1.3 and 2.1. Unsure words makes this faster.
2. **👍 / 👎 on answers:** after 3.1 lands.
3. **Optional: a ₹300–1,500 clip-on mic** for the capture test (1.2).
4. **The login and licence click** for the trainable model, when fine-tuning is ready (1.3).
5. **The go-ahead for the real-Trace upgrade** (5).

## Added 22 Dec from the user's feature list (user: "go ahead")
- **Unified timeline (build now):** one date-ordered view of notes, conversations, screenshots, reminders, ticked
  tasks and corrections, with filters (person, date, type). No AI, so nothing in it can be wrong.
- **Memory profile, approve-first:** Trace proposes a memory (fact, preference, goal, person detail) only from typed
  notes and corrected lines; the user approves or dismisses; each memory links to its source and is never merged
  into the note. Kept separate from notes; newer facts flag older ones instead of rewriting them. Ask reads approved
  memories first. The memory-cards measurement (590–592) says about 1 in 6 proposals would be wrong today, so it
  starts only from typed notes, the user approves every one, and it waits until the timeline and the new look have
  settled.
- **"Waiting for" commitments:** after the memory profile, as one of its kinds (who, what, by when, source line).
- **Later / no:** people intelligence (needs named speakers plus commitments), chapters (feasible), decisions and
  "what changed" from raw Hinglish (too unreliable today), knowledge graph (no, Decision 480).

## Order for the next two to three weeks (updated 23 Dec)
Done:
- General chat, 👍 / 👎 ratings, unified timeline, new look.
- Capture test, meaning "does a saved note come back?" (710-719), and its fixes (730-739).
- Tasks → checklists, plus tasks as their own thing (660-679, 720-727). Morning card (700-709).
- Notification AI filter (680-689), off by default.
- Unsure words: merged with the switch off, waiting for the phone test.

In progress, overnight 23-24 Dec:
1. Ask: the misses on the user's real questions (740-759).
2. Approve-first memory profile from typed notes, measured first (760-779).
3. Hindi decoding with the user's own words, measured first (780-799).

After that:
4. The microphone and phone-placement test from 1.2 above. The capture test that was done is a different one.
5. "Waiting for", if the memory profile works.
6. Fine-tuning, once about 2 h of corrections exist.

Each step is kept only if its bench says it helps and nothing that was right breaks.
