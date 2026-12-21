package androidx.compose.ui.platform

import androidx.compose.runtime.compositionLocalOf

/** Размер окна в dp; Main.kt переопределяет его по фактическим размерам окна. */
class Configuration(val screenWidthDp: Int = 1440, val screenHeightDp: Int = 900)
val LocalConfiguration = compositionLocalOf { Configuration() }
