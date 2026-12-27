// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// KHANDAQ (task 16, stage 5): Export appearance and Import appearance of Settings > Appearance (design/DESIGN.md,
// "Export and import, in detail"). Export: a sheet of Include my photo (N KB), Save as a file (the share sheet with a
// file of the app's temporary folder, removed when the sheet goes), Show code (QRViewerController with the link, or the
// line of a look too large for a code) and Copy link. Import: Choose a file (the document picker, any data) or Scan a
// code (QRScannerController, whose result goes through the router), then the preview, which writes nothing until Apply.
// A file is of the type org.khandaq.appearance (JSON, `.khandaq-appearance`, Antidote-Info.plist), which the app
// exports and does not open from elsewhere in this stage.

/// What Export reads from the open profile.
enum AirAppearanceExport {
    /// The photo Include my photo offers: the wallpaper of every chat is a photo whose file is on the device; nil
    /// otherwise. Its size is that of the stored JPEG (of what it holds, in the open second space).
    static func photo() -> (id: String, bytes: Int64)? {
        let drawn = ThemeAppearance.drawnBackground(forChat: nil)
        guard drawn.kind == .photo, let id = drawn.photo, let folder = ChatWallpaperPhotos.folder else {
            return nil
        }
        guard let size = SpaceMedia.plainSize(ChatWallpaperPhotos.file(of: id, in: folder).path), size > 0 else {
            return nil
        }
        return (id, size)
    }

    /// The look of the open profile; nil while none is open.
    static func look(includePhoto: Bool) -> KQLook? {
        return ThemeAppearance.storedDocument.map { KQExchange.lookOf($0, includePhoto: includePhoto) }
    }

    /// `appearance-YYYY-MM-DD.khandaq-appearance`, the date of the export: nothing of the person in the name.
    static func fileName(_ date: Date, timeZone: TimeZone = .current) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        let day = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "appearance-%04d-%02d-%02d.%@", day.year ?? 0, day.month ?? 0, day.day ?? 0,
                      KQExchange.fileExtension)
    }

    /// The bytes of the file: the look, and the stored picture when the person includes it. Nil when no profile is
    /// open or the picture asked for cannot be read.
    static func fileBytes(includePhoto: Bool) -> Data? {
        guard let look = look(includePhoto: includePhoto) else {
            return nil
        }
        guard includePhoto, look.background.photoTravels else {
            return KQExchange.fileBytes(look)
        }
        guard let photo = photo(), let folder = ChatWallpaperPhotos.folder,
              let picture = SpaceMedia.data(ChatWallpaperPhotos.file(of: photo.id, in: folder).path) else {
            KQExchangeLog.note("Appearance export: the photo could not be read")
            return nil
        }
        return KQExchange.fileBytes(look, picture: picture)
    }

    /// The file written into a folder of its own in the app's temporary folder; the caller removes the folder.
    static func writeFile(_ data: Data, date: Date = Date()) -> URL? {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("appearance-" + UUID().uuidString, isDirectory: true)
        let file = folder.appendingPathComponent(fileName(date), isDirectory: false)
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
            try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch {
            KQExchangeLog.note("Appearance export: the file could not be written (\(data.count) bytes)")
            try? FileManager.default.removeItem(at: folder)
            return nil
        }
        return file
    }
}

/// KHANDAQ (task 16, stage 5): Export appearance, a sheet: Include my photo (N KB), off each time it opens and shown
/// only while the wallpaper of every chat is a photo whose file is here; Save as a file; Show code, or the line of a
/// look too large for a code; Copy link, whatever the link's length. The link never holds a picture.
final class AirAppearanceExportController: AirScrollController {
    /// Where Copy link puts the link; a test gives a pasteboard of its own.
    var pasteboard: UIPasteboard = AppPasteboard.current
    /// The share sheet with the file from `source`; `done` runs when it goes. A test stands in.
    lazy var shareFile: (URL, UIView, @escaping () -> Void) -> Void = { [weak self] file, source, done in
        self?.presentShareSheet(file, source: source, done: done)
    }

    /// The screen's brightness, which the code raises while it is shown; a test gives its own.
    var screenBrightness: AirScreenBrightness = AirMainScreenBrightness()

    private(set) var includesPhoto = false
    private(set) var link = ""
    private var photo: (id: String, bytes: Int64)?

    private(set) var photoRow: AirSettingRow?
    let saveRow = AirSettingRow(title: String(localized: "settings_appearance_save_file"), opens: false)
    let codeRow = AirSettingRow(title: String(localized: "settings_appearance_show_code"))
    let tooLargeLine = AirKit.body(String(localized: "settings_appearance_too_large_for_code"))
    let copyRow = AirSettingRow(title: String(localized: "air_you_copy_link"), opens: false)

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "settings_appearance_export")
        view.accessibilityIdentifier = "settings.appearance-export.screen"
        adjustsForKeyboard = false
        navigationItem.rightBarButtonItem = UIBarButtonItem(title: String(localized: "qr_close_button"), style: .plain,
                                                            target: self, action: #selector(closeTapped))
        guard let look = AirAppearanceExport.look(includePhoto: false) else {
            return
        }
        link = KQExchange.linkOf(look)
        photo = AirAppearanceExport.photo()
        if let photo = photo {
            let row = AirSettingRow.toggle(
                title: String(localized: "settings_appearance_include_photo", AirByteSize.text(photo.bytes)),
                isOn: false, identifier: "settings.appearance-export.photo") { [weak self] on in
                    self?.includesPhoto = on
                }
            photoRow = row
            addSection(nil, rows: [row])
        }
        saveRow.accessibilityIdentifier = "settings.appearance-export.file"
        saveRow.addTarget(self, action: #selector(saveTapped), for: .touchUpInside)
        codeRow.accessibilityIdentifier = "settings.appearance-export.code"
        codeRow.addTarget(self, action: #selector(codeTapped), for: .touchUpInside)
        copyRow.accessibilityIdentifier = "settings.appearance-export.copy"
        copyRow.addTarget(self, action: #selector(copyTapped), for: .touchUpInside)
        tooLargeLine.accessibilityIdentifier = "settings.appearance-export.too-large"
        let offered = KQExchange.qrOffered(link)
        codeRow.isHidden = !offered
        tooLargeLine.isHidden = offered
        let rows: [UIView] = offered ? [saveRow, codeRow, copyRow] : [saveRow, copyRow]
        addSection(nil, rows: rows)
        if !offered {
            addSection(nil, views: [tooLargeLine])
        }
    }

    /// Whether the look's link is offered as a code.
    var offersCode: Bool {
        return KQExchange.qrOffered(link)
    }

    /// Save as a file: the file into the app's temporary folder, then the share sheet; the file goes with the sheet.
    @objc func saveTapped() {
        guard ThemeAppearance.isProfileOpen, let data = AirAppearanceExport.fileBytes(includePhoto: includesPhoto),
              let file = AirAppearanceExport.writeFile(data) else {
            return
        }
        shareFile(file, saveRow) {
            try? FileManager.default.removeItem(at: file.deletingLastPathComponent())
        }
    }

    /// Show code: the link full screen at level M, on a screen titled Export appearance, with no heading or line of a
    /// person's code over it.
    @objc func codeTapped() {
        guard ThemeAppearance.isProfileOpen, offersCode else {
            return
        }
        let viewer = QRViewerController(theme: ThemeAppearance.resolvedTheme(), text: link, heading: "", subtitle: "",
                                        screenTitle: String(localized: "settings_appearance_export"),
                                        brightness: screenBrightness)
        navigationController?.pushViewController(viewer, animated: true)
    }

    /// Copy link: the link on the clipboard, and the words of Copy link of the profile.
    @objc func copyTapped() {
        guard ThemeAppearance.isProfileOpen, !link.isEmpty else {
            return
        }
        pasteboard.string = link
        AirToast.show(String(localized: "air_you_link_copied"), in: view)
    }

    @objc private func closeTapped() {
        dismiss(animated: true, completion: nil)
    }

    private func presentShareSheet(_ file: URL, source: UIView, done: @escaping () -> Void) {
        let sheet = UIActivityViewController(activityItems: [file], applicationActivities: nil)
        sheet.completionWithItemsHandler = { _, _, _, _ in
            done()
        }
        if let popover = sheet.popoverPresentationController {
            popover.sourceView = source
            popover.sourceRect = source.bounds
        }
        present(sheet, animated: true, completion: nil)
    }

    /// The sheet over `controller`, its stack ours (KhandaqNavigationController).
    @discardableResult
    static func present(from controller: UIViewController) -> AirAppearanceExportController {
        let export = AirAppearanceExportController()
        let navigation = KhandaqNavigationController(rootViewController: export)
        navigation.modalPresentationStyle = .formSheet
        if let sheet = navigation.sheetPresentationController {
            sheet.detents = [.medium(), .large()]
            sheet.prefersGrabberVisible = true
        }
        controller.present(navigation, animated: true, completion: nil)
        return export
    }
}

/// KHANDAQ (task 16, stage 5): Import appearance, the ways in: Choose a file (any data; the content decides) and Scan
/// a code (the scanner of IDs, whose result goes through the router like every scan: a look opens the preview, a
/// person's or a group's link its card).
enum AirAppearanceImport {
    /// The link of ours the codes of a picture hold, handed to the router, read as docs/LINKS.md section 7 says
    /// (AirQrCodes, parity CNT-03): the word of the first link that opens (a person's, a group's), out of the words
    /// around it; else of the first of ours refused, a look's among them, which the router opens; nil when none is.
    static func scanned(_ codes: [String]) -> String? {
        return AirQrCodes.read(codes).text
    }

    /// Choose a file or Scan a code, an action sheet from `row`.
    static func sheet(from controller: UIViewController, row: UIView, chooseFile: @escaping () -> Void,
                      scan: @escaping () -> Void) -> UIAlertController {
        let sheet = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        let file = UIAlertAction(title: String(localized: "air_settings_import_action"), style: .default) { _ in
            chooseFile()
        }
        file.accessibilityIdentifier = "settings.appearance-import.file"
        sheet.addAction(file)
        let code = UIAlertAction(title: String(localized: "settings_appearance_scan_code"), style: .default) { _ in
            scan()
        }
        code.accessibilityIdentifier = "settings.appearance-import.scan"
        sheet.addAction(code)
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        if let popover = sheet.popoverPresentationController {
            popover.sourceView = row
            popover.sourceRect = row.bounds
        }
        return sheet
    }

    /// A file chosen in the picker, read for the preview off the main thread: its size checked before it is read and
    /// again while it is read, in bounded chunks, inside its security-scoped access.
    static func read(_ url: URL) -> KQExchange.Read {
        let scoped = url.startAccessingSecurityScopedResource()
        defer {
            if scoped {
                url.stopAccessingSecurityScopedResource()
            }
        }
        var result = KQExchange.Read.refused(code: KQExchange.Code.damaged.rawValue, detail: "read")
        var failure: NSError?
        NSFileCoordinator(filePresenter: nil).coordinate(readingItemAt: url, options: [.withoutChanges],
                                                         error: &failure) { readable in
            result = readBounded(readable)
        }
        if failure != nil {
            KQExchangeLog.note("Appearance import: the file could not be read")
        }
        return result
    }

    /// The file's bytes up to the cap: too_large from its size before reading, or once more than the cap came (a size
    /// the file system does not know, or one that grew; `sizeFirst` false, a test reads past the first check).
    static func readBounded(_ url: URL, cap: Int = KQExchange.fileMaxBytes, sizeFirst: Bool = true) -> KQExchange.Read {
        if sizeFirst, let size = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize, size > cap {
            KQExchangeLog.note("Appearance import: refused too_large (\(size) bytes)")
            return .refused(code: KQExchange.Code.tooLarge.rawValue, detail: "size")
        }
        guard let handle = try? FileHandle(forReadingFrom: url) else {
            KQExchangeLog.note("Appearance import: the file could not be opened")
            return .refused(code: KQExchange.Code.damaged.rawValue, detail: "read")
        }
        defer {
            try? handle.close()
        }
        var data = Data()
        while true {
            let chunk: Data?
            do {
                chunk = try handle.read(upToCount: 64 * 1024)
            } catch {
                KQExchangeLog.note("Appearance import: the file could not be read (\(data.count) bytes)")
                return .refused(code: KQExchange.Code.damaged.rawValue, detail: "read")
            }
            // Nil or nothing: the end of the file.
            guard let read = chunk, !read.isEmpty else {
                break
            }
            data.append(read)
            if data.count > cap {
                KQExchangeLog.note("Appearance import: refused too_large (more than \(cap) bytes)")
                return .refused(code: KQExchange.Code.tooLarge.rawValue, detail: "read")
            }
        }
        let read = KQExchange.readFile(data)
        if let code = read.code {
            KQExchangeLog.note("Appearance import: refused \(code) (\(data.count) bytes)")
        }
        return read
    }

    /// The words of a file's refusal, said in the import screen's line.
    static func words(_ code: String) -> String {
        switch code {
            case KQExchange.Code.tooLarge.rawValue:
                return String(localized: "settings_appearance_refused_too_large")
            case KQExchange.Code.notAppearance.rawValue:
                return String(localized: "settings_appearance_refused_not_appearance")
            case KQExchange.Code.newer.rawValue:
                return String(localized: "settings_appearance_refused_newer")
            case KQExchange.Code.photo.rawValue:
                return String(localized: "settings_appearance_refused_photo")
            default:
                return String(localized: "settings_appearance_refused_damaged")
        }
    }
}

/// KHANDAQ (task 16, stage 5): the imported look drawn as a picture (design/DESIGN.md, "Applying"): the conversation of
/// the theme screens on the look's wallpaper, then two rows of the chat list at its density, in its palette on the side
/// the device will draw and in its text settings. Drawn as a theme card is, the palette and the text settings in force
/// being the look's for as long as the picture is drawn, on the main thread. Density and the interface size the look
/// leaves out are the device's own.
final class AirLookPreview: UIView {
    private let stage = UIView()
    private let wallpaper = ChatWallpaperView()
    private let conversation = AirTypePreview()
    private let rowsPlate = UIView()
    private let rows = [AirRowCell(style: .default, reuseIdentifier: nil), AirRowCell(style: .default, reuseIdentifier: nil)]
    private let picture = UIImageView()

    /// The look drawn.
    var look: KQLook? {
        didSet {
            if look != oldValue {
                setNeedsLayout()
            }
        }
    }

    /// The picture of a photo wallpaper: the one that travelled, or the device's own where the look keeps it.
    var photo: CGImage? {
        didSet {
            if photo !== oldValue {
                drawn = nil
                setNeedsLayout()
            }
        }
    }

    /// What the picture was drawn for, to draw it again only when that changes.
    private var drawn: (look: KQLook, dark: Bool, width: CGFloat, rightToLeft: Bool, size: UIContentSizeCategory)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "settings.appearance-import.preview"
        isAccessibilityElement = true
        accessibilityLabel = String(localized: "settings_text_preview")
        clipsToBounds = true
        layer.cornerRadius = KQRadius.card
        stage.isUserInteractionEnabled = false
        stage.accessibilityElementsHidden = true
        wallpaper.loadsStoredPhoto = false
        wallpaper.tiles = KQPatternTiles(limit: 1)
        stage.addSubview(wallpaper)
        stage.addSubview(conversation)
        rows.forEach { rowsPlate.addSubview($0) }
        stage.addSubview(rowsPlate)
        addSubview(stage)
        picture.contentMode = .topLeft
        addSubview(picture)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The image shown, for the tests.
    var image: UIImage? {
        return picture.image
    }

    /// The side the device draws with the look's mode.
    var drawsDark: Bool {
        switch look?.mode {
            case "light"?:
                return false
            case "dark"?:
                return true
            default:
                return traitCollection.userInterfaceStyle == .dark
        }
    }

    /// The look's palette of a side: its theme's, or a person's colours over their base.
    static func table(_ look: KQLook, dark: Bool) -> [UInt32] {
        let variant: KQVariant = dark ? (look.black ? .black : .dark) : .light
        if look.theme == "custom", let custom = look.custom {
            return KQDerive.customPalette(base: custom.base, colours: custom.seeds(dark: dark), variant: variant)
        }
        return KQPalette.table(theme: look.theme, side: variant.rawValue)
            ?? KQPalette(theme: "air", black: look.black).onlySide(dark: dark).light
    }

    /// The wallpaper drawn: the look's, or the device's own where the look keeps it.
    static func background(_ look: KQLook) -> KQBackground {
        if look.background == .photoKept {
            return ThemeAppearance.drawnBackground(forChat: nil)
        }
        return look.background.background(photo: "0000000000000000") ?? .none
    }

    /// The rows of two chats with our messages of the text settings' conversation as their last (AirTypePreview), in
    /// the interface's language each time they are drawn, as Android's preview has them: read, so no count of unread.
    private static var entries: [AirEntry] {
        [
            AirEntry(id: "preview-1", kind: .direct, title: "Amina", reach: .direct,
                     preview: String(localized: "settings_text_preview_ask"), previewStyle: .message,
                     lastDelivery: .seen, timeText: AirTypePreview.time(10, 4), activity: 1, transitCount: 0, unreadCount: 0,
                     isFavorite: false, avatarData: nil, tone: 2),
            AirEntry(id: "preview-2", kind: .direct, title: "Yusuf", reach: .direct,
                     preview: String(localized: "settings_text_preview_reply"), previewStyle: .message,
                     lastDelivery: .seen, timeText: AirTypePreview.time(10, 3), activity: 1, transitCount: 0, unreadCount: 0,
                     isFavorite: false, avatarData: nil, tone: 4),
        ]
    }

    private func redraw() {
        guard let look = look, bounds.width > 0, window != nil else {
            return
        }
        let dark = drawsDark
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let size = traitCollection.preferredContentSizeCategory
        if let drawn = drawn, drawn.look == look, drawn.dark == dark, drawn.width == bounds.width,
           drawn.rightToLeft == rightToLeft, drawn.size == size {
            return
        }
        drawn = (look, dark, bounds.width, rightToLeft, size)
        let table = AirLookPreview.table(look, dark: dark)
        guard table.count == KQColorRole.allCases.count else {
            return
        }
        let saved = KQPalette.current
        // The side asked on both sides of the palette, so no trait decides it (as a theme card).
        KQPalette.current = KQPalette(theme: look.custom?.base ?? look.theme, black: look.black, light: table, dark: table)
        defer {
            KQPalette.current = saved
        }
        let text = look.type.settings(interfaceOf: ThemeAppearance.text.interfaceSize)
        let density = look.density.flatMap(ChatListDensity.init(rawValue:)) ?? ThemeAppearance.density
        ThemeAppearance.drawing(text: text) {
            stage.overrideUserInterfaceStyle = dark ? .dark : .light
            let direction: UISemanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
            stage.semanticContentAttribute = direction
            conversation.semanticContentAttribute = direction
            stage.backgroundColor = KQColor.bg
            wallpaper.palette = KQPalette.current
            wallpaper.shown = AirLookPreview.background(look)
            wallpaper.photoImage = photo
            conversation.fill()
            let width = bounds.width
            let inner = width - 2 * KQSpace.x12
            let talk = conversation.sizeThatFits(CGSize(width: inner, height: .greatestFiniteMagnitude))
            let ground = talk.height + 2 * KQSpace.x12
            wallpaper.frame = CGRect(x: 0, y: 0, width: width, height: ground)
            conversation.frame = CGRect(x: KQSpace.x12, y: KQSpace.x12, width: inner, height: talk.height)
            var top: CGFloat = 0
            for (index, row) in rows.enumerated() {
                row.semanticContentAttribute = direction
                row.contentView.semanticContentAttribute = direction
                row.show(density: density)
                row.configure(with: AirLookPreview.entries[index], photo: nil)
                let height = AirRowCell.minimumHeight(density, traits: traitCollection)
                row.frame = CGRect(x: 0, y: top, width: width, height: height)
                row.layoutIfNeeded()
                top += height
            }
            rowsPlate.backgroundColor = KQColor.bg
            rowsPlate.frame = CGRect(x: 0, y: ground, width: width, height: top)
            // Outside the bounds, which clip it: drawn into the picture only.
            stage.frame = CGRect(x: width + KQSpace.x16, y: 0, width: width, height: ground + top)
            stage.setNeedsLayout()
            stage.layoutIfNeeded()
            wallpaper.refresh()
            picture.image = ChatReactionPopup.drawing(of: stage, rect: stage.bounds)
            picture.frame = CGRect(origin: .zero, size: stage.bounds.size)
        }
        invalidateIntrinsicContentSize()
    }

    override var intrinsicContentSize: CGSize {
        return CGSize(width: UIViewNoIntrinsicMetric, height: picture.image?.size.height ?? KQSpace.x48)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        redraw()
        picture.frame.origin = .zero
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        setNeedsLayout()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsLayout()
    }
}

/// KHANDAQ (task 16, stage 5): the preview of an imported look (design/DESIGN.md, "Applying"): a progress ring while a
/// file is read; then its refusal's words, or the look drawn (AirLookPreview), the warnings of its colours with Fix and
/// Keep as Your colours has them, the line of what Apply replaces and, for a photo that did not travel, the line that
/// the wallpaper stays. Nothing is written until Apply, which waits for a blocking warning and replaces the look as a
/// whole; Cancel, swiping the sheet away and leaving write nothing. A picture that travelled is decoded at this
/// device's size when it is read, and encoded the stage 3 way and written under a new id when Apply is tapped; the
/// document follows, then the sweep. Once the profile is gone (#893) nothing here does anything.
final class AirAppearanceImportController: AirScrollController {
    enum Source {
        /// A file chosen in the picker, read here.
        case file(URL)
        /// What a file or a link gave already (a link of kind `a` from the router, a test).
        case read(KQExchange.Read)
    }

    /// The reading and the picture's work off the main thread; a test does them at once.
    var worksAtOnce = false
    /// Apply makes the app again in the look; a test keeps the app as it is.
    var announcesChanges = true
    /// The longer side of this screen in pixels: what a picture that travelled is kept at.
    var screenLongest = Int(Swift.max(UIScreen.main.nativeBounds.width, UIScreen.main.nativeBounds.height))
    /// Runs once the preview is done (Apply written, or Cancel): the sheet goes.
    lazy var finish: () -> Void = { [weak self] in
        self?.presentingViewController?.dismiss(animated: true, completion: nil)
    }

    private let source: Source
    private(set) var isReading = false
    private(set) var refusal: String?
    private(set) var look: KQLook?
    /// The picture that travelled, decoded at this device's size, and its samples.
    private(set) var travelled: (picture: CGImage, samples: [String])?
    private(set) var isWriting = false
    /// The warnings of the look's colours, light and dark (none for an authored theme); nil while they are derived.
    private(set) var warnings: (light: [KQWarning], dark: [KQWarning])? = ([], [])
    private var kept: [(dark: Bool, seed: KQSeed, code: KQWarningCode, colour: UInt32?)] = []
    private var generation = 0
    private var gone = false
    private static let queue = DispatchQueue(label: "khandaq.appearance.import", qos: .userInitiated)

    let ring = UIActivityIndicatorView(activityIndicatorStyle: .medium)
    let refusalLine = AirKit.label(.body, color: KQColor.ink, lines: 0)
    let preview = AirLookPreview()
    let warningList = AirKit.column([], spacing: KQSpace.x12)
    let replacesLine = AirKit.body(String(localized: "settings_appearance_apply_replaces"))
    let photoLine = AirKit.body(String(localized: "settings_appearance_photo_not_included"))
    let bar = AirThemePreviewBar()

    init(source: Source) {
        self.source = source
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Whether the screen may still act: the profile is open and the screen did not go.
    var isThere: Bool {
        return ThemeAppearance.isProfileOpen && !gone
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "settings_appearance_import")
        view.accessibilityIdentifier = "settings.appearance-import.screen"
        adjustsForKeyboard = false
        navigationItem.leftBarButtonItem = UIBarButtonItem(title: String(localized: "qr_close_button"), style: .plain,
                                                           target: self, action: #selector(cancelTapped))
        ring.accessibilityIdentifier = "settings.appearance-import.reading"
        ring.hidesWhenStopped = true
        refusalLine.accessibilityIdentifier = "settings.appearance-import.refused"
        warningList.accessibilityIdentifier = "settings.appearance-import.warnings"
        replacesLine.accessibilityIdentifier = "settings.appearance-import.replaces"
        photoLine.accessibilityIdentifier = "settings.appearance-import.photo-kept"
        addSection(nil, views: [AirKit.leading(ring), refusalLine, preview, warningList, photoLine, replacesLine])
        view.addSubview(bar)
        bar.snp.makeConstraints {
            $0.leading.trailing.bottom.equalToSuperview()
        }
        bar.cancelButton.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        bar.applyButton.addTarget(self, action: #selector(applyTapped), for: .touchUpInside)
        start()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        // The last line stays above the bar.
        let room = bar.isHidden ? 0 : max(0, bar.bounds.height - view.safeAreaInsets.bottom)
        if scroll.contentInset.bottom != room {
            scroll.contentInset.bottom = room
            scroll.verticalScrollIndicatorInsets.bottom = room
        }
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        // Leaving puts nothing in place: work still running finds the screen gone.
        if isBeingDismissed || navigationController?.isBeingDismissed == true || isMovingFromParentViewController {
            gone = true
        }
    }

    // MARK: - Reading

    private func start() {
        switch source {
            case .read(let read):
                isReading = true
                showState()
                take(read)
            case .file(let url):
                isReading = true
                showState()
                let side = screenLongest
                work({ () -> (KQExchange.Read, (CGImage, [String])?) in
                    let read = AirAppearanceImport.read(url)
                    return (read, AirAppearanceImportController.decode(read, side: side))
                }, then: { [weak self] result in
                    self?.took(result.0, decoded: result.1)
                })
        }
    }

    /// What a file or a link gave: its picture decoded (a picture that does not decode is `photo`), the device's own
    /// photo loaded for a look that keeps it, its colours' warnings derived.
    private func take(_ read: KQExchange.Read) {
        let side = screenLongest
        work({ AirAppearanceImportController.decode(read, side: side) }, then: { [weak self] decoded in
            self?.took(read, decoded: decoded)
        })
    }

    private static func decode(_ read: KQExchange.Read, side: Int) -> (CGImage, [String])? {
        guard case .look(_, let data?) = read, let picture = ChatWallpaperPhotos.decode(data, screenLongest: side),
              let samples = ChatWallpaperPhotos.samples(picture) else {
            return nil
        }
        return (picture, samples)
    }

    private func took(_ read: KQExchange.Read, decoded: (CGImage, [String])?) {
        guard isThere else {
            return
        }
        isReading = false
        switch read {
            case .refused(let code, _):
                refusal = code
            case .look(let look, let picture):
                if picture != nil && decoded == nil {
                    KQExchangeLog.note("Appearance import: refused photo (the picture did not decode)")
                    refusal = KQExchange.Code.photo.rawValue
                    break
                }
                self.look = look
                travelled = decoded.map { ($0.0, $0.1) }
                if look.background == .photoKept {
                    loadOwnPhoto()
                }
                derive()
        }
        showState()
    }

    /// The device's own photo, for the preview of a look that keeps the wallpaper.
    private func loadOwnPhoto() {
        let own = ThemeAppearance.drawnBackground(forChat: nil)
        guard own.kind == .photo, let id = own.photo else {
            return
        }
        let side = screenLongest
        work({ ChatWallpaperPhotos.load(id, maxPixel: side) }, then: { [weak self] image in
            guard let self = self, self.isThere else {
                return
            }
            self.preview.photo = image
        })
    }

    private func work<T>(_ job: @escaping () -> T, then: @escaping (T) -> Void) {
        if worksAtOnce {
            then(job())
            return
        }
        AirAppearanceImportController.queue.async {
            let result = job()
            DispatchQueue.main.async {
                then(result)
            }
        }
    }

    // MARK: - The warnings of a person's colours

    /// Whether the look draws a person's colours.
    private var custom: KQLook.Colours? {
        guard let look = look, look.theme == "custom" else {
            return nil
        }
        return look.custom
    }

    /// The warnings of the look's colours on both sides, the dark one black when the look's black is on, derived off
    /// the main thread (a fix can take many derivations); the kept ones of a colour that changed go.
    private func derive() {
        generation += 1
        guard let custom = custom, let work = deriving() else {
            warnings = ([], [])
            return
        }
        kept = kept.filter { custom.seeds(dark: $0.dark)[$0.seed] == $0.colour }
        warnings = nil
        let mine = generation
        self.work(work, then: { [weak self] result in
            guard let self = self, self.isThere, self.generation == mine else {
                return
            }
            self.warnings = result
            self.showState()
        })
    }

    /// The derivation of the warnings of the look's colours now, safe off the main thread.
    private func deriving() -> (() -> (light: [KQWarning], dark: [KQWarning]))? {
        guard let look = look, let custom = custom else {
            return nil
        }
        let dark: KQVariant = look.black ? .black : .dark
        return {
            (KQDerive.custom(base: custom.base, colours: custom.seeds(dark: false), variant: .light).warnings,
             KQDerive.custom(base: custom.base, colours: custom.seeds(dark: true), variant: dark).warnings)
        }
    }

    /// The warning lines shown: those of both sides that are not kept.
    var lines: [AirColoursLine] {
        guard let warnings = warnings else {
            return []
        }
        let shown = { (dark: Bool, list: [KQWarning]) in
            list.filter { warning in
                !self.kept.contains { $0.dark == dark && $0.seed == warning.seed && $0.code == warning.code }
            }
        }
        return AirColoursLine.lines(light: shown(false, warnings.light), dark: shown(true, warnings.dark))
    }

    /// Whether Apply waits: a colour of either side leaves text unreadable.
    var applyWaits: Bool {
        guard let warnings = warnings else {
            return false
        }
        return (warnings.light + warnings.dark).contains { $0.code == .unreadable }
    }

    /// Fix: the seed of each side of the line becomes its fix, in the look to apply.
    func fix(_ line: AirColoursLine) {
        guard isThere, warnings != nil, var look = look, let custom = custom else {
            return
        }
        var light = custom.light
        var dark = custom.dark
        if let fix = line.warning.fix {
            if line.dark {
                dark[line.warning.seed.rawValue] = KQDerive.hex(fix)
            } else {
                light[line.warning.seed.rawValue] = KQDerive.hex(fix)
            }
        }
        if let darkWarning = line.darkWarning, let fix = darkWarning.fix {
            dark[darkWarning.seed.rawValue] = KQDerive.hex(fix)
        }
        look.custom = KQLook.Colours.made(base: custom.base, light: light, dark: dark)
        self.look = look
        derive()
        showState()
    }

    /// Keep: the warning goes until that colour changes, on both sides of a line of both. Not while being derived.
    func keep(_ line: AirColoursLine) {
        guard isThere, line.keepable, warnings != nil, let custom = custom else {
            return
        }
        kept.append((line.dark, line.warning.seed, line.warning.code, custom.seeds(dark: line.dark)[line.warning.seed]))
        if let darkWarning = line.darkWarning {
            kept.append((true, darkWarning.seed, darkWarning.code, custom.seeds(dark: true)[darkWarning.seed]))
        }
        showState()
    }

    // MARK: - Apply and Cancel

    /// Apply: the look as a whole, a picture that travelled written first. Nothing happens while Apply waits, while
    /// a file is read or written, or once the profile is gone.
    @discardableResult
    func apply() -> Bool {
        guard isThere, let look = look, !isReading, !isWriting else {
            return false
        }
        if warnings == nil, let work = deriving() {
            // Tapped before the warnings came: derived now.
            generation += 1
            warnings = work()
            showState()
        }
        guard !applyWaits else {
            return false
        }
        guard look.background.photoTravels else {
            ThemeAppearance.applyLook(look, announce: announcesChanges)
            // Once: the preview is done.
            gone = true
            finish()
            return true
        }
        guard let travelled = travelled, let folder = ChatWallpaperPhotos.folder else {
            return false
        }
        isWriting = true
        showState()
        let id = ChatWallpaperPhotos.newId()
        // Held from its file to its entry: a sweep meanwhile passes over it.
        ChatWallpaperPhotos.hold(id)
        work({ () -> Bool in
            guard let data = ChatWallpaperPhotos.encode(travelled.picture) else {
                KQExchangeLog.note("Appearance import: the encoding failed (\(travelled.picture.width) x \(travelled.picture.height) px)")
                return false
            }
            return (try? ChatWallpaperPhotos.write(data, id: id, in: folder)) != nil
        }, then: { [weak self] written in
            guard let self = self, self.isThere, written else {
                // Dropped or failed: a file that landed goes with a sweep, now.
                ChatWallpaperPhotos.release(id)
                ThemeAppearance.sweepPhotos()
                if let self = self, self.isThere {
                    self.isWriting = false
                    self.refusal = KQExchange.Code.photo.rawValue
                    self.showState()
                }
                return
            }
            self.isWriting = false
            ThemeAppearance.applyLook(look, photo: (id, travelled.samples), announce: self.announcesChanges)
            ChatWallpaperPhotos.release(id)
            self.gone = true
            self.finish()
        })
        return true
    }

    /// Cancel: nothing is written.
    func cancel() {
        gone = true
        finish()
    }

    @objc private func applyTapped() {
        apply()
    }

    @objc private func cancelTapped() {
        cancel()
    }

    // MARK: - Showing

    private func showState() {
        guard isViewLoaded else {
            return
        }
        if isReading || isWriting {
            ring.startAnimating()
        } else {
            ring.stopAnimating()
        }
        refusalLine.text = refusal.map(AirAppearanceImport.words)
        refusalLine.isHidden = refusal == nil
        let ready = look != nil && refusal == nil
        preview.isHidden = !ready
        if ready {
            preview.look = look
            if let travelled = travelled {
                preview.photo = travelled.picture
            }
        }
        photoLine.isHidden = !ready || look?.background != .photoKept
        replacesLine.isHidden = !ready
        showWarnings(ready: ready)
        bar.isHidden = !ready
        navigationItem.leftBarButtonItem?.isEnabled = true
        let waits = applyWaits
        bar.applyButton.isEnabled = ready && !waits && !isWriting && warnings != nil
        bar.showNote(ready && waits)
        bar.applyButton.accessibilityHint = waits ? bar.note.text : nil
        view.setNeedsLayout()
    }

    private func showWarnings(ready: Bool) {
        warningList.arrangedSubviews.forEach { $0.removeFromSuperview() }
        guard ready else {
            warningList.isHidden = true
            return
        }
        let rightToLeft = view.effectiveUserInterfaceLayoutDirection == .rightToLeft
        for (index, line) in lines.enumerated() {
            let words = AirKit.label(.label, weight: 400, color: KQColor.ink, lines: 0)
            words.text = line.text
            words.accessibilityIdentifier = "settings.appearance-import.warning.\(index)"
            var buttons: [UIView] = []
            if line.fixable {
                let fix = AirButton(style: .normal, title: String(localized: "settings_colours_fix"))
                fix.accessibilityIdentifier = "settings.appearance-import.warning.\(index).fix"
                fix.accessibilityHint = line.text
                fix.onTap { [weak self] in
                    self?.fix(line)
                }
                buttons.append(fix)
            }
            if line.keepable {
                let keep = AirButton(style: .normal, title: String(localized: "settings_colours_keep"))
                keep.accessibilityIdentifier = "settings.appearance-import.warning.\(index).keep"
                keep.accessibilityHint = line.text
                keep.onTap { [weak self] in
                    self?.keep(line)
                }
                buttons.append(keep)
            }
            let row = UIStackView(arrangedSubviews: buttons)
            row.axis = .horizontal
            row.spacing = KQSpace.x8
            row.snp.makeConstraints {
                $0.width.equalTo(0).priority(1.0)
            }
            let column = AirKit.column([words, AirKit.leading(row)], spacing: KQSpace.x8)
            AirAppearanceImportController.direct(column, rightToLeft: rightToLeft)
            warningList.addArrangedSubview(column)
        }
        warningList.isHidden = warningList.arrangedSubviews.isEmpty
    }

    /// `view` and everything in it in one direction.
    private static func direct(_ view: UIView, rightToLeft: Bool) {
        view.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
        view.subviews.forEach { direct($0, rightToLeft: rightToLeft) }
    }

    /// The preview in a sheet of its own over `controller`, its stack ours.
    @discardableResult
    static func present(_ source: Source, over controller: UIViewController) -> AirAppearanceImportController {
        let preview = AirAppearanceImportController(source: source)
        let navigation = KhandaqNavigationController(rootViewController: preview)
        navigation.modalPresentationStyle = .formSheet
        if let sheet = navigation.sheetPresentationController {
            sheet.detents = [.large()]
            sheet.prefersGrabberVisible = true
        }
        controller.present(navigation, animated: true, completion: nil)
        return preview
    }
}

// MARK: - The open profile shows the preview of a link

extension ActiveSessionCoordinator {
    /// KHANDAQ (task 16, stage 5): a link of kind `a`, scanned, pasted or opened from outside: its preview over what is
    /// on screen, a card of a link going first. Nothing is applied by itself.
    func showAppearanceImport(_ look: KQLook) {
        let host = linkHost()
        AirLinkSheets.dismissSheet(over: host) {
            AirAppearanceImportController.present(.read(.look(look, picture: nil)), over: AirLinkSheets.presenter(over: host))
        }
    }
}
