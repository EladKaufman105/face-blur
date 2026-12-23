// The Sound group's panel: three tabs, as the web's and Android's. Cleanup (noise, enhance, loudness), Voice (the
// voice change presets) and Effects (the sound-effects library and the ones placed on the video). The group's color
// is EditorGroup.sound's. Every change is one undo step (`model.mutate`).
import SwiftUI
import UniformTypeIdentifiers

struct SoundPanel: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SoundSession
    let tab: EditorTab

    var body: some View {
        VStack(spacing: 12) {
            switch tab {
            case .voice:
                SoundVoiceCard(model: model, session: session)
            case .sfx:
                SoundLibraryCard(model: model, session: session)
                if !model.edit.soundValue.sfx.isEmpty {
                    SoundClipsCard(model: model, session: session)
                }
            default:
                SoundCleanupCard(model: model, session: session)
            }
            SoundStatusNote(session: session)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("sound-panel")
    }
}

/// While the processed sound is made or when it failed (the status strip shows the progress and Cancel).
private struct SoundStatusNote: View {
    @ObservedObject var session: SoundSession

    var body: some View {
        switch session.status {
        case .failed:
            note(L.s("עיבוד הקול נכשל, ולכן לא ניתן לייצא."), action: L.s("נסה שוב"))
        case .notMade:
            note(L.s("הקול עוד לא עבר עיבוד, ולכן לא ניתן לייצא."), action: L.s("עבד את הקול"))
        default:
            EmptyView()
        }
    }

    private func note(_ text: String, action: String) -> some View {
        PanelCard {
            Text(text)
                .font(.allo(14, .medium))
                .foregroundColor(Pal.danger)
            Button(action) { session.retry() }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("sound-retry")
        }
    }
}

// MARK: - cleanup

struct SoundCleanupCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SoundSession

    private var edit: SoundEdit { model.edit.soundValue }

    private var loudText: String {
        if edit.loud {
            if session.isProcessing || session.loudGainDb == nil { return L.s("מודד את העוצמה…") }
            let g = session.loudGainDb ?? 0
            let gain = "\u{2066}\(String(format: "%+.1f", g)) dB\u{2069}"
            return L.s("מיושר לעוצמה של הרשתות (%s), בלי עיוות").replacingOccurrences(of: "%s", with: gain)
        }
        return L.s("כמו שטיקטוק, אינסטגרם ויוטיוב מצפים")
    }

    private var measuring: Bool {
        edit.loud && (session.isProcessing || session.loudGainDb == nil) && session.status != .failed && session.status != .notMade
    }

    var body: some View {
        PanelCard {
            Text(L.s("ניקוי קול"))
                .font(.allo(16, .semibold, relativeTo: .headline))
            Text(L.s("הסרת רעשי רקע"))
                .font(.allo(14, .semibold))
            Text(L.s("מזגן, רוח, תנועה, זמזום. נשמע בנגן אחרי עיבוד קצר."))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
            Picker(L.s("הסרת רעשי רקע"), selection: Binding<Int>(
                get: { edit.denoise },
                set: { v in model.mutate(L.s("הסרת רעשי רקע")) { $0.soundValue.denoise = v } }
            )) {
                Text(L.s("כבוי")).tag(0)
                Text(L.s("קל")).tag(1)
                Text(L.s("בינוני")).tag(2)
                Text(L.s("חזק")).tag(3)
            }
            .pickerStyle(.segmented)
            .accessibilityIdentifier("sound-denoise")
            SoundToggleRow(title: L.s("שיפור קול"),
                           text: L.s("קול ברור ואחיד: בלי רעמים נמוכים, מילים חדות יותר, עוצמה מאוזנת"),
                           isOn: Binding<Bool>(
                               get: { edit.enhance },
                               set: { v in model.mutate(L.s("שיפור קול")) { $0.soundValue.enhance = v } }
                           ),
                           enabled: true)
                .accessibilityIdentifier("sound-enhance")
            SoundToggleRow(title: L.s("עוצמה לרשתות"), text: loudText,
                           isOn: Binding<Bool>(
                               get: { edit.loud },
                               set: { v in model.mutate(L.s("עוצמה לרשתות")) { $0.soundValue.loud = v } }
                           ),
                           enabled: !measuring)
                .accessibilityIdentifier("sound-loud")
        }
        .accessibilityIdentifier("sound-clean")
    }
}

/// A switch with a title and a line about it.
struct SoundToggleRow: View {
    let title: String
    let text: String
    @Binding var isOn: Bool
    let enabled: Bool

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.allo(14, .semibold))
                Text(text)
                    .font(.allo(13))
                    .foregroundColor(Pal.muted)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Toggle(title, isOn: $isOn)
                .labelsHidden()
                .tint(EditorGroup.sound.color)
                .disabled(!enabled)
        }
    }
}

// MARK: - voice

struct SoundVoiceCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SoundSession

    private var voice: SoundVoiceFx { model.edit.soundValue.voice }

    var body: some View {
        PanelCard {
            Text(L.s("שינוי קול"))
                .font(.allo(16, .semibold, relativeTo: .headline))
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], alignment: .leading, spacing: 8) {
                ForEach(SoundVoice.presets, id: \.id) { p in
                    Button {
                        model.mutate(L.s("שינוי קול")) { $0.soundValue.voice = p.id }
                    } label: {
                        Text(L.s(p.label))
                            .font(.allo(14, .medium))
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 9)
                            .background(voice == p.id ? EditorGroup.sound.color.opacity(0.28) : Pal.surface2,
                                        in: Capsule())
                            .overlay(Capsule().strokeBorder(voice == p.id ? EditorGroup.sound.color : Color.clear, lineWidth: 1.5))
                            .foregroundColor(Pal.text)
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(voice == p.id ? [.isSelected] : [])
                    .accessibilityIdentifier("sound-voice-\(p.id.rawValue)")
                }
            }
            Text(session.isProcessing && voice != .none
                 ? L.s("מעבד את הקול…")
                 : L.s("שינוי קול מקשה לזהות את הדובר, אבל לא מבטיח אנונימיות מלאה."))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
        }
        .accessibilityIdentifier("sound-voice")
    }
}

// MARK: - effects

struct SoundLibraryCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SoundSession
    @State private var showImporter = false

    private var mineIndex: Int { SoundLibrary.groups.count }

    var body: some View {
        PanelCard {
            Text(L.s("אפקטים קוליים"))
                .font(.allo(16, .semibold, relativeTo: .headline))
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], alignment: .leading, spacing: 8) {
                ForEach(0..<(mineIndex + 1), id: \.self) { k in
                    Button {
                        session.category = k
                    } label: {
                        Text(k < mineIndex ? L.s(SoundLibrary.groups[k].label) : L.s("שלי"))
                            .font(.allo(14, .medium))
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .background(session.category == k ? EditorGroup.sound.color.opacity(0.28) : Pal.surface2,
                                        in: Capsule())
                            .overlay(Capsule().strokeBorder(session.category == k ? EditorGroup.sound.color : Color.clear, lineWidth: 1.5))
                            .foregroundColor(Pal.text)
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(session.category == k ? [.isSelected] : [])
                    .accessibilityIdentifier("sound-category-\(k)")
                }
            }
            Text(session.category == mineIndex && session.mine.isEmpty
                 ? L.s("כאן יופיעו צלילים שתייבא מהמכשיר (עד %d שניות כל אחד).", Int(SoundLibrary.maxImportSeconds))
                 : L.s("הקש על צליל כדי להוסיף אותו במיקום הנוכחי. ▶ כדי לשמוע."))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 8)], alignment: .leading, spacing: 8) {
                if session.category < mineIndex {
                    ForEach(SoundLibrary.groups[min(session.category, mineIndex - 1)].sounds) { s in
                        soundCell(id: s.id, name: L.s(s.name), deletable: false)
                    }
                } else {
                    ForEach(session.mine, id: \.self) { name in
                        soundCell(id: SoundLibrary.userPrefix + name, name: name, deletable: true)
                    }
                }
            }
            if session.category == mineIndex {
                Button {
                    showImporter = true
                } label: {
                    Label(session.importing ? L.s("מייבא…") : L.s("ייבוא צליל"), systemImage: "plus")
                }
                .buttonStyle(SoftButtonStyle())
                .disabled(session.importing)
                .accessibilityIdentifier("sound-import")
            }
            if let note = session.importNote {
                Text(note)
                    .font(.allo(13, .medium))
                    .foregroundColor(Pal.danger)
            }
        }
        .accessibilityIdentifier("sound-sfx")
        .fileImporter(isPresented: $showImporter, allowedContentTypes: [.audio], allowsMultipleSelection: false) { result in
            if case .success(let urls) = result, let u = urls.first {
                session.importSound(from: u)
            }
        }
    }

    /// A play button (to hear it) and the name (tap to add it at the playhead).
    private func soundCell(id: String, name: String, deletable: Bool) -> some View {
        HStack(spacing: 0) {
            Button {
                SoundLibrary.preview(id)
            } label: {
                Image(systemName: "play.fill")
                    .font(.system(size: 13))
                    .foregroundColor(EditorGroup.sound.color)
                    .frame(width: 38, height: 40)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L.s("השמע"))
            .accessibilityIdentifier("sound-play-\(id)")
            Button {
                session.add(id)
            } label: {
                Text(name)
                    .font(.allo(14, .medium))
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .frame(height: 40)
                    .contentShape(Rectangle())
                    .foregroundColor(Pal.text)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("sound-add-\(id)")
            if deletable {
                Button {
                    session.deleteImported(id)
                } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 12))
                        .foregroundColor(Pal.muted)
                        .frame(width: 34, height: 40)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L.s("מחק"))
            }
        }
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

/// "In the video": the effects placed on it, each with its time, name, "Move here", delete and volume.
struct SoundClipsCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SoundSession

    private func timeText(_ t: Double) -> String {
        let total = max(0, t)
        let m = Int(total) / 60
        let s = total - Double(m * 60)
        return String(format: "%d:%04.1f", m, (s * 10).rounded(.down) / 10)
    }

    var body: some View {
        PanelCard {
            Text(L.s("בסרטון"))
                .font(.allo(16, .semibold, relativeTo: .headline))
            ForEach(model.edit.soundValue.sfx) { c in
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 8) {
                        Button {
                            session.select(c.id)
                            model.player.pause()
                            model.seek(source: c.at)
                        } label: {
                            Text(timeText(c.at))
                                .font(.allo(13, .semibold))
                                .monospacedDigit()
                                .environment(\.layoutDirection, .leftToRight)
                        }
                        .buttonStyle(SoftButtonStyle())
                        Text(SoundLibrary.displayName(c.sound))
                            .font(.allo(14, .semibold))
                            .lineLimit(1)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Button(L.s("העבר לכאן")) { session.moveHere(c.id) }
                            .buttonStyle(SoftButtonStyle())
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                        Button {
                            session.remove(c.id)
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.system(size: 22))
                                .foregroundColor(Pal.muted)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(L.s("מחק"))
                        .accessibilityIdentifier("sound-delete-\(c.id)")
                    }
                    SoundGainSlider(session: session, clip: c)
                }
                .padding(10)
                .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(session.isSelected(c.id) ? EditorGroup.sound.color : Color.clear, lineWidth: 1.5))
            }
        }
        .accessibilityIdentifier("sound-clips")
    }
}

/// An effect's volume (0 to 200%). The change is made when the finger lifts: moving it re-makes the sound, and a
/// whole drag is one undo step.
struct SoundGainSlider: View {
    @ObservedObject var session: SoundSession
    let clip: SoundSfxClip
    @State private var value: Double = 1
    @State private var editing = false

    var body: some View {
        HStack(spacing: 10) {
            Text(L.s("עוצמה"))
                .font(.allo(12))
                .foregroundColor(Pal.muted)
            Slider(value: $value, in: 0...2, step: 0.05, onEditingChanged: { began in
                editing = began
                if !began { session.setGain(clip.id, value) }
            })
            .tint(EditorGroup.sound.color)
            .environment(\.layoutDirection, .leftToRight)
            Text("\(Int((value * 100).rounded()))%")
                .font(.allo(12))
                .monospacedDigit()
                .foregroundColor(Pal.muted)
                .frame(minWidth: 44, alignment: .trailing)
                .environment(\.layoutDirection, .leftToRight)
        }
        .onAppear { value = clip.gain }
        .onChange(of: clip.gain) { newValue in
            if !editing { value = newValue }
        }
        .accessibilityIdentifier("sound-gain-\(clip.id)")
    }
}
