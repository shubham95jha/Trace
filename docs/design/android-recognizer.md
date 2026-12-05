# Android's own speech recognizer (Google's on-device engine): can Trace use it?

Status: measured with a probe app on the Pixel 9 (Android 17), 6 Dec 2026. Proposed decisions #80–#84 in
`docs/DECISIONS.md`. No change to Trace yet.

Why this exists: Pixel Recorder transcribes Hindi + English on the phone very well. Recorder has no API, but Android's
`SpeechRecognizer` lets any app use Google's on-device engine. The question was whether Trace could use that engine
instead of, or alongside, its own sherpa-onnx models (IndicConformer for conversations, Hinglish Swift for notes).

The detailed comparison, with short excerpts of the test recording, is in `local-audio/recognizer-comparison.md` on
the PC only (personal content, gitignored). This page has no quotes of the recording.

## The probe app

`:recognizer-probe` is a separate debug-only app, "Trace probe" (`app.trace.probe`), with no INTERNET permission and
no Trace code. It lists the phone's recognition services, asks each which languages it has offline
(`checkRecognitionSupport`), can ask for a language download (`triggerModelDownload`), and transcribes an audio file:
decode to 16 kHz mono (MediaExtractor/MediaCodec + Trace's resampler, copied), then feed it through a pipe
(`EXTRA_AUDIO_SOURCE`) to the recognizer with `EXTRA_SEGMENTED_SESSION`, `EXTRA_REQUEST_WORD_TIMING` and
`EXTRA_PREFER_OFFLINE`. The work runs in a foreground service, so it can be driven from the PC with
`adb shell am start-foreground-service` (see the comment at the top of `ProbeService.kt`) while another app is on
screen. Transcripts go to `/sdcard/Android/data/app.trace.probe/files/`.

## What the phone has

Two recognition services:

| Service | What it is | Hindi offline? |
|---|---|---|
| `com.google.android.as/…AiAiSpeechRecognitionService` | Android System Intelligence (Private Compute Core). This is what `createOnDeviceSpeechRecognizer` returns on a Pixel. | Supported, **not installed** (en-IN and en-US are). Would need `triggerModelDownload`. |
| `com.google.android.tts/…GoogleTTSRecognitionService` | "Speech Services by Google", the phone's default `voice_recognition_service` | **Installed** (pack `hi-IN v9072`), plus en-IN, en-US |

Both report an empty "online languages" list. All the measurements below use the Speech Services engine, because it
already had Hindi. Its log shows it runs Google's offline "SODA" engine with the `ONDEVICE_LARGE_CONTINUOUS` config,
domain `CAPTION`, "Server ASR Disabled": the same family of engine as Live Caption and Recorder.

Quirk: the Speech Services engine answers `checkRecognitionSupport` with an error ("cannot check support") and then,
a moment later, with the real result. Code must wait for the second answer.

## Measured

1. **It needs microphone permission at that moment, even for a file.** From a background service of type
   `mediaProcessing` every session failed with `ERROR_INSUFFICIENT_PERMISSIONS`. With the service type including
   `microphone` it worked. So the caller must hold RECORD_AUDIO *and* be allowed to use it right now (on screen, or a
   microphone-type foreground service, which Android 14+ only lets you start while the app is on screen).
2. **Audio must be fed at about real speed.** The engine is built for a live microphone. Sending a minute at once
   failed with "audio buffer overflow". At 4× real time it worked but returned 103 words for 2 minutes, against 189
   at 1×: it drops speech. At 1× nothing was dropped. So a 42-minute recording takes 42 minutes (IndicConformer on
   the phone: about 8× faster than real time, #7).
3. **Word timestamps: yes.** With `EXTRA_REQUEST_WORD_TIMING`, results carry `RECOGNITION_PARTS` with one timestamp
   per word, in ms from the session start. In the first 2 minutes the line starts matched Trace's own timestamps
   within about a second.
4. **Segmented sessions work**: results arrive as segments at pauses (`onSegmentResults`), the session ends when our
   pipe closes (`onEndOfSegmentedSession`).
5. **Session length:** no cap found. The whole 42.6-minute recording went through as **one** segmented session (467
   segments, no errors). The probe can still cut long files at quiet moments (`chunk` option) if a phone needs it.
6. **Language switch** (`EXTRA_ENABLE_LANGUAGE_SWITCH` between hi-IN and en-IN): the engine reports detecting both
   languages but the text is the same as plain hi-IN. Not useful.
7. **Output script:** Devanagari, with punctuation. English words in Hindi speech come out spelled in Devanagari, as
   in Recorder's and IndicConformer's transcripts.
8. **Speaker labels: none.** No part of the SpeechRecognizer API has a speaker field.
9. **Stays on the phone:** Speech Services' network counters (`dumpsys netstats`, its uid) were byte-for-byte the same
   before and after the 42-minute run, and its log says "Offline recognizer" and "Server ASR Disabled". Not tested
   in airplane mode (that needs someone at the phone to switch it); the probe itself has no INTERNET permission.
10. **Full recording (42.6 min):** 42 min 38 s wall clock (1.00× real time), in a background foreground service while another app was
   on screen, about 5,100 words, no failed sessions.

## Quality, in short (no quotes; details on the PC)

Compared at 7 moments against Pixel Recorder's transcript and Trace's IndicConformer transcript of the same file
(there is no human reference):

- **Android's engine and Recorder produce almost the same words, with the same mistakes**: same engine family.
  Android's output is the easiest to read: real sentence punctuation, times and money as digits.
- **It drops the most speech**: about 5,100 words against Recorder's 6,000 and Trace's 7,900. Whole stretches of
  quieter or overlapping speech are missing, up to a minute at a time, that both others have. Recorder keeps more
  than the API gives third-party apps.
- **Hindi spelling**: Android and Recorder regularly drop long vowels in common words, which hurts keyword search.
  IndicConformer spells common words right but garbles syllables in fast or overlapping speech.
- **English words inside Hindi**: all three spell them in Devanagari, with about the same accuracy. **Names**: all
  three mostly right.
- **Trace's own weak spots, seen in passing**: no punctuation, and the speaker labels over-split (far more
  "speakers" than people, some turns hundreds of words long).

## Can Trace use it?

- **Licence / terms.** No Google term found that forbids third-party apps from using `SpeechRecognizer` for long or
  continuous transcription. The API docs *discourage* continuous use ("likely to stream audio to remote servers…
  not intended for continuous recognition"), written for the network case. Speech Services' Play data-safety label
  lists analytics, diagnostics and device IDs collected (not audio); whether recognition metadata goes to Google is
  not stated. Trace would be sending its audio into a Google app it doesn't control. That is a privacy trade-off,
  not a licence problem.
- **Does it stay on-device?** On this Pixel, yes for the recognition itself (offline engine, server ASR disabled,
  see point 9). But Trace can't *enforce* it: Trace's "no INTERNET" rule covers Trace, not Google's app, which has
  network access. `EXTRA_PREFER_OFFLINE` is a request, not a guarantee.
- **Other phones.** Not guaranteed. `createOnDeviceSpeechRecognizer` only works if the phone maker configured an
  on-device service (empty in plain Android). Speech Services by Google is on most Play phones, but whether it is
  the default, and whether an offline Hindi pack exists for it, varies; Samsung has its own. Trace can detect this
  at runtime with `checkRecognitionSupport` and fall back to its own models. (The current API reference marks
  `createOnDeviceSpeechRecognizer` as deprecated in a preview API level; check the final Android 17 API before
  relying on it. Choosing a service by name, as the probe does for Speech Services, doesn't depend on it.)
- **Recorder's speaker labels** come from Google's own on-device diarization model ("Turn-to-Diarize"). It isn't
  available to other apps.
- **Background.** Only with a microphone-type foreground service started while Trace is on screen. Trace's
  conversation recording already is one; transcription after Stop currently switches to `mediaProcessing` (#62),
  which this engine refuses. Imports would have to be started from the screen.
- **Speed.** Real time only: an hour of audio takes an hour, and the phone's one recognizer session is busy that
  whole time (other apps' voice typing would get "recognizer busy").
- **Speaker labels.** Keep Trace's diarization (#63) and join by time: each word has a timestamp, each diarization
  turn has a start and end, so each word goes to the speaker talking at its timestamp, and a new line starts when the
  speaker changes. The two run independently (diarization doesn't need the transcript).

## Recommendation

Don't replace IndicConformer with Google's engine (decision #80). It's the best to read, but it drops more speech,
takes as long as the recording, only runs in a microphone-type service, isn't on every phone, and its offline
behaviour is Google's promise, not Trace's.

If it is ever added, it should be an opt-in live transcript while recording (#82): real time costs nothing then, the
microphone service is already running, and Trace's own transcript would still be made afterwards. The higher-value
work is on Trace's side: the speaker labels and punctuation.
