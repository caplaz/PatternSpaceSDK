@file:OptIn(InternalPatternSpaceApi::class)

package com.patternspace.sdk.server

import com.patternspace.sdk.core.InternalPatternSpaceApi
import com.patternspace.sdk.core.websocket.WebSocketFrame.Opcode
import com.patternspace.sdk.server.RawClient.Companion.fragments
import com.patternspace.sdk.server.RawClient.Companion.masked
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Splits messages the way ColourSpace does. */
class FragmentedLUTUploadTest {
    private val live = LiveServer(requestsPerSecond = 60).start()
    private val delegate = live.delegate

    private fun upgradeOfSize(size: Int): String {
        val padding = size - RawClient.upgradeRequest(TOKEN, "X-Padding: \r\n").length
        return RawClient.upgradeRequest(TOKEN, "X-Padding: ${"a".repeat(padding)}\r\n").also { assertEquals(size, it.length) }
    }

    @Test fun headerLimitExcludesFirstFragment() = live.use {
        RawClient(live.port).use { client ->
            val (first, second) = fragments(request("device.status"), 40)
            client.send(upgradeOfSize(16_384).encodeToByteArray() + first)
            assertTrue(client.readHeader().startsWith("HTTP/1.1 101"))
            assertEquals("connectionReady", client.nextMessage()["method"]?.stringValue)
            client.send(second)
            val answer = client.nextMessage()
            assertEquals("1", answer["id"]?.stringValue)
            assertNotNull(answer["result"])
        }
    }

    @Test fun oversizedHeaderClosesBeforeUpgrade() = live.use {
        for (terminated in listOf(true, false)) RawClient(live.port).use { client ->
            val header = upgradeOfSize(16_385)
            client.send(if (terminated) header else header.dropLast(4) + "aaaa")
            await("the connection closes") { client.isClosedByServer() }
        }
    }

    @Test fun invalidMessageReturnsCloseCode() = live.use {
        val split = masked(byteArrayOf(0xc3.toByte()), fin = false) + masked(byteArrayOf(0x20), Opcode.CONTINUATION)
        for ((code, input) in listOf(1003 to masked(byteArrayOf(42), Opcode.BINARY), 1007 to split)) live.client().use { client ->
            client.send(input)
            assertEquals(code, client.closeCode())
        }
    }

    @Test fun colourSpaceChunkDispatchesOnceAfterContinuation() = live.use {
        // 3,750 RGB samples.
        val raw = ByteBuffer.allocate(45_000).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(11_250) { putFloat(it % 256 / 255f) }
        }.array()
        fun message(index: Int) = request(
            "calibration.uploadLUTChunk",
            """{"uploadId":"upload-1","index":$index,"data":"${Base64.getEncoder().encodeToString(raw)}"}""",
        )
        live.client().use { client ->
            // The end is held back until the pong arrives, so the first part alone must do nothing.
            val (first, second) = fragments(message(0), 32_768)
            client.send(first + masked("still here".encodeToByteArray(), Opcode.PING))
            val pong = client.nextFrame()
            assertEquals(Opcode.PONG, pong.opcode)
            assertEquals("still here", pong.payload.decodeToString())
            assertTrue(delegate.contexts("chunk").isEmpty())

            client.send(second)
            val answer = client.nextMessage()
            assertEquals("1", answer["id"]?.stringValue)
            assertEquals(45_000, answer["result"]["received"]?.intValue)
            assertEquals(listOf(0), delegate.lutChunkIndexes)
            assertArrayEquals(raw, delegate.lutUploadBytes)

            // More than 60 frames are still one request.
            val pieces = fragments(message(1), 900)
            assertTrue(pieces.size > 60)
            client.send(pieces.reduce(ByteArray::plus))
            assertEquals(90_000, client.nextMessage()["result"]["received"]?.intValue)
            assertEquals(listOf(0, 1), delegate.lutChunkIndexes)

            // Each frame is allowed, but the message is one byte too long.
            client.send(
                masked(ByteArray(32_768) { 32 }, fin = false) + masked(ByteArray(32_769) { 32 }, Opcode.CONTINUATION),
            )
            assertEquals(1009, client.closeCode())
            assertEquals(listOf(0, 1), delegate.lutChunkIndexes)
        }
    }
}
