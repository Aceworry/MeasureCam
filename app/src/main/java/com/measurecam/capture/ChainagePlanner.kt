package com.measurecam.capture

import com.measurecam.data.CaptureTemplate
import com.measurecam.data.ChainageState
import com.measurecam.util.Chainage

/**
 * 桩号自动递增的纯逻辑推算器，脱离 Activity 以便独立单元测试。
 */
object ChainagePlanner {

    enum class NoteKind {
        NONE,
        FIRST_ENTRY,
        SAME_POINT,
        GPS_ADVANCE,
        STEP_ADVANCE
    }

    data class Plan(
        val prefill: String,
        val noteKind: NoteKind,
        val deltaMeters: Double = 0.0,
        val cappedLimit: Int? = null,
        val moveMeters: Double? = null
    )

    fun plan(
        template: CaptureTemplate?,
        state: ChainageState?,
        currentLat: Double?,
        currentLon: Double?
    ): Plan {
        if (template == null || !template.autoChainage) {
            return Plan(prefill = "", noteKind = NoteKind.NONE)
        }
        if (state == null) {
            return Plan(prefill = "", noteKind = NoteKind.FIRST_ENTRY)
        }

        val move = if (
            currentLat != null && currentLon != null &&
            state.lat != null && state.lon != null
        ) {
            Chainage.distanceMeters(state.lat, state.lon, currentLat, currentLon)
        } else {
            null
        }

        val step = if (template.chainageStep > 0.5) template.chainageStep else 20.0
        val limit = template.advanceLimit()

        fun advance(delta: Double, kind: NoteKind, measured: Double?): Plan {
            val rawNext = Chainage.advance(state.meters, delta)
            val next = Chainage.limitedAdvance(state.meters, delta, limit)
            return Plan(
                prefill = Chainage.format(next),
                noteKind = kind,
                deltaMeters = delta,
                cappedLimit = if (rawNext > next) limit else null,
                moveMeters = measured
            )
        }

        return when {
            move == null || move > 300.0 -> advance(step, NoteKind.STEP_ADVANCE, null)
            move < 1.5 -> Plan(
                prefill = Chainage.format(state.meters),
                noteKind = NoteKind.SAME_POINT,
                deltaMeters = move,
                moveMeters = 0.0
            )
            else -> advance(move, NoteKind.GPS_ADVANCE, move)
        }
    }
}
