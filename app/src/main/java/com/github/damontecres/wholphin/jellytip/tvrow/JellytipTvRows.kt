package com.github.damontecres.wholphin.jellytip.tvrow

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.tvprovider.media.tv.Channel
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.TvContractCompat.Channels
import androidx.tvprovider.media.tv.TvContractCompat.PreviewPrograms
import androidx.tvprovider.media.tv.TvContractCompat.WatchNextPrograms
import com.github.damontecres.wholphin.MainActivity
import com.github.damontecres.wholphin.R
import timber.log.Timber

/**
 * The Android side of the home screen rows: clearing, and the one "Tonight" card. Reads and writes the TV provider only (and
 * the app's own prefs): no network request, never a stream.
 */
object JellytipTvRows {
    private const val PREFS = "channels"
    private const val KEY_LATEST = "latest"
    private const val KEY_TONIGHT = "tonight"
    const val ACTION_TONIGHT = "com.github.damontecres.wholphin.jellytip.TVROW_TONIGHT"
    const val EXTRA_USER = "jellytip_tvrow_user"

    /** The Tonight card's fixture id: the Sport page opens that game. */
    const val EXTRA_FID = "jellytip_tvrow_fid"
    const val EXTRA_POSITION_MS = "jellytip_tvrow_position_ms"

    private const val SETTINGS = "jellytip_tvrow"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_KIDS = "kids"

    /** The profile (by user id) was seen to be a kids profile on this TV: the launcher default turns cautious. */
    fun noteKid(
        context: Context,
        userId: String?,
    ) {
        if (userId.isNullOrBlank()) return
        val p = context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
        val set = p.getStringSet(KEY_KIDS, emptySet()).orEmpty()
        if (userId !in set) p.edit { putStringSet(KEY_KIDS, set + userId) }
    }

    fun kidsKnown(context: Context): Boolean = context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getStringSet(KEY_KIDS, emptySet()).orEmpty().isNotEmpty()

    /** The Settings switch: the person's choice, else the cautious default (see [JellytipTvRowRules.enabled]). */
    fun isEnabled(context: Context): Boolean {
        val p = context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
        return JellytipTvRowRules.enabled(if (p.contains(KEY_ENABLED)) p.getBoolean(KEY_ENABLED, true) else null, kidsKnown(context))
    }

    /** Turning it off deletes every card now. */
    fun setEnabled(
        context: Context,
        on: Boolean,
    ) {
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit { putBoolean(KEY_ENABLED, on) }
        if (!on) clearAll(context)
    }

    /**
     * Cards from before this version carry the old intent (no profile, no kids check) and Watch Next keeps ids it already has:
     * once per version marker everything is cleared before the first publish, so every card is rebuilt with the new intent.
     */
    fun migrateOnce(context: Context) {
        val p = context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
        if (p.getInt("rows_version", 0) >= ROWS_VERSION) return
        clearAll(context)
        p.edit { putInt("rows_version", ROWS_VERSION) }
    }

    private const val ROWS_VERSION = 2

    /** A card whose item is gone: remove it now (Watch Next and the Recently added channel). */
    fun removeItemCard(
        context: Context,
        itemId: String,
    ) {
        runCatching {
            context.contentResolver.query(WatchNextPrograms.CONTENT_URI, androidx.tvprovider.media.tv.WatchNextProgram.PROJECTION, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    do {
                        val p = androidx.tvprovider.media.tv.WatchNextProgram.fromCursor(c)
                        if (p.internalProviderId == itemId) context.contentResolver.delete(TvContractCompat.buildWatchNextProgramUri(p.id), null, null)
                    } while (c.moveToNext())
                }
            }
            context.contentResolver.query(PreviewPrograms.CONTENT_URI, PreviewProgram.PROJECTION, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    do {
                        val p = PreviewProgram.fromCursor(c)
                        if (p.internalProviderId == itemId) context.contentResolver.delete(TvContractCompat.buildPreviewProgramUri(p.id), null, null)
                    } while (c.moveToNext())
                }
            }
        }.onFailure { Timber.w(it, "TV rows: remove card failed") }
    }

    private val generationCounter = java.util.concurrent.atomic.AtomicLong()

    /** Bumped by every [clearAll]: a worker run that started before it must not write after it. */
    val generation: Long get() = generationCounter.get()

    /** Delete every card this app published (Watch Next and our preview channels' programs); the channels stay. Never throws. */
    fun clearAll(context: Context) {
        generationCounter.incrementAndGet()
        runCatching {
            context.contentResolver.delete(WatchNextPrograms.CONTENT_URI, null, null)
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            listOf(KEY_LATEST, KEY_TONIGHT).forEach { k ->
                prefs.getString(k, null)?.toUri()?.let { ch ->
                    context.contentResolver.delete(TvContractCompat.buildPreviewProgramsUriForChannel(ContentUris.parseId(ch)), null, null)
                }
            }
        }.onFailure { Timber.w(it, "TV rows: clear failed") }
    }

    /** The Tonight channel id, created (and offered to the launcher) on first use. */
    private fun tonightChannel(context: Context): Long? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_TONIGHT, null)?.toUri()?.let { return ContentUris.parseId(it) }
        val channel =
            Channel
                .Builder()
                .setType(Channels.TYPE_PREVIEW)
                .setDisplayName("Tonight")
                .setAppLinkIntent(Intent(context, MainActivity::class.java))
                .build()
        val uri = context.contentResolver.insert(Channels.CONTENT_URI, channel.toContentValues()) ?: return null
        prefs.edit(true) { putString(KEY_TONIGHT, uri.toString()) }
        val id = ContentUris.parseId(uri)
        TvContractCompat.requestChannelBrowsable(context, id)
        return id
    }

    private fun currentTonightId(
        context: Context,
        channelId: Long,
    ): String? =
        context.contentResolver
            .query(TvContractCompat.buildPreviewProgramsUriForChannel(channelId), PreviewProgram.PROJECTION, null, null, null)
            ?.use { c -> if (c.moveToFirst()) PreviewProgram.fromCursor(c).internalProviderId else null }

    /** Apply [JellytipTvRowRules.plan] to the one Tonight card. [game] null = no fresh fixtures known (keeps a live card). */
    fun updateTonight(
        context: Context,
        game: JellytipTvRowRules.Game?,
        nowS: Long,
        userId: String,
        fixturesKnown: Boolean,
    ) {
        runCatching {
            val channelId = tonightChannel(context) ?: return
            val uri = TvContractCompat.buildPreviewProgramsUriForChannel(channelId)
            when (val plan = JellytipTvRowRules.plan(currentTonightId(context, channelId), game, nowS, fixturesKnown)) {
                JellytipTvRowRules.Plan.Keep -> Unit
                JellytipTvRowRules.Plan.Remove -> context.contentResolver.delete(uri, null, null)
                is JellytipTvRowRules.Plan.Replace -> {
                    context.contentResolver.delete(uri, null, null)
                    val g = plan.game
                    val program =
                        PreviewProgram
                            .Builder()
                            .setChannelId(channelId)
                            .setType(PreviewPrograms.TYPE_CLIP)
                            .setInternalProviderId(JellytipTvRowRules.cardId(g))
                            .setTitle(g.title)
                            .setDescription(g.league)
                            .setPosterArtAspectRatio(TvContractCompat.PreviewProgramColumns.ASPECT_RATIO_16_9)
                            .setPosterArtUri(Uri.parse("android.resource://${context.packageName}/${R.mipmap.ic_banner}"))
                            // Opens Game Centre (never a stream)
                            .setIntent(
                                Intent(context, MainActivity::class.java)
                                    .setAction(ACTION_TONIGHT)
                                    .putExtra(EXTRA_USER, userId)
                                    .putExtra(EXTRA_FID, g.fid),
                            ).build()
                    context.contentResolver.insert(PreviewPrograms.CONTENT_URI, program.toContentValues())
                }
            }
        }.onFailure { Timber.w(it, "TV rows: tonight failed") }
    }
}
