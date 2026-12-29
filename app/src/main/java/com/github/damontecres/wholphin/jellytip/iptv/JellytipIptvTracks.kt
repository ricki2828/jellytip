package com.github.damontecres.wholphin.jellytip.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.debug.JellytipNavGate
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.jellytipBottomFade
import com.github.damontecres.wholphin.ui.playback.formatSubtitleDelay
import com.github.damontecres.wholphin.ui.tryRequestFocus
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

/*
 * Audio and subtitles on IPTV films and episodes (web 51a17247 88346993 78801548 e91e1402, TrackMenu): the stream's own
 * tracks, picked through the player's track selection (player UI only: the stream, recovery and the player build are
 * untouched), plus found subtitles ("Get subtitles", "More subtitles…", and Timing while a found subtitle is on).
 */
object IptvTracks {
    data class Option(
        val type: Int,
        val groupIndex: Int,
        val trackIndex: Int,
        val label: String,
        val selected: Boolean,
        /** The group as it was when the menu opened: a pick checks it still sits at [groupIndex]. */
        val group: TrackGroup? = null,
    )

    /** "English · 5.1", "Commentary (English)", "Track 2": the track's own label first, then its language. */
    fun label(
        label: String?,
        language: String?,
        channels: Int,
        n: Int,
    ): String {
        val lang =
            language
                ?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
                ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH).ifBlank { it } }
        val ch =
            when (channels) {
                6 -> "5.1"
                8 -> "7.1"
                else -> null
            }
        val main =
            when {
                !label.isNullOrBlank() && lang != null && !label.contains(lang, ignoreCase = true) -> "$label ($lang)"
                !label.isNullOrBlank() -> label
                lang != null -> lang
                else -> "Track $n"
            }
        return listOfNotNull(main, ch).joinToString(" · ")
    }

    fun options(
        tracks: Tracks,
        type: Int,
    ): List<Option> {
        var n = 0
        return tracks.groups.flatMapIndexed { gi, g ->
            if (g.type != type) return@flatMapIndexed emptyList()
            (0 until g.length).mapNotNull { ti ->
                if (!g.isTrackSupported(ti)) return@mapNotNull null
                val f = g.getTrackFormat(ti)
                n++
                Option(type, gi, ti, label(f.label, f.language, f.channelCount, n), g.isTrackSelected(ti), g.mediaTrackGroup)
            }
        }
    }

    data class SavedAudio(
        val label: String,
        val language: String?,
        val channels: Int,
        val index: Int,
    )

    fun captureSelectedAudio(tracks: Tracks): SavedAudio? {
        var idx = 0
        for (g in tracks.groups) {
            if (g.type != C.TRACK_TYPE_AUDIO) continue
            for (ti in 0 until g.length) {
                if (!g.isTrackSupported(ti)) continue
                val f = g.getTrackFormat(ti)
                val lbl = label(f.label, f.language, f.channelCount, idx + 1)
                if (g.isTrackSelected(ti)) {
                    return SavedAudio(
                        label = lbl,
                        language = f.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED },
                        channels = f.channelCount,
                        index = idx,
                    )
                }
                idx++
            }
        }
        return null
    }

    fun matchSavedAudio(
        tracks: Tracks,
        saved: SavedAudio,
    ): Option? {
        data class Cand(
            val opt: Option,
            val lang: String?,
            val ch: Int,
            val index: Int,
        )
        val cands = ArrayList<Cand>()
        var idx = 0
        for ((gi, g) in tracks.groups.withIndex()) {
            if (g.type != C.TRACK_TYPE_AUDIO) continue
            for (ti in 0 until g.length) {
                if (!g.isTrackSupported(ti)) continue
                val f = g.getTrackFormat(ti)
                val lbl = label(f.label, f.language, f.channelCount, idx + 1)
                val opt = Option(C.TRACK_TYPE_AUDIO, gi, ti, lbl, g.isTrackSelected(ti), g.mediaTrackGroup)
                val lang = f.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
                cands.add(Cand(opt, lang, f.channelCount, idx))
                idx++
            }
        }
        if (cands.isEmpty()) return null
        return cands.firstOrNull { it.opt.label == saved.label && it.lang == saved.language && it.ch == saved.channels }?.opt
            ?: saved.language?.let { l -> cands.firstOrNull { it.lang == l && it.ch == saved.channels }?.opt }
            ?: cands.firstOrNull { it.opt.label == saved.label }?.opt
            ?: cands.getOrNull(saved.index)?.opt
    }

    fun pick(
        player: Player,
        o: Option,
    ) {
        // The tracks may have been republished since the menu opened: find the same group again (or do nothing)
        val group =
            player.currentTracks.groups.getOrNull(o.groupIndex)?.takeIf { it.type == o.type && (o.group == null || it.mediaTrackGroup == o.group) }
                ?: player.currentTracks.groups.firstOrNull { it.type == o.type && o.group != null && it.mediaTrackGroup == o.group }
                ?: return
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(o.type, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, o.trackIndex))
                .build()
        JellytipTrace.player("iptv", "track pick type=${o.type} ${o.label}")
    }

    fun subtitlesOff(player: Player) {
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        JellytipTrace.player("iptv", "subtitles off")
    }

    /** Which page's [applyPrefs] is in force (a page puts the parameters back only while it is its own). */
    @Volatile
    var appliedBy: String? = null

    /** The parameters before the first IPTV page of a chain (copy swaps) changed them. */
    @Volatile
    private var original: TrackSelectionParameters? = null

    /**
     * On open: the person's preferred audio languages, no picks left over from another title. Subtitles are not turned on
     * by language (an English film with English subtitle prefs would always get them): forced tracks still show, and the
     * menu turns them on. Returns the parameters before, for [owner] to put back when its page goes.
     */
    fun applyPrefs(
        player: Player,
        audioLangs: List<String>,
        owner: String,
    ): TrackSelectionParameters {
        // Another IPTV page's settings are in force (copy swap): what goes back later is still the original (Live TV's)
        val before = if (appliedBy != null) original ?: player.trackSelectionParameters else player.trackSelectionParameters
        original = before
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setPreferredAudioLanguages(*audioLangs.toTypedArray())
                .build()
        appliedBy = owner
        return before
    }
}

/** The menu's two columns (Audio | Subtitles): plain data, so the layout rules are testable. */
object IptvTrackColumns {
    const val KEY_OFF = "sub:off"
    const val KEY_NO_SUBS = "sub:none"
    const val KEY_EXTERNAL = "sub:ext"
    const val KEY_GET = "sub:get"
    const val KEY_MORE = "sub:more"
    const val KEY_TIMING = "sub:timing"
    const val KEY_AUTO_MATCH = "sub:automatch"

    enum class Action {
        TRACK,
        OFF,
        EXTERNAL,
        GET_SUBTITLES,
        MORE_SUBTITLES,
        TIMING,
        AUTO_MATCH,
        NOTE,
    }

    /** External-subtitle state for the Subtitles column (supported = films & episodes only). */
    data class ExternalState(
        val supported: Boolean,
        /** What the row says: "English · Found". */
        val trackLabel: String? = null,
        /** The release name, on the quiet line under it. */
        val trackRelease: String? = null,
        val active: Boolean = false,
        val offsetMs: Long = 0L,
        val busy: Boolean = false,
        val unavailable: Boolean = false,
        val syncUnavailable: Boolean = false,
    )

    data class Entry(
        val label: String,
        val selected: Boolean,
        /** The track to pick; null = subtitles Off (when [off]) or an action / note. */
        val option: IptvTracks.Option? = null,
        val off: Boolean = false,
        val key: String = label,
        val supporting: String? = null,
        val action: Action =
            when {
                off -> Action.OFF
                option != null -> Action.TRACK
                else -> Action.NOTE
            },
    ) {
        val pickable: Boolean get() = action != Action.NOTE
    }

    fun audio(audio: List<IptvTracks.Option>): List<Entry> =
        if (audio.isEmpty()) {
            listOf(Entry("This stream has one track", selected = true, key = "aud:one", action = Action.NOTE))
        } else {
            audio.map { Entry(it.label, it.selected, option = it, key = "aud:${it.groupIndex}:${it.trackIndex}", action = Action.TRACK) }
        }

    /**
     * Subtitles column: Off, the stream's own, the found one, then Get subtitles, More subtitles…,
     * Subtitle timing (only while a found one is on). Live channels, catch-up, recordings and unavailable servers omit the actions.
     */
    fun subtitles(
        subs: List<IptvTracks.Option>,
        external: ExternalState? = null,
    ): List<Entry> {
        val extLabel = external?.trackLabel?.takeIf { it.isNotBlank() }
        val extActive = external?.active == true && extLabel != null
        val rows = ArrayList<Entry>()
        rows.add(
            Entry(
                label = "Off",
                selected = !extActive && subs.none { it.selected },
                off = true,
                key = KEY_OFF,
                action = Action.OFF,
            ),
        )
        if (subs.isEmpty()) {
            if (extLabel == null) {
                rows.add(Entry("No subtitles in this stream", selected = false, key = KEY_NO_SUBS, action = Action.NOTE))
            }
        } else {
            subs.forEach {
                rows.add(
                    Entry(
                        label = it.label,
                        selected = !extActive && it.selected,
                        option = it,
                        key = "sub:${it.groupIndex}:${it.trackIndex}",
                        action = Action.TRACK,
                    ),
                )
            }
        }
        if (extLabel != null) {
            rows.add(
                Entry(
                    label = extLabel,
                    supporting = external.trackRelease?.takeIf { it.isNotBlank() },
                    selected = extActive,
                    key = KEY_EXTERNAL,
                    action = Action.EXTERNAL,
                ),
            )
        }
        if (external != null && external.supported && !external.unavailable) {
            rows.add(
                Entry(
                    label = if (external.busy) "Searching for subtitles…" else "Get subtitles",
                    selected = false,
                    key = KEY_GET,
                    supporting = if (external.busy) null else "Find and apply the best match",
                    action = Action.GET_SUBTITLES,
                ),
            )
            rows.add(
                Entry(
                    label = "More subtitles…",
                    selected = false,
                    key = KEY_MORE,
                    action = Action.MORE_SUBTITLES,
                ),
            )
            if (extActive) {
                rows.add(
                    Entry(
                        label = "Subtitle timing",
                        selected = false,
                        key = KEY_TIMING,
                        supporting = formatSubtitleDelay(external.offsetMs.milliseconds),
                        action = Action.TIMING,
                    ),
                )
                if (!external.syncUnavailable) {
                    rows.add(
                        Entry(
                            label = AUTO_MATCH_ROW_TITLE,
                            selected = false,
                            key = KEY_AUTO_MATCH,
                            supporting = AUTO_MATCH_ROW_HINT,
                            action = Action.AUTO_MATCH,
                        ),
                    )
                }
            }
        }
        return rows
    }

    /** Where focus starts (or recovers to) in a column: [preferredKey] if pickable, else the current pick, else the first pickable row. */
    fun focusIndex(
        column: List<Entry>,
        preferredKey: String? = null,
    ): Int {
        if (preferredKey != null) {
            val hit = column.indexOfFirst { it.key == preferredKey && it.pickable }
            if (hit >= 0) return hit
        }
        return column.indexOfFirst { it.selected && it.pickable }.takeIf { it >= 0 }
            ?: column.indexOfFirst { it.pickable }.coerceAtLeast(0)
    }
}

/** Callbacks for found-subtitle actions inside [IptvTrackMenu] (omitted on recordings / live / catch-up). */
data class IptvTrackMenuActions(
    val onPickOff: () -> Unit = {},
    val onPickEmbedded: () -> Unit = {},
    val onPickExternal: () -> Unit = {},
    val onGetSubtitles: () -> Unit = {},
    val onMoreSubtitles: () -> Unit = {},
    val onTiming: () -> Unit = {},
    val onAutoMatch: () -> Unit = {},
)

/** The menu: Audio | Subtitles side by side (Left / Right between them), ✓ marks what plays now, Off tops Subtitles. */
@Composable
fun IptvTrackMenu(
    player: Player,
    onDismiss: () -> Unit,
    external: IptvTrackColumns.ExternalState? = null,
    actions: IptvTrackMenuActions = IptvTrackMenuActions(),
    initialSubtitleFocusKey: String? = null,
) {
    var tracks by remember(player) { mutableStateOf(player.currentTracks) }
    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onTracksChanged(newTracks: Tracks) {
                    tracks = newTracks
                }
            }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val audio = remember(tracks) { IptvTrackColumns.audio(IptvTracks.options(tracks, C.TRACK_TYPE_AUDIO)) }
    val subs = remember(tracks, external) { IptvTrackColumns.subtitles(IptvTracks.options(tracks, C.TRACK_TYPE_TEXT), external) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        IptvTrackMenuBody(
            audio = audio,
            subs = subs,
            initialSubtitleFocusKey = initialSubtitleFocusKey,
            onPickAudio = { e ->
                e.option?.let { IptvTracks.pick(player, it) }
                onDismiss()
            },
            onPickSubtitle = { e ->
                when (e.action) {
                    IptvTrackColumns.Action.OFF -> {
                        IptvTracks.subtitlesOff(player)
                        actions.onPickOff()
                        onDismiss()
                    }

                    IptvTrackColumns.Action.TRACK -> {
                        actions.onPickEmbedded()
                        e.option?.let { IptvTracks.pick(player, it) }
                        onDismiss()
                    }

                    IptvTrackColumns.Action.EXTERNAL -> {
                        actions.onPickExternal()
                        onDismiss()
                    }

                    IptvTrackColumns.Action.GET_SUBTITLES -> {
                        if (external?.busy != true) {
                            actions.onGetSubtitles()
                            onDismiss()
                        }
                    }

                    IptvTrackColumns.Action.MORE_SUBTITLES -> {
                        actions.onMoreSubtitles()
                    }

                    IptvTrackColumns.Action.TIMING -> {
                        actions.onTiming()
                    }

                    IptvTrackColumns.Action.AUTO_MATCH -> {
                        actions.onAutoMatch()
                    }

                    IptvTrackColumns.Action.NOTE -> {}
                }
            },
        )
    }
}

/** Pure side-by-side Audio | Subtitles menu body (reused by [IptvTrackMenu] and Roborazzi picture tests). */
@Composable
internal fun IptvTrackMenuBody(
    audio: List<IptvTrackColumns.Entry>,
    subs: List<IptvTrackColumns.Entry>,
    onPickAudio: (IptvTrackColumns.Entry) -> Unit,
    onPickSubtitle: (IptvTrackColumns.Entry) -> Unit,
    modifier: Modifier = Modifier,
    initialSubtitleFocusKey: String? = null,
) {
    // Returning from More subtitles / Timing starts in Subtitles; otherwise Audio when it has selectable tracks
    val audioFirst = initialSubtitleFocusKey == null && audio.any { it.pickable }
    var activeColumn by remember { mutableStateOf(if (audioFirst) "Audio" else "Subtitles") }
    Row(
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        modifier =
            modifier
                .testTag("iptv-track-menu-body")
                .width(720.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF151515))
                .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        TrackColumn(
            title = "Audio",
            entries = audio,
            modifier = Modifier.weight(1f),
            autoFocus = audioFirst,
            isActiveColumn = activeColumn == "Audio",
            onColumnActive = { activeColumn = "Audio" },
            preferredKey = null,
            onPick = onPickAudio,
        )
        TrackColumn(
            title = "Subtitles",
            entries = subs,
            modifier = Modifier.weight(1f),
            autoFocus = !audioFirst,
            isActiveColumn = activeColumn == "Subtitles",
            onColumnActive = { activeColumn = "Subtitles" },
            preferredKey = initialSubtitleFocusKey,
            onPick = onPickSubtitle,
        )
    }
}

@Composable
private fun TrackColumn(
    title: String,
    entries: List<IptvTrackColumns.Entry>,
    modifier: Modifier,
    autoFocus: Boolean,
    isActiveColumn: Boolean,
    onColumnActive: () -> Unit,
    preferredKey: String?,
    onPick: (IptvTrackColumns.Entry) -> Unit,
) {
    val first = remember(entries, preferredKey) { IptvTrackColumns.focusIndex(entries, preferredKey) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = first)
    val requesters = remember { HashMap<String, FocusRequester>() }
    var focusedKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            val target = entries.getOrNull(first) ?: return@LaunchedEffect
            listState.scrollToItem(first)
            withFrameNanos { }
            requesters.getOrPut(target.key) { FocusRequester() }.tryRequestFocus()
        }
    }

    // Keep focus valid whenever the list changes (e.g., search finishes, late tracks arrive, or options vanish on unavailable)
    LaunchedEffect(entries) {
        val cur = focusedKey
        if (isActiveColumn && cur != null && entries.none { it.key == cur && it.pickable }) {
            val targetIdx = IptvTrackColumns.focusIndex(entries, preferredKey)
            val target = entries.getOrNull(targetIdx) ?: return@LaunchedEffect
            listState.scrollToItem(targetIdx)
            withFrameNanos { }
            requesters.getOrPut(target.key) { FocusRequester() }.tryRequestFocus()
        }
    }

    Column(
        modifier
            .onFocusChanged { if (it.hasFocus) onColumnActive() }
            .focusGroup()
            .focusRestorer(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            title,
            color = JellytipPalette.Vanilla.copy(alpha = 0.7f),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 12.dp, bottom = 6.dp),
        )
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = 4.dp, bottom = 14.dp, start = 4.dp, end = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.heightIn(max = 460.dp).jellytipBottomFade(listState, 28.dp).testTag("iptv-track-col-$title"),
        ) {
            itemsIndexed(entries, key = { _, e -> e.key }) { _, e ->
                val requester = requesters.getOrPut(e.key) { FocusRequester() }
                ListItem(
                    selected = e.selected,
                    enabled = e.pickable,
                    onClick = {
                        JellytipNavGate.markOk()
                        onPick(e)
                    },
                    scale = ListItemDefaults.scale(focusedScale = 1f),
                    headlineContent = { Text(e.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent =
                        if (e.supporting != null) {
                            { Text(e.supporting, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        } else {
                            null
                        },
                    trailingContent = { if (e.selected) Text("✓") },
                    // Notes ("one track", "no subtitles") are not stops for the D-pad
                    modifier =
                        Modifier
                            .focusProperties { canFocus = e.pickable }
                            .focusRequester(requester)
                            .onFocusChanged { if (it.isFocused) focusedKey = e.key },
                )
            }
        }
    }
}
