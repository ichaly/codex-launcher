package com.github.x0x0b.codexlauncher.terminal

import com.jediterm.terminal.TerminalOutputStream
import com.jediterm.terminal.emulator.mouse.MouseMode
import com.jediterm.terminal.model.CharBuffer
import java.awt.Cursor
import com.jediterm.terminal.model.hyperlinks.LinkResult
import com.jediterm.terminal.model.hyperlinks.LinkResultItem
import com.jediterm.terminal.ui.JediTermWidget
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider
import java.awt.event.MouseEvent
import org.junit.Assert.*
import org.junit.Test

class ClassicLinkClicksTest {
    @Test
    fun versionsAreNotFiles() {
        val filter = syntaxFilter { fail() }
        for (line in listOf("1.1.29", "v2.0.0-rc.1", "• 本地源码：1.1.29", "1.1.29这个版本号升级了吗?",
            "已安装 1.1.28。", "127.0.0.1:4173", "3.14", "v1.2-beta")) {
            assertNull(line, filter.apply(line))
        }
        for (name in listOf("README.md", ".env", "archive.7z", "中文.文档", "1.1.29.zip", "example-2.0.1.jar", "./1.1.29")) {
            assertNotNull(name, filter.apply(name))
        }
    }

    @Test
    fun plainUrlAndVerifiedFileShowHandAndOpenOnceWithoutModifiers() {
        val widget = JediTermWidget(120, 10, DefaultSettingsProvider())
        try {
            val panel = widget.terminalPanel
            ClassicLinkClicks.install(panel)
            val opened = mutableListOf<String>()
            val url = "https://github.com/ichaly/codex-launcher#readme"
            widget.addAsyncHyperlinkFilter(ClassicPathFilter(
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
                { it.takeIf { path -> path.name == "README.md" } },
                { opened.add(it.toString()) },
            ) { opened.add(it.name) })
            fun click(text: String, hand: Boolean) {
                widget.terminalTextBuffer.writeString(0, 1, CharBuffer(text.padEnd(80)))
                for (id in listOf(MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_PRESSED,
                    MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED)) {
                    val move = id == MouseEvent.MOUSE_MOVED
                    panel.dispatchEvent(MouseEvent(panel, id, System.currentTimeMillis(), 0,
                        12, 4, if (move) 0 else 1, false, if (move) 0 else MouseEvent.BUTTON1))
                    if (move) assertEquals(text, hand, panel.cursor.type == Cursor.HAND_CURSOR)
                }
            }
            click(url, true)
            click("missing.md", false)
            click("README.md", true)
            click("ordinary text", false)
            assertEquals(listOf(url, "README.md"), opened)
        } finally {
            widget.close()
        }
    }

    @Test
    fun restoresOverriddenCursorAcrossEntireLinkRowWithoutNavigating() {
        val widget = JediTermWidget(120, 10, DefaultSettingsProvider())
        try {
            val panel = widget.terminalPanel
            ClassicLinkClicks.install(panel)
            widget.addHyperlinkFilter(syntaxFilter({ fail() }) { fail() })
            val buffer = widget.terminalTextBuffer
            val height = panel.pixelHeight / buffer.height
            assertTrue(height > 1)
            fun move(x: Int, y: Int) {
                panel.dispatchEvent(MouseEvent(panel, MouseEvent.MOUSE_MOVED, 0, 0, x, y, 0, false))
            }
            for (text in listOf("https://github.com", "README.md")) {
                buffer.writeString(0, 2, CharBuffer(text.padEnd(60)))
                move(12, height)
                assertEquals(Cursor.HAND_CURSOR, panel.cursor.type)
                for (y in height until 2 * height) {
                    panel.cursor = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR)
                    move(14, y)
                    assertEquals("$text at y=$y", Cursor.HAND_CURSOR, panel.cursor.type)
                }
                move(14, 2 * height)
                assertNotEquals(Cursor.HAND_CURSOR, panel.cursor.type)
                move(12, height)
                panel.cursor = Cursor.getDefaultCursor()
                move(15, height + 1)
                assertEquals(Cursor.HAND_CURSOR, panel.cursor.type)
                move(420, height)
                assertNotEquals(Cursor.HAND_CURSOR, panel.cursor.type)
            }
        } finally {
            widget.close()
        }
    }

    @Test
    fun nativeClickDoesNotAlsoSendMouseReports() {
        val widget = JediTermWidget(120, 10, DefaultSettingsProvider())
        try {
            val panel = widget.terminalPanel
            var reports = 0
            var navigations = 0
            widget.terminal.setTerminalOutput(object : TerminalOutputStream {
                override fun sendBytes(bytes: ByteArray, userInput: Boolean) { reports++ }
                override fun sendString(string: String, userInput: Boolean) { reports++ }
            })
            widget.terminal.setMouseMode(MouseMode.MOUSE_REPORTING_NORMAL)
            // Include an overlapping built-in URL match, as in the IDE.
            widget.addHyperlinkFilter { LinkResult(listOf(LinkResultItem(8, 26,
                com.jediterm.terminal.model.hyperlinks.LinkInfo { navigations++ }))) }
            widget.addHyperlinkFilter(syntaxFilter({ navigations++ }) { fail() })
            widget.terminalTextBuffer.writeString(0, 1, CharBuffer("GitHub (https://github.com)"))
            fun click(x: Int) {
                for (id in listOf(MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_PRESSED,
                    MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED)) {
                    val move = id == MouseEvent.MOUSE_MOVED
                    panel.dispatchEvent(MouseEvent(panel, id, System.currentTimeMillis(), 0,
                        x, 4, if (move) 0 else 1, false, if (move) 0 else MouseEvent.BUTTON1))
                }
            }
            click(12)
            assertEquals(1, navigations)
            assertTrue(reports > 0)
            reports = 0
            ClassicLinkClicks.install(panel)
            click(12)
            assertEquals(Cursor.HAND_CURSOR, panel.cursor.type)
            assertEquals(2, navigations)
            assertEquals(0, reports)
            click(100)
            assertEquals(3, navigations)
            assertEquals(0, reports)
            assertEquals(Cursor.HAND_CURSOR, panel.cursor.type)
            click(500)
            assertNotEquals(Cursor.HAND_CURSOR, panel.cursor.type)
            assertTrue(reports > 0)
            assertEquals(3, navigations)
        } finally {
            widget.close()
        }
    }
}
