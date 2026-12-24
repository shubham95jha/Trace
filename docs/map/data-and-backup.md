# Map: database, migrations, backup, restore, export

**This is where a mistake can lose the user's notes. Only one session changes the schema at a time.** Your brief says if it's
you. No brief: read "On branches" in `docs/STATUS.md`. If a branch there holds the next version, start after it is merged.

## Where things are (`app/…/`)
- `data/TraceDatabase.kt`: version (now 15), history of every version, all migrations. Schemas: `app/schemas/`.
- `data/Note.kt` (`Note`, `searchableText`), `NoteDao`, `NoteRepository` (**the only way to read and write notes**),
  `ConversationSegment`, `Corrections` (`Fix`, `CorrectionEvent`), `People` (`Person`, `ConversationSpeaker`, `Bookmark`),
  `NoteImage`, `Task`, `DeletedNotes` (what Undo puts back).
- `backup/Backups.kt` (back up, open, preview, restore), `RestorePlanner` (pure: what a restore adds), `BackupFile` and
  `BackupKey` (encryption), `BackupPayload` (the zip inside), `AutoBackup` (nightly, keeps 7), `BackupProblem` and
  `BackupAlert` (warnings), `backup/ui/`.
- `data/DamagedDatabase.kt`: a damaged `trace.db` is set aside, and while `keepEverything` is true no file or old backup may be
  deleted (825). Any new clean-up must check it.
- `export/MarkdownExport.kt` (not encrypted, and the dialog says so).

**Kept outside `trace.db`:** `vectors.db` (rebuildable), `inbox.db` (watcher, own migrations), note reminders, drafts, tick
times and settings (preferences), audio and images (`files/voice`, `files/screenshots`), models (`files/models`), backup key
(`files/backup/key.bin`), error log and ratings (`no_backup/`). Of these, a backup carries only audio and images (193).

## Changing the schema: the whole list
1. Entity and DAO. New columns are nullable or have a default. A new `NoteDao` function also goes into the two fakes, in
   `FakeNoteDao` and `BatchDeleteRepositoryTest`, or the tests don't compile.
2. `TraceDatabase`: history comment, `entities`, `version`, `MIGRATION_x_y_SQL`, `MIGRATION_x_y`, `addMigrations`.
   **Only add** (`ALTER TABLE … ADD COLUMN`, `CREATE`). Never an AutoMigration on `notes`: Room would drop and rebuild the
   table, and the cascade would delete every conversation line. Never `fallbackToDestructiveMigration`.
   Copy the CREATE text from the generated `app/schemas/…/N.json`, and commit that file.
3. Moving old data: when the database opens (like `ADOPT_ATTACHED_IMAGES_SQL`), not in the migration (625).
4. New table with the user's data: add it to `tables` in `Backups.kt` and to `restoreChildren`. New columns are carried by
   themselves. Old backups must still restore.
5. A table that cascades with a note: add it to `DeletedNotes`, `NoteDao.snapshotAndDelete` and `restoreDeleted`, or Undo
   loses it.
6. `MarkdownExport`, and `NotesViewModel.exportMarkdown`, if the user should see it in the export.
7. Tests: `Upgrade.kt` (add the step), `SampleNotes`, `MigrationTest`, `MigrationChainTest`, `OldBackupRestoreTest`,
   `MarkdownExportTest`.
8. Before it goes on the phone, run it on a copy of Trace dev's database (how to copy it: `docs/PHONE.md`). Numbers only:
   `TRACE_DB_SNAPSHOT=<folder with trace.db> ./gradlew --offline :app:testDebugUnitTest --tests '*SnapshotUpgradeTest*'`

Examples to copy, about 12 KB each (without the folders they print 50–75 KB). Column: 2d48e9c. Table: 9857677.
`git show 2d48e9c -- app/src/main/kotlin/app/trace/android/data app/src/main/kotlin/app/trace/android/backup`

## Rules you'd break by accident
- A restore only adds. It never deletes or changes a note. A note is "already there" if creation time, kind and text match.
  Restoring twice adds nothing.
- A backup from a newer database version is refused, otherwise its new columns would be dropped silently.
- Every backup is read back and decrypted before it counts as done.
- Files are stored by name, never by path. A restore never overwrites a file; it renames.
- Writes run in the app scope, so a closing screen can't cancel them (23).
- SQLite reuses the highest free id. Undo can bring a note back under a new id (337), so nothing outside the database should
  rely on ids alone; tasks also store the note's creation time.
- `v3-era.tracebackup` in the tests was written by the old code. Never regenerate it.
- Installed builds can't go back to an older schema. The build number comes from the two database versions (820), so the
  phone refuses an older build: merge main into that branch first.

## Tests
`:app` `data/*Test` (Undo: `BatchDeleteRepositoryTest`), `backup/*Test`, `export/*Test`. `BulkDeleteTest` and `NoteSearchTest` run on the phone: see the
`connectedAndroidTest` rule in `CLAUDE.md`.

## Decisions
Storage 5, 10–12, 21, 23 · backup 38–43 · upgrade safety 190–193, 820, 825 · warnings 305–307, 317–318 · export 24, 191, 204 · schema per
version: 31, 58, 88, 110, 146, 161, 174, 335, 370, 390, 542, 624–625, 660, 674. Design: `docs/design/backup.md` (still true).
