// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CoreImage
import ImageIO
import Security
import UIKit
import UniformTypeIdentifiers

/// KHANDAQ (task 16, stage 3, part 3): what Your photo logs (design/DESIGN.md, "Nothing leaves the device and nothing is
/// logged"): the step and a size in bytes or pixels, never a path, a file name, an id or a colour. A test listens
/// through `sink`.
enum ChatWallpaperPhotoLog {
    static var sink: ((String) -> Void)?

    static func note(_ line: String) {
        if let sink = sink {
            sink(line)
        }
        else {
            log(line)
        }
    }
}

/// KHANDAQ (task 16, stage 3, part 3): Your photo on the phone (design/DESIGN.md, "Your photo"): the picture's way from
/// the picker to its file, and the files of the open profile. A picture is decoded at about the size it is kept at,
/// upright, into sRGB on white; blurred by a Gaussian of KQPhotos.blurSigma with its edges clamped; its samples taken
/// from it fitted by area to photo.sampleSide; encoded by the ladder of KQPhotos.jpegAttempts to at most
/// photo.mostBytes, with nothing but the pixels; written as `<id>.jpg.part`, then renamed, in `wallpapers` of the
/// profile's folder, which no backup takes. The sweep deletes every file the document does not name. The work on
/// pictures runs on `queue`, never on the main thread.
enum ChatWallpaperPhotos {
    /// The serial queue of the work on pictures: decoding, blurring, encoding.
    static let queue = DispatchQueue(label: "khandaq.wallpaper.photo", qos: .userInitiated)

    /// The folder of the open profile's photos; nil before a profile opens. Set by ThemeAppearance.
    static var folder: URL? {
        didSet {
            presentCache = nil
        }
    }

    private static var presentCache: Set<String>?
    private static let lock = NSLock()

    private static let context = CIContext(options: [kCIContextWorkingColorSpace: CGColorSpace(name: CGColorSpace.sRGB) as Any,
                                                     kCIContextOutputColorSpace: CGColorSpace(name: CGColorSpace.sRGB) as Any])

    // MARK: - Ids and names

    /// A new photo's id: 64 bits of the system's secure generator as 16 lower case hexadecimal digits.
    static func newId() -> String {
        var bytes = [UInt8](repeating: 0, count: 8)
        if SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes) != errSecSuccess {
            arc4random_buf(&bytes, bytes.count)
        }
        return bytes.map { String(format: "%02x", $0) }.joined()
    }

    /// The file of a photo in a folder.
    static func file(of id: String, in folder: URL) -> URL {
        return folder.appendingPathComponent("\(id).jpg", isDirectory: false)
    }

    /// The names in a folder; none when it is not there.
    static func names(in folder: URL) -> [String] {
        return (try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? []
    }

    /// The ids of the photos whose files are in the open profile's folder: what draws (KQPhotos.drawn). Kept until a
    /// write, a sweep or another profile changes them.
    static func presentIds() -> Set<String> {
        lock.lock()
        defer {
            lock.unlock()
        }
        if let cached = presentCache {
            return cached
        }
        guard let folder = folder else {
            return []
        }
        let ids = Set(names(in: folder).compactMap { name -> String? in
            guard name.hasSuffix(".jpg") else {
                return nil
            }
            let id = String(name.dropLast(4))
            return KQBackgrounds.read(["kind": "photo", "photo": id]).kind == .photo ? id : nil
        })
        presentCache = ids
        return ids
    }

    /// The ids of photos being written whose entry is not written yet: a sweep that runs meanwhile (another write of
    /// the document) passes over their files. Only in memory: after a crash nothing is held and the sweep takes them.
    private static var held: Set<String> = []

    static func hold(_ id: String) {
        lock.lock()
        held.insert(id)
        lock.unlock()
    }

    static func release(_ id: String) {
        lock.lock()
        held.remove(id)
        lock.unlock()
    }

    private static func forgetPresent() {
        lock.lock()
        presentCache = nil
        lock.unlock()
    }

    // MARK: - The folder and its files

    /// The folder made when missing, and marked so that no system backup takes it.
    static func prepare(_ folder: URL) throws {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        var marked = folder
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try marked.setResourceValues(values)
    }

    /// A photo written: `<id>.jpg.part` at the protection of the profile, then renamed to `<id>.jpg`.
    static func write(_ data: Data, id: String, in folder: URL) throws {
        try prepare(folder)
        let final = file(of: id, in: folder)
        let part = folder.appendingPathComponent("\(id).jpg.part", isDirectory: false)
        do {
            try data.write(to: part, options: [.completeFileProtectionUntilFirstUserAuthentication])
            if FileManager.default.fileExists(atPath: final.path) {
                try FileManager.default.removeItem(at: final)
            }
            try FileManager.default.moveItem(at: part, to: final)
            // KHANDAQ (task 18, I8; DESIGN-spaces.md F12): in the open second space it is kept sealed under its key.
            SpaceFiles.seal(final)
        }
        catch {
            ChatWallpaperPhotoLog.note("Wallpaper photo: the write failed (\(data.count) bytes)")
            throw error
        }
        forgetPresent()
        ChatWallpaperPhotoLog.note("Wallpaper photo: written (\(data.count) bytes)")
    }

    /// The sweep (KQPhotos.photosToDelete): every name in the folder the document does not name as `<id>.jpg` is
    /// deleted. The count deleted.
    @discardableResult
    static func sweep(_ document: [String: Any], in folder: URL?) -> Int {
        guard let folder = folder else {
            return 0
        }
        lock.lock()
        let kept = held.flatMap { ["\($0).jpg", "\($0).jpg.part"] }
        lock.unlock()
        let doomed = KQPhotos.photosToDelete(document, names: names(in: folder)).filter { !kept.contains($0) }
        var deleted = 0
        for name in doomed {
            if (try? FileManager.default.removeItem(at: folder.appendingPathComponent(name, isDirectory: false))) != nil {
                deleted += 1
            }
        }
        if !doomed.isEmpty {
            forgetPresent()
            ChatWallpaperPhotoLog.note("Wallpaper photo: the sweep deleted \(deleted) of \(doomed.count) files")
        }
        return deleted
    }

    // MARK: - The picture

    private static var sRGB: CGColorSpace {
        return CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
    }

    /// A picked picture as it is kept (KQPhotos.photoSize): its first frame, upright, decoded at about that size, laid
    /// on white in sRGB at exactly that size. Nil for a file that does not decode, or decodes to nothing.
    static func decode(_ data: Data, screenLongest: Int) -> CGImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              CGImageSourceGetCount(source) > 0,
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = (properties[kCGImagePropertyPixelWidth] as? NSNumber)?.intValue,
              let height = (properties[kCGImagePropertyPixelHeight] as? NSNumber)?.intValue,
              width > 0, height > 0 else {
            ChatWallpaperPhotoLog.note("Wallpaper photo: the picture did not decode (\(data.count) bytes)")
            return nil
        }
        let orientation = (properties[kCGImagePropertyOrientation] as? NSNumber)?.intValue ?? 1
        let kept = KQPhotos.photoSize(width: width, height: height, orientation: orientation, screenLongest: screenLongest)
        let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true,
                                        kCGImageSourceCreateThumbnailWithTransform: true,
                                        kCGImageSourceShouldCacheImmediately: true,
                                        kCGImageSourceThumbnailMaxPixelSize: Swift.max(kept.width, kept.height)]
        guard let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary),
              let image = render(thumbnail, width: kept.width, height: kept.height) else {
            ChatWallpaperPhotoLog.note("Wallpaper photo: the picture did not decode (\(width) x \(height) px)")
            return nil
        }
        return image
    }

    /// A picture drawn on white into sRGB at a size: a JPEG has no transparency, and the stored pixels are sRGB.
    static func render(_ image: CGImage, width: Int, height: Int) -> CGImage? {
        guard width > 0, height > 0,
              let canvas = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                                     space: sRGB, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else {
            return nil
        }
        canvas.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
        canvas.fill(CGRect(x: 0, y: 0, width: width, height: height))
        canvas.interpolationQuality = .high
        canvas.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        return canvas.makeImage()
    }

    /// The picture blurred (KQPhotos.blurSigma of its longer side), the border pixels extended so the edges never fade;
    /// the picture itself for blur 0.
    static func blurred(_ image: CGImage, blur: Int) -> CGImage? {
        let sigma = KQPhotos.blurSigma(blur: blur, longest: Swift.max(image.width, image.height))
        guard sigma > 0 else {
            return image
        }
        let picture = CIImage(cgImage: image)
        guard let filter = CIFilter(name: "CIGaussianBlur") else {
            return nil
        }
        filter.setValue(picture.clampedToExtent(), forKey: kCIInputImageKey)
        filter.setValue(sigma, forKey: kCIInputRadiusKey)
        guard let output = filter.outputImage?.cropped(to: picture.extent) else {
            return nil
        }
        return context.createCGImage(output, from: picture.extent, format: kCIFormatRGBA8, colorSpace: sRGB)
    }

    /// The pixels of a picture, #RRGGBBAA row by row, in sRGB.
    static func pixels(_ image: CGImage) -> [UInt32] {
        let width = image.width, height = image.height
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let drawn = bytes.withUnsafeMutableBytes { buffer -> Bool in
            guard let canvas = CGContext(data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8,
                                         bytesPerRow: width * 4, space: sRGB,
                                         bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else {
                return false
            }
            canvas.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        guard drawn else {
            return []
        }
        var out = [UInt32](repeating: 0, count: width * height)
        for index in 0..<(width * height) {
            let at = index * 4
            out[index] = UInt32(bytes[at]) << 24 | UInt32(bytes[at + 1]) << 16 | UInt32(bytes[at + 2]) << 8 | 0xFF
        }
        return out
    }

    /// A picture fitted by area to photo.sampleSide: each pixel of the small picture is the mean of the part of the
    /// picture it covers, weighted by how much of each pixel it covers. A picture already that small stays.
    static func fittedPixels(_ image: CGImage) -> [UInt32] {
        let source = pixels(image)
        let width = image.width, height = image.height
        let side = KQBackgroundTokens.photo.sampleSide
        guard !source.isEmpty, Swift.max(width, height) > side else {
            return source
        }
        let factor = Double(side) / Double(Swift.max(width, height))
        let outWidth = Swift.max(1, KQPhotos.halfUp(Double(width) * factor))
        let outHeight = Swift.max(1, KQPhotos.halfUp(Double(height) * factor))
        let stepX = Double(width) / Double(outWidth), stepY = Double(height) / Double(outHeight)
        var out = [UInt32](repeating: 0, count: outWidth * outHeight)
        for oy in 0..<outHeight {
            let y0 = Double(oy) * stepY, y1 = Double(oy + 1) * stepY
            for ox in 0..<outWidth {
                let x0 = Double(ox) * stepX, x1 = Double(ox + 1) * stepX
                var red = 0.0, green = 0.0, blue = 0.0, area = 0.0
                for y in Int(y0)..<Swift.min(height, Int(y1.rounded(.up))) {
                    let wy = Swift.min(y1, Double(y + 1)) - Swift.max(y0, Double(y))
                    guard wy > 0 else {
                        continue
                    }
                    for x in Int(x0)..<Swift.min(width, Int(x1.rounded(.up))) {
                        let wx = Swift.min(x1, Double(x + 1)) - Swift.max(x0, Double(x))
                        guard wx > 0 else {
                            continue
                        }
                        let colour = source[y * width + x], weight = wx * wy
                        red += Double(colour >> 24 & 0xFF) * weight
                        green += Double(colour >> 16 & 0xFF) * weight
                        blue += Double(colour >> 8 & 0xFF) * weight
                        area += weight
                    }
                }
                out[oy * outWidth + ox] = area > 0
                    ? KQDerive.pack(red / area, green / area, blue / area) : 0x000000FF
            }
        }
        return out
    }

    /// A photo's two samples, #rrggbb, from the picture as it will be stored (KQPhotos.photoSamples).
    static func samples(_ image: CGImage) -> [String]? {
        return KQPhotos.photoSamples(fittedPixels(image)).map { [KQDerive.hex($0.dark), KQDerive.hex($0.light)] }
    }

    /// The JPEG of a picture at an attempt of the ladder, with nothing but its pixels: scaled to the attempt's size
    /// when smaller, encoded at its quality, and every APPn but JFIF and every comment taken out.
    static func jpeg(_ image: CGImage, attempt: KQPhotos.Attempt) -> Data? {
        var picture = image
        if attempt.width != image.width || attempt.height != image.height {
            guard let scaled = render(image, width: attempt.width, height: attempt.height) else {
                return nil
            }
            picture = scaled
        }
        let data = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(data, UTType.jpeg.identifier as CFString, 1, nil) else {
            return nil
        }
        let properties: [CFString: Any] = [kCGImageDestinationLossyCompressionQuality: Double(attempt.quality) / 100]
        CGImageDestinationAddImage(destination, picture, properties as CFDictionary)
        guard CGImageDestinationFinalize(destination) else {
            return nil
        }
        return pixelsOnly(data as Data)
    }

    /// A JPEG with only the segments of the pixels: SOI, JFIF (APP0), the tables, the frame and the scans to EOI; any
    /// other APPn (EXIF and XMP in APP1, the ICC profile in APP2, IPTC in APP13) and every comment left out.
    static func pixelsOnly(_ data: Data) -> Data {
        let bytes = [UInt8](data)
        guard bytes.count > 4, bytes[0] == 0xFF, bytes[1] == 0xD8 else {
            return data
        }
        var out: [UInt8] = [0xFF, 0xD8]
        var i = 2
        while i + 3 < bytes.count {
            guard bytes[i] == 0xFF else {
                return data
            }
            let marker = bytes[i + 1]
            if marker == 0xFF {
                i += 1
                continue
            }
            if marker == 0xDA {
                out.append(contentsOf: bytes[i...])
                return Data(out)
            }
            let length = Int(bytes[i + 2]) << 8 | Int(bytes[i + 3])
            let end = Swift.min(bytes.count, i + 2 + length)
            let isJfif = marker == 0xE0 && i + 9 <= bytes.count && Array(bytes[(i + 4)..<(i + 9)]) == [0x4A, 0x46, 0x49, 0x46, 0x00]
            let dropped = ((0xE0...0xEF).contains(marker) && !isJfif) || marker == 0xFE
            if !dropped {
                out.append(contentsOf: bytes[i..<end])
            }
            i = end
        }
        return data
    }

    /// The JPEG Apply writes (KQPhotos.jpegAttempts): the first attempt at most photo.mostBytes, else the last one;
    /// nil when no attempt encodes. `encoder` stands in for the real one in a test.
    static func encode(_ image: CGImage,
                       encoder: (CGImage, KQPhotos.Attempt) -> Data? = { jpeg($0, attempt: $1) }) -> Data? {
        var last: Data?
        let attempts = KQPhotos.jpegAttempts(width: image.width, height: image.height)
        for attempt in attempts {
            guard let data = encoder(image, attempt) else {
                continue
            }
            last = data
            if data.count <= KQBackgroundTokens.photo.mostBytes {
                return data
            }
        }
        if let data = last {
            ChatWallpaperPhotoLog.note("Wallpaper photo: the last attempt written (\(data.count) bytes)")
        }
        return last
    }

    /// A stored photo decoded for drawing, its longer side at most `maxPixel`; nil when its file is not there or does
    /// not decode.
    static func load(_ id: String, maxPixel: Int) -> CGImage? {
        guard let folder = folder else {
            return nil
        }
        // KHANDAQ (task 18, I8): a photo of the open second space is read from its plain copy.
        let url = URL(fileURLWithPath: SpaceFiles.readable(file(of: id, in: folder).path))
        guard let source = CGImageSourceCreateWithURL(url as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary) else {
            return nil
        }
        let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true,
                                        kCGImageSourceCreateThumbnailWithTransform: true,
                                        kCGImageSourceShouldCacheImmediately: true,
                                        kCGImageSourceThumbnailMaxPixelSize: Swift.max(1, maxPixel)]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }
}
