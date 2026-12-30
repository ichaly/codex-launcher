package com.github.x0x0b.codexlauncher.terminal

import com.jediterm.terminal.HyperlinkStyle
import com.jediterm.terminal.emulator.mouse.TerminalMouseListener
import com.jediterm.terminal.ui.TerminalPanel
import java.awt.Cursor
import java.awt.event.MouseEvent
import java.awt.event.MouseListener
import java.awt.event.MouseMotionAdapter

/** Keep JediTerm's native link click, but don't also send the same gesture to the TUI. */
internal object ClassicLinkClicks {
    fun install(panel: TerminalPanel) {
        // JediTerm only updates the cursor when the link changes. If another UI component
        // replaced the hand, check the cell after JediTerm handles the next move.
        panel.addMouseMotionListener(object : MouseMotionAdapter() {
            private var hadHand = false

            override fun mouseMoved(event: MouseEvent) {
                val current = panel.cursor.type
                if (hadHand && (current == Cursor.DEFAULT_CURSOR || current == Cursor.TEXT_CURSOR)) {
                    val link = onLink(panel, event) ?: return // Busy buffer: retry on the next move.
                    if (link) panel.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                }
                hadHand = panel.cursor.type == Cursor.HAND_CURSOR
            }
        })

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

    private fun onLink(panel: TerminalPanel, event: MouseEvent): Boolean? {
        val buffer = panel.terminalTextBuffer
        if (!buffer.tryLock()) return null
        try {
            val columns = buffer.width
            val rows = buffer.height
            if (columns <= 0 || rows <= 0) return false
            // Pixel width includes the left inset. Pixel height contains whole rows only.
            val width = panel.pixelWidth
            val height = panel.pixelHeight
            if (width < columns || height < rows || event.x !in (width % columns) until width ||
                event.y !in 0 until height) return false
            val column = (event.x - width % columns) / (width / columns)
            val row = event.y / (height / rows) + panel.verticalScrollModel.value
            if (row !in -buffer.historyLinesCount until rows) return false
            val style = buffer.getStyleAt(column, row) as? HyperlinkStyle ?: return false
            return style.highlightMode != HyperlinkStyle.HighlightMode.NEVER
        } finally {
            buffer.unlock()
        }
    }
}
