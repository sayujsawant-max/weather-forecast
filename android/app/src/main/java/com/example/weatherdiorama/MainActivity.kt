package com.example.weatherdiorama

import android.Manifest
import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/** One cell of the hourly strip (temperatures are metric; formatted at display time). */
data class HourCell(val label: String, val temp: Int, val code: Int, val isDay: Boolean, val pop: Int? = null)

/** One row of the 7-day panel (hi/lo metric). */
data class DayRow(val label: String, val code: Int, val hi: Int, val lo: Int)

/** UI state pushed up from the JS scene via the AndroidWX bridge. All temps/wind are
 *  metric; the native overlay converts on the fly per the °C/°F toggle. */
data class WeatherUi(
    val label: String = "—",
    val temp: Int = 0,
    val desc: String = "Loading…",
    val feels: Int = 0,
    val wind: Int = 0,
    val humidity: Int = 0,
    val hi: Int = 0,
    val lo: Int = 0,
    val isDay: Boolean = true,
    val ready: Boolean = false,
    val hours: List<HourCell> = emptyList(),
    val days: List<DayRow> = emptyList(),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DioramaScreen() }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DioramaScreen() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("wx", Context.MODE_PRIVATE) }

    var weather by remember { mutableStateOf(WeatherUi()) }
    var query by remember { mutableStateOf("") }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pageLoaded by remember { mutableStateOf(false) }
    var coords by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var imperial by remember { mutableStateOf(prefs.getBoolean("imperial", false)) }

    // sky-ish base colour beneath the WebView while it boots
    val base by animateColorAsState(
        if (weather.isDay) Color(0xFFBFE3FF) else Color(0xFF13203A), label = "base"
    )
    val ink = if (weather.isDay) Color(0xFF10243B) else Color(0xFFEAF2FF)

    // ---- location: ask once, then push the fix to the scene as setCoords(lat,lon) ----
    val askLocation = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) requestLocationFix(ctx) { lat, lon -> coords = lat to lon }
    }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) requestLocationFix(ctx) { lat, lon -> coords = lat to lon }
        else askLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    // push coords once the page is loaded AND we have a fix (handles either arriving first)
    LaunchedEffect(pageLoaded, coords, webView) {
        val wv = webView; val c = coords
        if (pageLoaded && wv != null && c != null) {
            wv.evaluateJavascript("window.WX && window.WX.setCoords(${c.first}, ${c.second})", null)
        }
    }

    // ---- pause/resume the WebGL loop with the Activity lifecycle (battery) ----
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, webView) {
        val obs = LifecycleEventObserver { _, event ->
            val wv = webView
            when (event) {
                Lifecycle.Event.ON_PAUSE -> wv?.apply {
                    evaluateJavascript("window.WX && window.WX.pause()", null); onPause(); pauseTimers()
                }
                Lifecycle.Event.ON_RESUME -> wv?.apply {
                    onResume(); resumeTimers(); evaluateJavascript("window.WX && window.WX.resume()", null)
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Box(Modifier.fillMaxSize().background(base)) {

        // ---------- 3D diorama background (WebView) ----------
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                // Serve bundled assets over an https origin so the live
                // weather fetch (Open-Meteo) passes CORS inside the WebView.
                val loader = WebViewAssetLoader.Builder()
                    .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(c))
                    .build()

                WebView(c).apply {
                    webView = this
                    setBackgroundColor(0xFFBFE3FF.toInt())
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false

                    webViewClient = object : WebViewClientCompat() {
                        override fun shouldInterceptRequest(
                            view: WebView, request: WebResourceRequest
                        ): WebResourceResponse? = loader.shouldInterceptRequest(request.url)

                        override fun onPageFinished(view: WebView, url: String) {
                            pageLoaded = true
                        }
                    }

                    addJavascriptInterface(object {
                        @JavascriptInterface
                        fun onWeather(json: String) {
                            val w = parseWeather(json)
                            post { weather = w } // hop to the UI thread
                        }
                    }, "AndroidWX")

                    // No hardcoded city: native geolocation drives the first render
                    // (Mumbai is the scene's own fallback until a fix arrives).
                    loadUrl(
                        "https://appassets.androidplatform.net/assets/weather-diorama.html?ui=off"
                    )
                }
            },
        )

        // ---------- native glass overlay ----------
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchPill(query, ink, Modifier.weight(1f), onChange = { query = it }) {
                    val city = query.trim()
                    if (city.isNotEmpty()) {
                        val js = "window.WX.setLocation(" + JSONObject.quote(city) + ")"
                        webView?.evaluateJavascript(js, null)
                    }
                }
                UnitToggle(imperial, ink) { imp ->
                    imperial = imp
                    prefs.edit().putBoolean("imperial", imp).apply()
                    val u = if (imp) "imperial" else "metric"
                    webView?.evaluateJavascript("window.WX && window.WX.setUnits('$u')", null)
                }
                WallpaperButton(ink) { launchWallpaperPicker(ctx) }
            }
            Spacer(Modifier.weight(1f))
            Readout(weather, ink, imperial)
        }
    }
}

/* ------------------------------------------------------------------------- */
/* helpers                                                                    */
/* ------------------------------------------------------------------------- */

private val HOUR_IN = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
private val HOUR_OUT = SimpleDateFormat("h a", Locale.getDefault())
private val DAY_IN = SimpleDateFormat("yyyy-MM-dd", Locale.US)
private val DAY_OUT = SimpleDateFormat("EEE", Locale.getDefault())

private fun hourLabel(iso: String, first: Boolean): String {
    if (first) return "Now"
    return runCatching { HOUR_OUT.format(HOUR_IN.parse(iso)!!) }
        .getOrDefault(iso.substringAfter('T').take(5))
}

private fun dayLabel(iso: String, first: Boolean): String {
    if (first) return "Today"
    return runCatching { DAY_OUT.format(DAY_IN.parse(iso)!!) }.getOrDefault(iso)
}

private fun parseWeather(json: String): WeatherUi {
    val o = JSONObject(json)
    val hours = ArrayList<HourCell>()
    o.optJSONArray("hours")?.let { arr ->
        for (i in 0 until arr.length()) {
            val h = arr.getJSONObject(i)
            hours.add(
                HourCell(
                    label = hourLabel(h.optString("time"), i == 0),
                    temp = h.optInt("temp"), code = h.optInt("code"),
                    isDay = h.optBoolean("isDay", true),
                    pop = if (h.has("pop") && !h.isNull("pop")) h.optInt("pop") else null,
                )
            )
        }
    }
    val days = ArrayList<DayRow>()
    o.optJSONArray("days")?.let { arr ->
        for (i in 0 until arr.length()) {
            val d = arr.getJSONObject(i)
            days.add(
                DayRow(
                    label = dayLabel(d.optString("time"), i == 0),
                    code = d.optInt("code"), hi = d.optInt("hi"), lo = d.optInt("lo"),
                )
            )
        }
    }
    return WeatherUi(
        label = o.optString("label", "—"),
        temp = o.optInt("temp"),
        desc = o.optString("desc"),
        feels = o.optInt("feels"),
        wind = o.optInt("wind"),
        humidity = o.optInt("humidity"),
        hi = o.optInt("hi"),
        lo = o.optInt("lo"),
        isDay = o.optBoolean("isDay", true),
        ready = true,
        hours = hours,
        days = days,
    )
}

// Open the system live-wallpaper preview for our service, falling back to the chooser.
private fun launchWallpaperPicker(ctx: Context) {
    val component = ComponentName(ctx, DioramaWallpaperService::class.java)
    val direct = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
        .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (direct.resolveActivity(ctx.packageManager) != null) {
        runCatching { ctx.startActivity(direct) }.onSuccess { return }
    }
    val chooser = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(chooser) }
}

private fun fmtTemp(metric: Int, imperial: Boolean): Int =
    if (imperial) Math.round(metric * 9f / 5f + 32f) else metric

private fun fmtWind(metric: Int, imperial: Boolean): Int =
    if (imperial) Math.round(metric * 0.621371f) else metric

private fun wmoGlyph(code: Int, isDay: Boolean): String = when (code) {
    0, 1 -> if (isDay) "☀️" else "🌙"
    2 -> "⛅"
    3 -> "☁️"
    45, 48 -> "🌫️"
    in 51..67, in 80..82 -> "🌧️"
    in 71..77, 85, 86 -> "❄️"
    in 95..99 -> "⛈️"
    else -> "⛅"
}

/* ------------------------------------------------------------------------- */
/* composables                                                                */
/* ------------------------------------------------------------------------- */

@Composable
private fun glass(isDay: Boolean) =
    if (isDay) Color.White.copy(alpha = 0.30f) else Color(0xFF14223C).copy(alpha = 0.42f)

@Composable
private fun SearchPill(
    value: String,
    ink: Color,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    Surface(
        color = glass(ink == Color(0xFF10243B)),
        shape = CircleShape,
        modifier = modifier.widthIn(max = 460.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = ink.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
            TextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                placeholder = { Text("Search a city…", color = ink.copy(alpha = 0.55f)) },
                textStyle = LocalTextStyle.current.copy(color = ink, fontSize = 16.sp, fontWeight = FontWeight.Medium),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = ink,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun UnitToggle(imperial: Boolean, ink: Color, onChange: (Boolean) -> Unit) {
    Surface(color = glass(ink == Color(0xFF10243B)), shape = CircleShape) {
        Row(Modifier.padding(3.dp)) {
            UnitSeg("°C", !imperial, ink) { onChange(false) }
            UnitSeg("°F", imperial, ink) { onChange(true) }
        }
    }
}

@Composable
private fun UnitSeg(text: String, active: Boolean, ink: Color, onClick: () -> Unit) {
    Surface(
        color = if (active) glass(ink == Color(0xFF10243B)) else Color.Transparent,
        shape = CircleShape,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text,
            color = if (active) ink else ink.copy(alpha = 0.6f),
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun WallpaperButton(ink: Color, onClick: () -> Unit) {
    Surface(
        color = glass(ink == Color(0xFF10243B)),
        shape = CircleShape,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Icon(
            Icons.Rounded.Wallpaper,
            contentDescription = "Set as live wallpaper",
            tint = ink.copy(alpha = 0.85f),
            modifier = Modifier.padding(11.dp).size(20.dp),
        )
    }
}

@Composable
private fun Readout(w: WeatherUi, ink: Color, imperial: Boolean) {
    // shed the forecast on short / landscape screens so nothing clips off the bottom
    val screenH = LocalConfiguration.current.screenHeightDp
    Column {
        Text(w.label, color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Row(verticalAlignment = Alignment.Top) {
            Text(
                "${fmtTemp(w.temp, imperial)}", color = ink, fontSize = 112.sp,
                fontWeight = FontWeight.Light, letterSpacing = (-3).sp,
            )
            Text("°", color = ink, fontSize = 46.sp, fontWeight = FontWeight.Light,
                modifier = Modifier.padding(top = 14.dp))
        }
        Text(
            w.desc, color = ink.copy(alpha = 0.95f),
            fontSize = 24.sp, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Medium,
        )
        if (w.ready) {
            Text(
                "H:${fmtTemp(w.hi, imperial)}°   L:${fmtTemp(w.lo, imperial)}°   ·   Feels ${fmtTemp(w.feels, imperial)}°",
                color = ink.copy(alpha = 0.62f), fontSize = 14.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Chip("WIND", "${fmtWind(w.wind, imperial)}", if (imperial) "mph" else "km/h", ink, Modifier.weight(1f))
                Chip("HUMIDITY", "${w.humidity}", "%", ink, Modifier.weight(1f))
                Chip("FEELS", "${fmtTemp(w.feels, imperial)}", "°", ink, Modifier.weight(1f))
            }
            if (screenH >= 600 && w.hours.isNotEmpty()) HourlyStrip(w.hours, ink, imperial)
            if (screenH >= 760 && w.days.isNotEmpty()) DailyPanel(w.days, ink, imperial)
        }
    }
}

@Composable
private fun HourlyStrip(hours: List<HourCell>, ink: Color, imperial: Boolean) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 14.dp),
    ) {
        items(hours) { h ->
            Surface(color = glass(ink == Color(0xFF10243B)), shape = RoundedCornerShape(16.dp)) {
                Column(
                    Modifier.width(58.dp).padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(h.label, color = ink.copy(alpha = 0.62f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text(wmoGlyph(h.code, h.isDay), fontSize = 18.sp, modifier = Modifier.padding(vertical = 3.dp))
                    Text("${fmtTemp(h.temp, imperial)}°", color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    val pop = h.pop
                    if (pop != null && pop >= 20) {
                        Text("$pop%", color = Color(0xFF5B9BD5), fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 1.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DailyPanel(days: List<DayRow>, ink: Color, imperial: Boolean) {
    val wkLo = days.minOf { it.lo }
    val wkHi = days.maxOf { it.hi }
    Surface(
        color = glass(ink == Color(0xFF10243B)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.padding(top = 8.dp).fillMaxWidth(),
    ) {
        Column {
            days.forEachIndexed { i, d ->
                if (i > 0) Spacer(Modifier.height(1.dp).fillMaxWidth().background(ink.copy(alpha = 0.10f)))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(d.label, color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(42.dp))
                    Text(wmoGlyph(d.code, true), fontSize = 16.sp, modifier = Modifier.width(22.dp))
                    Text("${fmtTemp(d.lo, imperial)}°", color = ink.copy(alpha = 0.62f), fontSize = 14.sp, modifier = Modifier.width(30.dp))
                    RangeBar(d.lo, d.hi, wkLo, wkHi, Modifier.weight(1f))
                    Text("${fmtTemp(d.hi, imperial)}°", color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(30.dp))
                }
            }
        }
    }
}

@Composable
private fun RangeBar(lo: Int, hi: Int, wkLo: Int, wkHi: Int, modifier: Modifier = Modifier) {
    val span = (wkHi - wkLo).coerceAtLeast(1).toFloat()
    val left = (lo - wkLo).toFloat().coerceAtLeast(0.001f)
    val mid = (hi - lo).toFloat().coerceAtLeast(span * 0.06f)
    val right = (wkHi - hi).toFloat().coerceAtLeast(0.001f)
    Row(modifier.height(5.dp)) {
        Spacer(Modifier.weight(left))
        Box(
            Modifier.weight(mid).fillMaxHeight().clip(CircleShape).background(
                Brush.horizontalGradient(listOf(Color(0xFF7FB1E6), Color(0xFFFFD27F)))
            )
        )
        Spacer(Modifier.weight(right))
    }
}

@Composable
private fun Chip(k: String, v: String, unit: String, ink: Color, modifier: Modifier = Modifier) {
    Surface(
        color = glass(ink == Color(0xFF10243B)),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier,
    ) {
        Column(Modifier.padding(13.dp)) {
            Text(k, color = ink.copy(alpha = 0.62f), fontSize = 11.sp,
                fontWeight = FontWeight.Medium, letterSpacing = 1.4.sp)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(v, color = ink, fontSize = 21.sp, fontWeight = FontWeight.Medium)
                Text(" $unit", color = ink.copy(alpha = 0.7f), fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 2.dp))
            }
        }
    }
}
