package dev.calendarquiet.core

/** Display only. After an Arabic letter, bidi layout can reverse the parts of an ASCII date or range. */
fun calendarTitleText(title: String): String {
    if ('-' !in title) return title
    var arabic = false
    var isolateDepth = 0
    var output: StringBuilder? = null
    var copied = 0
    var i = 0
    while (i < title.length) {
        val code = title.codePointAt(i)
        when {
            code in 0x2066..0x2068 -> isolateDepth++ // LRI, RLI, FSI
            code == 0x2069 && isolateDepth > 0 -> isolateDepth--
            isolateDepth > 0 -> Unit
            arabic && title[i] in '0'..'9' -> {
                val start = i
                var hyphenated = false
                while (i < title.length) {
                    if (title[i] == '-' && i + 1 < title.length && title[i + 1] in '0'..'9') hyphenated = true
                    else if (title[i] !in '0'..'9') break
                    i++
                }
                if (hyphenated) {
                    if (output == null) output = StringBuilder(title.length)
                    output.append(title, copied, start).append('\u2066').append(title, start, i).append('\u2069')
                    copied = i
                }
                continue
            }
            else -> when (Character.getDirectionality(code)) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> arabic = true
                Character.DIRECTIONALITY_LEFT_TO_RIGHT, Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR -> arabic = false
            }
        }
        i += Character.charCount(code)
    }
    return output?.append(title, copied, title.length)?.toString() ?: title
}
