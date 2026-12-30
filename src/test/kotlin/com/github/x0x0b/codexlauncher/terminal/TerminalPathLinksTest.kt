package com.github.x0x0b.codexlauncher.terminal

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.markup.EffectType
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jediterm.terminal.HyperlinkStyle
import com.jediterm.terminal.model.CharBuffer
import com.jediterm.terminal.ui.JediTermWidget
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import javax.swing.JPanel

class TerminalPathLinksTest : BasePlatformTestCase() {
    fun testLateTerminalBufferTracksFilesAndWebLinks() {
        val root = JPanel()
        val dir = Files.createTempDirectory("links").toRealPath()
        val file = Files.createFile(dir.resolve("示例文档.md"))
        project.getService(TerminalPathLinks::class.java).attach(root, dir.toString())
        val factory = EditorFactory.getInstance()
        val document = factory.createDocument("• 预览 (http://127.0.0.1:4173/index?x=1)")
        val editor = factory.createEditor(document, project, EditorKind.CONSOLE)
        try {
            root.add(editor.component)
            PlatformTestUtil.waitWithEventsDispatching("missing label and url", {
                editor.markupModel.allHighlighters.size == 2
            }, 5)
            WriteCommandAction.runWriteCommandAction(project) {
                document.setText("  $file\n  示例文档.md:1\n  missing.md\n  $dir/missing.md\n  $dir")
            }
            PlatformTestUtil.waitWithEventsDispatching("missing persistent links", {
                editor.markupModel.allHighlighters.size == 2 && editor.markupModel.allHighlighters.any { it.startOffset == 2 }
            }, 5)
            for (mark in editor.markupModel.allHighlighters) {
                val style = mark.getTextAttributes(editor.colorsScheme)!!
                assertEquals(EffectType.LINE_UNDERSCORE, style.effectType)
                assertTrue(style.foregroundColor.blue > style.foregroundColor.red)
            }
            WriteCommandAction.runWriteCommandAction(project) {
                document.setText("https://github.com/ichaly/codex-launcher")
            }
            PlatformTestUtil.waitWithEventsDispatching("stale local links", {
                editor.markupModel.allHighlighters.singleOrNull()?.startOffset == 0
            }, 5)
        } finally {
            factory.releaseEditor(editor)
            dir.toFile().deleteRecursively()
        }
    }

    fun testClassicFiltersMissingFilesAndDirectoriesInMixedOutput() {
        val dir = Files.createTempDirectory("local-links").toRealPath()
        val widget = JediTermWidget(500, 10, DefaultSettingsProvider())
        try {
            Files.createFile(dir.resolve("real.md"))
            project.getService(TerminalPathLinks::class.java).attach(widget.component, dir.toString())
            val line = "$dir/missing.md missing.md $dir real.md:2"
            val buffer = widget.terminalTextBuffer
            buffer.writeString(0, 1, CharBuffer(line))
            PlatformTestUtil.waitWithEventsDispatching("missing real link", {
                buffer.getStyleAt(line.lastIndex, 0) is HyperlinkStyle
            }, 5)
            for (i in 0 until line.indexOf("real.md")) assertFalse(buffer.getStyleAt(i, 0) is HyperlinkStyle)
        } finally {
            widget.close()
            dir.toFile().deleteRecursively()
        }
    }

    fun testClassicTerminalOpensExternalMarkdownWithWideCells() {
        val file = Files.createTempFile("经典 终端", ".md").toRealPath()
        val widget = JediTermWidget(200, 10, DefaultSettingsProvider())
        val manager = FileEditorManager.getInstance(project)
        try {
            VfsRootAccess.allowRootAccess(testRootDisposable, file.toString())
            Files.writeString(file, "# Test")
            val links = project.getService(TerminalPathLinks::class.java)
            links.attach(widget.component, project.basePath!!)
            val cells = file.toString().map { if (it.code > 127) "$it\uE000" else it.toString() }.joinToString("")
            widget.terminalTextBuffer.writeString(0, 1, CharBuffer("  $cells"))
            PlatformTestUtil.waitWithEventsDispatching("missing verified link", {
                widget.terminalTextBuffer.getStyleAt(4, 0) is HyperlinkStyle
            }, 5)
            val style = widget.terminalTextBuffer.getStyleAt(4, 0) as HyperlinkStyle
            style.linkInfo.navigate()
            PlatformTestUtil.waitWithEventsDispatching("classic link did not open", {
                manager.selectedFiles.any { it.toNioPath() == file }
            }, 5)
        } finally {
            widget.close()
            manager.openFiles.filter { it.name == file.fileName.toString() }.forEach(manager::closeFile)
            Files.deleteIfExists(file)
        }
    }

    fun testClassicMarkdownPositionsAcrossModules() {
        val root = Files.createTempDirectory("agent-module").toRealPath()
        val file = Files.createDirectories(root.resolve("docs")).resolve("PROJECT_CONTEXT.md")
        val widget = JediTermWidget(240, 10, DefaultSettingsProvider())
        val manager = FileEditorManager.getInstance(project)
        try {
            VfsRootAccess.allowRootAccess(testRootDisposable, root.toString())
            Files.writeString(file, (1..90).joinToString("\n") { "## 标题 $it" })
            val vf = com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root)!!
            com.intellij.testFramework.PsiTestUtil.addContentRoot(module, vf)
            try {
                project.getService(TerminalPathLinks::class.java).attach(widget.component, root.resolve("other").toString())
                fun navigate(row: Int, text: String, line: Int, column: Int) {
                    widget.terminalTextBuffer.writeString(0, row, CharBuffer(text))
                    PlatformTestUtil.waitWithEventsDispatching("missing verified link", {
                        widget.terminalTextBuffer.getStyleAt(3, row - 1) is HyperlinkStyle
                    }, 5)
                    val style = widget.terminalTextBuffer.getStyleAt(3, row - 1) as HyperlinkStyle
                    style.linkInfo.navigate()
                    PlatformTestUtil.waitWithEventsDispatching("missing navigation for $text", {
                        val editor = manager.selectedTextEditor
                        manager.selectedFiles.any { it.toNioPath() == file } && editor != null &&
                            editor.caretModel.offset == editor.document.getLineStartOffset(line - 1) + column - 1
                    }, 5)
                }
                navigate(1, "$file:54", 54, 1)
                navigate(2, "docs/PROJECT_CONTEXT.md:81", 81, 1)
                navigate(3, "docs/PROJECT_CONTEXT.md:54:5", 54, 5)
            } finally {
                manager.openFiles.filter { it.toNioPath() == file }.forEach(manager::closeFile)
                com.intellij.testFramework.PsiTestUtil.removeContentEntry(module, vf)
            }
        } finally {
            widget.close()
            root.toFile().deleteRecursively()
        }
    }

    fun testExternalMarkdownWithoutLine() = checkLink(".md", "")

    fun testExternalTextWithLineAndColumn() = checkLink(".txt", ":2:3")

    fun testSpacedImagePathRoutesIntact() {
        val dir = Files.createTempDirectory("Desktop Pictures")
        val fixture = Files.write(dir.resolve("Mac Blue.heic"), byteArrayOf(0, 1, 0, 2)).toRealPath()
        val actual = java.nio.file.Path.of("/System/Library/Desktop Pictures/Mac Blue.heic")
        val file = if (Files.isRegularFile(actual)) actual else fixture
        val manager = FileEditorManager.getInstance(project)
        try {
            VfsRootAccess.allowRootAccess(testRootDisposable, file.toString())
            val fallback = CompletableFuture<java.nio.file.Path>()
            project.getService(TerminalPathLinks::class.java).openLocal(
                project.basePath!!, TerminalPath.parse(file.toString())!!,
            ) { fallback.complete(it) }
            PlatformTestUtil.waitWithEventsDispatching("image routing timeout", {
                fallback.isDone || manager.selectedFiles.any { it.toNioPath() == file }
            }, 8)
            println("HEIC routing: " + if (fallback.isDone) "external" else "IDE")
            if (fallback.isDone) assertEquals(file, fallback.get())
        } finally {
            manager.openFiles.filter { it.toNioPath() == file }.forEach(manager::closeFile)
            dir.toFile().deleteRecursively()
        }
    }

    fun testUnsupportedBinaryUsesSystemFallback() {
        val file = Files.createTempFile("unsupported", ".codexunknown").toRealPath()
        try {
            Files.write(file, byteArrayOf(0, 1, 0, 2, 0, 3))
            VfsRootAccess.allowRootAccess(testRootDisposable, file.toString())
            val fallback = CompletableFuture<String>()
            project.getService(TerminalPathLinks::class.java).openLocal(
                file.parent.toString(), TerminalPath.parse(file.fileName.toString())!!,
            ) { fallback.complete(it.toString()) }
            PlatformTestUtil.waitWithEventsDispatching("missing system fallback", { fallback.isDone }, 5)
            assertEquals(file.toString(), fallback.get())
        } finally {
            Files.deleteIfExists(file)
        }
    }

    private fun checkLink(extension: String, suffix: String) {
        val file = Files.createTempFile("外部 文档", extension)
        val manager = FileEditorManager.getInstance(project)
        val factory = EditorFactory.getInstance()
        val editor = factory.createEditor(factory.createDocument("  ${file.toRealPath()}$suffix"), project, EditorKind.CONSOLE)
        try {
            Files.writeString(file, "first\nsecond\n")
            val path = file.toRealPath()
            VfsRootAccess.allowRootAccess(testRootDisposable, path.toString())
            val links = project.getService(TerminalPathLinks::class.java)
            val component = editor.contentComponent
            component.setSize(1200, 150)
            val point = editor.offsetToXY(4)
            fun dispatch(id: Int, modifier: Int): MouseEvent {
                val button = if (id == MouseEvent.MOUSE_MOVED) MouseEvent.NOBUTTON else MouseEvent.BUTTON1
                return MouseEvent(component, id, 0, modifier, point.x, point.y + 2, 1, false, button)
                    .also(component::dispatchEvent)
            }
            val modifier = if (SystemInfo.isMac) InputEvent.META_DOWN_MASK else InputEvent.CTRL_DOWN_MASK
            val count = editor.markupModel.allHighlighters.size
            dispatch(MouseEvent.MOUSE_MOVED, modifier)
            assertEquals(count, editor.markupModel.allHighlighters.size)
            links.attach(editor.component, project.basePath!!)
            PlatformTestUtil.waitWithEventsDispatching("missing verified editor link", {
                editor.markupModel.allHighlighters.size == count + 1
            }, 5)
            dispatch(MouseEvent.MOUSE_MOVED, modifier)
            assertEquals(count + 1, editor.markupModel.allHighlighters.size)
            dispatch(MouseEvent.MOUSE_MOVED, modifier)
            assertEquals(count + 1, editor.markupModel.allHighlighters.size)
            dispatch(MouseEvent.MOUSE_MOVED, 0)
            assertEquals(java.awt.Cursor.HAND_CURSOR, component.cursor.type)
            component.cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.TEXT_CURSOR)
            dispatch(MouseEvent.MOUSE_MOVED, 0)
            assertEquals(java.awt.Cursor.HAND_CURSOR, component.cursor.type)
            dispatch(MouseEvent.MOUSE_PRESSED, 0)
            dispatch(MouseEvent.MOUSE_DRAGGED, InputEvent.BUTTON1_DOWN_MASK)
            dispatch(MouseEvent.MOUSE_RELEASED, 0)
            assertFalse(manager.selectedFiles.any { it.toNioPath() == path })
            dispatch(MouseEvent.MOUSE_MOVED, 0)
            dispatch(MouseEvent.MOUSE_PRESSED, 0)
            dispatch(MouseEvent.MOUSE_RELEASED, 0)
            dispatch(MouseEvent.MOUSE_CLICKED, 0)
            PlatformTestUtil.waitWithEventsDispatching("external file did not open", {
                manager.selectedFiles.any { it.toNioPath() == path }
            }, 10)
            if (suffix.isNotEmpty()) assertEquals(8, manager.selectedTextEditor!!.caretModel.offset)
        } finally {
            factory.releaseEditor(editor)
            manager.openFiles.filter { it.name == file.fileName.toString() }.forEach(manager::closeFile)
            Files.deleteIfExists(file)
        }
    }
}
