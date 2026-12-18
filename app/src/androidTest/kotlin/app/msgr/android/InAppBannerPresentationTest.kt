package app.msgr.android

import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.notify.BannerArrival
import app.msgr.android.notify.InAppBannerGate
import app.msgr.android.notify.InAppBannerModel
import app.msgr.android.notify.InAppBannerState
import app.msgr.android.ui.notify.InAppBannerActions
import app.msgr.android.ui.notify.InAppBannerCard
import app.msgr.android.ui.notify.InAppBannerHost
import app.msgr.android.ui.notify.InAppBannerTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Presentation regressions for MSGR-11.94-ANDROID; real speech and phone observations remain manual. */
@RunWith(AndroidJUnit4::class)
class InAppBannerPresentationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var fontScale by mutableStateOf(1f)
    private var direction by mutableStateOf(LayoutDirection.Ltr)
    private var insets by mutableStateOf(WindowInsets(0, 0, 0, 0))
    private var cardWidth by mutableStateOf(320.dp)
    private var model by mutableStateOf(sample())
    private lateinit var density: Density
    private lateinit var platformInsets: WindowInsets
    private lateinit var measurer: TextMeasurer

    private fun sample() = InAppBannerModel(
        conversationId = "presentation",
        title = TITLE,
        peerAci = null,
        isGroup = false,
        count = 1,
        latestText = "Hi",
        shownAt = 0L,
    )

    private fun showHost(usePlatformInsets: Boolean = false) {
        // The host's lifetime clock stays pinned while Compose waits for its entrance animation to finish.
        val state = InAppBannerState { 0L }
        assertTrue(
            "fixture offered",
            state.offer(BannerArrival("presentation", TITLE, null, false, false, false, "Hi"), locked = false),
        )
        compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
        compose.setContent {
            density = LocalDensity.current
            platformInsets = WindowInsets.safeDrawing
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                MsgrTheme {
                    Box(Modifier.fillMaxSize().testTag(ROOT)) {
                        val nav = rememberNavController()
                        if (usePlatformInsets) {
                            InAppBannerHost(shellNav = nav, state = state)
                        } else {
                            InAppBannerHost(shellNav = nav, state = state, windowInsets = insets)
                        }
                    }
                }
            }
        }
        compose.awaitBanner()
        compose.waitForIdle()
    }

    @Test
    fun edgeToEdgeDefaultInsetsClearTheBanner() {
        showHost(usePlatformInsets = true)
        // Await the platform's inset delivery, not an arbitrary delay after enableEdgeToEdge.
        compose.waitUntil(ASYNC_TIMEOUT_MS) { platformInsets.getTop(density) > 0 }
        compose.waitForIdle()
        assertPlacement(platformInsets)
    }

    @Test
    fun syntheticInsetsAreAppliedOnce() {
        showHost()
        val cases =
            listOf(
                InsetsCase(),
                InsetsCase(top = 180),
                InsetsCase(left = 21, top = 180, right = 47),
                InsetsCase(left = 21, top = 180, right = 47, direction = LayoutDirection.Rtl),
                InsetsCase(left = 21, top = 180, right = 47, bottom = 120),
            )
        val height = compose.onNodeWithTag(InAppBannerTags.BANNER).fetchSemanticsNode().size.height
        cases.forEach { fixture ->
            compose.runOnIdle {
                direction = fixture.direction
                insets = WindowInsets(fixture.left, fixture.top, fixture.right, fixture.bottom)
            }
            // Idling waits for recomposition, measure and placement after the inset/direction change.
            compose.waitForIdle()
            assertPlacement(insets)
            assertEquals(
                "bottom inset must not constrain a top banner: $fixture",
                height,
                compose.onNodeWithTag(InAppBannerTags.BANNER).fetchSemanticsNode().size.height,
            )
        }
    }

    private fun assertPlacement(safe: WindowInsets) {
        val root = compose.onNodeWithTag(ROOT).fetchSemanticsNode().boundsInRoot
        val card = compose.onNodeWithTag(InAppBannerTags.BANNER).fetchSemanticsNode().boundsInRoot
        // Artboard spacing, specified independently of the implementation's tokens: 54dp from the frame's top edge
        // (the artboard's status band sits above it), the safe top only a minimum clearance; 10dp inside the safe sides.
        val top = maxOf(with(density) { 54.dp.roundToPx() }, safe.getTop(density))
        val side = with(density) { 10.dp.roundToPx() }
        assertEquals("top: card=$card, root=$root", root.top + top, card.top, PIXEL)
        assertEquals(
            "left: card=$card, root=$root, direction=$direction",
            root.left + safe.getLeft(density, direction) + side,
            card.left,
            PIXEL,
        )
        assertEquals(
            "right: card=$card, root=$root, direction=$direction",
            root.right - safe.getRight(density, direction) - side,
            card.right,
            PIXEL,
        )
    }

    private fun showCard() {
        compose.setContent {
            val base = LocalDensity.current
            density = Density(base.density, fontScale)
            CompositionLocalProvider(LocalDensity provides density) {
                measurer = rememberTextMeasurer()
                MsgrTheme {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.width(cardWidth)) {
                            InAppBannerCard(model, photo = null, timerFraction = null, actions = NoActions)
                        }
                    }
                }
            }
        }
        compose.awaitBanner()
        compose.waitForIdle()
    }

    @Test
    fun openActionPreservesVisibleTextAndSeparateDismiss() {
        // Connect the real accessibility bridge before composition, then await the exported Open subtree's text.
        connectAccessibility()
        showCard()
        listOf(1, 3).forEach { count ->
            compose.runOnIdle { model = sample().copy(count = count, isGroup = count > 1, latestText = BODY) }
            compose.waitForIdle()
            val body = if (count == 1) BODY else groupedBody(count, BODY)
            assertOpenSemantics(body)
            assertExportedAccessibility(body)
        }
    }

    private fun assertOpenSemantics(body: String) {
        val open = compose.onNodeWithTag(InAppBannerTags.OPEN).fetchSemanticsNode().config
        val label = targetContext().getString(R.string.in_app_banner_open, TITLE)
        val now = targetContext().getString(R.string.in_app_banner_now)
        assertEquals(
            "visible text order, excluding decorative initials",
            listOf(TITLE, now, body),
            compose.bannerTexts(),
        )
        assertNull(
            "a description must not override the merged text",
            open.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals("open role", Role.Button, open[SemanticsProperties.Role])
        assertEquals("localized click action", label, open[SemanticsActions.OnClick].label)
        val card = compose.onNodeWithTag(InAppBannerTags.BANNER).fetchSemanticsNode().config
        assertEquals("polite live region", LiveRegionMode.Polite, card[SemanticsProperties.LiveRegion])
        val dismiss = compose.onNodeWithTag(InAppBannerTags.DISMISS).fetchSemanticsNode().config
        assertEquals("separate dismiss role", Role.Button, dismiss[SemanticsProperties.Role])
        assertEquals(
            "separate dismiss description",
            listOf(targetContext().getString(R.string.in_app_banner_dismiss)),
            dismiss[SemanticsProperties.ContentDescription],
        )
        assertTrue("separate dismiss action", dismiss.contains(SemanticsActions.OnClick))
    }

    private fun assertExportedAccessibility(body: String) {
        val texts = listOf(TITLE, targetContext().getString(R.string.in_app_banner_now), body)
        val label = targetContext().getString(R.string.in_app_banner_open, TITLE)
        val nodes = awaitExportedOpen(label, texts)
        val open = nodes.single { it.clickable && it.clickLabel == label }
        val openNodes = open.subtree()
        // Android receives the unmerged tree. The focusable group owns the action; its Text children
        // and (when present) synthetic role child supply the content that a screen reader merges.
        assertTrue("Android Open group must merge its descendants: $open", open.screenReaderFocusable)
        assertEquals("Android visible text order: $open", texts, openNodes.mapNotNull { it.text })
        assertTrue("Android must announce the visible text: $open", openNodes.all { it.description == null })
        assertTrue("Android button role: $open", openNodes.any { it.className == "android.widget.Button" })
        assertEquals(
            "Android click label",
            label,
            open.clickLabel,
        )
        assertTrue(
            "Android polite live region: $nodes",
            nodes.any { it.liveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE },
        )
        assertFalse("decorative initials in Android accessibility: $nodes", nodes.any { it.text == "MO" })
        val dismiss = targetContext().getString(R.string.in_app_banner_dismiss)
        assertTrue("Android separate Dismiss button: $nodes", nodes.any { it.description == dismiss && it.clickable })
        assertFalse("Dismiss must be outside the Open group: $open", openNodes.any { it.description == dismiss })
    }

    @Test
    fun previewSecretsStayOutOfTextDescriptionsAndActionLabels() {
        connectAccessibility()
        val arrival =
            InAppBannerGate.arrival(
                conversation = ConversationRow(id = "presentation", title = TITLE),
                body = SECRET,
                previews = false,
                fallbackTitle = TITLE,
                chatLocked = false,
            )
        model = sample().copy(latestText = arrival.text)
        showCard()
        listOf(1, 3).forEach { count ->
            compose.runOnIdle { model = model.copy(count = count) }
            compose.waitForIdle()
            val body =
                if (count == 1) {
                    targetContext().getString(R.string.notification_new_message)
                } else {
                    targetContext().resources.getQuantityString(R.plurals.in_app_banner_count, count, count)
                }
            assertOpenSemantics(body)
            assertExportedAccessibility(body)
            val config = compose.onNodeWithTag(InAppBannerTags.OPEN).fetchSemanticsNode().config
            val strings = compose.bannerStrings() + config[SemanticsActions.OnClick].label.orEmpty()
            assertFalse("secret in Compose semantics: $strings", strings.any { SECRET in it })
            val exported = exportedNodes()
            assertFalse("secret in Android accessibility: $exported", exported.any { SECRET in it.toString() })
        }
    }

    @Test
    fun titleAndNowShareABaseline() {
        cardWidth = 260.dp
        model = sample().copy(title = "Mara Okafor and the extended family")
        showCard()
        listOf(1f, 1.5f).forEach { scale ->
            compose.runOnIdle { fontScale = scale }
            compose.waitForIdle()
            val title = textNode(model.title)
            val now = textNode(targetContext().getString(R.string.in_app_banner_now))
            val titleLayout = textLayout(title)
            val nowLayout = textLayout(now)
            val titleBaseline = title.fetchSemanticsNode().positionInRoot.y + titleLayout.firstBaseline
            val nowBaseline = now.fetchSemanticsNode().positionInRoot.y + nowLayout.firstBaseline
            assertTrue("narrow title must ellipsize at scale $scale", titleLayout.isLineEllipsized(0))
            assertEquals("title/now baseline at scale $scale", titleBaseline, nowBaseline, PIXEL)
        }
    }

    @Test
    fun bodyUsesArtboardLineHeightAndMeasuredHeight() {
        showCard()
        val bodies = listOf("Hi", "First line\nSecond line", List(40) { "overflow" }.joinToString(" "))
        listOf(1f, 1.5f).forEach { scale ->
            listOf(260.dp, 320.dp).forEach { width ->
                bodies.forEachIndexed { index, body ->
                    compose.runOnIdle {
                        fontScale = scale
                        cardWidth = width
                        model = sample().copy(latestText = body)
                    }
                    compose.waitForIdle()
                    assertBodyMetrics(body, expectedLines = if (index == 0) 1 else 2, overflowing = index == 2)
                }
            }
        }
    }

    private fun assertBodyMetrics(
        body: String,
        expectedLines: Int,
        overflowing: Boolean,
    ) {
        val node = textNode(body)
        val layout = textLayout(node)
        val diagnostic = "fontScale=$fontScale, width=$cardWidth, lines=${layout.lineCount}, size=${layout.size}"
        assertEquals("body font size: $diagnostic", 14.sp, layout.layoutInput.style.fontSize)
        assertEquals("artboard 14sp * 1.35: $diagnostic", 18.9.sp, layout.layoutInput.style.lineHeight)
        assertEquals("Hanken family: $diagnostic", MsgrTypography.body.fontFamily, layout.layoutInput.style.fontFamily)
        assertEquals("regular weight: $diagnostic", FontWeight.Normal, layout.layoutInput.style.fontWeight)
        assertEquals("two-line limit: $diagnostic", expectedLines, layout.lineCount)
        assertEquals("ellipsis: $diagnostic", overflowing, layout.isLineEllipsized(layout.lineCount - 1))
        if (expectedLines == 2) {
            val spacing = layout.getLineBaseline(1) - layout.getLineBaseline(0)
            // Nonlinear font scaling changes 14sp and 18.9sp by different factors. Compose preserves
            // the artboard's line-height/font-size ratio using the scaled font size.
            val expectedSpacing = with(density) { 14.sp.toPx() } * 1.35f
            assertEquals("measured baseline spacing: $diagnostic", expectedSpacing, spacing, PIXEL)
        }
        // Independent 14sp/18.9sp paragraph; use the real font engine so first/last-line trimming is respected.
        val expected =
            compose.runOnIdle {
                measurer.measure(
                    text = body,
                    style =
                    TextStyle(
                        fontFamily = MsgrTypography.body.fontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 14.sp,
                        lineHeight = 18.9.sp,
                    ),
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 2,
                    constraints = layout.layoutInput.constraints,
                )
            }
        assertEquals(
            "measured paragraph height: $diagnostic",
            expected.size.height.toFloat(),
            layout.size.height.toFloat(),
            PIXEL,
        )
        assertEquals(
            "Text must fit its measured node: $diagnostic",
            layout.size.height,
            node.fetchSemanticsNode().size.height,
        )
        val bounds = node.fetchSemanticsNode().boundsInRoot
        val card = compose.onNodeWithTag(InAppBannerTags.BANNER).fetchSemanticsNode().boundsInRoot
        assertTrue(
            "body $bounds is outside card $card: $diagnostic",
            card.contains(bounds.topLeft) && card.contains(bounds.bottomRight),
        )
    }

    private fun textNode(text: String): SemanticsNodeInteraction = compose.onNode(hasText(text), useUnmergedTree = true)

    private fun textLayout(node: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val semantics = node.fetchSemanticsNode()
        compose.runOnIdle { semantics.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
        assertEquals("one measured Text layout", 1, layouts.size)
        return layouts.single()
    }

    private fun groupedBody(
        count: Int,
        text: String,
    ): String = targetContext().resources.getQuantityString(R.plurals.in_app_banner_count_latest, count, count, text)

    private fun awaitExportedOpen(
        label: String,
        texts: List<String>,
    ): List<ExportedNode> {
        var nodes = emptyList<ExportedNode>()
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            nodes = exportedNodes()
            nodes.any { it.clickable && it.clickLabel == label && it.subtree().mapNotNull { child -> child.text } == texts }
        }
        return nodes
    }

    private fun connectAccessibility() {
        assertNotNull(
            "Android accessibility bridge connected",
            InstrumentationRegistry.getInstrumentation().uiAutomation.serviceInfo,
        )
    }

    /** Fresh snapshots avoid holding stale Android nodes across asynchronous accessibility updates. */
    private fun exportedNodes(): List<ExportedNode> {
        fun snapshot(node: AccessibilityNodeInfo): ExportedNode {
            val click = node.actionList.firstOrNull { it.id == AccessibilityNodeInfo.ACTION_CLICK }
            return ExportedNode(
                text = node.text?.toString(),
                description = node.contentDescription?.toString(),
                clickLabel = click?.label?.toString(),
                clickable = node.isClickable,
                className = node.className?.toString(),
                liveRegion = node.liveRegion,
                screenReaderFocusable = AccessibilityNodeInfoCompat.wrap(node).isScreenReaderFocusable,
                children = (0 until node.childCount).mapNotNull { index -> node.getChild(index)?.let(::snapshot) },
            )
        }
        val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
        return root?.let(::snapshot)?.subtree().orEmpty()
    }

    private data class ExportedNode(
        val text: String?,
        val description: String?,
        val clickLabel: String?,
        val clickable: Boolean,
        val className: String?,
        val liveRegion: Int,
        val screenReaderFocusable: Boolean,
        val children: List<ExportedNode>,
    ) {
        fun subtree(): List<ExportedNode> = listOf(this) + children.flatMap { it.subtree() }
    }

    private data class InsetsCase(
        val left: Int = 0,
        val top: Int = 0,
        val right: Int = 0,
        val bottom: Int = 0,
        val direction: LayoutDirection = LayoutDirection.Ltr,
    )

    private object NoActions : InAppBannerActions {
        override fun onOpen() = Unit

        override fun onDismiss() = Unit

        override fun onHold(held: Boolean) = Unit
    }

    private companion object {
        const val ROOT = "banner.presentation.root"
        const val TITLE = "Mara Okafor"
        const val BODY = "Coffee at noon"
        const val SECRET = "preview-secret-11-94"
        const val PIXEL = 1f
    }
}
