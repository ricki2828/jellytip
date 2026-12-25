package com.github.damontecres.wholphin.jellytip.askchat

import androidx.datastore.core.DataStore
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.services.hilt.AppModule
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.api.client.ApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** A chat turn may take [CHAT_SEND_TIMEOUT_MS]: the app's real client against a server that says nothing for a while. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatWaitTest {
    /** What [JellytipApi.postJson] returns when the server is silent for [silentMs]. */
    private fun ask(
        silentMs: Long,
        timeoutMs: Long,
    ): Pair<Int, String>? =
        runBlocking {
            val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { s ->
                        val lines = s.getInputStream().bufferedReader()
                        while (!lines.readLine().isNullOrEmpty()) Unit
                        Thread.sleep(silentMs)
                        s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".toByteArray())
                        s.getOutputStream().flush()
                    }
                }
            }
            // The companion's address must be https: sent to the local server instead
            val client =
                AppModule.okHttpClient().newBuilder().addInterceptor { chain ->
                    val r = chain.request()
                    chain.proceed(r.newBuilder().url(r.url.newBuilder().scheme("http").host("127.0.0.1").port(server.localPort).build()).build())
                }.build()
            val prefs = mockk<DataStore<AppPreferences>> { every { data } returns flowOf(AppPreferences.getDefaultInstance()) }
            val jellyfin = mockk<ApiClient>(relaxed = true) { every { accessToken } returns "t" }
            try {
                JellytipApi(client, prefs, jellyfin, mockk(relaxed = true)).postJson("/v1/ask/chat", "{}", timeoutMs)
            } finally {
                server.close()
            }
        }

    @Test
    fun `an answer that takes longer than 10 s still arrives`() {
        assertEquals(200 to "{}", ask(silentMs = 10_600, timeoutMs = CHAT_SEND_TIMEOUT_MS))
    }

    @Test
    fun `a call still ends at its own limit`() {
        val from = System.nanoTime()
        assertNull(ask(silentMs = 8_000, timeoutMs = 500))
        assertTrue((System.nanoTime() - from) / 1_000_000 < 6_000)
    }
}
