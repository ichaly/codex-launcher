package com.github.x0x0b.codexlauncher.terminal

import com.jediterm.terminal.TerminalOutputStream
import com.jediterm.terminal.emulator.mouse.MouseMode
import com.jediterm.terminal.model.CharBuffer
import com.jediterm.terminal.model.hyperlinks.LinkInfo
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
        val filter = ClassicPathFilter { fail() }
        for (line in listOf("1.1.29", "v2.0.0-rc.1", "• 本地源码：1.1.29", "1.1.29这个版本号升级了吗?",
            "已安装 1.1.28。", "127.0.0.1:4173", "3.14", "v1.2-beta")) {
            assertNull(line, filter.apply(line))
        }
        for (name in listOf("README.md", ".env", "archive.7z", "中文.文档", "1.1.29.zip", "example-2.0.1.jar", "./1.1.29")) {
            assertNotNull(name, filter.apply(name))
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
            widget.addHyperlinkFilter { LinkResult(listOf(LinkResultItem(0, it.length, LinkInfo { navigations++ }))) }
            widget.terminalTextBuffer.writeString(0, 1, CharBuffer("GitHub (https://github.com)"))
            fun click(x: Int) {
                for (id in listOf(MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_PRESSED,
                    MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED)) {
                    val move = id == MouseEvent.MOUSE_MOVED
                    panel.dispatchEvent(MouseEvent(panel, id, System.currentTimeMillis(), MouseEvent.META_DOWN_MASK,
                        x, 4, if (move) 0 else 1, false, if (move) 0 else MouseEvent.BUTTON1))
                }
            }
            click(12)
            assertEquals(1, navigations)
            assertTrue(reports > 0)
            reports = 0
            ClassicLinkClicks.install(panel)
            click(12)
            assertEquals(2, navigations)
            assertEquals(0, reports)
            click(100)
            assertEquals(3, navigations)
            assertEquals(0, reports)
            click(500)
            assertTrue(reports > 0)
            assertEquals(3, navigations)
        } finally {
            widget.close()
        }
    }
}
