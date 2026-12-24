import Foundation
import AVFoundation
import UIKit

enum ExportResolution: String, Codable, CaseIterable, Identifiable {
    case original, p2160, p1440, p1080, p720, p480
    var id: String { rawValue }

    /// The cap on the picture's short side; 0: as it is.
    var shortSide: Int {
        switch self {
        case .original: return 0
        case .p2160: return 2160
        case .p1440: return 1440
        case .p1080: return 1080
        case .p720: return 720
        case .p480: return 480
        }
    }

    /// The sizes offered for a source: the ones clearly below its own (Android `resolutionChoices`).
    static func choices(short: Int) -> [ExportResolution] {
        allCases.filter { $0 != .original && $0.shortSide < short - 8 }
    }
}

enum ExportCodec: String, Codable, CaseIterable, Identifiable {
    case same, h264, hevc
    var id: String { rawValue }
}

struct ExportPrefs: Codable, Equatable {
    var resolution: ExportResolution = .original
    var codec: ExportCodec = .same
    /// Android `ExportOptions.quality`.
    var quality: ExportQuality = .original
    /// Also save the subtitles as .srt files (a template's or a batch's choice; the editor's own export never does).
    var saveSrt = false
    /// Frames a second, 0: the source's own (Android `ExportOptions.fps`).
    var fps = 0
    /// Subtitles are drawn into the exported video ("לצרוב בסרטון").
    var burnSubs = true

    init() {}

    enum CodingKeys: String, CodingKey { case resolution, codec, quality, saveSrt, fps, burnSubs }

    /// Projects saved before a key existed take its default.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        resolution = try c.decodeIfPresent(ExportResolution.self, forKey: .resolution) ?? .original
        codec = try c.decodeIfPresent(ExportCodec.self, forKey: .codec) ?? .same
        quality = try c.decodeIfPresent(ExportQuality.self, forKey: .quality) ?? .original
        saveSrt = try c.decodeIfPresent(Bool.self, forKey: .saveSrt) ?? false
        fps = max(0, try c.decodeIfPresent(Int.self, forKey: .fps) ?? 0)
        burnSubs = try c.decodeIfPresent(Bool.self, forKey: .burnSubs) ?? true
    }

    /// Frame rates offered for a source (Android `fpsChoices`): all below its own.
    static func fpsChoices(source: Double) -> [Int] {
        [60, 50, 30, 25, 24].filter { Double($0) < source - 0.5 }
    }
}

/// The folder a batch's results are shown in (Projects). Old project files have none.
struct ProjectBatch: Codable, Equatable, Hashable {
    var id: UUID
    var name: String
    var at: Date
}

/// One project: a video copied into the app, and the user's edits (`edit`, one value: see Edit/EditModel.swift).
/// Old files (before the edit model) have `analysis` and `look` at the top level: they are migrated on reading
/// into `edit.faces`, with blur on (the user had asked for faces to be found), so an old project whose analysis
/// never finished opens as pending and is not exported un-blurred.
struct Project: Codable, Identifiable, Equatable {
    var id: UUID
    var name: String
    var created: Date
    var modified: Date
    /// File name of the video inside the project's folder.
    var videoFile: String
    /// Seconds.
    var duration: Double
    /// Upright (display) size in pixels, from the file (the analysis has its own).
    var width: Int
    var height: Int
    var edit: EditModel
    var export: ExportPrefs
    /// The batch ("Several videos") this project is a result of, nil for a project of its own (Features/Batch).
    var batch: ProjectBatch?

    init(id: UUID, name: String, created: Date, modified: Date, videoFile: String, duration: Double,
         width: Int, height: Int, edit: EditModel, export: ExportPrefs) {
        self.id = id
        self.name = name
        self.created = created
        self.modified = modified
        self.videoFile = videoFile
        self.duration = duration
        self.width = width
        self.height = height
        self.edit = edit
        self.export = export
    }

    enum CodingKeys: String, CodingKey {
        case id, name, created, modified, videoFile, duration, width, height, edit, export, batch
    }

    /// Keys of the format before the edit model.
    private enum LegacyKeys: String, CodingKey {
        case analysis, look
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(UUID.self, forKey: .id)
        videoFile = try c.decode(String.self, forKey: .videoFile)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        let made = try c.decodeIfPresent(Date.self, forKey: .created) ?? Date()
        created = made
        modified = try c.decodeIfPresent(Date.self, forKey: .modified) ?? made
        duration = try c.decodeIfPresent(Double.self, forKey: .duration) ?? 0
        width = try c.decodeIfPresent(Int.self, forKey: .width) ?? 0
        height = try c.decodeIfPresent(Int.self, forKey: .height) ?? 0
        export = try c.decodeIfPresent(ExportPrefs.self, forKey: .export) ?? ExportPrefs()
        batch = try c.decodeIfPresent(ProjectBatch.self, forKey: .batch)
        if let e = try c.decodeIfPresent(EditModel.self, forKey: .edit) {
            edit = e
        } else {
            let old = try decoder.container(keyedBy: LegacyKeys.self)
            let analysis = try old.decodeIfPresent(Analysis.self, forKey: .analysis)
            let look = try old.decodeIfPresent(Look.self, forKey: .look) ?? Look.default
            var m = EditModel()
            m.faces = FacesEdit(blurOn: true, analysis: analysis, look: look)
            edit = m
        }
    }

    /// Blurs that will be drawn (tracks the user did not turn off).
    var blurCount: Int { edit.faces.enabledCount }
}

enum ProjectStoreError: Error {
    case unreadableVideo
    case writeFailed
}

/// The projects on disk: Application Support/Projects/<uuid>/ with project.json, the video and thumb.jpg.
final class ProjectStore: ObservableObject {
    @Published private(set) var projects: [Project] = []
    @Published private(set) var loaded = false
    /// A project could not be written to disk: the app says so (RootView). The change stays in memory and is written
    /// again with the next save or flush.
    @Published var saveFailed = false

    private let root: URL
    private let ioQueue = DispatchQueue(label: "onit.projects.io", qos: .utility)
    private var pending: [UUID: DispatchWorkItem] = [:]
    private var latest: [UUID: Project] = [:]
    /// Projects whose newest change is not known to be on disk (waiting, being written, or failed).
    private var unsaved: Set<UUID> = []
    /// Counts each project's saves: only the newest one's result counts.
    private var saveNumber: [UUID: Int] = [:]
    /// The failure was already told; reset by the next save that works.
    private var toldFailure = false

    init() {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        root = base.appendingPathComponent("Projects", isDirectory: true)
        #if DEBUG
        if DemoLaunch.reset { try? FileManager.default.removeItem(at: root) }
        #endif
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        loadAll()
    }

    // MARK: Paths

    func folder(_ id: UUID) -> URL {
        root.appendingPathComponent(id.uuidString, isDirectory: true)
    }

    func videoURL(_ project: Project) -> URL {
        folder(project.id).appendingPathComponent(project.videoFile)
    }

    func thumbURL(_ id: UUID) -> URL {
        folder(id).appendingPathComponent("thumb.jpg")
    }

    func project(_ id: UUID) -> Project? {
        projects.first(where: { $0.id == id })
    }

    // MARK: Loading

    private func loadAll() {
        let rootURL = root
        ioQueue.async { [weak self] in
            var found: [Project] = []
            let dec = JSONDecoder()
            dec.dateDecodingStrategy = .iso8601
            let dirs = (try? FileManager.default.contentsOfDirectory(at: rootURL, includingPropertiesForKeys: nil)) ?? []
            for dir in dirs {
                let file = dir.appendingPathComponent("project.json")
                guard let data = try? Data(contentsOf: file),
                      let p = try? dec.decode(Project.self, from: data) else { continue }
                found.append(p)
            }
            found.sort { $0.modified > $1.modified }
            DispatchQueue.main.async {
                guard let self = self else { return }
                // Keep anything created while loading.
                let known = Set(self.projects.map { $0.id })
                self.projects = self.projects + found.filter { !known.contains($0.id) }
                self.projects.sort { $0.modified > $1.modified }
                self.loaded = true
                // Mask files that no project refers to are left over from a run that was replaced or a project that went.
                let keep = Set(self.projects.compactMap { $0.edit.picture?.maskKey })
                DispatchQueue.global(qos: .utility).async { PictureMaskStore.sweep(keeping: keep) }
            }
        }
    }

    // MARK: Import

    /// Moves (or copies) a video into a new project and makes its thumbnail. The file at `url` is
    /// consumed when it is in the temp folder. The file and AVFoundation work runs off the main
    /// thread; `projects` is only changed here, on the main actor.
    @MainActor
    func importVideo(from url: URL, name: String, look: Look = Look.default) async throws -> Project {
        let id = UUID()
        let dir = folder(id)
        let project = try await Task.detached(priority: .userInitiated) { () -> Project in
            try await ProjectStore.importFiles(id: id, dir: dir, from: url, name: name, look: look)
        }.value
        projects.insert(project, at: 0)
        return project
    }

    /// The disk side of an import. Touches no store state.
    private static func importFiles(id: UUID, dir: URL, from url: URL, name: String, look: Look) async throws -> Project {
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var ext = url.pathExtension.lowercased()
        if ext.isEmpty { ext = "mov" }
        let fileName = "video." + ext
        let dest = dir.appendingPathComponent(fileName)
        var moved = false
        do {
            if FileManager.default.fileExists(atPath: dest.path) { try FileManager.default.removeItem(at: dest) }
            do {
                try FileManager.default.moveItem(at: url, to: dest)
                moved = true
            } catch {
                try FileManager.default.copyItem(at: url, to: dest)
            }
            let info = try await ProjectStore.readInfo(dest)
            await ProjectStore.writeThumb(video: dest, to: dir.appendingPathComponent("thumb.jpg"))
            let now = Date()
            var edit = EditModel()
            edit.faces.look = look
            let project = Project(id: id, name: name, created: now, modified: now, videoFile: fileName,
                                  duration: info.duration, width: info.width, height: info.height,
                                  edit: edit, export: ExportPrefs())
            try ProjectStore.write(project, to: dir.appendingPathComponent("project.json"))
            return project
        } catch {
            // A moved file is the caller's only copy (a batch tries it again): put it back.
            if moved { try? FileManager.default.moveItem(at: dest, to: url) }
            try? FileManager.default.removeItem(at: dir)
            throw error
        }
    }

    private static func readInfo(_ url: URL) async throws -> (duration: Double, width: Int, height: Int) {
        let asset = AVURLAsset(url: url)
        let tracks = try await asset.loadTracks(withMediaType: .video)
        guard let track = tracks.first else { throw ProjectStoreError.unreadableVideo }
        let duration = try await asset.load(.duration)
        let size = try await track.load(.naturalSize)
        let transform = try await track.load(.preferredTransform)
        let r = CGRect(origin: .zero, size: size).applying(transform)
        let secs = CMTimeGetSeconds(duration)
        return (secs.isFinite ? secs : 0, Int(abs(r.width).rounded()), Int(abs(r.height).rounded()))
    }

    private static func writeThumb(video: URL, to dest: URL) async {
        let asset = AVURLAsset(url: video)
        let gen = AVAssetImageGenerator(asset: asset)
        gen.appliesPreferredTrackTransform = true
        gen.maximumSize = CGSize(width: 720, height: 720)
        gen.requestedTimeToleranceBefore = .positiveInfinity
        gen.requestedTimeToleranceAfter = .positiveInfinity
        do {
            let cg = try gen.copyCGImage(at: .zero, actualTime: nil)
            if let data = UIImage(cgImage: cg).jpegData(compressionQuality: 0.8) {
                try data.write(to: dest, options: .atomic)
            }
        } catch {
            // A project without a thumbnail still works.
        }
    }

    // MARK: Editing

    /// Applies a change, bumps `modified` and saves soon (about half a second later, off the main thread).
    func update(_ id: UUID, bumpModified: Bool = true, _ change: (inout Project) -> Void) {
        guard let i = projects.firstIndex(where: { $0.id == id }) else { return }
        var p = projects[i]
        change(&p)
        if bumpModified { p.modified = Date() }
        projects[i] = p
        scheduleSave(p)
    }

    /// Writes the project's file now (not half a second later). For changes that must be on disk before
    /// something else starts: the pending mark before a detection.
    func saveNow(_ id: UUID) {
        guard let p = project(id) else { return }
        pending[id]?.cancel()
        let number = nextSave(id)
        latest[id] = p
        unsaved.insert(id)
        let url = folder(id).appendingPathComponent("project.json")
        // Synchronous: the pending face-blur mark must be on disk before the detection starts (a kill during it leaves the
        // mark). Runs behind any earlier write on the same serial queue, so an older save never lands after this one.
        let ok = ioQueue.sync { ProjectStore.tryWrite(p, to: url) }
        finishedSave(id, number: number, ok: ok)
    }

    func rename(_ id: UUID, to name: String) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        update(id) { $0.name = trimmed }
    }

    func delete(_ id: UUID) {
        guard let gone = projects.first(where: { $0.id == id }) else { return }
        forget(id)
        projects.removeAll { $0.id == id }
        removeFiles(gone)
    }

    // MARK: Delete with an undo

    /// Deleted on the home screen and not gone yet: the files stay until `commitDeletes`.
    private var hidden: [UUID: Project] = [:]

    /// Takes a project off the list; `restore` brings it back, `commitDeletes` removes its files. (A project
    /// hidden when the app is ended is there again the next time.)
    func hide(_ id: UUID) {
        guard let p = project(id) else { return }
        // What is not on disk yet is written first: a restored project is the one that was there.
        if unsaved.contains(id) { saveNow(id) }
        hidden[id] = p
        projects.removeAll { $0.id == id }
    }

    func restore(_ id: UUID) {
        guard let p = hidden.removeValue(forKey: id) else { return }
        projects.append(p)
        projects.sort { $0.modified > $1.modified }
    }

    /// Whether a deleted project can still be brought back (the "Undo" shows only then).
    func canRestore(_ id: UUID) -> Bool { hidden[id] != nil }

    func commitDeletes() {
        if !hidden.isEmpty { objectWillChange.send() }
        let gone = Array(hidden.values)
        hidden = [:]
        for p in gone {
            forget(p.id)
            removeFiles(p)
        }
    }

    /// No save of this project may land after it is removed.
    private func forget(_ id: UUID) {
        pending[id]?.cancel()
        pending[id] = nil
        latest[id] = nil
        unsaved.remove(id)
        _ = nextSave(id)
    }

    private func removeFiles(_ gone: Project) {
        // (A hidden project's edit still counts: its mask file must not be swept while it can come back.)
        PictureCleanup.projectDeleted(gone.edit, others: (projects + Array(hidden.values)).map { $0.edit })
        SteadyStore.shared.remove(key: SteadyEngine.storeKey(gone.id))
        let dir = folder(gone.id)
        ioQueue.async {
            try? FileManager.default.removeItem(at: dir)
        }
    }

    // MARK: Saving

    private func scheduleSave(_ p: Project) {
        latest[p.id] = p
        unsaved.insert(p.id)
        pending[p.id]?.cancel()
        let id = p.id
        let number = nextSave(id)
        let url = folder(id).appendingPathComponent("project.json")
        let work = DispatchWorkItem { [weak self] in
            // Runs on the io queue; `p` is a value copy.
            let ok = ProjectStore.tryWrite(p, to: url)
            DispatchQueue.main.async { self?.finishedSave(id, number: number, ok: ok) }
        }
        pending[id] = work
        ioQueue.asyncAfter(deadline: .now() + 0.5, execute: work)
    }

    private func nextSave(_ id: UUID) -> Int {
        let n = (saveNumber[id] ?? 0) + 1
        saveNumber[id] = n
        return n
    }

    /// Main thread. A save that a newer one replaced says nothing: the newer one is still waiting or reports itself.
    private func finishedSave(_ id: UUID, number: Int, ok: Bool) {
        guard saveNumber[id] == number else { return }
        pending[id] = nil
        if ok {
            unsaved.remove(id)
            latest[id] = nil
            toldFailure = false
        } else if !toldFailure {
            toldFailure = true
            saveFailed = true
        }
    }

    /// Saves everything not on disk yet, now (when the app leaves the foreground), and asks for the time to do it.
    func flushPendingSaves() {
        let waiting = unsaved.compactMap { id -> Project? in
            guard projects.contains(where: { $0.id == id }) else { return nil }
            return latest[id]
        }
        guard !waiting.isEmpty else { return }
        // Every caller is on the main thread.
        let assertion = Thread.isMainThread ? MainActor.assumeIsolated { SaveAssertion() } : nil
        for p in waiting {
            let id = p.id
            pending[id]?.cancel()
            pending[id] = nil
            let number = nextSave(id)
            let url = folder(id).appendingPathComponent("project.json")
            ioQueue.async { [weak self] in
                let ok = ProjectStore.tryWrite(p, to: url)
                DispatchQueue.main.async { self?.finishedSave(id, number: number, ok: ok) }
            }
        }
        ioQueue.async {
            DispatchQueue.main.async { assertion?.end() }
        }
    }

    private static func tryWrite(_ p: Project, to url: URL) -> Bool {
        do {
            try write(p, to: url)
            return true
        } catch {
            NSLog("ONIT: a project could not be saved: %@", String(describing: error))
            return false
        }
    }

    private static func write(_ p: Project, to url: URL) throws {
        let enc = JSONEncoder()
        enc.dateEncodingStrategy = .iso8601
        let data = try enc.encode(p)
        try data.write(to: url, options: .atomic)
    }
}

/// A background task assertion held while the projects are written (the app may be suspended right after it leaves).
@MainActor
private final class SaveAssertion {
    private var id = UIBackgroundTaskIdentifier.invalid

    init() {
        id = UIApplication.shared.beginBackgroundTask(withName: "onit.save") { [weak self] in self?.end() }
    }

    func end() {
        guard id != .invalid else { return }
        UIApplication.shared.endBackgroundTask(id)
        id = .invalid
    }
}
