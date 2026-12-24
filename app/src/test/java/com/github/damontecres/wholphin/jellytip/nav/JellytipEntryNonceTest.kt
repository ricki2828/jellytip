package com.github.damontecres.wholphin.jellytip.nav

import com.github.damontecres.wholphin.ui.nav.Destination
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.UUID

class JellytipEntryNonceTest {
    private val id = UUID.randomUUID()

    @Test
    fun sameTitleTwiceGetsTwoIdentities() {
        val a = Destination.MediaItem(id, BaseItemKind.MOVIE)
        val first = JellytipEntryNonce.stamp(a)
        val second = JellytipEntryNonce.stamp(a)
        assertNotEquals(first, second)
        assertNotEquals(0, (first as Destination.MediaItem).entry)
    }

    @Test
    fun anAlreadyStampedEntryKeepsItsIdentity() {
        val first = JellytipEntryNonce.stamp(Destination.MediaItem(id, BaseItemKind.MOVIE))
        assertSame(first, JellytipEntryNonce.stamp(first))
    }

    @Test
    fun otherDestinationsAreUntouched() {
        val home = Destination.Home()
        assertSame(home, JellytipEntryNonce.stamp(home))
        val s = JellytipEntryNonce.stamp(Destination.SeriesOverview(id, BaseItemKind.SERIES))
        assertEquals(true, (s as Destination.SeriesOverview).entry != 0)
    }

    @Test
    fun libraryPagesStayUnstampedForTheDrawerHighlight() {
        val lib = Destination.MediaItem(id, BaseItemKind.COLLECTION_FOLDER)
        assertSame(lib, JellytipEntryNonce.stamp(lib))
    }

    @Test
    fun stampedSeriesOverviewsHaveDifferentKeys() {
        val a = JellytipEntryNonce.stamp(Destination.SeriesOverview(id, BaseItemKind.SERIES))
        val b = JellytipEntryNonce.stamp(Destination.SeriesOverview(id, BaseItemKind.SERIES))
        assertNotEquals(a.toString(), b.toString())
    }

    @Test
    fun `Movies from the menu is a new page each time, also right after a restore`() {
        val movies = Destination.MediaItem(id, BaseItemKind.COLLECTION_FOLDER, CollectionType.MOVIES)
        // The page he left is not in the stack any more but still fading out
        assertNotEquals(JellytipEntryNonce.fromMenu(movies, emptyList()), JellytipEntryNonce.fromMenu(movies, emptyList()))
        assertNotEquals(movies, JellytipEntryNonce.fromMenu(movies, emptyList()))
        // After a restore the count is behind the numbers in the stack
        val now = JellytipEntryNonce.nextNonce()
        val restored = (1..3).map { movies.copy(entry = now + it) }
        assertEquals(movies.copy(entry = now + 4), JellytipEntryNonce.fromMenu(movies, restored))
    }

    @Test
    fun `other menu pages keep their identity`() {
        val music = Destination.MediaItem(id, BaseItemKind.COLLECTION_FOLDER, CollectionType.MUSIC)
        assertSame(music, JellytipEntryNonce.fromMenu(music, listOf(music)))
    }
}
