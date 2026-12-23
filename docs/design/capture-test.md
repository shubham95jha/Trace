# Capture test: does what you capture come back? (decisions 710–719, 23 Dec 2026)

**Question:** when you save something in Trace, can you get it back later, through search or through Ask? This
covers every way of capturing: typed notes with titles, notes with several images, screenshots, voice notes,
conversations, checklists, tasks and reminders.

**How it was measured:**
- An invented set of 59 captures (48 notes and 11 Tasks rows) and 102 questions about them, in `scripts/capture-test/`.
- The bench runs the app's own search and Ask code on the PC.
- Search was run twice: on the bare 48 notes, and with 150 everyday filler notes added (198 notes, "grown"). The
  grown set is about the size of the user's notes a few months from now.
- Ask ran on the grown set only, with Gemma 4 E2B. That takes about 20 minutes.
- Every Ask answer was checked against key facts, and I re-read all 102 answers. 6 grades were changed by hand;
  each one has its reason in `labels-grown.json`.

Note on the name: in the roadmap, item 1.2 "capture test" meant comparing microphones and phone positions for
recordings. This brief uses the name for something else: getting captures back through search and Ask. The
microphone comparison is still to do (decision 710).

## Results

### Search (grown set, 198 notes)
These 93 questions each have the words you'd type in the search box.
- **Top 3:** an expected note is in the first 3 results the notes screen shows (exact matches first, then
  "Related").
- **Keyword alone** and **meaning alone:** the same check on each half of the search, to see which half finds it.

| capture kind | questions | top 3 | top 10 | keyword alone (top 10) | meaning alone (top 3) | meaning alone (top 10) |
|---|---|---|---|---|---|---|
| typed | 26 | 24 (92 %) | 24 (92 %) | 18 (69 %) | 23 (88 %) | 23 (88 %) |
| images | 15 | 15 (100 %) | 15 (100 %) | 11 (73 %) | 12 (80 %) | 12 (80 %) |
| screenshot | 12 | 12 (100 %) | 12 (100 %) | 8 (67 %) | 9 (75 %) | 11 (92 %) |
| voice | 10 | 10 (100 %) | 10 (100 %) | 8 (80 %) | 10 (100 %) | 10 (100 %) |
| conversation | 16 | 16 (100 %) | 16 (100 %) | 16 (100 %) | 12 (75 %) | 13 (81 %) |
| checklist | 8 | 8 (100 %) | 8 (100 %) | 8 (100 %) | 7 (88 %) | 8 (100 %) |
| task | 3 | 1 (33 %) | 1 (33 %) | 0 | 1 (33 %) | 1 (33 %) |
| reminder | 3 | 0 | 0 | 0 | 0 | 0 |
| **all** | **93** | **86 (92 %)** | **86 (92 %)** | 69 (74 %) | 74 (80 %) | 78 (84 %) |

| question type | questions | top 3 | keyword alone (top 10) | meaning alone (top 3) |
|---|---|---|---|---|
| keyword | 32 | 32 (100 %) | 32 (100 %) | 26 (81 %) |
| title-only fact | 6 | 6 (100 %) | 5 (83 %) | 6 (100 %) |
| image-only fact | 13 | 13 (100 %) | 10 (77 %) | 11 (85 %) |
| meaning, English words for a note in other words | 7 | 7 (100 %) | 2 (29 %) | 7 (100 %) |
| meaning, Roman Hindi query | 6 | **4 (67 %)** | 0 | 4 (67 %) |
| meaning, Devanagari note or query | 6 | 6 (100 %) | 3 (50 %) | 5 (83 %) |
| who said what | 9 | 9 (100 %) | 9 (100 %) | 7 (78 %) |
| tasks / reminders | 6 | **1 (17 %)** | 0 | 1 (17 %) |

**Bare set (48 notes):** top 3 87 of 93 (94 %), top 10 88 of 93 (95 %), meaning alone top 3 82 of 93 (88 %). The
150 filler notes cost little in the final list. They cost more in meaning-alone ranks (88 % → 80 % in the top 3).

**What the misses are:**
- **Questions about notes: only 2 of 87 aren't in the top 3.** Both are Roman Hindi questions about an English
  note:
  - "Riya kamzor" for "weak in fractions" comes in at place 19;
  - "aadat kitab" for "Atomic Habits" comes in at place 23.
  - With no keyword match, they rank below filler notes that mention Riya or books.
- **Tasks and reminders: 5 of 6 never show.** Search only looks at notes. The one hit was the Shatabdi ticket
  screenshot, not the task.
- **Meaning-alone misses are mostly one-word searches** ("advisor", "breakfast", "nal", "Rao"). One word gives the
  meaning model too little to go on. The keyword half catches all of them, so you never notice.
- **Image text is found by meaning too** (11 of 13 image-only facts are in the meaning half's top 3). The fear
  that "image text is never found by meaning search" is not borne out: since decision 621 the image text is part
  of what gets turned into vectors.

### Ask (grown set, 102 questions)
**Right / partly / wrong** is graded on the answer shown to you. **Right note read** means Ask's sources included
an expected note (only for questions whose answer is in a note).

| capture kind | questions | right | partly | wrong | right note read |
|---|---|---|---|---|---|
| typed | 28 | 23 | 1 | 4 | 26/28 |
| images | 15 | 15 | 0 | 0 | 15/15 |
| screenshot | 15 | 15 | 0 | 0 | 15/15 |
| voice | 11 | 11 | 0 | 0 | 11/11 |
| conversation | 16 | 15 | 0 | 1 | 15/16 |
| checklist | 8 | **4** | **4** | 0 | 8/8 |
| task | 6 | **3** | 0 | **3** | 3/3 |
| reminder | 3 | **0** | 1 | **2** | – |
| **all** | **102** | **86 (84 %)** | **6** | **10** | 93/96 (97 %) |

| question type | questions | right | partly | wrong |
|---|---|---|---|---|
| keyword | 32 | 31 | 0 | 1 |
| title-only fact | 6 | 5 | 0 | 1 |
| image-only fact | 13 | 13 | 0 | 0 |
| meaning (English / Roman / Devanagari) | 7 / 6 / 6 | 6 / 5 / 6 | 0 | 1 / 1 / 0 |
| who said what | 9 | 8 | 0 | 1 |
| checklist | 8 | 4 | 4 | 0 |
| tasks / reminders | 6 / 3 | 3 / 0 | 0 / 1 | 3 / 2 |
| sum / count / date | 2 / 2 / 2 | 1 / 2 / 2 | 1 / 0 / 0 | 0 |

**The 16 answers that weren't right:**

| why | questions |
|---|---|
| The answer is only in Tasks, which Ask reads only for "tasks for &lt;day&gt;" questions | cake for Riya (gave the bakery), "did I book the Shatabdi tickets" ("couldn't find"), the reminders to call Karan and for the passport papers, "what do I return to Vikas", the dance-class reminder (gave the class time instead; graded partly) |
| Gemma ignores the ticks in a checklist | Goa packing and books to read: ticked items are given as still to do. Grocery: eggs, which is ticked, is listed. Year-end to-dos: the items come out jumbled. |
| A code answer misfires | "Goa wale hotel ka kharcha kitna hai" → "Total ₹9,000" from the **Jaipur offsite** note, because the sum code matched "hotel" alone. "Electricity in November" → nothing found, because "in November" became a filter for notes *made* in November and the bill note was made on 16 Dec. "Electricity aur water bill milake" gave both amounts but no total: "milake" isn't a sum word. |
| Gemma had the right note and said "couldn't find" | "budget for Papa's gift" (the note says "Budget around 15k"); "Mom's diabetes medicine" (the note says "Mummy … Sugar: Glycomet") |
| Retrieval missed | "aadat wali kitab" (Atomic Habits): the same Roman Hindi miss as in search |

**Your own 👎 ratings** (private: `local-audio/capture-test-2026-12-23/`): the two pulls hold 3 ratings and 2 👎.
Only one 👎 has a right answer typed in, so the set is 1 question. It is a question about yourself, and in your
notes you only ever appear as "Me". It is still wrong on today's code, run against the newest Trace dev backup (23 Dec 00:19).
Four of the six notes Ask read when you rated it have since been deleted. One question can't be a measure. It points
at the memory profile (a note about yourself, approved by you), not at retrieval.

## Top 3 weaknesses, with a proposed fix each (all three built since: decisions 730–739, `ask.md`)

### 1. Tasks and reminders are invisible to search and to most Ask questions
- **The numbers:** 5 of 6 task/reminder searches fail, and Ask gets 3 of 9 task/reminder questions right. All 3
  right ones are "tasks for &lt;day&gt;".
- **Why:** since DB v15, a task lives in its own table. Search reads only notes. Ask sees Tasks only through
  TaskLists' "tasks for a day" answer. A reminder has no text of its own, only a time on a task.
- **Proposed fix, pure code, no model:**
  - **Ask:** add matching Tasks as one more source in retrieval. A task matches when its title shares a keyword
    with the question, or is close in meaning; embedding titles is cheap. The source reads like
    "Task: Buy cake for Riya · due 3 Jan · open" or "Reminder: Call Karan · 27 Dec 7 pm · open".
  - **Search:** show matching tasks as a small "Tasks" group above the notes.
- **Bench check:** the 9 task and reminder questions here should go from 3 to 8 or more right, with no other
  answer changing.

### 2. Gemma doesn't understand checklist ticks
- **The numbers:** 4 of 8 checklist answers are only partly right.
- **Why:** Gemma reads "[x] sunscreen" and "[ ] swimsuit" as the same kind of item. The TaskLists code answer gets
  "aaj ke kaam" right, because code reads the boxes.
- **Proposed fix, two steps:**
  1. **Change what Gemma reads.** Before Gemma reads a note, turn "[x] item" into "item (done)" and "[ ] item" into
     "item (not done)". This changes only the prompt, never the note.
  2. **Answer in code.** Questions like "what's left / kya baaki hai on &lt;list&gt;" go to the TaskLists code, which
     lists the open lines of the checklist whose title matches.
- **Bench check:** 8 of 8 checklist answers right.

### 3. The code answers sometimes fire on the wrong question
- **What goes wrong, three ways:**
  - **The sum code takes over a "how much does X cost" question.** It then adds up a different note whose only
    shared word is "hotel". This is the worst kind of miss: a confident, wrong total.
  - **"In November" is read as "notes made in November",** even when it describes the thing (a November bill).
  - **"Milake" isn't a sum word,** so "add these up" goes to Gemma, which doesn't add.
- **Proposed fix, three rules:**
  - **Sum:** add up only when every topic word of the question is in the money line's note ("goa" must match). If
    not, let Gemma answer.
  - **Month filter:** apply it only to count and list questions, or when the question says made, saved, recorded
    or likha. Otherwise pass the month to retrieval as a keyword.
  - **Sum words:** add milake, mila ke, jod ke, kul, together and combined.
- **Bench check:** the Goa hotel and electricity-in-November questions become right, and so does the ask-lab
  45-question set. Re-run the 29/6/10 baseline (decision 590) to see that nothing else moves.

**Next in line, not in the top 3:**
- **Roman Hindi questions about English notes** (2 search misses, 1 Ask miss). A fix could romanise-and-translate a
  few common words ("kamzor" → weak) before embedding, or add the question's English keywords. This needs care:
  wrong guesses add noise.
- **Gemma saying "couldn't find" with the right note in front of it** (2). This is a prompt matter; measure
  E4B / prompt variants on just these questions.

## What changed in the bench (and why it matters for the real-data runs)
- **Decision 713:** `asktest` ignored note titles and the Tasks table, though the app reads both since DB v14/v15.
  It now builds `textWithImage` and `searchableText` exactly as `Note.kt` does, and passes Tasks to `CodeAnswers`.
  `export_db.py` now exports `title` and `tasks`.
  - Your current DB copy has 0 titles and 0 tasks, so the 45-question baseline isn't affected yet.
  - The vector check on the 23 Dec backup still gives a cosine of 0.9992 between the PC's and the phone's vectors.
- **Decision 714:** `asktest` accepts a test set with no top-level "now". Sets made by `feedback_to_testset.py`
  have none, so the 👎 path had never actually run before.
