package de.kiwi.api.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class SnowflakeSequenceTest {
    /** Clock whose time is set by the test */
    private class SettableClock(var millis: Long) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(millis)
    }

    private val clock = SettableClock(millis = 10_000)
    private val sequence = SnowflakeSequence(clock, offset = 0)

    private fun TimestampAndSequenceId.key() = timestamp * 1_000 + sequenceId

    @Test
    fun sequenceRestartsEachMillisecond() {
        assertEquals(TimestampAndSequenceId(10_000, 0), sequence.next())
        assertEquals(TimestampAndSequenceId(10_000, 1), sequence.next())
        assertEquals(TimestampAndSequenceId(10_000, 2), sequence.next())
        clock.millis = 10_001
        assertEquals(TimestampAndSequenceId(10_001, 0), sequence.next())
        assertEquals(TimestampAndSequenceId(10_001, 1), sequence.next())
        assertEquals(TimestampAndSequenceId(10_001, 2), sequence.next())
    }

    @Test
    fun clockSteppingBackDoesNotRepeatIds() {
        val beforeStep = List(3) { sequence.next() }
        clock.millis = 9_000 // stepped back by a second
        val afterStep = List(300) { sequence.next() }

        val all = beforeStep + afterStep
        val distinct = all.distinctBy { it.key() }
        assertEquals(all.size, distinct.size, "Duplicate IDs after the clock stepped back")

        // Timestamps never decrease, the sequence of the last timestamp continues, then advances logically
        assertTrue(all.zipWithNext().all { (a, b) -> b.key() > a.key() }) { "Not monotonic: $all" }
        assertEquals(TimestampAndSequenceId(10_000, 3), afterStep.first())
        assertEquals(10_001, afterStep.last().timestamp)

        // Once the clock caught up, the clock's timestamps are used again
        clock.millis = 10_005
        assertEquals(TimestampAndSequenceId(10_005, 0), sequence.next())
    }
}
