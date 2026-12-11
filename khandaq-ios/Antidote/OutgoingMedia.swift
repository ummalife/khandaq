// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit
import UniformTypeIdentifiers

/// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md sections 1, 4, 6 and 7): how a photo or a video leaves this client as
/// media. Its copy for sending is cleaned by MediaMetadata as the last step before it is handed to the core, whatever
/// made it (the picker, the camera, an album, the editor, a share, a forward, a circle), and goes under a name of its
/// own, `photo_` or `video_`, eight random hex digits and the extension of its kind. A file sent as a file never comes
/// here: it goes byte for byte. What cannot be cleaned is encoded anew (a picture) or written again by the system's
/// muxer (a video), or does not go as media.
enum OutgoingMedia {
    enum Role: String {
        case photo
        case video
    }

    enum Source {
        case file(String)
        case bytes(Data)
    }

    enum Prepared: Equatable {
        /// The clean copy, under its media name: hand it to the core, which moves it.
        case ready(URL)
        /// A video whose boxes cannot be walked: the system's muxer writes it again first (`rewriteVideo`).
        case rewrite
        /// Neither cleaned nor made anew: it does not go as media.
        case refused
        /// No photo or video by its bytes (sound alone, section 7): no media; it goes as a file, as it is, under its name.
        case notMedia
    }

    // MARK: - Names (section 7)

    /// `photo_` or `video_`, eight random hex digits, a dot and `fileExtension`.
    static func name(_ role: Role, fileExtension: String) -> String {
        return role.rawValue + "_" + String(format: "%08x", UInt32.random(in: UInt32.min...UInt32.max)) + "." + fileExtension
    }

    /// True for a name this client gives media.
    static func isMediaName(_ name: String) -> Bool {
        return name.range(of: "^(photo|video)_[0-9a-f]{8}\\.[0-9a-z]+$", options: .regularExpression) != nil
    }

    /// Section 7: the name a media item goes with, read from its bytes (MediaMetadata.mediaName); nil for no photo or
    /// video (sound alone, a kind of section 6). `Unreadable` when its boxes cannot be walked.
    static func mediaName(of source: Source) throws -> String? {
        let named: (stem: String, ext: String)?
        switch source {
            case .bytes(let data):
                named = try MediaMetadata.mediaName(data)
            case .file(let path):
                named = try MediaMetadata.mediaName(ofFileAt: URL(fileURLWithPath: path))
        }
        return named.map { name($0.stem == "video" ? .video : .photo, fileExtension: $0.ext) }
    }

    /// Section 7 for a kind of section 6 that goes as it is (WebM, Matroska, AVI): `video_` and the extension of its
    /// source.
    private static func sourceExtension(_ source: String) -> String {
        let own = source.lowercased().filter { ("a"..."z").contains($0) || ("0"..."9").contains($0) }
        return own.isEmpty ? "bin" : String(own.prefix(8))
    }

    // MARK: - What a send is

    /// Section 1: a file of a chat is forwarded as media when the chat shows it as a photo or a video; nil for a file
    /// that goes as a file (a document, a sound, a voice note). The answer says whether it is a video.
    static func forwardedMediaIsVideo(uti: String?, fileName: String?) -> Bool? {
        let type = uti.flatMap { UTType($0) }
        if type?.conforms(to: .audio) == true {
            return nil
        }
        if ChatFileMediaLoader.isVideoFile(uti: uti, fileName: fileName) {
            return true
        }
        return type?.conforms(to: .image) == true ? false : nil
    }

    /// Section 1: a file shared into Khandaq from another app goes as media when its name says a photo or a video (a
    /// GIF too, which keeps its animation); nil for a document.
    static func sharedMediaIsVideo(fileName: String?) -> Bool? {
        guard let name = fileName, let type = UTType(filenameExtension: (name as NSString).pathExtension) else {
            return nil
        }
        if type.conforms(to: .movie) {
            return true
        }
        return type.conforms(to: .image) ? false : nil
    }

    // MARK: - Pictures this client encodes (section 4)

    /// A JPEG an encoder of this client wrote (UIKit writes an Exif and an IPTC of its own), cleaned as any media; nil
    /// when there is none or it cannot be.
    static func cleanedPhoto(_ encoded: Data?) -> Data? {
        guard let data = encoded else {
            return nil
        }
        return try? MediaMetadata.strip(data)
    }

    // MARK: - A copy for sending (sections 1, 3, 6)

    /// A clean copy of the photo or the video of `source` for sending, written into `folder` under its media name (or
    /// `keepingName`, a circle's); `isVideo`: what the name of the file or the way it came says, for a kind its bytes do
    /// not tell. A picture whose structure cannot be walked is encoded anew; a video that cannot be cleaned in place
    /// asks to be written again; WebM, Matroska and AVI go as they are (section 6). Reads and writes the whole file: off
    /// the main queue for a large one.
    static func cleanCopy(of source: Source, isVideo: Bool, keepingName: String? = nil,
                          into folder: URL = FileManager.default.temporaryDirectory) -> Prepared {
        guard let head = source.head(16) else {
            return .refused
        }
        switch MediaMetadata.kind(ofHead: head) {
            case .jpeg, .png, .gif, .webp:
                guard let data = source.data() else {
                    return .refused
                }
                guard let made = try? MediaMetadata.strip(data),
                      let named = (try? mediaName(of: .bytes(made))) ?? nil else {
                    return encodedAnew(data, keepingName: keepingName, into: folder)
                }
                return written(made, name: keepingName ?? named, into: folder)
            case .bmff:
                let named: String?
                do {
                    named = try mediaName(of: source)
                }
                catch {
                    if !isVideo, let data = source.data() {
                        return encodedAnew(data, keepingName: keepingName, into: folder)
                    }
                    return isVideo ? .rewrite : .refused
                }
                // Cleaning changes nothing the name is read from: sound alone is no media before it as after it.
                guard let goesAs = keepingName ?? named else {
                    return .notMedia
                }
                guard let target = freeURL(goesAs, in: folder), source.copy(to: target) else {
                    return .refused
                }
                if (try? MediaMetadata.cleanFile(at: target)) != nil {
                    return .ready(target)
                }
                try? FileManager.default.removeItem(at: target)
                if !isVideo, let data = source.data() {
                    return encodedAnew(data, keepingName: keepingName, into: folder)
                }
                return isVideo ? .rewrite : .refused
            case .other:
                if !isVideo {
                    guard let data = source.data() else {
                        return .refused
                    }
                    return encodedAnew(data, keepingName: keepingName, into: folder)
                }
                guard goesAsItIs(head) else {
                    return .rewrite
                }
                guard let target = freeURL(keepingName ?? name(.video, fileExtension: sourceExtension(source.fileExtension)),
                                           in: folder),
                      source.copy(to: target) else {
                    return .refused
                }
                return .ready(target)
        }
    }

    /// A video this client prepared (its own copy at `url`), cleaned where it is and renamed with a media name in its
    /// folder (VideoSendPreprocessor, the circle keeps `keepingName`): `.rewrite` when its boxes cannot be walked, the
    /// file left as it was.
    static func cleanInPlace(videoAt url: URL, keepingName: String? = nil) -> Prepared {
        guard let head = OutgoingMedia.Source.file(url.path).head(16) else {
            return .refused
        }
        let wanted: String
        switch MediaMetadata.kind(ofHead: head) {
            case .bmff:
                let named: String?
                do {
                    named = try mediaName(of: .file(url.path))
                }
                catch {
                    return .rewrite
                }
                guard let goesAs = keepingName ?? named else {
                    return .notMedia
                }
                guard (try? MediaMetadata.cleanFile(at: url)) != nil else {
                    return .rewrite
                }
                wanted = goesAs
            case .other where goesAsItIs(head):
                wanted = keepingName ?? name(.video, fileExtension: sourceExtension(url.pathExtension))
            case .jpeg, .png, .gif, .webp, .other:
                return .rewrite
        }
        guard wanted != url.lastPathComponent else {
            return .ready(url)
        }
        guard let target = freeURL(wanted, in: url.deletingLastPathComponent()),
              (try? FileManager.default.moveItem(at: url, to: target)) != nil else {
            return .refused
        }
        return .ready(target)
    }

    /// Section 8: a circle this client wrote, cleaned where it is under its own name; false when it cannot be.
    static func cleanCircle(atPath path: String) -> Bool {
        let url = URL(fileURLWithPath: path)
        return cleanInPlace(videoAt: url, keepingName: url.lastPathComponent) == .ready(url)
    }

    /// Section 6: a video whose boxes cannot be walked, written again by the system's muxer with its picture and its
    /// sound (a passthrough export, no metadata of its own), then cleaned in place under a media name. `completion` gets
    /// the file, or nil when it cannot be, on a queue of AVFoundation's. The export is returned so that it can be
    /// cancelled; nil when none could be made (`completion` has then run).
    @discardableResult
    static func rewriteVideo(at source: URL, completion: @escaping (URL?) -> Void) -> AVAssetExportSession? {
        let asset = AVURLAsset(url: source)
        guard let export = AVAssetExportSession(asset: asset, presetName: AVAssetExportPresetPassthrough) else {
            completion(nil)
            return nil
        }
        let type: AVFileType = export.supportedFileTypes.contains(.mp4) ? .mp4 : .mov
        guard export.supportedFileTypes.contains(type),
              let output = freeURL(name(.video, fileExtension: type == .mp4 ? "mp4" : "mov"),
                                   in: FileManager.default.temporaryDirectory) else {
            completion(nil)
            return nil
        }
        export.outputURL = output
        export.outputFileType = type
        export.metadata = []
        export.metadataItemFilter = AVMetadataItemFilter.forSharing()
        export.exportAsynchronously {
            guard export.status == .completed, case .ready(let clean) = cleanInPlace(videoAt: output) else {
                try? FileManager.default.removeItem(at: output)
                completion(nil)
                return
            }
            completion(clean)
        }
        return export
    }

    // MARK: - Sending it as a file instead (section 6)

    /// The question after media that could not be prepared, Android's AirFileSendQuestion: "Send the file?", why it
    /// did not go as media (`reason`), the name and the size of each file it would send as it is; Send runs `send`,
    /// Cancel `cancel`.
    static func sendAsFileQuestion(_ files: [URL], names: [String]? = nil, reason: String,
                                   send: @escaping () -> Void, cancel: @escaping () -> Void) -> UIAlertController {
        let lines = files.enumerated().map { index, url -> String in
            let given = names.flatMap { $0.indices.contains(index) ? $0[index] : nil } ?? url.lastPathComponent
            let name = NameDisplay.isolate(NameDisplay.fileName(given))
            guard let size = AirPickedFile.sizeText(of: url) else {
                return name
            }
            return String(localized: "air_file_send_what_format", name, size)
        }
        let alert = UIAlertController(title: String(localized: "air_file_send_title"),
                                      message: ([reason] + lines).joined(separator: "\n"), preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel) { _ in
            cancel()
        })
        let sendAction = UIAlertAction(title: String(localized: "air_compose_send"), style: .default) { _ in
            send()
        }
        alert.addAction(sendAction)
        alert.preferredAction = sendAction
        return alert
    }

    /// A copy of the file at `path` (a clone where the disk can make one), under `name` (or its own when that could step
    /// out of its folder) in a folder of its own, for the question: the share's inbox it came from is cleared before an
    /// answer comes. Nil when it cannot be made.
    static func heldCopy(ofFileAt path: String, name: String?) -> URL? {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("as-file-\(UUID().uuidString)",
                                                                                isDirectory: true)
        let safe = name.flatMap { $0.isEmpty || $0 == "." || $0.contains("/") || $0.contains("..") ? nil : $0 }
        let target = folder.appendingPathComponent(safe ?? (path as NSString).lastPathComponent)
        guard (try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)) != nil,
              (try? FileManager.default.copyItem(at: URL(fileURLWithPath: path), to: target)) != nil else {
            try? FileManager.default.removeItem(at: folder)
            return nil
        }
        return target
    }

    /// `sendAsFileQuestion` over what is on screen; when nothing can show it, `cancel` runs and nothing goes.
    static func offerAsFiles(_ files: [URL], names: [String]? = nil, reason: String,
                             send: @escaping () -> Void, cancel: @escaping () -> Void) {
        let question = sendAsFileQuestion(files, names: names, reason: reason, send: send, cancel: cancel)
        if !UIAlertController.presentOverVisible(question) {
            cancel()
        }
    }

    // MARK: - Helpers

    /// WebM and Matroska (EBML) and AVI: no phone camera writes one, and no client can write them again without a new
    /// library (section 6).
    private static func goesAsItIs(_ head: [UInt8]) -> Bool {
        if head.starts(with: [0x1A, 0x45, 0xDF, 0xA3]) {
            return true
        }
        return head.count >= 12 && head.starts(with: MediaMetadata.ascii("RIFF"))
            && Array(head[8..<12]) == MediaMetadata.ascii("AVI ")
    }

    /// Section 6: a picture whose structure cannot be walked, decoded and drawn upright, encoded as a JPEG (a PNG when it
    /// has transparency) and cleaned.
    private static func encodedAnew(_ data: Data, keepingName: String?, into folder: URL) -> Prepared {
        let made: (bytes: Data, ext: String)? = autoreleasepool {
            guard let image = UIImage(data: data), image.size.width > 0, image.size.height > 0 else {
                return nil
            }
            let alphas: [CGImageAlphaInfo] = [.first, .last, .premultipliedFirst, .premultipliedLast, .alphaOnly]
            let alpha = image.cgImage.map { alphas.contains($0.alphaInfo) } ?? false
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            format.opaque = !alpha
            let upright = UIGraphicsImageRenderer(size: image.size, format: format).image { _ in
                image.draw(in: CGRect(origin: .zero, size: image.size))
            }
            let encoded = alpha ? UIImagePNGRepresentation(upright) : UIImageJPEGRepresentation(upright, 0.9)
            return cleanedPhoto(encoded).map { ($0, alpha ? "png" : "jpg") }
        }
        guard let picture = made else {
            return .refused
        }
        return written(picture.bytes, name: keepingName ?? name(.photo, fileExtension: picture.ext), into: folder)
    }

    private static func written(_ data: Data, name: String, into folder: URL) -> Prepared {
        guard let target = freeURL(name, in: folder), (try? data.write(to: target, options: .atomic)) != nil else {
            return .refused
        }
        return .ready(target)
    }

    /// `name` in `folder` (made when it is not there), or, when a file is there already, the same kind of name again.
    private static func freeURL(_ name: String, in folder: URL) -> URL? {
        guard (try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)) != nil else {
            return nil
        }
        var candidate = folder.appendingPathComponent(name)
        var tries = 0
        while FileManager.default.fileExists(atPath: candidate.path) {
            tries += 1
            guard tries < 16, isMediaName(name) else {
                return nil
            }
            let role: Role = name.hasPrefix("video_") ? .video : .photo
            candidate = folder.appendingPathComponent(self.name(role, fileExtension: (name as NSString).pathExtension))
        }
        return candidate
    }
}

private extension OutgoingMedia.Source {
    func head(_ count: Int) -> [UInt8]? {
        switch self {
            case .bytes(let data):
                return [UInt8](data.prefix(count))
            case .file(let path):
                guard let handle = FileHandle(forReadingAtPath: path) else {
                    return nil
                }
                defer {
                    try? handle.close()
                }
                do {
                    return [UInt8](try handle.read(upToCount: count) ?? Data())
                }
                catch {
                    return nil
                }
        }
    }

    func data() -> Data? {
        switch self {
            case .bytes(let data):
                return data
            case .file(let path):
                return FileManager.default.contents(atPath: path)
        }
    }

    var fileExtension: String {
        switch self {
            case .bytes:
                return ""
            case .file(let path):
                return (path as NSString).pathExtension
        }
    }

    /// A copy at `target` (a clone where the disk can make one).
    func copy(to target: URL) -> Bool {
        switch self {
            case .bytes(let data):
                return (try? data.write(to: target, options: .atomic)) != nil
            case .file(let path):
                return (try? FileManager.default.copyItem(at: URL(fileURLWithPath: path), to: target)) != nil
        }
    }
}
