// The invariant behind "a hand-placed blur follows its face": a blur placed by hand starts ONE frame long and is made as long
// as the face is by the following. If the following never ran, failed, was cancelled, or its result did not land (the
// editor was closed mid-follow, the user edited it meanwhile), the blur is still one frame long and the face shows in every
// other frame. So the export is refused while any enabled hand-placed blur covers exactly one frame of a video that has more.
// Derived from the edit alone: it survives closing and reopening the project, and nothing can forget to set it. Ways out: follow
// it (it gets longer), delete it, or turn it off (then it blurs nothing, and the person chose that).
import Foundation

enum FacesShortBlur {
    /// The ids of the enabled hand-placed blurs that cover one frame (or none) of a multi-frame video, in list order.
    static func ids(_ f: FacesEdit) -> [Int] {
        guard f.blurActive, let a = f.analysis, a.times.count > 1 else { return [] }
        return a.tracks.filter { $0.manual && !$0.off && $0.count <= 1 }.map { $0.id }
    }
}
