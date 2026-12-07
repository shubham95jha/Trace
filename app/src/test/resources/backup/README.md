# Backup files made by older Trace builds

Used by `OldBackupRestoreTest`. Never edit or regenerate these: the point is that they were written by the old code.

## v3-era.tracebackup

- **Made by:** commit `9441862` (first build on main with backups; database version 3, voice notes). The backup code
  (`BackupKey.kt`, `BackupFile.kt`, `BackupPayload.kt`) did not change from there until version 4 (`3683ca5`), so any
  v3 build with a backup menu writes this format. Generated on 7 Dec 2026 by checking out `9441862` (with
  `git archive`) and running `V3EraFixtureWriter.kt.txt` (next to this file) there, offline:
  `./gradlew --offline :app:testDebugUnitTest --tests app.trace.android.backup.V3EraFixtureWriter`.
- **Password:** `v3-era fixture password` (test file only; no real notes in it).
- **Contents:** 10 notes as the v3 app's `SELECT * FROM notes` returns them (ids 1–5, 7–11; 6 was "deleted"):
  plain text with Devanagari and emoji, an edited note, a transcribed voice note, a voice note still waiting for its
  transcript (empty text), a voice note whose recording was already missing on the phone, Devanagari, emoji and
  special characters (quotes, `%`, `_`, backslash, tab, `\r\n`), a 105,392-character note, and two notes with the
  same creation time. Recording names have no `.wav` (the v3 bug fixed in decision #81).
- **Checksums:**

| File | Bytes | SHA-256 |
|---|---|---|
| `v3-era.tracebackup` | 12,002 | `bd500b4d8461cd2579be3f5c3380b4ac0192b0b96ccf02148e5fd7da72be4a01` |
| recording `voice-1733390000000` | 8,044 | `14dc60fece31e996100633a7ff887354c99021bcd1c93b8949d6805ddfcbd602` |
| recording `voice-1733390500000` | 3,244 | `b1cf7a7b540a99b9f09f121512194cc1e11f7a340e50d7710c8a90b6c4e3aa9f` |
| long note's text (UTF-8) | 105,392 chars | `dabcfa3d79382f942519b786077e3cb280c81eb6181c2b0053562f8b24f79efb` |

**Not covered:** this file was written by the PC's Java, not by the phone. The format code is the same, but a backup
made on the phone by the real Trace and restored into the new build is still a phone check (`docs/STATUS.md`).
