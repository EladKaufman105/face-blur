// The batch's data: one record per run (the videos, their status, the template), saved to disk after every change so a
// run the system ended can be picked up again, and the pure gate that decides whether a video may be exported.
// web/src/lib/batch.ts, docs/specs/templates-and-batch.md.
import Foundation

/// The most videos one batch takes (the web's limit).
let batchMaxVideos = 10

enum BatchItemStatus: String, Codable, Equatable {
    case waiting
    case importing
    /// The template's steps are running (faces, subtitles ...).
    case working
    case exporting
    case saved
    /// A step did not finish. Nothing was exported.
    case failed
    /// Face blur was wanted and no face was found, and nothing else changes the video: nothing was exported (the web's "nofaces").
    case noFaces
    /// The person skipped it, or cancelled the batch before its turn.
    case skipped
    /// The app was left (iOS stops it) while this video was being made: nothing was exported; it starts again from the start.
    case interrupted

    var isFinished: Bool {
        switch self {
        case .saved, .failed, .noFaces, .skipped: return true
        case .waiting, .importing, .working, .exporting, .interrupted: return false
        }
    }

    var isBusy: Bool { return self == .importing || self == .working || self == .exporting }
}

struct BatchItem: Codable, Equatable, Identifiable {
    var id: UUID
    var name: String
    /// The picked video, in the batch's own folder until it becomes a project.
    var tempFile: String?
    var projectID: UUID?
    var status: BatchItemStatus = .waiting
    /// What step it is in now (not saved).
    var phase: String? = nil
    var duration: Double = 0
    /// Things to know that did not stop the video being saved.
    var notes: [String] = []
    /// Why it was not saved.
    var failures: [String] = []
    /// The faces were not found clearly (low confidence, fast or selfie run): the person should look.
    var faceCheck = false
    /// How the face detection went: its speed and the phone's heat (Android `analysisInfo`).
    var analysisInfo: String? = nil

    enum CodingKeys: String, CodingKey {
        case id, name, tempFile, projectID, status, duration, notes, failures, faceCheck, analysisInfo
    }

    init(id: UUID = UUID(), name: String, tempFile: String?, duration: Double = 0) {
        self.id = id
        self.name = name
        self.tempFile = tempFile
        self.duration = duration
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(UUID.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        tempFile = try c.decodeIfPresent(String.self, forKey: .tempFile)
        projectID = try c.decodeIfPresent(UUID.self, forKey: .projectID)
        status = try c.decodeIfPresent(BatchItemStatus.self, forKey: .status) ?? .waiting
        duration = try c.decodeIfPresent(Double.self, forKey: .duration) ?? 0
        notes = try c.decodeIfPresent([String].self, forKey: .notes) ?? []
        failures = try c.decodeIfPresent([String].self, forKey: .failures) ?? []
        faceCheck = try c.decodeIfPresent(Bool.self, forKey: .faceCheck) ?? false
        analysisInfo = try c.decodeIfPresent(String.self, forKey: .analysisInfo)
    }

    /// The end review flags it (web `needsCheck`).
    var needsCheck: Bool {
        return status == .failed || status == .noFaces || status == .interrupted || !notes.isEmpty || faceCheck
    }
}

struct BatchRecord: Codable, Equatable, Identifiable {
    var id: UUID
    var name: String
    var at: Date
    var templateName: String
    /// The template as the shared JSON (TemplateCodec), so a run can go on after the app was ended.
    var templateJSON: String
    var items: [BatchItem]
    /// Every video is done (or skipped): the review is what is left.
    var finished = false
    var cancelled = false

    var folder: ProjectBatch { return ProjectBatch(id: id, name: name, at: at) }

    var template: Template? { return TemplateCodec.decode(templateJSON) }

    var savedCount: Int { return items.filter { $0.status == .saved }.count }
    var doneCount: Int { return items.filter { $0.status.isFinished }.count }
    var checkCount: Int { return items.filter { $0.needsCheck }.count }
    var hasUnfinished: Bool { return items.contains { !$0.status.isFinished } }
}

// MARK: The gate

/// The pure decision "may this video be exported": the protective steps the template asks for must be IN the edit,
/// finished. Fail closed: any gap is a reason not to export (the web's `processVideo` failures).
enum BatchGate {
    /// What is missing, as short texts for the video's row. Empty: every protective step is in the edit.
    static func missingProtection(settings s: TemplateSettings, edit: EditModel) -> [String] {
        var out: [String] = []
        if !s.blurOff && !edit.faces.blurActive {
            out.append(L.s("הפנים לא מטושטשות"))
        }
        if s.voice != .none && edit.soundValue.voice != s.voice {
            out.append(L.s("שינוי הקול לא הוחל"))
        }
        if s.needsPeople && !PictureMaskStore.ready(edit) {
            out.append(L.s("הרקע של האנשים לא מוכן: אי אפשר לייצא"))
        }
        return out
    }

    /// May the video be exported, given what the steps said and the edit's state.
    static func mayExport(failures: [String], cancelled: Bool, settings: TemplateSettings, edit: EditModel) -> Bool {
        return failures.isEmpty && !cancelled && missingProtection(settings: settings, edit: edit).isEmpty
    }

    /// The face-blur video found no face and nothing else changes it: nothing is exported (the web's "nofaces").
    static func isNoFacesOnly(settings s: TemplateSettings, noFaces: Bool) -> Bool {
        return noFaces && !s.blurOff && !s.worthSaving
    }
}

// MARK: Files

enum BatchFiles {
    static var root: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let d = base.appendingPathComponent("Batches", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    static func dir(_ id: UUID) -> URL {
        let d = root.appendingPathComponent(id.uuidString, isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    static func recordURL(_ id: UUID) -> URL { return dir(id).appendingPathComponent("batch.json") }

    static func save(_ r: BatchRecord) {
        let enc = JSONEncoder()
        enc.dateEncodingStrategy = .iso8601
        if let d = try? enc.encode(r) { try? d.write(to: recordURL(r.id), options: .atomic) }
    }

    static func load(_ id: UUID) -> BatchRecord? {
        guard let d = try? Data(contentsOf: recordURL(id)) else { return nil }
        let dec = JSONDecoder()
        dec.dateDecodingStrategy = .iso8601
        return try? dec.decode(BatchRecord.self, from: d)
    }

    static func loadAll() -> [BatchRecord] {
        let dirs = (try? FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)) ?? []
        return dirs.compactMap { u in UUID(uuidString: u.lastPathComponent).flatMap { load($0) } }
    }

    static func remove(_ id: UUID) {
        try? FileManager.default.removeItem(at: dir(id))
    }
}
