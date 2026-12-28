package com.bor_devs.shoplist

import com.bor_devs.shoplist.data.sync.CreateWindow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CreateWindowTest {
    @Test fun anInitialUploadOf313PurchasesFitsTheServerWindows() = runBlocking {
        var time = 0L
        val window = CreateWindow({ time }, { time += it })
        val sent = listOf(100, 100, 100, 13).map { window.reserve(it, 120); time }
        assertEquals(listOf(0L, 5200L, 10400L, 10400L), sent)
    }

    @Test fun staggeredEditsAndLegacyLimitsWaitOnlyForTheNecessaryRows() = runBlocking {
        var time = 0L
        val window = CreateWindow({ time }, { time += it })
        window.reserve(15, 20)
        time += 2000
        window.reserve(5, 20)
        assertEquals(2000L, time)
        window.reserve(15, 20)
        assertEquals(5200L, time)
        window.reserve(1, 20)
        assertEquals(7200L, time)
    }

    @Test fun theFourthBatchAcrossBothCollectionsWaitsForTheSharedEndpoint() = runBlocking {
        var time = 0L
        val window = CreateWindow({ time }, { time += it }, windowMs = 1100L)
        val sent = List(4) { window.reserve(1, 3); time }
        assertEquals(listOf(0L, 0L, 0L, 1100L), sent)
    }
}
