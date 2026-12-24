package com.patternspace.sdk.client

/** Errors of [PatternSpaceClient] itself. Errors the host reports are `PSDispatchError`s. */
public sealed class PatternSpaceClientError(override val message: String) : Exception(message) {
    /** There is no connection, or it ended for any reason while the call was waiting. */
    public data object Disconnected : PatternSpaceClientError("The server closed the connection") {
        private fun readResolve(): Any = Disconnected
    }

    /** The host refused the connection. Status 401 means a missing or wrong token. */
    public data class ConnectionRefused(val httpStatus: Int) :
        PatternSpaceClientError("The host refused the connection (HTTP $httpStatus)")

    /** The host did not answer in time. The client then closes the connection and opens a new one. */
    public data class TimedOut(val method: String) : PatternSpaceClientError("The host did not answer $method in time")

    /** The host does not support the feature the call needs. */
    public data class FeatureUnavailable(val feature: String) :
        PatternSpaceClientError("The host does not support $feature")

    /** The argument does not fit the protocol, so nothing was sent. */
    public data class InvalidArgument(val detail: String) : PatternSpaceClientError("Invalid argument: $detail")

    /** The host's answer does not fit the protocol. */
    public data class InvalidResponse(val detail: String) : PatternSpaceClientError("Invalid response: $detail")
}
