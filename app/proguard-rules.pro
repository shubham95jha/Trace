# Rules for R8, the tool that shrinks the release, trial and daily builds. Libraries bring most of their own.

# ML Kit (reads text in images) starts these classes by the names in the manifest, with an empty constructor. R8 sees no
# code that calls it and removes it; then no text is ever found in an image, without a crash (decision 808).
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
