# Map: recording conversations, voice notes, speakers, people, summaries

What is *said* right or wrong (transcript quality, correcting) is in `docs/map/transcripts.md`. This map is the rest.

## Where things are
- **Hub:** `app/…/conversation/Conversations.kt` (1,200 lines: grep, don't read whole). Groups of functions: record and
  import (`startRecording`, `importAudio`, `finish`, `recover`), queue (`transcribePending`, `retranscribe`,
  `redoSummary`), correcting (`correctLine`, `splitIfMarked`, `setFixMode`, `applyFixes`), speakers and people
  (`renameSpeaker`, `mergeSpeaker`, `suggestions`), moments (`addBookmark`).
- **Service:** `ConversationService` (foreground: records, imports, transcribes, summarises with the screen off).
- **Screens:** `ConversationModeActivity` (record, import, enrol your voice), `people/PeopleActivity`, `FixListActivity` ("My
  fixes"), and `ConversationActivity` (read, play, correct; its own ⋮ menu). Its parts: `SegmentRow`, `SpeakerChips`,
  `MomentsSection`, `SummarySection`, `PlayerBar`, `SpeakerDialog`, `CorrectDialog`.
- **What Share sends:** `ui/ShareText.kt` (210–213).
- **Pure rules** (tested on the PC): `ConversationText`, `SpeakerNames`, `SpeakerSplit`, `PersonMatch`, `Moments`,
  `PeopleText`, `Resampler`.
- **`:speech` module:** `ConversationTranscriber` (the pipeline), `SpeakerLabels` (all speaker rules and thresholds, each
  with its reason), `Voiceprints` (CAM++), `ModelCatalog` (exact files and checksums), `Transcriber` (voice notes).
- **Voice notes:** `voice/`: `VoiceCapture` (UI), `VoiceViewModel`, `VoiceRecorder`, `TranscriptionQueue`, `Playback`
  (shared player that keeps your place), `Wav`.
- **Summaries:** `ai/…/summary/ConversationSummaryWriter` (chunks, then merge), `TodoFinder` (suggested reminders), glue in
  `app/…/ai/GemmaSummarizer.kt`.

## From microphone to note
1. The service writes `conv-….wav.part`; `finish` makes it a WAV and a note with `transcriptPending`. After a crash, or if
   the note can't be saved (802), `recover()` picks up the `.part` file. Imports are converted to 16 kHz mono first.
2. `ConversationTranscriber`, in 10-minute windows: who speaks when (pyannote + CAM++) → cut at pauses into pieces of at
   most 20 s → text → speaker per piece → a voiceprint per speaker.
   Hindi (IndicConformer): the whole piece is recognised, then its words are split between speakers by time.
   "English meeting" (Hinglish Swift): each speaker's stretch is recognised by itself.
3. `SpeakerLabels.link` joins speakers across windows, marks the enrolled voice as "Me", folds tiny speakers into the
   main ones or shows "?".
4. The rows go into `conversation_segments`, the readable text into `notes.text`, fixes are applied, names carried over.
5. Gemma writes an English summary, and from it "Suggested reminders" (never added by themselves).

## Speaker thresholds: a narrow balance
Diarization 0.8 is the only setting where all three labelled recordings come out right; 0.775 and 0.825 each break one
(222). Linking 0.6, "Me" 0.5, folding 0.5, same person inside a window 0.8, "Sounds like Papa?" 0.85 with a 0.05 lead and
15 s of speech. A main speaker needs 20 s, or 10 % of a short recording, or 2 % of a long one (at most 60 s).
**Don't move one without replaying all three recordings** (`docs/map/benches.md`).

## Don't break
- Installing a build kills a running recording or transcription. Check before you install.
- Audio and models are big: 3.2 GB of memory while summarising a 42-min talk, 0.7 GB more since 805. Speech models are closed before Gemma loads.
- Changes to lines go through `write { }` in `Conversations`, so a screen closing can't cut them off.
- "Transcribe again" keeps corrections, split lines, names and stars (rows in `bookmarks`, by time in the recording). Any new
  thing tied to a line must survive it too.
- A run that fails or hears nothing leaves the old lines as they were (801).
- `conversation_segments.text` is what the model wrote, never overwritten. What you corrected sits beside it.
- Names are shown through `ConversationText.speakerName`; "Speaker 2" in stored text is rewritten when you rename.
- One conversation has one title everywhere: `conversationTitle` in `ui/NoteLabels.kt`.

## Tests
`:app`: `conversation/*Test`, `voice/*Test` (e.g. `SpeakerSplitTest`, `PersonMatchTest`, `PlaybackTest`). `:speech`:
`SpeakerLabelsTest`, `ModelCatalogTest`, `WavReaderTest`. `:ai`: `ConversationSummaryWriterTest`, `TodoFinderTest`.

## Dead ends
Four other voiceprint models (360), checking "Me" piece by piece (217), an open-loops list from talks (470–471, 481),
Google's on-device recogniser (75–79).

## Decisions
Voice notes 30–37, 81 · conversation mode 57–66, 73–74 · speakers 130–134, 215–224 · English
meeting 107, 145–149 · summaries 110–119 · player and place 230–235 · voiceprints 360–365 · suggested reminders 380–384 ·
people, names, moments 390–397 · lines split by speaker 630–638. Design: `docs/design/conversation-summary.md`.
