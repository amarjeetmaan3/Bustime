package com.bustime.app.utils

object TimeFormat {
    /** "06:30" -> "6:30 AM"; समय न हो तो "--" */
    fun format(hhmm: String?): String {
        if (hhmm == null) return "--"
        val parts = hhmm.split(":")
        val h = parts[0].toIntOrNull() ?: return hhmm
        val m = parts.getOrNull(1) ?: "00"
        val h12 = if (h % 12 == 0) 12 else h % 12
        val suffix = when (LanguageHelper.current()) {
            "hi" -> if (h < 12) "पूर्वाह्न" else "अपराह्न"
            "pa" -> if (h < 12) "ਪੂ.ਦੁ." else "ਬਾ.ਦੁ."
            else -> if (h < 12) "AM" else "PM"
        }
        return "$h12:$m $suffix"
    }
    /** Shortens the localized suffix only for compact route-strip display. */
    fun shortDisplayParts(displayTime: String): Pair<String, String> {
        if (displayTime == "--") return "--" to ""
        val splitAt = displayTime.lastIndexOf(' ')
        if (splitAt <= 0 || splitAt == displayTime.lastIndex) return displayTime to ""
        val digits = displayTime.substring(0, splitAt)
        val suffix = displayTime.substring(splitAt + 1)
        val shortSuffix = when (LanguageHelper.current()) {
            "hi" -> if (suffix.startsWith("पूर्वाह्न")) "पू." else "अप."
            "pa" -> if (suffix.startsWith("ਪੂ.")) "ਪੂ." else "ਬਾ."
            else -> suffix
        }
        return digits to shortSuffix
    }
}
