import Foundation

/// 看一帧画面，给出当前最该做的一个调整。
///
/// 顺序是先大动作后小动作：光线 → 远近 → 手机高度 → 上下 → 左右 → 水平 → 拿稳。
/// 一次只说一件事，否则新手会手忙脚乱。
struct CompositionEngine {
    var goal: ShootingGoal = .auto

    /// - Parameter previous: 正在提示的内容。传进来后，要调整得更到位才算完成，
    ///   避免在临界点反复横跳。
    func advise(_ scene: SceneObservation, previous: AdviceKind? = nil) -> Advice {
        let check = Threshold(previous: previous)

        if let advice = lightAdvice(scene, check) { return advice }

        let framing: Advice?
        switch goal {
        case .scenery:
            framing = sceneryAdvice(scene, check)
        case .food:
            framing = foodAdvice(scene, check)
        case .architecture:
            framing = architectureAdvice(scene, check)
        case .flatLay:
            framing = flatLayAdvice(scene, check)
        case .action:
            framing = actionAdvice(scene, check)
        case .group:
            framing = groupAdvice(scene, check)
        case .night where scene.people.isEmpty:
            framing = sceneryAdvice(scene, check)
        case .auto where scene.people.isEmpty:
            framing = objectAdvice(scene, check)
        case .auto, .night, .fullBody, .halfBody, .closeUp:
            framing = portraitAdvice(scene, check)
        }
        if let framing { return framing }

        // 抓拍时来不及摆正，歪一点反而有动感。
        if goal != .action, let advice = tiltAdvice(scene, check) { return advice }
        if let advice = steadyAdvice(scene, check) { return advice }
        return perfect
    }

    private var perfect: Advice {
        switch goal {
        case .night:
            return Advice(kind: .perfect, spoken: "很好，按快门，拿稳别动", reason: "拍完之前手机不要动，照片才清楚")
        case .group:
            return Advice(kind: .perfect, spoken: "很好，按快门开始倒计时", reason: "人都站好了")
        case .action:
            return Advice(kind: .perfect, spoken: "很好，等精彩的瞬间就按", reason: "提前一点点按，比较容易抓到")
        default:
            return Advice(kind: .perfect, spoken: "很好，别动，拍！", reason: "构图到位了")
        }
    }

    private func steadyAdvice(_ scene: SceneObservation, _ check: Threshold) -> Advice? {
        guard goal == .night, let shake = scene.shake,
              check.above(shake, 5, .holdSteady, slack: 2) else { return nil }
        return Advice(kind: .holdSteady, spoken: "拿稳一点，手肘夹紧身体", reason: "靠着墙或栏杆会更稳，晚上手一抖就糊")
    }

    // MARK: - 光线

    private func lightAdvice(_ scene: SceneObservation, _ check: Threshold) -> Advice? {
        guard let light = scene.light else { return nil }
        if goal == .night {
            if check.below(light.mean, 0.02, .moreLight, slack: 0.01) {
                return Advice(kind: .moreLight, spoken: "几乎全黑了，找一点灯光", reason: "夜景也需要一点光，路灯、橱窗都可以")
            }
        } else if goal == .action, check.below(light.mean, 0.22, .moreLight, slack: 0.03) {
            return Advice(kind: .moreLight, spoken: "光线不够，去亮一点的地方", reason: "光线暗，快门快不起来，动作会糊")
        } else if check.below(light.mean, 0.12, .moreLight, slack: 0.02) {
            return Advice(kind: .moreLight, spoken: "太暗了，找个亮一点的地方", reason: "光线不足，照片会糊、会有噪点")
        }
        if check.above(light.highlightClip, 0.30, .tooBright, slack: 0.05) {
            return Advice(kind: .tooBright, spoken: "太亮了，把曝光调低一点", reason: "大片过曝，亮的地方会变成一片白")
        }
        if let face = light.faceMean, light.mean > 0.42,
           check.below(face, 0.25, .backlit, slack: 0.04) {
            return Advice(kind: .backlit, spoken: "逆光了，让对方转个身，脸朝着光", reason: "背景比脸亮很多，脸会发黑")
        }
        return nil
    }

    // MARK: - 人像

    private func portraitAdvice(_ scene: SceneObservation, _ check: Threshold) -> Advice? {
        guard let main = scene.people.max(by: { $0.headHeight < $1.headHeight }) else {
            return Advice(kind: .findSubject, spoken: "没看到人，把人放进画面", reason: "先让主角出现在画面里")
        }
        // 远处的路人不算进来，只看和主角差不多大的人。
        let group = scene.people.filter { $0.headHeight >= main.headHeight * 0.5 }
        let bounds = group.dropFirst().reduce(group[0].box) { $0.union($1.box) }
        let shot = resolvedShot(main)

        if let advice = distanceAdvice(main, bounds, shot, check) { return advice }
        if let advice = phoneHeightAdvice(scene, shot, check) { return advice }
        if let advice = verticalAdvice(bounds, shot, check) { return advice }
        return horizontalAdvice(main, bounds, isGroup: group.count > 1, shot: shot, check)
    }

    private func resolvedShot(_ person: PersonObservation) -> ShootingGoal {
        if goal == .fullBody || goal == .halfBody || goal == .closeUp { return goal }
        if person.headHeight < 0.15 { return .fullBody }
        return person.headHeight < 0.32 ? .halfBody : .closeUp
    }

    private func distanceAdvice(
        _ main: PersonObservation,
        _ bounds: NormRect,
        _ shot: ShootingGoal,
        _ check: Threshold
    ) -> Advice? {
        if shot != .closeUp, bounds.minX < 0.01, bounds.maxX > 0.99 {
            return Advice(kind: .stepBack, spoken: "太近了，退后一点", reason: "左右都顶满了，画面会很挤")
        }

        switch shot {
        case .fullBody:
            // 成年人站着大约有 7 个头高，用它估计脚是不是在画面外面。
            let feetAreCut = !main.feetVisible && main.headTop + main.headHeight * 7 > 1
            if feetAreCut {
                return Advice(kind: .stepBack, spoken: "退后一点，把脚拍进来", reason: "在脚踝或小腿处切断，人会显得矮")
            }
            if check.above(bounds.height, 0.85, .stepBack, slack: 0.04) {
                return Advice(kind: .stepBack, spoken: "退后一点，人太满了", reason: "上下都要留一点空，画面才透气")
            }
            if check.below(bounds.height, 0.50, .moveCloser, slack: 0.05) {
                return Advice(kind: .moveCloser, spoken: "走近一点，人有点小", reason: "人太小，主角就不突出了")
            }
        case .halfBody:
            if check.above(main.headHeight, 0.32, .stepBack, slack: 0.03) {
                return Advice(kind: .stepBack, spoken: "退后一点，拍到腰", reason: "半身照拍到腰最自然")
            }
            if check.below(main.headHeight, 0.15, .moveCloser, slack: 0.02) {
                return Advice(kind: .moveCloser, spoken: "走近一点，拍到腰就行", reason: "半身照拍到腰最自然")
            }
        default:
            if check.above(main.headHeight, 0.60, .stepBack, slack: 0.04) {
                return Advice(kind: .stepBack, spoken: "太近了，退后一点", reason: "贴太近，鼻子会变大、脸会变形")
            }
            if check.below(main.headHeight, 0.30, .moveCloser, slack: 0.03) {
                return Advice(kind: .moveCloser, spoken: "再近一点，拍脸部特写", reason: "特写要让脸占满画面的主要部分")
            }
        }
        return nil
    }

    private func phoneHeightAdvice(_ scene: SceneObservation, _ shot: ShootingGoal, _ check: Threshold) -> Advice? {
        guard let pitch = scene.pitchDegrees else { return nil }
        if shot == .fullBody {
            if check.below(pitch, -8, .lowerPhone, slack: 3) {
                return Advice(kind: .lowerPhone, spoken: "低一点，手机放到对方腰的高度", reason: "从高处往下拍，腿会变短")
            }
            if check.above(pitch, 15, .raisePhone, slack: 3) {
                return Advice(kind: .raisePhone, spoken: "高一点，仰得太厉害了", reason: "仰角太大，人会往后倒、头会变小")
            }
        } else {
            if check.below(pitch, -15, .lowerPhone, slack: 4) {
                return Advice(kind: .lowerPhone, spoken: "低一点，和对方眼睛一样高", reason: "平视最自然，像面对面说话")
            }
            if check.above(pitch, 12, .raisePhone, slack: 4) {
                return Advice(kind: .raisePhone, spoken: "高一点，和对方眼睛一样高", reason: "从下往上拍脸，容易拍出双下巴")
            }
        }
        return nil
    }

    // 镜头往上抬，人在画面里会往下走；镜头往下压则相反。
    private func verticalAdvice(_ bounds: NormRect, _ shot: ShootingGoal, _ check: Threshold) -> Advice? {
        let headroom = bounds.minY
        switch shot {
        case .fullBody:
            if check.below(headroom, 0.05, .aimUp, slack: 0.02) {
                return Advice(kind: .aimUp, spoken: "镜头往上抬一点，头顶留点空", reason: "头顶顶到边，画面会很压抑")
            }
            let footroom = 1 - bounds.maxY
            if check.below(footroom, 0.02, .aimDown, slack: 0.02) {
                return Advice(kind: .aimDown, spoken: "镜头往下一点，脚快出去了", reason: "脚下留一点地面，人才站得稳")
            }
            if check.above(footroom, 0.22, .aimUp, slack: 0.04) {
                return Advice(kind: .aimUp, spoken: "镜头往上抬一点，让脚靠近底边", reason: "脚靠近画面底边，腿会显得更长")
            }
        case .halfBody:
            if check.below(headroom, 0.05, .aimUp, slack: 0.02) {
                return Advice(kind: .aimUp, spoken: "镜头往上抬一点，头顶留点空", reason: "头顶顶到边，画面会很压抑")
            }
            if check.above(headroom, 0.22, .aimDown, slack: 0.04) {
                return Advice(kind: .aimDown, spoken: "镜头往下一点，头顶太空了", reason: "眼睛放在上面三分之一处最舒服")
            }
        default:
            if check.below(headroom, -0.08, .aimUp, slack: 0.03) {
                return Advice(kind: .aimUp, spoken: "镜头往上抬一点", reason: "头被切掉太多了")
            }
            if check.above(headroom, 0.16, .aimDown, slack: 0.04) {
                return Advice(kind: .aimDown, spoken: "镜头往下一点，头顶太空了", reason: "眼睛放在上面三分之一处最舒服")
            }
        }
        return nil
    }

    // 人偏左时，镜头往左转，人就会回到中间。
    private func horizontalAdvice(
        _ main: PersonObservation,
        _ bounds: NormRect,
        isGroup: Bool,
        shot: ShootingGoal,
        _ check: Threshold
    ) -> Advice? {
        if isGroup {
            return aimAdvice(from: bounds.midX, to: 0.5, tolerance: 0.09, reason: "合影时，让大家站在画面中间", check)
        }
        let third = 1.0 / 3.0
        if let look = main.lookDirection, abs(look) > 0.35 {
            let targets = look > 0 ? [third, 0.5] : [0.5, 1 - third]
            return aimAdvice(
                from: bounds.midX,
                to: nearest(targets, to: bounds.midX),
                tolerance: 0.08,
                reason: "人看向哪边，就在哪边多留点空",
                check
            )
        }
        let targets = shot == .closeUp ? [0.5] : [third, 0.5, 1 - third]
        return aimAdvice(
            from: bounds.midX,
            to: nearest(targets, to: bounds.midX),
            tolerance: 0.09,
            reason: "人放在正中间，或者九宫格的竖线上",
            check
        )
    }

    // MARK: - 合影、抓拍

    private func groupAdvice(_ scene: SceneObservation, _ check: Threshold) -> Advice? {
        guard let main = scene.people.max(by: { $0.headHeight < $1.headHeight }) else {
            return Advice(kind: .findSubject, spoken: "没看到人，让大家站进画面", reason: "先让所有人都出现在画面里")
        }
        let group = scene.people.filter { $0.headHeight >= main.headHeight * 0.5 }
        guard group.count > 1 else {
            return Advice(kind: .findSubject, spoken: "只看到一个人，让大家都站进来", reason: "别被前面的人挡住脸")
        }
        let bounds = group.dropFirst().reduce(group[0].box) { $0.union($1.box) }

        if check.below(min(bounds.minX, 1 - bounds.maxX), 0.03, .stepBack, slack: 0.02) {
            return Advice(kind: .stepBack, spoken: "退后一点，别切掉边上的人", reason: "两边都留一点空，边上的人才不会变形")
        }
        if check.above(widestSpacing(group), 4.5, .gather, slack: 0.5) {
            return Advice(kind: .gather, spoken: "大家靠近一点，别留空隙", reason: "肩膀挨着肩膀，看起来才亲近")
        }
        if check.below(main.headHeight, 0.07, .moveCloser, slack: 0.01) {
            return Advice(kind: .moveCloser, spoken: "走近一点，脸太小了", reason: "合影最重要的是看清每张脸")
        }
        if let pitch = scene.pitchDegrees {
            if check.below(pitch, -15, .lowerPhone, slack: 4) {
                return Advice(kind: .lowerPhone, spoken: "低一点，和大家眼睛一样高", reason: "平视最自然，前后排不会差太多")
            }
            if check.above(pitch, 12, .raisePhone, slack: 4) {
                return Advice(kind: .raisePhone, spoken: "高一点，和大家眼睛一样高", reason: "从下往上拍，后排的脸会被挡住")
            }
        }
        if check.below(bounds.minY, 0.05, .aimUp, slack: 0.02) {
            return Advice(kind: .aimUp, spoken: "镜头往上抬一点，头顶留点空", reason: "头顶顶到边，画面会很压抑")
        }
        if check.above(bounds.minY, 0.35, .aimDown, slack: 0.04) {
            return Advice(kind: .aimDown, spoken: "镜头往下一点，头顶太空了", reason: "少拍天花板，多留给人")
        }
        return aimAdvice(from: bounds.midX, to: 0.5, tolerance: 0.09, reason: "合影时，让大家站在画面中间", check)
    }

    /// 相邻两个人隔多远，用头高作单位。肩并肩大约是 2.5。
    private func widestSpacing(_ group: [PersonObservation]) -> Double {
        let centers = group.map(\.box.midX).sorted()
        let widest = zip(centers.dropFirst(), centers).map { $0 - $1 }.max() ?? 0
        let heads = group.map(\.headHeight).reduce(0, +)
        return widest * Double(group.count) / heads
    }

    // 主角一直在动，只提醒大问题，不要求位置精确。
    private func actionAdvice(_ scene: SceneObservation, _ check: Threshold) -> Advice? {
        let person = scene.people.max { $0.headHeight < $1.headHeight }
        guard let subject = person?.box ?? scene.salient else {
            return Advice(kind: .findSubject, spoken: "把主角放进画面", reason: "镜头跟着主角一起动")
        }
        if check.above(max(subject.width, subject.height), 0.85, .stepBack, slack: 0.05) {
            return Advice(kind: .stepBack, spoken: "退后一点，给动作留点空间", reason: "主角一动就容易跑出画面")
        }
        if check.below(subject.area, 0.03, .moveCloser, slack: 0.01) {
            return Advice(kind: .moveCloser, spoken: "走近一点，主角有点小", reason: "主角太小，动作就看不清了")
        }
        return aimAdvice(from: subject.midX, to: 0.5, tolerance: 0.22, reason: "镜头跟着主角走，别让主角跑到边上", check)
    }

    // MARK: - 风景、建筑、美食、俯拍、静物

    private func architectureAdvice(_ scene: SceneObservation, _ check: Threshold) -> Advice? {
        if let advice = tiltAdvice(scene, check, limit: 1.5) { return advice }
        if let pitch = scene.pitchDegrees {
            if check.above(pitch, 6, .aimDown, slack: 2) {
                return Advice(kind: .aimDown, spoken: "镜头放平，别往上仰", reason: "仰着拍，楼会往后倒；拍不全就退后几步")
            }
            if check.below(pitch, -6, .aimUp, slack: 2) {
                return Advice(kind: .aimUp, spoken: "镜头抬平，别往下压", reason: "手机竖直，楼的边线才是直的")
            }
        }
        guard let subject = scene.salient, subject.width < 0.6 else { return nil }
        return thirdsAdvice(subject, check)
    }

    private func flatLayAdvice(_ scene: SceneObservation, _ check: Threshold) -> Advice? {
        if let pitch = scene.pitchDegrees, check.above(pitch, -80, .layFlat, slack: 3) {
            return Advice(kind: .layFlat, spoken: "手机再放平一点，正对下面", reason: "和桌面平行，四条边才是直的")
        }
        guard let subject = scene.salient else {
            return Advice(kind: .findSubject, spoken: "把要拍的东西放进画面", reason: "先让主角出现在画面里")
        }
        if check.below(subject.area, 0.20, .moveCloser, slack: 0.04) {
            return Advice(kind: .moveCloser, spoken: "拿近一点，东西有点小", reason: "占满大半个画面，细节才清楚")
        }
        if check.above(subject.area, 0.90, .stepBack, slack: 0.04) {
            return Advice(kind: .stepBack, spoken: "拿高一点，四边留点空", reason: "四边都要拍进来，别切掉角")
        }
        // 手机朝下时，画面上方就是用户的前方。
        if check.below(subject.midY, 0.38, .aimUp, slack: 0.03) {
            return Advice(kind: .aimUp, spoken: "手机往前移一点", reason: "东西放在正中间")
        }
        if check.above(subject.midY, 0.62, .aimDown, slack: 0.03) {
            return Advice(kind: .aimDown, spoken: "手机往后移一点", reason: "东西放在正中间")
        }
        return aimAdvice(from: subject.midX, to: 0.5, tolerance: 0.12, reason: "东西放在正中间", check)
    }

    private func sceneryAdvice(_ scene: SceneObservation, _ check: Threshold) -> Advice? {
        // 拍风景时水平线最显眼，所以先摆正。
        if let advice = tiltAdvice(scene, check, limit: 2) { return advice }

        if let pitch = scene.pitchDegrees, let tanHalf = scene.tanHalfVerticalFOV, tanHalf > 0, abs(pitch) < 60 {
            let horizon = 0.5 + tan(pitch * .pi / 180) / (2 * tanHalf)
            let reason = "地平线放在三分之一处，别把画面切成两半"
            if horizon >= 0.5, check.below(horizon, 0.58, .aimUp, slack: 0.03) {
                return Advice(kind: .aimUp, spoken: "镜头往上抬一点，多拍点天空", reason: reason)
            }
            if horizon < 0.5, check.above(horizon, 0.42, .aimDown, slack: 0.03) {
                return Advice(kind: .aimDown, spoken: "镜头往下一点，多拍点地面", reason: reason)
            }
        }
        guard let subject = scene.salient, subject.width < 0.6 else { return nil }
        return thirdsAdvice(subject, check)
    }

    private func foodAdvice(_ scene: SceneObservation, _ check: Threshold) -> Advice? {
        if let pitch = scene.pitchDegrees, check.above(pitch, -25, .raisePhone, slack: 6) {
            return Advice(kind: .raisePhone, spoken: "手机举高一点，斜着往下拍", reason: "45 度俯拍，和坐着吃饭看到的一样")
        }
        guard let subject = scene.salient else {
            return Advice(kind: .findSubject, spoken: "把食物放进画面", reason: "先让主角出现在画面里")
        }
        if check.below(subject.area, 0.15, .moveCloser, slack: 0.04) {
            return Advice(kind: .moveCloser, spoken: "靠近一点，让食物大一点", reason: "拍美食要近，细节才诱人")
        }
        if check.above(subject.area, 0.80, .stepBack, slack: 0.06) {
            return Advice(kind: .stepBack, spoken: "拿远一点，旁边留点空", reason: "四周留白，盘子不会顶到边")
        }
        return aimAdvice(from: subject.midX, to: 0.5, tolerance: 0.12, reason: "主菜放在中间最稳妥", check)
    }

    private func objectAdvice(_ scene: SceneObservation, _ check: Threshold) -> Advice? {
        guard let subject = scene.salient else {
            return Advice(kind: .findSubject, spoken: "找一个你想拍的主角", reason: "一张照片要有一个重点")
        }
        if check.below(subject.area, 0.04, .moveCloser, slack: 0.02) {
            return Advice(kind: .moveCloser, spoken: "走近一点，主角有点小", reason: "主角太小，别人不知道你在拍什么")
        }
        guard subject.width < 0.6 else { return nil }
        return thirdsAdvice(subject, check)
    }

    // MARK: - 通用

    private func thirdsAdvice(_ subject: NormRect, _ check: Threshold) -> Advice? {
        let target = nearest([1.0 / 3.0, 0.5, 2.0 / 3.0], to: subject.midX)
        return aimAdvice(
            from: subject.midX,
            to: target,
            tolerance: 0.10,
            reason: "主角放在正中间，或者九宫格的竖线上",
            check
        )
    }

    private func aimAdvice(
        from current: Double,
        to target: Double,
        tolerance: Double,
        reason: String,
        _ check: Threshold
    ) -> Advice? {
        let offset = current - target
        if check.below(offset, -tolerance, .aimLeft, slack: 0.03) {
            return Advice(kind: .aimLeft, spoken: "镜头往左一点", reason: reason)
        }
        if check.above(offset, tolerance, .aimRight, slack: 0.03) {
            return Advice(kind: .aimRight, spoken: "镜头往右一点", reason: reason)
        }
        return nil
    }

    private func tiltAdvice(_ scene: SceneObservation, _ check: Threshold, limit: Double = 3) -> Advice? {
        guard let tilt = scene.tiltDegrees else { return nil }
        if check.above(tilt, limit, .turnLeft, slack: 1) {
            return Advice(kind: .turnLeft, spoken: "手机歪了，往左转正一点", reason: "画面摆平，看起来才稳")
        }
        if check.below(tilt, -limit, .turnRight, slack: 1) {
            return Advice(kind: .turnRight, spoken: "手机歪了，往右转正一点", reason: "画面摆平，看起来才稳")
        }
        return nil
    }

    private func nearest(_ targets: [Double], to value: Double) -> Double {
        targets.min { abs($0 - value) < abs($1 - value) } ?? 0.5
    }
}

/// 带回差的比较：某条提示已经在播时，要越过 limit 再多走 slack 才算改好了。
private struct Threshold {
    let previous: AdviceKind?

    func above(_ value: Double, _ limit: Double, _ kind: AdviceKind, slack: Double) -> Bool {
        value > (previous == kind ? limit - slack : limit)
    }

    func below(_ value: Double, _ limit: Double, _ kind: AdviceKind, slack: Double) -> Bool {
        value < (previous == kind ? limit + slack : limit)
    }
}
