package com.bor_devs.shoplist.wear

import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Keep the DataItem well under 100 KB, including UTF-8 accents/emoji and map
 * overhead. Play services reuses the same asset when only the active rows change.
 * Both parts belong to a single DataItem so a directory can never race its rows.
 */
internal object WearTransfer {
    const val ROW_BYTES = 56 * 1024
    const val DIRECTORY_BYTES = 4 * 1024

    fun compress(bytes: ByteArray): ByteArray = ByteArrayOutputStream().use { buffer ->
        GZIPOutputStream(buffer).use { it.write(bytes) }
        buffer.toByteArray()
    }

    fun decompress(stream: InputStream): String = GZIPInputStream(stream).bufferedReader().use { it.readText() }

    private fun DataMap.putPayload(key: String, assetKey: String, text: String, limit: Int) {
        val bytes = text.toByteArray()
        if (bytes.size <= limit) putString(key, text)
        else putAsset(assetKey, Asset.createFromBytes(compress(bytes)))
    }

    /** One encoder per phone bridge. While shopping, only active products
     * change. Reuse the other lists without re-serializing or gzipping them. */
    class Encoder {
        private var directory: WearDirectory? = null
        private var encodedDirectory: DataMap? = null

        fun encode(snapshot: WearSnapshot): PutDataRequest = dataMap(snapshot).asPutDataRequest().setUrgent()

        fun dataMap(snapshot: WearSnapshot): PutDataMapRequest {
            if (directory != snapshot.directory) {
                encodedDirectory = snapshot.directory?.let {
                    DataMap().apply {
                        putPayload(WearPaths.KEY_DIRECTORY, WearPaths.KEY_DIRECTORY_ASSET,
                            WearPaths.json.encodeToString(it), DIRECTORY_BYTES)
                    }
                }
                directory = snapshot.directory
            }
            return PutDataMapRequest.create(WearPaths.LIST).apply {
                with(dataMap) {
                    putString(WearPaths.KEY_LIST_ID, snapshot.listId)
                    putString(WearPaths.KEY_LIST_NAME, snapshot.listName)
                    putBoolean(WearPaths.KEY_CAN_CHECK, snapshot.canCheck)
                    putLong(WearPaths.KEY_TS, snapshot.timestamp)
                    putBoolean(WearPaths.KEY_WAITING, snapshot.waiting)
                    putBoolean(WearPaths.KEY_SERVER_UNAVAILABLE, snapshot.serverUnavailable)
                    putPayload(WearPaths.KEY_ITEMS, WearPaths.KEY_ITEMS_ASSET,
                        WearPaths.json.encodeToString(snapshot.items), ROW_BYTES)
                    encodedDirectory?.let { putAll(it) }
                }
            }
        }
    }

    suspend fun decode(map: DataMap, source: String?, read: suspend (Asset) -> String): WearSnapshot? {
        suspend fun text(key: String, assetKey: String): String? =
            map.getString(key) ?: map.getAsset(assetKey)?.let { read(it) }
        val items = text(WearPaths.KEY_ITEMS, WearPaths.KEY_ITEMS_ASSET) ?: return null
        val directory = text(WearPaths.KEY_DIRECTORY, WearPaths.KEY_DIRECTORY_ASSET)
        return parse(map.getString(WearPaths.KEY_LIST_NAME, "Haul"), items, map.getString(WearPaths.KEY_LIST_ID, ""),
            map.getLong(WearPaths.KEY_TS), source, map.getBoolean(WearPaths.KEY_CAN_CHECK, true),
            directory, map.getBoolean(WearPaths.KEY_WAITING), map.getBoolean(WearPaths.KEY_SERVER_UNAVAILABLE))
    }

    fun parse(name: String, items: String, id: String, timestamp: Long, source: String?, canCheck: Boolean,
              directory: String? = null, waiting: Boolean = false, serverUnavailable: Boolean = false): WearSnapshot? = runCatching {
        WearSnapshot(name, WearPaths.json.decodeFromString<List<WItem>>(items), id, timestamp, source, canCheck,
            directory?.let { WearPaths.json.decodeFromString<WearDirectory>(it) }, waiting, serverUnavailable)
            .takeIf { it.isValid() }
    }.getOrNull()
}
