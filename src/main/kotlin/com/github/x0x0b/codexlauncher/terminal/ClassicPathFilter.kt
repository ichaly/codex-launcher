package com.github.x0x0b.codexlauncher.terminal

import com.jediterm.terminal.model.hyperlinks.AsyncHyperlinkFilter
import com.jediterm.terminal.model.hyperlinks.LinkInfo
import com.jediterm.terminal.model.hyperlinks.LinkResult
import com.jediterm.terminal.model.hyperlinks.LinkResultItem
import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.future.future

/** JediTerm discards asynchronous results for lines that have changed. */
internal class ClassicPathFilter(
    private val scope: CoroutineScope,
    private val resolve: suspend (TerminalPath) -> TerminalPath?,
    private val browse: (java.net.URI) -> Unit,
    private val open: (TerminalPath) -> Unit,
) : AsyncHyperlinkFilter {
    override fun apply(lineInfo: AsyncHyperlinkFilter.LineInfo): CompletableFuture<LinkResult?> {
        val text = lineInfo.line ?: return CompletableFuture.completedFuture(null)
        if (text.length > TerminalPath.MAX_LENGTH || text.none { it == '/' || it == '.' || it == '\\' }) {
            return CompletableFuture.completedFuture(null)
        }
        return scope.future {
            if (lineInfo.line == null) return@future null
            val links = TerminalLink.verifiedLinks(text) { path ->
                // Remove wide-character padding from the filename, never from cell offsets.
                val clean = if ('\uE000' in path.name) path.copy(name = path.name.replace("\uE000", "")) else path
                resolve(clean)
            }
            val items = links.map { link ->
                val info = when (val dest = link.destination) {
                    is TerminalLink.Web -> LinkInfo { browse(dest.uri) }
                    is TerminalLink.Local -> LinkInfo { open(dest.path) }
                }
                LinkResultItem(link.start, link.end, info)
            }
            if (items.isEmpty()) null else LinkResult(items)
        }
    }
}
