// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import ImageIO
import MobileCoreServices
import PhotosUI
import UIKit
import UniformTypeIdentifiers

enum VideoSendError: LocalizedError, Equatable {
    /// KHANDAQ (task 14): a video over `VideoSendPreprocessor.maxInputBytes`, with its name and size for
    /// the words ("clip.mov (2.2 GB) is too large: a file can be up to 2 GB."). It said "Video is too
    /// large (max 500 MB)." without naming which one or how large it was.
    case fileTooLarge(name: String?, bytes: Int64?)
    /// KHANDAQ (task 14): the library gave no file for what was chosen (most often one still in iCloud
    /// that did not download); the names of the ones not taken. It said "Couldn't take the file", or nothing.
    case notTaken(names: [String])
    /// KHANDAQ (task 14): no room on the device for the copy of a chosen video, of `bytes` when known; or (MED-16) for
    /// what its export writes.
    case noRoom(name: String?, bytes: Int64? = nil)
    case preparationFailed
    case busy
    /// Cancel on the banner: nothing to say, the person asked for it.
    case cancelled
    /// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 6): the video could not be cleaned, nor written again and
    /// cleaned: it does not go as a video. `kept` is its copy as it was prepared, which the person may send as a file.
    case notMedia(kept: URL)

    var errorDescription: String? {
        switch self {
        case .fileTooLarge(let name, let bytes):
            return AirFileLimits.tooLargeText(name: name, bytes: bytes, capBytes: VideoSendPreprocessor.maxInputBytes)
        case .notTaken(let names):
            let shown = names.map { NameDisplay.fileName($0) }.filter { !$0.isEmpty }
            guard !shown.isEmpty else {
                return String(localized: "error_failed_pick_media")
            }
            return String(localized: "air_media_not_taken_format", shown.map { NameDisplay.isolate($0) }.joined(separator: ", "))
        case .noRoom(let name, let bytes):
            // KHANDAQ (task 14, docs/LARGE-FILES.md section 7): the room it needs, when its size is known.
            if let bytes = bytes, let words = AirFileLimits.noRoomText(name: name, sizeBytes: bytes) {
                return words
            }
            let shown = NameDisplay.fileName(name)
            return String(localized: "air_media_no_room_format", shown.isEmpty ? "" : NameDisplay.isolate(shown))
        case .preparationFailed:
            return String(localized: "video_send_preparation_failed")
        case .busy:
            return String(localized: "video_send_busy")
        case .cancelled:
            return nil
        case .notMedia:
            return String(localized: "video_send_preparation_failed")
        }
    }

    static func isCancellation(_ error: Error) -> Bool {
        return (error as? VideoSendError) == .cancelled
    }

    /// KHANDAQ (task 14): a refusal that a second try would meet again: no Retry for it.
    var isFinal: Bool {
        switch self {
        case .fileTooLarge, .notMedia:
            return true
        default:
            return false
        }
    }

    /// KHANDAQ (task 14): a copy that failed for want of room says so, with the name; any other error as it is.
    static func staging(_ error: Error, name: String?) -> Error {
        let ns = error as NSError
        if ns.domain == NSCocoaErrorDomain, ns.code == NSFileWriteOutOfSpaceError {
            return VideoSendError.noRoom(name: name)
        }
        if ns.domain == NSPOSIXErrorDomain, ns.code == Int(ENOSPC) {
            return VideoSendError.noRoom(name: name)
        }
        return error
    }

    /// KHANDAQ (task 14): why a chosen video did not come: our own refusal as it is, no room as such, and
    /// anything else as not taken from the library, with its name.
    static func picked(_ error: Error, name: String?) -> Error {
        if error is VideoSendError {
            return error
        }
        let staged = staging(error, name: name)
        return staged is VideoSendError ? staged : VideoSendError.notTaken(names: [name ?? ""])
    }
}

/// Compresses and stages video files for Tox file transfer without loading the whole file into RAM.
/// All work runs on a single serial background queue — never more than one export at a time.
final class VideoSendPreprocessor {
    static let shared = VideoSendPreprocessor()

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 2): a video goes up to the cap of a person's file, 2 GiB, and of
    /// any length; a larger one is refused before anything is copied. It was 500 MiB and 10 minutes.
    static let maxInputBytes: Int64 = AirFileLimits.personCapBytes
    /// Transcode when the file exceeds this size or resolution/duration thresholds.
    static let skipCompressBelowBytes: Int64 = 8 * 1024 * 1024
    /// KHANDAQ (MED-16): the size a video is made smaller to when a preset expects it (`chosenPreset`). It was a gate:
    /// a video no preset made that small did not go.
    static let maxOutputBytes: Int64 = 200 * 1024 * 1024
    /// KHANDAQ (MED-16): what an export expects to write, 0 when it does not say (estimateOutputFileLength, waited for
    /// at most 10 s). The tests set their own.
    static var estimatedBytes: (AVAssetExportSession) -> Int64 = { VideoSendPreprocessor.estimatedLength(of: $0) }

    private let processingQueue = DispatchQueue(label: "khandaq.video.preprocess", qos: .userInitiated)
    // processingQueue only.
    private var isProcessing = false
    /// KHANDAQ (large media): Cancel on the banner for the preparation under way. Its export chain stops
    /// at the next step instead of going on with the next preset, and it ends as cancelled instead of
    /// handing a file over to be sent. The preparation stays the one in progress until then.
    private var isCancelled = false
    private var activeExportSession: AVAssetExportSession?
    /// KHANDAQ (task 55): the making of a video recorded here under way, which Cancel stops (processingQueue only).
    private var activeShrink: RecordedVideoShrink.Job?
    /// KHANDAQ (review 0.2.56): the number of the preparation under way (processingQueue only), and the
    /// last number given out (under `preparationNumbers`). A chat cancels only its own preparation: one
    /// that cancelled whatever was under way stopped the video of another chat.
    private var activePreparation = 0
    private let preparationNumbers = NSLock()
    private var lastPreparation = 0

    private init() {}

    /// Prepares the video and returns the number of this preparation for `cancelPreparation`. One video
    /// is prepared at a time: another one asked for meanwhile ends as `busy`. KHANDAQ (wave 10.12,
    /// docs/MEDIA-METADATA.md): the video it hands over is cleaned and named as media (cleanPrepared); a video chosen
    /// with File is a file and never comes here (MED-26, section 1: it goes byte for byte).
    @discardableResult
    func prepareVideo(at sourceURL: URL,
                      progress: @escaping (Float) -> Void,
                      completion: @escaping (Result<URL, Error>) -> Void) -> Int {
        preparationNumbers.lock()
        lastPreparation += 1
        let number = lastPreparation
        preparationNumbers.unlock()

        processingQueue.async { [weak self] in
            guard let self = self else {
                DispatchQueue.main.async {
                    completion(.failure(VideoSendError.preparationFailed))
                }
                return
            }

            if self.isProcessing {
                DispatchQueue.main.async {
                    completion(.failure(VideoSendError.busy))
                }
                return
            }

            self.isProcessing = true
            self.isCancelled = false
            self.activePreparation = number
            autoreleasepool {
                self.prepareVideoOnBackground(at: sourceURL, progress: progress) { prepared in
                    self.cleanPrepared(prepared) { result in
                        // An export ends on a queue of AVFoundation's; the state is kept on ours.
                        self.processingQueue.async {
                            let cancelled = self.isCancelled
                            self.isProcessing = false
                            self.isCancelled = false
                            self.activePreparation = 0
                            self.activeExportSession = nil
                            if cancelled, case .success(let preparedURL) = result {
                                try? FileManager.default.removeItem(at: preparedURL)
                            }
                            if cancelled, case .failure(let error) = result,
                               case VideoSendError.notMedia(let kept)? = error as? VideoSendError {
                                try? FileManager.default.removeItem(at: kept)
                            }
                            DispatchQueue.main.async {
                                completion(cancelled ? .failure(VideoSendError.cancelled) : result)
                            }
                        }
                    }
                }
            }
        }
        return number
    }

    /// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md sections 3.5, 6 and 7): the video prepared, as media leaves: cleaned
    /// in place (its place, its device and its dates go, its picture and its sound stay byte for byte) and named `video_`
    /// and eight hex digits, whether it was staged as it is or exported; one whose boxes cannot be walked is written
    /// again by a passthrough export first, which Cancel stops; one that cannot be either does not go as a video: it
    /// ends as `notMedia`, its prepared copy kept for the question of sending it as a file. A failure and a cancelled
    /// preparation pass as they are.
    private func cleanPrepared(_ prepared: Result<URL, Error>, completion: @escaping (Result<URL, Error>) -> Void) {
        processingQueue.async {
            guard !self.isCancelled, case .success(let url) = prepared else {
                completion(prepared)
                return
            }
            switch OutgoingMedia.cleanInPlace(videoAt: url) {
                case .ready(let clean):
                    completion(.success(clean))
                case .notMedia:
                    // Sound alone (section 7): no video by its bytes; it goes as a file, as it is.
                    completion(prepared)
                case .refused:
                    completion(.failure(VideoSendError.notMedia(kept: url)))
                case .rewrite:
                    self.activeExportSession = OutgoingMedia.rewriteVideo(at: url) { rewritten in
                        self.processingQueue.async {
                            self.activeExportSession = nil
                            guard let clean = rewritten else {
                                completion(.failure(VideoSendError.notMedia(kept: url)))
                                return
                            }
                            try? FileManager.default.removeItem(at: url)
                            completion(.success(clean))
                        }
                    }
            }
        }
    }

    /// Stops the preparation with this number while it is under way: its completion then reports
    /// `VideoSendError.cancelled`. Another preparation, or one that has ended, is left alone.
    func cancelPreparation(_ number: Int) {
        processingQueue.async { [weak self] in
            guard let self = self, self.isProcessing, self.activePreparation == number else {
                return
            }
            self.isCancelled = true
            self.activeExportSession?.cancelExport()
            self.activeShrink?.cancel()
        }
    }

    /// KHANDAQ (task 18, I9): another space opens: the preparation under way, whatever chat asked for it, ends as
    /// `VideoSendError.cancelled` and hands no file over.
    func cancelAll() {
        processingQueue.async { [weak self] in
            guard let self = self, self.isProcessing else {
                return
            }
            self.isCancelled = true
            self.activeExportSession?.cancelExport()
            self.activeShrink?.cancel()
        }
    }

    /// KHANDAQ (task 14): a picked video over `maxInputBytes`, known before the preview and so before Send
    /// and its sound; nil when it is not over. Its length is never weighed (MED-16): a video of any length goes.
    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): and one without room here for its copy, which is made smaller
    /// from that copy, to at most its size.
    func refusal(forPickedVideoAt url: URL, name: String?) -> VideoSendError? {
        guard let bytes = fileByteCount(at: url) else {
            return nil
        }
        if bytes > Self.maxInputBytes {
            return .fileTooLarge(name: name ?? url.lastPathComponent, bytes: bytes)
        }
        if AirFileLimits.noRoomText(name: name, sizeBytes: bytes) != nil {
            return .noRoom(name: name ?? url.lastPathComponent, bytes: bytes)
        }
        return nil
    }

    /// Copy a picker-owned temporary URL into app-controlled storage before preview/send. KHANDAQ (task 55):
    /// `recordedHere`, a video the camera of a chat recorded, is staged under a name of its own
    /// (RecordedVideoShrink.stagedPrefix), so its preparation fits it into the box of Camera quality.
    func stagePickerVideo(at sourceURL: URL, recordedHere: Bool = false) throws -> URL {
        let accessing = sourceURL.startAccessingSecurityScopedResource()
        defer {
            if accessing {
                sourceURL.stopAccessingSecurityScopedResource()
            }
        }

        if let refusal = refusal(forPickedVideoAt: sourceURL, name: sourceURL.lastPathComponent) {
            throw refusal
        }

        let ext = sourceURL.pathExtension.isEmpty ? "mov" : sourceURL.pathExtension
        let stagedURL = recordedHere ? RecordedVideoShrink.stagedURL(extension: ext)
                                     : temporaryOutputURL(extension: ext)

        do {
            if FileManager.default.fileExists(atPath: stagedURL.path) {
                try FileManager.default.removeItem(at: stagedURL)
            }
            try FileManager.default.copyItem(at: sourceURL, to: stagedURL)
        }
        catch {
            // A copy cut short by a full storage is not left behind.
            try? FileManager.default.removeItem(at: stagedURL)
            throw VideoSendError.staging(error, name: sourceURL.lastPathComponent)
        }
        return stagedURL
    }

    private func prepareVideoOnBackground(at sourceURL: URL,
                                          progress: @escaping (Float) -> Void,
                                          completion: @escaping (Result<URL, Error>) -> Void) {
        let accessing = sourceURL.startAccessingSecurityScopedResource()
        defer {
            if accessing {
                sourceURL.stopAccessingSecurityScopedResource()
            }
        }

        guard let inputBytes = fileByteCount(at: sourceURL) else {
            completion(.failure(VideoSendError.preparationFailed))
            return
        }

        if inputBytes > Self.maxInputBytes {
            completion(.failure(VideoSendError.fileTooLarge(name: sourceURL.lastPathComponent, bytes: inputBytes)))
            return
        }

        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 2): a video of any length goes; its length says only whether it
        // is made smaller. One over 10 minutes was refused.
        let asset = AVURLAsset(url: sourceURL, options: [AVURLAssetPreferPreciseDurationAndTimingKey: false])
        let original = Original(url: sourceURL, bytes: inputBytes, asset: asset)

        // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.3): a video the camera of a chat recorded goes in the
        // box of Camera quality; any other by the rules of MED-16.
        if RecordedVideoShrink.isRecordedHere(sourceURL) {
            prepareRecorded(asset: asset, original: original, progress: progress, completion: completion)
            return
        }
        prepareByPresets(asset: asset, original: original, progress: progress, completion: completion)
    }

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 2): the video as it is, or an export with a preset.
    private func prepareByPresets(asset: AVURLAsset,
                                  original: Original,
                                  progress: @escaping (Float) -> Void,
                                  completion: @escaping (Result<URL, Error>) -> Void) {
        guard original.goesAsExport(0) else {
            stageFile(at: original.url, deleteSourceIfTemporary: true, completion: completion)
            return
        }

        tryExport(asset: asset,
                  presets: exportPresetCandidates(),
                  original: original,
                  progress: progress,
                  completion: completion)
    }

    /// KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.3): a video the camera of a chat recorded, fitted into
    /// the box of Camera quality at its rate (RecordedVideoShrink), with the bar of the preparation and its Cancel; as
    /// it is when it is inside the box at that rate. One that cannot be read or made again goes by the rules of MED-16.
    /// On processingQueue.
    private func prepareRecorded(asset: AVURLAsset,
                                 original: Original,
                                 progress: @escaping (Float) -> Void,
                                 completion: @escaping (Result<URL, Error>) -> Void) {
        let quality = OCTCameraQuality.effective()
        let box = OCTCameraQuality.videoBox(for: quality)
        let kbps = OCTCameraQuality.ceilingKbps(for: quality)
        guard let facts = RecordedVideoShrink.Facts(asset: asset, durationSeconds: original.durationSeconds) else {
            prepareByPresets(asset: asset, original: original, progress: progress, completion: completion)
            return
        }
        guard RecordedVideoShrink.needed(width: facts.width, height: facts.height, durationMs: facts.durationMs,
                                         bytes: original.bytes, box: box, kbps: kbps) else {
            stageFile(at: original.url, deleteSourceIfTemporary: true, completion: completion)
            return
        }

        // The room for what it writes, with the margin of the rest of the app, as for an export.
        let writes = RecordedVideoShrink.expectedBytes(kbps: kbps, durationMs: facts.durationMs)
        let name = String(localized: "media_label_video")
        if AirFileLimits.noRoomText(name: name, sizeBytes: writes) != nil {
            completion(.failure(VideoSendError.noRoom(name: name, bytes: writes)))
            return
        }

        let size = RecordedVideoShrink.fit(width: facts.width, height: facts.height, box: box)
        let outputURL = temporaryOutputURL(extension: "mp4")
        let job = RecordedVideoShrink.Job()
        activeShrink = job
        DispatchQueue.global(qos: .userInitiated).async {
            let made = RecordedVideoShrink.make(asset, facts: facts, size: size, kbps: kbps, into: outputURL,
                                                job: job) { value in
                DispatchQueue.main.async {
                    progress(value)
                }
            }
            // The rest goes on our queue, where Cancel is kept.
            self.processingQueue.async {
                self.activeShrink = nil
                if self.isCancelled {
                    try? FileManager.default.removeItem(at: outputURL)
                    completion(.failure(VideoSendError.cancelled))
                    return
                }
                guard made else {
                    self.prepareByPresets(asset: asset, original: original, progress: progress, completion: completion)
                    return
                }
                if original.url.path.hasPrefix(NSTemporaryDirectory()) {
                    try? FileManager.default.removeItem(at: original.url)
                }
                completion(.success(outputURL))
            }
        }
    }

    /// KHANDAQ (MED-16): what the choices of a preparation weigh of its video.
    private struct Original {
        let url: URL
        let bytes: Int64
        let exceedsTargetResolution: Bool
        let durationSeconds: Double

        init(url: URL, bytes: Int64, asset: AVURLAsset) {
            self.url = url
            self.bytes = bytes
            exceedsTargetResolution = VideoSendPreprocessor.videoExceedsTargetResolution(asset)
            durationSeconds = VideoSendPreprocessor.durationSeconds(for: asset)
        }

        /// `VideoSendPreprocessor.goesAsExport` of this video, as an export of `exportBytes`.
        func goesAsExport(_ exportBytes: Int64) -> Bool {
            return VideoSendPreprocessor.goesAsExport(originalBytes: bytes,
                                                      exceedsTargetResolution: exceedsTargetResolution,
                                                      durationSeconds: durationSeconds,
                                                      exportBytes: exportBytes)
        }
    }

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 2): which of the presets a video is made smaller with, by what each
    /// expects to write (`estimates`, in the order they were asked; 0 when it does not say): the first expected within
    /// `maxOutputBytes`; else the last asked when it does not say, as before MED-16: of a lower quality than those
    /// before it, each expected over `maxOutputBytes`, it most likely writes far less; else the one expected the
    /// smallest, the first of a tie. Nil for none. A preset was passed over while it expected more than
    /// `maxOutputBytes`, and the last one ran whatever it expected.
    static func chosenPreset(estimates: [Int64]) -> Int? {
        guard !estimates.isEmpty else {
            return nil
        }
        if let within = estimates.firstIndex(where: { isWithinOutputCap($0) }) {
            return within
        }
        if let last = estimates.last, last <= 0 {
            return estimates.count - 1
        }
        let known = estimates.indices.filter { estimates[$0] > 0 }
        return known.min { estimates[$0] < estimates[$1] } ?? 0
    }

    /// Whether an export is known to expect to write at most `maxOutputBytes`.
    private static func isWithinOutputCap(_ estimate: Int64) -> Bool {
        return estimate > 0 && estimate <= maxOutputBytes
    }

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 2): whether a video goes as an export rather than as it is (the
    /// original, cleaned in place). One over `skipCompressBelowBytes`, over 1280 px on its longer side or over 120 s is
    /// made smaller; an export over `maxOutputBytes` and larger than the original gives way to it, as making a video
    /// smaller is a choice about size, no longer a gate. `exportBytes`: what the preset chosen expects to write before
    /// it runs, the size of its file after; 0 when that is not known, and the export is tried.
    static func goesAsExport(originalBytes: Int64, exceedsTargetResolution: Bool, durationSeconds: Double,
                             exportBytes: Int64) -> Bool {
        let needsExport = originalBytes > skipCompressBelowBytes || exceedsTargetResolution
            || (durationSeconds.isFinite && durationSeconds > 120)
        return needsExport && (exportBytes <= maxOutputBytes || exportBytes <= originalBytes)
    }

    /// KHANDAQ (task 14): the progress of the export number `attempt` (0 for the first) as one bar for the
    /// whole preparation: a later preset goes on from the share the earlier ones took instead of starting
    /// again at 0 (the second runs over the upper half, the third over the upper third, ...).
    static func overallProgress(_ value: Float, attempt: Int) -> Float {
        let clamped = min(max(value, 0), 1)
        return (Float(attempt) + clamped) / Float(attempt + 1)
    }

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 2): an export with the preset of `presets` chosen by what each
    /// expects to write (`chosenPreset`), with room for what it writes; the original as it is when the export gives way
    /// to it (`goesAsExport`). None that can run: a small video goes as it is.
    private func tryExport(asset: AVURLAsset,
                           presets: [String],
                           original: Original,
                           attempt: Int = 0,
                           progress: @escaping (Float) -> Void,
                           completion: @escaping (Result<URL, Error>) -> Void) {
        let exports = Self.exports(of: asset, presets: presets)
        let estimates = Self.estimates(of: exports)
        guard let chosen = Self.chosenPreset(estimates: estimates) else {
            if original.bytes <= Self.skipCompressBelowBytes {
                stageFile(at: original.url, deleteSourceIfTemporary: true, completion: completion)
            } else {
                completion(.failure(VideoSendError.preparationFailed))
            }
            return
        }
        guard original.goesAsExport(estimates[chosen]) else {
            stageFile(at: original.url, deleteSourceIfTemporary: true, completion: completion)
            return
        }

        // The room for what the export writes, its estimate (the original's size when it says none), and the margin of
        // the rest of the app. The copy it is made from lies on the disk already: the free bytes are counted after it.
        let writes = estimates[chosen] > 0 ? estimates[chosen] : original.bytes
        let name = String(localized: "media_label_video")
        if AirFileLimits.noRoomText(name: name, sizeBytes: writes) != nil {
            completion(.failure(VideoSendError.noRoom(name: name, bytes: writes)))
            return
        }

        runExport(exports[chosen].session,
                  asset: asset,
                  remainingPresets: presets.filter { $0 != exports[chosen].preset },
                  original: original,
                  attempt: attempt,
                  progress: progress,
                  completion: completion)
    }

    /// One export with its preset, its progress shown as a share of the whole preparation.
    private func runExport(_ export: AVAssetExportSession,
                           asset: AVURLAsset,
                           remainingPresets: [String],
                           original: Original,
                           attempt: Int,
                           progress: @escaping (Float) -> Void,
                           completion: @escaping (Result<URL, Error>) -> Void) {

        let outputURL = temporaryOutputURL(extension: "mp4")
        export.outputURL = outputURL
        export.shouldOptimizeForNetworkUse = true
        activeExportSession = export

        let progressTimer = DispatchSource.makeTimerSource(queue: processingQueue)
        progressTimer.schedule(deadline: .now(), repeating: .milliseconds(200))
        progressTimer.setEventHandler {
            let value = Self.overallProgress(export.progress, attempt: attempt)
            DispatchQueue.main.async {
                progress(value)
            }
        }
        progressTimer.resume()

        export.exportAsynchronously { [weak self] in
            // The handler runs on a queue of AVFoundation's: the rest goes on ours, where Cancel is kept.
            self?.processingQueue.async {
                progressTimer.cancel()
                self?.exportFinished(export,
                                     outputURL: outputURL,
                                     asset: asset,
                                     remainingPresets: remainingPresets,
                                     original: original,
                                     attempt: attempt,
                                     progress: progress,
                                     completion: completion)
            }
        }
    }

    /// The end of one export, on processingQueue: the file, the original when the file gives way to it
    /// (`goesAsExport`), or the next preset to try. After Cancel nothing more is tried.
    private func exportFinished(_ export: AVAssetExportSession,
                                outputURL: URL,
                                asset: AVURLAsset,
                                remainingPresets: [String],
                                original: Original,
                                attempt: Int,
                                progress: @escaping (Float) -> Void,
                                completion: @escaping (Result<URL, Error>) -> Void) {
        activeExportSession = nil

        if isCancelled {
            try? FileManager.default.removeItem(at: outputURL)
            completion(.failure(VideoSendError.cancelled))
            return
        }

        if export.status == .completed {
            // KHANDAQ (MED-16): a file over maxOutputBytes and larger than the original gives way to it. One over
            // maxOutputBytes went on to the next preset, and after the last one the video did not go.
            guard original.goesAsExport(fileByteCount(at: outputURL) ?? 0) else {
                try? FileManager.default.removeItem(at: outputURL)
                stageFile(at: original.url, deleteSourceIfTemporary: true, completion: completion)
                return
            }

            if original.url.path.hasPrefix(NSTemporaryDirectory()) {
                try? FileManager.default.removeItem(at: original.url)
            }
            completion(.success(outputURL))
            return
        }

        try? FileManager.default.removeItem(at: outputURL)

        if !remainingPresets.isEmpty {
            tryExport(asset: asset,
                      presets: remainingPresets,
                      original: original,
                      attempt: attempt + 1,
                      progress: progress,
                      completion: completion)
            return
        }

        if original.bytes <= Self.skipCompressBelowBytes {
            stageFile(at: original.url, deleteSourceIfTemporary: true, completion: completion)
        } else {
            completion(.failure(VideoSendError.preparationFailed))
        }
    }

    /// KHANDAQ (task 24, D2, docs/LARGE-FILES.md section 3): the bytes the video at `url` is expected to go with once
    /// prepared, for the time a group takes to get it: its own size when it goes as it is, else what the export chosen
    /// expects to write (MED-16: `chosenPreset`, `goesAsExport`), its own size when that is not said; 0 for one that is
    /// refused before (too large, no size). Waits for AVFoundation: off the main queue only.
    static func expectedBytes(ofVideoAt url: URL) -> Int64 {
        let values = try? url.resourceValues(forKeys: [.fileSizeKey])
        guard let size = values?.fileSize.map(Int64.init), size > 0, size <= maxInputBytes else {
            return 0
        }
        let asset = AVURLAsset(url: url, options: [AVURLAssetPreferPreciseDurationAndTimingKey: false])
        let original = Original(url: url, bytes: size, asset: asset)
        // KHANDAQ (task 55): a video recorded here goes at the rate of Camera quality, or as it is (prepareRecorded).
        if RecordedVideoShrink.isRecordedHere(url),
           let facts = RecordedVideoShrink.Facts(asset: asset, durationSeconds: original.durationSeconds) {
            let quality = OCTCameraQuality.effective()
            let box = OCTCameraQuality.videoBox(for: quality)
            let kbps = OCTCameraQuality.ceilingKbps(for: quality)
            guard RecordedVideoShrink.needed(width: facts.width, height: facts.height, durationMs: facts.durationMs,
                                             bytes: size, box: box, kbps: kbps) else {
                return size
            }
            return RecordedVideoShrink.expectedBytes(kbps: kbps, durationMs: facts.durationMs)
        }
        guard original.goesAsExport(0) else {
            return size
        }
        let estimates = Self.estimates(of: exports(of: asset, presets: shared.exportPresetCandidates()))
        guard let chosen = chosenPreset(estimates: estimates), estimates[chosen] > 0,
              original.goesAsExport(estimates[chosen]) else {
            return size
        }
        return estimates[chosen]
    }

    /// The export sessions of `presets` that can run on `asset`, in their order, each to write an MP4.
    private static func exports(of asset: AVAsset,
                                presets: [String]) -> [(preset: String, session: AVAssetExportSession)] {
        let compatible = Set(AVAssetExportSession.exportPresets(compatibleWith: asset))
        return presets.filter { compatible.contains($0) }.compactMap {
            preset -> (preset: String, session: AVAssetExportSession)? in
            guard let session = AVAssetExportSession(asset: asset, presetName: preset) else {
                return nil
            }
            session.outputFileType = .mp4
            return (preset: preset, session: session)
        }
    }

    /// What `exports` expect to write, in their order, asked up to the first that expects to write within
    /// `maxOutputBytes` or does not say, as each answer may wait 10 s; `chosenPreset` takes one of those asked. A first
    /// preset that does not say is run, as before MED-16, and a video that cannot be read waits for one answer.
    private static func estimates(of exports: [(preset: String, session: AVAssetExportSession)]) -> [Int64] {
        var estimates: [Int64] = []
        for export in exports {
            let estimate = estimatedBytes(export.session)
            estimates.append(estimate)
            if estimate <= 0 || isWithinOutputCap(estimate) {
                break
            }
        }
        return estimates
    }

    /// What `export` expects to write, waited for at most 10 s; 0 when it does not say.
    private static func estimatedLength(of export: AVAssetExportSession) -> Int64 {
        let done = DispatchSemaphore(value: 0)
        var length: Int64 = 0
        export.estimateOutputFileLength { estimate, _ in
            length = estimate
            done.signal()
        }
        return done.wait(timeout: .now() + 10) == .success ? length : 0
    }

    private func exportPresetCandidates() -> [String] {
        var presets: [String] = []
        if #available(iOS 11.0, *) {
            presets.append(AVAssetExportPresetHEVC1920x1080)
        }
        presets.append(contentsOf: [
            AVAssetExportPreset1280x720,
            AVAssetExportPresetMediumQuality,
            AVAssetExportPreset640x480
        ])
        return presets
    }

    private func videoExceedsTargetResolution(_ asset: AVURLAsset) -> Bool {
        return Self.videoExceedsTargetResolution(asset)
    }

    private static func durationSeconds(for asset: AVURLAsset) -> Double {
        let status = asset.statusOfValue(forKey: "duration", error: nil)
        if status == .loaded {
            return CMTimeGetSeconds(asset.duration)
        }

        let group = DispatchGroup()
        group.enter()
        asset.loadValuesAsynchronously(forKeys: ["duration"]) {
            group.leave()
        }
        _ = group.wait(timeout: .now() + 15)

        return CMTimeGetSeconds(asset.duration)
    }

    static func videoExceedsTargetResolution(_ asset: AVURLAsset) -> Bool {
        guard let track = asset.tracks(withMediaType: .video).first else {
            return false
        }

        let transformed = track.naturalSize.applying(track.preferredTransform)
        let width = abs(transformed.width)
        let height = abs(transformed.height)
        return max(width, height) > 1280
    }

    private func stageFile(at sourceURL: URL,
                           deleteSourceIfTemporary: Bool,
                           completion: @escaping (Result<URL, Error>) -> Void) {
        let ext = sourceURL.pathExtension.isEmpty ? "mov" : sourceURL.pathExtension
        let stagedURL = temporaryOutputURL(extension: ext)

        do {
            if FileManager.default.fileExists(atPath: stagedURL.path) {
                try FileManager.default.removeItem(at: stagedURL)
            }
            try FileManager.default.copyItem(at: sourceURL, to: stagedURL)
            if deleteSourceIfTemporary, sourceURL.path.hasPrefix(NSTemporaryDirectory()) {
                try? FileManager.default.removeItem(at: sourceURL)
            }
            completion(.success(stagedURL))
        } catch {
            completion(.failure(error))
        }
    }

    private func temporaryOutputURL(extension ext: String) -> URL {
        URL(fileURLWithPath: NSTemporaryDirectory())
            .appendingPathComponent(UUID().uuidString)
            .appendingPathExtension(ext)
    }

    private func fileByteCount(at url: URL) -> Int64? {
        return VideoSendPreprocessor.byteCount(at: url)
    }

    private static func byteCount(at url: URL) -> Int64? {
        let values = try? url.resourceValues(forKeys: [.fileSizeKey])
        if let size = values?.fileSize {
            return Int64(size)
        }
        let attributes = try? FileManager.default.attributesOfItem(atPath: url.path)
        return attributes?[.size] as? Int64
    }

    /// KHANDAQ (MED-14): the size of the video an entry stands for while it is prepared; 0 when it cannot be read.
    static func fileBytes(at url: URL) -> Int64 {
        return byteCount(at: url) ?? 0
    }
}

/**
 KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.3): a video the camera of a chat recorded here, fitted into the
 box of Camera quality (OCTCameraQuality.videoBox, either way it stands) at its rate (ceilingKbps), as on Android
 (VideoShrink): its pictures encoded again in H.264 with a key frame every second, its sound and its turn as they were.
 One inside the box goes as it is unless its rate is over the quality's by more than a quarter. Such a video is staged
 under a name of its own (`stagedPrefix`), so its preparation knows it from a video picked from the library, which goes
 by the rules of MED-16.
 */
enum RecordedVideoShrink {
    /// How far over the rate of the quality a video inside the box may be and still go as it is, in percent.
    static let rateMarginPercent: Int64 = 25
    /// The name a video recorded here is staged under starts so; a UUID and its extension follow.
    static let stagedPrefix = "recorded-"

    struct Size: Equatable {
        let width: Int
        let height: Int
    }

    /// What making a video again needs of it: the size its pictures are stored at, their turn (the flag of the file),
    /// its length and its pictures a second. Nil for one without pictures or without a length.
    struct Facts {
        let width: Int
        let height: Int
        let transform: CGAffineTransform
        let durationMs: Int64
        let framesPerSecond: Float

        init?(asset: AVAsset, durationSeconds: Double) {
            guard durationSeconds.isFinite, durationSeconds > 0,
                  let track = asset.tracks(withMediaType: .video).first else {
                return nil
            }
            let stored = track.naturalSize
            width = Int(abs(stored.width).rounded())
            height = Int(abs(stored.height).rounded())
            guard width > 0, height > 0 else {
                return nil
            }
            transform = track.preferredTransform
            durationMs = Int64((durationSeconds * 1000).rounded())
            framesPerSecond = track.nominalFrameRate
        }
    }

    /// Cancel of one making, from any queue.
    final class Job {
        private let lock = NSLock()
        private var cancelled = false

        var isCancelled: Bool {
            lock.lock()
            defer {
                lock.unlock()
            }
            return cancelled
        }

        func cancel() {
            lock.lock()
            cancelled = true
            lock.unlock()
        }
    }

    /// Where stagePickerVideo puts a video recorded here: the temporary folder, `stagedPrefix`, a UUID, `ext`.
    static func stagedURL(extension ext: String) -> URL {
        return URL(fileURLWithPath: NSTemporaryDirectory())
            .appendingPathComponent(stagedPrefix + UUID().uuidString)
            .appendingPathExtension(ext)
    }

    /// Whether `url` is a video the camera of a chat recorded here, as stagePickerVideo staged it: in the temporary
    /// folder, named `stagedPrefix`, a UUID and an extension.
    static func isRecordedHere(_ url: URL) -> Bool {
        guard url.isFileURL, !url.pathExtension.isEmpty else {
            return false
        }
        let folder = URL(fileURLWithPath: NSTemporaryDirectory()).standardizedFileURL.path
        guard url.deletingLastPathComponent().standardizedFileURL.path == folder else {
            return false
        }
        let stem = url.deletingPathExtension().lastPathComponent
        guard stem.hasPrefix(stagedPrefix) else {
            return false
        }
        return UUID(uuidString: String(stem.dropFirst(stagedPrefix.count))) != nil
    }

    /// The size a video of `width` by `height` goes at: fitted into `box` (its long side by its short side) either way
    /// it stands, its proportions kept, each side even; its own size when it fits.
    static func fit(width: Int, height: Int, box: CGSize) -> Size {
        guard width > 0, height > 0 else {
            return Size(width: width, height: height)
        }
        let scale = min(Double(box.width) / Double(max(width, height)), Double(box.height) / Double(min(width, height)))
        guard scale < 1 else {
            return Size(width: width, height: height)
        }
        func side(_ value: Int) -> Int {
            return max(2, Int((Double(value) * scale).rounded()) & ~1)
        }
        return Size(width: side(width), height: side(height))
    }

    /// Whether a video of `bytes` is made again: over the box, or inside it at a rate over `kbps` by more than
    /// `rateMarginPercent`. No for one whose size or length cannot be read.
    static func needed(width: Int, height: Int, durationMs: Int64, bytes: Int64, box: CGSize, kbps: Int) -> Bool {
        guard width > 0, height > 0 else {
            return false
        }
        if fit(width: width, height: height, box: box) != Size(width: width, height: height) {
            return true
        }
        return durationMs > 0 && bytes * 8 * 100 > Int64(kbps) * (100 + rateMarginPercent) * durationMs
    }

    /// The bytes a video of `durationMs` made again at `kbps` is expected to have.
    static func expectedBytes(kbps: Int, durationMs: Int64) -> Int64 {
        return Int64(kbps) * durationMs / 8
    }

    /// The turn of a picture stored at `width` by `height`, as `source` turns the pictures it is made from: the same
    /// turn, moved so that the picture turned starts at the corner, as the camera writes it.
    static func transform(_ source: CGAffineTransform, width: Int, height: Int) -> CGAffineTransform {
        let turn = CGAffineTransform(a: source.a, b: source.b, c: source.c, d: source.d, tx: 0, ty: 0)
        let turned = CGRect(x: 0, y: 0, width: width, height: height).applying(turn)
        return CGAffineTransform(a: turn.a, b: turn.b, c: turn.c, d: turn.d, tx: -turned.minX, ty: -turned.minY)
    }

    /// Writes `asset` made again at `size` and `kbps` into `url` (MP4): its pictures in H.264, a key frame every second,
    /// its sound as it is, no metadata, its turn kept; tells `progress` from 0 to 1 as it goes. False, and no file, when
    /// it could not be read or written, or after `job` was cancelled. Blocks: off the main queue.
    static func make(_ asset: AVAsset, facts: Facts, size: Size, kbps: Int, into url: URL, job: Job,
                     progress: @escaping (Float) -> Void) -> Bool {
        try? FileManager.default.removeItem(at: url)
        guard !job.isCancelled, let reader = try? AVAssetReader(asset: asset),
              let videoTrack = asset.tracks(withMediaType: .video).first else {
            return false
        }
        let pictures = AVAssetReaderTrackOutput(track: videoTrack, outputSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
        ])
        pictures.alwaysCopiesSampleData = false
        guard reader.canAdd(pictures) else {
            return false
        }
        reader.add(pictures)
        let audioTrack = asset.tracks(withMediaType: .audio).first
        let sound = audioTrack.map { AVAssetReaderTrackOutput(track: $0, outputSettings: nil) }
        if let sound = sound {
            guard reader.canAdd(sound) else {
                return false
            }
            reader.add(sound)
        }
        guard let writer = try? AVAssetWriter(outputURL: url, fileType: .mp4) else {
            return false
        }
        writer.shouldOptimizeForNetworkUse = true
        writer.metadata = []
        var compression: [String: Any] = [
            AVVideoAverageBitRateKey: kbps * 1_000,
            AVVideoMaxKeyFrameIntervalDurationKey: 1,
            AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel,
        ]
        if facts.framesPerSecond > 0 {
            compression[AVVideoExpectedSourceFrameRateKey] = Int(facts.framesPerSecond.rounded())
        }
        let videoInput = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: size.width,
            AVVideoHeightKey: size.height,
            AVVideoScalingModeKey: AVVideoScalingModeResizeAspectFill,
            AVVideoCompressionPropertiesKey: compression,
        ])
        videoInput.expectsMediaDataInRealTime = false
        videoInput.transform = RecordedVideoShrink.transform(facts.transform, width: size.width, height: size.height)
        guard writer.canAdd(videoInput) else {
            return false
        }
        writer.add(videoInput)
        var audioInput: AVAssetWriterInput?
        if let track = audioTrack {
            let hint = (track.formatDescriptions.first).map { $0 as! CMFormatDescription }
            let input = AVAssetWriterInput(mediaType: .audio, outputSettings: nil, sourceFormatHint: hint)
            input.expectsMediaDataInRealTime = false
            guard writer.canAdd(input) else {
                return false
            }
            writer.add(input)
            audioInput = input
        }
        guard reader.startReading(), writer.startWriting() else {
            if reader.status == .reading {
                reader.cancelReading()
            }
            if writer.status == .writing {
                writer.cancelWriting()
            }
            try? FileManager.default.removeItem(at: url)
            return false
        }
        writer.startSession(atSourceTime: kCMTimeZero)

        // Each input is pumped on one serial queue. An input that ends, by its last sample, by Cancel or by a writer
        // that stopped, is counted once.
        let seconds = Double(facts.durationMs) / 1000
        var told: Float = 0
        var open = audioInput == nil ? 1 : 2
        var ended: [ObjectIdentifier] = []
        let allEnded = DispatchSemaphore(value: 0)
        let queue = DispatchQueue(label: "khandaq.video.recorded-shrink")
        func end(_ input: AVAssetWriterInput) {
            guard !ended.contains(ObjectIdentifier(input)) else {
                return
            }
            ended.append(ObjectIdentifier(input))
            if writer.status == .writing {
                input.markAsFinished()
            }
            open -= 1
            if open == 0 {
                allEnded.signal()
            }
        }
        func pump(_ input: AVAssetWriterInput, _ output: AVAssetReaderTrackOutput, tells: Bool) {
            input.requestMediaDataWhenReady(on: queue) {
                while input.isReadyForMoreMediaData {
                    guard !job.isCancelled, writer.status == .writing, let sample = output.copyNextSampleBuffer(),
                          input.append(sample) else {
                        end(input)
                        return
                    }
                    if tells, seconds > 0 {
                        let at = CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sample))
                        let share = Float(min(max(at / seconds, 0), 1))
                        if share >= told + 0.01 {
                            told = share
                            progress(share)
                        }
                    }
                }
            }
        }
        progress(0)
        pump(videoInput, pictures, tells: true)
        if let input = audioInput, let output = sound {
            pump(input, output, tells: false)
        }
        // A writer that failed, or one cancelled, may not ask an input again: it is not waited for. Both are stopped on
        // the queue of the inputs, which then end as they are asked.
        while allEnded.wait(timeout: .now() + .milliseconds(250)) == .timedOut {
            if writer.status == .failed || job.isCancelled {
                queue.sync {
                    if reader.status == .reading {
                        reader.cancelReading()
                    }
                    if writer.status == .writing {
                        writer.cancelWriting()
                    }
                }
                try? FileManager.default.removeItem(at: url)
                return false
            }
        }
        // Both inputs ended: nothing more is read or appended.
        guard !job.isCancelled, reader.status == .completed, writer.status == .writing else {
            if reader.status == .reading {
                reader.cancelReading()
            }
            if writer.status == .writing {
                writer.cancelWriting()
            }
            try? FileManager.default.removeItem(at: url)
            return false
        }
        let finished = DispatchSemaphore(value: 0)
        writer.finishWriting {
            finished.signal()
        }
        finished.wait()
        guard writer.status == .completed, !job.isCancelled else {
            try? FileManager.default.removeItem(at: url)
            return false
        }
        progress(1)
        return true
    }
}

/// KHANDAQ (MED-14, parity audit 10.12.2026): a video of ours being made smaller stands in its chat from Send on, as the
/// entry of a file does on Android and the desktop: by its name and size, with the bar of the preparation and Cancel, at
/// the end of the log, until the entry the core makes takes its place or it is cancelled or refused. It was a banner over
/// the log. One video of a chat is prepared at a time, so a chat has one such entry at most.
struct VideoPreparationEntry: Equatable {
    let number: Int
    let fileName: String
    let bytes: Int64
    var progress: Float
}

/// The videos being prepared, by chat, for their screens (main queue; `update` may come from any queue).
final class VideoPreparationBoard {
    static let shared = VideoPreparationBoard()
    /// Posted on the main queue when the entry of a chat came, moved or went; userInfo["chatId"].
    static let didChange = Notification.Name("khandaq.videoPreparation.didChange")

    private var entries: [String: VideoPreparationEntry] = [:]
    private var cancels: [Int: () -> Void] = [:]
    private var lastNumber = 0

    /// The entry of the video `chatId` prepares; nil for none. Main queue.
    func entry(chatId: String) -> VideoPreparationEntry? {
        return entries[chatId]
    }

    /// The video of `chatId` starts being prepared; returns the number of its entry. Main queue.
    @discardableResult
    func start(chatId: String, fileName: String, bytes: Int64, onCancel: @escaping () -> Void) -> Int {
        lastNumber += 1
        let number = lastNumber
        if let old = entries[chatId] {
            cancels[old.number] = nil
        }
        entries[chatId] = VideoPreparationEntry(number: number, fileName: fileName, bytes: max(0, bytes), progress: 0)
        cancels[number] = onCancel
        post(chatId)
        return number
    }

    /// How far the preparation of the entry `number` came; from any queue.
    func update(_ number: Int, progress: Float) {
        DispatchQueue.main.async {
            guard let (chatId, entry) = self.entries.first(where: { $0.value.number == number }) else {
                return
            }
            let clamped = min(max(progress, 0), 1)
            guard abs(clamped - entry.progress) >= 0.005 || clamped == 1 else {
                return
            }
            self.entries[chatId]?.progress = clamped
            self.post(chatId)
        }
    }

    /// The entry `number` goes: its video went, failed or was cancelled. Main queue.
    func end(_ number: Int) {
        guard let (chatId, _) = entries.first(where: { $0.value.number == number }) else {
            return
        }
        entries[chatId] = nil
        cancels[number] = nil
        post(chatId)
    }

    /// Cancel on the entry `number`: its preparation stops, and the entry goes. Main queue.
    func cancel(_ number: Int) {
        let onCancel = cancels[number]
        end(number)
        onCancel?()
    }

    /// KHANDAQ (task 18, I9): another space opens: every entry goes, with its Cancel. Main queue.
    func reset() {
        let chats = Array(entries.keys)
        entries = [:]
        cancels = [:]
        chats.forEach(post)
    }

    private func post(_ chatId: String) {
        NotificationCenter.default.post(name: VideoPreparationBoard.didChange, object: self, userInfo: ["chatId": chatId])
    }
}

/// KHANDAQ (MED-14): the entry of a video of ours being made smaller, drawn as the entry of a file of ours under way (an
/// outgoing file cell): "Video" with its size, "Preparing video..." with the bar of the preparation, and Cancel. It
/// stands at the end of the log of its chat (ChatLogEnd).
final class VideoPreparationEntryView: UIView {
    let cell = ChatOutgoingFileCell(style: .default, reuseIdentifier: nil)
    private(set) var entry: VideoPreparationEntry?
    private var cellHeight: NSLayoutConstraint?

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "chat.videoPreparation"
        cell.selectionStyle = .none
        cell.backgroundColor = .clear
        cell.contentView.backgroundColor = .clear
        cell.translatesAutoresizingMaskIntoConstraints = false
        addSubview(cell)
        cellHeight = cell.heightAnchor.constraint(equalToConstant: 0)
        NSLayoutConstraint.activate([
            cell.topAnchor.constraint(equalTo: topAnchor),
            cell.bottomAnchor.constraint(equalTo: bottomAnchor),
            cell.leadingAnchor.constraint(equalTo: leadingAnchor),
            cell.trailingAnchor.constraint(equalTo: trailingAnchor),
            cellHeight!,
        ])
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Its video went, failed or was cancelled.
    func clear() {
        entry = nil
    }

    /// Draws `entry` at `width`; Cancel calls `onCancel`.
    func show(_ entry: VideoPreparationEntry, theme: Theme, width: CGFloat, onCancel: @escaping () -> Void) {
        if self.entry?.number == entry.number, self.entry?.fileName == entry.fileName, cell.bounds.width == width {
            self.entry = entry
            cell.updateProgress(CGFloat(entry.progress))
            return
        }
        self.entry = entry
        let model = ChatOutgoingFileCellModel()
        model.fileName = entry.fileName
        model.fileSizeBytes = entry.bytes
        model.fileSize = AirByteSize.text(entry.bytes)
        model.fileUTI = kUTTypeMovie as String
        model.state = .loading
        model.transferProgress = entry.progress
        model.preparingNote = String(localized: "video_send_preparing")
        model.cancelHandle = onCancel
        cell.setupWithTheme(theme, model: model)
        cell.updateProgress(CGFloat(entry.progress))
        let size = cell.systemLayoutSizeFitting(CGSize(width: width, height: UILayoutFittingCompressedSize.height),
                                                withHorizontalFittingPriority: .required,
                                                verticalFittingPriority: .fittingSizeLevel)
        cellHeight?.constant = ceil(size.height)
        cell.frame = CGRect(x: 0, y: 0, width: width, height: ceil(size.height))
        cell.layoutIfNeeded()
    }
}

/// KHANDAQ (MED-14): what stands at the end of the log, under its newest entry: the entry of a video being prepared, then
/// a note of the screen (the connection of a group). The log is flipped, so its header stands at its end, turned back.
enum ChatLogEnd {
    static func install(_ parts: [UIView], in tableView: UITableView) {
        guard !parts.isEmpty else {
            if tableView.tableHeaderView != nil {
                tableView.tableHeaderView = nil
            }
            return
        }
        let width = tableView.bounds.width
        let stack = UIStackView(arrangedSubviews: parts)
        stack.axis = .vertical
        stack.translatesAutoresizingMaskIntoConstraints = false
        let container = UIView()
        container.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: container.topAnchor),
            stack.bottomAnchor.constraint(equalTo: container.bottomAnchor),
            stack.leadingAnchor.constraint(equalTo: container.leadingAnchor),
            stack.trailingAnchor.constraint(equalTo: container.trailingAnchor),
        ])
        let height = ceil(container.systemLayoutSizeFitting(CGSize(width: width, height: 0),
                                                            withHorizontalFittingPriority: .required,
                                                            verticalFittingPriority: .fittingSizeLevel).height)
        container.frame = CGRect(x: 0, y: 0, width: width, height: height)
        container.layoutIfNeeded()
        container.transform = tableView.transform
        tableView.tableHeaderView = container
    }
}

/// Lightweight banner while a video is being prepared — does not block the chat UI.
final class VideoSendProgressOverlay {
    static let shared = VideoSendProgressOverlay()

    private var passthroughHost: TouchPassthroughView?
    private var bannerView: UIView?
    private var progressView: UIProgressView?
    private var label: UILabel?
    private var cancelHandler: (() -> Void)?
    /// KHANDAQ (large media): which banner is up (main queue), so that the end of an older job does not
    /// take down the banner of a newer one.
    private var shownBanner = 0
    private let bannerNumbers = NSLock()
    private var lastBanner = 0

    private init() {}

    /// KHANDAQ (tester 8265): a banner is up (main queue). Loading more media for the send preview then goes
    /// without one of its own, which would take the place of this one for good.
    var isShown: Bool {
        return bannerView != nil
    }

    /// Puts the banner up in place of any other and returns its number for `update` and `hide`.
    @discardableResult
    func show(on viewController: UIViewController,
              message: String,
              onCancel: (() -> Void)? = nil) -> Int {
        bannerNumbers.lock()
        lastBanner += 1
        let number = lastBanner
        bannerNumbers.unlock()
        DispatchQueue.main.async {
            // KHANDAQ (large media): taken down here and now. hide() goes through the main queue, so
            // called from here it ran after the new banner was up and took that one down at once.
            self.removeBanner()

            let host = TouchPassthroughView(frame: viewController.view.bounds)
            host.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            host.backgroundColor = .clear

            let banner = UIView()
            banner.backgroundColor = UIColor.black.withAlphaComponent(0.82)
            banner.layer.cornerRadius = 12
            banner.translatesAutoresizingMaskIntoConstraints = false

            let messageLabel = UILabel()
            messageLabel.text = message
            messageLabel.textColor = .white
            messageLabel.font = KQFont.font(.label, weight: 400)
            messageLabel.numberOfLines = 2
            messageLabel.translatesAutoresizingMaskIntoConstraints = false

            let progress = UIProgressView(progressViewStyle: .default)
            progress.progressTintColor = .white
            progress.trackTintColor = UIColor.white.withAlphaComponent(0.35)
            progress.translatesAutoresizingMaskIntoConstraints = false

            let cancelButton = UIButton(type: .system)
            cancelButton.setTitle(String(localized: "video_send_cancel"), for: .normal)
            cancelButton.setTitleColor(.white, for: .normal)
            cancelButton.titleLabel?.font = KQFont.font(.label, weight: 400)
            cancelButton.translatesAutoresizingMaskIntoConstraints = false
            cancelButton.addTarget(self, action: #selector(VideoSendProgressOverlay.cancelTapped), for: .touchUpInside)

            banner.addSubview(messageLabel)
            banner.addSubview(progress)
            banner.addSubview(cancelButton)
            host.addSubview(banner)
            viewController.view.addSubview(host)

            let guide = viewController.view.safeAreaLayoutGuide
            NSLayoutConstraint.activate([
                banner.leadingAnchor.constraint(equalTo: guide.leadingAnchor, constant: 12),
                banner.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -12),
                banner.bottomAnchor.constraint(equalTo: guide.bottomAnchor, constant: -72),

                messageLabel.topAnchor.constraint(equalTo: banner.topAnchor, constant: 12),
                messageLabel.leadingAnchor.constraint(equalTo: banner.leadingAnchor, constant: 14),
                messageLabel.trailingAnchor.constraint(lessThanOrEqualTo: cancelButton.leadingAnchor, constant: -8),

                cancelButton.centerYAnchor.constraint(equalTo: messageLabel.centerYAnchor),
                cancelButton.trailingAnchor.constraint(equalTo: banner.trailingAnchor, constant: -12),

                progress.topAnchor.constraint(equalTo: messageLabel.bottomAnchor, constant: 10),
                progress.leadingAnchor.constraint(equalTo: banner.leadingAnchor, constant: 14),
                progress.trailingAnchor.constraint(equalTo: banner.trailingAnchor, constant: -14),
                progress.bottomAnchor.constraint(equalTo: banner.bottomAnchor, constant: -12)
            ])

            self.passthroughHost = host
            self.bannerView = banner
            self.progressView = progress
            self.label = messageLabel
            self.cancelHandler = onCancel
            self.shownBanner = number
        }
        return number
    }

    /// The progress of the banner shown; with a number, only while that banner is the one shown.
    func update(progress: Float, banner: Int? = nil) {
        DispatchQueue.main.async {
            guard banner == nil || banner == self.shownBanner else {
                return
            }
            self.progressView?.setProgress(progress, animated: true)
        }
    }

    /// Takes the banner down; with a number, only while that banner is the one shown.
    func hide(banner: Int? = nil) {
        DispatchQueue.main.async {
            guard banner == nil || banner == self.shownBanner else {
                return
            }
            self.removeBanner()
        }
    }

    /// KHANDAQ (task 18, I9): another space opens: the banner goes now, with its Cancel, and so does one put up before
    /// this and still on its way to the main queue. Main queue only.
    func reset() {
        removeBanner()
        hide()
    }

    /// Main queue only.
    private func removeBanner() {
        passthroughHost?.removeFromSuperview()
        passthroughHost = nil
        bannerView = nil
        progressView = nil
        label = nil
        cancelHandler = nil
        shownBanner = 0
    }

    @objc private func cancelTapped() {
        cancelHandler?()
    }
}

/// Passes touches through except on interactive subviews (banner).
private final class TouchPassthroughView: UIView {
    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        let hit = super.hitTest(point, with: event)
        return hit === self ? nil : hit
    }
}

/// KHANDAQ (large media): what the photo picker hands over, loaded for the send preview. A big video,
/// or one still in iCloud, can take a long while to arrive: once that is more than a moment, the banner
/// says so, with the progress and Cancel. Each item keeps the place it was chosen in. A video is copied
/// into app storage inside its provider's completion, as the picker's temporary file is gone once that
/// returns.
@available(iOS 14.0, *)
enum PickedMediaLoader {
    struct Loaded {
        /// In the order of the picker's results; an item that could not be loaded is left out.
        let items: [MediaSendPreviewItem]
        /// Why the copy of a chosen video failed (too large, no room), for the first one that did.
        let stagingError: Error?
        /// KHANDAQ (task 14): the names of the chosen items the library gave nothing for (most often
        /// one in iCloud that did not download). They were left out without a word.
        var notTaken: [String] = []

        /// What to say about the items left out: the copy's error first, then the ones not taken; nil
        /// when every item came.
        var problem: Error? {
            if let stagingError = stagingError {
                return stagingError
            }
            return notTaken.isEmpty ? nil : VideoSendError.notTaken(names: notTaken)
        }
    }

    /// KHANDAQ (task 14): what was chosen and not taken, said over whatever is on screen: a file over the
    /// limit as a file not sent, anything else as a file not taken. `problem` nil says it in general.
    static func showProblem(_ problem: Error?) {
        let words = (problem as? LocalizedError)?.errorDescription
        var title = String(localized: "error_failed_pick_media")
        if let videoError = problem as? VideoSendError, videoError.isFinal {
            title = String(localized: "error_failed_send_file")
        }
        UIAlertController.showWithTitle(title,
                                        message: words ?? String(localized: "error_try_again_message"),
                                        retryBlock: nil)
    }

    /// How long loading goes on before the banner comes up: a photo on the phone is there before that.
    static let bannerDelay: TimeInterval = 0.3

    /// The types a chat loads as a video (ChatInputViewManager.movieTypeIdentifiers).
    static let movieTypes = [kUTTypeMovie as String, kUTTypeMPEG4 as String, kUTTypeVideo as String]

    /// KHANDAQ (tester 8263): the name a picked video goes by. The picker suggests it without its extension
    /// ("Clip"), and Saved Messages keeps the video under that name: a file without one was shown as a file
    /// of data, and QuickLook had nothing for it but its share button. The extension is the one of the copy,
    /// which is the picker's.
    static func videoFileName(suggested: String?, staged: URL) -> String? {
        guard let suggested = suggested, !suggested.isEmpty else {
            return nil
        }
        let ext = staged.pathExtension
        guard !ext.isEmpty, (suggested as NSString).pathExtension.lowercased() != ext.lowercased() else {
            return suggested
        }
        return suggested + "." + ext
    }

    /// KHANDAQ (tester 8265): the photo library picker of a chat with a person, for its Gallery and for "Add"
    /// on the send preview alike: photos and videos, up to `selectionLimit` of them.
    static func libraryPicker(selectionLimit: Int, delegate: PHPickerViewControllerDelegate) -> PHPickerViewController {
        var configuration = PHPickerConfiguration()
        configuration.filter = .any(of: [.images, .videos])
        configuration.selectionLimit = selectionLimit
        // KHANDAQ (task 14, DESIGN-media-albums.md 1.1): the picker numbers what is chosen, in the order the preview
        // keeps; one pick at a time has nothing to number.
        if selectionLimit != 1 {
            configuration.selection = .ordered
        }
        // KHANDAQ (large media): the file as it is in the library. With the default the system may
        // transcode a video before handing it over, a long wait for a big one, while the app
        // transcodes it anyway when it is large (VideoSendPreprocessor, to HEVC) and re-encodes
        // every photo as JPEG.
        configuration.preferredAssetRepresentationMode = .current

        let picker = PHPickerViewController(configuration: configuration)
        picker.delegate = delegate
        return picker
    }

    /// `completion` runs on the main queue once every item has answered, unless the person cancelled
    /// from the banner: the videos copied by then are removed and nothing is reported. `bannerHost` nil
    /// loads without the banner (another one is up, for a video being prepared).
    static func load(_ results: [PHPickerResult],
                     movieTypes: [String],
                     bannerHost: UIViewController?,
                     message: String,
                     completion: @escaping (Loaded) -> Void) {
        let count = results.count
        var slots = [MediaSendPreviewItem?](repeating: nil, count: count)
        var stagingError: Error?
        var notTaken = [String?](repeating: nil, count: count)
        let lock = NSLock()
        let group = DispatchGroup()
        let progress = Progress(totalUnitCount: Int64(max(count, 1)))

        func store(_ item: MediaSendPreviewItem?, at index: Int, error: Error? = nil) {
            lock.lock()
            slots[index] = item
            if stagingError == nil {
                stagingError = error
            }
            lock.unlock()
        }

        func missed(_ name: String?, at index: Int) {
            lock.lock()
            notTaken[index] = name ?? ""
            lock.unlock()
        }

        for (index, result) in results.enumerated() {
            let provider = result.itemProvider
            if let movieType = movieTypes.first(where: { provider.hasItemConformingToTypeIdentifier($0) }) {
                group.enter()
                let loading = provider.loadFileRepresentation(forTypeIdentifier: movieType) { url, _ in
                    defer { group.leave() }
                    guard let url = url else {
                        missed(provider.suggestedName, at: index)
                        return
                    }
                    do {
                        let staged = try VideoSendPreprocessor.shared.stagePickerVideo(at: url)
                        store(.video(staged, fileName: videoFileName(suggested: provider.suggestedName, staged: staged)),
                              at: index)
                    }
                    catch {
                        store(nil, at: index, error: VideoSendError.picked(error, name: provider.suggestedName))
                    }
                }
                progress.addChild(loading, withPendingUnitCount: 1)
            }
            else if provider.canLoadObject(ofClass: UIImage.self) {
                group.enter()
                let loading = provider.loadObject(ofClass: UIImage.self) { object, _ in
                    defer { group.leave() }
                    if let image = object as? UIImage {
                        store(.image(image, fileName: nil), at: index)
                    }
                    else {
                        missed(provider.suggestedName, at: index)
                    }
                }
                progress.addChild(loading, withPendingUnitCount: 1)
            }
            else {
                progress.completedUnitCount += 1
            }
        }

        // The rest on the main queue.
        var finished = false
        var cancelled = false
        var banner: Int?
        var ticker: Timer?
        if let host = bannerHost {
            DispatchQueue.main.asyncAfter(deadline: .now() + bannerDelay) {
                guard !finished, !cancelled else {
                    return
                }
                banner = VideoSendProgressOverlay.shared.show(on: host, message: message, onCancel: {
                    cancelled = true
                    progress.cancel()
                    VideoSendProgressOverlay.shared.hide()
                })
                ticker = Timer.scheduledTimer(withTimeInterval: 0.2, repeats: true) { _ in
                    VideoSendProgressOverlay.shared.update(progress: Float(progress.fractionCompleted), banner: banner)
                }
            }
        }

        group.notify(queue: .main) {
            finished = true
            ticker?.invalidate()
            if let banner = banner {
                VideoSendProgressOverlay.shared.hide(banner: banner)
            }
            let items = slots.compactMap { $0 }
            guard !cancelled else {
                for case .video(let url, _) in items {
                    try? FileManager.default.removeItem(at: url)
                }
                return
            }
            // After Cancel nothing was missed: the loads were stopped.
            completion(Loaded(items: items, stagingError: stagingError, notTaken: notTaken.compactMap { $0 }))
        }
    }
}

/// Background thumbnail + duration for inline video bubbles in chat, and the reading of a photo's size
/// and preview. Neither depends on how large the file is.
enum ChatFileMediaLoader {
    private static let queue = DispatchQueue(label: "khandaq.chat.filemedia", qos: .utility)
    /// The preview of each video as loadPreview read it: its first frame and its length together. The
    /// cache had kept the frame alone, so a video bound again from it (a reaction, a message coming in,
    /// a scroll back) lost the length in its corner (0.2.61).
    private static let previewCache = NSCache<NSString, CachedPreview>()

    struct Preview {
        let image: UIImage
        /// The length of the video; nil when it is not known.
        let seconds: TimeInterval?

        /// The length in its corner, in the digits of the app's language as it is now (UX-1, CNT-10): the cache
        /// outlives a switch of the language.
        var durationText: String? {
            return seconds.map { String(timeInterval: $0) }
        }
    }

    /// A preview as NSCache holds it: an object.
    private final class CachedPreview {
        let preview: Preview

        init(_ preview: Preview) {
            self.preview = preview
        }
    }

    static func isVideoFile(uti: String?, fileName: String?) -> Bool {
        if let uti = uti {
            let cf = uti as CFString
            if UTTypeConformsTo(cf, kUTTypeMovie) || UTTypeConformsTo(cf, kUTTypeVideo) || UTTypeConformsTo(cf, kUTTypeMPEG4) {
                return true
            }
        }

        guard let ext = fileName?.split(separator: ".").last?.lowercased() else {
            return false
        }

        switch ext {
            // KHANDAQ (#120): include MPEG-1/2 (.mpg/.mpeg) and other common containers — a sent .MPG
            // with no stored UTI was falling through to the generic-file bubble.
            // KHANDAQ (28.12.2026): neither .m2ts nor .mts. iOS knows no type for them, so their push and the list of
            // chats name them a file (OCTPushPreview.kindForFileName); whatever takes a video by this list (the log,
            // the gallery of the chat, Save, a forward) names them so too. Android takes them for a video by the type
            // its phone's table gives them (API 34; docs/PUSH_PREVIEWS.md "Kinds from a file").
            case "mov", "mp4", "m4v", "avi", "mkv", "webm", "mpg", "mpeg", "mpe", "3gp", "3gpp", "wmv", "flv", "ts":
                return true
            default:
                return false
        }
    }

    /// KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): whether a file of this type and name is drawn as a picture
    /// once it is here: an image by its type, but an AVIF only where the device decodes it (LargeFileRules.decodesAVIF,
    /// iOS 16), by the rule and not by whether the system's table of types names AVIF an image on iOS 15. KHANDAQ
    /// (28.12.2026): an SVG never, by its name (LargeFileRules.svgNames) or its type.
    static func isDrawnImage(uti: String?, fileName: String?) -> Bool {
        return isDrawnImage(uti: uti, fileName: fileName, decodesAVIF: LargeFileRules.decodesAVIF)
    }

    /// As `isDrawnImage(uti:fileName:)` on a device that decodes AVIF (`decodesAVIF`) or not.
    static func isDrawnImage(uti: String?, fileName: String?, decodesAVIF: Bool) -> Bool {
        guard let uti = uti, UTTypeConformsTo(uti as CFString, kUTTypeImage) else {
            return false
        }
        let ext = ((NameDisplay.text(fileName) ?? "") as NSString).pathExtension.lowercased()
        if LargeFileRules.svgNames.contains(ext) || UTType(uti)?.conforms(to: .svg) == true {
            return false
        }
        if ext == LargeFileRules.avif || uti == "public.avif" {
            return decodesAVIF
        }
        return true
    }

    /// KHANDAQ (inbox #28, 28.11): the UTI of a file message: the one it kept, or the one of its name's extension. An
    /// outgoing file often kept none (#120), so a sent photo or video is told by its name, as both conversations and
    /// the preview of a chat tell it.
    static func inferredUTI(for messageFile: OCTMessageFile) -> String? {
        if let uti = messageFile.fileUTI, !uti.isEmpty {
            return uti
        }
        // KHANDAQ (names, docs/NAMES.md §8): the type of the name as it is shown, not of what a bidi control hides.
        guard let fileName = NameDisplay.text(messageFile.fileName) else {
            return nil
        }
        let ext = (fileName as NSString).pathExtension
        guard !ext.isEmpty,
              let uti = UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension, ext as CFString, nil)?
                .takeRetainedValue() as String? else {
            return nil
        }
        return uti
    }

    /// The pixel size of a photo as it is seen: a photo turned by its EXIF orientation (a portrait taken
    /// with the phone on its side) is as tall as it is shown, not as it is stored. Reads the header only.
    static func imagePixelSize(at path: String) -> CGSize? {
        let options = [kCGImageSourceShouldCache: false] as CFDictionary
        // KHANDAQ (task 18, I8): a photo of the open second space is read in memory (SpaceMedia).
        guard let source = SpaceMedia.imageSource(path, options: options),
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, options) as? [CFString: Any],
              let width = (props[kCGImagePropertyPixelWidth] as? NSNumber)?.doubleValue,
              let height = (props[kCGImagePropertyPixelHeight] as? NSNumber)?.doubleValue,
              width > 0, height > 0 else {
            return nil
        }
        // Orientations 5 to 8 turn the picture by a quarter.
        let orientation = (props[kCGImagePropertyOrientation] as? NSNumber)?.intValue ?? 1
        return (5...8).contains(orientation) ? CGSize(width: height, height: width) : CGSize(width: width, height: height)
    }

    /// A photo of any size read down to `maxPixelSide` on its longer side and turned by its EXIF
    /// orientation. ImageIO decodes only what the smaller picture needs, so a camera original of tens of
    /// megabytes costs the memory of its preview, where UIImage(contentsOfFile:) decoded all of it.
    static func downsampledImage(at path: String, maxPixelSide: CGFloat) -> UIImage? {
        let sourceOptions = [kCGImageSourceShouldCache: false] as CFDictionary
        guard maxPixelSide >= 1,
              let source = SpaceMedia.imageSource(path, options: sourceOptions) else {
            return nil
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: Int(maxPixelSide.rounded(.up)),
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            return nil
        }
        return UIImage(cgImage: image)
    }

    /// The longer side the photo at `path` is read down to, so that it covers `box`, in pixels, as a view filled with
    /// it draws it, cut to its middle: read to the box's longer side, a photo of another shape would be drawn larger
    /// than it was read, blurred. A panorama stops at three times the box's longer side; a photo that gives no size is
    /// read to that side. KHANDAQ (MED-29): the tiles of the gallery; (MED-28b) the cells of an album.
    static func longerSide(ofPhotoAt path: String, covering box: CGSize) -> CGFloat {
        let most = max(box.width, box.height)
        guard let photo = imagePixelSize(at: path) else {
            return most
        }
        let scale = max(box.width / photo.width, box.height / photo.height)
        return min(max(photo.width, photo.height) * scale, 3 * most)
    }

    /// The preview of `path` kept; a circle's (`circle`) is its cover (task 47), kept apart from the picture of the
    /// same file as a video.
    static func cachedPreview(for path: String, circle: Bool = false) -> Preview? {
        return previewCache.object(forKey: cacheKey(path, circle: circle))?.preview
    }

    private static func cacheKey(_ path: String, circle: Bool) -> NSString {
        return (circle ? path + "|cover" : path) as NSString
    }

    /// KHANDAQ (task 18, I9): another space opens: the previews of its videos, kept by file, go.
    static func forgetPreviews() {
        previewCache.removeAllObjects()
    }

    /// The preview of the video at `path`: its picture and its length; for a circle (`circle`, task 47,
    /// docs/VIDEO-MESSAGES.md section 5) its cover in the place of its picture.
    static func loadPreview(at path: String, circle: Bool = false, completion: @escaping (Preview?) -> Void) {
        if let cached = cachedPreview(for: path, circle: circle) {
            DispatchQueue.main.async {
                completion(cached)
            }
            return
        }

        queue.async {
            guard FileManager.default.fileExists(atPath: path) else {
                DispatchQueue.main.async { completion(nil) }
                return
            }

            // KHANDAQ (task 18, I8): a video of the open second space is read through its resource loader.
            let asset = SpaceMedia.asset(path, options: [AVURLAssetPreferPreciseDurationAndTimingKey: false])
            let generator = AVAssetImageGenerator(asset: asset)
            generator.appliesPreferredTrackTransform = true
            generator.maximumSize = CGSize(width: 360, height: 360)

            let length = CMTimeGetSeconds(asset.duration)
            let seconds: TimeInterval? = length.isFinite && length > 0 ? length : nil
            let taken = circle ? cover(of: generator, seconds: seconds) : picture(of: generator, seconds: seconds)
            guard let frame = taken else {
                DispatchQueue.main.async { completion(nil) }
                return
            }

            let preview = Preview(image: UIImage(cgImage: frame), seconds: seconds)
            previewCache.setObject(CachedPreview(preview), forKey: cacheKey(path, circle: circle))

            DispatchQueue.main.async {
                completion(preview)
            }
        }
    }

    /// KHANDAQ (owner's screenshot of 22.12.2026, docs/LARGE-FILES.md section 11.1): where the picture of a video is
    /// read, in this order: its first frame, the frame at 1 s, its middle (Android's VideoPreview.frameOf takes the
    /// first frame, the sync frame nearest to 1 s, then a frame the extractor finds representative). The middle only
    /// when the length is known and over 2 s.
    static func frameTimes(seconds: TimeInterval?) -> [TimeInterval] {
        var times: [TimeInterval] = [0, 1]
        if let seconds = seconds, seconds.isFinite, seconds > 2 {
            times.append(seconds / 2)
        }
        return times
    }

    /// The side of the copy of a frame `brightnessSpread` reads, in pixels.
    static let blankSampleSide = 32
    /// The spread of brightness under which a frame is blank, of 255.
    static let blankSpread: Double = 6

    /// The spread of the brightness of a frame: the standard deviation of 0.299 R + 0.587 G + 0.114 B (0 to 255) over
    /// the pixels of a copy of it `blankSampleSide` pixels a side, in sRGB; nil when no copy can be drawn.
    static func brightnessSpread(of frame: CGImage) -> Double? {
        let side = blankSampleSide
        var pixels = [UInt8](repeating: 0, count: side * side * 4)
        let drawn: Bool = pixels.withUnsafeMutableBytes { buffer in
            guard let space = CGColorSpace(name: CGColorSpace.sRGB),
                  let context = CGContext(data: buffer.baseAddress, width: side, height: side, bitsPerComponent: 8,
                                          bytesPerRow: side * 4, space: space,
                                          bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else {
                return false
            }
            // Each pixel of the copy is the mean of its part of the frame, not one pixel of it picked out.
            context.interpolationQuality = .medium
            context.draw(frame, in: CGRect(x: 0, y: 0, width: side, height: side))
            return true
        }
        guard drawn else {
            return nil
        }
        var sum = 0.0
        var squares = 0.0
        for start in stride(from: 0, to: pixels.count, by: 4) {
            let brightness = 0.299 * Double(pixels[start]) + 0.587 * Double(pixels[start + 1])
                + 0.114 * Double(pixels[start + 2])
            sum += brightness
            squares += brightness * brightness
        }
        let count = Double(side * side)
        let mean = sum / count
        return max(0, squares / count - mean * mean).squareRoot()
    }

    /// Whether a frame is nearly one colour, as the opening of a video that fades in from white or black, or a screen
    /// recording that starts on a page still loading, is: its `brightnessSpread` is under `blankSpread`. Such a frame is
    /// not the picture of the video (section 11.1); one no copy of which can be drawn is taken as it is.
    static func isBlank(_ frame: CGImage) -> Bool {
        guard let spread = brightnessSpread(of: frame) else {
            return false
        }
        return spread < blankSpread
    }

    /// The picture of a video: the first frame of `frameTimes` that is read and is not blank; the first one read when
    /// every one is blank (a video of one colour shows that colour); nil when none is read (the box then shows the plate
    /// of a video with its play mark).
    static func picture(of generator: AVAssetImageGenerator, seconds: TimeInterval?) -> CGImage? {
        var firstRead: CGImage?
        for (index, time) in frameTimes(seconds: seconds).enumerated() {
            // The first frame as near to the start as the file has one; a later one at its time or after it, never the
            // frame before it, which may be the first again.
            generator.requestedTimeToleranceBefore = index == 0 ? kCMTimePositiveInfinity : kCMTimeZero
            generator.requestedTimeToleranceAfter = kCMTimePositiveInfinity
            guard let frame = try? generator.copyCGImage(at: CMTime(seconds: time, preferredTimescale: 600),
                                                         actualTime: nil) else {
                continue
            }
            if !isBlank(frame) {
                return frame
            }
            if firstRead == nil {
                firstRead = frame
            }
        }
        return firstRead
    }

    /// KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 5): the cover of a circle, its picture wherever it stands still:
    /// the frame `VideoMessage.coverMs` says (a second in, or its middle), decoded exactly there; its first frame when
    /// that one is blank or cannot be read, or the length is not known; the blank one when the first frame cannot be
    /// read either. A camera that has only just started gives the first frames of a circle dark, which its first frame
    /// showed (Android's VideoPreview.coverOf; objcTox's tail of a circle takes the same).
    static func cover(of generator: AVAssetImageGenerator, seconds: TimeInterval?) -> CGImage? {
        let durationMs = seconds.map { $0.isFinite && $0 > 0 ? Int(min($0, 86_400) * 1_000) : 0 } ?? 0
        let atMs = VideoMessage.coverMs(durationMs: durationMs)
        var cover: CGImage?
        if atMs > 0 {
            generator.requestedTimeToleranceBefore = kCMTimeZero
            generator.requestedTimeToleranceAfter = kCMTimeZero
            cover = try? generator.copyCGImage(at: CMTime(seconds: Double(atMs) / 1_000, preferredTimescale: 1_000),
                                               actualTime: nil)
            if let cover = cover, !isBlank(cover) {
                return cover
            }
        }
        generator.requestedTimeToleranceBefore = kCMTimePositiveInfinity
        generator.requestedTimeToleranceAfter = kCMTimePositiveInfinity
        return (try? generator.copyCGImage(at: kCMTimeZero, actualTime: nil)) ?? cover
    }

    /// What the chat draws a file as (drawnKind).
    enum DrawnKind {
        case photo
        case video
    }

    /// KHANDAQ (28.12.2026, GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): what the chat draws a file as, by its
    /// name and its type alone (the type it kept or its name's, inferredUTI), as the log takes a picture
    /// (inlineMediaSize): audio and a voice note never, first (isAudioOrVoice); then a photo by isDrawnImage, an AVIF
    /// where the device decodes it (`decodesAVIF`); then a video by isVideoFile; nil for any other file, and for one
    /// whose type says nothing, which the log reads by its bytes and this never does. `filePath` tells a voice note
    /// that has no name, by the last part of its path. The one rule of the place of a caption in a group with topics
    /// (ForumTopicPlacer, with no path) and of Save to phone (ChatMessageMenu.isPicture). It reads no file and asks
    /// nothing of the main thread: the placer asks it on the queue of the realm manager, in the write of a row.
    static func drawnKind(uti: String?, fileName: String?, filePath: String?,
                          decodesAVIF: Bool = LargeFileRules.decodesAVIF) -> DrawnKind? {
        if isAudioOrVoice(uti: uti, fileName: fileName, filePath: filePath) {
            return nil
        }
        if isDrawnImage(uti: uti, fileName: fileName, decodesAVIF: decodesAVIF) {
            return .photo
        }
        return isVideoFile(uti: uti, fileName: fileName) ? .video : nil
    }

    /// KHANDAQ (28.12.2026, GRP-16): whether a file is audio by its type or a voice note by its name, by the last part
    /// of `filePath` when it has none (VoiceMessageHelper.isVoiceMessage): the chat draws it as no picture, by its
    /// bytes neither, so drawnKind asks it first, as inlineMediaSize does.
    static func isAudioOrVoice(uti: String?, fileName: String?, filePath: String?) -> Bool {
        return uti.flatMap { UTType($0) }?.conforms(to: .audio) == true
            || VoiceMessageHelper.isVoiceMessage(fileName: fileName, filePath: filePath)
    }
}

/// Alerts when an active file transfer stops reporting progress.
final class FileTransferStallWatcher {
    static let shared = FileTransferStallWatcher()

    /// KHANDAQ (0.2.57): longer than toxcore's friend timeout (32 s). A transfer whose connection went quiet then
    /// waits for the connection and goes on by itself once it is back (OCTSubmanagerFilesImpl); at 30 s the
    /// watcher cancelled it first. As long as objcTox's own download watchdog.
    static let stallInterval: TimeInterval = 90

    private var timers: [String: Timer] = [:]
    private var handlers: [String: () -> Void] = [:]

    private init() {}

    func track(messageId: String, onStall: @escaping () -> Void) {
        DispatchQueue.main.async {
            self.handlers[messageId] = onStall
            self.resetTimer(for: messageId)
        }
    }

    func progressReceived(for messageId: String) {
        DispatchQueue.main.async {
            guard self.handlers[messageId] != nil else {
                return
            }
            self.resetTimer(for: messageId)
        }
    }

    func stop(messageId: String) {
        DispatchQueue.main.async {
            self.timers[messageId]?.invalidate()
            self.timers.removeValue(forKey: messageId)
            self.handlers.removeValue(forKey: messageId)
        }
    }

    /// KHANDAQ (task 18, I9): another space opens: no transfer of the closed one is watched and none of its handlers
    /// runs, also one handed to the main queue before this. Main queue only.
    func stopAll() {
        forgetAll()
        DispatchQueue.main.async {
            self.forgetAll()
        }
    }

    private func forgetAll() {
        timers.values.forEach { $0.invalidate() }
        timers.removeAll()
        handlers.removeAll()
    }

    private func resetTimer(for messageId: String) {
        timers[messageId]?.invalidate()
        timers[messageId] = Timer.scheduledTimer(withTimeInterval: Self.stallInterval, repeats: false) { [weak self] _ in
            guard let self = self else {
                return
            }
            let handler = self.handlers[messageId]
            self.stop(messageId: messageId)
            handler?()
        }
    }
}
