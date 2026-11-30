package com.github.avbox.osc.sourcedata.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceHealthCacheTest {

    private fun row(key: String, outcome: HealthOutcome = HealthOutcome.OK): HealthProbeResult = HealthProbeResult(
        key = key,
        name = "站点-$key",
        engine = "JS / drpy2",
        type = 3,
        outcome = outcome,
        latencyMs = 1234L,
        classes = 8,
        videos = 3,
        detail = "分类 8 个",
    )

    @Test
    fun encodeDecode_roundTripsEveryField() {
        val snapshot = SourceHealthCache.Snapshot(
            finishedAt = 1_700_000_000_000L,
            elapsedMs = 42_000L,
            rows = listOf(
                row("a"),
                row("b", HealthOutcome.FAIL),
                row("c", HealthOutcome.SLOW),
                row("d", HealthOutcome.SKIP),
            ),
        )
        val decoded = SourceHealthCache.decode(SourceHealthCache.encode(snapshot))
        assertEquals(snapshot.finishedAt, decoded.finishedAt)
        assertEquals(snapshot.elapsedMs, decoded.elapsedMs)
        assertEquals(snapshot.rows, decoded.rows)
    }

    @Test
    fun encodeDecode_keepsOutcomeEnum() {
        val decoded = SourceHealthCache.decode(
            SourceHealthCache.encode(SourceHealthCache.Snapshot(rows = listOf(row("x", HealthOutcome.SLOW)))),
        )
        assertEquals(HealthOutcome.SLOW, decoded.rows.single().outcome)
    }

    @Test
    fun decode_blankReturnsEmptySnapshot() {
        assertEquals(SourceHealthCache.Snapshot(), SourceHealthCache.decode(""))
        assertEquals(SourceHealthCache.Snapshot(), SourceHealthCache.decode(null))
    }

    @Test
    fun decode_garbageReturnsEmptySnapshot() {
        val decoded = SourceHealthCache.decode("{not json")
        assertTrue(decoded.rows.isEmpty())
        assertEquals(0L, decoded.finishedAt)
    }

    @Test
    fun decode_minimalJsonFillsDefaults() {
        val decoded = SourceHealthCache.decode("""{"finishedAt":5}""")
        assertEquals(5L, decoded.finishedAt)
        assertEquals(0L, decoded.elapsedMs)
        assertTrue(decoded.rows.isEmpty())
    }

    @Test
    fun encode_capsRowCount() {
        val rows = (1..600).map { row("k$it") }
        val decoded = SourceHealthCache.decode(SourceHealthCache.encode(SourceHealthCache.Snapshot(rows = rows)))
        assertEquals(500, decoded.rows.size)
    }
}
