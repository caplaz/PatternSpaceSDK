package com.patternspace.sdk.client.discovery

import com.patternspace.sdk.client.PatternSpaceService
import com.patternspace.sdk.core.models.PatternSpaceHealth
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * A service as DNS-SD reports it.
 *
 * @param host IP address or `.local` name
 * @param attributes the TXT record
 */
public data class BrowsedService(val name: String, val host: String, val port: Int, val attributes: Map<String, String>)

/**
 * Finds services of type `_patternspace._tcp`. The SDK does not include one, because each platform
 * has its own: on Android, implement it with `NsdManager`.
 */
public fun interface ServiceBrowser {
    /**
     * Emits all current services, resolved, each time they change. Browses while it is collected, and
     * fails with a [PatternSpaceDiscoveryError] when it cannot.
     */
    public fun browse(): Flow<Set<BrowsedService>>
}

public sealed class PatternSpaceDiscoveryError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    public class LocalNetworkDenied : PatternSpaceDiscoveryError("Access to the local network was denied")
    public class BrowserFailed(cause: Throwable) : PatternSpaceDiscoveryError("Browsing failed", cause)
}

/** A host that answered as the instance it advertises. */
public data class VerifiedPatternSpaceService(
    val name: String,
    val hostname: String,
    val ipAddress: String,
    val port: Int,
    val health: PatternSpaceHealth,
) {
    public val id: UUID get() = health.instanceID

    /** The address that answered, so the name is not looked up again. */
    public val service: PatternSpaceService get() = PatternSpaceService(name, ipAddress, port)
}

/** Finds PatternSpace hosts on the local network. */
public class PatternSpaceDiscovery internal constructor(
    private val browser: ServiceBrowser,
    private val verify: suspend (BrowsedService) -> VerifiedPatternSpaceService?,
) {
    public constructor(browser: ServiceBrowser) : this(browser, ServiceProbe::verify)

    /** Returns every service that was advertised within the time, without checking it. */
    public suspend fun discover(timeoutMillis: Long = 5_000): List<PatternSpaceService> {
        val found = LinkedHashMap<String, PatternSpaceService>()
        withTimeoutOrNull(timeoutMillis) {
            browser.browse().collect { services ->
                services.filter { it.host.isNotEmpty() && it.port in 1..65_535 }
                    .forEach { found[it.name] = PatternSpaceService(it.name, it.host, it.port) }
            }
        }
        return found.values.toList()
    }

    /**
     * Emits the hosts that answer, each time they change. Every host is asked again after 15 seconds,
     * so one that vanished without notice is dropped.
     *
     * @param excluding the instance to leave out, by default this process. Null keeps all.
     */
    public fun verifiedServices(
        excluding: UUID? = PatternSpaceHealth.localInstanceID,
    ): Flow<List<VerifiedPatternSpaceService>> = channelFlow {
        val current = HashMap<BrowsedService, VerifiedPatternSpaceService>()
        val lock = Mutex()
        suspend fun update(change: () -> Unit) = lock.withLock {
            change()
            send(snapshot(current.values, excluding))
        }
        // A new list cancels the questions that the old one asked.
        browser.browse().collectLatest { services ->
            update { current.keys.retainAll(services) }
            val candidates = services.filter { service ->
                ServiceProbe.advertisedID(service.attributes).let { it != null && it != excluding }
            }
            while (candidates.isNotEmpty()) {
                val places = Semaphore(MAX_CONCURRENT_PROBES)
                coroutineScope {
                    for (service in candidates) launch {
                        val verified = places.withPermit { verify(service) }
                        update { if (verified != null) current[service] = verified else current.remove(service) }
                    }
                }
                delay(RECHECK_MILLIS)
            }
        }
    }.dropWhile { it.isEmpty() }.distinctUntilChanged().conflate()

    internal companion object {
        const val MAX_CONCURRENT_PROBES = 4
        const val RECHECK_MILLIS = 15_000L

        /** One entry for each instance, however many addresses it has. */
        fun snapshot(services: Collection<VerifiedPatternSpaceService>, excluding: UUID?): List<VerifiedPatternSpaceService> =
            services.sortedWith(compareBy({ it.name }, { it.ipAddress }, { it.port }))
                .filter { it.id != excluding }
                .distinctBy { it.id }
    }
}
