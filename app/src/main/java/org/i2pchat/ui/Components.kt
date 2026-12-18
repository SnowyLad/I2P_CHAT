package org.i2pchat.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.i2pchat.R
import org.i2pchat.VoicePlayer
import org.i2pchat.core.Kind
import org.i2pchat.core.Msg
import org.i2pchat.core.MsgState
import org.i2pchat.core.humanSize
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

fun timeText(ts: Long): String {
    val now = System.currentTimeMillis()
    val sameDay = SimpleDateFormat("yyyyMMdd", Locale.US).let { it.format(Date(ts)) == it.format(Date(now)) }
    return SimpleDateFormat(if (sameDay) "HH:mm" else "dd/MM", Locale.getDefault()).format(Date(ts))
}

fun durText(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

@Composable
fun Avatar(name: String, size: Int = 52, isPublic: Boolean = false) {
    val color = AvatarPalette[(name.hashCode() and 0x7fffffff) % AvatarPalette.size]
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(if (isPublic) outgoingBrush() else androidx.compose.ui.graphics.SolidColor(color)),
        contentAlignment = Alignment.Center,
    ) {
        if (isPublic) Icon(Icons.Filled.Public, null, tint = Color.White, modifier = Modifier.size((size * 0.55f).dp))
        else Text(name.trim().take(1).uppercase().ifEmpty { "?" }, color = Color.White, fontSize = (size * 0.42f).sp, fontWeight = FontWeight.SemiBold)
    }
}

fun openFile(ctx: Context, path: String) {
    val f = File(path)
    if (!f.exists()) return
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    val ext = f.extension.lowercase()
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    try {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
    } catch (_: ActivityNotFoundException) {}
}

private val imageExt = setOf("jpg", "jpeg", "png", "webp", "gif")

@Composable
private fun rememberThumb(path: String?, ext: String): Bitmap? {
    if (path == null || ext !in imageExt) return null
    val bmp by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, o)
                var s = 1
                while (o.outWidth / s > 900) s *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })
            }.getOrNull()
        }
    }
    return bmp
}

@Composable
private fun Waveform(seed: Long, progress: Float, active: Color, idle: Color, modifier: Modifier) {
    val bars = remember(seed) { val r = Random(seed); List(30) { 0.25f + r.nextFloat() * 0.75f } }
    Canvas(modifier) {
        val w = size.width / (bars.size * 2f - 1f)
        bars.forEachIndexed { i, h ->
            val bh = size.height * h
            drawRoundRect(
                if (i.toFloat() / bars.size <= progress) active else idle,
                topLeft = Offset(i * 2 * w, (size.height - bh) / 2), size = Size(w, bh), cornerRadius = CornerRadius(w / 2),
            )
        }
    }
}

@Composable
fun Bubble(m: Msg, isPublic: Boolean, progress: Float?, onRetry: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val fg = if (m.out) Color.White else MaterialTheme.colorScheme.onSurface
    val sub = if (m.out) Color(0xCCFFFFFF) else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(18.dp, 18.dp, if (m.out) 18.dp else 5.dp, if (m.out) 5.dp else 18.dp)
    val bg = if (m.out) Modifier.background(outgoingBrush()) else Modifier.background(MaterialTheme.colorScheme.surfaceVariant)

    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp), horizontalArrangement = if (m.out) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 310.dp).clip(shape).then(bg).padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (isPublic && !m.out) Text(m.sender, color = AvatarPalette[(m.sender.hashCode() and 0x7fffffff) % AvatarPalette.size], fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            when (m.kind) {
                Kind.TEXT -> Text(m.text, color = fg, fontSize = 16.sp, style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Content))
                Kind.VOICE -> {
                    val playing by VoicePlayer.playing.collectAsState()
                    val pos by VoicePlayer.position.collectAsState()
                    val isPlaying = playing == m.id
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.width(230.dp)) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(if (m.out) Color(0x33FFFFFF) else MaterialTheme.colorScheme.primary)
                                .clickable { m.path?.let { VoicePlayer.toggle(m.id, it) } },
                            contentAlignment = Alignment.Center,
                        ) { Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = Color.White) }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Waveform(m.id, if (isPlaying) pos else 0f, if (m.out) Color.White else MaterialTheme.colorScheme.primary, sub.copy(alpha = 0.45f), Modifier.fillMaxWidth().height(26.dp))
                            Text(durText(m.dur), color = sub, fontSize = 12.sp)
                        }
                    }
                }
                else -> {
                    val ext = m.fname.substringAfterLast('.', "").lowercase()
                    val thumb = rememberThumb(m.path, ext)
                    if (thumb != null) {
                        Image(thumb.asImageBitmap(), null, contentScale = ContentScale.Crop,
                            modifier = Modifier.sizeIn(maxWidth = 280.dp, maxHeight = 280.dp).clip(RoundedCornerShape(12.dp)).clickable { m.path?.let { openFile(ctx, it) } })
                        Spacer(Modifier.height(4.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { m.path?.let { openFile(ctx, it) } }) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(if (m.out) Color(0x33FFFFFF) else MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.InsertDriveFile, null, tint = Color.White)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(m.fname, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                            Text(humanSize(m.size), color = sub, fontSize = 12.sp)
                        }
                    }
                    if (progress != null && m.state == MsgState.PENDING) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Color.White, trackColor = Color(0x33FFFFFF))
                    }
                }
            }
            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                Text(timeText(m.ts), color = sub, fontSize = 11.sp)
                if (m.out) {
                    Spacer(Modifier.width(4.dp))
                    when (m.state) {
                        MsgState.PENDING -> Icon(Icons.Filled.Schedule, null, tint = sub, modifier = Modifier.size(14.dp))
                        MsgState.DELIVERED -> Icon(if (isPublic) Icons.Filled.Done else Icons.Filled.DoneAll, null, tint = Color.White, modifier = Modifier.size(15.dp))
                        else -> Icon(Icons.Filled.ErrorOutline, stringResourceSafe(R.string.retry), tint = Color(0xFFFFB4AB), modifier = Modifier.size(16.dp).clickable { onRetry() })
                    }
                }
            }
        }
    }
}

@Composable
private fun stringResourceSafe(id: Int): String = androidx.compose.ui.res.stringResource(id)
