package com.github.damontecres.wholphin.jellytip.stage

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipFocus
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.appendMark
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.jellytip.home.BakedGradient
import com.github.damontecres.wholphin.jellytip.home.jellytipBakedGradients
import com.github.damontecres.wholphin.ui.FontAwesome
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily

/** System 2030 stage tokens (values from ui/theme/colors/Jellytip2030ThemeColors.kt and the web tokens.css). */
internal object StageTokens {
    val Void = Color(0xFF08080A)
    val Ivory = Color(0xFFF2F0EC)
    /** The focused Play pill: a warmer ivory than the text, so focus reads at a glance. */
    val WarmIvory = Color(0xFFF7EAD2)
    val PillRest = Color(0x29F2F0EC)
    /** Obsidian over the text column (the 2030 left scrim). */
    const val SCRIM = 0.92f
    val InkSecondary = Color(0xA3F2F0EC)
    val Muted = Color(0x8CF2F0EC)
    val Jelly = Color(0xFFE2264D)
    val Gold = Color(0xFFE8B838)
    val GoldSoft = Color(0x29E8B838)
    val Hairline = Color(0x24FFFFFF)
    val Panel = Color(0xB8111114)
    val SlotRest = Color(0x0FFFFFFF)
    val SlotFocused = Color(0x1FFFFFFF)
    val ChipRest = Color(0x14FFFFFF)

    val TITLE = 40.sp
    val EYEBROW = 12.sp
    val META = 13.sp
    val SCORE = 12.sp
    val REASON = 15.sp
    val QUOTE = 13.sp

    val SLOT_W = 250.dp
    // Four lines: label, title, time, sub (the time used to share the label's line and cut "UP NEXT · FITS BEDTIME")
    val SLOT_H = 96.dp
    val SLOT_GAP = 10.dp
    val ROUND = 40.dp
    val TEXT_W = 560.dp

    val shadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 8f)
}

/** Everything the stage's text block draws; built by the Home glue from real data only (null / empty = left out). */
data class StageModel(
    val eyebrow: String,
    val title: String,
    val meta: List<String> = emptyList(),
    /** Quality chips already known for the item ("4K DV", "ATMOS"). */
    val chips: List<String> = emptyList(),
    val scores: List<JellytipStageRules.Score> = emptyList(),
    /** His own rating, the gold pill ("★ 4.5 You"). */
    val mine: String? = null,
    val reason: String? = null,
    val quote: String? = null,
    val quoteSource: String? = null,
)

/** The stage's left-aligned text block: eyebrow, title, meta + chips, critic strip + gold pill, reason, quote. Stateless. */
@Composable
internal fun JellytipStageText(
    model: StageModel,
    modifier: Modifier = Modifier,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = modifier.widthIn(max = StageTokens.TEXT_W)) {
        Text(
            model.eyebrow,
            color = StageTokens.Jelly,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = StageTokens.EYEBROW,
            letterSpacing = 0.12.em,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            model.title,
            color = StageTokens.Ivory,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = StageTokens.TITLE,
            lineHeight = StageTokens.TITLE * 1.05f,
            style = TextStyle(shadow = StageTokens.shadow),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (model.meta.isNotEmpty() || model.chips.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (model.meta.isNotEmpty()) {
                    Text(
                        model.meta.joinToString("  ·  "),
                        color = StageTokens.InkSecondary,
                        fontFamily = JellytipFontFamily,
                        fontSize = StageTokens.META,
                        style = TextStyle(shadow = StageTokens.shadow),
                        maxLines = 1,
                    )
                }
                model.chips.forEach { QualityChip(it) }
            }
        }
        if (model.scores.isNotEmpty() || model.mine != null) {
            CriticStrip(model.scores, model.mine)
        }
        model.reason?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                color = StageTokens.Ivory.copy(alpha = 0.88f),
                fontFamily = JellytipFontFamily,
                fontSize = StageTokens.REASON,
                lineHeight = StageTokens.REASON * 1.3f,
                style = TextStyle(shadow = StageTokens.shadow),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        model.quote?.takeIf { it.isNotBlank() }?.let { q ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                Box(Modifier.width(2.dp).height(18.dp).background(StageTokens.Hairline))
                Text(
                    "“$q”" + (model.quoteSource?.let { "  $it" } ?: ""),
                    color = StageTokens.InkSecondary,
                    fontFamily = JellytipFontFamily,
                    fontStyle = FontStyle.Italic,
                    fontSize = StageTokens.QUOTE,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun QualityChip(text: String) {
    Text(
        text.uppercase(),
        color = StageTokens.Ivory,
        fontFamily = JellytipFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 10.sp,
        letterSpacing = 0.06.em,
        maxLines = 1,
        modifier =
            Modifier
                .background(StageTokens.ChipRest, RoundedCornerShape(4.dp))
                .border(1.dp, StageTokens.Hairline, RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Monochrome critic marks (muted small-caps label + ivory value) and his own rating as the only gold on the stage. */
@Composable
internal fun CriticStrip(
    scores: List<JellytipStageRules.Score>,
    mine: String?,
    modifier: Modifier = Modifier,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        scores.forEach { s ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (s.markId != null) {
                    // The source's vector mark (Metacritic's box carries its own number); drawn once as inline content, no scrim
                    com.github.damontecres.wholphin.jellytip.MarkText(
                        text =
                            androidx.compose.ui.text.buildAnnotatedString {
                                appendMark(s.markId, s.mark)
                                if (!s.markId.startsWith("mc_")) append(s.value)
                            },
                        color = StageTokens.Ivory,
                        style =
                            androidx.compose.ui.text.TextStyle(
                                fontFamily = JellytipFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = StageTokens.SCORE,
                            ),
                    )
                } else {
                    Text(
                        s.mark,
                        color = StageTokens.Muted,
                        fontFamily = JellytipFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.sp,
                        letterSpacing = 0.08.em,
                        maxLines = 1,
                    )
                    Text(
                        s.value,
                        color = StageTokens.Ivory,
                        fontFamily = JellytipFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = StageTokens.SCORE,
                        maxLines = 1,
                    )
                }
            }
        }
        mine?.let {
            Text(
                it,
                color = StageTokens.Gold,
                fontFamily = JellytipFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                maxLines = 1,
                modifier =
                    Modifier
                        .background(StageTokens.GoldSoft, RoundedCornerShape(50))
                        .border(1.dp, StageTokens.Gold.copy(alpha = 0.45f), RoundedCornerShape(50))
                        .padding(horizontal = 9.dp, vertical = 2.dp),
            )
        }
    }
}

/**
 * The stage's action row: the primary Play pill (warm ivory filled) and three round icon buttons (+ My list, trailer,
 * ⋯ more). [firstRequester] is the page's hero-buttons requester (Up from the ribbon / first focus land on Play). Stateless.
 * [onTrailer] null = no trailer known yet: the button is drawn dimmed and is not focusable.
 */
@Composable
internal fun JellytipStageActions(
    playLabel: String,
    onPlay: () -> Unit,
    onPlayLong: () -> Unit,
    /** null = My list is not available for this pick (button left out). */
    myListOn: Boolean?,
    onMyList: () -> Unit,
    onTrailer: (() -> Unit)?,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    firstRequester: FocusRequester? = null,
    /** Always on Play (first focus, Up from below); [firstRequester] follows [lastButton] for Back. */
    playRequester: FocusRequester? = null,
    focusable: Boolean = true,
    /** The button focus last sat on ([STAGE_PLAY] / [STAGE_MYLIST] / [STAGE_TRAILER] / [STAGE_MORE]): [firstRequester] is on it. */
    lastButton: String = STAGE_PLAY,
    onButtonFocused: (String) -> Unit = {},
) {
    val canFocus = Modifier.focusProperties { canFocus = focusable }
    // Back to Home lands on the button that was used (Ricki: Back returns to the same place); gone = Play
    val shown = listOfNotNull(STAGE_PLAY, STAGE_MYLIST.takeIf { myListOn != null }, STAGE_TRAILER.takeIf { onTrailer != null }, STAGE_MORE)
    val target = lastButton.takeIf { it in shown } ?: STAGE_PLAY
    fun Modifier.stageButton(id: String): Modifier =
        this
            .let { m -> if (firstRequester != null && id == target) m.focusRequester(firstRequester) else m }
            .onFocusChanged { if (it.hasFocus) onButtonFocused(id) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        val pill = RoundedCornerShape(8.dp)
        Surface(
            onClick = onPlay,
            onLongClick = onPlayLong,
            shape = ClickableSurfaceDefaults.shape(pill),
            scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipFocus.SCALE),
            // Quiet at rest (glass + ivory text), warm-ivory fill and a lift when focused: focus on Play is plain to see
            // even when the ribbon below holds it
            colors =
                ClickableSurfaceDefaults.colors(
                    containerColor = StageTokens.PillRest,
                    contentColor = StageTokens.Ivory,
                    focusedContainerColor = StageTokens.WarmIvory,
                    focusedContentColor = StageTokens.Void,
                ),
            border =
                ClickableSurfaceDefaults.border(
                    border = Border(androidx.compose.foundation.BorderStroke(1.dp, StageTokens.Hairline), shape = pill),
                    focusedBorder = Border(androidx.compose.foundation.BorderStroke(2.dp, StageTokens.Ivory), inset = (-3).dp, shape = pill),
                ),
            glow = ClickableSurfaceDefaults.glow(focusedGlow = androidx.tv.material3.Glow(StageTokens.WarmIvory.copy(alpha = 0.45f), 12.dp)),
            modifier =
                canFocus
                    .let { m -> if (playRequester != null) m.focusRequester(playRequester) else m }
                    .stageButton(STAGE_PLAY)
                    .height(StageTokens.ROUND)
                    .testTag("stage-play"),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 18.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(playLabel, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
            }
        }
        if (myListOn != null) {
            RoundButton(
                icon = if (myListOn) Icons.Filled.Check else Icons.Filled.Add,
                text = null,
                contentDescription = if (myListOn) "Remove from My list" else "Add to My list",
                onClick = onMyList,
                modifier = canFocus.stageButton(STAGE_MYLIST).testTag("stage-mylist"),
            )
        }
        RoundButton(
            icon = null,
            text = "⋯",
            contentDescription = "More picks for tonight",
            onClick = onMore,
            modifier = canFocus.stageButton(STAGE_MORE).testTag("stage-more"),
        )
        // Last (it appears late, once the trailer is ready: nothing shifts under focus). Trailer: a film-strip glyph, never a second play triangle next to Play. No trailer = no button (a disabled TV
        // Surface can still take D-pad focus, so it is left out rather than dimmed)
        if (onTrailer != null) {
            RoundButton(
                icon = null,
                text = stringResource(R.string.fa_film),
                fontAwesome = true,
                contentDescription = "Trailer",
                onClick = onTrailer,
                modifier = canFocus.stageButton(STAGE_TRAILER).testTag("stage-trailer"),
            )
        }
    }
}

internal const val STAGE_PLAY = "play"
internal const val STAGE_MYLIST = "mylist"
internal const val STAGE_TRAILER = "trailer"
internal const val STAGE_MORE = "more"

@Composable
private fun RoundButton(
    icon: ImageVector?,
    text: String?,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** [text] is a Font Awesome glyph. */
    fontAwesome: Boolean = false,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipFocus.SCALE),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = Color.Black.copy(alpha = 0.35f),
                contentColor = StageTokens.Ivory,
                focusedContainerColor = JellytipSurfaceFocus.Pastel,
                focusedContentColor = JellytipSurfaceFocus.Ink,
                disabledContainerColor = Color.Black.copy(alpha = 0.2f),
                disabledContentColor = StageTokens.Ivory.copy(alpha = 0.35f),
            ),
        border =
            ClickableSurfaceDefaults.border(
                border = Border(androidx.compose.foundation.BorderStroke(1.dp, StageTokens.Hairline), shape = CircleShape),
                focusedBorder = Border(androidx.compose.foundation.BorderStroke(2.dp, StageTokens.Ivory), inset = (-3).dp, shape = CircleShape),
            ),
        modifier = modifier.size(StageTokens.ROUND),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.align(Alignment.Center).size(20.dp))
        } else if (text != null) {
            if (fontAwesome) {
                Text(text, fontFamily = FontAwesome, fontSize = 17.sp, modifier = Modifier.align(Alignment.Center).semantics { this.contentDescription = contentDescription })
            } else {
                Text(text, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

/** Full-bleed art for a pick that is not a library item (IPTV-only) and for shots: the picture plus the stage's scrims. */
@Composable
internal fun JellytipStageBackdrop(
    url: String?,
    modifier: Modifier = Modifier,
) {
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier.fillMaxSize().background(StageTokens.Void)) {
        if (url != null && !failed) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopEnd,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
        JellytipStageScrim()
    }
}

/**
 * The 2030 left scrim the stage's text sits on (over any backdrop: the hero trailer, a white distributor card, bright
 * faces): obsidian at 0.92 across the text column, gone by 60% of the width, plus a fade into the rows at the bottom.
 */
@Composable
internal fun JellytipStageScrim(modifier: Modifier = Modifier) {
    // Both gradients baked into one bitmap (perf: two full-screen gradient rects cost ~20 ms of GPU per frame on the TV)
    Box(
        modifier
            .fillMaxSize()
            .jellytipBakedGradients(key = { 0 }) { size, _ ->
                listOf(
                    BakedGradient(
                        Brush.horizontalGradient(
                            0f to StageTokens.Void.copy(alpha = StageTokens.SCRIM),
                            0.38f to StageTokens.Void.copy(alpha = StageTokens.SCRIM),
                            0.6f to Color.Transparent,
                        ),
                        size,
                    ),
                    BakedGradient(Brush.verticalGradient(0.5f to Color.Transparent, 1f to StageTokens.Void), size),
                )
            },
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// Living Night Ribbon (view)

/**
 * Up to three equal slots in one rounded panel. Focus: entering the panel lands on [restoreKey] (Back from a slot's page
 * returns to the same slot); Left/Right move between slots. Stateless apart from focus requesters.
 */
@Composable
internal fun JellytipNightRibbonView(
    slots: List<JellytipStageRules.Slot>,
    restoreKey: String?,
    onFocusSlot: (String) -> Unit,
    onOpen: (JellytipStageRules.Slot) -> Unit,
    modifier: Modifier = Modifier,
    onBlurSlot: (String) -> Unit = {},
    requesters: MutableMap<String, FocusRequester> = remember { mutableMapOf() },
) {
    if (slots.isEmpty()) return
    fun requesterFor(key: String) = requesters.getOrPut(key) { FocusRequester() }
    val panel = RoundedCornerShape(16.dp)
    val restore = restoreKey?.takeIf { k -> slots.any { it.key == k } } ?: slots.first().key
    Row(
        horizontalArrangement = Arrangement.spacedBy(StageTokens.SLOT_GAP),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .background(StageTokens.Panel, panel)
                .border(1.dp, StageTokens.Hairline, panel)
                .padding(8.dp)
                .focusRestorer(requesterFor(restore))
                .focusGroup(),
    ) {
        slots.forEach { slot ->
            androidx.compose.runtime.key(slot.key) {
                RibbonSlot(
                    slot,
                    onClick = { onOpen(slot) },
                    modifier =
                        Modifier
                            .focusRequester(requesterFor(slot.key))
                            .onFocusChanged { if (it.isFocused) onFocusSlot(slot.key) else onBlurSlot(slot.key) }
                            .testTag("ribbon-" + slot.key),
                )
            }
        }
    }
}

@Composable
private fun RibbonSlot(
    slot: JellytipStageRules.Slot,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val live = slot.kind == JellytipStageRules.SlotKind.LIVE_NOW
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = JellytipSurfaceFocus.scale(),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = StageTokens.SlotRest,
                contentColor = StageTokens.Ivory,
                focusedContainerColor = StageTokens.SlotFocused,
                focusedContentColor = StageTokens.Ivory,
            ),
        border = JellytipSurfaceFocus.border(shape),
        modifier = modifier.width(StageTokens.SLOT_W).height(StageTokens.SLOT_H),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.fillMaxSize().padding(PaddingValues(horizontal = 14.dp, vertical = 9.dp)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                if (live) {
                    Box(Modifier.size(6.dp).background(StageTokens.Jelly, CircleShape))
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    slot.label,
                    color = if (live) StageTokens.Jelly else StageTokens.Muted,
                    fontFamily = JellytipFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 10.sp,
                    letterSpacing = 0.08.em,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("ribbon-label-" + slot.key),
                )
            }
            Text(
                slot.title,
                color = StageTokens.Ivory,
                fontFamily = JellytipFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // The time on its own line under the title
            slot.time?.let {
                Text(
                    it,
                    color = StageTokens.Muted,
                    fontFamily = JellytipFontFamily,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("ribbon-time-" + slot.key),
                )
            }
            slot.sub?.let {
                Text(
                    it,
                    color = StageTokens.InkSecondary,
                    fontFamily = JellytipFontFamily,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
