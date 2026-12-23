package com.github.damontecres.wholphin.jellytip.search

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Play on the best match: it starts, or its page opens; never after the person moved on. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchPlayTest {
    private val opened = mutableListOf<String>()
    private var page = Any()

    private fun TestScope.play() = SearchPlay<String>(backgroundScope, { page }) { opened += it }

    @Test
    fun opensWhatTheLookupFound() =
        runTest {
            val p = play()
            p.play("a", "title page") {
                delay(500)
                "player"
            }
            assertEquals("a", p.starting.value)
            advanceTimeBy(501)
            assertEquals(listOf("player"), opened)
            assertNull(p.starting.value)
        }

    @Test
    fun aSlowOrFailedLookupOpensTheTitlesPage() =
        runTest {
            play().play("a", "title page") { awaitCancellation() }
            advanceTimeBy(1_900)
            assertTrue(opened.isEmpty())
            advanceTimeBy(200)
            assertEquals(listOf("title page"), opened)
            play().play("a", "title page") { error("no answer") }
            play().play("a", "title page") { null }
            advanceTimeBy(1)
            assertEquals(3, opened.size)
        }

    @Test
    fun nothingOpensOnceThePageWasLeft() =
        runTest {
            play().play("a", "title page") {
                delay(500)
                "player"
            }
            page = Any()
            advanceTimeBy(5_000)
            assertTrue(opened.isEmpty())
        }

    @Test
    fun nothingOpensOnceTheWordsChanged() =
        runTest {
            val p = play()
            p.play("a", "title page") {
                withContext(NonCancellable) { delay(500) }
                "player"
            }
            advanceTimeBy(100)
            p.cancel()
            assertNull(p.starting.value)
            advanceTimeBy(5_000)
            assertTrue(opened.isEmpty())
        }

    @Test
    fun aSecondOkIsNotASecondPlayer() =
        runTest {
            val p = play()
            repeat(3) {
                p.play("a", "title page") {
                    delay(500)
                    "player"
                }
                advanceTimeBy(50)
            }
            advanceTimeBy(5_000)
            assertEquals(1, opened.size)
        }
}
