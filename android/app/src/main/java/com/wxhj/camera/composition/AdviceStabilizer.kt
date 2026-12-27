package com.wxhj.camera.composition

/**
 * 把每秒好几条的判断变成不烦人的语音：
 * 判断稳定了才切换，两句话之间有间隔，同一句话最多重复几次。时间单位都是秒。
 */
class AdviceStabilizer(
    private val holdTime: Double = 0.5,
    private val minimumGap: Double = 2.2,
    private val repeatGap: Double = 6.0,
    private val maximumRepeats: Int = 3,
) {
    data class Output(val advice: Advice, val shouldSpeak: Boolean, val changed: Boolean)

    var current: Advice? = null
        private set
    private var candidate: AdviceKind? = null
    private var candidateSince = 0.0
    private var lastSpokenAt = Double.NEGATIVE_INFINITY
    private var timesSpoken = 0

    /** 返回 null 表示还没有稳定的判断。 */
    fun update(advice: Advice, now: Double): Output? {
        if (candidate != advice.kind) {
            candidate = advice.kind
            candidateSince = now
        }

        var changed = false
        if (now - candidateSince >= holdTime) {
            if (current?.kind != advice.kind) {
                changed = true
                timesSpoken = 0
            }
            current = advice
        }

        val stable = current ?: return null
        val speak = shouldSpeak(stable, now)
        if (speak) {
            lastSpokenAt = now
            timesSpoken += 1
        }
        return Output(stable, speak, changed)
    }

    /** 正在说别的话，这几秒先不要插嘴。 */
    fun holdSpeech(now: Double, seconds: Double) {
        lastSpokenAt = now + seconds - minimumGap
    }

    fun reset() {
        current = null
        candidate = null
        timesSpoken = 0
    }

    private fun shouldSpeak(advice: Advice, now: Double): Boolean {
        val elapsed = now - lastSpokenAt
        if (timesSpoken == 0) return elapsed >= minimumGap
        if (advice.kind == AdviceKind.PERFECT) return false
        return timesSpoken < maximumRepeats && elapsed >= repeatGap
    }
}
