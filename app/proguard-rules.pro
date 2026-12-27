# Veil Browser R8 / ProGuard rules
-optimizationpasses 5
-dontusemixedcaseclassnames
-repackageclasses 'v'
-allowaccessmodification

# Strip verbose debug logs in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Keep WebView JS interfaces if any are added in future
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
