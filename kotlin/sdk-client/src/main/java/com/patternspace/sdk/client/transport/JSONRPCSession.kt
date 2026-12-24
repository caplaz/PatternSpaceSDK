package com.patternspace.sdk.client.transport

import com.patternspace.sdk.client.PatternSpaceClientError
import com.patternspace.sdk.core.json.JSONParseException
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.CapabilitiesResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** Matches the host's answers with the calls that wait for them. */
internal class JSONRPCSession(private val transport: WebSocketTransport) {
    /** @param generation the connection that carried the answer */
    private class Answer(val result: JSONValue, val generation: Long)

    private class Pending(val answer: CompletableDeferred<Answer>) {
        /** Null until the transport accepts the request. */
        var generation: Long? = null
    }

    private val pending = HashMap<String, Pending>()
    private var capabilities: CapabilitiesResult? = null

    /** Calls that need the capabilities at the same time share one request. */
    private var capabilitiesRequest: Deferred<CapabilitiesResult>? = null
    private var lastEndedGeneration = 0L

    /** Called for every message that is not an answer. Set before the first message. */
    var onNotification: (method: String, params: JSONValue?) -> Unit = { _, _ -> }

    val pendingCount: Int get() = synchronized(this) { pending.size }

    /**
     * Sends a request and waits for the answer. It is never sent twice.
     *
     * @throws PSDispatchError when the host reports an error
     * @throws PatternSpaceClientError when the connection ends or the host does not answer
     */
    suspend fun call(method: String, params: JSONValue = jsonObjectOf()): JSONValue = exchange(method, params).result

    /** [call] for an answer of a known type. */
    suspend inline fun <reified T> request(method: String, params: JSONValue = jsonObjectOf()): T =
        decode(method, call(method, params))

    private inline fun <reified T> decode(method: String, result: JSONValue): T = try {
        result.decodeAs<T>()
    } catch (error: IllegalArgumentException) { // SerializationException is one
        throw PatternSpaceClientError.InvalidResponse("$method: ${error.message}")
    }

    private suspend fun exchange(method: String, params: JSONValue): Answer {
        val id = UUID.randomUUID().toString()
        val entry = Pending(CompletableDeferred())
        val message = jsonObjectOf(
            "jsonrpc" to "2.0".jsonString(), "id" to id.jsonString(), "method" to method.jsonString(), "params" to params,
        )
        val bytes = JSONValue.stringify(message).encodeToByteArray()
        synchronized(this) { pending[id] = entry }
        val timeout = transport.scope.launch {
            delay(transport.timeouts.callMillis)
            val generation = synchronized(this@JSONRPCSession) { pending.remove(id)?.generation }
            val error = PatternSpaceClientError.TimedOut(method)
            if (entry.answer.completeExceptionally(error) && generation != null) transport.fail(generation, error)
        }
        try {
            transport.send(bytes) { generation ->
                synchronized(this) { entry.generation = generation }
                if (generation == null) entry.answer.completeExceptionally(PatternSpaceClientError.Disconnected)
            }
            return entry.answer.await()
        } finally {
            // Also when the caller was cancelled: a late answer is then ignored.
            timeout.cancel()
            synchronized(this) { pending.remove(id) }
        }
    }

    /** Handles a message from the host. */
    fun receive(message: ByteArray) {
        val members = try {
            JSONValue.parse(message).objectValue
        } catch (_: JSONParseException) {
            null
        } ?: return
        val method = members["method"]?.stringValue
        if (method != null && "id" !in members) return onNotification(method, members["params"])

        val id = members["id"]?.stringValue ?: return
        val entry = synchronized(this) { pending.remove(id) } ?: return
        val result = members["result"]
        if (result != null) {
            entry.answer.complete(Answer(result, entry.generation ?: 0))
        } else {
            entry.answer.completeExceptionally(error(members["error"]?.objectValue))
        }
    }

    private fun error(members: Map<String, JSONValue>?): Exception {
        val code = members?.get("code")?.intValue
        val message = members?.get("message")?.stringValue
        if (code == null || message == null) {
            return PatternSpaceClientError.InvalidResponse("the answer has neither a result nor an error")
        }
        // The data carries the reason, such as badHash.
        return PSDispatchError(PSErrorCode.fromRawValue(code) ?: PSErrorCode.INTERNAL_ERROR, message, members["data"])
    }

    /** Fails the calls that were sent on a connection that ended. Others are not touched. */
    fun connectionEnded(generation: Long, error: PatternSpaceClientError) {
        val failed = synchronized(this) {
            lastEndedGeneration = maxOf(lastEndedGeneration, generation)
            pending.values.filter { it.generation == generation }
        }
        forgetCapabilities()
        failed.forEach { it.answer.completeExceptionally(error) }
    }

    /**
     * What the host can do, read once for each connection: the next host may be another version.
     */
    suspend fun capabilities(): CapabilitiesResult {
        val request = synchronized(this) {
            capabilities?.let { return it }
            capabilitiesRequest ?: transport.scope.async { fetchCapabilities() }.also { request ->
                capabilitiesRequest = request
                request.invokeOnCompletion {
                    synchronized(this) { if (capabilitiesRequest === request) capabilitiesRequest = null }
                }
            }
        }
        return request.await()
    }

    private suspend fun fetchCapabilities(): CapabilitiesResult {
        val answer = exchange("capabilities.list", jsonObjectOf())
        val result = decode<CapabilitiesResult>("capabilities.list", answer.result)
        synchronized(this) {
            // A host that is gone cannot speak for the next one.
            if (answer.generation <= lastEndedGeneration) throw PatternSpaceClientError.Disconnected
            capabilities = result
        }
        return result
    }

    fun forgetCapabilities() = synchronized(this) {
        capabilities = null
        capabilitiesRequest = null
    }
}
