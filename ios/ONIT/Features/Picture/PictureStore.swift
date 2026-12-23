// The Picture group's files, in the app's storage (Application Support/Picture): the people masks of a project (one
// binary file per run) and the pictures the user picked (the background picture, the watermark's logo). The logo is
// kept the way the web keeps it (web/src/lib/logostore.ts): shrunk to 512 px, PNG (transparency stays), and the last
// one is remembered for the next time.
import Foundation
import CoreGraphics
import ImageIO
import UniformTypeIdentifiers

/// The people masks of a video: one `w` x `h` mask (0...255, row 0 at the top) per sampled frame, with the frame's time.
final class PictureMasks {
    let w: Int
    let h: Int
    /// Source seconds, ascending.
    let times: [Double]
    private let data: Data
    private let base: Int

    init(w: Int, h: Int, times: [Double], data: Data, base: Int) {
        self.w = w
        self.h = h
        self.times = times
        self.data = data
        self.base = base
    }

    var count: Int { times.count }

    /// The mask nearest to `t` (web maskIndex, by time) in the shot of `t`, or -1 when that shot has none. `cuts`: the
    /// first frame's time of every shot after the first, ascending. A mask is never taken from across a cut.
    func nearest(to t: Double, cuts: [Double] = []) -> Int {
        let f = times
        if f.isEmpty { return -1 }
        var lo = 0, hi = f.count - 1
        while hi - lo > 1 {
            let mid = (lo + hi) >> 1
            if f[mid] <= t { lo = mid } else { hi = mid }
        }
        // (A millisecond of play: the clocks of the frames and of the masks may differ by a rounding.)
        let eps = 1e-3
        let from = cuts.last(where: { $0 <= t + eps }) ?? -Double.infinity
        let to = cuts.first(where: { $0 > t + eps }) ?? Double.infinity
        let inShot = [lo, hi].filter { f[$0] >= from - eps && f[$0] < to - eps }
        return inShot.min(by: { abs(f[$0] - t) < abs(f[$1] - t) }) ?? -1
    }

    /// The times of the edit's cuts (none before the faces were searched).
    static func cutTimes(_ edit: EditModel) -> [Double] {
        guard let a = edit.faces.analysis else { return [] }
        return a.cuts.compactMap { $0 >= 0 && $0 < a.times.count ? a.times[$0] : nil }
    }

    /// Mask `k`'s w * h bytes.
    func mask(_ k: Int) -> Data {
        let n = w * h
        let start = base + k * n
        return data.subdata(in: start..<(start + n))
    }
}

enum PictureMaskStore {
    private static let magic: [UInt8] = [0x4F, 0x4E, 0x50, 0x4D]   // "ONPM"
    private static let headerSize = 20
    private static let lock = NSLock()
    private static var cache: [String: PictureMasks] = [:]
    /// Exports that are running, and mask files that were dropped meanwhile: they are deleted when the last export ends
    /// (an export also holds the masks it started with in memory, `RenderResources`; this keeps the file too).
    private static var runningExports = 0
    private static var deferredRemovals: [String] = []

    static var dir: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let d = base.appendingPathComponent("Picture", isDirectory: true).appendingPathComponent("Masks", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    static func url(_ key: String) -> URL {
        // A key is a UUID string; anything else is not trusted as a path.
        let safe = key.filter { $0.isLetter || $0.isNumber || $0 == "-" }
        return dir.appendingPathComponent(safe + ".masks")
    }

    private static func put32(_ d: inout Data, _ v: UInt32) {
        var x = v.littleEndian
        withUnsafeBytes(of: &x) { d.append(contentsOf: $0) }
    }

    private static func get32(_ d: Data, _ at: Int) -> UInt32 {
        var v: UInt32 = 0
        _ = withUnsafeMutableBytes(of: &v) { d.copyBytes(to: $0, from: at..<(at + 4)) }
        return UInt32(littleEndian: v)
    }

    /// Writes a run's masks and returns its key.
    static func write(w: Int, h: Int, times: [Double], masks: [[UInt8]]) throws -> String {
        precondition(times.count == masks.count)
        var d = Data(magic)
        put32(&d, 1)
        put32(&d, UInt32(w))
        put32(&d, UInt32(h))
        put32(&d, UInt32(times.count))
        for t in times {
            var bits = t.bitPattern.littleEndian
            withUnsafeBytes(of: &bits) { d.append(contentsOf: $0) }
        }
        for m in masks { d.append(contentsOf: m) }
        let key = UUID().uuidString
        try d.write(to: url(key), options: .atomic)
        return key
    }

    /// The masks of `key`, or nil when the file is missing or damaged (the gate treats that as "not ready").
    static func load(_ key: String) -> PictureMasks? {
        lock.lock()
        if let hit = cache[key] { lock.unlock(); return hit }
        lock.unlock()
        guard let d = try? Data(contentsOf: url(key), options: .mappedIfSafe), d.count >= headerSize,
              Array(d.prefix(4)) == magic, get32(d, 4) == 1 else { return nil }
        let w = Int(get32(d, 8)), h = Int(get32(d, 12)), n = Int(get32(d, 16))
        guard w > 0, h > 0, n > 0, w <= 4096, h <= 4096, n <= 100_000 else { return nil }
        let base = headerSize + 8 * n
        guard d.count == base + n * w * h else { return nil }
        var times = [Double](repeating: 0, count: n)
        for i in 0..<n {
            var bits: UInt64 = 0
            _ = withUnsafeMutableBytes(of: &bits) { d.copyBytes(to: $0, from: (headerSize + 8 * i)..<(headerSize + 8 * i + 8)) }
            times[i] = Double(bitPattern: UInt64(littleEndian: bits))
        }
        let m = PictureMasks(w: w, h: h, times: times, data: d, base: base)
        lock.lock()
        if cache.count > 3 { cache.removeAll() }
        cache[key] = m
        lock.unlock()
        return m
    }

    static func remove(_ key: String) {
        lock.lock()
        if runningExports > 0 {
            deferredRemovals.append(key)
            lock.unlock()
            return
        }
        cache[key] = nil
        lock.unlock()
        try? FileManager.default.removeItem(at: url(key))
    }

    /// An export starts / ends: files dropped while any runs are deleted when the last one ends.
    static func beginExport() {
        lock.lock()
        runningExports += 1
        lock.unlock()
    }

    static func endExport() {
        lock.lock()
        runningExports = max(0, runningExports - 1)
        var due: [String] = []
        if runningExports == 0 {
            due = deferredRemovals
            deferredRemovals = []
            for k in due { cache[k] = nil }
        }
        lock.unlock()
        for k in due { try? FileManager.default.removeItem(at: url(k)) }
    }

    /// At launch: mask files no project refers to (a run replaced while an export held it, a project that was removed) go.
    static func sweep(keeping keys: Set<String>) {
        let files = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []
        for f in files where f.pathExtension == "masks" {
            if !keys.contains(f.deletingPathExtension().lastPathComponent) { try? FileManager.default.removeItem(at: f) }
        }
    }

    /// The people background has its masks (the file is there and whole).
    static func ready(_ edit: EditModel) -> Bool {
        guard let key = edit.picture?.maskKey else { return false }
        return load(key) != nil
    }
}

/// What goes when a project is deleted: its people masks and the pictures it picked (unless another project uses them).
enum PictureCleanup {
    static func projectDeleted(_ edit: EditModel, others: [EditModel]) {
        if let key = edit.picture?.maskKey, !others.contains(where: { $0.picture?.maskKey == key }) {
            PictureMaskStore.remove(key)
        }
        var names: [String] = []
        if let n = edit.picture?.background.image { names.append(n) }
        if let n = edit.picture?.watermark.image, n != PictureStore.lastLogo { names.append(n) }
        for n in names where !others.contains(where: { $0.picture?.background.image == n || $0.picture?.watermark.image == n }) {
            PictureStore.remove(n)
        }
    }
}

/// The user's pictures: a background picture and a logo.
enum PictureStore {
    static func remove(_ name: String) {
        try? FileManager.default.removeItem(at: url(name))
    }

    static var dir: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let d = base.appendingPathComponent("Picture", isDirectory: true).appendingPathComponent("Images", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    static func url(_ name: String) -> URL {
        dir.appendingPathComponent(name.filter { $0.isLetter || $0.isNumber || $0 == "-" || $0 == "." })
    }

    private static let lastLogoKey = "picture.lastLogo"

    /// The logo used last (a file name), when its file is still there.
    static var lastLogo: String? {
        get {
            guard let n = UserDefaults.standard.string(forKey: lastLogoKey),
                  FileManager.default.fileExists(atPath: url(n).path) else { return nil }
            return n
        }
        set { UserDefaults.standard.set(newValue, forKey: lastLogoKey) }
    }

    /// A picked picture, upright, no bigger than `maxSide` (never enlarged), saved as JPEG (a background picture) or
    /// PNG (a logo: transparency stays). Returns the new file's name, or nil when it is not a picture.
    static func importImage(data: Data, maxSide: Int, png: Bool) -> String? {
        guard let src = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        var side = maxSide
        if let props = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as? [CFString: Any],
           let pw = props[kCGImagePropertyPixelWidth] as? Int, let ph = props[kCGImagePropertyPixelHeight] as? Int {
            side = min(maxSide, max(pw, ph))
        }
        let opts: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: max(1, side),
        ]
        guard let cg = CGImageSourceCreateThumbnailAtIndex(src, 0, opts as CFDictionary) else { return nil }
        let name = UUID().uuidString + (png ? ".png" : ".jpg")
        let type = (png ? UTType.png : UTType.jpeg).identifier as CFString
        guard let dest = CGImageDestinationCreateWithURL(url(name) as CFURL, type, 1, nil) else { return nil }
        let props: [CFString: Any] = png ? [:] : [kCGImageDestinationLossyCompressionQuality: 0.9]
        CGImageDestinationAddImage(dest, cg, props as CFDictionary)
        guard CGImageDestinationFinalize(dest) else { return nil }
        return name
    }

    /// A background picture (at most 1920 px, as the web and the app).
    static func importBackground(data: Data) -> String? { importImage(data: data, maxSide: 1920, png: false) }

    /// A logo (at most 512 px, as the web's logostore); it becomes the remembered one.
    static func importLogo(data: Data) -> String? {
        let n = importImage(data: data, maxSide: 512, png: true)
        if let n = n { lastLogo = n }
        return n
    }

    private static let cacheLock = NSLock()
    private static var imageCache: [String: CGImage] = [:]

    /// The decoded picture (kept in memory: the render threads ask for it every frame).
    static func cgImage(_ name: String) -> CGImage? {
        cacheLock.lock()
        if let hit = imageCache[name] { cacheLock.unlock(); return hit }
        cacheLock.unlock()
        guard let src = CGImageSourceCreateWithURL(url(name) as CFURL, nil),
              let img = CGImageSourceCreateImageAtIndex(src, 0, nil) else { return nil }
        cacheLock.lock()
        if imageCache.count > 6 { imageCache.removeAll() }
        imageCache[name] = img
        cacheLock.unlock()
        return img
    }
}
