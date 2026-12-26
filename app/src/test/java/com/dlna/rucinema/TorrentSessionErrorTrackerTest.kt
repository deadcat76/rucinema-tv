package com.dlna.rucinema

import com.dlna.rucinema.torrent.OPENING_HASH_FAILURE_LIMIT
import com.dlna.rucinema.torrent.TorrentSessionErrorTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentSessionErrorTrackerTest {

    @Test
    fun fourOpeningHashFailuresTriggerLimitAndIgnoreOutOfRangePieces() {
        val tracker = TorrentSessionErrorTracker<String>()
        val gen = tracker.activate(handle = "handle-1", openingPieces = 10..15, saveDirName = "stream_aaa")

        repeat(OPENING_HASH_FAILURE_LIMIT - 1) { step ->
            assertTrue(tracker.onHashFailed("handle-1", isAlertHandleValid = true, pieceIndex = 10 + step))
            val snap = tracker.snapshot(gen)
            assertTrue(snap.isActive)
            assertEquals(step + 1, snap.openingHashFailures)
            assertFalse(snap.openingHashLimitExceeded)
        }

        // Pieces outside the opening window must not count toward startup abort.
        assertFalse(tracker.onHashFailed("handle-1", isAlertHandleValid = true, pieceIndex = 9))
        assertFalse(tracker.onHashFailed("handle-1", isAlertHandleValid = true, pieceIndex = 16))
        assertEquals(OPENING_HASH_FAILURE_LIMIT - 1, tracker.snapshot(gen).openingHashFailures)

        // 4th opening failure crosses the threshold.
        assertTrue(tracker.onHashFailed("handle-1", isAlertHandleValid = true, pieceIndex = 15))
        val exceeded = tracker.snapshot(gen)
        assertEquals(OPENING_HASH_FAILURE_LIMIT, exceeded.openingHashFailures)
        assertTrue(exceeded.openingHashLimitExceeded)
    }

    @Test
    fun switchingSessionResetsCounterAndRejectsDelayedAlertsFromOldSession() {
        val tracker = TorrentSessionErrorTracker<String>()
        val gen1 = tracker.activate(handle = "handle-old", openingPieces = 0..4, saveDirName = "stream_old")

        repeat(3) {
            assertTrue(tracker.onHashFailed("handle-old", isAlertHandleValid = true, pieceIndex = 1))
        }
        assertEquals(3, tracker.snapshot(gen1).openingHashFailures)

        // Switch to a new file or torrent session.
        val gen2 = tracker.activate(handle = "handle-new", openingPieces = 0..4, saveDirName = "stream_new")
        assertFalse(tracker.snapshot(gen1).isActive)

        val fresh = tracker.snapshot(gen2)
        assertTrue(fresh.isActive)
        assertEquals(0, fresh.openingHashFailures)
        assertNull(fresh.fatalFileError)
        assertFalse(fresh.openingHashLimitExceeded)

        // Delayed alerts from the old handle (invalidated or still valid) must be ignored.
        assertFalse(tracker.onHashFailed("handle-old", isAlertHandleValid = false, pieceIndex = 0))
        assertFalse(tracker.onHashFailed("handle-old", isAlertHandleValid = true, pieceIndex = 0))
        assertFalse(
            tracker.onFileError(
                alertHandle = "handle-old",
                isAlertHandleValid = false,
                errorMessage = "No space left on device",
                filename = "/cache/torrent_stream_cache/stream_old/movie.mkv"
            )
        )
        assertFalse(
            tracker.onFileError(
                alertHandle = "handle-old",
                isAlertHandleValid = true,
                errorMessage = "I/O error",
                filename = "/cache/torrent_stream_cache/stream_old/movie.mkv"
            )
        )

        val afterStaleAlerts = tracker.snapshot(gen2)
        assertEquals(0, afterStaleAlerts.openingHashFailures)
        assertNull(afterStaleAlerts.fatalFileError)
        assertFalse(afterStaleAlerts.openingHashLimitExceeded)
    }

    @Test
    fun cacheRotationIgnoresAlertsDuringAndAfterRotationAndAcceptsActiveGenerationErrors() {
        val tracker = TorrentSessionErrorTracker<String>()
        val genBefore = tracker.activate(handle = "handle-pre-rotate", openingPieces = 0..3, saveDirName = "stream_111")

        // Deactivate before removing old handle during cache rotation.
        tracker.deactivate()
        assertFalse(tracker.snapshot(genBefore).isActive)
        assertFalse(
            tracker.onFileError(
                alertHandle = "handle-pre-rotate",
                isAlertHandleValid = true,
                errorMessage = "Read-only file system",
                filename = "/data/cache/torrent_stream_cache/stream_111/ep1.mkv"
            )
        )
        assertFalse(tracker.onHashFailed("handle-pre-rotate", isAlertHandleValid = true, pieceIndex = 1))

        // Activate post-rotation generation.
        val genAfter = tracker.activate(handle = "handle-post-rotate", openingPieces = 0..3, saveDirName = "stream_222")

        // Late alert referencing old directory or old handle must not abort post-rotation stream.
        assertFalse(
            tracker.onFileError(
                alertHandle = "handle-pre-rotate",
                isAlertHandleValid = true,
                errorMessage = "Deleted file",
                filename = "/data/cache/torrent_stream_cache/stream_111/ep1.mkv"
            )
        )
        assertFalse(
            tracker.onFileError(
                alertHandle = "handle-post-rotate",
                isAlertHandleValid = true,
                errorMessage = "Stale folder error",
                filename = "C:\\cache\\torrent_stream_cache\\stream_111\\ep1.mkv"
            )
        )
        assertNull(tracker.snapshot(genAfter).fatalFileError)

        // Genuine error for the active handle and folder is recorded.
        assertTrue(
            tracker.onFileError(
                alertHandle = "handle-post-rotate",
                isAlertHandleValid = true,
                errorMessage = "No space left on device",
                filename = "/data/cache/torrent_stream_cache/stream_222/ep1.mkv"
            )
        )
        val snap = tracker.snapshot(genAfter)
        assertNotNull(snap.fatalFileError)
        assertTrue(snap.fatalFileError!!.contains("No space left on device"))
    }

    @Test
    fun resetOpeningHashFailuresOnlyAffectsCurrentGeneration() {
        val tracker = TorrentSessionErrorTracker<String>()
        val gen1 = tracker.activate(handle = "h1", openingPieces = 2..5, saveDirName = "stream_1")
        assertTrue(tracker.onHashFailed("h1", isAlertHandleValid = true, pieceIndex = 2))
        assertTrue(tracker.onHashFailed("h1", isAlertHandleValid = true, pieceIndex = 3))
        assertEquals(2, tracker.snapshot(gen1).openingHashFailures)

        assertTrue(tracker.resetOpeningHashFailures(gen1))
        assertEquals(0, tracker.snapshot(gen1).openingHashFailures)

        val gen2 = tracker.activate(handle = "h2", openingPieces = 2..5, saveDirName = "stream_2")
        assertTrue(tracker.onHashFailed("h2", isAlertHandleValid = true, pieceIndex = 4))
        assertFalse(tracker.resetOpeningHashFailures(gen1))
        assertEquals(1, tracker.snapshot(gen2).openingHashFailures)
    }

    @Test
    fun nullOrInvalidHandlesAndFallbackErrorMessageAreHandledSafely() {
        val tracker = TorrentSessionErrorTracker<String>()
        val gen = tracker.activate(handle = "h1", openingPieces = 0..2, saveDirName = "stream_1")

        assertFalse(tracker.onFileError(null, isAlertHandleValid = true, errorMessage = "err"))
        assertFalse(tracker.onFileError("h1", isAlertHandleValid = false, errorMessage = "err"))
        assertFalse(tracker.onHashFailed(null, isAlertHandleValid = true, pieceIndex = 0))
        assertFalse(tracker.onHashFailed("h1", isAlertHandleValid = false, pieceIndex = 0))

        assertTrue(tracker.onFileError("h1", isAlertHandleValid = true, errorMessage = null, filename = "movie.mkv"))
        val snap = tracker.snapshot(gen)
        assertTrue(snap.fatalFileError!!.contains("проверьте свободную память"))
    }
}
