package app.mahdi.daftar.ui

/** Western digits → Persian digits for display. */
fun fa(s: String): String {
    val d = "۰۱۲۳۴۵۶۷۸۹"
    return s.map { c -> if (c in '0'..'9') d[c - '0'] else c }.joinToString("")
}

/** Persian/Arabic-Indic digits → ASCII digits for numeric input parsing. */
fun enDigits(s: String): String = s.map { c ->
    when (c) {
        in '۰'..'۹' -> '0' + (c - '۰')
        in '٠'..'٩' -> '0' + (c - '٠')
        else -> c
    }
}.joinToString("")
