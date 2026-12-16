package com.github.damontecres.wholphin.ui.components

import android.content.res.Resources
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.ChosenStreams
import com.github.damontecres.wholphin.data.model.AudioItem
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.ItemPlayback
import com.github.damontecres.wholphin.data.model.Person
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipCinemaSheet
import com.github.damontecres.wholphin.jellytip.JellytipCinemaSheetModel
import com.github.damontecres.wholphin.jellytip.JellytipSheetRow
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleMenu
import com.github.damontecres.wholphin.ui.FontAwesome
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.delete.jellytipDeleteLabel
import com.github.damontecres.wholphin.jellytip.subtitles.JellytipSeasonSubtitles
import com.github.damontecres.wholphin.preferences.PlayerBackend
import com.github.damontecres.wholphin.ui.letNotEmpty
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.util.supportedPlayableTypes
import com.github.damontecres.wholphin.util.supportedShufflableTypes
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import kotlin.time.Duration

sealed interface ContextMenu {
    data class ForBaseItem(
        val fromLongClick: Boolean,
        val item: BaseItem,
        val index: Int = UNSPECIFIED_INDEX,
        val chosenStreams: ChosenStreams?,
        val showGoTo: Boolean,
        val showStreamChoices: Boolean,
        val canDelete: Boolean,
        val canRemoveContinueWatching: Boolean,
        val canRemoveNextUp: Boolean,
        val actions: ContextMenuActions,
        val showRemoveFromPlaylist: Boolean = false,
        /** Jellytip: page-specific entries drawn before the standard ones (the series page's "Details" on an episode). */
        val leadingItems: List<DialogItem> = emptyList(),
        /** Jellytip: page-specific entries drawn after the standard ones (the series page's "Discover"). */
        val trailingItems: List<DialogItem> = emptyList(),
        /** Jellytip: page lines for the CinemaSheet, first in the viewer block (Prev / Next episode, Play double feature). */
        val leadingRows: List<JellytipSheetRow> = emptyList(),
        /** Jellytip: page lines for the CinemaSheet, last in the viewer block. */
        val trailingRows: List<JellytipSheetRow> = emptyList(),
        /** Jellytip: opened by a details page's ⋯: lines that repeat the hero (Play / Resume, My list) are left out. */
        val fromHero: Boolean = false,
    ) : ContextMenu

    data class ForPerson(
        val fromLongClick: Boolean,
        val person: Person,
        val actions: PersonContextActions,
    ) : ContextMenu

    data class ForMusic(
        val fromLongClick: Boolean,
        val item: BaseItem,
        val index: Int,
        val canDelete: Boolean,
        val canRemoveFromQueue: Boolean,
        val actions: MusicContextActions,
        val showRemoveFromPlaylist: Boolean = false,
        val showGoTo: Boolean = false,
    ) : ContextMenu

    data class ForQueue(
        val fromLongClick: Boolean,
        val item: AudioItem,
        val index: Int,
        val actions: QueueContextActions,
    ) : ContextMenu

    companion object {
        const val UNSPECIFIED_INDEX = -12
    }
}

data class ContextMenuActions(
    val navigateTo: (Destination) -> Unit,
    val onShowOverview: (BaseItem) -> Unit,
    val onClickWatch: (UUID, Boolean) -> Unit,
    val onClickFavorite: (UUID, Boolean) -> Unit,
    val onClickAddPlaylist: (UUID) -> Unit,
    val onSendMediaInfo: (UUID) -> Unit,
    val onDeleteItem: (BaseItem) -> Unit,
    val onChooseVersion: (BaseItem, MediaSourceInfo) -> Unit,
    val onChooseTracks: (ChosenTrackResult) -> Unit,
    val onClearChosenStreams: (ChosenStreams?) -> Unit,
    val onClickGoTo: (BaseItem) -> Unit = { navigateTo(it.destination()) },
    val onChangeStill: ((BaseItem) -> Unit)? = null,
    val onShowSubtitles: ((BaseItem) -> Unit)? = null,
    val onClickRemoveFromNextUp: (BaseItem) -> Unit = {},
    val onClickAddToQueue: (BaseItem) -> Unit = {},
    val onRemoveFromPlaylist: (Int, UUID) -> Unit = { _, _ -> },
)

data class PersonContextActions(
    val navigateTo: (Destination) -> Unit,
    val onClickFavorite: (UUID, Boolean) -> Unit,
)

data class MusicContextActions(
    val navigateTo: (Destination) -> Unit,
    val onClickPlay: (Int, BaseItem) -> Unit,
    val onClickPlayNext: (Int, BaseItem) -> Unit,
    val onClickFavorite: (UUID, Boolean) -> Unit,
    val onClickAddPlaylist: (UUID) -> Unit,
    val onDeleteItem: (BaseItem) -> Unit,
    val onClickAddToQueue: (BaseItem) -> Unit,
    val onClickRemoveFromQueue: (Int, BaseItem) -> Unit,
    val onClickGoToAlbum: (UUID) -> Unit = {
        navigateTo.invoke(Destination.MediaItem(itemId = it, type = BaseItemKind.MUSIC_ALBUM))
    },
    val onClickGoToArtist: (UUID) -> Unit = {
        navigateTo.invoke(Destination.MediaItem(itemId = it, type = BaseItemKind.MUSIC_ARTIST))
    },
    val onRemoveFromPlaylist: (Int, UUID) -> Unit = { _, _ -> },
)

data class QueueContextActions(
    val onNavigate: (Destination) -> Unit,
    val onClickPlay: (Int, AudioItem) -> Unit,
    val onClickPlayNext: (Int, AudioItem) -> Unit,
    val onClickGoToAlbum: (java.util.UUID) -> Unit = {
        onNavigate.invoke(Destination.MediaItem(itemId = it, type = BaseItemKind.MUSIC_ALBUM))
    },
    val onClickGoToArtist: (java.util.UUID) -> Unit = {
        onNavigate.invoke(Destination.MediaItem(itemId = it, type = BaseItemKind.MUSIC_ARTIST))
    },
    val onClickRemoveFromQueue: (Int, AudioItem) -> Unit,
)

data class ChosenTrackResult(
    val item: BaseItem,
    val streamType: MediaStreamType,
    val trackIndex: Int,
    val itemPlayback: ItemPlayback?,
)

@Composable
fun ContextMenuDialog(
    onDismissRequest: () -> Unit,
    contextMenu: ContextMenu,
    getMediaSource: ((dto: BaseItemDto, itemPlayback: ItemPlayback?) -> MediaSourceInfo?)?,
    preferredSubtitleLanguage: String?,
) {
    when (contextMenu) {
        is ContextMenu.ForBaseItem -> {
            ContextMenu(
                onDismissRequest,
                contextMenu,
                getMediaSource,
                preferredSubtitleLanguage,
                contextMenu.actions,
            )
        }

        is ContextMenu.ForPerson -> {
            ContextMenu(
                onDismissRequest = onDismissRequest,
                item = contextMenu,
                actions = contextMenu.actions,
            )
        }

        is ContextMenu.ForMusic -> {
            ContextMenu(
                onDismissRequest = onDismissRequest,
                item = contextMenu,
                actions = contextMenu.actions,
            )
        }

        is ContextMenu.ForQueue -> {
            ContextMenu(
                onDismissRequest = onDismissRequest,
                item = contextMenu,
                actions = contextMenu.actions,
            )
        }
    }
}

@Composable
fun ContextMenu(
    onDismissRequest: () -> Unit,
    contextMenu: ContextMenu.ForBaseItem,
    getMediaSource: ((dto: BaseItemDto, itemPlayback: ItemPlayback?) -> MediaSourceInfo?)?,
    preferredSubtitleLanguage: String?,
    actions: ContextMenuActions,
) {
    val item = contextMenu.item
    val chosenStreams = contextMenu.chosenStreams
    val resources = LocalResources.current
    var chooseVersion by remember { mutableStateOf<DialogParams?>(null) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showPlayWithDialog by remember { mutableStateOf(false) }

    val sheetRows =
        remember(resources, item, chosenStreams) {
            buildContextMenuItems(
                resources = resources,
                item = item,
                watched = item.played,
                favorite = item.favorite,
                seriesId = item.data.seriesId,
                sourceId = chosenStreams?.source?.id?.toUUIDOrNull(),
                canClearChosenStreams =
                    chosenStreams.let {
                        it?.itemPlayback != null ||
                            it?.audioStc?.isNotEmpty() == true ||
                            it?.subtitleStc?.isNotEmpty() == true
                    },
                contextMenu = contextMenu,
                actions = actions,
                onChooseVersion = {
                    chooseVersion =
                        chooseVersionParams(
                            resources,
                            item.data.mediaSources.orEmpty(),
                            chosenStreams?.source?.id?.toUUIDOrNull(),
                        ) { idx ->
                            val source = item.data.mediaSources!![idx]
                            actions.onChooseVersion.invoke(item, source)
                            onDismissRequest.invoke()
                        }
                },
                onChooseTracks = { type ->
                    getMediaSource
                        ?.invoke(
                            item.data,
                            chosenStreams?.itemPlayback,
                        )?.let { source ->
                            chooseVersion =
                                chooseStream(
                                    resources = resources,
                                    streams = source.mediaStreams.orEmpty(),
                                    type = type,
                                    streamChoice =
                                        if (type == MediaStreamType.AUDIO) {
                                            chosenStreams?.audioStream
                                        } else {
                                            chosenStreams?.subtitleStream
                                        },
                                    onClick = { trackIndex ->
                                        actions.onChooseTracks.invoke(
                                            ChosenTrackResult(
                                                item = item,
                                                streamType = type,
                                                trackIndex = trackIndex,
                                                itemPlayback = chosenStreams?.itemPlayback,
                                            ),
                                        )
                                        onDismissRequest.invoke()
                                    },
                                    preferredSubtitleLanguage = preferredSubtitleLanguage,
                                )
                        }
                },
                onShowOverview = { actions.onShowOverview.invoke(item) },
                onClearChosenStreams = {
                    actions.onClearChosenStreams.invoke(chosenStreams)
                },
                onClickDelete = { showDeleteDialog = true },
                onClickPlayWith = { showPlayWithDialog = true },
            )
        }
    // System 2030: the unified CinemaSheet (right-side panel, Viewer actions / Library admin) replaces the old popup;
    // the follow-up pickers below open over it, as they did over the popup
    JellytipCinemaSheet(
        title = item.title ?: "",
        rows = sheetRows,
        onDismissRequest = onDismissRequest,
        waitToLoad = contextMenu.fromLongClick,
    )
    if (chooseVersion != null) {
        chooseVersion?.let { params ->
            DialogPopup(
                showDialog = true,
                title = params.title,
                dialogItems = params.items,
                onDismissRequest = { chooseVersion = null },
                dismissOnClick = true,
                waitToLoad = params.fromLongClick,
                elevation = 3.dp,
            )
        }
    }
    if (showDeleteDialog) {
        ConfirmDeleteDialog(
            itemTitle = item.jellytipDeleteLabel(),
            item = item,
            onCancel = { showDeleteDialog = false },
            onConfirm = {
                actions.onDeleteItem.invoke(item)
                onDismissRequest.invoke()
            },
            elevation = 3.dp,
        )
    }
    if (showPlayWithDialog) {
        val dialogItems =
            remember {
                buildPlayWith(resources) { transcode, backend ->
                    onDismissRequest.invoke()
                    actions.navigateTo(
                        Destination.Playback(
                            itemId = item.id,
                            positionMs = item.resumeMs,
                            forceTranscoding = transcode,
                            backend = backend,
                        ),
                    )
                }
            }
        DialogPopup(
            showDialog = true,
            title = stringResource(R.string.play_with),
            dialogItems = dialogItems,
            onDismissRequest = { showPlayWithDialog = false },
            dismissOnClick = true,
            waitToLoad = false,
            elevation = 3.dp,
        )
    }
}

/** A page's own menu line (Details, Discover, Recommend to…) as a CinemaSheet line: its headline is drawn as the label. */
fun DialogItem.asSheetRow(): JellytipSheetRow =
    JellytipSheetRow(
        id = JellytipCinemaSheetModel.Id.PAGE,
        label = "",
        enabled = enabled,
        dismissOnClick = dismissOnClick,
        content = headlineContent,
        onClick = onClick,
    )

/** Title-menu ids map 1:1 onto CinemaSheet ids (same strings). */
private fun sheetIdOf(titleMenuId: String): String =
    when (titleMenuId) {
        JellytipTitleMenu.Id.PLAY -> JellytipCinemaSheetModel.Id.PLAY
        JellytipTitleMenu.Id.PLAY_FROM_START -> JellytipCinemaSheetModel.Id.PLAY_FROM_START
        JellytipTitleMenu.Id.DETAILS -> JellytipCinemaSheetModel.Id.DETAILS
        JellytipTitleMenu.Id.MY_LIST -> JellytipCinemaSheetModel.Id.MY_LIST
        JellytipTitleMenu.Id.WATCHED -> JellytipCinemaSheetModel.Id.WATCHED
        JellytipTitleMenu.Id.LIKE -> JellytipCinemaSheetModel.Id.LIKE
        JellytipTitleMenu.Id.NOT_FOR_ME -> JellytipCinemaSheetModel.Id.NOT_FOR_ME
        JellytipTitleMenu.Id.NOT_INTERESTED -> JellytipCinemaSheetModel.Id.NOT_INTERESTED
        JellytipTitleMenu.Id.PLAY_OTHER -> JellytipCinemaSheetModel.Id.PLAY_OTHER
        else -> titleMenuId
    }

/**
 * One line of the shared title menu as a CinemaSheet line: the library menu and the IPTV tile / details menu both build
 * their common block through this, so the two read the same. [positionMs] is where Resume picks up (its hint).
 */
internal fun titleMenuSheetRow(
    id: String,
    label: String,
    inProgress: Boolean,
    positionMs: Long,
    onClick: () -> Unit,
): JellytipSheetRow =
    JellytipSheetRow(
        id = sheetIdOf(id),
        label = label,
        hint = JellytipCinemaSheetModel.titleMenuHint(sheetIdOf(id), inProgress, positionMs),
        dismissOnClick = true,
        onClick = onClick,
    )

/**
 * Jellytip: the common block of the title menu (Play / Resume, Play from start, Details, My list, watched, taste, Play from
 * the other source) as sheet lines, from the pure [JellytipTitleMenu] model. The library-only extras follow in the caller.
 */
private fun titleMenuItems(
    contextMenu: ContextMenu.ForBaseItem,
    item: BaseItem,
    watched: Boolean,
    favorite: Boolean,
    actions: ContextMenuActions,
    resources: Resources,
): List<JellytipSheetRow> {
    val me = com.github.damontecres.wholphin.jellytip.me.JellytipMe
    val tasteOk = me.available.value && item.type in setOf(BaseItemKind.MOVIE, BaseItemKind.SERIES, BaseItemKind.EPISODE)
    val thumb = if (tasteOk) me.thumbOf(item.id) else 0
    val off = tasteOk && me.isNotInterested(item.id)
    // The title's IPTV copies, when the app has been told about them (a row's sourcesById); films only (an IPTV series cannot start without its page)
    val now = System.currentTimeMillis() / 1000
    val iptvCopies =
        if (item.type == BaseItemKind.MOVIE) {
            com.github.damontecres.wholphin.jellytip.cards.JellytipTitleSources
                .iptvFor(item.id.toString())
        } else {
            emptyList()
        }
    val failed: (String) -> Boolean = { id ->
        com.github.damontecres.wholphin.jellytip.iptv.IptvStreamFail
            .failedLately(com.github.damontecres.wholphin.jellytip.iptv.IptvStreamFail.failOf(id, null), now)
    }
    val bestIptv = JellytipTitleMenu.bestIptv(iptvCopies, failed)
    val inProgress = item.playbackPosition > Duration.ZERO
    val state =
        JellytipTitleMenu.State(
            canPlay = item.type in supportedPlayableTypes,
            inProgress = inProgress,
            inMyList = favorite,
            watched = watched,
            showDetails = contextMenu.showGoTo && item.type != BaseItemKind.AUDIO,
            // The hero has My list (and Play) of its own: the ⋯ sheet does not repeat them
            showMyList = !contextMenu.fromHero,
            tasteAvailable = tasteOk,
            thumb = thumb,
            notInterested = off,
            other = JellytipTitleMenu.otherForLibraryTile(iptvCopies, failed),
        )
    return JellytipTitleMenu.common(state).filterNot { contextMenu.fromHero && it.id == JellytipTitleMenu.Id.PLAY }.mapNotNull { entry ->
        val label = JellytipTitleMenu.localized(entry.label, resources)
        val onClick: (() -> Unit)? =
            when (entry.id) {
                JellytipTitleMenu.Id.PLAY -> {
                    { actions.navigateTo(Destination.Playback(item.id, item.playbackPosition.inWholeMilliseconds)) }
                }

                JellytipTitleMenu.Id.PLAY_FROM_START -> {
                    { actions.navigateTo(Destination.Playback(item.id, 0L)) }
                }

                JellytipTitleMenu.Id.DETAILS -> {
                    { actions.onClickGoTo(item) }
                }

                JellytipTitleMenu.Id.MY_LIST -> {
                    { actions.onClickFavorite.invoke(item.id, !favorite) }
                }

                JellytipTitleMenu.Id.WATCHED -> {
                    { actions.onClickWatch.invoke(item.id, !watched) }
                }

                JellytipTitleMenu.Id.LIKE -> {
                    { me.thumb(item.id, if (thumb == 1) 0 else 1) }
                }

                JellytipTitleMenu.Id.NOT_FOR_ME -> {
                    { me.thumb(item.id, if (thumb == -1) 0 else -1) }
                }

                JellytipTitleMenu.Id.NOT_INTERESTED -> {
                    { me.setNotInterested(item.id, !off) }
                }

                JellytipTitleMenu.Id.PLAY_OTHER ->
                    bestIptv?.let { best ->
                        {
                            // The same call the IPTV details Play makes for a film (the server's order, minus a copy that failed lately); starts at 0
                            actions.navigateTo(Destination.JellytipIptvPlay(title = item.title ?: "", vodId = best.id, resumeMs = 0L))
                        }
                    }

                else -> null
            }
        onClick?.let { titleMenuSheetRow(entry.id, label, inProgress, item.playbackPosition.inWholeMilliseconds, it) }
    }
}

/**
 * One line of the shared title menu as a dialog item, with the icon for its id (kept for any popup that still draws the
 * title menu; the library and IPTV menus now draw it in the CinemaSheet through [titleMenuSheetRow]).
 */
internal fun titleMenuDialogItem(
    id: String,
    label: String,
    favorite: Boolean,
    watched: Boolean,
    onClick: () -> Unit,
): DialogItem =
    when (id) {
        JellytipTitleMenu.Id.PLAY, JellytipTitleMenu.Id.PLAY_OTHER -> DialogItem(label, Icons.Default.PlayArrow, dismissOnClick = true, onClick = onClick)
        JellytipTitleMenu.Id.PLAY_FROM_START -> DialogItem(label, Icons.Default.Refresh, dismissOnClick = true, onClick = onClick)
        JellytipTitleMenu.Id.DETAILS -> DialogItem(label, Icons.Default.ArrowForward, dismissOnClick = true, onClick = onClick)
        JellytipTitleMenu.Id.MY_LIST ->
            DialogItem(
                headlineContent = { Text(label) },
                leadingContent = {
                    Text(
                        text = stringResource(R.string.fa_heart),
                        fontFamily = FontAwesome,
                        color = if (favorite) Color.Red else Color.Unspecified,
                    )
                },
                onClick = onClick,
                dismissOnClick = true,
            )
        JellytipTitleMenu.Id.WATCHED -> DialogItem(label, if (watched) R.string.fa_eye else R.string.fa_eye_slash, dismissOnClick = true, onClick = onClick)
        JellytipTitleMenu.Id.LIKE -> DialogItem(label, R.string.fa_heart, dismissOnClick = true, onClick = onClick)
        else -> DialogItem(label, R.string.fa_eye_slash, dismissOnClick = true, onClick = onClick)
    }

private fun buildContextMenuItems(
    resources: Resources,
    contextMenu: ContextMenu.ForBaseItem,
    item: BaseItem,
    seriesId: UUID?,
    sourceId: UUID?,
    watched: Boolean,
    favorite: Boolean,
    canClearChosenStreams: Boolean,
    actions: ContextMenuActions,
    onChooseVersion: () -> Unit,
    onChooseTracks: (MediaStreamType) -> Unit,
    onShowOverview: () -> Unit,
    onClearChosenStreams: () -> Unit,
    onClickDelete: () -> Unit,
    onClickPlayWith: () -> Unit,
): List<JellytipSheetRow> =
    buildList {
        val id = JellytipCinemaSheetModel.Id
        addAll(contextMenu.leadingRows)
        addAll(contextMenu.leadingItems.map { it.asSheetRow() })
        // Jellytip: the block every title's hold-OK menu shares (library and IPTV tiles), built by JellytipTitleMenu
        addAll(titleMenuItems(contextMenu, item, watched, favorite, actions, resources))
        if (item.type in supportedShufflableTypes) {
            add(
                JellytipSheetRow(id.SHUFFLE, resources.getString(R.string.shuffle)) {
                    actions.navigateTo(
                        Destination.PlaybackList(
                            itemId = item.id,
                            shuffle = true,
                        ),
                    )
                },
            )
        }
        if (contextMenu.showStreamChoices) {
            item.data.mediaSources?.letNotEmpty { sources ->
                val source =
                    sourceId?.let { sources.firstOrNull { it.id?.toUUIDOrNull() == sourceId } }
                        ?: sources.firstOrNull()
                source?.mediaStreams?.letNotEmpty { streams ->
                    val audioCount = streams.count { it.type == MediaStreamType.AUDIO }
                    val subtitleCount = streams.count { it.type == MediaStreamType.SUBTITLE }
                    if (audioCount > 1) {
                        add(
                            JellytipSheetRow(
                                id = id.AUDIO,
                                label = resources.getString(R.string.choose_stream, resources.getString(R.string.audio)),
                                hint = JellytipCinemaSheetModel.count(audioCount, "track", "tracks"),
                                dismissOnClick = false,
                            ) {
                                onChooseTracks.invoke(MediaStreamType.AUDIO)
                            },
                        )
                    }
                    if (subtitleCount > 0) {
                        add(
                            JellytipSheetRow(
                                id = id.SUBTITLE_TRACK,
                                label = resources.getString(R.string.choose_stream, resources.getString(R.string.subtitles)),
                                hint = JellytipCinemaSheetModel.count(subtitleCount, "track", "tracks"),
                                dismissOnClick = false,
                            ) {
                                onChooseTracks.invoke(MediaStreamType.SUBTITLE)
                            },
                        )
                    }
                }
                if (sources.size > 1) {
                    add(
                        JellytipSheetRow(
                            id = id.VERSION,
                            label = resources.getString(R.string.choose_stream, resources.getString(R.string.version)),
                            hint = JellytipCinemaSheetModel.count(sources.size, "version", "versions", min = 2),
                            dismissOnClick = false,
                        ) {
                            onChooseVersion.invoke()
                        },
                    )
                }
            }
        }
        if (item.type == BaseItemKind.MUSIC_ALBUM || item.type == BaseItemKind.AUDIO) {
            add(
                JellytipSheetRow(id.ADD_TO_QUEUE, resources.getString(R.string.add_to_queue)) {
                    actions.onClickAddToQueue(item)
                },
            )
        }
        if (contextMenu.showRemoveFromPlaylist) {
            add(
                JellytipSheetRow(id.REMOVE_FROM_PLAYLIST, resources.getString(R.string.remove_from_playlist)) {
                    actions.onRemoveFromPlaylist.invoke(contextMenu.index, item.id)
                },
            )
        }
        add(
            JellytipSheetRow(id.ADD_TO_PLAYLIST, resources.getString(R.string.add_to_playlist)) {
                actions.onClickAddPlaylist.invoke(item.id)
            },
        )
        if (contextMenu.canRemoveContinueWatching && !watched && item.playbackPosition > Duration.ZERO) {
            add(
                JellytipSheetRow(id.REMOVE_CONTINUE_WATCHING, resources.getString(R.string.remove_continue_watching)) {
                    actions.onClickWatch.invoke(item.id, false)
                },
            )
        }
        if (contextMenu.canRemoveNextUp && item.type == BaseItemKind.EPISODE && item.data.seriesId != null) {
            add(
                JellytipSheetRow(id.REMOVE_NEXT_UP, resources.getString(R.string.remove_next_up)) {
                    actions.onClickRemoveFromNextUp.invoke(item)
                },
            )
        }
        item.data.albumId?.let { albumId ->
            add(
                JellytipSheetRow(id.GO_TO_ALBUM, resources.getString(R.string.go_to_album), hint = item.data.album) {
                    actions.navigateTo(
                        Destination.MediaItem(
                            albumId,
                            BaseItemKind.MUSIC_ALBUM,
                            null,
                        ),
                    )
                },
            )
        }
        item.data.artistItems?.firstOrNull()?.let { artist ->
            artist.id?.let { artistId ->
                add(
                    JellytipSheetRow(id.GO_TO_ARTIST, resources.getString(R.string.go_to_artist), hint = artist.name) {
                        actions.navigateTo(
                            Destination.MediaItem(
                                artistId,
                                BaseItemKind.MUSIC_ARTIST,
                                null,
                            ),
                        )
                    },
                )
            }
        }
        seriesId?.let {
            add(
                JellytipSheetRow(id.GO_TO_SERIES, resources.getString(R.string.go_to_series), hint = item.data.seriesName) {
                    actions.navigateTo(
                        Destination.MediaItem(
                            seriesId,
                            BaseItemKind.SERIES,
                            null,
                        ),
                    )
                },
            )
        }
        if (contextMenu.showStreamChoices && canClearChosenStreams) {
            add(
                JellytipSheetRow(id.CLEAR_TRACKS, resources.getString(R.string.clear_track_choices)) {
                    onClearChosenStreams()
                },
            )
        }
        if (item.type in supportedPlayableTypes) {
            add(
                JellytipSheetRow(id.PLAY_WITH, resources.getString(R.string.play_with), dismissOnClick = false, onClick = onClickPlayWith),
            )
        }
        // Page lines that close the viewer block (Discover, Recommend to…)
        addAll(contextMenu.trailingItems.map { it.asSheetRow() })
        addAll(contextMenu.trailingRows)

        // ---- Library admin (an admin sees these under their own heading; see JellytipCinemaSheetModel.sections) ----
        actions.onShowSubtitles
            ?.takeIf { !contextMenu.fromLongClick && (item.type == BaseItemKind.MOVIE || item.type == BaseItemKind.EPISODE) }
            ?.let { showSubtitles ->
                add(
                    JellytipSheetRow(id.FIND_SUBTITLES, resources.getString(R.string.jellytip_subtitles_menu)) {
                        showSubtitles.invoke(item)
                    },
                )
            }
        JellytipSeasonSubtitles.shared
            ?.takeIf { JellytipAdmin.isAdmin && (item.type == BaseItemKind.EPISODE || item.type == BaseItemKind.SEASON || item.type == BaseItemKind.SERIES) }
            ?.let { seasonSubtitles ->
                add(
                    JellytipSheetRow(
                        id.SEASON_SUBTITLES,
                        resources.getString(
                            when (item.type) {
                                BaseItemKind.EPISODE -> R.string.jellytip_subtitles_whole_season
                                BaseItemKind.SERIES -> R.string.jellytip_subtitles_all_seasons
                                else -> R.string.jellytip_subtitles_this_season
                            },
                        ),
                    ) {
                        seasonSubtitles.start(item)
                    },
                )
            }
        actions.onChangeStill?.takeIf { !contextMenu.fromLongClick && JellytipAdmin.isAdmin }?.let { changeStill ->
            add(
                JellytipSheetRow(id.CHANGE_STILL, resources.getString(R.string.jellytip_change_still)) {
                    changeStill.invoke(item)
                },
            )
        }
        if (item.data.mediaSources?.isNotEmpty() == true) {
            add(
                JellytipSheetRow(id.MEDIA_INFO, resources.getString(R.string.media_information)) {
                    onShowOverview.invoke()
                },
            )
            add(
                JellytipSheetRow(id.SEND_MEDIA_INFO, resources.getString(R.string.send_media_info_log_to_server)) {
                    actions.onSendMediaInfo.invoke(item.id)
                },
            )
        }
        if (contextMenu.canDelete) {
            add(
                JellytipSheetRow(
                    id = id.DELETE,
                    label = resources.getString(R.string.delete),
                    hint =
                        JellytipCinemaSheetModel.fileSize(
                            item.data.mediaSources
                                ?.firstOrNull()
                                ?.size,
                        ),
                    destructive = true,
                    dismissOnClick = false,
                ) {
                    onClickDelete.invoke()
                },
            )
        }
    }

private fun buildPlayWith(
    resources: Resources,
    onClick: (Boolean, PlayerBackend?) -> Unit,
) = buildList {
    val entries =
        PlayerBackend.entries
            .filterNot { it == PlayerBackend.UNRECOGNIZED }
            .zip(resources.getStringArray(R.array.player_backend_options))
            .filterNot { it.first == PlayerBackend.PREFER_MPV }
    entries.forEach { (backend, title) ->
        add(
            DialogItem(
                title,
                dismissOnClick = true,
            ) {
                onClick.invoke(false, backend)
            },
        )
    }
    add(
        DialogItem(
            resources.getString(R.string.transcoding),
            dismissOnClick = true,
        ) {
            onClick.invoke(true, null)
        },
    )
}

@Composable
fun ContextMenu(
    onDismissRequest: () -> Unit,
    item: ContextMenu.ForPerson,
    actions: PersonContextActions,
) {
    val person = item.person
    val dialogItems =
        buildList {
            val itemId = person.id
            add(
                DialogItem(
                    stringResource(R.string.go_to),
                    Icons.Default.ArrowForward,
                ) {
                    actions.navigateTo(Destination.MediaItem(itemId, BaseItemKind.PERSON, null))
                },
            )
            add(
                DialogItem(
                    text = if (person.favorite) R.string.remove_favorite else R.string.add_favorite,
                    iconStringRes = R.string.fa_heart,
                    iconColor = if (person.favorite) Color.Red else Color.Unspecified,
                ) {
                    actions.onClickFavorite.invoke(itemId, !person.favorite)
                },
            )
        }
    DialogPopup(
        showDialog = true,
        title = person.name ?: "",
        dialogItems = dialogItems,
        onDismissRequest = onDismissRequest,
        dismissOnClick = true,
        waitToLoad = item.fromLongClick,
    )
}

@Composable
fun ContextMenu(
    onDismissRequest: () -> Unit,
    item: ContextMenu.ForMusic,
    actions: MusicContextActions,
) {
    val resources = LocalResources.current
    var showDeleteDialog by remember { mutableStateOf(false) }
    val dialogItems =
        remember(resources, item, actions) {
            buildContextForMusic(resources, item, actions, onClickDelete = {
                showDeleteDialog = true
            })
        }
    DialogPopup(
        showDialog = true,
        title = item.item.title ?: "",
        dialogItems = dialogItems,
        onDismissRequest = onDismissRequest,
        dismissOnClick = false,
        waitToLoad = item.fromLongClick,
    )
    if (showDeleteDialog) {
        ConfirmDeleteDialog(
            itemTitle = item.item.jellytipDeleteLabel(),
            item = item.item,
            onCancel = { showDeleteDialog = false },
            onConfirm = {
                actions.onDeleteItem.invoke(item.item)
                onDismissRequest.invoke()
            },
        )
    }
}

fun buildContextForMusic(
    resources: Resources,
    music: ContextMenu.ForMusic,
    actions: MusicContextActions,
    onClickDelete: () -> Unit,
): List<DialogItem> =
    buildList {
        val item = music.item
        val index = music.index
        // Songs should not show Go to
        if (music.showGoTo && item.type != BaseItemKind.AUDIO) {
            add(
                DialogItem(
                    resources.getString(R.string.go_to),
                    Icons.Default.ArrowForward,
                    dismissOnClick = true,
                ) {
                    actions.navigateTo(item.destination())
                },
            )
        }
        add(
            DialogItem(
                resources.getString(R.string.play),
                Icons.Default.PlayArrow,
                dismissOnClick = true,
            ) {
                actions.onClickPlay(index, item)
            },
        )
        add(
            DialogItem(
                resources.getString(R.string.play_next),
                Icons.Default.PlayArrow,
                dismissOnClick = true,
            ) {
                actions.onClickPlayNext(index, item)
            },
        )
        if (music.canRemoveFromQueue) {
            add(
                DialogItem(
                    resources.getString(R.string.remove_from_queue),
                    Icons.Default.Delete,
                    dismissOnClick = true,
                ) {
                    actions.onClickRemoveFromQueue(index, item)
                },
            )
        } else {
            add(
                DialogItem(
                    resources.getString(R.string.add_to_queue),
                    Icons.Default.Add,
                    dismissOnClick = true,
                ) {
                    actions.onClickAddToQueue(item)
                },
            )
        }
        if (music.showRemoveFromPlaylist) {
            add(
                DialogItem(
                    text = R.string.remove_from_playlist,
                    iconStringRes = R.string.fa_circle_xmark,
                    dismissOnClick = true,
                ) {
                    actions.onRemoveFromPlaylist.invoke(index, item.id)
                },
            )
        }
        add(
            DialogItem(
                text = R.string.add_to_playlist,
                iconStringRes = R.string.fa_list_ul,
                dismissOnClick = true,
            ) {
                actions.onClickAddPlaylist.invoke(item.id)
            },
        )
        if (music.canDelete) {
            add(
                DialogItem(
                    resources.getString(R.string.delete),
                    Icons.Default.Delete,
                    iconColor = Color.Red.copy(alpha = .8f),
                    dismissOnClick = false,
                ) {
                    onClickDelete.invoke()
                },
            )
        }
        add(
            DialogItem(
                text = if (item.favorite) R.string.remove_favorite else R.string.add_favorite,
                iconStringRes = R.string.fa_heart,
                iconColor = if (item.favorite) Color.Red else Color.Unspecified,
                dismissOnClick = true,
            ) {
                actions.onClickFavorite.invoke(item.id, !item.favorite)
            },
        )
        if (item.type == BaseItemKind.AUDIO && item.data.albumId != null) {
            add(
                DialogItem(
                    resources.getString(R.string.go_to_album),
                    R.string.fa_compact_disc,
                    dismissOnClick = true,
                ) {
                    actions.onClickGoToAlbum.invoke(item.data.albumId!!)
                },
            )
        }
        if ((item.type == BaseItemKind.AUDIO || item.type == BaseItemKind.MUSIC_ALBUM) && item.data.artistItems?.isNotEmpty() == true) {
            add(
                DialogItem(
                    resources.getString(R.string.go_to_artist),
                    R.string.fa_user,
                    dismissOnClick = true,
                ) {
                    actions.onClickGoToArtist.invoke(
                        item.data.artistItems!!
                            .first()
                            .id,
                    )
                },
            )
        }
    }

@Composable
fun ContextMenu(
    onDismissRequest: () -> Unit,
    item: ContextMenu.ForQueue,
    actions: QueueContextActions,
) {
    val resources = LocalResources.current
    val dialogItems =
        remember(resources, item, actions) {
            buildContextForMusicQueue(
                resources,
                item.item,
                item.index,
                actions,
            )
        }
    DialogPopup(
        showDialog = true,
        title = item.item.title ?: "",
        dialogItems = dialogItems,
        onDismissRequest = onDismissRequest,
        dismissOnClick = false,
        waitToLoad = item.fromLongClick,
    )
}

fun buildContextForMusicQueue(
    resources: Resources,
    item: AudioItem,
    index: Int,
    actions: QueueContextActions,
): List<DialogItem> =
    buildList {
        add(
            DialogItem(
                resources.getString(R.string.play),
                Icons.Default.PlayArrow,
                dismissOnClick = true,
            ) {
                actions.onClickPlay(index, item)
            },
        )
        add(
            DialogItem(
                resources.getString(R.string.play_next),
                Icons.Default.PlayArrow,
                dismissOnClick = true,
            ) {
                actions.onClickPlayNext(index, item)
            },
        )
        add(
            DialogItem(
                resources.getString(R.string.remove_from_queue),
                Icons.Default.Delete,
                dismissOnClick = true,
            ) {
                actions.onClickRemoveFromQueue(index, item)
            },
        )
        if (item.albumId != null) {
            add(
                DialogItem(
                    resources.getString(R.string.go_to_album),
                    Icons.Default.ArrowForward,
                    dismissOnClick = true,
                ) {
                    actions.onClickGoToAlbum.invoke(item.albumId)
                },
            )
        }
        if (item.artistId != null) {
            add(
                DialogItem(
                    resources.getString(R.string.go_to_artist),
                    Icons.Default.ArrowForward,
                    dismissOnClick = true,
                ) {
                    actions.onClickGoToArtist.invoke(item.artistId)
                },
            )
        }
    }
