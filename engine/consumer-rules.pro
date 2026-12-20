# JNI looks these up by name (messageRetrieved / messageRetrievedLOKit, handle fields).
-keep class org.libreoffice.** { *; }
-keepclassmembers class org.libreoffice.** { native <methods>; private *; }
