package com.example.agent

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentMemoryTest {

    @Test
    fun rememberThenRecall() {
        val memory = AgentMemory()
        memory.remember(MemoryTier.CONVERSATION, "flight", "Leaves at 6pm")
        val results = memory.recall("flight")
        assertEquals(1, results.size)
        assertEquals("Leaves at 6pm", results.single().value)
    }

    @Test
    fun recallFiltersByTier() {
        val memory = AgentMemory()
        memory.remember(MemoryTier.PROFILE, "name", "Alex")
        memory.remember(MemoryTier.TASK, "name", "Build report")
        assertEquals(1, memory.recall("name", MemoryTier.PROFILE).size)
        assertEquals(1, memory.recall("name", MemoryTier.TASK).size)
    }

    @Test
    fun forgetRemovesOnlyMatchingKey() {
        val memory = AgentMemory()
        memory.remember(MemoryTier.CONVERSATION, "alpha", "one")
        memory.remember(MemoryTier.CONVERSATION, "beta", "two")
        assertTrue(memory.forget("alpha"))
        assertEquals(0, memory.recall("alpha").size)
        assertEquals(1, memory.recall("beta").size)
    }

    @Test
    fun temporaryEntriesExpire() {
        var now = 1_000L
        val memory = AgentMemory(now = { now })
        memory.remember(MemoryTier.TEMPORARY, "code", "1234", ttlMs = 100)
        assertEquals(1, memory.recall("code").size)
        now = 1_050L
        assertEquals(1, memory.recall("code").size)
        now = 1_200L
        assertTrue(memory.recall("code").isEmpty())
    }

    @Test
    fun clearByTierLeavesOtherTiers() {
        val memory = AgentMemory()
        memory.remember(MemoryTier.PROFILE, "a", "1")
        memory.remember(MemoryTier.TASK, "b", "2")
        memory.clear(MemoryTier.TASK)
        assertEquals(1, memory.snapshot().size)
        assertEquals(MemoryTier.PROFILE, memory.snapshot().single().tier)
    }

    @Test
    fun zeroLimitIsCoerced() {
        val memory = AgentMemory()
        memory.remember(MemoryTier.PROFILE, "a", "1")
        assertFalse(memory.recall("a", limit = 0).isEmpty())
    }
}

class AgentIntentRouterTest {

    @Test
    fun cancelShapeRoutesToCancel() = runTest {
        assertTrue(AgentIntentRouter().route("stop") is AgentIntent.Cancel)
        assertTrue(AgentIntentRouter().route("never mind") is AgentIntent.Cancel)
    }

    @Test
    fun rememberRoutesToCommand() = runTest {
        val intent = AgentIntentRouter().route("remember that I prefer tea")
        assertTrue(intent is AgentIntent.Command)
        assertEquals("memory.remember", (intent as AgentIntent.Command).name)
        assertEquals("I prefer tea", intent.argument)
    }

    @Test
    fun openRoutesToDevice() = runTest {
        assertTrue(AgentIntentRouter().route("open Settings") is AgentIntent.Device)
    }

    @Test
    fun deviceCueRoutesToDevice() = runTest {
        assertTrue(
            AgentIntentRouter().route("tap the send button on my screen") is AgentIntent.Device
        )
    }

    @Test
    fun ordinaryQuestionStaysChat() = runTest {
        assertTrue(AgentIntentRouter().route("explain quantum tunnelling") is AgentIntent.Chat)
    }

    @Test
    fun classifierCanOverrideRules() = runTest {
        val router = AgentIntentRouter { AgentIntent.Task("classified task") }
        val intent = router.route("stop")
        assertTrue(intent is AgentIntent.Task)
    }
}

class AgentFactoryTest {

    @Test
    fun timeQueryCompletes() = runTest {
        val orchestrator = AgentFactory.create(this)
        orchestrator.start("what time is it?").join()
        assertEquals(AgentState.COMPLETED, orchestrator.state.value.state)
        assertTrue(orchestrator.state.value.records.single().result!!.output.isNotBlank())
    }

    @Test
    fun rememberThenRecallThroughPlanner() = runTest {
        val orchestrator = AgentFactory.create(this)
        orchestrator.start("remember that the launch code is alpha").join()
        assertEquals(AgentState.COMPLETED, orchestrator.state.value.state)

        orchestrator.start("what do you remember about launch").join()
        assertEquals(AgentState.COMPLETED, orchestrator.state.value.state)
        assertTrue(orchestrator.state.value.records.single().result!!.output.contains("alpha"))
    }

    @Test
    fun forgetNeedsConfirmation() = runTest {
        val orchestrator = AgentFactory.create(this)
        orchestrator.start("remember that the launch code is alpha").join()
        orchestrator.start("forget the launch code is alpha").join()
        assertEquals(AgentState.WAITING_FOR_CONFIRMATION, orchestrator.state.value.state)
    }
}
