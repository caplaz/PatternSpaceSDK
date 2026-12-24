package com.patternspace.sdk.server

import java.io.IOException

/** Why a client that was connected is gone. */
public enum class ClientDisconnectReason {
    /** Its socket closed: the client left, the network failed, or it broke the protocol. */
    CLOSED,

    /** A newer client replaced it. */
    EVICTED,

    /** [PatternSpaceServer.stop] closed it. */
    SERVER_STOPPED,
}

/** Reported to [PatternSpaceServer.onListenerEvent]. */
public sealed class PatternSpaceServerListenerEvent {
    /** The server accepts connections on [port]. */
    public data class Ready(val port: Int) : PatternSpaceServerListenerEvent()

    /** The port could not be bound. The server is not listening; call `start` to try again. */
    public data class Failed(val error: IOException) : PatternSpaceServerListenerEvent()
}

/** How often a port that is still in use is tried again: about two seconds in total. */
internal data class BindRetryPolicy(val maxRetries: Int = 20, val delayMillis: Long = 100)
