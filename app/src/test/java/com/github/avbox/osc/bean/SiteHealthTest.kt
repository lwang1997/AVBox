package com.github.avbox.osc.bean

import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Test

class SiteHealthTest {

    private val gson = GsonBuilder()
        .registerTypeAdapter(SiteHealth.State::class.java, SiteHealth.StateAdapter)
        .create()

    @Test
    fun stateFromName_acceptsCurrentEnumNames() {
        assertEquals(SiteHealth.State.GOOD, SiteHealth.stateFromName("GOOD"))
        assertEquals(SiteHealth.State.SLOW, SiteHealth.stateFromName("SLOW"))
        assertEquals(SiteHealth.State.BAD, SiteHealth.stateFromName("BAD"))
        assertEquals(SiteHealth.State.NO_LIST, SiteHealth.stateFromName("NO_LIST"))
    }

    @Test
    fun stateFromName_acceptsLegacyNames() {
        assertEquals(SiteHealth.State.GOOD, SiteHealth.stateFromName("OK"))
        assertEquals(SiteHealth.State.GOOD, SiteHealth.stateFromName("DEEP_OK"))
        assertEquals(SiteHealth.State.GOOD, SiteHealth.stateFromName("STATIC_OK"))
        assertEquals(SiteHealth.State.SLOW, SiteHealth.stateFromName("WARN"))
        assertEquals(SiteHealth.State.SLOW, SiteHealth.stateFromName("NEED_DEEP"))
        assertEquals(SiteHealth.State.SLOW, SiteHealth.stateFromName("CHECKING"))
    }

    @Test
    fun stateFromName_unknownFallback() {
        assertEquals(SiteHealth.State.UNKNOWN, SiteHealth.stateFromName(null))
        assertEquals(SiteHealth.State.UNKNOWN, SiteHealth.stateFromName(""))
        assertEquals(SiteHealth.State.UNKNOWN, SiteHealth.stateFromName("WHATEVER"))
    }

    @Test
    fun gsonRoundTrip_keepsEveryState() {
        val map = mapOf(
            "good" to SiteHealth("good", SiteHealth.State.GOOD, 120L, 1L, SiteHealth.VIA_USE),
            "slow" to SiteHealth("slow", SiteHealth.State.SLOW, 9_000L, 2L, SiteHealth.VIA_IDLE),
            "bad" to SiteHealth("bad", SiteHealth.State.BAD, 15_000L, 3L, SiteHealth.VIA_PLAY),
            "unknown" to SiteHealth("unknown", SiteHealth.State.UNKNOWN, 0L, 4L, SiteHealth.VIA_IDLE),
            "no-list" to SiteHealth("no-list", SiteHealth.State.NO_LIST, 300L, 5L, SiteHealth.VIA_IDLE),
        )
        val json = gson.toJson(map)
        val decoded: Map<String, SiteHealth> = gson.fromJson(json, object : TypeToken<Map<String, SiteHealth>>() {}.type)
        assertEquals(map, decoded)
    }
}
