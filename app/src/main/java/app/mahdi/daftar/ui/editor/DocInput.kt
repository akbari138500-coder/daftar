package app.mahdi.daftar.ui.editor

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import app.mahdi.daftar.engine.Keys

/**
 * Invisible view that owns the soft keyboard and turns IME traffic into
 * ordered LOK key events. Composing text (Persian/predictive keyboards) is
 * applied incrementally: only the changed tail is retyped.
 */
class DocInputView(ctx: Context, private val sink: (InputOp) -> Unit) : View(ctx) {
    private var activeConn: Conn? = null

    init { isFocusable = true; isFocusableInTouchMode = true }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(out: EditorInfo): InputConnection {
        out.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        out.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_ACTION_NONE
        return Conn().also { activeConn = it }
    }

    /** Call when the document cursor moves via tap/selection so stale composing text isn't backspaced. */
    fun resetComposing() {
        activeConn?.clearComposing()
    }

    fun showKeyboard() {
        requestFocus()
        post {
            context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
        }
    }
    fun hideKeyboard() {
        activeConn?.clearComposing()
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        handleKey(event) || super.onKeyDown(keyCode, event)

    private fun handleKey(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN) return true
        val mods = (if (e.isShiftPressed) Keys.SHIFT else 0) or (if (e.isCtrlPressed) Keys.CTRL else 0)
        val code = when (e.keyCode) {
            KeyEvent.KEYCODE_DEL -> Keys.BACKSPACE
            KeyEvent.KEYCODE_FORWARD_DEL -> Keys.DELETE
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Keys.RETURN
            KeyEvent.KEYCODE_TAB -> Keys.TAB
            KeyEvent.KEYCODE_ESCAPE -> Keys.ESCAPE
            KeyEvent.KEYCODE_DPAD_LEFT -> Keys.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> Keys.RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> Keys.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> Keys.DOWN
            KeyEvent.KEYCODE_MOVE_HOME -> Keys.HOME
            KeyEvent.KEYCODE_MOVE_END -> Keys.END
            KeyEvent.KEYCODE_PAGE_UP -> Keys.PAGEUP
            KeyEvent.KEYCODE_PAGE_DOWN -> Keys.PAGEDOWN
            else -> 0
        }
        if (code != 0) {
            if (code == Keys.LEFT || code == Keys.RIGHT || code == Keys.UP || code == Keys.DOWN ||
                code == Keys.HOME || code == Keys.END || code == Keys.ESCAPE) activeConn?.clearComposing()
            sink(InputOp.Key(code, mods))
            return true
        }
        if (e.isCtrlPressed) {
            // Use physical keyCode so Ctrl+C/V/Z/S/A work even when the keyboard layout is Persian.
            if (e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                activeConn?.clearComposing()
                sink(InputOp.Key(512 + (e.keyCode - KeyEvent.KEYCODE_A), mods))
                return true
            }
        }
        val ch = e.unicodeChar
        if (ch != 0) { sink(InputOp.Text(String(Character.toChars(ch)))); return true }
        return false
    }

    private inner class Conn : BaseInputConnection(this, false) {
        private var composing = ""

        fun clearComposing() { composing = "" }

        private fun replaceComposing(new: String) {
            val (backspaces, tail) = composingDiff(composing, new)
            repeat(backspaces) { sink(InputOp.Key(Keys.BACKSPACE)) }
            if (tail.isNotEmpty()) sink(InputOp.Text(tail))
            composing = new
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            replaceComposing(text.toString()); return true
        }
        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            replaceComposing(text.toString()); composing = ""; return true
        }
        override fun finishComposingText(): Boolean { composing = ""; return true }
        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
            if (composing.isNotEmpty()) { replaceComposing(""); return true }
            repeat(beforeLength.coerceIn(0, 64)) { sink(InputOp.Key(Keys.BACKSPACE)) }
            repeat(afterLength.coerceIn(0, 64)) { sink(InputOp.Key(Keys.DELETE)) }
            return true
        }
        override fun deleteSurroundingText(before: Int, after: Int): Boolean {
            if (composing.isNotEmpty()) { replaceComposing(""); return true }
            // Android passes UTF-16 lengths; clamp reasonably and avoid over-deleting a single surrogate pair.
            val bs = if (before == 2) 1 else before.coerceIn(0, 64)
            val del = if (after == 2) 1 else after.coerceIn(0, 64)
            repeat(bs) { sink(InputOp.Key(Keys.BACKSPACE)) }
            repeat(del) { sink(InputOp.Key(Keys.DELETE)) }
            return true
        }
        override fun sendKeyEvent(event: KeyEvent): Boolean { handleKey(event); return true }
        override fun performEditorAction(actionCode: Int): Boolean { sink(InputOp.Key(Keys.RETURN)); return true }
    }
}

/** Computes (backspaces, textToType) to turn [old] composing text into [new] without splitting surrogate pairs. */
internal fun composingDiff(old: String, new: String): Pair<Int, String> {
    var common = old.commonPrefixWith(new).length
    if (common > 0 && Character.isHighSurrogate(old[common - 1])) common--
    val backspaces = old.codePointCount(common, old.length)
    return backspaces to new.substring(common)
}
