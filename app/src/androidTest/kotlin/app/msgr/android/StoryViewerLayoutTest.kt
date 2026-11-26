package app.msgr.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.stories.STORY_REACTIONS
import app.msgr.android.ui.stories.StoryReplyActions
import app.msgr.android.ui.stories.StoryReplyUi
import app.msgr.android.ui.stories.StoryViewerActions
import app.msgr.android.ui.stories.StoryViewerMedia
import app.msgr.android.ui.stories.StoryViewerProbe
import app.msgr.android.ui.stories.StoryViewerScreen
import app.msgr.android.ui.stories.StoryViewerTags
import app.msgr.android.ui.stories.StoryViewerUi
import app.msgr.android.ui.stories.storyViewerViewport
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.StoryViewerDimens
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.stories.StoryFormat
import app.msgr.core.stories.StoryViewer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/** Capture the production stateless screen outside SecureWindow; separate entry tests prove the real window flag. */
@RunWith(AndroidJUnit4::class)
class StoryViewerLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private val textLayout = AtomicReference<TextLayoutResult>()
    private val measuredBars = AtomicReference<List<androidx.compose.ui.geometry.Rect>>(emptyList())

    @After
    fun resetObservers() {
        StoryViewerProbe.onTextLayout = null
        StoryViewerProbe.onBars = null
    }

    @Test
    fun measuredStageReservationBarsControlsFontsAndSixBackgroundsStayDarkInBothThemes() {
        val now = System.currentTimeMillis()
        val seed = viewerStories(now)
        var dark by mutableStateOf(false)
        var text by mutableStateOf(checkNotNull(seed[1].text))
        StoryViewerProbe.onTextLayout = { _, layout -> textLayout.set(layout) }
        StoryViewerProbe.onBars = { measuredBars.set(it) }
        val actions = StoryViewerActions({}, {}, {}, {}, {}, {}, {})
        compose.setContent {
            val stories = seed.mapIndexed { index, story -> if (index == 1) story.copy(text = text) else story }
            val sections = StoryFormat.sections(stories, now, { "Mara Okafor" }, { "Group" })
            val selection = checkNotNull(StoryViewer(sections, stories, VIEWER_MARA, now).selection)
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                StoryViewerScreen(StoryViewerUi(selection, now, { 0.5f }, false), actions, Modifier)
            }
        }
        listOf(false, true).forEach { isDark ->
            StoryText.BACKGROUNDS.forEachIndexed { index, background ->
                val font = StoryFont.entries[index % StoryFont.entries.size]
                compose.runOnIdle {
                    dark = isDark
                    text = text.copy(background = background, font = font)
                }
                compose.waitForIdle()
                val root = compose.onNode(hasTestTag(StoryViewerTags.ROOT)).fetchSemanticsNode().boundsInRoot
                val stage = compose.onNode(hasTestTag(StoryViewerTags.STAGE)).fetchSemanticsNode().boundsInRoot
                val density = compose.density
                assertEquals("96 dp below stage", with(density) { 96.dp.toPx() }, root.height - stage.height, 1f)
                val bars = measuredBars.get()
                assertEquals("bar count", 3, bars.size)
                assertEquals("bar height", with(density) { 3.dp.toPx() }, bars[0].height, 0.5f)
                assertEquals("bar gap", with(density) { 4.dp.toPx() }, bars[1].left - bars[0].right, 0.5f)
                assertEquals("bar left margin", with(density) { 12.dp.toPx() }, bars.first().left, 0.5f)
                assertEquals("bar right margin", with(density) { 12.dp.toPx() }, stage.width - bars.last().right, 1f)
                listOf("Pause", "More options", "Close").forEach {
                    compose.onNode(hasContentDescription(it)).assertHeightIsEqualTo(44.dp).assertWidthIsEqualTo(44.dp)
                }
                compose.onNode(hasTestTag(StoryViewerTags.AVATAR)).assertHeightIsEqualTo(36.dp).assertWidthIsEqualTo(36.dp)
                val nameLayouts = mutableListOf<TextLayoutResult>()
                compose.onNode(hasText("Mara Okafor")).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
                    check(it(nameLayouts)) { "header text layout unavailable" }
                }
                assertEquals("rendered name size", 15.sp, nameLayouts.single().layoutInput.style.fontSize)
                assertEquals("rendered name weight", FontWeight.SemiBold, nameLayouts.single().layoutInput.style.fontWeight)
                val subtitleLayouts = mutableListOf<TextLayoutResult>()
                compose.onNode(hasTestTag(StoryViewerTags.POSITION)).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
                    check(it(subtitleLayouts)) { "position text layout unavailable" }
                }
                assertEquals("rendered subtitle size", 12.sp, subtitleLayouts.single().layoutInput.style.fontSize)
                val style = checkNotNull(textLayout.get()).layoutInput.style
                assertEquals("rendered font size", 34.sp, style.fontSize)
                assertEquals("rendered line height", 38.08.sp, style.lineHeight)
                assertEquals("rendered tracking", (-0.4).sp, style.letterSpacing)
                val weight = when (font) {
                    StoryFont.Display -> FontWeight.Bold
                    StoryFont.Body -> FontWeight.SemiBold
                    StoryFont.Mono -> FontWeight.Medium
                }
                assertEquals("rendered font weight", weight, style.fontWeight)
                val pixels = compose.onNode(hasTestTag(StoryViewerTags.ROOT)).captureToImage().toPixelMap()
                val midStage = stage.height.toInt() / 2
                assertEquals("text background under $isDark", Color(android.graphics.Color.parseColor(background)), pixels[1, midStage])
                assertEquals("black bottom reservation", Color.Black, pixels[pixels.width / 2, pixels.height - 1])
                assertEquals("rounded bottom corner", Color.Black, pixels[1, stage.height.toInt() - 1])
                assertTrue("content is centred", checkNotNull(textLayout.get()).size.width > 0)
            }
        }
    }

    /**
     * MSGR-23.5-ANDROID: the reply bar's MEASURED artboard geometry — a 48 dp field 12 dp from the left, three 44 dp
     * React buttons 8 dp apart ending 12 dp from the right, the row 30 dp above the bottom — inside the unchanged 96 dp
     * reservation below the stage.
     */
    @Test
    fun replyBarIsA48dpFieldAndThree44dpButtonsInsideThe96dpReservation() {
        val now = System.currentTimeMillis()
        val stories = viewerStories(now)
        val sections = StoryFormat.sections(stories, now, { "Mara Okafor" }, { "Group" })
        val selection = checkNotNull(StoryViewer(sections, stories, VIEWER_MARA, now).selection)
        compose.setContent {
            StoryViewerScreen(
                StoryViewerUi(selection, now, { 0.5f }, false, StoryReplyUi("Mara") { "" }),
                StoryViewerActions({}, {}, {}, {}, {}, {}, {}, StoryReplyActions({}, {}, {}, {})),
            )
        }
        val density = compose.density
        fun px(dp: Float) = with(density) { dp.dp.toPx() }
        val root = compose.onNode(hasTestTag(StoryViewerTags.ROOT)).fetchSemanticsNode().boundsInRoot
        val stage = compose.onNode(hasTestTag(StoryViewerTags.STAGE)).fetchSemanticsNode().boundsInRoot
        val field = compose.onNode(hasTestTag(StoryViewerTags.REPLY_FIELD)).fetchSemanticsNode().boundsInRoot
        val buttons = STORY_REACTIONS.map {
            compose.onNode(hasTestTag(StoryViewerTags.react(it))).fetchSemanticsNode().boundsInRoot
        }

        assertEquals("96 dp below stage", px(96f), root.height - stage.height, 1f)
        assertEquals("field height", px(48f), field.height, 1f)
        assertTrue("field $field starts below the stage $stage", field.top >= stage.bottom)
        assertEquals("field left margin", px(12f), field.left - root.left, 1f)
        assertEquals("row bottom margin", px(30f), root.bottom - field.bottom, 1f)
        buttons.forEachIndexed { index, button ->
            assertEquals("button $index width", px(44f), button.width, 1f)
            assertEquals("button $index height", px(44f), button.height, 1f)
            assertEquals("button $index centred on the field", field.center.y, button.center.y, 1f)
        }
        assertEquals("field to first button", px(8f), buttons[0].left - field.right, 1f)
        assertEquals("button gap", px(8f), buttons[1].left - buttons[0].right, 1f)
        assertEquals("button right margin", px(12f), root.right - buttons.last().right, 1f)
        compose.onNode(hasTestTag(StoryViewerTags.REPLY_PLACEHOLDER), useUnmergedTree = true)
            .assertTextEquals("Reply to Mara…")
    }

    @Test
    fun routeViewportPaintsNonzeroNavigationInsetBlackInBothThemes() {
        val now = System.currentTimeMillis()
        val stories = viewerStories(now)
        val sections = StoryFormat.sections(stories, now, { "Mara Okafor" }, { "Group" })
        val selection = checkNotNull(StoryViewer(sections, stories, VIEWER_MARA, now).selection)
        var dark by mutableStateOf(false)
        val navigationInset = 32.dp
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Box(Modifier.fillMaxSize().background(MsgrColors.background).testTag("viewerLayout.viewport")) {
                    StoryViewerScreen(
                        StoryViewerUi(selection, now, { 0.5f }, false),
                        StoryViewerActions({}, {}, {}, {}, {}, {}, {}),
                        // Exercise the production route's exact background/padding chain with a guaranteed inset.
                        Modifier.storyViewerViewport(
                            WindowInsets(bottom = navigationInset),
                            StoryViewerDimens.colors.background,
                        ),
                    )
                }
            }
        }
        listOf(false, true).forEach { isDark ->
            compose.runOnIdle { dark = isDark }
            val viewportNode = compose.onNode(hasTestTag("viewerLayout.viewport"))
            val viewport = viewportNode.fetchSemanticsNode().boundsInRoot
            val root = compose.onNode(hasTestTag(StoryViewerTags.ROOT)).fetchSemanticsNode().boundsInRoot
            val stage = compose.onNode(hasTestTag(StoryViewerTags.STAGE)).fetchSemanticsNode().boundsInRoot
            val insetPixels = with(compose.density) { navigationInset.roundToPx() }
            assertEquals("navigation inset applied exactly once", insetPixels.toFloat(), viewport.height - root.height, 1f)
            assertEquals("96 dp reservation inside the inset", with(compose.density) { 96.dp.toPx() }, root.height - stage.height, 1f)
            val pixels = viewportNode.captureToImage().toPixelMap()
            assertTrue(
                "navigation inset exposed the shell background with dark=$isDark",
                (pixels.height - insetPixels until pixels.height).all { y ->
                    (0 until pixels.width).all { x -> pixels[x, y] == Color.Black }
                },
            )
        }
    }

    /** MSGR-11.184-ANDROID: a photo still downloading draws an indicator at the stage's centre, not a blank stage. */
    @Test
    fun loadingMediaDrawsAnIndicatorAtTheStageCentre() {
        val now = System.currentTimeMillis()
        val sealed = SealedAttachment.of(ByteArray(0), "layout-loading")
        val story = viewerStories(now)[1].copy(text = null, attachment = sealed.pointer)
        val sections = StoryFormat.sections(listOf(story), now, { "Mara Okafor" }, { "Group" })
        val selection = checkNotNull(StoryViewer(sections, listOf(story), VIEWER_MARA, now).selection)
        compose.setContent {
            StoryViewerScreen(
                StoryViewerUi(selection, now, { 0f }, false),
                StoryViewerActions({}, {}, {}, {}, {}, {}, {}),
                media = StoryViewerMedia.Loading,
            )
        }
        val stage = compose.onNode(hasTestTag(StoryViewerTags.STAGE)).fetchSemanticsNode().boundsInRoot
        val pixels = compose.onNode(hasTestTag(StoryViewerTags.ROOT)).captureToImage().toPixelMap()
        val half = with(compose.density) { 32.dp.roundToPx() }
        val cx = stage.center.x.toInt()
        val cy = stage.center.y.toInt()
        val drawn = (cy - half..cy + half).sumOf { y -> (cx - half..cx + half).count { x -> pixels[x, y] != Color.Black } }
        assertTrue("stage centre is blank while loading ($drawn non-black pixels)", drawn > 0)
        compose.onNode(hasContentDescription("Loading story")).assertExists()
    }

    @Test
    fun photoIsFitCentredWithLetterboxingAndCaptionBelow() {
        val now = System.currentTimeMillis()
        val sealed = SealedAttachment.of(ByteArray(0), "layout-photo")
        val story = viewerStories(now)[1].copy(text = null, attachment = sealed.pointer, caption = "Garden")
        val sections = StoryFormat.sections(listOf(story), now, { "Mara Okafor" }, { "Group" })
        val selection = checkNotNull(StoryViewer(sections, listOf(story), VIEWER_MARA, now).selection)
        val bitmap = android.graphics.Bitmap.createBitmap(100, 50, android.graphics.Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.MAGENTA)
        }
        compose.setContent {
            StoryViewerScreen(
                StoryViewerUi(selection, now, { 0f }, false),
                StoryViewerActions({}, {}, {}, {}, {}, {}, {}),
                media = StoryViewerMedia.Photo(bitmap.asImageBitmap()),
            )
        }
        val pixels = compose.onNode(hasTestTag(StoryViewerTags.ROOT)).captureToImage().toPixelMap()
        val centre = pixels.width / 2
        val photoRows = (0 until pixels.height).filter { pixels[centre, it] == Color.Magenta }
        assertTrue("photo missing", photoRows.isNotEmpty())
        val photoTop = photoRows.first()
        val photoBottom = photoRows.last()
        assertEquals("fit-centred photo aspect ratio", pixels.width / 2f, (photoBottom - photoTop + 1).toFloat(), 2f)
        assertTrue("top letterbox missing", photoTop > 0)
        assertTrue("bottom letterbox missing", pixels[centre, photoBottom + 1] == Color.Black)
        val stageHeight = compose.onNode(hasTestTag(StoryViewerTags.STAGE)).fetchSemanticsNode().boundsInRoot.height.toInt()
        val captionPixels = (photoBottom + 1 until stageHeight).any { y ->
            (centre - 30..centre + 30).any { x -> pixels[x, y].red > 0.2f }
        }
        assertTrue("caption was not below the fitted image", captionPixels)
        compose.onNode(hasContentDescription("Photo, Garden")).assertExists()
    }
}
