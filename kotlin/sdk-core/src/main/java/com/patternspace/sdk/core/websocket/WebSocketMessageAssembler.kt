package com.patternspace.sdk.core.websocket

import com.patternspace.sdk.core.InternalPatternSpaceApi
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * Joins the frames of one connection into messages. Only whole UTF-8 messages come out.
 * Control frames may arrive between any two parts of a message. Not thread-safe.
 */
@InternalPatternSpaceApi
public class WebSocketMessageAssembler(private val maxMessageBytes: Int = WebSocketFrameCodec.MAX_PAYLOAD_BYTES) {
    public sealed class Action {
        /** Nothing to do yet. */
        public data object Wait : Action()
        public class Text(public val bytes: ByteArray) : Action()

        /** Answer a ping with these bytes. */
        public class Pong(public val bytes: ByteArray) : Action()

        /** Close the connection with this status code. */
        public data class Close(val code: Int) : Action()
    }

    private var partial: ByteArrayOutputStream? = null

    public fun consume(frame: WebSocketFrame): Action {
        val pending = partial
        return when (frame.opcode) {
            WebSocketFrame.Opcode.PING -> Action.Pong(frame.payload)
            WebSocketFrame.Opcode.PONG -> Action.Wait
            WebSocketFrame.Opcode.CLOSE -> Action.Close(1000)
            WebSocketFrame.Opcode.BINARY -> Action.Close(if (pending == null) 1003 else 1002)
            WebSocketFrame.Opcode.TEXT -> when {
                pending != null -> Action.Close(1002)
                frame.fin -> complete(frame.payload)
                else -> {
                    partial = ByteArrayOutputStream().apply { write(frame.payload, 0, frame.payload.size) }
                    Action.Wait
                }
            }
            WebSocketFrame.Opcode.CONTINUATION -> when {
                pending == null -> Action.Close(1002)
                frame.payload.size > maxMessageBytes - pending.size() -> Action.Close(1009)
                else -> {
                    pending.write(frame.payload, 0, frame.payload.size)
                    if (frame.fin) {
                        partial = null
                        complete(pending.toByteArray())
                    } else {
                        Action.Wait
                    }
                }
            }
        }
    }

    private fun complete(message: ByteArray): Action = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(message))
        Action.Text(message)
    } catch (_: CharacterCodingException) {
        Action.Close(1007)
    }
}
