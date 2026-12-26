package com.patternspace.sdk.server

import com.patternspace.sdk.client.LUTUploadEncoding
import com.patternspace.sdk.client.PatternSpaceClient
import com.patternspace.sdk.client.PatternSpaceClientError
import com.patternspace.sdk.client.PatternSpaceService
import com.patternspace.sdk.core.events.PatternSpaceEvent
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatchRectangle
import com.patternspace.sdk.core.models.PatternSpaceHealth
import com.patternspace.sdk.core.models.PlatformName
import com.patternspace.sdk.core.models.RangeScaling
import com.patternspace.sdk.core.models.SignalProbeParams
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.UUID

/** The SDK's own client against the SDK's own server, over real sockets. */
class WebSocketClientIntegrationTest {
    /** With the request limit of a real host. */
    private fun live(delegate: MockDelegate = MockDelegate(), token: String? = TOKEN) =
        LiveServer(delegate, token, requestsPerSecond = 60)

    private fun <T> LiveServer.withClient(token: String? = TOKEN, body: suspend (PatternSpaceClient) -> T): T {
        val client = connect(token)
        try {
            // The largest LUT upload takes 2 to 3 seconds on a Mac and up to 18 on slow cores.
            return runBlocking { withTimeout(30_000) { body(client) } }
        } finally {
            client.disconnect()
        }
    }

    private fun LiveServer.connect(token: String? = TOKEN) =
        PatternSpaceClient(PatternSpaceService("test", "127.0.0.1", port), token).also { it.connect() }

    /** The clients are named A, B and so on, in the order they appeared. */
    private val LiveServer.lifecycle: List<String>
        get() {
            val names = mutableListOf<UUID>()
            return clientEvents.toList().map { (event, id) ->
                if (id !in names) names += id
                "$event:${'A' + names.indexOf(id)}"
            }
        }

    private fun LiveServer.awaitLifecycle(vararg events: String) = await("the lifecycle is ${events.toList()}") { lifecycle == events.toList() }

    @Test fun clientReceivesStatusFromSDKServer() = serve(live()) { live ->
        assertTrue(live.withClient { it.device.status() }.sourceActive)
    }

    @Test fun aRefusedConnectionSaysWhy() = serve(live()) { live ->
        val refusal = live.withClient("wrong-token") { it.events.filterIsInstance<PatternSpaceEvent.ConnectionFailed>().first() }
        assertEquals(PatternSpaceClientError.ConnectionRefused(401), refusal.error)
    }

    @Test fun clientOutputCallsCarryServerAssignedIdentity() = serve(live()) { live ->
        live.withClient { client ->
            assertEquals(live.delegate.outputStatus, client.output.blank())
            assertEquals(live.delegate.outputStatus, client.output.resume())
            client.pattern.clear()
        }
        val blank = live.delegate.contexts("blank").single()
        assertEquals(listOf(blank), live.delegate.contexts("resume"))
        assertEquals(listOf(blank), live.delegate.contexts("clear"))
    }

    @Test fun unauthenticatedClientNeverReachesOutputDelegate() = serve(live()) { live ->
        live.withClient("wrong-token") { client ->
            val refused = client.events.filterIsInstance<PatternSpaceEvent.ConnectionFailed>().first().error
            assertEquals(PatternSpaceClientError.ConnectionRefused(401), refused)
            // The refusal can come before or after a call is waiting, so only the kind of error is certain.
            val error = runCatching { client.output.blank() }.exceptionOrNull()
            assertTrue("$error", error is PatternSpaceClientError)
        }
        assertEquals(emptyList<OutputRequestContext>(), live.delegate.contexts("blank"))
    }

    @Test fun healthCheckLeavesActiveControllerConnected() {
        for (token in listOf(TOKEN, null)) serve(live(token = token)) { live ->
            live.withClient(token) { client ->
                live.awaitLifecycle("connected:A")
                val http = URI("http://127.0.0.1:${live.port}${PatternSpaceHealth.PATH}").toURL().openConnection() as HttpURLConnection
                val body = http.inputStream.use { it.readBytes() }
                assertEquals(200, http.responseCode)
                assertEquals("application/json", http.contentType)
                assertEquals(body.size, http.contentLength)
                assertEquals("close", http.getHeaderField("Connection"))
                val health = JSONValue.parse(body).decodeAs<PatternSpaceHealth>()
                assertEquals(PatternSpaceHealth(authRequired = token != null, platform = PlatformName.ANDROID.rawValue), health)
                val record = live.server.serviceAttributes
                assertEquals("1", record["discoveryVersion"])
                assertEquals(health.instanceID, UUID.fromString(record["instanceID"]))
                assertEquals(health.platform, record["platform"])
                assertEquals(health.protocolVersion, record["protocolVersion"])
                assertEquals((token != null).toString(), record["authRequired"])
                await("only the client is connected") { live.server.openConnections.size == 1 }
                assertTrue(client.device.status().sourceActive)
                assertEquals(listOf("connected:A"), live.lifecycle)
            }
        }
    }

    @Test fun evictionAndShutdownNotifyEachClientExactlyOnceInOrder() = serve(live()) { live ->
        val a = live.connect()
        live.awaitLifecycle("connected:A")
        // The evicted client would connect again after a second, so it must be gone before that.
        val b = live.connect()
        live.awaitLifecycle("connected:A", "EVICTED:A", "connected:B")
        a.disconnect()
        await("A's socket is closed") { live.server.openConnections.size == 1 }
        live.server.stop()
        b.disconnect()
        assertEquals(listOf("connected:A", "EVICTED:A", "connected:B", "SERVER_STOPPED:B"), live.lifecycle)
    }

    @Test fun ordinaryCloseAfterEvictionNotifiesClosed() = serve(live()) { live ->
        val a = live.connect()
        live.awaitLifecycle("connected:A")
        val b = live.connect()
        live.awaitLifecycle("connected:A", "EVICTED:A", "connected:B")
        a.disconnect()
        b.disconnect()
        live.awaitLifecycle("connected:A", "EVICTED:A", "connected:B", "CLOSED:B")
        await("all sockets are closed") { live.server.openConnections.size == 0 }
        assertEquals(4, live.lifecycle.size)
    }

    @Test fun ordinaryCloseNotifiesClosedWhileOtherSocketsRemainOpen() = serve(live()) { live ->
        val a = live.connect()
        live.awaitLifecycle("connected:A")
        Socket("127.0.0.1", live.port).use {
            await("both sockets are open") { live.server.openConnections.size == 2 }
            a.disconnect()
            live.awaitLifecycle("connected:A", "CLOSED:A")
            await("A's socket is closed") { live.server.openConnections.size == 1 }
        }
    }

    @Test fun unauthenticatedRejectionProducesNoLifecycleCallbacks() = serve(live()) { live ->
        assertThrows(Exception::class.java) { live.withClient("wrong-token") { it.device.status() } }
        await("the socket is closed") { live.server.openConnections.size == 0 }
        live.server.stop()
        assertEquals(emptyList<String>(), live.lifecycle)
    }

    @Test fun connectionAcceptedAfterStopNeverRegisters() = serve(live()) { live ->
        live.server.stop()
        ServerSocket(0).use { relay ->
            RawClient(relay.localPort).use { client ->
                live.server.accept(relay.accept())
                val answer = try {
                    client.send(RawClient.upgradeRequest(TOKEN))
                    client.readHeader()
                } catch (_: IOException) {
                    ""
                }
                assertFalse(answer.startsWith("HTTP/1.1 101"))
            }
        }
        assertEquals(emptyList<String>(), live.lifecycle)
        assertEquals(0, live.server.openConnections.size)
    }

    @Test fun stopFromEvictionCallbackPreventsReplacementRegistration() = serve(live()) { live ->
        val record = live.server.onClientDisconnected
        live.server.onClientDisconnected = { id, reason ->
            record?.invoke(id, reason)
            if (reason == ClientDisconnectReason.EVICTED) live.server.stop()
        }
        val a = live.connect()
        live.awaitLifecycle("connected:A")
        val b = live.connect()
        live.awaitLifecycle("connected:A", "EVICTED:A")
        await("all sockets are closed") { live.server.openConnections.size == 0 }
        a.disconnect()
        b.disconnect()
        assertEquals(listOf("connected:A", "EVICTED:A"), live.lifecycle)
    }

    @Test fun signalClientMethodsRoundTripWithoutPatchFallback() {
        val host = MockDelegate().apply {
            supportsSignalSnapshot = true
            supportsSignalProbe = true
        }
        val patch = PatchParams(
            PSColor(0.0, 0.0, 0.0), listOf(PatchRectangle(PSColor(1.0, 0.0, 0.0), 0.0, 0.0, 1.0, 1.0)), BitDepth.TEN,
        )
        serve(live(host)) { live ->
            live.withClient { client ->
                assertEquals("epoch", client.device.signalSnapshot().evidence.identity.diagnosticsEpoch)
                client.pattern.displayProbe(SignalProbeParams(patch, "guard"))
                // A malformed guard is refused before it is sent.
                host.signalProbeParams = null
                val error = runCatching { client.pattern.displayProbe(SignalProbeParams(patch, "")) }.exceptionOrNull()
                assertEquals(PSErrorCode.INVALID_PARAMS, (error as PSDispatchError).code)
                assertNull(host.signalProbeParams)
                client.pattern.displayProbe(SignalProbeParams(patch, "guard"))
            }
        }
        assertEquals(patch, host.signalProbeParams?.patch)
        assertEquals(host.signalReadContext, host.signalProbeContext)
        assertEquals(emptyList<OutputRequestContext>(), host.contexts("patch"))
    }

    @Test fun newSignalClientReceivesMethodNotFoundFromOldHost() = serve(live()) { live ->
        live.withClient { client ->
            val error = runCatching { client.device.signalSnapshot() }.exceptionOrNull()
            assertEquals(PSErrorCode.METHOD_NOT_FOUND, (error as PSDispatchError).code)
            assertTrue(client.device.status().sourceActive)
        }
    }

    private fun protocol14Host() = MockDelegate().apply {
        supportsRangeScalingControl = true
        capabilitiesResult = capabilitiesResult.copy(
            features = features().copy(rangeScalingControl = true, calibrationLUTUpload = true), outputBlank = true,
        )
    }

    private fun ramp(size: Int) = FloatArray(3 * size * size * size) { it % 1000 / 1000f }

    @Test fun lutUploadRoundTripsOverRealWebSocket() {
        val host = protocol14Host()
        val payload = LUTUploadEncoding.payload(ramp(65), 65)
        serve(live(host)) { live ->
            val status = live.withClient { it.calibration.uploadLUT(65, ramp(65), name = "ramp.cube", apply = false) }
            assertEquals("active", status.state)
        }
        assertArrayEquals(payload, host.lutUploadBytes)
        assertEquals((0 until 74).toList(), host.lutChunkIndexes)
        assertEquals(LUTUploadEncoding.sha256Hex(payload), host.commitLUTUploadCalls.single().sha256)
    }

    /**
     * Base64 of some valid samples is mostly "/" (here 0.99999994, the largest value below 1).
     * Escaping those as "\/" would push a chunk past the server's frame limit.
     */
    @Test fun lutUploadFitsTheFrameWhateverTheSamplesEncodeTo() {
        val host = protocol14Host()
        serve(live(host)) { live ->
            live.withClient { client ->
                for (size in listOf(17, 33)) {
                    val samples = FloatArray(3 * size * size * size) { Math.nextDown(1f) }
                    assertEquals("active", client.calibration.uploadLUT(size, samples, name = "clip.cube", apply = false).state)
                    assertArrayEquals(LUTUploadEncoding.payload(samples, size), host.lutUploadBytes)
                }
            }
        }
    }

    @Test fun repeatUploadIsCached() {
        val host = protocol14Host()
        val hash = LUTUploadEncoding.sha256Hex(LUTUploadEncoding.payload(ramp(17), 17))
        host.lutCachedHashes += hash
        serve(live(host)) { live ->
            val status = live.withClient { it.calibration.uploadLUT(17, ramp(17), name = "ramp.cube", apply = false) }
            assertEquals("active", status.state)
        }
        assertEquals(0, host.uploadLUTChunkCalls.size)
        assertEquals(hash, host.commitLUTUploadCalls.single().sha256)
        assertNull(host.commitLUTUploadCalls.single().uploadId)
    }

    @Test fun unscaledPatchRoundTripsOverRealWebSocket() {
        val host = protocol14Host()
        serve(live(host)) { live ->
            live.withClient { it.pattern.displayColor(PSColor(1.0, 1.0, 1.0), BitDepth.TEN, rangeScaling = RangeScaling.UNSCALED) }
        }
        assertEquals(RangeScaling.UNSCALED, host.displayedColorScaling)
    }
}
