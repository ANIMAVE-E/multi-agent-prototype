package com.example

import com.example.data.repository.ArchCore
import org.junit.Assert.*
import org.junit.Test

class ArchitectureFinalTest {
    @Test fun capacityFromFactsNoFixedCap() {
        assertTrue(ArchCore.capacitySlots(8, 512) >= 4)
        assertTrue(ArchCore.capacitySlots(1, 64) >= 2)
    }
    @Test fun guardWarnOnlyDefault() {
        assertEquals("warn", ArchCore.guardDecision("warn", true))
        assertEquals("pause", ArchCore.guardDecision("pause", true))
        assertEquals("allow", ArchCore.guardDecision("pause", false))
    }
    @Test fun backoffTransientOnly() {
        assertTrue(ArchCore.shouldBackoff(429, false, 0))
        assertTrue(ArchCore.shouldBackoff(503, false, 1))
        assertTrue(ArchCore.shouldBackoff(null, true, 0))
        assertFalse(ArchCore.shouldBackoff(401, false, 0))
        assertFalse(ArchCore.shouldBackoff(429, false, 2))
        assertTrue(ArchCore.backoffMs(0, 30) <= 10_000)
    }
    @Test fun scopeAndDiffAndHash() {
        assertTrue(ArchCore.scopeAllows("", "Canva", "create"))
        assertTrue(ArchCore.scopeAllows("Canva/create", "Canva", "create"))
        assertFalse(ArchCore.scopeAllows("Canva/create", "Board", "draw"))
        val d = ArchCore.lineDiff("a\nb", "a\nc")
        assertTrue(d.contains("- b")); assertTrue(d.contains("+ c"))
        assertEquals(64, ArchCore.sha256("x").length)
        assertEquals(0, ArchCore.priorityRank("high"))
    }
}
