# Keep methods exposed to JavaScript (blob/data downloads).
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
