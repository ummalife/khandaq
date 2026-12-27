// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import Foundation
import ImageIO
import MobileCoreServices
import ObjectiveC
import UIKit

/**
 KHANDAQ (task 18, I8; docs/DESIGN-spaces.md 3.1, F12): the readers of the files of the open second space, which are
 kept sealed under its key. What only shows a file (a preview, a photo, the length of a voice note, a video or a circle
 that plays) reads it in memory: an image from its bytes, a sound from its bytes, a video through a resource loader that
 opens only the chunks the player asks for. A plain copy on disk is made only when the person opens or shares that very
 file in something that takes a file (QuickLook, the share sheet, another app): with the file protection Complete, and
 removed when that viewer goes. Every function takes the path as the message keeps it, and reads a file of the main
 space as it always did.
 */
enum SpaceMedia {
    /// Whether `path` is a sealed file of the open second space.
    static func isSealed(_ path: String) -> Bool {
        return OCTSpaceFiles.isInSpace(path) && OCTSpaceFiles.isSealedFile(atPath: path)
    }

    /// All its bytes, in memory.
    static func data(_ path: String) -> Data? {
        guard isSealed(path) else {
            return FileManager.default.contents(atPath: path)
        }
        return OCTSpaceFiles.data(ofFileAtPath: path)
    }

    /// The size of what it holds (a sealed file is larger on disk).
    static func plainSize(_ path: String) -> Int64? {
        let size = OCTSpaceFiles.plainSizeOfFile(atPath: path)
        return size < 0 ? nil : size
    }

    /// An image source over it, the sealed one from its bytes in memory.
    static func imageSource(_ path: String, options: CFDictionary?) -> CGImageSource? {
        guard isSealed(path) else {
            return CGImageSourceCreateWithURL(URL(fileURLWithPath: path) as CFURL, options)
        }
        guard let bytes = OCTSpaceFiles.data(ofFileAtPath: path) else {
            return nil
        }
        return CGImageSourceCreateWithData(bytes as CFData, options)
    }

    /// KHANDAQ (MED-29, 27.12.2026): an image source over its head, enough for ImageIO to tell a picture by: the
    /// sealed one over the first chunk of its bytes alone (kOCTSpaceFilesChunkSize), the range of them that opens
    /// by itself (OCTSpaceFiles.readRangeOfFile), never over all of them; any other as imageSource gives it.
    static func headImageSource(_ path: String, options: CFDictionary?) -> CGImageSource? {
        guard isSealed(path) else {
            return CGImageSourceCreateWithURL(URL(fileURLWithPath: path) as CFURL, options)
        }
        let length = UInt(kOCTSpaceFilesChunkSize)
        guard let head = OCTSpaceFiles.readRangeOfFile(atPath: path, offset: 0, length: length) else {
            return nil
        }
        // Incremental, and told whether more follows, so that ImageIO takes the head of a picture for one.
        let source = CGImageSourceCreateIncremental(options)
        CGImageSourceUpdateData(source, head as CFData, UInt(head.count) < length)
        return source
    }

    /// The picture it holds.
    static func image(_ path: String) -> UIImage? {
        guard isSealed(path) else {
            return UIImage(contentsOfFile: path)
        }
        return OCTSpaceFiles.data(ofFileAtPath: path).flatMap { UIImage(data: $0) }
    }

    /// A player of the sound it holds, the sealed one from its bytes in memory.
    static func audioPlayer(_ path: String) -> AVAudioPlayer? {
        guard isSealed(path) else {
            return try? AVAudioPlayer(contentsOf: URL(fileURLWithPath: path))
        }
        guard let bytes = OCTSpaceFiles.data(ofFileAtPath: path) else {
            return nil
        }
        let type = UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension,
                                                         (path as NSString).pathExtension as CFString, nil)?
            .takeRetainedValue() as String?
        return try? AVAudioPlayer(data: bytes, fileTypeHint: type)
    }

    /// An asset of the video or the sound it holds; the sealed one read through SpaceAssetLoader, never as a file.
    static func asset(_ path: String, options: [String: Any]? = nil) -> AVURLAsset {
        guard isSealed(path) else {
            return AVURLAsset(url: URL(fileURLWithPath: path), options: options)
        }
        let loader = SpaceAssetLoader(path: path)
        let asset = AVURLAsset(url: loader.url, options: options)
        asset.resourceLoader.setDelegate(loader, queue: loader.queue)
        // The resource loader holds its delegate weakly: the asset keeps it.
        objc_setAssociatedObject(asset, &SpaceAssetLoader.key, loader, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        return asset
    }

    /**
     The path a viewer that takes a file opens (QuickLook, the share sheet, another app): a sealed file's plain copy,
     made now with the protection Complete, removed when `holder` (the viewer, the sheet) goes, and with the space;
     the path itself for any other file. Nil when a sealed file does not open.
     */
    static func openCopy(_ path: String, holder: AnyObject?) -> String? {
        guard isSealed(path) else {
            return path
        }
        guard let copy = OCTSpaceFiles.copyPath(forPath: path) else {
            return nil
        }
        // A holder made after the copy (a sheet given its file) is handed it with SpaceCopyHolder.keep.
        if let holder = holder {
            SpaceCopyHolder.keep(path, by: holder)
        }
        return copy
    }
}

/// The viewer's copies a holder keeps: removed when it goes.
final class SpaceCopyHolder {
    private static var key = 0
    private var paths: Set<String> = []

    static func keep(_ path: String, by holder: AnyObject) {
        let held = (objc_getAssociatedObject(holder, &key) as? SpaceCopyHolder) ?? SpaceCopyHolder()
        held.paths.insert(path)
        objc_setAssociatedObject(holder, &key, held, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
    }

    deinit {
        for path in paths {
            OCTSpaceFiles.removeCopy(ofPath: path)
        }
    }
}

/**
 KHANDAQ (task 18, I8; DESIGN-spaces.md F12): the video of a sealed file, served to AVFoundation range by range from the
 chunks it opens in memory, under a URL of its own scheme that names nothing of the file.
 */
final class SpaceAssetLoader: NSObject, AVAssetResourceLoaderDelegate {
    static let scheme = "khqspace"
    static var key = 0
    /// The most bytes opened at a time for one answer.
    static let piece = 512 * 1024

    let path: String
    let url: URL
    let queue = DispatchQueue(label: "khandaq.space.asset")
    private let contentType: String?

    init(path: String) {
        self.path = path
        let ext = (path as NSString).pathExtension
        self.url = URL(string: "\(SpaceAssetLoader.scheme)://file/\(UUID().uuidString)\(ext.isEmpty ? "" : "." + ext)")!
        self.contentType = UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension, ext as CFString, nil)?
            .takeRetainedValue() as String?
        super.init()
    }

    func resourceLoader(_ resourceLoader: AVAssetResourceLoader,
                        shouldWaitForLoadingOfRequestedResource loadingRequest: AVAssetResourceLoadingRequest) -> Bool {
        queue.async { [weak self] in
            self?.serve(loadingRequest)
        }
        return true
    }

    /// What the player is told of the file before its bytes: its type and its plain length (the sealed file on disk is
    /// longer); nil when the file cannot be read.
    func contentInformation() -> (type: String?, length: Int64)? {
        let size = OCTSpaceFiles.plainSizeOfFile(atPath: path)
        return size >= 0 ? (contentType, size) : nil
    }

    func serve(_ request: AVAssetResourceLoadingRequest) {
        guard let content = contentInformation() else {
            request.finishLoading(with: NSError(domain: NSCocoaErrorDomain, code: NSFileReadUnknownError))
            return
        }
        let size = content.length
        if let information = request.contentInformationRequest {
            information.contentType = content.type
            information.contentLength = content.length
            information.isByteRangeAccessSupported = true
        }
        if let data = request.dataRequest {
            var offset = data.currentOffset != 0 ? data.currentOffset : data.requestedOffset
            let end = data.requestsAllDataToEndOfResource ? size
                : min(size, data.requestedOffset + Int64(data.requestedLength))
            while offset < end {
                guard !request.isCancelled else {
                    return
                }
                let count = Int(min(Int64(SpaceAssetLoader.piece), end - offset))
                guard let bytes = OCTSpaceFiles.readRangeOfFile(atPath: path, offset: UInt64(offset), length: UInt(count)),
                      !bytes.isEmpty else {
                    request.finishLoading(with: NSError(domain: NSCocoaErrorDomain, code: NSFileReadUnknownError))
                    return
                }
                data.respond(with: bytes)
                offset += Int64(bytes.count)
            }
        }
        request.finishLoading()
    }
}
