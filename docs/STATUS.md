# Trace status

Read this instead of the chat history. The coordinator updates it at every merge.
Decisions: `docs/DECISIONS-INDEX.md` (one line each), details in `docs/DECISIONS.md`.

Last updated: 2026-12-06, main after merging summaries, watcher and phone QA and speaker tuning.

## On main
- **Notes:** text notes, edit, delete with Undo, "Save to Trace" in the text-selection menu and share sheet.
- **Voice notes (DB v3):** English/Hinglish with Hinglish Swift via sherpa-onnx; audio kept, ▶ to play.
- **Conversation mode (DB v4):** long recording in a foreground service, or import an audio file. Hindi
  transcript with IndicConformer. Speaker labels: "Me" from voice enrollment, others via diarization (clustering
  0.9; a voice split inside one window is rejoined; minor speakers join a main one at similarity ≥ 0.5, else "?";
  on the PC the 42-min recording now gives 3 main speakers, matching the user). Crash recovery of `.wav.part`.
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
| (none) | | | |

## Needs testing on the phone
Detailed steps: shared notes folder `QA-overnight-report.md`, plus the A–G and AI checklists.
- [x] Conversation crash recovery, speech models "Ready", AI model import, meaning-based search across languages,
  Ask (first load 32 s, then ~3 s; answers 2–8 s; 2.5–2.7 GB while answering), manual screenshot import + OCR,
  backup with images, on-phone tests 10/10 — QA, 6 Dec (details: `QA-overnight-report.md`)
- [ ] Nightly backup file in `Download/TraceDevQA`: first run is the night of 6→7 Dec
- [ ] App lock settings, F checklist 1–16, incl. Ask screen locked — **user** (QA is walking you through it)
- [ ] Ask: rotate while an answer streams; screenshot zoom, auto-import, 10-image crash safety — **user**
- [ ] Anything needing a voice: Hinglish quality, enrollment, live conversation — **user**
- [ ] Speaker labels: re-run the 42-min recording on the phone to confirm 3 main speakers (PC replay matches)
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
- **User's call:** search "related" results are noisy (very short notes like "documentation" show up for nearly
  every query, sometimes first); Ask answers Hinglish questions in Devanagari instead of Roman Hinglish; Ask sees only ~400 words of a long
  conversation and answers in 1–4 sentences (QA chat is discussing fixes with the user).
1. Summaries + watcher on the phone (S and W checklists) after app lock testing; QA can drive the parts that need no voice.
2. Optional: live transcript with Google's recognizer as opt-in (decisions 75–79), only if wanted.

## Working limits
At most 4 chats working at once. Heavy output (logcat, build logs) goes to files, not chat.
