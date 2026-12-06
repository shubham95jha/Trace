# LiteRT-LM's native library calls back into its Kotlin classes by name
# (callbacks, configs, responses) and reads them with reflection/Gson.
# If R8 renamed or removed them, the release build would crash on first use.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
-dontwarn com.google.ai.edge.litert.**
