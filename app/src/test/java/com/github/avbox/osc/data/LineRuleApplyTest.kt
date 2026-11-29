package com.github.avbox.osc.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LineRuleApplyTest {

    private val flags = listOf("A", "B", "C", "D")

    @Test
    fun filtersHiddenAndKeepsSourceOrderByDefault() {
        val rules = mapOf("B" to LineRule(hidden = true))
        assertEquals(listOf("A", "C", "D"), LineRules.orderedFlags(flags, rules))
    }

    @Test
    fun ordersByExplicitOrderThenSourceOrder() {
        val rules = mapOf(
            "C" to LineRule(order = 0),
            "A" to LineRule(order = 1),
        )
        assertEquals(listOf("C", "A", "B", "D"), LineRules.orderedFlags(flags, rules))
    }

    @Test
    fun includesHiddenWhenAsked() {
        val rules = mapOf("B" to LineRule(hidden = true, order = 0))
        assertEquals(listOf("B", "A", "C", "D"), LineRules.orderedFlags(flags, rules, includeHidden = true))
    }

    @Test
    fun preferredLineWinsWhenVisible() {
        assertEquals("C", LineRules.resolveSelection(flags, emptyMap(), "C"))
    }

    @Test
    fun hiddenPreferredFallsBackToDefault() {
        val rules = mapOf(
            "C" to LineRule(hidden = true),
            "D" to LineRule(isDefault = true),
        )
        assertEquals("D", LineRules.resolveSelection(flags, rules, "C"))
    }

    @Test
    fun noDefaultFallsBackToFirstVisible() {
        val rules = mapOf("A" to LineRule(hidden = true))
        assertEquals("B", LineRules.resolveSelection(flags, rules, null))
    }

    @Test
    fun allHiddenReturnsNull() {
        val rules = flags.associateWith { LineRule(hidden = true) }
        assertNull(LineRules.resolveSelection(flags, rules, "A"))
    }

    @Test
    fun displayNameUsesOverrideOrFlag() {
        val rules = mapOf("A" to LineRule(displayName = "高清"))
        assertEquals("高清", LineRules.displayName("A", rules))
        assertEquals("B", LineRules.displayName("B", rules))
        assertEquals("C", LineRules.displayName("C", mapOf("C" to LineRule(displayName = "  "))))
    }
}
