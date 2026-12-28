import XCTest
@testable import ONIT

/// The Faces feature's pure parts against the web's output (fixtures from ios/scripts/make_fixtures_faces.mjs): "run detection
/// again" (the merge of blurs and the flags), the people (the same person in many blurs), the grouping, the result of following.
/// And the privacy properties: a re-run never drops a hand-placed blur and never turns an "off" blur back on.
final class FacesLogicTests: XCTestCase {
    private func root() throws -> [String: Any] {
        return try TestResources.json("faces_logic") as! [String: Any]
    }

    private func track(_ any: Any?) -> Track {
        let o = any as! [String: Any]
        var t = Track(id: Fixture.i(o["id"]), first: Fixture.i(o["first"]), boxes: Fixture.floats(o["boxes"]), best: Fixture.i(o["best"]))
        t.manual = o["manual"] as! Bool
        if let s = o["scale"] as? NSNumber { t.scale = s.floatValue }
        t.edited = o["edited"] as! Bool
        t.off = o["off"] as! Bool
        if let p = o["person"] as? NSNumber { t.person = p.intValue }
        return t
    }

    private func tracks(_ any: Any?) -> [Track] { return (any as! [Any]).map { track($0) } }

    private func assertSame(_ a: [Track], _ b: [Track], _ what: String, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(a.count, b.count, what, file: file, line: line)
        for (x, y) in zip(a, b) {
            XCTAssertEqual(x.id, y.id, what, file: file, line: line)
            XCTAssertEqual(x.first, y.first, what, file: file, line: line)
            XCTAssertEqual(x.best, y.best, what, file: file, line: line)
            XCTAssertEqual(x.boxes, y.boxes, what, file: file, line: line)
            XCTAssertEqual(x.manual, y.manual, what, file: file, line: line)
            XCTAssertEqual(x.scale, y.scale, what, file: file, line: line)
            XCTAssertEqual(x.edited, y.edited, what, file: file, line: line)
            XCTAssertEqual(x.off, y.off, what, file: file, line: line)
            XCTAssertEqual(x.person, y.person, what, file: file, line: line)
        }
    }

    // MARK: Run detection again

    func testRerunMergeAgainstTheWeb() throws {
        let cases = try root()["rerun"] as! [[String: Any]]
        XCTAssertFalse(cases.isEmpty)
        for (n, c) in cases.enumerated() {
            let mode: FacesRerunMode = (c["mode"] as! String) == "add" ? .add : .replace
            let m = FacesRerun.merge(existing: tracks(c["existing"]), found: tracks(c["found"]), mode: mode, firstId: Fixture.i(c["firstId"]))
            assertSame(m.tracks, tracks(c["tracks"]), "rerun case \(n)")
            XCTAssertEqual(m.added.map { $0.id }, (c["added"] as! [NSNumber]).map { $0.intValue }, "added \(n)")
            XCTAssertEqual(m.removed.map { $0.id }, (c["removed"] as! [NSNumber]).map { $0.intValue }, "removed \(n)")
            var from: [Int: Int] = [:]
            for p in c["from"] as! [[NSNumber]] { from[p[0].intValue] = p[1].intValue }
            XCTAssertEqual(m.from, from, "from \(n)")
        }
    }

    /// PRIVACY. Whatever the new run finds, a re-run keeps every blur the person made or changed exactly as it is (boxes, size,
    /// on or off), and Add keeps every blur there is; a blur turned off is never turned back on, and no blur is ever turned off.
    func testRerunNeverDropsAHandPlacedBlurOrTurnsAnOffBlurOn() throws {
        let cases = try root()["rerun"] as! [[String: Any]]
        for (n, c) in cases.enumerated() {
            let existing = tracks(c["existing"])
            let found = tracks(c["found"])
            for mode in [FacesRerunMode.add, FacesRerunMode.replace] {
                let m = FacesRerun.merge(existing: existing, found: found, mode: mode)
                for e in existing {
                    let kept = m.tracks.first(where: { $0.id == e.id && $0.boxes == e.boxes && $0.first == e.first })
                    if mode == .add || FacesRerun.isEdited(e) {
                        let k = try XCTUnwrap(kept, "case \(n) \(mode): blur \(e.id) is gone")
                        XCTAssertEqual(k.off, e.off, "case \(n): blur \(e.id) changed on/off")
                        XCTAssertEqual(k.scale, e.scale)
                        XCTAssertEqual(k.manual, e.manual)
                        XCTAssertEqual(k.edited, e.edited)
                    }
                }
                // No old blur that stayed is changed: a kept id appears once, with its own boxes.
                XCTAssertEqual(Set(m.tracks.map { $0.id }).count, m.tracks.count, "ids are unique, case \(n)")
                let oldIds = Set(existing.map { $0.id })
                for a in m.added { XCTAssertFalse(oldIds.contains(a.id), "a new blur takes an old id") }
            }
        }
    }

    /// A hand-placed blur survives a Replace even when the new run finds a face on top of it.
    func testReplaceKeepsHandPlacedBlurUnderAFoundFace() {
        var hand = Track(id: 0, first: 0, boxes: [Float](repeating: 0, count: 0), best: 0)
        hand.boxes = (0..<5).flatMap { _ in [Float(0.5), 0.5, 0.25, 0.25] }
        hand.manual = true
        var off = hand
        off.id = 1
        off.manual = false
        off.off = true
        off.boxes = (0..<5).flatMap { _ in [Float(0.2), 0.2, 0.125, 0.125] }
        var auto = hand
        auto.id = 2
        auto.manual = false
        auto.boxes = (0..<5).flatMap { _ in [Float(0.8), 0.8, 0.125, 0.125] }
        var f1 = Track(id: 0, first: 0, boxes: hand.boxes, best: 0)
        f1.person = 4
        let f2 = Track(id: 1, first: 0, boxes: off.boxes, best: 0)
        let m = FacesRerun.merge(existing: [hand, off, auto], found: [f1, f2], mode: .replace)
        XCTAssertTrue(m.tracks.contains(where: { $0.id == 0 && $0.manual }), "hand-placed blur kept")
        let o = m.tracks.first(where: { $0.id == 1 })
        XCTAssertEqual(o?.off, true, "an off blur stays off")
        XCTAssertFalse(m.tracks.contains(where: { $0.id == 2 }), "an untouched automatic blur the run did not find again goes")
        XCTAssertEqual(m.removed.map { $0.id }, [2])
        XCTAssertTrue(m.added.isEmpty, "faces that are mostly a kept blur are not added twice")
    }

    func testFlagsAgainstTheWeb() throws {
        let cases = try root()["flags"] as! [[String: Any]]
        for (n, c) in cases.enumerated() {
            func an(_ mode: String, _ o: [String: Any]) -> Analysis {
                var a = Analysis(times: [], width: 1, height: 1, fps: 30, tracks: [])
                a.mode = mode
                a.lowConfidence = Fixture.i(o["low"])
                let s = Fixture.i(o["sens"])
                a.sensitivity = s == 0 ? nil : s
                a.reduced = (o["reduced"] as! Bool) ? true : nil
                return a
            }
            let old = an(c["oldMode"] as! String, c["old"] as! [String: Any])
            let fresh = an(c["freshMode"] as! String, c["fresh"] as! [String: Any])
            let mode: FacesRerunMode = (c["mode"] as! String) == "add" ? .add : .replace
            let f = FacesRerun.mergeFlags(old: old, fresh: fresh, mode: mode)
            XCTAssertEqual(f.lowConfidence, Fixture.i(c["lowConfidence"]), "case \(n)")
            XCTAssertEqual(f.reduced, c["reduced"] as? Bool, "case \(n)")
            XCTAssertEqual(f.mode.rawValue, c["resultMode"] as? String, "case \(n)")
            XCTAssertEqual(f.sensitivity, Fixture.i(c["sensitivity"]), "case \(n)")
        }
    }

    /// A Fast or Selfie notice never goes away by an Add.
    func testAddNeverHidesAStricterNotice() {
        var old = Analysis(times: [], width: 1, height: 1, fps: 30, tracks: [])
        old.mode = "selfie"
        let fresh = Analysis(times: [], width: 1, height: 1, fps: 30, tracks: [])
        var a = fresh
        FacesRerun.apply(FacesRerun.mergeFlags(old: old, fresh: fresh, mode: .add), to: &a)
        XCTAssertTrue(a.ranSelfie)
        XCTAssertTrue(a.needsFaceCheck)
        var r = fresh
        FacesRerun.apply(FacesRerun.mergeFlags(old: old, fresh: fresh, mode: .replace), to: &r)
        XCTAssertFalse(r.ranSelfie, "Replace takes the new run's own")
    }

    func testResampleAgainstTheWeb() throws {
        let cases = try root()["resample"] as! [[String: Any]]
        for (n, c) in cases.enumerated() {
            let from = Fixture.doubles(c["from"]), to = Fixture.doubles(c["to"])
            let r = FacesRerun.resample(track(c["track"]), from: from, to: to)
            assertSame([r], [track(c["out"])], "resample case \(n)")
            XCTAssertEqual(FacesRerun.sameFrames(from, from.map { $0 + 5e-5 }), c["same"] as? Bool)
            XCTAssertEqual(FacesRerun.sameFrames(from, to), c["notSame"] as? Bool)
        }
    }

    // MARK: People

    private func labels(_ list: [Track]) -> [Int?] { return list.map { $0.person } }

    private func expected(_ any: Any?) -> [Int?]? {
        guard let arr = any as? [[String: Any]] else { return nil }
        return arr.map { ($0["person"] as? NSNumber)?.intValue }
    }

    func testPeopleAgainstTheWeb() throws {
        let cases = try root()["peopleCases"] as! [[String: Any]]
        for (n, c) in cases.enumerated() {
            let ts = tracks(c["tracks"])
            let off = Set(ts.filter { $0.off }.map { $0.id })
            let a = Fixture.i(c["a"]), b = Fixture.i(c["b"])
            let ids = (c["ids"] as! [NSNumber]).map { $0.intValue }
            let groups = (c["groups"] as! [[NSNumber]]).map { $0.map { $0.intValue } }
            let person = Fixture.i(c["person"])
            XCTAssertEqual(labels(FacesReid.normalizePeople(ts)), expected(c["normalize"])!, "normalize \(n)")
            let people = FacesReid.peopleOf(ts)
            let want = c["people"] as! [[String: Any]]
            XCTAssertEqual(people.count, want.count, "people \(n)")
            for (p, w) in zip(people, want) {
                XCTAssertEqual(p.key, Fixture.i(w["key"]), "key \(n)")
                XCTAssertEqual(p.tracks.map { $0.id }, (w["ids"] as! [NSNumber]).map { $0.intValue }, "ids \(n)")
                XCTAssertEqual(p.first, Fixture.i(w["first"]))
                XCTAssertEqual(p.last, Fixture.i(w["last"]))
            }
            XCTAssertEqual(FacesReid.mergePeople(ts, a, b).map { labels($0) }, expected(c["merge"]), "merge \(n)")
            XCTAssertEqual(FacesReid.splitOut(ts, ids).map { labels($0) }, expected(c["splitOut"]), "splitOut \(n)")
            XCTAssertEqual(labels(FacesReid.unmerge(ts, person)), expected(c["unmerge"])!, "unmerge \(n)")
            XCTAssertEqual(labels(FacesReid.assignPeople(ts, groups)), expected(c["assign"])!, "assign \(n)")
            XCTAssertEqual(labels(FacesReid.addPeopleTo(ts, groups, locked: off)), expected(c["addPeopleTo"])!, "addPeopleTo \(n)")
            XCTAssertEqual(labels(FacesReid.addPeopleTo(ts, groups)), expected(c["addPeopleToFree"])!, "addPeopleToFree \(n)")
            XCTAssertEqual(labels(FacesReid.separateOff(ts, ids: Set(ids))), expected(c["separateOff"])!, "separateOff \(n)")
            XCTAssertEqual(FacesReid.nextPerson(ts), Fixture.i(c["next"]), "next \(n)")
        }
    }

    /// Two faces on screen together are never one person, however the labels came to be.
    func testNoPersonHoldsTwoBlursOnScreenTogether() throws {
        let cases = try root()["peopleCases"] as! [[String: Any]]
        for c in cases {
            for p in FacesReid.peopleOf(tracks(c["tracks"])) {
                for (i, x) in p.tracks.enumerated() {
                    for y in p.tracks[(i + 1)...] { XCTAssertFalse(x.first <= y.last && y.first <= x.last) }
                }
            }
        }
    }

    func testMergeRefusedWhenOnScreenTogether() {
        let a = Track(id: 0, first: 0, boxes: [Float](repeating: 0.5, count: 20), best: 0)
        let b = Track(id: 1, first: 3, boxes: [Float](repeating: 0.5, count: 20), best: 3)
        XCTAssertNil(FacesReid.mergePeople([a, b], FacesReid.personOf(a), FacesReid.personOf(b)))
        let c = Track(id: 2, first: 10, boxes: [Float](repeating: 0.5, count: 8), best: 10)
        let merged = FacesReid.mergePeople([a, c], FacesReid.personOf(a), FacesReid.personOf(c))
        XCTAssertNotNil(merged)
        XCTAssertEqual(merged?[0].person, merged?[1].person)
        // Labels only: no blur gains or loses a frame.
        XCTAssertEqual(merged?[0].boxes, a.boxes)
        XCTAssertEqual(merged?[1].boxes, c.boxes)
    }

    func testGroupingAgainstTheSharedVectors() throws {
        let cases = try root()["cluster"] as! [[String: Any]]
        for c in cases {
            let items = (c["items"] as! [[String: Any]]).map { o in
                ReidItem(id: Fixture.i(o["id"]), first: Fixture.i(o["first"]), last: Fixture.i(o["last"]),
                         samples: (o["samples"] as! [[NSNumber]]).map { $0.map { $0.doubleValue } },
                         piece: (o["piece"] as? Bool) ?? false)
            }
            let want = (c["groups"] as! [[NSNumber]]).map { $0.map { $0.intValue } }
            XCTAssertEqual(FacesReid.groupTracks(items), want, c["name"] as? String ?? "")
        }
    }

    // MARK: Following

    func testApplyFollowAgainstTheWeb() throws {
        let cases = try root()["follow"] as! [[String: Any]]
        for (n, c) in cases.enumerated() {
            let res = c["res"] as! [String: Any]
            let r = FollowResult(first: Fixture.i(res["first"]), boxes: Fixture.floats(res["boxes"]))
            let out = FacesFollow.apply(track(c["track"]), from: Fixture.i(c["from"]), res: r, dir: Fixture.i(c["dir"]))
            assertSame([out], [track(c["out"])], "follow case \(n)")
        }
    }

    // MARK: The edit

    func testFacesEditRoundTripAndOldJSON() throws {
        var f = FacesEdit()
        f.blurOn = true
        f.detect = FacesDetectChoice(mode: .fast, sensitivity: 35)
        var t = Track(id: 2, first: 0, boxes: [0.5, 0.5, 0.2, 0.2], best: 0)
        t.person = 7
        f.analysis = Analysis(times: [0], width: 10, height: 20, fps: 30, tracks: [t])
        let back = try JSONDecoder().decode(FacesEdit.self, from: try JSONEncoder().encode(f))
        XCTAssertEqual(back, f)
        XCTAssertEqual(back.detect.mode, .fast)
        XCTAssertEqual(back.detect.sensitivity, 35)
        XCTAssertEqual(back.tracks.first?.person, 7)
        // An edit written before the choice and the person were saved loads with the defaults.
        let old = #"{"blurOn":true,"look":{"mode":"blur","strength":0.6,"padding":1.6}}"#
        let o = try JSONDecoder().decode(FacesEdit.self, from: Data(old.utf8))
        XCTAssertEqual(o.detect, FacesDetectChoice())
        XCTAssertTrue(o.blurOn)
        let oldTrack = #"{"id":1,"first":0,"boxes":[0.5,0.5,0.2,0.2],"best":0,"manual":false,"scale":1,"edited":false,"off":false}"#
        let ot = try JSONDecoder().decode(Track.self, from: Data(oldTrack.utf8))
        XCTAssertNil(ot.person)
        // A stray sensitivity is put on its steps, an unknown mode reads as normal.
        let odd = #"{"detect":{"mode":"warp","sensitivity":47}}"#
        let od = try JSONDecoder().decode(FacesEdit.self, from: Data(odd.utf8))
        XCTAssertEqual(od.detect.mode, .normal)
        XCTAssertEqual(od.detect.sensitivity, 45)
    }

    func testCaveatsAndStrings() {
        var f = FacesEdit()
        f.blurOn = true
        var a = Analysis(times: [0], width: 10, height: 20, fps: 30, tracks: [])
        a.mode = "fast"
        f.analysis = a
        XCTAssertEqual(FacesFeature.caveats(f).map { $0.id }, ["faces-fast"])
        a.mode = "selfie"
        f.analysis = a
        XCTAssertEqual(FacesFeature.caveats(f).map { $0.id }, ["faces-selfie"])
        a.mode = "normal"
        a.lowConfidence = 2
        f.analysis = a
        // A face that was found and is blurred is no reason to check, however weak its detections were.
        XCTAssertTrue(FacesFeature.caveats(f).isEmpty)
        f.blurOn = false
        XCTAssertTrue(FacesFeature.caveats(f).isEmpty)
        XCTAssertEqual(FacesDetectText.summary(FacesDetectChoice(mode: .fast, sensitivity: 40)).contains("40%"), true)
    }

    // MARK: The face in a crop, which crops, a grouping asked for later

    private func reid() throws -> [String: Any] { return try root()["reid"] as! [String: Any] }

    func testConstantsAreTheWebs() throws {
        let c = try reid()["constants"] as! [String: Any]
        XCTAssertEqual(ReidConst.merge, Fixture.d(c["merge"]))
        XCTAssertEqual(ReidConst.link, Fixture.d(c["link"]))
        XCTAssertEqual(ReidConst.minSamples, Fixture.i(c["minSamples"]))
        XCTAssertEqual(ReidConst.maxTracks, Fixture.i(c["maxTracks"]))
        XCTAssertEqual(ReidConst.samples, Fixture.i(c["samples"]))
        XCTAssertEqual(ReidConst.minScore, Fixture.f(c["minScore"]))
        XCTAssertEqual(ReidConst.minFacePx, Fixture.i(c["minFacePx"]))
        XCTAssertEqual(ReidConst.yawMax, Fixture.d(c["yawMax"]))
        XCTAssertEqual(ReidConst.cropPad, Fixture.d(c["cropPad"]))
        XCTAssertEqual(ReidConst.landmarkScore, Fixture.f(c["landmarkScore"]))
        XCTAssertEqual(ReidConst.size, Fixture.i(c["size"]))
        XCTAssertEqual(ReidConst.dim, Fixture.i(c["dim"]))
        XCTAssertEqual(ReidConst.template, Fixture.doubles(c["template"]))
    }

    func testAlignmentAgainstTheWeb() throws {
        for (n, c) in (try reid()["align"] as! [[String: Any]]).enumerated() {
            let kps = Fixture.doubles(c["kps"])
            let got = FacesReid.alignTransform(kps)
            for (a, b) in zip(got, Fixture.doubles(c["out"])) { XCTAssertEqual(a, b, accuracy: 1e-9, "align \(n)") }
            XCTAssertEqual(FacesReid.yawOf(kps), Fixture.d(c["yaw"]), accuracy: 1e-9, "yaw \(n)")
            // The inverse, which draws the crop, takes the transform's result back.
            let m = try XCTUnwrap(ReidPixels.inverse(got))
            for i in 0..<5 {
                let x = got[0] * kps[2 * i] + got[2] * kps[2 * i + 1] + got[4]
                let y = got[1] * kps[2 * i] + got[3] * kps[2 * i + 1] + got[5]
                XCTAssertEqual(m[0] * x + m[2] * y + m[4], kps[2 * i], accuracy: 1e-6)
                XCTAssertEqual(m[1] * x + m[3] * y + m[5], kps[2 * i + 1], accuracy: 1e-6)
            }
        }
        for (n, c) in (try reid()["usable"] as! [[String: Any]]).enumerated() {
            XCTAssertEqual(FacesReid.usable(score: Fixture.f(c["score"]), widthPx: Fixture.d(c["widthPx"]), kps: Fixture.doubles(c["kps"])),
                           c["ok"] as! Bool, "usable \(n)")
        }
    }

    func testPlanOfCropsAgainstTheWeb() throws {
        for (n, c) in (try reid()["picks"] as! [[String: Any]]).enumerated() {
            let ts = tracks(c["tracks"])
            let plan = FacesReid.planOf(ts, dets: Fixture.detMap(c["dets"]), width: Fixture.i(c["width"]), height: Fixture.i(c["height"]))
            let want = (c["plan"] as! [[String: Any]]).map {
                ReidPick(id: Fixture.i($0["id"]), frame: Fixture.i($0["frame"]), box: Fixture.floats($0["box"]))
            }
            XCTAssertEqual(plan, want, "plan \(n)")
            for k in c["keep"] as! [[String: Any]] {
                let t = try XCTUnwrap(ts.first(where: { $0.id == Fixture.i(k["id"]) }))
                XCTAssertEqual(FacesReid.keepPick(t, frame: Fixture.i(k["frame"]), box: Fixture.floats(k["box"])), k["ok"] as! Bool, "keep \(n)")
            }
        }
    }

    func testSettlingAndChangedBlursAgainstTheWeb() throws {
        for (n, c) in (try reid()["settle"] as! [[String: Any]]).enumerated() {
            let sent = tracks(c["sent"]), now = tracks(c["now"])
            let groups = (c["groups"] as! [[NSNumber]]).map { $0.map { $0.intValue } }
            let want = (c["unchanged"] as! [[NSNumber]]).map { $0.map { $0.intValue } }
            XCTAssertEqual(FacesReid.unchangedGroups(groups, sent: sent, now: now), want, "unchanged \(n)")
            let ids = Set((c["ids"] as! [NSNumber]).map { $0.intValue })
            let got = FacesReid.settleAlone(sent, ids)
            let people = (c["settled"] as! [[String: Any]]).map { ($0["person"] as? NSNumber)?.intValue }
            XCTAssertEqual(got.map { $0.person }, people, "settle \(n)")
            // Labels only.
            XCTAssertEqual(got.map { $0.boxes }, sent.map { $0.boxes })
            XCTAssertEqual(got.map { $0.off }, sent.map { $0.off })
        }
    }

}
