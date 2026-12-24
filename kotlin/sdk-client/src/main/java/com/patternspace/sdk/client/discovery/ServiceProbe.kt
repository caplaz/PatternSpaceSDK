package com.patternspace.sdk.client.discovery

import com.patternspace.sdk.core.json.JSONParseException
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.models.PatternSpaceHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Asks a host for its health. It never opens a WebSocket, because that would take the place of the
 * client the host is serving.
 */
internal object ServiceProbe {
    private const val MAX_RESPONSE_BYTES = 8_192
    private const val TIMEOUT_MILLIS = 2_000L

    /** Null unless the host answers in time as the instance it advertises. */
    suspend fun verify(service: BrowsedService): VerifiedPatternSpaceService? {
        val id = advertisedID(service.attributes) ?: return null
        if (service.port !in 1..65_535 || !(isLocalHost(service.host) || isAddress(service.host))) return null
        return withTimeoutOrNull(TIMEOUT_MILLIS) { request(service, id) }
    }

    fun advertisedID(attributes: Map<String, String>): UUID? {
        val text = attributes["instanceID"]
        if (attributes["discoveryVersion"] != "1" || text == null || !UUID_FORM.matches(text)) return null
        return UUID.fromString(text)
    }

    /** A `.local` name that is safe in the HTTP header. The name comes from the peer. */
    fun isLocalHost(host: String): Boolean = host.length <= 253 && host.lowercase().endsWith(".local") &&
        host.split('.').all { label ->
            label.length in 1..63 && label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }
        }

    /** An IP address, which needs no name lookup. IPv6 may name its interface. */
    private fun isAddress(host: String) = IPV4_FORM.matches(host) || ':' in host && IPV6_FORM.matches(host)

    private suspend fun request(service: BrowsedService, id: UUID): VerifiedPatternSpaceService? =
        suspendCancellableCoroutine { continuation ->
            val socket = Socket()
            // Ends a blocked read. The caller does not wait for a slow name lookup either.
            continuation.invokeOnCancellation { socket.closeQuietly() }
            Dispatchers.IO.asExecutor().execute {
                val result = try {
                    exchange(socket, service, id)
                } catch (_: IOException) {
                    null
                }
                socket.closeQuietly()
                continuation.resume(result)
            }
        }

    private fun exchange(socket: Socket, service: BrowsedService, id: UUID): VerifiedPatternSpaceService? {
        socket.connect(InetSocketAddress(service.host, service.port), TIMEOUT_MILLIS.toInt())
        val host = service.host.substringBefore('%').let { if (':' in it) "[$it]" else it }
        val request = "GET ${PatternSpaceHealth.PATH} HTTP/1.1\r\nHost: $host:${service.port}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().write(request.encodeToByteArray())
        // The host closes after the response. Stop at the first byte that is too much.
        val buffer = ByteArray(MAX_RESPONSE_BYTES + 1)
        var size = 0
        while (size < buffer.size) {
            val count = socket.getInputStream().read(buffer, size, buffer.size - size)
            if (count < 0) break
            size += count
        }
        val health = decode(buffer.copyOf(size), id) ?: return null
        return VerifiedPatternSpaceService(service.name, service.host, numericAddress(socket.inetAddress), service.port, health)
    }

    /** Only a link-local address needs its interface to be reached. */
    private fun numericAddress(address: InetAddress): String {
        val text = address.hostAddress.orEmpty()
        return if (address.isLinkLocalAddress) text else text.substringBefore('%')
    }

    /** Null unless the response is complete, well formed, compatible and from the expected instance. */
    fun decode(response: ByteArray, expectedID: UUID): PatternSpaceHealth? {
        if (response.size > MAX_RESPONSE_BYTES) return null
        // One character per byte, so positions in the text are positions in the response.
        val text = response.toString(Charsets.ISO_8859_1)
        val end = text.indexOf("\r\n\r\n")
        if (end < 0) return null
        val lines = text.take(end).split("\r\n")
        if (lines.first() != "HTTP/1.1 200 OK") return null
        val fields = HashMap<String, String>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon < 1) return null
            if (fields.put(line.take(colon).lowercase(), line.drop(colon + 1).trim(' ', '\t')) != null) return null
        }
        val body = response.copyOfRange(end + 4, response.size)
        if ("transfer-encoding" in fields || fields["content-length"] != body.size.toString() ||
            fields["content-type"]?.lowercase()?.substringBefore(';') != "application/json"
        ) {
            return null
        }
        val health = try {
            JSONValue.parse(body).decodeAs<PatternSpaceHealth>()
        } catch (_: JSONParseException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        return health.takeIf { it.isCompatible && it.instanceID == expectedID }
    }

    private fun Socket.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
            // Closed all the same.
        }
    }

    private val UUID_FORM = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    private val IPV4_FORM = Regex("\\d{1,3}(\\.\\d{1,3}){3}")
    private val IPV6_FORM = Regex("[0-9a-fA-F:.]+(%[0-9a-zA-Z._-]+)?")
}
