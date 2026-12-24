package com.patternspace.sdk.server

import com.patternspace.sdk.client.LUTUploadEncoding
import com.patternspace.sdk.client.PatternSpaceClient
import com.patternspace.sdk.client.PatternSpaceService
import com.patternspace.sdk.core.events.PatternSpaceEvent
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.CalibrationLUTStatus
import com.patternspace.sdk.core.models.CalibrationLUTStatusResult
import com.patternspace.sdk.core.models.CommitLUTUploadParams
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PSOutputBlankReason
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatchRectangle
import com.patternspace.sdk.core.models.PatternSpaceHealth
import com.patternspace.sdk.core.models.PatternSpaceProtocolMetadata
import com.patternspace.sdk.core.models.PlatformName
import com.patternspace.sdk.core.models.RangeScaling
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.URI
import kotlin.system.exitProcess

// The Kotlin half of Tools/interop.sh. SDKInterop/main.swift is the Swift half and does the same.
//   host <port>      serves until standard input closes
//   client <port>    runs every case and exits with 1 at the first failure

private val black = PSColor(0.0, 0.0, 0.0)
private val mixed = PSColor(0.5, 0.25, 1.0)
private val square = PatchRectangle(PSColor(1.0, 1.0, 1.0), 0.25, 0.25, 0.5, 0.5)
private val cube = FloatArray(3 * 17 * 17 * 17) { it % 1024 / 1024f }

fun main(arguments: Array<String>) {
    val port = arguments[1].toInt()
    if (arguments[0] == "host") {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = PatternSpaceServer("interop", PlatformName.ANDROID, InteropHost(), ::readyParams, scope)
        server.onListenerEvent = { println(if (it is PatternSpaceServerListenerEvent.Ready) "ready" else "$it") }
        server.start(port)
        while (System.`in`.read() >= 0) Unit
        server.stop()
    } else {
        try {
            runBlocking { withTimeout(30_000) { runClient(port) } }
        } catch (error: Throwable) {
            println("FAIL Kotlin client: $error")
            exitProcess(1)
        }
    }
    exitProcess(0)
}

/** Accepts only what the interop client is supposed to send. */
private class InteropHost : MockDelegate() {
    init {
        supportsRangeScalingControl = true
        capabilitiesResult = capabilitiesResult.copy(
            platform = PlatformName.ANDROID, outputBlank = true,
            features = features().copy(rangeScalingControl = true, calibrationLUTUpload = true),
        )
    }

    private fun expect(condition: Boolean, what: String) {
        if (!condition) throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "interop host: $what")
    }

    override suspend fun displayColor(color: PSColor, bitDepth: BitDepth, rangeScaling: RangeScaling?, context: OutputRequestContext) =
        expect(color == mixed && bitDepth == BitDepth.TEN && rangeScaling == RangeScaling.UNSCALED, "$color $rangeScaling")

    override suspend fun displayPatch(params: PatchParams, context: OutputRequestContext) =
        expect(params == PatchParams(black, listOf(square), BitDepth.TEN), "$params")

    override suspend fun resumeOutput(context: OutputRequestContext) = outputStatus.copy(blanked = null, blankRequester = null)

    override suspend fun commitLUTUpload(params: CommitLUTUploadParams, context: OutputRequestContext): CalibrationLUTStatusResult {
        val hash = LUTUploadEncoding.sha256Hex(lutUploadBytes)
        val expected = LUTUploadEncoding.sha256Hex(LUTUploadEncoding.payload(cube, 17))
        expect(hash == expected && hash == params.sha256 && params.uploadId == "upload-1" && params.apply == true, "the LUT arrived damaged")
        return CalibrationLUTStatusResult(CalibrationLUTStatus(state = "active", name = params.name, checksum = hash))
    }
}

private suspend fun runClient(port: Int) {
    fun pass(name: String) = println("PASS Kotlin client, Swift host: $name")
    val service = PatternSpaceService("interop", "127.0.0.1", port)
    val client = PatternSpaceClient(service, "interop")
    client.connect()
    val ready = (client.events.first() as PatternSpaceEvent.ConnectionReady).params
    check(ready.authenticated && ready.protocolVersion == PatternSpaceProtocolMetadata.protocolVersion) { ready }
    pass("connect")

    val capabilities = client.capabilities.list()
    check(capabilities.platform == PlatformName.MAC_OS && capabilities.outputBlank == true) { capabilities }
    check(capabilities.sdkVersion == PatternSpaceProtocolMetadata.sdkVersion) { capabilities }
    pass("capabilities")

    client.pattern.displayPatch(black, listOf(square), BitDepth.TEN)
    pass("patch")
    client.pattern.displayColor(mixed, BitDepth.TEN, rangeScaling = RangeScaling.UNSCALED)
    pass("unscaled patch")

    check(client.output.blank().blanked == PSOutputBlankReason.REMOTE)
    pass("blank")
    check(client.output.resume().blanked == null)
    pass("resume")

    val status = client.calibration.uploadLUT(17, cube, name = "a/b.cube", apply = true)
    check(status.checksum == LUTUploadEncoding.sha256Hex(LUTUploadEncoding.payload(cube, 17)) && status.name == "a/b.cube") { status }
    pass("LUT upload")

    client.pattern.clear()
    pass("clear")

    val body = URI("http://127.0.0.1:$port${PatternSpaceHealth.PATH}").toURL().openStream().use { it.readBytes() }
    val health = JSONValue.parse(body).decodeAs<PatternSpaceHealth>()
    check(health.isCompatible && health.platform == "macOS" && health.authRequired) { health }
    pass("health")

    val second = PatternSpaceClient(service, "interop")
    second.connect()
    client.events.first { it is PatternSpaceEvent.ConnectionFailed }
    client.disconnect()
    check(second.device.status().sourceActive)
    second.disconnect()
    pass("client replacement")
}
