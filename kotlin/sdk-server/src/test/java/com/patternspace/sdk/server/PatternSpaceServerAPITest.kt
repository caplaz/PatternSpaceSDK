package com.patternspace.sdk.server

import com.patternspace.sdk.core.events.PatternSpaceEvent
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.models.ConnectionReadyParams
import com.patternspace.sdk.core.models.DisplayListResult
import com.patternspace.sdk.core.models.PatternSpaceHealth
import com.patternspace.sdk.core.models.PatternSpaceProtocolMetadata
import com.patternspace.sdk.core.models.PlatformName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PatternSpaceServerAPITest {
    private val delegate = MockDelegate()
    private val server = PatternSpaceServer(TOKEN, PlatformName.ANDROID, delegate, ::readyParams)

    /** Compiles only while the builder takes nothing but the authentication state. */
    @Test fun connectionReadyBuilderDoesNotExposeClientCount() {
        val builder: (Boolean) -> ConnectionReadyParams = ::readyParams
        PatternSpaceServer(token = null, platform = PlatformName.ANDROID, delegate = delegate, connectionReady = builder)
    }

    @Test fun serviceTXTRecordReportsProtocolAndAuthRequirement() = assertEquals(
        mapOf(
            "protocolVersion" to PatternSpaceProtocolMetadata.protocolVersion,
            "authRequired" to "true",
            "discoveryVersion" to "1",
            "instanceID" to PatternSpaceHealth.localInstanceID.toString().uppercase(),
            "platform" to "Android",
        ),
        server.serviceAttributes,
    )

    @Test fun displayChangedNotificationUsesDisplayListPayload() {
        val result = DisplayListResult(PlatformName.MAC_OS, "69734272", listOf(delegate.display))
        val message = JSONValue.parse(server.encode(PatternSpaceEvent.DisplayChanged(result))!!)
        assertEquals("display.changed", message["method"]?.stringValue)
        assertEquals("69734272", message["params"]["selectedDisplayId"]?.stringValue)
    }

    // Kotlin only

    @Test fun connectionFailureIsNotSentToClients() =
        assertNull(server.encode(PatternSpaceEvent.ConnectionFailed(IllegalStateException())))
}
