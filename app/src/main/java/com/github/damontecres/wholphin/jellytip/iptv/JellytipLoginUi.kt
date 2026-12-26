package com.github.damontecres.wholphin.jellytip.iptv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import kotlinx.coroutines.delay

private val GOLD = Color(0xFFFFC53D)

/** The login health for the signed-in person (never another person's), or null. Subscribes to the store. */
@Composable
fun rememberLoginHealth(): JellytipLoginHealth.Health? {
    val h by JellytipLoginHealthStore.health.collectAsState()
    val me = JellytipApi.shared?.currentUserKey().orEmpty()
    return h?.takeIf { JellytipLoginHealthStore.forUser(me) != null }
}

/** The card shown where IPTV content would be while the login is expired or refused; draws nothing otherwise. Not focusable. */
@Composable
fun JellytipLoginCard(
    health: JellytipLoginHealth.Health?,
    modifier: Modifier = Modifier,
) {
    val text = JellytipLoginHealth.cardText(health) ?: return
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(12.dp)
                .background(GOLD.copy(alpha = 0.10f), shape)
                .border(BorderStroke(1.dp, GOLD.copy(alpha = 0.7f)), shape)
                .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(text, color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontSize = 18.sp)
    }
}

/** A quiet one-line note (for the provider being down, in the guide); null text draws nothing. */
@Composable
fun JellytipLoginNote(
    text: String?,
    modifier: Modifier = Modifier,
) {
    if (text == null) return
    Text(text, color = JellytipPalette.Vanilla.copy(alpha = 0.7f), fontFamily = JellytipFontFamily, fontSize = 14.sp, modifier = modifier.padding(horizontal = 12.dp, vertical = 4.dp))
}

private const val PREFS = "jellytip_loginwarn"
private const val NOTICE_MS = 10_000L

/**
 * The Home notice: one quiet line, bottom start, shown for [NOTICE_MS] at most once a day per state per person (remembered
 * on this TV). It is never focusable and takes no key (it cannot take initial focus, move the hero or swallow Back), and
 * only a known adult profile ever gets it: nothing while the kids policy is unknown or for a kid.
 */
@Composable
fun JellytipLoginNotice(modifier: Modifier = Modifier) {
    val rules by JellytipKids.rulesFlow.collectAsState()
    val health = rememberLoginHealth()
    val context = LocalContext.current
    // Keyed by the Jellyfin user id (stable across sign-ins), not the token
    val me = JellytipLoginHealthStore.userId
    var shownLine by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(health?.state, rules, me) {
        shownLine = null
        val h = health ?: return@LaunchedEffect
        if (!JellytipLoginHealth.mayShowOnHome(rules == KidsRules.Adult, h) || me.isEmpty()) return@LaunchedEffect
        val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val nowMs = System.currentTimeMillis()
        val day = JellytipLoginHealth.localDay(nowMs, java.util.TimeZone.getDefault().getOffset(nowMs))
        val ledger = JellytipLoginHealth.Ledger(prefs.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap().toMutableMap())
        if (!ledger.shouldShow(me, h.state, day)) return@LaunchedEffect
        shownLine = JellytipLoginHealth.homeLine(h)
        delay(NOTICE_MS)
        shownLine = null
        // Only once it was there its whole time: Home's full screen takes it away, and it comes back with the rows
        ledger.mark(me, h.state, day)
        prefs.edit().apply { ledger.staleKeys(day).forEach { remove(it) }; putLong("$me|${h.state.name}", day) }.apply()
    }
    Box(modifier) {
        AnimatedVisibility(visible = shownLine != null, enter = fadeIn(), exit = fadeOut()) {
            JellytipLoginNoticePill(shownLine.orEmpty())
        }
    }
}

/** The Home notice's look: a small dark pill with a gold hairline. */
@Composable
fun JellytipLoginNoticePill(
    text: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    Text(
        text,
        color = JellytipPalette.Vanilla,
        fontFamily = JellytipFontFamily,
        fontSize = 16.sp,
        modifier =
            modifier
                .background(Color(0xCC0A0A0A), shape)
                .border(BorderStroke(1.dp, GOLD.copy(alpha = 0.6f)), shape)
                .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
