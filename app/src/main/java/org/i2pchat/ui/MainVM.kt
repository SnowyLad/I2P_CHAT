package org.i2pchat.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.i2pchat.Engine
import org.i2pchat.UiPreferences
import org.i2pchat.core.Bookmark
import org.i2pchat.core.Contact
import org.i2pchat.core.Msg

sealed interface Route {
    data object Onboarding : Route
    data object Chats : Route
    data class Chat(val conv: Long) : Route
    data class Add(val prefill: String) : Route
    data object Settings : Route
    data object Web : Route
    data object Browser : Route
}

class MainVM(app: Application) : AndroidViewModel(app) {
    val e = Engine.get(app)
    var uiPreferences by mutableStateOf(e.uiPreferences())
        private set

    var route: Route by mutableStateOf(if (e.cfg().nick.isBlank()) Route.Onboarding else Route.Chats)
        private set

    fun go(r: Route) { route = r }
    fun back() { route = Route.Chats }

    val contacts: StateFlow<List<Contact>> = e.db.version.map { e.db.contacts() }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val lastMessages: StateFlow<Map<Long, Msg>> = e.db.version.map { e.db.lastMessages() }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val unread: StateFlow<Map<Long, Int>> = e.db.version.map { e.db.unread() }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val bookmarks: StateFlow<List<Bookmark>> = e.db.version.map { e.db.bookmarks() }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun messages(conv: Long) = e.db.version.map { e.db.messages(conv) }.flowOn(Dispatchers.IO)

    fun saveUiPreferences(preferences: UiPreferences): String? {
        val error = e.saveUiPreferences(preferences)
        if (error == null) uiPreferences = e.uiPreferences()
        return error
    }

    fun addBookmark(title: String, url: String): Boolean = e.db.addBookmark(title, url)
    fun removeBookmark(id: Long) = e.db.removeBookmark(id)
}
