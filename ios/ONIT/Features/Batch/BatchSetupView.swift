// "Several videos": pick up to 10 videos and ONE template, see what will happen, start. They are made one after the other,
// without checking each one (web/src/ui/Batch.tsx BatchSetup).
import SwiftUI
import PhotosUI
import AVFoundation

struct BatchSetupView: View {
    @EnvironmentObject private var store: ProjectStore
    @ObservedObject private var runner = BatchRunner.shared
    @ObservedObject private var templates = TemplateStore.shared
    @ObservedObject private var speech = SubsModelStore.shared
    @Environment(\.dismiss) private var dismiss

    @State private var draftID = UUID()
    @State private var items: [BatchItem] = []
    @State private var picks: [PhotosPickerItem] = []
    @State private var loading = false
    @State private var note: String?
    @State private var templateID: String?
    @State private var translate = true
    /// "Create subtitles automatically" for this run; nil: as the template says.
    @State private var createSubs: Bool?
    @State private var editing: Template?
    @State private var refused = false
    @State private var sizes: [UUID: Int64] = [:]
    @State private var thumbs: [UUID: UIImage] = [:]
    @State private var dims: [UUID: CGSize] = [:]

    private var template: Template {
        if var t = templates.find(templateID) {
            if let c = createSubs, t.subs != nil { t.subs?.create = c }
            return t.translating(translate)
        }
        // No template: the neutral settings (face blur on, nothing else).
        return TemplateSettings.neutral(hebrewUI: L.current == .he).template(id: "none", name: L.s("בלי תבנית"), keep: [.blur])
    }

    private var settings: TemplateSettings { return BatchRunner.settings(of: template) }
    private var missingModel: SubsVariant? { return BatchSpeech.missing(for: settings) }
    /// The outputs are taken to be as big as their sources; plus the speech model, when it is still to come.
    private var needBytes: Int64 {
        if items.isEmpty { return 0 }
        let model = missingModel.map { SubsModelStore.shared.expectedSize($0) } ?? 0
        return BatchMath.neededBytes(items.map { sizes[$0.id] ?? 0 }) + model
    }
    private var tight: Bool { return !items.isEmpty && SubsTierRules.freeBytes < needBytes }

    private var canStart: Bool {
        return !items.isEmpty && !loading && !tight && !runner.isBusy && !modelBlocksStart
    }

    /// The speech model is not on the phone (a batch never downloads by itself).
    private var modelBlocksStart: Bool { return missingModel != nil }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(L.s("%d מתוך %d סרטונים נבחרו", items.count, batchMaxVideos))
                        .font(.allo(13))
                        .foregroundColor(Pal.muted)
                    videosCard
                    templateCard
                    beforeStart
                }
                .padding(16)
            }
            .background(Pal.bg.ignoresSafeArea())
            .navigationTitle(L.s("כמה סרטונים"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L.s("חזרה")) { leave() }
                        .accessibilityIdentifier("batch-setup-back")
                }
            }
            .onAppear { speech.refresh() }
            .onChange(of: templateID) { _ in
                translate = true
                createSubs = nil
            }
            .sheet(item: $editing) { t in
                NavigationStack { TemplateEditorView(template: t) }
            }
            .onChange(of: picks) { new in
                guard !new.isEmpty else { return }
                let chosen = new
                picks = []
                Task { await add(chosen) }
            }
            .onitDialog(L.s("כבר רץ עיבוד של כמה סרטונים. אפשר להתחיל עוד אחד כשהוא יסתיים."), isPresented: $refused,
                        buttons: [OnitDialogButton(title: L.s("סגור"), role: .cancel)])
        }
        .foregroundColor(Pal.text)
        .accessibilityIdentifier("batch-setup")
    }

    // MARK: Parts

    private var videosCard: some View {
        PanelCard {
            ForEach(items) { it in
                HStack(spacing: 12) {
                    thumb(it)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(it.name).font(.allo(15, .semibold)).lineLimit(1)
                        Text(detail(it)).font(.allo(13)).monospacedDigit().foregroundColor(Pal.muted)
                    }
                    Spacer(minLength: 0)
                    Button {
                        remove(it)
                    } label: {
                        OnitIcon(.close).foregroundColor(Pal.muted).frame(width: 44, height: 44)
                    }
                    .accessibilityLabel(L.s("הסר") + ": " + it.name)
                    .accessibilityIdentifier("batch-remove")
                }
            }
            if items.count < batchMaxVideos {
                PhotosPicker(selection: $picks, maxSelectionCount: max(1, batchMaxVideos - items.count), matching: .videos, photoLibrary: .shared()) {
                    Label(L.s("הוסף סרטונים"), onit: .add)
                        .font(.allo(14, .semibold))
                        .foregroundColor(Pal.muted)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .overlay(Capsule().strokeBorder(Pal.outlineSoft, lineWidth: 1))
                        .contentShape(Capsule())
                }
                .disabled(loading)
                .accessibilityIdentifier("batch-add")
            }
            if loading {
                HStack(spacing: 8) { OnitSpinner(); Text(L.s("קורא את הסרטון")).font(.allo(12)).foregroundColor(Pal.muted) }
            }
            if let n = note {
                Text(n).font(.allo(12)).foregroundColor(Pal.amber)
            }
        }
    }

    private func thumb(_ it: BatchItem) -> some View {
        ZStack {
            Pal.surface3
            if let image = thumbs[it.id] {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                OnitIcon(.face).foregroundColor(Pal.muted)
            }
        }
        .frame(width: 56, height: 56)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        .accessibilityHidden(true)
    }

    /// "1:05 · 1920×1080".
    private func detail(_ it: BatchItem) -> String {
        var parts: [String] = []
        if it.duration > 0 { parts.append(ExportText.clock(it.duration)) }
        if let d = dims[it.id] { parts.append("\(Int(d.width))×\(Int(d.height))") }
        return "\u{2066}" + parts.joined(separator: " · ") + "\u{2069}"
    }

    private static func sizeText(_ bytes: Int64) -> String {
        let text = bytes >= 1_000_000_000 ? String(format: "%.1f GB", Double(bytes) / 1e9)
            : "\(max(1, Int((Double(bytes) / 1e6).rounded()))) MB"
        return "\u{2066}" + text + "\u{2069}"
    }

    private func planRow(_ title: String, _ value: String, ok: Bool, identifier: String) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title).font(.allo(15, .semibold))
            Spacer(minLength: 8)
            Text(value)
                .font(.allo(14))
                .foregroundColor(ok ? Pal.muted : Pal.danger)
                .multilineTextAlignment(.trailing)
                .accessibilityIdentifier(identifier)
        }
    }

    /// Android's "before starting" card, in its order; the start and back buttons under it.
    @ViewBuilder
    private var beforeStart: some View {
        let s = settings
        let free = SubsTierRules.freeBytes
        let speechVariant = BatchSpeech.variant(for: s)
        PanelCard {
            Text(L.s("לפני שמתחילים")).font(.allo(16, .semibold, relativeTo: .headline))
            planRow(L.s("זמן משוער"), items.isEmpty ? "–" : BatchMath.estimateText(BatchMath.totalMs(items.map { $0.duration * 1000 }, s, BatchSpeeds.current(for: s))),
                    ok: true, identifier: "batch-estimate")
            if s.blurOff {
                Text(L.s("הפנים לא יטושטשו בסרטונים האלה: בתבנית הזו אין טשטוש פנים."))
                    .font(.allo(13, .bold))
                    .foregroundColor(Pal.danger)
                    .accessibilityAddTraits(.isStaticText)
                    .accessibilityIdentifier("batch-noblur")
            }
            planRow(L.s("מקום פנוי"), L.s("%@ פנוי, צריך כ-%@", BatchSetupView.sizeText(free), BatchSetupView.sizeText(needBytes)),
                    ok: !tight, identifier: "batch-free")
            if let v = speechVariant {
                let ready = missingModel == nil
                planRow(L.s("מודל זיהוי דיבור"),
                        ready ? L.s("מוכן במכשיר") : L.s("צריך להוריד פעם אחת (%@)", "\u{2066}\(BatchSpeech.megabytes(v)) MB\u{2069}"),
                        ok: ready, identifier: "batch-model-row")
            }
            if let v = missingModel { modelCard(v) }
            if !s.blurOff && s.detect == .fast { detectionWarning(FacesFeature.fastText()) }
            if !s.blurOff && s.detect == .selfie { detectionWarning(FacesFeature.selfieText()) }
            if tight {
                Text(L.s("אין מספיק מקום. אפשר להסיר סרטונים או לפנות מקום במכשיר."))
                    .font(.allo(13))
                    .foregroundColor(Pal.danger)
                    .accessibilityIdentifier("batch-space")
            }
            Text(BatchText.keepOpen)
                .font(.allo(12))
                .foregroundColor(Pal.muted)
        }
        Button {
            start()
        } label: {
            Label(L.s("התחל עיבוד"), onit: .exportIcon)
        }
        .buttonStyle(PrimaryButtonStyle())
        .opacity(canStart ? 1 : 0.4)
        .disabled(!canStart)
        .accessibilityIdentifier("batch-start")
        Button(L.s("חזרה")) { leave() }
            .buttonStyle(OnitTextButtonStyle())
            .frame(maxWidth: .infinity)
    }

    private func detectionWarning(_ text: String) -> some View {
        Text(text)
            .font(.allo(13, .semibold))
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(10)
            .background(Pal.primarySoft, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }

    @ViewBuilder
    private func modelCard(_ v: SubsVariant) -> some View {
        let downloading = speech.isDownloading(v)
        VStack(alignment: .leading, spacing: 6) {
            Text(L.s("כתוביות צריכות מודל זיהוי דיבור, שמורידים פעם אחת (%d MB).", BatchSpeech.megabytes(v)))
                .font(.allo(13))
                .foregroundColor(Pal.primary)
            if speech.pendingAcceptance(v) != nil {
                Text(L.s("המודל דורש אישור תנאים: הורידו אותו פעם אחת בלשונית הכתוביות בעורך."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            } else if downloading {
                OnitProgressBar(value: speech.progress[v.packID] ?? 0)
            } else {
                Button(L.s("הורד את המודל")) { speech.download(v) }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("batch-download-model")
                if let why = speech.failed[v.packID] {
                    Text(why).font(.allo(12)).foregroundColor(Pal.danger)
                }
            }
        }
        .accessibilityIdentifier("batch-model")
    }

    /// The template card (Android `TemplatePickerCard`): the choices, a line about the chosen one, and its subtitles switch.
    private var templateCard: some View {
        let chosen = templates.find(templateID)
        return PanelCard {
            HStack {
                Text(L.s("תבנית")).font(.allo(16, .semibold, relativeTo: .headline))
                Spacer()
                if let t = chosen {
                    Button(L.s("ערוך")) { editing = t }
                        .buttonStyle(OnitTextButtonStyle(color: Pal.primary))
                        .accessibilityIdentifier("batch-template-edit")
                }
            }
            TemplatePickerView(selection: $templateID, cards: true, idPrefix: "batch-template-", translate: $translate)
            Text(chosen.map { TemplateText.summary($0, edited: templates.isEdited($0.id)) } ?? L.s("בלי תבנית: ההגדרות נשארות כמו שהן."))
                .font(.allo(12))
                .foregroundColor(Pal.muted)
            if let subs = chosen?.subs {
                Toggle(isOn: Binding<Bool>(get: { createSubs ?? (subs.create ?? false) }, set: { createSubs = $0 })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L.s("ליצור כתוביות אוטומטית")).font(.allo(15, .semibold))
                        Text(L.s("זיהוי הדיבור במכשיר")).font(.allo(12)).foregroundColor(Pal.muted)
                    }
                }
                .toggleStyle(OnitSwitchStyle())
                .accessibilityIdentifier("batch-create-subs")
            }
        }
    }

    // MARK: Actions

    private func leave() {
        // Videos that were picked and never started are not kept.
        BatchFiles.remove(draftID)
        dismiss()
    }

    private func remove(_ it: BatchItem) {
        if let f = it.tempFile { try? FileManager.default.removeItem(at: BatchFiles.dir(draftID).appendingPathComponent(f)) }
        items.removeAll { $0.id == it.id }
        sizes[it.id] = nil
        thumbs[it.id] = nil
        dims[it.id] = nil
        note = nil
    }

    private func start() {
        guard canStart else { return }
        let t = template
        let rec = BatchRecord(id: draftID, name: "", at: Date(), templateName: TemplateText.label(t),
                              templateJSON: TemplateCodec.encode(t), items: items)
        if runner.start(rec) {
            runner.screen = .queue(rec.id)
        } else {
            refused = true
        }
    }

    /// Copies each picked video into the batch's own folder (it becomes a project when its turn comes).
    private func add(_ chosen: [PhotosPickerItem]) async {
        loading = true
        defer { loading = false }
        let room = batchMaxVideos - items.count
        if chosen.count > room { note = L.s("עד %d סרטונים בבת אחת.", batchMaxVideos) } else { note = nil }
        let dir = BatchFiles.dir(draftID)
        for pick in chosen.prefix(max(0, room)) {
            guard let movie = try? await pick.loadTransferable(type: PickedMovie.self) else { continue }
            let ext = movie.url.pathExtension.isEmpty ? "mov" : movie.url.pathExtension
            let file = "in-\(UUID().uuidString).\(ext)"
            let dest = dir.appendingPathComponent(file)
            do {
                try FileManager.default.moveItem(at: movie.url, to: dest)
            } catch {
                do { try FileManager.default.copyItem(at: movie.url, to: dest) } catch { continue }
            }
            let asset = AVURLAsset(url: dest)
            let secs = (try? await asset.load(.duration)).map { CMTimeGetSeconds($0) } ?? 0
            let bytes = ((try? FileManager.default.attributesOfItem(atPath: dest.path))?[.size] as? NSNumber)?.int64Value ?? 0
            let n = items.count + 1
            let it = BatchItem(name: L.s("סרטון") + " \(n)", tempFile: file, duration: secs.isFinite ? secs : 0)
            sizes[it.id] = bytes
            items.append(it)
            await look(at: asset, id: it.id)
        }
    }

    /// The row's picture and upright size.
    private func look(at asset: AVURLAsset, id: UUID) async {
        if let track = try? await asset.loadTracks(withMediaType: .video).first,
           let loaded = try? await track.load(.naturalSize, .preferredTransform) {
            let r = CGRect(origin: .zero, size: loaded.0).applying(loaded.1)
            dims[id] = CGSize(width: abs(r.width).rounded(), height: abs(r.height).rounded())
        }
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.maximumSize = CGSize(width: 200, height: 200)
        if let frame = try? await generator.image(at: .zero).image { thumbs[id] = UIImage(cgImage: frame) }
    }
}
