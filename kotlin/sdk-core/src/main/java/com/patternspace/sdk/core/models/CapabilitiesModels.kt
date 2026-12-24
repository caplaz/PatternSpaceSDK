@file:UseSerializers(StrictInt::class, StrictLong::class, StrictULong::class, StrictDouble::class, StrictBoolean::class)

package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.StrictBoolean
import com.patternspace.sdk.core.json.StrictDouble
import com.patternspace.sdk.core.json.StrictInt
import com.patternspace.sdk.core.json.StrictLong
import com.patternspace.sdk.core.json.StrictULong
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** The host app, as reported by `capabilities.list`. */
@Serializable
public data class AppMetadata(val name: String, val version: String, val build: String)

/** What a host can do. Flags added after protocol 1.1 are null when an older host leaves them out. */
@Serializable
public data class CapabilityFeatures(
    val events: Boolean,
    val displayInventory: Boolean,
    val peakWhiteControl: Boolean,
    val outputColorPresets: Boolean,
    val measurementRange: Boolean,
    val catalogPatterns: Boolean,
    val customICCBuilder: Boolean,
    val httpBridge: Boolean,
    val signalSnapshot: Boolean? = null,
    val signalProbe: Boolean? = null,
    /** The host honors `rangeScaling` on pattern calls, on every output it can select. */
    val rangeScalingControl: Boolean? = null,
    /** The host accepts calibration LUT uploads. */
    val calibrationLUTUpload: Boolean? = null,
)

/** Result of `capabilities.list`. */
@Serializable
public data class CapabilitiesResult(
    val protocolVersion: String,
    val app: AppMetadata,
    val sdkVersion: String,
    val platform: PlatformName,
    val authRequired: Boolean,
    /** Method names by namespace. */
    val namespaces: Map<String, List<String>>,
    val features: CapabilityFeatures,
    /** The host supports `output.blank` and `output.resume`. */
    val outputBlank: Boolean? = null,
)
