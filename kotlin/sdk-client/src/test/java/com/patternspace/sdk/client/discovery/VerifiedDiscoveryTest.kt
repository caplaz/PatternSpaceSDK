package com.patternspace.sdk.client.discovery

import com.patternspace.sdk.client.PatternSpaceService
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.PatternSpaceHealth
import com.patternspace.sdk.core.models.PlatformName
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class VerifiedDiscoveryTest {
    private val local = PatternSpaceHealth(authRequired = true, platform = PlatformName.ANDROID.rawValue)

    private fun health(id: UUID): PatternSpaceHealth {
        val members = JSONValue.encode(local).objectValue!! + ("instanceID" to id.toString().jsonString())
        return JSONValue.parse(JSONValue.stringify(JSONValue.ObjectValue(members))).decodeAs()
    }

    private fun device(id: UUID, ip: String, name: String = "Studio") =
        VerifiedPatternSpaceService(name, "studio.local", ip, 53_089, health(id))

    private fun browsed(name: String, id: UUID = UUID.randomUUID()) =
        BrowsedService(name, "${name.lowercase()}.local", 53_089, mapOf("discoveryVersion" to "1", "instanceID" to id.toString()))

    private fun verified(service: BrowsedService) =
        device(ServiceProbe.advertisedID(service.attributes)!!, "192.0.2.1", service.name)

    @Test fun duplicateNamesAreDistinctButMultipleInterfacesAreOneDevice() {
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        val list = listOf(device(local.instanceID, "192.0.2.1"), device(a, "192.0.2.2"), device(a, "192.0.2.3"), device(b, "192.0.2.4"))
        val snapshot = PatternSpaceDiscovery.snapshot(list, excluding = PatternSpaceHealth.localInstanceID)
        assertEquals(listOf(a, b), snapshot.map { it.id })
        assertEquals(PatternSpaceService("Studio", "192.0.2.2", 53_089), snapshot.first().service)
        assertEquals(3, PatternSpaceDiscovery.snapshot(list, excluding = null).size)
    }

    // Kotlin only

    @Test fun vanishedHostIsDroppedAtTheNext15SecondCheck() = runTest {
        var answers = true
        val studio = browsed("Studio")
        val discovery = PatternSpaceDiscovery({ MutableStateFlow(setOf(studio)) }) { if (answers) verified(it) else null }
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { discovery.verifiedServices().collect { list -> seen += list.map { it.name } } }
        runCurrent()
        assertEquals(listOf(listOf("Studio")), seen)
        answers = false
        advanceTimeBy(14_999)
        assertEquals(1, seen.size)
        advanceTimeBy(2)
        assertEquals(listOf(listOf("Studio"), emptyList()), seen)
    }

    @Test fun fourHostsAreAskedAtATimeAndOwnHostNever() = runTest {
        val services = (1..6).map { browsed("Host$it") }.toSet() + browsed("Own", PatternSpaceHealth.localInstanceID)
        val asked = mutableListOf<String>()
        val answer = CompletableDeferred<Unit>()
        val discovery = PatternSpaceDiscovery({ MutableStateFlow(services) }) { asked += it.name; answer.await(); verified(it) }
        var latest = emptyList<String>()
        backgroundScope.launch { discovery.verifiedServices().collect { list -> latest = list.map { it.name } } }
        runCurrent()
        assertEquals(4, asked.size)
        answer.complete(Unit)
        runCurrent()
        assertEquals((1..6).map { "Host$it" }, latest)
    }

    @Test fun aNewListEndsOpenQuestionsAndDropsDepartedHosts() = runTest {
        val gone = browsed("Gone")
        val slow = browsed("Slow")
        val services = MutableStateFlow(setOf(gone, slow))
        var cancelled = false
        val discovery = PatternSpaceDiscovery({ services }) {
            if (it == slow) try { awaitCancellation() } finally { cancelled = true }
            verified(it)
        }
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { discovery.verifiedServices().collect { list -> seen += list.map { it.name } } }
        runCurrent()
        assertEquals(listOf(listOf("Gone")), seen)
        services.value = emptySet()
        runCurrent()
        assertTrue(cancelled)
        assertEquals(listOf(listOf("Gone"), emptyList()), seen)
    }

    @Test fun discoverReturnsWhatWasAdvertisedInTime() = runTest {
        val early = browsed("Early")
        val discovery = PatternSpaceDiscovery {
            flow {
                emit(setOf(early, BrowsedService("Invalid", "", 0, emptyMap())))
                delay(6_000)
                emit(setOf(browsed("Late")))
            }
        }
        assertEquals(listOf(PatternSpaceService("Early", "early.local", 53_089)), discovery.discover())
        assertEquals(5_000, testScheduler.currentTime)
    }
}
