package app.mahdi.daftar.engine

import org.json.JSONObject

/** Typed UNO argument builders: {"Name":{"type":"…","value":…}}. */
object Uno {
    fun args(vararg p: Pair<String, Any>): JSONObject = JSONObject().apply {
        p.forEach { (k, v) ->
            val type = when (v) { is Boolean -> "boolean"; is Int -> "long"; is Float, is Double -> "float"; else -> "string" }
            put(k, JSONObject().put("type", type).put("value", v))
        }
    }
    fun fontSize(pt: Float) = args("FontHeight.Height" to pt)
    fun fontName(name: String) = args("CharFontName.FamilyName" to name)
    fun color(argb: Int) = args("Color" to (argb and 0xFFFFFF))
    fun search(text: String, backwards: Boolean = false) = args(
        "SearchItem.SearchString" to text, "SearchItem.Backward" to backwards,
        "SearchItem.Command" to 0)                      // 0 = find next
    fun replaceAll(find: String, with: String) = args(
        "SearchItem.SearchString" to find, "SearchItem.ReplaceString" to with,
        "SearchItem.Command" to 3)                      // 3 = replace all
    fun insertTable(rows: Int, cols: Int) = args("Rows" to rows, "Columns" to cols)
    fun gotoCell(ref: String) = args("ToPoint" to ref)
}
