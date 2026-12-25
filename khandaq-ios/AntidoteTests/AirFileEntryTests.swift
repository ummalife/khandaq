// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import ImageIO
import MobileCoreServices
import PhotosUI
import XCTest
@testable import Antidote

/// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md): a small video the preprocessor hands over as it is, now that what it
/// hands over is cleaned: the boxes of an MP4 (its type, and 64 KB of media data) around no picture. Bytes no muxer reads
/// do not go as a video.
private func plainClipData() -> Data {
    var data = Data([0x00, 0x00, 0x00, 0x14])
    data.append(Data("ftypisom".utf8))
    data.append(Data([0x00, 0x00, 0x00, 0x00]))
    data.append(Data("isom".utf8))
    data.append(Data([0x00, 0x01, 0x00, 0x08]))
    data.append(Data("mdat".utf8))
    data.append(Data(repeating: 0x5A, count: 64 * 1024))
    return data
}

/**
 Files and voice notes in the transcript (redesign stage 3, E8) as plain values: what a file entry says
 and offers in every state of its transfer, the mark of our own file, sizes in the app's language and
 the group limit said before a file is chosen.
 */
class AirFileEntryTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private let everything: Set<AirFileAction> = [.accept, .decline, .pause, .resume, .cancel, .retry]
    private let english = Locale(identifier: "en_US")

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        use("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - A file without a name (docs/NAMES.md section 8)

    /// KHANDAQ (12.12.2026, MED-27): a file without a name, an empty one or only an extension, shows File and its size
    /// and VoiceOver says the same, ours or theirs; the row showed and said its size alone, or its type alone.
    func testAFileWithoutANameShowsAndSaysFileAndItsSize() {
        for (name, incoming) in [("", true), ("   ", false), (".pdf", true), ("...", false), ("\u{202E}.pdf", true)] {
            let row = AirFileRowView()
            row.configure(name: name, size: "41 KB", text: AirFileEntryText(), incoming: incoming, showsHead: true)
            XCTAssertEqual(row.spokenText, "File, 41 KB", name)
        }
        for name in ["report.pdf", ".tar.gz", "a."] {
            let row = AirFileRowView()
            row.configure(name: name, size: "41 KB", text: AirFileEntryText(), incoming: false, showsHead: true)
            XCTAssertEqual(row.spokenText, "\(name), 41 KB", name)
        }
    }

    /// KHANDAQ (redesign v2, C05 files): the type under a file's name and the glyph of its kind come from its name: a
    /// document, an archive, a sheet, anything else. A name without a type, or only a type, has none; a type is in
    /// Latin capitals in any language.
    func testTheTypeAndTheGlyphOfAFileComeFromItsName() {
        XCTAssertEqual(AirFileEntryText.typeText("Route.PDF"), "PDF")
        XCTAssertEqual(AirFileEntryText.typeText("photos.of.the.trip.zip"), "ZIP")
        XCTAssertEqual(AirFileEntryText.typeText(".tar.gz"), "GZ")
        use("tr")
        XCTAssertEqual(AirFileEntryText.typeText("ayarlar.ini"), "INI")
        use("en")
        for name in ["README", ".pdf", "a.", "", "notes.not a type", "archive.verylongtype"] {
            XCTAssertNil(AirFileEntryText.typeText(name), name)
        }
        XCTAssertEqual(AirFileGlyph.icon(for: "маршрут.pdf"), "file-text")
        XCTAssertEqual(AirFileGlyph.icon(for: "фото-похода.ZIP"), "file-archive")
        XCTAssertEqual(AirFileGlyph.icon(for: "снаряжение.xlsx"), "file-spreadsheet")
        XCTAssertEqual(AirFileGlyph.icon(for: "lecture.m4a"), "file")
        XCTAssertEqual(AirFileGlyph.icon(for: ""), "file")
        for name in ["file", "file-text", "file-archive", "file-spreadsheet", "pause", "play", "x", "circle-alert"] {
            XCTAssertNotNil(AirIcon.image(name), name)
        }

        let row = AirFileRowView()
        row.configure(name: "маршрут.pdf", size: "840 KB", text: AirFileEntryText(), incoming: true, showsHead: true)
        let words = row.subviews.compactMap { $0 as? UILabel }.filter { !$0.isHidden }.compactMap { $0.text }
        XCTAssertEqual(words, ["маршрут.pdf", "PDF", "840 KB"], "the name, then its type and its size as two words")
        XCTAssertEqual(row.spokenText, "маршрут.pdf, 840 KB", "VoiceOver hears the type in the name once")
    }

    // MARK: - A search of the conversation (MSG-13)

    /// KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3; Android's AirFileEntry): the name of a file a search found by it
    /// shows each place of the query in the kit's mark, ink on the tint, the name still cut in its middle and said as it
    /// was; a change of the bubble's colours keeps them. A row filled again without the search or with a query its name
    /// does not hold shows none, and the word File, which stands for a file with no name of its own, is not what a
    /// search found it by.
    func testTheNameOfAFileFoundByItShowsThePlacesOfTheQuery() throws {
        let row = AirFileRowView()
        let name = try XCTUnwrap(row.subviews.compactMap { $0 as? UILabel }.first)
        func marks() -> [NSRange] {
            var found: [NSRange] = []
            let words = name.attributedText ?? NSAttributedString()
            words.enumerateAttribute(.backgroundColor, in: NSRange(location: 0, length: words.length), options: []) { value, range, _ in
                if (value as? UIColor) == KQColor.selected {
                    found.append(range)
                }
            }
            return found
        }
        func ink(at index: Int) -> UIColor? {
            return name.attributedText?.attribute(.foregroundColor, at: index, effectiveRange: nil) as? UIColor
        }
        let file = "Route-plan_ROUTE.pdf"
        row.configure(name: file, size: "840 KB", text: AirFileEntryText(), incoming: true, showsHead: true, searched: " route ")
        XCTAssertEqual(name.text, file)
        XCTAssertEqual(marks(), [NSRange(location: 0, length: 5), NSRange(location: 11, length: 5)])
        XCTAssertEqual(ink(at: 0), KQColor.ink)
        XCTAssertEqual(ink(at: 12), KQColor.ink)
        XCTAssertEqual(ink(at: 6), AirBubbleFill.other.ink)
        XCTAssertEqual(name.lineBreakMode, .byTruncatingMiddle)
        XCTAssertEqual(row.spokenText, "\(file), 840 KB")

        row.show(on: .own)
        XCTAssertEqual(marks(), [NSRange(location: 0, length: 5), NSRange(location: 11, length: 5)], "the colours changed")
        XCTAssertEqual(ink(at: 0), KQColor.ink)
        XCTAssertEqual(ink(at: 6), AirBubbleFill.own.ink)

        for query in [nil, "coffee", "  "] as [String?] {
            row.configure(name: file, size: "840 KB", text: AirFileEntryText(), incoming: false, showsHead: true, searched: query)
            XCTAssertEqual(marks(), [], "\(query ?? "no search")")
            XCTAssertEqual(name.text, file)
        }
        row.configure(name: "...", size: "41 KB", text: AirFileEntryText(), incoming: true, showsHead: true, searched: "file")
        XCTAssertEqual(name.text, "File")
        XCTAssertEqual(marks(), [])
    }

    // MARK: - What an entry says and offers

    func testAFileForUsWaitsForAccept() {
        let text = make(.waitingConfirmation, incoming: true)
        XCTAssertEqual(text.actions, [.accept, .decline])
        XCTAssertNil(text.progress)
        // The size is on the line of the name; "Accept" says the rest.
        XCTAssertNil(text.note)
        XCTAssertFalse(text.noteIsProblem)
    }

    func testOurFileSaysWhatItWaitsFor() {
        let online = make(.waitingConfirmation, incoming: false, person: "Yusuf", online: true)
        XCTAssertEqual(online.note, "Waits for Yusuf to accept it")
        XCTAssertEqual(online.actions, [.cancel])

        let away = make(.waitingConfirmation, incoming: false, person: "Yusuf", online: false)
        XCTAssertEqual(away.note, "Goes when Yusuf is online")
        XCTAssertEqual(away.actions, [.cancel])

        // A group has no one person to wait for.
        XCTAssertNil(make(.waitingConfirmation, incoming: false, person: nil).note)

        use("ru")
        XCTAssertEqual(make(.waitingConfirmation, incoming: false, person: "Юсуф", online: false).note,
                       "Уйдёт, когда Юсуф будет в сети")
    }

    /// KHANDAQ (UX-1, NET-01): ours into a group that waits on this device for our own node says so in the words of the
    /// line under the field, as Android and the desktop say it, with no bar; nothing of our node once it is online.
    func testOurGroupFileThatWaitsForOurOwnNodeSaysSo() {
        let offline = make(.waitingConfirmation, incoming: false, ownNode: .offline)
        XCTAssertEqual(offline.note, "Waits in transit: this device has no network. It will go on its own")
        XCTAssertNil(offline.progress)
        XCTAssertEqual(offline.actions, [.cancel])
        for state in [AirNetworkState.connecting, .restricted] {
            XCTAssertEqual(make(.waitingConfirmation, incoming: false, ownNode: state).note,
                           "Waits in transit: the app is connecting. It will go on its own", "\(state)")
        }
        for state in [AirNetworkState.direct, .relay] {
            XCTAssertNil(make(.waitingConfirmation, incoming: false, ownNode: state).note, "\(state)")
        }
        // A file for us waits for Accept.
        XCTAssertNil(make(.waitingConfirmation, incoming: true, ownNode: .offline).note)

        // The lines of the field, in the languages of the app.
        let lines: [(String, String, String)] = [
            ("ru",
             "Подождёт в пути: у устройства нет сети. Уйдёт само",
             "Подождёт в пути: приложение подключается. Уйдёт само"),
            ("ar",
             "ستنتظر في الطريق: لا شبكة على هذا الجهاز. ستُرسل تلقائيًا",
             "ستنتظر في الطريق: التطبيق يتصل بالشبكة. ستُرسل تلقائيًا"),
            ("zh",
             "将在传送中等待：这台设备没有网络，之后会自动发出",
             "将在传送中等待：应用正在连接，之后会自动发出"),
        ]
        for (language, offline, connecting) in lines {
            use(language)
            XCTAssertEqual(make(.waitingConfirmation, incoming: false, ownNode: .offline).note, offline, language)
            XCTAssertEqual(make(.waitingConfirmation, incoming: false, ownNode: .connecting).note, connecting, language)
        }
    }

    func testAMovingFileShowsTheBarAndWhatIsLeft() {
        let text = make(.loading, incoming: true, bytes: 12_600_000, progress: 0.5)
        XCTAssertEqual(text.progress, 0.5)
        // The decimal mark follows the phone's region, as every number the app shows.
        XCTAssertEqual(text.note, AirByteSize.text(6_300_000) + " left")
        XCTAssertEqual(AirByteSize.text(6_300_000, locale: english), "6.3 MB")
        XCTAssertEqual(text.actions, [.pause, .cancel])

        use("ru")
        XCTAssertEqual(make(.loading, incoming: true, bytes: 12_600_000, progress: 0.5).note, "Осталось 6,3 МБ")
    }

    func testPausedFailedAndDone() {
        let paused = make(.paused, incoming: true)
        XCTAssertEqual(paused.note, "Paused")
        XCTAssertEqual(paused.actions, [.resume, .cancel])
        XCTAssertNil(paused.progress)

        let stopped = make(.cancelled, incoming: true)
        XCTAssertEqual(stopped.note, "The download stopped")
        XCTAssertTrue(stopped.noteIsProblem)
        XCTAssertEqual(stopped.actions, [.retry])

        let notSent = make(.cancelled, incoming: false)
        XCTAssertEqual(notSent.note, "Not sent")
        XCTAssertTrue(notSent.noteIsProblem)

        let done = make(.done, incoming: true)
        XCTAssertEqual(done, AirFileEntryText())
    }

    /// KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): a file of the person asked for again that they
    /// did not offer within 30 s says so, by their name, and offers Download again; nothing else changes.
    func testAFileAskedForAgainThatDidNotComeSaysSo() {
        let unanswered = make(.cancelled, incoming: true, person: "Yusuf", notSentAgain: true)
        XCTAssertEqual(unanswered.note, "Yusuf did not send it again. It may no longer be on their device.")
        XCTAssertTrue(unanswered.noteIsProblem)
        XCTAssertEqual(unanswered.actions, [.retry])
        XCTAssertEqual(make(.cancelled, incoming: true, person: "Yusuf").note, "The download stopped")
        XCTAssertEqual(make(.cancelled, incoming: false, person: "Yusuf", notSentAgain: true).note, "Not sent")
        use("ru")
        XCTAssertEqual(make(.cancelled, incoming: true, person: "Юсуф", notSentAgain: true).note,
                       "Юсуф не отправил(а) файл снова. Возможно, его уже нет на устройстве.")
        use("en")
    }

    /// KHANDAQ (0.2.57): a file the lost connection cut keeps its bar and waits; it never says failed.
    func testAFileCutByTheConnectionWaitsWithWhatHasMovedNeverFailed() {
        for incoming in [true, false] {
            let text = make(.waitingConnection, incoming: incoming, bytes: 60_000_000, progress: 0.4)
            XCTAssertEqual(text.progress, 0.4)
            XCTAssertEqual(text.note, "Waiting for the connection")
            XCTAssertFalse(text.noteIsProblem)
            XCTAssertEqual(text.actions, [.cancel], "Cancel still works")
        }
        XCTAssertEqual(make(.waitingConnection, incoming: true, progress: 1.4).progress, 1)
        XCTAssertEqual(AirFileEntryText.status(state: .waitingConnection, delivered: false, personOnline: true), .transit)
        XCTAssertEqual(AirFileEntryText.status(state: .waitingConnection, delivered: false, personOnline: false), .transit)

        use("ru")
        XCTAssertEqual(make(.waitingConnection, incoming: true, progress: 0.4).note, "Ждёт связи")
    }

    /// KHANDAQ (0.2.57): our file the connection cut, once offered again while the person is online, waits for
    /// their accept: it said "Waiting for the connection" with the person online until they took it.
    func testOurFileOfferedAgainWhileThePersonIsOnlineWaitsForTheirAccept() {
        let offeredAgain = ChatGenericFileCellModel.waitingState(cutByConnection: true, outgoing: true, offered: true)
        XCTAssertEqual(offeredAgain, .waitingConfirmation)
        XCTAssertEqual(make(offeredAgain, incoming: false, person: "Yusuf", online: true).note, "Waits for Yusuf to accept it")
        XCTAssertEqual(AirFileEntryText.status(state: offeredAgain, delivered: false, personOnline: true), .sending)

        // Not offered yet, or theirs (accepted here): it waits for the connection with its bar. Never cut: it
        // waits for the accept as before.
        let others: [(cut: Bool, outgoing: Bool, offered: Bool, state: ChatGenericFileCellModel.State)] = [
            (true, true, false, .waitingConnection),
            (true, false, true, .waitingConnection),
            (true, false, false, .waitingConnection),
            (false, true, true, .waitingConfirmation),
            (false, false, true, .waitingConfirmation),
        ]
        for other in others {
            let state = ChatGenericFileCellModel.waitingState(cutByConnection: other.cut,
                                                              outgoing: other.outgoing,
                                                              offered: other.offered)
            XCTAssertEqual(state, other.state, "\(other)")
        }
    }

    func testAnActionShowsOnlyWithItsHandle() {
        // A group gives no pause: the bar and "Cancel" stay.
        let group = make(.loading, incoming: false, bytes: 1_000_000, progress: 0.2, available: [.cancel])
        XCTAssertEqual(group.actions, [.cancel])
        XCTAssertEqual(group.progress, 0.2)

        // A file another member sends to a group arrives by itself: nothing to accept.
        XCTAssertEqual(make(.waitingConfirmation, incoming: true, available: []).actions, [])
    }

    func testTheBarStaysWithinItsTrack() {
        XCTAssertEqual(make(.loading, incoming: true, bytes: 1000, progress: 1.7).progress, 1)
        XCTAssertEqual(make(.loading, incoming: true, bytes: 1000, progress: -0.3).progress, 0)
        XCTAssertEqual(make(.loading, incoming: true, bytes: 1000, progress: .nan).progress, 0)
        XCTAssertEqual(AirFileEntryText.leftText(bytesTotal: 1000, progress: 1.7), "0 B left")
        // An unknown size says nothing rather than "0 B left".
        XCTAssertNil(AirFileEntryText.leftText(bytesTotal: 0, progress: 0.5))
    }

    func testRetrySaysWhichWayTheFileGoes() {
        XCTAssertEqual(AirFileEntryText.title(for: .retry, incoming: true), "Download again")
        XCTAssertEqual(AirFileEntryText.title(for: .retry, incoming: false), "Send again")
        XCTAssertEqual(AirFileEntryText.title(for: .accept, incoming: true), "Accept")

        use("ru")
        XCTAssertEqual(AirFileEntryText.title(for: .accept, incoming: true), "Принять")
        XCTAssertEqual(AirFileEntryText.title(for: .retry, incoming: false), "Отправить снова")
    }

    func testTheMarkOfOurFile() {
        XCTAssertEqual(AirFileEntryText.status(state: .done, delivered: true, personOnline: false), .delivered)
        XCTAssertEqual(AirFileEntryText.status(state: .done, delivered: false, personOnline: true), .sent)
        XCTAssertEqual(AirFileEntryText.status(state: .waitingConfirmation, delivered: false, personOnline: true), .sending)
        XCTAssertEqual(AirFileEntryText.status(state: .waitingConfirmation, delivered: false, personOnline: false), .transit)
        XCTAssertEqual(AirFileEntryText.status(state: .loading, delivered: false, personOnline: true), .sending)
        XCTAssertEqual(AirFileEntryText.status(state: .paused, delivered: false, personOnline: true), .sending)
        XCTAssertEqual(AirFileEntryText.status(state: .cancelled, delivered: false, personOnline: true), .failed)
    }

    // MARK: - Sizes

    func testSizesCountInThousandsAsTheFilesAppDoes() {
        XCTAssertEqual(AirByteSize.text(0, locale: english), "0 B")
        XCTAssertEqual(AirByteSize.text(-5, locale: english), "0 B")
        XCTAssertEqual(AirByteSize.text(999, locale: english), "999 B")
        XCTAssertEqual(AirByteSize.text(1000, locale: english), "1 KB")
        XCTAssertEqual(AirByteSize.text(154_300, locale: english), "154 KB")
        XCTAssertEqual(AirByteSize.text(12_600_000, locale: english), "12.6 MB")
        XCTAssertEqual(AirByteSize.text(3_000_000, locale: english), "3 MB")
        XCTAssertEqual(AirByteSize.text(1_250_000_000, locale: english), "1.25 GB")
        XCTAssertEqual(AirByteSize.text(2_000_000_000_000, locale: english), "2,000 GB")
    }

    func testASizeThatRoundsUpTakesTheNextUnit() {
        XCTAssertEqual(AirByteSize.text(999_600, locale: english), "1 MB")
        XCTAssertEqual(AirByteSize.text(999_960_000, locale: english), "1 GB")
        XCTAssertEqual(AirByteSize.text(999_400, locale: english), "999 KB")
    }

    /// DESIGN, Sizes: MB with one decimal and GB with two, as the desktop writes them (airstrings.cpp), in the language of
    /// the app. A file of 1,260,000 bytes is "1.3 MB", never "1.26 MB".
    func testMegabytesHaveOneDecimalAndGigabytesTwo() {
        XCTAssertEqual(AirByteSize.text(1_260_000, locale: english), "1.3 MB")
        XCTAssertEqual(AirByteSize.text(1_000_000, locale: english), "1 MB")
        XCTAssertEqual(AirByteSize.text(999_940_000, locale: english), "999.9 MB", "the last megabytes before a gigabyte")
        XCTAssertEqual(AirByteSize.text(1_000_000_000, locale: english), "1 GB")
        XCTAssertEqual(AirByteSize.text(1_260_000_000, locale: english), "1.26 GB")
        XCTAssertEqual(AirByteSize.text(12_340_000_000, locale: english), "12.34 GB")

        use("ru")
        let russian = Locale(identifier: "ru_RU")
        XCTAssertEqual(AirByteSize.text(1_260_000, locale: russian), "1,3 МБ")
        XCTAssertEqual(AirByteSize.text(1_260_000_000, locale: russian), "1,26 ГБ")

        use("ar")
        // The locale the app takes for Arabic on an English iPhone: Arabic-Indic digits and the Arabic decimal mark
        // (UX-1, CNT-10).
        let arabic = AppLanguage.locale(forLanguage: "ar", system: english)
        XCTAssertEqual(AirByteSize.text(1_260_000, locale: arabic), "١٫٣ م.ب")
        XCTAssertEqual(AirByteSize.text(1_260_000_000, locale: arabic), "١٫٢٦ غ.ب")
    }

    func testSizesSpeakTheAppLanguage() {
        use("ru")
        XCTAssertEqual(AirByteSize.text(12_600_000, locale: Locale(identifier: "ru_RU")), "12,6 МБ")
        XCTAssertEqual(AirByteSize.text(512, locale: Locale(identifier: "ru_RU")), "512 Б")

        use("ar")
        // Arabic-Indic digits and the Arabic decimal mark, as every number of ours in Arabic (UX-1, CNT-10).
        let arabic = AirByteSize.text(12_600_000)
        // Code point for code point: a plain search of a text that holds Arabic finds "١٢" where "12" stands.
        XCTAssertNotNil(arabic.range(of: "١٢٫٦", options: .literal), arabic)
        XCTAssertFalse(arabic.contains("MB"), arabic)
        XCTAssertNil(arabic.rangeOfCharacter(from: CharacterSet(charactersIn: "0123456789")), arabic)

        use("zh")
        XCTAssertEqual(AirByteSize.text(12_600_000, locale: Locale(identifier: "zh_CN")), "12.6 MB")
    }

    func testTheGroupLimitIsSaidBeforeAFileIsChosen() {
        // MED-16: v2 sending on, a group takes the one cap of 2 GiB, said "2 GB".
        XCTAssertEqual(AirFileLimits.groupMaxMegabytes, 2000)
        XCTAssertEqual(AirFileLimits.groupHint, "A group takes files up to 2 GB")

        use("ru")
        XCTAssertEqual(AirFileLimits.groupHint, "В группу можно отправить файл до 2 ГБ")
    }

    /// KHANDAQ (task 14): a cap is said as the other clients say it (Android OutgoingFileLimit.shownBytes, the
    /// desktop Air::shownLimitBytes), and the group cap is objcTox's.
    func testALimitInTheWordsFollowsTheCap() throws {
        XCTAssertEqual(AirFileLimits.shownBytes(200 * 1024 * 1024), 200_000_000)
        XCTAssertEqual(AirFileLimits.shownBytes(2 * 1024 * 1024 * 1024), 2_000_000_000)
        XCTAssertEqual(AirFileLimits.shownBytes(1536 * 1024 * 1024), 1_536_000_000)
        XCTAssertEqual(AirFileLimits.shownBytes(500 * 1024 * 1024), 500_000_000)
        XCTAssertEqual(AirFileLimits.shownBytes(12_345), 12_345)
        // MED-16: v2 sending on, the group cap is the one cap; with it off it was the cap of v1.
        XCTAssertEqual(AirFileLimits.groupCapBytes, 2_147_483_648)
        XCTAssertEqual(AirFileLimits.groupMaxMegabytes, 2000)
        XCTAssertEqual(LargeFileRules.groupSendCapBytes(v2Send: false), 209_715_200)

        // The cap of the core, in both places it is kept.
        let root = URL(fileURLWithPath: "\(#filePath)").deletingLastPathComponent().deletingLastPathComponent()
        for source in ["local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupFileTransfer.m",
                       "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"] {
            let text = try String(contentsOf: root.appendingPathComponent(source), encoding: .utf8)
            XCTAssertTrue(text.contains("kOCTNgcMaxFileTransferBytes = 200ULL * 1024ULL * 1024ULL;"), source)
        }
    }

    /// KHANDAQ (task 14): a file over the limit is named with its size and the limit, in the four languages; a
    /// name with "%@" in it stays a name.
    func testAFileOverTheLimitSaysItsNameItsSizeAndTheLimit() {
        // The words of the cap of v1, 200 MB, a group's while v2 sending is off; with it on, the group's say 2 GB.
        XCTAssertEqual(AirFileLimits.tooLargeText(name: nil, bytes: nil, capBytes: AirFileLimits.groupCapBytes),
                       "The file is too large: a file can be up to 2 GB.")
        let cap = LargeFileRules.groupSendCapBytes(v2Send: false)
        XCTAssertEqual(AirFileLimits.tooLargeText(name: "video.mp4", bytes: 412_300_000, capBytes: cap),
                       "\u{2068}video.mp4\u{2069} (\(AirByteSize.text(412_300_000))) is too large: a file can be up to 200 MB.")
        XCTAssertEqual(AirFileLimits.tooLargeText(name: "50%@.mov", bytes: 300_000_000, capBytes: cap),
                       "\u{2068}50%@.mov\u{2069} (300 MB) is too large: a file can be up to 200 MB.")
        XCTAssertEqual(AirFileLimits.tooLargeText(name: nil, bytes: nil, capBytes: cap),
                       "The file is too large: a file can be up to 200 MB.")

        use("ru")
        XCTAssertEqual(AirFileLimits.tooLargeText(name: "video.mp4", bytes: 412_300_000, capBytes: cap),
                       "\u{2068}video.mp4\u{2069} (\(AirByteSize.text(412_300_000))) слишком большой: можно отправить файл до \(AirByteSize.text(200_000_000)).")
        use("ar")
        XCTAssertEqual(AirFileLimits.tooLargeText(name: "video.mp4", bytes: 412_300_000, capBytes: cap),
                       "\u{2068}video.mp4\u{2069} (\(AirByteSize.text(412_300_000))) كبير جدًا: يمكن إرسال ملف حتى \(AirByteSize.text(200_000_000)).")
        use("zh")
        XCTAssertEqual(AirFileLimits.tooLargeText(name: "video.mp4", bytes: 412_300_000, capBytes: cap),
                       "\u{2068}video.mp4\u{2069}（\(AirByteSize.text(412_300_000))）太大：可发送的文件最大为 \(AirByteSize.text(200_000_000))。")
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md sections 7 and 8): an earlier Android refused a file of ours for its size:
    /// its sender is told their Khandaq's limit, 200 MiB said as "200 MB", in the four languages.
    func testTheirLimitSaysTheLimitOfAnEarlierAndroid() {
        XCTAssertEqual(AirFileLimits.theirLimitText, "Their Khandaq takes files up to 200 MB.")
        use("ru")
        XCTAssertEqual(AirFileLimits.theirLimitText, "Их Khandaq принимает файлы до \(AirByteSize.text(200_000_000)).")
        use("ar")
        XCTAssertEqual(AirFileLimits.theirLimitText, "يقبل Khandaq لديهم ملفات حتى \(AirByteSize.text(200_000_000)).")
        use("zh")
        XCTAssertEqual(AirFileLimits.theirLimitText, "对方的 Khandaq 只接收最大 \(AirByteSize.text(200_000_000)) 的文件。")
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md sections 2 and 7): a file accepted, copied or made smaller needs its size
    /// and max(5 %, 100 MB) free (vectors freeSpace: 300 MB needs 400 MB); without, the words say the room it needs and
    /// the room there is, in the four languages, the name isolated; a room not known lets it be.
    func testNoRoomSaysTheRoomAFileNeedsAndTheRoomThereIs() {
        let need: Int64 = 400_000_000
        XCTAssertEqual(LargeFileRules.freeSpaceNeeded(300_000_000), need)
        XCTAssertNil(AirFileLimits.noRoomText(name: "video.mp4", sizeBytes: 300_000_000, freeBytes: need))
        XCTAssertNil(AirFileLimits.noRoomText(name: "video.mp4", sizeBytes: 300_000_000, freeBytes: nil))
        XCTAssertEqual(AirFileLimits.noRoomText(name: "video.mp4", sizeBytes: 300_000_000, freeBytes: need - 1),
                       "Not enough space: \u{2068}video.mp4\u{2069} needs \(AirByteSize.text(need)), "
                           + "\(AirByteSize.text(need - 1)) free.")
        XCTAssertEqual(AirFileLimits.noRoomText(name: "50%@.mov", sizeBytes: 1_000, freeBytes: 0),
                       "Not enough space: \u{2068}50%@.mov\u{2069} needs \(AirByteSize.text(100_001_000)), "
                           + "\(AirByteSize.text(0)) free.")
        use("ru")
        XCTAssertEqual(AirFileLimits.noRoomText(name: "video.mp4", sizeBytes: 300_000_000, freeBytes: 1_000_000),
                       "Не хватает места: \u{2068}video.mp4\u{2069} нужно \(AirByteSize.text(need)), "
                           + "свободно \(AirByteSize.text(1_000_000)).")
        use("ar")
        XCTAssertEqual(AirFileLimits.noRoomText(name: "video.mp4", sizeBytes: 300_000_000, freeBytes: 1_000_000),
                       "لا توجد مساحة كافية: يحتاج \u{2068}video.mp4\u{2069} إلى \(AirByteSize.text(need))، "
                           + "والمتاح \(AirByteSize.text(1_000_000)).")
        use("zh")
        XCTAssertEqual(AirFileLimits.noRoomText(name: "video.mp4", sizeBytes: 300_000_000, freeBytes: 1_000_000),
                       "空间不足：\u{2068}video.mp4\u{2069} 需要 \(AirByteSize.text(need))，可用 \(AirByteSize.text(1_000_000))。")
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): a picked video without room for its copy is refused before the
    /// preview, with the room it needs; with room it is not.
    func testAPickedVideoWithoutRoomForItsCopyIsRefused() throws {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("room-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let kept = AirFileLimits.freeBytes
        defer {
            AirFileLimits.freeBytes = kept
            try? FileManager.default.removeItem(at: folder)
        }
        let video = folder.appendingPathComponent("clip.mov")
        XCTAssertTrue(FileManager.default.createFile(atPath: video.path, contents: nil))
        let handle = try FileHandle(forWritingTo: video)
        try handle.truncate(atOffset: 300_000_000)
        try handle.close()

        AirFileLimits.freeBytes = { 399_999_999 }
        let refusal = VideoSendPreprocessor.shared.refusal(forPickedVideoAt: video, name: "clip.mov")
        XCTAssertEqual(refusal, .noRoom(name: "clip.mov", bytes: 300_000_000))
        XCTAssertEqual(refusal?.errorDescription,
                       AirFileLimits.noRoomText(name: "clip.mov", sizeBytes: 300_000_000, freeBytes: 399_999_999))
        AirFileLimits.freeBytes = { 400_000_000 }
        XCTAssertNil(VideoSendPreprocessor.shared.refusal(forPickedVideoAt: video, name: "clip.mov"))
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): every tap that takes a file of a person (Accept, Download
    /// again, a voice note's play) goes through the one place that asks for its room first.
    func testEveryTapOnAPersonsFileAsksForRoomFirst() throws {
        let root = URL(fileURLWithPath: "\(#filePath)").deletingLastPathComponent().deletingLastPathComponent()
        let source = root.appendingPathComponent("Antidote/ChatPrivateController.swift")
        let text = try String(contentsOf: source, encoding: .utf8)
        XCTAssertEqual(text.components(separatedBy: "submanagerFiles.acceptFileTransfer(").count - 1, 1,
                       "a tap takes a file of theirs only through acceptIncomingFile")
        let place = try XCTUnwrap(text.range(of: "fileprivate func acceptIncomingFile("))
        let body = String(text[place.upperBound...].prefix(600))
        let check = try XCTUnwrap(body.range(of: "AirFileLimits.noRoomText("))
        let accept = try XCTUnwrap(body.range(of: "submanagerFiles.acceptFileTransfer("))
        XCTAssertLessThan(check.lowerBound, accept.lowerBound, "the room is asked for before the file is taken")
        XCTAssertEqual(text.components(separatedBy: "self?.acceptIncomingFile(message)").count - 1, 3,
                       "Accept, Download again and a voice note's play")
    }

    /// KHANDAQ (task 14, MED-14): a file over the cap of a group is refused before the core takes it, on every way it
    /// comes (a share too): named by the name it was shared under, else its own, and weighed; one at the cap is not.
    func testAFileOverTheGroupCapIsRefusedByItsName() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("cap-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        // Of that length without its bytes: sparse files.
        func file(_ name: String, bytes: Int64) throws -> String {
            let url = folder.appendingPathComponent(name)
            XCTAssertTrue(FileManager.default.createFile(atPath: url.path, contents: nil))
            let handle = try FileHandle(forWritingTo: url)
            try handle.truncate(atOffset: UInt64(bytes))
            try handle.close()
            return url.path
        }
        let cap = AirFileLimits.groupCapBytes
        let over = try file("inbox-1.zip", bytes: cap + 1)
        XCTAssertEqual(AirFileLimits.groupRefusal(forFileAt: over, name: "Archive.zip"),
                       AirFileLimits.tooLargeText(name: "Archive.zip", bytes: cap + 1, capBytes: cap))
        XCTAssertEqual(AirFileLimits.groupRefusal(forFileAt: over),
                       AirFileLimits.tooLargeText(name: "inbox-1.zip", bytes: cap + 1, capBytes: cap))
        XCTAssertNil(AirFileLimits.groupRefusal(forFileAt: try file("at-the-cap.zip", bytes: cap)), "a file at the cap refused")
        XCTAssertNil(AirFileLimits.groupRefusal(forFileAt: folder.appendingPathComponent("gone.zip").path), "a file not there")
    }

    /// KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): a file of 0 bytes is refused before the core takes it, to a
    /// person and in a group, named in words of its own and never as too large, in the four languages; a name with
    /// "%@" in it stays a name, and a file of one byte is a file as any other.
    func testAnEmptyFileIsRefusedByItsNameNeverAsTooLarge() throws {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("empty-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        func file(_ name: String, bytes: Int) throws -> String {
            let url = folder.appendingPathComponent(name)
            try Data(repeating: 0x5A, count: bytes).write(to: url)
            return url.path
        }
        let empty = try file("inbox-2.txt", bytes: 0)
        let words = "\u{2068}notes.txt\u{2069} is empty: there is nothing to send."
        XCTAssertEqual(AirFileLimits.groupRefusal(forFileAt: empty, name: "notes.txt"), words)
        XCTAssertEqual(AirFileLimits.personRefusal(forFileAt: empty, name: "notes.txt"), words)
        XCTAssertEqual(AirFileLimits.groupRefusal(forFileAt: empty),
                       "\u{2068}inbox-2.txt\u{2069} is empty: there is nothing to send.")
        XCTAssertEqual(AirFileLimits.personRefusal(forFileAt: empty, name: "50%@.txt"),
                       "\u{2068}50%@.txt\u{2069} is empty: there is nothing to send.")
        let one = try file("one.txt", bytes: 1)
        XCTAssertNil(AirFileLimits.groupRefusal(forFileAt: one), "a file of one byte refused in a group")
        XCTAssertNil(AirFileLimits.personRefusal(forFileAt: one), "a file of one byte refused to a person")

        use("ru")
        XCTAssertEqual(AirFileLimits.groupRefusal(forFileAt: empty, name: "notes.txt"),
                       "Файл \u{2068}notes.txt\u{2069} пустой: отправлять нечего.")
        use("ar")
        XCTAssertEqual(AirFileLimits.groupRefusal(forFileAt: empty, name: "notes.txt"),
                       "الملف \u{2068}notes.txt\u{2069} فارغ: لا يوجد ما يُرسل.")
        use("zh")
        XCTAssertEqual(AirFileLimits.personRefusal(forFileAt: empty, name: "notes.txt"),
                       "\u{2068}notes.txt\u{2069} 是空文件，没有可发送的内容。")
    }

    /// KHANDAQ (task 14): why a video was not sent: which one and how large, and no Retry for what a second try
    /// meets again; a library that gave nothing names what it did not give, a full device says so. MED-16: a video
    /// goes up to 2 GB and of any length, and one that is not made smaller than 200 MB still goes: neither is a
    /// refusal any more.
    func testAVideoRefusalSaysWhichVideoAndWhy() {
        let large = VideoSendError.fileTooLarge(name: "clip.mov", bytes: 2_200_000_000)
        let size = AirByteSize.text(2_200_000_000)
        XCTAssertEqual(large.errorDescription,
                       "\u{2068}clip.mov\u{2069} (\(size)) is too large: a file can be up to 2 GB.")
        XCTAssertTrue(large.isFinal)
        XCTAssertFalse(VideoSendError.noRoom(name: "Video", bytes: 300_000_000).isFinal)
        XCTAssertFalse(VideoSendError.preparationFailed.isFinal)
        XCTAssertFalse(VideoSendError.busy.isFinal)
        XCTAssertFalse(VideoSendError.isCancellation(large))

        XCTAssertEqual(VideoSendError.notTaken(names: ["a.mov", "b.jpg"]).errorDescription,
                       "Couldn't take \u{2068}a.mov\u{2069}, \u{2068}b.jpg\u{2069} from the library. If a file is in iCloud, check the connection and try again.")
        XCTAssertEqual(VideoSendError.notTaken(names: [""]).errorDescription, "Couldn't take the file")

        let full = NSError(domain: NSCocoaErrorDomain, code: NSFileWriteOutOfSpaceError)
        XCTAssertEqual(VideoSendError.picked(full, name: "clip.mov") as? VideoSendError, .noRoom(name: "clip.mov"))
        XCTAssertEqual(VideoSendError.picked(NSError(domain: NSPOSIXErrorDomain, code: Int(ENOSPC)), name: nil) as? VideoSendError,
                       .noRoom(name: nil))
        XCTAssertEqual(VideoSendError.noRoom(name: "clip.mov").errorDescription,
                       "Not enough space on this device for \u{2068}clip.mov\u{2069}.")
        let other = NSError(domain: "PHPhotosErrorDomain", code: 3164)
        XCTAssertEqual(VideoSendError.picked(other, name: "clip.mov") as? VideoSendError, .notTaken(names: ["clip.mov"]))
        XCTAssertEqual(VideoSendError.picked(large, name: "other.mov") as? VideoSendError, large)
    }

    /// KHANDAQ (task 14): one bar for the whole preparation. A later preset goes on from the share the earlier
    /// ones took; the bar started again at 0 with each.
    func testTheProgressOfAPreparationGoesOnOverItsPresets() {
        XCTAssertEqual(VideoSendPreprocessor.overallProgress(0, attempt: 0), 0)
        XCTAssertEqual(VideoSendPreprocessor.overallProgress(0.4, attempt: 0), 0.4, accuracy: 0.0001)
        XCTAssertEqual(VideoSendPreprocessor.overallProgress(0, attempt: 1), 0.5, accuracy: 0.0001)
        XCTAssertEqual(VideoSendPreprocessor.overallProgress(0.5, attempt: 1), 0.75, accuracy: 0.0001)
        XCTAssertEqual(VideoSendPreprocessor.overallProgress(0, attempt: 2), 2.0 / 3.0, accuracy: 0.0001)
        XCTAssertEqual(VideoSendPreprocessor.overallProgress(1, attempt: 3), 1, accuracy: 0.0001)
        XCTAssertEqual(VideoSendPreprocessor.overallProgress(-1, attempt: 0), 0)
        XCTAssertEqual(VideoSendPreprocessor.overallProgress(2, attempt: 0), 1)
    }

    /// KHANDAQ (task 14): what was chosen and not taken is said: the copy's refusal first, then the names the
    /// library gave nothing for; nothing when all came.
    func testWhatWasNotTakenIsSaid() {
        let none = PickedMediaLoader.Loaded(items: [], stagingError: nil)
        XCTAssertNil(none.problem)
        let missed = PickedMediaLoader.Loaded(items: [], stagingError: nil, notTaken: ["IMG_1.MOV"])
        XCTAssertEqual(missed.problem as? VideoSendError, .notTaken(names: ["IMG_1.MOV"]))
        let large = VideoSendError.fileTooLarge(name: "IMG_2.MOV", bytes: 600_000_000)
        let both = PickedMediaLoader.Loaded(items: [], stagingError: large, notTaken: ["IMG_1.MOV"])
        XCTAssertEqual(both.problem as? VideoSendError, large)
    }

    // MARK: - Automatic download on a phone (KHANDAQ, inbox #106, task 14)

    /// docs/LARGE-FILES.md section 2: the cases of a phone in the shared vectors (autoDownload), which a file of a member
    /// of a group follows (AutomationCoordinator sets the rule for the group submanager).
    func testAPhoneTakesByItselfWhatItsChoiceAllows() throws {
        var phone = 0
        for c in try phoneAutoDownloadCases() {
            phone += 1
            let takes = AirAutoDownload.phoneTakes(choice: c.choice,
                                                   onWiFi: c.onWiFi,
                                                   size: c.size,
                                                   voiceNote: c.voice,
                                                   community: c.community)
            XCTAssertEqual(takes, c.comes, c.text)
        }
        XCTAssertGreaterThanOrEqual(phone, 10)
    }

    /// KHANDAQ (MED-17, parity audit 10.12): a person's file follows the same cases as a group's (AutomationCoordinator
    /// .shouldAutoAccept asks personFileComes), its voice note known by the name its sender gives it. It kept a rule of
    /// its own, under which a voice note waited for a tap under "Wi-Fi only" off Wi-Fi, and an empty file came.
    func testAPersonsFileComesByTheRuleOfAPhone() throws {
        var person = 0
        for c in try phoneAutoDownloadCases() where !c.community {
            person += 1
            let name = c.voice ? "Voice message.file.m4a" : "trip.mov"
            XCTAssertEqual(AirAutoDownload.personFileComes(choice: c.choice, onWiFi: c.onWiFi, fileName: name, size: c.size),
                           c.comes, c.text)
        }
        XCTAssertGreaterThanOrEqual(person, 10)
        XCTAssertTrue(AirAutoDownload.personFileComes(choice: .UsingWiFi, onWiFi: false,
                                                      fileName: "note.FILE.M4A", size: 90_000))
        XCTAssertFalse(AirAutoDownload.personFileComes(choice: .UsingWiFi, onWiFi: false,
                                                       fileName: "photo.file.m4a.jpg", size: 90_000),
                       "the name decides what a voice note is, not a part of it")
    }
}

// MARK: - Fixtures

private extension AirFileEntryTests {
    struct AutoDownloadCase {
        let choice: UserDefaultsManager.AutodownloadImages
        let onWiFi: Bool
        let size: OCTToxFileSize
        let voice: Bool
        let community: Bool
        let comes: Bool
        let text: String
    }

    /// The cases of a phone in the shared vectors (tools/large-files, autoDownload).
    func phoneAutoDownloadCases() throws -> [AutoDownloadCase] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/large-files/large_file_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let cases = try XCTUnwrap(vectors["autoDownload"] as? [[String: Any]])
        return try cases.filter { ($0["device"] as? String) == "phone" }.map { c in
            let choice: UserDefaultsManager.AutodownloadImages
            switch c["choice"] as? String {
                case "never":
                    choice = .Never
                case "wifiOnly":
                    choice = .UsingWiFi
                default:
                    choice = .Always
            }
            return AutoDownloadCase(choice: choice,
                                    onWiFi: (c["onWifi"] as? Bool) ?? false,
                                    size: OCTToxFileSize(try XCTUnwrap(c["size"] as? NSNumber).uint64Value),
                                    voice: (c["voice"] as? Bool) ?? false,
                                    community: (c["community"] as? Bool) ?? false,
                                    comes: (c["expect"] as? String) == "auto",
                                    text: "\(c)")
        }
    }

    func use(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    func make(_ state: ChatGenericFileCellModel.State,
              incoming: Bool,
              bytes: Int64 = 0,
              progress: Float = 0,
              available: Set<AirFileAction>? = nil,
              person: String? = nil,
              online: Bool = true,
              ownNode: AirNetworkState? = nil,
              notSentAgain: Bool = false) -> AirFileEntryText {
        return AirFileEntryText.make(state: state,
                                     incoming: incoming,
                                     bytesTotal: bytes,
                                     progress: progress,
                                     available: available ?? everything,
                                     personName: person,
                                     personOnline: online,
                                     ownNodeWait: ownNode,
                                     notSentAgain: notSentAgain)
    }
}

/**
 A file entry for VoiceOver (stage 5): a double tap opens what is here, and a tap meant for the entry lands
 on its preview. VoiceOver asked the entry, not the cell, so it tapped the middle of the row instead, which
 at the largest text sizes fell beside the photo and opened nothing.
 */
class ChatFileEntryActivationTests: CellSnapshotTest {
    func testADoubleTapOpensThePhotoAndLandsOnItsPreview() throws {
        // Points on the screen exist only for a window of a scene, as the conversation's is.
        guard let scene = UIApplication.shared.connectedScenes.first(where: { $0 is UIWindowScene }) as? UIWindowScene else {
            throw XCTSkip("the test host has no window scene")
        }
        var opened = 0
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "north-exit.jpg", bytes: 6_000, uti: "public.jpeg")
        model.caption = "Meet here, at the north exit"
        model.openHandle = {
            opened += 1
        }
        let cell = ChatOutgoingFileCell()
        cell.setupWithTheme(theme, model: model)
        cell.setButtonImage(image)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 320, height: 800)
        window.addSubview(cell)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        layoutAsTheLogDoes(cell)

        guard let entry = cell.accessibilityElements?.first as? UIAccessibilityElement else {
            return XCTFail("the file has no spoken entry")
        }
        let preview: UIView = cell.loadingView
        let previewOnScreen = window.convert(preview.convert(preview.bounds, to: nil), to: window.screen.coordinateSpace)
        XCTAssertTrue(previewOnScreen.contains(entry.accessibilityActivationPoint),
                      "a tap on the entry lands beside the photo: \(entry.accessibilityActivationPoint) outside \(previewOnScreen)")
        XCTAssertTrue(entry.accessibilityActivate(), "a double tap on the entry does nothing")
        XCTAssertEqual(opened, 1, "the photo did not open")
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): the row of a file hugs its name up to the width of the bubble, where the name
    /// gives way in its middle; what stands lowest in it says where the time goes; a row laid out in the width it asked for
    /// is as tall as it said.
    func testTheRowOfAFileHugsItsNameAndSaysItsLowestLine() throws {
        let row = AirFileRowView()
        let names: [(String, AirFileEntryText)] = [
            ("a.txt", AirFileEntryText()),
            ("Minutes of the general meeting of the north gate residents.pdf", AirFileEntryText()),
            ("route-plan.pdf", AirFileEntryText(progress: 0.4, note: "760 KB left", noteIsProblem: false, actions: [.pause, .cancel])),
            ("route-plan.pdf", AirFileEntryText(progress: nil, note: "Not sent", noteIsProblem: true, actions: [.retry])),
            ("a.txt", AirFileEntryText(progress: nil, note: "Waits for Yusuf to come online, and then to accept it from you", noteIsProblem: false, actions: [.cancel])),
        ]
        for rightToLeft in [false, true] {
            for (name, text) in names {
                row.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
                row.configure(name: name, size: "1.26 MB", text: text, incoming: false, showsHead: true)
                let asked = row.bodySize(width: 232, meta: .zero)
                XCTAssertLessThanOrEqual(asked.size.width, 232, name)
                XCTAssertLessThanOrEqual(asked.lastLine, asked.size.width, name)
                XCTAssertEqual(row.bodySize(width: asked.size.width, meta: .zero).size.height, asked.size.height, accuracy: 0.5, name)
                row.frame = CGRect(origin: .zero, size: asked.size)
                row.layoutIfNeeded()
                let shown = row.subviews.filter { !$0.isHidden }
                XCTAssertTrue(shown.allSatisfy { $0.frame.minY >= -0.5 && $0.frame.maxY <= asked.size.height + 0.5 }, name)
                // Every part, the buttons too, stands inside the row.
                XCTAssertTrue(shown.allSatisfy { $0.frame.minX >= -4.5 && $0.frame.maxX <= asked.size.width + 4.5 }, name)
                let lowest = shown.filter { !($0 is UIControl) }.map { $0.frame.maxY }.max() ?? 0
                if text.actions.isEmpty {
                    XCTAssertEqual(lowest, asked.size.height, accuracy: 1, name)
                }
            }
        }
    }

    /// The actions that do not fit the bubble beside each other go one under the other.
    func testTheActionsOfANarrowTransferWrap() throws {
        let row = AirFileRowView()
        row.semanticContentAttribute = .forceLeftToRight
        let text = AirFileEntryText(progress: 0.4, note: "760 KB left", noteIsProblem: false, actions: [.pause, .cancel])
        row.configure(name: "", size: "", text: text, incoming: false, showsHead: false)
        let wide = row.bodySize(width: 232, meta: .zero)
        let narrow = row.bodySize(width: 60, meta: .zero)
        XCTAssertGreaterThan(narrow.size.height, wide.size.height)
        row.frame = CGRect(x: 0, y: 0, width: 60, height: narrow.size.height)
        row.layoutIfNeeded()
        let pause = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: "air.file.pause", in: row))
        let cancel = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: "air.file.cancel", in: row))
        XCTAssertGreaterThanOrEqual(cancel.frame.minY, pause.frame.maxY)
        XCTAssertEqual(cancel.frame.minX, pause.frame.minX, accuracy: 0.5)
    }

    /// KHANDAQ (redesign v2, C05 files): the row of a file as the kit draws it. The glyph stands on a plate 40 by 44; a
    /// file not here yet takes the width of its bubble; Accept is filled and Decline tinted under the name, each 44
    /// high; Pause and Cancel are glyphs at the end of the line under the bar, beside what is left; a failure says so
    /// in red after its glyph, with Download again tinted under it; at the start of the line in Arabic.
    func testTheRowOfAFileAsTheKitDrawsIt() throws {
        let width: CGFloat = 320
        for rightToLeft in [false, true] {
            let side = rightToLeft ? "right to left" : "left to right"
            let row = AirFileRowView()
            row.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
            func place(_ text: AirFileEntryText) -> CGSize {
                row.configure(name: "Route.pdf", size: "840 KB", text: text, incoming: true, showsHead: true)
                let size = row.bodySize(width: width, meta: .zero).size
                row.frame = CGRect(origin: .zero, size: size)
                row.layoutIfNeeded()
                return size
            }
            // Where a part starts on the line: from the right edge of the row in Arabic.
            func start(_ frame: CGRect) -> CGFloat {
                return rightToLeft ? row.bounds.width - frame.maxX : frame.minX
            }

            let here = place(AirFileEntryText())
            XCTAssertLessThan(here.width, width, "\(side): a file that is here hugs its name")
            let plate = try XCTUnwrap(row.subviews.first { !$0.isHidden && $0.frame.size == CGSize(width: 40, height: 44) },
                                      "\(side): no plate 40 by 44")
            XCTAssertEqual(plate.layer.cornerRadius, KQRadius.fileGlyph)
            XCTAssertEqual(start(plate.frame), 0, accuracy: 0.5, side)

            let offered = place(AirFileEntryText(progress: nil, note: nil, noteIsProblem: false, actions: [.accept, .decline]))
            XCTAssertEqual(offered.width, width, "\(side): a file offered keeps less than its bubble")
            let accept = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: "air.file.accept", in: row) as? AirFileActionButton)
            let decline = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: "air.file.decline", in: row) as? AirFileActionButton)
            XCTAssertEqual(accept.look, .filled, side)
            XCTAssertEqual(decline.look, .tinted, side)
            XCTAssertEqual(accept.frame.height, KQSize.targetIos, side)
            XCTAssertEqual(start(accept.frame), 0, accuracy: 0.5, side)
            XCTAssertEqual(start(decline.frame), start(accept.frame) + accept.frame.width + KQSpace.x8, accuracy: 0.5, side)
            XCTAssertGreaterThanOrEqual(accept.frame.minY, plate.frame.maxY, side)

            let moving = place(AirFileEntryText(progress: 0.6, note: "3.0 MB left", noteIsProblem: false, actions: [.pause, .cancel]))
            XCTAssertEqual(moving.width, width, side)
            let pause = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: "air.file.pause", in: row) as? AirFileActionButton)
            let cancel = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: "air.file.cancel", in: row) as? AirFileActionButton)
            XCTAssertEqual(pause.look, .glyph("pause"), side)
            XCTAssertEqual(cancel.look, .glyph("x"), side)
            XCTAssertEqual(pause.frame.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos), side)
            XCTAssertEqual(start(cancel.frame), width - KQSize.targetIos, accuracy: 0.5, "\(side): Cancel is not at the end")
            XCTAssertEqual(pause.frame.minY, cancel.frame.minY, accuracy: 0.5, side)
            let note = try XCTUnwrap(row.subviews.compactMap { $0 as? UILabel }.first { $0.text == "3.0 MB left" })
            XCTAssertEqual(start(note.frame), 0, accuracy: 0.5, side)
            XCTAssertEqual(note.frame.midY, pause.frame.midY, accuracy: 1, "\(side): what is left stands beside the glyphs")

            let paused = place(AirFileEntryText(progress: nil, note: "Paused", noteIsProblem: false, actions: [.resume, .cancel]))
            XCTAssertEqual(paused.width, width, side)
            let resume = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: "air.file.resume", in: row) as? AirFileActionButton)
            XCTAssertEqual(resume.look, .glyph("play"), side)

            _ = place(AirFileEntryText(progress: nil, note: "The download stopped", noteIsProblem: true, actions: [.retry]))
            let retry = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: "air.file.retry", in: row) as? AirFileActionButton)
            XCTAssertEqual(retry.look, .tinted, side)
            let failed = try XCTUnwrap(row.subviews.compactMap { $0 as? UILabel }.first { $0.text == "The download stopped" })
            XCTAssertEqual(failed.textColor, KQColor.danger, side)
            let mark = try XCTUnwrap(row.subviews.compactMap { $0 as? UIImageView }.first {
                !$0.isHidden && $0.frame.width == 16 && $0.frame.height == 16
            }, "\(side): a failure without its glyph")
            XCTAssertEqual(start(mark.frame), 0, accuracy: 0.5, side)
            XCTAssertGreaterThan(start(failed.frame), start(mark.frame), side)
            XCTAssertGreaterThanOrEqual(retry.frame.minY, failed.frame.maxY, side)
        }
    }

    /// KHANDAQ (redesign v2, C05 files; the kit's chat mockup, Android's AirFileEntry.setMetaAnchor): the time of a file
    /// ends the line of its type and size, on that line's baseline (AirBubbleBodySize.metaLine), in both directions, the
    /// line measured from the row's start; under a picture, and under a voice note or an audio file, it names no line.
    func testTheTimeOfAFileEndsTheLineOfItsTypeAndSize() throws {
        for rightToLeft in [false, true] {
            let side = rightToLeft ? "right to left" : "left to right"
            let row = AirFileRowView()
            row.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
            row.configure(name: "Route.pdf", size: "840 KB", text: AirFileEntryText(), incoming: true, showsHead: true)
            let asked = row.bodySize(width: 320, meta: CGSize(width: 40, height: 16))
            let line = try XCTUnwrap(asked.metaLine, "\(side): the row names no line for the time")
            XCTAssertEqual(line.end, asked.lastLine, accuracy: 0.5, "\(side): the line is not that of the type and size")
            row.frame = CGRect(origin: .zero, size: asked.size)
            row.layoutIfNeeded()
            let size = try XCTUnwrap(row.subviews.compactMap { $0 as? UILabel }.first { $0.text == "840 KB" })
            let end = rightToLeft ? row.bounds.width - size.frame.minX : size.frame.maxX
            XCTAssertEqual(line.end, end, accuracy: 0.5, "\(side): the line does not end where the size ends")
            let font = try XCTUnwrap(size.font)
            XCTAssertGreaterThanOrEqual(line.baseline, size.frame.minY + font.ascender - 0.5, side)
            XCTAssertLessThanOrEqual(line.baseline, size.frame.maxY, side)

            // In the body of a file entry: the row alone passes its line on; under a voice note it names none.
            let player = ChatVoiceMessageView()
            let body = AirFileBodyView(player: player, row: row)
            player.isHidden = true
            XCTAssertEqual(body.bodySize(width: 320, meta: .zero).metaLine, line, side)
            player.isHidden = false
            XCTAssertNil(body.bodySize(width: 320, meta: .zero).metaLine, "\(side): the line of a file under a voice note")

            row.configure(name: "Route.pdf", size: "840 KB", text: AirFileEntryText(), incoming: true, showsHead: false)
            XCTAssertNil(row.bodySize(width: 320, meta: .zero).metaLine, "\(side): a line under a picture")
        }
    }

    /// KHANDAQ (redesign v2, C05 voice): a voice note in two lines, as the kit draws it: the round Play and the wave,
    /// then its length with the room of the speed under the start of the wave, the last line, so the bubble's time
    /// stands at its end where it fits. It is never wider than a photo, takes a narrow bubble's width, and keeps its
    /// size while it plays.
    func testAVoiceNoteLeavesItsTimeRoomOnItsSecondLine() {
        let note = ChatVoiceMessageView()
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        let meta = CGSize(width: 60, height: 18)
        let roomy = note.bodySize(width: 288, meta: meta)
        XCTAssertEqual(roomy.size.width, 240)
        XCTAssertGreaterThan(roomy.size.height, AirPlayGlyph.side, "the length stands under the line of Play")
        XCTAssertLessThan(roomy.lastLine, roomy.size.width - meta.width, "the time has no room at the end of the length's line")
        XCTAssertGreaterThan(roomy.lastLine, AirPlayGlyph.side + KQSpace.x10, "the length's line is empty")
        XCTAssertEqual(note.bodySize(width: 150, meta: meta).size.width, 150)
        XCTAssertEqual(note.bodySize(width: 496, meta: meta).size.width, 240)
        note.showSpeed(1.5)
        XCTAssertEqual(note.bodySize(width: 288, meta: meta), roomy, "a note that plays keeps its bubble")
    }

    /// A file without a preview opens with a tap on its row once it is here (0.2.61). The row had only the
    /// buttons of the transfer, so a received file that was here opened nothing at all.
    func testATapOnTheRowOfAFileThatIsHereOpensIt() {
        var opened = 0
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done, name: "VID_20251204_233311_545.mp4",
                              bytes: 28_800_000, uti: "public.mpeg-4")
        model.openHandle = {
            opened += 1
        }
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)

        XCTAssertFalse(cell.fileRow.isHidden, "a file without a preview shows no row")
        XCTAssertTrue(cell.fileRow.isUserInteractionEnabled, "the row takes no touch")
        let taps = (cell.fileRow.gestureRecognizers ?? []).compactMap { $0 as? UITapGestureRecognizer }
        XCTAssertEqual(taps.count, 1, "the row has no tap of its own")
        XCTAssertEqual(taps.first?.isEnabled, true)

        cell.fileRowTapped()
        XCTAssertEqual(opened, 1, "a tap on the row of a file that is here opened nothing")
    }

    func testATapOnTheRowOfAFileNotHereYetOpensNothing() {
        var opened = 0
        let states: [ChatGenericFileCellModel.State] = [.waitingConfirmation, .waitingConnection, .loading, .paused, .cancelled]
        for state in states {
            let model = fileEntry(ChatIncomingFileCellModel(), state: state)
            model.openHandle = {
                opened += 1
            }
            let cell = ChatIncomingFileCell()
            cell.setupWithTheme(theme, model: model)
            cell.fileRowTapped()
        }
        XCTAssertEqual(opened, 0, "a file that is not here yet opened")
    }

    /// KHANDAQ (inbox #59, #60): Pause, Resume, Cancel and Send again under a video on its way have their tap. They
    /// are controls of their own kind (AirQuietButton), which UIKit does not keep from a tap recognizer of the row
    /// as it keeps a UIButton: the tap of the row took their touch and cancelled it in the control, so they did
    /// nothing. A touch on the rest of the row is still the row's.
    func testTheActionsUnderAFileHaveTheirTap() throws {
        let cases: [(state: ChatGenericFileCellModel.State, actions: [AirFileAction], handles: [String])] = [
            (.loading, [.pause, .cancel], ["pause", "cancel"]),
            (.paused, [.resume, .cancel], ["pause", "cancel"]),
            (.waitingConfirmation, [.cancel], ["cancel"]),
            (.cancelled, [.retry], ["retry"]),
        ]
        for entry in cases {
            var performed: [String] = []
            let model = fileEntry(ChatOutgoingFileCellModel(), state: entry.state, name: "clip.mp4", bytes: 28_800_000,
                                  uti: "public.mpeg-4")
            model.previewSize = CGSize(width: 1280, height: 720)
            model.cancelHandle = {
                performed.append("cancel")
            }
            model.pauseOrResumeHandle = {
                performed.append("pause")
            }
            model.retryHandle = {
                performed.append("retry")
            }
            let cell = ChatOutgoingFileCell()
            cell.setupWithTheme(theme, model: model)
            layoutAsTheLogDoes(cell)
            XCTAssertFalse(cell.fileRow.isHidden, "\(entry.state): the video shows no transfer under it")

            let rowTap = try XCTUnwrap((cell.fileRow.gestureRecognizers ?? []).compactMap { $0 as? UITapGestureRecognizer }.first,
                                       "\(entry.state): the row has no tap of its own")
            for action in entry.actions {
                let identifier = "air.file.\(AirFileRowView.identifier(for: action))"
                let control = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: identifier, in: cell.fileRow),
                                            "\(entry.state): no \(identifier)")
                for touched in [control] + control.subviews {
                    XCTAssertEqual(rowTap.delegate?.gestureRecognizer?(rowTap, shouldReceive: TouchOnView(touched)), false,
                                   "\(entry.state): the tap of the row takes the touch of \(identifier)")
                }
                control.sendActions(for: .touchUpInside)
            }
            XCTAssertEqual(performed, entry.handles, "\(entry.state): the actions did not reach the transfer")
            XCTAssertNotEqual(rowTap.delegate?.gestureRecognizer?(rowTap, shouldReceive: TouchOnView(cell.fileRow)), false,
                              "\(entry.state): the row takes no touch of its own")
        }
    }

    /// KHANDAQ (inbox #65, 29.11): Accept of a file that waits for us has its tap, alone as under a file of Khandaq
    /// Community that waits to be taken (KhandaqCommunity.shapeEntry gives it no other handle), and beside Decline.
    /// The report: a file of an author not confirmed was not taken by Accept; the tap of the row took its touch, as it
    /// took those of #59 and #60.
    func testAcceptOfAFileThatWaitsHasItsTap() throws {
        for withDecline in [false, true] {
            var performed: [String] = []
            let model = fileEntry(ChatIncomingFileCellModel(), state: .waitingConfirmation, name: "photo.jpg", bytes: 10_240,
                                  uti: "public.jpeg")
            model.startLoadingHandle = {
                performed.append("accept")
            }
            model.cancelHandle = nil
            if withDecline {
                model.cancelHandle = {
                    performed.append("decline")
                }
            }
            model.pauseOrResumeHandle = nil
            model.retryHandle = nil
            model.openHandle = nil
            let cell = ChatIncomingFileCell()
            cell.setupWithTheme(theme, model: model)
            layoutAsTheLogDoes(cell)
            let shape = withDecline ? "with Decline" : "alone"
            XCTAssertFalse(cell.fileRow.isHidden, "\(shape): the file shows no row")

            let rowTap = try XCTUnwrap((cell.fileRow.gestureRecognizers ?? []).compactMap { $0 as? UITapGestureRecognizer }.first,
                                       "\(shape): the row has no tap of its own")
            let actions: [AirFileAction] = withDecline ? [.accept, .decline] : [.accept]
            for action in actions {
                let identifier = "air.file.\(AirFileRowView.identifier(for: action))"
                let control = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: identifier, in: cell.fileRow),
                                            "\(shape): no \(identifier)")
                for touched in [control] + control.subviews {
                    XCTAssertEqual(rowTap.delegate?.gestureRecognizer?(rowTap, shouldReceive: TouchOnView(touched)), false,
                                   "\(shape): the tap of the row takes the touch of \(identifier)")
                }
                control.sendActions(for: .touchUpInside)
            }
            if !withDecline {
                XCTAssertNil(ChatFileEntryActivationTests.control(identifiedBy: "air.file.decline", in: cell.fileRow),
                             "alone: Decline is offered without a way to decline")
            }
            XCTAssertEqual(performed, withDecline ? ["accept", "decline"] : ["accept"], "\(shape): the file is not taken")
        }
    }

    /// KHANDAQ (02.12.2026, inbox #106): a file of Khandaq Community that is here already says Show, which has its tap
    /// and shows it; Accept, which told of a file still to come, is gone. A screen reader hears the name, the size and
    /// that the file waits for the tap; the size stays on the screen.
    func testShowOfAFileOfTheCommunityThatIsHereHasItsTapAndIsHeardWaiting() throws {
        var shown = 0
        let model = fileEntry(ChatIncomingFileCellModel(), state: .waitingConfirmation, name: "photo.jpg",
                              bytes: 10_240, uti: "public.jpeg")
        KhandaqCommunity.shapeEntry(model, hold: .held) {
            shown += 1
        }
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)

        XCTAssertNil(ChatFileEntryActivationTests.control(identifiedBy: "air.file.accept", in: cell.fileRow),
                     "a file here already offers Accept")
        let show = try XCTUnwrap(ChatFileEntryActivationTests.control(identifiedBy: "air.file.show", in: cell.fileRow),
                                 "the file offers no Show")
        XCTAssertEqual(show.accessibilityLabel, String(localized: "air_file_show"))
        let taps = (cell.fileRow.gestureRecognizers ?? []).compactMap { $0 as? UITapGestureRecognizer }
        let rowTap = try XCTUnwrap(taps.first)
        XCTAssertEqual(rowTap.delegate?.gestureRecognizer?(rowTap, shouldReceive: TouchOnView(show)), false,
                       "the tap of the row takes the touch of Show")

        let heard = [model.fileName, model.fileSize, String(localized: "air_file_waits_tap")].compactMap { $0 }
        XCTAssertEqual(cell.fileRow.spokenText, heard.joined(separator: ", "))
        let entry = try XCTUnwrap(cell.accessibilityElements?.first as? UIAccessibilityElement)
        XCTAssertTrue((entry.accessibilityValue ?? "").hasSuffix(heard.joined(separator: ", ")),
                      "the entry says: \(entry.accessibilityValue ?? "")")

        show.sendActions(for: .touchUpInside)
        XCTAssertEqual(shown, 1, "Show did not show the file")
    }

    private static func control(identifiedBy identifier: String, in view: UIView) -> UIControl? {
        for subview in view.subviews {
            if let found = subview as? UIControl, found.accessibilityIdentifier == identifier {
                return found
            }
            if let found = control(identifiedBy: identifier, in: subview) {
                return found
            }
        }
        return nil
    }
}

/// A touch on the given view, to ask the delegate of a recognizer whether the recognizer takes it.
private final class TouchOnView: UITouch {
    private let touched: UIView

    init(_ touched: UIView) {
        self.touched = touched
        super.init()
    }

    override var view: UIView? {
        return touched
    }
}

/**
 The preview of a photo of any size (0.2.61): its size as it is seen, turned by its EXIF orientation, and a
 picture read down to the side of the preview, so a large photo shows as a photo instead of a file row.
 The preview of a video keeps its length: a video bound again from the cache lost it from its corner.
 */
class ChatFileMediaLoaderTests: XCTestCase {
    private var directory: URL!

    override func setUpWithError() throws {
        try super.setUpWithError()
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: directory)
        try super.tearDownWithError()
    }

    /// A JPEG of `width` by `height` stored pixels with the EXIF `orientation`.
    private func jpeg(width: Int, height: Int, orientation: Int) throws -> String {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let size = CGSize(width: width, height: height)
        let picture = UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor.darkGray.setFill()
            context.fill(CGRect(origin: .zero, size: size))
        }
        let url = directory.appendingPathComponent("photo-\(width)x\(height)-\(orientation).jpg")
        guard let cgImage = picture.cgImage,
              let destination = CGImageDestinationCreateWithURL(url as CFURL, "public.jpeg" as CFString, 1, nil) else {
            throw XCTSkip("ImageIO cannot write a JPEG here")
        }
        CGImageDestinationAddImage(destination, cgImage, [kCGImagePropertyOrientation: orientation] as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination), "the JPEG was not written")
        return url.path
    }

    func testAPhotoTurnedByItsOrientationIsAsTallAsItIsShown() throws {
        XCTAssertEqual(ChatFileMediaLoader.imagePixelSize(at: try jpeg(width: 400, height: 300, orientation: 1)),
                       CGSize(width: 400, height: 300))
        XCTAssertEqual(ChatFileMediaLoader.imagePixelSize(at: try jpeg(width: 400, height: 300, orientation: 6)),
                       CGSize(width: 300, height: 400), "a portrait taken on its side is measured on its side")
    }

    func testALargePhotoIsReadDownToThePreviewSideAndTurned() throws {
        let path = try jpeg(width: 2000, height: 1500, orientation: 6)
        guard let preview = ChatFileMediaLoader.downsampledImage(at: path, maxPixelSide: 540) else {
            return XCTFail("a large photo has no preview")
        }
        XCTAssertEqual(preview.size, CGSize(width: 405, height: 540), "the preview is not read down or not turned")
    }

    func testAFileThatIsNoPhotoHasNoSizeAndNoPreview() throws {
        let url = directory.appendingPathComponent("notes.txt")
        try Data("not a picture".utf8).write(to: url)
        XCTAssertNil(ChatFileMediaLoader.imagePixelSize(at: url.path))
        XCTAssertNil(ChatFileMediaLoader.downsampledImage(at: url.path, maxPixelSide: 540))
    }

    /// An H.264 video of `seconds`, ten frames a second, each a shade of its own: black first, then lighter.
    private func video(seconds: Int) throws -> String {
        return try video(seconds: seconds, named: "clip.mp4", width: 128, height: 96) { pixels, frame in
            if let base = CVPixelBufferGetBaseAddress(pixels) {
                memset(base, Int32(frame * 8 % 256), CVPixelBufferGetDataSize(pixels))
            }
        }
    }

    /// KHANDAQ (35b): an H.264 video of `seconds`, ten frames a second, each the picture `frame` draws for its number.
    private func video(seconds: Int, named name: String, frame: (Int) -> CGImage) throws -> String {
        let width = ChatFileMediaLoaderTests.frameWidth
        let height = ChatFileMediaLoaderTests.frameHeight
        return try video(seconds: seconds, named: name, width: width, height: height) { pixels, index in
            let canvas = CGContext(data: CVPixelBufferGetBaseAddress(pixels), width: width, height: height,
                                   bitsPerComponent: 8, bytesPerRow: CVPixelBufferGetBytesPerRow(pixels),
                                   space: CGColorSpaceCreateDeviceRGB(),
                                   bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)
            canvas?.draw(frame(index), in: CGRect(x: 0, y: 0, width: width, height: height))
        }
    }

    /// An H.264 video of `seconds` and `width` by `height` pixels, ten frames a second, each painted by `paint` into its
    /// BGRA buffer, locked, with the number of the frame.
    private func video(seconds: Int, named name: String, width: Int, height: Int,
                       paint: (CVPixelBuffer, Int) -> Void) throws -> String {
        let url = directory.appendingPathComponent(name)
        let fps: Int32 = 10
        let writer = try AVAssetWriter(outputURL: url, fileType: AVFileType.mp4)
        let input = AVAssetWriterInput(mediaType: AVMediaType.video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
        ])
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
        ])
        writer.add(input)
        XCTAssertTrue(writer.startWriting(), "the writer did not start: \(String(describing: writer.error))")
        writer.startSession(atSourceTime: kCMTimeZero)
        for frame in 0..<(seconds * Int(fps)) {
            while !input.isReadyForMoreMediaData {
                Thread.sleep(forTimeInterval: 0.01)
            }
            var buffer: CVPixelBuffer?
            guard let pool = adaptor.pixelBufferPool,
                  CVPixelBufferPoolCreatePixelBuffer(nil, pool, &buffer) == kCVReturnSuccess,
                  let pixels = buffer else {
                XCTFail("no pixel buffer for frame \(frame)")
                break
            }
            CVPixelBufferLockBaseAddress(pixels, [])
            paint(pixels, frame)
            CVPixelBufferUnlockBaseAddress(pixels, [])
            XCTAssertTrue(adaptor.append(pixels, withPresentationTime: CMTimeMake(Int64(frame), fps)))
        }
        input.markAsFinished()
        writer.endSession(atSourceTime: CMTimeMake(Int64(seconds) * Int64(fps), fps))
        let written = expectation(description: "the video is written")
        writer.finishWriting {
            written.fulfill()
        }
        wait(for: [written], timeout: 20)
        XCTAssertEqual(writer.status, .completed, "\(String(describing: writer.error))")
        return url.path
    }

    /// The preview of `path` as loadPreview gives it.
    private func preview(of path: String) -> ChatFileMediaLoader.Preview? {
        var result: ChatFileMediaLoader.Preview?
        let loaded = expectation(description: "the preview of \(path)")
        ChatFileMediaLoader.loadPreview(at: path) { preview in
            result = preview
            loaded.fulfill()
        }
        wait(for: [loaded], timeout: 20)
        return result
    }

    func testAVideoBoundAgainFromTheCacheKeepsItsLength() throws {
        let path = try video(seconds: 3)

        let first = preview(of: path)
        XCTAssertNotNil(first, "the video has no preview")
        XCTAssertEqual(first?.durationText, String(timeInterval: 3))

        // A row bound again (a reaction, a message coming in, a scroll back) reads the cache.
        XCTAssertEqual(ChatFileMediaLoader.cachedPreview(for: path)?.durationText, String(timeInterval: 3),
                       "the cached preview of a video has lost its length")
        XCTAssertEqual(preview(of: path)?.durationText, String(timeInterval: 3),
                       "a preview loaded again from the cache has lost its length")
    }

    /// KHANDAQ (UX-1, CNT-10): the cache keeps the length, not its words, so a switch of the language while the app runs
    /// reaches a video bound again from it: its length in the digits of the language of now.
    func testAVideoFromTheCacheSaysItsLengthInTheLanguageOfNow() throws {
        let savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        let savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        defer {
            UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
            UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
            AppLanguage.applyAtLaunch()
        }
        AppLanguage.set("en")
        let path = try video(seconds: 3)
        XCTAssertEqual(preview(of: path)?.durationText, "00:03")
        AppLanguage.set("ar")
        XCTAssertEqual(ChatFileMediaLoader.cachedPreview(for: path)?.durationText, "٠٠:٠٣")
        AppLanguage.set("en")
        XCTAssertEqual(ChatFileMediaLoader.cachedPreview(for: path)?.durationText, "00:03")
    }

    // MARK: KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the picture of a video, past a frame of nearly one colour.

    /// The frames below, as the generator reads them: no side over 360.
    fileprivate static let frameWidth = 360
    fileprivate static let frameHeight = 416

    /// A frame drawn by `draw` on a canvas whose y counts from the bottom.
    private static func frame(_ draw: (CGContext) -> Void) throws -> CGImage {
        let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let canvas = try XCTUnwrap(CGContext(data: nil, width: frameWidth, height: frameHeight, bitsPerComponent: 8,
                                             bytesPerRow: 0, space: space,
                                             bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
        draw(canvas)
        return try XCTUnwrap(canvas.makeImage())
    }

    private static func fill(_ canvas: CGContext, _ red: Int, _ green: Int, _ blue: Int, _ area: CGRect) {
        canvas.setFillColor(red: CGFloat(red) / 255, green: CGFloat(green) / 255, blue: CGFloat(blue) / 255, alpha: 1)
        canvas.fill(area)
    }

    /// A screen recording that opens on a page still loading, as the owner's video of 22.12.2026 did: the light ground of
    /// the page, two grey lines where its text will stand, its scroll bar with the thumb along the right edge.
    static func loadingPage() throws -> CGImage {
        return try frame { canvas in
            let width = CGFloat(frameWidth)
            let height = CGFloat(frameHeight)
            fill(canvas, 244, 244, 246, CGRect(x: 0, y: 0, width: width, height: height))
            fill(canvas, 236, 236, 238, CGRect(x: 24, y: height - 52, width: 220, height: 12))
            fill(canvas, 236, 236, 238, CGRect(x: 24, y: height - 76, width: 160, height: 12))
            fill(canvas, 232, 232, 232, CGRect(x: width - 5, y: 0, width: 5, height: height))
            fill(canvas, 206, 206, 206, CGRect(x: width - 5, y: height - 80, width: 5, height: 56))
        }
    }

    /// A street at night: a dark sky over dark ground, three houses with lit windows, the moon and a lamp.
    static func streetAtNight() throws -> CGImage {
        return try frame { canvas in
            let width = CGFloat(frameWidth)
            let height = CGFloat(frameHeight)
            let ground: CGFloat = 116
            fill(canvas, 14, 16, 28, CGRect(x: 0, y: 0, width: width, height: height))
            fill(canvas, 30, 27, 24, CGRect(x: 0, y: 0, width: width, height: ground))
            for (left, side, tall) in [(20, 90, 170), (130, 100, 220), (250, 90, 150)] {
                fill(canvas, 36, 36, 44, CGRect(x: left, y: Int(ground), width: side, height: tall))
                for row in stride(from: Int(ground) + 20, to: Int(ground) + tall - 14, by: 28) {
                    for column in stride(from: left + 12, to: left + side - 14, by: 24) where (column * 7 + row * 3) % 5 != 0 {
                        fill(canvas, 240, 200, 120, CGRect(x: column, y: row, width: 10, height: 14))
                    }
                }
            }
            canvas.setFillColor(red: 226 / 255, green: 226 / 255, blue: 212 / 255, alpha: 1)
            canvas.fillEllipse(in: CGRect(x: 282, y: height - 78, width: 36, height: 36))
            fill(canvas, 80, 80, 80, CGRect(x: 118, y: ground, width: 4, height: 70))
            canvas.setFillColor(red: 1, green: 236 / 255, blue: 170 / 255, alpha: 1)
            canvas.fillEllipse(in: CGRect(x: 113, y: ground + 63, width: 14, height: 14))
        }
    }

    /// An even sky with nothing in it, its blue a little deeper at the top than at the horizon.
    static func evenSky() throws -> CGImage {
        return try frame { canvas in
            let top: [CGFloat] = [110, 160, 220]
            let horizon: [CGFloat] = [160, 196, 234]
            for row in 0..<frameHeight {
                // Row 0 is the horizon: the canvas counts from the bottom.
                let share = CGFloat(row) / CGFloat(frameHeight - 1)
                canvas.setFillColor(red: (horizon[0] + (top[0] - horizon[0]) * share) / 255,
                                    green: (horizon[1] + (top[1] - horizon[1]) * share) / 255,
                                    blue: (horizon[2] + (top[2] - horizon[2]) * share) / 255, alpha: 1)
                canvas.fill(CGRect(x: 0, y: row, width: frameWidth, height: 1))
            }
        }
    }

    /// The mean brightness of a picture, 0 to 255.
    private func meanBrightness(of picture: CGImage) throws -> Double {
        var pixels = [UInt8](repeating: 0, count: 8 * 8 * 4)
        let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let drawn: Bool = pixels.withUnsafeMutableBytes { buffer in
            guard let canvas = CGContext(data: buffer.baseAddress, width: 8, height: 8, bitsPerComponent: 8,
                                         bytesPerRow: 32, space: space, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else {
                return false
            }
            canvas.interpolationQuality = .medium
            canvas.draw(picture, in: CGRect(x: 0, y: 0, width: 8, height: 8))
            return true
        }
        XCTAssertTrue(drawn, "the picture is not drawn")
        let values = stride(from: 0, to: pixels.count, by: 4).map {
            0.299 * Double(pixels[$0]) + 0.587 * Double(pixels[$0 + 1]) + 0.114 * Double(pixels[$0 + 2])
        }
        return values.reduce(0, +) / Double(values.count)
    }

    /// The rule of section 11.1 in numbers: a frame is blank when the spread of its brightness is under 6 of 255. The
    /// opening of the owner's video, a page still loading, is far under it; a street at night is far over it, dark as it
    /// is; so is an even sky, whose blue deepens from the horizon up.
    func testAFrameOfNearlyOneColourIsBlankAndADarkOrAnEvenPictureIsNot() throws {
        XCTAssertEqual(ChatFileMediaLoader.blankSpread, 6)
        XCTAssertEqual(ChatFileMediaLoader.blankSampleSide, 32)
        let page = try ChatFileMediaLoaderTests.loadingPage()
        let night = try ChatFileMediaLoaderTests.streetAtNight()
        let sky = try ChatFileMediaLoaderTests.evenSky()
        let pageSpread = try XCTUnwrap(ChatFileMediaLoader.brightnessSpread(of: page))
        let nightSpread = try XCTUnwrap(ChatFileMediaLoader.brightnessSpread(of: night))
        let skySpread = try XCTUnwrap(ChatFileMediaLoader.brightnessSpread(of: sky))
        XCTAssertLessThan(pageSpread, 3, "a page still loading")
        XCTAssertGreaterThan(nightSpread, 18, "a street at night")
        XCTAssertGreaterThan(skySpread, 9, "an even sky")
        XCTAssertTrue(ChatFileMediaLoader.isBlank(page), "a page still loading: \(pageSpread)")
        XCTAssertFalse(ChatFileMediaLoader.isBlank(night), "a street at night: \(nightSpread)")
        XCTAssertFalse(ChatFileMediaLoader.isBlank(sky), "an even sky: \(skySpread)")
    }

    /// Where the picture of a video is looked for: its first frame, the frame at 1 s, and its middle once it is over 2 s.
    func testThePictureOfAVideoIsLookedForAtItsStartAtOneSecondAndInItsMiddle() {
        XCTAssertEqual(ChatFileMediaLoader.frameTimes(seconds: nil), [0, 1])
        XCTAssertEqual(ChatFileMediaLoader.frameTimes(seconds: 0.8), [0, 1])
        XCTAssertEqual(ChatFileMediaLoader.frameTimes(seconds: 2), [0, 1])
        XCTAssertEqual(ChatFileMediaLoader.frameTimes(seconds: 12), [0, 1, 6])
    }

    /// A video that opens on a page still loading, as the owner's did, shows the picture it comes to; it stood in the log
    /// as a grey box.
    func testAVideoThatOpensOnAPageStillLoadingShowsThePictureItComesTo() throws {
        let page = try ChatFileMediaLoaderTests.loadingPage()
        let night = try ChatFileMediaLoaderTests.streetAtNight()
        // The page for its first second and a half, the street to the end of its 4 s.
        let path = try video(seconds: 4, named: "recording.mp4") { $0 < 15 ? page : night }

        let shown = try XCTUnwrap(preview(of: path), "the video has no picture")
        let picture = try XCTUnwrap(shown.image.cgImage)
        XCTAssertFalse(ChatFileMediaLoader.isBlank(picture), "the video shows the page it opens on")
        XCTAssertLessThan(try meanBrightness(of: picture), 120, "the picture is not the street at night")
        XCTAssertEqual(shown.durationText, String(timeInterval: 4))
    }

    /// A video of nearly one colour at each place looked at shows its first frame, as before: its picture is that colour.
    func testAVideoOfOneColourShowsItsFirstFrame() throws {
        let path = try video(seconds: 3)
        let picture = try XCTUnwrap(preview(of: path)?.image.cgImage, "the video has no picture")
        // Black at 0 s, a grey of 80 at 1 s, of 120 in its middle.
        XCTAssertLessThan(try meanBrightness(of: picture), 40, "not its first frame")
    }

    /// A video no frame of which is read has no picture: its box shows the plate of a video with Play.
    func testAVideoNoFrameOfWhichIsReadHasNoPicture() throws {
        let url = directory.appendingPathComponent("no-picture.mp4")
        try plainClipData().write(to: url)
        XCTAssertNil(preview(of: url.path))
    }
}

/// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): the box of a photo or a video of theirs in the log. Its one mark in
/// the middle says where the bytes are: what it is while it waits for a tap, the ring of the share that came while it
/// comes, Download again once it stopped; Play on a video that is here, over its frame or on its plate. A tap on it
/// starts the file, goes on with it or asks for it again, and never pauses, cancels or declines it; a video asked for so,
/// or by the actions of its row, is one a screen reader hears of once it is here (TheirVideosAskedFor).
final class TheirMediaBoxTests: XCTestCase {
    private var calls: [String] = []

    /// A photo or a video of theirs in `state`, as a chat fills it, each handle keeping its call.
    private func theirs(_ kind: LargeFileRules.TheirFileKind, _ state: ChatGenericFileCellModel.State,
                        progress: Float = 0, retry: Bool = true) -> ChatIncomingFileCellModel {
        let model = ChatIncomingFileCellModel()
        model.state = state
        model.fileName = kind == .video ? "lesson.mp4" : "summit.jpg"
        model.fileSizeBytes = 48_000_000
        model.fileSize = AirByteSize.text(48_000_000, locale: Locale(identifier: "en_US"))
        model.timeText = "9:41"
        model.transferProgress = progress
        if state == .done {
            model.previewSize = CGSize(width: 1280, height: 720)
        }
        else {
            model.placeholder = kind
            model.previewSize = LargeFileRules.boxBeforeShape(of: kind)
            if kind == .video {
                model.askedForHandle = { [unowned self] in
                    self.calls.append("asked for")
                }
            }
        }
        model.startLoadingHandle = { [unowned self] in
            self.calls.append("accept")
        }
        model.cancelHandle = { [unowned self] in
            self.calls.append("cancel")
        }
        model.pauseOrResumeHandle = { [unowned self] in
            self.calls.append("pause or resume")
        }
        if retry {
            model.retryHandle = { [unowned self] in
                self.calls.append("again")
            }
        }
        model.openHandle = { [unowned self] in
            self.calls.append("open")
        }
        return model
    }

    private func cell(showing model: ChatGenericFileCellModel) -> ChatIncomingFileCell {
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(ThemeAppearance.resolvedTheme(), model: model)
        cell.frame = CGRect(x: 0, y: 0, width: 320, height: 400)
        cell.layoutIfNeeded()
        return cell
    }

    func testTheMarkOfTheBoxSaysWhereItsBytesAreAndItsTapNeverStopsThem() {
        let play = ChatGenericFileCell.playSymbol
        let cases: [(kind: LargeFileRules.TheirFileKind, state: ChatGenericFileCellModel.State, progress: Float,
                     retry: Bool, symbol: String?, ring: Float?, tap: [String])] = [
            (.video, .waitingConfirmation, 0, true, play, nil, ["asked for", "accept"]),
            (.video, .loading, 0.43, true, nil, 0.43, ["asked for"]),
            (.video, .waitingConnection, 0.25, true, nil, 0.25, ["asked for"]),
            (.video, .paused, 0.6, true, play, nil, ["asked for", "pause or resume"]),
            (.video, .cancelled, 0, true, "arrow.down", nil, ["asked for", "again"]),
            (.video, .cancelled, 0, false, play, nil, []),
            (.photo, .waitingConfirmation, 0, true, "photo", nil, ["accept"]),
            (.photo, .loading, 0.43, true, nil, 0.43, []),
            (.photo, .paused, 0.6, true, "photo", nil, ["pause or resume"]),
            (.photo, .cancelled, 0, true, "arrow.down", nil, ["again"]),
        ]
        for entry in cases {
            calls = []
            let shown = cell(showing: theirs(entry.kind, entry.state, progress: entry.progress, retry: entry.retry))
            let what = "\(entry.kind) \(entry.state)\(entry.retry ? "" : " for good")"
            XCTAssertEqual(shown.boxMarkShown.symbol, entry.symbol, what)
            XCTAssertEqual(shown.boxMarkShown.ring, entry.ring, what)
            shown.loadingViewPressed()
            XCTAssertEqual(calls, entry.tap, what)
        }
    }

    /// The actions of the row, which a screen reader offers too, ask for a video as its box does when they start it, go on
    /// with it or ask for it again; Pause, Cancel and Decline do not.
    func testTheActionsOfTheRowAskForAVideoAsItsBoxDoes() {
        let cases: [(state: ChatGenericFileCellModel.State, action: AirFileAction, calls: [String])] = [
            (.waitingConfirmation, .accept, ["asked for", "accept"]),
            (.waitingConfirmation, .decline, ["cancel"]),
            (.loading, .pause, ["pause or resume"]),
            (.loading, .cancel, ["cancel"]),
            (.paused, .resume, ["asked for", "pause or resume"]),
            (.cancelled, .retry, ["asked for", "again"]),
        ]
        for entry in cases {
            calls = []
            cell(showing: theirs(.video, entry.state)).performTransferAction(entry.action)
            XCTAssertEqual(calls, entry.calls, "\(entry.state) \(entry.action)")
        }
        calls = []
        cell(showing: theirs(.photo, .waitingConfirmation)).performTransferAction(.accept)
        XCTAssertEqual(calls, ["accept"], "a photo is not a video asked for")
    }

    /// The ring follows the share that came.
    func testTheRingOfAVideoOnItsWayFollowsItsBar() {
        let shown = cell(showing: theirs(.video, .loading))
        let progress = MockedChatProgressProtocol()
        shown.progressObject = progress
        progress.updateProgress?(0.7)
        XCTAssertEqual(shown.boxMarkShown.ring, 0.7)
    }

    /// A video that is here: Play on its plate as soon as the chat knows it is a video, and over its frame once that is
    /// read; a tap opens the viewer. A photo drawn after it in the same cell keeps none of its Play.
    func testAVideoThatIsHereHasPlayAndATapOpensIt() {
        calls = []
        let video = cell(showing: theirs(.video, .done))
        XCTAssertNil(video.boxMarkShown.symbol, "Play before the chat said it is a video")
        video.setVideoPlayOverlay()
        XCTAssertEqual(video.boxMarkShown.symbol, ChatGenericFileCell.playSymbol, "no Play on the plate of a video")
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let frame = UIGraphicsImageRenderer(size: CGSize(width: 64, height: 36), format: format).image { context in
            UIColor(white: 0.96, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 64, height: 36))
        }
        video.setButtonImage(frame)
        video.setVideoPlayOverlay()
        XCTAssertEqual(video.boxMarkShown.symbol, ChatGenericFileCell.playSymbol, "no Play over the frame of a video")
        XCTAssertNil(video.boxMarkShown.ring)
        video.loadingViewPressed()
        XCTAssertEqual(calls, ["open"])

        video.setupWithTheme(ThemeAppearance.resolvedTheme(), model: theirs(.photo, .done))
        XCTAssertNil(video.boxMarkShown.symbol, "a photo drawn in the cell of a video kept its Play")
        XCTAssertNil(video.boxMarkShown.ring)
    }
}

/**
 The banner of a video being prepared (large media): it stays up until its job ends, with the progress,
 and the end of an older job leaves the banner of a newer one alone. It used to take itself down the
 moment it came up, so a long preparation looked like nothing was happening.
 */
class VideoSendBannerTests: XCTestCase {
    func testTheBannerStaysUpUntilItsOwnJobEnds() {
        let host = UIViewController()
        host.loadViewIfNeeded()
        let overlay = VideoSendProgressOverlay.shared
        defer {
            overlay.hide()
            drainMainQueue()
        }

        let first = overlay.show(on: host, message: "Preparing video...")
        // Twice: a hide() queued from inside show() would run after a single drain.
        drainMainQueue()
        drainMainQueue()
        XCTAssertEqual(progressViews(in: host.view).count, 1, "the banner took itself down")

        let second = overlay.show(on: host, message: "Preparing video...")
        drainMainQueue()
        drainMainQueue()
        XCTAssertNotEqual(first, second)
        XCTAssertEqual(progressViews(in: host.view).count, 1, "one banner in place of the other")

        overlay.update(progress: 0.5, banner: second)
        overlay.update(progress: 0.9, banner: first)
        drainMainQueue()
        XCTAssertEqual(progressViews(in: host.view).first?.progress ?? 0, 0.5, accuracy: 0.001)

        overlay.hide(banner: first)
        drainMainQueue()
        XCTAssertEqual(progressViews(in: host.view).count, 1, "the end of the older job took the newer banner down")

        overlay.hide(banner: second)
        drainMainQueue()
        XCTAssertTrue(progressViews(in: host.view).isEmpty)
    }

    /// Cancel on the banner ends the preparation without an alert: the person asked for it.
    func testACancelledPreparationSaysNothing() {
        XCTAssertTrue(VideoSendError.isCancellation(VideoSendError.cancelled))
        XCTAssertNil(VideoSendError.cancelled.errorDescription)
        XCTAssertFalse(VideoSendError.isCancellation(VideoSendError.preparationFailed))
        XCTAssertFalse(VideoSendError.isCancellation(NSError(domain: NSCocoaErrorDomain, code: NSUserCancelledError)))
    }

    private func drainMainQueue() {
        let drained = expectation(description: "the main queue ran what was queued before")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 2)
    }

    private func progressViews(in view: UIView) -> [UIProgressView] {
        return view.subviews.compactMap { $0 as? UIProgressView } + view.subviews.flatMap { progressViews(in: $0) }
    }
}

/**
 A video belongs to the chat that prepares it (review 0.2.56). The preprocessor and the banner serve every
 chat, and a 1:1 chat screen that went away stopped whatever video was being prepared and took whatever
 banner was up down, another chat's too: that video ended as cancelled, and its chat took every later
 video for one still in progress. A text held its screen for the ten seconds until its wake-up signal,
 so the screen went away that late, while another chat could be preparing its video.
 */
class VideoSendOwnershipTests: XCTestCase {
    private var directories: [URL] = []
    /// What the input manager holds weakly: its submanagers and its screen.
    private var kept: [AnyObject] = []

    private var lastChat: OCTChat?

    override func tearDown() {
        VideoSendProgressOverlay.shared.hide()
        VideoPreparationBoard.shared.reset()
        drainMainQueue()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        kept = []
        lastChat = nil
        super.tearDown()
    }

    /// KHANDAQ (MED-14, parity audit 10.12.2026): a video sent is in its chat from Send on: its entry stands while it is
    /// made smaller, by "Video" and its size, and goes once it went (the core's entry takes its place); no banner is put
    /// over the log any more.
    func testAVideoBeingMadeSmallerStandsInItsChatFromSendOn() throws {
        let screen = try chatScreen()
        let chatId = try XCTUnwrap(lastChat?.uniqueIdentifier)
        let source = try clip()
        let ended = expectation(description: "the video went")
        var cancelled: Bool?
        screen.enqueueVideoSend(from: source) { wasCancelled in
            cancelled = wasCancelled
            ended.fulfill()
        }
        let entry = try XCTUnwrap(VideoPreparationBoard.shared.entry(chatId: chatId), "no entry from Send on")
        XCTAssertEqual(entry.fileName, String(localized: "media_label_video"))
        XCTAssertEqual(entry.bytes, Int64(plainClipData().count))
        drainMainQueue()
        XCTAssertFalse(VideoSendProgressOverlay.shared.isShown, "a banner over the log")
        wait(for: [ended], timeout: 20)
        XCTAssertEqual(cancelled, false)
        XCTAssertNil(VideoPreparationBoard.shared.entry(chatId: chatId), "the entry stayed after the video went")
    }

    /// Cancel on the entry stops its video, and the entry goes at once.
    func testCancelOnTheEntryStopsItsVideo() throws {
        let screen = try chatScreen()
        let chatId = try XCTUnwrap(lastChat?.uniqueIdentifier)
        let ended = expectation(description: "the preparation ended")
        var cancelled: Bool?
        screen.enqueueVideoSend(from: try clip()) { wasCancelled in
            cancelled = wasCancelled
            ended.fulfill()
        }
        let entry = try XCTUnwrap(VideoPreparationBoard.shared.entry(chatId: chatId))
        VideoPreparationBoard.shared.cancel(entry.number)
        XCTAssertNil(VideoPreparationBoard.shared.entry(chatId: chatId))
        wait(for: [ended], timeout: 20)
        XCTAssertEqual(cancelled, true, "a cancelled video went")
    }

    func testAChatScreenThatGoesAwayLeavesTheBannerOfAnotherChatUp() throws {
        var screen: ChatInputViewManager? = try chatScreen()
        weak var goneScreen: ChatInputViewManager?
        goneScreen = screen
        let host = UIViewController()
        host.loadViewIfNeeded()
        VideoSendProgressOverlay.shared.show(on: host, message: "Preparing video...")
        drainMainQueue()
        drainMainQueue()
        XCTAssertEqual(progressViews(in: host.view).count, 1)

        screen = nil
        XCTAssertNil(goneScreen)
        drainMainQueue()
        drainMainQueue()
        XCTAssertEqual(progressViews(in: host.view).count, 1, "a chat screen that went away took the banner of another down")
    }

    func testAChatScreenThatGoesAwayLetsAnotherChatPrepareItsVideo() throws {
        var screen: ChatInputViewManager? = try chatScreen()
        weak var goneScreen: ChatInputViewManager?
        goneScreen = screen
        let source = try clip()
        let ended = expectation(description: "the preparation ended")
        var outcome: Result<URL, Error>?
        VideoSendPreprocessor.shared.prepareVideo(at: source, progress: { _ in }) { result in
            outcome = result
            ended.fulfill()
        }
        screen = nil
        XCTAssertNil(goneScreen)
        wait(for: [ended], timeout: 20)

        guard case .success(let prepared)? = outcome else {
            return XCTFail("a chat screen that went away stopped the video of another: \(String(describing: outcome))")
        }
        try? FileManager.default.removeItem(at: prepared)
    }

    func testAPreparationIsCancelledByItsOwnNumberOnly() throws {
        let preprocessor = VideoSendPreprocessor.shared
        let firstSource = try clip()
        let secondSource = try clip()

        let first = expectation(description: "the first preparation ended")
        var firstOutcome: Result<URL, Error>?
        let number = preprocessor.prepareVideo(at: firstSource, progress: { _ in }) { result in
            firstOutcome = result
            first.fulfill()
        }
        preprocessor.cancelPreparation(number + 1)
        wait(for: [first], timeout: 20)
        guard case .success(let prepared)? = firstOutcome else {
            return XCTFail("the cancel of another preparation stopped this one: \(String(describing: firstOutcome))")
        }
        try? FileManager.default.removeItem(at: prepared)

        let second = expectation(description: "the second preparation ended")
        var secondOutcome: Result<URL, Error>?
        let own = preprocessor.prepareVideo(at: secondSource, progress: { _ in }) { result in
            secondOutcome = result
            second.fulfill()
        }
        preprocessor.cancelPreparation(own)
        wait(for: [second], timeout: 20)
        XCTAssertNotEqual(own, number)
        guard case .failure(let error)? = secondOutcome else {
            return XCTFail("a cancelled preparation handed a file over: \(String(describing: secondOutcome))")
        }
        XCTAssertTrue(VideoSendError.isCancellation(error), "\(error)")
    }

    func testATextThatWentDoesNotHoldItsChatScreen() throws {
        var screen: ChatInputViewManager? = try chatScreen()
        weak var goneScreen: ChatInputViewManager?
        goneScreen = screen
        let sent = expectation(description: "the text went")
        screen?.resend("Assalamu alaikum") { taken in
            XCTAssertTrue(taken)
            sent.fulfill()
        }
        wait(for: [sent], timeout: 2)

        screen = nil
        XCTAssertNil(goneScreen, "the wake-up signal ten seconds after the text holds the chat screen until then")
    }

    // MARK: - Helpers

    /// The input manager of a 1:1 chat screen, over the mocks of the UI tests and a profile of its own.
    private func chatScreen() throws -> ChatInputViewManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("video-send-owner-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        realmManager.add(chat)
        lastChat = chat
        let realm: RLMRealm = realmManager.realm

        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let theme = try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
        let input = ChatInputView(theme: theme)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let presenter = UIViewController()
        presenter.loadViewIfNeeded()
        kept += [realmManager, input, chats, files, objects, presenter]
        return ChatInputViewManager(inputView: input,
                                    theme: theme,
                                    chat: chat,
                                    submanagerChats: chats,
                                    submanagerFiles: files,
                                    submanagerObjects: objects,
                                    presentingViewController: presenter)
    }

    /// A file the preprocessor has nothing to transcode in: it hands it over as it is.
    private func clip() throws -> URL {
        let url = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent(UUID().uuidString).appendingPathExtension("mov")
        try plainClipData().write(to: url)
        return url
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    private func drainMainQueue() {
        let drained = expectation(description: "the main queue ran what was queued before")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 2)
    }

    private func progressViews(in view: UIView) -> [UIProgressView] {
        return view.subviews.compactMap { $0 as? UIProgressView } + view.subviews.flatMap { progressViews(in: $0) }
    }
}

/**
 KHANDAQ (03.12.2026): a chat's screen that outlives its profile's manager, as when the profile is closed or switched
 while the screen is still held, goes without a crash. The manager of its field ends the typing and keeps the draft as
 it goes (ChatInputViewManager.deinit), through submanagers it holds weakly: one that had gone was unwrapped, and the
 app crashed.
 */
final class ChatScreenOutlivesItsSubmanagersTests: XCTestCase {
    private var directories: [URL] = []

    override func tearDown() {
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testAChatScreenFreedAfterItsSubmanagersGoesWithoutACrash() throws {
        let (realmManager, chat) = try profile()
        let realm: RLMRealm = realmManager.realm
        var chats: OCTSubmanagerChatsMock? = OCTSubmanagerChatsMock(realm: realm)
        var objects: OCTSubmanagerObjectsMock? = OCTSubmanagerObjectsMock(realm: realm)
        var files: OCTSubmanagerFilesMock? = OCTSubmanagerFilesMock()
        var user: OCTSubmanagerUserMock? = OCTSubmanagerUserMock()
        let delegate = QuietChatScreen()
        weak var goneChats: OCTSubmanagerChatsMock? = chats
        weak var goneObjects: OCTSubmanagerObjectsMock? = objects
        weak var goneScreen: ChatPrivateController?
        // In a pool of its own: what UIKit autoreleases as the screen loads lets it go at the end of the pool, not at the
        // end of the test.
        try autoreleasepool {
            let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                               chat: chat,
                                               submanagerChats: try XCTUnwrap(chats),
                                               submanagerObjects: try XCTUnwrap(objects),
                                               submanagerFiles: try XCTUnwrap(files),
                                               submanagerUser: try XCTUnwrap(user),
                                               delegate: delegate)
            goneScreen = screen
            screen.loadViewIfNeeded()
            screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            screen.view.layoutIfNeeded()

            // The profile's manager goes first, its submanagers with it.
            chats = nil
            objects = nil
            files = nil
            user = nil
            XCTAssertNil(goneChats, "something else holds the submanager of chats")
            XCTAssertNil(goneObjects, "something else holds the submanager of objects")
        }
        // What UIKit lets go later goes on the main loop: up to 5 seconds, for a loaded machine. A screen still here
        // then is held by something, which is a leak of the app's, not a slow test.
        let deadline = Date(timeIntervalSinceNow: 5)
        while goneScreen != nil && Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }

        XCTAssertNil(goneScreen, "the screen did not go within 5 seconds")
        withExtendedLifetime((realmManager, delegate)) {}
    }

    /// KHANDAQ (14.12.2026, the release run of 1.4.41): the head and the dossier of a chat with a person read the timer of
    /// auto-delete through the submanager of chats, held weakly. The friend's row changed after the profile's manager
    /// went, the head was drawn again, and the gone submanager was unwrapped: the test host crashed
    /// (ChatPrivateController.autoDeleteState). The screen draws its head again with no timer.
    func testTheHeadOfAChatWhoseSubmanagerOfChatsWentIsDrawnAgainWithoutATimer() throws {
        let (realmManager, chat) = try profile()
        let realm: RLMRealm = realmManager.realm
        var chats: OCTSubmanagerChatsMock? = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietChatScreen()
        weak var goneChats: OCTSubmanagerChatsMock? = chats
        var screen: ChatPrivateController?
        try autoreleasepool {
            let made = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                             chat: chat,
                                             submanagerChats: try XCTUnwrap(chats),
                                             submanagerObjects: objects,
                                             submanagerFiles: files,
                                             submanagerUser: user,
                                             delegate: delegate)
            made.loadViewIfNeeded()
            made.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            made.view.layoutIfNeeded()
            screen = made
            chats = nil
        }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
        XCTAssertNil(goneChats, "something else holds the submanager of chats")

        // The friend's row changes: the head reads the name, the presence and the timer again. The row is of the app's
        // class (this bundle has copies of its own), so it is changed by its key.
        let friend = try XCTUnwrap(chat.friends.firstObject() as? NSObject, "the chat has no friend")
        realm.beginWriteTransaction()
        friend.setValue("Amina Safina", forKey: "nickname")
        try realm.commitWriteTransaction()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))

        let title = try XCTUnwrap(screen?.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first,
                                  "the screen has no head")
        XCTAssertEqual(title.name, "Amina Safina", "the head was not drawn again")
        XCTAssertEqual(title.autoDeletePeriod, 0)
        withExtendedLifetime((realmManager, objects, files, user, delegate)) {}
        screen = nil
    }

    /// KHANDAQ (17.12.2026): the waiting tray, the dossier and Wait and call ask the submanager of chats whether a
    /// signal can go (NOT-03). Once it went they say none can and wake nobody: the tray, drawn again when the friend's
    /// row changed (the test above), unwrapped the gone submanager and the test host crashed
    /// (ChatPrivateController.refreshTray). A call to the offline friend from such a screen asks to wait and
    /// promises no signal.
    func testACallFromAScreenWhoseSubmanagerOfChatsWentPromisesNoSignal() throws {
        let (realmManager, chat) = try profile()
        let realm: RLMRealm = realmManager.realm
        var chats: OCTSubmanagerChatsMock? = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietChatScreen()
        weak var goneChats: OCTSubmanagerChatsMock? = chats
        var screen: ChatPrivateController?
        try autoreleasepool {
            let made = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                             chat: chat,
                                             submanagerChats: try XCTUnwrap(chats),
                                             submanagerObjects: objects,
                                             submanagerFiles: files,
                                             submanagerUser: user,
                                             delegate: delegate)
            made.loadViewIfNeeded()
            made.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            made.view.layoutIfNeeded()
            screen = made
            chats = nil
        }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
        XCTAssertNil(goneChats, "something else holds the submanager of chats")

        let made = try XCTUnwrap(screen)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = made
        window.makeKeyAndVisible()
        made.audioCallButtonPressed()
        let alert = try XCTUnwrap(made.presentedViewController as? UIAlertController, "no question before the call")
        XCTAssertEqual(alert.message, AirCallText.offlineDetail(hasPush: false))
        alert.dismiss(animated: false)
        window.isHidden = true
        window.rootViewController = nil
        withExtendedLifetime((realmManager, objects, files, user, delegate)) {}
        screen = nil
    }

    /// Each submanager is asked on its own: the draft is kept while the submanager of objects is here, though the one
    /// of chats has gone.
    func testTheFieldKeepsItsDraftWhenTheSubmanagerOfChatsWentFirst() throws {
        let (realmManager, chat) = try profile()
        let realm: RLMRealm = realmManager.realm
        let theme = ThemeAppearance.resolvedTheme()
        let input = ChatInputView(theme: theme)
        var chats: OCTSubmanagerChatsMock? = OCTSubmanagerChatsMock(realm: realm)
        let objects = DraftRecordingObjects(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let presenter = UIViewController()
        presenter.loadViewIfNeeded()
        weak var goneManager: ChatInputViewManager?
        do {
            let manager = ChatInputViewManager(inputView: input,
                                               theme: theme,
                                               chat: chat,
                                               submanagerChats: try XCTUnwrap(chats),
                                               submanagerFiles: files,
                                               submanagerObjects: objects,
                                               presentingViewController: presenter)
            goneManager = manager
            input.text = "A draft"
            chats = nil
        }

        XCTAssertNil(goneManager, "the field's manager did not go")
        XCTAssertEqual(objects.drafts, ["A draft"], "the draft was not kept")
        withExtendedLifetime((realmManager, input, files, presenter)) {}
    }

    /// A profile of its own with Amina and the chat with her, made from the app's classes.
    private func profile() throws -> (OCTRealmManager, OCTChat) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("screen-outlives-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "2B6B", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        return (realmManager, chat)
    }
}

/// The objects of the mock profile, keeping the drafts the field leaves.
private final class DraftRecordingObjects: OCTSubmanagerObjectsMock {
    private(set) var drafts: [String] = []

    override func change(_ chat: OCTChat!, enteredText: String!) {
        drafts.append(enteredText ?? "")
    }
}

/// The chat's coordinator, asked for nothing here.
private final class QuietChatScreen: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}

/**
 KHANDAQ (ideas 1): no file leaves by mistake. A file picked with File or Audio leaves only on Send under
 its name and size; a group's camera video goes to the preview as in a chat with one person, copied into
 the app's storage first.
 */
class PickedFileConfirmationTests: XCTestCase {
    private var directories: [URL] = []
    /// The input managers, let go before what they hold weakly: their deinit still reaches the submanagers.
    private var screens: [AnyObject] = []
    /// What the input managers hold weakly: their submanagers and their screen.
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    /// The input of the last group screen made.
    private weak var groupInput: ChatInputView?
    /// The chat of the last screen made.
    private var lastChat: OCTChat?
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    /// What stood over the window of the app before the test.
    private var shownBefore: UIViewController?

    override func setUp() {
        super.setUp()
        shownBefore = Self.topOfTheApp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        // The alert of a video that could not be prepared, or the refusal of an empty file, stands over the window of
        // the app: one the test left is taken down.
        takeDownWhatTheTestLeftOverTheApp()
        window?.rootViewController?.dismiss(animated: false, completion: nil)
        window?.isHidden = true
        window = nil
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        screens = []
        kept = []
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testTheQuestionSaysTheNameAndTheSizeAndOffersSend() throws {
        let file = try pickedFile(named: "minutes.pdf", bytes: 2_400_000)
        let sheet = AirPickedFile.confirmation(for: file, source: UIView()) {}

        XCTAssertEqual(sheet.preferredStyle, .actionSheet)
        XCTAssertEqual(sheet.title, "minutes.pdf")
        // "2.4 MB", with the decimal mark of the app's locale.
        XCTAssertEqual(sheet.message, AirByteSize.text(2_400_000))
        XCTAssertEqual(sheet.message?.hasSuffix("MB"), true)
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" }, ["Send", "Cancel"])
        XCTAssertNil(AirPickedFile.sizeText(of: file.deletingLastPathComponent().appendingPathComponent("gone.pdf")),
                     "a size for a file that is not there")
    }

    func testAFilePickedInAChatLeavesOnlyOnSend() throws {
        let (screen, files, presenter) = try chatScreen()
        let file = try pickedFile(named: "minutes.pdf", bytes: 2_400_000)

        screen.documentPicker(documentPicker(), didPickDocumentsAt: [file])

        XCTAssertEqual(files.sentFilePaths, [], "the file left before Send")
        let sheet = try XCTUnwrap(presenter.presentedViewController as? UIAlertController, "nothing asked")
        XCTAssertEqual(sheet.title, "minutes.pdf")
        XCTAssertEqual(sheet.message, AirByteSize.text(2_400_000))

        try tap("Send", on: sheet)
        XCTAssertEqual(files.sentFilePaths, [file.path])
    }

    func testAFileForAChatThatIsCancelledStays() throws {
        let (screen, files, presenter) = try chatScreen()
        let file = try pickedFile(named: "song.m4a", bytes: 90_000)

        screen.documentPicker(documentPicker(), didPickDocumentsAt: [file])
        let sheet = try XCTUnwrap(presenter.presentedViewController as? UIAlertController, "nothing asked")
        try tap("Cancel", on: sheet)

        XCTAssertEqual(files.sentFilePaths, [])
    }

    func testAFilePickedInAGroupLeavesOnlyOnSend() throws {
        let (screen, groups, presenter) = try groupScreen()
        let file = try pickedFile(named: "plan.txt", bytes: 1_200)

        screen.documentPicker(documentPicker(), didPickDocumentsAt: [file])

        XCTAssertEqual(groups.sentFilePaths, [], "the file left before Send")
        // KHANDAQ (task 24, D2): its Send comes once the pace of the group is read (AirLongSend.weigh).
        let deadline = Date().addingTimeInterval(5)
        while !(presenter.presentedViewController is UIAlertController) && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(groups.sentFilePaths, [], "the file left before Send")
        let sheet = try XCTUnwrap(presenter.presentedViewController as? UIAlertController, "nothing asked")
        XCTAssertEqual(sheet.title, "plan.txt")
        XCTAssertEqual(sheet.message, AirByteSize.text(1_200))

        try tap("Send", on: sheet)
        XCTAssertEqual(groups.sentFilePaths, [file.path])
    }

    /// KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): an empty file picked in a group is refused at once, by its
    /// name, before its question and its Send, and nothing of it goes.
    func testAnEmptyFilePickedInAGroupIsRefusedBeforeItsQuestion() throws {
        let (screen, groups, presenter) = try groupScreen()
        let file = try pickedFile(named: "empty.txt", bytes: 0)
        guard nothingOverTheApp() else {
            return
        }

        screen.documentPicker(documentPicker(), didPickDocumentsAt: [file])
        // The question comes once the pace of the group is read (AirLongSend.weigh); a refusal comes before it.
        let deadline = Date().addingTimeInterval(5)
        while !(presenter.presentedViewController is UIAlertController), refusalShown() == nil, Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }

        XCTAssertNil(presenter.presentedViewController, "an empty file was asked about")
        let refusal = try XCTUnwrap(refusalShown(), "nothing said")
        XCTAssertEqual(refusal.message, "\u{2068}empty.txt\u{2069} is empty: there is nothing to send.")
        XCTAssertEqual(groups.sentFilePaths, [], "an empty file went")
    }

    /// KHANDAQ (MED-14): and one picked in a chat with a person, where a file over the cap is refused the same way.
    func testAnEmptyFilePickedInAChatIsRefusedBeforeItsQuestion() throws {
        let (screen, files, presenter) = try chatScreen()
        let file = try pickedFile(named: "empty.txt", bytes: 0)
        guard nothingOverTheApp() else {
            return
        }

        screen.documentPicker(documentPicker(), didPickDocumentsAt: [file])

        XCTAssertNil(presenter.presentedViewController, "an empty file was asked about")
        let refusal = try XCTUnwrap(refusalShown(), "nothing said")
        XCTAssertEqual(refusal.message, "\u{2068}empty.txt\u{2069} is empty: there is nothing to send.")
        XCTAssertEqual(files.sentFilePaths, [], "an empty file went")
    }

    /// KHANDAQ (MED-14): in a send of picked media an empty file is passed over, said and never handed to the core,
    /// and the file after it goes; a refusal of the core on the spot is the group's, and stops the files after it.
    func testAnEmptyFileOfASendOfPickedMediaIsPassedOverAndTheNextOneGoes() throws {
        let (screen, groups, _) = try groupScreen()
        let empty = try pickedFile(named: "empty.jpg", bytes: 0)
        let photo = try pickedFile(named: "photo.jpg", bytes: 1_200)
        guard nothingOverTheApp() else {
            return
        }

        XCTAssertEqual(screen.stageFileAtPath(empty.path), .skipped)
        XCTAssertEqual(screen.stageFileAtPath(photo.path), .staged)

        XCTAssertEqual(groups.sentFilePaths, [photo.path], "an empty file was handed to the core")
        XCTAssertEqual(refusalShown()?.message, "\u{2068}empty.jpg\u{2069} is empty: there is nothing to send.")
    }

    /// KHANDAQ (MED-14, 25.12.2026): three files refused one after another, each once the alert of the one before it
    /// is up, are all said, as Android stands its sheets: each alert over the one before it, the newest on top, and OK
    /// on the top one leaves the one under it shown. The app put an alert over the first controller shown over its
    /// window, which showed the second already, and UIKit refused the third.
    func testThreeFilesRefusedOneAfterAnotherAreAllSaidTheNewestOnTop() throws {
        let (screen, groups, _) = try groupScreen()
        let names = ["one.txt", "two.txt", "three.txt"]
        let files = try names.map { try pickedFile(named: $0, bytes: 0) }
        guard nothingOverTheApp() else {
            return
        }
        let root = try XCTUnwrap(UIApplication.shared.delegate?.window??.rootViewController, "no window of the app")
        var said: [UIAlertController] = []
        for (file, name) in zip(files, names) {
            XCTAssertEqual(screen.stageFileAtPath(file.path), .skipped, "\(name) was not passed over")
            runMainLoop {
                guard let top = Self.topOfTheApp() as? UIAlertController, !said.contains(where: { $0 === top }) else {
                    return false
                }
                return !top.isBeingPresented && top.presentingViewController?.transitionCoordinator == nil
            }
            guard let top = Self.topOfTheApp() as? UIAlertController, !said.contains(where: { $0 === top }) else {
                XCTFail("the refusal of \(name) was not shown: \(said.count) of \(names.count) alerts stood over the"
                        + " window of the app")
                return
            }
            XCTAssertEqual(top.message, "\u{2068}\(name)\u{2069} is empty: there is nothing to send.")
            let below: UIViewController = said.last ?? root
            XCTAssertTrue(top.presentingViewController === below,
                          "the refusal of \(name) stood over another controller than the alert before it")
            said.append(top)
        }
        XCTAssertEqual(groups.sentFilePaths, [], "an empty file was handed to the core")

        // OK takes the top alert down, as a tap on it does, and the one under it is shown, down to none.
        for alert in said.reversed() {
            let words = alert.message ?? ""
            XCTAssertTrue(Self.topOfTheApp() === alert, "\"\(words)\" was not on top in its turn")
            XCTAssertTrue(alert.actions.contains { $0.title == "OK" }, "no OK on \"\(words)\"")
            let under = try XCTUnwrap(alert.presentingViewController, "\"\(words)\" stood over nothing")
            alert.dismiss(animated: false, completion: nil)
            runMainLoop { under.presentedViewController == nil }
        }
        XCTAssertTrue(Self.topOfTheApp() === root, "an alert stayed over the window of the app")
    }

    func testAGroupCameraVideoGoesToThePreviewAsACopy() throws {
        let (screen, groups, presenter) = try groupScreen()
        let clip = try pickedFile(named: "capture.mov", bytes: 64 * 1024)

        screen.imagePickerController(UIImagePickerController(), didFinishPickingMediaWithInfo: [
            UIImagePickerControllerMediaType: kUTTypeMovie as String,
            UIImagePickerControllerMediaURL: clip,
        ])

        let shown = expectation(description: "the preview came")
        func check() {
            if presenter.presentedViewController is MediaSendPreviewController {
                shown.fulfill()
            }
            else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.05, execute: check)
            }
        }
        check()
        wait(for: [shown], timeout: 5)

        let preview = try XCTUnwrap(presenter.presentedViewController as? MediaSendPreviewController)
        guard preview.items.count == 1, case .video(let staged, let name) = preview.items[0] else {
            return XCTFail("the preview holds \(preview.items)")
        }
        directories.append(staged)
        XCTAssertNotEqual(staged, clip, "the preview was handed the camera's own file")
        XCTAssertTrue(FileManager.default.fileExists(atPath: staged.path))
        XCTAssertEqual(name, "capture.mov")
        XCTAssertEqual(groups.sentFilePaths, [], "the video left before the preview")
    }

    /// KHANDAQ (wave 1, 30.11.2026; task 14, 03.12.2026): a group's send preview takes twenty photos and videos, as a
    /// chat with a person does (owner: "only one photo at a time can be sent now"), and "Add" picks more up to that.
    func testTheGroupPreviewTakesTwentyPhotosAndVideosAsAChatWithAPersonDoes() throws {
        let (screen, _, presenter) = try groupScreen()
        let photos = (0..<22).map { _ in MediaSendPreviewItem.image(UIImage(), fileName: nil) }

        screen.presentMediaPreview(items: photos)

        let preview = try XCTUnwrap(presenter.presentedViewController as? MediaSendPreviewController, "no preview")
        XCTAssertEqual(ChatInputViewManager.mediaPerSendLimit, 20)
        XCTAssertEqual(preview.maxItemCount, 20, "Add stops before twenty in a group")
        XCTAssertEqual(preview.items.count, 20, "the preview of a group took other than one send takes")
    }

    /// KHANDAQ (task 14, 03.12.2026): a paste of more than one send takes into a group says why, as the preview does for
    /// a person's chat, instead of leaving the rest out without a word.
    func testAPasteOfMoreThanTwentyIntoAGroupSaysWhy() throws {
        let (_, _, presenter) = try groupScreen()
        let input = try XCTUnwrap(groupInput, "no input of the group")

        input.onPasteImages?((0..<22).map { _ in UIImage() })

        runMainLoop { presenter.presentedViewController is MediaSendPreviewController }
        let preview = try XCTUnwrap(presenter.presentedViewController as? MediaSendPreviewController, "no preview")
        XCTAssertEqual(preview.items.count, 20)
        let limit = String(localized: "media_album_limit")
        runMainLoop { self.toastTexts(in: preview.view).contains(limit) }
        XCTAssertTrue(toastTexts(in: preview.view).contains(limit), "the rest were left out without a word")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): photos and videos shared from another app to a chat open its send
    /// preview, as the attach sheet does: twenty go as one album and the 21st is refused with a word; in a group and in a
    /// chat with a person alike, once nothing stands over the chat.
    func testPhotosSharedToAChatOpenItsPreview() throws {
        let (group, _, groupPresenter) = try groupScreen()
        let groupChat = try XCTUnwrap(lastChat?.uniqueIdentifier)
        SharedMediaHandoff.shared.hand((0..<21).map { .image(UIImage(), fileName: "IMG_\($0).jpg") }, toChat: groupChat)

        group.presentHandedMedia()

        let preview = try XCTUnwrap(groupPresenter.presentedViewController as? MediaSendPreviewController, "no preview in the group")
        XCTAssertEqual(preview.items.count, 20)
        XCTAssertTrue(preview.offersAlbum)
        let limit = String(localized: "media_album_limit")
        runMainLoop { self.toastTexts(in: preview.view).contains(limit) }
        XCTAssertTrue(toastTexts(in: preview.view).contains(limit), "the 21st shared was left out without a word")
        XCTAssertNil(SharedMediaHandoff.shared.take(forChat: groupChat), "the share waits for the group again")

        let (person, _, personPresenter) = try chatScreen()
        let personChat = try XCTUnwrap(lastChat?.uniqueIdentifier)
        let sheet = UIViewController()
        personPresenter.present(sheet, animated: false, completion: nil)
        SharedMediaHandoff.shared.hand([.image(UIImage(), fileName: "a.jpg"), .image(UIImage(), fileName: "b.jpg")], toChat: personChat)
        person.presentHandedMedia()
        XCTAssertTrue(personPresenter.presentedViewController === sheet, "the preview went over what stands over the chat")

        personPresenter.dismiss(animated: false, completion: nil)
        runMainLoop { personPresenter.presentedViewController == nil }
        person.presentHandedMedia()

        let personPreview = try XCTUnwrap(personPresenter.presentedViewController as? MediaSendPreviewController,
                                          "no preview in the chat with a person")
        XCTAssertEqual(personPreview.items.count, 2)
        XCTAssertTrue(personPreview.sendsAsAlbum, "two shared photos do not go as one album")
        XCTAssertNil(SharedMediaHandoff.shared.take(forChat: personChat))
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 2.5 and 8.1): Retry after a video of an album that could not be prepared
    /// sends it under the id it was to go under, so that it takes its own cell of the album; in a group and in a chat with
    /// a person alike.
    func testRetryOfAVideoThatCouldNotBePreparedKeepsItsId() throws {
        let (group, groups, _) = try groupScreen()
        let groupClips = try [clip(), missingClip()]
        group.sendConfirmedPreviewItems(groupClips.map { MediaSendPreviewItem.video($0, fileName: nil) }, caption: "", asAlbum: true)
        try retryVideo(at: groupClips[1])
        runMainLoop(seconds: 20) { groups.sentFileMsgIds.count == 2 }
        assertOneAlbum(groups.sentFileMsgIds, "in a group")

        let (person, files, _) = try chatScreen()
        let personClips = try [clip(), missingClip()]
        person.sendConfirmedPreviewItems(personClips.map { MediaSendPreviewItem.video($0, fileName: nil) }, caption: "", asAlbum: true)
        try retryVideo(at: personClips[1])
        runMainLoop(seconds: 20) { files.sentFileIds.count == 2 }
        assertOneAlbum(files.sentFileIds.map { $0.fileIdHex }, "to a person")
    }

    /// KHANDAQ (task 50, MSG-44 I-A2): a photo of a group handed over with no batch to tell what became of it (no
    /// `staged`) goes to the core all the same: the batch hears of the file once it was handed over, and whether it
    /// goes never hangs on there being one. No send takes this way now; Retry of a video does, its test above.
    func testAPhotoHandedOverWithNoBatchToTellGoesToTheCore() throws {
        let (screen, groups, _) = try groupScreen()
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).image { context in
            UIColor.red.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }

        screen.sendImageData(picture)
        runMainLoop(seconds: 10) { !groups.sentFilePaths.isEmpty }
        directories += groups.sentFilePaths.map { URL(fileURLWithPath: $0) }

        XCTAssertEqual(groups.sentFilePaths.count, 1, "a photo with no batch to tell was never handed to the core")
    }

    /// The two items of `ids` went as the items of one album, in its order.
    private func assertOneAlbum(_ ids: [String?], _ what: String, file: StaticString = #file, line: UInt = #line) {
        let tags = ids.map { MediaAlbum.readTag($0, at: .file) }
        XCTAssertEqual(tags.map { $0?.index }, [0, 1] as [Int?], "a video of an album \(what) left it on Retry",
                       file: file, line: line)
        XCTAssertEqual(Set(tags.compactMap { $0?.album }).count, 1, "the items of one album \(what) in two", file: file, line: line)
    }

    /// KHANDAQ (wave 1, 30.11.2026; task 14, 03.12.2026): the library of a group picks up to twenty photos and videos at
    /// once. KHANDAQ (X-1, docs/MESSAGE-MENU.md section 4): it opens from Gallery of the menu of the paperclip, the one
    /// of a chat with a person, with the group's limit over the items (it was the system's sheet).
    func testTheGroupLibraryPicksUpToTwenty() throws {
        let (screen, _, presenter) = try groupScreen()

        screen.chatInputViewCameraButtonPressed(ChatInputView(theme: try defaultTheme()), cameraView: UIView())
        let menu = try XCTUnwrap(presenter.presentedViewController as? AttachmentMenuController, "no attach menu")
        // The menu comes animated: tapped while it is still coming (a loaded machine), it stays.
        runMainLoop { presenter.transitionCoordinator == nil && !menu.isBeingPresented }
        XCTAssertNotNil(PickedFileConfirmationTests.view(identifiedBy: "air.attach.note", in: menu.view),
                        "no limit of the group over the items")
        let gallery = try XCTUnwrap(PickedFileConfirmationTests.view(identifiedBy: "air.attach.gallery", in: menu.view)
                                        as? UIControl, "no Gallery")
        gallery.sendActions(for: .touchUpInside)
        runMainLoop(seconds: 10) { presenter.presentedViewController is PHPickerViewController }

        let picker = try XCTUnwrap(presenter.presentedViewController as? PHPickerViewController, "no library")
        XCTAssertEqual(picker.configuration.selectionLimit, 20)
        XCTAssertEqual(picker.configuration.selection, .ordered, "the library does not number what is chosen")
        XCTAssertTrue(picker.delegate === screen, "the library answers somebody else")
    }

    // MARK: - Helpers

    /// The view of `view`, or under it, with the accessibility identifier `identifier`.
    private static func view(identifiedBy identifier: String, in view: UIView) -> UIView? {
        if view.accessibilityIdentifier == identifier {
            return view
        }
        for subview in view.subviews {
            if let found = PickedFileConfirmationTests.view(identifiedBy: identifier, in: subview) {
                return found
            }
        }
        return nil
    }

    /// A file as the Files browser hands it over, `bytes` long.
    private func pickedFile(named name: String, bytes: Int) throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("picked-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let url = directory.appendingPathComponent(name)
        try Data(repeating: 0x5A, count: bytes).write(to: url)
        return url
    }

    private func documentPicker() -> UIDocumentPickerViewController {
        return UIDocumentPickerViewController(documentTypes: [kUTTypeItem as String], in: .import)
    }

    /// The words of the toasts shown in `root`.
    private func toastTexts(in root: UIView) -> [String] {
        var texts: [String] = []
        var stack = [root]
        while let view = stack.popLast() {
            if view is AirToast {
                var inner = [view]
                while let part = inner.popLast() {
                    if let label = part as? UILabel, let text = label.text {
                        texts.append(text)
                    }
                    inner += part.subviews
                }
            }
            stack += view.subviews
        }
        return texts
    }

    /// A screen in a window of its own, so that what it presents is shown.
    /// Runs the main run loop until `done` holds, for at most `seconds`: presentations take their animated time.
    private func runMainLoop(seconds: TimeInterval = 5, until done: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !done() && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
    }

    /// A video the preprocessor hands over as it is.
    private func clip() throws -> URL {
        let url = missingClip()
        try plainClipData().write(to: url)
        return url
    }

    /// Where a video is looked for and not found: its preparation fails.
    private func missingClip() -> URL {
        let url = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("retry-\(UUID().uuidString)").appendingPathExtension("mov")
        directories.append(url)
        return url
    }

    /// Waits for the alert of a video that could not be prepared over the window of the app, puts a video where it was
    /// looked for (one the preprocessor hands over as it is) and taps Retry; the alert is taken down.
    private func retryVideo(at source: URL) throws {
        let retry = String(localized: "error_retry_button")
        func shownAlert() -> UIAlertController? {
            var top = UIApplication.shared.delegate?.window??.rootViewController
            while let shown = top?.presentedViewController {
                top = shown
            }
            return (top as? UIAlertController).flatMap { alert in alert.actions.contains { $0.title == retry } ? alert : nil }
        }
        runMainLoop(seconds: 20) { shownAlert() != nil }
        let alert = try XCTUnwrap(shownAlert(), "no alert of a video that could not be prepared")
        // Taken down at once, before anything that may fail, so that nothing of the test stays over the window of the
        // app (tearDown takes down one that came late).
        alert.presentingViewController?.dismiss(animated: false, completion: nil)
        runMainLoop { shownAlert() == nil }
        try plainClipData().write(to: source)
        try tap(retry, on: alert)
    }

    /// What stands over the window of the app, the last controller shown there.
    private static func topOfTheApp() -> UIViewController? {
        var top = UIApplication.shared.delegate?.window??.rootViewController
        while let shown = top?.presentedViewController {
            top = shown
        }
        return top
    }

    /// KHANDAQ (MED-14): the alerts the test left over the window of the app are taken down once they are up, and
    /// waited for until they are gone, so that the next test finds the window as this one did: one still coming up is
    /// not taken down, and the refusal of the empty photo of
    /// testAnEmptyFileOfASendOfPickedMediaIsPassedOverAndTheNextOneGoes stood in the way of the next refusal. With an
    /// alert on top, all that stands over what stood there before the test goes at once: alerts stand one over another.
    private func takeDownWhatTheTestLeftOverTheApp() {
        guard let top = Self.topOfTheApp() as? UIAlertController, top !== shownBefore, let before = shownBefore,
              before.presentedViewController != nil else {
            return
        }
        runMainLoop { top.presentingViewController?.transitionCoordinator == nil && !top.isBeingPresented }
        before.dismiss(animated: false, completion: nil)
        runMainLoop { before.presentedViewController == nil }
        XCTAssertNil(before.presentedViewController, "the alerts the test left over the window of the app stayed")
    }

    /// The alert the app put over its window since the test began (UIAlertController.showWithTitle), if any.
    private func refusalShown() -> UIAlertController? {
        let top = Self.topOfTheApp()
        return top === shownBefore ? nil : top as? UIAlertController
    }

    /// KHANDAQ (MED-14): the refusal of an empty file is looked for over the window of the app, so its test starts
    /// with nothing shown there; what an earlier test left there fails it, named, and is neither waited for nor
    /// taken down.
    private func nothingOverTheApp(file: StaticString = #file, line: UInt = #line) -> Bool {
        guard let shown = UIApplication.shared.delegate?.window??.rootViewController?.presentedViewController else {
            return true
        }
        let what = (shown as? UIAlertController).map { "the alert \"\($0.title ?? "")\" (\($0.message ?? ""))" }
            ?? "a \(type(of: shown))"
        XCTFail("\(what) stood over the window of the app before the test: an earlier test left it there",
                file: file, line: line)
        return false
    }

    private func presenter() -> UIViewController {
        let presenter = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = presenter
        window.isHidden = false
        self.window = window
        return presenter
    }

    /// The input manager of a 1:1 chat, over the mocks of the UI tests and a profile of its own.
    private func chatScreen() throws -> (ChatInputViewManager, OCTSubmanagerFilesMock, UIViewController) {
        let (chat, realm) = try profileWithChat()
        let theme = try defaultTheme()
        let input = ChatInputView(theme: theme)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let presenter = self.presenter()
        kept += [input, chats, files, objects, presenter]
        let screen = ChatInputViewManager(inputView: input,
                                          theme: theme,
                                          chat: chat,
                                          submanagerChats: chats,
                                          submanagerFiles: files,
                                          submanagerObjects: objects,
                                          presentingViewController: presenter)
        screens.append(screen)
        return (screen, files, presenter)
    }

    /// The input manager of a group, over the mocks of the UI tests and a profile of its own.
    private func groupScreen() throws -> (ChatGroupInputViewManager, OCTSubmanagerGroupsMock, UIViewController) {
        let (chat, realm) = try profileWithChat()
        let input = ChatInputView(theme: try defaultTheme())
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let presenter = self.presenter()
        kept += [input, groups, objects, presenter]
        groupInput = input
        let screen = ChatGroupInputViewManager(inputView: input,
                                               chat: chat,
                                               submanagerGroups: groups,
                                               submanagerObjects: objects,
                                               presentingViewController: presenter)
        screens.append(screen)
        return (screen, groups, presenter)
    }

    private func profileWithChat() throws -> (OCTChat, RLMRealm) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("picked-file-owner-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        realmManager.add(chat)
        kept.append(realmManager)
        lastChat = chat
        return (chat, realmManager.realm)
    }

    private func defaultTheme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    /// Taps the action titled `title` as a person would: UIAlertAction keeps its handler to itself, and
    /// Cancel has none.
    private func tap(_ title: String, on sheet: UIAlertController, file: StaticString = #file, line: UInt = #line) throws {
        let action = try XCTUnwrap(sheet.actions.first { $0.title == title }, "no \(title)", file: file, line: line)
        guard let block = action.value(forKey: "handler") as AnyObject? else {
            return
        }
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(action)
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }
}


/**
 KHANDAQ (task 14, step 0): Pause and Resume are for a file on its way. A file that has ended, cancelled or here whole,
 keeps its state whatever bits of pausedBy it carries: under the button of its row, in objcTox, and when the friend's
 Pause or Resume comes late for it. A late Resume took the person's no to a file of theirs (pausedBy Connection on a
 cancelled file) and showed the file as coming; a late Pause showed a file that ended as paused.
 */
final class PersonFileStateTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var screens: [UIViewController] = []
    private var queues: [OperationQueue] = []
    private var windows: [UIWindow] = []
    /// What TheirVideosAskedFor said before a test listened to it.
    private var announce: ((String) -> Void)?

    override func tearDown() {
        if let announce = announce {
            TheirVideosAskedFor.announce = announce
            self.announce = nil
        }
        for queue in queues {
            queue.cancelAllOperations()
            queue.isSuspended = false
        }
        queues = []
        for window in windows {
            window.isHidden = true
            window.rootViewController = nil
        }
        windows = []
        // The screens go first, then what they hold weakly: the field's manager ends its typing as it goes, through the
        // submanager of chats (ChatInputViewManager.deinit).
        screens = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        super.tearDown()
    }

    /// The button under a file of ours: Resume of a file the person paused, Pause of one on its way or paused by the
    /// friend, and nothing for one that has ended.
    func testTheButtonOfAFileThatEndedNeitherPausesNorResumesIt() throws {
        let cases: [(type: OCTMessageFileType, pausedBy: OCTMessageFilePausedBy, asked: [Bool])] = [
            (.paused, .user, [false]),
            (.paused, .friend, [true]),
            (.loading, OCTMessageFilePausedBy.none, [true]),
            (.canceled, .user, []),
            (.canceled, .connection, []),
            (.ready, .user, []),
            (.ready, OCTMessageFilePausedBy.none, []),
        ]
        for entry in cases {
            let (screen, files) = try screenWithFile(entry.type, pausedBy: entry.pausedBy)
            let table = try XCTUnwrap(find(UITableView.self, in: screen.view))
            let cell = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).lazy.compactMap {
                screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) as? ChatGenericFileCell
            }.first, "\(entry.type.rawValue): the chat shows no file")
            let handle = try XCTUnwrap(cell.pauseOrResumeHandle, "\(entry.type.rawValue): the file has no Pause")

            handle()

            XCTAssertEqual(files.pauses, entry.asked,
                           "type \(entry.type.rawValue), paused by \(entry.pausedBy.rawValue): the wrong control was asked")
        }
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): the one cap of a file to a person. A file of exactly 2 GiB goes
    /// to its offer; one byte more is refused before anything of it is moved or offered, with the words of section 7.
    /// The files are sparse: they take no room on the disk.
    func testAFileOfThe2GiBCapGoesAndOneByteMoreIsRefusedBeforeItsOffer() throws {
        let bed = try objcTox()
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("cap-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        directories.append(folder)
        func sparse(_ name: String, _ size: Int64) throws -> String {
            let path = folder.appendingPathComponent(name).path
            XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: nil))
            let handle = try FileHandle(forWritingTo: URL(fileURLWithPath: path))
            try handle.truncate(atOffset: UInt64(size))
            try handle.close()
            return path
        }
        let cap = AirFileLimits.personCapBytes
        XCTAssertEqual(cap, 2_147_483_648)
        let exact = try sparse("lecture.mp4", cap)
        let over = try sparse("archive.zip", cap + 1)

        // The words, before anything is chosen to go.
        XCTAssertNil(AirFileLimits.personRefusal(forFileAt: exact))
        let refusal = try XCTUnwrap(AirFileLimits.personRefusal(forFileAt: over))
        XCTAssertTrue(refusal.hasPrefix(NameDisplay.isolate("archive.zip") + " ("), refusal)
        XCTAssertTrue(refusal.hasSuffix("is too large: a file can be up to 2 GB."), refusal)
        // A group, with v2 sending on (MED-16, docs/LARGE-FILES.md section 8), takes the same cap: one over 2 GiB is
        // refused there at once in the same words, and one of exactly 2 GiB goes.
        let groupWords = try XCTUnwrap(AirFileLimits.groupRefusal(forFileAt: over))
        XCTAssertTrue(groupWords.hasPrefix(NameDisplay.isolate("archive.zip") + " ("), groupWords)
        XCTAssertTrue(groupWords.hasSuffix("is too large: a file can be up to 2 GB."), groupWords)
        XCTAssertNil(AirFileLimits.groupRefusal(forFileAt: exact))
        XCTAssertTrue(OCTLargeFileRules.withinCap(UInt64(cap)))
        XCTAssertFalse(OCTLargeFileRules.withinCap(UInt64(cap) + 1))

        // The core: one over the cap never reaches the offer, and stays where it was. Its files manager, as the app
        // holds it (this bundle declares the class without its protocol).
        guard let files = bed.files as AnyObject as? OCTSubmanagerFiles else {
            XCTFail("the files manager takes no file")
            return
        }
        var errors: [Int] = []
        files.sendFile(atPath: over, moveToUploads: false, to: bed.chat) { error in
            errors.append((error as NSError).code)
        }
        XCTAssertEqual(errors, [OCTSendFileError.tooLarge.rawValue])
        XCTAssertTrue(bed.tox.offered.isEmpty)
        XCTAssertTrue(FileManager.default.fileExists(atPath: over))

        // One of exactly the cap goes to its offer, of its size (the bed's friend is not found there).
        files.sendFile(atPath: exact, moveToUploads: false, to: bed.chat) { error in
            errors.append((error as NSError).code)
        }
        XCTAssertEqual(bed.tox.offered, [OCTToxFileSize(cap)])
        XCTAssertEqual(errors.count, 2)
        XCTAssertFalse(errors.dropFirst().contains(OCTSendFileError.tooLarge.rawValue))
    }

    /// objcTox: the person's Resume and Pause of a file that has ended send no control and leave its state. Resume of a
    /// file the person paused goes, so the bed would see one.
    func testObjcToxNeitherPausesNorResumesAFileThatEnded() throws {
        let bed = try objcTox()
        let paused = try bed.store(.paused, pausedBy: .user, theirs: false, fileNumber: 1)
        try bed.files.pauseFileTransfer(false, message: paused)
        XCTAssertEqual(bed.tox.controls, ["resume 1"], "the bed sends no Resume")
        XCTAssertEqual(paused.messageFile?.fileType, .loading)

        var fileNumber: OCTToxFileNumber = 10
        for type in [OCTMessageFileType.canceled, .ready] {
            for (pause, pausedBy) in [(false, OCTMessageFilePausedBy.user), (true, .friend)] {
                fileNumber += 1
                let ended = try bed.store(type, pausedBy: pausedBy, theirs: false, fileNumber: fileNumber)

                try bed.files.pauseFileTransfer(pause, message: ended)

                let what = "\(pause ? "Pause" : "Resume") of a file of type \(type.rawValue)"
                XCTAssertEqual(ended.messageFile?.fileType, type, "\(what) changed its type")
                XCTAssertEqual(ended.messageFile?.pausedBy, pausedBy, "\(what) changed its pausedBy")
            }
        }
        XCTAssertEqual(bed.tox.controls, ["resume 1"], "a file that ended was paused or resumed")
    }

    /// The friend's Pause or Resume that comes late, for a file that has ended, leaves it: the person's no to a file of
    /// theirs stays, and nothing ended shows as paused or coming. Their Pause of a file on its way still pauses it.
    func testTheFriendsLatePauseOrResumeLeavesAFileThatEnded() throws {
        let bed = try objcTox()
        let coming = try bed.store(.loading, pausedBy: OCTMessageFilePausedBy.none, theirs: true, fileNumber: 1)
        bed.files.tox(nil, fileReceive: .pause, friendNumber: bed.friendNumber, fileNumber: 1)
        XCTAssertEqual(coming.messageFile?.fileType, .paused, "the bed does not pause a file on its way")
        XCTAssertEqual(coming.messageFile?.pausedBy, .friend)

        let ended: [(type: OCTMessageFileType, pausedBy: OCTMessageFilePausedBy, theirs: Bool)] = [
            (.canceled, .connection, true),
            (.canceled, OCTMessageFilePausedBy.none, false),
            (.ready, OCTMessageFilePausedBy.none, true),
            (.ready, OCTMessageFilePausedBy.none, false),
        ]
        var fileNumber: OCTToxFileNumber = 10
        for entry in ended {
            for control in [OCTToxFileControl.pause, .resume] {
                fileNumber += 1
                let file = try bed.store(entry.type, pausedBy: entry.pausedBy, theirs: entry.theirs, fileNumber: fileNumber)

                bed.files.tox(nil, fileReceive: control, friendNumber: bed.friendNumber, fileNumber: fileNumber)

                let what = "the friend's \(control == .pause ? "Pause" : "Resume") of \(entry.theirs ? "their" : "our") file "
                    + "of type \(entry.type.rawValue)"
                XCTAssertEqual(file.messageFile?.fileType, entry.type, "\(what) changed its type")
                XCTAssertEqual(file.messageFile?.pausedBy, entry.pausedBy, "\(what) changed its pausedBy")
            }
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the person's cancel of a file of ours marks it called off
    /// (OCTMessageFilePausedByUserCancel, bit 3 of pausedBy, as profiles keep it), on its way or waiting for the friend;
    /// the friend's cancel of it too, as the desktop marks both (CANCELED, not BROKEN). A file of theirs keeps the marks
    /// it had: the person's no while it came, nothing once the friend called it off.
    func testACancelOfAFileOfOursMarksItCalledOff() throws {
        XCTAssertEqual(OCTMessageFilePausedBy.userCancel.rawValue, 1 << 3, "profiles keep the mark by its bit")
        let bed = try objcTox()
        let none = OCTMessageFilePausedBy.none
        let going = try bed.store(.loading, pausedBy: none, theirs: false, fileNumber: 1)
        let queued = try bed.store(.waitingConfirmation, pausedBy: none, theirs: false,
                                   fileNumber: kOCTToxFileNumberFailure)
        let coming = try bed.store(.loading, pausedBy: none, theirs: true, fileNumber: 3)
        for file in [going, queued, coming] {
            try bed.files.cancelFileTransfer(file)
        }
        let refused = try bed.store(.loading, pausedBy: none, theirs: false, fileNumber: 4)
        let stopped = try bed.store(.loading, pausedBy: none, theirs: true, fileNumber: 5)
        bed.files.tox(nil, fileReceive: .cancel, friendNumber: bed.friendNumber, fileNumber: 4)
        bed.files.tox(nil, fileReceive: .cancel, friendNumber: bed.friendNumber, fileNumber: 5)

        let expected: [(OCTMessageAbstract, OCTMessageFilePausedBy, String)] = [
            (going, .userCancel, "ours on its way, called off here"),
            (queued, .userCancel, "ours waiting for the friend, called off here"),
            (coming, .connection, "theirs, called off here while it came"),
            (refused, .userCancel, "ours, called off by the friend"),
            (stopped, none, "theirs, called off by the friend"),
        ]
        for (file, pausedBy, what) in expected {
            XCTAssertEqual(file.messageFile?.fileType, .canceled, what)
            XCTAssertEqual(file.messageFile?.pausedBy, pausedBy, what)
        }
        XCTAssertFalse(going.isFailedOutgoingFile, "a file the person called off failed")
        XCTAssertFalse(refused.isFailedOutgoingFile, "a file the friend called off failed")
    }

    /// KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): what the sender offers again when the person asks
    /// for a file of ours again: only one it offered to them, still here with its length, that the person here did not
    /// call off (the friend's cancel does not count) until it is sent again, to a person not blocked, not going already.
    func testAFileOfOursIsOfferedAgainOnlyAsTheRulesSay() throws {
        let bed = try objcTox()
        let none = OCTMessageFilePausedBy.none
        let fileIdHex = String(repeating: "A4", count: 31) + "06"
        let refused = try bed.store(.loading, pausedBy: none, theirs: false, fileNumber: 7)
        let realm: RLMRealm = try XCTUnwrap(refused.realm)
        realm.beginWriteTransaction()
        refused.messageFile?.fileIdHex = fileIdHex
        try realm.commitWriteTransaction()
        // The friend called it off: it is offered again under its id.
        bed.files.tox(nil, fileReceive: .cancel, friendNumber: bed.friendNumber, fileNumber: 7)
        XCTAssertEqual(bed.files.servedFile(of: bed.friend, fileIdHex: fileIdHex)?.uniqueIdentifier,
                       refused.uniqueIdentifier)
        XCTAssertEqual(bed.files.servedFile(of: bed.friend, fileIdHex: fileIdHex.lowercased())?.uniqueIdentifier,
                       refused.uniqueIdentifier, "the case of its id plays no part")
        XCTAssertNil(bed.files.servedFile(of: bed.friend, fileIdHex: String(repeating: "B5", count: 32)))

        // Blocked here, nothing.
        bed.files.friendBlockedPolicy = { $0 == bed.friend.publicKey }
        XCTAssertNil(bed.files.servedFile(of: bed.friend, fileIdHex: fileIdHex))
        bed.files.friendBlockedPolicy = nil

        // Its copy of another length, or gone: not the file that went.
        let path = try XCTUnwrap(refused.messageFile?.filePath())
        try Data(repeating: 0x25, count: 5_000).write(to: URL(fileURLWithPath: path))
        XCTAssertNil(bed.files.servedFile(of: bed.friend, fileIdHex: fileIdHex))
        try FileManager.default.removeItem(atPath: path)
        XCTAssertNil(bed.files.servedFile(of: bed.friend, fileIdHex: fileIdHex))
        try Data(repeating: 0x25, count: 4_000).write(to: URL(fileURLWithPath: path))
        XCTAssertNotNil(bed.files.servedFile(of: bed.friend, fileIdHex: fileIdHex))

        // Called off here: not offered, until it is sent again here.
        let mine = try bed.store(.loading, pausedBy: none, theirs: false, fileNumber: 8)
        let mineId = String(repeating: "C6", count: 32)
        realm.beginWriteTransaction()
        mine.messageFile?.fileIdHex = mineId
        try realm.commitWriteTransaction()
        try bed.files.cancelFileTransfer(mine)
        XCTAssertEqual(mine.messageFile?.pausedBy, .userCancel)
        XCTAssertNil(bed.files.servedFile(of: bed.friend, fileIdHex: mineId))

        // One that goes already is not offered twice.
        let going = try bed.store(.loading, pausedBy: none, theirs: false, fileNumber: 9)
        let goingId = String(repeating: "D7", count: 32)
        realm.beginWriteTransaction()
        going.messageFile?.fileIdHex = goingId
        try realm.commitWriteTransaction()
        XCTAssertNil(bed.files.servedFile(of: bed.friend, fileIdHex: goingId))
        XCTAssertFalse(bed.files.fileWasNotSentAgain(refused))
    }

    // MARK: - Helpers

    /// A chat with Amina that holds one file of ours, `plan.pdf`, of `type` and `pausedBy`; the files manager keeps the
    /// controls the screen asks for.
    private func screenWithFile(_ type: OCTMessageFileType,
                                pausedBy: OCTMessageFilePausedBy) throws -> (ChatPrivateController, PauseRecordingFiles) {
        let (realmManager, chat, _) = try profile()
        let message = try store(type, pausedBy: pausedBy, sender: nil, fileNumber: 3, in: chat, realmManager)
        kept.append(message)

        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = PauseRecordingFiles()
        let user = OCTSubmanagerUserMock()
        let delegate = FileScreenDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        screens.append(screen)
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        return (screen, files)
    }

    /// objcTox's files manager over a profile of its own, with a Tox that keeps the controls it is given.
    private func objcTox() throws -> FilesBed {
        let (realmManager, chat, friend) = try profile()
        let tox = FileControlTox()
        let dataSource = FileControlDataSource(tox: tox, realmManager: realmManager)
        let made = try GroupTestBed.appClass("OCTSubmanagerFilesImpl", as: NSObject.Type.self).init()
        made.setValue(dataSource, forKey: "dataSource")
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        let files = unsafeBitCast(made, to: OCTSubmanagerFilesImpl.self)
        files.queue.isSuspended = true
        queues.append(files.queue)
        kept += [realmManager, dataSource, made]
        return FilesBed(files: files, tox: tox, friend: friend, chat: chat) { type, pausedBy, theirs, fileNumber in
            let message = try self.store(type, pausedBy: pausedBy, sender: theirs ? friend : nil, fileNumber: fileNumber,
                                         in: chat, realmManager)
            // The transfer of the file, under way as far as the queue tells: it never runs.
            files.queue.addOperation(HeldTransfer(fileNumber: fileNumber, friendNumber: friend.friendNumber,
                                                  messageId: message.uniqueIdentifier))
            return message
        }
    }

    /// A profile with Amina, friend 5, and the chat with her.
    private func profile() throws -> (OCTRealmManager, OCTChat, OCTFriend) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("ended-file-pause-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        friend.friendNumber = 5
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        return (realmManager, chat, friend)
    }

    /// A file as objcTox stores one, ours (`sender` nil) or the friend's, with its bytes on disk: 4 000 bytes no reader
    /// takes for a picture.
    private func store(_ type: OCTMessageFileType, pausedBy: OCTMessageFilePausedBy, sender: OCTFriend?,
                       fileNumber: OCTToxFileNumber, in chat: OCTChat, _ realmManager: OCTRealmManager,
                       name: String = "plan.pdf", uti: String = "com.adobe.pdf") throws -> OCTMessageAbstract {
        let directory = try XCTUnwrap(directories.last)
        let path = directory.appendingPathComponent("\(fileNumber)-\(name)").path
        try Data(repeating: 0x25, count: 4_000).write(to: URL(fileURLWithPath: path))
        let message = try XCTUnwrap(realmManager.addMessage(withFileNumber: fileNumber, fileType: type, fileSize: 4_000,
                                                            fileName: name, filePath: path, fileUTI: uti,
                                                            chat: chat, sender: sender))
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        message.messageFile?.pausedBy = pausedBy
        try realm.commitWriteTransaction()
        return message
    }

    // MARK: KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): a video of the person asked for before its bytes.

    /// A video of the person tapped while it comes is neither paused nor stopped. Once all its bytes are here nothing
    /// opens by itself: a screen reader hears "Video downloaded", once, its bubble being on the screen, and the box shows
    /// Play on its plate (no frame of its bytes is read); a tap opens it.
    func testAVideoAskedForWhileItComesIsSaidToBeHereAndOpensOnItsTap() throws {
        let (realmManager, chat, friend) = try profile()
        let video = try store(.loading, pausedBy: OCTMessageFilePausedBy.none, sender: friend, fileNumber: 7, in: chat,
                              realmManager, name: "lesson.mp4", uti: "public.mpeg-4")
        kept.append(video)
        let heard = listenToTheScreenReader()
        let (screen, files, delegate) = try screenOnAWindow(chat, realmManager)

        let coming = try videoCell(of: screen)
        XCTAssertEqual(coming.boxMarkShown.ring, 0, "the box of a video on its way shows no ring")
        coming.loadingViewPressed()
        XCTAssertEqual(files.pauses, [], "the tap paused the video")
        XCTAssertEqual(files.cancels, 0, "the tap stopped the video")

        try write(realmManager) {
            video.messageFile?.fileType = .ready
        }
        XCTAssertTrue(waitUntil { !heard.words.isEmpty }, "a screen reader heard nothing once the video was here")
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(heard.words, [String(localized: "air_file_video_downloaded")], "not said once")
        XCTAssertTrue(delegate.opened.isEmpty, "the video opened by itself")

        let here = try videoCell(of: screen)
        XCTAssertEqual(here.boxMarkShown.symbol, ChatGenericFileCell.playSymbol, "no Play on the plate of a video")
        here.loadingViewPressed()
        XCTAssertEqual(delegate.opened.count, 1, "a tap on a video that is here did not open it")
    }

    /// A video whose transfer stopped after its tap is asked for no more: it comes unsaid. One that comes while its chat
    /// is left is not said either, its bubble being off the screen; neither opens by itself.
    func testAVideoThatStoppedOrCameWhileItsChatWasLeftIsNotSaid() throws {
        let (realmManager, chat, friend) = try profile()
        let stopped = try store(.loading, pausedBy: OCTMessageFilePausedBy.none, sender: friend, fileNumber: 8, in: chat,
                                realmManager, name: "stopped.mp4", uti: "public.mpeg-4")
        kept.append(stopped)
        let heard = listenToTheScreenReader()
        let (screen, _, delegate) = try screenOnAWindow(chat, realmManager)
        try videoCell(of: screen).loadingViewPressed()
        try write(realmManager) {
            stopped.messageFile?.fileType = .canceled
        }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        try write(realmManager) {
            stopped.messageFile?.fileType = .ready
        }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(heard.words, [], "a video that stopped after its tap was said to be here when it came later")

        let left = try store(.loading, pausedBy: OCTMessageFilePausedBy.none, sender: friend, fileNumber: 9, in: chat,
                             realmManager, name: "left.mp4", uti: "public.mpeg-4")
        kept.append(left)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        try videoCell(of: screen, named: "left.mp4").loadingViewPressed()
        screen.viewWillDisappear(false)
        screen.viewDidDisappear(false)
        try write(realmManager) {
            left.messageFile?.fileType = .ready
        }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(heard.words, [], "a video that came while its chat was left was said to be here")
        screen.viewWillAppear(false)
        screen.viewDidAppear(false)
        // Back in the chat, the next change of its log says nothing of it either.
        let after = try store(.ready, pausedBy: OCTMessageFilePausedBy.none, sender: friend, fileNumber: 10, in: chat,
                              realmManager)
        kept.append(after)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(heard.words, [], "a video that came while its chat was left was said to be here once it was back")
        XCTAssertTrue(delegate.opened.isEmpty, "a video opened by itself")
    }

    /// What the screen reader is asked to say from here to the end of the test.
    private func listenToTheScreenReader() -> HeardWords {
        let heard = HeardWords()
        if announce == nil {
            announce = TheirVideosAskedFor.announce
        }
        TheirVideosAskedFor.announce = { heard.words.append($0) }
        return heard
    }

    /// The chat with the person on a window of the app, as it stands once it appeared; its coordinator keeps what it is
    /// asked to open.
    private func screenOnAWindow(_ chat: OCTChat, _ realmManager: OCTRealmManager) throws
        -> (ChatPrivateController, PauseRecordingFiles, FileScreenDelegate) {
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = PauseRecordingFiles()
        let user = OCTSubmanagerUserMock()
        let delegate = FileScreenDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        screens.append(screen)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        windows.append(window)
        XCTAssertTrue(waitUntil { screen.absenceOnScreen }, "the chat never appeared")
        return (screen, files, delegate)
    }

    /// The cell of the video named `name` (the first, with none) as the log binds and shows it, its picture asked for.
    private func videoCell(of screen: ChatPrivateController, named name: String? = nil) throws -> ChatGenericFileCell {
        let table = try XCTUnwrap(find(UITableView.self, in: screen.view))
        for row in 0..<table.numberOfRows(inSection: 0) {
            let path = IndexPath(row: row, section: 0)
            guard let cell = screen.tableView(table, cellForRowAt: path) as? ChatGenericFileCell,
                  name == nil || screen.messageEntryIfPresent(atDisplayIndex: row)?.message.messageFile?.fileName == name else {
                continue
            }
            screen.tableView(table, willDisplay: cell, forRowAt: path)
            return cell
        }
        return try XCTUnwrap(nil as ChatGenericFileCell?, "the chat shows no video \(name ?? "")")
    }

    private func write(_ realmManager: OCTRealmManager, _ change: () -> Void) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    /// Runs the main loop until `condition` holds, for 3 s at most; whether it held.
    private func waitUntil(_ condition: () -> Bool) -> Bool {
        let end = Date(timeIntervalSinceNow: 3)
        while !condition() && Date() < end {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        return condition()
    }

    private func find<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        return (view as? T) ?? view.subviews.lazy.compactMap { self.find(type, in: $0) }.first
    }
}

/// objcTox's files manager of a test, its Tox, and how a file of the test is stored with its transfer under way.
private struct FilesBed {
    let files: OCTSubmanagerFilesImpl
    let tox: FileControlTox
    let friend: OCTFriend
    /// KHANDAQ (task 14): the chat with the friend, where a file of ours goes.
    let chat: OCTChat
    let storeFile: (OCTMessageFileType, OCTMessageFilePausedBy, Bool, OCTToxFileNumber) throws -> OCTMessageAbstract

    init(files: OCTSubmanagerFilesImpl, tox: FileControlTox, friend: OCTFriend, chat: OCTChat,
         storeFile: @escaping (OCTMessageFileType, OCTMessageFilePausedBy, Bool, OCTToxFileNumber) throws -> OCTMessageAbstract) {
        self.files = files
        self.tox = tox
        self.friend = friend
        self.chat = chat
        self.storeFile = storeFile
    }

    var friendNumber: OCTToxFriendNumber {
        return friend.friendNumber
    }

    func store(_ type: OCTMessageFileType, pausedBy: OCTMessageFilePausedBy, theirs: Bool,
               fileNumber: OCTToxFileNumber) throws -> OCTMessageAbstract {
        return try storeFile(type, pausedBy, theirs, fileNumber)
    }
}

/// The files manager of the demo world, keeping the Pause (true) and Resume (false) the screen asks for, and how often
/// it asks to cancel.
private final class PauseRecordingFiles: OCTSubmanagerFilesMock {
    private(set) var pauses: [Bool] = []
    private(set) var cancels = 0

    override func pauseFileTransfer(_ pause: Bool, message: OCTMessageAbstract) throws {
        pauses.append(pause)
    }

    override func cancelFileTransfer(_ message: OCTMessageAbstract) throws {
        cancels += 1
    }

    override func add(_ subscriber: OCTSubmanagerFilesProgressSubscriber, forFileTransfer message: OCTMessageAbstract) throws {
        // No progress: the test asks for none.
    }
}

/// KHANDAQ (35b): the words a screen reader was asked to say, in order.
final class HeardWords {
    var words: [String] = []
}

/// The chat's coordinator, keeping the places of the files it is asked to open (KHANDAQ 35b) and asked for nothing else.
private final class FileScreenDelegate: ChatPrivateControllerDelegate {
    private(set) var opened: [Int] = []

    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {
        opened.append(selectedIndex)
    }
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}

/// Stands in for OCTTox: the controls of files it is given, as "pause 3".
private final class FileControlTox: NSObject {
    private(set) var controls: [String] = []
    /// KHANDAQ (task 14): the sizes of the files offered to the friend. None is taken: the friend is not found.
    private(set) var offered: [OCTToxFileSize] = []

    @objc(fileSendWithFriendNumber:kind:fileSize:fileId:fileName:error:)
    func fileSend(friendNumber: OCTToxFriendNumber, kind: OCTToxFileKind, fileSize: OCTToxFileSize, fileId: Data?,
                  fileName: String, error: NSErrorPointer) -> OCTToxFileNumber {
        offered.append(fileSize)
        error?.pointee = NSError(domain: "test", code: OCTToxErrorFileSend.friendNotFound.rawValue)
        return kOCTToxFileNumberFailure
    }

    @objc(fileSendControlForFileNumber:friendNumber:control:error:)
    func fileSendControl(fileNumber: OCTToxFileNumber, friendNumber: OCTToxFriendNumber, control: OCTToxFileControl,
                         error: NSErrorPointer) -> Bool {
        let name = control == .resume ? "resume" : control == .pause ? "pause" : "cancel"
        controls.append("\(name) \(fileNumber)")
        return true
    }
}

/// What OCTSubmanagerFilesImpl asks of OCTManager while it pauses or resumes a file.
private final class FileControlDataSource: NSObject {
    private let tox: FileControlTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: FileControlTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }
}

/// A transfer under way as OCTSubmanagerFilesImpl keeps one in its queue: its id and the message it carries. The queue
/// of the test is held, so it never runs.
private final class HeldTransfer: Operation {
    @objc let operationId: String
    @objc let userInfo: NSDictionary

    init(fileNumber: OCTToxFileNumber, friendNumber: OCTToxFriendNumber, messageId: String) {
        operationId = "\(fileNumber)-\(friendNumber)"
        userInfo = ["kMessageIdentifierKey": messageId]
        super.init()
    }

}

/**
 KHANDAQ (inbox #106, task 14): asking a person for a file again (docs/LARGE-FILES.md section 10, OCTFileReoffer)
 against the vectors the clients share: the packet, its parse, what the sender answers and how often; then the asks of
 the asker.
 */
final class FileReofferTests: XCTestCase {
    private func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/large-files/large_file_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func bytes(_ hex: String) -> Data {
        var out = Data()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            out.append(UInt8(hex[index..<next], radix: 16)!)
            index = next
        }
        return out
    }

    private func hex(_ data: Data) -> String {
        return data.map { String(format: "%02x", $0) }.joined()
    }

    func testTheConstants() throws {
        let constants = try XCTUnwrap(try vectors()["constants"] as? [String: Any])
        XCTAssertEqual(constants["reofferPacketId"] as? Int, Int(kOCTFileReofferPacketId))
        XCTAssertEqual(constants["reofferFileGapMs"] as? Double, kOCTFileReofferFileGap * 1000)
        XCTAssertEqual(constants["reofferWindowMs"] as? Double, kOCTFileReofferWindow * 1000)
        XCTAssertEqual(constants["reofferWindowMax"] as? Int, Int(kOCTFileReofferWindowMax))
        XCTAssertEqual(constants["reofferWaitMs"] as? Double, kOCTFileReofferWait * 1000)
    }

    func testThePacketAndItsParse() throws {
        let all = try vectors()
        let packet = try XCTUnwrap(all["reofferPacket"] as? [String: Any])
        let fileId = bytes(try XCTUnwrap(packet["fileIdHex"] as? String))
        XCTAssertEqual(hex(try XCTUnwrap(OCTFileReoffer.packet(fileId: fileId))), packet["expectHex"] as? String)
        XCTAssertNil(OCTFileReoffer.packet(fileId: Data(count: 31)))

        let parses = try XCTUnwrap(all["reofferParse"] as? [[String: Any]])
        XCTAssertFalse(parses.isEmpty)
        for one in parses {
            let got = OCTFileReoffer.fileId(packet: bytes(try XCTUnwrap(one["hex"] as? String)))
            XCTAssertEqual(got.map(hex), one["expect"] as? String, "\(one)")
        }
    }

    func testWhatTheSenderAnswers() throws {
        let serves = try XCTUnwrap(try vectors()["reofferServes"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(serves.count, 7)
        for one in serves {
            let flag = { (name: String) in one[name] as? Bool ?? false }
            XCTAssertEqual(OCTFileReoffer.serves(offeredToThem: flag("offeredToThem"),
                                                 here: flag("here"),
                                                 same: flag("same"),
                                                 cancelledHere: flag("cancelledHere"),
                                                 friendNotBlocked: flag("friend"),
                                                 deletedHere: flag("deletedHere")),
                           flag("expect"), "\(one)")
        }
    }

    func testHowOftenTheSenderAnswers() throws {
        let budgets = try XCTUnwrap(try vectors()["reofferBudget"] as? [[String: Any]])
        XCTAssertFalse(budgets.isEmpty)
        for one in budgets {
            let budget = OCTFileReofferBudget()
            let events = try XCTUnwrap(one["events"] as? [[Any]])
            let answers = events.map { event in
                budget.answer(fileKey: event[1] as! String, at: (event[0] as! Double) / 1000)
            }
            XCTAssertEqual(answers, one["expect"] as? [Bool], "\(one)")
        }
    }

    /// An ask goes once, while its person is online; one no offer answered in time is said once; a tap asks again.
    func testAnAskWaitsForItsPerson() {
        let asks = OCTFileReofferAsks()
        XCTAssertTrue(asks.isEmpty)
        asks.ask(fileKey: "video")
        asks.ask(fileKey: "photo")
        XCTAssertEqual(asks.dueFileKeys(), ["video", "photo"])
        XCTAssertTrue(asks.unansweredFileKeys(at: 10 * kOCTFileReofferWait).isEmpty)

        asks.markWent(fileKey: "video", at: 1)
        asks.markWent(fileKey: "photo", at: 1)
        XCTAssertTrue(asks.dueFileKeys().isEmpty)
        XCTAssertTrue(asks.take(fileKey: "photo"))
        XCTAssertFalse(asks.take(fileKey: "photo"))
        XCTAssertTrue(asks.unansweredFileKeys(at: 1 + kOCTFileReofferWait - 0.001).isEmpty)
        XCTAssertEqual(asks.unansweredFileKeys(at: 1 + kOCTFileReofferWait), ["video"])
        XCTAssertTrue(asks.unansweredFileKeys(at: 1 + 2 * kOCTFileReofferWait).isEmpty)
        XCTAssertFalse(asks.isEmpty)

        asks.ask(fileKey: "video")
        XCTAssertEqual(asks.dueFileKeys(), ["video"])
        asks.markWent(fileKey: "video", at: 100)
        XCTAssertTrue(asks.unansweredFileKeys(at: 100 + kOCTFileReofferWait - 0.001).isEmpty)
        XCTAssertEqual(asks.unansweredFileKeys(at: 100 + kOCTFileReofferWait), ["video"])
        XCTAssertTrue(asks.take(fileKey: "video"))
        XCTAssertTrue(asks.isEmpty)

        for i in 0...Int(kOCTFileReofferAsksLimit) {
            asks.ask(fileKey: "file\(i)")
        }
        XCTAssertEqual(asks.dueFileKeys().count, Int(kOCTFileReofferAsksLimit))
        XCTAssertFalse(asks.take(fileKey: "file0"))
        XCTAssertTrue(asks.take(fileKey: "file\(kOCTFileReofferAsksLimit)"))
    }
}

/**
 KHANDAQ (MED-14, parity audit 10.12.2026, docs/LARGE-FILES.md): a video of ours being made smaller stands in its chat
 from Send on, as the entry of a file does on Android and the desktop: at the end of the log, drawn as a file of ours
 under way, with the bar of the preparation and Cancel. It was a banner over the log. With TEST_RUNNER_MED14_SHOTS set to
 a folder, pictures for the eyes: the banner it was and the entry it is, in a conversation with a person and in a group,
 light and dark.
 */
final class VideoPreparationEntryTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?

    override func tearDown() {
        VideoPreparationBoard.shared.reset()
        VideoSendProgressOverlay.shared.reset()
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testTheBoardKeepsOneEntryAChatAndSaysWhenItMoves() {
        let board = VideoPreparationBoard.shared
        var heard: [String] = []
        let observer = NotificationCenter.default.addObserver(forName: VideoPreparationBoard.didChange, object: nil,
                                                              queue: nil) { note in
            heard.append(note.userInfo?["chatId"] as? String ?? "")
        }
        defer {
            NotificationCenter.default.removeObserver(observer)
        }
        var cancels = 0
        let first = board.start(chatId: "amina", fileName: "Video", bytes: 1_000, onCancel: { cancels += 1 })
        let other = board.start(chatId: "group", fileName: "Video", bytes: 2_000, onCancel: {})
        XCTAssertNotEqual(first, other)
        XCTAssertEqual(board.entry(chatId: "amina"), VideoPreparationEntry(number: first, fileName: "Video", bytes: 1_000, progress: 0))

        board.update(first, progress: 0.4)
        board.update(first + 100, progress: 0.9)
        drain()
        XCTAssertEqual(board.entry(chatId: "amina")?.progress ?? 0, 0.4, accuracy: 0.001)
        XCTAssertEqual(board.entry(chatId: "group")?.progress, 0, "the progress of one chat moved the entry of another")

        board.end(other)
        XCTAssertNil(board.entry(chatId: "group"))
        XCTAssertNotNil(board.entry(chatId: "amina"))
        board.cancel(first)
        XCTAssertNil(board.entry(chatId: "amina"))
        XCTAssertEqual(cancels, 1)
        board.cancel(first)
        XCTAssertEqual(cancels, 1, "a Cancel after the end stopped something")
        XCTAssertEqual(heard, ["amina", "group", "amina", "group", "amina"])
    }

    /// The entry is a file of ours under way: "Video" with its size, "Preparing video..." in place of what moved, the bar
    /// of the preparation, and Cancel alone.
    func testTheEntryIsAFileOfOursUnderWayWithCancel() throws {
        let view = VideoPreparationEntryView()
        var cancelled = 0
        let entry = VideoPreparationEntry(number: 1, fileName: "Video", bytes: 300_000_000, progress: 0.25)
        view.show(entry, theme: ThemeAppearance.resolvedTheme(), width: 390) {
            cancelled += 1
        }
        let words = labels(in: view.cell).compactMap { $0.text }
        XCTAssertTrue(words.contains { $0.contains("Video") }, "\(words)")
        XCTAssertTrue(words.contains { $0.contains(AirByteSize.text(300_000_000)) }, "\(words)")
        XCTAssertTrue(words.contains { $0.contains(String(localized: "video_send_preparing")) }, "\(words)")
        XCTAssertEqual(view.cell.transferActions, [.cancel])
        view.cell.performTransferAction(.cancel)
        XCTAssertEqual(cancelled, 1)
        XCTAssertGreaterThan(view.systemLayoutSizeFitting(CGSize(width: 390, height: 0),
                                                          withHorizontalFittingPriority: .required,
                                                          verticalFittingPriority: .fittingSizeLevel).height, 20)
    }

    /// In a conversation with a person the entry stands at the end of the log while the video is prepared, its bar
    /// moving, and goes when it ends.
    func testAConversationShowsTheEntryAtTheEndOfItsLog() throws {
        let shots = folderForShots()
        for dark in [false, true] {
            let (screen, chat) = try conversation(dark: dark)
            let table = try XCTUnwrap(firstView(UITableView.self, in: screen.view))
            if let shots = shots {
                VideoSendProgressOverlay.shared.show(on: screen, message: String(localized: "video_send_preparing"))
                settle(1)
                try write(shots.appendingPathComponent("ios-med14-banner-person-\(dark ? "dark" : "light").png"))
                VideoSendProgressOverlay.shared.reset()
            }
            let number = VideoPreparationBoard.shared.start(chatId: chat.uniqueIdentifier, fileName: "Video",
                                                            bytes: 300_000_000, onCancel: {})
            settle(0.3)
            let shown = try XCTUnwrap(entryView(in: table), "no entry at the end of the log")
            XCTAssertTrue(shown === screen.preparationEntry)
            VideoPreparationBoard.shared.update(number, progress: 0.45)
            settle(0.3)
            XCTAssertTrue(entryView(in: table) === shown, "the entry was made again for its bar")
            XCTAssertEqual(shown.entry?.progress ?? 0, 0.45, accuracy: 0.001)
            if let shots = shots {
                settle(1)
                try write(shots.appendingPathComponent("ios-med14-entry-person-\(dark ? "dark" : "light").png"))
            }
            VideoPreparationBoard.shared.end(number)
            settle(0.3)
            XCTAssertNil(entryView(in: table), "the entry stayed after its video")
            window?.rootViewController = nil
            window?.isHidden = true
        }
    }

    /// In a group the entry stands at the end of the log, over the note of the connection.
    func testAGroupShowsTheEntryOverTheNoteOfItsConnection() throws {
        let shots = folderForShots()
        for dark in [false, true] {
            let (screen, chat) = try group(dark: dark)
            let table = try XCTUnwrap(screen.tableView)
            XCTAssertNotNil(screen.connectionNote, "the group is connecting, and says so")
            if let shots = shots {
                VideoSendProgressOverlay.shared.show(on: screen, message: String(localized: "video_send_preparing"))
                settle(1)
                try write(shots.appendingPathComponent("ios-med14-banner-group-\(dark ? "dark" : "light").png"))
                VideoSendProgressOverlay.shared.reset()
            }
            let number = VideoPreparationBoard.shared.start(chatId: chat.uniqueIdentifier, fileName: "Video",
                                                            bytes: 150_000_000, onCancel: {})
            VideoPreparationBoard.shared.update(number, progress: 0.7)
            settle(0.4)
            let shown = try XCTUnwrap(entryView(in: table), "no entry at the end of the log")
            let note = try XCTUnwrap(screen.connectionNote)
            XCTAssertTrue(note.isDescendant(of: try XCTUnwrap(table.tableHeaderView)), "the note of the connection went")
            let entryFrame = shown.convert(shown.bounds, to: screen.view)
            let noteFrame = note.convert(note.bounds, to: screen.view)
            XCTAssertLessThanOrEqual(entryFrame.maxY, noteFrame.minY + 0.5, "the entry stands under the newest entry, over the note")
            if let shots = shots {
                settle(1)
                try write(shots.appendingPathComponent("ios-med14-entry-group-\(dark ? "dark" : "light").png"))
            }
            VideoPreparationBoard.shared.end(number)
            settle(0.3)
            XCTAssertNil(entryView(in: table))
            XCTAssertTrue(note.isDescendant(of: try XCTUnwrap(table.tableHeaderView)), "the note went with the entry")
            window?.rootViewController = nil
            window?.isHidden = true
        }
    }

    // MARK: - Helpers

    private func folderForShots() -> URL? {
        guard let path = ProcessInfo.processInfo.environment["MED14_SHOTS"], !path.isEmpty else {
            return nil
        }
        let folder = URL(fileURLWithPath: path)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    private func entryView(in table: UITableView) -> VideoPreparationEntryView? {
        return table.tableHeaderView.flatMap { firstView(VideoPreparationEntryView.self, in: $0) }
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        if let found = view as? T {
            return found
        }
        for subview in view.subviews {
            if let found = firstView(type, in: subview) {
                return found
            }
        }
        return nil
    }

    private func labels(in view: UIView) -> [UILabel] {
        return view.subviews.compactMap { $0 as? UILabel } + view.subviews.flatMap { labels(in: $0) }
    }

    private func settle(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: seconds))
    }

    /// Runs what the main queue holds now.
    private func drain() {
        let drained = expectation(description: "the main queue ran what was queued before")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 2)
    }

    private func write(_ file: URL) throws {
        let window = try XCTUnwrap(self.window)
        window.layoutIfNeeded()
        let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
            _ = window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: file)
    }

    private func show(_ screen: UIViewController, dark: Bool) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.overrideUserInterfaceStyle = dark ? .dark : .light
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        settle(0.6)
    }

    private func realmManager() throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("video-preparation-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let manager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                           encryptionKey: nil))
        kept.append(manager)
        return manager
    }

    private func text(_ words: String, ours: Bool, at date: TimeInterval, chat: OCTChat, sender: String?) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.senderUniqueIdentifier = ours ? nil : sender
        message.dateInterval = date
        message.sortTimestamp = date
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = words
        messageText.isDelivered = ours
        message.messageText = messageText
        return message
    }

    /// Amina's conversation with two texts, on a screen in a window.
    private func conversation(dark: Bool) throws -> (ChatPrivateController, OCTChat) {
        let manager = try realmManager()
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "2B6B", count: 16)
        friend.capabilities2 = ""
        manager.add(friend)
        let chat = try XCTUnwrap(manager.getOrCreateChat(with: friend))
        let realm: RLMRealm = manager.realm
        let start: TimeInterval = 1_800_000_000
        realm.beginWriteTransaction()
        realm.add(try text("As-salamu alaykum! The video of the lesson is coming", ours: true, at: start, chat: chat, sender: nil))
        realm.add(try text("Wa alaykum as-salam, thank you", ours: false, at: start + 60, chat: chat,
                           sender: friend.uniqueIdentifier))
        chat.lastReadDateInterval = start + 120
        try realm.commitWriteTransaction()
        let user = OCTSubmanagerUserMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let delegate = QuietConversation()
        kept += [user, chats, objects, files, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerChats: chats,
                                           submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                           delegate: delegate)
        try show(screen, dark: dark)
        return (screen, chat)
    }

    /// A group still connecting, with a text of Amina's and one of ours, on a screen in a window.
    private func group(dark: Bool) throws -> (ChatGroupController, OCTChat) {
        let manager = try realmManager()
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 14
        chat.groupName = "Book club"
        chat.groupPeerCount = 2
        manager.add(chat)
        let realm: RLMRealm = manager.realm
        let start: TimeInterval = 1_800_000_000
        realm.beginWriteTransaction()
        let theirs = try text("Salam, everyone", ours: false, at: start, chat: chat, sender: nil)
        theirs.groupSenderPeerId = 7
        theirs.messageText?.groupPeerName = "Amina"
        realm.add(theirs)
        realm.add(try text("The video of the lesson is coming", ours: true, at: start + 60, chat: chat, sender: nil))
        chat.lastReadDateInterval = start + 120
        try realm.commitWriteTransaction()
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.connectingGroups.insert(chat.groupNumber)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietGroup()
        kept += [groups, objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerGroups: groups,
                                         submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                         submanagerUser: user, delegate: delegate)
        try show(screen, dark: dark)
        return (screen, chat)
    }

    private final class QuietConversation: ChatPrivateControllerDelegate {
        func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
        func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
        func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
        func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                          dataSource: QuickLookPreviewControllerDataSource,
                                                          selectedIndex: Int) {}
        func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
        func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
        func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
    }

    private final class QuietGroup: ChatGroupControllerDelegate {
        func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
        func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
        func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
        func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
    }
}
