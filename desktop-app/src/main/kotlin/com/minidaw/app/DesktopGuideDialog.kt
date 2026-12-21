package com.minidaw.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*

/** Справочник Strudel на Desktop: открывается в браузере; «Try» в странице вставляет код в редактор и запускает воспроизведение. */
@Composable
fun StrudelGuideDialog(onClose: () -> Unit, onTry: (String) -> Unit) {
    val page = if (Lang.ru) "strudel_guide_ru.html" else "strudel_guide_en.html"
    val latest by rememberUpdatedState(onTry)
    LaunchedEffect(page) { LocalWeb.onTry = { latest(it) }; LocalWeb.open(page) }
    AlertDialog(onDismissRequest = onClose, title = { Text(L("Strudel — справочник", "Strudel guide")) },
        text = { Text(L("Справочник открыт в браузере. Кнопка Try вставит пример в редактор.", "The guide opened in your browser. The Try button inserts the example into the editor.")) },
        confirmButton = { TextButton(onClick = { LocalWeb.open(page) }) { Text(L("Открыть снова", "Open again")) } },
        dismissButton = { TextButton(onClick = onClose) { Text(L("Закрыть", "Close")) } })
}
