package com.example.data.metadata

import java.util.Locale

/**
 * Pure-Kotlin multi-artist parser that preserves compound artist/band names while
 * splitting featured/collaborator strings cleanly across Library, Search, Artist Detail,
 * Context Sheet, and About This Track.
 */
object ArtistParser {

    private val COMPOUND_ARTIST_WHITELIST = listOf(
        "Tyler, The Creator",
        "Earth, Wind & Fire",
        "Crosby, Stills & Nash",
        "Simon & Garfunkel",
        "Florence + The Machine",
        "Hall & Oates",
        "Above & Beyond",
        "Blood, Sweat & Tears",
        "Of Monsters and Men",
        "Kool & The Gang",
    )

    private val WHITELIST_PATTERNS: List<Pair<Regex, String>> = COMPOUND_ARTIST_WHITELIST.mapIndexed { idx, name ->
        val pattern = Regex(Regex.escape(name), RegexOption.IGNORE_CASE)
        pattern to "__MONA_ARTIST_WL_${idx}__"
    }

    private val PAREN_FEAT_REGEX = Regex(
        """\(\s*(?:feat\.?|ft\.?|featuring)\s+([^)]+)\)""",
        RegexOption.IGNORE_CASE,
    )

    private val BRACKET_FEAT_REGEX = Regex(
        """\[\s*(?:feat\.?|ft\.?|featuring)\s+([^\]]+)\]""",
        RegexOption.IGNORE_CASE,
    )

    private val SPLIT_REGEX = Regex(
        """(?i)\s*(?:,|;|\s+/\s+|\s+(?:feat\.|ft\.|featuring)\s+|\s+×\s+|\s+\+\s+)\s*""",
    )

    fun parseTrackArtists(rawArtist: String): List<String> {
        val trimmedRaw = rawArtist.trim()
        if (trimmedRaw.isEmpty()) return listOf("Unknown Artist")

        // 1. Protect whitelisted compound names with placeholders (case-insensitive, preserving spelling)
        val restoredByToken = linkedMapOf<String, String>()
        var working = trimmedRaw
        WHITELIST_PATTERNS.forEach { (regex, token) ->
            var matchCount = 0
            working = regex.replace(working) { match ->
                val uniqueToken = "${token}_${matchCount++}__"
                restoredByToken[uniqueToken] = match.value
                uniqueToken
            }
        }

        // 2. Unwrap parenthesized/bracketed feature blocks: "(feat. A, B)" -> ", A, B"
        working = PAREN_FEAT_REGEX.replace(working) { ", ${it.groupValues[1]}" }
        working = BRACKET_FEAT_REGEX.replace(working) { ", ${it.groupValues[1]}" }

        // 3. Split by allowed multi-artist delimiters without splitting standalone '&'
        val rawTokens = working.split(SPLIT_REGEX)

        // 4. Restore placeholders, clean outer brackets/whitespace, deduplicate case-insensitively
        val seenLower = LinkedHashMap<String, String>()
        for (part in rawTokens) {
            var restored = part
            for ((token, original) in restoredByToken) {
                if (restored.contains(token)) {
                    restored = restored.replace(token, original)
                }
            }
            val cleaned = cleanOuterBrackets(restored)
            if (cleaned.isEmpty()) continue
            val key = cleaned.lowercase(Locale.ROOT)
            if (!seenLower.containsKey(key)) {
                seenLower[key] = cleaned
            }
        }

        return if (seenLower.isNotEmpty()) {
            seenLower.values.toList()
        } else {
            listOf(trimmedRaw)
        }
    }

    private fun cleanOuterBrackets(input: String): String {
        var s = input.trim()
        var changed = true
        while (changed && s.isNotEmpty()) {
            changed = false
            if (s.startsWith("(") && s.endsWith(")") && s.length >= 2) {
                s = s.substring(1, s.length - 1).trim()
                changed = true
            } else if (s.startsWith("[") && s.endsWith("]") && s.length >= 2) {
                s = s.substring(1, s.length - 1).trim()
                changed = true
            } else if (s.startsWith("(") && !s.contains(")")) {
                s = s.drop(1).trim()
                changed = true
            } else if (s.endsWith(")") && !s.contains("(")) {
                s = s.dropLast(1).trim()
                changed = true
            } else if (s.startsWith("[") && !s.contains("]")) {
                s = s.drop(1).trim()
                changed = true
            } else if (s.endsWith("]") && !s.contains("[")) {
                s = s.dropLast(1).trim()
                changed = true
            }
        }
        return s.trim()
    }
}

fun parseTrackArtists(rawArtist: String): List<String> = ArtistParser.parseTrackArtists(rawArtist)
