package com.patternspace.sdk.core.events

import com.patternspace.sdk.core.models.ConnectionReadyParams
import com.patternspace.sdk.core.models.DeviceSnapshot
import com.patternspace.sdk.core.models.DisplayListResult

public sealed class PatternSpaceEvent {
    public data class ConnectionReady(val params: ConnectionReadyParams) : PatternSpaceEvent()
    public data class PatternChanged(val patternId: String?, val source: String) : PatternSpaceEvent()
    public data class DeviceStatusChanged(val snapshot: DeviceSnapshot) : PatternSpaceEvent()
    public data class ConnectionFailed(val error: Throwable) : PatternSpaceEvent()
    public data class DisplayChanged(val result: DisplayListResult) : PatternSpaceEvent()
}
