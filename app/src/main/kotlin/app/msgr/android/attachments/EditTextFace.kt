package app.msgr.android.attachments

import android.content.Context
import android.content.res.Resources
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import app.msgr.android.R
import app.msgr.core.camera.TextFont
import java.io.IOException

/**
 * The typeface of a text item's [TextFont] (MSGR-31.23-ANDROID): [TextFont.Display] is the bundled Bricolage Grotesque
 * 700, the very file [app.msgr.android.ui.theme.MsgrTypography.display] is built from, so the on-screen preview, the
 * photo flatten and the video burn-in all draw the same glyphs. Loaded once per process. A missing or unreadable font
 * is a loud [IOException], NEVER a silent fall back to a system face: a send would otherwise carry text the user did
 * not see.
 */
internal object EditTextFace {
    @Volatile
    private var display: Typeface? = null

    /** The face for [font]. Blocking on the first call (a resource read): not on the main thread's hot path. */
    fun of(
        context: Context,
        font: TextFont,
    ): Typeface = when (font) {
        TextFont.Display -> display(context)
    }

    /** The display face when it is already loaded, else null; never reads a resource (safe on the main thread). */
    fun displayIfLoaded(): Typeface? = display

    /** The display face (Bricolage Grotesque 700). */
    fun display(context: Context): Typeface = display ?: synchronized(this) {
        display ?: load(context).also { display = it }
    }

    private fun load(context: Context): Typeface {
        val face =
            try {
                ResourcesCompat.getFont(context, R.font.bricolage_grotesque_bold)
            } catch (e: Resources.NotFoundException) {
                throw IOException("display font missing", e)
            }
        return face ?: throw IOException("display font unreadable")
    }
}
