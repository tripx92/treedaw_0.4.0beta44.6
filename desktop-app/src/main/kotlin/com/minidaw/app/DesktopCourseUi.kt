package com.minidaw.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*

/** Интерактивный курс «Learn TreeDAW» на Desktop: HTML открывается в системном браузере (локальный сервер), кнопки уроков переключают вкладки приложения. */
@Composable
fun CourseDialog(ui: UiState) {
    val page = if (Lang.ru) "learn_treedaw_ru.html" else "learn_treedaw_en.html"
    LaunchedEffect(page) {
        LocalWeb.onGo = { name ->
            when (name) {
                "session" -> ui.tab = 0; "arrange" -> ui.tab = 1; "clip" -> ui.tab = 2; "mixer" -> ui.tab = 3
                "code", "strudel" -> ui.tab = 4; "tree" -> ui.tab = 5
            }
            ui.dialog = if (name == "harmony") "harmony" else null
        }
        LocalWeb.open(page)
    }
    AlertDialog(onDismissRequest = { ui.dialog = null }, title = { Text("Learn TreeDAW") },
        text = { Text(L("Курс открыт в браузере. Кнопки уроков переключают вкладки TreeDAW; прогресс хранится в браузере.", "The course opened in your browser. Lesson buttons switch TreeDAW tabs; progress is stored in the browser.")) },
        confirmButton = { TextButton(onClick = { LocalWeb.open(page) }) { Text(L("Открыть снова", "Open again")) } },
        dismissButton = { TextButton(onClick = { ui.dialog = null }) { Text(L("Закрыть", "Close")) } })
}
