package app.msgr.android

import android.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.profile.AvatarImage
import app.msgr.android.ui.chatlist.ChatListActions
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.chatlist.ChatRowActions
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * MSGR-2.14-ANDROID on the stateless screens: a decoded picture replaces the initials in the conversation header and
 * the chat-list row, inside the same tile (its tokens unchanged); with none — the AC3 case — the initials placeholder
 * is shown, the screen composes, and no notice appears. Groups and Note to Self keep their own tiles.
 */
@RunWith(AndroidJUnit4::class)
class ProfileAvatarScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val photo: ImageBitmap by lazy {
        checkNotNull(AvatarImage.decode(solidJpeg(Color.RED))).asImageBitmap()
    }

    private val conversationActions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private val rowActions =
        object : ChatRowActions {
            override fun open(row: ConversationRow) = Unit

            override fun setPinned(
                row: ConversationRow,
                pinned: Boolean,
            ) = Unit

            override fun setMuted(
                row: ConversationRow,
                muted: Boolean,
            ) = Unit

            override fun markRead(row: ConversationRow) = Unit

            override fun moveToFolder(
                row: ConversationRow,
                folder: String?,
            ) = Unit

            override fun delete(row: ConversationRow) = Unit
        }

    private val listActions =
        object : ChatListActions {
            override val row: ChatRowActions = rowActions

            override fun onQueryChange(query: String) = Unit

            override fun onFilterSelect(filter: ChatFilter) = Unit

            override fun onOpenRequests() = Unit

            override fun onCamera() = Unit

            override fun onMoreOptions() = Unit

            override fun onEditFolders() = Unit
        }

    private fun showConversation(avatar: ImageBitmap?) {
        val state = ConversationUiState(title = "Ada Lovelace", selfAci = SELF, peerAvatar = avatar)
        compose.setContent {
            MsgrTheme {
                ConversationScreen(state, ComposerState(), conversationActions, ConversationFormat(ZoneOffset.UTC))
            }
        }
    }

    private fun showList(avatars: Map<String, ImageBitmap>) {
        val rows =
            listOf(
                ConversationRow(id = "ada", peerAci = ADA, title = "Ada Lovelace"),
                ConversationRow(id = "grace", peerAci = GRACE, title = "Grace Hopper"),
                ConversationRow(id = "team", kind = ConversationKind.Group, title = "Engine team"),
            )
        compose.setContent {
            MsgrTheme {
                ChatListScreen(
                    ui = ChatListUi(rows, emptyList(), ChatFilter.All, "", avatars),
                    actions = listActions,
                    formatter = ChatTimeFormatter(clock = { 0L }),
                )
            }
        }
    }

    @Test
    fun theHeaderShowsThePeersPictureInTheTileInsteadOfInitials() {
        showConversation(photo)

        compose
            .tagged(ConversationTags.HEADER_AVATAR_PHOTO)
            .assertWidthIsEqualTo(MsgrDimens.conversationAvatarSize)
            .assertHeightIsEqualTo(MsgrDimens.conversationAvatarSize)
        compose.tagged(ConversationTags.HEADER_AVATAR_INITIALS).assertDoesNotExist()
    }

    @Test
    fun aPeerWithNoPictureGetsTheInitialsPlaceholderAndTheScreenComposesWithoutANotice() {
        showConversation(null)

        compose.tagged(ConversationTags.HEADER_AVATAR_INITIALS).assertExists()
        compose.onNodeWithText("AL").assertExists()
        compose.tagged(ConversationTags.HEADER_AVATAR_PHOTO).assertDoesNotExist()
        compose.tagged(ConversationTags.ROOT).assertExists()
        compose.tagged(ConversationTags.COMPOSER_FIELD).assertExists()
    }

    @Test
    fun aChatRowShowsItsPeersPictureAndTheOthersKeepTheirInitials() {
        showList(mapOf(ADA to photo))

        compose
            .tagged(ChatListTags.avatarPhoto("ada"))
            .assertWidthIsEqualTo(MsgrDimens.avatarSize)
            .assertHeightIsEqualTo(MsgrDimens.avatarSize)
        compose.tagged(ChatListTags.avatarInitials("ada")).assertDoesNotExist()
        compose.tagged(ChatListTags.avatarInitials("grace")).assertExists()
        compose.tagged(ChatListTags.avatarPhoto("grace")).assertDoesNotExist()
        compose.tagged(ChatListTags.avatarInitials("team")).assertExists()
    }

    private companion object {
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val ADA = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val GRACE = "9d8c7b6a-5f4e-4d3c-8b2a-1f0e9d8c7b6a"
    }
}
