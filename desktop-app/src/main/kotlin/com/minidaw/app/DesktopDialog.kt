package com.minidaw.app

import androidx.compose.ui.window.DialogProperties

/** Desktop: у DialogProperties нет usePlatformDefaultWidth, ширину диалога задаёт его содержимое (fillMaxWidth(...)). */
fun wideDialogProperties(dismissOnClickOutside: Boolean = true): DialogProperties = DialogProperties(dismissOnClickOutside = dismissOnClickOutside)
