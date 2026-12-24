# Tasks, reminders and notes as three different things

Design for the user's request of 22 Dec: *"i need Trace to treat notes, tasks, reminders differently. a note can
have a reminder and a task can have a reminder. i should be able to create tasks from note and separately as well.
i should be able to navigate to task differently as well. plan to add tasks in widget also."* Plus the 16 Dec ask:
*"a feature that detects tasks like these and suggests to convert them into checklist items"* (typed lists such as
"task for tomorrow * get external drive * …").

**Status: both phases are built** (23 Dec, database version 15). How tasks work today: `docs/map/tasks.md`. Section 1
describes the app before this. Decisions 660–679 (all "decided while you were away; review"), polish in 720–727.

---

## 1. How it works today (what this builds on)

| Piece | Where | How it works | Kept where |
|---|---|---|---|
| Checklists (332–334) | `checklist/Checklist.kt` | Lines starting `[ ] ` / `[x] ` in a note's plain text. Tap a box while reading to tick it. ☑ button and Enter-continues-list in the editor. | Inside the note text |
| Tick times (604) | `timeline/TickLog.kt` | A tap on a box records *when* it was ticked, for the Timeline. | JSON in SharedPreferences, max 1000, not backed up |
| Reminders (310–314) | `reminders/` | ⋮ → Remind me on a note. One per note. WorkManager job `reminder-<noteId>`. Title-only notification, opens the note through the app lock. | JSON in SharedPreferences, **not backed up** (311) |
| "Task found" banner (314) | `ReminderUi.kt`, `TaskFinder.kt` | A note line that reads like a to-do (watcher rules) → "Task found: … Add reminder?" | — |
| Ask "tasks for today" (560–563) | `ai/ask/TaskLists.kt` | Code, not Gemma, finds the newest checklist or "task for tomorrow" list and answers from its open lines. | Reads notes |
| Timeline (600–607) | `timeline/` | Notes + reminders set/rung + ticks + corrections, one list by day. | Reads all of the above |
| Widget (410–417) | `shortcuts/QuickCaptureWidget.kt` | Classic RemoteViews widget: Note and Voice buttons; two newest titles only while the app lock is off. | — |
| Backup | `backup/Backups.kt` | Copies whole tables generically (`notes`, segments, fixes, corrections, people, speakers, bookmarks). A restore only ever *adds*. | Encrypted zip |

So today a "task" is just a line in a note, and a reminder belongs to a note. That's why tasks feel the same as
notes: there is nothing else.

---

## 2. Data: a `tasks` table (decision 660)

**Recommendation:** tasks get their own table in v15. Columns:

| Column | Type | Meaning |
|---|---|---|
| `id` | INTEGER PK | |
| `title` | TEXT not null | "Get external drive" |
| `done` | INTEGER 0/1 | |
| `doneAt` | INTEGER, null | When it was ticked: the Timeline gets real times without TickLog |
| `dueDay` | TEXT, null | "2026-12-23": a **day**, not a time (decision 676) |
| `remindAt` | INTEGER, null | The task's reminder, ms since 1970 (decision 661) |
| `noteId` | INTEGER, null | The note it came from, if any (decision 675: no foreign key) |
| `noteCreatedAt` | INTEGER, null | That note's creation time: checks it is still the same note after a restore, like reminders do |
| `lineText` | TEXT, null | The checklist line's words when it was linked, to find the line again (decision 663) |
| `createdAt`, `updatedAt` | INTEGER | |
| `position` | INTEGER | Manual order inside a day (drag later; for now creation order) |

Indexes on `done, dueDay` (the Tasks screen and widget) and on `noteId` (a note's linked tasks).

**Options compared**

- **A. Own table (chosen).** Tasks can exist without a note, have a due day, a reminder, a done time. Ask, the
  widget and the Timeline read one clean list. Cost: a schema change and a Room migration.
- **B. Keep tasks as checklist lines and add hidden metadata** (e.g. `[ ] milk ⟨due 23 Dec⟩`). No schema change,
  but every note would grow invisible-ish codes that show up in Share, export, search and Ask. Standalone tasks
  would need a hidden "task note". Rejected: it pollutes the plain text you wrote.
- **C. A "task" note type** (a note whose type is TASK). Reuses the notes table, but a task would then appear in
  the notes list, search results, Related, Ask's note search and backups' note matching, which is exactly the
  "treat them differently" problem.

**Why no foreign key on `noteId`** (675): deleting a note has an Undo that puts it back. With a real foreign key
and `ON DELETE SET NULL` the link would be lost even after Undo. Without one, the task keeps `noteId +
noteCreatedAt`; if that note is gone the task simply shows "from a deleted note" and keeps working. Same trick
the reminder store already uses.

## 3. Reminders on notes *and* tasks (decision 661)

- **Notes keep today's reminders unchanged** (one per note, JSON store, decision 311).
- **A task's reminder is a column on the task** (`remindAt`), so it is backed up and restored with the task. Its
  WorkManager job is `task-reminder-<taskId>`.
- The notification for a task has a **Done** button (ticks the task without opening Trace) and, on Android 12+,
  `setAuthenticationRequired(true)` so Done from the lock screen first asks for the fingerprint. Text: the task
  title only, hidden on a private lock screen (same rule as 312).
- Setting a reminder on a task with no due day sets the due day to the reminder's day.
- **Over:** one shared `reminders` table for both. Cleaner on paper, but it moves the existing note reminders
  into the database for no visible gain and would make old reminders a migration job. **Revisit if** note
  reminders also need to be backed up.

## 4. Existing checklist lines: keep them, link on request (decisions 662–663)

The user's real notes contain checklists. Three options:

| Option | What happens | Verdict |
|---|---|---|
| **Migrate** every `[ ]` line into a task and remove it from the note | Notes change by themselves; Ask's list answers (560) lose their source; grocery lists become 30 tasks | No: surprising and destructive |
| **Mirror** every checklist line as a task automatically | Two copies always in sync; every shopping list floods the Tasks screen; editing a line = renaming a task | No: noisy, and sync bugs would touch real notes |
| **Keep lines; "Make task" links one** (chosen) | Notes stay exactly as written. You choose which lines become tasks. The line and task stay ticked together. | Least surprising |

**Sync rule (663):**
- Tick the line in the note → its linked task is done (and the other way round: ticking the task ticks the line,
  using the same `Checklist.toggle` and TickLog as a tap).
- A line is found by its words (`lineText`) in note `noteId`. Character positions aren't stored because they
  move as soon as you type above the line.
- If you edit the line's words, the link is "loose": the task shows "line changed in the note" and ticking it
  only ticks the task. Making the task again re-links it. (Fuzzy re-matching: later, only if this happens a lot.)
- Deleting the line or the note never deletes the task.
- Plain (non-checklist) lines can also become tasks; then there's no box to keep in sync, just a link back.

**Bridge for lists you already have (667):** the Tasks screen has a small **"In your notes"** section listing open
boxes from task-list notes of the last 14 days (the same parser as Ask, 562), not yet linked. Each has "Make task".
Read-only otherwise. This makes the Tasks screen useful on day one without moving anything.

## 5. Creating tasks (decisions 664–665)

1. **Standalone:** the "+" menu on Home gets **Task** (next to Text note, Voice note, Conversation, Screenshot).
   It opens a small sheet: title, then optional chips *Today · Tomorrow · Pick day* and *Remind me*. The Tasks
   screen has the same "Add task" field at the top.
2. **From a note line:** while reading a note, long-press a line → **Make task** (title = the line's words without
   the box/bullet; due day from the list's day, e.g. "task for tomorrow" → tomorrow, using `TaskLists.dayOf`).
   A small ✓-link mark appears after the line while reading (not in the text).
3. **From a whole list:** a checklist note shows "Make tasks from this list (5 open)" in ⋮. Already-linked lines are
   skipped, so it's safe to press twice.
4. **"Task found" banner (314)** gets a second button: *Make task* next to *Remind me*.
5. **Detection → checklist (665, built in phase 1, see §11):** a typed list like
   `task for tomorrow * get external drive * call bank` shows
   "This looks like a list of 2 tasks · **Make checklist** · Not now". Make checklist turns the lines into `[ ]` boxes
   (one per line). In phase 2 the banner gains "and make tasks" once tasks exist.

Not chosen: Gemma creating tasks from conversations automatically. Decision 380's "suggested reminders" stay
suggestions; in phase 2 each suggestion gets "Make task" as well as "Remind me", always one tap from you.

## 6. Navigation: a Tasks screen (decision 666)

- **Where:** the floating toolbar on Home becomes **Search · Ask · Tasks · People**; *Chat with Gemma* goes back to
  ⋮ (it was there before decision 616). Honest opinion: you'll open Tasks several times a day and Chat rarely; a
  fifth icon would crowd the bar on a Pixel 9 and shrink every button. **Revisit if** you miss Chat on the bar.
- Also reachable from: a long-press app shortcut "Tasks", the tasks widget, a task reminder, and Ask answers
  ("Open in Tasks").
- **Sections:** **Today** (due today *and* overdue, overdue in red with its day), **Upcoming** (by day), **No date**,
  **In your notes** (§4), and **Done** (collapsed, last 30 days, with when). Tick with a tap; swipe to delete with
  Undo; tap to edit title / day / reminder / see the source note.
- Not tabs on Home: Home stays your notes. A full-screen Tasks screen keeps the two clearly apart, which is the
  point of the request.

## 7. Widget (decisions 668–669)

**Recommendation: a second, separate "Trace tasks" widget**, not a section in the existing one.

| | Section in the current widget | Separate tasks widget (chosen) |
|---|---|---|
| Size | The capture widget is small (2 buttons + 2 titles); a list makes it tall for everyone | You place and size each one |
| Code | One layout grows conditional parts | Own layout, own `RemoteViewsService` for the scrolling list |
| Choice | Can't have capture without tasks | Add one, the other, or both |

**What it shows:** "Today · 3 open" header with a + (opens Add task through the lock), then today's open tasks and
overdue ones, each with a tick circle. Tick → the task is done at once (a broadcast to Trace, no screen opens),
the row fades out; the linked note line is ticked too.

**App lock (follows 413):** while the app lock is **on**, the widget shows only "3 tasks today" and a tap opens
the Tasks screen through the fingerprint. No titles, no ticking from the home screen. While the lock is **off**,
titles and ticks. Honest opinion: if you use the lock, the widget is much less useful; the alternative (titles
always visible) leaks your tasks to anyone holding your unlocked phone, which is what 413 decided against.
**Revisit if** you want a per-widget "show titles even when locked" switch.

Redraws: whenever tasks change (same `follow` pattern as the capture widget) and at midnight (WorkManager), so
"today" rolls over.

## 8. Ask and Timeline (decisions 670–671)

**Ask:** the code answer for "tasks for today / kal kya karna hai / pending" (560–563) reads **both**:
1. tasks due that day (and overdue ones for "today"), then
2. open lines of that day's task-list notes that aren't linked to a task (so nothing is listed twice).
The answer says where each came from ("from Tasks" / "from your note *Task for tomorrow*") and has "Open in
Tasks". Tasks also go into Ask's note retrieval? **No:** questions about what a note says stay on notes; only the
task questions read the table. Gemma never sees the tasks table directly.

**Timeline:** a new kind **Tasks** with rows for *task done* (real `doneAt`), *task reminder rang*, and *task
created* (only standalone ones; tasks made from a note already show with the note). Ticks of linked lines show once,
as "done", not twice. TickLog keeps working for unlinked checklist lines.

## 9. Backup, restore, export (decision 672–673)

- **Backup:** `tasks` is added to the backed-up tables list (`Backups.tables`), copied generically like `notes`.
- **Restore** only adds (same rule as notes): a task counts as "already here" when `createdAt + title` match.
  `noteId` is re-pointed with the restore's old→new note id map (like conversation segments); a task whose note
  wasn't in the backup keeps `noteCreatedAt` and shows "from a deleted note".
- After a restore, future `remindAt`s are booked again; past ones are not rung late.
- **Old backups** (v14 and older) have no `tasks` table: restore just finds nothing to add. `OldBackupRestoreTest`
  gets a case for it. A **v15 backup into an older app** is already refused by `checkCompatible` (newer database).
- **Markdown export:** a `## Tasks` section at the end: `- [ ] Get external drive (due 23 Dec, ⏰ 6:00 pm)`,
  done ones with `[x]` and their day.
- Note reminders stay out of backups (311, unchanged).

## 10. Migration safety, v14 → v15 (decision 674)

- **Additions only:** one new table + 2 indexes. No existing row is touched, no data moved, so the step can't lose
  notes. Written by hand like 13→14 so `everyStepOnlyAddsColumnsTablesAndIndices` keeps passing.
- `MigrationTest` 14→15 and `MigrationChainTest` (every version, incl. the real Trace's v1→v3 history, up to 15).
- Only after titles-images (v14) is merged, and only one session changes the schema at a time.
- The real Trace isn't involved: it is upgraded only with your OK, as before.

## 11. Phase 1 (built on this branch, no schema change): "Make checklist" suggestion (decision 665, 678)

`checklist/ListToChecklist.kt` (pure Kotlin, `ListToChecklistTest`) + a banner on the note screen.

- **When it shows:** a typed text note with **no boxes yet** whose first line says it holds tasks (the same words
  Ask uses: task/tasks/todo/to do/kaam/karna hai/काम…, now `TaskLists.isTaskTitle`) and at least 2 items below
  it: bullet lines (`*`, `-`, `•`, `1.`), or plain lines up to the first blank line, or items written on the title
  line itself separated by ` * ` / ` - ` / ` • ` ("task for tomorrow * get external drive * call bank").
- **What it does:** "This looks like a list of N tasks · Make checklist · Not now". Make checklist rewrites those
  item lines to `[ ] item` (one line each; the title line stays as the title) and saves at once, like a tick does.
  The editor's ↶ is not involved, so the banner says "Undo" for a few seconds after.
- **Not now** hides it for that note for good (kept in a small SharedPreferences list, newest 200).
- One banner at a time: when it shows, the "Task found · Add reminder?" banner waits until the list is a checklist.
- **Not chosen:** suggesting checklists for any bulleted note. Bullets are also used for ideas and minutes;
  without a "task" title the guess is wrong too often. **Revisit if** you'd like it on untitled lists too.

Why only this in phase 1: everything else (Tasks screen, widget, Make task) needs somewhere to keep a task. Building
the screens on a fake store now and rewriting them after v15 would be work done twice.

## 12. Build order (phase 2, after v14 is merged), small commits (decision 677)

**Status 23 Dec:** steps 1–8 built on branch `claude/tasks-v15` (differences from this design are noted under
decisions 661, 664, 666, 668 and 670). Not built yet: the "Tasks" app shortcut, "Make task" on the "Task found"
banner and on suggested reminders. Step 9 (phone checks) is decision 679.

1. `Task` entity, `TaskDao`, v14→v15 migration, schema `15.json`, migration + chain tests.
2. Backup/restore/export of tasks + `OldBackupRestoreTest` cases.
3. `Tasks` repository: add, tick (with linked-line sync), edit, delete-with-Undo; JVM tests with a fake DAO.
4. Tasks screen (Today / Upcoming / No date / In your notes / Done) + toolbar swap (Tasks in, Chat to ⋮) + app
   shortcut.
5. Make task: long-press a line, ⋮ → Make tasks from this list, "Task found" + suggested reminders get Make task,
   + menu → Task.
6. Task reminders: WorkManager job, notification with Done, booking after restore and after boot/update.
7. Tasks widget (RemoteViewsService list, tick broadcast, lock rule, midnight redraw).
8. Ask reads tasks (TaskLists + table, no double listing) + bench run on the 22 Dec test set; Timeline "Tasks".
9. Phone checks list (decision 679), then install on Trace dev only.

Rough size: steps 1–3 one session; 4–6 one session; 7–8 one session.

## 13. Open questions for you (answer any time; the recommendations above are the defaults)

1. Tasks on the toolbar with Chat moved to ⋮: OK?
2. Widget: separate tasks widget (recommended) or a section inside the current one?
3. With the app lock on, the widget shows only a count. OK, or do you want titles anyway?
4. Should "Make checklist" also offer itself on bulleted notes without a "task" title?
5. Repeating tasks ("every Sunday"): not planned now. Wanted?
