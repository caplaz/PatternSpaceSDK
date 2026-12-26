package com.patternspace.sdk.client

import org.junit.Assert.assertEquals
import org.junit.Test

class PatternSpaceClientErrorTest {
    @Test fun disconnectedErrorDescription() =
        assertEquals("The server closed the connection", PatternSpaceClientError.Disconnected.message)

    @Test fun disconnectedLocalizedDescription() {
        val error: Throwable = PatternSpaceClientError.Disconnected
        assertEquals("The server closed the connection", error.localizedMessage)
    }

    @Test fun connectionRefusedErrorDescription() = assertEquals(
        "The host refused the connection (HTTP 401)",
        PatternSpaceClientError.ConnectionRefused(401).message,
    )

    @Test fun timedOutErrorDescription() =
        assertEquals("The host did not answer device.status in time", PatternSpaceClientError.TimedOut("device.status").message)

    @Test fun featureUnavailableErrorDescription() = assertEquals(
        "The host does not support calibrationLUTUpload",
        PatternSpaceClientError.FeatureUnavailable("calibrationLUTUpload").message,
    )

    @Test fun invalidArgumentErrorDescription() = assertEquals(
        "Invalid argument: a chunk must not be empty",
        PatternSpaceClientError.InvalidArgument("a chunk must not be empty").message,
    )

    @Test fun invalidResponseErrorDescription() =
        assertEquals("Invalid response: no upload id", PatternSpaceClientError.InvalidResponse("no upload id").message)
}
