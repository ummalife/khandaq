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
enum ChatMessageMenuItem: Equatable, CaseIterable {
    case reply
    case edit
    case pin
    case unpin
    case copyText
    case copyLink
    case copyPhoto
    case translate
    case forward
    /// KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2, section 2.1, item 9): kept in Saved Messages at once,
    /// without the picker, where Forward is.
    case saveToSaved
    /// KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3, section 2.1, item 10): a photo or a video alone that is
    /// here, ours too, in any chat, into the phone's gallery the way Save all puts the items of an album there.
    case saveToPhone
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
    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.1, item 12): every item of ours that still goes or waits to go stops.
    case cancelSending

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
            case .saveToSaved:
                return String(localized: "air_msg_save_to_saved")
            case .saveToPhone:
                return String(localized: "air_file_save")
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
            case .cancelSending:
                return String(localized: "air_tray_cancel")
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
            case .saveToSaved:
                return "bookmark"
            case .saveToPhone:
                // As Save all, which puts an album there.
                return "square.and.arrow.down"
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
            case .cancelSending:
                return "xmark.circle"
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
    /// False where nothing may pass it on (a file of Khandaq Community that waits for its tap); Forward also needs what
    /// docs/MESSAGE-MENU.md section 2.1 asks (ChatMessageMenu.forwards).
    var canForward = true
    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 1): the message is a photo, a video, a voice note or a file, not a text;
    /// an album says it in `album`.
    var isFile = false
    /// Whether all the bytes of that file are on this device ("here"): one of ours unless deleted from the disk, one of
    /// theirs once it came whole. A text is always here.
    var isHere = true
    /// Someone else's message in a group.
    var canReport = false
    /// KHANDAQ (14.12.2026, docs/MESSAGE-MENU.md section 2.1, item 15): Select starts the choice of several; false where
    /// a screen has no choosing of several (the private chat with a member of a group).
    var canSelect = true
    /// KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2, section 2.4): the message is in Saved Messages, where Save
    /// to Saved Messages is not offered: it is kept there already.
    var inSavedMessages = false
    /// KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3): the file is one the chat draws as a picture, a photo or a
    /// video (ChatMessageMenu.isPicture); with `isHere` it gives Save to phone.
    var isPicture = false
    /// KHANDAQ (media albums): the message is an album; nil for any other.
    var album: ChatMessageMenuAlbum?
    /// KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push, what a push said of a
    /// text until the text comes over Tox: Copy is all it offers.
    var fromPush = false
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
    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 1): every item of it is here, so it can go on whole.
    var isHere = false
    /// KHANDAQ (X-1, section 2.1, item 12): one of its items is of ours and still goes, or waits to go.
    var canCancelSending = false
}

enum ChatMessageMenu {
    static func items(for facts: ChatMessageMenuFacts) -> [ChatMessageMenuItem] {
        if facts.fromPush {
            if case .text = facts.copied {
                return [.copyText]
            }
            return []
        }
        var items: [ChatMessageMenuItem] = []
        if facts.canReply {
            items.append(.reply)
        }
        if facts.canEdit {
            items.append(.edit)
        }
        items.append(facts.isPinned ? .unpin : .pin)
        if let album = facts.album {
            // An album copies its caption, never one of its photos; the caption translates as a text does.
            if album.caption != nil {
                items.append(.copyCaption)
                if facts.link != nil {
                    items.append(.copyLink)
                }
                if facts.canTranslate {
                    items.append(.translate)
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
        if forwards(facts) {
            items.append(.forward)
            // KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2, section 2.1, item 9): right after Forward, wherever
            // it is (a private message of a group too), never in Saved Messages itself.
            if !facts.inSavedMessages {
                items.append(.saveToSaved)
            }
        }
        // KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3, section 2.1, item 10): right after Save to Saved
        // Messages, in Saved Messages too; an album keeps Save all.
        if savesToPhone(facts) {
            items.append(.saveToPhone)
        }
        // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 8, choice 8): Download all (Show all in its place for the files of
        // Khandaq Community held until their tap), Save all, Send again, then Cancel sending.
        if let album = facts.album {
            if album.canDownload {
                items.append(.downloadAll)
            }
            if album.canShowAll {
                items.append(.showAll)
            }
            if album.canSave {
                items.append(.saveAll)
            }
            if album.canSendAgain {
                items.append(.sendAgain)
            }
            if album.canCancelSending {
                items.append(.cancelSending)
            }
        }
        items.append(.delete)
        if facts.canReport {
            items.append(.report)
        }
        if facts.canSelect {
            items.append(.select)
        }
        return items
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.1, item 8): Forward for a text with words, and for a photo, a video, a
    /// voice note, a file or an album that is here. For one not here it is not offered (the picker refused it).
    static func forwards(_ facts: ChatMessageMenuFacts) -> Bool {
        guard facts.canForward else {
            return false
        }
        if let album = facts.album {
            return album.isHere
        }
        if facts.isFile {
            return facts.isHere
        }
        if case .text = facts.copied {
            return true
        }
        return false
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 1): whether all the bytes of `message` are on this device: a text
    /// always; a file of ours unless it was deleted from the disk; one of theirs once it came whole.
    /// KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3): Save to phone, for a photo or a video alone that is here.
    static func savesToPhone(_ facts: ChatMessageMenuFacts) -> Bool {
        return facts.album == nil && facts.isFile && facts.isPicture && facts.isHere
    }

    /// KHANDAQ (17.12.2026, docs/MESSAGE-MENU.md version 3): a file the chat draws as a picture, a photo or a video, a
    /// round one too, as Android's Save takes the type its log draws a file by (PictureHead.drawnType).
    /// KHANDAQ (28.12.2026, MSG-37): as the log draws it (inlineMediaSize, ChatGalleryReading.kind): audio and a voice
    /// note never; else by the type the file kept or its name's (ChatFileMediaLoader.inferredUTI), a photo by
    /// isDrawnImage (an AVIF where the device decodes it) and a video by isVideoFile. VideoMessage.kindOfName, the
    /// lists of names of tools/video-messages, took a .3gpp, an .mpg, a .tiff or a .bmp the log draws as a picture for
    /// a file, which then had no Save at all.
    /// KHANDAQ (MED-29, 27.12.2026): and a picture named without a known extension, by its bytes once they are
    /// here (isPictureByItsBytes).
    /// KHANDAQ (28.12.2026, GRP-16): that rule by name and type is ChatFileMediaLoader.drawnKind's alone, which the
    /// place of a caption in a group with topics takes too; audio and a voice note are none by their bytes either.
    static func isPicture(_ message: OCTMessageAbstract) -> Bool {
        guard !message.isInvalidated, let file = message.messageFile, let name = file.fileName else {
            return false
        }
        let type = ChatFileMediaLoader.inferredUTI(for: file)
        if ChatFileMediaLoader.isAudioOrVoice(uti: type, fileName: name, filePath: nil) {
            return false
        }
        return ChatFileMediaLoader.drawnKind(uti: type, fileName: name, filePath: nil) != nil
            || isPictureByItsBytes(message, type: type)
    }

    /// KHANDAQ (MED-29, 27.12.2026, docs/CHAT-GALLERY.md section 10): whether the file of `message`, of the type
    /// `type` as the log infers it (ChatFileMediaLoader.inferredUTI), is a picture by its bytes: that type says
    /// nothing of the file (none, or one the system made up for a name it does not know,
    /// ChatGalleryReading.isMadeUpType), all of it is here and its header is a picture's
    /// (ChatGalleryReading.isPicture(at:)). The log draws such a file by its header (inlineMediaSize) and the
    /// gallery stands it in Photos and videos; the menu gave it neither Copy Photo nor Save to phone, and its bubble
    /// has no Save of its own. `isPicture` reads the header: the viewer's list reads it by the head of the file
    /// alone (ChatGalleryReading.isPictureByItsHead).
    static func isPictureByItsBytes(_ message: OCTMessageAbstract, type: String?,
                                    isPicture: (String) -> Bool = ChatGalleryReading.isPicture(at:)) -> Bool {
        guard type.map(ChatGalleryReading.isMadeUpType) ?? true, isHere(message),
              let path = message.messageFile?.filePath() else {
            return false
        }
        return isPicture(path)
    }

    static func isHere(_ message: OCTMessageAbstract) -> Bool {
        guard !message.isInvalidated, let file = message.messageFile else {
            return true
        }
        let onDisk = file.filePath().map { FileManager.default.fileExists(atPath: $0) } ?? false
        if message.isOutgoing() {
            return onDisk
        }
        return file.fileType == .ready && onDisk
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
            // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): of a whole of a group by any of its parts,
            // the words of the whole.
            let words = EmojiRules.typed(GroupWholeShown.plainBody(of: GroupWholeShown.whole(of: message)) ?? "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            return words.isEmpty ? .nothing : .text(words)
        }
        guard let file = message.messageFile else {
            return .nothing
        }
        // KHANDAQ (15.12.2026, inbox #171): of the line of a forwarded picture, the words under it.
        if let caption = caption, caption.messageText != nil,
           let words = MessageReplyHelper.plainBody(for: caption).map({ ForwardHeaders.lineWords($0) }).map(EmojiRules.typed)?
               .trimmingCharacters(in: .whitespacesAndNewlines), !words.isEmpty {
            return .text(words)
        }
        // KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): an AVIF is a photo to copy only where the device decodes it.
        // KHANDAQ (MED-29, 27.12.2026): a picture named without a known extension by its bytes once they are here.
        if ChatFileMediaLoader.isDrawnImage(uti: fileUTI, fileName: file.fileName)
            || ChatMessageMenu.isPictureByItsBytes(message, type: fileUTI),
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
    func copyToPasteboard(_ pasteboard: UIPasteboard = AppPasteboard.current) {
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

/// KHANDAQ (redesign v2, C03 Select; 21.12.2026): what Copy of the Select bar takes from the messages picked, in a chat
/// with a person as in a group: the words of each on lines of their own, in the order of the log, the oldest first,
/// whatever order they were picked in (Android's copy_selected_messages and copy_selected_group_messages). A group took
/// them as they were picked, and of a photo with a caption the word "Photo" alone.
enum ChatSelectCopy {
    /// `caption` gives what the log draws under the file at a storage index (captionMessage(forFileAtStorageIndex:)).
    /// Nil when none of the messages has words.
    static func text(of picked: [(message: OCTMessageAbstract, storageIndex: Int)], albums: MediaAlbumLog,
                     caption: (Int) -> OCTMessageAbstract?) -> String? {
        let words = ChatPrivateController.oldestFirst(picked).compactMap { entry in
            self.words(of: entry.message, album: albums.album(anchoredAt: entry.message), caption: caption(entry.storageIndex))
        }
        // KHANDAQ (task 27): without the removed emoji (EmojiRules.typed): Khandaq never hands one on.
        let text = EmojiRules.typed(words.joined(separator: "\n"))
        return EmojiRules.isBlank(text) ? nil : text
    }

    /// The words of a text without its reply and its mentions; the caption of a file or of an album, as Copy Text of
    /// their menu; without one, what the file is ("Photo", "Voice message", its name) and what the album holds. Nil for
    /// an entry with no words, a call.
    private static func words(of message: OCTMessageAbstract, album: MediaAlbumLog.Album?,
                              caption: OCTMessageAbstract?) -> String? {
        if let album = album {
            // KHANDAQ (task 25): in the words of this device; the quote of a reply is written in those every client reads.
            return album.captionText ?? MediaAlbum.title(count: album.grid.shape.count, videos: album.grid.shape.videos)
        }
        if message.messageFile != nil, let caption = caption,
           case .text(let words) = ChatMessageCopy.of(message, caption: caption, fileUTI: nil) {
            return words
        }
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): of a whole of a group by any of its parts, the
        // words of the whole.
        let whole = GroupWholeShown.whole(of: message)
        if whole.groupWholeIndex == 1 {
            return GroupWholeShown.plainBody(of: whole)
        }
        return MessageReplyHelper.previewText(for: message)
    }
}

/// KHANDAQ (01.12.2026): the links of the words of a message, for Copy Link: what the bubble shows as a link
/// (ChatMessageLinks.shown: a web address, an e-mail address, an address of another scheme), and a link written as Markdown,
/// "[label](address)", which iOS shows as it is written: a press on its label takes its address. A link is copied as
/// the message writes it, not as the system would encode it: an address in Arabic or Russian letters stays readable.
struct ChatMessageLink: Equatable {
    /// Where the link stands in the words, in UTF-16 units (NSString, UITextView).
    let range: NSRange
    let address: String
}

/// KHANDAQ (MSG-17): a link the bubble draws, with what a tap on it opens.
struct ChatMessageShownLink: Equatable {
    /// Where the link stands in the words, in UTF-16 units (NSString, UITextView).
    let range: NSRange
    let address: String
    let url: URL
}

enum ChatMessageLinks {
    private static let detector = try? NSDataDetector(types: NSTextCheckingResult.CheckingType.link.rawValue)
    private static let markdown = try? NSRegularExpression(pattern: #"\[([^\]\n]+)\]\(([^()\s]+)\)"#)
    /// The letters of a scheme (RFC 3986): what the data detector takes in before "://".
    private static let schemeLetters = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789+.-")
    /// The characters a link keeps as they are when it is made a URL by hand: the printable ones of ASCII.
    private static let printable = CharacterSet(charactersIn: Unicode.Scalar(0x21)...Unicode.Scalar(0x7E))

    /// The links of `text`, in the order they stand.
    static func links(in text: String) -> [ChatMessageLink] {
        guard !text.isEmpty else {
            return []
        }
        let words = text as NSString
        let whole = NSRange(location: 0, length: words.length)
        var links: [ChatMessageLink] = []
        for match in markdown?.matches(in: text, options: [], range: whole) ?? [] {
            let address = words.substring(with: match.range(at: 2))
            if isWholeLink(address) {
                links.append(ChatMessageLink(range: match.range, address: address))
            }
        }
        let written = links.map { $0.range }
        for link in shown(in: text) where !written.contains(where: { NSIntersectionRange($0, link.range).length > 0 }) {
            links.append(ChatMessageLink(range: link.range, address: link.address))
        }
        return links.sorted { $0.range.location < $1.range.location }
    }

    /// KHANDAQ (MSG-17): the links the bubble draws, in the order they stand. A web address (`http://`, `https://`,
    /// `www.`, `pic.`) is where docs/LINKS.md section 16 starts and ends it (WebAddress), as on Android and the desktop.
    /// The data detector adds what that rule does not look for, an e-mail address and an address of another scheme the
    /// words write (`ftp://`), the latter cut at its end as section 16 cuts an address; what it takes for a web address
    /// is the rule's to find, so "lookhttps://example.com" and "2https://example.com" are no link. KHANDAQ (decision X-4,
    /// 10.12.2026): a domain without a scheme ("example.com") is no link, as on Android and the desktop.
    static func shown(in text: String) -> [ChatMessageShownLink] {
        guard !text.isEmpty else {
            return []
        }
        let words = text as NSString
        var shown: [ChatMessageShownLink] = WebAddress.find(in: text).compactMap { range in
            let address = words.substring(with: range)
            return url(of: address).map { ChatMessageShownLink(range: range, address: address, url: $0) }
        }
        guard let detector = detector else {
            return shown
        }
        let web = shown.map { $0.range }
        for match in detector.matches(in: text, options: [], range: NSRange(location: 0, length: words.length)) {
            guard let found = match.url else {
                continue
            }
            let mail = found.scheme?.lowercased() == "mailto"
            if !mail && (isTheRulesToFind(match.range, in: words) || !writesItsScheme(found, at: match.range, in: words)) {
                continue
            }
            let range = mail ? match.range : WebAddress.trimmed(match.range, in: text)
            guard range.length > 0, !web.contains(where: { NSIntersectionRange($0, range).length > 0 }) else {
                continue
            }
            let address = words.substring(with: range)
            guard let target = range == match.range ? found : url(of: address) else {
                continue
            }
            shown.append(ChatMessageShownLink(range: range, address: address, url: target))
        }
        return shown.sorted { $0.range.location < $1.range.location }
    }

    /// The link Copy Link takes from `text`: `pressed` when it is one of its links, else the first; nil without one.
    static func link(in text: String, pressed: String?) -> String? {
        let links = links(in: text)
        if let pressed = pressed, links.contains(where: { $0.address == pressed }) {
            return pressed
        }
        return links.first?.address
    }

    /// Whether what the data detector found at `range` is a web address section 16 finds or refuses: one that starts
    /// with "www." or "pic.", one whose scheme ends in "http" or "https" ("lookhttps://"), and the rest of one after
    /// "://" ("2https://example.com" gives "example.com").
    private static func isTheRulesToFind(_ range: NSRange, in words: NSString) -> Bool {
        let found = words.substring(with: range)
        if found.hasPrefix("www.") || found.hasPrefix("pic.") {
            return true
        }
        if range.location >= 3, words.substring(with: NSRange(location: range.location - 3, length: 3)) == "://" {
            return true
        }
        guard let separator = found.range(of: "://") else {
            return false
        }
        let scheme = found[found.startIndex..<separator.lowerBound]
        return !scheme.isEmpty && scheme.unicodeScalars.allSatisfy { schemeLetters.contains($0) }
            && (scheme.hasSuffix("http") || scheme.hasSuffix("https"))
    }

    /// KHANDAQ (decision X-4): whether the words at `range` start with the scheme of what the data detector found there;
    /// a domain without one ("example.com", which it makes "http://example.com") does not.
    private static func writesItsScheme(_ found: URL, at range: NSRange, in words: NSString) -> Bool {
        guard let scheme = found.scheme, !scheme.isEmpty else {
            return false
        }
        return words.substring(with: range).lowercased().hasPrefix(scheme.lowercased() + ":")
    }

    /// What a tap on `address` opens: the URL the data detector makes of it, as before section 16, when it takes all
    /// of it; else the address itself, with "http://" before one without a scheme, and its letters other than ASCII
    /// percent-encoded where the system does not do that by itself.
    private static func url(of address: String) -> URL? {
        let target = address.contains("://") ? address : "http://" + address
        let length = (target as NSString).length
        if let match = detector?.firstMatch(in: target, options: [], range: NSRange(location: 0, length: length)),
           match.range.length == length, let url = match.url {
            return url
        }
        if let url = URL(string: target) {
            return url
        }
        return target.addingPercentEncoding(withAllowedCharacters: printable).flatMap { URL(string: $0) }
    }

    private static func isWholeLink(_ address: String) -> Bool {
        let links = shown(in: address)
        return links.count == 1 && links[0].range == NSRange(location: 0, length: (address as NSString).length)
    }
}

/// KHANDAQ (MSG-17): where a web address in the words of a message starts and ends, as docs/LINKS.md section 16 says
/// and tools/links/url_end_vectors.json holds, the same on Android (WebAddress) and the desktop (TextFormatter). It
/// starts with "http://", "https://", "www." or "pic." at the start of the words or after anything but a letter, a
/// mark, a digit or a connector (`_`): "lookhttps://" and "2https://" start none, "see,https://" and "1)https://" do;
/// it runs over letters, marks and digits of any script and the signs of an address; the signs of the sentence and a
/// bracket it did not open are taken off its end. Ranges are in UTF-16 units (NSString, UITextView).
enum WebAddress {
    /// The signs an address does not end in: at its end they are the sentence's.
    static let ending: Set<Unicode.Scalar> = Set(".,:;!?'*|\u{263A}".unicodeScalars)
    /// Besides letters, marks, digits and connectors, what an address is made of. Anything else ends it: a quotation
    /// mark, an ellipsis, a dash, an emoji, an Arabic or a Chinese comma.
    private static let signs: Set<Unicode.Scalar> = Set("-;/?:@&=+$|.!~*'()[]%#,\u{263A}\u{200C}\u{200D}".unicodeScalars)
    private static let schemes: [[Unicode.Scalar]] = ["https://", "http://", "www.", "pic."].map { Array($0.unicodeScalars) }
    /// What is left after the scheme, or after "www.", is at least this long.
    private static let minimumRest = 2

    /// The web addresses of `text`, in the order they stand.
    static func find(in text: String) -> [NSRange] {
        let units = Units(text)
        var found: [NSRange] = []
        var at = 0
        while let (start, rest) = nextStart(units.scalars, from: at) {
            let end = trimmedEnd(units.scalars, start: start, end: runEnd(units.scalars, from: start))
            if end - rest >= minimumRest {
                found.append(units.range(start, end))
                at = end
            } else {
                at = rest
            }
        }
        return found
    }

    /// `range` of `text` without the signs of the sentence and the brackets it did not open at its end: the end of an
    /// address that starts with something else (a domain without a scheme) as section 16 ends one.
    static func trimmed(_ range: NSRange, in text: String) -> NSRange {
        let units = Units(text)
        guard let start = units.index(of: range.location), let end = units.index(of: NSMaxRange(range)) else {
            return range
        }
        return units.range(start, trimmedEnd(units.scalars, start: start, end: end))
    }

    /// Where the next address starts at or after `at`, and where the rest after its scheme starts.
    private static func nextStart(_ scalars: [Unicode.Scalar], from at: Int) -> (start: Int, rest: Int)? {
        var at = at
        while at < scalars.count {
            if at == 0, let length = scheme(scalars, at: 0) {
                return (0, length)
            }
            if mayPrecede(scalars[at]), let length = scheme(scalars, at: at + 1) {
                return (at + 1, at + 1 + length)
            }
            at += 1
        }
        return nil
    }

    private static func scheme(_ scalars: [Unicode.Scalar], at start: Int) -> Int? {
        for scheme in schemes where start + scheme.count <= scalars.count {
            if zip(scheme, scalars[start..<start + scheme.count]).allSatisfy({ $0 == $1 }) {
                return scheme.count
            }
        }
        return nil
    }

    /// Whether an address may start right after `scalar`: after anything but a letter, a mark, a digit or a connector.
    private static func mayPrecede(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar.properties.generalCategory {
            case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter,
                 .nonspacingMark, .spacingMark, .enclosingMark, .decimalNumber, .letterNumber, .otherNumber,
                 .connectorPunctuation:
                return false
            default:
                return true
        }
    }

    private static func runEnd(_ scalars: [Unicode.Scalar], from start: Int) -> Int {
        var end = start
        while end < scalars.count && isOfAddress(scalars[end]) {
            end += 1
        }
        return end
    }

    private static func isOfAddress(_ scalar: Unicode.Scalar) -> Bool {
        if signs.contains(scalar) {
            return true
        }
        switch scalar.properties.generalCategory {
            case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter,
                 .nonspacingMark, .spacingMark, .enclosingMark, .decimalNumber, .letterNumber, .otherNumber,
                 .connectorPunctuation:
                return true
            default:
                return false
        }
    }

    /// The end of the address in start..<end once the signs of the sentence are off it: a closing bracket stays when
    /// the address opened it ("Halal_(food)"), an opening one at its end never does.
    private static func trimmedEnd(_ scalars: [Unicode.Scalar], start: Int, end: Int) -> Int {
        var round = 0
        var square = 0
        for scalar in scalars[start..<end] {
            round += depth(scalar, "(", ")")
            square += depth(scalar, "[", "]")
        }
        var end = end
        while end > start {
            let last = scalars[end - 1]
            let unpaired = last == "(" || last == "[" || (last == ")" && round < 0) || (last == "]" && square < 0)
            if !unpaired && !ending.contains(last) {
                break
            }
            round -= depth(last, "(", ")")
            square -= depth(last, "[", "]")
            end -= 1
        }
        return end
    }

    private static func depth(_ scalar: Unicode.Scalar, _ open: Unicode.Scalar, _ close: Unicode.Scalar) -> Int {
        return scalar == open ? 1 : scalar == close ? -1 : 0
    }

    /// The scalars of a text with where each starts in UTF-16 units.
    private struct Units {
        let scalars: [Unicode.Scalar]
        /// offsets[i] is where scalars[i] starts; the last is the length.
        let offsets: [Int]

        init(_ text: String) {
            scalars = Array(text.unicodeScalars)
            var offsets: [Int] = []
            offsets.reserveCapacity(scalars.count + 1)
            var offset = 0
            for scalar in scalars {
                offsets.append(offset)
                offset += scalar.utf16.count
            }
            offsets.append(offset)
            self.offsets = offsets
        }

        func range(_ start: Int, _ end: Int) -> NSRange {
            return NSRange(location: offsets[start], length: offsets[end] - offsets[start])
        }

        /// The scalar that starts at `offset`, or the end; nil inside a scalar or past the end.
        func index(of offset: Int) -> Int? {
            var low = 0
            var high = offsets.count - 1
            while low <= high {
                let middle = (low + high) / 2
                if offsets[middle] == offset {
                    return middle
                }
                if offsets[middle] < offset {
                    low = middle + 1
                } else {
                    high = middle - 1
                }
            }
            return nil
        }
    }
}

/// KHANDAQ (wave 1, 30.11.2026): the line under the menu of your own message in a chat with a person, under a rule: when
/// the person read it (two checks, "today at 15:32"), else when it reached them (two checks, "delivered at 15:32"), else
/// that it left (one check, "sent") or is on its way (a clock, "sending"). A message read before the time of a read
/// receipt was kept says "read" without one. KHANDAQ (X-1, docs/MESSAGE-MENU.md section 3): the line starts with the
/// mark the message wears in the log, the amber clock of one that waits for the person too; its words are those of the
/// vectors (`Words`), the day by the device's clock and the app's language.
struct ChatMessageMenuFooter: Equatable {
    /// The mark at the start of the line: the icon of the conversation's mark of the same name.
    let status: AirEntryStatus
    let text: String

    /// The words of the line, by their key in tools/message-menu/message_menu_vectors.json (section 3.5).
    enum Words: String {
        case sending
        case sent
        case deliveredToday
        case deliveredYesterday
        case deliveredOn
        case delivered
        case readToday
        case readYesterday
        case readOn
        case read
    }

    /// Which day the time of the line was (section 3.4).
    enum Day: String {
        case today
        case yesterday
        case thisYear
        case otherYear
    }

    /// What the line says, before it is put in words: the mark, the words, the day and the moment they write.
    struct Line: Equatable {
        let status: AirEntryStatus
        let words: Words
        let day: Day?
        let at: Date?
    }

    /// KHANDAQ (X-1, section 3.1): only under the menu of a message of ours in a chat with a person; a message that
    /// failed has none either (its mark: `line`).
    static func isShown(ours: Bool, inGroup: Bool, inSavedMessages: Bool) -> Bool {
        return ours && !inGroup && !inSavedMessages
    }

    /// The line for a message with the conversation's mark `status`; nil for a mark that says nothing to add (no mark
    /// at all, or a send that failed and offers Retry).
    static func line(status: AirEntryStatus,
                     seenAt: Date?,
                     deliveredAt: Date?,
                     now: Date = Date(),
                     calendar: Calendar = Calendar.current) -> Line? {
        switch status {
            case .seen:
                guard let seenAt = seenAt else {
                    return Line(status: .seen, words: .read, day: nil, at: nil)
                }
                let day = self.day(of: seenAt, now: now, calendar: calendar)
                let words: Words = day == .today ? .readToday : day == .yesterday ? .readYesterday : .readOn
                return Line(status: .seen, words: words, day: day, at: seenAt)
            case .delivered:
                guard let deliveredAt = deliveredAt else {
                    return Line(status: .delivered, words: .delivered, day: nil, at: nil)
                }
                let day = self.day(of: deliveredAt, now: now, calendar: calendar)
                let words: Words = day == .today ? .deliveredToday : day == .yesterday ? .deliveredYesterday : .deliveredOn
                return Line(status: .delivered, words: words, day: day, at: deliveredAt)
            case .sent:
                return Line(status: .sent, words: .sent, day: nil, at: nil)
            case .transit, .sending:
                // The amber clock of a message that waits for the person, the faint one of one leaving now.
                return Line(status: status, words: .sending, day: nil, at: nil)
            case .none, .failed:
                return nil
        }
    }

    /// The footer for a message with the conversation's mark `status`; nil for a mark that says nothing to add.
    static func make(status: AirEntryStatus,
                     seenAt: Date?,
                     deliveredAt: Date?,
                     now: Date = Date(),
                     calendar: Calendar = Calendar.current,
                     locale: Locale = AppLanguage.locale,
                     twentyFourHours: Bool = MessageClock.twentyFourHours()) -> ChatMessageMenuFooter? {
        guard let line = line(status: status, seenAt: seenAt, deliveredAt: deliveredAt, now: now, calendar: calendar) else {
            return nil
        }
        return ChatMessageMenuFooter(status: line.status, text: text(of: line, calendar: calendar, locale: locale,
                                                                     twentyFourHours: twentyFourHours))
    }

    /// The words of `line` in the app's language: "delivered at 15:32", "yesterday at 15:32", "12 Nov at 15:32",
    /// "12 Nov 2025 at 15:32".
    static func text(of line: Line, calendar: Calendar, locale: Locale,
                     twentyFourHours: Bool = MessageClock.twentyFourHours()) -> String {
        let time = line.at.map { clock($0, calendar: calendar, locale: locale, twentyFourHours: twentyFourHours) } ?? ""
        let date = line.at.map { dayAndMonth($0, withYear: line.day == .otherYear, calendar: calendar, locale: locale) } ?? ""
        switch line.words {
            case .sending:
                return String(localized: "chat_menu_sending")
            case .sent:
                return String(localized: "chat_menu_sent")
            case .delivered:
                return String(localized: "chat_menu_delivered")
            case .read:
                return String(localized: "chat_menu_read")
            case .deliveredToday:
                return String(localized: "chat_menu_delivered_at", time)
            case .deliveredYesterday:
                return String(localized: "chat_menu_delivered_on", String(localized: "chat_menu_yesterday_at", time))
            case .deliveredOn:
                return String(localized: "chat_menu_delivered_on", String(localized: "chat_menu_day_at", date, time))
            case .readToday:
                return String(localized: "chat_menu_today_at", time)
            case .readYesterday:
                return String(localized: "chat_menu_yesterday_at", time)
            case .readOn:
                return String(localized: "chat_menu_day_at", date, time)
        }
    }

    /// "today at 15:32", "yesterday at 15:32", "12 Nov at 15:32", "12 Nov 2025 at 15:32".
    static func moment(_ date: Date, now: Date, calendar: Calendar, locale: Locale,
                       twentyFourHours: Bool = MessageClock.twentyFourHours()) -> String {
        let day = self.day(of: date, now: now, calendar: calendar)
        let words: Words = day == .today ? .readToday : day == .yesterday ? .readYesterday : .readOn
        return text(of: Line(status: .seen, words: words, day: day, at: date), calendar: calendar, locale: locale,
                    twentyFourHours: twentyFourHours)
    }

    /// Which day `date` was, seen from `now`, by the clock and the time zone of `calendar` (section 3.4): the same
    /// calendar day, the day before (across 1 January too), another day of the same year, or of another year.
    static func day(of date: Date, now: Date, calendar: Calendar) -> Day {
        if calendar.isDate(date, inSameDayAs: now) {
            return .today
        }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(date, inSameDayAs: yesterday) {
            return .yesterday
        }
        return calendar.component(.year, from: date) == calendar.component(.year, from: now) ? .thisYear : .otherYear
    }

    /// The day and the short month as the language writes them (the skeleton dMMM, with the year dMMMy).
    private static func dayAndMonth(_ date: Date, withYear: Bool, calendar: Calendar, locale: Locale) -> String {
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        formatter.setLocalizedDateFormatFromTemplate(withYear ? "dMMMy" : "dMMM")
        return formatter.string(from: date)
    }

    /// KHANDAQ (13.12.2026, MSG-31): the bubble's time, on the system's clock (MessageClock); "jmm" took the clock
    /// of the app's language, which knows nothing of the phone's 24-Hour Time switch.
    private static func clock(_ date: Date, calendar: Calendar, locale: Locale, twentyFourHours: Bool) -> String {
        let formatter = MessageClock.formatter(language: locale, twentyFourHours: twentyFourHours)
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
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
