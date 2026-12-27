package com.bor_devs.shoplist.wear

import android.content.Context
import com.google.android.gms.wearable.Wearable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** The repository serializes publications, but never holds its list lock during I/O. */
@Singleton
class WearBridge @Inject constructor(@ApplicationContext private val context: Context) {
    private val encoder = WearTransfer.Encoder()
    private var sent: WearSnapshot? = null
    private var timestamp = 0L

    suspend fun pushSnapshot(snapshot: WearSnapshot, force: Boolean) {
        if (!force && snapshot == sent) return
        timestamp = maxOf(timestamp + 1, System.currentTimeMillis())
        sent = try {
            withTimeoutOrNull(8_000) {
                val request = encoder.encode(snapshot.copy(timestamp = timestamp))
                Wearable.getDataClient(context).putDataItem(request).await()
                snapshot
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A phone without Play services must still work entirely locally.
            null
        }
    }
}
