package com.bor_devs.shoplist.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bor_devs.shoplist.data.remote.PbException
import com.bor_devs.shoplist.data.prefs.Settings
import com.bor_devs.shoplist.domain.Activation
import com.bor_devs.shoplist.domain.ListSharing
import com.bor_devs.shoplist.domain.SavedList
import com.bor_devs.shoplist.domain.ShopItem
import com.bor_devs.shoplist.domain.SyncState
import com.bor_devs.shoplist.domain.listSharing
import com.bor_devs.shoplist.domain.Transport
import com.bor_devs.shoplist.ui.MainViewModel
import com.bor_devs.shoplist.ui.i18n.*
import com.bor_devs.shoplist.ui.settings.SharingActions
import com.bor_devs.shoplist.ui.settings.DisconnectButton
import com.bor_devs.shoplist.util.invitationCode
import com.bor_devs.shoplist.util.joinLink
import com.bor_devs.shoplist.util.shareText
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
internal fun compactShoppingControls(): Boolean {
    val screen = LocalConfiguration.current
    return screen.screenWidthDp < 360 || screen.fontScale > 1.15f
}

internal data class SyncDisplay(val label: String, val state: Transport, val pending: Int, val access: ListSharing) {
    val ready get() = access.canManageMembers && state != Transport.ERROR && pending == 0
}

@Composable
internal fun syncDisplay(vm: MainViewModel): SyncDisplay {
    val a = actions(LocalAppLang.current)
    val sync by vm.sync.collectAsState()
    val settings by vm.settings.collectAsState()
    val items by vm.items.collectAsState()
    val deletes by vm.pendingDeletes.collectAsState()
    val catalog by vm.catalogPendingCount.collectAsState()
    val error by vm.catalogSyncError.collectAsState()
    val guest by vm.isGuest.collectAsState()
    return syncDisplay(a, settings.activeList, settings.serverUrl, sync, guest, items, deletes, catalog, error)
}

internal fun syncDisplay(
    a: ActionStrings, list: SavedList?, server: String, sync: SyncState, guest: Boolean,
    items: List<ShopItem>, deletes: Int, catalog: Int, error: String?,
): SyncDisplay {
    val access = listSharing(list, server, sync, guest)
    val pending = if (!access.showPending) 0 else deletes + catalog + items.count { it.dirty || it.isLocal } +
        (if (list?.pendingEmoji == true || list?.pendingName == true) 1 else 0)
    val state = when {
        access.local && sync.activation == Activation.CREATING -> Transport.CONNECTING
        access.local -> Transport.LOCAL
        access.accessDenied -> Transport.ERROR
        sync.transport == Transport.OFFLINE -> Transport.OFFLINE
        access.showPending && error != null -> Transport.ERROR
        else -> sync.transport
    }
    val label = when {
        state == Transport.OFFLINE -> a.offline
        state == Transport.ERROR -> a.syncError
        state == Transport.RETRYING -> a.retrying
        state == Transport.CONNECTING || pending > 0 -> a.connecting
        state == Transport.LIVE -> a.synced
        state == Transport.POLLING -> a.polling
        else -> a.share
    }
    return SyncDisplay(label, state, pending, access)
}

@Composable
fun SyncButton(vm: MainViewModel, compact: Boolean = false) {
    val (label, state, pending) = syncDisplay(vm)
    SyncStatusButton(label, state, pending, compact, vm::showSync)
}

@Composable
internal fun SyncStatusButton(label: String, state: Transport, pending: Int, compact: Boolean = false, onClick: () -> Unit) {
    val a = actions(LocalAppLang.current)
    val icon = when {
        state == Transport.ERROR -> Icons.Default.ErrorOutline
        state == Transport.OFFLINE -> Icons.Default.CloudOff
        state == Transport.RETRYING || state == Transport.CONNECTING || pending > 0 -> Icons.Default.Sync
        state == Transport.LIVE -> Icons.Default.CloudDone
        else -> Icons.Default.Share
    }
    val colors = MaterialTheme.colorScheme
    val description = buildList {
        add(a.syncTitle)
        add(label)
        if (pending > 0) add(a.pending.replace("{n}", pending.toString()))
    }.joinToString(" · ")
    val background = when (state) {
        Transport.ERROR -> colors.errorContainer
        Transport.OFFLINE, Transport.RETRYING, Transport.POLLING -> colors.tertiary.copy(alpha = .20f)
        else -> colors.primary.copy(alpha = .14f)
    }
    Surface(
        onClick = onClick, shape = RoundedCornerShape(14.dp), color = background,
        contentColor = if (state == Transport.ERROR) colors.onErrorContainer else colors.onSurface,
        modifier = Modifier.widthIn(min = 48.dp, max = if (pending > 0) 162.dp else 146.dp).heightIn(min = 48.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                .clearAndSetSemantics { contentDescription = description },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        ) {
            Icon(icon, null, Modifier.size(18.dp))
            if (!compact) Text(label, Modifier.weight(1f, fill = false), maxLines = 2,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
            if (pending > 0) Surface(shape = RoundedCornerShape(8.dp), color = colors.surface) {
                Text(pending.toString(), Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    maxLines = 1, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncSheet(vm: MainViewModel, initial: String?, onSettings: () -> Unit, onDismiss: () -> Unit) {
    val t = LocalStrings.current
    val p = productStrings()
    val a = actions(LocalAppLang.current)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val settings by vm.settings.collectAsState()
    val guest by vm.isGuest.collectAsState()
    val sync by vm.sync.collectAsState()
    val issue by vm.catalogSyncError.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val others by vm.activeUsers.collectAsState()
    val expired by vm.sessionExpired.collectAsState()
    val display = syncDisplay(vm)
    val (label, state, pending, access) = display
    val sharing = sharingStrings()
    val code = sync.code?.takeIf { display.ready && access.canManageLink && it.isNotBlank() }
    val server = settings.serverUrl
    var joining by rememberSaveable(initial) { mutableStateOf(initial != null) }
    var input by rememberSaveable(initial) { mutableStateOf(initial.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember(initial, server) { mutableStateOf<String?>(null) }
    var copied by remember(code) { mutableStateOf("") }
    var manual by remember(code) { mutableStateOf("") }
    var qr by remember(code) { mutableStateOf(false) }
    fun copy(value: String) {
        val success = runCatching { clipboard.setText(AnnotatedString(value)) }.isSuccess
        copied = if (success) value else ""
        manual = if (success) "" else value
    }
    fun join() {
        val normalized = invitationCode(input, server)
        if (normalized == null) { error = a.invalidCode; return }
        busy = true
        error = null
        scope.launch {
            try {
                if (vm.joinByCode(normalized)) onDismiss() else error = t.connectionFail
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = if ((e as? PbException)?.status in listOf(400, 404)) a.codeNotFound else t.connectionFail
            } finally { busy = false }
        }
    }

    val joinSection: @Composable () -> Unit = {
        OutlinedTextField(input, { input = it; error = null }, enabled = !busy, singleLine = true,
            modifier = Modifier.fillMaxWidth(), label = { Text(a.codeHint) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            isError = error != null)
        Text(a.joinHelp, style = MaterialTheme.typography.bodySmall)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = ::join, enabled = !busy && input.isNotBlank() && state != Transport.OFFLINE,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (busy) a.connecting else t.join)
        }
    }

    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (joining) a.joinList else a.syncTitle, Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                IconButton(onClick = onDismiss, enabled = !busy) { Icon(Icons.Default.Close, t.cancel) }
            }
            if (expired && !access.guest) {
                if (!joining && access.local) {
                    Text("${settings.listName ?: t.myList} · ${sharing.local}", fontWeight = FontWeight.Bold)
                    Text(sharing.localHint, style = MaterialTheme.typography.bodySmall)
                }
                Text(sharing.expired, color = MaterialTheme.colorScheme.error)
                Button(onClick = { onDismiss(); onSettings() }, modifier = Modifier.fillMaxWidth()) { Text(t.login) }
                return@Column
            }
            if (joining && server.isNotBlank()) {
                joinSection()
                return@Column
            }
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("${settings.activeList?.emoji ?: "🛒"} ${settings.listName ?: t.myList}", fontWeight = FontWeight.Bold)
                    Text(when {
                        guest -> t.guestBanner
                        access.local -> sharing.local
                        access.accessDenied -> sharing.accessLost
                        else -> label
                    }, style = MaterialTheme.typography.bodyMedium)
                    if (access.local) Text(sharing.localHint, style = MaterialTheme.typography.bodySmall)
                    if (access.linked && !access.accessDenied && sync.lastSync > 0) Text(a.lastSync + " · " + DateFormat.getTimeInstance().format(Date(sync.lastSync)), style = MaterialTheme.typography.bodySmall)
                    if (pending > 0) Text(a.pending.replace("{n}", pending.toString()) + " · " + a.savedHere, style = MaterialTheme.typography.bodySmall)
                    if (issue != null && access.showPending) Text(p.commandError(issue), color = MaterialTheme.colorScheme.error)
                    if (others.isNotEmpty() && state == Transport.LIVE) Text(a.present + " · " + others.joinToString { it.username }, style = MaterialTheme.typography.bodySmall)
                    if (!access.local) OutlinedButton(onClick = { vm.refresh() }, enabled = !refreshing && state != Transport.OFFLINE) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (refreshing) a.connecting else a.syncNow)
                    }
                }
            }
            if (server.isBlank()) {
                Text(a.serverNeeded)
                Button(onClick = { onDismiss(); onSettings() }, modifier = Modifier.fillMaxWidth()) { Text(t.settings) }
                return@Column
            }
            if (access.local) {
                ActivateSync(settings, sync.activation, busy, onActivate = { vm.activateSync(settings.listScope) },
                    onSettings = { onDismiss(); onSettings() })
            } else if (access.accessDenied) {
                Button(onClick = { onDismiss(); onSettings() }, modifier = Modifier.fillMaxWidth()) { Text(t.tabAccount) }
                DisconnectButton(vm, settings, keepCopy = true)
            }
            if (code != null) {
                val link = joinLink(server, code)
                Text(a.pair, fontWeight = FontWeight.Bold)
                Surface(onClick = { copy(code) }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = .15f)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(code.chunked(5).joinToString(" "), Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontSize = 21.sp, letterSpacing = 1.sp)
                        Icon(if (copied == code) Icons.Default.Check else Icons.Default.ContentCopy, a.copyCode)
                    }
                }
                Text(a.shareHelp, style = MaterialTheme.typography.bodySmall)
                val compact = compactShoppingControls()
                val copyLink: @Composable (Modifier) -> Unit = { modifier ->
                    OutlinedButton(onClick = { copy(link) }, modifier = modifier, contentPadding = PaddingValues(8.dp)) {
                        Text(if (copied == link) a.copied else t.copyLink)
                    }
                }
                if (compact) copyLink(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!compact) copyLink(Modifier.weight(1f))
                    FilledTonalButton(onClick = { shareText(context, settings.listName ?: t.myList, link) },
                        modifier = Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) { Text(a.share) }
                    IconButton(onClick = { qr = !qr }) { Icon(Icons.Default.QrCode, a.scan) }
                }
                if (manual.isNotEmpty()) {
                    Text(a.manualCopy, style = MaterialTheme.typography.bodySmall)
                    SelectionContainer { Text(manual) }
                }
                if (qr) InviteQr(link, a.scan, Modifier.align(Alignment.CenterHorizontally))
            }
            if (!access.local && !access.guest && !access.accessDenied) {
                SharingActions(vm, settings, display)
            }
            if (sync.activation != Activation.CREATING) {
                HorizontalDivider()
                TextButton(onClick = { joining = true }, modifier = Modifier.fillMaxWidth()) { Text(a.joinList) }
            }
        }
    }
}

@Composable
internal fun ActivateSync(
    settings: Settings,
    activation: Activation,
    busy: Boolean,
    onActivate: () -> Unit,
    onSettings: () -> Unit,
) {
    val t = LocalStrings.current
    val texts = sharingStrings()
    var confirm by remember(settings.listScope) { mutableStateOf(false) }
    if (activation == Activation.CREATING) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(texts.creating, style = MaterialTheme.typography.bodyMedium)
        return
    }
    val message = when (activation) {
        Activation.OFFLINE -> texts.offline
        Activation.FAILED -> texts.failed
        Activation.SIGN_IN -> texts.signIn
        else -> null
    }
    if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
    Button(onClick = { confirm = true }, enabled = !busy && settings.activeList != null,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Icon(Icons.Default.CloudUpload, null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(texts.activate)
    }
    if (message != null || !settings.auth.isLoggedIn) TextButton(onClick = onSettings, enabled = !busy) {
        Text(if (settings.auth.isLoggedIn) t.settings else t.login)
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(texts.confirm.replace("{name}", settings.listName ?: t.myList)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(texts.upload)
                Text(settings.serverUrl, fontWeight = FontWeight.Bold)
                Text(if (settings.auth.isLoggedIn) settings.auth.email.orEmpty() else texts.deviceSession)
                Text(texts.privateList)
            }
        },
        confirmButton = { Button(onClick = { confirm = false; onActivate() }) { Text(texts.activate) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(t.cancel) } },
    )
}

@Composable
private fun InviteQr(link: String, hint: String, modifier: Modifier) {
    var bitmap by remember(link) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(link) {
        bitmap = withContext(Dispatchers.Default) {
            runCatching {
                val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 600, 600)
                val pixels = IntArray(matrix.width * matrix.height) {
                    if (matrix[it % matrix.width, it / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                }
                Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.RGB_565)
            }.getOrNull()
        }
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        bitmap?.let { Image(it.asImageBitmap(), hint, Modifier.size(202.dp)) }
        Text(hint, style = MaterialTheme.typography.bodySmall)
    }
}
