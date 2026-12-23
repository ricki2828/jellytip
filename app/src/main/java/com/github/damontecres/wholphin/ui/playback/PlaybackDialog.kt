package com.github.damontecres.wholphin.ui.playback

import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.model.TrackIndex
import com.github.damontecres.wholphin.ui.AppColors
import com.github.damontecres.wholphin.ui.indexOfFirstOrNull
import com.github.damontecres.wholphin.ui.playback.overlay.BottomDialog
import com.github.damontecres.wholphin.ui.playback.overlay.BottomDialogItem
import com.github.damontecres.wholphin.ui.playback.overlay.PlaybackAction
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.time.Duration

enum class PlaybackDialogType {
    DEBUG,
    CAPTIONS,
    SETTINGS,
    AUDIO,
    PLAYBACK_SPEED,
    VIDEO_SCALE,
    SUBTITLE_DELAY,
    SLEEP,
}

data class PlaybackSettings(
    val showDebugInfo: Boolean,
    val audioIndex: Int?,
    val audioStreams: List<SimpleMediaStream>,
    val subtitleIndex: Int?,
    val subtitleStreams: List<SimpleMediaStream>,
    val playbackSpeed: Float,
    val contentScale: ContentScale,
    val subtitleDelay: Duration,
    val hasSubtitleDownloadPermission: Boolean,
    val playbackSpeedEnabled: Boolean,
    /** Sleep timer wording: a film (else an episode). */
    val sleepFilm: Boolean = false,
)

/**
 * Centralized UI component for displaying dialogs during playback
 *
 * Typically, the user will click something generating a [com.github.damontecres.wholphin.ui.playback.overlay.PlaybackAction] which translates into the
 * [PlaybackDialogType] determining which dialog is shown by this component.
 *
 * @see com.github.damontecres.wholphin.ui.playback.overlay.PlaybackAction
 */
@Composable
fun PlaybackDialog(
    enableSubtitleDelay: Boolean,
    enableVideoScale: Boolean,
    type: PlaybackDialogType,
    settings: PlaybackSettings,
    onDismissRequest: () -> Unit,
    onControllerInteraction: () -> Unit,
    onClickPlaybackDialogType: (PlaybackDialogType) -> Unit,
    onPlaybackActionClick: (PlaybackAction) -> Unit,
    onChangeSubtitleDelay: (Duration) -> Unit,
) {
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    // TODO, shouldn't this work out of the box?
    val leftGravity = remember(isLtr) { if (isLtr) Gravity.START else Gravity.END }
    val rightGravity = remember(isLtr) { if (isLtr) Gravity.END else Gravity.START }
    when (type) {
        PlaybackDialogType.DEBUG -> {
            throw IllegalStateException("Should not open a dialog with " + PlaybackDialogType.DEBUG)
        }

        PlaybackDialogType.CAPTIONS -> {
            SubtitleChoiceBottomDialog(
                choices = settings.subtitleStreams,
                currentChoice = settings.subtitleIndex,
                hasDownloadPermission = settings.hasSubtitleDownloadPermission,
                onDismissRequest = {
                    onControllerInteraction.invoke()
                    onDismissRequest.invoke()
                },
                onSelectChoice = { subtitleIndex ->
                    onDismissRequest.invoke()
                    if (subtitleIndex >= 0) {
                        onPlaybackActionClick.invoke(PlaybackAction.ToggleCaptions(subtitleIndex))
                    } else if (subtitleIndex == TrackIndex.DISABLED) {
                        onPlaybackActionClick.invoke(PlaybackAction.ToggleCaptions(TrackIndex.DISABLED))
                    } else if (subtitleIndex == TrackIndex.ONLY_FORCED) {
                        onPlaybackActionClick.invoke(PlaybackAction.ToggleCaptions(TrackIndex.ONLY_FORCED))
                    }
                },
                onSelectSearch = {
                    onDismissRequest.invoke()
                    onPlaybackActionClick.invoke(PlaybackAction.SearchCaptions)
                },
                onSelectQuickSearch = {
                    onDismissRequest.invoke()
                    onPlaybackActionClick.invoke(PlaybackAction.GetSubtitles)
                },
                onSelectAutoMatch = {
                    onDismissRequest.invoke()
                    onPlaybackActionClick.invoke(PlaybackAction.MatchSubtitleTiming)
                },
                gravity = rightGravity,
                onSelectTiming =
                    if (enableSubtitleDelay) {
                        { onClickPlaybackDialogType(PlaybackDialogType.SUBTITLE_DELAY) }
                    } else {
                        null
                    },
                timingText = formatSubtitleDelay(settings.subtitleDelay),
            )
        }

        PlaybackDialogType.SETTINGS -> {
            val options =
                buildList {
                    add(
                        BottomDialogItem(
                            data = PlaybackDialogType.PLAYBACK_SPEED,
                            headline = stringResource(R.string.playback_speed),
                            supporting = settings.playbackSpeed.toString(),
                            enabled = settings.playbackSpeedEnabled,
                        ),
                    )
                    if (enableVideoScale) {
                        add(
                            BottomDialogItem(
                                data = PlaybackDialogType.VIDEO_SCALE,
                                headline = stringResource(R.string.video_scale),
                                supporting =
                                    playbackScaleOptions[settings.contentScale]
                                        ?.let { stringResource(it) },
                            ),
                        )
                    }
                    if (enableSubtitleDelay) {
                        add(
                            BottomDialogItem(
                                data = PlaybackDialogType.SUBTITLE_DELAY,
                                headline = stringResource(R.string.subtitle_delay),
                                supporting = formatSubtitleDelay(settings.subtitleDelay),
                            ),
                        )
                    }
                    add(
                        BottomDialogItem(
                            data = PlaybackDialogType.SLEEP,
                            headline = "Sleep timer",
                            supporting = com.github.damontecres.wholphin.jellytip.sleep.sleepMenuValue(settings.sleepFilm),
                        ),
                    )
                    add(
                        BottomDialogItem(
                            data = PlaybackDialogType.DEBUG,
                            headline = stringResource(if (settings.showDebugInfo) R.string.hide_debug_info else R.string.show_debug_info),
                            supporting = null,
                        ),
                    )
                }
            BottomDialog(
                choices = options,
                currentChoice = null,
                onDismissRequest = onDismissRequest,
                onSelectChoice = { _, choice ->
                    if (choice.data == PlaybackDialogType.DEBUG) {
                        onPlaybackActionClick.invoke(PlaybackAction.ShowDebug)
                    } else {
                        onClickPlaybackDialogType(choice.data)
                    }
                },
                gravity = leftGravity,
            )
        }

        PlaybackDialogType.AUDIO -> {
            StreamChoiceBottomDialog(
                choices = settings.audioStreams,
                currentChoice = settings.audioIndex,
                onDismissRequest = {
                    onControllerInteraction.invoke()
                    onDismissRequest.invoke()
                },
                onSelectChoice = { _, choice ->
                    onPlaybackActionClick.invoke(PlaybackAction.ToggleAudio(choice.index))
                },
                gravity = rightGravity,
            )
        }

        PlaybackDialogType.PLAYBACK_SPEED -> {
            val choices =
                playbackSpeedOptions.map {
                    BottomDialogItem(
                        data = it.toFloat(),
                        headline = it,
                        supporting = null,
                    )
                }
            BottomDialog(
                choices = choices,
                currentChoice = choices.firstOrNull { it.data == settings.playbackSpeed },
                onDismissRequest = {
                    onControllerInteraction.invoke()
                    onDismissRequest.invoke()
                },
                onSelectChoice = { _, value ->
                    onPlaybackActionClick.invoke(PlaybackAction.PlaybackSpeed(value.data))
                },
                gravity = leftGravity,
            )
        }

        PlaybackDialogType.VIDEO_SCALE -> {
            val choices =
                playbackScaleOptions.map { (scale, name) ->
                    BottomDialogItem(
                        data = scale,
                        headline = stringResource(name),
                        supporting = null,
                    )
                }
            BottomDialog(
                choices = choices,
                currentChoice = choices.firstOrNull { it.data == settings.contentScale },
                onDismissRequest = {
                    onControllerInteraction.invoke()
                    onDismissRequest.invoke()
                },
                onSelectChoice = { _, choice ->
                    onPlaybackActionClick.invoke(PlaybackAction.Scale(choice.data))
                },
                gravity = leftGravity,
            )
        }

        PlaybackDialogType.SLEEP -> {
            com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepDialog(
                live = false,
                film = settings.sleepFilm,
                onDismissRequest = {
                    onControllerInteraction.invoke()
                    onDismissRequest.invoke()
                },
            )
        }

        PlaybackDialogType.SUBTITLE_DELAY -> {
            Dialog(
                onDismissRequest = onDismissRequest,
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                val dialogWindowProvider = LocalView.current.parent as? DialogWindowProvider
                dialogWindowProvider?.window?.setDimAmount(0f)

                Box(
                    modifier =
                        Modifier
                            .wrapContentSize()
                            .background(
                                AppColors.TransparentBlack50,
                                shape = RoundedCornerShape(16.dp),
                            ),
                ) {
                    SubtitleDelay(
                        delay = settings.subtitleDelay,
                        onChangeDelay = onChangeSubtitleDelay,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SubtitleChoiceBottomDialog(
    choices: List<SimpleMediaStream>,
    onDismissRequest: () -> Unit,
    onSelectChoice: (Int) -> Unit,
    onSelectSearch: () -> Unit,
    gravity: Int,
    hasDownloadPermission: Boolean,
    onSelectQuickSearch: () -> Unit = {},
    currentChoice: Int? = null,
    onSelectTiming: (() -> Unit)? = null,
    timingText: String = "",
    /** Jellytip: "Auto-match timing" for the selected subtitle (shown only while one is selected). */
    onSelectAutoMatch: (() -> Unit)? = null,
) {
    val numberBefore = 3
    val initialChoice =
        remember(choices) {
            choices.indexOfFirstOrNull { it.index == currentChoice }
        }
    val scope = rememberCoroutineScope()
    val listState =
        rememberLazyListState(
            initialFirstVisibleItemIndex = initialChoice?.plus(numberBefore) ?: 0,
        )
    // The first row of the menu ("Get subtitles"): where Up / Down wrap to. "None" is only where focus starts with no subtitle on
    val topFocusRequester = remember { FocusRequester() }
    val firstFocusRequester = remember { FocusRequester() }
    val lastFocusRequester = remember { FocusRequester() }
    val choiceFocusRequesters = remember(choices.size) { List(choices.size) { FocusRequester() } }
    // TODO enforcing a width ends up ignore the gravity
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = true),
    ) {
        val dialogWindowProvider = LocalView.current.parent as? DialogWindowProvider
        dialogWindowProvider?.window?.let { window ->
            window.setGravity(Gravity.BOTTOM or gravity) // Move down, by default dialogs are in the centre
            window.setDimAmount(0f) // Remove dimmed background of ongoing playback
        }

        Box(
            modifier =
                Modifier
                    .wrapContentSize()
                    .padding(8.dp)
                    .background(
                        Color(0xF2141414),
                        shape = RoundedCornerShape(8.dp),
                    ),
        ) {
            // Inside the dialog, once its rows are laid out: asked any earlier the row does not exist yet and focus falls on the top visible one
            LaunchedEffect(Unit) {
                snapshotFlow { listState.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
                val focusRequester =
                    initialChoice?.let { choiceFocusRequesters.getOrNull(it) } ?: firstFocusRequester
                focusRequester.tryRequestFocus()
            }
            JtMenuTheme {
            LazyColumn(
                state = listState,
                modifier =
                    Modifier
                        .fillMaxWidth()
//                        .widthIn(max = 240.dp)
                        .wrapContentWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item {
                    val topInteractionSource = remember { MutableInteractionSource() }
                    val topFocused by topInteractionSource.collectIsFocusedAsState()
                    ListItem(
                        colors = jtListColors(),
                        shape = ListItemDefaults.shape(RoundedCornerShape(8.dp)),
                        selected = false,
                        interactionSource = topInteractionSource,
                        onClick = onSelectQuickSearch,
                        leadingContent = {},
                        headlineContent = {
                            Text(text = stringResource(R.string.jellytip_get_subtitles))
                        },
                        supportingContent = {
                            Text(text = stringResource(R.string.jellytip_get_subtitles_summary))
                        },
                        modifier =
                            Modifier
                                .focusRequester(topFocusRequester)
                                .onKeyEvent {
                                    if (topFocused && isUp(it) && it.type == KeyEventType.KeyDown) {
                                        // A held Up stops here; only a new press wraps to the end
                                        if (it.nativeKeyEvent.repeatCount == 0) {
                                            scope.launch {
                                                listState.animateScrollToItem(Int.MAX_VALUE)
                                                lastFocusRequester.tryRequestFocus()
                                            }
                                        }
                                        return@onKeyEvent true
                                    }
                                    false
                                },
                    )
                    if (onSelectAutoMatch != null && (currentChoice ?: -1) >= 0) {
                        ListItem(
                            colors = jtListColors(),
                            shape = ListItemDefaults.shape(RoundedCornerShape(8.dp)),
                            selected = false,
                            onClick = onSelectAutoMatch,
                            leadingContent = {},
                            headlineContent = {
                                Text(text = "Auto-match timing", fontSize = 14.sp)
                            },
                            supportingContent = {
                                Text(text = "Lines these subtitles up with the speech", fontSize = 12.sp)
                            },
                        )
                    }
                    if (onSelectTiming != null) {
                        ListItem(
                            colors = jtListColors(),
                            shape = ListItemDefaults.shape(RoundedCornerShape(8.dp)),
                            selected = false,
                            onClick = onSelectTiming,
                            leadingContent = {},
                            headlineContent = {
                                Text(text = stringResource(R.string.jellytip_subtitle_timing), fontSize = 14.sp)
                            },
                            supportingContent = {
                                Text(text = timingText, fontSize = 12.sp)
                            },
                        )
                    }
                    HorizontalDivider()
                }
                item {
                    ListItem(
                        colors = jtListColors(),
                        shape = ListItemDefaults.shape(RoundedCornerShape(8.dp)),
                        selected = currentChoice == TrackIndex.DISABLED,
                        onClick = {
                            onSelectChoice(TrackIndex.DISABLED)
                        },
                        leadingContent = {
                            JtSelectedBar(currentChoice == TrackIndex.DISABLED)
                        },
                        headlineContent = {
                            Text(
                                text = stringResource(R.string.none),
                            )
                        },
                        supportingContent = {},
                        modifier = Modifier.focusRequester(firstFocusRequester),
                    )
                }
                item {
                    ListItem(
                        colors = jtListColors(),
                        shape = ListItemDefaults.shape(RoundedCornerShape(8.dp)),
                        selected = currentChoice == TrackIndex.ONLY_FORCED,
                        onClick = {
                            onSelectChoice(TrackIndex.ONLY_FORCED)
                        },
                        leadingContent = {
                            JtSelectedBar(currentChoice == TrackIndex.ONLY_FORCED)
                        },
                        headlineContent = {
                            Text(
                                text = stringResource(R.string.only_forced_subtitles),
                            )
                        },
                        supportingContent = {},
                    )
                    if (choices.isNotEmpty()) {
                        HorizontalDivider()
                    }
                }
                itemsIndexed(choices) { index, choice ->
                    val interactionSource = remember { MutableInteractionSource() }
                    ListItem(
                        colors = jtListColors(),
                        shape = ListItemDefaults.shape(RoundedCornerShape(8.dp)),
                        selected = choice.index == currentChoice,
                        onClick = {
                            onSelectChoice(choice.index)
                        },
                        leadingContent = {
                            JtSelectedBar(choice.index == currentChoice)
                        },
                        headlineContent = {
                            Text(
                                text = choice.streamTitle ?: choice.displayTitle,
                            )
                        },
                        supportingContent = {
                            if (choice.streamTitle != null) Text(choice.displayTitle)
                        },
                        interactionSource = interactionSource,
                        modifier = Modifier.focusRequester(choiceFocusRequesters[index]),
                    )
                }
                item {
                    HorizontalDivider()
                    val interactionSource = remember { MutableInteractionSource() }
                    val focused by interactionSource.collectIsFocusedAsState()
                    ListItem(
                        colors = jtListColors(),
                        shape = ListItemDefaults.shape(RoundedCornerShape(8.dp)),
                        selected = false,
                        onClick = onSelectSearch,
                        leadingContent = {},
                        headlineContent = {
                            Text(
                                text = stringResource(R.string.jellytip_more_subtitles),
                            )
                        },
                        supportingContent = {},
                        interactionSource = interactionSource,
                        modifier =
                            Modifier
                                .focusRequester(lastFocusRequester)
                                .onKeyEvent {
                                    if (focused && isDown(it) && it.type == KeyEventType.KeyDown) {
                                        if (it.nativeKeyEvent.repeatCount == 0) {
                                            scope.launch {
                                                listState.animateScrollToItem(0)
                                                topFocusRequester.tryRequestFocus()
                                            }
                                        }
                                        return@onKeyEvent true
                                    }
                                    false
                                },
                    )
                }
            }
            }
        }
    }
}

@Composable
fun StreamChoiceBottomDialog(
    choices: List<SimpleMediaStream>,
    onDismissRequest: () -> Unit,
    onSelectChoice: (Int, SimpleMediaStream) -> Unit,
    gravity: Int,
    currentChoice: Int? = null,
) {
    val focusRequesters = remember(choices.size) { List(choices.size) { FocusRequester() } }
    if (currentChoice != null) {
        LaunchedEffect(Unit) {
            choices.indexOfFirstOrNull { it.index == currentChoice }?.let {
                focusRequesters.getOrNull(it)?.tryRequestFocus()
            }
        }
    }
    // TODO enforcing a width ends up ignore the gravity
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = true),
    ) {
        val dialogWindowProvider = LocalView.current.parent as? DialogWindowProvider
        dialogWindowProvider?.window?.let { window ->
            window.setGravity(Gravity.BOTTOM or gravity) // Move down, by default dialogs are in the centre
            window.setDimAmount(0f) // Remove dimmed background of ongoing playback
        }

        Box(
            modifier =
                Modifier
                    .wrapContentSize()
                    .padding(8.dp)
                    .background(
                        Color(0xF2141414),
                        shape = RoundedCornerShape(8.dp),
                    ),
        ) {
            JtMenuTheme {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxWidth()
//                        .widthIn(max = 240.dp)
                        .wrapContentWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                itemsIndexed(choices) { index, choice ->
                    val interactionSource = remember { MutableInteractionSource() }
                    ListItem(
                        colors = jtListColors(),
                        shape = ListItemDefaults.shape(RoundedCornerShape(8.dp)),
                        selected = choice.index == currentChoice,
                        onClick = {
                            onDismissRequest()
                            onSelectChoice(index, choice)
                        },
                        leadingContent = {
                            JtSelectedBar(choice.index == currentChoice)
                        },
                        headlineContent = {
                            Text(
                                text = choice.streamTitle ?: choice.displayTitle,
                            )
                        },
                        supportingContent = {
                            if (choice.streamTitle != null) Text(choice.displayTitle)
                        },
                        interactionSource = interactionSource,
                        modifier = Modifier.focusRequester(focusRequesters[index]),
                    )
                }
            }
            }
        }
    }
}

private val JtPaper = Color(0xFFF2F2F0)

@Composable
private fun jtListColors() =
    ListItemDefaults.colors(
        containerColor = Color.Transparent,
        contentColor = JtPaper,
        focusedContainerColor = Color(0xFF1C1C1C),
        focusedContentColor = JtPaper,
        selectedContainerColor = Color.Transparent,
        selectedContentColor = JtPaper,
        focusedSelectedContainerColor = Color(0xFF1C1C1C),
        focusedSelectedContentColor = JtPaper,
    )

/** Selected-row marker: 3 dp jelly-red bar. */
@Composable
private fun BoxScope.JtSelectedBar(selected: Boolean) {
    if (selected) {
        Box(
            Modifier
                .align(Alignment.Center)
                .size(3.dp, 18.dp)
                .background(Color(0xFFE2264D), RoundedCornerShape(1.dp)),
        )
    }
}

/** Small-text typography for the subtitle and audio menus. */
@Composable
private fun JtMenuTheme(content: @Composable () -> Unit) {
    val t = MaterialTheme.typography
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme,
        typography =
            t.copy(
                titleMedium = t.titleMedium.copy(fontSize = 14.sp),
                bodyMedium = t.bodyMedium.copy(fontSize = 12.sp),
                bodySmall = t.bodySmall.copy(fontSize = 12.sp),
                labelMedium = t.labelMedium.copy(fontSize = 12.sp),
            ),
        content = content,
    )
}
