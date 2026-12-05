# Encrypted backup and restore

Status: built (manual backup, restore, nightly automatic backups, voice recordings included).
Not yet tried on the phone;
see the phone checklist in the session notes. Decisions #40–#45 in `docs/DECISIONS.md`.

Why this exists: Trace turns off Android's cloud backup and phone-to-phone transfer (#12), so a
Trace backup file is the only way your notes survive a broken phone, an uninstall, a bad update,
or a move to a new phone.

## What you see

⋮ menu on the notes screen:

- **Back up now**: the first time, asks you to set a backup password (twice, at least 10
  characters). Then Android's "Save to…" screen opens with the name
  `Trace backup 2026-12-05.tracebackup`; pick a folder. Trace writes the file, reads it back and
  decrypts it to check it, then says "Backup saved: 42 notes, 12 KB".
- **Restore from backup**: pick a `.tracebackup` file, type its password. Trace shows what it found
  ("Backup made 5 Dec 2026, 10:15 by app.trace.android 0.1.0. It holds 42 notes: 30 are already in
  Trace, 12 are not.") and asks "Add 12 notes?". Restoring only adds; nothing is deleted or changed.
- **Automatic backups**: choose a folder once; every night Trace writes
  `Trace auto-backup 2026-12-05 0215.tracebackup` there and keeps the newest 7. Also: change folder,
  "Back up to folder now", turn off, change backup password.

## The key model (decision #40)

Two goals pull against each other: a nightly backup must run with nobody there to type a password,
yet a backup file (which you'll copy to a PC, maybe to a cloud drive) must be useless without the
password, and the phone shouldn't hold anything that opens old backups either.

The answer is a public-key "hybrid" scheme, the same idea as PGP or `age`:

```
 when you set the password (once)            every backup (no password needed)
 ───────────────────────────────            ─────────────────────────────────
 new RSA-4096 key pair                       random 256-bit data key, new for each file
 password ──PBKDF2 (600,000 rounds)──► key   notes ──AES-256-GCM(data key)──► encrypted payload
 private key ──AES-256-GCM(that key)──►      data key ──RSA-OAEP(public key)──► wrapped data key
     locked private key
 phone keeps: public key + locked private key   file holds: key block + wrapped data key + payload
 (files/backup/key.bin)                         key block = public key + locked private key + PBKDF2 salt/rounds
```

Restoring: password → PBKDF2 → unlock private key → unwrap the file's data key → decrypt.

- The phone can write backups any time (it has the public key) but can't read them back without
  the password. Someone who copies the app's private storage gets nothing that opens your backups.
- Every backup file carries the key block, so **one file + the password is all a new phone needs**.
- A forgotten password can't be recovered by anyone. "Change backup password" makes a new key;
  older backups keep the old password (they can't be re-locked without decrypting them).
- After restoring onto a phone with no backup password yet, Trace adopts that backup's key, so the
  new phone's backups use the same password as the old phone's.

Weakest link, honestly: a short or guessable password. The file can be attacked offline, and
PBKDF2 makes each guess cost ~0.5 s of phone time, not infinity. Hence the 10-character minimum and
the "four random words" hint.

## The file format (decision #41)

```
"TRACEBAK"            marker, 8 bytes
format version         2 bytes  (1)
header length          4 bytes
header                 key block | wrap scheme (1 = RSA-OAEP-SHA256) | wrapped data key | segment size
segments               the payload, 64 KB at a time, each AES-256-GCM sealed
```

- Each segment's nonce holds its number and a "this is the last one" flag, and every segment also
  authenticates a SHA-256 of the header. So changing, swapping, dropping or cutting off anything,
  header or data, makes the file fail as a whole: Trace never uses half a backup.
- Segments (rather than one big encryption) because voice notes will add hundreds of MB of audio:
  memory stays constant, and each 64 KB is checked before use.
- **Version rules**: a newer file format → "made by a newer Trace, update the app". The version
  number only changes when old apps truly can't read new files.

Inside the encryption (the "payload") is a plain zip:

```
manifest.json          payload version, when, which app/version, database version, rows per table, file count
tables/notes.jsonl     one JSON object per note, every column of the notes table
files/voice/<name>     each voice note's recording (WAV), byte for byte
```

Recordings are streamed into and out of the file (never held in memory whole) and compressed at
zip's fastest level, since WAV barely shrinks. A note whose recording is already missing on the phone
is backed up without it. Only files named in `notes.audioFile` go in: never `*.wav.part` (a recording
in progress) and never `files/models/` (160 MB, re-importable).

Rows are copied **generically**: whatever columns Room created for the `Note` entity go into the
backup, read with `SELECT *`. When voice notes add columns, backups include them with no change to
the backup code.

## Restore rules (decision #43)

1. The file must decrypt completely and every segment pass its check, before anything is touched.
2. Backup's database version newer than the app's → refused ("update Trace first"), since its new
   columns would be silently dropped. Older backups are fine: columns added since then get their
   default value (Room requires a default for every column it adds, so this always works).
3. **Merge, never replace.** A note is "already there" when one with the same creation time, type
   and text exists; those are skipped, the rest are added with new ids. Nothing in Trace is deleted
   or changed, so a restore can't lose a note, and restoring twice adds nothing the second time.
   Cost: a note edited after the backup comes back as a second, older copy. You delete a duplicate;
   you never lose an edit.
4. All inserts run in one database transaction: a failure halfway adds nothing.
5. **Recordings.** While the backup is decrypted (step 1), its recordings are unpacked into
   `files/backup/restore-staging/` (only safe names like `voice/voice-123.wav`; a crafted
   `../../databases/trace.db` is ignored). On "Add N notes", inside the transaction and *before* the
   rows are inserted, each restored voice note's recording is moved into `files/voice/`:
   - name free: kept; same name with identical bytes already there: reused;
   - same name, different file: renamed `voice-123-restored-1.wav` and the note points to it.
     Nothing in `files/voice/` is ever overwritten.
   Files first, because the transcription queue starts on a waiting voice note the moment it exists,
   and must find its audio. Moved files get a fresh date so the start-up clean-up (which spares files
   younger than 10 minutes) can't race the insert. If the transaction fails, the moved files go back.
   Afterwards the transcription queue is kicked for notes still waiting for a transcript.
   Cancelling, or a wrong password, deletes the staging folder.

"Replace" (wipe, then load the backup) was rejected: it's the one restore mode that can lose notes
(everything written since the backup), and it would need its own safety backup first.

## Nightly backups (decision #44)

- **When**: WorkManager periodic job, every 24 hours, first run at the next 02:00, only when the
  battery isn't low. Android picks the exact minute (it batches background work), so it's "some
  time in the night", not 02:00 sharp. WorkManager keeps the schedule across restarts and updates.
  The job is light (milliseconds of CPU for text notes), so no charging requirement; once audio
  arrives it may be worth adding "only while charging".
- **Where**: a folder you pick with Android's folder picker (`ACTION_OPEN_DOCUMENT_TREE`). Trace gets
  lasting access to that one folder, no storage permission. Good choices: a `Trace backups` folder
  in Documents (then copy to your PC now and then), a USB stick or SD card if you have one.
  Picking a cloud drive's folder (e.g. Google Drive in the picker) also works: its app uploads the
  file, not Trace (Trace still has no INTERNET permission), and the file is encrypted. That trade-off
  is yours; Trace never suggests it.
- **How many**: the newest **7** automatic backups (a week). Only files named
  `<app name> auto-backup …` are ever deleted, so manual backups and the other build's backups
  ("Trace dev auto-backup …" vs "Trace auto-backup …") in the same folder are never touched. Old files
  are deleted only after the new one is written and verified.
- **Failure**: the error is shown in the Automatic backups dialog ("Last attempt failed: …"). A
  write error retries up to 3 times with WorkManager's growing delay; lost folder access stops until
  tomorrow (and you choose the folder again).
- **Limits**: force-stopping Trace in Settings cancels its scheduled jobs until you open it again
  (Android rule). No notification on failure yet (would need the notification permission).

## Code map

| File | What |
|---|---|
| `backup/BackupKey.kt` | key block: create, lock/unlock private key (PBKDF2 + AES-GCM) |
| `backup/BackupFile.kt` | file format: header, RSA-OAEP data key, segmented AES-GCM streams |
| `backup/BackupPayload.kt` | zip + manifest + JSON Lines rows |
| `backup/RestorePlanner.kt` | what a restore adds (pure logic) |
| `backup/TableAccess.kt` | generic `SELECT *` / insert on Room's database |
| `backup/BackupKeyStore.kt` | `files/backup/key.bin` |
| `backup/Backups.kt` | the operations: back up to a Uri, open, preview, restore |
| `backup/AutoBackup.kt` | nightly schedule, folder, keep-7, `NightlyBackupWorker` |
| `backup/ui/BackupViewModel.kt`, `BackupUi.kt` | menu entries, pickers, dialogs |

Tests (`app/src/test/.../backup/`, run on the PC): round trips (empty, 1 byte, segment boundaries,
multi-segment, Hindi text, default password strength), wrong password, tampered payload and header,
truncated/extended/reordered files, format version, non-backup files, payload columns and types,
recordings through encryption, unsafe zip paths, restore planning, recording placement (keep/rename/reuse/missing).

## For later

- **New tables** (search index, embeddings): only tables holding your data need backing up; anything
  rebuildable is rebuilt after a restore instead. Add a table to `Backups.tables` and teach restore
  how to merge it.
- **A migration that isn't "add a column"** (rename, split a table): restore then needs an upgrade
  step for older backups. The database version in the manifest says which.
- Change password without making a new key (re-lock the same private key; needs the old password).
- A restore preview listing the notes to be added; restoring a selection.
- Size: every nightly backup holds all recordings (~1.9 MB per minute of audio), times 7 kept. If that
  grows large: "only while charging", fewer copies, or compress recordings (Opus) after transcription.
- Free space isn't checked before unpacking a big restore; a full disk fails it cleanly (nothing added).
