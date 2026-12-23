package com.github.damontecres.wholphin.jellytip.iptv

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** A first reminder set past [JellytipReminders] (Game Centre, the web, the phone) must still raise the banner. */
@OptIn(ExperimentalCoroutinesApi::class)
class RemindersCheckTest {
    private val dispatcher = StandardTestDispatcher()
    private val service = mockk<JellytipIptvService>()
    private val playback = mockk<JellytipIptvPlayback>()
    private val ch = IptvChannel("p:1", "p", 1, "Ch", null, "g", null, 0, false)
    private var onServer: List<IptvUpcoming> = emptyList()
    private lateinit var reminders: JellytipReminders

    /** Starts in ten minutes: inside the banner's 15. */
    private fun soon(key: String): IptvUpcoming {
        val start = nowSec() + 600
        return IptvUpcoming(key, "Game $key", "NRL", false, start, start + 7200, null, ch, emptyList(), true, null, reminderId = "r$key")
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { service.user } returns MutableStateFlow<String?>("A")
        coEvery { service.reminders() } answers { 200 to onServer }
        every { playback.state } returns MutableStateFlow<IptvPlayState>(IptvPlayState.Idle)
        reminders = JellytipReminders(service, playback, mockk(relaxed = true))
        reminders.start()
        dispatcher.scheduler.runCurrent()
        assertNull(reminders.nudge.value)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun gameCentreReminderIsAnnouncedAtOnce() {
        onServer = listOf(soon("a"))
        reminders.changed()
        dispatcher.scheduler.runCurrent()
        assertEquals("Game a", reminders.nudge.value?.item?.title)
    }

    @Test
    fun reminderSetElsewhereIsFoundWithinFiveMinutes() {
        onServer = listOf(soon("a"))
        dispatcher.scheduler.advanceTimeBy(5 * 60_000L + 1)
        dispatcher.scheduler.runCurrent()
        assertEquals("Game a", reminders.nudge.value?.item?.title)
    }

    @Test
    fun anEmptyListIsAskedForSlowly() {
        dispatcher.scheduler.advanceTimeBy(29 * 60_000L)
        dispatcher.scheduler.runCurrent()
        // The first ask plus one every five minutes
        coVerify(exactly = 6) { service.reminders() }
    }

    @Test
    fun anAnswerFromBeforeTheChangeDoesNotWipeIt() {
        val late = CompletableDeferred<Pair<Int, List<IptvUpcoming>>>()
        var asked = 0
        coEvery { service.reminders() } coAnswers { if (asked++ == 0) late.await() else 200 to onServer }
        reminders.changed()
        dispatcher.scheduler.runCurrent()
        onServer = listOf(soon("a"))
        reminders.changed()
        dispatcher.scheduler.runCurrent()
        late.complete(200 to emptyList())
        dispatcher.scheduler.runCurrent()
        assertEquals(1, reminders.items.value?.size)
    }
}
