@file:UseSerializers(StrictInt::class, StrictLong::class, StrictULong::class, StrictDouble::class, StrictBoolean::class)

package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.StrictBoolean
import com.patternspace.sdk.core.json.StrictDouble
import com.patternspace.sdk.core.json.StrictInt
import com.patternspace.sdk.core.json.StrictLong
import com.patternspace.sdk.core.json.StrictULong
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.util.UUID

/** Public information a host gives before a client opens a session. It contains nothing secret. */
@Serializable
public data class PatternSpaceHealth(
    /** See [PlatformName] for known names. */
    val platform: String,
    val authRequired: Boolean,
    /** Tells hosts with the same name apart. Shared by everything in this process, never stored. */
    @Required
    @Serializable(with = UUIDSerializer::class)
    val instanceID: UUID = localInstanceID,
    @Required val protocolVersion: String = PatternSpaceProtocolMetadata.protocolVersion,
    @Required val service: String = SERVICE,
    @Required val discoveryVersion: Int = DISCOVERY_VERSION,
) {
    /** Checks compatibility only. Discovery does not prove who a host is. */
    public val isCompatible: Boolean
        get() {
            val parts = protocolVersion.split(".")
            return service == SERVICE && discoveryVersion == DISCOVERY_VERSION &&
                parts.size == 2 && parts[0] == "1" &&
                parts[1].all { it in '0'..'9' } && parts[1].toUShortOrNull() != null &&
                platform.encodeToByteArray().size in 1..32 &&
                platform.codePoints().noneMatch(::isControlCharacter)
        }

    public companion object {
        public const val PATH: String = "/patternspace/health"
        public val localInstanceID: UUID = UUID.randomUUID()
        internal const val SERVICE = "PatternSpace"
        internal const val DISCOVERY_VERSION = 1

        private fun isControlCharacter(codePoint: Int): Boolean {
            val type = Character.getType(codePoint)
            return type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
        }
    }
}

/** Swift writes UUIDs in capitals. `UUID.fromString` also accepts short forms, which Swift refuses. */
internal object UUIDSerializer : KSerializer<UUID> {
    private val FORM = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("UUID", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: UUID): Unit = encoder.encodeString(value.toString().uppercase())
    override fun deserialize(decoder: Decoder): UUID {
        val text = decoder.decodeString()
        if (!FORM.matches(text)) throw SerializationException("Invalid UUID")
        return UUID.fromString(text)
    }
}
