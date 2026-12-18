@file:OptIn(ExperimentalMaterial3Api::class)

package org.i2pchat.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.core.content.getSystemService
import org.i2pchat.ChatService
import org.i2pchat.R

@Composable
fun OnboardingScreen(vm: MainVM) {
    var name by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Avatar("", 96, true)
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.welcome_title), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.welcome_text), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(name, { name = it.take(32) }, label = { Text(stringResource(R.string.nickname)) }, singleLine = true, modifier = Modifier.fillMaxWidth(), isError = err != null, supportingText = { err?.let { Text(it) } })
        Spacer(Modifier.height(16.dp))
        Button({
            val c = vm.e.cfg().copy(nick = name.trim())
            err = vm.e.saveCfg(c)
            if (err == null) vm.back()
        }, Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.start)) }
    }
}

@Composable
private fun FormScaffold(title: String, vm: MainVM, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(title, fontWeight = FontWeight.SemiBold) },
            navigationIcon = { IconButton({ vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
fun AddContactScreen(vm: MainVM, prefill: String) {
    val ctx = LocalContext.current
    var invite by remember { mutableStateOf(prefill) }
    var name by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<Int?>(null) }
    val addr by vm.e.myAddr.collectAsState()
    val mine = remember(addr) { vm.e.invite() }

    FormScaffold(stringResource(R.string.add_contact), vm) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.my_invite), fontWeight = FontWeight.SemiBold)
                if (mine == null) Text(stringResource(R.string.connect_first), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    SelectionContainer { Text(mine, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                    Text(stringResource(R.string.invite_hint), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({
                            ctx.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("invite", mine))
                            Toast.makeText(ctx, android.R.string.copy, Toast.LENGTH_SHORT).show()
                        }) { Icon(Icons.Filled.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.copy)) }
                        OutlinedButton({
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, mine), null))
                        }) { Icon(Icons.Filled.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.share)) }
                    }
                    Text(stringResource(R.string.fingerprint) + ": " + vm.e.fingerprint, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
            }
        }
        OutlinedTextField(invite, { invite = it; err = null }, label = { Text(stringResource(R.string.paste_invite)) }, modifier = Modifier.fillMaxWidth(), minLines = 3, isError = err != null)
        OutlinedTextField(name, { name = it.take(32) }, label = { Text(stringResource(R.string.contact_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        err?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        Button({
            val e = vm.e.addContactFromInvite(invite, name)
            if (e == null) vm.back() else err = e
        }, Modifier.fillMaxWidth().height(52.dp), enabled = invite.isNotBlank()) { Text(stringResource(R.string.add)) }
    }
}

@Composable
fun SettingsScreen(vm: MainVM) {
    val ctx = LocalContext.current
    val c0 = remember { vm.e.cfg() }
    val p0 = remember { vm.e.uiPreferences() }
    var nick by remember { mutableStateOf(c0.nick) }
    var brand by remember { mutableStateOf(p0.brandName) }
    var theme by remember { mutableStateOf(p0.theme) }
    var accent by remember { mutableStateOf(p0.accent) }
    var proxyPort by remember { mutableStateOf(p0.proxyPort.toString()) }
    var host by remember { mutableStateOf(c0.samHost) }
    var port by remember { mutableStateOf(c0.samPort.toString()) }
    var irc by remember { mutableStateOf(c0.ircServer) }
    var chan by remember { mutableStateOf(c0.ircChannel) }
    var ret by remember { mutableStateOf(c0.retentionH.toString()) }
    var maxMb by remember { mutableStateOf(c0.maxFileMb.toString()) }
    var err by remember { mutableStateOf<String?>(null) }
    val num = KeyboardOptions(keyboardType = KeyboardType.Number)

    FormScaffold(stringResource(R.string.settings), vm) {
        @Composable fun field(v: String, label: Int, kb: KeyboardOptions = KeyboardOptions.Default, onChange: (String) -> Unit) =
            OutlinedTextField(v, onChange, label = { Text(stringResource(label)) }, singleLine = true, keyboardOptions = kb, modifier = Modifier.fillMaxWidth())
        field(nick, R.string.nickname) { nick = it }
        field(brand, R.string.brand_name) { brand = it.take(32) }
        Text(stringResource(R.string.theme), fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system", "dark", "light").forEach { option ->
                FilterChip(
                    selected = theme == option,
                    onClick = { theme = option },
                    label = { Text(stringResource(when (option) {
                        "dark" -> R.string.theme_dark
                        "light" -> R.string.theme_light
                        else -> R.string.theme_system
                    })) },
                )
            }
        }
        Text(stringResource(R.string.accent), fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("violet", "blue", "teal", "amber", "rose").forEach { option ->
                FilterChip(
                    selected = accent == option,
                    onClick = { accent = option },
                    label = { Text(stringResource(when (option) {
                        "blue" -> R.string.accent_blue
                        "teal" -> R.string.accent_teal
                        "amber" -> R.string.accent_amber
                        "rose" -> R.string.accent_rose
                        else -> R.string.accent_violet
                    })) },
                )
            }
        }
        field(host, R.string.sam_host) { host = it }
        field(port, R.string.sam_port, num) { port = it.filter(Char::isDigit) }
        field(irc, R.string.irc_server) { irc = it }
        field(chan, R.string.irc_channel) { chan = it }
        field(proxyPort, R.string.http_proxy_port, num) { proxyPort = it.filter(Char::isDigit) }
        Text(stringResource(R.string.http_proxy_local_only), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        field(ret, R.string.retention, num) { ret = it.filter(Char::isDigit) }
        field(maxMb, R.string.max_file, num) { maxMb = it.filter(Char::isDigit) }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button({
            val preferenceError = if (brand.isBlank()) "Brand name: 1-32 characters" else null
            err = preferenceError ?: vm.e.saveCfg(c0.copy(nick = nick, samHost = host, samPort = port.toIntOrNull() ?: 0, ircServer = irc, ircChannel = chan, retentionH = ret.toIntOrNull() ?: 24, maxFileMb = maxMb.toIntOrNull() ?: 15))
            if (err == null) {
                err = vm.saveUiPreferences(p0.copy(brandName = brand, theme = theme, accent = accent, proxyPort = proxyPort.toIntOrNull() ?: 0))
            }
            if (err == null) vm.back()
        }, Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.save)) }

        HorizontalDivider()
        OutlinedButton({
            val pm = ctx.getSystemService<PowerManager>()
            if (pm?.isIgnoringBatteryOptimizations(ctx.packageName) != true)
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
        }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.battery)) }
        OutlinedButton({
            ctx.startService(Intent(ctx, ChatService::class.java).setAction(ChatService.ACTION_STOP))
        }, Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.stop_service)) }
        Text(stringResource(R.string.fingerprint) + ": " + vm.e.fingerprint, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
