package com.dlna.rucinema

import com.dlna.rucinema.torrent.ownedTorrentHandle
import com.dlna.rucinema.torrent.resolveTorrServer
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamOwnershipTest {
    @Test
    fun cancelledEpisodeAndRotationCannotRemoveSuccessorWithSameHash() {
        data class Handle(val hash: String, val path: String)
        val old = Handle("same", "/cache/stream_old")
        val next = old.copy(path = "/cache/stream_next")
        val owner = File(old.path)
        assertSame(old, ownedTorrentHandle(owner, old) { it.path })
        assertNull(ownedTorrentHandle(owner, next) { it.path })
        assertNull(ownedTorrentHandle(owner, next) { error("invalid handle") })
        assertNull(ownedTorrentHandle(null, next) { it.path })
    }

    @Test
    fun lateSuccessAndFailureCannotPublishAfterReplacementOrStop() = runTest {
        val lock = Any()
        for (fail in listOf(false, true)) {
            for (stop in listOf(false, true)) {
                val gate = CompletableDeferred<Unit>()
                var owner: Job? = null
                val output = mutableListOf<Result<String>>()
                val old = launch {
                    resolveTorrServer(lock, { owner }, {
                        gate.await()
                        if (fail) throw IOException("offline")
                        "stale"
                    }) { output.add(it) }
                }
                owner = old
                testScheduler.runCurrent()
                owner = if (stop) null else launch {
                    resolveTorrServer(lock, { owner }, { "current" }) { output.add(it) }
                }
                gate.complete(Unit)
                testScheduler.advanceUntilIdle()
                assertEquals(if (stop) emptyList() else listOf("current"), output.map { it.getOrThrow() })
            }
        }
    }

    @Test
    fun cancellationIsNotAConnectionErrorButActiveFailureIs() = runTest {
        val output = mutableListOf<Result<String>>()
        var owner: Job? = null
        owner = launch {
            resolveTorrServer<String>(Any(), { owner }, { throw CancellationException() }) { output.add(it) }
        }
        testScheduler.advanceUntilIdle()
        assertTrue(owner.isCancelled)
        assertTrue(output.isEmpty())
        owner = launch {
            resolveTorrServer<String>(Any(), { owner }, { throw IOException("offline") }) { output.add(it) }
        }
        testScheduler.advanceUntilIdle()
        assertEquals("offline", output.single().exceptionOrNull()?.message)
    }
}
