package com.patternspace.sdk.client.discovery

import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.PatternSpaceHealth
import com.patternspace.sdk.core.models.PlatformName
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.concurrent.thread

class ServiceProbeTest {
    private val health = PatternSpaceHealth(authRequired = true, platform = PlatformName.ANDROID.rawValue)
    private val members = JSONValue.encode(health).objectValue!!
    private val body = json(members)

    private fun json(members: Map<String, JSONValue>) = JSONValue.stringify(JSONValue.ObjectValue(members)).encodeToByteArray()

    private fun response(body: ByteArray, status: String = "200 OK", extra: String = "") =
        "HTTP/1.1 $status\r\nContent-Type: application/json\r\n${extra}Content-Length: ${body.size}\r\n\r\n".encodeToByteArray() + body

    private fun attributes(id: UUID = health.instanceID) = mapOf("discoveryVersion" to "1", "instanceID" to id.toString())

    @Test fun requiresDiscoveryOptInAndInstanceIdentity() {
        val id = UUID.randomUUID()
        assertNull(ServiceProbe.advertisedID(mapOf("protocolVersion" to "1.4", "authRequired" to "false")))
        assertNull(ServiceProbe.advertisedID(mapOf("discoveryVersion" to "1", "instanceID" to "invalid")))
        assertNull(ServiceProbe.advertisedID(mapOf("discoveryVersion" to "1", "instanceID" to "1-1-1-1-1")))
        assertNull(ServiceProbe.advertisedID(mapOf("discoveryVersion" to "2", "instanceID" to id.toString())))
        assertEquals(id, ServiceProbe.advertisedID(mapOf("discoveryVersion" to "1", "instanceID" to id.toString().uppercase())))
    }

    @Test fun onlyLocalDNSHostnamesAreAccepted() {
        assertTrue(ServiceProbe.isLocalHost("Studio-1.local"))
        for (host in listOf(".local", "studio..local", "192.0.2.1", "a\r\nb.local", "a:443.local", "a.example")) {
            assertFalse(host, ServiceProbe.isLocalHost(host))
        }
    }

    @Test fun strictHealthResponseFramingAndMatchingIdentity() {
        val good = response(body)
        assertEquals(health, ServiceProbe.decode(good, health.instanceID))
        assertNull(ServiceProbe.decode(good, UUID.randomUUID()))
        val malformed = listOf(
            response(body, status = "400 Bad Request"),
            response(body, extra = "Content-Length: ${body.size}\r\n"),
            response(body, extra = "Transfer-Encoding: chunked\r\n"),
            response(body, extra = "Padding: ${"x".repeat(8_192)}\r\n"),
            response("{}".encodeToByteArray()),
            good.copyOf(good.size - 1),
            good + 0,
        )
        for (packet in malformed) assertNull(packet.decodeToString(), ServiceProbe.decode(packet, health.instanceID))
        for (version in listOf("", "1.", "1.-1", "1.4.0", "other", "2.0")) {
            val unsupported = response(json(members + ("protocolVersion" to version.jsonString())))
            assertNull(version, ServiceProbe.decode(unsupported, health.instanceID))
        }
        assertNull(ServiceProbe.decode(response(json(members + ("service" to "Other".jsonString()))), health.instanceID))
    }

    @Test fun loopbackProbeUsesOnlyHealthAndReportsConnectedAddress() {
        var request = ""
        val (result, port) = probe { socket ->
            request = socket.readRequest()
            val reply = response(body)
            socket.getOutputStream().write(reply, 0, 12)
            socket.getOutputStream().write(reply, 12, reply.size - 12)
        }
        // Swift connects to an endpoint and names the host separately. Here the address is both.
        assertEquals("GET /patternspace/health HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\n\r\n", request)
        assertEquals(VerifiedPatternSpaceService("Studio", "127.0.0.1", "127.0.0.1", port, health), result)
    }

    private fun Socket.readRequest(): String {
        val request = StringBuilder()
        while (!request.endsWith("\r\n\r\n")) request.append(getInputStream().read().toChar())
        return request.toString()
    }

    /** Probes a host that behaves as [serve] says. Returns the result and the port. */
    private fun probe(serve: (Socket) -> Unit): Pair<VerifiedPatternSpaceService?, Int> =
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { listener ->
            val host = thread {
                try {
                    listener.accept().use(serve)
                } catch (_: IOException) {
                    // The probe closed the connection.
                }
            }
            val service = BrowsedService("Studio", "127.0.0.1", listener.localPort, attributes())
            val result = runBlocking { ServiceProbe.verify(service) }
            host.join(5_000)
            assertFalse("the probe left the connection open", host.isAlive)
            result to listener.localPort
        }

    // Kotlin only

    @Test fun probeStopsAt8192Bytes() {
        var written = 0
        val (result, _) = probe { socket ->
            socket.readRequest()
            val block = ByteArray(1_024) { 'a'.code.toByte() }
            repeat(100_000) { socket.getOutputStream().write(block); written += block.size }
        }
        assertNull(result)
        assertTrue("$written bytes", written < 50_000_000)
    }

    @Test fun silentHostTimesOutIn2Seconds() {
        val start = System.nanoTime()
        val (result, _) = probe { it.readRequest(); it.getInputStream().read() }
        assertNull(result)
        assertTrue((System.nanoTime() - start) / 1_000_000 in 1_900..4_000)
    }

    @Test fun aHostOutsideTheLocalNetworkNamesIsNotContacted() = runBlocking {
        for (host in listOf("example.com", "localhost", "a\r\nb.local", "")) {
            assertNull(ServiceProbe.verify(BrowsedService("Studio", host, 80, attributes())))
        }
        assertNull(ServiceProbe.verify(BrowsedService("Studio", "127.0.0.1", 0, attributes())))
    }
}
