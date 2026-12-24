# Rules for R8, the release-build shrinker, applied to any app that uses this module.
#
# sherpa-onnx's native code reaches into the Kotlin classes in com.k2fsa.sherpa.onnx
# by name: it reads config fields like "encoder" or "numThreads" and creates
# result objects. R8 can't see those uses, so without this rule it would rename
# or delete them and the app would crash the moment a model loads.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# ONNX Runtime's Java API is called from its native library by name (decisions 540-549).
-keep class ai.onnxruntime.** { *; }

# sherpa-onnx's native code calls VoicesCallback.invoke(int, int, long) by name (decision 862).
-keep class app.trace.speech.VoicesCallback { *; }
