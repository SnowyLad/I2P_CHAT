@file:OptIn(ExperimentalMaterial3Api::class)

package org.i2pchat.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.i2pchat.R
import org.i2pchat.VoiceRecorder
import org.i2pchat.core.Status
import kotlin.math.abs

@Composable
fun ChatScreen(vm: MainVM, conv: Long) {
    val isPublic = conv == 0L
    val contacts by vm.contacts.collectAsStateWithLifecycle()
    val contact = contacts.firstOrNull { it.id == conv }
    val msgs by remember(conv) { vm.messages(conv) }.collectAsStateWithLifecycle(emptyList())
    val progress by vm.e.progress.collectAsStateWithLifecycle()

    DisposableEffect(conv) {
        vm.e.activeConv = conv
        vm.viewModelScope.launch(Dispatchers.IO) { vm.e.db.markSeen(conv) }
        onDispose { vm.e.activeConv = -1 }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton({ vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(contact?.name ?: "", 40, isPublic)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(if (isPublic) stringResource(R.string.public_channel) else contact?.name ?: "", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!isPublic) { Icon(Icons.Filled.Lock, null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(3.dp)) }
                                Text(stringResource(if (isPublic) R.string.public_sub else R.string.private_sub), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        bottomBar = { Column(Modifier.navigationBarsPadding().imePadding()) { InputBar(vm, conv) } },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (contact != null && contact.status == Status.PENDING) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TextButton({ vm.e.acceptContact(contact.id) }) { Text(stringResource(R.string.accept)) }
                        TextButton({ vm.e.blockContact(contact.id); vm.back() }) { Text(stringResource(R.string.block)) }
                        TextButton({ vm.e.deleteContact(contact.id); vm.back() }) { Text(stringResource(R.string.delete)) }
                    }
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true, contentPadding = PaddingValues(vertical = 8.dp)) {
                items(msgs, key = { it.id }) { m ->
                    Bubble(m, isPublic, progress[m.id]) { if (m.conv != 0L) vm.e.retry(m.id) }
                }
            }
        }
    }
}

@Composable
private fun InputBar(vm: MainVM, conv: Long) {
    val ctx = LocalContext.current
    val isPrivate = conv != 0L
    var text by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var willCancel by remember { mutableStateOf(false) }
    var elapsed by remember { mutableLongStateOf(0L) }
    val recorder = remember { VoiceRecorder(ctx) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.viewModelScope.launch(Dispatchers.IO) {
            val err = vm.e.sendUri(conv, uri)
            if (err != null) withContext(Dispatchers.Main) { Toast.makeText(ctx, err, Toast.LENGTH_LONG).show() }
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) Toast.makeText(ctx, R.string.mic_denied, Toast.LENGTH_SHORT).show()
    }

    fun finishRecording(cancel: Boolean) {
        recording = false
        if (cancel) { recorder.cancel(); return }
        recorder.stop()?.let { (f, d) -> vm.viewModelScope.launch(Dispatchers.IO) { vm.e.sendVoice(conv, f, d) } }
    }

    LaunchedEffect(recording) {
        val t0 = System.currentTimeMillis()
        while (recording) {
            elapsed = System.currentTimeMillis() - t0
            if (elapsed > 5 * 60_000) finishRecording(false)
            delay(200)
        }
    }

    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
            if (recording) {
                val pulse by rememberInfiniteTransition(label = "rec").animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
                Row(Modifier.weight(1f).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.size(12.dp).alpha(pulse).clip(CircleShape).background(Color(0xFFFF4D4D)))
                    Spacer(Modifier.width(10.dp))
                    Text(durText(elapsed), fontSize = 17.sp)
                    Spacer(Modifier.weight(1f))
                    Text(stringResource(R.string.slide_cancel), color = if (willCancel) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    Spacer(Modifier.width(12.dp))
                }
            } else {
                if (isPrivate) IconButton({ picker.launch(arrayOf("*/*")) }, Modifier.size(48.dp)) { Icon(Icons.Filled.AttachFile, stringResource(R.string.attach), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text(stringResource(R.string.type_message), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    BasicTextField(
                        value = text, onValueChange = { text = it.take(4000) }, maxLines = 6,
                        textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, textDirection = TextDirection.Content),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            val showSend = text.isNotBlank() || !isPrivate
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                    .then(
                        if (showSend) Modifier.clickable { if (text.isNotBlank()) { vm.e.sendText(conv, text); text = "" } }
                        else Modifier.pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (!granted) { micPermission.launch(Manifest.permission.RECORD_AUDIO); return@awaitEachGesture }
                                val started = recorder.start()
                                if (started) { recording = true; willCancel = false }
                                var cancel = false
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.first()
                                    cancel = abs(ch.position.x - down.position.x) > 160f
                                    willCancel = cancel
                                    if (!ch.pressed) break
                                }
                                if (started) finishRecording(cancel)
                            }
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (showSend) Icons.AutoMirrored.Filled.Send else Icons.Filled.Mic, null, tint = Color.White)
            }
        }
    }
}
