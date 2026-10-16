package app.msgr.android.ui.backups

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import java.io.FileOutputStream
import java.io.IOException

// The three ways the Backups screen hands the recovery key to its owner (MSGR-9.2-ANDROID). None writes it to the
// app's own storage: the clip is marked sensitive and cleared after 60 s, the share sheet and the print job hand it to
// what the user picks.

/** Puts [text] on the clipboard as [label], marked sensitive (Android 13+ hides it from previews and suggestions). */
internal fun Context.copySensitive(
    label: String,
    text: String,
) {
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

/**
 * Clears the clipboard if it still holds the clip labelled [label] (or the label cannot be read, as in the
 * background on Android 10+, where the clip this screen made 60 s ago is the likely one).
 */
internal fun Context.clearSensitive(label: String) {
    val clipboard = getSystemService(ClipboardManager::class.java) ?: return
    val current = clipboard.primaryClipDescription?.label
    if (current != null && current != label) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        clipboard.clearPrimaryClip()
    } else {
        clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
    }
}

/** The system share sheet with [text] as text/plain, so a password manager can keep it. */
internal fun Context.shareKey(text: String) {
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
    startActivity(Intent.createChooser(send, null))
}

/** A PrintManager job named [jobName] of one page: [title] and the key's [lines] in a monospace face. */
internal fun Context.printKey(
    jobName: String,
    title: String,
    lines: List<String>,
) {
    val manager = getSystemService(PrintManager::class.java) ?: return
    manager.print(jobName, KeyPageAdapter(this, title, lines), null)
}

/** Lays out and writes the single key page as a PDF; nothing is kept once the job has it. */
private class KeyPageAdapter(
    private val context: Context,
    private val title: String,
    private val lines: List<String>,
) : PrintDocumentAdapter() {
    private var attributes: PrintAttributes? = null

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?,
    ) {
        attributes = newAttributes
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }
        val info =
            PrintDocumentInfo
                .Builder(FILE_NAME)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(1)
                .build()
        callback.onLayoutFinished(info, oldAttributes != newAttributes)
    }

    override fun onWrite(
        pages: Array<out PageRange>?,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback,
    ) {
        val document = PrintedPdfDocument(context, attributes ?: PrintAttributes.Builder().build())
        try {
            val page = document.startPage(0)
            val canvas = page.canvas
            val titlePaint = Paint().apply { textSize = TITLE_SIZE }
            val keyPaint = Paint().apply {
                textSize = KEY_SIZE
                typeface = Typeface.MONOSPACE
            }
            canvas.drawText(title, MARGIN, MARGIN + TITLE_SIZE, titlePaint)
            lines.forEachIndexed { index, line ->
                canvas.drawText(line, MARGIN, MARGIN + TITLE_SIZE + LINE_GAP * (index + 1), keyPaint)
            }
            document.finishPage(page)
            FileOutputStream(destination.fileDescriptor).use { document.writeTo(it) }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: IOException) {
            callback.onWriteFailed(e.message)
        } finally {
            document.close()
        }
    }

    private companion object {
        const val FILE_NAME = "msgr-recovery-key.pdf"
        const val MARGIN = 72f
        const val TITLE_SIZE = 18f
        const val KEY_SIZE = 16f
        const val LINE_GAP = 28f
    }
}

/** ClipDescription.EXTRA_IS_SENSITIVE's value (API 33; minSdk 26 — older platforms ignore the unknown extra). */
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
