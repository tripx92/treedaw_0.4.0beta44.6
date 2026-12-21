package com.minidaw.app

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// Android-only: справочник Strudel в WebView (Desktop: см. desktop-app/.../GuideDialog.kt)
/** Мост JS → Kotlin: кнопка «Try» в HTML вызывает Android.tryCode(code). Вызывается из потока WebView, поэтому уходим в главный. */
private class GuideBridge(val onTry: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @JavascriptInterface fun tryCode(code: String?) { if (!code.isNullOrBlank()) main.post { onTry(code) } }
}

/** Справочник Strudel: локальный HTML (RU/EN по Lang.ru) в WebView с тёмным фоном. «Try» вставляет код в редактор и запускает воспроизведение. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StrudelGuideDialog(onClose: () -> Unit, onTry: (String) -> Unit) {
    val url = if (Lang.ru) "file:///android_asset/strudel_guide_ru.html" else "file:///android_asset/strudel_guide_en.html"
    val latest by rememberUpdatedState(onTry)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize(0.96f).background(Color(0xFF1E1E1E)).border(1.dp, Color(0xFF454545))) {
            Row(Modifier.fillMaxWidth().background(Color(0xFF262626)).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (Lang.ru) "Strudel — справочник" else "Strudel guide", color = Color(0xFFFF764D), fontSize = 13.sp, modifier = Modifier.weight(1f))
                Btn(if (Lang.ru) "Закрыть" else "Close", false, Modifier.width(80.dp).height(30.dp)) { onClose() }
            }
            AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(0xFF1E1E1E.toInt())
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false      // только assets через file:///android_asset
                    settings.allowContentAccess = false
                    webViewClient = WebViewClient()
                    addJavascriptInterface(GuideBridge { latest(it) }, "Android")
                    loadUrl(url)
                }
            }, onRelease = { it.removeJavascriptInterface("Android"); it.destroy() })
        }
    }
}
