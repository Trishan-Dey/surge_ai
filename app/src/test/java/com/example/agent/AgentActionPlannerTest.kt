package com.example.agent

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The production planner must only claim unambiguous command shapes. Anything
 * else has to fall back to ordinary conversation (Unsupported), because the
 * chat path calls this on every message.
 */
class AgentActionPlannerTest {

    private val planner = AgentFactory.actionPlanner()

    @Test
    fun opensAnApp() = runTest {
        val result = planner.plan("open YouTube")
        assertTrue(result is PlannerResult.Ready)
        val step = (result as PlannerResult.Ready).plan.steps.single()
        assertEquals("device_open_app", step.toolId)
        assertEquals("YouTube", step.arguments["target"])
    }

    @Test
    fun readsTheCalendar() = runTest {
        val result = planner.plan("what's on my calendar")
        assertTrue(result is PlannerResult.Ready)
        assertEquals(
            "device_read_calendar",
            (result as PlannerResult.Ready).plan.steps.single().toolId
        )
    }

    @Test
    fun setsATimer() = runTest {
        val result = planner.plan("set a timer for 5 minutes")
        assertTrue(result is PlannerResult.Ready)
        val step = (result as PlannerResult.Ready).plan.steps.single()
        assertEquals("device_set_timer", step.toolId)
        assertEquals("300", step.arguments["seconds"])
    }

    @Test
    fun setsAnAlarmWithMeridiem() = runTest {
        val result = planner.plan("set an alarm for 7 pm")
        assertTrue(result is PlannerResult.Ready)
        val step = (result as PlannerResult.Ready).plan.steps.single()
        assertEquals("device_set_alarm", step.toolId)
        assertEquals("19", step.arguments["hour"])
        assertEquals("0", step.arguments["minute"])
    }

    @Test
    fun looksUpAContact() = runTest {
        val result = planner.plan("find contact Alex")
        assertTrue(result is PlannerResult.Ready)
        assertEquals(
            "device_find_contact",
            (result as PlannerResult.Ready).plan.steps.single().toolId
        )
    }

    @Test
    fun tapsAButton() = runTest {
        val result = planner.plan("tap the Send button")
        assertTrue(result is PlannerResult.Ready)
        val step = (result as PlannerResult.Ready).plan.steps.single()
        assertEquals("device_click", step.toolId)
        assertEquals("Send", step.arguments["text"])
    }

    @Test
    fun typesIntoAField() = runTest {
        val result = planner.plan("type hello into the search box")
        assertTrue(result is PlannerResult.Ready)
        val step = (result as PlannerResult.Ready).plan.steps.single()
        assertEquals("device_type_text", step.toolId)
        assertEquals("hello", step.arguments["text"])
    }

    @Test
    fun scrollsTheScreen() = runTest {
        val result = planner.plan("scroll down")
        assertTrue(result is PlannerResult.Ready)
        val step = (result as PlannerResult.Ready).plan.steps.single()
        assertEquals("device_navigate", step.toolId)
        assertEquals("scroll_down", step.arguments["action"])
    }

    @Test
    fun ordinaryConversationIsNotClaimed() = runTest {
        listOf(
            "what's the weather like today",
            "explain quantum computing",
            "summarize this article",
            "write a poem about the sea",
            "press the issue",
            "enter the room in the morning"
        ).forEach { text ->
            assertTrue(
                "'$text' should stay normal chat",
                planner.plan(text) is PlannerResult.Unsupported
            )
        }
    }
}
