import Foundation

/// Removes the QuickTime user data (`udta` boxes: make, model, software, location) from a finished MP4 / MOV / M4A.
/// AVAssetExportSession's sharing filter takes the location out but leaves the device's make, model and software in.
/// Every `udta` box of the file, of its `moov` and of its tracks becomes a `free` box of the same size with its bytes
/// zeroed, so nothing else in the file moves. The export's check (`ExportModel.privacyViolations`) runs after it and
/// still fails closed.
enum ExportScrub {
    enum Failure: Error { case malformed }

    /// The number of boxes cleared. Throws when the file can't be read as boxes (the caller then does not keep it).
    @discardableResult
    static func removeUserData(in url: URL) throws -> Int {
        let handle = try FileHandle(forUpdating: url)
        defer { try? handle.close() }
        let size = try handle.seekToEnd()
        var cleared = 0
        try walk(handle, from: 0, to: size, depth: 0, cleared: &cleared)
        try handle.synchronize()
        return cleared
    }

    private static let containers: Set<String> = ["moov", "trak"]

    private static func walk(_ h: FileHandle, from start: UInt64, to end: UInt64, depth: Int, cleared: inout Int) throws {
        var at = start
        while at + 8 <= end {
            try h.seek(toOffset: at)
            guard let read = try h.read(upToCount: 8), read.count == 8 else { throw Failure.malformed }
            let head = [UInt8](read)
            var length = UInt64(head[0]) << 24 | UInt64(head[1]) << 16 | UInt64(head[2]) << 8 | UInt64(head[3])
            let type = String(bytes: head[4..<8], encoding: .isoLatin1) ?? ""
            var header: UInt64 = 8
            if length == 1 {
                guard let big = try h.read(upToCount: 8), big.count == 8 else { throw Failure.malformed }
                length = [UInt8](big).reduce(UInt64(0)) { $0 << 8 | UInt64($1) }
                header = 16
            } else if length == 0 {
                length = end - at
            }
            guard length >= header, length <= end - at else { throw Failure.malformed }
            if type == "udta" {
                try h.seek(toOffset: at + 4)
                try h.write(contentsOf: Data("free".utf8))
                try h.seek(toOffset: at + header)
                var left = length - header
                let zeros = Data(count: 64 * 1024)
                while left > 0 {
                    let n = Int(min(left, UInt64(zeros.count)))
                    try h.write(contentsOf: zeros.prefix(n))
                    left -= UInt64(n)
                }
                cleared += 1
            } else if containers.contains(type), depth < 4 {
                try walk(h, from: at + header, to: at + length, depth: depth + 1, cleared: &cleared)
            }
            at += length
        }
    }
}
