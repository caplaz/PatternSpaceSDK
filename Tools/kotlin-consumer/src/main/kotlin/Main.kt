import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.ConnectionReadyParams
import com.patternspace.sdk.core.models.DeviceInfo
import com.patternspace.sdk.core.models.DeviceStatus
import com.patternspace.sdk.core.models.DisplayEntry
import com.patternspace.sdk.core.models.DisplayListResult
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatternInfo
import com.patternspace.sdk.core.models.PatternSpaceProtocolMetadata
import com.patternspace.sdk.core.models.PlatformName
import com.patternspace.sdk.core.models.Resolution
import com.patternspace.sdk.core.models.SetPeakWhiteParams
import com.patternspace.sdk.server.PatternSpaceServer
import com.patternspace.sdk.server.PatternSpaceServerDelegate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

private object Host : PatternSpaceServerDelegate {
    override val isSourceActive = true
    override suspend fun displayPattern(id: String) = println("pattern $id")
    override suspend fun displayColor(color: PSColor, bitDepth: BitDepth) = println("color $color")
    override suspend fun displayPatch(params: PatchParams) = println("patch $params")
    override suspend fun clearDisplay() = println("clear")
    override suspend fun listPatterns(category: String?, subcategory: String?) = emptyList<PatternInfo>()
    override suspend fun getPattern(id: String) = throw PSDispatchError(PSErrorCode.PATTERN_NOT_FOUND)
    override suspend fun deviceInfo() = DeviceInfo("Example", Resolution(1920, 1080), "RGB", 8, "SDR", 60, "full")
    override suspend fun deviceStatus() = DeviceStatus(currentPatternId = null, sourceActive = true)
    override suspend fun listDisplays() = DisplayListResult(PlatformName.IOS, null, emptyList())
    override suspend fun setPeakWhite(params: SetPeakWhiteParams): DisplayEntry =
        throw PSDispatchError(PSErrorCode.DISPLAY_NOT_FOUND)
}

fun main() {
    val server = PatternSpaceServer(
        token = "example-token",
        delegate = Host,
        connectionReady = { authenticated ->
            ConnectionReadyParams(
                protocolVersion = PatternSpaceProtocolMetadata.protocolVersion, name = "Example",
                resolution = Resolution(1920, 1080), colorFormat = "RGB", bitDepth = 8, hdrMode = "SDR",
                refreshRate = 60, outputRange = "full", currentPatternId = null, sourceActive = true,
                authenticated = authenticated,
            )
        },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )
    server.start(port = 0)
    check(server.boundPort > 0)
    server.stop()
    println("PatternSpace SDK ${PatternSpaceProtocolMetadata.sdkVersion} starts and stops")
}
