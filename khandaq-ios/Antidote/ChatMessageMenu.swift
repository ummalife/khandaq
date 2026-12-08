// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import MobileCoreServices
import SwiftUI
import Translation
import UIKit

/// KHANDAQ (wave 1, 30.11.2026): the long-press menu of a message, as Telegram shows it (owner's screenshots), the same
/// in a chat with a person and in a group: Reply, Edit, Pin, Copy Text, Translate, Forward, Delete, Report, Select. An
/// item a message or the device has no use for is left out. Pure, so the tests check it without a screen.
/// KHANDAQ (01.12.2026): Copy Link under Copy Text, for words with a link (ChatMessageLinks), as in Telegram: since
/// #479 a long press on a link opens this menu, not the system's with its Copy Link.
enum ChatMessageMenuItem: Equatable {
    case reply
    case edit
    case pin
    case unpin
    case copyText
    case copyLink
    case copyPhoto
    case translate
    case forward
    case delete
    case report
    case select
    // KHANDAQ (media albums, DESIGN-media-albums.md 1.4): the album's own items.
    case copyCaption
    case saveAll
    case downloadAll
    /// KHANDAQ (02.12.2026, inbox #106): every item of Khandaq Community that is here already and waits for the tap.
    case showAll
    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.4): every item of ours that failed goes again.
    case sendAgain

    var title: String {
        switch self {
            case .reply:
                return String(localized: "chat_reply_action")
            case .edit:
                return String(localized: "chat_edit_action")
            case .pin:
                return String(localized: "chat_pin_action")
            case .unpin:
                return String(localized: "air_pin_remove")
            case .copyText:
                return String(localized: "chat_copy_text_action")
            case .copyLink:
                return String(localized: "chat_copy_link_action")
            case .copyPhoto:
                return String(localized: "chat_copy_photo_action")
            case .translate:
                return String(localized: "chat_translate_action")
            case .forward:
                return String(localized: "chat_forward_action")
            case .delete:
                return String(localized: "alert_delete")
            case .report:
                return String(localized: "chat_report_action")
            case .select:
                return String(localized: "chat_select_action")
            case .copyCaption:
                return String(localized: "media_album_copy_caption")
            case .saveAll:
                return String(localized: "media_album_save_all")
            case .downloadAll:
                return String(localized: "media_album_download_all")
            case .showAll:
                return String(localized: "media_album_show_all")
            case .sendAgain:
                return String(localized: "air_file_retry_outgoing")
        }
    }

    /// The SF Symbol of the item; ChatReactionPopup draws the shared glyph of the same name where there is one.
    var glyph: String {
        switch self {
            case .reply:
                return "arrowshape.turn.up.left"
            case .edit:
                return "pencil"
            case .pin:
                return "pin"
            case .unpin:
                return "pin.slash"
            case .copyText:
                return "doc.on.doc"
            case .copyLink:
                return "link"
            case .copyPhoto:
                return "photo.on.rectangle"
            case .translate:
                return "character.bubble"
            case .forward:
                return "arrowshape.turn.up.right"
            case .delete:
                return "trash"
            case .report:
                return "exclamationmark.bubble"
            case .select:
                return "checkmark.circle"
            case .copyCaption:
                return "doc.on.doc"
            case .saveAll:
                return "square.and.arrow.down"
            case .downloadAll:
                return "arrow.down.circle"
            case .showAll:
                return "eye"
            case .sendAgain:
                return "arrow.clockwise"
        }
    }

    var isDestructive: Bool {
        return self == .delete
    }
}

/// What the menu of one message knows of it, of its chat and of the device.
struct ChatMessageMenuFacts: Equatable {
    var canReply = true
    /// Your own text within the rules of editing (ChatMovableDateCell.canBeEdited).
    var canEdit = false
    var isPinned = false
    /// What Copy takes from the message: its words give Copy Text (and Translate), a photo without words Copy Photo.
    var copied = ChatMessageCopy.nothing
    /// What Copy Link takes from the words (ChatMessageCopy.link(pressed:)); nil, and no Copy Link, without a link.
    var link: String?
    /// The device translates in place (ChatMessageTranslation.isAvailable).
    var canTranslate = false
    var canForward = true
    /// Someone else's message in a group.
    var canReport = false
    /// KHANDAQ (media albums): the message is an album; nil for any other.
    var album: ChatMessageMenuAlbum?
}

/// KHANDAQ (media albums, DESIGN-media-albums.md 1.4): what the menu of an album knows of it.
struct ChatMessageMenuAlbum: Equatable {
    /// Its caption's words; nil for none.
    var caption: String?
    /// One of its items is here to save.
    var canSave = false
    /// One of its items waits to be downloaded, or stopped downloading.
    var canDownload = false
    /// KHANDAQ (02.12.2026, inbox #106): one of its items is of Khandaq Community, here already, and waits for the tap.
    var canShowAll = false
    /// KHANDAQ (task 14): one of its items is of ours and failed (OCTMessageAbstract.isFailedOutgoingFile).
    var canSendAgain = false
}

enum ChatMessageMenu {
    static func items(for facts: ChatMessageMenuFacts) -> [ChatMessageMenuItem] {
        var items: [ChatMessageMenuItem] = []
        if facts.canReply {
            items.append(.reply)
        }
        if facts.canEdit {
            items.append(.edit)
        }
        items.append(facts.isPinned ? .unpin : .pin)
        if let album = facts.album {
            // An album copies its caption, never one of its photos.
            if album.caption != nil {
                items.append(.copyCaption)
                if facts.link != nil {
                    items.append(.copyLink)
                }
            }
        }
        else {
            switch facts.copied {
                case .text:
                    items.append(.copyText)
                    if facts.link != nil {
                        items.append(.copyLink)
                    }
                    if facts.canTranslate {
                        items.append(.translate)
                    }
                case .photo:
                    items.append(.copyPhoto)
                case .nothing:
                    break
            }
        }
        if facts.canForward {
            items.append(.forward)
        }
        if let album = facts.album {
            if album.canSave {
                items.append(.saveAll)
            }
            if album.canShowAll {
                items.append(.showAll)
            }
            if album.canDownload {
                items.append(.downloadAll)
            }
            if album.canSendAgain {
                items.append(.sendAgain)
            }
        }
        items.append(.delete)
        if facts.canReport {
            items.append(.report)
        }
        items.append(.select)
        return items
    }

    /// The rows of the card for `items`, each calling `perform` with its item.
    static func actions(for items: [ChatMessageMenuItem], perform: @escaping (ChatMessageMenuItem) -> Void) -> [ChatContextMenuAction] {
        return items.map { item in
            ChatContextMenuAction(title: item.title, systemImageName: item.glyph, destructive: item.isDestructive) {
                perform(item)
            }
        }
    }
}

/// KHANDAQ (wave 1, 30.11.2026): what Copy takes from a message, the same in a chat with a person and in a group: the
/// visible words of a text (no reply header, no mention markup, #38), the caption of a media bubble (#154), else the
/// photo itself; nothing for a call, a voice message or a file without words.
enum ChatMessageCopy: Equatable {
    case text(String)
    case photo(path: String)
    case nothing

    /// `caption` is the caption row of the file `message` shows (captionMessage(forFileAtStorageIndex:)), `fileUTI` its
    /// type as the log infers it.
    /// KHANDAQ (task 27, docs/DESIGN-emoji.md): the words without the removed emoji (EmojiRules.typed): Khandaq never
    /// hands one on.
    static func of(_ message: OCTMessageAbstract, caption: OCTMessageAbstract?, fileUTI: String?) -> ChatMessageCopy {
        if message.messageText != nil {
            let words = EmojiRules.typed(MessageReplyHelper.plainBody(for: message) ?? "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            return words.isEmpty ? .nothing : .text(words)
        }
        guard let file = message.messageFile else {
            return .nothing
        }
        if let caption = caption, caption.messageText != nil,
           let words = MessageReplyHelper.plainBody(for: caption).map(EmojiRules.typed)?
               .trimmingCharacters(in: .whitespacesAndNewlines), !words.isEmpty {
            return .text(words)
        }
        if let fileUTI = fileUTI, UTTypeConformsTo(fileUTI as CFString, kUTTypeImage),
           let path = file.filePath(), FileManager.default.fileExists(atPath: path) {
            return .photo(path: path)
        }
        return .nothing
    }

    /// The link Copy Link takes from the words: the one pressed (ChatBaseTextCell.link(at:)) when it is one of theirs,
    /// else the first; nil for words without a link and for a photo or nothing.
    func link(pressed: String?) -> String? {
        guard case .text(let words) = self else {
            return nil
        }
        return ChatMessageLinks.link(in: words, pressed: pressed)
    }

    /// Puts it on `pasteboard`, the general one unless a screen gives its own; a photo that no longer opens puts nothing.
    func copyToPasteboard(_ pasteboard: UIPasteboard = .general) {
        switch self {
            case .text(let words):
                pasteboard.string = words
            case .photo(let path):
                // KHANDAQ (task 18, I8): a photo of the open second space is read in memory.
                if let image = SpaceMedia.image(path) {
                    pasteboard.image = image
                }
            case .nothing:
                break
        }
    }
}

/// KHANDAQ (01.12.2026): the links of the words of a message, for Copy Link: what the bubble's data detector shows as
/// a link (a web address with or without its scheme, an e-mail address), and a link written as Markdown,
/// "[label](address)", which iOS shows as it is written: a press on its label takes its address. A link is copied as
/// the message writes it, not as the system would encode it: an address in Arabic or Russian letters stays readable.
struct ChatMessageLink: Equatable {
    /// Where the link stands in the words, in UTF-16 units (NSString, UITextView).
    let range: NSRange
    let address: String
}

enum ChatMessageLinks {
    private static let detector = try? NSDataDetector(types: NSTextCheckingResult.CheckingType.link.rawValue)
    private static let markdown = try? NSRegularExpression(pattern: #"\[([^\]\n]+)\]\(([^()\s]+)\)"#)

    /// The links of `text`, in the order they stand.
    static func links(in text: String) -> [ChatMessageLink] {
        guard let detector = detector, !text.isEmpty else {
            return []
        }
        let words = text as NSString
        let whole = NSRange(location: 0, length: words.length)
        var links: [ChatMessageLink] = []
        for match in markdown?.matches(in: text, options: [], range: whole) ?? [] {
            let address = words.substring(with: match.range(at: 2))
            if isWholeLink(address, detector: detector) {
                links.append(ChatMessageLink(range: match.range, address: address))
            }
        }
        let written = links.map { $0.range }
        for match in detector.matches(in: text, options: [], range: whole) where match.url != nil {
            guard !written.contains(where: { NSIntersectionRange($0, match.range).length > 0 }) else {
                continue
            }
            links.append(ChatMessageLink(range: match.range, address: words.substring(with: match.range)))
        }
        return links.sorted { $0.range.location < $1.range.location }
    }

    /// The link Copy Link takes from `text`: `pressed` when it is one of its links, else the first; nil without one.
    static func link(in text: String, pressed: String?) -> String? {
        let links = links(in: text)
        if let pressed = pressed, links.contains(where: { $0.address == pressed }) {
            return pressed
        }
        return links.first?.address
    }

    private static func isWholeLink(_ address: String, detector: NSDataDetector) -> Bool {
        let whole = NSRange(location: 0, length: (address as NSString).length)
        guard let match = detector.firstMatch(in: address, options: [], range: whole) else {
            return false
        }
        return match.url != nil && match.range == whole
    }
}

/// KHANDAQ (wave 1, 30.11.2026): the line under the menu of your own message in a chat with a person, under a rule: when
/// the person read it (two checks, "today at 15:32"), else when it reached them (one check, "delivered at 15:32"), else
/// that it is on its way. A message read before the time of a read receipt was kept says "read" without one.
struct ChatMessageMenuFooter: Equatable {
    /// The mark at the start of the line: the icon of the conversation's mark of the same name.
    let status: AirEntryStatus
    let text: String

    /// The footer for a message with the conversation's mark `status`; nil for a mark that says nothing to add (no
    /// mark at all, or a send that failed and offers Retry).
    static func make(status: AirEntryStatus,
                     seenAt: Date?,
                     deliveredAt: Date?,
                     now: Date = Date(),
                     calendar: Calendar = Calendar.current,
                     locale: Locale = AppLanguage.locale) -> ChatMessageMenuFooter? {
        switch status {
            case .seen:
                guard let seenAt = seenAt else {
                    return ChatMessageMenuFooter(status: .seen, text: String(localized: "chat_menu_read"))
                }
                return ChatMessageMenuFooter(status: .seen, text: moment(seenAt, now: now, calendar: calendar, locale: locale))
            case .delivered:
                guard let deliveredAt = deliveredAt else {
                    return ChatMessageMenuFooter(status: .delivered, text: String(localized: "chat_menu_delivered"))
                }
                let time = clock(deliveredAt, calendar: calendar, locale: locale)
                if calendar.isDate(deliveredAt, inSameDayAs: now) {
                    return ChatMessageMenuFooter(status: .delivered, text: String(localized: "chat_menu_delivered_at", time))
                }
                return ChatMessageMenuFooter(status: .delivered,
                                             text: String(localized: "chat_menu_delivered_on",
                                                          moment(deliveredAt, now: now, calendar: calendar, locale: locale)))
            case .sent:
                return ChatMessageMenuFooter(status: .sent, text: String(localized: "chat_menu_sent"))
            case .transit, .sending:
                return ChatMessageMenuFooter(status: .sending, text: String(localized: "chat_menu_sending"))
            case .none, .failed:
                return nil
        }
    }

    /// "today at 15:32", "yesterday at 15:32", "12 Nov at 15:32", "12 Nov 2025 at 15:32".
    static func moment(_ date: Date, now: Date, calendar: Calendar, locale: Locale) -> String {
        let time = clock(date, calendar: calendar, locale: locale)
        if calendar.isDate(date, inSameDayAs: now) {
            return String(localized: "chat_menu_today_at", time)
        }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(date, inSameDayAs: yesterday) {
            return String(localized: "chat_menu_yesterday_at", time)
        }
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        let sameYear = calendar.component(.year, from: date) == calendar.component(.year, from: now)
        formatter.setLocalizedDateFormatFromTemplate(sameYear ? "dMMM" : "dMMMy")
        return String(localized: "chat_menu_day_at", formatter.string(from: date), time)
    }

    private static func clock(_ date: Date, calendar: Calendar, locale: Locale) -> String {
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        formatter.setLocalizedDateFormatFromTemplate("jmm")
        return formatter.string(from: date)
    }
}

/// KHANDAQ (wave 1, 30.11.2026): Translate in the menu of a message: the system's own translation, iOS 17.4 and later
/// (Translation). The words go to the system's sheet and nowhere else; on an older system the item is not offered.
enum ChatMessageTranslation {
    static var isAvailable: Bool {
        if #available(iOS 17.4, *) {
            return true
        }
        return false
    }

    /// Shows the system's translation of `text` over `controller`.
    static func present(_ text: String, from controller: UIViewController) {
        guard #available(iOS 17.4, *) else {
            return
        }
        let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else {
            return
        }
        final class CoverBox {
            weak var cover: UIViewController?
        }
        let box = CoverBox()
        let sheet = UIHostingController(rootView: ChatTranslationSheet(text: text, onClose: {
            box.cover?.dismiss(animated: false, completion: nil)
        }))
        let cover = ChatTranslationCover(sheet: sheet)
        box.cover = cover
        controller.present(cover, animated: false, completion: nil)
    }
}

/// KHANDAQ (02.12.2026, inbox #104): the clear screen the system's sheet stands on; that sheet is what covers the
/// conversation, or a part of it (AirAbsenceMark.covers).
/// KHANDAQ (inbox #112): it lets every touch through to the conversation under it. It goes once SwiftUI tells that the
/// sheet went, which on a phone came a second or two after the sheet had left the screen: meanwhile the clear screen
/// took every touch, and the log could not be scrolled.
@available(iOS 17.4, *)
private final class ChatTranslationCover: UIViewController, AirPartCover {
    private let sheet: UIViewController

    init(sheet: UIViewController) {
        self.sheet = sheet
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .overFullScreen
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func loadView() {
        view = ChatTouchThroughView()
        view.backgroundColor = .clear
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        // The view of SwiftUI that presents the system's sheet takes no touch; the sheet stands in a view of its own.
        addChildViewController(sheet)
        sheet.view.frame = view.bounds
        sheet.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        sheet.view.backgroundColor = .clear
        sheet.view.isUserInteractionEnabled = false
        view.addSubview(sheet.view)
        sheet.didMove(toParentViewController: self)
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        letTouchesThrough()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        letTouchesThrough()
    }

    /// The view UIKit holds this presentation in spans the window as well, and would take the touches itself.
    private func letTouchesThrough() {
        presentationController?.containerView?.isUserInteractionEnabled = false
    }
}

/// A view that takes no touch itself, only its subviews that do.
private final class ChatTouchThroughView: UIView {
    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        let hit = super.hitTest(point, with: event)
        return hit === self ? nil : hit
    }
}

/// A clear screen that shows the system's translation sheet at once and goes when the sheet goes.
@available(iOS 17.4, *)
private struct ChatTranslationSheet: View {
    let text: String
    let onClose: () -> Void
    @State private var isPresented = false

    var body: some View {
        Color.clear
            .translationPresentation(isPresented: $isPresented, text: text)
            .onAppear {
                isPresented = true
            }
            .onChange(of: isPresented) { _, shown in
                if !shown {
                    onClose()
                }
            }
    }
}
