package com.bor_devs.shoplist.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ItemDao {
    @Query("SELECT * FROM items")
    fun observeAll(): Flow<List<ItemEntity>>

    @Query("SELECT * FROM items")
    suspend fun getAll(): List<ItemEntity>

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun getById(id: String): ItemEntity?

    // An editor or undo button can outlive the optimistic local id.
    @Query("SELECT * FROM items WHERE id = :id OR (externalId = :id AND :id LIKE 'local_%') LIMIT 1")
    suspend fun getByHandle(id: String): ItemEntity?

    @Query("SELECT id FROM items")
    suspend fun ids(): List<String>

    @Upsert
    suspend fun upsert(item: ItemEntity)

    @Upsert
    suspend fun upsertAll(items: List<ItemEntity>)

    @Query("DELETE FROM items WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM items WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM items")
    suspend fun clear()

    /** Atomically replace the entire item set (no empty-list flicker). */
    @Transaction
    suspend fun replaceAll(items: List<ItemEntity>) {
        clear()
        upsertAll(items)
    }

    /** Read and merge under one transaction so UI edits cannot be overwritten. */
    @Transaction
    suspend fun mergeAll(listId: String, transform: (List<ItemEntity>, Set<String>) -> List<ItemEntity>) {
        val current = getAll()
        val byId = current.associateBy { it.id }
        val next = transform(current, pendingDeleteIds(listId).toSet())
        val removed = byId.keys - next.map { it.id }.toSet()
        val changed = next.filter { byId[it.id] != it }
        removed.chunked(500).forEach { deleteByIds(it) }
        if (changed.isNotEmpty()) upsertAll(changed)
    }

    @Query("SELECT id FROM pending_item_deletes WHERE listId = :listId")
    suspend fun pendingDeleteIds(listId: String): List<String>

    @Transaction
    suspend fun updateById(id: String, transform: (ItemEntity) -> ItemEntity): ItemEntity? {
        val current = getById(id) ?: return null
        return transform(current).also { upsert(it) }
    }

    /** Replace the whole set of server-backed items, preserving local-only ids. */
    @Query("DELETE FROM items WHERE id NOT LIKE 'local_%'")
    suspend fun clearServerItems()
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM custom_categories")
    fun observeCategories(): Flow<List<CustomCategoryEntity>>

    @Query("SELECT * FROM custom_items")
    fun observeItems(): Flow<List<CustomItemEntity>>

    @Query("SELECT * FROM custom_categories")
    suspend fun getCategories(): List<CustomCategoryEntity>

    @Query("SELECT * FROM custom_items")
    suspend fun getItems(): List<CustomItemEntity>

    @Query("DELETE FROM custom_categories")
    suspend fun clearCategories()

    @Query("DELETE FROM custom_items")
    suspend fun clearItems()

    @Transaction
    suspend fun replaceAll(categories: List<CustomCategoryEntity>, items: List<CustomItemEntity>) {
        clearItems()
        clearCategories()
        categories.forEach { upsertCategory(it) }
        items.forEach { insertItem(it) }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCategory(cat: CustomCategoryEntity)

    @Query("DELETE FROM custom_categories WHERE key = :key")
    suspend fun deleteCategory(key: String)

    @Upsert
    suspend fun insertItem(item: CustomItemEntity)

    @Query("SELECT * FROM custom_items WHERE categoryKey = :key AND name = :name LIMIT 1")
    suspend fun findItem(key: String, name: String): CustomItemEntity?

    @Query("DELETE FROM custom_items WHERE sourceId = :id OR (:remoteId != '' AND sourceId = :remoteId)")
    suspend fun deleteBySource(id: String, remoteId: String)

    @Delete
    suspend fun deleteItem(item: CustomItemEntity)

    @Query("DELETE FROM custom_items WHERE categoryKey = :key AND name = :name")
    suspend fun deleteItemByName(key: String, name: String)
}

@Dao
interface DisabledDao {
    @Query("SELECT * FROM disabled_products")
    fun observe(): Flow<List<DisabledProductEntity>>

    @Query("SELECT * FROM disabled_products")
    suspend fun getAll(): List<DisabledProductEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: DisabledProductEntity)

    @Query("DELETE FROM disabled_products WHERE name = :name")
    suspend fun deleteByName(name: String)

    @Query("DELETE FROM disabled_products")
    suspend fun clear()

    @Transaction
    suspend fun replaceAll(items: List<DisabledProductEntity>) {
        clear()
        items.forEach { insert(it) }
    }
}

@Dao
interface PendingItemDeleteDao {
    @Query("SELECT count(*) FROM pending_item_deletes WHERE listId = :listId")
    fun observeCount(listId: String): Flow<Int>

    @Query("SELECT * FROM pending_item_deletes WHERE listId = :listId")
    suspend fun forList(listId: String): List<PendingItemDeleteEntity>

    @Upsert
    suspend fun upsert(item: PendingItemDeleteEntity)

    @Query("DELETE FROM items WHERE id = :id")
    suspend fun deleteLocalItem(id: String)

    @Transaction
    suspend fun enqueueAndDelete(item: PendingItemDeleteEntity) {
        upsert(item)
        deleteLocalItem(item.id)
    }

    @Query("DELETE FROM pending_item_deletes WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM pending_item_deletes WHERE listId = :listId")
    suspend fun clearList(listId: String)

    @Query("DELETE FROM pending_item_deletes")
    suspend fun clear()
}

@Dao
interface CatalogMutationDao {
    @Query("DELETE FROM catalog_mutations WHERE origin = :origin AND localListId = :listId")
    suspend fun clearList(origin: String, listId: String)

    @Upsert
    suspend fun upsertAll(rows: List<CatalogMutationEntity>)

    @Query("SELECT * FROM catalog_mutations WHERE origin = :origin AND localListId = :listId")
    suspend fun forList(origin: String, listId: String): List<CatalogMutationEntity>

    @Query("SELECT * FROM catalog_mutations WHERE origin = :origin AND localListId = :listId AND entityId = :id LIMIT 1")
    suspend fun get(origin: String, listId: String, id: String): CatalogMutationEntity?

    @Upsert
    suspend fun upsert(row: CatalogMutationEntity)

    @Query("UPDATE catalog_mutations SET remoteId = :remoteId, remoteListId = :remoteListId, acknowledgedRevision = :sentRevision, attempts = 0, nextAttemptAt = 0, lastError = '' WHERE origin = :origin AND localListId = :listId AND entityId = :id")
    suspend fun acknowledge(origin: String, listId: String, id: String, remoteId: String, remoteListId: String, sentRevision: Long)

    @Query("UPDATE catalog_mutations SET attempts = attempts + 1, nextAttemptAt = :nextAttemptAt, lastError = :error WHERE origin = :origin AND localListId = :listId AND entityId = :id AND revision = :revision")
    suspend fun fail(origin: String, listId: String, id: String, revision: Long, nextAttemptAt: Long, error: String)

    @Query("DELETE FROM catalog_mutations WHERE origin = :origin AND localListId = :listId AND entityId = :id")
    suspend fun delete(origin: String, listId: String, id: String)

    @Query("UPDATE catalog_mutations SET nextAttemptAt = 0, lastError = '' WHERE origin = :origin AND localListId = :listId")
    suspend fun retry(origin: String, listId: String)
}
