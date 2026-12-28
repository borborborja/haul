package com.bor_devs.shoplist.ui.settings

import android.util.Patterns
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.bor_devs.shoplist.data.prefs.ListScope
import com.bor_devs.shoplist.data.prefs.Settings
import com.bor_devs.shoplist.data.remote.AdminResult
import com.bor_devs.shoplist.data.remote.MemberDto
import com.bor_devs.shoplist.data.remote.PbException
import com.bor_devs.shoplist.data.remote.ShareResponse
import com.bor_devs.shoplist.ui.MainViewModel
import com.bor_devs.shoplist.ui.components.SyncDisplay
import com.bor_devs.shoplist.ui.i18n.*
import com.bor_devs.shoplist.util.shareText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SharingActions(vm: MainViewModel, settings: Settings, display: SyncDisplay) {
    val target = settings.listScope
    var share by remember(target, display.access.canManageLink) { mutableStateOf(false) }
    var members by remember(target, display.access.canManageMembers) { mutableStateOf(false) }
    SharingButtons(display, onLink = { share = true }, onMembers = { members = true })
    key(target) {
        if (share && display.access.canManageLink) ShareLinkDialog(vm, target) { share = false }
        if (members && display.access.canManageMembers) {
            MembersDialog(vm, target, settings.auth.email?.takeIf { settings.auth.isLoggedIn }) { members = false }
        }
    }
}

@Composable
internal fun SharingButtons(display: SyncDisplay, onLink: () -> Unit, onMembers: () -> Unit) {
    val t = LocalStrings.current
    val hint = sharingStrings()
    if (display.access.guest) return
    if (!display.access.local && !display.access.accessDenied) {
        if (!display.ready) Text(hint.waitForSync, style = MaterialTheme.typography.bodySmall)
        else if (!display.access.canManageLink) Text(hint.ownerOnly, style = MaterialTheme.typography.bodySmall)
    }
    OutlinedButton(onClick = onLink, modifier = Modifier.fillMaxWidth(),
        enabled = display.ready && display.access.canManageLink) {
        Icon(Icons.Filled.Link, null, Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(t.publicLink)
    }
    OutlinedButton(onClick = onMembers, modifier = Modifier.fillMaxWidth(), enabled = display.ready) {
        Icon(Icons.Filled.People, null, Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(t.members)
    }
}

@Composable
internal fun DisconnectButton(vm: MainViewModel, settings: Settings, keepCopy: Boolean) {
    val t = LocalStrings.current
    val text = sharingStrings()
    val label = if (keepCopy) text.keepCopy else t.disconnect
    var confirming by remember(settings.listScope) { mutableStateOf(false) }
    OutlinedButton(onClick = { confirming = true }, modifier = Modifier.fillMaxWidth()) { Text(label) }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(text.disconnectTitle.replace("{name}", settings.listName ?: t.myList)) },
        text = { Text(text.disconnectHint) },
        confirmButton = { Button(onClick = { confirming = false; vm.disconnect(settings.listScope) }) { Text(label) } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text(t.cancel) } },
    )
}

private class SharingRequest(private val text: SharingStrings) {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)

    fun clear() { error = null; message = null }

    fun copy(copied: String, write: () -> Unit) {
        message = if (runCatching(write).isSuccess) copied else text.manualCopy
    }

    suspend fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        clear()
        try {
            block()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = if ((e as? PbException)?.status in listOf(401, 403, 404)) text.noPermission else text.actionFailed
        } finally {
            busy = false
        }
    }
}

@Composable
private fun Feedback(request: SharingRequest) {
    if (request.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    val content = request.error ?: request.message ?: return
    Text(content, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (request.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
}

@Composable
private fun MembersDialog(vm: MainViewModel, target: ListScope, accountEmail: String?, onDismiss: () -> Unit) {
    val t = LocalStrings.current
    val text = sharingStrings()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val request = remember(text) { SharingRequest(text) }
    var members by remember { mutableStateOf<List<MemberDto>?>(null) }
    var email by remember { mutableStateOf("") }
    var adminUrl by remember { mutableStateOf("") }

    suspend fun load() { request.run { members = vm.listMembers(target) } }
    LaunchedEffect(target) { load() }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(productStrings().done) } },
        title = { Text(t.members) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (members == null && !request.busy) {
                    OutlinedButton(onClick = { scope.launch { load() } }) { Text(productStrings().retry) }
                }
                members.orEmpty().forEach { m ->
                    val name = when {
                        m.name.isNotBlank() && !m.name.equals("Guest", ignoreCase = true) -> m.name
                        m.userId == target.userId -> accountEmail?.takeIf { it.isNotBlank() } ?: text.you
                        else -> t.roleGuest
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AvatarCircle(m.avatarUrl, m.color, name.firstOrNull()?.uppercase() ?: "?", 36.dp)
                        Column(Modifier.weight(1f)) {
                            Text(name, fontWeight = FontWeight.Bold)
                            Text("${roleLabel(t, m.role)} · ${relTime(m.lastActiveAt, t.neverActive, t.activeNow)}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (m.role != "owner" && m.userId != target.userId) TextButton(
                            enabled = !request.busy,
                            onClick = {
                                scope.launch {
                                    request.run {
                                        vm.removeMember(target, m.userId)
                                        members = members?.filterNot { it.userId == m.userId }
                                    }
                                }
                            },
                        ) { Text(t.remove) }
                    }
                }
                HorizontalDivider()
                Text(t.addAdmin, style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = email, onValueChange = { email = it; request.clear() },
                    label = { Text(t.email) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    enabled = !request.busy && members != null,
                )
                Button(enabled = !request.busy && members != null && email.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val address = email.trim()
                        if (!Patterns.EMAIL_ADDRESS.matcher(address).matches()) request.error = text.invalidEmail
                        else scope.launch {
                            request.run {
                                val result = vm.addAdmin(target, address)
                                request.message = when (result) {
                                    AdminResult.INVITED -> text.invited
                                    AdminResult.ALREADY_MEMBER -> text.alreadyMember
                                    AdminResult.NO_ACCOUNT -> t.emailNoAccount
                                    AdminResult.ADDED -> t.adminAdded
                                }
                                if (result != AdminResult.NO_ACCOUNT) email = ""
                                if (result == AdminResult.ADDED) members = vm.listMembers(target)
                            }
                        }
                    }) { Text(t.adminByEmail) }
                Feedback(request)
                Text(text.adminHint, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled = !request.busy && members != null, modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            request.run {
                                adminUrl = vm.adminLink(target)
                                request.copy(t.linkCopied) { clipboard.setText(AnnotatedString(adminUrl)) }
                            }
                        }
                    }) {
                    Icon(Icons.Default.ContentCopy, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(t.copyAdminLink)
                }
                if (adminUrl.isNotBlank()) SelectionContainer { Text(adminUrl, style = MaterialTheme.typography.bodySmall) }
            }
        },
    )
}

@Composable
private fun ShareLinkDialog(vm: MainViewModel, target: ListScope, onDismiss: () -> Unit) {
    val t = LocalStrings.current
    val text = sharingStrings()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val request = remember(text) { SharingRequest(text) }
    var share by remember { mutableStateOf<ShareResponse?>(null) }

    suspend fun load() { request.run { share = vm.getShare(target) } }
    LaunchedEffect(target) { load() }

    val link = share?.token?.takeIf { it.isNotBlank() }?.let { "${target.server}/s/$it" }
    val mode = share?.mode.orEmpty()
    val enabled = !request.busy && share != null
    fun choose(m: String, rotate: Boolean = false) {
        scope.launch { request.run { share = vm.setShare(target, m, rotate) } }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(productStrings().done) } },
        title = { Text(t.publicLink) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t.publicLinkSub, style = MaterialTheme.typography.bodySmall)
                if (request.message != t.linkCopied) Feedback(request)
                if (share == null && !request.busy) {
                    OutlinedButton(onClick = { scope.launch { load() } }) { Text(productStrings().retry) }
                }
                Text(t.chooseAccess, style = MaterialTheme.typography.labelMedium)
                ShareModeRow(t.shareModeReadL, t.shareModeReadSub, mode == "read", enabled) { choose("read") }
                ShareModeRow(t.shareModeShopL, t.shareModeShopSub, mode == "shop", enabled) { choose("shop") }
                ShareModeRow(t.shareModePlanL, t.shareModePlanSub, mode == "plan", enabled) { choose("plan") }

                if (link != null && mode.isNotBlank()) {
                    HorizontalDivider()
                    SelectionContainer { Text(link, style = MaterialTheme.typography.bodySmall) }
                    Button(enabled = enabled, modifier = Modifier.fillMaxWidth(), onClick = {
                        scope.launch {
                            request.run {
                                request.copy(t.linkCopied) { clipboard.setText(AnnotatedString(link)) }
                            }
                        }
                    }) {
                        Text(if (request.message == t.linkCopied) t.linkCopied else t.copyLink,
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    OutlinedButton(enabled = enabled, modifier = Modifier.fillMaxWidth(),
                        onClick = { shareText(context, t.publicLink, link) }) { Text(actions(LocalAppLang.current).share) }
                    OutlinedButton(enabled = enabled, modifier = Modifier.fillMaxWidth(),
                        onClick = { choose(mode, rotate = true) }) { Text(t.regenerateLink) }
                    TextButton(enabled = enabled, modifier = Modifier.fillMaxWidth(), onClick = {
                        scope.launch { request.run { vm.revokeShare(target); share = ShareResponse() } }
                    }) { Text(t.stopSharing) }
                }
            }
        },
    )
}

@Composable
private fun ShareModeRow(label: String, sub: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().semantics { this.selected = selected },
        colors = if (selected) ButtonDefaults.buttonColors() else ButtonDefaults.outlinedButtonColors(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(label + if (selected) "  ✓" else "", fontWeight = FontWeight.Bold)
            Text(sub, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun roleLabel(t: Strings, role: String): String = when (role) {
    "owner" -> t.roleOwner
    "admin" -> t.roleAdmin
    else -> t.roleGuest
}

private fun relTime(iso: String, never: String, activeNow: String): String {
    if (iso.isBlank()) return never
    val norm = iso.trim().replace(" ", "T").let { if (it.endsWith("Z")) it else "${it}Z" }
    val inst = runCatching { java.time.Instant.parse(norm) }.getOrNull() ?: return never
    val secs = System.currentTimeMillis() / 1000 - inst.epochSecond
    return when {
        secs < 90 -> activeNow
        secs < 3600 -> "${secs / 60}m"
        secs < 86400 -> "${secs / 3600}h"
        else -> "${secs / 86400}d"
    }
}
