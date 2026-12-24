package com.github.damontecres.wholphin.jellytip.person

import androidx.lifecycle.ViewModel
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.discover.JellytipDiscoverService
import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodParse
import com.github.damontecres.wholphin.jellytip.search.getPage
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** One person's [PersonCredits]. It lives as long as the page is in the back stack, so Back from a title finds the same cards. */
@HiltViewModel(assistedFactory = JellytipPersonViewModel.Factory::class)
class JellytipPersonViewModel
    @AssistedInject
    constructor(
        private val api: JellytipApi,
        private val discover: JellytipDiscoverService,
        @Assisted private val personId: UUID,
    ) : ViewModel() {
        @AssistedFactory
        interface Factory {
            fun create(personId: UUID): JellytipPersonViewModel
        }

        private val run = PersonCreditsRun(::ask)
        val credits: StateFlow<PersonCredits> = run.credits
        val requests: StateFlow<Map<String, RequestState>> = discover.statuses

        /** While the page is on screen. */
        suspend fun watch() {
            run.watch()
            // The app's own older notes on these titles would hide what the answer says: bring them up to date
            val c = credits.value
            if (!c.canGet) return
            val noted = requests.value
            discover.refreshStatuses(c.missing.mapNotNull { it.getPage()?.title }.filter { it.key in noted })
        }

        /** Null = no such route (an older server), refused or unreachable: the page without these rows. */
        private suspend fun ask(): PersonCredits? {
            val (code, body) = api.userCall("v1/people/$personId/credits", timeoutMs = 8_000) ?: return null
            if (code != 200) return null
            val base = runCatching { api.companionBase() }.getOrNull() ?: IptvVodParse.imageBase
            val c = runCatching { PersonCredits.parse(body, base) }.getOrNull()
            JellytipTrace.log("iptv", "person $personId: on IPTV ${c?.iptv?.size}, missing ${c?.missingTotal}, pending ${c?.pending}")
            return c
        }
    }
