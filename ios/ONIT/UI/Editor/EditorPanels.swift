import SwiftUI

/// The row of faces: a thumbnail each, tap to select, the eye to turn its blur off or on.
struct FaceChipsRow: View {
    @ObservedObject var model: EditorModel
    @EnvironmentObject private var settings: AppSettings

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(settings.t(.faces))
                    .font(.allo(16, .semibold, relativeTo: .headline))
                Spacer()
                Button {
                    model.addMode.toggle()
                    if model.addMode { model.selectedID = nil }
                } label: {
                    Label(settings.t(.addBlur), systemImage: "plus.circle.fill")
                }
                .buttonStyle(SoftButtonStyle(selected: model.addMode))
            }
            if model.tracks.isEmpty {
                Text(settings.t(.noFacesFound))
                    .font(.allo(14))
                    .foregroundColor(Pal.muted)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 12) {
                        ForEach(model.tracks) { t in
                            FaceChip(model: model, track: t)
                        }
                    }
                    .padding(.vertical, 4)
                    .padding(.horizontal, 2)
                }
                Text(settings.t(.chipsHint))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            }
        }
    }
}

struct FaceChip: View {
    @ObservedObject var model: EditorModel
    let track: Track
    @EnvironmentObject private var settings: AppSettings

    private var label: String {
        track.manual ? settings.t(.blurNumber, track.id + 1) : settings.t(.faceNumber, track.id + 1)
    }

    var body: some View {
        let selected = model.selectedID == track.id
        VStack(spacing: 4) {
            ZStack(alignment: .bottomTrailing) {
                Group {
                    if let img = model.chipImages[track.id] {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFill()
                    } else {
                        ZStack {
                            Pal.surface3
                            Image(systemName: track.manual ? "scribble" : "person.fill")
                                .foregroundColor(Pal.muted)
                        }
                    }
                }
                .frame(width: 58, height: 58)
                .accessibilityIdentifier("face-chip-\(track.id)")
                .clipShape(Circle())
                .opacity(track.off ? 0.4 : 1)
                .overlay(Circle().stroke(selected ? Pal.amber : Pal.outline, lineWidth: selected ? 3 : 1))
                .onTapGesture {
                    model.select(track.id)
                    model.player.pause()
                    model.seek(toFrame: track.best)
                }

                Button {
                    model.toggleOff(track.id)
                } label: {
                    Image(systemName: track.off ? "eye.fill" : "eye.slash.fill")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundColor(track.off ? Pal.text : Pal.onPrimary)
                        .frame(width: 24, height: 24)
                        .background(track.off ? Pal.surface3 : Pal.primary, in: Circle())
                        .overlay(Circle().stroke(Pal.bg, lineWidth: 2))
                }
                .buttonStyle(.plain)
                .offset(x: 4, y: 4)
                .accessibilityLabel(track.off ? settings.t(.visible) : settings.t(.blurred))
            }
            Text(label)
                .font(.allo(11))
                .foregroundColor(selected ? Pal.text : Pal.muted)
                .lineLimit(1)
        }
        .frame(width: 66)
    }
}

/// Actions for the selected blur.
struct SelectedTrackPanel: View {
    @ObservedObject var model: EditorModel
    @EnvironmentObject private var settings: AppSettings

    var body: some View {
        if let t = model.selected {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text(t.manual ? settings.t(.blurNumber, t.id + 1) : settings.t(.faceNumber, t.id + 1))
                        .font(.allo(16, .semibold, relativeTo: .headline))
                    Spacer()
                    Button {
                        model.toggleOff(t.id)
                    } label: {
                        Label(t.off ? settings.t(.visible) : settings.t(.blurred),
                              systemImage: t.off ? "eye.fill" : "eye.slash.fill")
                    }
                    .buttonStyle(SoftButtonStyle(selected: !t.off))
                }
                HStack(spacing: 8) {
                    Button(settings.t(.startHere)) { model.startHere() }
                        .buttonStyle(SoftButtonStyle())
                    Button(settings.t(.endHere)) { model.endHere() }
                        .buttonStyle(SoftButtonStyle())
                    Button(settings.t(.splitHere)) {
                        if !model.splitHere() {
                            model.notice = settings.t(.splitHint)
                        }
                    }
                    .buttonStyle(SoftButtonStyle())
                }
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                VStack(alignment: .leading, spacing: 2) {
                    HStack {
                        Text(settings.t(.size)).font(.allo(14, .medium))
                        Spacer()
                        Text("\(Int((t.scale * 100).rounded()))%")
                            .font(.allo(13))
                            .foregroundColor(Pal.muted)
                            .monospacedDigit()
                    }
                    Slider(value: Binding<Double>(
                        get: { Double(t.scale) },
                        set: { model.setScale(Float($0)) }
                    ), in: Double(TrackEdits.minScale)...Double(TrackEdits.maxScale)) { editing in
                        model.scaleEditing(editing)
                    }
                    .environment(\.layoutDirection, .leftToRight)
                }
                Button(role: .destructive) {
                    model.deleteSelected()
                } label: {
                    Label(settings.t(.delete), systemImage: "trash")
                        .font(.allo(14, .medium))
                        .foregroundColor(Pal.danger)
                }
                .buttonStyle(.plain)
            }
            .padding(14)
            .background(Pal.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
    }
}

/// How blurs look: mode, strength and the area around the face.
struct LookPanel: View {
    @ObservedObject var model: EditorModel
    @EnvironmentObject private var settings: AppSettings

    private func modeName(_ m: BlurMode) -> String {
        switch m {
        case .blur: return settings.t(.modeBlur)
        case .pixelate: return settings.t(.modePixels)
        case .solid: return settings.t(.modeCover)
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(settings.t(.look))
                .font(.allo(16, .semibold, relativeTo: .headline))
            Picker(settings.t(.look), selection: Binding<BlurMode>(
                get: { model.look.mode },
                set: { m in
                    var l = model.look
                    l.mode = m
                    model.setLook(l)
                }
            )) {
                ForEach(BlurMode.allCases, id: \.self) { m in
                    Text(modeName(m)).tag(m)
                }
            }
            .pickerStyle(.segmented)
            .accessibilityIdentifier("look-mode")

            if model.look.mode != .solid {
                labeledSlider(title: settings.t(.strength), value: Double(model.look.strength), range: 0...1) { v in
                    var l = model.look
                    l.strength = Float(v)
                    model.setLook(l)
                }
            }
            labeledSlider(title: settings.t(.areaAroundFace), value: Double(model.look.padding), range: 1.1...2.4) { v in
                var l = model.look
                l.padding = Float(v)
                model.setLook(l)
            }
        }
        .padding(14)
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("look-panel")
    }

    private func labeledSlider(title: String, value: Double, range: ClosedRange<Double>, onChange: @escaping (Double) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.allo(14, .medium))
            Slider(value: Binding<Double>(get: { value }, set: { onChange($0) }), in: range)
                .environment(\.layoutDirection, .leftToRight)
        }
    }
}
