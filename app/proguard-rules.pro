-keep class org.libreoffice.** { *; }
-dontwarn org.libreoffice.**
# Readable stack traces in the in-app crash report.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
