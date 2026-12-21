package com.minidaw.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize

/** Состояние Shift/Ctrl с клавиатуры (обновляется оконным обработчиком клавиш Desktop; на Android всегда false). */
object MouseMods { @Volatile var shift = false; @Volatile var ctrl = false }

/** Курсоры мыши. Desktop подменяет resizeH стрелками изменения размера (java.awt.Cursor), на Android остаётся Hand. */
object Cursors {
    var hand: PointerIcon = PointerIcon.Hand
    var resizeH: PointerIcon = PointerIcon.Hand
}

/**
 * Десктопное поведение мыши поверх обычных жестов (Initial-проход, поэтому стоит ПЕРВЫМ в цепочке модификаторов):
 *  - onSecondary: правая кнопка (при ctrlClick - ещё и Ctrl+клик); событие съедается, тап-детекторы ниже его не видят;
 *  - onWheel(dy, позиция): колесо; вернуть true, если событие обработано (тогда оно съедается и вложенный скролл не срабатывает);
 *  - hover(позиция, размер): курсор над элементом (null = не менять).
 */
fun Modifier.mouseButtons(
    ctrlClick: Boolean = false,
    onSecondary: ((Offset) -> Unit)? = null,
    onWheel: ((Float, Offset) -> Boolean)? = null,
    hover: ((Offset, IntSize) -> PointerIcon?)? = null,
): Modifier = composed {
    val sec = rememberUpdatedState(onSecondary); val whl = rememberUpdatedState(onWheel); val hov = rememberUpdatedState(hover)
    var icon by remember { mutableStateOf(PointerIcon.Default) }
    val base = if (hover != null) Modifier.pointerHoverIcon(icon) else Modifier
    base.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val ch = ev.changes.firstOrNull() ?: continue
                when (ev.type) {
                    PointerEventType.Press -> {
                        val s = sec.value
                        if (s != null && (ev.buttons.isSecondaryPressed || (ctrlClick && MouseMods.ctrl && ev.buttons.isPrimaryPressed))) { ch.consume(); s(ch.position) }
                    }
                    PointerEventType.Scroll -> {
                        val w = whl.value; val dy = ch.scrollDelta.y
                        if (w != null && dy != 0f && w(dy, ch.position)) ev.changes.forEach { it.consume() }
                    }
                    PointerEventType.Move, PointerEventType.Enter -> {
                        val h = hov.value
                        if (h != null) { val n = h(ch.position, size) ?: PointerIcon.Default; if (n != icon) icon = n }
                    }
                    else -> {}
                }
            }
        }
    }
}
