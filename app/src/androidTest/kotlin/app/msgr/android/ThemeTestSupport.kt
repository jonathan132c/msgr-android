package app.msgr.android

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.paletteFor
import org.junit.rules.ExternalResource
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * The palette MsgrTheme resolves on this device right now (MSGR-25.3-ANDROID): the device's light/dark setting, which
 * is what a test gets with no appearance choice saved — every suite starts from a fresh msgr.db. Only the MSGR-25.2
 * Appearance suites save a choice, and they assert the exact palette they picked instead. Pixel assertions read their
 * expected tokens here, so a suite passes on an emulator image in either mode.
 */
fun devicePalette(): MsgrPalette = paletteFor(deviceIsDark())

/** Whether the target app's configuration is in night mode. */
fun deviceIsDark(): Boolean {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    return context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
}

/** The colour most pixels of this image have: a screen's background, measured rather than assumed. */
fun ImageBitmap.dominantArgb(): Int {
    val pixels = toPixelMap()
    val counts = HashMap<Int, Int>()
    for (y in 0 until pixels.height) {
        for (x in 0 until pixels.width) {
            val argb = pixels[x, y].toArgb()
            counts[argb] = (counts[argb] ?: 0) + 1
        }
    }
    return counts.maxBy { it.value }.key
}

/** How many pixels of this image are exactly [argb]. */
fun ImageBitmap.countArgb(argb: Int): Int {
    val pixels = toPixelMap()
    var count = 0
    for (y in 0 until pixels.height) {
        for (x in 0 until pixels.width) if (pixels[x, y].toArgb() == argb) count++
    }
    return count
}

/**
 * The pixels of this image that are exactly [argb] outside [excluded] (root-pixel rectangles), every other pixel
 * counted: a divider, a border, a stroke, a glyph. MSGR-27.14-ANDROID: the light accent fade (#2E3539 → #0B0F11)
 * passes exactly through the dark background #0F1315 on large fade surfaces, and on the chat list's New message button
 * that shade is the fade's darkest visible corner, clipped by the button's rounded edge — no pixel rule tells it from
 * painted #0F1315 there, so the fade surfaces' own bounds ([accentFadeBounds]: the buttons and OUTGOING bubbles only)
 * are left out and the rest of the screen, received bubbles included, is checked whole.
 */
fun ImageBitmap.argbOutside(
    argb: Int,
    excluded: List<Rect>,
): ArgbPixels {
    val pixels = toPixelMap()
    val found = mutableListOf<IntOffset>()
    for (y in 0 until pixels.height) {
        for (x in 0 until pixels.width) {
            if (pixels[x, y].toArgb() != argb) continue
            if (excluded.none { it.contains(Offset(x + PIXEL_CENTRE, y + PIXEL_CENTRE)) }) found += IntOffset(x, y)
        }
    }
    return ArgbPixels(found)
}

/** Pixels [argbOutside] found: [count], and where — the bounding box a failure message names. */
class ArgbPixels(
    private val found: List<IntOffset>,
) {
    val count: Int get() = found.size

    override fun toString(): String {
        if (found.isEmpty()) return "none"
        val xs = "${found.minOf { it.x }}..${found.maxOf { it.x }}"
        return "$count px in x $xs, y ${found.minOf { it.y }}..${found.maxOf { it.y }}"
    }
}

private const val PIXEL_CENTRE = 0.5f

/**
 * The root bounds of every accent-fade surface on screen large enough for the light fade to reach the dark background's
 * shade (MSGR-27.14-ANDROID): the chat list's New message button, the composer's record/send/save-edit control and the
 * conversation's OUTGOING message bubbles. Received bubbles stay inside the scan: their light recv fade (#E4E8E1 →
 * #D5DAD3) never holds the shade, so a #0F1315 pixel in one — or in a quote, preview card, voice control or meta pill
 * drawn inside it — is painted dark background and is counted. None when the screen shows none.
 */
fun SemanticsNodeInteractionsProvider.accentFadeBounds(): List<Rect> {
    val buttons =
        FADE_BUTTONS.map(targetContext()::getString).flatMap { name ->
            onAllNodes(hasContentDescription(name) and hasClickAction()).fetchSemanticsNodes()
        }
    val bubbles =
        onAllNodes(hasTestTagPrefix(ConversationTags.bubble("")), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .filter { isOutgoingBubble(it) }
    return (buttons + bubbles).map { it.boundsInRoot }
}

/**
 * Whether [bubble] is a sent message's bubble. The bubble tag is the same for both directions, so the direction is
 * read from geometry: inside its full-width row ([ConversationTags.message]) a sent bubble sits at the row's end edge
 * and clear of its start edge (mirrored under RTL), a received one at its start edge. A bubble touching both edges, or
 * one without its row, is treated as received, which keeps it inside the scan.
 */
private fun SemanticsNodeInteractionsProvider.isOutgoingBubble(bubble: SemanticsNode): Boolean {
    val id = bubble.config.getOrNull(SemanticsProperties.TestTag)?.removePrefix(ConversationTags.bubble("")) ?: return false
    val row =
        onAllNodes(hasTestTag(ConversationTags.message(id)), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
            ?: return false
    val inner = bubble.boundsInRoot
    val outer = row.boundsInRoot
    val rtl = bubble.layoutInfo.layoutDirection == LayoutDirection.Rtl
    val atEnd = abs(if (rtl) inner.left - outer.left else outer.right - inner.right) <= EDGE_SLACK_PX
    val clearOfStart = (if (rtl) outer.right - inner.right else inner.left - outer.left) > EDGE_SLACK_PX
    return atEnd && clearOfStart
}

private const val EDGE_SLACK_PX = 1f

private val FADE_BUTTONS =
    listOf(
        R.string.chat_list_new_message,
        R.string.conversation_record_voice,
        R.string.conversation_send,
        R.string.conversation_save_edit,
    )

/**
 * The highest WCAG contrast any pixel of this image reaches against [background]: its most legible ink. The
 * background's luminance is computed once and each distinct colour's contrast once, so a full-screen capture costs one
 * map lookup per pixel, not a luminance pair.
 */
fun ImageBitmap.bestContrastAgainst(background: Int): Double {
    val pixels = toPixelMap()
    val backgroundLuminance = wcagLuminance(background)
    val seen = HashMap<Int, Double>()
    var best = 1.0
    for (y in 0 until pixels.height) {
        for (x in 0 until pixels.width) {
            val argb = pixels[x, y].toArgb()
            val ratio = seen.getOrPut(argb) { contrastOfLuminances(wcagLuminance(argb), backgroundLuminance) }
            if (ratio > best) best = ratio
        }
    }
    return best
}

/** WCAG 2.x contrast ratio of two opaque ARGB colours. */
fun wcagContrast(
    a: Int,
    b: Int,
): Double = contrastOfLuminances(wcagLuminance(a), wcagLuminance(b))

private fun contrastOfLuminances(
    a: Double,
    b: Double,
): Double = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)

/** WCAG relative luminance of an ARGB colour (alpha ignored). */
fun wcagLuminance(argb: Int): Double {
    val color = Color(argb)
    fun channel(c: Float): Double = if (c <= 0.04045f) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
}

/**
 * Saves [image] as `<name>.png`, the screenshot a proof names as its artifact: into the run's additional test output
 * (AGP passes `additionalTestOutputDir` and pulls it into app/build/outputs/…additional_output) when the run gives one,
 * else into the app's external files dir under light-theme. Returns the file written.
 */
fun saveScreenshot(
    name: String,
    image: ImageBitmap,
): File {
    val given = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
    val dir =
        given?.let(::File)
            ?: File(checkNotNull(targetContext().getExternalFilesDir(null)) { "no external files dir" }, "light-theme")
    dir.mkdirs()
    val file = File(dir, "$name.png")
    FileOutputStream(file).use { out ->
        check(image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)) { "PNG encode of $name failed" }
    }
    check(file.length() > 0) { "screenshot $file is empty" }
    return file
}

private const val PNG_QUALITY = 100

/**
 * Sets the device's system dark theme with `cmd uimode night yes|no` (the shell's own switch, what Settings → Display
 * → Dark theme flips) and puts back the mode the device had before the test, so neighbouring suites keep the image's
 * mode. [night] is the mode applied at the start of each test; [set] flips it mid-test. [restore] overrides the mode
 * put back afterwards: a force-stop proof's `stage` is killed before it can restore, so its `verify` would otherwise
 * read (and leave) the mode the stage set.
 */
class SystemNightModeRule(
    private val night: Boolean,
    private val restore: Boolean? = null,
) : ExternalResource() {
    private var original: String? = null

    override fun before() {
        // "Night mode: yes|no|auto|custom".
        original = shell("cmd uimode night").substringAfter(':').trim()
        set(night)
    }

    override fun after() {
        val mode = restore?.let { if (it) "yes" else "no" } ?: original?.takeIf { it in RESTORABLE } ?: "no"
        shell("cmd uimode night $mode")
    }

    /** Applies the system dark setting [dark] now; returns once the shell command has finished. */
    fun set(dark: Boolean) {
        val reply = shell("cmd uimode night ${if (dark) "yes" else "no"}")
        check(reply.endsWith(if (dark) "yes" else "no")) { "cmd uimode night replied \"$reply\"" }
    }

    /** Runs [command] as the shell user and waits for it by reading its output to the end. */
    private fun shell(command: String): String {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText().trim() }
    }

    private companion object {
        val RESTORABLE = setOf("yes", "no", "auto")
    }
}
