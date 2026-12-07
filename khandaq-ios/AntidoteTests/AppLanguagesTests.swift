// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 25, docs/APP-LANGUAGES.md): every language of the site can be offered on iOS. The languages come from the
 generated list (AppLanguageList, from tools/app-languages/offered.json): the picker, the phone's language, the bundle and
 the two extensions alike; a language is written in its direction and its digits; a key a language lacks reads English;
 the words that travel in a message are written in words every client reads.
 */
final class AppLanguagesTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: AppLanguage.systemLanguagesKey)
    }

    override func tearDown() {
        // Put back the test host's own language, stored and applied.
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: AppLanguage.systemLanguagesKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The languages offered

    /// The picker and the phone's language take the offered languages of the generated list, in its order, each named
    /// in itself; the bundle's CFBundleLocalizations are the same.
    func testThePickerOffersTheLanguagesOfTheGeneratedList() throws {
        XCTAssertEqual(AppLanguage.supportedCodes, AppLanguageList.offered)
        XCTAssertEqual(AppLanguage.nativeNames, AppLanguageList.offered.map { AppLanguageList.nativeNames[$0] ?? "" })
        let offered = try XCTUnwrap(Bundle.main.object(forInfoDictionaryKey: "CFBundleLocalizations") as? [String])
        XCTAssertEqual(offered, AppLanguageList.offered)
        for code in AppLanguageList.offered {
            XCTAssertTrue(AppLanguageList.codes.contains(code), code)
        }
        // The four of today, as the site names them; a code outside the set is named in English.
        if AppLanguageList.offered == ["ru", "en", "ar", "zh"] {
            XCTAssertEqual(AppLanguage.nativeNames, ["Русский", "English", "العربية", "简体中文"])
        }
        XCTAssertEqual(AppLanguage.nativeName(for: "xx"), "English")
    }

    /// The phone's languages pick the first one offered, by its language alone (any Chinese is zh, Portuguese of Brazil
    /// and of Portugal is pt); a language not offered is never picked, and English is the last word.
    func testThePhonesLanguageIsPickedOnlyWhenOffered() {
        let today = ["ru", "en", "ar", "zh"]
        XCTAssertEqual(AppLanguage.systemPreferred(["de-DE", "ru-RU", "en-US"], offered: today), "ru")
        XCTAssertEqual(AppLanguage.systemPreferred(["zh-Hant-TW"], offered: today), "zh")
        XCTAssertEqual(AppLanguage.systemPreferred(["zh-Hans-CN"], offered: today), "zh")
        XCTAssertEqual(AppLanguage.systemPreferred(["fa-IR", "ar-SA"], offered: today), "ar")
        XCTAssertEqual(AppLanguage.systemPreferred(["fa-IR", "hi-IN"], offered: today), "en")
        XCTAssertEqual(AppLanguage.systemPreferred([], offered: today), "en")
        let more = today + ["fa", "pt", "id"]
        XCTAssertEqual(AppLanguage.systemPreferred(["fa-IR", "ar-SA"], offered: more), "fa")
        XCTAssertEqual(AppLanguage.systemPreferred(["pt-BR"], offered: more), "pt")
        XCTAssertEqual(AppLanguage.systemPreferred(["pt-PT"], offered: more), "pt")
        XCTAssertEqual(AppLanguage.systemPreferred(["id-ID"], offered: more), "id")
        // The phone's list as the app keeps it, in a language not offered: the app speaks English.
        UserDefaults.standard.removeObject(forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(["xx-XX"], forKey: AppLanguage.systemLanguagesKey)
        XCTAssertEqual(AppLanguage.current, "en")
        AppLanguage.set("xx")
        XCTAssertNil(UserDefaults.standard.string(forKey: AppLanguage.storageKey), "a language not offered is not kept")
    }

    /// The bundle holds the .lproj of exactly the offered languages, each with its words; the extensions hold none of
    /// their own and read the app's, so they speak the same languages.
    func testTheBundleHoldsExactlyTheOfferedLanguages() throws {
        let app = Bundle.main.bundleURL
        let folders = try FileManager.default.contentsOfDirectory(atPath: app.path)
            .filter { $0.hasSuffix(".lproj") }
            .map { String($0.dropLast(".lproj".count)) }
        XCTAssertEqual(Set(folders), Set(AppLanguageList.offered))
        for code in AppLanguageList.offered {
            let table = try XCTUnwrap(AppStrings.table(code), code)
            XCTAssertTrue(FileManager.default.fileExists(atPath: table.bundlePath + "/Localizable.strings"), code)
            XCTAssertNotEqual(AppStrings.string("alert_cancel", language: code), "alert_cancel", code)
        }
        XCTAssertEqual(PushPreviewText.languages, AppLanguage.supportedCodes)
        let plugIns = try XCTUnwrap(Bundle.main.builtInPlugInsURL)
        for name in ["pushextension.appex", "shareextension.appex"] {
            let appex = plugIns.appendingPathComponent(name)
            XCTAssertTrue(FileManager.default.fileExists(atPath: appex.path), name)
            let own = try FileManager.default.contentsOfDirectory(atPath: appex.path).filter { $0.hasSuffix(".lproj") }
            XCTAssertEqual(own, [], name)
            XCTAssertEqual(AppStrings.containingApp(of: appex)?.standardizedFileURL, app.standardizedFileURL, name)
        }
        XCTAssertNil(AppStrings.containingApp(of: app))
    }

    // MARK: - English for what a language lacks

    /// A key the language lacks reads English, in the app and the extensions alike; a language the app does not hold
    /// reads English whole; a key no table has reads as itself.
    func testAKeyALanguageLacksReadsEnglish() {
        XCTAssertEqual(AppStrings.string("alert_cancel", language: "en"), "Cancel")
        XCTAssertEqual(AppStrings.string("alert_cancel", language: "ru"), "Отмена")
        XCTAssertEqual(AppStrings.string("alert_cancel", language: "xx"), "Cancel")
        XCTAssertEqual(AppStrings.string("no_such_key_in_any_table", language: "ru"), "no_such_key_in_any_table")
        XCTAssertEqual(PushPreviewText.strings("xx").newMessage, "New message")
        // Swedish is no language of the set (so none of the bundle): its words are English, counted by its rules.
        XCTAssertEqual(PushPreviewText.albumTitle(count: 3, videos: 1, language: "sv"), "Album: 2 photos, 1 video")
    }

    // MARK: - Direction

    /// Arabic, Urdu, Persian and Pashto are written right to left, the views laid out so and the window told so; the
    /// others left to right.
    func testTheRightToLeftLanguagesOfTheSetMirror() {
        for code in ["ar", "ur", "fa", "ps"] {
            XCTAssertTrue(AppLanguage.isRightToLeft(code), code)
            XCTAssertEqual(AppLanguage.semanticContentAttribute(for: code), .forceRightToLeft, code)
        }
        for code in ["en", "ru", "zh", "hi", "tr", "xx"] {
            XCTAssertFalse(AppLanguage.isRightToLeft(code), code)
            XCTAssertEqual(AppLanguage.semanticContentAttribute(for: code), .forceLeftToRight, code)
        }
        XCTAssertEqual(Set(AppLanguageList.codes.filter { AppLanguage.isRightToLeft($0) }), AppLanguageList.rightToLeft)

        guard #available(iOS 17.0, *) else {
            return
        }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 480))
        AppLanguage.applyDirection(to: window, language: "fa")
        XCTAssertEqual(window.traitOverrides.layoutDirection, .rightToLeft)
        AppLanguage.applyDirection(to: window, language: "ps")
        XCTAssertEqual(window.traitOverrides.layoutDirection, .rightToLeft)
        AppLanguage.applyDirection(to: window, language: "en")
        XCTAssertEqual(window.traitOverrides.layoutDirection, .leftToRight)
    }

    /// The label of a key on a screen in a language written right to left keeps "#A1B2C3" as written (it read
    /// "A1B2C3#"); the label that travels in a forward's line and the one of tools/names stay as they were.
    func testTheLabelOfAKeyKeepsItsSignOnAScreenWrittenRightToLeft() {
        let key = String(repeating: "C3", count: 29) + "A1B2C3"
        let isolated = "\u{2068}#A1B2C3\u{2069}"
        XCTAssertEqual(KhandaqNames.shownFallbackLabel(publicKey: key, role: .member, language: "ar"), "عضو " + isolated)
        XCTAssertEqual(KhandaqNames.shownFallbackLabel(publicKey: key, role: .contact, language: "fa"),
                       AppStrings.string("name_fallback_contact", language: "fa") + " " + isolated)
        XCTAssertEqual(KhandaqNames.shownFallbackLabel(publicKey: key, role: .member, language: "en"), "Member #A1B2C3")
        XCTAssertEqual(KhandaqNames.shownFallbackLabel(publicKey: key, role: .contact, language: "ru"), "Контакт #A1B2C3")
        XCTAssertEqual(KhandaqNames.fallbackLabel(publicKey: key, role: .member, language: "ar"), "عضو #A1B2C3")
        AppLanguage.set("ar")
        XCTAssertEqual(NameDisplay.member(raw: nil, publicKey: key), "عضو " + isolated)
        XCTAssertEqual(NameDisplay.contact(nickname: nil, name: nil, publicKey: key), "جهة اتصال " + isolated)
        XCTAssertEqual(AirSystemLine.shownName("", key: key), "عضو " + isolated)
        AppLanguage.set("en")
        XCTAssertEqual(NameDisplay.member(raw: nil, publicKey: key), "Member #A1B2C3")
    }

    // MARK: - Digits

    /// Every language of the set writes the digits of the table, in the app and in the push extension alike.
    func testEveryLanguageOfTheSetWritesTheDigitsOfTheTable() {
        for language in AppLanguageList.codes {
            let zero = AppLanguageList.zeroDigits[language] ?? "?"
            XCTAssertEqual(AppDigits.zero(forLanguage: language), zero, language)
            for count in [0, 7, 1234] {
                XCTAssertEqual(PushPreviewText.number(count, language: language), AppDigits.number(count, language: language),
                               "\(language) \(count)")
            }
            XCTAssertEqual(AppDigits.zero(of: AppDigits.numbersLocale(language)), zero, language)
        }
        XCTAssertEqual(AppDigits.zero(forLanguage: "xx"), "0")
    }

    // MARK: - Words on the wire

    /// A forward's line travels: a device in a language every client reads writes it in its own words; any other writes
    /// it in English, and shows it on its screen in its own (German words of its own here: they stay off the wire).
    func testAForwardLineIsWrittenInWordsEveryClientReads() throws {
        try withGermanWords {
            let amina = ForwardHeaders.Header.named(name: "Amina", group: nil)
            XCTAssertEqual(ForwardHeaders.headerLine(amina, label: "", language: "de"), ForwardHeaders.mark + "Forwarded from Amina")
            XCTAssertEqual(ForwardHeaders.headerLine(.named(name: "", group: nil), label: "", language: "de"),
                           ForwardHeaders.mark + "Forwarded")
        }
        let mark = ForwardHeaders.mark
        let amina = ForwardHeaders.Header.named(name: "Amina", group: nil)
        let nobody = ForwardHeaders.Header.named(name: "", group: "Lessons")
        for writer in ["de", "fa", "hi", "en"] {
            XCTAssertEqual(ForwardHeaders.headerLine(amina, label: "", language: writer), mark + "Forwarded from Amina", writer)
            XCTAssertEqual(ForwardHeaders.headerLine(nobody, label: "", language: writer),
                           mark + "Forwarded" + ForwardHeaders.dot + "Lessons", writer)
        }
        XCTAssertEqual(ForwardHeaders.headerLine(amina, label: "", language: "ru"), mark + "Переслано от Amina")
        XCTAssertEqual(ForwardHeaders.headerLine(amina, label: "", language: "ar"), mark + "معاد توجيهها من Amina")
        XCTAssertEqual(ForwardHeaders.headerLine(.label(group: nil), label: "Member #A1B2C3", language: "fa"),
                       mark + "Forwarded from Member #A1B2C3")
        XCTAssertEqual(AppStrings.wireLanguage("fa"), "en")
        XCTAssertEqual(AppStrings.wireLanguage("zh"), "zh")
        XCTAssertEqual(AppStrings.wireLanguages, ["en", "ru", "ar", "zh"])
    }

    /// The quote of a reply to a file says its kind in words every client reads: English from a device in any other
    /// language, one with words of its own too; and so does the quote of an album.
    func testTheQuoteOfAFileIsWrittenInWordsEveryClientReads() throws {
        try withGermanWords {
            for (name, uti, english) in [("IMG_0001.jpg", "public.jpeg", "Photo"), ("clip.mp4", "public.mpeg-4", "Video"),
                                         ("song.mp3", "public.mp3", "Audio"), ("voice_E4954286.file.m4a", nil, "Voice message")] {
                XCTAssertEqual(MessageReplyHelper.replyPreviewLabel(fileName: name, filePath: nil, uti: uti, language: "de"), english)
            }
            XCTAssertEqual(MediaAlbumActions.quote(count: 2, videos: 0, language: "de"), "Album: 2 photos")
            XCTAssertEqual(MediaAlbumActions.quote(count: 3, videos: 1, language: "de"), "Album: 2 photos, 1 video")
            // On the screen the device keeps its own words.
            XCTAssertEqual(MediaAlbum.title(count: 2, videos: 0, language: "de"), "Fotoalbum: 2 Fotos")
        }
        func quote(_ name: String, _ uti: String?, _ language: String) -> String? {
            return MessageReplyHelper.replyPreviewLabel(fileName: name, filePath: nil, uti: uti, language: language)
        }
        for writer in ["de", "fa", "ps", "hi"] {
            XCTAssertEqual(quote("IMG_0001.jpg", "public.jpeg", writer), "Photo", writer)
            XCTAssertEqual(quote("clip.mp4", "public.mpeg-4", writer), "Video", writer)
            XCTAssertEqual(quote("song.mp3", "public.mp3", writer), "Audio", writer)
            XCTAssertEqual(quote("voice_E4954286.file.m4a", nil, writer), "Voice message", writer)
            XCTAssertEqual(quote("report.pdf", "com.adobe.pdf", writer), "report.pdf", writer)
        }
        XCTAssertEqual(quote("IMG_0001.jpg", "public.jpeg", "ru"), "Фото")
        XCTAssertEqual(quote("IMG_0001.jpg", "public.jpeg", "ar"), "صورة")
        XCTAssertEqual(quote("clip.mp4", "public.mpeg-4", "zh"), "视频")
    }
}

extension XCTestCase {
    /// Runs `body` while German, a language the bundle does not hold, has words of its own for what travels in a message
    /// (AppStrings.setTable): a writer that took its own words would write these, not English.
    func withGermanWords(_ body: () throws -> Void) throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("de-\(UUID().uuidString).lproj")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let words = [
            "chat_forwarded_from_format": "Weitergeleitet von %@", "chat_forwarded_noname": "Weitergeleitet",
            "media_label_photo": "Foto", "media_label_video": "Filmchen", "media_label_audio": "Ton",
            "voice_message_label": "Sprachnachricht", "push_album_photos": "%d Fotos", "push_album_videos": "%d Filme",
            "push_album_holds_format": "%1$@ und %2$@", "push_album_title_format": "Fotoalbum: %@",
            "name_fallback_contact": "Kontakt", "name_fallback_member": "Mitglied",
        ]
        let table = words.map { "\"\($0.key)\" = \"\($0.value)\";" }.joined(separator: "\n") + "\n"
        try table.write(to: folder.appendingPathComponent("Localizable.strings"), atomically: true, encoding: .utf8)
        AppStrings.setTable(Bundle(path: folder.path), for: "de")
        defer {
            AppStrings.setTable(nil, for: "de")
            try? FileManager.default.removeItem(at: folder)
        }
        XCTAssertEqual(AppStrings.string("media_label_photo", language: "de"), "Foto", "the German words are not read")
        try body()
    }
}
