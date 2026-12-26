package com.bor_devs.shoplist.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bor_devs.shoplist.domain.*
import com.bor_devs.shoplist.ui.i18n.*
import kotlinx.coroutines.launch

@Composable
internal fun QuickAddBar(
    catalog: QuickCatalog,
    items: List<ShopItem>,
    commands: ProductActions,
    allowBulk: Boolean,
    modifier: Modifier = Modifier,
) {
    val t = LocalStrings.current
    val p = productStrings()
    val a = actions(LocalAppLang.current)
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var paste by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val choices = remember(catalog, query) { if (query.isBlank()) emptyList() else catalog.suggestions(query) }
    val first = choices.firstOrNull()

    fun clear() { query = ""; error = null }
    fun choose(draft: QuickDraft, details: Boolean = false) {
        if (busy) return
        val active = items.firstOrNull { it.id == draft.activeId }
        if (active != null || details || draft.category.isBlank()) {
            if (active != null && !allowBulk) { error = p.alreadyInList; return }
            if (active != null) commands.editProduct(active) else commands.details(draft)
            clear()
            focus.clearFocus()
            return
        }
        val text = query
        busy = true
        scope.launch {
            try {
                val result = commands.quickAdd(listOf(draft))
                if (result.success && text == query) clear()
                else if (!result.success) error = p.commandError(result.error)
            } finally { busy = false }
        }
    }

    BackHandler(enabled = query.isNotBlank() && paste == null) { clear(); focus.clearFocus() }
    Column(modifier) {
        OutlinedTextField(
            value = query,
            onValueChange = { value ->
                error = null
                if (allowBulk && value.trim().contains('\n')) paste = value.take(12_000)
                else query = value.take(1400)
            },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = a.quick },
            singleLine = true,
            placeholder = { Text(a.placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp) },
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            ),
            leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(21.dp)) },
            trailingIcon = {
                if (query.isNotEmpty()) Row {
                    IconButton(onClick = ::clear) { Icon(Icons.Default.Close, p.clearSearch, Modifier.size(18.dp)) }
                    FilledIconButton(onClick = { first?.let { choose(it) } }, enabled = !busy && first != null) {
                        if (first?.activeId != null) Icon(Icons.Default.Edit, p.editProduct, Modifier.size(18.dp))
                        else Icon(Icons.Default.Add, t.add)
                    }
                } else if (allowBulk) {
                    IconButton(onClick = { paste = "" }) { Icon(Icons.Default.ContentPaste, a.paste, Modifier.size(20.dp)) }
                }
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (first != null) choose(first) else focus.clearFocus() }),
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (first != null && paste == null) Surface(
            shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(top = 5.dp).fillMaxWidth(),
            tonalElevation = 1.dp, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(Modifier.heightIn(max = 238.dp).verticalScroll(rememberScrollState())) {
                for (choice in choices) {
                    val category = catalog.categories[choice.category]
                    Surface(onClick = { choose(choice) }, enabled = !busy, color = if (choice == first)
                        MaterialTheme.colorScheme.primary.copy(alpha = .09f) else MaterialTheme.colorScheme.surface) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(category?.icon ?: "🛒", fontSize = 20.sp)
                            Column(Modifier.weight(1f)) {
                                Text(choice.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(category?.let { t.categoryName(it) }, choice.note.takeIf { it.isNotBlank() })
                                    .joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (choice.activeId != null) Icon(Icons.Default.Check, p.alreadyInList)
                            else {
                                if (choice.quantity.isNotEmpty()) Text(choice.quantity, Modifier.widthIn(max = 90.dp),
                                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Icon(Icons.Default.Add, t.add, Modifier.size(20.dp))
                            }
                        }
                    }
                }
                TextButton(onClick = { choose(first, true) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Edit, null, Modifier.size(17.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (first.activeId != null) p.editProduct else p.quantity + " · " + t.notes)
                }
            }
        }
    }
    paste?.let {
        PasteProducts(it, catalog, commands, onClose = { paste = null }, onSaved = { paste = null; clear(); focus.clearFocus() })
    }
}

@Composable
internal fun StarterProducts(catalog: QuickCatalog, commands: ProductActions) {
    val a = actions(LocalAppLang.current)
    val p = productStrings()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(a.starter, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(a.starterHint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        for (pair in catalog.starters.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                for ((icon, draft) in pair) {
                    Surface(onClick = { scope.launch {
                        val result = commands.quickAdd(listOf(draft))
                        if (!result.success && result.status != CommandStatus.DUPLICATE) error = p.commandError(result.error)
                    } }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                        Row(Modifier.heightIn(min = 54.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(icon, fontSize = 20.sp)
                            Text(draft.name, Modifier.weight(1f), fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Default.Add, null, Modifier.size(16.dp))
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PasteProducts(initial: String, catalog: QuickCatalog, commands: ProductActions, onClose: () -> Unit, onSaved: () -> Unit) {
    val a = actions(LocalAppLang.current)
    val t = LocalStrings.current
    val p = productStrings()
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val overrides = remember(input) { mutableStateMapOf<Int, String>() }
    val drafts = remember(catalog, input) { catalog.review(input) }
        .mapIndexed { index, draft -> overrides[index]?.let { draft.copy(category = it) } ?: draft }
    val valid = drafts.filter { !it.duplicate && it.activeId == null }
    val problem = valid.firstNotNullOfOrNull { validateProduct(it.name, it.category, it.quantity, it.note) }
    val enabled = !busy && valid.isNotEmpty() && drafts.size <= 100 && problem == null
    ModalBottomSheet(onDismissRequest = { if (!busy) onClose() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 18.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(a.paste, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(input, { input = it.take(12_000); error = null }, modifier = Modifier.fillMaxWidth(),
                    minLines = 3, maxLines = 5, placeholder = { Text(a.pasteSample) }, enabled = !busy)
                Text(a.pasteHint, style = MaterialTheme.typography.bodySmall)
                if (drafts.size > 100) Text(a.tooMany, color = MaterialTheme.colorScheme.error)
                else if (drafts.isNotEmpty()) {
                    Text(a.review + " · " + valid.size + " / " + drafts.size, fontWeight = FontWeight.Bold)
                    drafts.forEachIndexed { index, draft ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(draft.name, fontWeight = FontWeight.SemiBold)
                                val detail = listOf(draft.quantity, draft.note).filter(String::isNotBlank).joinToString(" · ")
                                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall)
                            }
                            Box(Modifier.weight(1f)) {
                                if (draft.duplicate || draft.activeId != null) Text(a.skipped, style = MaterialTheme.typography.bodySmall)
                                else {
                                    var menu by remember { mutableStateOf(false) }
                                    OutlinedButton(onClick = { menu = true }, enabled = !busy, contentPadding = PaddingValues(6.dp)) {
                                        val cat = catalog.categories[draft.category]
                                        Text(cat?.let { it.icon + " " + t.categoryName(it) } ?: p.categoryRequired, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Icon(Icons.Default.ArrowDropDown, null)
                                    }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        for ((key, cat) in catalog.categories) DropdownMenuItem(
                                            text = { Text(cat.icon + " " + t.categoryName(cat)) }, onClick = { overrides[index] = key; menu = false })
                                    }
                                }
                            }
                        }
                    }
                }
            }
            (error ?: problem?.let { p.commandError(it) })?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onClose, enabled = !busy, modifier = Modifier.weight(1f)) { Text(t.cancel) }
                Button(onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val result = commands.quickAdd(valid)
                            if (result.success) onSaved() else error = p.commandError(result.error)
                        } finally { busy = false }
                    }
                }, modifier = Modifier.weight(1f), enabled = enabled) { Text(a.addCount.replace("{n}", valid.size.toString())) }
            }
        }
    }
}
