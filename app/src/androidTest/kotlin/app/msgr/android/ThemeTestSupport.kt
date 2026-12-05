package app.msgr.android

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.paletteFor
import org.junit.rules.ExternalResource
import java.io.File
import java.io.FileOutputStream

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
 * How many pixels of this image are exactly [argb] AND sit inside a solid (2 [radius] + 1)-pixel square of it: a
 * painted area, not a gradient's iso-colour band. MSGR-27.14-ANDROID: the light accent fade (#2E3539 → #0B0F11) passes
 * exactly through the dark background #0F1315 along a ~4 px diagonal band, which [countArgb] would count as dark paint.
 */
fun ImageBitmap.countArgbAreas(
    argb: Int,
    radius: Int = 2,
): Int {
    val pixels = toPixelMap()
    val solid = Array(pixels.height) { y -> BooleanArray(pixels.width) { x -> pixels[x, y].toArgb() == argb } }
    fun patch(
        cx: Int,
        cy: Int,
    ): Boolean = (cy - radius..cy + radius).all { y -> (cx - radius..cx + radius).all { x -> solid[y][x] } }
    var count = 0
    for (y in radius until pixels.height - radius) {
        for (x in radius until pixels.width - radius) if (patch(x, y)) count++
    }
    return count
}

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
