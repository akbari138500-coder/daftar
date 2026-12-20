package app.mahdi.daftar.engine

/** A rectangle in LibreOffice document coordinates (twips, 1/1440 inch). */
data class TwipRect(val x: Long, val y: Long, val w: Long, val h: Long) {
    val right get() = x + w
    val bottom get() = y + h
    fun intersects(o: TwipRect) = x < o.right && o.x < right && y < o.bottom && o.y < bottom
    fun isEmpty() = w <= 0 || h <= 0

    companion object {
        /** "x, y, w, h" (optionally followed by ", part, mode"). Null for "EMPTY"/garbage. */
        fun parse(s: String?): TwipRect? {
            if (s.isNullOrBlank() || s.trim().startsWith("EMPTY")) return null
            val n = s.split(',').mapNotNull { it.trim().toLongOrNull() }
            return if (n.size >= 4) TwipRect(n[0], n[1], n[2], n[3]) else null
        }
        /** "r1; r2; …" — used by text-selection callbacks. */
        fun parseList(s: String?): List<TwipRect> =
            s.orEmpty().split(';').mapNotNull { parse(it) }
    }
}

const val TWIPS_PER_INCH = 1440.0
