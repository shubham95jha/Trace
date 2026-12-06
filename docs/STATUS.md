# Trace status

Read this instead of the chat history. The coordinator updates it at every merge.
Decisions: `docs/DECISIONS-INDEX.md` (one line each), details in `docs/DECISIONS.md`.

Last updated: 2026-12-06, main after merging summaries + watcher.

## On main
- **Notes:** text notes, edit, delete with Undo, "Save to Trace" in the text-selection menu and share sheet.
- **Voice notes (DB v3):** English/Hinglish with Hinglish Swift via sherpa-onnx; audio kept, ▶ to play.
- **Conversation mode (DB v4):** long recording in a foreground service, or import an audio file. Hindi
  transcript with IndicConformer. Speaker labels: "Me" from voice enrollment, others via diarization (clustering
  0.9; speakers under 20 s folded into the nearest main speaker or shown as "?"). Crash recovery of `.wav.part`.
- **Transcript punctuation:** sentence breaks, "?", digits; "Show exact model text" keeps the original.
- **Screenshot import + OCR (DB v5):** ML Kit Latin + Devanagari; manual import, auto-import off by default.
- **Search:** keyword (FTS-style LIKE with escapes) plus meaning-based (EmbeddingGemma 2), combined with RRF.
  Vectors live in a separate rebuildable `vectors.db`, not backed up.
- **Ask your notes:** Gemma 4 E2B via LiteRT-LM 0.20.1; streamed answer with tappable references; says so when
  the notes don't have the answer.
- **Models screen:** imports speech and AI models from a folder the user picks (checksums checked).
- **Backup:** encrypted backup/restore, nightly automatic backup (keep 7), Markdown export.
- **App lock:** fingerprint/screen lock, lock after a timeout, FLAG_SECURE.
- **Conversation summaries (DB v6):** Gemma writes an English summary after transcription (chunk, then merge);
  shown on the card and screen, searchable, exported, backed up. Empty until the Gemma model is imported.
- **Share:** ⋮ → Share sends a note or conversation (summary + transcript) to any app, e.g. Claude/ChatGPT.
- **Notification watcher:** off by default; catches requests in allowed messaging apps with an offline rule-based
  detector, stores them in its own `inbox.db` (not backed up), evening reminder opens "Requests to review".
- **Extra modules:** `:ai-bench` (`app.trace.aibench`, measuring app), `:recognizer-probe` (`app.trace.probe`,
  Google recognizer test; not adopted).

## On branches (not merged yet)
| Branch / session | Work | Decisions | Schema |
|---|---|---|---|
| `claude/phone-qa-bf70e6`, trace-qa | finishing phone checks on Trace dev | 105–109 | none |
| trace-conversation | speaker labels tuned against the user's ground truth (PC only) | 130–134 | none |

## Needs testing on the phone
Detailed steps: shared notes folder `QA-overnight-report.md`, plus the A–G and AI checklists.
- [ ] Conversation crash recovery (`.wav.part` card appears, transcribes, delete it) — QA doing now
- [ ] Speech models screen "Ready" / re-import path — QA doing now
- [ ] Ask + meaning-based search inside Trace dev with real notes — QA doing now
- [ ] Screenshot import (manual) — QA doing now
- [ ] Nightly backup file appeared in `Download/TraceDevQA` — QA doing now
- [ ] App lock settings, F checklist 1–16 — **user** (fingerprint)
- [ ] Anything needing a voice: Hinglish quality, enrollment, live conversation — **user**
- [ ] Speaker labels on the 42-min recording vs ground truth — trace-conversation tuning on the PC
- [ ] Summaries on the phone: speed, memory, quality on a real conversation (`S-summary-phone-checklist.md`)
- [ ] Notification watcher: access screen, detection on real WhatsApp messages, evening list (`W-watcher-phone-checklist.md`)
- [ ] Damaged-backup / non-backup-file restore messages (JVM-tested only)

## Needs the user
- **Back up the release key** `%USERPROFILE%\.android\trace-release.jks` and its password somewhere off this PC
  (decision #18). Not done yet as of 2026-12-06. Without it, updates to the real Trace can't be installed over it.
- Turn Trace dev's app lock back on (it was off overnight).
- Review decisions marked "review" in the index (they plan to tonight).
- Change Trace dev's QA backup password when convenient; delete `Download/TraceDevQA` after testing.

## Next
1. Merge trace-qa and trace-conversation as they finish; rebuild; update this file.
2. Optional: live transcript with Google's recognizer as opt-in (decisions 75–79), only if wanted.

## Working limits
At most 4 chats working at once. Heavy output (logcat, build logs) goes to files, not chat.
