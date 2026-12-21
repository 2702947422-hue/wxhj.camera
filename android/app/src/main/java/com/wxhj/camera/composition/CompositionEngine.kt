package com.wxhj.camera.composition

import com.wxhj.camera.composition.AdviceKind.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan

/**
 * 看一帧画面，给出当前最该做的一个调整。
 *
 * 顺序是先大动作后小动作：光线 → 远近 → 手机高度 → 上下 → 左右 → 水平。
 * 一次只说一件事，否则新手会手忙脚乱。
 */
class CompositionEngine(var goal: ShootingGoal = ShootingGoal.AUTO) {

    /** @param previous 正在提示的内容。传进来后，要调整得更到位才算完成，避免在临界点反复横跳。 */
    fun advise(scene: SceneObservation, previous: AdviceKind? = null): Advice {
        val check = Threshold(previous)
        return lightAdvice(scene, check)
            ?: framingAdvice(scene, check)
            ?: tiltAdvice(scene, check)
            ?: Advice(PERFECT, "很好，别动，拍！", "构图到位了")
    }

    private fun framingAdvice(scene: SceneObservation, check: Threshold): Advice? = when (goal) {
        ShootingGoal.SCENERY -> sceneryAdvice(scene, check)
        ShootingGoal.FOOD -> foodAdvice(scene, check)
        ShootingGoal.AUTO ->
            if (scene.people.isEmpty()) objectAdvice(scene, check) else portraitAdvice(scene, check)
        else -> portraitAdvice(scene, check)
    }

    // region 光线

    private fun lightAdvice(scene: SceneObservation, check: Threshold): Advice? {
        val light = scene.light ?: return null
        val face = light.faceMean
        return when {
            check.below(light.mean, 0.12, MORE_LIGHT, slack = 0.02) ->
                Advice(MORE_LIGHT, "太暗了，找个亮一点的地方", "光线不足，照片会糊、会有噪点")
            check.above(light.highlightClip, 0.30, TOO_BRIGHT, slack = 0.05) ->
                Advice(TOO_BRIGHT, "太亮了，把曝光调低一点", "大片过曝，亮的地方会变成一片白")
            face != null && light.mean > 0.42 && check.below(face, 0.25, BACKLIT, slack = 0.04) ->
                Advice(BACKLIT, "逆光了，让对方转个身，脸朝着光", "背景比脸亮很多，脸会发黑")
            else -> null
        }
    }

    // endregion
    // region 人像

    private fun portraitAdvice(scene: SceneObservation, check: Threshold): Advice? {
        val main = scene.people.maxByOrNull { it.headHeight }
            ?: return Advice(FIND_SUBJECT, "没看到人，把人放进画面", "先让主角出现在画面里")
        // 远处的路人不算进来，只看和主角差不多大的人。
        val group = scene.people.filter { it.headHeight >= main.headHeight * 0.5 }
        val bounds = group.map { it.box }.reduce(NormRect::union)
        val shot = resolvedShot(main)

        return distanceAdvice(main, bounds, shot, check)
            ?: phoneHeightAdvice(scene, shot, check)
            ?: verticalAdvice(bounds, shot, check)
            ?: horizontalAdvice(main, bounds, group.size > 1, shot, check)
    }

    private fun resolvedShot(person: PersonObservation): ShootingGoal = when {
        goal != ShootingGoal.AUTO -> goal
        person.headHeight < 0.15 -> ShootingGoal.FULL_BODY
        person.headHeight < 0.32 -> ShootingGoal.HALF_BODY
        else -> ShootingGoal.CLOSE_UP
    }

    private fun distanceAdvice(
        main: PersonObservation,
        bounds: NormRect,
        shot: ShootingGoal,
        check: Threshold,
    ): Advice? {
        if (shot != ShootingGoal.CLOSE_UP && bounds.left < 0.01 && bounds.right > 0.99) {
            return Advice(STEP_BACK, "太近了，退后一点", "左右都顶满了，画面会很挤")
        }
        return when (shot) {
            ShootingGoal.FULL_BODY -> when {
                // 成年人站着大约有 7 个头高，用它估计脚是不是在画面外面。
                !main.feetVisible && main.headTop + main.headHeight * 7 > 1 ->
                    Advice(STEP_BACK, "退后一点，把脚拍进来", "在脚踝或小腿处切断，人会显得矮")
                check.above(bounds.height, 0.85, STEP_BACK, slack = 0.04) ->
                    Advice(STEP_BACK, "退后一点，人太满了", "上下都要留一点空，画面才透气")
                check.below(bounds.height, 0.50, MOVE_CLOSER, slack = 0.05) ->
                    Advice(MOVE_CLOSER, "走近一点，人有点小", "人太小，主角就不突出了")
                else -> null
            }
            ShootingGoal.HALF_BODY -> when {
                check.above(main.headHeight, 0.32, STEP_BACK, slack = 0.03) ->
                    Advice(STEP_BACK, "退后一点，拍到腰", "半身照拍到腰最自然")
                check.below(main.headHeight, 0.15, MOVE_CLOSER, slack = 0.02) ->
                    Advice(MOVE_CLOSER, "走近一点，拍到腰就行", "半身照拍到腰最自然")
                else -> null
            }
            else -> when {
                check.above(main.headHeight, 0.60, STEP_BACK, slack = 0.04) ->
                    Advice(STEP_BACK, "太近了，退后一点", "贴太近，鼻子会变大、脸会变形")
                check.below(main.headHeight, 0.30, MOVE_CLOSER, slack = 0.03) ->
                    Advice(MOVE_CLOSER, "再近一点，拍脸部特写", "特写要让脸占满画面的主要部分")
                else -> null
            }
        }
    }

    private fun phoneHeightAdvice(scene: SceneObservation, shot: ShootingGoal, check: Threshold): Advice? {
        val pitch = scene.pitchDegrees ?: return null
        return if (shot == ShootingGoal.FULL_BODY) {
            when {
                check.below(pitch, -8.0, LOWER_PHONE, slack = 3.0) ->
                    Advice(LOWER_PHONE, "低一点，手机放到对方腰的高度", "从高处往下拍，腿会变短")
                check.above(pitch, 15.0, RAISE_PHONE, slack = 3.0) ->
                    Advice(RAISE_PHONE, "高一点，仰得太厉害了", "仰角太大，人会往后倒、头会变小")
                else -> null
            }
        } else {
            when {
                check.below(pitch, -15.0, LOWER_PHONE, slack = 4.0) ->
                    Advice(LOWER_PHONE, "低一点，和对方眼睛一样高", "平视最自然，像面对面说话")
                check.above(pitch, 12.0, RAISE_PHONE, slack = 4.0) ->
                    Advice(RAISE_PHONE, "高一点，和对方眼睛一样高", "从下往上拍脸，容易拍出双下巴")
                else -> null
            }
        }
    }

    // 镜头往上抬，人在画面里会往下走；镜头往下压则相反。
    private fun verticalAdvice(bounds: NormRect, shot: ShootingGoal, check: Threshold): Advice? {
        val headroom = bounds.top
        val footroom = 1 - bounds.bottom
        return when (shot) {
            ShootingGoal.FULL_BODY -> when {
                check.below(headroom, 0.05, AIM_UP, slack = 0.02) ->
                    Advice(AIM_UP, "镜头往上抬一点，头顶留点空", "头顶顶到边，画面会很压抑")
                check.below(footroom, 0.02, AIM_DOWN, slack = 0.02) ->
                    Advice(AIM_DOWN, "镜头往下一点，脚快出去了", "脚下留一点地面，人才站得稳")
                check.above(footroom, 0.22, AIM_UP, slack = 0.04) ->
                    Advice(AIM_UP, "镜头往上抬一点，让脚靠近底边", "脚靠近画面底边，腿会显得更长")
                else -> null
            }
            ShootingGoal.HALF_BODY -> when {
                check.below(headroom, 0.05, AIM_UP, slack = 0.02) ->
                    Advice(AIM_UP, "镜头往上抬一点，头顶留点空", "头顶顶到边，画面会很压抑")
                check.above(headroom, 0.22, AIM_DOWN, slack = 0.04) ->
                    Advice(AIM_DOWN, "镜头往下一点，头顶太空了", "眼睛放在上面三分之一处最舒服")
                else -> null
            }
            else -> when {
                check.below(headroom, -0.08, AIM_UP, slack = 0.03) ->
                    Advice(AIM_UP, "镜头往上抬一点", "头被切掉太多了")
                check.above(headroom, 0.16, AIM_DOWN, slack = 0.04) ->
                    Advice(AIM_DOWN, "镜头往下一点，头顶太空了", "眼睛放在上面三分之一处最舒服")
                else -> null
            }
        }
    }

    // 人偏左时，镜头往左转，人就会回到中间。
    private fun horizontalAdvice(
        main: PersonObservation,
        bounds: NormRect,
        isGroup: Boolean,
        shot: ShootingGoal,
        check: Threshold,
    ): Advice? {
        val x = bounds.centerX
        if (isGroup) return aimAdvice(x, 0.5, 0.09, "合影时，让大家站在画面中间", check)

        val look = main.lookDirection
        if (look != null && abs(look) > 0.35) {
            val targets = if (look > 0) listOf(THIRD, 0.5) else listOf(0.5, 1 - THIRD)
            return aimAdvice(x, nearest(targets, x), 0.08, "人看向哪边，就在哪边多留点空", check)
        }
        val targets = if (shot == ShootingGoal.CLOSE_UP) listOf(0.5) else THIRDS
        return aimAdvice(x, nearest(targets, x), 0.09, "人放在正中间，或者九宫格的竖线上", check)
    }

    // endregion
    // region 风景、美食、静物

    private fun sceneryAdvice(scene: SceneObservation, check: Threshold): Advice? {
        // 拍风景时水平线最显眼，所以先摆正。
        tiltAdvice(scene, check, limit = 2.0)?.let { return it }

        val pitch = scene.pitchDegrees
        val tanHalf = scene.tanHalfVerticalFov
        if (pitch != null && tanHalf != null && tanHalf > 0 && abs(pitch) < 60) {
            val horizon = 0.5 + tan(pitch * PI / 180) / (2 * tanHalf)
            val reason = "地平线放在三分之一处，别把画面切成两半"
            if (horizon >= 0.5 && check.below(horizon, 0.58, AIM_UP, slack = 0.03)) {
                return Advice(AIM_UP, "镜头往上抬一点，多拍点天空", reason)
            }
            if (horizon < 0.5 && check.above(horizon, 0.42, AIM_DOWN, slack = 0.03)) {
                return Advice(AIM_DOWN, "镜头往下一点，多拍点地面", reason)
            }
        }
        val subject = scene.salient?.takeIf { it.width < 0.6 } ?: return null
        return thirdsAdvice(subject, check)
    }

    private fun foodAdvice(scene: SceneObservation, check: Threshold): Advice? {
        val pitch = scene.pitchDegrees
        if (pitch != null && check.above(pitch, -25.0, RAISE_PHONE, slack = 6.0)) {
            return Advice(RAISE_PHONE, "手机举高一点，斜着往下拍", "45 度俯拍，和坐着吃饭看到的一样")
        }
        val subject = scene.salient
            ?: return Advice(FIND_SUBJECT, "把食物放进画面", "先让主角出现在画面里")
        return when {
            check.below(subject.area, 0.15, MOVE_CLOSER, slack = 0.04) ->
                Advice(MOVE_CLOSER, "靠近一点，让食物大一点", "拍美食要近，细节才诱人")
            check.above(subject.area, 0.80, STEP_BACK, slack = 0.06) ->
                Advice(STEP_BACK, "拿远一点，旁边留点空", "四周留白，盘子不会顶到边")
            else -> aimAdvice(subject.centerX, 0.5, 0.12, "主菜放在中间最稳妥", check)
        }
    }

    private fun objectAdvice(scene: SceneObservation, check: Threshold): Advice? {
        val subject = scene.salient
            ?: return Advice(FIND_SUBJECT, "找一个你想拍的主角", "一张照片要有一个重点")
        return when {
            check.below(subject.area, 0.04, MOVE_CLOSER, slack = 0.02) ->
                Advice(MOVE_CLOSER, "走近一点，主角有点小", "主角太小，别人不知道你在拍什么")
            subject.width < 0.6 -> thirdsAdvice(subject, check)
            else -> null
        }
    }

    // endregion
    // region 通用

    private fun thirdsAdvice(subject: NormRect, check: Threshold): Advice? {
        val x = subject.centerX
        return aimAdvice(x, nearest(THIRDS, x), 0.10, "主角放在正中间，或者九宫格的竖线上", check)
    }

    private fun aimAdvice(
        current: Double,
        target: Double,
        tolerance: Double,
        reason: String,
        check: Threshold,
    ): Advice? {
        val offset = current - target
        return when {
            check.below(offset, -tolerance, AIM_LEFT, slack = 0.03) -> Advice(AIM_LEFT, "镜头往左一点", reason)
            check.above(offset, tolerance, AIM_RIGHT, slack = 0.03) -> Advice(AIM_RIGHT, "镜头往右一点", reason)
            else -> null
        }
    }

    private fun tiltAdvice(scene: SceneObservation, check: Threshold, limit: Double = 3.0): Advice? {
        val tilt = scene.tiltDegrees ?: return null
        val reason = "画面摆平，看起来才稳"
        return when {
            check.above(tilt, limit, TURN_LEFT, slack = 1.0) -> Advice(TURN_LEFT, "手机歪了，往左转正一点", reason)
            check.below(tilt, -limit, TURN_RIGHT, slack = 1.0) -> Advice(TURN_RIGHT, "手机歪了，往右转正一点", reason)
            else -> null
        }
    }

    private fun nearest(targets: List<Double>, value: Double) = targets.minBy { abs(it - value) }

    // endregion

    /** 带回差的比较：某条提示已经在播时，要越过 limit 再多走 slack 才算改好了。 */
    private class Threshold(private val previous: AdviceKind?) {
        fun above(value: Double, limit: Double, kind: AdviceKind, slack: Double) =
            value > if (previous == kind) limit - slack else limit

        fun below(value: Double, limit: Double, kind: AdviceKind, slack: Double) =
            value < if (previous == kind) limit + slack else limit
    }

    private companion object {
        const val THIRD = 1.0 / 3.0
        val THIRDS = listOf(THIRD, 0.5, 1 - THIRD)
    }
}
