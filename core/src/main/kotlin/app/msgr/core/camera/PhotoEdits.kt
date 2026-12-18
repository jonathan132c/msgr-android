package app.msgr.core.camera

/** A point in the unit square of the frame it is normalized in: (0,0) is its top-left, (1,1) its bottom-right. */
data class NormPoint(
    val x: Float,
    val y: Float,
)

/** A rectangle in a unit square, [left] < [right] and [top] < [bottom], inside [0,1]. */
data class NormRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    init {
        require(left < right && top < bottom) { "empty crop rectangle" }
        require(left >= 0f && top >= 0f && right <= 1f && bottom <= 1f) { "crop rectangle outside the image" }
    }

    /** This rectangle after the image it sits on is turned one quarter clockwise: (x,y) becomes (1-y, x). */
    fun rotated(): NormRect = NormRect(1f - bottom, left, 1f - top, right)

    companion object {
        val FULL = NormRect(0f, 0f, 1f, 1f)

        /** [left]..[right] x [top]..[bottom] clamped into [0,1]; null when nothing is left of it. */
        fun clamped(
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
        ): NormRect? {
            val l = left.coerceIn(0f, 1f)
            val t = top.coerceIn(0f, 1f)
            val r = right.coerceIn(0f, 1f)
            val b = bottom.coerceIn(0f, 1f)
            return if (l < r && t < b) NormRect(l, t, r, b) else null
        }
    }
}

/** The crop choices (MSGR-31.22-ANDROID): the user's own rectangle, the image's own shape, or a fixed shape. */
// detekt MagicNumber: the ticket's preset shapes (1:1, 4:3, 16:9) ARE the data of these constants.
@Suppress("MagicNumber")
enum class CropRatio(
    /** The preset's long side : short side; 0 for the two shapes that are not a fixed ratio. */
    val long: Int,
    val short: Int,
) {
    Free(0, 0),
    Original(0, 0),
    Square(1, 1),
    FourThree(4, 3),
    SixteenNine(16, 9),
    ;

    /** True for the presets whose shape is fixed ([Square], [FourThree], [SixteenNine]). */
    val isFixed: Boolean get() = long > 0
}

/** The pen's three widths, each a fraction of the source photo's SHORT edge, so a stroke looks the same at any size. */
// detekt MagicNumber: the three fractions ARE the data of these constants.
@Suppress("MagicNumber")
enum class PenWidth(
    val fraction: Float,
) {
    Thin(0.004f),
    Medium(0.008f),
    Thick(0.016f),
}

/** The pen's palette by identity (the camera is always dark; the colour values live in :app's CameraSendDimens). */
enum class PenColour { White, InkBlue, InkPurple, Warn1, TintGreen }

/**
 * One step of the edit list. The list is OPEN: a later tool adds its own entry here and is flattened by the same path
 * (text, MSGR-31.23-ANDROID, was the first to); none may bypass it.
 */
sealed interface EditEntry {
    /**
     * The crop. [rect] is the user's rectangle for [CropRatio.Free], normalized in the ROTATED frame (the image as
     * currently turned); every other ratio is derived from the image's size at flatten time and has no rect.
     */
    data class Crop(
        val ratio: CropRatio,
        val rect: NormRect?,
    ) : EditEntry

    /** One quarter turn clockwise. */
    data object Rotate : EditEntry

    /**
     * A freehand stroke. [points] are normalized in the UPRIGHT SOURCE frame (the photo as captured, turned upright by
     * its EXIF, before any crop or rotation), so a later crop or rotate never moves ink off the content it was on.
     */
    class Stroke(
        val points: List<NormPoint>,
        val width: PenWidth,
        val colour: PenColour,
    ) : EditEntry {
        init {
            require(points.isNotEmpty()) { "a stroke needs a point" }
        }

        override fun toString(): String = "Stroke(${points.size} points, $width, $colour)"
    }

    /**
     * A text item (MSGR-31.23-ANDROID). [position] is the CENTRE of the text, normalized in the UPRIGHT SOURCE frame
     * like a [Stroke]'s points, so a crop or rotate never moves it off the content it sits on. [scale] multiplies the
     * base glyph height ([TextSizing.BASE_FRACTION] of the source's short edge). [id] names it across edits. The text
     * is typed by the user, so [toString] prints its length only, never the text.
     */
    data class Text(
        val id: Long,
        val text: String,
        val position: NormPoint,
        val scale: Float,
        val font: TextFont = TextFont.Display,
    ) : EditEntry {
        init {
            require(text.isNotBlank()) { "a text item needs text" }
            require(text.length <= TextSizing.MAX_TEXT_CHARS) { "text longer than ${TextSizing.MAX_TEXT_CHARS}" }
            require(scale in TextSizing.MIN_SCALE..TextSizing.MAX_SCALE) { "text scale $scale out of range" }
            require(position.x in 0f..1f && position.y in 0f..1f) { "text position outside the photo" }
        }

        override fun toString(): String = "Text(#$id, ${text.length} chars, $position, x$scale, $font)"
    }

    /**
     * An area of the photo to hide (MSGR-31.9-ANDROID). [rect] is normalized in the UPRIGHT SOURCE frame like a
     * stroke's points, so a crop or turn never moves it off its face. [detected] is true for an area the on-device
     * face detector found and false for one the user dragged. Where a face was is a privacy fact about the photo, so
     * [toString] prints the id and the flag, never a coordinate.
     */
    data class Blur(
        val id: Long,
        val rect: NormRect,
        val detected: Boolean,
    ) : EditEntry {
        override fun toString(): String = "Blur(#$id, detected=$detected)"
    }
}

/**
 * The non-destructive edit list over a capture (MSGR-31.22-ANDROID): nothing here touches the stored capture. It is
 * flattened into the image ONCE, when Send is tapped, before the metadata strip and the encryption. Immutable; every
 * change answers a new list. Pure JVM so the whole contract tests without a device.
 */
// detekt TooManyFunctions: one immutable change per edit the review can make (crop, turn, stroke, text), each tiny.
@Suppress("TooManyFunctions")
class PhotoEdits(
    entries: List<EditEntry> = emptyList(),
) {
    val entries: List<EditEntry> = entries.toList()

    val isEmpty: Boolean get() = entries.isEmpty()

    /** Quarter turns clockwise, 0..3. */
    val quarterTurns: Int get() = entries.count { it is EditEntry.Rotate } % TURNS

    /** The crop in force, or null when the photo is uncropped. */
    val crop: EditEntry.Crop? get() = entries.filterIsInstance<EditEntry.Crop>().lastOrNull()

    /** The strokes in the order they were drawn. */
    val strokes: List<EditEntry.Stroke> get() = entries.filterIsInstance<EditEntry.Stroke>()

    /** The text items in the order they were added. */
    val texts: List<EditEntry.Text> get() = entries.filterIsInstance<EditEntry.Text>()

    /** The blur areas in the order they were added (MSGR-31.9-ANDROID). */
    val blurs: List<EditEntry.Blur> get() = entries.filterIsInstance<EditEntry.Blur>()

    val hasBlur: Boolean get() = entries.any { it is EditEntry.Blur }

    /** True when the list holds text and nothing else: the only edit a video can take (it is burned into frames). */
    val isTextOnly: Boolean get() = entries.isNotEmpty() && entries.all { it is EditEntry.Text }

    /** The crop set to [ratio]; [rect] is read for [CropRatio.Free] only (null = the whole image). One at a time. */
    fun withCrop(
        ratio: CropRatio,
        rect: NormRect? = null,
    ): PhotoEdits = PhotoEdits(
        entries.filterNot { it is EditEntry.Crop } +
            EditEntry.Crop(ratio, if (ratio == CropRatio.Free) rect else null),
    )

    /** This list without its crop (the crop screen shows the whole image under its frame). */
    fun withoutCrop(): PhotoEdits = PhotoEdits(entries.filterNot { it is EditEntry.Crop })

    /** One more quarter turn clockwise; a free crop rectangle turns with the image. */
    fun rotated(): PhotoEdits {
        val turned =
            entries.map { entry ->
                if (entry is EditEntry.Crop && entry.rect != null) entry.copy(rect = entry.rect.rotated()) else entry
            }
        return PhotoEdits(turned + EditEntry.Rotate)
    }

    fun withStroke(stroke: EditEntry.Stroke): PhotoEdits = PhotoEdits(entries + stroke)

    /** Removes the LAST stroke only; the crop and rotations stay, and with no stroke it changes nothing. */
    fun undoStroke(): PhotoEdits {
        val last = entries.indexOfLast { it is EditEntry.Stroke }
        return if (last < 0) this else PhotoEdits(entries.filterIndexed { index, _ -> index != last })
    }

    /** One more text item. */
    fun withText(entry: EditEntry.Text): PhotoEdits = PhotoEdits(entries + entry)

    /** Text [id] moved so its centre is at [to], clamped into the unit square; an unknown id changes nothing. */
    fun movedText(
        id: Long,
        to: NormPoint,
    ): PhotoEdits = replacingText(id) { it.copy(position = NormPoint(to.x.coerceIn(0f, 1f), to.y.coerceIn(0f, 1f))) }

    /** Text [id] resized by the factor [by] (a pinch's zoom), clamped to MIN..MAX; an unknown id changes nothing. */
    fun scaledText(
        id: Long,
        by: Float,
    ): PhotoEdits = replacingText(id) {
        it.copy(scale = (it.scale * by).coerceIn(TextSizing.MIN_SCALE, TextSizing.MAX_SCALE))
    }

    /**
     * Text [id] retyped as [text] (cut by [TextSizing.clip]); text blank after the cut removes the item. An unknown id
     * changes nothing.
     */
    fun editedText(
        id: Long,
        text: String,
    ): PhotoEdits {
        val cut = TextSizing.clip(text)
        return if (cut.isBlank()) withoutText(id) else replacingText(id) { it.copy(text = cut) }
    }

    /** This list without text [id]. */
    fun withoutText(id: Long): PhotoEdits = PhotoEdits(entries.filterNot { it is EditEntry.Text && it.id == id })

    /** One blur area per rect of [rects], in order, ids after the highest blur id; [detected] says who made them. */
    fun withBlurs(
        rects: List<NormRect>,
        detected: Boolean = true,
    ): PhotoEdits {
        var next = (blurs.maxOfOrNull { it.id } ?: 0L) + 1L
        return PhotoEdits(entries + rects.map { EditEntry.Blur(next++, it, detected) })
    }

    /** One area the user dragged ([EditEntry.Blur.detected] false). */
    fun withBlur(rect: NormRect): PhotoEdits = withBlurs(listOf(rect), detected = false)

    /** This list without blur [id]; an unknown id changes nothing. */
    fun withoutBlur(id: Long): PhotoEdits = PhotoEdits(entries.filterNot { it is EditEntry.Blur && it.id == id })

    /** This list without any blur area (Blur faces turned off). */
    fun withoutBlurs(): PhotoEdits = PhotoEdits(entries.filterNot { it is EditEntry.Blur })

    private fun replacingText(
        id: Long,
        change: (EditEntry.Text) -> EditEntry.Text,
    ): PhotoEdits {
        if (entries.none { it is EditEntry.Text && it.id == id }) return this
        return PhotoEdits(entries.map { if (it is EditEntry.Text && it.id == id) change(it) else it })
    }

    override fun toString(): String = "PhotoEdits(${entries.size} entries)"

    companion object {
        val None = PhotoEdits()

        private const val TURNS = 4
    }
}
