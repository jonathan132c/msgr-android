package app.msgr.android.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.msgr.android.R

// Static-weight TTFs bundled under res/font (OFL; licenses in assets/licenses). Exactly the weights the design
// canvas loads — variable-font instances are unreliable below API 29 and minSdk is 26.
private val BricolageGrotesque =
    FontFamily(
        Font(R.font.bricolage_grotesque_medium, FontWeight.Medium),
        Font(R.font.bricolage_grotesque_bold, FontWeight.Bold),
    )

private val HankenGrotesk =
    FontFamily(
        Font(R.font.hanken_grotesk_regular, FontWeight.Normal),
        Font(R.font.hanken_grotesk_medium, FontWeight.Medium),
        Font(R.font.hanken_grotesk_semibold, FontWeight.SemiBold),
    )

private val JetBrainsMono =
    FontFamily(
        Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    )

/** msgr's named text styles, sized from the design canvas; display/title are Bricolage, body/caption Hanken. */
object MsgrTypography {
    /** Screen titles ("Chats"): Bricolage 700, 32sp, tightened tracking. */
    val display =
        TextStyle(
            fontFamily = BricolageGrotesque,
            fontWeight = FontWeight.Bold,
            fontSize = 32.sp,
            letterSpacing = (-0.5).sp,
        )

    /** Section and sheet titles: Bricolage 700, 20sp. */
    val title =
        TextStyle(
            fontFamily = BricolageGrotesque,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
        )

    /** Default running text: Hanken 400, 15sp. */
    val body =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 15.sp,
        )

    /**
     * The long-press menu's reaction emoji (MSGR-5.23-ANDROID): Hanken 400, 22.5sp — exactly 1.5x the 15sp [body] they
     * rendered at before. Only the size differs from [body]; the line height stays the font's own, so the glyph box
     * grows in proportion inside the 44dp targets.
     */
    val reactionEmoji =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 22.5.sp,
        )

    /**
     * An emoji-only message of one or two emoji (MSGR-5.21-ANDROID), drawn without a bubble: Hanken 400, 30sp — exactly
     * 2x the 15sp [body] a text message uses. Only the size differs from [body]; the line height stays the font's own.
     */
    val emojiLarge =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 30.sp,
        )

    /** Secondary lines and timestamps: Hanken 400, 13sp. */
    val caption =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 13.sp,
        )

    /** Chat-row titles: Hanken 600, 16sp. */
    val rowTitle =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
        )

    /** Emphasised running text (selected chip, request banner title): Hanken 600, 15sp. */
    val bodyStrong =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
        )

    /** Unread / mention badges: Hanken 600, 13sp. */
    val badge =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
        )

    /** Tab bar labels: Hanken 12sp (600 when selected). */
    val tabLabel =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
        )

    /** The conversation header's peer name: Hanken 600, 16sp (MSGR-3.6-ANDROID). */
    val conversationName =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
        )

    /** Bubble times and the outgoing meta line: Hanken 400, 12sp. */
    val meta =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
        )

    /** Quote blocks: Hanken 400, 13sp (the author line adds 600). */
    val quote =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 13.sp,
        )

    /** The header's initials: Hanken 600, 14sp. */
    val initials =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
        )

    /** A settings screen's title ("Privacy", MSGR-3.8-ANDROID): Bricolage 700, 26sp, -0.3sp tracking. */
    val screenTitle =
        TextStyle(
            fontFamily = BricolageGrotesque,
            fontWeight = FontWeight.Bold,
            fontSize = 26.sp,
            letterSpacing = (-0.3).sp,
        )

    /** The Group info avatar's initials (MSGR-6.2-ANDROID, "TU"): Bricolage 700, 24sp. */
    val groupInitials =
        TextStyle(
            fontFamily = BricolageGrotesque,
            fontWeight = FontWeight.Bold,
            fontSize = 24.sp,
        )

    /** A settings section header (drawn uppercase): Hanken 600, 13sp, 0.6sp tracking. */
    val sectionHeader =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            letterSpacing = 0.6.sp,
        )

    /** The username field and its discriminator chip (MSGR-3.9-ANDROID): JetBrains Mono 500, 18sp. */
    val monoField =
        TextStyle(
            fontFamily = JetBrainsMono,
            fontWeight = FontWeight.Medium,
            fontSize = 18.sp,
        )

    /** The warning card's text (MSGR-3.9-ANDROID): Hanken 400, 14sp, 1.4 line height. */
    val warning =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 19.6.sp,
        )

    /** The Timer screen's explanation card text (MSGR-5.2-ANDROID): Hanken 400, 14sp, 1.4 line height. */
    val note =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 19.6.sp,
        )

    /** The in-app banner's body: Hanken 400, 14sp, the InAppNotification artboard's 1.35 line height. */
    val bannerBody =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 18.9.sp,
        )

    /** The explanation card's "For you" / "For them" / "Backups" labels: Hanken 600, 14sp, 1.4 line height. */
    val noteLabel =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 19.6.sp,
        )

    /** A call tile's initials (MSGR-8.2-ANDROID, Call artboard): Bricolage 700, 34sp. */
    val callInitials =
        TextStyle(
            fontFamily = BricolageGrotesque,
            fontWeight = FontWeight.Bold,
            fontSize = 34.sp,
        )

    /** The Backups screen's title ("Save your recovery key", MSGR-9.2-ANDROID): Bricolage 700, 24sp, -0.3sp. */
    val backupsTitle =
        TextStyle(
            fontFamily = BricolageGrotesque,
            fontWeight = FontWeight.Bold,
            fontSize = 24.sp,
            letterSpacing = (-0.3).sp,
        )

    /** The Backups screen's explanation (MSGR-9.2-ANDROID): Hanken 400, 15sp, 1.45 line height. */
    val backupsIntro =
        TextStyle(
            fontFamily = HankenGrotesk,
            fontWeight = FontWeight.Normal,
            fontSize = 15.sp,
            lineHeight = 21.75.sp,
        )

    /** One 4-character group of the recovery key (MSGR-9.2-ANDROID): JetBrains Mono 500, 16sp, 1sp tracking. */
    val recoveryKey =
        TextStyle(
            fontFamily = JetBrainsMono,
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
            letterSpacing = 1.sp,
        )

    /** The Chat folders delete sheet's title ('Delete "Work"?', MSGR-3.14-ANDROID): Bricolage 700, 22sp. */
    val sheetTitle =
        TextStyle(
            fontFamily = BricolageGrotesque,
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
        )

    /** Codes, safety numbers, usernames: JetBrains Mono 500, 14sp. */
    val mono =
        TextStyle(
            fontFamily = JetBrainsMono,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
        )
}

/** Maps [MsgrTypography] onto Material 3 slots so stock components pick up msgr's fonts. */
internal val MsgrMaterialTypography =
    Typography(
        displaySmall = MsgrTypography.display,
        headlineLarge = MsgrTypography.display,
        titleLarge = MsgrTypography.title,
        bodyLarge = MsgrTypography.body,
        bodyMedium = MsgrTypography.body,
        bodySmall = MsgrTypography.caption,
        labelMedium = MsgrTypography.tabLabel,
        labelSmall = MsgrTypography.tabLabel,
    )
