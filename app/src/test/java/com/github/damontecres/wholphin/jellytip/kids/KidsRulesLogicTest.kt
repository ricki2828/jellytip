package com.github.damontecres.wholphin.jellytip.kids

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KidsRulesLogicTest {
    @Test
    fun aPresentPolicyDecides() {
        assertEquals(KidsRules.Kids, KidsRulesLogic.resolve(policyPresent = true, isKid = true, cachedAdult = false))
        assertEquals(KidsRules.Adult, KidsRulesLogic.resolve(policyPresent = true, isKid = false, cachedAdult = false))
        // a kid answer beats an old adult cache
        assertEquals(KidsRules.Kids, KidsRulesLogic.resolve(policyPresent = true, isKid = true, cachedAdult = true))
    }

    @Test
    fun noPolicyIsUnknownNeverAdult() {
        assertEquals(KidsRules.Unknown, KidsRulesLogic.resolve(policyPresent = false, isKid = false, cachedAdult = false))
    }

    @Test
    fun aKnownAdultForThisUserIsReusedWhenNoPolicyComes() {
        assertEquals(KidsRules.Adult, KidsRulesLogic.resolve(policyPresent = false, isKid = false, cachedAdult = true))
    }

    @Test
    fun adultCacheIsPerUserAndForgetsAKid() {
        val c = KnownAdults()
        c.note("a")
        assertTrue(c.has("a"))
        assertFalse(c.has("b"))
        assertFalse(c.has(null))
        c.forget("a")
        assertFalse(c.has("a"))
    }
}
