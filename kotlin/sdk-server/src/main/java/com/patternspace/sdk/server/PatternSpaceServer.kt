package com.patternspace.sdk.server

import com.patternspace.sdk.core.events.PatternSpaceEvent
import com.patternspace.sdk.core.json.JSONRPCNotification
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.ConnectionReadyParams
import com.patternspace.sdk.core.models.PatternSpaceHealth
import com.patternspace.sdk.core.models.PlatformName
import com.patternspace.sdk.server.dispatch.JSONRPCDispatcher
import com.patternspace.sdk.server.dispatch.JSONRPCRoute
import com.patternspace.sdk.server.websocket.ClientConnection
import com.patternspace.sdk.server.websocket.ClientConnection.Lifecycle
import com.patternspace.sdk.server.websocket.WebSocketUpgradeHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * WebSocket JSON-RPC server for hosts that support PatternSpace Link.
 *
 * It serves one client: a new authenticated client replaces the current one. Advertise it with
 * [SERVICE_TYPE] and [serviceAttributes], through the discovery service of your platform.
 *
 * Connections that have not finished the handshake are limited to 16 at once and 5 seconds each.
 */
public class PatternSpaceServer internal constructor(
    token: String?,
    platform: PlatformName,
    delegate: PatternSpaceServerDelegate,
    private val connectionReady: (authenticated: Boolean) -> ConnectionReadyParams,
    private val scope: CoroutineScope,
    private val timer: DeadlineTimer,
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000 },
    private val requestsPerSecond: Int = 60,
) {
    /**
     * @param token bearer token that clients must send in the `Authorization` header, or null to
     *   accept every client. Use null only on a trusted local network.
     * @param platform what this host reports before a client connects.
     * @param connectionReady builds the first message sent to each new client.
     */
    public constructor(
        token: String?,
        platform: PlatformName,
        delegate: PatternSpaceServerDelegate,
        connectionReady: (authenticated: Boolean) -> ConnectionReadyParams,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ) : this(token, platform, delegate, connectionReady, scope, DeadlineTimer.on(scope))

    /**
     * Called once for each client when it becomes the active one, with the ID that all its requests
     * carry. When it replaces another client, that one's [onClientDisconnected] comes first.
     *
     * All callbacks of this class run one at a time, in the order things happened. [stop] waits for a
     * running callback and calls the remaining ones itself. So keep them short, and never wait in
     * one for the thread that may call [stop], such as the main thread.
     */
    @Volatile public var onClientConnected: ((clientID: UUID) -> Unit)? = null

    /** Called exactly once for each client reported to [onClientConnected]. */
    @Volatile public var onClientDisconnected: ((clientID: UUID, reason: ClientDisconnectReason) -> Unit)? = null

    /**
     * Called when the server listens, or could not start. A port that is still in use, for example by
     * a server that was just stopped, is tried again for about two seconds first. Never called once
     * [stop] has begun.
     */
    @Volatile public var onListenerEvent: ((PatternSpaceServerListenerEvent) -> Unit)? = null

    internal var bindRetryPolicy = BindRetryPolicy()

    private val authenticated = token != null
    private val upgradeHandler = WebSocketUpgradeHandler(token, PatternSpaceHealth(platform.rawValue, authRequired = authenticated))
    private val dispatcher = JSONRPCDispatcher(delegate)

    // Unauthenticated peers block here, not on the threads that the host app shares.
    private val handshakeDispatcher = Dispatchers.IO.limitedParallelism(MAX_PENDING_HANDSHAKES)

    /** Held during each lifecycle change and its callbacks. Taken before [state], never after it. */
    private val lifecycle = ReentrantLock()

    /** Guards the fields below and [ClientConnection.lifecycle]. Never held during a callback. */
    private val state = Any()
    private var stopped = true

    /** Changes with every start and stop, so that work of an earlier run is ignored. */
    private var generation = 0
    private var listener: ServerSocket? = null

    /** Every accepted socket until it is closed, whether or not it is a client. */
    private val connections = LinkedHashSet<ClientConnection>()

    /** The port the server listens on, or 0 when it does not. */
    public val boundPort: Int get() = synchronized(state) { listener?.localPort ?: 0 }

    /** Attributes (the TXT record) to advertise this server with. */
    public val serviceAttributes: Map<String, String> = with(upgradeHandler.health) {
        mapOf(
            "protocolVersion" to protocolVersion,
            "authRequired" to authRequired.toString(),
            "discoveryVersion" to discoveryVersion.toString(),
            "instanceID" to instanceID.toString().uppercase(),
            "platform" to this.platform,
        )
    }

    internal val pendingHandshakes: Int get() = synchronized(state) { connections.count { it.lifecycle == Lifecycle.PENDING } }
    internal val openConnections: List<ClientConnection> get() = synchronized(state) { connections.toList() }

    /**
     * Starts listening. Returns before the port is bound; [onListenerEvent] reports the outcome.
     *
     * @param port 0 for any free port, see [boundPort]
     */
    public fun start(port: Int = DEFAULT_PORT) {
        val address = InetSocketAddress(port)
        val (run, previous) = lifecycle.withLock {
            synchronized(state) {
                stopped = false
                generation += 1
                (generation to listener).also { listener = null }
            }
        }
        previous?.closeQuietly()
        scope.launch(Dispatchers.IO) {
            val socket = bind(address, run) ?: return@launch
            deliver(PatternSpaceServerListenerEvent.Ready(socket.localPort), run)
            acceptConnections(socket)
        }
    }

    /** Stops listening and closes every connection. */
    public fun stop() {
        lifecycle.withLock {
            val open: List<ClientConnection>
            val registered: List<ClientConnection>
            val previous: ServerSocket?
            synchronized(state) {
                stopped = true
                generation += 1
                previous = listener
                listener = null
                open = connections.toList()
                connections.clear()
                registered = open.filter { it.lifecycle == Lifecycle.REGISTERED }
                open.forEach(::retire)
            }
            previous?.closeQuietly()
            registered.forEach { onClientDisconnected?.invoke(it.id, ClientDisconnectReason.SERVER_STOPPED) }
            open.forEach { it.close() }
        }
    }

    /** Sends an event to the connected client. Does not block. */
    public fun broadcast(event: PatternSpaceEvent) {
        val message = encode(event) ?: return
        val clients = synchronized(state) { connections.filter { it.lifecycle == Lifecycle.REGISTERED } }
        clients.forEach { it.sendEvent(message) }
    }

    // Listener

    /** Returns null when the port could not be bound or the run is over. */
    private suspend fun bind(address: InetSocketAddress, run: Int): ServerSocket? {
        var retries = 0
        while (true) {
            val socket = ServerSocket()
            try {
                socket.reuseAddress = true
                socket.bind(address)
                val current = synchronized(state) { isCurrent(run).also { if (it) listener = socket } }
                return if (current) socket else null.also { socket.closeQuietly() }
            } catch (error: IOException) {
                socket.closeQuietly()
                if (!synchronized(state) { isCurrent(run) }) return null
                if (error !is BindException || retries >= bindRetryPolicy.maxRetries) {
                    deliver(PatternSpaceServerListenerEvent.Failed(error), run)
                    return null
                }
            }
            retries += 1
            delay(bindRetryPolicy.delayMillis)
        }
    }

    private suspend fun acceptConnections(socket: ServerSocket) {
        while (!socket.isClosed) {
            try {
                accept(socket.accept())
            } catch (_: IOException) {
                // Closed by stop(), or a failure that may pass, such as too many open files.
                if (!socket.isClosed) delay(ACCEPT_RETRY_DELAY_MILLIS)
            }
        }
    }

    private fun deliver(event: PatternSpaceServerListenerEvent, run: Int) = lifecycle.withLock {
        if (synchronized(state) { isCurrent(run) }) onListenerEvent?.invoke(event)
    }

    private fun isCurrent(run: Int) = !stopped && generation == run

    // Clients

    internal fun accept(socket: Socket) {
        val client = ClientConnection(socket, upgradeHandler, dispatcher, scope, timer, clockMillis, requestsPerSecond)
        val admitted = synchronized(state) {
            // The accept loop can still deliver a socket after stop().
            !stopped && connections.count { it.lifecycle == Lifecycle.PENDING } < MAX_PENDING_HANDSHAKES && connections.add(client)
        }
        if (!admitted) return client.close()
        client.start(handshakeDispatcher, onUpgraded = { register(client) }, onClosed = { remove(client) })
    }

    /** Makes [client] the active one. Returns false when the server stopped meanwhile. */
    private fun register(client: ClientConnection): Boolean {
        val registered = lifecycle.withLock {
            val evicted = synchronized(state) {
                if (!canRegister(client)) return false
                connections.filter { it.lifecycle == Lifecycle.REGISTERED }.onEach(::retire)
            }
            evicted.forEach { onClientDisconnected?.invoke(it.id, ClientDisconnectReason.EVICTED) }
            // The callback may have called stop().
            val register = synchronized(state) {
                canRegister(client).also { if (it) client.lifecycle = Lifecycle.REGISTERED }
            }
            if (register) onClientConnected?.invoke(client.id)
            evicted.forEach { it.close() }
            register
        }
        if (registered) client.sendConnectionReady(notification("connectionReady", JSONValue.encode(connectionReady(authenticated))))
        return registered
    }

    private fun canRegister(client: ClientConnection) =
        !stopped && client.lifecycle == Lifecycle.PENDING && client in connections

    private fun remove(client: ClientConnection) = lifecycle.withLock {
        val notify = synchronized(state) {
            connections.remove(client)
            (client.lifecycle == Lifecycle.REGISTERED).also { retire(client) }
        }
        if (notify) onClientDisconnected?.invoke(client.id, ClientDisconnectReason.CLOSED)
    }

    private fun retire(client: ClientConnection) {
        client.lifecycle = Lifecycle.DISCONNECT_NOTIFIED
        client.accepting = false
    }

    // Events

    /** Null for events that exist only in a client. */
    internal fun encode(event: PatternSpaceEvent): ByteArray? = when (event) {
        is PatternSpaceEvent.ConnectionReady -> notification("connectionReady", JSONValue.encode(event.params))
        is PatternSpaceEvent.PatternChanged -> notification(
            "pattern.changed",
            jsonObjectOf("patternId" to event.patternId?.jsonString(), "source" to event.source.jsonString()),
        )
        is PatternSpaceEvent.DeviceStatusChanged -> notification("device.statusChanged", JSONValue.encode(event.snapshot))
        is PatternSpaceEvent.DisplayChanged -> notification("display.changed", JSONValue.encode(event.result))
        is PatternSpaceEvent.ConnectionFailed -> null
    }

    private fun notification(method: String, params: JSONValue): ByteArray =
        JSONValue.stringify(JSONRPCNotification(method, params).toJsonValue()).encodeToByteArray()

    public companion object {
        public const val DEFAULT_PORT: Int = 7878

        /** DNS-SD type to advertise the server under. */
        public const val SERVICE_TYPE: String = "_patternspace._tcp"

        /** Every method this SDK routes, by namespace. A host can support fewer. */
        public val routeManifest: Map<String, List<String>> get() = JSONRPCRoute.manifest

        internal const val MAX_PENDING_HANDSHAKES = 16
        private const val ACCEPT_RETRY_DELAY_MILLIS = 100L
    }
}

private fun ServerSocket.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // Closed all the same.
    }
}
