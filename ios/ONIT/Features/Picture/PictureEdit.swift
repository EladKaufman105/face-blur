// The edit model's slot for the Picture group: the background (people / green / blue screen, and what goes behind),
// the frame format (original, 9:16, 1:1, 4:5), the watermark and the safe-zone guides' view setting.
// Every property has a default and every key is read with decodeIfPresent, so a project written by an older or
// newer version still loads (web/src/lib/background.ts, camera.ts, watermark.ts and A/effects/BackgroundEffect.kt are the references).
import Foundation

/// What is kept: the people, or everything but a green / blue screen (web BgKey).
enum PictureBgKey: String, Codable, CaseIterable {
    case person, green, blue
}

/// What goes behind (web BgFill).
enum PictureBgFill: String, Codable, CaseIterable {
    case none, blur, color, image
}

struct PictureBackground: Codable, Equatable {
    var key: PictureBgKey = .person
    var fill: PictureBgFill = .none
    /// #rrggbb
    var color: String = "#0f1115"
    /// How far from the screen's color still counts as screen, 0...1.
    var tolerance: Double = 0.5
    /// The picked picture: a file name in `PictureStore.dir` (nil: none yet).
    var image: String? = nil

    init() {}

    enum CodingKeys: String, CodingKey { case key, fill, color, tolerance, image }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        key = (try? c.decodeIfPresent(PictureBgKey.self, forKey: .key)) ?? .person
        fill = (try? c.decodeIfPresent(PictureBgFill.self, forKey: .fill)) ?? .none
        color = (try? c.decodeIfPresent(String.self, forKey: .color)) ?? "#0f1115"
        tolerance = (try? c.decodeIfPresent(Double.self, forKey: .tolerance)) ?? 0.5
        image = (try? c.decodeIfPresent(String.self, forKey: .image)) ?? nil
    }

    /// A background is drawn (A/effects/BackgroundEffect.kt `active`).
    var active: Bool { fill != .none }
}

/// Frame shape of the export (web Aspect); the raw values are the web's.
enum PictureAspect: String, Codable, CaseIterable {
    case original = "original"
    case vertical = "9:16"
    case square = "1:1"
    case portrait = "4:5"

    /// width / height; 0 for the original (web ASPECT_RATIO).
    var ratio: Double {
        switch self {
        case .original: return 0
        case .vertical: return 9.0 / 16.0
        case .square: return 1
        case .portrait: return 4.0 / 5.0
        }
    }
}

enum PictureWmPosition: String, Codable, CaseIterable {
    case tl, tc, tr, cl, c, cr, bl, bc, br
}

enum PictureWmLook: String, Codable, CaseIterable {
    case plain, shadow, outline, box
}

struct PictureWatermark: Codable, Equatable {
    var text: String = ""
    /// A picked logo: a file name in `PictureStore.dir`; used instead of the text.
    var image: String? = nil
    var position: PictureWmPosition = .br
    /// Multiplier of the base size (logo: 10% of the short side high; text: 4%).
    var size: Double = 1
    var opacity: Double = 0.8
    var color: String = "#ffffff"
    var look: PictureWmLook = .shadow
    /// A font id of `PictureFonts.all` (the web's SUB_FONTS ids).
    var font: String = "rubik"
    /// 0: the font's own weight.
    var weight: Int = 0
    /// Allo's roundness, 0...100 (nil: the font's own, 50).
    var round: Int? = nil

    init() {}

    enum CodingKeys: String, CodingKey { case text, image, position, size, opacity, color, look, font, weight, round }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        text = (try? c.decodeIfPresent(String.self, forKey: .text)) ?? ""
        image = (try? c.decodeIfPresent(String.self, forKey: .image)) ?? nil
        position = (try? c.decodeIfPresent(PictureWmPosition.self, forKey: .position)) ?? .br
        size = (try? c.decodeIfPresent(Double.self, forKey: .size)) ?? 1
        opacity = (try? c.decodeIfPresent(Double.self, forKey: .opacity)) ?? 0.8
        color = (try? c.decodeIfPresent(String.self, forKey: .color)) ?? "#ffffff"
        look = (try? c.decodeIfPresent(PictureWmLook.self, forKey: .look)) ?? .shadow
        font = (try? c.decodeIfPresent(String.self, forKey: .font)) ?? "rubik"
        weight = (try? c.decodeIfPresent(Int.self, forKey: .weight)) ?? 0
        round = (try? c.decodeIfPresent(Int.self, forKey: .round)) ?? nil
    }

    /// web watermarkOn: a logo or some text.
    var isOn: Bool { image != nil || !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
}

enum PictureSafePlatform: String, Codable, CaseIterable {
    case tiktok, reels, shorts
}

/// The safe-zone guides: an editor VIEW aid, saved per project, never exported.
struct PictureSafe: Codable, Equatable {
    var on = false
    var platform: PictureSafePlatform = .tiktok
    var mirrored = false

    init() {}

    enum CodingKeys: String, CodingKey { case on, platform, mirrored }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        on = (try? c.decodeIfPresent(Bool.self, forKey: .on)) ?? false
        platform = (try? c.decodeIfPresent(PictureSafePlatform.self, forKey: .platform)) ?? .tiktok
        mirrored = (try? c.decodeIfPresent(Bool.self, forKey: .mirrored)) ?? false
    }
}

struct PictureEdit: Codable, Equatable {
    var background = PictureBackground()
    var aspect: PictureAspect = .original
    var watermark = PictureWatermark()
    /// The people masks found for this project: the key of their file (`PictureMaskStore`). nil: not found yet.
    /// The mark is part of the edit, so the export gate (`PictureMaskPolicy.exportBlocked`) is pure in the edit.
    var maskKey: String? = nil
    var safe = PictureSafe()

    init() {}

    enum CodingKeys: String, CodingKey { case background, aspect, watermark, maskKey, safe }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        background = (try? c.decodeIfPresent(PictureBackground.self, forKey: .background)) ?? PictureBackground()
        aspect = (try? c.decodeIfPresent(PictureAspect.self, forKey: .aspect)) ?? .original
        watermark = (try? c.decodeIfPresent(PictureWatermark.self, forKey: .watermark)) ?? PictureWatermark()
        maskKey = (try? c.decodeIfPresent(String.self, forKey: .maskKey)) ?? nil
        safe = (try? c.decodeIfPresent(PictureSafe.self, forKey: .safe)) ?? PictureSafe()
    }
}

extension EditModel {
    /// The picture settings, or the defaults when the feature was never used on this project.
    var pic: PictureEdit { picture ?? PictureEdit() }
}
