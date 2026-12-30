package com.github.x0x0b.codexlauncher.terminal

import com.jediterm.terminal.HyperlinkStyle
import com.jediterm.terminal.ui.JediTermWidget
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider
import com.jediterm.terminal.model.CharBuffer
import org.junit.Assert.*
import org.junit.Test
import com.jediterm.terminal.model.hyperlinks.HyperlinkFilter
import com.jediterm.terminal.model.hyperlinks.AsyncHyperlinkFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

// Syntax fixtures accept every parsed path. Platform tests below use real files.
internal fun syntaxFilter(browse: (java.net.URI) -> Unit = { fail() }, open: (TerminalPath) -> Unit): HyperlinkFilter {
    val filter = ClassicPathFilter(CoroutineScope(Dispatchers.Unconfined), { it }, browse, open)
    return HyperlinkFilter { text ->
        filter.apply(object : AsyncHyperlinkFilter.LineInfo {
            override val line = text
        }).join()
    }
}

class ClassicPathFilterTest {
    @Test
    fun spacesInDirectoryAndFilePreserveFullClickableRange() {
        val widget = JediTermWidget(240, 10, DefaultSettingsProvider())
        val dir = java.nio.file.Files.createTempDirectory("Desktop Pictures")
        try {
            val actual = java.nio.file.Path.of("/System/Library/Desktop Pictures/Mac Blue.heic")
            val fixture = java.nio.file.Files.createFile(dir.resolve("Mac Blue.heic"))
            val opened = mutableListOf<String>()
            widget.addAsyncHyperlinkFilter(ClassicPathFilter(
                CoroutineScope(Dispatchers.Unconfined),
                { path -> path.takeIf { java.nio.file.Files.isRegularFile(java.nio.file.Path.of(it.name)) } },
                { fail() },
            ) { opened.add(it.name) })
            val files = listOf(fixture, actual).filter { java.nio.file.Files.isRegularFile(it) }
            val buffer = widget.terminalTextBuffer
            files.forEachIndexed { index, file ->
                val text = "  $file"
                buffer.writeString(0, index + 1, CharBuffer(text))
                val first = buffer.getStyleAt(2, index) as HyperlinkStyle
                for (x in 2..text.lastIndex) {
                    assertSame(first.linkInfo, (buffer.getStyleAt(x, index) as HyperlinkStyle).linkInfo)
                }
                first.linkInfo.navigate()
            }
            assertEquals(files.map { it.toString() }, opened)
        } finally {
            widget.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun classicBuffer_preservesChineseCellsAndOnlyNavigatesOnce() {
        val calls = mutableListOf<TerminalPath>()
        val widget = JediTermWidget(160, 10, DefaultSettingsProvider())
        val buffer = widget.terminalTextBuffer
        widget.addHyperlinkFilter(syntaxFilter { calls.add(it) })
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
    fun slashMenuAndPartialInputStayPlainInClassicBuffer() {
        val widget = JediTermWidget(160, 12, DefaultSettingsProvider())
        try {
            widget.addHyperlinkFilter(syntaxFilter { fail() })
            val buffer = widget.terminalTextBuffer
            listOf(
                "› /resume  resume a saved chat",
                "  /review  review my current changes and find issues",
                "  /rename  rename the current thread",
                "  /recap   summarize the current conversation now",
                "› /re", "/r", "❯ /new-command_2  see README.md and src/demo.kt",
                "  /foo  帮\uE000助\uE000文\uE000档\uE000", "› /review src/main.kt",
            ).forEachIndexed { index, text ->
                buffer.writeString(0, index + 1, CharBuffer(text))
                for (x in text.indices) assertFalse(text, buffer.getStyleAt(x, index) is HyperlinkStyle)
            }
        } finally {
            widget.close()
        }
    }

    @Test
    fun labelAndUrlHaveOneDestinationPerRange() {
        val opened = mutableListOf<String>()
        val filter = syntaxFilter({ opened.add(it.toString()) }) { fail() }
        val url = "https://github.com/ichaly/codex-launcher#readme"
        val rendered = filter.apply("• GitHub ($url)")!!.items
        assertEquals(2, rendered.size)
        rendered.forEach { it.linkInfo.navigate() }
        filter.apply(url)!!.items.single().linkInfo.navigate()
        assertEquals(listOf(url, url, url), opened)
        assertEquals(2, filter.apply("src/a.kt ../src/b.kt")!!.items.size)
    }
}
