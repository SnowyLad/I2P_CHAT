@file:OptIn(ExperimentalMaterial3Api::class)

package org.i2pchat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.i2pchat.Engine
import org.i2pchat.R
import org.i2pchat.core.Contact
import org.i2pchat.core.Kind
import org.i2pchat.core.Msg
import org.i2pchat.core.Status

private fun preview(m: Msg?, voice: String): String = when {
    m == null -> ""
    m.kind == Kind.VOICE -> "🎤 $voice · ${durText(m.dur)}"
    m.kind == Kind.FILE -> "📎 ${m.fname}"
    else -> m.text.lineSequence().firstOrNull().orEmpty()
}

@Composable
fun ChatsScreen(vm: MainVM) {
    val contacts by vm.contacts.collectAsStateWithLifecycle()
    val last by vm.lastMessages.collectAsStateWithLifecycle()
    val unread by vm.unread.collectAsStateWithLifecycle()
    val net by vm.e.net.collectAsStateWithLifecycle()
    val voice = stringResource(R.string.voice_message)

    val netText = when (net) {
        Engine.Net.READY -> R.string.net_ready
        Engine.Net.CONNECTING -> R.string.net_connecting
        Engine.Net.OFF -> R.string.net_off
    }
    val netColor = when (net) {
        Engine.Net.READY -> androidx.compose.ui.graphics.Color(0xFF58B368)
        Engine.Net.CONNECTING -> androidx.compose.ui.graphics.Color(0xFFE0A13A)
        Engine.Net.OFF -> MaterialTheme.colorScheme.error
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(vm.uiPreferences.brandName, fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(netColor))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(netText), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                actions = {
                    IconButton({ vm.go(Route.Browser) }) { Icon(Icons.Filled.TravelExplore, "I2P browser and bookmarks") }
                    IconButton({ vm.go(Route.Web) }) { Icon(Icons.Filled.Language, "Web interface") }
                    IconButton({ vm.go(Route.Settings) }) { Icon(Icons.Filled.Settings, stringResource(R.string.settings)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        floatingActionButton = {
            FloatingActionButton({ vm.go(Route.Add("")) }, containerColor = MaterialTheme.colorScheme.primary, contentColor = androidx.compose.ui.graphics.Color.White) {
                Icon(Icons.Filled.PersonAdd, stringResource(R.string.add_contact))
            }
        },
    ) { pad ->
        val requests = contacts.filter { it.status == Status.PENDING }
        val normal = contacts.filter { it.status == Status.OK }.sortedByDescending { last[it.id]?.ts ?: it.created }
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item {
                ChatRow("", stringResource(R.string.public_channel), preview(last[0L], voice), last[0L]?.ts, unread[0L] ?: 0, true) { vm.go(Route.Chat(0)) }
            }
            if (requests.isNotEmpty()) {
                item { Text(stringResource(R.string.requests), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(16.dp, 14.dp, 16.dp, 4.dp)) }
                items(requests, key = { it.id }) { c -> ContactRow(c, last, unread, voice, vm) }
            }
            items(normal, key = { it.id }) { c -> ContactRow(c, last, unread, voice, vm) }
            if (normal.isEmpty() && requests.isEmpty()) {
                item { Text(stringResource(R.string.empty_chats), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(32.dp)) }
            }
        }
    }
}

@Composable
private fun ContactRow(c: Contact, last: Map<Long, Msg>, unread: Map<Long, Int>, voice: String, vm: MainVM) {
    ChatRow(c.name, c.name, preview(last[c.id], voice), last[c.id]?.ts, unread[c.id] ?: 0, false) { vm.go(Route.Chat(c.id)) }
}

@Composable
private fun ChatRow(avatarName: String, title: String, sub: String, ts: Long?, unread: Int, isPublic: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(avatarName.ifEmpty { title }, 54, isPublic)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (ts != null) Text(timeText(ts), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (unread > 0) {
                    Box(Modifier.defaultMinSize(22.dp, 22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                        Text(if (unread > 99) "99+" else "$unread", color = androidx.compose.ui.graphics.Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
