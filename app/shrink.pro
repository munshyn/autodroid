# What R8 must not rename or drop.

# Pages call these by name.
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }

# NewPipe runs YouTube's own JavaScript in Rhino, which finds its parts by name.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn com.google.re2j.**

# protobuf-lite reads its messages' fields by name.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }

# Error reports stay readable.
-keepattributes SourceFile,LineNumberTable
