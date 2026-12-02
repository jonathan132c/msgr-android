package app.msgr.android.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import app.msgr.android.profile.AvatarBitmaps
import app.msgr.android.ui.theme.DarkPalette
import app.msgr.core.chatlist.ChatListFormat

/**
 * A direct-share shortcut's icon (MSGR-28.2-ANDROID), built in memory only: the contact's already-decoded picture from
 * the avatar cache when there is one, else the chat list's two-letter initials on the avatar tile. No avatar file is
 * read or written here — the picture stays in the EncryptedFile store; the launcher keeps only this bitmap.
 */
internal object ShareShortcutIcons {
    /** An adaptive icon's full edge (108dp); the launcher masks the centre 72dp. */
    private const val ADAPTIVE_EDGE_DP = 108f

    /** Initials sized to sit inside the masked centre. */
    private const val TEXT_FRACTION = 0.28f

    /** The icon for a chat titled [title]: [peerAci]'s cached photo when one is decoded, else the title's initials. */
    fun icon(
        context: Context,
        title: String,
        peerAci: String?,
    ): IconCompat {
        val edge = (ADAPTIVE_EDGE_DP * context.resources.displayMetrics.density).toInt()
        val photo = peerAci?.let(AvatarBitmaps.cache::peekLatest)?.asAndroidBitmap()
        return IconCompat.createWithAdaptiveBitmap(photo?.let { cropped(it, edge) } ?: initials(title, edge))
    }

    private fun cropped(
        photo: Bitmap,
        edge: Int,
    ): Bitmap {
        val side = minOf(photo.width, photo.height)
        val source = Rect((photo.width - side) / 2, (photo.height - side) / 2, 0, 0)
        source.right = source.left + side
        source.bottom = source.top + side
        val out = createBitmap(edge, edge)
        Canvas(out).drawBitmap(photo, source, Rect(0, 0, edge, edge), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun initials(
        title: String,
        edge: Int,
    ): Bitmap {
        val out = createBitmap(edge, edge)
        val canvas = Canvas(out)
        canvas.drawColor(DarkPalette.avatarTile.toArgb())
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = DarkPalette.text.toArgb()
                textSize = edge * TEXT_FRACTION
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
        val baseline = edge / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(ChatListFormat.initials(title), edge / 2f, baseline, paint)
        return out
    }
}
