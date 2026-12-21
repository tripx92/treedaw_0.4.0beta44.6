package com.minidaw.app

import androidx.compose.ui.window.DialogProperties

/** Свойства широкого диалога. Android: окно на всю ширину. На Desktop эта функция заменена версией из :desktop-app (там нет usePlatformDefaultWidth). */
fun wideDialogProperties(dismissOnClickOutside: Boolean = true): DialogProperties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = dismissOnClickOutside)
