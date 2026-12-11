package app.x3pro.voice

import kotlin.math.max

/**
 * Pure decision logic of [SilentMicMonitor] (no Android dependency, unit-tested).
 *
 * Fires when the average |amplitude| of [framesRequired] consecutive frames exceeds the threshold.
 * The threshold is [baseThreshold] (1400) but adapts upward in a loud cabin (road/engine noise), so a
 * constant drone does not keep waking the recognizer, and it is raised for a while after every false
 * trigger (see [onFalseTrigger]) so repeated noise can't turn into a recognizer loop.
 */
class EnergyGate(
    private val baseThreshold: Int = 1400,
    private val framesRequired: Int = 3,
    private val noiseMultiplier: Float = 2.2f,
) {
    private var run = 0
    private var floor = 0f
    private var penalty = 1f

    fun reset() { run = 0 }

    fun effectiveThreshold(): Int = (max(baseThreshold.toFloat(), floor * noiseMultiplier) * penalty).toInt()

    /** Feed one frame's average absolute amplitude. True = speech-like energy persisted. */
    fun feed(avgAbs: Int): Boolean {
        val threshold = effectiveThreshold()
        // noise floor: rises slowly, falls fast, so speech bursts barely move it
        val a = avgAbs.toFloat()
        floor = if (a > floor) floor + (a - floor) * 0.002f else floor + (a - floor) * 0.05f
        // penalty decays back to 1.0 (~35 s from 1.9)
        if (penalty > 1f) penalty = max(1f, penalty - 0.0005f)
        if (avgAbs > threshold) {
            run++
            if (run >= framesRequired) {
                run = 0
                return true
            }
        } else {
            run = 0
        }
        return false
    }

    /** The recognizer ran and found no wake phrase: be harder to trigger for a while. */
    fun onFalseTrigger() { penalty = minOf(3f, penalty * 1.3f) }

    companion object {
        /** Average absolute amplitude of the first [count] samples. */
        fun averageAbs(samples: ShortArray, count: Int): Int {
            if (count <= 0) return 0
            var sum = 0L
            for (i in 0 until count) {
                val v = samples[i].toInt()
                sum += if (v < 0) -v else v
            }
            return (sum / count).toInt()
        }
    }
}

/** Last 4 question/answer rounds (8 messages) sent to Gemini so follow-up questions make sense. */
class ConversationMemory(private val maxTurns: Int = 4) {
    data class Turn(val user: String, val model: String)

    private val turns = ArrayDeque<Turn>()

    @Synchronized fun add(user: String, model: String) {
        turns.addLast(Turn(user, model))
        while (turns.size > maxTurns) turns.removeFirst()
    }

    @Synchronized fun snapshot(): List<Turn> = turns.toList()

    @Synchronized fun clear() = turns.clear()
}
