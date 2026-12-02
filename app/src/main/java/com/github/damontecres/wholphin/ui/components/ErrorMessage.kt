package com.github.damontecres.wholphin.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.github.damontecres.wholphin.ui.tryRequestFocus
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.services.ServerReportService
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.util.DataLoadingState
import com.github.damontecres.wholphin.util.LoadingState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ErrorViewModel
    @Inject
    constructor(
        private val serverReportService: ServerReportService,
    ) : ViewModel() {
        fun sendLogs() {
            viewModelScope.launchIO { serverReportService.sendAppLogs() }
        }
    }

/**
 * Displays an error message and/or exception.
 *
 * [pageLevel] = true only where this replaces a whole page: then (Jellytip) the screen is plain words with Back focused,
 * never an exception dump. Inline and dialog sites keep the original look and focus (Back there could pop the page under them).
 */
@Composable
fun ErrorMessage(
    message: String?,
    exception: Throwable?,
    modifier: Modifier = Modifier,
    pageLevel: Boolean = false,
    viewModel: ErrorViewModel = hiltViewModel(),
) {
    if (pageLevel) {
        PageErrorMessage(message, exception, modifier, viewModel)
        return
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.padding(16.dp),
    ) {
        Text(
            text = stringResource(R.string.compose_error_message_title),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.titleMedium,
        )
        TextButton(
            stringRes = R.string.send_app_logs,
            onClick = {
                viewModel.sendLogs()
            },
        )
        message?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.titleLarge,
            )
        }
        exception?.localizedMessage?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        var cause = exception?.cause
        while (cause != null) {
            cause.localizedMessage?.let {
                Text(
                    text = "Caused by: $it",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            cause = cause.cause
        }
    }
}


@Composable
private fun PageErrorMessage(
    message: String?,
    exception: Throwable?,
    modifier: Modifier,
    viewModel: ErrorViewModel,
) {
    androidx.compose.runtime.LaunchedEffect(message, exception) {
        timber.log.Timber.w(exception, "Load failed: %s", message)
    }
    // A message with no exception is a statement ("no channels were found", a setup error): shown as it is
    val statement = exception == null && !message.isNullOrBlank()
    val status = com.github.damontecres.wholphin.jellytip.loadfail.JellytipLoadFail.statusOf(exception)
    val kind = com.github.damontecres.wholphin.jellytip.loadfail.JellytipLoadFail.kindOf(status)
    val back = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val backFocus = androidx.compose.runtime.remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        backFocus.tryRequestFocus()
    }
    Column(
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp, androidx.compose.ui.Alignment.CenterVertically),
        modifier = modifier.fillMaxSize().padding(48.dp),
    ) {
        if (statement) {
            Text(
                text = message.orEmpty(),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleLarge,
            )
        } else {
            Text(
                text = com.github.damontecres.wholphin.jellytip.loadfail.JellytipLoadFail.heading(kind),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                text = com.github.damontecres.wholphin.jellytip.loadfail.JellytipLoadFail.sentence(exception, status),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleMedium,
            )
            (message ?: exception?.localizedMessage)?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = { back?.onBackPressed() }, modifier = Modifier.focusRequester(backFocus)) {
                Text(text = "Back")
            }
            TextButton(
                stringRes = R.string.send_app_logs,
                onClick = { viewModel.sendLogs() },
            )
        }
    }
}

@Composable
fun ErrorMessage(
    error: LoadingState.Error,
    modifier: Modifier = Modifier,
    pageLevel: Boolean = false,
) = ErrorMessage(
    message = error.message,
    exception = error.exception,
    modifier = modifier,
    pageLevel = pageLevel,
)

@Composable
fun ErrorMessage(
    error: DataLoadingState.Error,
    modifier: Modifier = Modifier,
    pageLevel: Boolean = false,
) = ErrorMessage(
    message = error.message,
    exception = error.exception,
    modifier = modifier,
    pageLevel = pageLevel,
)
