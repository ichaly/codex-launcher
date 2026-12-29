package com.github.x0x0b.codexlauncher.terminal

import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Path

/** A single clickable range. Its label and destination can differ in rendered Codex output. */
internal data class TerminalLink(val start: Int, val end: Int, val destination: Destination) {
    sealed interface Destination
    data class Web(val uri: URI) : Destination
    data class Local(val path: TerminalPath) : Destination

    companion object {
        private val bullet = Regex("""^\s*(?:[•·*-]|\d+\.)\s+""")
        private val sourceLine = Regex("""#L([1-9]\d*)(?:C([1-9]\d*))?$""")
        private val rendered = Regex("""([^()（）]*\S)\s++[(（]((?:[^()（）]++|\([^()]*+\))++)[)）]""")
        private val separatePaths = Regex("""(?<!\s)\s++(?:\.{0,2}[/\\]|\S+[/\\])""")
        private val fileThenText = Regex("""^\S+\.\w{1,16}(?::\d+){0,2}\s""")
        private const val MARKDOWN = """\[[^\]]++]\((?:[^()]++|\([^()]*+\))++\)"""
        private const val QUOTED = """"[^"]++"|'[^']++'|`[^`]++`|<[^>]++>"""
        private const val PARENTHESES = """[(（](?:[^()（）]++|\([^()]*+\))++[)）]"""
        private val tokens = Regex("""$MARKDOWN|$QUOTED|$PARENTHESES|[^\s，。；、（）：]+""")

        fun at(text: String, offset: Int): TerminalLink? =
            links(text).firstOrNull { offset in it.start until it.end }

        fun links(text: String): List<TerminalLink> {
            if (text.length !in 1..TerminalPath.MAX_LENGTH) return emptyList()
            val start = bullet.find(text)?.range?.let { it.last + 1 } ?: text.indexOfFirst { !it.isWhitespace() }
            val end = text.indexOfLast { !it.isWhitespace() } + 1
            if (start < 0 || start >= end) return emptyList()
            val body = text.substring(start, end)
            val label = if (body.last() in ")）") rendered.matchEntire(body) else null
            if (label != null) {
                val dest = destination(label.groupValues[2])
                if (dest != null) return listOf(1, 2).map {
                    val range = label.groups[it]!!.range
                    TerminalLink(start + range.first, start + range.last + 1, dest)
                }
            }
            if (body.first() !in "\"'`<([（" && body.last() !in "，。；、,;!" &&
                body.none { it in "：，；。、" } && !body.contains("](") &&
                !separatePaths.containsMatchIn(body) && !fileThenText.containsMatchIn(body)
            ) {
                destination(body)?.let { return listOf(TerminalLink(start, end, it)) }
            }
            val matcher = tokens.toPattern().matcher(text).region(start, end)
            val links = mutableListOf<TerminalLink>()
            while (matcher.find()) {
                val raw = matcher.group()
                val separator = raw.indexOf("](")
                val value = when {
                    raw.startsWith('[') && separator > 0 && raw.endsWith(')') ->
                        raw.substring(separator + 2, raw.lastIndex)
                    raw.first() in "（(\"'`<" && raw.length > 2 -> raw.substring(1, raw.lastIndex)
                    else -> raw.trimEnd(',', ';', '.', '!')
                }
                val dest = destination(value) ?: continue
                val limit = if (raw.startsWith(value)) matcher.start() + value.length else matcher.end()
                links.add(TerminalLink(matcher.start(), limit, dest))
            }
            return links
        }

        private fun destination(raw: String): Destination? {
            if (raw.isBlank()) return null
            val value = if (raw.startsWith("file:", true) || raw.startsWith("https://", true) ||
                raw.startsWith("http://", true)) {
                val uri = try { URI(raw) } catch (_: URISyntaxException) { return null }
                if (!uri.scheme.equals("file", true)) {
                    return if (!uri.host.isNullOrEmpty()) Web(uri) else null
                }
                if (uri.authority != null || uri.query != null || uri.isOpaque || uri.path.startsWith("//")) return null
                val path = try {
                    Path.of(URI.create(raw.substringBefore('#'))).toString()
                } catch (_: IllegalArgumentException) {
                    return null
                }
                path + (uri.fragment?.let { "#$it" } ?: "")
            } else raw
            val ref = sourceLine.find(value)
            val normalized = if (ref == null) value else value.take(ref.range.first) + ":" +
                ref.groupValues[1] + (ref.groups[2]?.value?.let { ":$it" } ?: "")
            return TerminalPath.parse(normalized)?.let { Local(it) }
        }
    }
}
