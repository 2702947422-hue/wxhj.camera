import XCTest
@testable import WXHJCamera

final class CompositionEngineTests: XCTestCase {
    private func person(
        top: Double,
        bottom: Double,
        midX: Double = 0.5,
        width: Double = 0.25,
        head: Double,
        feet: Bool,
        look: Double? = nil
    ) -> PersonObservation {
        PersonObservation(
            box: NormRect(minX: midX - width / 2, minY: top, maxX: midX + width / 2, maxY: bottom),
            headHeight: head,
            feetVisible: feet,
            lookDirection: look
        )
    }

    private func kind(_ scene: SceneObservation, goal: ShootingGoal = .auto, previous: AdviceKind? = nil) -> AdviceKind {
        CompositionEngine(goal: goal).advise(scene, previous: previous).kind
    }

    private var goodFullBody: PersonObservation {
        person(top: 0.2, bottom: 0.9, head: 0.1, feet: true)
    }

    // MARK: 远近

    func testGoodFullBodyIsPerfect() {
        XCTAssertEqual(kind(SceneObservation(people: [goodFullBody], tiltDegrees: 0, pitchDegrees: 0)), .perfect)
    }

    func testSmallPersonMeansMoveCloser() {
        let far = person(top: 0.4, bottom: 0.7, head: 0.04, feet: true)
        XCTAssertEqual(kind(SceneObservation(people: [far])), .moveCloser)
    }

    func testCutFeetMeansStepBack() {
        let cut = person(top: 0.15, bottom: 0.98, head: 0.13, feet: false)
        XCTAssertEqual(kind(SceneObservation(people: [cut])), .stepBack)
    }

    func testHalfBodyGoalStepsBackFromCloseUp() {
        let near = person(top: 0.1, bottom: 1, width: 0.6, head: 0.45, feet: false)
        XCTAssertEqual(kind(SceneObservation(people: [near]), goal: .halfBody), .stepBack)
        XCTAssertEqual(kind(SceneObservation(people: [near]), goal: .closeUp), .perfect)
    }

    // MARK: 高低

    func testShootingDownAtFullBodyMeansLowerPhone() {
        XCTAssertEqual(kind(SceneObservation(people: [goodFullBody], pitchDegrees: -15)), .lowerPhone)
    }

    func testShootingUpAtFaceMeansRaisePhone() {
        let half = person(top: 0.12, bottom: 1, width: 0.5, head: 0.25, feet: false)
        XCTAssertEqual(kind(SceneObservation(people: [half], pitchDegrees: 20)), .raisePhone)
    }

    func testTooMuchHeadroomMeansAimDown() {
        let low = person(top: 0.4, bottom: 1, width: 0.5, head: 0.2, feet: false)
        XCTAssertEqual(kind(SceneObservation(people: [low])), .aimDown)
    }

    func testHeadAtTopEdgeMeansAimUp() {
        let high = person(top: 0.01, bottom: 0.8, width: 0.5, head: 0.2, feet: false)
        XCTAssertEqual(kind(SceneObservation(people: [high])), .aimUp)
    }

    // MARK: 左右

    func testPersonFarLeftMeansAimLeft() {
        let left = person(top: 0.2, bottom: 0.9, midX: 0.15, head: 0.1, feet: true)
        XCTAssertEqual(kind(SceneObservation(people: [left])), .aimLeft)
    }

    func testPersonFarRightMeansAimRight() {
        let right = person(top: 0.2, bottom: 0.9, midX: 0.85, head: 0.1, feet: true)
        XCTAssertEqual(kind(SceneObservation(people: [right])), .aimRight)
    }

    func testPersonOnThirdIsAccepted() {
        let third = person(top: 0.2, bottom: 0.9, midX: 0.33, head: 0.1, feet: true)
        XCTAssertEqual(kind(SceneObservation(people: [third])), .perfect)
    }

    func testLookingRightNeedsSpaceOnTheRight() {
        // 人站在右侧三分线上本来可以，但脸朝右，前方就没空间了。
        let looking = person(top: 0.2, bottom: 0.9, midX: 0.67, head: 0.1, feet: true, look: 0.8)
        XCTAssertEqual(kind(SceneObservation(people: [looking])), .aimRight)
    }

    func testGroupIsCenteredAsAWhole() {
        let a = person(top: 0.2, bottom: 0.9, midX: 0.3, head: 0.1, feet: true)
        let b = person(top: 0.2, bottom: 0.9, midX: 0.7, head: 0.1, feet: true)
        XCTAssertEqual(kind(SceneObservation(people: [a, b])), .perfect)
    }

    func testDistantPasserbyIsIgnored() {
        let passerby = person(top: 0.4, bottom: 0.6, midX: 0.95, width: 0.05, head: 0.03, feet: true)
        XCTAssertEqual(kind(SceneObservation(people: [goodFullBody, passerby])), .perfect)
    }

    // MARK: 水平和光线

    func testTiltDirection() {
        XCTAssertEqual(kind(SceneObservation(people: [goodFullBody], tiltDegrees: 6)), .turnLeft)
        XCTAssertEqual(kind(SceneObservation(people: [goodFullBody], tiltDegrees: -6)), .turnRight)
    }

    func testDarkSceneComesFirst() {
        let light = LightReading(mean: 0.05, highlightClip: 0, faceMean: nil, histogram: [])
        XCTAssertEqual(kind(SceneObservation(people: [goodFullBody], light: light)), .moreLight)
    }

    func testBacklitFace() {
        let light = LightReading(mean: 0.6, highlightClip: 0.1, faceMean: 0.15, histogram: [])
        XCTAssertEqual(kind(SceneObservation(people: [goodFullBody], light: light)), .backlit)
    }

    // MARK: 风景和美食

    func testHorizonInTheMiddle() {
        let up = SceneObservation(pitchDegrees: 1, tanHalfVerticalFOV: 0.7)
        XCTAssertEqual(kind(up, goal: .scenery), .aimUp)
        let down = SceneObservation(pitchDegrees: -1, tanHalfVerticalFOV: 0.7)
        XCTAssertEqual(kind(down, goal: .scenery), .aimDown)
        let third = SceneObservation(pitchDegrees: 13, tanHalfVerticalFOV: 0.7)
        XCTAssertEqual(kind(third, goal: .scenery), .perfect)
    }

    func testFoodShouldBeShotFromAbove() {
        let plate = NormRect(x: 0.25, y: 0.25, width: 0.5, height: 0.5)
        XCTAssertEqual(kind(SceneObservation(salient: plate, pitchDegrees: 0), goal: .food), .raisePhone)
        XCTAssertEqual(kind(SceneObservation(salient: plate, pitchDegrees: -45), goal: .food), .perfect)
    }

    func testMissingSubject() {
        XCTAssertEqual(kind(SceneObservation()), .findSubject)
        XCTAssertEqual(kind(SceneObservation(), goal: .fullBody), .findSubject)
    }

    // MARK: 夜景

    private func light(_ mean: Double) -> LightReading {
        LightReading(mean: mean, highlightClip: 0, faceMean: nil, histogram: [])
    }

    func testNightAcceptsDarkScenes() {
        XCTAssertEqual(kind(SceneObservation(people: [goodFullBody], light: light(0.06)), goal: .night), .perfect)
        XCTAssertEqual(kind(SceneObservation(people: [goodFullBody], light: light(0.01)), goal: .night), .moreLight)
    }

    func testNightNeedsASteadyHand() {
        let shaky = SceneObservation(people: [goodFullBody], shake: 9)
        XCTAssertEqual(kind(shaky, goal: .night), .holdSteady)
        XCTAssertEqual(kind(shaky), .perfect)
        XCTAssertEqual(kind(SceneObservation(people: [goodFullBody], shake: 1.5), goal: .night), .perfect)
    }

    // MARK: 合影

    func testGroupStandsCloseTogether() {
        func group(_ positions: Double...) -> AdviceKind {
            let people = positions.map { person(top: 0.3, bottom: 0.95, midX: $0, width: 0.2, head: 0.1, feet: true) }
            return kind(SceneObservation(people: people), goal: .group)
        }
        XCTAssertEqual(group(0.25, 0.5, 0.75), .perfect)
        XCTAssertEqual(group(0.2, 0.8), .gather)
        XCTAssertEqual(group(0.1, 0.35, 0.6), .stepBack)
        XCTAssertEqual(group(0.5), .findSubject)
    }

    // MARK: 抓拍

    func testActionOnlyFixesBigProblems() {
        let offCenter = NormRect(minX: 0.15, minY: 0.3, maxX: 0.55, maxY: 0.7)
        let atEdge = NormRect(minX: 0, minY: 0.3, maxX: 0.3, maxY: 0.7)
        let huge = NormRect(minX: 0.05, minY: 0.05, maxX: 0.95, maxY: 0.95)
        XCTAssertEqual(kind(SceneObservation(salient: offCenter, tiltDegrees: 8), goal: .action), .perfect)
        XCTAssertEqual(kind(SceneObservation(salient: atEdge), goal: .action), .aimLeft)
        XCTAssertEqual(kind(SceneObservation(salient: huge), goal: .action), .stepBack)
        XCTAssertEqual(kind(SceneObservation(salient: offCenter, light: light(0.18)), goal: .action), .moreLight)
    }

    // MARK: 建筑

    func testBuildingsNeedALevelPhone() {
        func building(pitch: Double, tilt: Double = 0) -> AdviceKind {
            kind(SceneObservation(tiltDegrees: tilt, pitchDegrees: pitch), goal: .architecture)
        }
        XCTAssertEqual(building(pitch: 20), .aimDown)
        XCTAssertEqual(building(pitch: -10), .aimUp)
        XCTAssertEqual(building(pitch: 0, tilt: 2), .turnLeft)
        XCTAssertEqual(building(pitch: 2, tilt: 1), .perfect)
    }

    // MARK: 俯拍

    func testFlatLayLooksStraightDown() {
        func flat(_ subject: NormRect?, pitch: Double = -88) -> AdviceKind {
            kind(SceneObservation(salient: subject, pitchDegrees: pitch), goal: .flatLay)
        }
        let page = NormRect(minX: 0.15, minY: 0.15, maxX: 0.85, maxY: 0.85)
        XCTAssertEqual(flat(page, pitch: -60), .layFlat)
        XCTAssertEqual(flat(page), .perfect)
        XCTAssertEqual(flat(NormRect(minX: 0.4, minY: 0.4, maxX: 0.6, maxY: 0.6)), .moveCloser)
        XCTAssertEqual(flat(NormRect(minX: 0.2, minY: 0, maxX: 0.8, maxY: 0.5)), .aimUp)
        XCTAssertEqual(flat(nil), .findSubject)
    }

    // MARK: 回差

    func testAdviceIsHeldUntilClearlyFixed() {
        let borderline = person(top: 0.35, bottom: 0.88, head: 0.07, feet: true)
        let scene = SceneObservation(people: [borderline])
        XCTAssertEqual(kind(scene), .perfect)
        XCTAssertEqual(kind(scene, previous: .moveCloser), .moveCloser)
    }
}

final class AdviceStabilizerTests: XCTestCase {
    private let closer = Advice(kind: .moveCloser, spoken: "走近一点", reason: "")
    private let back = Advice(kind: .stepBack, spoken: "退后一点", reason: "")
    private let perfect = Advice(kind: .perfect, spoken: "拍", reason: "")

    func testWaitsForAStableJudgement() {
        var stabilizer = AdviceStabilizer()
        XCTAssertNil(stabilizer.update(closer, now: 0))
        XCTAssertNil(stabilizer.update(back, now: 0.3))
        XCTAssertNil(stabilizer.update(closer, now: 0.6))
        XCTAssertEqual(stabilizer.update(closer, now: 1.2)?.shouldSpeak, true)
    }

    func testKeepsAGapBetweenSentences() {
        var stabilizer = AdviceStabilizer()
        _ = stabilizer.update(closer, now: 0)
        XCTAssertEqual(stabilizer.update(closer, now: 1)?.shouldSpeak, true)
        _ = stabilizer.update(back, now: 1.2)
        let early = stabilizer.update(back, now: 2)
        XCTAssertEqual(early?.advice.kind, .stepBack)
        XCTAssertEqual(early?.shouldSpeak, false)
        XCTAssertEqual(stabilizer.update(back, now: 3.5)?.shouldSpeak, true)
    }

    func testStaysQuietWhileTheModeIsExplained() {
        var stabilizer = AdviceStabilizer()
        stabilizer.holdSpeech(now: 0, seconds: 5)
        _ = stabilizer.update(closer, now: 0)
        XCTAssertEqual(stabilizer.update(closer, now: 4)?.shouldSpeak, false)
        XCTAssertEqual(stabilizer.update(closer, now: 5.5)?.shouldSpeak, true)
    }

    func testStopsNaggingAfterThreeTimes() {
        var stabilizer = AdviceStabilizer()
        var spoken = 0
        for second in 0..<60 where stabilizer.update(closer, now: Double(second))?.shouldSpeak == true {
            spoken += 1
        }
        XCTAssertEqual(spoken, 3)
    }

    func testPerfectIsSpokenOnce() {
        var stabilizer = AdviceStabilizer()
        var spoken = 0
        for second in 0..<30 where stabilizer.update(perfect, now: Double(second))?.shouldSpeak == true {
            spoken += 1
        }
        XCTAssertEqual(spoken, 1)
    }
}
