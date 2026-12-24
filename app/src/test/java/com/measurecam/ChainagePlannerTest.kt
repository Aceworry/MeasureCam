package com.measurecam

import com.measurecam.capture.ChainagePlanner
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.ChainageState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChainagePlannerTest {

    private fun template(
        autoChainage: Boolean = true,
        chainageStep: Double = 20.0,
        maxAdvance: Int = 50
    ) = CaptureTemplate(
        autoChainage = autoChainage,
        chainageStep = chainageStep,
        maxChainageAdvance = maxAdvance
    )

    @Test
    fun disabledAutoChainageReturnsEmptyPlan() {
        val plan = ChainagePlanner.plan(template(autoChainage = false), ChainageState(350.0), 30.0, 114.0)
        assertEquals("", plan.prefill)
        assertEquals(ChainagePlanner.NoteKind.NONE, plan.noteKind)
        assertNull(plan.moveMeters)
    }

    @Test
    fun firstEntryLeavesPrefillBlankAndPromptsUser() {
        val plan = ChainagePlanner.plan(template(), state = null, currentLat = 30.0, currentLon = 114.0)
        assertEquals("", plan.prefill)
        assertEquals(ChainagePlanner.NoteKind.FIRST_ENTRY, plan.noteKind)
        assertNull(plan.moveMeters)
    }

    @Test
    fun smallGpsMovementKeepsSameChainage() {
        val state = ChainageState(meters = 350.0, lat = 30.500000, lon = 114.300000)
        val plan = ChainagePlanner.plan(template(), state, 30.500005, 114.300000)
        assertEquals("K0+350", plan.prefill)
        assertEquals(ChainagePlanner.NoteKind.SAME_POINT, plan.noteKind)
        assertEquals(0.0, plan.moveMeters!!, 0.001)
    }

    @Test
    fun normalGpsMovementAdvancesByDistance() {
        val state = ChainageState(meters = 350.0, lat = 30.500000, lon = 114.300000)
        // ~12.0m north
        val plan = ChainagePlanner.plan(template(), state, 30.500108, 114.300000)
        assertEquals("K0+362", plan.prefill)
        assertEquals(ChainagePlanner.NoteKind.GPS_ADVANCE, plan.noteKind)
        assertNull(plan.cappedLimit)
        assertEquals(12.0, plan.moveMeters!!, 0.2)
    }

    @Test
    fun missingGpsFallsBackToTemplateStep() {
        val state = ChainageState(meters = 350.0, lat = null, lon = null)
        val plan = ChainagePlanner.plan(template(chainageStep = 15.0), state, null, null)
        assertEquals("K0+365", plan.prefill)
        assertEquals(ChainagePlanner.NoteKind.STEP_ADVANCE, plan.noteKind)
        assertEquals(15.0, plan.deltaMeters, 0.001)
        assertNull(plan.moveMeters)
    }

    @Test
    fun largeGpsJumpFallsBackToStepAndRespectsAdvanceLimit() {
        val state = ChainageState(meters = 350.0, lat = 30.500000, lon = 114.300000)
        // ~111m jump (< 300m, > 50m limit)
        val plan = ChainagePlanner.plan(template(maxAdvance = 50), state, 30.501000, 114.300000)
        assertEquals("K0+400", plan.prefill)
        assertEquals(ChainagePlanner.NoteKind.GPS_ADVANCE, plan.noteKind)
        assertEquals(50, plan.cappedLimit)
    }

    @Test
    fun excessiveGpsJumpOver300MetersUsesStep() {
        val state = ChainageState(meters = 1000.0, lat = 30.500000, lon = 114.300000)
        val plan = ChainagePlanner.plan(template(chainageStep = 20.0), state, 30.510000, 114.300000)
        assertEquals("K1+020", plan.prefill)
        assertEquals(ChainagePlanner.NoteKind.STEP_ADVANCE, plan.noteKind)
        assertNull(plan.moveMeters)
    }
}
