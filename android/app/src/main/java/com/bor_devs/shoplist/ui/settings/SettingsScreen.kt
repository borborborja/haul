package com.bor_devs.shoplist.ui.settings

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.bor_devs.shoplist.BuildConfig
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import com.bor_devs.shoplist.domain.ThemeMode
import com.bor_devs.shoplist.ui.MainViewModel
import com.bor_devs.shoplist.util.AppUpdater
import com.bor_devs.shoplist.util.isValidServerUrl
import com.bor_devs.shoplist.util.ReleaseInfo
import com.bor_devs.shoplist.ui.components.ProductActions
import com.bor_devs.shoplist.ui.components.SyncStatusButton
import com.bor_devs.shoplist.ui.components.syncDisplay
import com.bor_devs.shoplist.ui.i18n.sharingStrings
import com.bor_devs.shoplist.ui.i18n.LocalAppLang
import com.bor_devs.shoplist.ui.i18n.actions
import com.bor_devs.shoplist.ui.components.isProductHidden
import com.bor_devs.shoplist.ui.i18n.categoryName
import com.bor_devs.shoplist.ui.i18n.productStrings
import com.bor_devs.shoplist.ui.i18n.commandError
import androidx.compose.runtime.saveable.rememberSaveable
import com.bor_devs.shoplist.ui.components.AddCategoryDialog
import com.bor_devs.shoplist.ui.components.canonKey
import com.bor_devs.shoplist.ui.i18n.LocalStrings
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextDecoration
import com.bor_devs.shoplist.util.shareText
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    vm: MainViewModel, actions: ProductActions, openAccount: Boolean, onAccountShown: () -> Unit, onBack: () -> Unit,
) {
    val t = LocalStrings.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf(t.tabAccount, t.tabCatalog, t.tabOther, t.tabAbout)
    if (openAccount) LaunchedEffect(Unit) { tab = 0 }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t.settings) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                tabs.forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title, maxLines = 1) })
                }
            }
            val scroll = androidx.compose.runtime.key(tab) { rememberScrollState() }
            if (openAccount && tab == 0) LaunchedEffect(Unit) {
                scroll.scrollTo(if (vm.settings.value.serverUrl.isBlank()) 0 else scroll.maxValue)
                onAccountShown()
            }
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp)) {
                when (tab) {
                    0 -> AccountTab(vm)
                    1 -> CatalogTab(vm, actions)
                    2 -> OtherTab(vm)
                    else -> AboutTab(vm)
                }
            }
        }
    }
}

@Composable
private fun AccountTab(vm: MainViewModel) {
    val t = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val display = syncDisplay(vm)
    val sharing = sharingStrings()
    val settings by vm.settings.collectAsState()
    val enableUsernames by vm.enableUsernames.collectAsState()
    val isGuest by vm.isGuest.collectAsState()
    val listName by vm.listName.collectAsState()
    val registrationOpen by vm.registrationOpen.collectAsState()
    val expired by vm.sessionExpired.collectAsState()
    val hasServer = settings.serverUrl.isNotBlank()

    ServerSection(vm, settings.serverUrl)

    Section(t.sync) {
        Text(listName ?: t.myList, fontWeight = FontWeight.Bold)
        if (isGuest) {
            Text(t.guestBanner, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            if (display.access.local) {
                Text(sharing.local, color = MaterialTheme.colorScheme.primary)
                Text(if (hasServer) sharing.localHint else actions(LocalAppLang.current).serverNeeded,
                    style = MaterialTheme.typography.bodySmall)
                if (hasServer) Button(onClick = vm::showSync, modifier = Modifier.fillMaxWidth()) {
                    Text(actions(LocalAppLang.current).syncTitle)
                }
            } else {
                if (display.access.accessDenied) Text(sharing.accessLost, style = MaterialTheme.typography.bodySmall)
                SyncStatusButton(display.label, display.state, display.pending, onClick = vm::showSync)
            }
            SharingActions(vm, settings, display)
            if (!display.access.local) DisconnectButton(vm, settings, display.access.accessDenied)
        }
    }

    if (hasServer) Section(t.tabAccount) {
        if (!expired) AvatarRow(vm)
        if (settings.auth.isLoggedIn && !expired) {
            Text("${t.loggedAs} · ${settings.auth.email.orEmpty()}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { val n = vm.recoverLists(); toast(context, "$n") } }) { Text(t.recoverLists) }
                OutlinedButton(onClick = { vm.logout(true) }) { Text(t.logout) }
            }
        } else {
            if (expired) Text(sharing.expired, color = MaterialTheme.colorScheme.error)
            AuthForm(vm, registrationOpen && !expired, if (expired) settings.auth.email.orEmpty() else "")
        }
        if (enableUsernames && !expired) {
            var name by remember { mutableStateOf(settings.auth.username ?: "") }
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(t.username) }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { vm.setUsername(name.trim()) }) { Text(t.save) }
        }
    }

}

@Composable
private fun AvatarRow(vm: MainViewModel) {
    val t = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val avatarUrl by vm.avatarUrl.collectAsState()
    val avatarColor by vm.avatarColor.collectAsState()
    val settings by vm.settings.collectAsState()
    val initial = (settings.auth.username ?: settings.auth.email ?: "H").firstOrNull()?.uppercase() ?: "H"

    // Camera + gallery + circular 1:1 crop in one flow (vanniktech image cropper).
    val cropper = rememberLauncherForActivityResult(com.canhub.cropper.CropImageContract()) { result ->
        val uri = if (result.isSuccessful) result.uriContent else null
        if (uri != null) scope.launch {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@launch
            vm.uploadAvatar(bytes, "avatar.jpg", "image/jpeg")
        }
    }
    fun pickAvatar() = cropper.launch(
        com.canhub.cropper.CropImageContractOptions(
            uri = null,
            cropImageOptions = com.canhub.cropper.CropImageOptions(
                imageSourceIncludeCamera = true,
                imageSourceIncludeGallery = true,
                cropShape = com.canhub.cropper.CropImageView.CropShape.OVAL,
                aspectRatioX = 1,
                aspectRatioY = 1,
                fixAspectRatio = true,
                outputCompressFormat = android.graphics.Bitmap.CompressFormat.JPEG,
                outputCompressQuality = 85,
            ),
        ),
    )

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        AvatarCircle(avatarUrl, avatarColor, initial, 56.dp)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pickAvatar() }) { Text(t.choosePhoto) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AVATAR_COLORS.forEach { c ->
                    Box(
                        Modifier.size(24.dp).clip(CircleShape)
                            .background(Color(android.graphics.Color.parseColor(c)))
                            .clickable { scope.launch { vm.setAvatarColor(c) } },
                    )
                }
            }
        }
    }
}

@Composable
internal fun AvatarCircle(url: String?, color: String?, initial: String, size: androidx.compose.ui.unit.Dp) {
    if (!url.isNullOrBlank()) {
        coil.compose.AsyncImage(
            model = url, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape),
        )
    } else {
        val bg = parseColorOr(color, MaterialTheme.colorScheme.primary)
        Box(Modifier.size(size).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            Text(initial, color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
}

private val AVATAR_COLORS = listOf("#10B981", "#0EA5E9", "#6366F1", "#EC4899", "#F59E0B", "#EF4444", "#14B8A6", "#8B5CF6")

internal fun parseColorOr(hex: String?, fallback: Color): Color =
    if (hex.isNullOrBlank()) fallback else runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

@Composable
private fun ServerSection(vm: MainViewModel, server: String) {
    val t = LocalStrings.current
    val sharing = sharingStrings()
    val scope = rememberCoroutineScope()
    var input by rememberSaveable(server) { mutableStateOf(server) }
    var checking by remember { mutableStateOf(false) }
    var tested by remember(input) { mutableStateOf<Boolean?>(null) }
    var confirm by remember(server) { mutableStateOf(false) }
    val url = input.trim().trimEnd('/')
    val valid = isValidServerUrl(url)
    Section(t.server) {
        OutlinedTextField(
            value = input, onValueChange = { input = it }, label = { Text(t.serverUrl) },
            placeholder = { Text(t.serverUrlHint) }, singleLine = true, enabled = !checking,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            isError = input.isNotBlank() && !valid, modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !checking && valid, onClick = {
                checking = true
                scope.launch {
                    try { tested = vm.testServer(url) } finally { checking = false }
                }
            }) { Text(t.testConnection) }
            Button(enabled = !checking && (valid || input.isBlank()) && server != url, onClick = {
                if (server.isNotBlank()) confirm = true else vm.applyServer(url)
            }) { Text(t.save) }
        }
        if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (tested != null) Text(if (tested == true) t.connectionOk else t.connectionFail,
            color = if (tested == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        if (server.isBlank() || server != url) {
            Text(server.ifBlank { t.localMode }, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(t.server) },
        text = { Text(sharing.serverChange + "\n\n" + url.ifBlank { t.localMode }) },
        confirmButton = { Button(onClick = { confirm = false; vm.applyServer(url) }) { Text(t.save) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(t.cancel) } },
    )
}

@Composable
private fun AuthForm(vm: MainViewModel, registrationOpen: Boolean, initialEmail: String) {
    val t = LocalStrings.current
    val sharing = sharingStrings()
    val scope = rememberCoroutineScope()
    var email by remember(initialEmail) { mutableStateOf(initialEmail) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember(email, password) { mutableStateOf<String?>(null) }
    val ready = !busy && email.isNotBlank() && password.isNotBlank()
    fun submit(register: Boolean) {
        busy = true
        scope.launch {
            try {
                val ok = if (register) vm.claimAccount(email.trim(), password) else vm.login(email.trim(), password)
                if (!ok) error = if (register) sharing.accountFailed else sharing.signInFailed
            } finally { busy = false }
        }
    }
    OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text(t.email) },
        singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text(t.password) },
        singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(onClick = { submit(false) }, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text(t.login) }
    if (registrationOpen) OutlinedButton(onClick = { submit(true) }, enabled = ready, modifier = Modifier.fillMaxWidth()) {
        Text(t.claimAccount)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogTab(vm: MainViewModel, actions: ProductActions) {
    val t = LocalStrings.current
    val p = productStrings()
    val lang = com.bor_devs.shoplist.ui.i18n.LocalAppLang.current
    val categories by vm.categories.collectAsState()
    val disabled by vm.disabledProducts.collectAsState()
    val disabledCats by vm.disabledCategories.collectAsState()
    val lists by vm.lists.collectAsState()
    val activeListId by vm.activeListId.collectAsState()
    val guest by vm.isGuest.collectAsState()
    val canManage = !guest
    val scope = rememberCoroutineScope()
    var retrying by remember { mutableStateOf(false) }
    var retryMessage by remember { mutableStateOf<String?>(null) }

    Section(t.manageList) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            lists.forEach { l ->
                FilterChip(selected = l.id == activeListId, onClick = { if (l.id != activeListId) vm.switchList(l.id) },
                    label = { Text("${l.emoji} ${l.name ?: t.myList}", style = MaterialTheme.typography.labelMedium) })
            }
        }
    }
    if (!canManage) {
        Text(t.guestBanner, style = MaterialTheme.typography.bodyMedium)
        return
    }
    Section(t.manageCatalog) {
        Button(onClick = actions.createCategory) { Text(t.newCategory) }
        if (lists.firstOrNull { it.id == activeListId }?.deviceOnly == false) TextButton(onClick = {
            retrying = true
            scope.launch {
                try {
                    val result = vm.retryPendingCatalog()
                    retryMessage = when (result.status) {
                        com.bor_devs.shoplist.domain.CommandStatus.PENDING_SYNC -> p.pending
                        com.bor_devs.shoplist.domain.CommandStatus.SAVED_LOCAL -> p.savedLocal
                        com.bor_devs.shoplist.domain.CommandStatus.SYNCED -> p.synced
                        else -> p.commandError(result.error)
                    }
                } finally { retrying = false }
            }
        }, enabled = !retrying) { Text(p.syncChanges) }
        retryMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    categories.values.forEach { cat ->
        val catOff = cat.key in disabledCats
        Section("${cat.icon} ${t.categoryName(cat)}") {
            TextButton(onClick = { if (catOff) vm.reactivateCategory(cat.key) else vm.deactivateCategory(cat.key) }) {
                Text(if (catOff) t.reactivate else t.deactivate)
            }
            cat.items.forEach { product ->
                val off = isProductHidden(product, disabled)
                Row(Modifier.fillMaxWidth().alpha(if (off || catOff) 0.55f else 1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(product.forLang(lang), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        textDecoration = if (off) TextDecoration.LineThrough else null)
                    TextButton(onClick = { actions.hideProduct(product, !off) }) { Text(if (off) t.reactivate else p.hide) }
                }
            }
            AssistChip(onClick = { actions.createProduct(cat.key, "", false) }, label = { Text(p.newProduct) },
                leadingIcon = { Icon(Icons.Filled.Add, null, modifier = Modifier.size(16.dp)) })
        }
    }
}

@Composable
private fun OtherTab(vm: MainViewModel) {
    val t = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()

    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun requestNotifPerm() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val json = vm.exportJson()
            context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
            toast(context, "OK")
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@launch
            toast(context, if (vm.importJson(text)) "OK" else "Error")
        }
    }

    Section(t.theme) {
        ChipRow(
            options = listOf(ThemeMode.LIGHT to t.themeLight, ThemeMode.DARK to t.themeDark),
            selected = settings.theme,
            onSelect = { vm.setTheme(it) },
        )
    }
    Section(t.language) {
        LangDropdown(selected = settings.appLang, onSelect = { vm.setAppLang(it) })
    }
    Section(t.viewOptions) {
        ToggleRow(t.inlineComp, settings.showCompletedInline) { vm.setShowCompletedInline(it) }
        ToggleRow(t.showAddedBy, settings.showAddedBy) { vm.setShowAddedBy(it) }
        ToggleRow(t.autoCleanup, settings.autoClearEnabled) { vm.setAutoClearEnabled(it) }
    }
    Section(t.alerts) {
        ToggleRow(t.notifyAdd, settings.notifyOnAdd) { v -> if (v) requestNotifPerm(); vm.setNotifyOnAdd(v) }
        ToggleRow(t.notifyCheck, settings.notifyOnCheck) { v -> if (v) requestNotifPerm(); vm.setNotifyOnCheck(v) }
    }
    Section("Backup") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { exportLauncher.launch("shoppinglist_backup.json") }) { Text(t.export) }
            OutlinedButton(onClick = { importLauncher.launch("application/json") }) { Text(t.import) }
        }
        OutlinedButton(onClick = { vm.resetLocal() }) { Text(t.resetBtn) }
    }
}

@Composable
private fun AboutTab(vm: MainViewModel) {
    val t = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val serverName by vm.serverName.collectAsState()

    var release by remember { mutableStateOf<ReleaseInfo?>(null) }
    var showChangelog by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        release = AppUpdater.fetchLatestIfNewer(BuildConfig.VERSION_NAME)
    }

    release?.let { r ->
        Section(t.updateAvailable) {
            Text(r.version, fontWeight = FontWeight.Bold)
            TextButton(onClick = { showChangelog = !showChangelog }) { Text(t.whatsNew) }
            if (showChangelog && r.body.isNotBlank()) {
                Text(r.body, style = MaterialTheme.typography.bodySmall)
            }
            if (downloading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("${t.downloading} $progress%")
                }
            } else {
                Button(onClick = {
                    val url = r.apkUrl
                    if (url == null) {
                        shareText(context, "GitHub", "https://github.com/borborborja/haul/releases/latest")
                    } else {
                        scope.launch {
                            downloading = true
                            progress = 0
                            try {
                                val file = AppUpdater.downloadApk(context, url) { progress = it }
                                AppUpdater.installApk(context, file)
                            } catch (e: Exception) {
                                toast(context, "Error")
                            } finally {
                                downloading = false
                            }
                        }
                    }
                }) { Text(t.updateNow) }
            }
        }
    }

    Section(t.tabAbout) {
        Text(serverName, fontWeight = FontWeight.Bold)
        Text("v${BuildConfig.VERSION_NAME}")
        Text(t.aboutDev)
        TextButton(onClick = { shareText(context, "GitHub", "https://github.com/borborborja/haul") }) { Text(t.aboutProject) }
    }
}

// ---- small reusable pieces ----

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
    content()
    Divider(modifier = Modifier.padding(top = 12.dp))
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = null, colors = com.bor_devs.shoplist.ui.theme.haulSwitchColors())
    }
}

@Composable
private fun <T> ChipRow(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(selected = selected == value, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

// Language picker: a dropdown with "Auto" (follow system, appLang = null) + one
// entry per language.
@Composable
private fun LangDropdown(selected: String?, onSelect: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val current = selected?.let { code -> com.bor_devs.shoplist.domain.Lang.entries.firstOrNull { it.code == code } }
    val label = if (current == null) "🌐 Auto" else "${current.flag} ${current.label}"
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text(label)
            Spacer(Modifier.size(8.dp))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("🌐 Auto") }, onClick = { onSelect(null); expanded = false })
            com.bor_devs.shoplist.domain.Lang.entries.forEach { l ->
                DropdownMenuItem(text = { Text("${l.flag} ${l.label}") }, onClick = { onSelect(l.code); expanded = false })
            }
        }
    }
}

private fun toast(context: android.content.Context, msg: String) {
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}
