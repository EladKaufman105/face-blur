// The picture is drawn by Core Image, on the GPU unless told otherwise, and iOS gives an app in the background no GPU:
// there the frames are drawn by the software renderer. Core Image reports no error to the composition handler, so an
// export that drew frames on the GPU while the app moved to the background is not trusted and is made again
// (`ExportRedo`, used by Exporter).
import CoreImage

enum RenderContexts {
    static let software = CIContext(options: [.useSoftwareRenderer: true, .cacheIntermediates: false])

    /// The context for one frame; nil: AVFoundation's own (the GPU).
    static func context(softwareOnly: Bool, app: AppFront = .shared, background: Bool = BackgroundWork.isSupported) -> CIContext? {
        return softwareOnly || (background && app.inBackground) ? software : nil
    }
}

enum ExportRedo {
    /// The most attempts that may use the GPU; the next one is drawn by the CPU only, so it cannot be caught again.
    static let gpuAttempts = 2

    static func softwareOnly(attempt: Int, inBackground: Bool, supported: Bool) -> Bool {
        return supported && (inBackground || attempt >= gpuAttempts)
    }

    /// Where an export is not made again (iOS 17-25): a file that ended "completed" although the app was in the back
    /// may hold frames drawn while the GPU was refused. It is not kept.
    static func untrusted(completed: Bool, backgrounded: Bool, supported: Bool) -> Bool {
        return !supported && backgrounded && completed
    }

    /// The file (or the failure) of this attempt cannot be trusted: make it again.
    static func mustRedo(softwareOnly: Bool, cancelled: Bool, backgrounded: Bool, supported: Bool) -> Bool {
        return supported && backgrounded && !softwareOnly && !cancelled
    }
}
