package com.github.x0x0b.codexlauncher.terminal

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.editor.event.EditorMouseEvent
import com.intellij.openapi.editor.event.EditorMouseEventArea
import com.intellij.openapi.editor.event.EditorMouseListener
import com.intellij.openapi.editor.event.EditorMouseMotionListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.markup.EffectType
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.wm.WindowManager
import com.intellij.ui.JBColor
import com.jediterm.terminal.ui.JediTermWidget
import java.awt.Component
import java.awt.Cursor
import java.awt.Desktop
import java.awt.Font
import java.awt.Point
import java.awt.event.HierarchyListener
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/** Bind both normal and alternate terminal buffers, including editors created after launch. */
@Service(Service.Level.PROJECT)
internal class TerminalPathLinks(private val project: Project, private val scope: CoroutineScope) :
    EditorFactoryListener, Disposable {
    private val probes = scope + Dispatchers.IO.limitedParallelism(4)
    private data class Probe(val path: Path?, val time: Long)
    private val cache = object : LinkedHashMap<Pair<String, String>, Probe>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, String>, Probe>) = size > 512
    }

    private val directoryKey = Any()
    private val listeners = mutableMapOf<Editor, HierarchyListener>()
    private val buffers = mutableMapOf<Editor, Buffer>()

    init {
        EditorFactory.getInstance().addEditorFactoryListener(this, this)
    }

    fun attach(component: JComponent, directory: String) {
        if (component.getClientProperty(directoryKey) != null) return
        component.putClientProperty(directoryKey, directory)
        if (component is JediTermWidget) {
            ClassicLinkClicks.install(component.terminalPanel)
            component.addAsyncHyperlinkFilter(
                ClassicPathFilter(probes, { verify(directory, it) }, { BrowserUtil.browse(it) }) { openLocal(directory, it) },
            )
            return
        }
        EditorFactory.getInstance().allEditors.forEach { editor ->
            if (SwingUtilities.isDescendingFrom(editor.contentComponent, component)) watch(editor)
        }
    }

    override fun editorCreated(event: EditorFactoryEvent) = watch(event.editor)

    private fun watch(editor: Editor) {
        if (editor.project !== project || editor.editorKind != EditorKind.CONSOLE || editor.isDisposed) return
        if (editor in buffers) return
        if (editor !in listeners) {
            val listener = HierarchyListener { bind(editor) }
            listeners[editor] = listener
            editor.contentComponent.addHierarchyListener(listener)
        }
        bind(editor)
    }

    private fun bind(editor: Editor) {
        if (editor.isDisposed || editor in buffers) return
        var parent: Component? = editor.contentComponent
        while (parent != null) {
            val directory = (parent as? JComponent)?.getClientProperty(directoryKey)
            if (directory is String) {
                listeners.remove(editor)?.let { editor.contentComponent.removeHierarchyListener(it) }
                buffers[editor] = Buffer(editor, directory)
                return
            }
            parent = parent.parent
        }
    }

    override fun editorReleased(event: EditorFactoryEvent) = detach(event.editor)

    private fun detach(editor: Editor) {
        listeners.remove(editor)?.let { editor.contentComponent.removeHierarchyListener(it) }
        buffers.remove(editor)?.let { Disposer.dispose(it) }
    }

    override fun dispose() = (listeners.keys + buffers.keys).forEach(::detach)

    private inner class Buffer(val editor: Editor, val directory: String) :
        EditorMouseListener, EditorMouseMotionListener, DocumentListener, Disposable {
        private val document = editor.document
        private val marks = mutableMapOf<Pair<Int, Int>, RangeHighlighter>()
        private var pending: Job? = null
        private var targets = emptyMap<Pair<Int, Int>, TerminalLink.Destination>()
        private var hand = false
        private var pressed: TerminalLink.Destination? = null
        private val timer = Timer(60) { refresh() }.apply { isRepeats = false }
        private val blue = JBColor(0x0066CC, 0x65A9FF)
        private val attributes = TextAttributes(blue, null, blue, EffectType.LINE_UNDERSCORE, Font.PLAIN)

        init {
            editor.addEditorMouseListener(this, this)
            editor.addEditorMouseMotionListener(this, this)
            document.addDocumentListener(this, this)
            editor.scrollingModel.addVisibleAreaListener({ schedule() }, this)
            refresh()
        }

        override fun documentChanged(event: DocumentEvent) {
            targets = emptyMap()
            pressed = null
            setHand(false)
            schedule()
        }

        private fun schedule() {
            if (!timer.isRunning) timer.start()
        }

        private fun lineText(line: Int): String? {
            val start = document.getLineStartOffset(line)
            val end = document.getLineEndOffset(line)
            if (end - start > TerminalPath.MAX_LENGTH) return null
            return document.charsSequence.subSequence(start, end).toString()
        }

        private fun refresh() {
            if (editor.isDisposed || project.isDisposed) return
            val area = editor.scrollingModel.visibleArea
            val first = editor.xyToLogicalPosition(Point(0, area.y)).line.coerceAtLeast(0)
            val last = minOf(document.lineCount - 1, first + 300,
                editor.xyToLogicalPosition(Point(0, area.y + area.height)).line + 1)
            val stamp = document.modificationStamp
            val lines = (first..last).mapNotNull { line ->
                val text = lineText(line) ?: return@mapNotNull null
                if (text.none { it == '/' || it == '.' || it == '\\' }) return@mapNotNull null
                document.getLineStartOffset(line) to text
            }
            pending?.cancel()
            pending = probes.launch {
                val verified = mutableMapOf<Pair<Int, Int>, TerminalLink.Destination>()
                for ((base, text) in lines) {
                    val links = TerminalLink.verifiedLinks(text) { verify(directory, it) }
                    for (link in links) {
                        verified[base + link.start to base + link.end] = link.destination
                    }
                }
                withContext(Dispatchers.EDT) {
                    if (editor.isDisposed || project.isDisposed || document.modificationStamp != stamp) return@withContext
                    targets = verified
                    (marks.keys - verified.keys).forEach { marks.remove(it)?.dispose() }
                    for (key in verified.keys) {
                        val old = marks[key]
                        if (old != null && old.isValid && old.startOffset == key.first && old.endOffset == key.second) continue
                        old?.dispose()
                        marks[key] = editor.markupModel.addRangeHighlighter(
                            key.first, key.second, HighlighterLayer.HYPERLINK + 1, attributes, HighlighterTargetArea.EXACT_RANGE,
                        )
                    }
                }
            }
        }

        private fun targetAt(event: EditorMouseEvent): TerminalLink.Destination? {
            if (!event.isOverText || event.area != EditorMouseEventArea.EDITING_AREA) return null
            return targets.entries.firstOrNull { (range, _) ->
                event.offset >= range.first && event.offset < range.second
            }?.value
        }

        private fun setHand(active: Boolean) {
            if (editor.isDisposed) return
            if (active == hand && (!active || editor.contentComponent.cursor.type == Cursor.HAND_CURSOR)) return
            hand = active
            (editor as? EditorEx)?.setCustomCursor(this, if (active) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else null)
        }

        override fun mouseMoved(event: EditorMouseEvent) = setHand(targetAt(event) != null)

        override fun mouseExited(event: EditorMouseEvent) {
            pressed = null
            setHand(false)
        }

        override fun mouseDragged(event: EditorMouseEvent) {
            pressed = null
            setHand(false)
        }

        override fun mousePressed(event: EditorMouseEvent) {
            val mouse = event.mouseEvent
            pressed = if (!event.isConsumed && SwingUtilities.isLeftMouseButton(mouse) &&
                !mouse.isPopupTrigger && !mouse.isShiftDown && !mouse.isAltDown) targetAt(event) else null
        }

        override fun mouseClicked(event: EditorMouseEvent) {
            val target = pressed ?: return
            pressed = null
            val mouse = event.mouseEvent
            if (event.isConsumed || mouse.clickCount != 1 || !SwingUtilities.isLeftMouseButton(mouse) ||
                targetAt(event) != target) return
            event.consume()
            when (target) {
                is TerminalLink.Local -> openLocal(directory, target.path)
                is TerminalLink.Web -> BrowserUtil.browse(target.uri)
            }
        }

        override fun dispose() {
            setHand(false)
            pending?.cancel()
            timer.stop()
            marks.values.forEach { it.dispose() }
            marks.clear()
        }
    }

    // Short-lived bounded results absorb repeated repaints. Never do I/O under the cache lock.
    private suspend fun verify(directory: String, target: TerminalPath): TerminalPath? {
        val key = directory to target.name
        val cached = synchronized(cache) { cache[key] }
        val path = if (cached != null && System.nanoTime() - cached.time < 750_000_000L) {
            cached.path
        } else {
            val direct = target.resolve(directory) ?: return null
            val found = if (Files.isRegularFile(direct)) direct else moduleMatches(target).singleOrNull()
            synchronized(cache) { cache[key] = Probe(found, System.nanoTime()) }
            found
        }
        return path?.let { target.copy(name = it.toString()) }
    }

    internal fun openLocal(
        directory: String,
        target: TerminalPath,
        fallback: suspend (Path) -> Unit = ::openExternally,
    ) {
        val direct = target.resolve(directory) ?: return
        scope.launch(Dispatchers.IO) {
            val path = if (Files.isRegularFile(direct)) direct else {
                val matches = moduleMatches(target)
                if (matches.size != 1) {
                    report(if (matches.isEmpty()) "File not found: $direct" else
                        "Multiple modules contain ${target.name}. Use an absolute path.")
                    return@launch
                }
                matches.single()
            }
            val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)
            val opened = withContext(Dispatchers.EDT) {
                if (project.isDisposed) return@withContext true
                val manager = FileEditorManager.getInstance(project)
                if (file == null || !file.isValid || !manager.canOpenFile(file)) return@withContext false
                if (target.line != null && !file.fileType.isBinary) {
                    val descriptor = OpenFileDescriptor(project, file, target.line, target.column)
                    val editor = manager.openTextEditor(descriptor, true)
                    if (editor != null) {
                        manager.runWhenLoaded(editor) {
                            if (editor.isDisposed || project.isDisposed || !file.isValid) return@runWhenLoaded
                            val split = manager.getSelectedEditor(file) as? TextEditorWithPreview
                            if (split?.getLayout() == TextEditorWithPreview.Layout.SHOW_PREVIEW) {
                                split.setLayout(TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW)
                            }
                            val doc = editor.document
                            val line = target.line.coerceAtMost(doc.lineCount - 1).coerceAtLeast(0)
                            val start = doc.getLineStartOffset(line)
                            val offset = start + minOf(target.column, doc.getLineEndOffset(line) - start)
                            editor.caretModel.moveToOffset(offset)
                            editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
                        }
                        return@withContext true
                    }
                }
                manager.openFile(file, true).isNotEmpty()
            }
            if (!opened) fallback(path)
        }
    }

    // Probe exact paths only. Never walk the workspace or guess between duplicates.
    private suspend fun moduleMatches(target: TerminalPath): List<Path> {
        val relative = Path.of(target.name).normalize()
        if (relative.isAbsolute || relative.startsWith("..")) return emptyList()
        val roots = readAction {
            ProjectRootManager.getInstance(project).contentRoots.filter { it.fileSystem == LocalFileSystem.getInstance() }
                .map { it.toNioPath() } + listOfNotNull(project.basePath?.let { Path.of(it) })
        }
        return roots.asSequence().map { it.resolve(relative).normalize() }.distinct()
            .filter { Files.isRegularFile(it) }.take(2).toList()
    }

    private suspend fun openExternally(path: Path) {
        // The OS can execute a file instead of previewing it. Never do so silently.
        if ((!SystemInfo.isWindows && Files.isExecutable(path)) || path.fileName.toString().substringAfterLast('.').lowercase() in
            setOf("exe", "com", "bat", "cmd", "ps1", "vbs", "msi", "lnk", "url", "command", "desktop")) {
            val confirmed = withContext(Dispatchers.EDT) {
                !project.isDisposed && Messages.showYesNoDialog(
                    project, "This file may run a program. Open it with the system default application?\n$path",
                    "Codex UI", Messages.getWarningIcon(),
                ) == Messages.YES
            }
            if (!confirmed) return
        }
        try {
            Desktop.getDesktop().open(path.toFile())
        } catch (e: Exception) {
            if (e !is IOException && e !is UnsupportedOperationException && e !is SecurityException &&
                e !is IllegalArgumentException) throw e
            report("Cannot open $path: ${e.message}")
        }
    }

    private suspend fun report(message: String) = withContext(Dispatchers.EDT) {
        if (!project.isDisposed) WindowManager.getInstance().getStatusBar(project)?.info = "Codex UI: $message"
    }
}
