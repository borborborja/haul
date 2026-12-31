package com.bor_devs.shoplist.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bor_devs.shoplist.data.prefs.ListScope
import com.bor_devs.shoplist.data.prefs.Settings
import com.bor_devs.shoplist.data.prefs.SettingsDataStore
import com.bor_devs.shoplist.data.repo.RemovalPlan
import com.bor_devs.shoplist.data.repo.ShopRepository
import com.bor_devs.shoplist.domain.AppMode
import com.bor_devs.shoplist.domain.SavedList
import com.bor_devs.shoplist.domain.SortOrder
import com.bor_devs.shoplist.domain.ThemeMode
import com.bor_devs.shoplist.domain.ViewMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    val repo: ShopRepository,
    private val prefs: SettingsDataStore,
) : ViewModel() {

    private val initialSettings = Settings(
        serverUrl = "", wizardDone = false, theme = ThemeMode.LIGHT,
        appMode = AppMode.PLANNING, viewMode = ViewMode.LIST, sortOrder = SortOrder.CATEGORY,
        showCompletedInline = false, notifyOnAdd = true, notifyOnCheck = true,
        autoClearEnabled = true, autoClearScheduled = 0L, autoClearMinutes = 60,
        listName = null, syncCode = null, syncRecordId = null, syncHistory = emptyList(),
        authToken = null, auth = com.bor_devs.shoplist.domain.AuthState(),
    )
    val settings = prefs.data.stateIn(
        viewModelScope, SharingStarted.Eagerly,
        initialSettings,
    )
    val settingsReady = MutableStateFlow(false)

    val items = repo.items
    val categories = repo.categories
    val disabledProducts = repo.disabledProducts
    val disabledCategories = repo.disabledCategories
    val sync = repo.sync
    val listName = repo.listName
    val lists = repo.lists
    val activeListId = repo.activeListId
    // Keep each list's browsing context while settings or an editor is open.
    val catalogContexts = MutableStateFlow<Map<String, CatalogContext>>(emptyMap())
    val catalogContextKey: String
        get() = "${settings.value.serverUrl}|${settings.value.auth.userId.orEmpty()}|${activeListId.value}"
    fun setCatalogContext(transform: (CatalogContext) -> CatalogContext) {
        val id = catalogContextKey
        catalogContexts.value = catalogContexts.value + (id to transform(catalogContexts.value[id] ?: CatalogContext()))
    }
    val listCounts = repo.listCounts
    val refreshing = repo.refreshing
    val activeUsers = repo.activeUsers
    val isGuest = repo.isGuest
    val sessionExpired = repo.sessionExpired
    val shareMode = repo.shareMode
    val quantitySupported = repo.quantitySupported
    val catalogSyncError = repo.catalogSyncError
    val catalogPendingCount = repo.catalogPendingCount
    val avatarUrl = repo.avatarUrl
    val avatarColor = repo.avatarColor
    val serverName = repo.serverName
    val enableUsernames = repo.enableUsernames
    val requireAccount = repo.requireAccount
    val registrationOpen = repo.registrationOpen
    val hasServer: Boolean get() = repo.hasServer

    /** A null code opens sharing for this list. An empty code opens the join form. */
    data class SyncRequest(val joinCode: String? = null)
    val syncRequest = MutableStateFlow<SyncRequest?>(null)
    val suggestedServer = MutableStateFlow<String?>(null)
    fun showSync() { syncRequest.value = SyncRequest() }
    fun showJoin() { syncRequest.value = SyncRequest("") }

    init {
        viewModelScope.launch {
            // Wait only for local preferences. A slow server must never block the UI.
            try { prefs.snapshot() } finally { settingsReady.value = true }
        }
        viewModelScope.launch { repo.initialize() }
    }

    fun onResume() {
        repo.checkAndAutoClear()
        repo.setForeground(true)
    }

    fun onPause() = repo.setForeground(false)
    fun refresh() = repo.refresh()
    val pendingDeletes = repo.pendingDeletes

    // ---- Deep links ----
    fun onDeepLink(uriString: String?) {
        viewModelScope.launch {
            // A link may suggest a host in the first-run wizard. Never detach
            // an existing server or send its local purchases on link open.
            val server = com.bor_devs.shoplist.util.parseServerOverride(uriString)
            if (server != null) suggestedServer.value = server
            val token = com.bor_devs.shoplist.util.parseShareToken(uriString)
            if (token != null) {
                repo.initialize()
                if (server == null || server.trimEnd('/') == repo.serverBaseUrl()) repo.openSharedLink(token)
                return@launch
            }
            com.bor_devs.shoplist.util.parseSyncCode(uriString)?.let { code ->
                syncRequest.value = SyncRequest(when {
                    server != null -> com.bor_devs.shoplist.util.joinLink(server, code)
                    uriString?.startsWith("http", true) == true -> uriString
                    else -> code
                })
            }
        }
    }
    fun dismissSync() { syncRequest.value = null }
    fun onShareLink(token: String) = repo.openSharedLink(token)

    // ---- Item actions ----
    fun addItem(name: String, category: String? = null) = repo.addItem(name, category)
    fun toggleCheck(id: String) = repo.toggleCheck(id)
    fun deleteItem(id: String) = repo.deleteItem(id)
    fun updateNote(id: String, note: String) = repo.updateNote(id, note)
    fun clearCompleted() = repo.clearCompleted()
    fun removeFromList(id: String) = repo.removeFromList(id)
    suspend fun undoPurchases(changes: List<com.bor_devs.shoplist.domain.PurchaseChange>, listId: String) =
        repo.undoPurchases(changes, listId)
    fun addBackToList(id: String) = repo.addBackToList(id)
    fun clearPreviouslyUsed(planning: Boolean) = repo.clearPreviouslyUsed(planning)

    // ---- Categories ----
    fun addCategory(key: String, icon: String) = repo.addCategory(key, icon)
    fun removeCategory(key: String) = repo.removeCategory(key)
    fun addCategoryItem(catKey: String, name: String) = repo.addCategoryItem(catKey, name)
    fun removeCategoryItem(catKey: String, name: String) = repo.removeCategoryItem(catKey, name)
    suspend fun createProduct(name: String, categoryKey: String, quantity: String = "", note: String = "", addToList: Boolean = true, expectedListId: String? = activeListId.value) =
        repo.createProduct(name, categoryKey, quantity, note, addToList, expectedListId)
    suspend fun addProducts(drafts: List<com.bor_devs.shoplist.domain.QuickDraft>, expectedListId: String = activeListId.value) =
        repo.addProducts(drafts, expectedListId = expectedListId)
    suspend fun addCatalogProduct(product: com.bor_devs.shoplist.domain.LocalizedItem, categoryKey: String, displayName: String? = null, expectedListId: String? = activeListId.value) =
        repo.addCatalogProduct(product, categoryKey, displayName, expectedListId)
    suspend fun editProduct(itemId: String, name: String, categoryKey: String, quantity: String, note: String, saveToCatalog: Boolean = false, expectedListId: String? = activeListId.value) =
        repo.editProduct(itemId, name, categoryKey, quantity, note, saveToCatalog, expectedListId)
    suspend fun createCategory(name: String, icon: String, expectedListId: String? = activeListId.value) = repo.createCategory(name, icon, expectedListId)
    suspend fun setProductHidden(item: com.bor_devs.shoplist.domain.LocalizedItem, hidden: Boolean, expectedListId: String? = activeListId.value) = repo.setProductHidden(item, hidden, expectedListId)
    suspend fun retryPendingCatalog() = repo.retryPendingCatalog()
    fun deactivateProduct(item: com.bor_devs.shoplist.domain.LocalizedItem) = repo.deactivateProduct(item)
    fun reactivateProduct(item: com.bor_devs.shoplist.domain.LocalizedItem) = repo.reactivateProduct(item)
    fun deactivateCategory(key: String) = repo.deactivateCategory(key)
    fun reactivateCategory(key: String) = repo.reactivateCategory(key)

    // ---- Preferences ----
    fun setTheme(theme: ThemeMode) = launch { prefs.setTheme(theme) }
    fun setAppLang(code: String?) = launch { prefs.setAppLang(code) }
    fun setAppMode(mode: AppMode) = launch {
        // grid is shopping-only; fall back to compact in planning (mirrors web)
        if (mode == AppMode.PLANNING && settings.value.viewMode == ViewMode.GRID) prefs.setViewMode(ViewMode.COMPACT)
        prefs.setAppMode(mode)
    }
    fun setViewMode(mode: ViewMode) = launch { prefs.setViewMode(mode) }
    fun setSortOrder(order: SortOrder) = launch { prefs.setSortOrder(order) }
    fun setShowAddedBy(v: Boolean) = launch { prefs.setShowAddedBy(v) }
    fun setShowCompletedInline(v: Boolean) = launch { prefs.setShowCompletedInline(v) }
    fun setNotifyOnAdd(v: Boolean) = launch { prefs.setNotifyOnAdd(v) }
    fun setNotifyOnCheck(v: Boolean) = launch { prefs.setNotifyOnCheck(v) }
    fun setAutoClearEnabled(v: Boolean) = launch { prefs.setAutoClearEnabled(v) }
    fun scheduleAutoClear(minutes: Int = 60) = repo.scheduleAutoClear(minutes)
    fun cancelAutoClear() = repo.cancelAutoClear()

    // ---- Sync / server ----
    suspend fun testServer(url: String) = repo.testServer(url)
    fun applyServer(url: String) = launch { repo.applyServer(url) }
    fun useLocalMode() = launch { repo.useLocalMode() }
    fun activateSync(target: ListScope) = repo.activateSync(target)

    // ---- Multi-list ("Les meves llistes") ----
    fun createLocalList(name: String, emoji: String = "🛒") = repo.createLocalList(name, emoji)
    fun switchList(id: String) = repo.switchList(id)
    suspend fun removalPlan(target: ListScope) = repo.removalPlan(target)
    suspend fun deleteList(plan: RemovalPlan, everyone: Boolean) = repo.deleteList(plan, everyone)
    suspend fun editList(target: ListScope, list: SavedList, name: String?, emoji: String) =
        repo.editList(target, list, name, emoji)

    suspend fun joinByCode(code: String) = repo.joinByCode(code)
    fun rotateCode() = repo.rotateCode()
    fun disconnect(target: ListScope) = repo.disconnect(target)

    // ---- Public link sharing ----
    fun serverBaseUrl() = repo.serverBaseUrl()
    suspend fun getShare(target: ListScope) = repo.getShare(target)
    suspend fun setShare(target: ListScope, mode: String, rotate: Boolean = false) = repo.setShare(target, mode, rotate)
    suspend fun revokeShare(target: ListScope) = repo.revokeShare(target)

    // ---- Members / admins / avatar ----
    suspend fun addAdmin(target: ListScope, email: String) = repo.addAdmin(target, email)
    suspend fun adminLink(target: ListScope) = repo.adminLink(target)
    suspend fun listMembers(target: ListScope) = repo.listMembers(target)
    suspend fun removeMember(target: ListScope, userId: String) = repo.removeMember(target, userId)
    val invites = repo.invites
    fun acceptInvite(id: String) = repo.acceptInvite(id)
    fun declineInvite(id: String) = repo.declineInvite(id)
    suspend fun uploadAvatar(bytes: ByteArray, filename: String, mime: String) = repo.uploadAvatar(bytes, filename, mime)
    suspend fun setAvatarColor(color: String) = repo.setAvatarColor(color)

    // ---- Auth ----
    suspend fun claimAccount(email: String, password: String) = repo.claimAccount(email, password)
    suspend fun login(email: String, password: String) = repo.login(email, password)
    suspend fun register(email: String, password: String) = repo.register(email, password)
    suspend fun recoverLists() = repo.recoverLists()
    fun logout(keepLocal: Boolean) = repo.logout(keepLocal)
    fun setUsername(name: String) = repo.setUsername(name)

    // ---- Backup ----
    suspend fun exportJson() = repo.exportJson()
    suspend fun importJson(text: String) = repo.importJson(text)
    fun resetLocal() = repo.resetLocal()

    private fun launch(block: suspend () -> Unit) = viewModelScope.launch { block() }
}
