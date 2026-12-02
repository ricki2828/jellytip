package com.github.damontecres.wholphin.jellytip.kids

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.delay

/** How long the plain spinner shows alone before the explanation and the two buttons appear (no flash for a quick answer). */
private const val HELP_AFTER_MS = 2_000L

/**
 * Shown instead of ANY shell while the signed-in profile's rules (kid or adult) are not known: a neutral full-screen loading
 * state in the Jellytip look. The caller retries with backoff while it is up; "Try again" asks at once; "Switch profile"
 * leaves for the profile list so nobody is trapped.
 */
@Composable
fun KidsRulesLoading(
    onTryAgain: () -> Unit,
    onSwitchProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showHelp by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(HELP_AFTER_MS)
        showHelp = true
    }
    LaunchedEffect(showHelp) { if (showHelp) first.tryRequestFocus() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.fillMaxSize().background(Color(0xFF06070A)),
    ) {
        CircularProgressIndicator(
            color = JellytipPalette.Vanilla,
            modifier = Modifier.size(48.dp),
        )
        if (showHelp) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp),
            ) {
                Text(
                    "Checking this profile's settings…",
                    color = JellytipPalette.Vanilla,
                    fontFamily = JellytipFontFamily,
                    fontSize = 18.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onTryAgain, modifier = Modifier.focusRequester(first)) { Text("Try again") }
                    Button(onClick = onSwitchProfile) { Text("Switch profile") }
                }
            }
        }
    }
}
