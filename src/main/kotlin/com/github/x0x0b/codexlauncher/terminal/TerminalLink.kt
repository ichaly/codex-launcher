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
        private const val COMMAND = """/[a-zA-Z][a-zA-Z0-9_-]*+"""
        private val bareCommand = Regex(COMMAND)
        private val commandRow = Regex("""^([›❯>]\uE000?\s*+)?$COMMAND(\s++|$)""")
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

        // A space followed by a path segment may belong to the same directory.
        // Only prefer the longer range when it resolves to one real file.
        suspend fun verifiedLinks(
            text: String,
            resolve: suspend (TerminalPath) -> TerminalPath?,
        ): List<TerminalLink> {
            val candidates = links(text, preferWhole = true)
            val single = candidates.singleOrNull()
            val local = single?.destination as? Local
            if (local != null && local.path.name.any { it.isWhitespace() }) {
                val exact = resolve(local.path)
                if (exact != null) return listOf(single.copy(destination = Local(exact)))
                val split = links(text)
                if (split == candidates) return emptyList()
                return verify(split, resolve)
            }
            return verify(candidates, resolve)
        }

        private suspend fun verify(
            candidates: List<TerminalLink>,
            resolve: suspend (TerminalPath) -> TerminalPath?,
        ) = candidates.mapNotNull { link ->
            val local = link.destination as? Local ?: return@mapNotNull link
            val path = resolve(local.path) ?: return@mapNotNull null
            link.copy(destination = Local(path))
        }

        fun links(text: String, preferWhole: Boolean = false): List<TerminalLink> {
            if (text.length !in 1..TerminalPath.MAX_LENGTH) return emptyList()
            val start = bullet.find(text)?.range?.let { it.last + 1 } ?: text.indexOfFirst { !it.isWhitespace() }
            val end = text.indexOfLast { !it.isWhitespace() } + 1
            if (start < 0 || start >= end) return emptyList()
            val body = text.substring(start, end)
            // Codex renders both the input and completion rows as terminal text. Reject
            // these before tokenization so examples in the help column aren't linked.
            var spaceInRoot = false
            if (body.first() in "/›❯>") {
                val command = commandRow.find(body)
                if (command != null) {
                    val next = command.range.last + 1
                    val slash = body.indexOf('/', next)
                    if (command.groups[1] != null || command.groupValues[2].length > 1 || slash < 0) return emptyList()
                    // A space in the first directory component, e.g. /My Files/report.md.
                    spaceInRoot = slash > next && (next until slash).none { body[it].isWhitespace() }
                }
            }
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
                (preferWhole || spaceInRoot || !separatePaths.containsMatchIn(body)) && !fileThenText.containsMatchIn(body)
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
            if (raw.isBlank() || bareCommand.matches(raw)) return null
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
