package com.github.x0x0b.codexlauncher.terminal

import com.jediterm.terminal.model.hyperlinks.HyperlinkFilter
import com.jediterm.terminal.model.hyperlinks.LinkInfo
import com.jediterm.terminal.model.hyperlinks.LinkResult
import com.jediterm.terminal.model.hyperlinks.LinkResultItem

/** JediTerm counts wide-character padding as cells. Keep those offsets but omit padding from paths. */
internal class ClassicPathFilter(private val open: (TerminalPath) -> Unit) : HyperlinkFilter {
    override fun apply(line: String): LinkResult? {
        if (line.length > TerminalPath.MAX_LENGTH || line.none { it == '/' || it == '.' || it == '\\' }) return null
        val items = TerminalLink.links(line).mapNotNull { link ->
            val local = link.destination as? TerminalLink.Local ?: return@mapNotNull null
            val path = local.path
            val clean = if ('\uE000' in path.name) path.copy(name = path.name.replace("\uE000", "")) else path
            LinkResultItem(link.start, link.end, LinkInfo { open(clean) })
        }
        return if (items.isEmpty()) null else LinkResult(items)
    }
}
