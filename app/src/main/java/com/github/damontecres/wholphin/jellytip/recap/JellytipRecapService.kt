package com.github.damontecres.wholphin.jellytip.recap

import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.recap.JellytipRecapRules as R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URLEncoder
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/*
 * "Your month on Jellytip": one GET per open (GET /v1/me/recap?month=YYYY-MM&tz=<device zone>), the person's own token
 * (JellytipApi.userCall, as the IPTV / Journeys / Recommend calls). No polling, no worker, no provider call, no stream.
 * The person is read BEFORE the request; an answer for someone else is dropped. Only a 404 is "missing" (and is not cached);
 * errors are shown as "Try again" and never cached. [clear] runs on every user change (ServerRepository).
 */
@Singleton
class JellytipRecapService
    @Inject
    constructor(
        private val api: JellytipApi,
    ) {
        init {
            shared = this
        }

        /** The Home card's recap with the person it was loaded for (null = none / not in the window). */
        private val _card = MutableStateFlow<Pair<String, R.Recap>?>(null)
        val card: StateFlow<Pair<String, R.Recap>?> = _card.asStateFlow()

        /** Whether this server has a recap for this person: false only after a 404; true after a good answer; null = not known yet. */
        private val _available = MutableStateFlow<Pair<String, Boolean>?>(null)
        val available: StateFlow<Pair<String, Boolean>?> = _available.asStateFlow()

        /** The month the Home card last asked for, per person, and when a card request last failed (no hammering). */
        private var homeAsked: Triple<String, String, Long>? = null

        /** Set before any call in the Recap page. */
        fun userKey(): String = api.currentUserKey()

        fun clear() {
            _card.value = null
            _available.value = null
            homeAsked = null
        }

        /** One request for [month]. null = the person changed meanwhile (nothing to show). */
        suspend fun fetch(month: YearMonth): R.Load? {
            val user = api.currentUserKey()
            if (user.isEmpty()) return null
            val tz = URLEncoder.encode(ZoneId.systemDefault().id, "UTF-8")
            val r = api.userCall("v1/me/recap?month=${R.monthParam(month)}&tz=$tz", timeoutMs = 20_000)
            if (!R.stillSamePerson(user, api.currentUserKey())) return null
            val load = R.parse(r?.first, r?.second)
            when (load) {
                is R.Load.Ok -> _available.value = user to true
                R.Load.NotFound -> _available.value = user to false
                R.Load.Error -> Unit
            }
            return load
        }

        /**
         * The Home card: only in the first days of a month, once per person and month (a failed or missing answer is asked
         * again at most every 10 minutes while Home is shown).
         */
        suspend fun loadHome(today: LocalDate = LocalDate.now()) {
            if (!R.mayAskForCard(today)) return
            val user = api.currentUserKey()
            if (user.isEmpty()) return
            val month = R.lastCompleteMonth(today)
            val key = R.monthParam(month)
            val now = System.currentTimeMillis()
            if (_card.value?.let { it.first == user && it.second.month == key } == true) return // already have it
            homeAsked?.let { if (it.first == user && it.second == key && now - it.third < RETRY_MS) return }
            homeAsked = Triple(user, key, now)
            val load = fetch(month) ?: return
            if (load is R.Load.Ok) _card.value = user to load.recap
        }

        companion object {
            private const val RETRY_MS = 10 * 60_000L

            @Volatile
            var shared: JellytipRecapService? = null
                private set
        }
    }
