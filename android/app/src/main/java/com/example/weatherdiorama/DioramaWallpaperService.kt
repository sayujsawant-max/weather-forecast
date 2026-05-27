package com.example.weatherdiorama

import android.Manifest
import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.service.wallpaper.WallpaperService
import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat

/**
 * Live wallpaper that renders the exact same Three.js diorama as the app.
 *
 * Why the VirtualDisplay + Presentation dance instead of just drawing the WebView
 * onto the wallpaper's Canvas: WebGL is hardware-accelerated and renders *blank*
 * to a software Canvas (which is what `WallpaperService.Engine` hands you). So we
 * create a [VirtualDisplay] backed by the engine's Surface and show a [Presentation]
 * (a real, hardware-accelerated window) containing the WebView on it — the
 * Presentation composites correctly onto the wallpaper Surface.
 */
class DioramaWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = DioramaEngine()

    private inner class DioramaEngine : Engine() {
        private var displayManager: DisplayManager? = null
        private var virtualDisplay: VirtualDisplay? = null
        private var presentation: WebPresentation? = null
        private var webView: WebView? = null

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            rebuild(holder.surface, width, height)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            teardown()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            val wv = webView ?: return
            if (visible) {
                wv.onResume(); wv.resumeTimers()
                wv.evaluateJavascript("window.WX && window.WX.resume()", null)
            } else {
                wv.evaluateJavascript("window.WX && window.WX.pause()", null)
                wv.onPause(); wv.pauseTimers()
            }
        }

        // home-screen swipe -> gentle camera pan in the scene
        override fun onOffsetsChanged(
            xOffset: Float, yOffset: Float, xStep: Float, yStep: Float, xPixel: Int, yPixel: Int
        ) {
            webView?.evaluateJavascript("window.WX && window.WX.parallax($xOffset)", null)
        }

        override fun onDestroy() {
            super.onDestroy()
            teardown()
        }

        private fun rebuild(surface: Surface?, width: Int, height: Int) {
            teardown()
            if (surface == null || !surface.isValid || width <= 0 || height <= 0) return
            val dm = displayManager ?: return
            val density = resources.displayMetrics.densityDpi
            val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            val vd = runCatching {
                dm.createVirtualDisplay("diorama-wallpaper", width, height, density, surface, flags)
            }.getOrNull() ?: return
            virtualDisplay = vd
            val display = vd.display ?: return
            val pres = WebPresentation(this@DioramaWallpaperService, display) { wv ->
                webView = wv
                pushLocationIfPermitted()
            }
            runCatching { pres.show() }
            presentation = pres
        }

        private fun teardown() {
            presentation?.let { runCatching { it.dismiss() } }
            presentation = null
            webView?.let { runCatching { it.destroy() } }
            webView = null
            virtualDisplay?.let { runCatching { it.release() } }
            virtualDisplay = null
        }

        // If the user already granted location to the app, mirror it here (a wallpaper
        // can't prompt). Otherwise the scene keeps its Mumbai default.
        private fun pushLocationIfPermitted() {
            val wv = webView ?: return
            val ctx = this@DioramaWallpaperService
            val granted = ContextCompat.checkSelfPermission(
                ctx, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
            requestLocationFix(ctx) { lat, lon ->
                wv.post { wv.evaluateJavascript("window.WX && window.WX.setCoords($lat, $lon)", null) }
            }
        }
    }

    /** A Presentation whose content is the diorama WebView; [onReady] fires once the page loads. */
    private class WebPresentation(
        outerContext: Context,
        display: Display,
        private val onReady: (WebView) -> Unit,
    ) : Presentation(outerContext, display) {

        @SuppressLint("SetJavaScriptEnabled")
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            val loader = WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
                .build()

            val web = WebView(context).apply {
                setBackgroundColor(0xFFBFE3FF.toInt())
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                webViewClient = object : WebViewClientCompat() {
                    override fun shouldInterceptRequest(
                        view: WebView, request: WebResourceRequest
                    ): WebResourceResponse? = loader.shouldInterceptRequest(request.url)

                    override fun onPageFinished(view: WebView, url: String) {
                        onReady(view)
                    }
                }
                // Mumbai shows instantly; setCoords overrides it if location is permitted.
                loadUrl("https://appassets.androidplatform.net/assets/weather-diorama.html?ui=off&city=Mumbai")
            }
            setContentView(web)
        }
    }
}
