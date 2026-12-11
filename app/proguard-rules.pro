# R8 / ProGuard rules for LUN-Gx3pro release builds

-repackageclasses 'o'
-allowaccessmodification
-optimizationpasses 3

# Preserve JavaScript bridge used by CarKeyboard WebView
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface,Annotation,Signature,InnerClasses,EnclosingMethod

# Keep protocol classes and enums used for USB / AA framing
-keep class app.aadrive.protocol.** { *; }

# Keep BuildConfig fields
-keepclassmembers class app.x3pro.BuildConfig {
    public static final <fields>;
}

# Strip verbose and debug logs in release
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# Suppress harmless R8 warnings from optional dependencies
-dontwarn org.mockito.**
-dontwarn javax.annotation.**
