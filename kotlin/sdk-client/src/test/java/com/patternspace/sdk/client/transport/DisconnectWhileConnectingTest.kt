package com.patternspace.sdk.client.transport

import com.patternspace.sdk.client.PatternSpaceService
import com.patternspace.sdk.core.websocket.WebSocketHandshake
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException

/**
 * A host counts a client as connected when it accepts the upgrade request, a moment before the client has
 * read the reply. A client that leaves in between must still close its socket, or the host keeps it.
 */
class DisconnectWhileConnectingTest {
    private enum class Reply { NEVER, AFTER_DISCONNECT, JUST_BEFORE_DISCONNECT }

    @Test fun theSocketCloses() = runBlocking {
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { listener ->
            listener.soTimeout = 5_000
            for (reply in Reply.entries) repeat(20) { round ->
                val transport = WebSocketTransport()
                transport.connect(PatternSpaceService("test", "127.0.0.1", listener.localPort), token = null)
                listener.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val head = WebSocketHandshake.readHeader(socket.getInputStream())!!.decodeToString()
                    if (reply == Reply.JUST_BEFORE_DISCONNECT) {
                        socket.accept(head)
                        // From before the client reads the reply until after it.
                        Thread.sleep(0, round * 50_000 % 1_000_000)
                    }
                    transport.disconnect()
                    transport.flush()
                    if (reply == Reply.AFTER_DISCONNECT) runCatching { socket.accept(head) }
                    // A reset is a close too: the system sends one when the reply finds the socket closed.
                    // When nothing arrives for 5 seconds, this throws SocketTimeoutException.
                    val input = socket.getInputStream()
                    try {
                        while (input.read() != -1) Unit
                    } catch (_: SocketException) {
                    }
                }
            }
        }
    }

    private fun Socket.accept(head: String) {
        val key = WebSocketHandshake.parseHeaders(head.split("\r\n")).getValue("sec-websocket-key")
        val answer = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: ${WebSocketHandshake.acceptKey(key)}\r\n\r\n"
        getOutputStream().write(answer.encodeToByteArray())
    }
}
