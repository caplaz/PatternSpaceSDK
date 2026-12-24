package com.patternspace.sdk.core.models

/** Versions shared by PatternSpace Link clients and servers. */
public object PatternSpaceProtocolMetadata {
    /** PatternSpace Link protocol version implemented by this SDK. */
    public const val protocolVersion: String = "1.4"

    /** SDK version that offers this protocol. Equal to the Swift SDK's. */
    public const val sdkVersion: String = "1.6.0"
}
