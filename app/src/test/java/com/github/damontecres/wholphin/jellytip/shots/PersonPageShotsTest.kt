package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.person.PersonCredits
import com.github.damontecres.wholphin.jellytip.person.PersonJson.credits
import com.github.damontecres.wholphin.jellytip.person.PersonJson.iptv
import com.github.damontecres.wholphin.jellytip.person.PersonJson.missing
import com.github.damontecres.wholphin.jellytip.person.PersonJson.new
import com.github.damontecres.wholphin.jellytip.person.PersonJson.old
import com.github.damontecres.wholphin.jellytip.person.PersonStage
import com.github.damontecres.wholphin.jellytip.person.beATv
import com.github.damontecres.wholphin.jellytip.person.downTo
import com.github.damontecres.wholphin.jellytip.search.press
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A person's page: what can be watched, and what is not available. Every person and title is made up. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class PersonPageShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
        beATv()
    }

    private fun JSONObject.pictured() = put("backdrop", "https://image.tmdb.org/t/p/w780/made-up-${optInt("tmdbId")}.jpg")

    private val films = listOf(iptv(1, "Salt").pictured(), iptv(2, "Low Tide").pictured())
    private val shows = listOf(iptv(3, "Salt Harbour", "series").pictured())
    private val gone =
        listOf(
            missing(20, "Storm Road", 2024),
            missing(21, "Kestrel", 2022, role = "Director"),
            // Only a dub of it plays
            missing(29, "Winter Pier", 2014).put("original", true),
            missing(22, "The Lamp Room", 2020, kind = "series"),
            missing(23, "Rock Island", 2018),
            missing(24, "Fog Signal", 2015, role = "Director"),
            missing(25, "Tidewater", null, kind = "series", role = "Creator"),
            missing(26, "Paper Moon Road", 2009),
            missing(27, "Eye of the Storm", 2003),
        )

    private fun shot(
        name: String,
        credits: PersonCredits,
        lands: String?,
        requests: Map<String, RequestState> = emptyMap(),
        right: Int = 0,
    ) {
        compose.setContent { PersonStage(credits, requests = requests) }
        compose.waitForIdle()
        if (lands != null) compose.downTo(lands)
        repeat(right) { compose.press(Key.DirectionRight) }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/person-$name.png")
    }

    private val first = "person-missing-film:discover:20"

    @Test
    fun top() = shot("top", new(films, shows, gone, total = 57).credits(), lands = null)

    @Test
    fun available() = shot("available", new(films, shows, gone, total = 57).credits(), lands = "person-iptv-p1:m:1")

    @Test
    fun getIt() = shot("get-it", new(films, shows, gone, total = 57).credits(), lands = first)

    @Test
    fun noGetIt() = shot("no-get-it", new(films, shows, gone, canGet = false).credits(), lands = first)

    @Test
    fun states() =
        shot(
            "states",
            new(films, shows, listOf(missing(20, "Storm Road", 2024, state = "downloading", progress = 40), missing(28, "Glass Tower", 2021, state = "requested")) + gone.drop(1)).credits(),
            lands = first,
            requests = mapOf("movie:21" to RequestState("requested")),
            right = 1,
        )

    @Test
    fun longTitles() =
        shot(
            "long-titles",
            new(
                films,
                missing =
                    listOf(
                        missing(20, "A Very Long Title About a Storm at Sea and the People Who Waited", 2024),
                        // No picture: the title is the card
                        missing(21, "The Unlikely and Entirely Invented Memoirs of a Lighthouse Keeper", 2022, role = "Director").put("posterUrl", null as Any?),
                        missing(22, "Supercalifragilistic", 2020, kind = "series"),
                    ),
            ).credits(),
            lands = first,
        )

    @Test
    fun nothingMissing() = shot("nothing-missing", new(films, shows).credits(), lands = "person-iptv-p1:m:1")

    @Test
    fun stillChecking() = shot("still-checking", new(films, missing = null, pending = true).credits(), lands = "person-iptv-p1:m:1")

    @Test
    fun olderServer() = shot("older-server", old(*films.toTypedArray()).credits(), lands = "person-iptv-p1:m:1")
}
