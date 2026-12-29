package com.github.x0x0b.codexlauncher.terminal

import com.jediterm.terminal.HyperlinkStyle
import com.jediterm.terminal.ui.JediTermWidget
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider
import com.jediterm.terminal.model.CharBuffer
import org.junit.Assert.*
import org.junit.Test

class ClassicPathFilterTest {
    @Test
    fun classicBuffer_preservesChineseCellsAndOnlyNavigatesOnce() {
        val calls = mutableListOf<TerminalPath>()
        val widget = JediTermWidget(160, 10, DefaultSettingsProvider())
        val buffer = widget.terminalTextBuffer
        widget.addHyperlinkFilter(ClassicPathFilter { calls.add(it) })
        val text = "  /Users/example/Desktop/中\uE000文\uE000 测\uE000试\uE000.md:12:3"
        buffer.writeString(0, 1, CharBuffer(text))
        val first = buffer.getStyleAt(2, 0) as HyperlinkStyle
        val last = buffer.getStyleAt(text.lastIndex, 0) as HyperlinkStyle
        assertSame(first.linkInfo, last.linkInfo)
        assertTrue(calls.isEmpty())
        last.linkInfo.navigate()
        assertEquals("/Users/example/Desktop/中文 测试.md", calls.single().name)
        assertEquals(11, calls.single().line)
        assertEquals(2, calls.single().column)
        widget.close()
    }

    @Test
    fun nativeWebLinksAreNotRegisteredAgain() {
        val filter = ClassicPathFilter { fail() }
        assertNull(filter.apply("• GitHub (https://github.com)"))
        assertNull(filter.apply("https://github.com/ichaly/codex-launcher"))
        assertEquals(2, filter.apply("src/a.kt ../src/b.kt")!!.items.size)
    }
}
