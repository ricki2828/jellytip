package com.github.damontecres.wholphin.jellytip.rows

import com.github.damontecres.wholphin.data.model.TrackIndex
import com.github.damontecres.wholphin.jellytip.subtitles.SubSync
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.SubtitleDeliveryMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Subtitle auto-match client (web lib/subSync.ts parseStart / parsePoll). */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class SubSyncTest {
    @Test
    fun start() {
        assertEquals(SubSync.Start.Job("0123456789ab"), SubSync.start(202, """{"jobId":"0123456789ab"}"""))
        val cached = SubSync.start(200, """{"cached":{"offsetSec":-1.5,"speed":1,"confidence":0.9,"label":"x","newStreamIndex":4,"fileName":"a.srt"}}""")
        assertEquals(4, (cached as SubSync.Start.Done).result.newStreamIndex)
        assertEquals(SubSync.Start.Error("Matching is busy, try again in a minute"), SubSync.start(429, null))
        assertEquals(SubSync.Start.Error("Auto-match isn't available right now"), SubSync.start(404, "{}"))
        assertEquals(SubSync.Start.Error("bad track"), SubSync.start(400, """{"error":"bad track"}"""))
        assertTrue(SubSync.start(200, """{"jobId":"nope"}""") is SubSync.Start.Error)
    }

    private fun sub(
        index: Int,
        path: String?,
    ) = MediaStream(
        index = index,
        type = MediaStreamType.SUBTITLE,
        path = path,
        isExternal = path != null,
        deliveryMethod = if (path != null) SubtitleDeliveryMethod.EXTERNAL else SubtitleDeliveryMethod.EMBED,
        codec = null,
        language = null,
        isInterlaced = false,
        isDefault = false,
        isForced = false,
        isHearingImpaired = false,
        isTextSubtitleStream = true,
        supportsExternalStream = path != null,
    )

    private fun matched(
        file: String?,
        index: Int? = null,
    ) = SubSync.Result(offsetSec = 1.2, speed = 1.0, confidence = 0.9, label = "", newStreamIndex = index, fileName = file, alreadySynced = false)

    private val own = "/films/Night Harbour/Night Harbour.en.srt"
    private val timed = "/films/Night Harbour/Night Harbour.en.s0.automatch.srt"

    @Test
    fun `a re-timed track that was there already is the one to play, and the audio keeps its number`() {
        // Matched before (by anybody): the server answers at once with the file the title has had all along
        val subs = listOf(sub(0, timed), sub(1, own), sub(4, null))
        val before = setOf(timed, own)
        val track = SubSync.track(subs, before, matched("Night Harbour.en.s0.automatch.srt", 0))
        assertEquals(timed, track?.path)
        assertEquals("no track was added before the audio", 3, SubSync.audioAfter(3, subs[0], before))
    }

    @Test
    fun `a new re-timed track moves the audio up by one`() {
        val subs = listOf(sub(0, timed), sub(1, own), sub(4, null))
        val before = setOf(own)
        val track = SubSync.track(subs, before, matched("Night Harbour.en.s0.automatch.srt"))!!
        assertEquals(timed, track.path)
        assertEquals(3, SubSync.audioAfter(2, track, before))
        assertEquals("audio before it stays", 1, SubSync.audioAfter(1, sub(2, timed), before))
        assertEquals("none chosen stays none", TrackIndex.UNSPECIFIED, SubSync.audioAfter(TrackIndex.UNSPECIFIED, track, before))
    }

    @Test
    fun `not listed yet is not found, and without a file name only a new track counts`() {
        val before = setOf(own)
        assertNull(SubSync.track(listOf(sub(0, own), sub(3, null)), before, matched("Night Harbour.en.s0.automatch.srt", 0)))
        assertNull(SubSync.track(listOf(sub(0, own)), before, matched(null, 0)))
        assertEquals(timed, SubSync.track(listOf(sub(0, timed), sub(1, own)), before, matched(null, 0))?.path)
    }

    @Test
    fun poll() {
        assertEquals(SubSync.Poll.Waiting, SubSync.poll(200, """{"state":"running","etaSec":20}"""))
        assertTrue(SubSync.poll(200, """{"state":"done","result":{"offsetSec":2}}""") is SubSync.Poll.Done)
        assertEquals(SubSync.Poll.Failed("no speech"), SubSync.poll(200, """{"state":"failed","error":"no speech"}"""))
        assertEquals(SubSync.Poll.Failed("The match was lost, try again"), SubSync.poll(404, null))
        assertEquals(SubSync.Poll.Failed(SubSync.CHECK_FAILED), SubSync.poll(500, null))
        assertEquals("+1.2 s", SubSync.offsetLabel(1.23))
        assertEquals("−0.5 s", SubSync.offsetLabel(-0.5))
    }
}
