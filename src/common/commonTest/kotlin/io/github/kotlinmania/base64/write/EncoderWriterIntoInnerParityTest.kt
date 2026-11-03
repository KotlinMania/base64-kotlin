package io.github.kotlinmania.base64.write

import io.github.kotlinmania.base64.engine.generalpurpose.STANDARD
import io.github.kotlinmania.base64.io.ByteWriter
import io.github.kotlinmania.base64.io.StreamError
import io.github.kotlinmania.base64.io.StreamErrorKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EncoderWriterIntoInnerParityTest {
    @Test
    fun intoInnerReturnsSameWriterWithoutFlushingIncompleteInputAndDetachesLifecycle() {
        val writer = RecordingByteWriter()
        val enc = EncoderWriter.new(writer, STANDARD)

        val written = enc.write("ab".encodeToByteArray())
        assertEquals(Result.success(2), written)
        assertEquals("", writer.writtenUtf8())
        assertEquals(0, writer.writeCalls)

        val returned = enc.intoInner()
        assertSame(writer, returned)
        assertEquals("", writer.writtenUtf8())
        assertEquals(0, writer.writeCalls)

        // Caller can use the detached inner writer independently
        assertEquals(Result.success(3), returned.write("RAW".encodeToByteArray()))
        assertEquals("RAW", writer.writtenUtf8())
        assertEquals(1, writer.writeCalls)

        // close() after intoInner() must no-op (matching Rust Drop after delegate.take())
        assertEquals(Result.success(Unit), enc.close())
        assertEquals("RAW", writer.writtenUtf8())
        assertEquals(1, writer.writeCalls)
        assertEquals(0, writer.flushCalls)

        // Subsequent operations on the consumed EncoderWriter must reject without touching delegate
        val secondIntoInner =
            assertFailsWith<IllegalStateException> {
                enc.intoInner()
            }
        assertEquals("Encoder has already had finish() called", secondIntoInner.message)

        val finishAfterIntoInner =
            assertFailsWith<IllegalStateException> {
                enc.finish()
            }
        assertEquals("Encoder has already had finish() called", finishAfterIntoInner.message)

        val writeAfterIntoInner =
            assertFailsWith<IllegalStateException> {
                enc.write("c".encodeToByteArray())
            }
        assertEquals("Cannot write more after calling finish()", writeAfterIntoInner.message)

        val emptyWriteAfterIntoInner =
            assertFailsWith<IllegalStateException> {
                enc.write(byteArrayOf(), 0, 0)
            }
        assertEquals("Cannot write more after calling finish()", emptyWriteAfterIntoInner.message)

        val flushAfterIntoInner =
            assertFailsWith<IllegalStateException> {
                enc.flush()
            }
        assertEquals("Writer must be present", flushAfterIntoInner.message)

        assertEquals("RAW", writer.writtenUtf8())
        assertEquals(1, writer.writeCalls)
        assertEquals(0, writer.flushCalls)
    }

    @Test
    fun intoInnerDoesNotFlushPartiallyWrittenBufferedEncodedOutputAndCloseNoOps() {
        val partialWriter = RecordingByteWriter(maxBytesPerWrite = 2)
        val enc = EncoderWriter.new(partialWriter, STANDARD)

        // "abc" encodes to "YWJj" (4 bytes); delegate accepts only "YW" (2 bytes), leaving "Jj" buffered
        assertEquals(Result.success(3), enc.write("abc".encodeToByteArray()))
        assertEquals("YW", partialWriter.writtenUtf8())
        assertEquals(1, partialWriter.writeCalls)

        val returned = enc.intoInner()
        assertSame(partialWriter, returned)
        assertEquals("YW", partialWriter.writtenUtf8())
        assertEquals(1, partialWriter.writeCalls)

        // close() must not flush remaining buffered encoded output "Jj"
        assertEquals(Result.success(Unit), enc.close())
        assertEquals("YW", partialWriter.writtenUtf8())
        assertEquals(1, partialWriter.writeCalls)

        assertFailsWith<IllegalStateException> { enc.intoInner() }
        assertFailsWith<IllegalStateException> { enc.finish() }
        assertFailsWith<IllegalStateException> { enc.write("d".encodeToByteArray()) }
        assertFailsWith<IllegalStateException> { enc.flush() }

        // Returned writer remains usable directly by caller
        partialWriter.maxBytesPerWrite = Int.MAX_VALUE
        assertEquals(Result.success(5), returned.write(":tail".encodeToByteArray()))
        assertEquals("YW:tail", partialWriter.writtenUtf8())
    }

    @Test
    fun finishRemainsRetryableOnDelegateErrorAndRejectsIntoInnerAfterFinishSucceeds() {
        val retryableWriter = RecordingByteWriter(maxBytesPerWrite = 2)
        val retryEnc = EncoderWriter.new(retryableWriter, STANDARD)

        // "abc" -> "YW" written, "Jj" buffered in output with extraInputOccupiedLen == 0
        assertEquals(Result.success(3), retryEnc.write("abc".encodeToByteArray()))
        assertEquals("YW", retryableWriter.writtenUtf8())

        retryableWriter.failWrites = true
        val firstFinish = retryEnc.finish()
        assertTrue(firstFinish.isFailure)
        assertEquals("YW", retryableWriter.writtenUtf8())

        // Disarm error: finish() must remain retryable and flush remaining "Jj" once -> "YWJj"
        retryableWriter.failWrites = false
        retryableWriter.maxBytesPerWrite = Int.MAX_VALUE
        val finishedWriter = retryEnc.finish().getOrThrow()
        assertSame(retryableWriter, finishedWriter)
        assertEquals("YWJj", retryableWriter.writtenUtf8())

        val intoInnerAfterFinish =
            assertFailsWith<IllegalStateException> {
                retryEnc.intoInner()
            }
        assertEquals("Encoder has already had finish() called", intoInnerAfterFinish.message)
        assertEquals(Result.success(Unit), retryEnc.close())
        assertEquals("YWJj", retryableWriter.writtenUtf8())

        // If finish() fails and caller chooses to unwrap via intoInner() instead of retrying:
        val errorStateWriter = RecordingByteWriter(failWrites = true)
        val unwrapAfterFailedFinishEnc = EncoderWriter.new(errorStateWriter, STANDARD)
        assertEquals(Result.success(1), unwrapAfterFailedFinishEnc.write("f".encodeToByteArray()))
        assertTrue(unwrapAfterFailedFinishEnc.finish().isFailure)
        assertEquals(1, errorStateWriter.writeCalls)

        val recovered = unwrapAfterFailedFinishEnc.intoInner()
        assertSame(errorStateWriter, recovered)
        assertEquals(1, errorStateWriter.writeCalls)

        errorStateWriter.failWrites = false
        assertEquals(Result.success(Unit), unwrapAfterFailedFinishEnc.close())
        assertEquals("", errorStateWriter.writtenUtf8())
        assertFailsWith<IllegalStateException> { unwrapAfterFailedFinishEnc.finish() }
        assertFailsWith<IllegalStateException> { unwrapAfterFailedFinishEnc.intoInner() }
    }

    private class RecordingByteWriter(
        var maxBytesPerWrite: Int = Int.MAX_VALUE,
        var failWrites: Boolean = false,
    ) : ByteWriter {
        private val bytes = mutableListOf<Byte>()
        var writeCalls: Int = 0
        var flushCalls: Int = 0

        override fun write(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Result<Int> {
            writeCalls += 1
            if (failWrites) {
                return Result.failure(StreamError(StreamErrorKind.Other, "simulated write error"))
            }
            val accepted = minOf(length, maxBytesPerWrite)
            for (i in 0 until accepted) {
                bytes.add(buffer[offset + i])
            }
            return Result.success(accepted)
        }

        override fun flush(): Result<Unit> {
            flushCalls += 1
            return Result.success(Unit)
        }

        fun writtenUtf8(): String = bytes.toByteArray().decodeToString()
    }
}
