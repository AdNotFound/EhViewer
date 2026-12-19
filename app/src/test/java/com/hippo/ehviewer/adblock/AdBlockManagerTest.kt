package com.hippo.ehviewer.adblock

import android.content.Context
import android.content.ContextWrapper
import com.hippo.ehviewer.AppConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.PrintStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class AdBlockManagerTest {
    private class FakeContext(private val targetDir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = targetDir
    }

    companion object {
        private lateinit var tempDir: File

        @BeforeClass
        @JvmStatic
        fun beforeClass() {
            tempDir = Files.createTempDirectory("adblock_unit_test").toFile()
            AppConfig.initialize(FakeContext(tempDir))
        }
    }

    @Before
    fun setUp() {
        awaitSaveCompletion()
        AdBlockManager.clear()
        awaitSaveCompletion()
    }

    @After
    fun tearDown() {
        awaitSaveCompletion()
        AdBlockManager.clear()
        awaitSaveCompletion()
    }

    private fun awaitSaveCompletion() {
        val field = AdBlockManager::class.java.getDeclaredField("isSaving").apply { isAccessible = true }
        val saving = field.get(AdBlockManager) as AtomicBoolean
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (saving.get() && System.nanoTime() < deadline) {
            Thread.sleep(10)
        }
        assertFalse("Save did not finish", saving.get())
    }

    @Test
    fun testSaveFailureStopsRetryingAndNextMutationPersistsChanges() {
        awaitSaveCompletion()
        val file = File(AppConfig.getFilesDir("adblock"), "ad_blocked_hashes.txt")
        val tempFile = File(file.parentFile, "${file.name}.tmp")
        assertTrue(tempFile.mkdir()) // A directory cannot be opened as the temporary output file.
        val firstFailure = CountDownLatch(1)
        val repeatedFailure = CountDownLatch(1)
        val failures = AtomicInteger()
        val originalErr = System.err
        val capturedErr = object : PrintStream(ByteArrayOutputStream()) {
            override fun println(value: Any?) {
                if (value is FileNotFoundException) {
                    if (failures.incrementAndGet() == 1) firstFailure.countDown() else repeatedFailure.countDown()
                }
                super.println(value)
            }
        }
        val firstHash = 0x1111222233334444L
        val secondHash = 0x5555666677778888L
        try {
            System.setErr(capturedErr)
            AdBlockManager.addHash(firstHash)
            assertTrue("Expected an output file failure", firstFailure.await(5, TimeUnit.SECONDS))
            assertFalse("A failed write was retried without another mutation", repeatedFailure.await(250, TimeUnit.MILLISECONDS))
            awaitSaveCompletion()
            assertTrue(AdBlockManager.isBlocked(firstHash))
            assertTrue(tempFile.delete())
            AdBlockManager.addHash(secondHash)
            awaitSaveCompletion()
            assertEquals(setOf(firstHash, secondHash), file.readLines().map { it.toLong() }.toSet())
        } finally {
            tempFile.delete()
            System.setErr(originalErr)
            capturedErr.close()
        }
    }

    @Test
    fun testSaveFailureRetriesForMutationThatArrivesDuringWrite() {
        awaitSaveCompletion()
        val file = File(AppConfig.getFilesDir("adblock"), "ad_blocked_hashes.txt")
        val tempFile = File(file.parentFile, "${file.name}.tmp")
        assertTrue(tempFile.mkdir())
        val firstFailure = CountDownLatch(1)
        val secondFailure = CountDownLatch(1)
        val failures = AtomicInteger()
        val mutationAdded = AtomicBoolean(false)
        val originalErr = System.err
        val capturedErr = object : PrintStream(ByteArrayOutputStream()) {
            override fun println(value: Any?) {
                if (value is FileNotFoundException) {
                    when (failures.incrementAndGet()) {
                        1 -> {
                            firstFailure.countDown()
                            if (mutationAdded.compareAndSet(false, true)) {
                                AdBlockManager.addHash(0x5555666677778888L)
                            }
                        }

                        2 -> secondFailure.countDown()
                    }
                }
                super.println(value)
            }
        }
        val firstHash = 0x1111222233334444L
        val secondHash = 0x5555666677778888L
        val thirdHash = 0x9999AAAABBBBCCCCUL.toLong()
        try {
            System.setErr(capturedErr)
            AdBlockManager.addHash(firstHash)
            assertTrue(firstFailure.await(5, TimeUnit.SECONDS))
            assertTrue("A mutation during a failed write should get one retry", secondFailure.await(5, TimeUnit.SECONDS))
            awaitSaveCompletion()
            assertFalse("The same failed version retried repeatedly", failures.get() > 2)
            assertTrue(tempFile.delete())
            AdBlockManager.addHash(thirdHash)
            awaitSaveCompletion()
            assertEquals(setOf(firstHash, secondHash, thirdHash), file.readLines().map { it.toLong() }.toSet())
        } finally {
            tempFile.delete()
            System.setErr(originalErr)
            capturedErr.close()
        }
    }

    @Test
    fun testEmptyAndClear() {
        assertTrue(AdBlockManager.isEmpty())
        val hash = 0x123456789ABCDEF0L
        AdBlockManager.addHash(hash)
        assertFalse(AdBlockManager.isEmpty())
        AdBlockManager.clear()
        assertTrue(AdBlockManager.isEmpty())
    }

    @Test
    fun testIgnoreZeroHash() {
        AdBlockManager.addHash(0L)
        assertTrue(AdBlockManager.isEmpty())
        assertFalse(AdBlockManager.isBlocked(0L))
        AdBlockManager.unblock(0L)
        assertTrue(AdBlockManager.isEmpty())
    }

    @Test
    fun testIgnoreLowEntropyHashes() {
        val lowBitHashes = listOf(1L, 0x3L, 0x7L, -1L, -1L xor 0x7L)
        for (hash in lowBitHashes) {
            assertFalse("Low-entropy hash $hash should not be added", AdBlockManager.addHash(hash))
            assertFalse("Low-entropy hash $hash should not be blocked", AdBlockManager.isBlocked(hash))
        }
        assertTrue(AdBlockManager.isEmpty())

        // Boundary informative hashes (4 bits and 60 bits) are accepted,
        // while low-entropy queries within Hamming distance 2 still do not match.
        val minValid = 0xFL
        val maxValid = -1L xor 0xFL
        assertTrue(AdBlockManager.addHash(minValid))
        assertTrue(AdBlockManager.addHash(maxValid))
        assertTrue(AdBlockManager.isBlocked(minValid))
        assertTrue(AdBlockManager.isBlocked(maxValid))
        assertFalse(AdBlockManager.isBlocked(0x3L))
        assertFalse(AdBlockManager.isBlocked(-1L xor 0x3L))
    }

    @Test
    fun testExactMatch() {
        val hash = 0x21B2C3D4E5F60718L
        AdBlockManager.addHash(hash)
        assertTrue(AdBlockManager.isBlocked(hash))
        assertFalse(AdBlockManager.isBlocked(0x1122334455667788L))
    }

    @Test
    fun testHammingDistance1And2() {
        val base = 0x1111222233334444L
        AdBlockManager.addHash(base)

        // Hamming distance 1: flipped bit 4
        val dist1 = base xor (1L shl 4)
        assertTrue(AdBlockManager.isBlocked(dist1))

        // Hamming distance 2 within the same 16-bit chunk
        val dist2SameChunk = base xor (3L shl 2)
        assertTrue(AdBlockManager.isBlocked(dist2SameChunk))

        // Hamming distance 2 across different 16-bit chunks (bit 2 in chunk 0 and bit 20 in chunk 1)
        val dist2DiffChunk = base xor (1L shl 2) xor (1L shl 20)
        assertTrue(AdBlockManager.isBlocked(dist2DiffChunk))
    }

    @Test
    fun testHammingDistance3Accepted() {
        val base = 0x1111222233334444L
        AdBlockManager.addHash(base)

        // Hamming distance 3 within the same 16-bit chunk
        val dist3SameChunk = base xor 0b111L
        assertTrue(AdBlockManager.isBlocked(dist3SameChunk))

        // Hamming distance 3 across 3 distinct chunks (4th chunk still exact-matches)
        val dist3DiffChunks = base xor (1L shl 1) xor (1L shl 17) xor (1L shl 33)
        assertTrue(AdBlockManager.isBlocked(dist3DiffChunks))
    }

    @Test
    fun testHammingDistance4Rejected() {
        val base = 0x1111222233334444L
        AdBlockManager.addHash(base)

        // Hamming distance 4 within the same chunk (candidate found via other chunks, rejected by threshold)
        val dist4SameChunk = base xor 0b1111L
        assertFalse(AdBlockManager.isBlocked(dist4SameChunk))

        // Hamming distance 4 across all 4 chunks
        val dist4DiffChunks = base xor (1L shl 1) xor (1L shl 17) xor (1L shl 33) xor (1L shl 49)
        assertFalse(AdBlockManager.isBlocked(dist4DiffChunks))
    }

    @Test
    fun testUnblock() {
        val base = 0x5555AAAA5555AAAAL
        AdBlockManager.addHash(base)
        assertTrue(AdBlockManager.isBlocked(base))

        // Unblock with a hash at distance 1 removes the matching candidate
        val near = base xor (1L shl 10)
        AdBlockManager.unblock(near)
        assertFalse(AdBlockManager.isBlocked(base))
        assertTrue(AdBlockManager.isEmpty())
    }

    @Test
    fun testRemoveHash() {
        val hash1 = 0x1111111111111111L
        val hash2 = 0x2222222222222222L
        AdBlockManager.addHash(hash1)
        AdBlockManager.addHash(hash2)

        AdBlockManager.removeHash(hash1)
        assertFalse(AdBlockManager.isBlocked(hash1))
        assertTrue(AdBlockManager.isBlocked(hash2))
    }

    @Test
    fun testRemoveHashPreservesNearbySignature() {
        val first = 0x5555AAAA5555AAAAL
        val nearby = first xor (1L shl 10)
        AdBlockManager.addHash(first)
        AdBlockManager.addHash(nearby)

        AdBlockManager.removeHash(first)

        assertTrue(AdBlockManager.isBlocked(first))
        AdBlockManager.removeHash(nearby)
        assertFalse(AdBlockManager.isBlocked(first))
    }
}
