package app.mahdi.daftar.ui

/** Western digits → Persian digits for display. */
fun fa(s: String): String {
    val d = "۰۱۲۳۴۵۶۷۸۹"
    return s.map { c -> if (c in '0'..'9') d[c - '0'] else c }.joinToString("")
}
