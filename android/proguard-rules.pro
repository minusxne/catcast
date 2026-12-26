# R8 only removes unused code, mostly icons. Names stay, so stack traces are readable.
-dontobfuscate

# NewPipeExtractor and what it loads by reflection or scripting
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-keep class com.grack.nanojson.** { *; }
-keep class com.google.protobuf.** { *; }
-keep class org.jsoup.** { *; }
-keep class javax.jmdns.** { *; }

-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn org.mozilla.javascript.**
-dontwarn org.jspecify.annotations.**
-dontwarn com.google.re2j.**
-dontwarn org.slf4j.**
