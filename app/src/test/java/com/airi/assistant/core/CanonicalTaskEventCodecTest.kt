package com.airi.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalTaskEventCodecTest {
    private val full = CanonicalTaskEvent(
        eventId = "exec-1:event:3",
        eventType = "execution.tool_completed",
        taskId = "task-1",
        taskRunId = "run-1",
        stepId = "step-1",
        executionId = "exec-1",
        traceId = "0af7651916cd43dd8448eb211c80319c",
        messageId = 9L,
        parentId = "exec-1:event:2",
        causationId = "exec-1:event:2",
        actionId = "action-1",
        sequence = 4L,
        occurredAt = 1_000L,
        recordedAt = 1_001L,
        payloadRef = "blob://1",
        payloadPreview = "ok عربي \"quoted\"\nline",
        source = CanonicalTaskEvent.SOURCE_EXECUTION_TRACE,
        sourceSequence = 3L,
    )

    @Test
    fun fullEventRoundTripsWithoutLoss() {
        assertEquals(CanonicalDecodeResult.Decoded(full, null), CanonicalTaskEventCodec.decode(CanonicalTaskEventCodec.encode(full)))
    }

    @Test
    fun minimalEventRoundTripsAndOmitsNulls() {
        val min = CanonicalTaskEvent(eventId = "e:1", eventType = "execution.completed", occurredAt = 0L, recordedAt = 0L)
        val json = CanonicalTaskEventCodec.encode(min)
        assertTrue(!json.contains("taskId"))
        assertTrue(json.contains("\"schemaVersion\":1"))
        assertEquals(CanonicalDecodeResult.Decoded(min, null), CanonicalTaskEventCodec.decode(json))
    }

    @Test
    fun encodingIsDeterministic() {
        assertEquals(CanonicalTaskEventCodec.encode(full), CanonicalTaskEventCodec.encode(full.copy()))
    }

    @Test
    fun unknownAdditiveFieldsAreIgnored() {
        val json = CanonicalTaskEventCodec.encode(full).dropLast(1) + ",\"futureField\":{\"a\":1}}"
        assertEquals(CanonicalDecodeResult.Decoded(full, null), CanonicalTaskEventCodec.decode(json))
    }

    @Test
    fun newerVersionIsReportedNotGuessed() {
        val json = CanonicalTaskEventCodec.encode(full).replace("\"schemaVersion\":1", "\"schemaVersion\":9")
        assertEquals(CanonicalDecodeResult.UnsupportedVersion(9), CanonicalTaskEventCodec.decode(json))
    }

    @Test
    fun missingOrBadVersionAndFieldsAreCorrupt() {
        assertTrue(CanonicalTaskEventCodec.decode("""{"eventId":"e:1","eventType":"execution.completed","occurredAt":1,"recordedAt":1}""") is CanonicalDecodeResult.Corrupt)
        assertTrue(CanonicalTaskEventCodec.decode("""{"schemaVersion":0,"eventId":"e:1","eventType":"execution.completed","occurredAt":1,"recordedAt":1}""") is CanonicalDecodeResult.Corrupt)
        assertTrue(CanonicalTaskEventCodec.decode("""{"schemaVersion":1,"eventType":"execution.completed","occurredAt":1,"recordedAt":1}""") is CanonicalDecodeResult.Corrupt)
        assertTrue(CanonicalTaskEventCodec.decode("""{"schemaVersion":1,"eventId":"e:1","eventType":"execution.completed","recordedAt":1}""") is CanonicalDecodeResult.Corrupt)
        assertTrue(CanonicalTaskEventCodec.decode("""{"schemaVersion":"x","eventId":"e:1","eventType":"execution.completed","occurredAt":1,"recordedAt":1}""") is CanonicalDecodeResult.Corrupt)
        assertTrue(CanonicalTaskEventCodec.decode("""{"schemaVersion":1,"eventId":"e:1","eventType":"execution.completed","occurredAt":{},"recordedAt":1}""") is CanonicalDecodeResult.Corrupt)
        assertTrue(CanonicalTaskEventCodec.decode("not json") is CanonicalDecodeResult.Corrupt)
        assertTrue(CanonicalTaskEventCodec.decode("[1,2]") is CanonicalDecodeResult.Corrupt)
        assertTrue(CanonicalTaskEventCodec.decode("") is CanonicalDecodeResult.Corrupt)
    }

    @Test
    fun contractViolationsAreReturnedAsInvalidWithTheEvent() {
        val bad = full.copy(taskId = null) // run without task
        val decoded = CanonicalTaskEventCodec.decode(CanonicalTaskEventCodec.encode(bad))
        decoded as CanonicalDecodeResult.Invalid
        assertEquals(bad, decoded.event)
        assertTrue(CanonicalEventViolation.RUN_WITHOUT_TASK in decoded.violations)
    }
}
