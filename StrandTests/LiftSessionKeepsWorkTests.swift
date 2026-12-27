import XCTest
@testable import Strand
import WhoopStore

/// Nothing the lifter did or typed may be lost by a tap that was not about it: walking to another machine,
/// taking a step back, discarding what was never done, or a save that could not be written.
@MainActor
final class LiftSessionKeepsWorkTests: XCTestCase {

    private func controller() -> LiftSessionController {
        LiftSessionController(buzz: { _ in }, setStrapHandler: { _ in })
    }

    private func plan() -> [LiftPlanItem] {
        [LiftPlanItem(exercise: "Bench press", targetSets: 3, restSec: 60,
                      targetRepsLow: 10, targetWeightKg: 50, programItemId: "bench"),
         LiftPlanItem(exercise: "Row", targetSets: 2, restSec: 60,
                      targetRepsLow: 12, targetWeightKg: 40, programItemId: "row")]
    }

    private func slot(_ e: Int, _ s: Int) -> LiftSlot { LiftSlot(exerciseIndex: e, setIndex: s) }

    override func tearDown() {
        LiftSessionPersistence.clear()
        super.tearDown()
    }

    // MARK: - The rest

    func testStartingAnotherExerciseClosesTheRunningRest() {
        var e = LiftSessionEngine(plan: plan(), startTs: 1_000)
        e.advance(now: 1_010)
        e.advance(now: 1_050)                       // bench 1 done, resting
        e.start(slot(1, 1), now: 1_140)             // walks to the row instead
        XCTAssertEqual(e.recordedSet(for: slot(0, 1))?.restSec, 90)
    }

    func testATapAfterEverySetIsDoneDoesNotReplaceTheLastRest() {
        var e = LiftSessionEngine(plan: [LiftPlanItem(exercise: "Row", targetSets: 1, restSec: 60)], startTs: 0)
        e.advance(now: 10); e.advance(now: 50); e.advance(now: 140); e.advance(now: 143)
        XCTAssertEqual(e.recordedSet(for: slot(0, 1))?.restSec, 90)
    }

    // MARK: - Undo

    func testUndoKeepsNumbersTypedIntoTheSetItReopens() {
        let c = controller()
        c.start(plan: plan(), programId: "p", programName: nil)
        c.advance(); c.advance()                    // bench 1 done
        c.updateSet(slot(0, 1), weightKg: 55, reps: 8, rpe: 9, isWarmup: false)
        c.undo()                                    // back to working bench 1
        XCTAssertEqual(c.enteredValues(for: slot(0, 1)), .init(weightKg: 55, reps: 8, rpe: 9))
        c.advance()
        XCTAssertEqual(c.engine?.recordedSet(for: slot(0, 1))?.weightKg, 55)
    }

    func testUndoKeepsNumbersCorrectedInAnEarlierSet() {
        let c = controller()
        c.start(plan: plan(), programId: "p", programName: nil)
        c.advance(); c.advance(); c.advance()       // bench 1 done, bench 2 working
        c.updateSet(slot(0, 1), weightKg: 57.5, reps: 6, rpe: nil, isWarmup: false)
        c.undo()                                    // back to resting after bench 1
        XCTAssertEqual(c.engine?.recordedSet(for: slot(0, 1))?.weightKg, 57.5)
    }

    func testUndoingARedoBringsTheSetBackAsItWas() {
        let c = controller()
        c.start(plan: plan(), programId: "p", programName: nil)
        c.advance(); c.advance()
        c.updateSet(slot(0, 1), weightKg: 55, reps: 8, rpe: nil, isWarmup: false)
        c.start(slot(0, 1))                         // redo
        c.undo()
        XCTAssertEqual(c.engine?.recordedSet(for: slot(0, 1))?.reps, 8)
        XCTAssertTrue(c.pendingValues.isEmpty)
    }

    // MARK: - Grey numbers

    func testAWarmUpDoesNotSetTheWorkingWeight() {
        let c = controller()
        c.start(plan: plan(), programId: "p", programName: nil)
        c.setWarmup(slot(0, 1), true)
        c.updateSet(slot(0, 1), weightKg: 20, reps: 15, rpe: nil, isWarmup: true)
        c.advance(); c.advance()
        XCTAssertEqual(c.carry(for: slot(0, 2)), LiftSetCarry(weightKg: 50, reps: 10))
    }

    func testAWeightRaisedInTheProgramIsWhatTheSessionShows() {
        let c = controller()
        c.start(plan: plan(), programId: "p", programName: nil)
        let last = ["Bench press": [1: LiftSetCarry(weightKg: 47.5, reps: 10), 2: LiftSetCarry(weightKg: 45, reps: 10)]]
        c.setLastSession(last)
        XCTAssertEqual(c.carry(for: slot(0, 1)).weightKg, 47.5, "not edited since: last session leads")
        c.setLastSession(last, editedSince: ["Bench press"])
        XCTAssertEqual(c.carry(for: slot(0, 1)).weightKg, 50)
        XCTAssertEqual(c.carry(for: slot(0, 2)).weightKg, 50)
    }

    func testAnEditThatLeftTheTargetsAloneKeepsLastSessionsSets() {
        let item = plan()[0]
        XCTAssertFalse(LiftSessionController.planOutranksLastSession(
            item, last: [1: LiftSetCarry(weightKg: 50, reps: 10), 2: LiftSetCarry(weightKg: 45, reps: 12)]),
            "the target is still last session's heaviest set")
        XCTAssertFalse(LiftSessionController.planOutranksLastSession(item, last: [:]))
        XCTAssertFalse(LiftSessionController.planOutranksLastSession(
            LiftPlanItem(exercise: "Fly", targetRepsLow: 0, targetWeightKg: 0),
            last: [1: LiftSetCarry(weightKg: 15, reps: 12)]), "a placeholder is not a plan")
        XCTAssertFalse(LiftSessionController.planOutranksLastSession(
            LiftPlanItem(exercise: "Dip", targetRepsLow: 8, targetRepsHigh: 12),
            last: [1: LiftSetCarry(weightKg: nil, reps: 10)]), "inside the planned range")
        XCTAssertTrue(LiftSessionController.planOutranksLastSession(
            LiftPlanItem(exercise: "Dip", targetRepsLow: 12),
            last: [1: LiftSetCarry(weightKg: nil, reps: 10)]))
    }

    // MARK: - Finishing

    func testKeepingFilledInSetsSavesThoseAndZeroesTheRest() {
        let c = controller()
        c.start(plan: plan(), programId: "p", programName: nil)
        c.advance(); c.advance()                    // bench 1 done
        c.updateSet(slot(0, 2), weightKg: nil, reps: 9, rpe: nil, isWarmup: false)
        c.updateSet(slot(1, 1), weightKg: 45, reps: nil, rpe: nil, isWarmup: false)
        XCTAssertEqual(c.filledInUnfinishedSlots, [slot(0, 2)], "a weight alone is a plan, not a set")
        let saved = c.setsToSave(unfinished: .keepFilledIn)
        XCTAssertEqual(saved.map(\.reps), [10, 9, 0, 0, 0])
        XCTAssertEqual(saved[1].weightKg, 50, "its blank takes the grey number")
        XCTAssertEqual(c.setsToSave(unfinished: .discard).map(\.reps), [10, 0, 0, 0, 0])
    }

    func testASaveThatFailsLeavesTheSessionOpen() throws {
        let c = controller()
        c.start(plan: plan(), programId: "p", programName: "Upper A")
        c.advance(); c.advance()
        c.finish()
        c.saveFailed()
        XCTAssertTrue(c.isActive)
        XCTAssertEqual(c.engine?.sets.count, 1)
        XCTAssertNotNil(LiftSessionPersistence.load())
        c.saveFailed()
        XCTAssertEqual(c.engine?.sets.count, 1, "asked twice, it does not step back a second time")
    }

    func testOnlyWholeNumbersCountAsCounts() {
        for ok in ["", " ", "0", "90", " 12 "] { XCTAssertTrue(LiftFormat.isWholeNumberOrBlank(ok), ok) }
        for bad in ["1,5", "1.5", "-3", "1:30", "x"] { XCTAssertFalse(LiftFormat.isWholeNumberOrBlank(bad), bad) }
    }

    // MARK: - The exercise's muscles

    /// Using an exercise without saying anything about its muscles keeps what is known; taking one away in
    /// a picker that was showing them removes it.
    func testAMuscleIsClearedOnlyFromAPickerThatShowedIt() async throws {
        let store = try await WhoopStore.inMemory()
        _ = try await store.upsertLiftExercises([LiftExerciseRow(
            id: "e", deviceId: "dev", name: "Row", primaryMuscle: .lats, secondaryMuscles: [.biceps],
            createdAt: 1, lastUsedTs: 1)])
        var known = try await store.liftExercises(deviceId: "dev")

        try await LiftExerciseVocabulary.remember("Row", primary: nil, secondaries: [],
                                                  known: known, deviceId: "dev", in: store)
        known = try await store.liftExercises(deviceId: "dev")
        XCTAssertEqual(known.first?.secondaryMuscles, [.biceps])

        try await LiftExerciseVocabulary.remember("Row", primary: .lats, secondaries: [], replacingMuscles: true,
                                                  known: known, deviceId: "dev", in: store)
        known = try await store.liftExercises(deviceId: "dev")
        XCTAssertEqual(known.count, 1)
        XCTAssertEqual(known.first?.id, "e")
        XCTAssertEqual(known.first?.createdAt, 1)
        XCTAssertEqual(known.first?.primaryMuscle, .lats)
        XCTAssertEqual(known.first?.secondaryMuscles, [])
    }
}
