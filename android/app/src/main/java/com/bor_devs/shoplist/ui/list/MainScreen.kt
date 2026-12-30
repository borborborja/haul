package com.bor_devs.shoplist.ui.list

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.DensitySmall
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bor_devs.shoplist.domain.AppMode
import com.bor_devs.shoplist.domain.DefaultCatalog
import com.bor_devs.shoplist.domain.ShopItem
import com.bor_devs.shoplist.domain.SortOrder
import com.bor_devs.shoplist.domain.ViewMode
import com.bor_devs.shoplist.ui.MainViewModel
import com.bor_devs.shoplist.ui.components.ProductActions
import com.bor_devs.shoplist.ui.components.compactShoppingControls
import com.bor_devs.shoplist.ui.components.QuickAddBar
import com.bor_devs.shoplist.ui.components.StarterProducts
import com.bor_devs.shoplist.domain.QuickCatalog
import com.bor_devs.shoplist.ui.i18n.LocalAppLang
import com.bor_devs.shoplist.ui.i18n.categoryName
import com.bor_devs.shoplist.ui.i18n.productStrings
import com.bor_devs.shoplist.ui.normalizedProductName
import androidx.compose.foundation.lazy.rememberLazyListState
import com.bor_devs.shoplist.ui.components.CatalogPanel
import com.bor_devs.shoplist.ui.components.GridItemCard
import com.bor_devs.shoplist.ui.components.ItemRow
import com.bor_devs.shoplist.ui.components.SegmentOption
import com.bor_devs.shoplist.ui.components.SegmentedIconSwitch
import com.bor_devs.shoplist.ui.components.RenameListDialog
import com.bor_devs.shoplist.ui.i18n.LocalStrings
import com.bor_devs.shoplist.ui.i18n.Strings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Mint = Color(0xFF10B981)
private val MintInk = Color(0xFF06231A)
private val Amber = Color(0xFFC99700)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel, actions: ProductActions, onOpenSettings: () -> Unit) {
    val t = LocalStrings.current
    val p = productStrings()
    val language = LocalAppLang.current
    val labels = com.bor_devs.shoplist.ui.i18n.actions(language)
    val settings by vm.settings.collectAsState()
    val items by vm.items.collectAsState()
    val categories by vm.categories.collectAsState()
    val disabledProducts by vm.disabledProducts.collectAsState()
    val disabledCategories by vm.disabledCategories.collectAsState()
    val listName by vm.listName.collectAsState()
    val lists by vm.lists.collectAsState()
    val activeListId by vm.activeListId.collectAsState()
    val activeList = lists.firstOrNull { it.id == activeListId }
    val compactHeader = compactShoppingControls()
    val listCounts by vm.listCounts.collectAsState()
    val invites by vm.invites.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val guest by vm.isGuest.collectAsState()
    val shareMode by vm.shareMode.collectAsState()
    val contexts by vm.catalogContexts.collectAsState()
    val catalogContext = contexts[vm.catalogContextKey] ?: com.bor_devs.shoplist.ui.CatalogContext()
    val canAdd = !guest || shareMode == "plan"
    val canCheck = !guest || shareMode == "plan" || shareMode == "shop"
    val canManage = !guest
    val scrollState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    invites.firstOrNull()?.let { inv ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text(t.inviteTitle) },
            text = { Text(t.inviteBody.replace("{who}", inv.inviter.ifBlank { "—" }).replace("{list}", inv.listName.ifBlank { t.myList })) },
            confirmButton = { TextButton(onClick = { vm.acceptInvite(inv.id) }) { Text(t.inviteAccept) } },
            dismissButton = { TextButton(onClick = { vm.declineInvite(inv.id) }) { Text(t.inviteDecline) } },
        )
    }

    val mode = settings.appMode
    fun catIcon(key: String) = categories[key]?.icon ?: ""

    var renaming by remember { mutableStateOf(false) }
    var completedExpanded by rememberSaveable { mutableStateOf(true) }
    var previouslyExpanded by rememberSaveable { mutableStateOf(true) }
    var showSwitcher by remember { mutableStateOf(false) }
    val catalogOpen = catalogContext.open
    val quick = remember(categories, disabledCategories, disabledProducts, language, items) {
        QuickCatalog(categories.filterKeys { it !in disabledCategories }, disabledProducts, language, items)
    }

    var autoClearTimeLeft by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(settings.autoClearScheduled, settings.autoClearMinutes) {
        if (settings.autoClearScheduled <= 0L) { autoClearTimeLeft = null; return@LaunchedEffect }
        while (true) {
            val elapsed = System.currentTimeMillis() - settings.autoClearScheduled
            val remaining = maxOf(0L, settings.autoClearMinutes * 60_000L - elapsed)
            if (remaining <= 0) { vm.clearCompleted(); vm.cancelAutoClear(); autoClearTimeLeft = null; return@LaunchedEffect }
            autoClearTimeLeft = (remaining / 1000).toInt(); delay(1000)
        }
    }

    val inListNames = remember(items) {
        items.filter { it.inList && !it.checked }.map { normalizedProductName(it.name) }.toSet()
    }

    Scaffold(containerColor = Color.Transparent) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            HaulHeader(
                title = (activeList?.emoji ?: "🛒") + " " + (listName ?: t.myList),
                syncButton = { com.bor_devs.shoplist.ui.components.SyncButton(vm, compactHeader) },
                mode = mode,
                catalogOpen = catalogOpen,
                canAdd = canAdd,
                onToggleMode = { m -> if (m != mode) vm.setAppMode(m) },
                onOpenLists = { showSwitcher = true },
                onOpenSettings = onOpenSettings,
                onToggleCatalog = {
                    vm.setCatalogContext { it.copy(open = !it.open) }
                    if (!catalogOpen) scope.launch { scrollState.animateScrollToItem(0) }
                },
                t = t,
            )

            val inList = items.filter { it.inList }
            val total = inList.size
            val checkedCount = inList.count { it.checked }
            val shopping = mode == AppMode.SHOPPING

            val activeItems: List<ShopItem>
            val completedItems: List<ShopItem>
            val previouslyUsed: List<ShopItem>
            if (shopping) {
                if (settings.showCompletedInline) { activeItems = inList; completedItems = emptyList() }
                else { activeItems = inList.filter { !it.checked }; completedItems = inList.filter { it.checked } }
                previouslyUsed = emptyList()
            } else {
                // Planner: a bought (checked) item is "used" — drop it from the
                // active selection and show it under "previously used" (matches web
                // and clearPreviouslyUsed's predicate).
                activeItems = inList.filter { !it.checked }
                completedItems = emptyList()
                previouslyUsed = items.filter { !it.inList || it.checked }
            }

            if (!shopping && canAdd && !catalogOpen) {
                QuickAddBar(quick, items, actions, canManage, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            }
            if (guest && shareMode != "plan") Text(
                if (shareMode == "shop") p.checkOnly else p.readOnly,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
            )
            ListRefreshBox(
                enabled = settings.serverUrl.isNotBlank() && (guest || activeList?.deviceOnly == false),
                refreshing = refreshing,
                onRefresh = { vm.refresh() },
                modifier = Modifier.fillMaxSize(),
            ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = scrollState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (catalogOpen && canAdd) {
                    item(key = "catalog") {
                        CatalogPanel(
                            categories = categories.filterKeys { it !in disabledCategories },
                            inListNames = inListNames, disabled = disabledProducts,
                            query = catalogContext.query, activeCategory = catalogContext.categoryKey,
                            onQueryChange = { query -> vm.setCatalogContext { it.copy(query = query) } },
                            onCategoryChange = { key -> vm.setCatalogContext { it.copy(categoryKey = key) } },
                            onAddItem = actions.addProduct,
                            onNewProduct = { category, name -> actions.createProduct(category, name, true) },
                            onNewCategory = if (canManage) actions.createCategory else null,
                        )
                    }
                }
                if (shopping) {
                    item(key = "progress") {
                        ShoppingProgressHero(total = total, checkedCount = checkedCount, autoclean = settings.autoClearEnabled, countdown = autoClearTimeLeft, t = t)
                    }
                }
                if (activeItems.isNotEmpty()) item(key = "view-options") {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val count = (total - checkedCount).toString()
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            if (compactHeader) {
                                Icon(Icons.Outlined.ShoppingCart, labels.remaining, Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                            }
                            Text(if (compactHeader) count else labels.remaining + " · " + count,
                                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val viewOptions = buildList {
                                add(SegmentOption(ViewMode.LIST, Icons.AutoMirrored.Filled.ViewList, labels.listView))
                                add(SegmentOption(ViewMode.COMPACT, Icons.Filled.DensitySmall, labels.compactView))
                                add(SegmentOption(ViewMode.GRID, Icons.Filled.GridView, labels.gridView))
                            }
                            SegmentedIconSwitch(options = viewOptions, selected = settings.viewMode, onSelect = { vm.setViewMode(it) })
                            SegmentedIconSwitch(
                                options = listOf(
                                    SegmentOption(SortOrder.CATEGORY, Icons.Filled.Category, t.sortCat),
                                    SegmentOption(SortOrder.ALPHA, Icons.Filled.SortByAlpha, t.sortAlpha),
                                ),
                                selected = settings.sortOrder, onSelect = { vm.setSortOrder(it) },
                            )
                        }
                    }
                }

                if (total == 0 && previouslyUsed.isEmpty() && !catalogOpen && canAdd && !shopping && quick.starters.isNotEmpty()) {
                    item(key = "starters") { StarterProducts(quick, actions) }
                } else if (total == 0 && previouslyUsed.isEmpty() && !catalogOpen) {
                    item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { Text(t.empty, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                }

                if (settings.viewMode == ViewMode.GRID) {
                    items(activeItems.sortedBy { it.name.lowercase() }.chunked(2)) { rowItems ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowItems.forEach { item ->
                                Box(Modifier.weight(1f)) { GridItemCard(item, catIcon(item.category), showAddedBy = settings.showAddedBy, enabled = if (shopping) canCheck else canAdd, onEdit = if (canManage) ({ actions.editProduct(item) }) else null) { if (shopping) vm.toggleCheck(item.id) else actions.removeItem(item) } }
                            }
                            repeat(2 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                } else {
                    grouped(activeItems, settings.sortOrder).forEach { (catKey, groupItems) ->
                        if (catKey != null && settings.sortOrder == SortOrder.CATEGORY) {
                            item(key = "h_$catKey") {
                                Text(
                                    "${catIcon(catKey)} ${categories[catKey]?.let { t.categoryName(it) } ?: catKey}".trim(),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                                )
                            }
                        }
                        items(groupItems, key = { it.id }) { item ->
                            ItemRow(
                                item = item, mode = mode,
                                categoryIcon = if (settings.sortOrder == SortOrder.CATEGORY) "" else catIcon(item.category),
                                compact = settings.viewMode == ViewMode.COMPACT, showAddedBy = settings.showAddedBy,
                                canEdit = canManage, canRemove = canAdd, canToggle = if (shopping) canCheck else canAdd,
                                onToggle = { if (shopping) vm.toggleCheck(item.id) else actions.removeItem(item) },
                                onDelete = { vm.deleteItem(item.id) },
                                onEditNote = { actions.editProduct(item) },
                                onRemoveFromList = { actions.removeItem(item) },
                                onAddBack = { vm.addBackToList(item.id) },
                            )
                        }
                    }
                }

                if (shopping && completedItems.isNotEmpty()) {
                    item {
                        CompletedSectionHeader(
                            title = "${t.completed} (${completedItems.size})", clearLabel = t.clearComp,
                            onClear = { if (canManage) vm.clearCompleted() }, canManage = canManage, expanded = completedExpanded,
                            onToggleExpand = { completedExpanded = !completedExpanded },
                            autoClearEnabled = settings.autoClearEnabled,
                            onToggleAutoClear = { vm.setAutoClearEnabled(!settings.autoClearEnabled) },
                            autoClearTimeLeft = autoClearTimeLeft,
                            onScheduleAutoClear = { vm.scheduleAutoClear() }, onCancelAutoClear = { vm.cancelAutoClear() }, t = t,
                        )
                    }
                    if (completedExpanded) {
                        items(completedItems.sortedBy { it.name.lowercase() }, key = { it.id }) { item ->
                            ItemRow(item = item, mode = mode, categoryIcon = "", compact = true, showAddedBy = settings.showAddedBy,
                                canEdit = canManage, canRemove = canAdd, canToggle = if (shopping) canCheck else canAdd,
                                onToggle = { vm.toggleCheck(item.id) }, onDelete = { vm.deleteItem(item.id) },
                                onEditNote = { actions.editProduct(item) }, onRemoveFromList = { actions.removeItem(item) }, onAddBack = { vm.addBackToList(item.id) })
                        }
                    }
                }

                if (!shopping && previouslyUsed.isNotEmpty()) {
                    item {
                        SectionHeader(
                            title = "${t.previouslyUsed} (${previouslyUsed.size})", actionLabel = t.clearComp,
                            onAction = { if (canManage) vm.clearPreviouslyUsed(true) }, canManage = canManage,
                            expanded = previouslyExpanded, onToggleExpand = { previouslyExpanded = !previouslyExpanded },
                        )
                    }
                    if (previouslyExpanded) {
                        items(previouslyUsed.sortedBy { it.name.lowercase() }, key = { "p_${it.id}" }) { item ->
                            ItemRow(item = item, mode = mode, categoryIcon = "", compact = true, showAddedBy = settings.showAddedBy,
                                canEdit = canManage, canRemove = canAdd, canToggle = if (shopping) canCheck else canAdd,
                                onToggle = { vm.addBackToList(item.id) }, onDelete = { vm.deleteItem(item.id) },
                                onEditNote = { actions.editProduct(item) }, onRemoveFromList = { actions.removeItem(item) }, onAddBack = { vm.addBackToList(item.id) })
                        }
                    }
                }
            }
            }
        }
    }

    if (renaming) {
        RenameListDialog(current = listName, onSave = { vm.setListName(it.ifBlank { null }); renaming = false }, onDismiss = { renaming = false })
    }
    if (showSwitcher) {
        com.bor_devs.shoplist.ui.components.ListSwitcherSheet(
            lists = lists, activeListId = activeListId, counts = listCounts,
            onSwitch = { vm.switchList(it) }, onCreate = { name, emoji -> vm.createLocalList(name, emoji) },
            onDelete = { vm.deleteList(it) }, onJoinByCode = vm::showJoin, onRename = if (canManage) ({ renaming = true }) else null, onDismiss = { showSwitcher = false },
        )
    }
}

@Composable
private fun HaulHeader(
    title: String,
    syncButton: @Composable () -> Unit,
    mode: AppMode,
    catalogOpen: Boolean,
    canAdd: Boolean,
    onToggleMode: (AppMode) -> Unit,
    onOpenLists: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleCatalog: () -> Unit,
    t: Strings,
) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onOpenLists() }.padding(vertical = 2.dp),
            ) {
                Text(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = t.myLists, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            syncButton()
            Spacer(Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.size(46.dp).clickable { onOpenSettings() },
            ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Settings, contentDescription = t.settings, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp)) } }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Plan/Shop segmented (gradient active)
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(15.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(5.dp),
            ) {
                SegItem(t.modePlan, mode == AppMode.PLANNING, Modifier.weight(1f)) { onToggleMode(AppMode.PLANNING) }
                Spacer(Modifier.width(5.dp))
                SegItem(t.modeShop, mode == AppMode.SHOPPING, Modifier.weight(1f)) { onToggleMode(AppMode.SHOPPING) }
            }
            if (canAdd) {
                Spacer(Modifier.width(9.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp), color = if (catalogOpen) Color(0xFF0B7A5B) else Mint,
                    modifier = Modifier.size(width = 52.dp, height = 50.dp).clickable { onToggleCatalog() },
                ) { Box(contentAlignment = Alignment.Center) { Icon(if (catalogOpen) Icons.Filled.Close else Icons.Filled.MenuBook, contentDescription = if (catalogOpen) t.cancel else t.addToCatalog, tint = if (catalogOpen) Color.White else MintInk, modifier = Modifier.size(22.dp)) } }
            }
        }
    }
}

@Composable
private fun SegItem(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .then(if (selected) Modifier.background(Mint) else Modifier)
            .clickable { if (!selected) onClick() }
            .padding(vertical = 11.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = if (selected) MintInk else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ShoppingProgressHero(total: Int, checkedCount: Int, autoclean: Boolean, countdown: Int?, t: Strings) {
    val percent = if (total == 0) 0 else (checkedCount * 100 / total)
    val remaining = total - checkedCount
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(84.dp)) {
                        val stroke = 9.dp.toPx()
                        drawArc(color = Color(0x1A10B981), startAngle = 0f, sweepAngle = 360f, useCenter = false, style = Stroke(width = stroke, cap = StrokeCap.Round))
                        drawArc(color = Mint, startAngle = -90f, sweepAngle = 360f * percent / 100f, useCenter = false, style = Stroke(width = stroke, cap = StrokeCap.Round))
                    }
                    Text("$percent%", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("$checkedCount", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
                        Text(" / $total", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.size(6.dp))
                    Text(if (remaining > 0) "${t.progress} · $remaining" else "✓", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (autoclean && countdown != null) {
            Spacer(Modifier.height(8.dp))
            Surface(shape = RoundedCornerShape(10.dp), color = Color(0x24F5B700)) {
                Row(Modifier.padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Schedule, contentDescription = null, tint = Amber, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("${t.autoCleanup} · ${formatTime(countdown)}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Amber)
                }
            }
        }
    }
}

@Composable
private fun CompletedSectionHeader(
    title: String, clearLabel: String, onClear: () -> Unit, canManage: Boolean = true, expanded: Boolean, onToggleExpand: () -> Unit,
    autoClearEnabled: Boolean, onToggleAutoClear: () -> Unit, autoClearTimeLeft: Int?,
    onScheduleAutoClear: () -> Unit, onCancelAutoClear: () -> Unit, t: Strings,
) {
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(title, clearLabel, onClear, canManage, expanded, onToggleExpand)
        if (canManage) Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f, fill = false).clickable { onToggleAutoClear() }.padding(vertical = 4.dp)) {
                Checkbox(checked = autoClearEnabled, onCheckedChange = { onToggleAutoClear() })
                Text(t.autoCleanup, style = MaterialTheme.typography.bodySmall)
            }
            if (autoClearTimeLeft != null) {
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Text("${t.autoClearIn} ${formatTime(autoClearTimeLeft)}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        IconButton(onClick = onCancelAutoClear, modifier = Modifier.size(20.dp)) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(14.dp)) }
                    }
                }
            } else {
                TextButton(onClick = onScheduleAutoClear) { Text("${t.autoClear} 1h", style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, actionLabel: String, onAction: () -> Unit, canManage: Boolean = true, expanded: Boolean, onToggleExpand: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f).clickable { onToggleExpand() }.padding(vertical = 6.dp)) {
            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(4.dp))
            Text(title, style = MaterialTheme.typography.titleSmall)
        }
        if (canManage) TextButton(onClick = onAction) { Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(actionLabel) }
    }
}

private fun formatTime(seconds: Int): String {
    val mins = seconds / 60; val secs = seconds % 60
    return "${mins}:${secs.toString().padStart(2, '0')}"
}

private fun grouped(list: List<ShopItem>, sortOrder: SortOrder): List<Pair<String?, List<ShopItem>>> {
    if (sortOrder == SortOrder.ALPHA) return listOf(null to list.sortedBy { it.name.lowercase() })
    val order = DefaultCatalog.keys
    val byCat = list.groupBy { it.category }
    val keys = byCat.keys.sortedBy { val i = order.indexOf(it); if (i < 0) Int.MAX_VALUE else i }
    return keys.map { it to byCat.getValue(it).sortedBy { x -> x.name.lowercase() } }
}
