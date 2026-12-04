package app.msgr.android.ui.theme

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/*
 * Key presses for a press surface (MSGR-11.214-ANDROID, the MSGR-27.2 review nit). MsgrTheme turns the Material
 * ripple off, and a pressFill / pressRaised surface with no interaction source watches pointers only (a Material
 * button's clickable keeps its source private), so Enter, D-pad centre or Space on a focused button drew no press.
 * The clickable inside consumes those keys on the bubbling pass, so the surface reads them on the PREVIEW (tunnel)
 * pass, before it, and never consumes them: the click stays the clickable's.
 */

/** The keys a foundation clickable clicks on: the press keys of a focused button. */
private val PressKeySet = setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar)

/**
 * The pure key rule: true (pressed) for a first key down of a press key, false (released) for its key up, null for
 * anything else — another key, or an auto-repeated key down ([repeatCount] above 0), which must not restart the press.
 */
internal fun pressKeyChange(
    key: Key,
    type: KeyEventType,
    repeatCount: Int,
): Boolean? = when {
    key !in PressKeySet -> null
    type == KeyEventType.KeyDown -> if (repeatCount == 0) true else null
    type == KeyEventType.KeyUp -> false
    else -> null
}

/**
 * Reports a focused control's press-key presses to [onChange] — true on the key down, false on its key up or on
 * [release] (its owner's focus left the control while the key was held, so the key up goes elsewhere) — from the
 * preview pass. It never consumes a key event, and reports a release only for a press it reported.
 */
internal class PressKeyNode(
    private val onChange: (Boolean) -> Unit,
) : Modifier.Node(),
    KeyInputModifierNode {
    private var held = false

    override fun onPreKeyEvent(event: KeyEvent): Boolean {
        pressKeyChange(event.key, event.type, event.nativeKeyEvent.repeatCount)?.let(::report)
        return false
    }

    override fun onKeyEvent(event: KeyEvent): Boolean = false

    /** Ends a held key press without its key up: focus left the control. */
    fun release() = report(false)

    private fun report(down: Boolean) {
        if (down == held) return
        held = down
        onChange(down)
    }
}
