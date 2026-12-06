# sherpa-onnx Kotlin API (vendored)

These Kotlin files are copied **unchanged** from sherpa-onnx, so the native library
`libsherpa-onnx-jni.so` can be called from Kotlin.

- Source: https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3/sherpa-onnx/kotlin-api
- Tag v2.0.3 = commit `38016c6e0622e90bf417c35e8b47e0eb805af417`
- License: Apache-2.0 (`LICENSE` in this folder), copyright Xiaomi Corporation and contributors.

Only the files for offline (whole-clip) speech recognition, voice-activity detection
and (since Conversation mode, DECISIONS.md #59) speaker diarization and speaker voiceprints
are here. Trace's own code (`app.trace.speech`) is the only thing that uses them.
`Speaker.kt` needs `OnlineStream.kt` (the voiceprint extractor feeds audio through an
"online" stream); Trace uses no live recognition.

## Rules

- **Never edit these files.** The native library reads their classes and fields by name
  (JNI). A renamed field, or a file from a different sherpa-onnx version than the `.so`,
  crashes the app when a model loads. Keeping them byte-identical also makes an upgrade
  a plain copy plus diff.
- **Upgrade together:** a new sherpa-onnx version means new copies of these files *and*
  a new `.so` (update `speech/sherpa-onnx.sha256` and `scripts/get-sherpa-onnx.sh`).
- **Keep the package name** `com.k2fsa.sherpa.onnx`: the native functions are named
  after it (e.g. `Java_com_k2fsa_sherpa_onnx_OfflineRecognizer_newFromFile`).

## SHA-256 of the files as downloaded (LF line endings)

```
829c7adc4db1324f21b9a9cbf5bf10eacf759714fe50956f48317c1ffef044f6  FeatureConfig.kt
fe926b6413f4d87e67c41feb21b8363923a67cbd3a5eb687b76390a5f1f7db60  HomophoneReplacerConfig.kt
a3b6e99892dd4c3c3c64e5d5c7ec480aa3ed5e5e1df76d80e65b3eb055ff8184  OfflineRecognizer.kt
5c90b7c060cdd0a2222cc935b54f69465a4a7544de29240bafe4d3a8d86dbb6e  OfflineStream.kt
d151a51a3e468bd4e830f833ce1eb5d7b9326e55273fe058c0b7b89b69318569  QnnConfig.kt
eaae2b8748b3ed1f44d7da83179a815494edced7dc3ce38376d573c4a1c50d9b  Vad.kt
8a9ada883d8cb802b4e70cc6770af20f4b7d85935a16b0b71974d22d55d0c90a  VersionInfo.kt
4017f3b1359f6c3f35a0c46ed4e939d2578fe7773c8686c786bd6a591e4b8921  OfflineSpeakerDiarization.kt
6b9f8de317e6a0bb51f0f29d940617b781cb31b190e1c725dd438231836c06ab  OnlineStream.kt
4dcc84f4cf0682e0e4da837ba00130d66ad7aec4f803af4c021de3434246e871  Speaker.kt
d90c0ce88dce309813e720ff46abba737401e7e562f9635ee13fd5b32ce106c6  SpeakerEmbeddingExtractorConfig.kt
cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30  LICENSE
```

`OfflineRecognizer.kt` is mostly a catalogue of example model configs
(`getOfflineModelConfig`) that Trace doesn't use; it stays for the "unchanged" rule,
and R8 drops the unused code from release builds.
