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
    @State private var refused = false
    @State private var sizes: [UUID: Int64] = [:]

    private var template: Template {
        if let t = templates.find(templateID) { return t.translating(translate) }
        // No template: the neutral settings (face blur on, nothing else).
        return TemplateSettings.neutral(hebrewUI: L.current == .he).template(id: "none", name: L.s("בלי תבנית"), keep: [.blur])
    }

    private var settings: TemplateSettings { return BatchRunner.settings(of: template) }
    private var missingModel: SubsVariant? { return BatchSpeech.missing(for: settings) }
    private var needBytes: Int64 { return items.reduce(Int64(0)) { $0 + (sizes[$1.id] ?? 0) } }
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
                    Text(L.s("עד %d סרטונים בבת אחת, עם תבנית אחת.", batchMaxVideos))
                        .font(.allo(13))
                        .foregroundColor(Pal.muted)
                    Text(L.s("בוחרים כמה סרטונים ותבנית, והם מעובדים אחד אחרי השני, בלי לבדוק כל אחד בנפרד."))
                        .font(.allo(13))
                        .foregroundColor(Pal.muted)
                    videosCard
                    VStack(alignment: .leading, spacing: 8) {
                        Text(L.s("תבנית")).font(.allo(16, .semibold, relativeTo: .headline))
                        TemplatePickerView(selection: $templateID, allowNone: true, idPrefix: "batch-template-", translate: $translate)
                    }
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
            .onChange(of: templateID) { _ in translate = true }
            .onChange(of: picks) { new in
                guard !new.isEmpty else { return }
                let chosen = new
                picks = []
                Task { await add(chosen) }
            }
            .alert(L.s("כבר רץ עיבוד של כמה סרטונים. אפשר להתחיל עוד אחד כשהוא יסתיים."), isPresented: $refused) {
                Button(L.s("סגור"), role: .cancel) {}
            }
        }
        .foregroundColor(Pal.text)
        .accessibilityIdentifier("batch-setup")
    }

    // MARK: Parts

    private var videosCard: some View {
        PanelCard {
            if items.isEmpty {
                Text(L.s("עדיין לא נבחרו סרטונים."))
                    .font(.allo(14))
                    .foregroundColor(Pal.muted)
            }
            ForEach(items) { it in
                HStack(spacing: 10) {
                    Image(systemName: "film").foregroundColor(Pal.muted)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(it.name).font(.allo(14, .medium)).lineLimit(1)
                        Text(detail(it)).font(.allo(12)).foregroundColor(Pal.muted)
                            .environment(\.layoutDirection, .leftToRight)
                    }
                    Spacer(minLength: 0)
                    Button {
                        remove(it)
                    } label: {
                        Image(systemName: "xmark.circle.fill").font(.system(size: 20)).foregroundColor(Pal.muted)
                    }
                    .accessibilityLabel(L.s("הסר") + ": " + it.name)
                    .accessibilityIdentifier("batch-remove")
                }
            }
            PhotosPicker(selection: $picks, maxSelectionCount: max(1, batchMaxVideos - items.count), matching: .videos, photoLibrary: .shared()) {
                Label(items.isEmpty ? L.s("בחר סרטונים") : L.s("הוסף סרטונים"), systemImage: "plus")
                    .font(.allo(14, .medium))
                    .foregroundColor(Pal.text)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 40)
                    .background(Pal.surface3, in: Capsule())
            }
            .disabled(items.count >= batchMaxVideos || loading)
            .accessibilityIdentifier("batch-add")
            if loading {
                HStack(spacing: 8) { ProgressView(); Text(L.s("קורא את הסרטון")).font(.allo(12)).foregroundColor(Pal.muted) }
            }
            if let n = note {
                Text(n).font(.allo(12)).foregroundColor(Pal.amber)
            }
        }
    }

    private func detail(_ it: BatchItem) -> String {
        let s = Int(it.duration.rounded())
        let d = it.duration > 0 ? String(format: "%d:%02d", s / 60, s % 60) + " · " : ""
        let mb = ByteCountFormatter.string(fromByteCount: sizes[it.id] ?? 0, countStyle: .file)
        return d + mb
    }

    @ViewBuilder
    private var beforeStart: some View {
        let s = settings
        PanelCard {
            Text(L.s("לפני שמתחילים")).font(.allo(16, .semibold, relativeTo: .headline))
            HStack {
                Text(L.s("זמן משוער")).font(.allo(14))
                Spacer()
                Text(items.isEmpty ? "–" : BatchTime.text(BatchTime.totalMs(items.map { $0.duration }, s)))
                    .font(.allo(14, .semibold))
                    .accessibilityIdentifier("batch-estimate")
            }
            if s.blurOff {
                Text(L.s("הפנים לא יטושטשו בסרטונים האלה: בתבנית הזו אין טשטוש פנים."))
                    .font(.allo(13, .bold))
                    .foregroundColor(Pal.danger)
                    .accessibilityAddTraits(.isStaticText)
                    .accessibilityIdentifier("batch-noblur")
            }
            if let v = missingModel { modelCard(v) }
            if tight {
                Text(L.s("אין מספיק מקום פנוי במכשיר"))
                    .font(.allo(13))
                    .foregroundColor(Pal.danger)
                    .accessibilityIdentifier("batch-space")
            }
            Text(BatchText.keepOpen)
                .font(.allo(12))
                .foregroundColor(Pal.muted)
            Button {
                start()
            } label: {
                Label(L.s("התחל עיבוד"), systemImage: "play.fill")
                    .font(.allo(16, .semibold))
                    .foregroundColor(Pal.onPrimary)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(Pal.primary.opacity(canStart ? 1 : 0.4), in: Capsule())
            }
            .disabled(!canStart)
            .accessibilityIdentifier("batch-start")
        }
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
                ProgressView(value: speech.progress[v.packID] ?? 0)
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
        note = nil
    }

    private func start() {
        guard canStart else { return }
        let t = template
        let rec = BatchRecord(id: draftID, name: defaultName(), at: Date(), templateName: TemplateText.label(t),
                              templateJSON: TemplateCodec.encode(t), items: items)
        if runner.start(rec) {
            runner.screen = .queue(rec.id)
        } else {
            refused = true
        }
    }

    private func defaultName() -> String {
        let f = DateFormatter()
        f.locale = L.current.locale
        f.dateStyle = .medium
        f.timeStyle = .short
        return L.s("כמה סרטונים") + " " + f.string(from: Date())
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
        }
    }
}
