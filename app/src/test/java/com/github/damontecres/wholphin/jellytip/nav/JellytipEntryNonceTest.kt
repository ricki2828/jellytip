package com.github.damontecres.wholphin.jellytip.nav

import com.github.damontecres.wholphin.ui.nav.Destination
import org.jellyfin.sdk.model.api.BaseItemKind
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
}
