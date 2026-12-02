package com.github.damontecres.wholphin.jellytip.recommend

import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.recommend.JellytipRecommendRules as R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/*
 * Recommend to a friend: the calls (server contract ~/ai/state/jellytip-recommend-server-report.md). Every route needs the
 * person's own token (JellytipApi.userCall, as the IPTV and Journeys calls). Nothing here opens a stream or asks a provider:
 * a recommendation shares a title id only. The person is read BEFORE each request and an answer for someone else is dropped.
 * Kids and not-yet-known rules make no request at all.
 */
@Singleton
class JellytipRecommendService
    @Inject
    constructor(
        private val api: JellytipApi,
    ) {
        init {
            shared = this
        }

        /** A value with the person it was loaded for and when. */
        data class Scoped<T>(
            val user: String,
            val value: T,
            val at: Long,
        )

        private val _friends = MutableStateFlow<Scoped<R.Friends>?>(null)
        private val _inbox = MutableStateFlow<Scoped<R.InboxLoad>?>(null)
        private val gate = R.SendGate()

        private val _outbox = MutableStateFlow<Scoped<R.OutboxLoad>?>(null)
        val outboxFlow: StateFlow<Scoped<R.OutboxLoad>?> = _outbox.asStateFlow()

        /** The person whose last inbox refresh failed while an older good list is still shown (null = the list is current). */
        private val _stale = MutableStateFlow<String?>(null)
        val staleFlow: StateFlow<String?> = _stale.asStateFlow()

        val inboxFlow: StateFlow<Scoped<R.InboxLoad>?> = _inbox.asStateFlow()
        val friendsFlow: StateFlow<Scoped<R.Friends>?> = _friends.asStateFlow()

        /** Every user change (ServerRepository): nothing of the previous person stays in memory. */
        fun clear() {
            _friends.value = null
            _inbox.value = null
            _outbox.value = null
            _stale.value = null
        }

        fun friendsFor(user: String): R.Friends? = _friends.value?.takeIf { it.user == user }?.value

        fun inboxFor(user: String): R.InboxLoad? = _inbox.value?.takeIf { it.user == user }?.value

        /** Unread recommendations for [user] (0 until a good answer arrives). */
        fun unreadFor(user: String): Int = (inboxFor(user) as? R.InboxLoad.Ok)?.inbox?.unread ?: 0

        private fun allowed() = R.mayUse(JellytipKids.rulesFlow.value)

        /** Friends for the details-page button: cached (5 min good, 10 min hidden, 30 s after a failure). */
        suspend fun loadFriends() {
            if (!allowed()) return
            val user = api.currentUserKey()
            if (user.isEmpty()) return
            val now = System.currentTimeMillis()
            _friends.value?.takeIf { it.user == user }?.let {
                val ttl =
                    when (it.value) {
                        is R.Friends.Ok -> 300_000L
                        R.Friends.Hidden -> 600_000L
                        R.Friends.Error -> 30_000L
                    }
                if (now - it.at < ttl) return
            }
            val r = api.userCall("v1/me/friends", timeoutMs = 12_000)
            if (!R.stillSamePerson(user, api.currentUserKey())) return // another person signed in meanwhile: not theirs
            _friends.value = Scoped(user, R.friends(r?.first, r?.second), System.currentTimeMillis())
        }

        /**
         * Sends one recommendation. null = nothing to report (the same send is already in flight, or the person changed).
         * A repeat after "may not have sent" is the same request: the server answers `existing` instead of a second row.
         */
        suspend fun send(
            to: R.Friend,
            media: String,
            tmdbId: Int,
            title: String,
            year: Int?,
            note: String?,
        ): R.SendResult? {
            if (!allowed()) return R.SendResult.Hidden
            if (!gate.begin(to.id, media, tmdbId)) return null
            try {
                val user = api.currentUserKey()
                JellytipTrace.log("recommend", "send $media tmdb=$tmdbId")
                val r = api.userCall("v1/me/recommend", body = R.sendBody(to.id, media, tmdbId, title, year, note), timeoutMs = 15_000)
                if (!R.stillSamePerson(user, api.currentUserKey())) return null
                val res = R.sendResult(r?.first, r?.second)
                if (res == R.SendResult.Hidden) _friends.value = Scoped(user, R.Friends.Hidden, System.currentTimeMillis())
                return res
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return R.SendResult.MayNotHaveSent
            } finally {
                gate.end()
            }
        }

        /** The inbox box. A failure is kept as Error (never an empty list); a previous good answer for this person stays visible meanwhile. */
        suspend fun refreshInbox(): R.InboxLoad? {
            if (!allowed()) return null
            val user = api.currentUserKey()
            if (user.isEmpty()) return null
            val r = api.userCall("v1/me/recommendations?box=in", timeoutMs = 12_000)
            if (!R.stillSamePerson(user, api.currentUserKey())) return null
            val load = R.inbox(r?.first, r?.second)
            val had = (_inbox.value?.takeIf { it.user == user }?.value as? R.InboxLoad.Ok)
            // keep the last good list on a failure (the page says it could not refresh); never replace it by an empty one
            if (!(load is R.InboxLoad.Error && had != null)) _inbox.value = Scoped(user, load, System.currentTimeMillis())
            // A failed refresh behind a good list is said quietly on the page (it has a retry line); any other answer clears it
            _stale.value = if (load is R.InboxLoad.Error && had != null) user else null
            return load
        }

        /** The Sent list. A failure keeps the last good list for this person (and says Error only when there is none). */
        suspend fun refreshOutbox(): R.OutboxLoad? {
            if (!allowed()) return null
            val user = api.currentUserKey()
            if (user.isEmpty()) return null
            val r = api.userCall("v1/me/recommendations?box=out", timeoutMs = 12_000)
            if (!R.stillSamePerson(user, api.currentUserKey())) return null
            val load = R.outbox(r?.first, r?.second)
            val had = _outbox.value?.takeIf { it.user == user }?.value is R.OutboxLoad.Ok
            if (!(load is R.OutboxLoad.Error && had)) _outbox.value = Scoped(user, load, System.currentTimeMillis())
            return load
        }

        /**
         * Takes one sent recommendation back. true = it is gone (200 or 404, as the web does); [beforeRemove] runs just before the
         * row leaves the list (the page hands focus on there). false = it may not have gone through; the row stays.
         */
        suspend fun retract(
            id: String,
            beforeRemove: () -> Unit,
        ): Boolean {
            val user = api.currentUserKey()
            val r =
                try {
                    api.userCall("v1/me/recommendations/${URLEncoder.encode(id, "UTF-8")}/retract", body = "{}")
                } catch (e: CancellationException) {
                    throw e // a cancelled request is not a failed one (as in JellytipRecommendService.send above)
                } catch (e: Exception) {
                    null
                }
            if (!R.takeBackGone(r?.first)) return false
            if (R.stillSamePerson(user, api.currentUserKey())) {
                beforeRemove()
                _outbox.value =
                    _outbox.value?.takeIf { it.user == user }?.let { s ->
                        val ok = s.value as? R.OutboxLoad.Ok ?: return@let s
                        s.copy(value = R.OutboxLoad.Ok(ok.sent.filterNot { it.id == id }))
                    } ?: _outbox.value
            }
            return true
        }

        /** read | dismiss of one recommendation: true when the server took it (2xx). A dismissed row leaves the list at once. */
        suspend fun act(
            id: String,
            what: String,
        ): Boolean {
            val user = api.currentUserKey()
            val r = runCatching { api.userCall("v1/me/recommendations/${URLEncoder.encode(id, "UTF-8")}/$what", body = "{}") }.getOrNull()
            val ok = r != null && r.first in 200..299
            if (ok && R.stillSamePerson(user, api.currentUserKey())) {
                _inbox.value =
                    _inbox.value?.takeIf { it.user == user }?.let { s ->
                        val ib = (s.value as? R.InboxLoad.Ok)?.inbox ?: return@let s
                        val recs =
                            when (what) {
                                "dismiss" -> ib.recs.filterNot { it.id == id }
                                else -> ib.recs.map { if (it.id == id) it.copy(read = true) else it }
                            }
                        s.copy(value = R.InboxLoad.Ok(R.Inbox(recs, recs.count { !it.read })))
                    } ?: _inbox.value
            }
            return ok
        }

        companion object {
            @Volatile
            var shared: JellytipRecommendService? = null
                private set
        }
    }
