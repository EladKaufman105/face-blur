// The edit model: everything the user can change in a project, as ONE value type. It is stored in
// project.json (`edit`), snapshotted for undo and redo, and handed (as a snapshot) to the render chain.
//
// Each feature owns ONE optional sub-struct, in its own file (Features/<Feature>/<Feature>Edit.swift), so
// a feature is added by filling its file and touching nothing else here. Reading is forgiving: unknown
// keys are ignored and missing keys take their defaults, so projects stay readable across versions.
import Foundation

struct EditModel: Codable, Equatable {
    /// Face blur (Features/Faces/FacesEdit.swift). Never nil: it holds the pending mark, which must exist.
    var faces = FacesEdit()
    /// Subtitles (Features/Subs/SubsEdit.swift). nil: the feature was never used on this project.
    var subs: SubsEdit?
    /// Sound: cleanup, voice change, sound effects (Features/Sound/SoundEdit.swift).
    var sound: SoundEdit?
    /// Picture: background, frame format, watermark (Features/Picture/PictureEdit.swift).
    var picture: PictureEdit?
    /// Cut and stabilize (Features/Cut/CutEdit.swift).
    var cut: CutEdit?

    init() {}

    init(faces: FacesEdit) {
        self.faces = faces
    }

    enum CodingKeys: String, CodingKey {
        case faces, subs, sound, picture, cut
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        faces = try c.decodeIfPresent(FacesEdit.self, forKey: .faces) ?? FacesEdit()
        subs = try c.decodeIfPresent(SubsEdit.self, forKey: .subs)
        sound = try c.decodeIfPresent(SoundEdit.self, forKey: .sound)
        picture = try c.decodeIfPresent(PictureEdit.self, forKey: .picture)
        cut = try c.decodeIfPresent(CutEdit.self, forKey: .cut)
    }
}
