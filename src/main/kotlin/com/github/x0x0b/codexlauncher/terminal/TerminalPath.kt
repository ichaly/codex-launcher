package com.github.x0x0b.codexlauncher.terminal

import java.nio.file.InvalidPathException
import java.nio.file.Path

/** One standalone path in a terminal line. Editor coordinates are zero-based. */
internal data class TerminalPath(val name: String, val start: Int, val end: Int, val line: Int?, val column: Int) {
    fun resolve(directory: String): Path? = try {
        Path.of(directory).resolve(name).normalize()
    } catch (_: InvalidPathException) {
        null
    }

    companion object {
        const val MAX_LENGTH = 4096

        private val versionPrefix = Regex("""^[vV]?\d++(?:\.\d++)++""")

        fun parse(text: String): TerminalPath? {
            if (text.length !in 1..MAX_LENGTH) return null
            val start = text.indexOfFirst { !it.isWhitespace() }
            if (start < 0) return null
            val end = text.indexOfLast { !it.isWhitespace() } + 1
            val token = text.substring(start, end)
            if (token.startsWith("//") || token.startsWith("\\\\") || token.contains("://")) return null
            val drive = token.length >= 3 && token[0].isLetter() && token[1] == ':' && token[2] in "/\\"
            val colon = token.indexOf(':', if (drive) 2 else 0)
            val name = if (colon < 0) token else token.substring(0, colon)
            if (name.isEmpty() || name.last() in "/\\" || name.any { it.isISOControl() || it in "<>|*`" }) return null
            if (!drive && !name.startsWith('/')) {
                val separator = name.indexOfAny(charArrayOf('/', '\\'))
                val first = if (separator < 0) name else name.substring(0, separator)
                if (first.isEmpty() || first.any { it.isWhitespace() } || first == "~") return null
                if (separator < 0) {
                    val suffix = name.substringAfterLast('.', "")
                    if (suffix.isEmpty() || suffix.all { it.isDigit() }) return null
                    val prefix = versionPrefix.find(name)
                    if (prefix != null && name.getOrNull(prefix.range.last + 1) != '.') return null
                }
            }
            if (colon < 0) return TerminalPath(name, start, end, null, 0)
            val next = token.indexOf(':', colon + 1)
            val line = coordinate(token.substring(colon + 1, if (next < 0) token.length else next)) ?: return null
            val column = if (next < 0) 0 else coordinate(token.substring(next + 1)) ?: return null
            return TerminalPath(name, start, end, line, column)
        }

        private fun coordinate(value: String) = value.toIntOrNull()?.takeIf { it > 0 }?.minus(1)
    }
}
