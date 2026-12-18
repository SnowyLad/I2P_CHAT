-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
\n# Keep the narrowly-scoped JavaScript bridge methods visible to WebView in release builds.\n-keepattributes *Annotation*\n-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }\n