// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

protocol ProfileMainControllerDelegate: class {
    func profileMainControllerLogout(_ controller: ProfileMainController)
    func profileMainControllerDeleteProfile(_ controller: ProfileMainController)
    func profileMainControllerShowProfileDetails(_ controller: ProfileMainController)
    func profileMainControllerDidChangeAvatar(_ controller: ProfileMainController)
    func profileMainControllerDidChangeUserName(_ controller: ProfileMainController)
}

/// "You" (redesign stage 3, E17), opened from the "you" block of the Air screen: first the QR code of
/// your ID with Share ID and Copy ID, then your photo, name and status, edited where they stand, then
/// Details (the ID in its three parts, Change antispam with its consequence, Password and PIN), and at
/// the bottom Log out and Delete the profile from this device, each asked once with what it does.
class ProfileMainController: AirScrollController {
    weak var delegate: ProfileMainControllerDelegate?

    fileprivate weak var submanagerUser: OCTSubmanagerUser!

    fileprivate let qrView = AirQRView()
    fileprivate let shareButton = AirButton(style: .ink, title: String(localized: "air_you_share"))
    fileprivate let copyButton = AirButton(style: .normal, title: String(localized: "air_you_copy"), icon: "copy")
    // KHANDAQ (links, task 11): the QR code and Share hold your link; Copy link and Reset link next to Copy ID.
    fileprivate let copyLinkButton = AirButton(style: .normal, title: String(localized: "air_you_copy_link"), icon: "copy")
    fileprivate let resetLinkButton = AirButton(style: .normal, title: String(localized: "air_you_reset_link"))
    fileprivate let photoButton = AirYouPhotoButton()
    fileprivate let nameField = AirYouField(placeholder: String(localized: "air_you_name_placeholder"),
                                            maxBytes: Int(kOCTToxMaxNameLength))
    /// KHANDAQ (names, docs/NAMES.md §3): what is wrong with the name typed, or with the one kept from before the rules.
    fileprivate let nameNote = AirFieldNote(hint: nil)
    fileprivate let nameCheck = OwnNameCheck()
    /// A name typed that breaks a rule: the field keeps it, and nothing is saved until it is fixed.
    fileprivate var refusedName: String?
    // KHANDAQ (tester 8254): the status wraps onto as many lines as it takes instead of running off the field.
    fileprivate let statusField = AirYouTextArea(placeholder: String(localized: "air_you_status_placeholder"),
                                                 maxBytes: Int(kOCTToxMaxStatusMessageLength))
    fileprivate let idParts = AirIdPartsView()
    /// What Log out means: it changes when a profile without a password gets one (stage 4).
    fileprivate let logoutNote = AirKit.note("")

    init(theme: Theme, submanagerUser: OCTSubmanagerUser) {
        self.submanagerUser = submanagerUser
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_you")
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The QR card at the head of the screen, which the tile of the "you" block grows into.
    var qrPlate: UIView {
        return qrView
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.you.screen"
        buildSections()
        refresh()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        refresh()
    }
}

// MARK: - Sections

private extension ProfileMainController {
    func buildSections() {
        // 1. The QR code of your ID, and sharing it.
        shareButton.accessibilityIdentifier = "air.you.share"
        shareButton.addTarget(self, action: #selector(shareTapped), for: .touchUpInside)
        copyButton.accessibilityIdentifier = "air.you.copy"
        copyButton.addTarget(self, action: #selector(copyTapped), for: .touchUpInside)
        copyLinkButton.accessibilityIdentifier = "air.you.copyLink"
        copyLinkButton.addTarget(self, action: #selector(copyLinkTapped), for: .touchUpInside)
        resetLinkButton.accessibilityIdentifier = "air.you.resetLink"
        resetLinkButton.addTarget(self, action: #selector(resetLinkTapped), for: .touchUpInside)
        let qrHolder = UIView()
        qrHolder.addSubview(qrView)
        qrView.snp.makeConstraints {
            $0.top.bottom.centerX.equalToSuperview()
            $0.width.equalToSuperview().priority(.high)
            $0.width.lessThanOrEqualToSuperview()
            $0.width.lessThanOrEqualTo(AirQRView.maxSide)
        }
        addSection(nil, views: [qrHolder, AirKit.buttonRow([shareButton, copyLinkButton], traits: traitCollection),
                                AirKit.buttonRow([copyButton, resetLinkButton], traits: traitCollection)])

        // 2. Photo, name and status, edited where they stand.
        photoButton.addTarget(self, action: #selector(photoTapped), for: .touchUpInside)
        nameField.field.accessibilityIdentifier = "air.you.name"
        nameField.field.accessibilityLabel = String(localized: "air_you_name")
        nameField.field.returnKeyType = .done
        nameField.onCommit = { [weak self] text in
            self?.commitName(text)
        }
        nameField.onChange = { [weak self] text in
            self?.nameCheck.textChanged(text)
        }
        nameCheck.onWords = { [weak self] words in
            self?.showNameWords(words)
        }
        statusField.textView.accessibilityIdentifier = "air.you.status"
        statusField.textView.accessibilityLabel = String(localized: "air_you_status")
        statusField.textView.returnKeyType = .done
        statusField.onCommit = { [weak self] text in
            self?.commitStatus(text)
        }
        let nameColumn = AirKit.column([AirKit.heading(String(localized: "air_you_name")), nameField], spacing: KQSpace.x8)
        let nameRow = UIStackView(arrangedSubviews: [photoButton, nameColumn])
        nameRow.axis = .horizontal
        nameRow.alignment = .bottom
        nameRow.spacing = KQSpace.x12
        let statusColumn = AirKit.column([AirKit.heading(String(localized: "air_you_status")), statusField], spacing: KQSpace.x8)
        // Hidden while it says nothing, so the screen keeps its layout (the stack gives a hidden view no spacing).
        nameNote.isHidden = true
        addSection(nil, views: [nameRow, nameNote, statusColumn])

        // 3. Details: the ID in its parts, the antispam and the protection of the profile.
        let antispam = AirSettingRow(title: String(localized: "air_you_antispam"), opens: false)
        antispam.accessibilityIdentifier = "air.you.antispam"
        antispam.addTarget(self, action: #selector(antispamTapped), for: .touchUpInside)
        let security = AirSettingRow(title: String(localized: "air_you_security"))
        security.accessibilityIdentifier = "air.you.security"
        security.addTarget(self, action: #selector(securityTapped), for: .touchUpInside)
        let section = addSection(String(localized: "air_you_details"), views: [idParts], rows: [antispam, security])
        section.accessibilityIdentifier = "air.you.details"

        // 4. Log out, with what it means said before it is pressed.
        let logout = AirButton(style: .normal, title: String(localized: "air_you_logout"))
        logout.accessibilityIdentifier = "air.you.logout"
        logout.addTarget(self, action: #selector(logoutTapped), for: .touchUpInside)
        let logoutSection = addSection(nil, views: [logout, logoutNote])

        // 5. Deleting the profile, set apart at the very bottom.
        let delete = AirButton(style: .danger, title: String(localized: "air_you_delete"))
        delete.accessibilityIdentifier = "air.you.delete"
        delete.addTarget(self, action: #selector(deleteTapped), for: .touchUpInside)
        column.setCustomSpacing(KQSpace.x48, after: logoutSection)
        addSection(nil, views: [delete])
    }

    func refresh() {
        guard isViewLoaded, let user = submanagerUser else {
            return
        }
        logoutNote.text = logoutMessage
        let address = user.userAddress
        qrView.text = ownLink ?? address
        idParts.configure(address: address)

        let name = user.userName() ?? "" // names: raw (the editor of your own name; the tile shows it cleaned)
        if !nameField.isEditing && refusedName == nil {
            nameField.text = name
            // KHANDAQ (names, docs/NAMES.md §3.5): a name kept from before the rules says what is wrong with it here.
            showNameWords(name.isEmpty ? nil : OwnNameCheck.words(of: OwnNameCheck.verdict(name)))
        }
        if !statusField.isEditing {
            statusField.text = user.userStatusMessage() ?? ""
        }
        let photo = user.userAvatar().flatMap { UIImage(data: $0) }
        photoButton.configure(initials: AirInitials.from(NameDisplay.own(name)), photo: photo)
    }
}

// MARK: - Actions

private extension ProfileMainController {
    @objc func shareTapped() {
        guard let link = ownLink else {
            return
        }
        let share = UIActivityViewController(activityItems: [String(localized: "link_share_text_format", link)], applicationActivities: nil)
        share.popoverPresentationController?.sourceView = shareButton
        share.popoverPresentationController?.sourceRect = shareButton.bounds
        present(share, animated: true, completion: nil)
    }

    /// KHANDAQ (links, task 11): your link (docs/LINKS.md §5), with your name as a hint; nil before the profile is up.
    var ownLink: String? {
        guard let user = submanagerUser else {
            return nil
        }
        return KhandaqLink.ownLink(address: user.userAddress, name: user.userName()) // names: raw (KhandaqLink cleans it)
    }

    @objc func copyLinkTapped() {
        guard let link = ownLink else {
            return
        }
        UIPasteboard.general.string = link
        AirToast.show(String(localized: "air_you_link_copied"), in: view)
    }

    @objc func copyTapped() {
        guard let address = submanagerUser?.userAddress else {
            return
        }
        UIPasteboard.general.string = address
        AirToast.show(String(localized: "air_you_copied"), in: view)
    }

    func commitName(_ text: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let current = submanagerUser.userName() ?? "" // names: raw (what the editor compares with)
        // A name cannot be emptied: the field takes the name back.
        guard !trimmed.isEmpty, trimmed != current else {
            refusedName = nil
            nameField.text = current
            showNameWords(current.isEmpty ? nil : OwnNameCheck.words(of: OwnNameCheck.verdict(current)))
            return
        }
        // KHANDAQ (names, docs/NAMES.md §3.3): a name that breaks a rule is not saved; the field keeps what was typed
        // and says what is wrong.
        guard let name = nameCheck.settle(text).normalized else {
            refusedName = text
            return
        }
        refusedName = nil
        guard name != current else {
            nameField.text = current
            return
        }
        do {
            try submanagerUser.setUserName(name)
            nameField.text = name
            refresh()
            delegate?.profileMainControllerDidChangeUserName(self)
            UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, String(localized: "air_you_saved"))
        }
        catch let error as NSError {
            nameField.text = current
            handleErrorWithType(.toxSetInfoCodeName, error: error)
        }
    }

    private func showNameWords(_ words: String?) {
        nameNote.isHidden = words == nil
        if let words = words {
            nameNote.showRefusal(words)
        }
        else {
            nameNote.clear()
        }
    }

    func commitStatus(_ text: String) {
        let status = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let current = submanagerUser.userStatusMessage() ?? ""
        guard status != current else {
            statusField.text = current
            return
        }
        do {
            try submanagerUser.setUserStatusMessage(status)
            statusField.text = status
            UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, String(localized: "air_you_saved"))
        }
        catch let error as NSError {
            statusField.text = current
            handleErrorWithType(.toxSetInfoCodeStatusMessage, error: error)
        }
    }

    // E21: the questions of You come from below, say what happens in one sentence and put the verb
    // on the button.
    @objc func antispamTapped() {
        changeAntispam(words: "air_you_antispam", source: view)
    }

    /// KHANDAQ (links, task 11): Reset link is Change antispam in the words of links (docs/LINKS.md §10): the link
    /// holds the antispam, so the old links and QR codes stop taking requests.
    @objc func resetLinkTapped() {
        changeAntispam(words: "air_you_reset_link", source: resetLinkButton)
    }

    /// `words`: the prefix of the title, message, action and done strings.
    func changeAntispam(words: String, source: UIView) {
        let sheet = AirConfirm.sheet(title: String(localized: words + "_title"),
                                     message: String(localized: words + "_message"),
                                     verb: String(localized: words + "_action"),
                                     source: source) { [weak self] in
            guard let self = self, let user = self.submanagerUser else {
                return
            }
            user.nospam = AirYouId.newAntispam(replacing: user.nospam)
            self.refresh()
            AirToast.show(String(localized: words + "_done"), in: self.view)
        }
        present(sheet, animated: true, completion: nil)
    }

    @objc func securityTapped() {
        delegate?.profileMainControllerShowProfileDetails(self)
    }

    /// What logging out means for this profile: one made without a password opens again without one
    /// (its key stays in this iPhone's keychain, stage 4).
    private var logoutMessage: String {
        return String(localized: ProfileDeviceKey.activeProfileHasKey ? "air_you_logout_message_device" : "air_you_logout_message")
    }

    @objc func logoutTapped() {
        let sheet = AirConfirm.sheet(title: String(localized: "air_you_logout_title"),
                                     message: logoutMessage,
                                     verb: String(localized: "air_you_logout"),
                                     style: .default,
                                     source: view) { [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.profileMainControllerLogout(self)
        }
        present(sheet, animated: true, completion: nil)
    }

    @objc func deleteTapped() {
        let name = UserDefaultsManager().lastActiveProfile ?? ""
        let sheet = AirConfirm.sheet(title: String(localized: "air_you_delete_title"),
                                     message: String(localized: "air_you_delete_message_format", NameDisplay.isolate(name.isEmpty ? String(localized: "air_you") : name)),
                                     verb: String(localized: "air_you_delete_action"),
                                     source: view) { [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.profileMainControllerDeleteProfile(self)
        }
        present(sheet, animated: true, completion: nil)
    }
}

// MARK: - Photo

extension ProfileMainController: UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [String : Any]) {
        dismiss(animated: true, completion: nil)

        guard let image = AirAvatarImage.picked(info) else {
            return
        }

        applyAvatarImage(image)
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        dismiss(animated: true, completion: nil)
    }
}

private extension ProfileMainController {
    @objc func photoTapped() {
        let alert = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        alert.popoverPresentationController?.sourceView = photoButton
        alert.popoverPresentationController?.sourceRect = photoButton.bounds

        if UIImagePickerController.isSourceTypeAvailable(.camera) {
            alert.addAction(UIAlertAction(title: String(localized: "photo_from_camera"), style: .default) { [unowned self] _ -> Void in
                MediaPermission.requestCameraAccess(from: self) { granted in
                    guard granted else {
                        return
                    }

                    let controller = UIImagePickerController()
                    controller.sourceType = .camera
                    controller.delegate = self
                    // KHANDAQ (#8): let the user crop/zoom the shot before it becomes the avatar.
                    controller.allowsEditing = true
                    if UIImagePickerController.isCameraDeviceAvailable(.front) {
                        controller.cameraDevice = .front
                    }
                    self.present(controller, animated: true, completion: nil)
                }
            })
        }

        alert.addAction(UIAlertAction(title: String(localized: "photo_from_photo_library"), style: .default) { [unowned self] _ -> Void in
            if let controller = AirAvatarImage.libraryPicker(delegate: self) {
                self.present(controller, animated: true, completion: nil)
            }
        })

        if submanagerUser.userAvatar() != nil {
            alert.addAction(UIAlertAction(title: String(localized: "alert_delete"), style: .destructive) { [unowned self] _ -> Void in
                self.removeAvatar()
            })
        }

        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))

        present(alert, animated: true, completion: nil)
    }

    func removeAvatar() {
        do {
            try submanagerUser.setUserAvatar(nil)
            refresh()
            delegate?.profileMainControllerDidChangeAvatar(self)
        }
        catch let error as NSError {
            handleErrorWithType(.changeAvatar, error: error)
        }
    }

    func applyAvatarImage(_ image: UIImage) {
        let data: Data
        do {
            data = try AirAvatarImage.pngData(AirAvatarImage.square(image))
        }
        catch {
            handleErrorWithType(.convertImageToPNG, error: nil)
            return
        }

        do {
            try submanagerUser.setUserAvatar(data)
            refresh()
            delegate?.profileMainControllerDidChangeAvatar(self)
        }
        catch let error as NSError {
            handleErrorWithType(.changeAvatar, error: error)
        }
    }
}

// MARK: - The avatar

/// KHANDAQ (ideas 1): a photo made into the avatar Tox carries, the same on "You" and on the first page of
/// the first launch: the square the person chose in the picker (the middle square of anything else), as
/// PNG within kOCTManagerMaxAvatarSize.
enum AirAvatarImage {
    struct PNGFromDataError: Error {}

    /// The photo library with the system's square crop; nil where there is no library.
    /// KHANDAQ (#8): PHPicker has no crop step, so the avatar was auto-center-cropped with no
    /// way to zoom/reposition. UIImagePickerController with allowsEditing gives the native
    /// move-and-scale square crop (and needs no photo permission since iOS 11).
    static func libraryPicker(delegate: UIImagePickerControllerDelegate & UINavigationControllerDelegate) -> UIImagePickerController? {
        guard UIImagePickerController.isSourceTypeAvailable(.photoLibrary) else {
            return nil
        }
        let controller = UIImagePickerController()
        controller.sourceType = .photoLibrary
        controller.delegate = delegate
        controller.allowsEditing = true
        return controller
    }

    /// What the picker hands back. KHANDAQ (#8): the picker runs with allowsEditing, so prefer the user's
    /// crop/zoom result.
    static func picked(_ info: [String: Any]) -> UIImage? {
        return (info[UIImagePickerControllerEditedImage] ?? info[UIImagePickerControllerOriginalImage]) as? UIImage
    }

    /// The middle square of a photo that is not square already.
    static func square(_ image: UIImage) -> UIImage {
        guard image.size.width != image.size.height else {
            return image
        }
        let side = min(image.size.width, image.size.height)
        let x = (image.size.width - side) / 2
        let y = (image.size.height - side) / 2
        return image.cropWithRect(CGRect(x: x, y: y, width: side, height: side))
    }

    static func pngData(_ image: UIImage) throws -> Data {
        var imageSize = image.size

        // Maximum png size will be (4 * width * height)
        // * 1.5 to get as big avatar size as possible
        while OCTToxFileSize(4 * imageSize.width * imageSize.height) > OCTToxFileSize(1.5 * Double(kOCTManagerMaxAvatarSize)) {
            imageSize.width *= 0.9
            imageSize.height *= 0.9
        }

        imageSize.width = ceil(imageSize.width)
        imageSize.height = ceil(imageSize.height)

        var data: Data
        var tempImage = image

        repeat {
            // UIGraphicsBeginImageContext throws on apps linked against the iOS 17+ SDK
            // (the avatar could not be set at all on iOS 26).
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            format.opaque = false
            let renderer = UIGraphicsImageRenderer(size: imageSize, format: format)
            let drawSize = imageSize
            tempImage = renderer.image { _ in
                tempImage.draw(in: CGRect(origin: CGPoint.zero, size: drawSize))
            }

            guard let theData = UIImagePNGRepresentation(tempImage) else {
                throw PNGFromDataError()
            }
            data = theData

            imageSize.width *= 0.9
            imageSize.height *= 0.9
        } while (OCTToxFileSize(data.count) > kOCTManagerMaxAvatarSize)

        return data
    }
}

// MARK: - Opening from the "you" block

/// The "you" block opening "You" (E17): your tile flies to the head of "You" and grows as it fades,
/// while the QR card comes out of the tile's place and grows to its own, so the ink tile turns into the
/// white card; the rest of the screen comes in under them. Only transform and opacity move. With Reduce
/// Motion nothing travels: the screen fades in, at the capped duration. Going back is the usual pop, so
/// the edge swipe keeps working.
final class AirYouTransition: NSObject, UINavigationControllerDelegate, UIViewControllerAnimatedTransitioning {
    func navigationController(_ navigationController: UINavigationController,
                              animationControllerFor operation: UINavigationControllerOperation,
                              from fromVC: UIViewController,
                              to toVC: UIViewController) -> UIViewControllerAnimatedTransitioning? {
        guard operation == .push, fromVC is ChatListController, toVC is ProfileMainController else {
            return nil
        }
        return self
    }

    func transitionDuration(using transitionContext: UIViewControllerContextTransitioning?) -> TimeInterval {
        return KQMotion.duration(KQMotion.reveal)
    }

    func animateTransition(using context: UIViewControllerContextTransitioning) {
        guard let from = context.viewController(forKey: .from) as? ChatListController,
              let to = context.viewController(forKey: .to) as? ProfileMainController else {
            context.completeTransition(!context.transitionWasCancelled)
            return
        }
        let container = context.containerView
        to.view.frame = context.finalFrame(for: to)
        container.addSubview(to.view)
        to.view.layoutIfNeeded()
        guard context.isAnimated else {
            context.completeTransition(!context.transitionWasCancelled)
            return
        }

        let source = from.youTile
        let target = to.qrPlate
        let start = source.convert(source.bounds, to: container)
        let end = target.convert(target.bounds, to: container)
        let duration = transitionDuration(using: context)
        to.view.alpha = 0

        let travels = !UIAccessibilityIsReduceMotionEnabled() && source.window != nil
            && container.bounds.intersects(start) && start.width > 0 && end.width > 0
        guard travels, let snapshot = source.snapshotView(afterScreenUpdates: false) else {
            UIView.animate(withDuration: duration, animations: {
                to.view.alpha = 1
            }, completion: { _ in
                context.completeTransition(!context.transitionWasCancelled)
            })
            return
        }

        snapshot.frame = start
        container.addSubview(snapshot)
        source.alpha = 0
        target.transform = AirYouTransition.transform(laying: end, over: start)
        let overTheCard = AirYouTransition.transform(laying: start, over: end)

        let options = UIViewKeyframeAnimationOptions(rawValue: UIViewAnimationOptions.curveEaseInOut.rawValue)
        UIView.animateKeyframes(withDuration: duration, delay: 0, options: options, animations: {
            UIView.addKeyframe(withRelativeStartTime: 0, relativeDuration: 1) {
                to.view.alpha = 1
                target.transform = .identity
                snapshot.transform = overTheCard
            }
            // The tile is gone before its enlarged pixels could show.
            UIView.addKeyframe(withRelativeStartTime: 0, relativeDuration: 0.3) {
                snapshot.alpha = 0
            }
        }, completion: { _ in
            snapshot.removeFromSuperview()
            source.alpha = 1
            target.transform = .identity
            to.view.alpha = 1
            context.completeTransition(!context.transitionWasCancelled)
        })
    }

    /// Lays a view that stands at `frame` over `other`: centre onto centre, scaled by the widths.
    static func transform(laying frame: CGRect, over other: CGRect) -> CGAffineTransform {
        let scale = other.width / frame.width
        return CGAffineTransform(translationX: other.midX - frame.midX, y: other.midY - frame.midY)
            .scaledBy(x: scale, y: scale)
    }
}

// MARK: - The ID

/// Your ID as "You" shows it: its three parts, and a new antispam.
enum AirYouId {
    struct Parts: Equatable {
        let key: String
        let antispam: String
        let check: String
    }

    /// The key, the antispam and the check of a whole ID; nil for anything else.
    static func parts(of address: String) -> Parts? {
        let hex = AirToxId.clean(address)
        guard hex.count == AirToxId.length else {
            return nil
        }
        let key = String(hex.prefix(AirToxId.keyLength))
        let antispam = String(hex.dropFirst(AirToxId.keyLength).prefix(AirToxId.antispamLength))
        let check = String(hex.suffix(AirToxId.checkLength))
        return Parts(key: key, antispam: antispam, check: check)
    }

    /// Any other 32-bit number than the antispam in use: the old ID stops taking requests.
    static func newAntispam(replacing current: OCTToxNoSpam) -> OCTToxNoSpam {
        var value = current
        while value == current {
            value = OCTToxNoSpam.random(in: OCTToxNoSpam.min...OCTToxNoSpam.max)
        }
        return value
    }
}

/// The QR code of your ID, dark modules on white in both themes: that is what cameras read best.
final class AirQRView: UIView {
    /// The whole width of any phone; on a tablet the card stops growing here.
    static let maxSide: CGFloat = 400

    var text = "" {
        didSet {
            if text != oldValue {
                render()
            }
        }
    }

    private let imageView = UIImageView()

    override init(frame: CGRect) {
        super.init(frame: frame)
        // Set off by its ground, as every card is: no frame around it.
        backgroundColor = KQColor.fixedWhite
        layer.cornerRadius = KQRadius.card
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitImage
        accessibilityLabel = String(localized: "air_you_qr")
        accessibilityHint = String(localized: "air_you_qr_hint")
        accessibilityIdentifier = "air.you.qr"

        imageView.contentMode = .scaleAspectFit
        imageView.layer.magnificationFilter = kCAFilterNearest
        // The card sets the size; the image of the code scales into it rather than pushing it wider.
        for axis in [UILayoutConstraintAxis.horizontal, .vertical] {
            imageView.setContentCompressionResistancePriority(.defaultLow, for: axis)
            imageView.setContentHuggingPriority(.defaultLow, for: axis)
        }
        addSubview(imageView)
        imageView.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x16)
        }
        snp.makeConstraints {
            $0.height.equalTo(snp.width)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    private func render() {
        guard !text.isEmpty, let filter = CIFilter(name: "CIQRCodeGenerator") else {
            imageView.image = nil
            return
        }
        filter.setValue(text.data(using: .utf8), forKey: "inputMessage")
        filter.setValue("M", forKey: "inputCorrectionLevel")
        guard let output = filter.outputImage else {
            imageView.image = nil
            return
        }
        // Whole pixels per module; the image view scales it up without smoothing.
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        guard let image = CIContext().createCGImage(scaled, from: scaled.extent) else {
            imageView.image = nil
            return
        }
        imageView.image = UIImage(cgImage: image)
    }
}

/// The three parts of your ID, each named, in groups of four.
final class AirIdPartsView: UIView {
    private let keyValue = AirKit.label(.mono, color: KQColor.ink, lines: 0)
    private let antispamValue = AirKit.label(.mono, color: KQColor.ink, lines: 0)
    private let checkValue = AirKit.label(.mono, color: KQColor.ink, lines: 0)

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.surface
        layer.cornerRadius = KQRadius.card
        accessibilityIdentifier = "air.you.id"

        let rows = [
            part(String(localized: "air_you_part_key"), keyValue),
            part(String(localized: "air_you_part_antispam"), antispamValue),
            part(String(localized: "air_you_part_check"), checkValue),
        ]
        let stack = AirKit.column(rows, spacing: KQSpace.x12)
        // An ID reads left to right in every language.
        stack.semanticContentAttribute = .forceLeftToRight
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x16)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(address: String) {
        guard let parts = AirYouId.parts(of: address) else {
            keyValue.text = address
            antispamValue.text = nil
            checkValue.text = nil
            return
        }
        set(keyValue, AirKeyFormat.lines(parts.key))
        set(antispamValue, AirKeyFormat.lines(parts.antispam))
        set(checkValue, AirKeyFormat.lines(parts.check))
    }

    private func part(_ name: String, _ value: UILabel) -> UIView {
        let title = AirKit.label(.caption, color: KQColor.ink3)
        title.text = name
        value.isAccessibilityElement = true
        value.accessibilityLabel = name
        value.textAlignment = .left
        return AirKit.column([title, value], spacing: KQSpace.x4)
    }

    private func set(_ label: UILabel, _ text: String) {
        label.text = text
        label.accessibilityValue = text.replacingOccurrences(of: "\n", with: " ")
    }
}

/// Your photo, or your initials on the ink tile; a tap changes it.
final class AirYouPhotoButton: UIControl {
    static let side: CGFloat = KQSpace.x64

    private let tile = AirTileView(side: AirYouPhotoButton.side)

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = String(localized: "air_you_photo")
        accessibilityHint = String(localized: "air_you_photo_hint")
        accessibilityIdentifier = "air.you.photo"
        tile.isUserInteractionEnabled = false
        addSubview(tile)
        tile.snp.makeConstraints {
            $0.edges.equalToSuperview()
            $0.size.equalTo(AirYouPhotoButton.side)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.6 : 1
        }
    }

    func configure(initials: String, photo: UIImage?) {
        tile.configure(style: .me(initials: initials), photo: photo)
    }
}

/// A framed one-line field that keeps what Tox carries (`maxBytes` in UTF-8) and hands its text over
/// when the editing ends: Done, or a tap elsewhere.
final class AirYouField: UIView, UITextFieldDelegate {
    let field = UITextField()
    var onCommit: ((String) -> Void)?
    /// KHANDAQ (names, docs/NAMES.md §3.3): each change of the text, for the check of a name as it is typed.
    var onChange: ((String) -> Void)?

    private let maxBytes: Int

    var text: String {
        get {
            return field.text ?? ""
        }
        set {
            field.text = newValue
        }
    }

    var isEditing: Bool {
        return field.isEditing
    }

    init(placeholder: String, maxBytes: Int) {
        self.maxBytes = maxBytes
        super.init(frame: .zero)
        layer.cornerRadius = KQRadius.field
        layer.borderWidth = KQStroke.hairline

        field.font = KQFont.font(.body)
        field.adjustsFontForContentSizeCategory = true
        field.textColor = KQColor.ink
        field.tintColor = KQColor.ink
        field.attributedPlaceholder = NSAttributedString(string: placeholder,
                                                         attributes: [NSAttributedStringKey.foregroundColor: KQColor.ink3])
        field.autocorrectionType = .no
        field.clearButtonMode = .whileEditing
        field.delegate = self
        field.addTarget(self, action: #selector(editingChanged), for: .editingChanged)
        addSubview(field)
        field.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x12)
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
    }

    func textField(_ textField: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
        let current = textField.text ?? ""
        guard let swiftRange = Range(range, in: current) else {
            return false
        }
        let next = current.replacingCharacters(in: swiftRange, with: string)
        return next.utf8.count <= maxBytes && !next.contains("\n")
    }

    func textFieldDidBeginEditing(_ textField: UITextField) {
        applyColors()
    }

    func textFieldShouldReturn(_ textField: UITextField) -> Bool {
        textField.resignFirstResponder()
        return true
    }

    func textFieldDidEndEditing(_ textField: UITextField) {
        applyColors()
        onCommit?(text)
    }

    @objc private func editingChanged() {
        onChange?(text)
    }

    private func applyColors() {
        let focused = field.isEditing
        backgroundColor = focused ? KQColor.raised : KQColor.sunken
        layer.borderColor = airCGColor(focused ? KQColor.ink : KQColor.line)
    }
}

/// KHANDAQ (tester 8254): AirYouField for a longer text, the status, that wraps onto as many lines as it
/// takes and grows with them. Return finishes the editing (a status is one paragraph), as in the field.
final class AirYouTextArea: UIView, UITextViewDelegate {
    let textView = UITextView()
    var onCommit: ((String) -> Void)?

    private let maxBytes: Int
    private let placeholderLabel = UILabel()

    var text: String {
        get {
            return textView.text ?? ""
        }
        set {
            textView.text = newValue
            updatePlaceholder()
        }
    }

    var isEditing: Bool {
        return textView.isFirstResponder
    }

    init(placeholder: String, maxBytes: Int) {
        self.maxBytes = maxBytes
        super.init(frame: .zero)
        layer.cornerRadius = KQRadius.field
        layer.borderWidth = KQStroke.hairline

        textView.font = KQFont.font(.body)
        textView.adjustsFontForContentSizeCategory = true
        textView.textColor = KQColor.ink
        textView.tintColor = KQColor.ink
        textView.backgroundColor = .clear
        textView.isScrollEnabled = false
        textView.autocorrectionType = .no
        // The same inner margins as the one-line field: 12 at the sides, the text centred in 44 points.
        textView.textContainer.lineFragmentPadding = 0
        let font = textView.font ?? KQFont.font(.body)
        let vertical = max(0, (KQSize.targetIos - font.lineHeight) / 2)
        textView.textContainerInset = UIEdgeInsets(top: vertical, left: 0, bottom: vertical, right: 0)
        textView.delegate = self
        addSubview(textView)
        textView.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x12)
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }

        placeholderLabel.text = placeholder
        placeholderLabel.font = KQFont.font(.body)
        placeholderLabel.adjustsFontForContentSizeCategory = true
        placeholderLabel.textColor = KQColor.ink3
        placeholderLabel.numberOfLines = 0
        placeholderLabel.isAccessibilityElement = false
        addSubview(placeholderLabel)
        placeholderLabel.snp.makeConstraints {
            $0.leading.trailing.equalTo(textView)
            $0.top.equalTo(textView).offset(vertical)
        }
        applyColors()
        updatePlaceholder()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
    }

    func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText string: String) -> Bool {
        if string == "\n" {
            textView.resignFirstResponder()
            return false
        }
        let current = textView.text ?? ""
        guard let swiftRange = Range(range, in: current) else {
            return false
        }
        let next = current.replacingCharacters(in: swiftRange, with: string)
        return next.utf8.count <= maxBytes && !next.contains("\n")
    }

    func textViewDidChange(_ textView: UITextView) {
        updatePlaceholder()
    }

    func textViewDidBeginEditing(_ textView: UITextView) {
        applyColors()
    }

    func textViewDidEndEditing(_ textView: UITextView) {
        applyColors()
        onCommit?(text)
    }

    private func updatePlaceholder() {
        placeholderLabel.isHidden = !(textView.text ?? "").isEmpty
    }

    private func applyColors() {
        let focused = textView.isFirstResponder
        backgroundColor = focused ? KQColor.raised : KQColor.sunken
        layer.borderColor = airCGColor(focused ? KQColor.ink : KQColor.line)
    }
}
