/// The number a blur is called by, everywhere it shows (timeline label, people tiles, properties). The app's track ids
/// start at 1 and are shown as they are; the ids here start at 0, so the shown number is one more.
enum BlurNumber {
    static func of(_ id: Int) -> Int { id + 1 }
}
