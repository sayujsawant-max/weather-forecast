# Keep the JS bridge entry point used by the WebView diorama.
-keepclassmembers class com.example.weatherdiorama.** {
    @android.webkit.JavascriptInterface <methods>;
}
