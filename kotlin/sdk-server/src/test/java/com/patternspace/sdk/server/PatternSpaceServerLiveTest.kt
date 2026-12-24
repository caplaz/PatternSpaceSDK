package com.patternspace.sdk.server

import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.DeviceInfo
import com.patternspace.sdk.core.models.DeviceStatus
import com.patternspace.sdk.core.models.DisplayListResult
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatternInfo
import com.patternspace.sdk.core.models.PlatformName
import com.patternspace.sdk.core.models.Resolution
import com.patternspace.sdk.core.models.SetPeakWhiteParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.Socket

class PatternSpaceServerLiveTest {
    @Test fun validTokenUpgradesReceivesConnectionReadyAndDispatchesRpc() {
        val server = PatternSpaceServer(
            token = "1234",
            delegate = LiveTestDelegate(),
            connectionReady = { authenticated ->
                com.patternspace.sdk.core.models.ConnectionReadyParams(
                    protocolVersion = "1.0",
                    name = "PatternSpace",
                    resolution = Resolution(1920, 1080),
                    colorFormat = "RGB",
                    bitDepth = 10,
                    hdrMode = "SDR",
                    refreshRate = 60,
                    outputRange = "full",
                    currentPatternId = null,
                    sourceActive = true,
                    authenticated = authenticated,
                )
            },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        )
        server.start(0)
        try {
            Socket("127.0.0.1", server.boundPort).use { socket ->
                socket.writeHandshake("Authorization: Bearer 1234")
                assertTrue(socket.readHttpResponse().contains("101 Switching Protocols"))
                assertTrue(socket.readServerTextFrame().contains("connectionReady"))

                socket.sendMaskedText("""{"jsonrpc":"2.0","id":"1","method":"pattern.list","params":{}}""")
                val response = socket.readServerTextFrame()
                assertTrue(response.contains(""""result""""))
                assertTrue(response.contains("Color-One-Red"))
            }
        } finally {
            server.stop()
        }
    }

    @Test fun invalidTokenIsRejectedAndInsecureModeAcceptsWithoutAuth() {
        val secure = PatternSpaceServer("1234", LiveTestDelegate(), { readyParams(it) }, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        secure.start(0)
        try {
            Socket("127.0.0.1", secure.boundPort).use { socket ->
                socket.writeHandshake("Authorization: Bearer bad")
                assertTrue(socket.readHttpResponse().contains("401 Unauthorized"))
            }
        } finally {
            secure.stop()
        }

        val insecure = PatternSpaceServer(null, LiveTestDelegate(), { readyParams(it) }, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        insecure.start(0)
        try {
            Socket("127.0.0.1", insecure.boundPort).use { socket ->
                socket.writeHandshake()
                assertTrue(socket.readHttpResponse().contains("101 Switching Protocols"))
                assertTrue(socket.readServerTextFrame().contains("connectionReady"))
            }
        } finally {
            insecure.stop()
        }
    }

    @Test fun closeFrameRepliesNormalClosureBeforeSocketCloses() {
        val server = PatternSpaceServer(null, LiveTestDelegate(), { readyParams(it) }, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        server.start(0)
        try {
            Socket("127.0.0.1", server.boundPort).use { socket ->
                socket.writeHandshake()
                assertTrue(socket.readHttpResponse().contains("101 Switching Protocols"))
                socket.readServerTextFrame()

                socket.sendMaskedClose()
                val close = socket.readServerFrame()
                assertEquals(8, close.opcode)
                // Swift always replies status 1000 (normal closure), never echoing the client
                // payload.
                assertEquals(listOf<Byte>(0x03, 0xE8.toByte()), close.payload.toList())
            }
        } finally {
            server.stop()
        }
    }

    @Test fun textRequestsAboveSixtyPerSecondReturnRateLimitError() {
        val server = PatternSpaceServer(null, LiveTestDelegate(), { readyParams(it) }, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        server.start(0)
        try {
            Socket("127.0.0.1", server.boundPort).use { socket ->
                socket.writeHandshake()
                assertTrue(socket.readHttpResponse().contains("101 Switching Protocols"))
                socket.readServerTextFrame()

                repeat(61) { index ->
                    socket.sendMaskedText("""{"jsonrpc":"2.0","id":${index + 1},"method":"pattern.list","params":{}}""")
                }

                var last = ""
                repeat(61) { last = socket.readServerTextFrame() }
                assertTrue(last.contains(""""code":-32006"""))
            }
        } finally {
            server.stop()
        }
    }

    @Test fun clientMayCloseImmediatelyAfterUpgradeWithoutCrashingServerCoroutine() {
        var uncaught: Throwable? = null
        val handler = CoroutineExceptionHandler { _, error -> uncaught = error }
        val server = PatternSpaceServer(
            null,
            LiveTestDelegate(),
            { readyParams(it) },
            CoroutineScope(SupervisorJob() + Dispatchers.IO + handler),
        )
        server.start(0)
        try {
            Socket("127.0.0.1", server.boundPort).use { socket ->
                socket.writeHandshake()
                assertTrue(socket.readHttpResponse().contains("101 Switching Protocols"))
            }
            Thread.sleep(200)
            assertEquals(null, uncaught)
        } finally {
            server.stop()
        }
    }

    companion object {
        fun readyParams(authenticated: Boolean) = com.patternspace.sdk.core.models.ConnectionReadyParams(
            protocolVersion = "1.0",
            name = "PatternSpace",
            resolution = Resolution(1, 1),
            colorFormat = "RGB",
            bitDepth = 10,
            hdrMode = "SDR",
            refreshRate = 60,
            outputRange = "full",
            currentPatternId = null,
            sourceActive = true,
            authenticated = authenticated,
        )
    }
}

internal class LiveTestDelegate : PatternSpaceServerDelegate {
    override suspend fun displayPattern(id: String) = Unit
    override suspend fun displayColor(color: PSColor, bitDepth: BitDepth) = Unit
    override suspend fun displayPatch(params: PatchParams) = Unit
    override suspend fun clearDisplay() = Unit
    override suspend fun listPatterns(category: String?, subcategory: String?): List<PatternInfo> =
        listOf(PatternInfo("Color-One-Red", "Red", "color", "Solid"))
    override suspend fun getPattern(id: String): PatternInfo = listPatterns(null, null).first()
    override suspend fun deviceInfo(): DeviceInfo = DeviceInfo("PatternSpace", Resolution(1, 1), "RGB", 10, "SDR", 60, "full")
    override suspend fun deviceStatus(): DeviceStatus = DeviceStatus(null, true)
    override suspend fun listDisplays(): DisplayListResult = DisplayListResult(PlatformName.IOS, null, emptyList())
    override suspend fun setPeakWhite(params: SetPeakWhiteParams): com.patternspace.sdk.core.models.DisplayEntry {
        throw PSDispatchError(PSErrorCode.DISPLAY_NOT_FOUND)
    }
    override val isSourceActive: Boolean = true
}

private fun Socket.writeHandshake(extraHeaders: String = "") {
    val lines = mutableListOf(
        "GET /patternspace HTTP/1.1",
        "Host: 127.0.0.1",
        "Upgrade: websocket",
        "Connection: Upgrade",
        "Sec-WebSocket-Version: 13",
        "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==",
    )
    if (extraHeaders.isNotBlank()) lines += extraHeaders
    val request = lines.joinToString("\r\n") + "\r\n\r\n"
    getOutputStream().write(request.encodeToByteArray())
    getOutputStream().flush()
}

private fun Socket.readHttpResponse(): String {
    val bytes = ArrayList<Byte>()
    while (true) {
        val next = getInputStream().read()
        if (next < 0) break
        bytes += next.toByte()
        val size = bytes.size
        if (size >= 4 && bytes[size - 4] == 13.toByte() && bytes[size - 3] == 10.toByte() && bytes[size - 2] == 13.toByte() && bytes[size - 1] == 10.toByte()) break
    }
    return bytes.toByteArray().decodeToString()
}

private fun Socket.readServerTextFrame(): String {
    val frame = readServerFrame()
    check(frame.opcode == 1) { "opcode=${frame.opcode} payload=${frame.payload.decodeToString()}" }
    return frame.payload.decodeToString()
}

private data class ServerFrame(val opcode: Int, val payload: ByteArray)

private fun Socket.readServerFrame(): ServerFrame {
    val input = getInputStream()
    val first = input.read()
    val second = input.read()
    check(first >= 0 && second >= 0) { "expected WebSocket frame but socket closed" }
    var length = second and 0x7f
    if (length == 126) length = (input.read() shl 8) or input.read()
    val payload = ByteArray(length)
    var offset = 0
    while (offset < length) offset += input.read(payload, offset, length - offset)
    return ServerFrame(first and 0x0f, payload)
}

private fun Socket.sendMaskedText(text: String) {
    val payload = text.encodeToByteArray()
    val mask = byteArrayOf(1, 2, 3, 4)
    val header = mutableListOf<Byte>(0x81.toByte())
    header += (0x80 or payload.size).toByte()
    val masked = payload.mapIndexed { index, byte -> (byte.toInt() xor mask[index % 4].toInt()).toByte() }
    getOutputStream().write((header + mask.toList() + masked).toByteArray())
    getOutputStream().flush()
}

private fun Socket.sendMaskedClose() {
    val mask = byteArrayOf(1, 2, 3, 4)
    getOutputStream().write((listOf(0x88.toByte(), 0x80.toByte()) + mask.toList()).toByteArray())
    getOutputStream().flush()
}
