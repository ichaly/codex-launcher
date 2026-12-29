package com.github.x0x0b.codexlauncher.terminal

import com.jediterm.terminal.emulator.mouse.TerminalMouseListener
import com.jediterm.terminal.ui.TerminalPanel
import java.awt.Cursor
import java.awt.event.MouseEvent
import java.awt.event.MouseListener

/** Keep JediTerm's native link click, but don't also send the same gesture to the TUI. */
internal object ClassicLinkClicks {
    fun install(panel: TerminalPanel) {
        // JediTerm has no public switch for individual mouse reports. Match only the
        // forwarding adapter by its constructor, without relying on anonymous class numbers.
        val forwarder = panel.mouseListeners.singleOrNull { listener ->
            listener.javaClass.enclosingClass == TerminalPanel::class.java &&
                listener.javaClass.declaredConstructors.any { TerminalMouseListener::class.java in it.parameterTypes }
        } ?: return
        panel.removeMouseListener(forwarder)
        panel.addMouseListener(object : MouseListener by forwarder {
            private var localPress = false

            override fun mousePressed(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1) {
                    localPress = panel.cursor.type == Cursor.HAND_CURSOR
                    if (localPress) return
                }
                forwarder.mousePressed(event)
            }

            override fun mouseReleased(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1 && localPress) {
                    localPress = false
                    return
                }
                forwarder.mouseReleased(event)
            }
        })
    }
}
