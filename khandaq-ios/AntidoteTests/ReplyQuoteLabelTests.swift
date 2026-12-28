// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (wave 1, 30.11.2026, spec C): a reply to a voice message showed "voice_E4954286.file.m4a" over the field and in
 the quote of the bubble (owner); Telegram says "Voice message". The one who answers puts the kind of the file in the
 reply's header, as Android does (voice message, photo, video, audio, else the file's name), and a quote that is the
 name of a voice message alone, as the clients before this one sent it, is shown as a voice message: over the field, in
 the bubble and to VoiceOver alike. Inbox #89: a quote of a message of yours names you "You" (namingYou).
 */
final class ReplyQuoteLabelTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - What the one who answers puts in the header

    /// The shared vectors: the file answered, as its name, path and type say, and the words of its quote.
    func testTheQuoteOfAFileNamesItsKindAsAndroidDoes() {
        let vectors: [(name: String?, path: String?, uti: String?, quote: String?)] = [
            // A voice message of each client: iOS, the desktop (airvoiceencoder.cpp), Android in a chat and a group.
            ("voice_E4954286.file.m4a", nil, "public.mpeg-4-audio", "Voice message"),
            ("voice_6f1c2a90.file.m4a", nil, nil, "Voice message"),
            ("A1B2C3D4_1732990000123_17.file.m4a", nil, nil, "Voice message"),
            // KHANDAQ (MED-06, #1718): the name a file came with decides, never the one it is kept under on the disk; the
            // path decides only for a file without a name. A file that came as "received.m4a" is audio wherever it is kept.
            ("received.m4a", "/var/mobile/files/voice_1.file.m4a", nil, "Audio"),
            (nil, "/var/mobile/files/voice_1.file.m4a", nil, "Voice message"),
            ("IMG_0042.JPG", nil, nil, "Photo"),
            ("photo.heic", nil, "public.heic", "Photo"),
            ("1700000000.png", nil, "public.png", "Photo"),
            ("clip.mp4", nil, nil, "Video"),
            ("IMG_0043.MOV", nil, "com.apple.quicktime-movie", "Video"),
            ("song.mp3", nil, nil, "Audio"),
            ("plan.pdf", nil, "com.adobe.pdf", "plan.pdf"),
            ("notes", nil, nil, "notes"),
            (nil, nil, "public.jpeg", "Photo"),
            // KHANDAQ (10.12.2026, PARITY MSG-02): a file without a name is a file, as Android quotes it.
            (nil, nil, nil, "File"),
            ("  ", nil, nil, "File"),
        ]
        for vector in vectors {
            let quote = MessageReplyHelper.replyPreviewLabel(fileName: vector.name, filePath: vector.path, uti: vector.uti)
            XCTAssertEqual(quote, vector.quote, "\(vector.name ?? "no name") \(vector.uti ?? "")")
            // The quote says a voice message exactly where the bubble of the file plays one (both chats ask this rule).
            XCTAssertEqual(quote == "Voice message",
                           VoiceMessageHelper.isVoiceMessage(fileName: vector.name, filePath: vector.path),
                           "\(vector.name ?? "no name") \(vector.path ?? "")")
        }
    }

    /// KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): a reply to an SVG quotes its name, as Android and the desktop
    /// do: an SVG is a file on every client, by its name or by the type it kept. The quote said "Photo".
    func testTheQuoteOfAnSVGIsItsName() {
        let vectors: [(name: String, uti: String?)] = [
            ("drawing.svg", nil),
            ("Plan.SVG", "public.svg-image"),
            ("map.svgz", "public.svg-image"),
        ]
        let quotes = vectors.map { MessageReplyHelper.replyPreviewLabel(fileName: $0.name, filePath: nil, uti: $0.uti) }
        XCTAssertEqual(quotes, vectors.map { $0.name })
        XCTAssertEqual(MessageReplyHelper.replyPreviewLabel(fileName: "drawing.png", filePath: nil, uti: nil), "Photo")
    }

    func testTheWordsOfTheKindsAreAndroidsInRussian() {
        AppLanguage.set("ru")

        XCTAssertEqual(MessageReplyHelper.replyPreviewLabel(fileName: "voice_1.file.m4a", filePath: nil, uti: nil),
                       "Голосовое сообщение")
        XCTAssertEqual(MessageReplyHelper.replyPreviewLabel(fileName: "a.jpg", filePath: nil, uti: nil), "Фото")
        XCTAssertEqual(MessageReplyHelper.replyPreviewLabel(fileName: "a.mp4", filePath: nil, uti: nil), "Видео")
        XCTAssertEqual(MessageReplyHelper.replyPreviewLabel(fileName: "a.mp3", filePath: nil, uti: nil), "Аудио")
        XCTAssertEqual(MessageReplyHelper.replyPreviewLabel(fileName: nil, filePath: nil, uti: nil), "Файл")
    }

    // MARK: - What the screen shows

    /// KHANDAQ (inbox #89): a reply to your own voice message, in a chat with a person and in a group, quoted your
    /// profile name and "voice_E4954286.file.m4a". In the bubble and to VoiceOver it now says "You" and "Voice message",
    /// your reply and a reply that arrived quoting a message of yours alike, one with the header of a client before this
    /// one too; a quote of someone else keeps their name, and a header without a key, or a chat without a key of yours,
    /// names nobody "You". KHANDAQ (01.12.2026, review of #467): nor does the tail of your key alone, when the message
    /// quoted is not found among yours (a relayed row nobody confirmed that claims you): its header's name stays.
    func testAQuoteOfYourOwnVoiceMessageSaysYouAndVoiceMessage() throws {
        AppLanguage.set("ru")
        let ownTail = MessageReplyHelper.pubkeyTail(String(repeating: "AB", count: 30) + "C0DE")
        let theme = try defaultTheme()

        // Your reply to it, as the header you sent carries it.
        var sent = MessageReplyHelper.ReplyMeta()
        sent.localMessageId = 10
        sent.senderPubkeyTail = ownTail
        sent.senderName = "Isa"
        sent.previewText = "Голосовое сообщение"

        // A reply to a voice message of yours that arrived, with the header 143027 sent.
        var arrived = MessageReplyHelper.ReplyMeta()
        arrived.localMessageId = 11
        arrived.senderPubkeyTail = ownTail.lowercased()
        arrived.senderName = "Isa"
        arrived.previewText = "voice_E4954286.file.m4a"
        for quoted in [sent, arrived] {
            let shown = try XCTUnwrap(MessageReplyHelper.namingYou(quoted, ownTail: ownTail, quotesOurs: { _ in true }))
            let quote = ChatReplyQuoteView(frame: CGRect(x: 0, y: 0, width: 300, height: 48))
            quote.bind(meta: shown, theme: theme)
            let words = quote.descendantLabels.compactMap { $0.text }
            XCTAssertTrue(words.contains("Вы"), "the bubble says \(words)")
            XCTAssertTrue(words.contains("Голосовое сообщение"), "the bubble says \(words)")
            XCTAssertFalse(words.contains { $0.contains("Isa") || $0.contains(".file.m4a") }, "the bubble says \(words)")
            XCTAssertEqual(MessageReplyHelper.spokenQuote(shown), "В ответ себе, Голосовое сообщение")
        }

        var theirs = arrived
        theirs.senderPubkeyTail = "1A5A1A5A"
        theirs.senderName = "Amina"
        let other = try XCTUnwrap(MessageReplyHelper.namingYou(theirs, ownTail: ownTail, quotesOurs: { _ in true }))
        XCTAssertNil(other.localSenderName, "a quote of someone else names you")
        let quote = ChatReplyQuoteView(frame: CGRect(x: 0, y: 0, width: 300, height: 48))
        quote.bind(meta: other, theme: theme)
        let words = quote.descendantLabels.compactMap { $0.text }
        XCTAssertTrue(words.contains("Amina"), "the bubble says \(words)")
        XCTAssertFalse(words.contains("Вы"), "the bubble says \(words)")
        XCTAssertEqual(MessageReplyHelper.spokenQuote(other), "В ответ \(NameDisplay.isolate("Amina")), Голосовое сообщение")

        var tailless = arrived
        tailless.senderPubkeyTail = ""
        XCTAssertNil(MessageReplyHelper.namingYou(tailless, ownTail: ownTail, quotesOurs: { _ in true })?.localSenderName,
                     "a header without a key names you")
        XCTAssertNil(MessageReplyHelper.namingYou(arrived, ownTail: "", quotesOurs: { _ in true })?.localSenderName,
                     "no key of yours names you")
        XCTAssertNil(MessageReplyHelper.namingYou(nil, ownTail: ownTail, quotesOurs: { _ in true }))

        var claimed = arrived
        claimed.senderName = String(localized: "chat_reply_unknown_sender")
        let unproven = try XCTUnwrap(MessageReplyHelper.namingYou(claimed, ownTail: ownTail, quotesOurs: { _ in false }))
        XCTAssertNil(unproven.localSenderName, "the tail of your key alone names you")
        let unprovenQuote = ChatReplyQuoteView(frame: CGRect(x: 0, y: 0, width: 300, height: 48))
        unprovenQuote.bind(meta: unproven, theme: theme)
        let unprovenWords = unprovenQuote.descendantLabels.compactMap { $0.text }
        XCTAssertTrue(unprovenWords.contains(String(localized: "chat_reply_unknown_sender")), "the bubble says \(unprovenWords)")
        XCTAssertFalse(unprovenWords.contains("Вы"), "the bubble says \(unprovenWords)")
    }

    func testANameOfAVoiceMessageAloneIsShownAsAVoiceMessage() {
        let vectors: [(quote: String, isVoice: Bool)] = [
            ("voice_E4954286.file.m4a", true),
            ("  voice_E4954286.file.m4a\n", true),
            ("VOICE_1.FILE.M4A", true),
            ("A1B2C3D4_1732990000123_17.file.m4a", true),
            (".file.m4a", false),
            ("my voice_1.file.m4a", false),
            ("voice_1.file.m4a.jpg", false),
            ("voice_1.m4a", false),
            ("See you at five", false),
            ("", false),
        ]
        for vector in vectors {
            XCTAssertEqual(MessageReplyHelper.isQuotedVoiceFileName(vector.quote), vector.isVoice, vector.quote)
            XCTAssertEqual(MessageReplyHelper.quoteForDisplay(vector.quote, maxLen: 160) == "Voice message", vector.isVoice,
                           vector.quote)
        }
        XCTAssertEqual(MessageReplyHelper.quoteForDisplay("See you\nat five", maxLen: 160), "See you at five")
        XCTAssertEqual(MessageReplyHelper.quoteForDisplay("plan.pdf", maxLen: 160), "plan.pdf")
    }

    // MARK: - Helpers

    private func defaultTheme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }
}

private extension UIView {
    /// Every label under this one, hidden ones included.
    var descendantLabels: [UILabel] {
        return subviews.compactMap { $0 as? UILabel } + subviews.flatMap { $0.descendantLabels }
    }
}
