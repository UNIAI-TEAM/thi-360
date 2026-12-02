package vn.unicom.thi360.feature.question

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import vn.unicom.thi360.feature.question.logic.Lifted
import vn.unicom.thi360.feature.question.logic.MatchingDragEvent
import vn.unicom.thi360.feature.question.logic.MatchingDragState
import vn.unicom.thi360.feature.question.logic.MatchingReducer

class MatchingReducerTest {

    private data class DragCase(
        val id: String,
        val spec: String,
        val initial: MatchingDragState,
        val events: List<MatchingDragEvent>,
        val expected: MatchingDragState,
        val changes: Int,
    )

    private fun loadCases(): List<DragCase> {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream("matching-drag-cases.json"),
        ) {
            "Missing matching-drag-cases.json on test classpath"
        }
        val raw = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = Json.parseToJsonElement(raw).jsonObject
        val casesArray = root["cases"]?.jsonArray ?: error("Missing cases array in matching-drag-cases.json")
        return casesArray.map { element ->
            val obj = element.jsonObject
            DragCase(
                id = obj.getValue("id").jsonPrimitive.content,
                spec = obj.getValue("spec").jsonPrimitive.content,
                initial = parseState(obj.getValue("initial").jsonObject),
                events = obj.getValue("events").jsonArray.map { parseEvent(it.jsonObject) },
                expected = parseState(obj.getValue("expected").jsonObject),
                changes = obj.getValue("changes").jsonPrimitive.int,
            )
        }
    }

    private fun parseState(obj: JsonObject): MatchingDragState {
        val pairsObj = obj.getValue("pairs").jsonObject
        val pairs = LinkedHashMap<String, String?>(pairsObj.size)
        for ((k, v) in pairsObj) {
            pairs[k] = if (v is JsonNull) null else v.jsonPrimitive.contentOrNull
        }
        val liftedEl = obj["lifted"]
        val lifted = if (liftedEl == null || liftedEl is JsonNull) {
            null
        } else {
            val liftedObj = liftedEl.jsonObject
            val id = liftedObj.getValue("id").jsonPrimitive.content
            when (val source = liftedObj.getValue("source").jsonPrimitive.content) {
                "tray" -> Lifted.Tray(id)
                "slot" -> Lifted.Slot(id)
                else -> error("Unknown lifted source: $source")
            }
        }
        return MatchingDragState(
            pairs = pairs,
            lifted = lifted,
            locked = obj.getValue("locked").jsonPrimitive.boolean,
            reuseRight = obj.getValue("reuseRight").jsonPrimitive.boolean,
        )
    }

    private fun parseEvent(obj: JsonObject): MatchingDragEvent =
        when (val type = obj.getValue("type").jsonPrimitive.content) {
            "LIFT" -> {
                val id = obj.getValue("id").jsonPrimitive.content
                when (val source = obj.getValue("source").jsonPrimitive.content) {
                    "tray" -> MatchingDragEvent.Lift(Lifted.Tray(id))
                    "slot" -> MatchingDragEvent.Lift(Lifted.Slot(id))
                    else -> error("Unknown LIFT source: $source")
                }
            }
            "DROP_ON_SLOT" -> MatchingDragEvent.DropOnSlot(obj.getValue("leftId").jsonPrimitive.content)
            "DROP_ON_TRAY" -> MatchingDragEvent.DropOnTray
            "DROP_OUTSIDE" -> MatchingDragEvent.DropOutside
            "UNPAIR" -> MatchingDragEvent.Unpair(obj.getValue("leftId").jsonPrimitive.content)
            "CANCEL" -> MatchingDragEvent.Cancel
            "LOCK" -> MatchingDragEvent.Lock
            else -> error("Unknown event type: $type")
        }

    @Test
    fun contractCasesAreNotEmpty() {
        val cases = loadCases()
        assertTrue("Expected non-empty contract cases in matching-drag-cases.json", cases.isNotEmpty())
    }

    @Test
    fun allContractCasesMatchExpectedStateAndChanges() {
        val cases = loadCases()
        val failures = mutableListOf<String>()

        for (c in cases) {
            var state = c.initial
            var changes = 0
            for ((stepIndex, event) in c.events.withIndex()) {
                val result = MatchingReducer.reduce(state, event)
                if (result.change != null) {
                    changes += 1
                    if (result.change != result.state.pairs ||
                        result.change.keys.toList() != result.state.pairs.keys.toList()
                    ) {
                        failures += "${c.id} (${c.spec}) step $stepIndex: change=${result.change} != state.pairs=${result.state.pairs}"
                    }
                }
                state = result.state
            }

            if (state.pairs != c.expected.pairs || state.pairs.keys.toList() != c.expected.pairs.keys.toList()) {
                failures += "${c.id} (${c.spec}): pairs expected=${c.expected.pairs} actual=${state.pairs}"
            }
            if (state.lifted != c.expected.lifted) {
                failures += "${c.id} (${c.spec}): lifted expected=${c.expected.lifted} actual=${state.lifted}"
            }
            if (state.locked != c.expected.locked) {
                failures += "${c.id} (${c.spec}): locked expected=${c.expected.locked} actual=${state.locked}"
            }
            if (state.reuseRight != c.expected.reuseRight) {
                failures += "${c.id} (${c.spec}): reuseRight expected=${c.expected.reuseRight} actual=${state.reuseRight}"
            }
            if (changes != c.changes) {
                failures += "${c.id} (${c.spec}): changes expected=${c.changes} actual=$changes"
            }
        }

        if (failures.isNotEmpty()) {
            fail("MatchingReducer contract failures (${failures.size}):\n" + failures.joinToString("\n"))
        }
    }

    private fun mulberry32(seed: Int): () -> Double {
        var a = seed.toUInt()
        return {
            a += 0x6d2b79f5u
            var t = a
            t = (t xor (t shr 15)) * (t or 1u)
            t = t xor (t + (t xor (t shr 7)) * (t or 61u))
            ((t xor (t shr 14)).toDouble()) / 4294967296.0
        }
    }

    private fun randomEvent(next: () -> Double): MatchingDragEvent {
        fun <T> pick(list: List<T>): T = list[(next() * list.size).toInt()]
        val roll = next()
        return when {
            roll < 0.25 -> MatchingDragEvent.Lift(Lifted.Tray(pick(RANDOM_OPTIONS)))
            roll < 0.40 -> MatchingDragEvent.Lift(Lifted.Slot(pick(RANDOM_LEFT)))
            roll < 0.70 -> MatchingDragEvent.DropOnSlot(pick(RANDOM_LEFT))
            roll < 0.78 -> MatchingDragEvent.DropOnTray
            roll < 0.86 -> MatchingDragEvent.DropOutside
            roll < 0.94 -> MatchingDragEvent.Unpair(pick(RANDOM_LEFT))
            roll < 0.99 -> MatchingDragEvent.Cancel
            else -> MatchingDragEvent.Lock
        }
    }

    @Test
    fun seededRandomSequencesPreserveInvariants() {
        val seeds = listOf(1, 7, 42, 2943, 20261201)
        val steps = 2000

        for (seed in seeds) {
            for (reuseRight in listOf(false, true)) {
                val next = mulberry32(seed)
                val initialPairs = LinkedHashMap<String, String?>(RANDOM_LEFT.size).apply {
                    for (id in RANDOM_LEFT) put(id, null)
                }
                var state = MatchingDragState(
                    pairs = initialPairs,
                    lifted = null,
                    locked = false,
                    reuseRight = reuseRight,
                )
                var placed = 0
                var locks = 0

                for (step in 0 until steps) {
                    val event = randomEvent(next)
                    val result = MatchingReducer.reduce(state, event)
                    val before = state.pairs
                    val after = result.state.pairs
                    val ctx = "seed=$seed reuseRight=$reuseRight step=$step event=$event"

                    assertEquals(ctx, RANDOM_LEFT, after.keys.toList())
                    if (!reuseRight) {
                        val used = after.values.filterNotNull()
                        assertEquals(ctx, used.toSet().size, used.size)
                    }
                    if (event is MatchingDragEvent.DropOutside ||
                        event is MatchingDragEvent.Cancel ||
                        event is MatchingDragEvent.Lock
                    ) {
                        assertNull(ctx, result.change)
                    }
                    if (result.change == null) {
                        assertEquals(ctx, before, after)
                    } else {
                        assertEquals(ctx, after, result.change)
                        assertNotEquals(ctx, before, after)
                        placed += 1
                    }
                    val lifted = result.state.lifted
                    if (lifted is Lifted.Slot) {
                        assertNotNull(ctx, after[lifted.leftId])
                    }

                    state = result.state
                    if (state.locked) {
                        assertNull(ctx, state.lifted)
                        val late = MatchingReducer.reduce(state, randomEvent(next))
                        assertNull(ctx, late.change)
                        assertEquals(ctx, state, late.state)
                        locks += 1
                        state = state.copy(locked = false)
                    }
                }

                assertTrue("seed=$seed reuseRight=$reuseRight expected placed > 0", placed > 0)
                assertTrue("seed=$seed reuseRight=$reuseRight expected locks > 0", locks > 0)
            }
        }
    }

    private companion object {
        val RANDOM_LEFT = listOf("m1", "m2", "m3", "m4")
        val RANDOM_OPTIONS = listOf("a", "b", "c", "d", "e", "f")
    }
}
