package com.minidaw.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var ui: UiState
    private var started = false

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() { if (::ui.isInitialized && ui.hud.full) ui.hud.full = false else super.onBackPressed() }   // Back закрывает полноэкранный TEL

    private fun startEngine(mic: Boolean) { if (!started) { started = true; ui.start(mic) } }

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> startEngine(r[Manifest.permission.RECORD_AUDIO] == true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui = UiState(applicationContext)
        val need = ArrayList<String>().apply {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.READ_MEDIA_AUDIO) else add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) startEngine(true) else perms.launch(need.toTypedArray())
        installCrashLog()
        requestFocus()
        setContent { TreeTheme { Root(ui) } }
    }

    /** Kotlin-исключения пишутся в crash.txt; при следующем запуске текст копируется в буфер обмена и показывается в сообщении. (Падения нативного кода: adb logcat -b crash.) */
    private fun installCrashLog() {
        val f = java.io.File(filesDir, "crash.txt")
        if (f.exists()) runCatching {
            val txt = f.readText(); f.delete()
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("TreeDAW crash", txt))
            ui.message = "Previous crash copied to clipboard: " + txt.lineSequence().take(2).joinToString(" | ")
        }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            runCatching { f.writeText("thread=${th.name} sdk=${Build.VERSION.SDK_INT} ${Build.MODEL}\n" + android.util.Log.getStackTraceString(e)) }
            prev?.uncaughtException(th, e)
        }
    }

    private var focusReq: android.media.AudioFocusRequest? = null
    /** Аудиофокус: звонок, будильник или другое приложение забрали звук - останавливаем транспорт, а не играем поверх. */
    private fun requestFocus() {
        val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        val req = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { change ->
                if (change == android.media.AudioManager.AUDIOFOCUS_LOSS || change == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) runOnUiThread { if (ui.playing) ui.stop() }
            }.build()
        focusReq = req
        runCatching { am.requestAudioFocus(req) }
    }

    override fun dispatchKeyEvent(e: android.view.KeyEvent): Boolean {
        if (e.action == android.view.KeyEvent.ACTION_DOWN && e.isCtrlPressed) {
            when (e.keyCode) {
                android.view.KeyEvent.KEYCODE_Z -> { if (e.isShiftPressed) ui.redo() else ui.undo(); return true }
                android.view.KeyEvent.KEYCODE_Y -> { ui.redo(); return true }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onStart() { super.onStart(); ui.resumeInput(); ui.startAutosave() }
    override fun onStop() { ui.suspendInput(); super.onStop() }

    override fun onPause() { runCatching { ui.autosave() }; super.onPause() }

    override fun onDestroy() { runCatching { focusReq?.let { (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).abandonAudioFocusRequest(it) } }; ui.browserStopPreview(); ui.midi.stop(); Native.nativeStop(); super.onDestroy() }
}
