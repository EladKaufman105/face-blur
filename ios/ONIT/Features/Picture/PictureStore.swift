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

    /// The mask nearest to `t` (web maskIndex, by time), or -1 when there is none.
    func nearest(to t: Double) -> Int {
        let f = times
        if f.isEmpty { return -1 }
        var lo = 0, hi = f.count - 1
        while hi - lo > 1 {
            let mid = (lo + hi) >> 1
            if f[mid] <= t { lo = mid } else { hi = mid }
        }
        return abs(f[hi] - t) < abs(f[lo] - t) ? hi : lo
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
        cache[key] = nil
        lock.unlock()
        try? FileManager.default.removeItem(at: url(key))
    }

    /// The people background has its masks (the file is there and whole).
    static func ready(_ edit: EditModel) -> Bool {
        guard let key = edit.picture?.maskKey else { return false }
        return load(key) != nil
    }
}

/// The user's pictures: a background picture and a logo.
enum PictureStore {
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
