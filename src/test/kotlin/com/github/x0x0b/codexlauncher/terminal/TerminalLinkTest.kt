package com.github.x0x0b.codexlauncher.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URI
import java.nio.file.Path

class TerminalLinkTest {
    private fun link(text: String, part: String) = requireNotNull(TerminalLink.at(text, text.indexOf(part))) { text }
    private fun local(text: String, part: String) = (link(text, part).destination as TerminalLink.Local).path

    @Test
    fun renderedPreview_preservesQueryAndFragmentOnBothSides() {
        val url = "http://127.0.0.1:4173/index?search_session_id=abc&view=1#results"
        val text = "  • 候选人列表及右侧筛选栏 ($url)"
        for (part in listOf("候选人列表及右侧筛选栏", url)) {
            val result = link(text, part)
            assertEquals(part, text.substring(result.start, result.end))
            assertEquals(TerminalLink.Web(URI(url)), result.destination)
        }
    }

    @Test
    fun markdownAndInlineLinks_selectOnlyTheTargetUnderMouse() {
        val text = "预览：[页面](https://example.org/a(b)?q=1) 与 `src/main.kt:42` 和 /tmp/a.md。"
        assertEquals(TerminalLink.Web(URI("https://example.org/a(b)?q=1")), link(text, "页面").destination)
        assertEquals(41, local(text, "main").line)
        assertEquals("/tmp/a.md", local(text, "a.md").name)
        assertNull(TerminalLink.at(text, text.indexOf("与")))
        assertEquals("/tmp/one.kt", local("/tmp/one.kt 已更新", "one").name)
        assertNull(TerminalLink.at("/tmp/one.kt 已更新", 13))
        assertEquals("src/one.kt", local("src/one.kt src/two.kt", "one").name)
        assertEquals("src/two.kt", local("src/one.kt src/two.kt", "two").name)
    }

    @Test
    fun localLinks_preserveSpacesAndCoordinates() {
        assertEquals("/tmp/中文 资料.md", local("  /tmp/中文 资料.md", "中文").name)
        assertEquals("src/中文 资料.md", local("见 \"src/中文 资料.md\"", "资料").name)
        assertEquals("../其他项目/测试.md", local("说明 (../其他项目/测试.md)", "说明").name)
        val ref = local("[打开](./src/demo.kt#L23C4)", "打开")
        assertEquals("./src/demo.kt", ref.name)
        assertEquals(22, ref.line)
        assertEquals(3, ref.column)
        val path = Path.of("space test.txt").toAbsolutePath()
        assertEquals(path.toString(), local(path.toUri().toASCIIString(), "space").name)
    }

    @Test
    fun slashCommandsAreNotPathsButRealFilesStillNavigate() {
        for (text in listOf("› /re", "/review  inspect changes", "> /resume", "输入 /rename 或 /recap")) {
            assertEquals(text, emptyList<TerminalLink>(), TerminalLink.links(text))
            assertNull(TerminalLink.at(text, text.indexOf('/')))
        }
        for (path in listOf("/resume.md", "/review/notes.md", "/etc/hosts", "/My Files/test.md",
            "/Users/example/中文 文件.md", "src/demo.kt", "README.md")) {
            assertEquals(path, local(path, path).name)
        }
        assertEquals(53, local("/review/report.md:54:5", "report").line)
        assertEquals("docs/demo.md", local("运行 /review 后查看 docs/demo.md", "demo").name)
    }

    @Test
    fun verifyWholePathsBeforeSplittingMultipleLinks() = kotlinx.coroutines.runBlocking {
        for (path in listOf("/System/Library/Desktop Pictures/Mac Blue.heic",
            "C:\\Program Files\\Example Tools\\test image.png", "docs/中文 目录/开发 规则.md")) {
            val text = "  $path  "
            val link = TerminalLink.verifiedLinks(text) { it.takeIf { p -> p.name == path } }.single()
            assertEquals(path, text.substring(link.start, link.end))
        }
        val files = listOf("/etc/hosts", "/tmp/test.txt")
        val links = TerminalLink.verifiedLinks(files.joinToString(" ")) { it.takeIf { p -> p.name in files } }
        assertEquals(files, links.map { (it.destination as TerminalLink.Local).path.name })
    }

    @Test
    fun ignoreInvalidSchemesAndLongLines() {
        for (s in listOf("javascript:alert(1)", "ftp://example.org", "file://remote/share/x",
            "https://", "http://[bad", "/tmp/a:0", "   ", "/".repeat(5000))) {
            assertNull(s, TerminalLink.at(s, 0))
        }
    }
}
