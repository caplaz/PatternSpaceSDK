package com.patternspace.sdk.server

import java.util.UUID

/**
 * Which connection sent a request that changes the output.
 *
 * The server creates [clientID] when it registers a client, and never reads it from the request.
 * A request can still be waiting when its client is replaced or closed. Compare the ID with your
 * current client when you accept the request, and again just before the output changes.
 */
public data class OutputRequestContext(val clientID: UUID)
