# Map: Tasks, reminders, morning card, timeline, digest

A **note** is text you keep, a **task** is something to do (own table, own screen), a **reminder** rings at a time and can
sit on a note or a task.

## Where things are (`app/…/`)
- **`tasks/`**: `Tasks` (the only way to change tasks), `TaskRules` (pure rules: overdue, sections, finding a
  note line), `TasksActivity` (Today, Upcoming, No date, In your notes, Done), `NoteTasksUi` ("Make tasks…" on a note),
  `TaskReminders` (rings; "Done" button), `TasksWidget`. Table and queries: `data/Task.kt`.
- **`reminders/`**: "Remind me" on notes: `Reminders`, `ReminderStore`, `ReminderTimes` (quick choices), `ReminderUi`;
  `TaskFinder` ("Task found" banner); `SuggestedTodos` and `SuggestedRemindersUi` (found by Gemma in a summary).
- **`morning/`**: `Morning` (what the card holds, pure), `MorningCard`, `MorningNotice` (notification), `MorningSettingsUi`.
- **`timeline/`**: `TimelineSource` (collects rows), `TimelineDao` (read-only queries), `Timeline` (days, filters, paging),
  `TickLog` (when boxes were ticked), `TimelineActivity`.
- **`digest/`**: `Digests` (daily, weekly, nightly job), `DigestText` (a rewrite keeps the user's lines: 821); prompts in `ai/…/summary/DigestWriter.kt`.
- Ask's task answers: `ai/…/ask/TaskLists.kt`, `TaskSources.kt`. Search's "Tasks" group: `search/TaskMatcher.kt`.

## How tasks and note lines are tied together
- A task made from a note line stores the note's id, its creation time and **the line's words**. No foreign key: deleting a
  note has Undo, and a foreign key would lose the task or the link (675).
- Ticking the task ticks the line and the other way round. If the line's words change, the link goes loose: the task says
  "Line changed in note" and ticks only itself (663, 726).
- Every change goes through `Tasks`, which books or cancels the reminder, redraws the widget and logs the tick.
- Old checklist lines were not turned into tasks. Open boxes from recent lists show under "In your notes" (662,
  667), on the morning card (703) and in Ask (670), but aren't tasks.

## Common jobs
- **New button on a task's notification:** in `TaskReminders`, next to `doneAction` (which asks for the screen lock: 661),
  a receiver with `android:exported="false"`, and the change itself as a function in `Tasks`. If two buttons share a
  receiver, each needs its own action: Android ignores extras when it compares PendingIntents. Tapping a button doesn't
  close the notification, so cancel it yourself.
- **New quick time in "Remind me":** `ReminderChoice` and `ReminderTimes`. One dialog serves notes and tasks. `MORNING`
  means *today* at 9 until 9 am (327), so it isn't always "tomorrow".
- **New field on a task:** `data/Task.kt`, then the steps in `docs/map/data-and-backup.md`.
- **New section in Tasks:** `TaskRules.sections`, then `TasksActivity`. If "Today" changes: also `TasksWidget`, `Morning` and
  `TaskLists`.
- **New kind of timeline row:** `TimelineKind`, a function in `TimelineRows`, its call in `TimelineSource.extras`,
  and `open`, `Row` and `iconOf` in `TimelineActivity` (their `else` treats it as a note).

## Rules you'd break by accident
- Tasks have a due **day**, not a time, and don't repeat (676).
- Reminders use WorkManager, never exact alarms, so they can ring some minutes late (310). That is accepted.
- Note reminders live in a small JSON text in preferences, not in the database and not in backups (311). Task reminders are a
  column on the task and are backed up.
- A reminder shows only a title, hidden on a private lock screen, and opens through the app lock (312). The morning
  notification lists names only while the app lock is off (706).
- Widgets show titles and allow ticking only while the app lock is off (413, 669).
- Nothing found by Gemma becomes a task or a reminder by itself; the user taps (382).
- The morning card is plain code, never Gemma, and needs no database change (701, 708).
- The timeline shows only what is stored, page by page. Never load full conversation texts into a row: they reach 60 KB.
- "Tomorrow" or "kal" written before 5 am means that same day (561): a list's title in `TaskLists.dayOf`, a message in
  `watcher/RequestTask`.

## Tests
`:app`: `tasks/*Test`, `reminders/*Test`, `morning/MorningTest`, `timeline/*Test`. `:ai`: `TaskListsTest`,
`TaskSourcesTest`, `TodoFinderTest`, `DigestWriterTest`.

## Dead ends
Open-loops list ("who promised what") from conversations: Gemma missed the bar of 2 of 3 right (470–471, 481).

## Decisions
Reminders 310–314, 327, 329 · suggested reminders 380–384 · on this day 385 · digest 386–389, 821 · timeline 600–607, 645 · tasks
660–679 · morning 700–709 · shortcut, "Make task", widget at midnight 722–727. Design: `docs/design/tasks-and-reminders.md`.
