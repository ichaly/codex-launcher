package com.github.x0x0b.codexlauncher.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Path

class TerminalPathTest {
    @Test
    fun parse_externalPath_keepsSpacesAndUtf16Offsets() {
        val name = "/Users/example/Desktop/示例文档-技术方案.md"
        for (path in listOf(name, "/tmp/我的 文件📷.png", "C:\\My Files\\我的图.png")) {
            assertEquals(TerminalPath(path, 2, 2 + path.length, null, 0), TerminalPath.parse("  $path   "))
        }
    }

    @Test
    fun parse_coordinates_convertFromOneBasedAndKeepDrive() {
        for (name in listOf("src/main.kt", "C:\\Users\\开发\\test.kt", "/tmp/a b.kt", "README.md")) {
            assertEquals(TerminalPath(name, 0, name.length + 5, 11, 2), TerminalPath.parse("$name:12:3"))
            assertEquals(TerminalPath(name, 0, name.length + 2, 0, 0), TerminalPath.parse("$name:1"))
        }
    }

    @Test
    fun resolve_relativePaths_followEachLaunchDirectory() {
        val root = Path.of("workspace").toAbsolutePath()
        val path = TerminalPath.parse("../src/demo file.kt:8")!!
        for (module in listOf("one", "two")) {
            val base = root.resolve(module)
            assertEquals(base.resolve("src/demo file.kt"), path.resolve(base.resolve("app").toString()))
        }
        val external = root.resolve("external.md")
        assertEquals(external, TerminalPath.parse(external.toString())!!.resolve(root.resolve("project").toString()))
    }

    @Test
    fun parse_rejectsUrlsCommandsMalformedAndUnboundedInput() {
        for (line in listOf("", "   ", "hello", "see /tmp/a", "https://idea.test", "file:///tmp/test.md",
            "/tmp/a:0", "/tmp/a:-1", "/tmp/b:1:0", "/tmp/b:1:2:3", "/tmp/a:999999999999",
            "//server/share", "/tmp/dir/", "/tmp/a\u0000b", "/" + "a".repeat(TerminalPath.MAX_LENGTH))) {
            assertNull(line, TerminalPath.parse(line))
        }
    }
}
