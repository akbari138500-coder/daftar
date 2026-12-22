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
    init { isFocusable = true; isFocusableInTouchMode = true }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(out: EditorInfo): InputConnection {
        out.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        out.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_ACTION_NONE
        return Conn()
    }

    fun showKeyboard() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
    }
    fun hideKeyboard() {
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
        if (code != 0) { sink(InputOp.Key(code, mods)); return true }
        if (e.isCtrlPressed) {                       // hardware-keyboard shortcuts → letter + Ctrl
            val c = Character.toUpperCase(e.getUnicodeChar(0))
            // awt Key.A = 512 … Key.Z = 537
            if (c in 'A'.code..'Z'.code) { sink(InputOp.Key(512 + (c - 'A'.code), mods)); return true }
        }
        val ch = e.unicodeChar
        if (ch != 0) { sink(InputOp.Text(String(Character.toChars(ch)))); return true }
        return false
    }

    private inner class Conn : BaseInputConnection(this, false) {
        private var composing = ""

        private fun replaceComposing(new: String) {
            var common = composing.commonPrefixWith(new).length
            // Never split a surrogate pair (emoji): back up to the pair's start.
            if (common > 0 && Character.isHighSurrogate(composing.getOrElse(common - 1) { ' ' })) common--
            repeat(composing.codePointCount(common, composing.length)) { sink(InputOp.Key(Keys.BACKSPACE)) }
            val tail = new.substring(common)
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
        override fun deleteSurroundingText(before: Int, after: Int): Boolean {
            if (composing.isNotEmpty()) { replaceComposing(""); return true }
            repeat(before.coerceAtMost(64)) { sink(InputOp.Key(Keys.BACKSPACE)) }
            repeat(after.coerceAtMost(64)) { sink(InputOp.Key(Keys.DELETE)) }
            return true
        }
        override fun sendKeyEvent(event: KeyEvent): Boolean { handleKey(event); return true }
        override fun performEditorAction(actionCode: Int): Boolean { sink(InputOp.Key(Keys.RETURN)); return true }
    }
}
