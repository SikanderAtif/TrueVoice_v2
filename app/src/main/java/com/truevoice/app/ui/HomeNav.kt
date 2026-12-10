package com.truevoice.app.ui

import androidx.compose.runtime.*
import com.truevoice.app.data.UserHit

internal const val TAB_HOME = 0
internal const val TAB_CHATS = 1
internal const val TAB_NOTIFICATIONS = 2
internal const val TAB_PROFILE = 3

/** A full screen opened on top of the tabs. */
internal sealed interface Page {
    val user: UserHit
    data class Profile(override val user: UserHit) : Page
    data class Chat(override val user: UserHit) : Page
}

/**
 * Where the user is in the app. Kept outside HomeScreen because the call screen replaces HomeScreen;
 * after a call the user returns to the same chat or profile, with any half-typed message intact.
 */
internal class HomeNav {
    var tab by mutableIntStateOf(TAB_HOME)
        private set
    private val pages = mutableStateListOf<Page>()
    val top: Page? get() = pages.lastOrNull()

    /** Uids picked in the chat list, or null when not selecting. */
    var selectedChats by mutableStateOf<Set<String>?>(null)

    /** Unsent text per friend uid. */
    val drafts = mutableStateMapOf<String, String>()

    fun selectTab(newTab: Int) {
        tab = newTab
        selectedChats = null
    }

    /** Opens a page. If it is already open underneath, it moves to the top, so chat <-> profile never piles up. */
    fun open(page: Page) {
        pages.removeAll { it::class == page::class && it.user.uid == page.user.uid }
        pages.add(page)
    }

    fun back() { pages.removeLastOrNull() }

    /** From a notification: the chat, with the chat list behind it. */
    fun openChatFromList(user: UserHit) {
        pages.clear()
        selectTab(TAB_CHATS)
        pages.add(Page.Chat(user))
    }
}
