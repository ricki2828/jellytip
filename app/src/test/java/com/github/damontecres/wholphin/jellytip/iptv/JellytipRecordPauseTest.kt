package com.github.damontecres.wholphin.jellytip.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JellytipRecordPauseTest {
    private fun space(
        canRecord: Boolean,
        used: Double = 5.0,
        free: Double? = 32.0,
        min: Double? = 40.0,
        skipped: Int? = null,
    ) = IptvSpace(used, 50.0, free, canRecord, "internal reason text", min, skipped, "1 Nov")

    @Test
    fun absentSpaceOrRecordingOkSaysNothing() {
        assertFalse(JellytipRecordPause.paused(null))
        assertNull(JellytipRecordPause.headline(null))
        assertNull(JellytipRecordPause.headline(space(true)))
        assertNull(JellytipRecordPause.detail(space(true)))
        assertNull(JellytipRecordPause.skipped(null))
    }

    @Test
    fun lowSpaceUsesPlainWordsNotTheServerReason() {
        val s = space(false)
        assertTrue(JellytipRecordPause.paused(s))
        assertEquals("Recording is paused. The server is low on space.", JellytipRecordPause.headline(s))
        assertEquals("It has about 32 GB free and needs about 40 GB. Free up space to record again.", JellytipRecordPause.detail(s))
    }

    @Test
    fun otherPauseReasons() {
        assertEquals("Recording is paused. The recordings limit is reached.", JellytipRecordPause.headline(space(false, used = 50.0)))
        assertNull(JellytipRecordPause.detail(space(false, used = 50.0)))
        assertEquals("Recording is paused. The server can't tell how much space is left.", JellytipRecordPause.headline(space(false, free = null)))
        assertNull(JellytipRecordPause.detail(space(false, min = null)))
    }

    @Test
    fun skippedLineOnlyWhenTheServerSendsIt() {
        assertNull(JellytipRecordPause.skipped(space(false)))
        assertEquals("9 auto-recordings skipped for space since 1 Nov", JellytipRecordPause.skipped(space(false, skipped = 9)))
        assertEquals("1 auto-recording skipped for space since 1 Nov", JellytipRecordPause.skipped(space(false, skipped = 1)))
    }

    @Test
    fun parsesTheOptionalFields() {
        val json = """{"space":{"usedGb":5,"capGb":50,"freeGb":32,"canRecord":false,"reason":"x","minFreeGb":40,"skippedForSpace":{"count":9,"since":"1 Nov"}},"recordings":[]}"""
        val s = IptvParse.recordings(json).first!!
        assertEquals(40.0, s.minFreeGb!!, 0.001)
        assertEquals(9, s.skippedCount)
        assertEquals("1 Nov", s.skippedSince)
        // an answer with no space parses to null, which the service now stores (clearing an old pause)
        assertNull(IptvParse.recordings("""{"recordings":[]}""").first)
        val bare = IptvParse.recordings("""{"space":{"usedGb":5,"capGb":50,"freeGb":32,"canRecord":true},"recordings":[]}""").first!!
        assertNull(bare.minFreeGb)
        assertNull(bare.skippedCount)
    }
}
