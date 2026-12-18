// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import ImageIO
import PhotosUI
import SnapKit
import TOCropViewController
import UIKit
import UniformTypeIdentifiers

/// KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 1 to 4 and 34 to 38; redesign v2, C06): what the screens show of a
/// group's photo, from the chat objcTox keeps it on (OCTChat.groupPhotoData): the picture of the group's tile, which
/// rows of it the dossier offers, the words of a change that did not go, and the photo whole in the app's viewer. The
/// same as Android's AirGroupPhoto. Who may change the photo is objcTox's answer (groupPhotoEditCheck), and the JPEG is
/// objcTox's too (setGroupPhoto): nothing of the rules is written here. Main thread.
enum AirGroupPhoto {
    /// The rows of the photo the dossier offers (rules 1 to 4).
    enum Rows: Equatable {
        /// None: a member who is neither founder nor moderator, Khandaq Community, a group we left.
        case none
        /// Set, or change and remove, while the group is connected here.
        case on
        /// A founder or a moderator while the group is not connected here: the rows stand off, and the line under them
        /// says why (rule 2).
        case off
    }

    /// The light of a row that is off while the group is not connected, as Android's (AirChatPanel.DISABLED_ALPHA).
    static let offAlpha: CGFloat = 0.38

    /// The pictures decoded, by the SHA-256 of their JPEG: one picture for one photo, whichever screen draws it.
    private static let pictures: NSCache<NSData, UIImage> = {
        let cache = NSCache<NSData, UIImage>()
        cache.countLimit = 64
        return cache
    }()

    /// The picture of a group's tile, which the tile crops to its middle (rule 34); nil for its initials: a group that
    /// holds no JPEG, or one that does not decode (rule 11), Khandaq Community (its logo), and a chat that is no group.
    static func image(of chat: OCTChat?) -> UIImage? {
        guard let chat = chat, !chat.isInvalidated, chat.isGroup, !KhandaqCommunity.isCommunity(chat),
              let jpeg = chat.groupPhotoData, !jpeg.isEmpty else {
            return nil
        }
        return image(jpeg: jpeg, digest: chat.groupPhotoHash)
    }

    /// The picture of a JPEG, decoded once for its `digest` (the chat's groupPhotoHash; taken from the bytes when it is
    /// not 32 bytes long).
    static func image(jpeg: Data, digest: Data?) -> UIImage? {
        let key: Data
        if let digest = digest, digest.count == 32 {
            key = digest
        }
        else {
            key = OCTGroupPhoto.sha256(jpeg)
        }
        if let picture = pictures.object(forKey: key as NSData) {
            return picture
        }
        guard let picture = UIImage(data: jpeg) else {
            return nil
        }
        pictures.setObject(picture, forKey: key as NSData)
        return picture
    }

    /// The rows of the dossier for objcTox's answer (`check`, groupPhotoEditCheck) and our role there now: on for
    /// Done, off for a founder or a moderator while the group is not connected, none otherwise and in a group we left.
    static func rows(check: OCTGroupPhotoResult, selfRole: OCTToxGroupRole, left: Bool) -> Rows {
        guard !left else {
            return .none
        }
        switch check {
            case .done:
                return .on
            case .notConnected:
                return OCTGroupPhoto.isManager(role: selfRole.rawValue) ? .off : .none
            default:
                return .none
        }
    }

    /// The words of a change that did not go, nil for Done (Android's AirGroupPhoto.failure). Not allowed says what our
    /// role does now, as the dossier says it.
    static func failure(_ result: OCTGroupPhotoResult, selfRole: OCTToxGroupRole) -> String? {
        switch result {
            case .done:
                return nil
            case .tooSmall:
                return String(localized: "air_group_photo_too_small")
            case .unusable:
                return String(localized: "air_group_photo_unusable")
            case .notConnected:
                return String(localized: "air_group_photo_offline")
            case .notAllowed:
                switch selfRole {
                    case .observer:
                        return String(localized: "air_group_you_observer")
                    case .user:
                        return String(localized: "air_group_you_user")
                    default:
                        return String(localized: "error_failed_photo")
                }
            default:
                return String(localized: "error_failed_photo")
        }
    }

    // MARK: The viewer

    /// The folder of the copy the viewer shows, in the caches: the last photo opened alone.
    static var viewerFolder: URL {
        return FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("group-photo-viewer", isDirectory: true)
    }

    /// The photo as a file of its own for the viewer, which shows files: the JPEG written whole, in place of the one
    /// opened before; nil for a chat without a picture or a write that failed.
    static func viewerFile(for chat: OCTChat) -> URL? {
        guard image(of: chat) != nil, let jpeg = chat.groupPhotoData else {
            return nil
        }
        let folder = viewerFolder
        forgetViewerFile()
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
            let file = folder.appendingPathComponent("group-photo.jpg")
            try jpeg.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            return file
        }
        catch {
            return nil
        }
    }

    /// The copy of the viewer goes, with the screen that opened it.
    static func forgetViewerFile() {
        try? FileManager.default.removeItem(at: viewerFolder)
    }

    /// The photo whole in the app's viewer (rule 35), named by the group and dated by its change; false, and nothing
    /// opens, for a group without a picture.
    @discardableResult
    static func open(_ chat: OCTChat, title: String, from host: UIViewController) -> Bool {
        guard let file = viewerFile(for: chat) else {
            return false
        }
        let setAt = TimeInterval(UInt64(bitPattern: chat.groupPhotoSetAt))
        let item = GalleryItem(url: file, isVideo: false, senderName: title, date: Date(timeIntervalSince1970: setAt))
        host.present(MediaGalleryViewController(items: [item], startIndex: 0), animated: true, completion: nil)
        return true
    }
}

/// KHANDAQ (GRP-25, rules 11 and 34): a watch on the photo of one group's chat: `changed` on the main thread whenever
/// objcTox writes it (a state or a JPEG taken, a change made here, a removal, the group gone). The answer waits for the
/// next turn of the main loop: Realm may call the block inside objcTox's next write, and a screen that reads through
/// the queue of the realm manager there would wait on the queue its thread holds
/// (AirGroupDossierController.observePrivacy). It ends with its owner, or with stop.
final class AirGroupPhotoWatch {
    private var token: RLMNotificationToken?

    deinit {
        token?.invalidate()
    }

    func watch(_ chat: OCTChat, changed: @escaping () -> Void) {
        guard token == nil, !chat.isInvalidated, chat.realm != nil else {
            return
        }
        token = chat.addNotificationBlock({ deleted, _, _ in
            guard !deleted else {
                return
            }
            DispatchQueue.main.async(execute: changed)
        }, keyPaths: ["groupPhotoData"])
    }

    func stop() {
        token?.invalidate()
        token = nil
    }
}

/// KHANDAQ (GRP-25, rules 34, 35 and 38; redesign v2, C06): the group's tile at the head of its dossier, at the size of
/// a profile photo (96, as Android's kq_size_avatar_large): its photo or its initials on its tone, Khandaq Community's
/// logo. A photo opens whole on a tap and is a button named Group photo; without one the tile is no element of its own,
/// as the name under it says the group.
final class AirGroupHeadTile: UIControl {
    let tile = AirTileView(side: KQSize.avatarLarge, initialsFont: KQFont.font(.display),
                           cornerRadius: KQSize.avatarLarge * KQRatio.avatarCorner)
    /// Whether a tap opens the photo.
    private(set) var opens = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.group.dossier.tile"
        addSubview(tile)
        tile.snp.makeConstraints {
            $0.edges.equalToSuperview()
            $0.size.equalTo(KQSize.avatarLarge)
        }
        show(style: .group(initials: "", tone: 0), photo: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func show(style: AirTileView.Style, photo: UIImage?) {
        tile.configure(style: style, photo: photo)
        opens = photo != nil && style != .community
        isUserInteractionEnabled = opens
        isAccessibilityElement = opens
        accessibilityLabel = opens ? String(localized: "air_group_photo") : nil
        accessibilityTraits = opens ? UIAccessibilityTraitButton | UIAccessibilityTraitImage : UIAccessibilityTraitNone
    }
}

/// KHANDAQ (GRP-25, rule 6; redesign v2, C06): a new photo of a group as the person chooses it, as Android's: the
/// system's picker (PHPicker: images only, one, nothing of the library asked for), then the square of it in the app's
/// crop (KhandaqCropViewController held at 1:1, as Android's uCrop 1:1). objcTox makes the JPEG of the square (rule 7).
/// The host keeps the picker while it runs.
final class AirGroupPhotoPicker: NSObject {
    enum Outcome {
        /// The square the person chose, upright.
        case square(UIImage)
        /// What was picked is no picture the system reads: "This picture could not be used.".
        case unusable
        case cancelled
    }

    /// The side a picture is read at for the crop at most: far more than the 512 of the photo (rule 5), so the crop can
    /// still zoom; a 48-megapixel photo is not decoded whole.
    static let cropSide = 2048

    private weak var host: UIViewController?
    private var finish: ((Outcome) -> Void)?

    /// Opens the picker over `host`; `finish` once, on the main thread.
    func start(from host: UIViewController, finish: @escaping (Outcome) -> Void) {
        self.host = host
        self.finish = finish
        var configuration = PHPickerConfiguration()
        configuration.filter = .images
        configuration.selectionLimit = 1
        let picker = PHPickerViewController(configuration: configuration)
        picker.delegate = self
        host.present(picker, animated: true, completion: nil)
    }

    /// The longer side a picture of `width` by `height` pixels is read at for the crop: its own up to `cropSide`; above
    /// that `cropSide`, or more where a narrow picture would fall under 64 on its shorter side, which would make a
    /// picture "too small" that is not (rule 6).
    static func readSide(width: Int, height: Int) -> Int {
        let long = max(width, height)
        let short = min(width, height)
        guard short > 0, long > cropSide else {
            return max(long, 0)
        }
        let keepsShort = Int((Double(kOCTGroupPhotoSourceSideMin) * Double(long) / Double(short)).rounded(.up))
        return min(long, max(cropSide, keepsShort))
    }

    /// The picture of a file, upright (its orientation applied to the pixels), read at `readSide`; nil for a file the
    /// system does not read as a picture.
    static func upright(_ url: URL) -> UIImage? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int else {
            return nil
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: readSide(width: width, height: height),
        ]
        guard let picture = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            return nil
        }
        return UIImage(cgImage: picture)
    }

    private func end(_ outcome: Outcome) {
        let done = finish
        finish = nil
        done?(outcome)
    }

    private func crop(_ picture: UIImage) {
        guard let host = host else {
            end(.cancelled)
            return
        }
        let crop = AirGroupPhotoPicker.cropController(for: picture)
        crop.delegate = self
        host.present(crop, animated: true, completion: nil)
    }

    /// The app's crop over `picture`, held at a square: the ratio locked to 1:1, no sheet of other ratios, no reset to
    /// another one (rule 6).
    static func cropController(for picture: UIImage) -> KhandaqCropViewController {
        let crop = KhandaqCropViewController(image: picture)
        crop.aspectRatioPreset = .presetSquare
        crop.aspectRatioLockEnabled = true
        crop.resetAspectRatioEnabled = false
        crop.aspectRatioPickerButtonHidden = true
        return crop
    }
}

extension AirGroupPhotoPicker: PHPickerViewControllerDelegate {
    /// The file of the item chosen is read at once, off the main thread (it goes when the loader returns).
    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true, completion: nil)
        guard let provider = results.first?.itemProvider else {
            end(.cancelled)
            return
        }
        provider.loadFileRepresentation(forTypeIdentifier: UTType.image.identifier) { [weak self] url, _ in
            let picture = url.flatMap { AirGroupPhotoPicker.upright($0) }
            DispatchQueue.main.async {
                guard let self = self else {
                    return
                }
                if let picture = picture {
                    self.crop(picture)
                }
                else {
                    self.end(.unusable)
                }
            }
        }
    }
}

extension AirGroupPhotoPicker: TOCropViewControllerDelegate {
    func cropViewController(_ cropViewController: TOCropViewController, didCropTo image: UIImage, with cropRect: CGRect,
                            angle: Int) {
        cropViewController.dismiss(animated: true, completion: nil)
        end(.square(image))
    }

    func cropViewController(_ cropViewController: TOCropViewController, didFinishCancelled cancelled: Bool) {
        cropViewController.dismiss(animated: true, completion: nil)
        end(.cancelled)
    }
}
