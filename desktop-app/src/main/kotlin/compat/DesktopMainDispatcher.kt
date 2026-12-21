@file:OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
package compat

import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.internal.MainDispatcherFactory

/** Dispatchers.Main на Desktop = поток Swing/AWT (EDT). Подключается через META-INF/services (DesktopMainDispatcherFactory). */
class SwingMainDispatcher(private val isImmediate: Boolean = false) : MainCoroutineDispatcher() {
    override val immediate: MainCoroutineDispatcher get() = if (isImmediate) this else SwingMainDispatcher(true)
    override fun isDispatchNeeded(context: CoroutineContext): Boolean = !isImmediate || !SwingUtilities.isEventDispatchThread()
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (isImmediate && SwingUtilities.isEventDispatchThread()) block.run() else SwingUtilities.invokeLater(block)
    }
}

class DesktopMainDispatcherFactory : MainDispatcherFactory {
    override val loadPriority: Int = 10000
    override fun createDispatcher(allFactories: List<MainDispatcherFactory>): MainCoroutineDispatcher = SwingMainDispatcher(false)
}
