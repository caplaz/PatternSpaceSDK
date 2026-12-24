package com.patternspace.sdk.client

import com.patternspace.sdk.client.namespaces.CalibrationNamespace
import com.patternspace.sdk.client.namespaces.CapabilitiesNamespace
import com.patternspace.sdk.client.namespaces.DeviceNamespace
import com.patternspace.sdk.client.namespaces.DisplayNamespace
import com.patternspace.sdk.client.namespaces.OutputNamespace
import com.patternspace.sdk.client.namespaces.PatternNamespace
import com.patternspace.sdk.client.transport.JSONRPCSession
import com.patternspace.sdk.client.transport.WebSocketTransport
import com.patternspace.sdk.client.transport.WebSocketTransport.EndReason
import com.patternspace.sdk.core.events.PatternSpaceEvent
import com.patternspace.sdk.core.json.JSONValue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * A host on the network.
 *
 * @param host IP address or host name
 */
public data class PatternSpaceService(val name: String, val host: String, val port: Int) {
    init {
        require(host.isNotEmpty()) { "host is empty" }
        require(port in 1..65_535) { "port must be in 1..65535" }
    }
}

/**
 * Client for the PatternSpace Link protocol.
 *
 * Find a host with `PatternSpaceDiscovery` or create a [PatternSpaceService] yourself, call
 * [connect], then use the namespaces. Calls made before the connection is open wait for it.
 * After a failure the client connects again by itself. Call [disconnect] when you are done.
 */
public class PatternSpaceClient internal constructor(
    private val service: PatternSpaceService,
    private val token: String?,
    private val transport: WebSocketTransport,
    private val firstReconnectDelayMillis: Long = 1_000,
    private val sleep: suspend (Long) -> Unit = ::delay,
) {
    /** @param token what the host shows as its pairing code, or null for a host without one */
    public constructor(service: PatternSpaceService, token: String? = null) :
        this(service, token, WebSocketTransport())

    init {
        require(token == null || token.none { it.isISOControl() }) { "token has control characters" }
    }

    internal val session = JSONRPCSession(transport)

    public val pattern: PatternNamespace = PatternNamespace(session)
    public val device: DeviceNamespace = DeviceNamespace(session)
    public val display: DisplayNamespace = DisplayNamespace(session)
    public val capabilities: CapabilitiesNamespace = CapabilitiesNamespace(session)
    public val output: OutputNamespace = OutputNamespace(session)
    public val calibration: CalibrationNamespace = CalibrationNamespace(session)

    private val eventChannel = Channel<PatternSpaceEvent>(Channel.UNLIMITED)

    /**
     * What the host announces, and connection failures. Events wait here until they are collected,
     * each goes to one collector, and the flow ends after [disconnect].
     */
    public val events: Flow<PatternSpaceEvent> = eventChannel.receiveAsFlow()

    // Guarded by `lifecycle`. The number changes with every connect, reconnect and disconnect, so
    // that a reconnect planned before one of them does nothing.
    private val lifecycle = Any()
    private var lifecycleNumber = 0L
    private var wantsConnection = false
    private var reconnectDelayMillis = firstReconnectDelayMillis

    init {
        // All three run on the transport's queue, in the order of the socket.
        session.onNotification = ::handleNotification
        transport.onMessage = session::receive
        transport.onDisconnect = { disconnect ->
            val error = (disconnect.reason as? EndReason.Failed)?.error
            // Callers handle one error for every way a connection ends. The event below has the cause.
            val forCalls = error as? PatternSpaceClientError.ConnectionRefused ?: PatternSpaceClientError.Disconnected
            session.connectionEnded(disconnect.generation, forCalls)
            if (disconnect.reason is EndReason.Failed) handleFailure(disconnect.tag, error ?: PatternSpaceClientError.Disconnected)
        }
    }

    /**
     * Connects, and keeps connecting again after failures. Returns at once; see [events].
     *
     * A current connection is replaced, and calls waiting on it fail with
     * [PatternSpaceClientError.Disconnected].
     */
    public fun connect(): Unit = synchronized(lifecycle) {
        wantsConnection = true
        open()
    }

    /** Closes the connection and ends [events]. Waiting calls fail with [PatternSpaceClientError.Disconnected]. */
    public fun disconnect() {
        synchronized(lifecycle) {
            wantsConnection = false
            lifecycleNumber += 1
            transport.disconnect()
        }
        eventChannel.close()
    }

    private fun open() {
        lifecycleNumber += 1
        session.forgetCapabilities()
        transport.connect(service, token, tag = lifecycleNumber)
    }

    private fun handleFailure(number: Long, error: Exception) {
        val delayMillis = synchronized(lifecycle) {
            if (!wantsConnection || number != lifecycleNumber) return
            reconnectDelayMillis.also { reconnectDelayMillis = minOf(it * 2, MAX_RECONNECT_DELAY_MILLIS) }
        }
        eventChannel.trySend(PatternSpaceEvent.ConnectionFailed(error))
        transport.scope.launch {
            sleep(delayMillis)
            synchronized(lifecycle) { if (wantsConnection && number == lifecycleNumber) open() }
        }
    }

    private fun handleNotification(method: String, params: JSONValue?) {
        if (method == "connectionReady") synchronized(lifecycle) { reconnectDelayMillis = firstReconnectDelayMillis }
        val event = try {
            when (method) {
                "connectionReady" -> params?.let { PatternSpaceEvent.ConnectionReady(it.decodeAs()) }
                "pattern.changed" -> {
                    val members = params?.objectValue.orEmpty()
                    PatternSpaceEvent.PatternChanged(members["patternId"]?.stringValue, members["source"]?.stringValue ?: "unknown")
                }
                "device.statusChanged" -> params?.let { PatternSpaceEvent.DeviceStatusChanged(it.decodeAs()) }
                "display.changed" -> params?.let { PatternSpaceEvent.DisplayChanged(it.decodeAs()) }
                else -> null
            }
        } catch (_: IllegalArgumentException) {
            null // A newer host may send something this version cannot read.
        }
        if (event != null) eventChannel.trySend(event)
    }

    private companion object {
        const val MAX_RECONNECT_DELAY_MILLIS = 30_000L
    }
}
