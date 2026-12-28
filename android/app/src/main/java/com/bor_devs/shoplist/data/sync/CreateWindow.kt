package com.bor_devs.shoplist.data.sync

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * PocketBase limits both the batch endpoint and the rows created inside
 * each batch (see configureListBatches), even across concurrent uploads.
 * Wait outside the list lock so shopping and switching lists stay responsive.
 */
internal class CreateWindow(
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val windowMs: Long = 5_200L,
) {
    private val lock = Mutex()
    private val batches = ArrayDeque<Pair<Long, Int>>()

    suspend fun reserve(count: Int, limit: Int) = lock.withLock {
        require(count in 1..limit)
        while (true) {
            val time = now()
            while (batches.isNotEmpty() && batches.first().first <= time) batches.removeFirst()
            if (count + batches.sumOf { it.second } <= limit) {
                batches.addLast(time + windowMs to count)
                break
            }
            pause(batches.first().first - time)
        }
    }
}
