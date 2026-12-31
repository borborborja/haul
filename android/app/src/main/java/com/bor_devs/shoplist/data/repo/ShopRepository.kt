package com.bor_devs.shoplist.data.repo

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Network
import android.util.Log
import androidx.room.withTransaction
import com.bor_devs.shoplist.data.local.AppDatabase
import com.bor_devs.shoplist.data.local.CatalogMutationDao
import com.bor_devs.shoplist.data.local.CatalogMutationEntity
import com.bor_devs.shoplist.data.local.CategoryDao
import com.bor_devs.shoplist.data.local.CustomCategoryEntity
import com.bor_devs.shoplist.data.local.CustomItemEntity
import com.bor_devs.shoplist.data.local.DisabledDao
import com.bor_devs.shoplist.data.local.DisabledProductEntity
import com.bor_devs.shoplist.data.local.ItemDao
import com.bor_devs.shoplist.data.local.ItemEntity
import com.bor_devs.shoplist.data.local.PendingItemDeleteDao
import com.bor_devs.shoplist.data.local.PendingItemDeleteEntity
import com.bor_devs.shoplist.data.prefs.Settings
import com.bor_devs.shoplist.data.prefs.ListScope
import com.bor_devs.shoplist.data.prefs.CachedListExtras
import com.bor_devs.shoplist.data.prefs.SettingsDataStore
import com.bor_devs.shoplist.data.remote.ItemRecord
import com.bor_devs.shoplist.data.remote.DirectoryList
import com.bor_devs.shoplist.data.remote.ListDirectory
import com.bor_devs.shoplist.data.remote.AuthResponse
import com.bor_devs.shoplist.data.remote.PbRealtimeClient
import com.bor_devs.shoplist.data.remote.PocketBaseClient
import com.bor_devs.shoplist.data.remote.MemberDto
import com.bor_devs.shoplist.data.remote.RealtimeEvent
import com.bor_devs.shoplist.data.remote.ShareResponse
import com.bor_devs.shoplist.data.sync.SyncMeta
import com.bor_devs.shoplist.data.sync.WriteKind
import com.bor_devs.shoplist.data.sync.WriteOp
import com.bor_devs.shoplist.data.sync.WriteQueue
import com.bor_devs.shoplist.data.sync.canSyncQuantity
import com.bor_devs.shoplist.data.sync.acknowledge
import com.bor_devs.shoplist.data.sync.edit
import com.bor_devs.shoplist.data.sync.mergeItemRecord
import com.bor_devs.shoplist.data.sync.pendingPatch
import com.bor_devs.shoplist.data.sync.CreateWindow
import com.bor_devs.shoplist.data.sync.stableItemId
import com.bor_devs.shoplist.data.sync.localListCopy
import com.bor_devs.shoplist.data.remote.ListCatalog
import com.bor_devs.shoplist.data.remote.ListRecord
import com.bor_devs.shoplist.data.remote.PbException
import com.bor_devs.shoplist.domain.Transport
import com.bor_devs.shoplist.domain.Activation
import com.bor_devs.shoplist.domain.listSharing
import com.bor_devs.shoplist.data.sync.reconcileCreatedItem
import com.bor_devs.shoplist.data.sync.reconcileItemSnapshot
import com.bor_devs.shoplist.di.AppScope
import com.bor_devs.shoplist.domain.CommandStatus
import com.bor_devs.shoplist.domain.ProductCommandResult
import com.bor_devs.shoplist.domain.QuickDraft
import com.bor_devs.shoplist.domain.PurchaseChange
import com.bor_devs.shoplist.domain.CategoryCommandResult
import com.bor_devs.shoplist.domain.validateProduct
import com.bor_devs.shoplist.domain.normalizeProductName
import com.bor_devs.shoplist.domain.CachedItem
import com.bor_devs.shoplist.domain.Category
import com.bor_devs.shoplist.domain.DefaultCatalog
import com.bor_devs.shoplist.domain.LocalizedItem
import com.bor_devs.shoplist.domain.MsgType
import com.bor_devs.shoplist.domain.PresenceUser
import com.bor_devs.shoplist.domain.SavedList
import com.bor_devs.shoplist.domain.ShopItem
import com.bor_devs.shoplist.domain.SyncHistoryItem
import com.bor_devs.shoplist.domain.SyncState
import com.bor_devs.shoplist.ui.widget.WidgetUpdater
import com.bor_devs.shoplist.util.NotificationHelper
import com.bor_devs.shoplist.ui.i18n.effectiveLanguage
import com.bor_devs.shoplist.wear.PhoneLists
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.text.Normalizer
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * App-wide shopping state and sync, the Kotlin counterpart of the web's
 * shopStore.ts + useListSync.ts. Items are persisted in Room (offline-first);
 * mutations are optimistic and reconciled through a retry [WriteQueue] and the
 * PocketBase realtime stream.
 */
@Singleton
class ShopRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pb: PocketBaseClient,
    private val realtime: PbRealtimeClient,
    private val syncMeta: SyncMeta,
    private val prefs: SettingsDataStore,
    private val itemDao: ItemDao,
    private val categoryDao: CategoryDao,
    private val disabledDao: DisabledDao,
    private val pendingDeleteDao: PendingItemDeleteDao,
    private val catalogMutationDao: CatalogMutationDao,
    private val database: AppDatabase,
    private val wearBridge: com.bor_devs.shoplist.wear.WearBridge,
    private val notifications: NotificationHelper,
    @AppScope private val scope: CoroutineScope,
) {
    // ---- Observable state ----

    val items: StateFlow<List<ShopItem>> =
        itemDao.observeAll().map { list -> list.map { it.toDomain() } }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val serverCatalog = MutableStateFlow<List<Category>>(emptyList())

    val categories: StateFlow<Map<String, Category>> = combine(
        serverCatalog,
        categoryDao.observeCategories(),
        categoryDao.observeItems(),
    ) { server, customCats, customItems ->
        buildCategories(server, customCats, customItems)
    }.stateIn(scope, SharingStarted.Eagerly, DefaultCatalog.byKey)

    /** Canonical keys of products deactivated for the active list (synced). */
    val disabledProducts: StateFlow<Set<String>> =
        disabledDao.observe().map { list -> list.map { it.name }.toSet() }
            .stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Keys of default categories hidden for the active list (synced, in-memory). */
    private val _disabledCategories = MutableStateFlow<Set<String>>(emptySet())
    val disabledCategories: StateFlow<Set<String>> = _disabledCategories

    /** Pending list invitations (added as admin by email) awaiting accept/decline. */
    private val _invites = MutableStateFlow<List<com.bor_devs.shoplist.data.remote.InviteDto>>(emptyList())
    val invites: StateFlow<List<com.bor_devs.shoplist.data.remote.InviteDto>> = _invites

    private val _sync = MutableStateFlow(SyncState())
    val sync: StateFlow<SyncState> = _sync

    private val _listName = MutableStateFlow<String?>(null)
    val listName: StateFlow<String?> = _listName

    private val _activeUsers = MutableStateFlow<List<PresenceUser>>(emptyList())
    val activeUsers: StateFlow<List<PresenceUser>> = _activeUsers

    /** True while the active list is a guest list (opened via a share link). */
    private val _isGuest = MutableStateFlow(false)
    val isGuest: StateFlow<Boolean> = _isGuest

    /** The active share link's mode ("read"|"shop"|"plan") when [isGuest]. */
    private val _shareMode = MutableStateFlow("")
    val shareMode: StateFlow<String> = _shareMode

    /** Current user's avatar file URL (absolute) and color hex, for Settings. */
    private val _avatarUrl = MutableStateFlow<String?>(null)
    val avatarUrl: StateFlow<String?> = _avatarUrl
    private val _avatarColor = MutableStateFlow<String?>(null)
    val avatarColor: StateFlow<String?> = _avatarColor

    val serverName = MutableStateFlow("ShoppingList")
    val enableUsernames = MutableStateFlow(false)
    val requireAccount = MutableStateFlow(false)
    val registrationOpen = MutableStateFlow(true)
    val quantitySupported = MutableStateFlow(true)
    val catalogSyncError = MutableStateFlow<String?>(null)
    val catalogPendingCount = MutableStateFlow(0)
    private val catalogFlushLock = Mutex()
    private val shoppingCreates = CreateWindow()
    private val catalogCreates = CreateWindow()
    private val otherCreates = CreateWindow()
    // Both uploads use the same /api/batch route (3 requests per second).
    private val createBatches = CreateWindow(windowMs = 1_100L)

    /** True when a server is configured (not local mode). */
    val hasServer: Boolean get() = pb.hasServer

    // ---- Multi-list ("Les meves llistes") ----
    val lists: StateFlow<List<SavedList>> =
        prefs.data.map { it.lists }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    val activeListId: StateFlow<String> =
        prefs.data.map { it.activeListId }.stateIn(scope, SharingStarted.Eagerly, "default")

    /** done/total counts per list id (active list from live items, others from cache). */
    val listCounts: StateFlow<Map<String, Pair<Int, Int>>> = combine(prefs.data, items) { s, its ->
        s.lists.associate { l ->
            val pair = if (l.id == s.activeListId) {
                val a = its.filter { it.inList }; a.count { it.checked } to a.size
            } else {
                val a = (s.listCaches[l.id] ?: emptyList()).filter { it.inList }; a.count { it.checked } to a.size
            }
            l.id to pair
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private var realtimeJob: Job? = null
    private var presenceJob: Job? = null
    private var guestJob: Job? = null
    private var writeJob: Job? = null
    private var retryWriteJob: Job? = null
    private var promoteJob: Job? = null
    private val phoneVisible = MutableStateFlow(false)
    private val watchVisible = MutableStateFlow(false)
    private val foreground = combine(phoneVisible, watchVisible) { phone, watch -> phone || watch }
        .stateIn(scope, SharingStarted.Eagerly, false)
    private var watchTimeout: Job? = null
    private var lastMetaUpdate = 0L
    private val batchIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pullDeletes = mutableSetOf<String>()
    private var reading = false
    @Volatile private var requests = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var confirmedToken: String? = null
    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired
    val pendingDeletes = MutableStateFlow(0)
    private var connectJob: Job? = null
    @Volatile private var activeConnection: Any = Any()
    @Volatile private var sessionUserId: String? = null

    /** Pull-to-refresh / manual-refresh in-progress indicator. */
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    // ---- Write queue (ported from itemWriteQueue.ts) ----

    private val itemQueue = WriteQueue(
        scope = scope,
        isOnline = { canSendWrites() && isNetworkAvailable() },
        execute = { op -> executeWrite(op) },
        onApplied = { op, result -> onWriteApplied(op, result) },
        onGaveUp = { op, error -> onWriteGaveUp(op, error) },
        shouldRetry = { error, _ ->
            val status = (error as? com.bor_devs.shoplist.data.remote.PbException)?.status ?: 0
            status == 0 || status == 408 || status == 429 || status >= 500
        },
    )

    private suspend fun executeWrite(op: WriteOp): Any? {
        val current = if (op.kind == WriteKind.UPDATE) itemDao.getById(op.recordId) ?: return null else null
        if (current != null && !canSyncQuantity(current.quantity, quantitySupported.value)) throw com.bor_devs.shoplist.data.remote.PbException(400, "QUANTITY_UNSUPPORTED")
        syncMeta.beginWrite(op.recordId)
        try {
            return when (op.kind) {
                WriteKind.UPDATE -> pb.updateItem(op.recordId, mapToJson(op.body ?: emptyMap()))
                WriteKind.DELETE -> {
                    try {
                        pb.deleteItem(op.recordId)
                    } catch (e: com.bor_devs.shoplist.data.remote.PbException) {
                        if (!e.isNotFound) throw e // deleting something already gone is success
                    }
                    null
                }
            }
        } finally {
            syncMeta.endWrite(op.recordId)
        }
    }

    private suspend fun onWriteApplied(op: WriteOp, result: Any?) {
        listLock.withLock {
            if (op.kind == WriteKind.DELETE) {
                pendingDeleteDao.deleteById(op.recordId)
            } else if (result is ItemRecord && result.list == _sync.value.recordId && !_isGuest.value) {
                itemDao.updateById(result.id) { it.acknowledge(op.body.orEmpty(), result, now()) }
            }
        }
    }

    private fun onWriteGaveUp(op: WriteOp, error: Throwable) {
        val connection = activeConnection
        scope.launch {
            listLock.withLock {
                if (activeConnection !== connection) return@withLock
                // A failed request never rolls back the durable local edit.
                // A fresh read will distinguish an actual deletion from lost access.
                showSyncFailure(error)
                if ((error as? PbException)?.status == 404) requests.trySend(Unit)
            }
        }
    }

    @Volatile private var settingsCache: com.bor_devs.shoplist.data.prefs.Settings? = null

    // ---- Initialization / session restore ----

    @Volatile private var initialized = false
    private val initializeLock = Mutex()
    private val authLock = Mutex()
    private val listLock = Mutex()
    private val wearLock = Mutex()

    suspend fun initialize() {
      initializeLock.withLock {
        if (initialized) return
        initialized = true
        scope.launch { prefs.data.collect { settingsCache = it } }
        val s = prefs.snapshot()
        settingsCache = s
        if (s.serverUrl.isNotBlank()) pb.setBaseUrl(s.serverUrl)
        serverCatalog.value = s.catalogSnapshots[pb.baseUrl].orEmpty()
        pb.setToken(s.authToken)
        sessionUserId = s.auth.userId
        _listName.value = s.listName
        _sync.update { it.copy(syncHistory = s.syncHistory) }
        val restoring = activeConnection

        // Seed multi-list state for first run / upgrade from single-list v1
        if (s.lists.isEmpty()) {
            prefs.setLists(listOf(SavedList("default", s.listName, "🛒", s.syncCode, s.syncRecordId)))
            prefs.setActiveListId("default")
        }

        // A newly invited list, a deletion or a preference change can leave
        // the active rows untouched. Publish a coherent view after each burst.
        scope.launch {
            val lists = prefs.data.map { PhoneLists.from(it, it.effectiveLanguage(context)) }.distinctUntilChanged()
            val access = _sync.map { it.transport to it.accessDenied }.distinctUntilChanged()
            val connection = combine(_isGuest, _shareMode, access, _sessionExpired) { _, _, _, _ -> Unit }
            combine(items, _listName, lists, connection) { _, _, _, _ -> Unit }
                .conflate().collect {
                    delay(100)
                    notifyWidgets()
                    publishWearSnapshot(force = false)
                }
        }

        listLock.withLock { ensureLegacyCatalogMutationsLocked(); restorePendingCatalogLocked() }
        scope.launch {
            sync.map { it.recordId }.distinctUntilChanged().collectLatest { id ->
                pendingDeletes.value = 0
                if (id != null) pendingDeleteDao.observeCount(id).collect { pendingDeletes.value = it }
            }
        }
        observeConnectivity()
        scope.launch {
            while (true) {
                delay(15_000)
                if (foreground.value && catalogPendingCount.value > 0) flushCatalogMutations()
                if (foreground.value && now() - lastMembershipRead >= 60_000L &&
                    needsDirectory() && isNetworkAvailable()) refreshDirectory()
            }
        }
        if (!pb.hasServer) return
        if (isNetworkAvailable()) {
            // The first list read needs the session, not the global catalog.
            scope.launch { loadCatalog() }
            scope.launch {
                if (ensureGuestSession()) {
                    val state = prefs.snapshot()
                    if (state.auth.isLoggedIn || state.lists.any { !it.deviceOnly }) reconcileAccountLists()
                    if (state.auth.isLoggedIn) refreshInvites()
                }
            }
        }
        listLock.withLock {
            if (pb.baseUrl != s.serverUrl.trim().trimEnd('/') || activeConnection !== restoring ||
                prefs.snapshot().activeListId != s.activeListId) return
            restoreConnectionLocked(prefs.snapshot())
        }
      }
    }

    fun setForeground(visible: Boolean) {
        val resumed = visible && !phoneVisible.value
        phoneVisible.value = visible
        if (!resumed || !initialized || !pb.hasServer) return
        val current = _sync.value
        if (current.connected) {
            requests.trySend(Unit)
        } else if (current.transport in setOf(Transport.OFFLINE, Transport.RETRYING)) refresh()
        if (now() - lastMembershipRead > 5_000L) {
            val account = settingsCache?.auth?.isLoggedIn == true
            if (needsDirectory()) refreshDirectory()
            if (account) scope.launch { refreshInvites() }
        }
    }

    /** Keep public lists and HTTP fallback live while shopping from the
     * wrist. An interrupted connection cannot leave polling running forever. */
    @Synchronized
    internal fun watchInUse() {
        watchTimeout?.cancel()
        watchVisible.value = true
        watchTimeout = scope.launch {
            delay(65_000)
            watchVisible.value = false
        }
    }

    @Volatile private var lastMembershipRead = 0L

    private fun observeConnectivity() {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var active = manager.activeNetwork
            override fun onLost(network: Network) {
                if (active != network) return
                active = null
                if (!pb.hasServer) return
                if (_sync.value.connected) _sync.update { it.copy(transport = Transport.OFFLINE) }
                realtime.networkChanged(false)
            }
            override fun onAvailable(network: Network) {
                if (active == network) return
                active = network
                if (!pb.hasServer) return
                realtime.networkChanged(true)
                scope.launch {
                    if (serverCatalog.value.isEmpty() || catalogSyncError.value == "QUANTITY_UNSUPPORTED") launch { loadCatalog() }
                    if (_sync.value.connected) {
                        itemQueue.flush()
                        requests.trySend(Unit)
                    } else if (!_isGuest.value && _sync.value.code != null) refresh()
                    if (needsDirectory()) refreshDirectory()
                }
            }
        }
        // One callback for the application-scoped repository (also used by widgets).
        runCatching { manager.registerDefaultNetworkCallback(callback) }
    }

    suspend fun ensureGuestSession(): Boolean {
      return authLock.withLock {
        if (!pb.hasServer || _sessionExpired.value) return false
        if (!pb.token.isNullOrBlank()) {
            if (confirmedToken == pb.token) return true
            try {
                val refreshed = pb.authRefresh("users")
                persistAuth(refreshed); return true
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                // A timeout/offline server must never replace an existing user's
                // identity with a fresh guest (and lose access to their lists).
                val status = (error as? com.bor_devs.shoplist.data.remote.PbException)?.status
                if (status != 401 && status != 403) return false
            }
        }
        // A missing or expired token must not silently turn the account
        // named in the confirmation dialog into a new anonymous owner.
        if (prefs.snapshot().auth.isLoggedIn) {
            _sessionExpired.value = true
            return false
        }
        pb.setToken(null)
        try {
            val auth = pb.createGuest()
            persistAuth(auth); true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            false
        }
      }
    }

    private suspend fun persistAuth(auth: AuthResponse) {
        prefs.setAuth(
            auth.token, auth.record.id, auth.record.email,
            auth.record.displayName, auth.record.accountType,
            auth.record.collectionName ?: "users",
        )
        pb.setToken(auth.token)
        sessionUserId = auth.record.id
        confirmedToken = auth.token
        _avatarUrl.value = auth.record.avatar.takeIf { it.isNotBlank() }
            ?.let { "${pb.baseUrl}/api/files/users/${auth.record.id}/$it" }
        _avatarColor.value = auth.record.avatarColor.ifBlank { null }
        _sessionExpired.value = false
    }

    /** Independent reads don't block the active list or each other. */
    suspend fun loadCatalog() = coroutineScope {
        val origin = pb.baseUrl
        if (origin.isBlank()) return@coroutineScope
        launch {
            val capability = runCatching { pb.capabilities().supportsQuantity }.getOrNull() ?: return@launch
            listLock.withLock {
                if (pb.baseUrl != origin) return@launch
                prefs.setQuantityCapability(origin, capability)
                if (_isGuest.value || !_sync.value.connected) return@launch
                val changed = quantitySupported.value != capability
                quantitySupported.value = capability
                if (changed || catalogSyncError.value == "QUANTITY_UNSUPPORTED") {
                    refreshCatalogStatusLocked()
                    if (capability) launchPendingWrites()
                }
            }
        }
        launch {
            val (cats, products) = runCatching {
                coroutineScope {
                    val categories = async { pb.getCatalogCategories() }
                    val items = async { pb.getCatalogItems() }
                    categories.await() to items.await()
                }
            }.getOrNull() ?: return@launch
            if (pb.baseUrl != origin || cats.isEmpty()) return@launch
            val byCategory = products.groupBy { it.expand?.category?.key }
            val catalog = cats.map { category ->
                val items = byCategory[category.key].orEmpty().map { product ->
                    LocalizedItem(product.nameEs, product.nameCa.ifBlank { product.nameEs },
                        product.nameEn.ifBlank { product.nameEs }, product.id, "global", category.key)
                }
                Category(category.key, category.icon, items, category.color.ifBlank { null })
            }
            if (pb.baseUrl != origin) return@launch
            serverCatalog.value = catalog
            prefs.setCatalogSnapshot(origin, catalog)
        }
        launch {
            runCatching {
                val cfg = pb.getAppConfig()
                if (pb.baseUrl != origin) return@runCatching
                cfg.firstOrNull { it.key == "server_name" }?.value?.let { serverName.value = it.jsonPrimitive.content }
                cfg.firstOrNull { it.key == "enable_usernames" }?.value?.let { enableUsernames.value = parseBoolConfig(it) }
                requireAccount.value = cfg.firstOrNull { it.key == "require_account" }?.value?.let { parseBoolConfig(it) } ?: false
                registrationOpen.value = cfg.firstOrNull { it.key == "registration_open" }?.value?.let { parseBoolConfig(it) } ?: true
            }
        }
        Unit
    }

    // ---- Item actions (ported from shopStore.ts) ----

    fun addItem(name: String, category: String? = null) = scope.launch {
        val text = name.trim()
        if (text.isNotEmpty()) createProduct(text, category ?: DefaultCatalog.guessCategory(text))
    }

    /** The home screen and watch must see the same list id, permissions and rows, even during a switch. */
    internal suspend fun shoppingSnapshot() = listLock.withLock {
        val s = prefs.snapshot()
        val snapshot = PhoneLists.from(s, s.effectiveLanguage(context)).snapshot(_listName.value, itemDao.getAll().map { it.toDomain() },
            _isGuest.value, _shareMode.value, _sync.value.transport)
        if (s.activeList?.deviceOnly == false && (_sync.value.accessDenied || _sessionExpired.value)) {
            snapshot.copy(canCheck = false)
        } else snapshot
    }

    suspend fun publishWearSnapshot(force: Boolean = true) = wearLock.withLock {
        wearBridge.pushSnapshot(shoppingSnapshot(), force)
    }

    fun toggleCheck(id: String, desired: Boolean? = null, expectedListId: String? = null) = scope.launch {
      listLock.withLock {
        if (expectedListId != null) {
            val s = prefs.snapshot()
            if (s.activeListId != expectedListId ||
                s.activeList?.deviceOnly == false && (_sync.value.accessDenied || _sessionExpired.value) ||
                s.activeList?.role == "guest" && guestToken() == null) return@launch
        }
        val current = itemDao.getByHandle(id) ?: return@launch
        if (desired != null && (!current.inList || current.checked == desired)) return@launch
        guestToken()?.let { token ->
            if (_shareMode.value != "shop" && _shareMode.value != "plan") return@launch
            val updated = itemDao.updateById(current.id) { it.copy(checked = desired ?: !it.checked, updatedAt = now()) } ?: return@launch
            notifyWidgets()
            try { pb.publicCheck(token, current.id, updated.checked, myName()) }
            catch (e: Exception) {
                if (e is CancellationException) throw e
                itemDao.upsert(current)
                showSyncFailure(e, retryWrite = false)
                notifyWidgets()
            }
            return@launch
        }
        val updated = itemDao.updateById(current.id) {
            it.edit { copy(checked = desired ?: !checked, updatedAt = now()) }
        } ?: return@launch
        pushFieldUpdate(updated, mapOf("checked" to updated.checked))
        notifyWidgets()
      }
    }

    fun deleteItem(id: String) = scope.launch {
        listLock.withLock { deleteItemLocked(id) }
    }

    private suspend fun deleteItemLocked(id: String) {
        guestToken()?.let { token ->
            if (_shareMode.value != "plan") return
            itemDao.deleteById(id); notifyWidgets()
            runCatching { pb.publicRemove(token, id) }
            return
        }
        val recordId = _sync.value.recordId
        val local = itemDao.getByHandle(id) ?: return
        val remote = if (local.id.startsWith("local_")) stableItemId(local.id) else local.id
        if (recordId != null && remote != null) {
            database.withTransaction {
                pendingDeleteDao.upsert(PendingItemDeleteEntity(remote, recordId))
                itemDao.deleteById(local.id)
            }
            if (canSendWrites() && local.id !in syncMeta.pendingCreates) itemQueue.enqueueDelete("shopping_items", remote)
        } else itemDao.deleteById(local.id)
        notifyWidgets()
    }

    fun updateNote(id: String, note: String) = scope.launch {
      listLock.withLock {
        if (_isGuest.value) return@launch // public links expose no note-write endpoint
        val actualId = itemDao.getByHandle(id)?.id ?: return@launch
        val updated = itemDao.updateById(actualId) {
            it.edit { copy(note = note, updatedAt = now()) }
        } ?: return@launch
        pushFieldUpdate(updated, mapOf("note" to note))
      }
    }

    fun removeFromList(id: String) = scope.launch {
      listLock.withLock {
        guestToken()?.let { token ->
            if (_shareMode.value != "plan") return@launch
            itemDao.deleteById(id); notifyWidgets()
            runCatching { pb.publicRemove(token, id) }
            return@launch
        }
        val actualId = itemDao.getByHandle(id)?.id ?: return@launch
        val updated = itemDao.updateById(actualId) {
            it.edit { copy(inList = false, checked = false, updatedAt = now()) }
        } ?: return@launch
        pushFieldUpdate(updated, mapOf("in_list" to false, "checked" to false))
        notifyWidgets()
      }
    }

    fun addBackToList(id: String) = scope.launch {
      listLock.withLock {
        if (_isGuest.value) return@launch
        val actualId = itemDao.getByHandle(id)?.id ?: return@launch
        val updated = itemDao.updateById(actualId) {
            it.edit { copy(inList = true, checked = false, updatedAt = now()) }
        } ?: return@launch
        pushFieldUpdate(updated, mapOf("in_list" to true, "checked" to false))
        notifyWidgets()
      }
    }

    fun clearCompleted() = scope.launch {
        val connection = activeConnection
        val body = mapOf("checked" to false, "in_list" to false)
        val ready = listLock.withLock {
            if (_isGuest.value || activeConnection !== connection) return@launch
            val completed = itemDao.getAll().filter { it.checked && it.inList }
            if (completed.isEmpty()) return@launch
            val rows = completed.map { it.edit { copy(checked = false, inList = false, updatedAt = now()) } }
            itemDao.upsertAll(rows)
            notifyWidgets()
            if (!canSendWrites() || !isNetworkAvailable()) return@launch
            val batch = mutableListOf<ItemEntity>()
            for (row in rows.filterNot { it.id.startsWith("local_") }) {
                if (rows.size == 1 || itemQueue.has("shopping_items", row.id)) pushFieldUpdate(row, body)
                else {
                    batchIds.add(row.id)
                    batch.add(row)
                }
            }
            batch
        }
        // Keep the list interactive during bulk writes. An edit made meanwhile
        // is sent once the earlier batch has been reconciled.
        try {
            for (group in ready.chunked(50)) {
                if (connection !== activeConnection) return@launch
                val result = pb.batchUpdateItems(group.map { it.id }, mapToJson(body))
                listLock.withLock {
                    if (connection !== activeConnection) return@launch
                    database.withTransaction {
                        result.filter { it.list == _sync.value.recordId }.forEach { record ->
                            itemDao.updateById(record.id) { it.acknowledge(body, record, now()) }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (activeConnection === connection && (e as? PbException)?.status !in listOf(400, 404)) showSyncFailure(e)
        } finally {
            ready.forEach { batchIds.remove(it.id) }
            if (ready.isNotEmpty() && activeConnection === connection) launchPendingWrites()
        }
    }

    fun clearPreviouslyUsed(planning: Boolean) = scope.launch {
        val connection = activeConnection
        val ids = listLock.withLock {
            if (_isGuest.value || connection !== activeConnection) return@launch
            val rows = itemDao.getAll().filter { !it.inList || planning && it.checked }
            if (rows.isEmpty()) return@launch
            val recordId = _sync.value.recordId
            val remote = rows.mapNotNull { if (it.id.startsWith("local_")) stableItemId(it.id) else it.id }
            database.withTransaction {
                if (recordId != null) remote.forEach { pendingDeleteDao.upsert(PendingItemDeleteEntity(it, recordId)) }
                rows.map { it.id }.chunked(500).forEach { itemDao.deleteByIds(it) }
            }
            notifyWidgets()
            if (!canSendWrites() || !isNetworkAvailable()) return@launch
            remote
        }
        val creating = syncMeta.pendingCreates.mapNotNull(::stableItemId).toSet()
        for (group in ids.filterNot { it in creating }.chunked(50)) {
            if (activeConnection !== connection) return@launch
            try {
                if (group.size > 1 && pb.batchDeleteItems(group)) {
                    database.withTransaction { group.forEach { pendingDeleteDao.deleteById(it) } }
                } else if (activeConnection === connection) group.forEach { itemQueue.enqueueDelete("shopping_items", it) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (activeConnection === connection) showSyncFailure(e)
                return@launch
            }
        }
    }

    /** Auto-clear stale completed items (>1h), called on resume. */
    fun checkAndAutoClear() = scope.launch {
        val s = settingsCache ?: return@launch
        if (!s.autoClearEnabled) return@launch
        val now = now()
        // Scheduled timer-based clear
        if (s.autoClearScheduled > 0L && now - s.autoClearScheduled >= s.autoClearMinutes * 60_000L) {
            clearCompleted()
            cancelAutoClear()
            return@launch
        }
        // Staleness-based clear (>1h since check)
        val oneHour = 60 * 60 * 1000L
        val hasStale = itemDao.getAll().any { it.checked && it.inList && it.updatedAt in 1 until (now - oneHour) }
        if (hasStale) clearCompleted()
    }

    fun scheduleAutoClear(minutes: Int = 60) = scope.launch {
        prefs.setAutoClearMinutes(minutes)
        prefs.setAutoClearScheduled(now())
    }

    fun cancelAutoClear() = scope.launch {
        prefs.setAutoClearScheduled(0L)
    }

    suspend fun createProduct(
        name: String, categoryKey: String, quantity: String = "", note: String = "",
        addToList: Boolean = true, expectedListId: String? = null,
    ): ProductCommandResult = addProducts(listOf(QuickDraft(name, categoryKey, quantity, note)), addToList, expectedListId)

    /** One transaction and one write burst, even when pasting a whole shopping list. */
    suspend fun addProducts(
        drafts: List<QuickDraft>, addToList: Boolean = true, expectedListId: String? = null,
    ): ProductCommandResult = productCommand(expectedListId) {
        if (drafts.size !in 1..100) return@productCommand ProductCommandResult(CommandStatus.VALIDATION_ERROR, error = "INVALID_COUNT")
        val cats = currentCategories()
        for (draft in drafts) {
            validateProduct(draft.name.trim(), draft.category, draft.quantity.trim(), draft.note)?.let {
                return@productCommand ProductCommandResult(CommandStatus.VALIDATION_ERROR, error = it)
            }
            if (draft.category !in cats) return@productCommand ProductCommandResult(CommandStatus.VALIDATION_ERROR, error = "CATEGORY_NOT_FOUND")
        }
        if (_isGuest.value) {
            val token = guestToken()
            if (_shareMode.value != "plan" || token == null || !addToList || drafts.size != 1)
                return@productCommand ProductCommandResult(CommandStatus.FAILED, error = "PERMISSION")
            val draft = drafts.single()
            pb.publicAdd(token, draft.name.trim(), draft.category, myName(), draft.quantity.trim(), draft.note)
            return@productCommand ProductCommandResult(CommandStatus.SYNCED, categoryKey = draft.category)
        }
        val index = mutableMapOf<String, LocalizedItem>()
        for (category in cats.values) for (item in category.items) {
            localizedVariants(item).forEach { index.putIfAbsent(normalizeProductName(it), item) }
        }
        val rows = itemDao.getAll()
        val byName = rows.associateBy { normalizeProductName(it.name) }.toMutableMap()
        val ids = mutableListOf<String>()
        val changes = mutableListOf<PurchaseChange>()
        var duplicate: ItemEntity? = null
        for (draft in drafts) {
            val name = draft.name.trim()
            val key = normalizeProductName(name)
            val known = index[key]
            val category = draft.category
            if (known != null && !addToList && known.sourceCategory == category)
                return@productCommand ProductCommandResult(CommandStatus.DUPLICATE, error = "DUPLICATE_CATALOG", categoryKey = category)
            val names = (known?.let(::localizedVariants).orEmpty().map(::normalizeProductName) + key).distinct()
            val matches = names.mapNotNull { byName[it] }
            val active = matches.firstOrNull { it.inList && !it.checked }
            if (active != null && addToList) { duplicate = active; continue }
            val product = if (known != null && addToList) known else {
                val id = newCatalogId()
                persistCatalogMutationLocked("list_items", buildJsonObject { put("category_key", category); put("name", name) }, id)
                categoryDao.insertItem(CustomItemEntity(categoryKey = category, name = name, sourceId = id))
                LocalizedItem(name, name, name, id, "custom", category).also { index[key] = it }
            }
            if (addToList) {
                val entity = addShoppingProductLocked(draft, product, matches.firstOrNull())
                ids.add(entity.id)
                changes.add(PurchaseChange(matches.firstOrNull()?.toDomain(), entity.toDomain()))
                names.forEach { byName[it] = entity }
            }
        }
        if (addToList && ids.isEmpty()) return@productCommand ProductCommandResult(CommandStatus.DUPLICATE, duplicate?.id, drafts.first().category, "DUPLICATE_LIST")
        launchPendingWrites()
        ProductCommandResult(savedStatus(), ids.firstOrNull(), drafts.first().category, itemIds = ids, undo = changes)
    }

    suspend fun undoPurchases(changes: List<PurchaseChange>, expectedListId: String) {
        listLock.withLock {
            if (_isGuest.value || prefs.snapshot().activeListId != expectedListId) return
            database.withTransaction {
                for (change in changes) {
                    val current = itemDao.getByHandle(change.after.id) ?: continue
                    val restored = change.revert(current.toDomain()) ?: continue
                    itemDao.upsert(current.edit {
                        copy(inList = restored.inList, checked = restored.checked, quantity = restored.quantity,
                            note = restored.note, category = restored.category, sourceId = restored.sourceId,
                            sourceKind = restored.sourceKind, sourceCategory = restored.sourceCategory, updatedAt = now())
                    })
                }
            }
            launchPendingWrites()
        }
    }

    suspend fun addCatalogProduct(
        product: LocalizedItem, categoryKey: String, displayName: String? = null, expectedListId: String? = null,
    ): ProductCommandResult {
        val language = com.bor_devs.shoplist.domain.Lang.from(settingsCache?.appLang ?: java.util.Locale.getDefault().language)
        val name = displayName?.trim()?.ifBlank { null } ?: product.forLang(language).trim()
        return createProduct(name, categoryKey, expectedListId = expectedListId)
    }

    /** Edit this purchase; catalog changes require the explicit opt-in. */
    suspend fun editProduct(itemId: String, name: String, categoryKey: String, quantity: String, note: String, saveToCatalog: Boolean = false, expectedListId: String? = null): ProductCommandResult = productCommand(expectedListId) {
        validateProduct(name.trim(), categoryKey, quantity.trim(), note)?.let { return@productCommand ProductCommandResult(CommandStatus.VALIDATION_ERROR, error = it) }
        if (_isGuest.value) return@productCommand ProductCommandResult(CommandStatus.FAILED, error = "PERMISSION")
        if (!currentCategories().containsKey(categoryKey)) return@productCommand ProductCommandResult(CommandStatus.VALIDATION_ERROR, error = "CATEGORY_NOT_FOUND")
        val old = itemDao.getByHandle(itemId) ?: return@productCommand ProductCommandResult(CommandStatus.FAILED, error = "NOT_FOUND")
        val duplicate = itemDao.getAll().firstOrNull { it.id != old.id && normalizeProductName(it.name) == normalizeProductName(name) && it.inList && !it.checked }
        if (duplicate != null) return@productCommand ProductCommandResult(CommandStatus.DUPLICATE, duplicate.id, categoryKey, "DUPLICATE_LIST")
        val catalog = currentCategories()
        val original = catalog[old.sourceCategory.ifBlank { old.category }]?.items?.firstOrNull {
            old.sourceId.isNotBlank() && it.sourceId == old.sourceId || localizedVariants(it).any { value -> normalizeProductName(value) == normalizeProductName(old.name) }
        }
        var sourceId = old.sourceId.ifBlank { original?.sourceId.orEmpty() }
        var sourceKind = old.sourceKind.ifBlank { original?.sourceKind.orEmpty() }
        if (saveToCatalog) {
            val settings = prefs.snapshot()
            val alias = catalogMutationDao.forList(pb.baseUrl, settings.activeListId).firstOrNull { it.entityId == sourceId || it.remoteId == sourceId }
            val custom = categoryDao.getItems().firstOrNull { sourceId.isNotBlank() && (it.sourceId == sourceId || alias != null && (it.sourceId == alias.entityId || it.sourceId == alias.remoteId)) }
            val ownIds = setOf(sourceId, alias?.entityId.orEmpty(), alias?.remoteId.orEmpty()).filter { it.isNotBlank() }.toSet()
            if (catalog[categoryKey]?.items?.any { product -> product.sourceId !in ownIds && localizedVariants(product).any { normalizeProductName(it) == normalizeProductName(name) } } == true) {
                return@productCommand ProductCommandResult(CommandStatus.DUPLICATE, error = "DUPLICATE_CATALOG", categoryKey = categoryKey)
            }
            if (sourceKind == "custom" && custom != null) {
                sourceId = custom.sourceId
                val body = buildJsonObject { put("category_key", categoryKey); put("name", name.trim()) }
                persistCatalogMutationLocked("list_items", body, custom.sourceId, remoteId = custom.sourceId)
                categoryDao.insertItem(custom.copy(name = name.trim(), categoryKey = categoryKey))
            } else {
                sourceId = newCatalogId(); sourceKind = "custom"
                persistCatalogMutationLocked("list_items", buildJsonObject { put("category_key", categoryKey); put("name", name.trim()) }, sourceId)
                categoryDao.insertItem(CustomItemEntity(categoryKey = categoryKey, name = name.trim(), sourceId = sourceId))
            }
        }
        val updated = old.edit {
            copy(name = name.trim(), category = categoryKey, quantity = quantity.trim(), note = note,
                sourceId = sourceId, sourceKind = sourceKind, sourceCategory = if (saveToCatalog) categoryKey else old.sourceCategory, updatedAt = now())
        }
        itemDao.upsert(updated)
        pushFieldUpdate(updated, updated.pendingPatch())
        launchPendingWrites()
        notifyWidgets()
        ProductCommandResult(savedStatus(), itemId, categoryKey)
    }

    suspend fun createCategory(name: String, icon: String, expectedListId: String? = null): CategoryCommandResult = try {
        val origin = pb.baseUrl
        val principal = sessionUserId
        val targetList = expectedListId ?: prefs.snapshot().activeListId
        listLock.withLock {
            if (origin != pb.baseUrl || principal != sessionUserId || targetList != prefs.snapshot().activeListId) return@withLock CategoryCommandResult(CommandStatus.FAILED, error = "SCOPE_CHANGED")
            val clean = name.trim()
            if (_isGuest.value) return@withLock CategoryCommandResult(CommandStatus.FAILED, error = "PERMISSION")
            if (clean.isBlank() || clean.codePointCount(0, clean.length) > 80 || icon.codePointCount(0, icon.length) > 20) return@withLock CategoryCommandResult(CommandStatus.VALIDATION_ERROR, error = "NAME_REQUIRED")
            val key = Normalizer.normalize(clean.lowercase(), Normalizer.Form.NFD).replace("\\p{M}".toRegex(), "").replace("[^a-z0-9]+".toRegex(), "_").trim('_').take(70).ifBlank { "category_${newCatalogId()}" }
            if (currentCategories().containsKey(key)) return@withLock CategoryCommandResult(CommandStatus.DUPLICATE, key, "DUPLICATE")
            val id = newCatalogId()
            database.withTransaction {
                persistCatalogMutationLocked("list_categories", buildJsonObject { put("key", key); put("icon", icon); put("name", clean) }, id)
                categoryDao.upsertCategory(CustomCategoryEntity(key, icon, clean, id))
            }
            launchPendingWrites()
            CategoryCommandResult(savedStatus(), key)
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        CategoryCommandResult(CommandStatus.FAILED, error = "PERSISTENCE")
    }

    suspend fun setProductHidden(item: LocalizedItem, hidden: Boolean, expectedListId: String? = null): ProductCommandResult = productCommand(expectedListId) {
        if (_isGuest.value) return@productCommand ProductCommandResult(CommandStatus.FAILED, error = "PERMISSION")
        setProductHiddenLocked(item, hidden)
        launchPendingWrites()
        ProductCommandResult(savedStatus())
    }

    suspend fun retryPendingCatalog(): ProductCommandResult {
      return try {
        if (!_sync.value.connected) return ProductCommandResult(CommandStatus.SAVED_LOCAL)
        val origin = pb.baseUrl
        val principal = sessionUserId
        val state = prefs.snapshot()
        if (origin.isNotBlank()) {
            val capability = runCatching { pb.catalogRequest("GET", "/api/shoplist/health", null, origin, null)["supports_quantity"]?.jsonPrimitive?.booleanOrNull ?: false }.getOrNull()
            val applied = listLock.withLock {
                val current = prefs.snapshot()
                if (origin != pb.baseUrl || principal != sessionUserId || state.activeListId != current.activeListId) false
                else {
                    if (capability != null) {
                        quantitySupported.value = capability
                        prefs.setQuantityCapability(origin, capability)
                    }
                    true
                }
            }
            if (!applied) return ProductCommandResult(CommandStatus.FAILED, error = "SCOPE_CHANGED")
        }
        catalogMutationDao.retry(origin, state.activeListId)
        flushCatalogMutations()
        if (origin != pb.baseUrl || principal != sessionUserId || prefs.snapshot().activeListId != state.activeListId) return ProductCommandResult(CommandStatus.FAILED, error = "SCOPE_CHANGED")
        _sync.value.recordId?.takeIf { canSendWrites() }?.let { pushPending(it) }
        itemQueue.flush()
        listLock.withLock {
            val current = prefs.snapshot()
            if (origin == pb.baseUrl && principal == sessionUserId && current.activeListId == state.activeListId) refreshCatalogStatusLocked()
        }
        if (!quantitySupported.value && itemDao.getAll().any { it.quantity.isNotBlank() }) return ProductCommandResult(CommandStatus.FAILED, error = "QUANTITY_UNSUPPORTED")
        val pending = catalogMutationDao.forList(pb.baseUrl, state.activeListId).any { it.revision > it.acknowledgedRevision } || itemDao.getAll().any { it.dirty || it.id.startsWith("local_") }
        val blocked = catalogMutationDao.forList(pb.baseUrl, state.activeListId).firstOrNull { it.revision > it.acknowledgedRevision && it.lastError.startsWith("HTTP_") }
        if (blocked != null) ProductCommandResult(CommandStatus.FAILED, error = blocked.lastError) else ProductCommandResult(if (pending) savedStatus() else CommandStatus.SYNCED)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        ProductCommandResult(CommandStatus.FAILED, error = "PERSISTENCE")
      }
    }

    private suspend fun productCommand(expectedListId: String? = null, block: suspend () -> ProductCommandResult): ProductCommandResult = try {
        val origin = pb.baseUrl
        val principal = sessionUserId
        val targetList = expectedListId ?: prefs.snapshot().activeListId
        listLock.withLock {
            if (origin != pb.baseUrl || principal != sessionUserId || targetList != prefs.snapshot().activeListId) ProductCommandResult(CommandStatus.FAILED, error = "SCOPE_CHANGED")
            else if (_isGuest.value) block() else database.withTransaction { ensureLegacyCatalogMutationsLocked(); block() }.also { refreshCatalogStatusLocked() }
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Log.e(TAG, "Product command failed", e)
        ProductCommandResult(CommandStatus.FAILED, error = "PERSISTENCE")
    }

    private fun canSendWrites() = _sync.value.let {
        it.connected && it.lastSync > 0 && !it.accessDenied && !_isGuest.value && !_sessionExpired.value
    }
    private fun savedStatus() = if (_sync.value.connected && !_sync.value.accessDenied) CommandStatus.PENDING_SYNC else CommandStatus.SAVED_LOCAL
    private fun newCatalogId() = UUID.randomUUID().toString().replace("-", "").take(15)
    private suspend fun currentCategories() = buildCategories(serverCatalog.value, categoryDao.getCategories(), categoryDao.getItems())

    private suspend fun addShoppingProductLocked(draft: QuickDraft, product: LocalizedItem, existing: ItemEntity?): ItemEntity {
        val category = draft.category
        val source = product.sourceCategory.ifBlank { category }
        val entity = if (existing != null) existing.edit {
            copy(inList = true, checked = false, category = draft.category,
                quantity = draft.quantity.trim().ifBlank { existing.quantity }, note = draft.note.ifBlank { existing.note },
                sourceId = product.sourceId, sourceKind = product.sourceKind, sourceCategory = source, updatedAt = now())
        } else {
            val id = "local_" + UUID.randomUUID()
            ItemEntity(id, draft.name.trim(), false, draft.note, category, true, 0, now(), false, quantity = draft.quantity.trim(),
                sourceId = product.sourceId, sourceKind = product.sourceKind, sourceCategory = source, externalId = id)
        }
        itemDao.upsert(entity)
        return entity
    }

    /** Coalesce rapid adds without cancelling an already submitted write. */
    private fun launchPendingWrites() {
        val connection = activeConnection
        if (writeJob?.isActive == true) return
        writeJob = scope.launch {
            delay(65)
            writeJob = null
            if (activeConnection !== connection) return@launch
            notifyWidgets()
            if (!pb.hasServer || _isGuest.value) return@launch
            val recordId = _sync.value.recordId ?: return@launch
            if (!canSendWrites() || !isNetworkAvailable()) return@launch
            launch { flushCatalogMutations() }
            try {
                pushPending(recordId)
                pushMetadata(null, connection)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (connection === activeConnection) showSyncFailure(e)
            }
        }
    }

    private suspend fun setProductHiddenLocked(item: LocalizedItem, hidden: Boolean) {
        val key = com.bor_devs.shoplist.domain.catalogVisibilityKey(item)
        if (key.isBlank()) return
        val state = prefs.snapshot()
        val rows = catalogMutationDao.forList(pb.baseUrl, state.activeListId)
        val existing = rows.firstOrNull { it.collection == "list_disabled_products" && catalogPayload(it)["name"]?.jsonPrimitive?.content == key }
        persistCatalogMutationLocked("list_disabled_products", buildJsonObject { put("name", key) }, existing?.entityId, deleted = !hidden)
        if (hidden) disabledDao.insert(DisabledProductEntity(key)) else {
            disabledDao.deleteByName(key)
            val legacy = canonicalKey(item)
            if (legacy != key && disabledDao.getAll().any { it.name == legacy }) {
                val old = rows.firstOrNull { it.collection == "list_disabled_products" && catalogPayload(it)["name"]?.jsonPrimitive?.content == legacy }
                persistCatalogMutationLocked("list_disabled_products", buildJsonObject { put("name", legacy) }, old?.entityId, deleted = true)
                disabledDao.deleteByName(legacy)
            }
        }
    }

    private fun catalogPayload(row: CatalogMutationEntity): JsonObject = pb.json.decodeFromString(row.payload)

    private suspend fun persistCatalogMutationLocked(collection: String, payload: JsonObject, entityId: String? = null, deleted: Boolean = false, remoteId: String = ""): CatalogMutationEntity {
        val state = prefs.snapshot()
        val rows = catalogMutationDao.forList(pb.baseUrl, state.activeListId)
        val existing = entityId?.let { id -> rows.firstOrNull { it.entityId == id || it.remoteId == id } }
        val id = existing?.entityId ?: entityId ?: newCatalogId()
        val row = CatalogMutationEntity(pb.baseUrl, state.activeListId, id, collection, payload.toString(), existing?.remoteId ?: remoteId, existing?.remoteListId?.ifBlank { _sync.value.recordId.orEmpty() } ?: _sync.value.recordId.orEmpty(), deleted, (existing?.revision ?: 0) + 1, existing?.acknowledgedRevision ?: 0, principalId = existing?.principalId?.ifBlank { sessionUserId.orEmpty() } ?: sessionUserId.orEmpty())
        catalogMutationDao.upsert(row)
        refreshCatalogStatusLocked()
        return row
    }

    /** Upgrade older custom caches before a remote refresh can replace them. */
    private suspend fun ensureLegacyCatalogMutationsLocked() {
        categoryDao.getCategories().filter { it.sourceId.isBlank() }.forEach { category ->
            val id = newCatalogId()
            persistCatalogMutationLocked("list_categories", buildJsonObject { put("key", category.key); put("icon", category.icon); put("name", category.displayName.ifBlank { category.key }) }, id)
            categoryDao.upsertCategory(category.copy(sourceId = id))
        }
        categoryDao.getItems().filter { it.sourceId.isBlank() }.forEach { item ->
            val id = newCatalogId()
            persistCatalogMutationLocked("list_items", buildJsonObject { put("category_key", item.categoryKey); put("name", item.name) }, id)
            categoryDao.insertItem(item.copy(sourceId = id))
        }
    }

    /** Replay durable mutations onto the active projection after a restart/fetch/list switch. */
    private suspend fun restorePendingCatalogLocked() {
        val state = prefs.snapshot()
        normalizeBuiltinVisibilityLocked()
        val aliases = catalogMutationDao.forList(pb.baseUrl, state.activeListId).filter { it.collection == "list_items" && it.remoteId.isNotBlank() && it.remoteId != it.entityId && it.acknowledgedRevision > 0 }
        aliases.forEach { remapCatalogSourceLocked(it.entityId, it.remoteId) }
        val rows = catalogMutationDao.forList(pb.baseUrl, state.activeListId).filter { it.revision > it.acknowledgedRevision }
        rows.sortedBy { if (it.collection == "list_categories") 0 else 1 }.forEach { row ->
            val data = catalogPayload(row)
            fun value(key: String) = data[key]?.jsonPrimitive?.content.orEmpty()
            when (row.collection) {
                "list_categories" -> if (row.deleted) categoryDao.deleteCategory(value("key")) else categoryDao.upsertCategory(CustomCategoryEntity(value("key"), value("icon"), value("name"), row.remoteId.ifBlank { row.entityId }))
                "list_items" -> {
                    categoryDao.deleteBySource(row.entityId, row.remoteId)
                    if (!row.deleted) {
                        val category = value("category_key")
                        val name = value("name")
                        val existing = categoryDao.findItem(category, name)
                        categoryDao.insertItem(CustomItemEntity(existing?.id ?: 0L, category, name, row.remoteId.ifBlank { row.entityId }))
                    }
                }
                "list_disabled_products" -> if (row.deleted) disabledDao.deleteByName(value("name")) else disabledDao.insert(DisabledProductEntity(value("name")))
                "list_disabled_categories" -> _disabledCategories.update { if (row.deleted) it - value("key") else it + value("key") }
            }
        }
        refreshCatalogStatusLocked()
    }

    /** A local built-in suggestion gets the server identity on its first connection. */
    private suspend fun normalizeBuiltinVisibilityLocked() {
        if (serverCatalog.value.isEmpty()) return
        val hidden = disabledDao.getAll().map { it.name }.filter { it.startsWith("source:global:builtin_") }
        if (hidden.isEmpty()) return
        val current = serverCatalog.value.associateBy { it.key }
        for (category in DefaultCatalog.categories) for (item in category.items) {
            val from = "source:global:${builtinSourceId(category.key, item)}"
            if (from !in hidden) continue
            val names = localizedVariants(item).map(::normalizeProductName).toSet()
            val remote = current[category.key]?.items?.firstOrNull { candidate -> localizedVariants(candidate).any { normalizeProductName(it) in names } } ?: continue
            if (remote.sourceId.isBlank()) continue
            val to = "source:global:${remote.sourceId}"
            val state = prefs.snapshot()
            val old = catalogMutationDao.forList(pb.baseUrl, state.activeListId).firstOrNull { it.collection == "list_disabled_products" && catalogPayload(it)["name"]?.jsonPrimitive?.content == from }
            if (old != null) catalogMutationDao.upsert(old.copy(payload = buildJsonObject { put("name", to) }.toString(), revision = old.revision + 1, nextAttemptAt = 0, lastError = ""))
            else {
                persistCatalogMutationLocked("list_disabled_products", buildJsonObject { put("name", to) })
                persistCatalogMutationLocked("list_disabled_products", buildJsonObject { put("name", from) }, deleted = true)
            }
            disabledDao.deleteByName(from)
            disabledDao.insert(DisabledProductEntity(to))
        }
    }

    private fun builtinSourceId(key: String, item: LocalizedItem) = "builtin_" + UUID.nameUUIDFromBytes((key + "|" + canonicalKey(item)).toByteArray()).toString().replace("-", "")

    private suspend fun refreshCatalogStatusLocked() {
        if (!_sync.value.connected || _isGuest.value) {
            catalogPendingCount.value = 0
            catalogSyncError.value = null
            return
        }
        val state = prefs.snapshot()
        val pending = catalogMutationDao.forList(pb.baseUrl, state.activeListId).filter { it.revision > it.acknowledgedRevision }
        catalogPendingCount.value = pending.size
        catalogSyncError.value = pending.firstOrNull { it.lastError.startsWith("HTTP_") }?.lastError
            ?: if (!quantitySupported.value && itemDao.getAll().any { it.quantity.isNotBlank() }) "QUANTITY_UNSUPPORTED" else null
    }

    private suspend fun remapCatalogSourceLocked(oldId: String, remoteId: String) {
        categoryDao.getItems().filter { it.sourceId == oldId }.forEach { categoryDao.insertItem(it.copy(sourceId = remoteId)) }
        itemDao.getAll().filter { it.sourceId == oldId && it.sourceKind == "custom" }.forEach {
            val updated = it.edit { copy(sourceId = remoteId) }
            itemDao.upsert(updated)
            pushFieldUpdate(updated, mapOf("catalog_source_id" to remoteId))
        }
        val state = prefs.snapshot()
        val from = "source:custom:$oldId"
        val to = "source:custom:$remoteId"
        catalogMutationDao.forList(pb.baseUrl, state.activeListId).filter { it.collection == "list_disabled_products" && catalogPayload(it)["name"]?.jsonPrimitive?.content == from }.forEach {
            catalogMutationDao.upsert(it.copy(payload = buildJsonObject { put("name", to) }.toString(), revision = it.revision + 1, nextAttemptAt = 0))
        }
        if (disabledDao.getAll().any { it.name == from }) { disabledDao.deleteByName(from); disabledDao.insert(DisabledProductEntity(to)) }
    }

    /** Captured origin/token plus revision acknowledgements keep retries isolated. */
    private suspend fun flushCatalogMutations() {
        catalogFlushLock.withLock {
            val origin = pb.baseUrl
            val token = pb.token
            val state = prefs.snapshot()
            val listId = state.activeListId
            val remoteListId = _sync.value.recordId ?: return
            val connection = activeConnection
            if (!canSendWrites() || !isNetworkAvailable()) return
            val rows = catalogMutationDao.forList(origin, listId).filter { it.revision > it.acknowledgedRevision && it.nextAttemptAt <= now() }
            fun belongs(row: CatalogMutationEntity) = (row.remoteListId.isBlank() || row.remoteListId == remoteListId) &&
                (row.principalId.isBlank() || row.principalId == sessionUserId)
            fun current() = isActiveConnection(remoteListId, origin, connection) && canSendWrites() &&
                sessionUserId == state.auth.userId && isNetworkAvailable()
            val catalogSync = com.bor_devs.shoplist.data.sync.CatalogMutationSync(pb::catalogRequest, pb.json)
            suspend fun sendOne(row: CatalogMutationEntity): Boolean {
                if (!current()) return false
                if (!belongs(row)) {
                    catalogMutationDao.fail(origin, listId, row.entityId, row.revision, Long.MAX_VALUE, "HTTP_403")
                    listLock.withLock { refreshCatalogStatusLocked() }
                    return true
                }
                if (!row.deleted && row.remoteId.isBlank()) {
                    if (row.collection == "list_items") catalogCreates.reserve(1, pb.createWindowLimit)
                    else otherCreates.reserve(1, 20)
                    if (!current()) return false
                }
                try {
                    val id = catalogSync.sync(row, remoteListId, token)
                    listLock.withLock {
                        catalogMutationDao.acknowledge(origin, listId, row.entityId, id, remoteListId, row.revision)
                        if (isActiveConnection(remoteListId, origin, connection) && prefs.snapshot().activeListId == listId) {
                            if (row.collection == "list_items" && id != row.entityId) remapCatalogSourceLocked(row.entityId, id)
                            refreshCatalogStatusLocked()
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    val status = (e as? com.bor_devs.shoplist.data.remote.PbException)?.status ?: 0
                    val permanent = status in 400..499 && status !in setOf(401, 408, 429)
                    val delayMs = if (permanent) Long.MAX_VALUE else now() + minOf(300_000L, 1000L shl minOf(row.attempts, 8))
                    catalogMutationDao.fail(origin, listId, row.entityId, row.revision, delayMs, if (permanent) "HTTP_$status" else "PENDING")
                    listLock.withLock { if (pb.baseUrl == origin && prefs.snapshot().activeListId == listId) refreshCatalogStatusLocked() }
                    if (!permanent || row.collection == "list_categories") return false
                }
                return true
            }

            // New products may refer to a new category. Once its key has been
            // confirmed, the rest of a local catalog can use the batch API too.
            val (categories, remaining) = rows.partition { it.collection == "list_categories" }
            for (row in categories) if (!sendOne(row)) return
            val sent = mutableSetOf<String>()
            // New suggestions have stable ids and a unique key on the server.
            // A conflict or older server falls back to natural-key adoption.
            val fresh = rows.filter { it.collection == "list_items" && !it.deleted && it.acknowledgedRevision == 0L &&
                it.remoteId.isBlank() && belongs(it) }
            val limit = pb.createWindowLimit
            for (group in fresh.chunked(minOf(pb.createBatchSize, limit))) {
                if (group.size < 2) break
                catalogCreates.reserve(group.size, limit)
                createBatches.reserve(1, 3)
                if (!current()) return
                try {
                    pb.createCatalogBatch(remoteListId, group.map { it.entityId to catalogPayload(it) },
                        PocketBaseClient.Endpoint(origin, token))
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    val status = (e as? PbException)?.status ?: 0
                    if (status in setOf(400, 404, 405, 409, 413)) break
                    // A network failure might hide a committed batch. Do not
                    // send dozens of individual retries in the same pass.
                    val permanent = status in 400..499 && status !in setOf(401, 408, 429)
                    listLock.withLock {
                        database.withTransaction {
                            group.forEach { row ->
                                catalogMutationDao.fail(origin, listId, row.entityId, row.revision,
                                    if (permanent) Long.MAX_VALUE else now() + minOf(300_000L, 1000L shl minOf(row.attempts, 8)),
                                    if (permanent) "HTTP_$status" else "PENDING")
                            }
                        }
                        if (isActiveConnection(remoteListId, origin, connection)) {
                            refreshCatalogStatusLocked()
                            showSyncFailure(e)
                        }
                    }
                    return
                }
                listLock.withLock {
                    database.withTransaction {
                        group.forEach { row ->
                            catalogMutationDao.acknowledge(origin, listId, row.entityId, row.entityId, remoteListId, row.revision)
                            sent.add(row.entityId)
                        }
                    }
                    if (isActiveConnection(remoteListId, origin, connection)) refreshCatalogStatusLocked()
                }
            }
            for (row in remaining) if (row.entityId !in sent && !sendOne(row)) return
        }
    }

    // ---- Category actions ----

    fun addCategory(key: String, icon: String) = scope.launch { createCategory(key, icon) }

    fun removeCategory(key: String) = scope.launch { setCategoryHidden(key, true) }

    fun addCategoryItem(catKey: String, name: String) = scope.launch { createProduct(name, catKey, addToList = false) }

    fun removeCategoryItem(catKey: String, name: String) = scope.launch {
        val product = currentCategories()[catKey]?.items?.firstOrNull { localizedVariants(it).contains(name.trim().lowercase()) }
        if (product != null) setProductHidden(product, true)
    }

    private fun canonicalKey(item: LocalizedItem): String =
        item.en.ifBlank { item.es.ifBlank { item.ca } }.trim().lowercase()

    private fun localizedVariants(item: LocalizedItem): Set<String> =
        setOf(item.en, item.es, item.ca).filter { it.isNotBlank() }.map { it.trim().lowercase() }.toSet()

    /** Hiding a catalog suggestion never removes a current purchase. */
    fun deactivateProduct(item: LocalizedItem) = scope.launch { setProductHidden(item, true) }
    fun reactivateProduct(item: LocalizedItem) = scope.launch { setProductHidden(item, false) }

    /** Hide a category in this list without removing its purchases. */
    fun deactivateCategory(key: String) = scope.launch { setCategoryHidden(key, true) }
    fun reactivateCategory(key: String) = scope.launch { setCategoryHidden(key, false) }

    private suspend fun setCategoryHidden(key: String, hidden: Boolean) = productCommand {
        val state = prefs.snapshot()
        val existing = catalogMutationDao.forList(pb.baseUrl, state.activeListId).firstOrNull {
            it.collection == "list_disabled_categories" && catalogPayload(it)["key"]?.jsonPrimitive?.content == key
        }
        persistCatalogMutationLocked("list_disabled_categories", buildJsonObject { put("key", key) }, existing?.entityId, deleted = !hidden)
        _disabledCategories.update { if (hidden) it + key else it - key }
        launchPendingWrites()
        ProductCommandResult(savedStatus())
    }

    // ---- Multi-list switching ----

    /** Create a new local list and make it active (the "Nova llista" action). */
    fun createLocalList(name: String, emoji: String = "🛒") = scope.launch {
      listLock.withLock {
        val s = prefs.snapshot()
        goLocal()
        snapshotActiveItems(s)
        val id = "list_" + UUID.randomUUID()
        val display = name.trim().ifBlank { null }
        prefs.setLists(s.lists + SavedList(id, display, emoji, autoSync = false))
        prefs.setActiveListId(id)
        itemDao.clear()
        restoreListExtras(null)
        _listName.value = display; prefs.setListName(display)
        prefs.setSync(null, null)
        notifyWidgets()
      }
    }

    /** Make another saved list the active one, swapping items through the cache. */
    fun switchList(id: String, expectedListId: String? = null) = scope.launch {
      listLock.withLock {
        val s = prefs.snapshot()
        if (expectedListId != null && expectedListId != s.activeListId) return@launch
        if (id == s.activeListId) return@launch
        val target = s.lists.firstOrNull { it.id == id } ?: return@launch
        goLocal()
        val caches = snapshotActiveItems(s).toMutableMap()
        val targetItems = caches.remove(id) ?: emptyList()
        prefs.setListCaches(caches)
        prefs.setActiveListId(id)
        itemDao.replaceAll(targetItems.map { it.toEntity() })
        restoreListExtras(s.listExtras[id])
        _listName.value = target.name; prefs.setListName(target.name)
        restoreConnectionLocked(prefs.snapshot())
        notifyWidgets()
      }
    }

    private val directoryLock = Mutex()

    /** Permissions come from the server at the time the dialog is opened.
     * Neither a saved code nor the default role on an old client is proof. */
    suspend fun removalPlan(target: ListScope): RemovalPlan {
        val state = prefs.snapshot()
        val list = state.targetList(target) ?: throw PbException(409, "List changed")
        if (list.deviceOnly) return RemovalPlan(target, local = true, account = false, access = null)
        if (list.recordId.isNullOrBlank()) throw PbException(409, "Unresolved list")
        val user = target.userId ?: throw PbException(401, "Session missing")
        if (!isNetworkAvailable()) throw PbException(0, "Offline")
        val directory = authLock.withLock {
            checkSession(target)
            pb.listDirectory(user) ?: throw PbException(426, "Server upgrade required")
        }
        return listLock.withLock {
            val current = prefs.snapshot()
            val saved = current.targetList(target) ?: throw PbException(409, "List changed")
            if (saved.deviceOnly || current.auth.isLoggedIn != state.auth.isLoggedIn) throw PbException(409, "Session changed")
            val pendingItems = if (current.activeListId == saved.id) itemDao.getAll().any { it.dirty || it.id.startsWith("local_") }
                else current.listCaches[saved.id].orEmpty().any { it.dirty || it.id.startsWith("local_") }
            val pending = saved.pendingName || saved.pendingEmoji || pendingItems ||
                pendingDeleteDao.forList(list.recordId).isNotEmpty() ||
                catalogMutationDao.forList(current.serverUrl, saved.id).any { it.revision > it.acknowledgedRevision }
            RemovalPlan(target, false, current.auth.isLoggedIn, directory.lists.firstOrNull { it.id == list.recordId }, pending)
        }
    }

    private fun checkSession(target: ListScope) {
        if (target.server != pb.baseUrl || target.userId == null || target.userId != sessionUserId ||
            pb.token.isNullOrBlank() || _sessionExpired.value) throw PbException(401, "Session changed")
    }

    /** Serialize the server action with recovery. An older response can never
     * append a membership after the user has left it. */
    suspend fun deleteList(plan: RemovalPlan, everyone: Boolean) = directoryLock.withLock {
        val target = plan.target
        val before = prefs.snapshot()
        val list = before.targetList(target) ?: throw PbException(409, "List changed")
        if (everyone && !plan.canDeleteEveryone) throw PbException(403, "Administrator required")
        if (plan.local != list.deviceOnly || !plan.local && before.auth.isLoggedIn != plan.account)
            throw PbException(409, "List changed")
        if (!plan.local) {
            val remote = requireNotNull(list.recordId)
            val access = plan.access
            authLock.withLock {
                checkSession(target)
                if (access != null) {
                    check(access.id == remote)
                    pb.removeList(remote, requireNotNull(target.userId), access.membershipId, everyone)
                } else {
                    // A previously revoked link may leave an inaccessible copy.
                    // Never treat a server error or a renewed membership as a local deletion.
                    val dir = pb.listDirectory(requireNotNull(target.userId)) ?: throw PbException(426, "Upgrade required")
                    if (dir.lists.any { it.id == remote }) throw PbException(409, "Access changed")
                }
            }
        }
        withContext(NonCancellable) {
            listLock.withLock {
                val state = prefs.snapshot()
                val saved = state.targetList(target) ?: return@withLock
                val ids = if (plan.local) setOf(saved.id)
                    else removedListIds(state.lists, setOf(requireNotNull(saved.recordId)))
                removeSavedListsLocked(state, ids)
            }
        }
    }

    private suspend fun removeSavedListsLocked(s: Settings, ids: Set<String>) {
        val removed = s.lists.filter { it.id in ids }
        if (removed.isEmpty()) return
        val remaining = s.lists.filterNot { it.id in ids }.ifEmpty {
            listOf(SavedList("list_" + UUID.randomUUID(), autoSync = false))
        }
        val switching = s.activeListId in ids
        val next = remaining.firstOrNull { it.id == s.activeListId } ?: remaining.first()
        val codes = removed.mapNotNull { it.code }.toSet() - remaining.mapNotNull { it.code }.toSet()
        val history = s.syncHistory.filterNot { it.code in codes }
        if (switching) goLocal()
        database.withTransaction {
            for (list in removed) {
                catalogMutationDao.clearList(s.serverUrl, list.id)
                list.recordId?.takeIf { old -> !list.deviceOnly && remaining.none { !it.deviceOnly && it.recordId == old } }
                    ?.let { pendingDeleteDao.clearList(it) }
            }
            if (switching) itemDao.replaceAll(s.listCaches[next.id].orEmpty().map { it.toEntity() })
        }
        prefs.removeLists(s, ids, remaining, next, history)
        _sync.update { it.copy(syncHistory = history) }
        val remote = removed.filterNot { it.deviceOnly }.mapNotNull { it.recordId }.toSet()
        _invites.update { invites -> invites.filterNot { it.listId in remote } }
        if (switching) {
            _listName.value = next.name
            restoreListExtras(s.listExtras[next.id])
            restoreConnectionLocked(prefs.snapshot())
        }
        notifyWidgets()
    }

    /** Apply just the changed fields. A remote rename during emoji selection
     * should survive, even when the edited list isn't currently active. */
    suspend fun editList(target: ListScope, original: SavedList, name: String?, emoji: String) {
        val background = listLock.withLock {
            val state = prefs.snapshot()
            val old = state.targetList(target) ?: throw PbException(409, "List changed")
            if (old.role == "guest" || old.id != original.id) throw PbException(403, "Read only")
            val edited = old.edited(if (original.name == name) old.name else name,
                if (original.emoji == emoji) old.emoji else emoji)
            if (edited == old) return
            val active = old.id == state.activeListId
            prefs.updateListDetails(state.lists.map { if (it.id == old.id) edited else it }, edited.takeIf { active })
            if (active) {
                _listName.value = edited.name
                launchPendingWrites()
            }
            notifyWidgets()
            !active && (edited.pendingName || edited.pendingEmoji)
        }
        if (background) scheduleDetails(target)
    }

    private fun scheduleDetails(target: ListScope) {
        scope.launch {
            try {
                if (isNetworkAvailable()) pushMetadata(target, null)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // The durable per-list flags retry on reconnect or activation.
                Log.w(TAG, "List details pending")
            }
        }
    }

    /** Snapshot the current active items into the DataStore cache; returns the new map. */
    private suspend fun snapshotActiveItems(s: Settings): Map<String, List<CachedItem>> {
        val caches = s.listCaches.toMutableMap()
        caches[s.activeListId] = itemDao.getAll().map { it.toCached() }
        prefs.setListCaches(caches)
        prefs.setListExtras(s.listExtras + (s.activeListId to activeExtras()))
        return caches
    }

    private suspend fun activeExtras() = CachedListExtras(
        categories = categoryDao.getCategories(), items = categoryDao.getItems(),
        disabledProducts = disabledDao.getAll(), disabledCategories = _disabledCategories.value,
    )

    private suspend fun restoreListExtras(cached: CachedListExtras?) {
        val extras = cached ?: CachedListExtras()
        categoryDao.replaceAll(extras.categories, extras.items)
        disabledDao.replaceAll(extras.disabledProducts)
        _disabledCategories.value = extras.disabledCategories
        ensureLegacyCatalogMutationsLocked()
        restorePendingCatalogLocked()
    }

    /** Stop realtime/presence before changing which Room rows are active. */
    private suspend fun goLocal() {
        activeConnection = Any()
        stopGuest()
        connectJob?.cancel()
        realtime.stop(); realtimeJob?.cancel(); presenceJob?.cancel(); writeJob?.cancel(); retryWriteJob?.cancel(); promoteJob?.cancel()
        _activeUsers.value = emptyList()
        _refreshing.value = false
        itemQueue.clear()
        _sync.update { SyncState(syncHistory = it.syncHistory) }
        quantitySupported.value = true
        catalogPendingCount.value = 0
        catalogSyncError.value = null
    }

    /** Keep the active SavedList's metadata aligned with the current name/sync linkage. */
    private suspend fun upsertActiveListMeta() {
        val s = prefs.snapshot()
        val activeId = s.activeListId
        if (s.lists.none { it.id == activeId }) return
        val name = _listName.value
        val code = _sync.value.code
        val recordId = _sync.value.recordId
        prefs.setLists(s.lists.map {
            if (it.id == activeId) it.copy(name = name, code = code, recordId = recordId, isLocal = recordId == null) else it
        })
    }

    // ---- Sync / connect ----

    /** Always restore the active saved list, not a leftover single-list preference. */
    private suspend fun restoreConnectionLocked(s: Settings) {
        val list = s.activeList
        if (!pb.hasServer || list == null || list.deviceOnly) {
            if (s.syncCode != null || s.syncRecordId != null) prefs.setSync(null, null)
            return
        }
        if (s.syncCode != list.code || s.syncRecordId != list.recordId) prefs.setSync(list.code, list.recordId)
        when {
            list.role == "guest" -> list.code?.let { connectAsGuest(it, list.recordId) }
            !list.recordId.isNullOrBlank() -> {
                _sync.update { it.copy(code = list.code) }
                connectToList(list.recordId)
            }
            else -> restoreLegacyCodeLocked(s)
        }
    }

    private fun restoreLegacyCodeLocked(s: Settings) {
        val active = s.activeList ?: return
        if (active.deviceOnly || active.role == "guest" || !active.recordId.isNullOrBlank()) return
        val code = active.code?.takeIf { it.isNotBlank() } ?: return
        startBindingLocked(s, code)
    }

    /** Only the explicit confirmation in Sync and share can create a server list. */
    fun activateSync(expected: ListScope) = scope.launch {
        listLock.withLock {
            val current = prefs.snapshot()
            if (current.listScope != expected || current.activeList?.deviceOnly != true || _isGuest.value ||
                current.serverUrl != pb.baseUrl || !pb.hasServer || _sync.value.recordId != null) return@launch
            startBindingLocked(current, restoreCode = null)
        }
    }

    /** Keep purchases editable while waiting for the server. Never retry a create in the background. */
    private fun startBindingLocked(s: Settings, restoreCode: String?) {
        if (promoteJob?.isActive == true || !pb.hasServer) return
        val connection = activeConnection
        val origin = pb.baseUrl
        val name = _listName.value
        val creating = restoreCode == null
        _sync.update {
            if (creating) it.copy(activation = Activation.CREATING)
            else it.copy(code = restoreCode, transport = Transport.CONNECTING)
        }
        promoteJob = scope.launch {
            // A membership event can arrive before the create/join response.
            // Bind the existing local list before recovery can add a duplicate.
            directoryLock.withLock {
                try {
                    check(isNetworkAvailable() && ensureGuestSession()) { "Session unavailable" }
                    val principal = sessionUserId
                    val result = authLock.withLock {
                        if (connection !== activeConnection || origin != pb.baseUrl) return@launch
                        if (principal == null || principal != sessionUserId ||
                            s.auth.userId != null && s.auth.userId != principal) throw PbException(401, "Session changed")
                        if (restoreCode != null) pb.joinList(restoreCode, restore = true)
                        else pb.createList(name?.ifBlank { null } ?: "Shopping list")
                    }
                    check(result.id.isNotBlank())
                    listLock.withLock {
                        val current = prefs.snapshot()
                        if (connection !== activeConnection || current.activeListId != s.activeListId || origin != pb.baseUrl) return@launch
                        if (principal != sessionUserId) throw PbException(401, "Session changed")
                        val list = current.activeList ?: return@launch
                        if (result.removed) {
                            check(restoreCode != null && result.userId == principal && list.code == restoreCode && !list.deviceOnly)
                            withContext(NonCancellable) {
                                removeSavedListsLocked(current, removedListIds(current.lists, setOf(result.id)) + list.id)
                            }
                            return@launch
                        }
                        val code = result.inviteCode.ifBlank { restoreCode }
                        if (creating) prepareLocalCopyLocked(current, disconnecting = false)
                        val bound = list.copy(
                            code = code, recordId = result.id, isLocal = false, autoSync = true,
                            role = if (creating) "owner" else list.role, name = _listName.value,
                            pendingName = _listName.value != name || !creating && list.pendingName,
                            pendingEmoji = list.emoji != "🛒",
                        )
                        prefs.setListBinding(current.lists, bound)
                        _sync.update { it.copy(code = code, activation = Activation.IDLE) }
                        connectToList(result.id)
                        if (!code.isNullOrBlank()) addToHistory(code)
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    listLock.withLock {
                        if (connection !== activeConnection) return@launch
                        if (!creating) showSyncFailure(e)
                        else {
                            val failure = when {
                                !isNetworkAvailable() -> Activation.OFFLINE
                                _sessionExpired.value || (e as? PbException)?.status in listOf(401, 403) -> Activation.SIGN_IN
                                else -> Activation.FAILED
                            }
                            _sync.update { it.copy(activation = failure) }
                        }
                    }
                }
            }
        }
    }

    private suspend fun prepareLocalCopyLocked(s: Settings, disconnecting: Boolean) = database.withTransaction {
        val copy = localListCopy(itemDao.getAll(), activeExtras(), pb.baseUrl, s.activeListId, disconnecting)
        itemDao.replaceAll(copy.purchases)
        categoryDao.replaceAll(copy.extras.categories, copy.extras.items)
        disabledDao.replaceAll(copy.extras.disabledProducts)
        // A later restore of the original membership must not replay deletions
        // from the device copy the user explicitly disconnected.
        if (disconnecting) s.activeList?.recordId?.let { pendingDeleteDao.clearList(it) }
        catalogMutationDao.clearList(pb.baseUrl, s.activeListId)
        catalogMutationDao.upsertAll(copy.mutations)
    }

    /** Called only after explicit confirmation. The previous list, including
     * unsent edits and local catalog, stays in its own cache. */
    suspend fun joinByCode(code: String): Boolean = directoryLock.withLock { joinByCodeLocked(code) }

    private suspend fun joinByCodeLocked(code: String): Boolean {
        val source = prefs.snapshot().activeListId
        val origin = pb.baseUrl
        if (!ensureGuestSession() || origin != pb.baseUrl) return false
        val principal = sessionUserId
        val result = pb.joinList(code)
        return listLock.withLock {
            val s = prefs.snapshot()
            if (source != s.activeListId || origin != pb.baseUrl || principal != sessionUserId) return@withLock false
            val known = s.lists.firstOrNull { !it.deviceOnly && it.recordId == result.id }
            val pristine = source == "default" && _sync.value.recordId == null && _sync.value.code == null &&
                s.listName.isNullOrBlank() && itemDao.ids().isEmpty() && categoryDao.getItems().isEmpty() &&
                categoryDao.getCategories().isEmpty() && _disabledCategories.value.isEmpty() && disabledDao.getAll().isEmpty()
            val id = known?.id ?: if (pristine) source else "list_" + UUID.randomUUID()
            val name = if (known?.pendingName == true) known.name else result.name.takeUnless { it.isBlank() || it == "Shopping list" }
            val invite = result.inviteCode.ifBlank { code }
            val target = (known ?: SavedList(id, role = "admin")).copy(
                name = name, recordId = result.id, code = invite, isLocal = false, autoSync = true,
                role = if (known?.role == "owner") "owner" else "admin",
            )
            goLocal()
            if (source != id) {
                val caches = snapshotActiveItems(s)
                val targetRows = caches[id].orEmpty().map { it.toEntity() }
                prefs.setListCaches(caches - id)
                prefs.setActiveListId(id)
                itemDao.replaceAll(targetRows)
                restoreListExtras(s.listExtras[id])
            }
            prefs.setLists(if (s.lists.any { it.id == id }) s.lists.map { if (it.id == id) target else it } else s.lists + target)
            _listName.value = name
            prefs.setListName(name)
            setConnected(invite, result.id)
            addToHistory(invite)
            notifyWidgets()
            connectToList(result.id)
            true
        }
    }

    fun rotateCode() = scope.launch {
      listLock.withLock {
        val id = _sync.value.recordId ?: return@launch
        runCatching {
            val r = pb.rotateCode(id)
            _sync.update { it.copy(code = r.inviteCode) }
            prefs.setSync(r.inviteCode, id); addToHistory(r.inviteCode)
            upsertActiveListMeta()
        }
      }
    }

    // ---- Public link sharing ----
    /** Base server URL, used to build the public /s/<token> link. */
    fun serverBaseUrl(): String = pb.baseUrl

    /** Recheck the list and account captured by the dialog before making a request.
     * A switch on Wear OS can invalidate the dialog while it is still visible. */
    private suspend fun <T> manageList(
        expected: ListScope, ownerOnly: Boolean = false, action: suspend (String) -> T,
    ): T {
        val connection = listLock.withLock {
            val s = prefs.snapshot()
            val access = listSharing(s.activeList, s.serverUrl, _sync.value, _isGuest.value)
            if (s.listScope != expected || _sessionExpired.value || !access.canManageMembers || ownerOnly && !access.canManageLink)
                throw PbException(403, "List unavailable")
            activeConnection
        }
        val result = authLock.withLock {
            if (connection !== activeConnection || expected.server != pb.baseUrl || expected.userId != sessionUserId)
                throw PbException(403, "Session changed")
            action(requireNotNull(expected.recordId))
        }
        if (connection !== activeConnection || expected.userId != sessionUserId)
            throw PbException(403, "List changed")
        return result
    }

    suspend fun getShare(target: ListScope) = manageList(target, ownerOnly = true) { pb.getShare(it) }

    suspend fun setShare(target: ListScope, mode: String, rotate: Boolean = false): ShareResponse =
        manageList(target, ownerOnly = true) {
            pb.setShare(it, mode, rotate).also { result -> check(result.token.isNotBlank() && result.mode == mode) }
        }

    suspend fun revokeShare(target: ListScope) = manageList(target, ownerOnly = true) { pb.revokeShare(it) }

    suspend fun addAdmin(target: ListScope, email: String) = manageList(target) {
        pb.addAdmin(it, email.trim()).result()
    }

    suspend fun adminLink(target: ListScope) = manageList(target) {
        val token = pb.adminLink(it).token
        check(token.isNotBlank())
        "${target.server}/s/$token"
    }

    suspend fun listMembers(target: ListScope): List<MemberDto> = manageList(target) { id ->
        pb.listMembers(id).map { it.copy(avatarUrl = absolutize(it.avatarUrl)) }
    }

    suspend fun removeMember(target: ListScope, userId: String) = manageList(target) { pb.removeMember(it, userId) }

    private fun absolutize(url: String): String =
        if (url.isBlank() || url.startsWith("http")) url else "${pb.baseUrl}$url"

    // ---- Avatar ----

    suspend fun uploadAvatar(bytes: ByteArray, filename: String, mime: String) {
        val uid = sessionUserId ?: return
        runCatching {
            val rec = pb.uploadAvatar(uid, bytes, filename, mime)
            _avatarUrl.value = rec.avatar.takeIf { it.isNotBlank() }?.let { "${pb.baseUrl}/api/files/users/$uid/$it" }
        }
    }

    suspend fun setAvatarColor(color: String) {
        val uid = sessionUserId ?: return
        _avatarColor.value = color
        runCatching { pb.setAvatarColor(uid, color) }
    }

    // ---- Guest lists (opened via a share link) ----

    private fun guestToken(): String? = if (_isGuest.value) _sync.value.code else null

    private fun stopGuest() {
        guestJob?.cancel(); guestJob = null
        _isGuest.value = false
        _shareMode.value = ""
    }

    /**
     * Open a share/admin link while signed in. Admin tokens make a full member
     * (normal authenticated sync); share tokens make a guest list driven by the
     * mode-gated public endpoints.
     */
    fun openSharedLink(token: String) = scope.launch {
      listLock.withLock {
        val sourceListId = prefs.snapshot().activeListId
        val origin = pb.baseUrl
        if (!ensureGuestSession()) { setMsg("No server", MsgType.ERROR); return@launch }
        val r = runCatching { pb.joinByToken(token) }.getOrNull()
        if (r == null || r.listId.isBlank()) { setMsg("Error", MsgType.ERROR); return@launch }

        val s = prefs.snapshot()
        if (s.activeListId != sourceListId || pb.baseUrl != origin) return@launch
        goLocal()
        val caches = snapshotActiveItems(s)
        val existing = s.lists.firstOrNull { !it.deviceOnly && it.recordId == r.listId }
        val localId = existing?.id ?: ("list_" + UUID.randomUUID())
        val role = if (r.role == "admin") existing?.role?.takeIf { it == "owner" } ?: "admin" else "guest"
        val saved = SavedList(
            id = localId,
            name = r.name.ifBlank { null },
            emoji = existing?.emoji ?: "🛒",
            code = if (role == "guest") token else existing?.takeIf { it.role != "guest" }?.code,
            recordId = r.listId,
            isLocal = false,
            role = role,
        )
        prefs.setLists(if (existing != null) s.lists.map { if (it.id == localId) saved else it } else s.lists + saved)
        prefs.setActiveListId(localId)
        itemDao.replaceAll(if (role != "guest") caches[localId].orEmpty().map { it.toEntity() } else emptyList())
        restoreListExtras(if (role != "guest") prefs.snapshot().listExtras[localId] else null)
        _listName.value = saved.name; prefs.setListName(saved.name)

        if (role != "guest") {
            setConnected(saved.code, r.listId)
            connectToList(r.listId)
        } else {
            prefs.setSync(token, r.listId)
            connectAsGuest(token, r.listId)
        }
        notifyWidgets()
      }
    }

    /** Drive a guest list from the public token endpoints: poll the snapshot and
     *  map items read-only; writes go through the gated public endpoints. */
    private fun connectAsGuest(token: String, recordId: String?) {
        val connection = Any()
        activeConnection = connection
        val origin = pb.baseUrl
        connectJob?.cancel()
        realtime.stop(); realtimeJob?.cancel(); presenceJob?.cancel(); writeJob?.cancel(); retryWriteJob?.cancel(); promoteJob?.cancel()
        _activeUsers.value = emptyList()
        _sync.update { it.copy(connected = false, code = token, recordId = recordId, msg = "", msgType = MsgType.INFO,
            transport = Transport.CONNECTING, lastSync = 0) }
        _isGuest.value = true
        guestJob?.cancel()
        guestJob = scope.launch {
            foreground.collectLatest { visible ->
                if (!visible) return@collectLatest
                while (activeConnection === connection) {
                    readPublicList(token, origin, connection)
                    delay(if (_sync.value.transport == Transport.POLLING) 5_000L else 15_000L)
                }
            }
        }
    }

    private val guestRead = Mutex()
    private suspend fun readPublicList(token: String, origin: String, connection: Any) = guestRead.withLock {
        fun current() = activeConnection === connection && guestToken() == token && pb.baseUrl == origin
        if (!current()) return@withLock
        if (!isNetworkAvailable()) {
            _sync.update { it.copy(transport = Transport.OFFLINE) }
            return@withLock
        }
        try {
            val snap = pb.publicSnapshot(token)
            listLock.withLock update@{
                if (!current()) return@update
                _shareMode.value = snap.mode
                quantitySupported.value = snap.quantitySupported
                val name = snap.list.name.ifBlank { null }
                val state = prefs.snapshot()
                val saved = state.activeList ?: return@update
                val emoji = snap.list.emoji.ifBlank { saved.emoji }
                var changed = _listName.value != name || saved.name != name || saved.emoji != emoji
                if (changed) {
                    _listName.value = name
                    val next = saved.copy(name = name, emoji = emoji)
                    prefs.updateListDetails(state.lists.map { if (it.id == saved.id) next else it }, next)
                }
                itemDao.mergeAll(_sync.value.recordId.orEmpty()) { rows, _ ->
                    val old = rows.associateBy { it.id }
                    if (rows.size != snap.items.size) changed = true
                    snap.items.map { record ->
                        val prior = old[record.id]
                        val next = ItemEntity(record.id, record.name, record.checked, record.note,
                            record.category.ifBlank { "other" }, true, 0, prior?.updatedAt ?: now(), false,
                            record.addedBy, record.checkedBy, record.quantity)
                        if (prior == next) prior else {
                            changed = true
                            next.copy(updatedAt = now())
                        }
                    }
                }
                if (changed) notifyWidgets()
                _sync.update { it.copy(transport = Transport.POLLING, lastSync = now()) }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (current()) {
                showSyncFailure(e, retryWrite = false)
                if ((e as? PbException)?.status == 404) refreshDirectory()
            }
        }
    }

    fun disconnect(expected: ListScope) = scope.launch {
        listLock.withLock {
            if (prefs.snapshot().listScope != expected) return@launch
            disconnectLocked()
        }
    }

    private suspend fun disconnectLocked() {
        val s = prefs.snapshot()
        goLocal()
        val list = s.activeList ?: return
        if (!list.deviceOnly) prepareLocalCopyLocked(s, disconnecting = true)
        prefs.setListBinding(s.lists, list.copy(name = _listName.value, code = null, recordId = null,
            isLocal = true, autoSync = false, pendingEmoji = false, pendingName = false, role = "owner"))
        notifyWidgets()
    }

    private suspend fun setConnected(code: String?, recordId: String) {
        _sync.update { it.copy(connected = true, code = code, recordId = recordId, msg = "Connected", msgType = MsgType.SUCCESS) }
        prefs.setSync(code, recordId)
        upsertActiveListMeta()
    }

    private fun connectToList(recordId: String) {
        val connection = Any()
        val origin = pb.baseUrl
        activeConnection = connection
        stopGuest()
        connectJob?.cancel()
        realtimeJob?.cancel()
        presenceJob?.cancel()
        realtime.stop()
        val wake = Channel<Unit>(Channel.CONFLATED)
        requests = wake
        lastMetaUpdate = 0
        reading = false
        _refreshing.value = false
        _sync.update { it.copy(connected = true, recordId = recordId, lastSync = 0, accessDenied = false,
            activation = Activation.IDLE,
            transport = if (isNetworkAvailable()) Transport.CONNECTING else Transport.OFFLINE) }
        fun current() = isActiveConnection(recordId, origin, connection)
        connectJob = scope.launch {
            listLock.withLock {
                if (!current()) return@launch
                quantitySupported.value = prefs.snapshot().quantityCapabilities[origin] == true
                ensureLegacyCatalogMutationsLocked()
                restorePendingCatalogLocked()
            }
            var started = false
            var cursor = ""
            var failures = 0
            // Only this loop advances the cursor. Manual refresh, resume, SSE
            // reconnect and connectivity changes share one conflated channel.
            while (current()) {
                var interval = 60_000L
                if (!isNetworkAvailable()) {
                    _sync.update { it.copy(transport = Transport.OFFLINE) }
                } else try {
                    if (!started) {
                        if (!ensureGuestSession()) throw PbException(if (_sessionExpired.value) 401 else 0, "Session unavailable")
                        if (!current()) return@launch
                        startRealtime(recordId, connection, wake)
                        startPresence(recordId)
                        started = true
                        // Subscribe before reading to avoid missing a write in
                        // the handshake gap. REST must also work without SSE.
                        withTimeoutOrNull(600) { realtime.epoch.first { it > 0 } }
                        wake.tryReceive()
                    }
                    if (!current()) return@launch
                    cursor = fetchAndMerge(recordId, connection, cursor)
                    if (!current()) return@launch
                    val live = realtime.epoch.value > 0
                    _sync.update { it.copy(lastSync = now(), msg = "", msgType = MsgType.SUCCESS, accessDenied = false,
                        transport = if (!isNetworkAvailable()) Transport.OFFLINE else if (live) Transport.LIVE else Transport.POLLING) }
                    failures = 0
                    interval = if (live) 90_000L else 10_000L
                    itemQueue.flush()
                    launchPendingWrites()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (!current()) return@launch
                    if ((e as? PbException)?.status in listOf(403, 404)) {
                        _sync.update { it.copy(accessDenied = true) }
                        refreshDirectory()
                    }
                    showSyncFailure(e, retryWrite = false)
                    if ((e as? PbException)?.status == 401) {
                        confirmedToken = null
                        started = false
                    }
                    if (_sync.value.transport == Transport.RETRYING) interval = minOf(60_000L, 1500L shl minOf(failures++, 6))
                }
                if (!current()) return@launch
                _refreshing.value = false
                if (foreground.value) withTimeoutOrNull(interval) { wake.receive() }
                else wake.receive()
            }
        }
    }

    private fun showSyncFailure(e: Throwable, retryWrite: Boolean = true) {
        val status = (e as? PbException)?.status ?: 0
        val transport = when {
            !isNetworkAvailable() -> Transport.OFFLINE
            status == 0 || status >= 500 || status == 408 || status == 429 -> Transport.RETRYING
            else -> Transport.ERROR
        }
        _sync.update { it.copy(transport = transport, msgType = MsgType.ERROR) }
        if (retryWrite && transport == Transport.RETRYING && _sync.value.connected && retryWriteJob?.isActive != true) {
            val channel = requests
            retryWriteJob = scope.launch {
                delay(if (status == 429) 5_200L else 3_000L)
                if (foreground.value && requests === channel) channel.trySend(Unit)
            }
        }
        Log.w(TAG, "Sync pending ($status)")
    }

    private fun startRealtime(recordId: String, connection: Any, wake: Channel<Unit>) {
        realtimeJob?.cancel()
        realtimeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var catalogRefresh: Job? = null
            launch(start = CoroutineStart.UNDISPATCHED) {
                realtime.epoch.drop(1).collect { epoch ->
                    if (activeConnection !== connection) return@collect
                    if (epoch == 0L && _sync.value.transport == Transport.LIVE) {
                        _sync.update { it.copy(transport = if (isNetworkAvailable()) Transport.POLLING else Transport.OFFLINE) }
                    }
                    if (epoch > 0 || foreground.value) wake.trySend(Unit)
                }
            }
            // PocketBase emits a separate event for every row in a batch.
            // Combine a short burst into one Room transaction and one widget
            // refresh. Keep only the newest list metadata in the burst.
            val queue = Channel<RealtimeEvent>(256)
            launch(start = CoroutineStart.UNDISPATCHED) { realtime.events.collect { queue.send(it) } }
            for (event in queue) {
                if (activeConnection !== connection) break
                delay(25)
                val events = mutableListOf(event)
                while (events.size < 256) events.add(queue.tryReceive().getOrNull() ?: break)
                if (events.any { it.collection.startsWith("list_") && it.record["list"]?.jsonPrimitive?.contentOrNull == recordId }) {
                    catalogRefresh?.cancel()
                    catalogRefresh = launch { delay(180); wake.trySend(Unit) }
                }
                if (events.any { it.collection == "list_members" || it.collection == "shopping_lists" && it.action == "delete" }) refreshDirectory()
                val updates = events.filter { it.collection == "shopping_items" }
                val meta = events.lastOrNull { it.collection == "shopping_lists" }
                if (updates.isEmpty() && meta == null) continue
                try {
                    listLock.withLock {
                        if (activeConnection !== connection) return@withLock
                        if (updates.isNotEmpty()) {
                            val previous = items.value
                            val changed = database.withTransaction {
                                val deleted = itemDao.pendingDeleteIds(recordId).toSet()
                                updates.mapNotNull { handleItemEvent(recordId, it, deleted) }
                            }
                            if (changed.isNotEmpty()) maybeNotify(previous, changed)
                            if (changed.isNotEmpty() || updates.any { it.action == "delete" }) notifyWidgets()
                            _sync.update { it.copy(lastSync = now()) }
                        }
                        if (meta != null) {
                            val record = pb.json.decodeFromJsonElement(ListRecord.serializer(), meta.record)
                            if (record.id == recordId && meta.action == "update") applyMetadataLocked(record)
                            else wake.trySend(Unit)
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    wake.trySend(Unit)
                }
            }
        }
        realtime.start(recordId)
    }

    /** Manual / pull-to-refresh: re-pull the active list now. */
    fun refresh() = scope.launch {
        val token = guestToken()
        if (token != null) {
            _refreshing.value = true
            try { readPublicList(token, pb.baseUrl, activeConnection) }
            finally { _refreshing.value = false }
            return@launch
        }
        if (!pb.hasServer) return@launch
        if (_sync.value.recordId == null) {
            if (_sync.value.code != null) listLock.withLock { restoreLegacyCodeLocked(prefs.snapshot()) }
            return@launch
        }
        if (!isNetworkAvailable()) {
            _sync.update { it.copy(transport = Transport.OFFLINE) }
            return@launch
        }
        _refreshing.value = true
        if (catalogSyncError.value != null) launch { retryPendingCatalog() }
        itemQueue.flush()
        requests.trySend(Unit)
    }

    private suspend fun fetchAndMerge(id: String, connection: Any, cursor: String): String {
        val origin = pb.baseUrl
        val snapshot = listLock.withLock {
            if (!isActiveConnection(id, origin, connection)) return cursor
            pullDeletes.clear()
            reading = true
            itemDao.ids().toSet()
        }
        val changes = pb.getListChanges(id, cursor)
        listLock.withLock {
            if (!isActiveConnection(id, origin, connection)) return cursor
            reading = false
            applyMetadataLocked(changes.list, membershipSnapshot = changes.cursor.isNotEmpty())
            if (changes.full || changes.items.isNotEmpty() || changes.deleted.isNotEmpty()) {
                itemDao.mergeAll(id) { local, deletes ->
                    reconcileItemSnapshot(local, changes.items, deletes + changes.deleted + pullDeletes,
                        syncMeta::hasPendingWrite, now(), changes.full, snapshot)
                }
                notifyWidgets()
            }
            changes.catalog?.let { applyCatalogLocked(it) }
        }
        return changes.cursor
    }

    private suspend fun applyCatalogLocked(catalog: ListCatalog) {
        database.withTransaction {
            categoryDao.replaceAll(
                catalog.categories.map { CustomCategoryEntity(it.key, it.icon, it.name, it.id) },
                catalog.products.map { CustomItemEntity(categoryKey = it.categoryKey, name = it.name, sourceId = it.id) },
            )
            disabledDao.replaceAll(catalog.disabledProducts.map { DisabledProductEntity(it.name) })
            _disabledCategories.value = catalog.disabledCategories.map { it.key }.toSet()
            restorePendingCatalogLocked()
        }
    }

    private suspend fun applyMetadataLocked(record: ListRecord, membershipSnapshot: Boolean = false) {
        val version = SyncMeta.parsePbDate(record.updated)
        if (version < lastMetaUpdate) return
        lastMetaUpdate = version
        val listDataRef = record.data ?: JsonObject(emptyMap())
        val s = prefs.snapshot()
        val local = s.lists.firstOrNull { it.id == s.activeListId } ?: return
        val name = when {
            local.pendingName -> local.name
            "listName" in listDataRef -> listDataRef["listName"]?.jsonPrimitive?.contentOrNull
            record.name.isBlank() || record.name == "Shopping list" -> null
            else -> record.name
        }
        val remoteEmoji = listDataRef["emoji"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val emoji = if (local.pendingEmoji) local.emoji else remoteEmoji ?: local.emoji
        // The membership-filtered /sync response includes the code only for
        // the owner. SSE updates and legacy reads don't establish permissions.
        val role = when {
            !membershipSnapshot -> local.role
            record.inviteCode.isNotBlank() -> "owner"
            else -> "admin"
        }
        val code = if (role == "owner") record.inviteCode.ifBlank { _sync.value.code } else null
        if (_listName.value != name || s.listName != name) {
            _listName.value = name
            prefs.setListName(name)
        }
        if (code != _sync.value.code) _sync.update { it.copy(code = code) }
        val next = local.copy(name = name, emoji = emoji, recordId = record.id, isLocal = false, code = code, role = role,
            pendingEmoji = local.pendingEmoji || (remoteEmoji == null && emoji != "🛒"))
        if (local != next || s.syncCode != code || s.syncRecordId != record.id) prefs.setListBinding(s.lists, next)
    }

    private val metadataLock = Mutex()

    private suspend fun pushMetadata(background: ListScope?, connection: Any?): Unit = metadataLock.withLock {
        val (target, local) = listLock.withLock {
            if (background == null && (activeConnection !== connection || !canSendWrites())) return
            val state = prefs.snapshot()
            val target = background ?: state.listScope
            val list = state.targetList(target) ?: return
            if (list.deviceOnly || list.role == "guest" || list.recordId.isNullOrBlank()) return
            if (!list.pendingName && !list.pendingEmoji) return
            target to list
        }
        val result = authLock.withLock {
            checkSession(target)
            pb.editListDetails(requireNotNull(local.recordId), buildJsonObject {
                if (local.pendingName) put("name", local.name.orEmpty())
                if (local.pendingEmoji) put("emoji", local.emoji)
            })
        }
        listLock.withLock {
            val s = prefs.snapshot()
            if (s.targetList(target) == null) return
            prefs.setLists(s.lists.map {
                if (it.id != local.id) it else it.copy(
                    pendingName = it.pendingName && (!local.pendingName || local.name != it.name),
                    pendingEmoji = it.pendingEmoji && (!local.pendingEmoji || local.emoji != it.emoji),
                )
            })
            if (s.activeListId == local.id) applyMetadataLocked(result)
        }
    }

    private suspend fun pushPending(recordId: String) {
        val origin = pb.baseUrl
        val connection = activeConnection
        fun current() = isActiveConnection(recordId, origin, connection) && canSendWrites()
        val offline = listLock.withLock {
            if (!current() || !isNetworkAvailable()) return
            val creating = syncMeta.pendingCreates.mapNotNull(::stableItemId).toSet()
            for (row in pendingDeleteDao.forList(recordId)) {
                if (row.id !in creating && !itemQueue.has("shopping_items", row.id)) itemQueue.enqueueDelete("shopping_items", row.id)
            }
            val creates = mutableListOf<ItemEntity>()
            for (item in itemDao.getAll()) {
                if (!canSyncQuantity(item.quantity, quantitySupported.value)) {
                    catalogSyncError.value = "QUANTITY_UNSUPPORTED"
                } else if (item.id.startsWith("local_")) {
                    if (syncMeta.pendingCreates.add(item.id)) creates.add(item)
                } else if (item.dirty && item.id !in batchIds && !itemQueue.has("shopping_items", item.id)) {
                    itemQueue.enqueueUpdate("shopping_items", item.id, item.pendingPatch())
                }
            }
            creates
        }
        if (offline.isEmpty()) return
        fun body(item: ItemEntity) = createBody(recordId, item.name, item.category, item.checked, item.note,
            item.inList, item.id, item.quantity, item.sourceId, item.sourceKind, item.sourceCategory)
        suspend fun confirm(item: ItemEntity, record: ItemRecord) {
            check(record.externalId == item.id && record.list == recordId)
            listLock.withLock { if (current()) swapTempId(item.id, record) }
        }
        try {
            val limit = pb.createWindowLimit
            for (group in offline.chunked(minOf(pb.createBatchSize, limit))) {
                shoppingCreates.reserve(group.size, limit)
                if (group.size > 1) createBatches.reserve(1, 3)
                if (!current() || !isNetworkAvailable()) return
                if (group.size > 1) {
                    val results = try { pb.batchCreateItems(group.map(::body)) }
                    catch (e: PbException) {
                        if (e.status !in listOf(400, 404, 405, 409, 413)) throw e
                        null // older servers without batch support
                    }
                    if (results != null) {
                        check(results.size == group.size)
                        listLock.withLock {
                            if (!current()) return
                            database.withTransaction {
                                results.forEachIndexed { index, record ->
                                    check(record.externalId == group[index].id && record.list == recordId)
                                    swapTempId(group[index].id, record)
                                }
                            }
                        }
                        continue
                    }
                }
                for (item in group) {
                    if (!current()) return
                    try { confirm(item, pb.createItem(body(item))) }
                    catch (e: PbException) {
                        // A previous response may have been lost. The stable
                        // id allows recovery without a second purchase.
                        val id = stableItemId(item.id)
                        if (id == null || e.status !in listOf(400, 409)) throw e
                        val prior = pb.getItem(id)
                        if (!current() || prior.externalId != item.id || prior.list != recordId) throw e
                        confirm(item, prior)
                    }
                }
            }
        } finally {
            offline.forEach { syncMeta.pendingCreates.remove(it.id) }
        }
    }

    private suspend fun handleItemEvent(recordId: String, e: RealtimeEvent, deleted: Set<String>): ShopItem? {
        val record = pb.json.decodeFromJsonElement(ItemRecord.serializer(), e.record)
        if (record.list != recordId) return null
        if (e.action == "delete") {
            if (reading) pullDeletes.add(record.id)
            itemDao.deleteById(record.id)
            return null
        }
        if (record.id in deleted) return null
        if (record.externalId.startsWith("local_") && itemDao.getById(record.externalId) != null) {
            swapTempId(record.externalId, record)
            return null
        }
        val local = itemDao.getById(record.id)
        val next = mergeItemRecord(record, local, syncMeta.hasPendingWrite(record.id), now())
        if (local == next) return null
        itemDao.upsert(next)
        return if (local?.dirty != true) next.toDomain() else null
    }

    private fun maybeNotify(prev: List<ShopItem>, changed: List<ShopItem>) {
        val s = settingsCache ?: return
        notifications.notifyChanges(prev, changed, s.notifyOnAdd, s.notifyOnCheck)
    }

    private fun notifyWidgets() {
        WidgetUpdater.updateAll(context)
    }

    // ---- Presence ----

    private fun startPresence(recordId: String) {
        presenceJob?.cancel()
        val connection = activeConnection
        presenceJob = scope.launch {
            var last = 0L
            foreground.collectLatest { visible ->
                if (!visible) return@collectLatest
                while (activeConnection === connection) {
                    val uid = sessionUserId
                    if (uid != null && isNetworkAvailable() && now() - last > 10_000) {
                        try {
                            val users = pb.presence(recordId, uid, _sync.value.code)
                            if (activeConnection !== connection) return@collectLatest
                            last = now()
                            _activeUsers.value = users.filter { it.id != uid }.map { PresenceUser(it.id, it.username, it.lastActiveAt) }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                        }
                    }
                    delay(40_000)
                }
            }
        }
    }

    // ---- Auth ----

    suspend fun claimAccount(email: String, password: String) =
        ensureGuestSession() && signIn { pb.claimAccount(email, password) }

    suspend fun login(email: String, password: String) = signIn { pb.authWithPassword(email, password) }

    /** Register a new account directly (the require_account wall). */
    suspend fun register(email: String, password: String) = signIn { pb.register(email, password) }

    /** Recheck a linked list with the new credentials. A local list remains local. */
    private suspend fun signIn(request: suspend () -> AuthResponse): Boolean {
        val origin = pb.baseUrl
        val auth = try {
            authLock.withLock {
                if (origin != pb.baseUrl || !pb.hasServer) return false
                request()
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return false
        }
        listLock.withLock {
            authLock.withLock {
                if (origin != pb.baseUrl) return false
                // Publishing the new account disposes the login form and its
                // coroutine. Finish the local commit before releasing the locks.
                withContext(NonCancellable) {
                    goLocal()
                    persistAuth(auth)
                    _invites.value = emptyList()
                    restoreConnectionLocked(prefs.snapshot())
                    scope.launch { reconcileAccountLists(); refreshInvites() }
                }
            }
        }
        return true
    }

    /** Read one account snapshot. Old servers still support additive recovery,
     * but cannot authoritatively remove anything. */
    suspend fun reconcileAccountLists(): List<DirectoryList> = directoryLock.withLock {
        val uid = sessionUserId ?: return emptyList()
        val origin = pb.baseUrl
        if (origin.isBlank() || _sessionExpired.value || !isNetworkAvailable()) return emptyList()
        val before = prefs.snapshot()
        val directory = try {
            pb.listDirectory(uid) ?: ListDirectory(uid, pb.getMyListMemberships(uid).mapNotNull { m ->
                val list = m.expand?.list ?: return@mapNotNull null
                DirectoryList(list.id, m.id, if (m.role == "owner") "owner" else "admin",
                    list.data?.get("listName")?.jsonPrimitive?.contentOrNull ?: list.name.takeUnless { it == "Shopping list" }.orEmpty(),
                    list.data?.get("emoji")?.jsonPrimitive?.contentOrNull.orEmpty())
            }, emptyList())
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return emptyList()
        }
        listLock.withLock {
            if (sessionUserId != uid || pb.baseUrl != origin) return emptyList()
            lastMembershipRead = now()
            val old = prefs.snapshot()
            if (old.auth.userId != uid || old.serverUrl != origin) return emptyList()
            val removed = directory.removed.toSet()
            val ids = removedListIds(old.lists, removed).intersect(removedListIds(before.lists, removed))
            if (ids.isNotEmpty()) withContext(NonCancellable) { removeSavedListsLocked(old, ids) }
            val s = if (ids.isEmpty()) old else prefs.snapshot()
            val updated = mergeDirectory(s.lists, s.activeListId, directory, s.auth.isLoggedIn) { "list_" + UUID.randomUUID() }
            if (updated != s.lists) {
                val next = updated.firstOrNull { it.id == s.activeListId }
                if (next != null && next != s.activeList && !next.deviceOnly) {
                    prefs.setListBinding(updated, next)
                    if (s.activeList?.role == "guest" && next.role != "guest") {
                        goLocal()
                        restoreConnectionLocked(prefs.snapshot())
                    } else if (_sync.value.recordId == next.recordId && _sync.value.code != next.code) {
                        _sync.update { it.copy(code = next.code) }
                    }
                } else prefs.setLists(updated)
            }
            updated.filter { it.id != s.activeListId && (it.pendingName || it.pendingEmoji) &&
                !it.deviceOnly && directory.lists.any { entry -> entry.id == it.recordId && entry.role != "guest" } }
                .forEach { scheduleDetails(ListScope(origin, uid, it.id, it.recordId)) }
        }
        directory.lists.filter { it.role != "guest" }
    }

    private fun needsDirectory(): Boolean = settingsCache?.let { state ->
        state.auth.isLoggedIn || state.lists.any { !it.deviceOnly }
    } == true

    private fun refreshDirectory() {
        if (pb.hasServer && sessionUserId != null && !_sessionExpired.value) scope.launch { reconcileAccountLists() }
    }

    suspend fun refreshInvites() {
        val uid = sessionUserId ?: return
        val origin = pb.baseUrl
        val invitations = runCatching { pb.listInvites() }.getOrNull() ?: return
        if (uid == sessionUserId && origin == pb.baseUrl) _invites.value = invitations
    }

    fun acceptInvite(id: String) = scope.launch {
        if (runCatching { pb.acceptInvite(id) }.isFailure) { setMsg("Error", MsgType.ERROR); return@launch }
        _invites.update { list -> list.filterNot { it.id == id } }
        reconcileAccountLists()
    }

    fun declineInvite(id: String) = scope.launch {
        if (runCatching { pb.declineInvite(id) }.isFailure) { setMsg("Error", MsgType.ERROR); return@launch }
        _invites.update { list -> list.filterNot { it.id == id } }
    }

    suspend fun recoverLists(): Int {
        val members = reconcileAccountLists()
        val first = members.firstOrNull() ?: return 0
        val target = prefs.snapshot().lists.firstOrNull { !it.deviceOnly && it.recordId == first.id }
        if (target != null) switchList(target.id)
        return members.size
    }

    fun logout(keepLocal: Boolean) = scope.launch {
        listLock.withLock {
            authLock.withLock {
                disconnectLocked()
                prefs.clearAuth()
                pb.setToken(null)
                sessionUserId = null
                confirmedToken = null
                _sessionExpired.value = false
                _invites.value = emptyList()
                _avatarUrl.value = null
                _avatarColor.value = null
                if (!keepLocal) { itemDao.clear(); _listName.value = null; prefs.setListName(null) }
            }
        }
        ensureGuestSession()
    }

    fun setUsername(name: String) = scope.launch {
        val uid = sessionUserId ?: return@launch
        runCatching { pb.request("PATCH", "/api/collections/users/records/$uid", buildJsonObject { put("display_name", name) }) }
        val s = settingsCache
        prefs.setAuth(pb.token, uid, s?.auth?.email, name, if (s?.auth?.isLoggedIn == true) "account" else "guest", "users")
    }

    suspend fun isUsernameAvailable(name: String): Boolean = runCatching {
        pb.request("GET", "/api/collections/users/records?perPage=1&filter=" + java.net.URLEncoder.encode("display_name = \"$name\"", "UTF-8"))
        true // membership-scoped list rules hide others; treat as available (server enforces uniqueness if configured)
    }.getOrDefault(true)

    // ---- Local list management / backup ----

    fun resetLocal() = scope.launch {
      listLock.withLock {
        itemDao.clear()
        categoryDao.getCategories().forEach { categoryDao.deleteCategory(it.key) }
        _listName.value = null; prefs.setListName(null)
        disconnectLocked()
      }
    }

    suspend fun exportJson(): String {
        val its = itemDao.getAll().map { it.toDomain() }
        return pb.json.encodeToString(
            BackupData.serializer(),
            BackupData(
                listName = _listName.value,
                items = its.map { BackupItem(it.id, it.name, it.checked, it.note, it.category, it.inList, it.quantity) },
            ),
        )
    }

    suspend fun importJson(text: String): Boolean = listLock.withLock { runCatching {
        val backup = pb.json.decodeFromString(BackupData.serializer(), text)
        _listName.value = backup.listName; prefs.setListName(backup.listName)
        itemDao.replaceAll(backup.items.map {
            ItemEntity(
                // Backups carry content, not ids owned by a different list/server.
                id = "local_" + UUID.randomUUID(),
                name = it.name, checked = it.checked, note = it.note,
                category = it.category, inList = it.inList, serverUpdated = 0, updatedAt = now(), dirty = false, quantity = it.quantity,
            )
        })
        true
    }.getOrDefault(false) }

    // ---- Server configuration ----

    suspend fun testServer(url: String): Boolean = pb.health(url)

    suspend fun applyServer(url: String) {
      listLock.withLock {
        val clean = url.trim().trimEnd('/')
        authLock.withLock {
            if (clean != pb.baseUrl && pb.baseUrl.isNotBlank()) detachServer()
            pb.setBaseUrl(clean)
            val state = prefs.snapshot()
            serverCatalog.value = state.catalogSnapshots[clean].orEmpty()
            quantitySupported.value = !_sync.value.connected || state.quantityCapabilities[clean] == true
            if (clean.isNotBlank()) database.withTransaction {
                state.lists.filter { it.deviceOnly }.forEach { list ->
                    val rows = catalogMutationDao.forList("", list.id).filter { it.remoteListId.isBlank() }
                    if (rows.isNotEmpty()) {
                        catalogMutationDao.clearList(clean, list.id)
                        catalogMutationDao.upsertAll(rows.map { it.copy(origin = clean, principalId = "") })
                        catalogMutationDao.clearList("", list.id)
                    }
                }
            }
            prefs.setServerUrl(clean)
            prefs.setWizardDone(true)
        }
        if (clean.isNotBlank()) {
            scope.launch { if (clean == pb.baseUrl) loadCatalog() }
            scope.launch { if (clean == pb.baseUrl) ensureGuestSession() }
        }
      }
    }

    suspend fun useLocalMode() {
      listLock.withLock {
        authLock.withLock {
            if (pb.hasServer) detachServer()
            prefs.setServerUrl("")
            pb.setBaseUrl("")
            prefs.setWizardDone(true)
        }
      }
    }

    /** Preserve the lists as local copies without sending another host's ids or token. */
    private suspend fun detachServer() {
        goLocal()
        val state = prefs.snapshot()
        val names = serverCatalog.value.flatMap { it.items }.associate { it.sourceId to canonicalKey(it) }
        val caches = mutableMapOf<String, List<CachedItem>>()
        val extras = mutableMapOf<String, CachedListExtras>()
        database.withTransaction {
            pendingDeleteDao.clear()
            for (list in state.lists) {
                val active = list.id == state.activeListId
                val purchases = if (active) itemDao.getAll() else state.listCaches[list.id].orEmpty().map { it.toEntity() }
                val catalog = if (active) activeExtras() else state.listExtras[list.id] ?: CachedListExtras()
                val copy = localListCopy(purchases, catalog, "", list.id, disconnecting = true, previousGlobalNames = names)
                catalogMutationDao.clearList(pb.baseUrl, list.id)
                catalogMutationDao.clearList("", list.id)
                catalogMutationDao.upsertAll(copy.mutations)
                if (active) {
                    itemDao.replaceAll(copy.purchases)
                    categoryDao.replaceAll(copy.extras.categories, copy.extras.items)
                    disabledDao.replaceAll(copy.extras.disabledProducts)
                } else {
                    caches[list.id] = copy.purchases.map { it.toCached() }
                    extras[list.id] = copy.extras
                }
            }
        }
        prefs.detachServer(state.lists, caches, extras)
        pb.setToken(null)
        confirmedToken = null
        _sessionExpired.value = false
        sessionUserId = null
        _sync.update { it.copy(syncHistory = emptyList()) }
        quantitySupported.value = true
        serverCatalog.value = emptyList()
        _invites.value = emptyList()
        _avatarUrl.value = null
        _avatarColor.value = null
    }

    // ---- Helpers ----

    private fun pushFieldUpdate(item: ItemEntity, body: Map<String, Any?>) {
        if (item.id.startsWith("local_") || item.id in batchIds || body.isEmpty()) return
        if (!canSyncQuantity(item.quantity, quantitySupported.value)) { catalogSyncError.value = "QUANTITY_UNSUPPORTED"; return }
        if (canSendWrites() && isNetworkAvailable()) itemQueue.enqueueUpdate("shopping_items", item.id, body)
    }

    /** Caller holds listLock. Missing local data alone is never permission
     * to delete an item, e.g. after a list switch during a slow response. */
    private suspend fun swapTempId(tempId: String, record: ItemRecord) {
        if (_sync.value.recordId != record.list || _isGuest.value || record.externalId != tempId) return
        if (record.id in itemDao.pendingDeleteIds(record.list)) {
            itemQueue.enqueueDelete("shopping_items", record.id)
            return
        }
        val merged = database.withTransaction {
            val temp = itemDao.getById(tempId) ?: return@withTransaction null
            val existing = itemDao.getById(record.id)
            itemDao.deleteById(tempId)
            if (existing != null) return@withTransaction null
            reconcileCreatedItem(temp, record).also { itemDao.upsert(it) }
        }
        if (merged != null && merged.dirty) pushFieldUpdate(merged, merged.pendingPatch())
    }

    private suspend fun addToHistory(code: String) {
        val entry = SyncHistoryItem(code, _listName.value, now())
        val history = (listOf(entry) + _sync.value.syncHistory.filterNot { it.code == code }).take(5)
        _sync.update { it.copy(syncHistory = history) }
        prefs.setSyncHistory(history)
    }

    private fun setMsg(msg: String, type: MsgType) {
        _sync.update { it.copy(msg = msg, msgType = type) }
    }

    private fun now() = System.currentTimeMillis()

    private fun isActiveConnection(recordId: String, origin: String, connection: Any): Boolean =
        activeConnection === connection && _sync.value.recordId == recordId && !_isGuest.value && pb.baseUrl == origin

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun parseBoolConfig(el: kotlinx.serialization.json.JsonElement): Boolean {
        val prim = (el as? kotlinx.serialization.json.JsonPrimitive) ?: return false
        prim.booleanOrNull?.let { return it }
        return prim.content.equals("true", ignoreCase = true) || prim.content == "1"
    }

    private fun ItemEntity.toCached() = CachedItem(id, name, checked, note, category, inList, serverUpdated, updatedAt, dirty, addedBy, checkedBy, quantity, sourceId, sourceKind, sourceCategory, pendingFields, externalId)
    private fun CachedItem.toEntity() = ItemEntity(id, name, checked, note, category, inList, serverUpdated, updatedAt, dirty, addedBy, checkedBy, quantity, sourceId, sourceKind, sourceCategory, pendingFields, externalId)

    /** This user's display name for public-link attribution ("" → server uses "External"). */
    private fun myName(): String = settingsCache?.auth?.username?.takeIf { it.isNotBlank() } ?: ""

    private fun createBody(recordId: String, name: String, category: String, checked: Boolean, note: String, inList: Boolean, externalId: String, quantity: String = "", sourceId: String = "", sourceKind: String = "", sourceCategory: String = ""): JsonObject =
        buildJsonObject {
            stableItemId(externalId)?.let { put("id", it) }
            put("list", recordId); put("name", name); put("category", category)
            put("checked", checked); put("note", note); put("in_list", inList); put("external_id", externalId)
            if (quantitySupported.value) put("quantity", quantity); put("catalog_source_id", sourceId); put("catalog_source_kind", sourceKind); put("catalog_source_category", sourceCategory)
        }

    private fun mapToJson(map: Map<String, Any?>): JsonObject = buildJsonObject {
        map.forEach { (k, v) ->
            when (v) {
                is Boolean -> put(k, v)
                is Number -> put(k, v)
                is String -> put(k, v)
                null -> put(k, JsonNull)
                else -> put(k, v.toString())
            }
        }
    }

    private fun buildCategories(
        server: List<Category>,
        customCats: List<CustomCategoryEntity>,
        customItems: List<CustomItemEntity>,
    ): Map<String, Category> {
        val base = server.ifEmpty { DefaultCatalog.categories }
        val map = LinkedHashMap<String, Category>()
        base.forEach { category ->
            map[category.key] = category.copy(items = category.items.map { item ->
                item.copy(sourceId = item.sourceId.ifBlank { builtinSourceId(category.key, item) }, sourceCategory = category.key)
            })
        }
        customCats.forEach { cc -> if (!map.containsKey(cc.key)) map[cc.key] = Category(cc.key, cc.icon, emptyList(), displayName = cc.displayName.ifBlank { null }) }
        customItems.forEach { ci ->
            map[ci.categoryKey]?.let { cat ->
                map[ci.categoryKey] = cat.copy(items = cat.items + LocalizedItem(ci.name, ci.name, ci.name, ci.sourceId, "custom", ci.categoryKey))
            }
        }
        return map
    }

    @kotlinx.serialization.Serializable
    private data class BackupData(val listName: String?, val items: List<BackupItem>)

    @kotlinx.serialization.Serializable
    private data class BackupItem(
        val id: String, val name: String, val checked: Boolean,
        val note: String, val category: String, val inList: Boolean, val quantity: String = "",
    )

    companion object { private const val TAG = "ShopRepository" }
}
