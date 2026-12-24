# Map: recording conversations, voice notes, speakers, people, summaries

Transcript quality and correcting: `docs/map/transcripts.md`.

## Where things are
- **Hub:** `app/…/conversation/Conversations.kt` (grep it). Record and
  import (`startRecording`, `importAudio`, `finish`, `recover`), queue (`transcribePending`, `retranscribe`,
  `redoSummary`), correcting (`correctLine`, `splitIfMarked`, `setFixMode`, `applyFixes`), speakers and people
  (`renameSpeaker`, `mergeSpeaker`, `suggestions`), moments (`addBookmark`).
- **Service:** `ConversationService` (foreground; works with the screen off).
  `TranscriptNotices`: ready or failed, never words from the talk (863).
- **Screens:** `ConversationModeActivity` (record, import, enrol your voice), `people/PeopleActivity`, `FixListActivity` ("My
  fixes"), and `ConversationActivity` (read, play, correct): `SegmentRow`, `SpeakerChips`, `MomentsSection`, `SummarySection`,
  `PlayerBar`, `SpeakerDialog`, `CorrectDialog`; `FindInConversation` (852). Opens at a found line: `ui/OpenAt` (851).
- **Pure rules:** `ui/ShareText.kt` (what Share sends, 210–213), `ConversationText`, `SpeakerNames`, `SpeakerSplit`,
  `PersonMatch`, `Moments`, `PeopleText`.
- **`:speech` module:** `ConversationTranscriber` (the pipeline; the app sees `ConversationEngine`), `KeptWindows`
  (finished windows on disk), `TranscriptionProgress`, `SpeakerLabels` (linking, "Me", folding), `Voiceprints` (CAM++),
  `ModelCatalog`, `Transcriber` (voice notes).
- **Voice notes:** `voice/`: `VoiceCapture` (UI), `VoiceViewModel`, `VoiceRecorder`, `RecordingSpace` (824), `TranscriptionQueue`,
  `Playback`, `Wav`.
- **Summaries:** `ai/…/summary/ConversationSummaryWriter`, `TodoFinder` (suggested reminders), glue in
  `app/…/ai/GemmaSummarizer.kt`.

## From microphone to note
1. The service writes `conv-….wav.part`; `finish` makes it a WAV and a note with `transcriptPending`. After a crash, or a note
   that can't be saved (802), `recover()` picks up the `.part` file.
2. `ConversationTranscriber`, in 10-minute windows: who speaks when (pyannote + CAM++) → cut at pauses into pieces of at
   most 20 s → text → speaker per piece → a voiceprint per speaker.
   Hindi (IndicConformer) recognises the whole piece, then splits its words between speakers by time; "English
   meeting" (Hinglish Swift) recognises each speaker's stretch by itself.
   Finished windows are kept in `no_backup/transcribing/`; an interrupted run goes on after them (860).
3. `SpeakerLabels.link` joins speakers across windows and marks the enrolled voice as "Me"; `foldMinor` folds tiny
   speakers into the main ones or shows "?".
4. Fixes are applied, corrections and names carried over, then the rows and `notes.text` are saved together (`dao.finish`).
5. Gemma writes an English summary, and from it "Suggested reminders". "Redo summary"
   waits in `SummaryRedos`; the old one stays until then (864).

A new recording pauses 2 between pieces and stops 5; after 5 minutes the models leave memory (861).

## Speaker thresholds
Diarization 0.8 (in `ConversationTranscriber`) is the only setting that gets all three labelled recordings right (222). Linking 0.6, "Me" 0.5, folding 0.5, same person inside a window 0.8, "Sounds like Papa?" 0.85 with a 0.05 lead and
15 s of speech (`PersonMatch`). Main speaker: 20 s, or 10 % of a short recording, or 2 % of a long one (at most 60 s).
**Don't move one without replaying all three recordings** (`docs/map/benches.md`).

## Don't break
- Installing a build kills a running recording. A transcription goes on after its last finished window.
- **Changing what a window gives** (cutting, words, its speakers)? Raise `WINDOWS_VERSION`.
- Kept windows hold words and voices: never in backups, exports or the error log.
- Summarising a 42-min talk takes about 4 GB (805); the service closes its speech models first.
- Put every edit a screen can start in `write { }` in `Conversations`, so closing it can't cut it off (830).
- "Transcribe again" keeps corrections, split lines, stars (`bookmarks`, by time) and names (if half of that voice's talk
  matches). Anything new tied to a line must too.
- A run that fails or hears nothing keeps the old lines (801).
- `conversation_segments.text` is what the model wrote, never overwritten. Corrections sit beside it.
- Names are shown through `ConversationText.speakerName`; a rename rewrites "Speaker 2" in stored text.
- Titles are worked out in five places: `docs/map/home-and-notes.md`.

## Tests
`:app`: `conversation/*Test`, `voice/*Test` (`ConversationQueueTest`: the queue with a made-up engine). `:speech`:
`KeptWindowsTest`, `SpeakerLabelsTest`. `:ai`: `ConversationSummaryWriterTest`, `TodoFinderTest`.

## Dead ends
Four other voiceprint models (360), "Me" piece by piece (217), an open-loops list (470–471, 481), Google's recogniser (75–79).

## Decisions
Voice notes 30–37, 81, 823–824 · conversation mode 57–66, 73–74 · speakers 130–134, 215–224 · English
meeting 107, 145–149 · summaries 110–119 · player and place 230–235 · voiceprints 360–365 · suggested reminders 380–384 ·
people, names, moments 390–397 · lines split by speaker 630–638 · interruptions, progress, notices 860–866. Design: `docs/design/conversation-summary.md`.
