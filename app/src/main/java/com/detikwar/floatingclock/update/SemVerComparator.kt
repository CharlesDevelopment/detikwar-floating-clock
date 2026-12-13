package com.detikwar.floatingclock.update

data class ParsedSemVer(
    val coreParts: List<Int>,
    val preRelease: String?
)

object SemVerComparator {

    fun parse(rawVersion: String): ParsedSemVer? {
        val cleaned = rawVersion.trim().removePrefix("v").removePrefix("V").trim()
        if (cleaned.isEmpty()) return null

        val withoutBuild = cleaned.substringBefore('+').trim()
        val dashIdx = withoutBuild.indexOf('-')
        val coreStr = if (dashIdx >= 0) withoutBuild.substring(0, dashIdx) else withoutBuild
        val preStr = if (dashIdx >= 0) withoutBuild.substring(dashIdx + 1).ifBlank { null } else null

        val rawSegments = coreStr.split('.')
        if (rawSegments.isEmpty()) return null

        val numericParts = ArrayList<Int>(rawSegments.size)
        for (seg in rawSegments) {
            val n = seg.toIntOrNull() ?: return null
            if (n < 0) return null
            numericParts.add(n)
        }
        return ParsedSemVer(numericParts, preStr)
    }

    fun compare(leftRaw: String, rightRaw: String): Int? {
        val left = parse(leftRaw) ?: return null
        val right = parse(rightRaw) ?: return null

        val maxLen = maxOf(left.coreParts.size, right.coreParts.size)
        for (i in 0 until maxLen) {
            val l = left.coreParts.getOrElse(i) { 0 }
            val r = right.coreParts.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }

        val lPre = left.preRelease
        val rPre = right.preRelease
        if (lPre == null && rPre == null) return 0
        if (lPre == null) return 1
        if (rPre == null) return -1
        return comparePreRelease(lPre, rPre)
    }

    fun isNewerVersion(remoteTag: String, currentVersionName: String): Boolean {
        val cmp = compare(remoteTag, currentVersionName) ?: return false
        return cmp > 0
    }

    fun formatDisplayTag(rawVersion: String): String {
        val trimmed = rawVersion.trim()
        return if (trimmed.startsWith("v", ignoreCase = true)) {
            "v" + trimmed.substring(1)
        } else {
            "v$trimmed"
        }
    }

    private fun comparePreRelease(left: String, right: String): Int {
        val lTokens = left.split('.')
        val rTokens = right.split('.')
        val count = maxOf(lTokens.size, rTokens.size)
        for (i in 0 until count) {
            if (i >= lTokens.size) return -1
            if (i >= rTokens.size) return 1
            val lt = lTokens[i]
            val rt = rTokens[i]
            val ln = lt.toIntOrNull()
            val rn = rt.toIntOrNull()
            val cmp = when {
                ln != null && rn != null -> ln.compareTo(rn)
                ln != null -> -1
                rn != null -> 1
                else -> lt.compareTo(rt)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }
}
