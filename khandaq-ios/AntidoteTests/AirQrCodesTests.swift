// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CoreImage
import XCTest
@testable import Antidote

/// KHANDAQ (parity CNT-03): the QR codes of one picture are read as docs/LINKS.md section 7 says, by the cases of
/// tools/links/qr_vectors.json read from the checkout: the first code that says something wins, and an ID or a key is
/// never taken out of other words, another site's address or a link that was refused. Import appearance, the command
/// line, Join a group and New contact each take what they can of it. The codes are drawn here, never a camera's.
final class AirQrCodesTests: XCTestCase {
    /// A Tox ID whose checksum holds and the key of a group, as the vectors have them.
    static let id = "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A"
    static let groupKey = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604"
    /// A person's link without a name, a group's link, and a person's link cut short, which is damaged.
    static let personLink = "https://khandaq.org/u#1." + AirQrCodesTests.id + ".AE7226"
    static let groupLink = "https://khandaq.org/g#1." + AirQrCodesTests.groupKey + ".U3R1ZHkgY2lyY2xl.71EDFE"
    static let cutLink = "https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127"
    /// What the code of a router says: nothing of ours.
    static let wifi = "WIFI:S:home;T:WPA;P:secret;;"
    /// Your own ID on New contact: a key no code here holds.
    static let ownAddress = String(repeating: "7F", count: 32) + "00C0FFEEFF2E"

    private var window: UIWindow?
    private var kept: [AnyObject] = []

    override func tearDown() {
        window?.isHidden = true
        window = nil
        kept = []
        super.tearDown()
    }

    // MARK: - Import appearance

    /// The router gets the link of ours the codes hold: the word of a link, out of the words around it, or of the first
    /// link of ours refused when none opens, a look's among them, which the router reads itself; nothing for an ID, a
    /// key or a code not ours, which is no link.
    func testImportAppearanceHandsTheRouterTheLinkOfOursTheCodesHold() throws {
        for item in try AirQrCodesTests.cases() {
            let scanned = AirAppearanceImport.scanned(item.texts)
            switch item.outcome {
                case "link":
                    let word = try XCTUnwrap(scanned, item.id)
                    XCTAssertEqual(KhandaqLink.parse(word).target?.canonical, item.expect["canonical"] as? String,
                                   item.id)
                case "refused":
                    let word = try XCTUnwrap(scanned, item.id)
                    XCTAssertEqual(AirQrCodesTests.message(of: word), item.expect["message"] as? String, item.id)
                default:
                    XCTAssertNil(scanned, item.id)
            }
        }
        let head = "1." + KQExchange.base64url(Data(#"{"theme":"ink"}"#.utf8))
        let look = "https://khandaq.org/a#" + head + "." + KhandaqLink.linkCheck(kind: "a", head: head)
        XCTAssertEqual(AirAppearanceImport.scanned(["Our look: " + look + "."]), look,
                       "a look's link, not the words around it")
    }

    // MARK: - The command line

    /// A bare key read from a code stands on the command line as if pasted there, and the line offers what 64
    /// characters may be.
    func testABareKeyFromACodeStandsOnTheCommandLineAsIfPasted() throws {
        let list = try commandLine()
        let line = try XCTUnwrap(AirQrCodesTests.find("air.command", in: list.view) as? UITextField)
        list.takeScanned(AirQrCodesTests.groupKey)
        XCTAssertEqual(line.text, AirQrCodesTests.groupKey)
    }

    // MARK: - Join a group, from a photo

    /// A photo of a code not ours, a Wi-Fi password or an ID among words, puts nothing in the key field: Join a group
    /// says what a key is.
    func testJoinTakesNothingFromAPhotoOfACodeNotOurs() throws {
        for text in [AirQrCodesTests.wifi, "My ID is " + AirQrCodesTests.id] {
            let screen = join()
            screen.takeQrPhoto(try AirQrCodesTests.photo([text]))
            let field = try keyField(of: screen)
            XCTAssertEqual(field.text, "", text)
            let toast = try XCTUnwrap(AirQrCodesTests.find("air.toast", in: screen.view), text)
            XCTAssertTrue(AirQrCodesTests.texts(in: toast).contains(String(localized: "air_join_key_not_key")), text)
        }
    }

    /// A person's link read in Join a group puts their ID in the key field, which says it is a person's.
    func testJoinPutsTheIdOfAPersonsLinkInTheField() throws {
        let screen = join()
        screen.takeQrPhoto(try AirQrCodesTests.photo([AirQrCodesTests.personLink]))
        let field = try keyField(of: screen)
        XCTAssertEqual(field.text, AirKeyFormat.lines(AirQrCodesTests.id))
        let note = try XCTUnwrap(AirQrCodesTests.find("air.joinGroup.keyNote", in: screen.view))
        XCTAssertTrue(AirQrCodesTests.texts(in: note).contains(String(localized: "air_join_key_person")))
        XCTAssertNil(AirQrCodesTests.find("air.toast", in: screen.view))
    }

    /// A link of ours cut short says why, in the words of a damaged link, and the field keeps what it had.
    func testJoinSaysWhyALinkOfOursFromAPhotoDoesNotOpen() throws {
        let screen = join()
        screen.takeQrPhoto(try AirQrCodesTests.photo([AirQrCodesTests.cutLink]))
        let field = try keyField(of: screen)
        XCTAssertEqual(field.text, "")
        let toast = try XCTUnwrap(AirQrCodesTests.find("air.toast", in: screen.view))
        XCTAssertTrue(AirQrCodesTests.texts(in: toast).contains(KhandaqLink.Message.damaged.text))
    }

    /// Of two codes in one photo, the one that says something wins, whichever the system finds first.
    func testJoinTakesTheCodeOfOursBesideACodeNotOurs() throws {
        let screen = join()
        screen.takeQrPhoto(try AirQrCodesTests.photo([AirQrCodesTests.wifi, AirQrCodesTests.personLink]))
        let field = try keyField(of: screen)
        XCTAssertEqual(field.text, AirKeyFormat.lines(AirQrCodesTests.id))
    }

    // MARK: - What the codes of a picture give

    /// The limits of a picture are those of the vectors.
    func testTheLimitsAreThoseOfTheVectors() throws {
        let vectors = try AppearanceCascadeTests.json("tools/links/qr_vectors.json")
        XCTAssertEqual(vectors["contract_version"] as? Int, AirQrCodes.contractVersion)
        XCTAssertEqual(vectors["max_pixels"] as? Int, AirQrCodes.maxPixels)
        XCTAssertEqual(vectors["max_side"] as? Int, AirQrCodes.maxSide)
    }

    /// Each case gives what read_codes gives: the kind, the person or the group and the word of its link, the bare ID
    /// or key, why a link of ours was refused; nothing else.
    func testTheCodesOfAPictureGiveWhatTheVectorsSay() throws {
        let cases = try AirQrCodesTests.cases()
        XCTAssertEqual(Set(cases.map { $0.outcome }), ["link", "id", "key", "refused", "not_khandaq", "no_code"])
        for item in cases {
            let outcome = AirQrCodes.read(item.texts)
            XCTAssertEqual(outcome.kind.rawValue, item.outcome, item.id)
            switch item.outcome {
                case "link":
                    XCTAssertEqual(outcome.target?.kind, item.expect["kind"] as? String, item.id)
                    XCTAssertEqual(outcome.target?.canonical, item.expect["canonical"] as? String, item.id)
                    XCTAssertEqual(KhandaqLink.parse(outcome.text ?? "").target, outcome.target, item.id)
                    XCTAssertEqual(outcome.hex, outcome.target?.ident, item.id)
                    XCTAssertNil(outcome.value, item.id)
                    XCTAssertNil(outcome.message, item.id)
                case "id", "key":
                    let hex = item.expect[item.outcome == "id" ? "tox_id" : "key"] as? String
                    XCTAssertEqual(outcome, AirQrCodes.Outcome(outcome.kind, value: hex), item.id)
                    XCTAssertEqual(outcome.hex, hex, item.id)
                case "refused":
                    let message = item.expect["message"] as? String
                    XCTAssertEqual(outcome.message?.rawValue, message, item.id)
                    XCTAssertEqual(AirQrCodesTests.message(of: outcome.text ?? ""), message, item.id)
                    XCTAssertNil(outcome.target, item.id)
                    XCTAssertNil(outcome.hex, item.id)
                default:
                    XCTAssertEqual(outcome, AirQrCodes.Outcome(outcome.kind), item.id)
            }
        }
    }

    /// A text is a bare ID or key only of ASCII's hex digits, with nothing else but ASCII's white space.
    func testATextIsBareOnlyOfAsciiHexAndAsciiSpace() {
        XCTAssertEqual(AirQrCodes.bareHex(" ab\t12\r\n\u{0B}\u{0C}"), "AB12")
        XCTAssertEqual(AirQrCodes.bareHex(""), "")
        XCTAssertEqual(AirQrCodes.bareHex("ab-12"), "", "a dash")
        XCTAssertEqual(AirQrCodes.bareHex("ab\u{A0}12"), "", "a space that is not ASCII's")
        XCTAssertEqual(AirQrCodes.bareHex("\u{FF21}\u{FF22}12"), "", "letters of full width")
        XCTAssertEqual(AirQrCodes.bareHex("ab12g"), "")
    }

    /// A picture of more than 40 million pixels is refused, a size past what a number holds too.
    func testAPictureOfMoreThanFortyMillionPixelsIsRefused() {
        XCTAssertFalse(AirQrCodes.tooManyPixels(width: 8000, height: 5000))
        XCTAssertTrue(AirQrCodes.tooManyPixels(width: 8000, height: 5001))
        XCTAssertTrue(AirQrCodes.tooManyPixels(width: 40_000_001, height: 1))
        XCTAssertTrue(AirQrCodes.tooManyPixels(width: Int.max, height: 2))
    }

    /// The camera of the command line hands the router the link of ours, a refused one too, and puts a bare ID or key
    /// on the line; with no code of ours it does neither.
    func testTheCommandLineRoutesALinkOfOursAndLinesABareIdOrKey() throws {
        for item in try AirQrCodesTests.cases() {
            let scan = AirQrCodes.forCommandLine(item.texts)
            switch (item.outcome, scan) {
                case ("link", .some(.route(let word))):
                    XCTAssertEqual(KhandaqLink.parse(word).target?.canonical, item.expect["canonical"] as? String,
                                   item.id)
                case ("refused", .some(.route(let word))):
                    XCTAssertEqual(AirQrCodesTests.message(of: word), item.expect["message"] as? String, item.id)
                case ("id", _):
                    XCTAssertEqual(scan, .line(item.expect["tox_id"] as? String ?? ""), item.id)
                case ("key", _):
                    XCTAssertEqual(scan, .line(item.expect["key"] as? String ?? ""), item.id)
                case ("not_khandaq", _), ("no_code", _):
                    XCTAssertNil(scan, item.id)
                default:
                    XCTFail("\(item.id): \(String(describing: scan))")
            }
        }
        let link = AirQrCodesTests.personLink
        XCTAssertEqual(AirQrCodes.forCommandLine(["Add me: " + link + " please"]), .route(link))
        let cut = AirQrCodesTests.cutLink
        XCTAssertEqual(AirQrCodes.forCommandLine([cut, AirQrCodesTests.wifi]), .route(cut))
        XCTAssertEqual(AirQrCodes.forCommandLine([AirQrCodesTests.groupKey.lowercased()]),
                       .line(AirQrCodesTests.groupKey))
        XCTAssertNil(AirQrCodes.forCommandLine(["My ID is " + AirQrCodesTests.id]))
    }

    // MARK: - Pictures

    /// A file whose header says it is more than 40 million pixels is refused there, and nothing of it is decoded.
    func testAPictureFileOverTheLimitIsRefusedBeforeItIsDecoded() throws {
        let url = try file(AirQrCodesTests.blackPng(width: 8000, height: 6000), named: "large.png")
        XCTAssertEqual(AirQrCodesTests.described(AirQrCodes.picture(at: url)), "too large")
        XCTAssertEqual(AirQrCodes.codes(inPictureAt: url), [])
    }

    /// A large picture is read with its longer side at 2560, its code with it.
    func testALargePictureFileIsReadWithItsLongerSideAtTheLimit() throws {
        let large = try AirQrCodesTests.picture([AirQrCodesTests.personLink], module: 20,
                                                size: CGSize(width: 5120, height: 2880))
        let url = try file(try AirQrCodesTests.png(large), named: "large.png")
        XCTAssertEqual(AirQrCodesTests.described(AirQrCodes.picture(at: url)), "read 2560x1440")
        XCTAssertEqual(AirQrCodes.codes(inPictureAt: url), [AirQrCodesTests.personLink])
    }

    /// A file that is no picture is not read.
    func testAFileThatIsNoPictureIsNotRead() throws {
        let url = try file(Data("not a picture".utf8), named: "words.png")
        XCTAssertEqual(AirQrCodesTests.described(AirQrCodes.picture(at: url)), "unreadable")
        XCTAssertEqual(AirQrCodes.codes(inPictureAt: url), [])
    }

    /// A picture the picker decoded is read by the same limits: one of more than 40 million pixels is not read, one of
    /// just 40 million is, its longer side at the limit.
    func testAPictureDecodedIsReadByTheSameLimits() throws {
        let code = try AirQrCodesTests.code(AirQrCodesTests.personLink, module: 20)
        let place = CGAffineTransform(translationX: 960 - code.extent.minX, y: 960 - code.extent.minY)
        let sizes: [(Int, [String])] = [(5000, [AirQrCodesTests.personLink]), (5001, [])]
        for (height, codes) in sizes {
            let ground = CIImage(color: CIColor(red: 1, green: 1, blue: 1))
                .cropped(to: CGRect(x: 0, y: 0, width: 8000, height: height))
            let picture = UIImage(ciImage: code.transformed(by: place).composited(over: ground))
            XCTAssertEqual(AirQrCodes.codes(in: picture), codes, "8000x\(height)")
        }
    }

    /// Every code of a picture is read, decoded or in a file, not only the first the system finds.
    func testEveryCodeOfAPictureIsRead() throws {
        let texts = [AirQrCodesTests.wifi, AirQrCodesTests.personLink]
        let picture = try AirQrCodesTests.picture(texts)
        XCTAssertEqual(Set(AirQrCodes.codes(in: UIImage(cgImage: picture))), Set(texts))
        let url = try file(try AirQrCodesTests.png(picture), named: "two.png")
        XCTAssertEqual(Set(AirQrCodes.codes(inPictureAt: url)), Set(texts))
    }

    /// A photo picked is read from its file when the picker gives one the system reads; from the picture the picker
    /// decoded only when it does not, and never when the file is over the limit.
    func testAPhotoIsReadFromItsFileWhenThePickerGivesOne() throws {
        let person = try AirQrCodesTests.photo([AirQrCodesTests.personLink])
        let large = try file(AirQrCodesTests.blackPng(width: 8000, height: 6000), named: "large.png")
        XCTAssertEqual(AirQrCodes.photoCodes(file: large, decoded: person), [], "over the limit")
        let words = try file(Data("not a picture".utf8), named: "words.png")
        XCTAssertEqual(AirQrCodes.photoCodes(file: words, decoded: person), [AirQrCodesTests.personLink])
        XCTAssertEqual(AirQrCodes.photoCodes(file: nil, decoded: person), [AirQrCodesTests.personLink])
        let texts = [AirQrCodesTests.wifi, AirQrCodesTests.groupKey]
        let two = try file(try AirQrCodesTests.png(try AirQrCodesTests.picture(texts)), named: "two.png")
        XCTAssertEqual(Set(AirQrCodes.photoCodes(file: two, decoded: nil)), Set(texts))
        XCTAssertEqual(AirQrCodes.photoCodes(file: nil, decoded: nil), [])
    }

    // MARK: - New contact

    /// New contact takes the ID of a person's link, and a bare ID or key as if pasted, whichever code holds it.
    func testNewContactTakesTheIdOfALinkOfOursOrABareIdOrKey() throws {
        let id = AirQrCodesTests.id
        let key = AirQrCodesTests.groupKey
        let takes: [([String], String)] = [
            ([AirQrCodesTests.personLink], id),
            ([AirQrCodesTests.cutLink, AirQrCodesTests.personLink], id),
            ([AirQrCodesTests.wifi, id.lowercased()], id),
            ([key.lowercased()], key),
        ]
        for (codes, hex) in takes {
            let screen = try newContact()
            XCTAssertTrue(screen.takeCodes(codes), "\(codes)")
            XCTAssertEqual(try idField(of: screen).text, AirToxId.grouped(hex), "\(codes)")
            XCTAssertNil(AirQrCodesTests.find("air.toast", in: screen.view), "\(codes)")
        }
    }

    /// New contact takes nothing from codes without an ID of their own: the camera reads on and says so. An ID in
    /// other words or in another site's address is not taken out, nor a group's key.
    func testNewContactTakesNothingFromCodesWithoutAnId() throws {
        let none: [[String]] = [
            [AirQrCodesTests.wifi],
            ["My ID is " + AirQrCodesTests.id],
            [AirQrCodesTests.groupLink],
            ["https://shop.example/u#1." + AirQrCodesTests.id + ".AE7226"],
            [],
        ]
        for codes in none {
            let screen = try newContact()
            XCTAssertFalse(screen.takeCodes(codes), "\(codes)")
            XCTAssertEqual(try idField(of: screen).text, "", "\(codes)")
            XCTAssertNil(AirQrCodesTests.find("air.toast", in: screen.view), "\(codes)")
        }
    }

    /// A link of ours that does not open is taken, so that the camera closes, and New contact says why in the words
    /// of the first one refused; the field keeps what it had.
    func testNewContactSaysWhyALinkOfOursDoesNotOpen() throws {
        var seen = 0
        for item in try AirQrCodesTests.cases() where ["cut", "newer", "cut-then-newer"].contains(item.id) {
            seen += 1
            let screen = try newContact()
            XCTAssertTrue(screen.takeCodes(item.texts), item.id)
            XCTAssertEqual(try idField(of: screen).text, "", item.id)
            let message = try XCTUnwrap(KhandaqLink.Message(rawValue: item.expect["message"] as? String ?? ""), item.id)
            let toast = try XCTUnwrap(AirQrCodesTests.find("air.toast", in: screen.view), item.id)
            XCTAssertTrue(AirQrCodesTests.texts(in: toast).contains(message.text), item.id)
        }
        XCTAssertEqual(seen, 3)
    }

    /// A photo is read whole, its file when the picker gives one; a photo of nothing New contact takes says there is
    /// no ID in it.
    func testNewContactReadsEveryCodeOfAPhoto() throws {
        let both = try newContact()
        both.takeQrPhoto(try AirQrCodesTests.photo([AirQrCodesTests.wifi, AirQrCodesTests.groupKey]))
        XCTAssertEqual(try idField(of: both).text, AirToxId.grouped(AirQrCodesTests.groupKey))
        XCTAssertNil(AirQrCodesTests.find("air.toast", in: both.view))

        let words = try newContact()
        words.takeQrPhoto(try AirQrCodesTests.photo(["My ID is " + AirQrCodesTests.id]))
        XCTAssertEqual(try idField(of: words).text, "")
        let toast = try XCTUnwrap(AirQrCodesTests.find("air.toast", in: words.view))
        XCTAssertTrue(AirQrCodesTests.texts(in: toast).contains(String(localized: "air_nc_wrong_qr")))

        let fromFile = try newContact()
        let person = try AirQrCodesTests.png(try AirQrCodesTests.picture([AirQrCodesTests.personLink]))
        fromFile.takeQrPhoto(nil, file: try file(person, named: "person.png"))
        XCTAssertEqual(try idField(of: fromFile).text, AirToxId.grouped(AirQrCodesTests.id))
    }

    // MARK: - Join a group, from the camera

    /// Join a group takes the key of a group's link or a bare key, and the ID of a person's link or a bare ID, which
    /// its note then says is a person's, whichever code holds it.
    func testJoinTakesAKeyOrAnIdFromALinkOfOursOrABareOne() throws {
        let id = AirQrCodesTests.id
        let key = AirQrCodesTests.groupKey
        let takes: [([String], String)] = [
            ([AirQrCodesTests.groupLink], key),
            (["khandaq:group:" + key.lowercased()], key),
            ([AirQrCodesTests.wifi, key], key),
            ([AirQrCodesTests.cutLink, AirQrCodesTests.groupLink], key),
            ([AirQrCodesTests.personLink], id),
            ([id], id),
        ]
        for (codes, hex) in takes {
            let screen = join()
            XCTAssertTrue(screen.takeCodes(codes), "\(codes)")
            XCTAssertEqual(try keyField(of: screen).text, AirKeyFormat.lines(hex), "\(codes)")
            XCTAssertNil(AirQrCodesTests.find("air.toast", in: screen.view), "\(codes)")
        }
    }

    /// Join a group takes nothing from codes without a key or an ID of their own: a key among words is not taken out.
    func testJoinTakesNothingFromCodesWithoutAKey() throws {
        let none: [[String]] = [
            [AirQrCodesTests.wifi],
            ["My ID is " + AirQrCodesTests.id],
            ["Join " + AirQrCodesTests.groupKey],
            [],
        ]
        for codes in none {
            let screen = join()
            XCTAssertFalse(screen.takeCodes(codes), "\(codes)")
            XCTAssertEqual(try keyField(of: screen).text, "", "\(codes)")
            XCTAssertNil(AirQrCodesTests.find("air.toast", in: screen.view), "\(codes)")
        }
    }

    /// A link of ours from the camera that does not open is taken, and Join a group says why.
    func testJoinSaysWhyALinkOfOursFromTheCameraDoesNotOpen() throws {
        var seen = 0
        for item in try AirQrCodesTests.cases() where ["cut", "newer"].contains(item.id) {
            seen += 1
            let screen = join()
            XCTAssertTrue(screen.takeCodes(item.texts), item.id)
            XCTAssertEqual(try keyField(of: screen).text, "", item.id)
            let message = try XCTUnwrap(KhandaqLink.Message(rawValue: item.expect["message"] as? String ?? ""), item.id)
            let toast = try XCTUnwrap(AirQrCodesTests.find("air.toast", in: screen.view), item.id)
            XCTAssertTrue(AirQrCodesTests.texts(in: toast).contains(message.text), item.id)
        }
        XCTAssertEqual(seen, 2)
    }

    // MARK: - The cameras and the picker

    /// The camera hands back what each code says; a code without text is an empty one.
    func testTheCameraHandsBackACodeWithoutTextAsEmpty() throws {
        let camera = try ForumTopicWiringTests.source("Antidote/QRScannerController.swift")
        XCTAssertTrue(camera.contains("$0.stringValue ?? \"\""))
        XCTAssertFalse(camera.contains("stringValue!"))
    }

    /// Each camera stops and closes only on codes its form took, and else says so and reads on once that is closed:
    /// New contact's and Join a group's ask their forms, the command line's goes by what the codes give.
    func testEachCameraClosesOnlyOnCodesItsFormTook() throws {
        let friends = try ForumTopicWiringTests.source("Antidote/FriendsTabCoordinator.swift")
        let asked = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(of: "func newContactScanQR(", in: friends))
        XCTAssertTrue(asked.contains("presentScanner(take: take)"))
        let contact = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(of: "func presentScanner(take:", in: friends))
        try ForumTopicWiringTests.assertInOrder(contact, [
            "if take(codes) {", "scanner.pauseScanning = true", "self.navigationController.dismiss(", "else {",
            "scanner.pauseScanning = true", "add_contact_wrong_qr", "scanner?.pauseScanning = false",
        ])

        let chats = try ForumTopicWiringTests.source("Antidote/ChatsTabCoordinator.swift")
        let sheet = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(of: "func presentJoinGroupSheet(", in: chats))
        XCTAssertTrue(sheet.contains("self.presentScanGroupQR(from: navigation, take: take)"))
        let group = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(of: "func presentScanGroupQR(", in: chats))
        try ForumTopicWiringTests.assertInOrder(group, [
            "if take(codes) {", "scanner.pauseScanning = true", "controller?.dismiss(", "else {",
            "scanner.pauseScanning = true", "group_join_invalid_qr", "scanner?.pauseScanning = false",
        ])

        let line = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(of: "func chatListControllerDidRequestScan(",
                                                                      in: chats))
        try ForumTopicWiringTests.assertInOrder(line, [
            "guard let scan = AirQrCodes.forCommandLine(codes) else {", "KhandaqLink.Message.notKhandaq.text",
            "scanner?.pauseScanning = false", "scanner.pauseScanning = true", "controller?.dismiss(",
            "case .route(let link):", "KhandaqLinkRouter.shared.receive(link)", "case .line(let hex):",
            "controller?.takeScanned(hex)",
        ])
    }

    /// The forms hand the camera's codes to takeCodes, and a photo picked to takeQrPhoto with its file.
    func testTheFormsTakeTheCamerasCodesAndThePhotosFile() throws {
        for path in ["Antidote/AirNewContactScreen.swift", "Antidote/AirNewGroup.swift"] {
            let form = try ForumTopicWiringTests.source(path)
            let scan = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(of: "@objc private func scanTapped()",
                                                                          in: form), path)
            XCTAssertTrue(scan.contains("return self?.takeCodes(codes) ?? false"), path)
            let picked = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(
                of: "func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo",
                in: form), path)
            XCTAssertTrue(picked.contains("self.takeQrPhoto(info[UIImagePickerControllerOriginalImage] as? UIImage,\n"),
                          path)
            XCTAssertTrue(picked.contains("file: info[UIImagePickerControllerImageURL] as? URL)"), path)
        }
    }

    /// Join a group's camera is paused and freed once it closes on codes its form took, and freed once Cancel closes
    /// it: a camera that stayed alive would turn on again, with nothing of it on the screen, each time the app comes
    /// back to the foreground. The stack keeps the camera instead of showing it, so that it asks for no camera.
    func testTheCameraOfJoinAGroupIsPausedAndFreedOnceItCloses() throws {
        let stack = AirQrCodesTests.Presenting()
        let coordinator = try chatsTab(on: stack)
        var taken: [[String]] = []
        weak var gone: QRScannerController?
        try autoreleasepool {
            coordinator.presentScanGroupQR(from: stack, take: { codes in
                taken.append(codes)
                return true
            })
            let scanner = try AirQrCodesTests.scanner(shownBy: stack)
            gone = scanner
            scanner.didScanStringsBlock?([AirQrCodesTests.groupLink])
            XCTAssertTrue(scanner.pauseScanning, "closed unpaused")
            XCTAssertNil(stack.shown, "the camera did not close")
        }
        XCTAssertEqual(taken, [[AirQrCodesTests.groupLink]])
        AirQrCodesTests.letGo { gone }
        XCTAssertNil(gone, "the camera stays alive after it closed")

        weak var cancelled: QRScannerController?
        try autoreleasepool {
            coordinator.presentScanGroupQR(from: stack, take: { _ in true })
            let scanner = try AirQrCodesTests.scanner(shownBy: stack)
            cancelled = scanner
            scanner.cancelBlock?()
            XCTAssertNil(stack.shown, "Cancel did not close the camera")
        }
        AirQrCodesTests.letGo { cancelled }
        XCTAssertNil(cancelled, "the camera stays alive after Cancel closed it")
    }

    /// New contact's camera, as Join a group's: paused and freed once it closes on codes its form took, and freed once
    /// Cancel closes it.
    func testTheCameraOfNewContactIsPausedAndFreedOnceItCloses() throws {
        let stack = AirQrCodesTests.Presenting()
        let realmManager = try profile()
        let manager = ContactsManager(realm: realmManager.realm)
        let coordinator = FriendsTabCoordinator(theme: ThemeAppearance.resolvedTheme(), toxManager: manager,
                                                navigationController: stack)
        let form = AirNewContactController(submanagerFriends: manager.friends, submanagerObjects: manager.objects,
                                           submanagerGroups: manager.groups, ownAddress: AirQrCodesTests.ownAddress,
                                           prefilled: nil)
        kept += [realmManager, manager, coordinator, form]
        var taken: [[String]] = []
        weak var gone: QRScannerController?
        try autoreleasepool {
            coordinator.newContactScanQR(form, take: { codes in
                taken.append(codes)
                return true
            })
            let scanner = try AirQrCodesTests.scanner(shownBy: stack)
            gone = scanner
            scanner.didScanStringsBlock?([AirQrCodesTests.personLink])
            XCTAssertTrue(scanner.pauseScanning, "closed unpaused")
            XCTAssertNil(stack.shown, "the camera did not close")
        }
        XCTAssertEqual(taken, [[AirQrCodesTests.personLink]])
        AirQrCodesTests.letGo { gone }
        XCTAssertNil(gone, "the camera stays alive after it closed")

        weak var cancelled: QRScannerController?
        try autoreleasepool {
            coordinator.newContactScanQR(form, take: { _ in true })
            let scanner = try AirQrCodesTests.scanner(shownBy: stack)
            cancelled = scanner
            scanner.cancelBlock?()
            XCTAssertNil(stack.shown, "Cancel did not close the camera")
        }
        AirQrCodesTests.letGo { cancelled }
        XCTAssertNil(cancelled, "the camera stays alive after Cancel closed it")
    }

    /// KHANDAQ (CNT-13): New contact opened from the page of Contacts, on that tab's own stack, goes from that stack
    /// once it is done (Done of "Request on its way", an offer from the line of a key that went), and the stack of
    /// Chats keeps its screens: it took the top of Chats away, a conversation open there, and left New contact.
    func testNewContactThatIsDoneGoesFromTheStackItStandsOn() throws {
        let chatsRoot = UIViewController()
        let conversation = UIViewController()
        let chats = UINavigationController(rootViewController: chatsRoot)
        chats.pushViewController(conversation, animated: false)
        let contacts = UINavigationController(rootViewController: UIViewController())
        let realmManager = try profile()
        let manager = ContactsManager(realm: realmManager.realm)
        let coordinator = FriendsTabCoordinator(theme: ThemeAppearance.resolvedTheme(), toxManager: manager,
                                                navigationController: chats)
        kept += [realmManager, manager, coordinator, chats, contacts]
        coordinator.showAddFriend(prefilledAddress: nil, animated: false, on: contacts)
        let form = try XCTUnwrap(contacts.topViewController as? AirNewContactController,
                                 "New contact is not on the stack of Contacts")
        coordinator.newContactDidFinish(form)
        AirQrCodesTests.letGo { contacts.viewControllers.contains(form) ? form : nil }
        XCTAssertFalse(contacts.viewControllers.contains(form), "New contact stays on the stack of Contacts")
        XCTAssertEqual(chats.viewControllers, [chatsRoot, conversation], "the stack of Chats lost a screen")
    }

    // MARK: - Screens

    private func show(_ controller: UIViewController) {
        let frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        let window: UIWindow
        if let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first {
            window = UIWindow(windowScene: scene)
            window.frame = frame
        }
        else {
            window = UIWindow(frame: frame)
        }
        window.rootViewController = controller
        window.isHidden = false
        self.window?.isHidden = true
        self.window = window
        controller.view.layoutIfNeeded()
    }

    private func join() -> AirJoinGroupController {
        let screen = AirJoinGroupController()
        show(UINavigationController(rootViewController: screen))
        screen.loadViewIfNeeded()
        screen.view.layoutIfNeeded()
        return screen
    }

    /// The key field of Join a group.
    private func keyField(of screen: AirJoinGroupController) throws -> UITextView {
        return try XCTUnwrap(AirQrCodesTests.find("air.joinGroup.key", in: screen.view) as? UITextView)
    }

    /// New contact over a profile of the test's own with nothing in it, on the screen.
    private func newContact() throws -> AirNewContactController {
        let realmManager = try profile()
        let realm: RLMRealm = realmManager.realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let friends = OCTSubmanagerFriendsMock()
        kept += [realmManager, objects, groups, friends]
        let screen = AirNewContactController(submanagerFriends: friends, submanagerObjects: objects,
                                             submanagerGroups: groups, ownAddress: AirQrCodesTests.ownAddress,
                                             prefilled: nil)
        show(screen)
        return screen
    }

    /// The field of New contact's ID.
    private func idField(of screen: AirNewContactController) throws -> UITextView {
        return try XCTUnwrap(AirQrCodesTests.find("air.newContact.id", in: screen.view) as? UITextView)
    }

    /// The Air list over a profile of the test's own with nothing in it: its command line.
    private func commandLine() throws -> ChatListController {
        let realmManager = try profile()
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        kept += [realmManager, groups, friends, chats, objects, user]
        let list = ChatListController(theme: ThemeAppearance.resolvedTheme(), submanagerChats: chats,
                                      submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends,
                                      submanagerUser: user)
        show(UINavigationController(rootViewController: list))
        list.loadViewIfNeeded()
        list.view.layoutIfNeeded()
        return list
    }

    /// Chats' coordinator over a profile of the test's own with nothing in it, its stack `stack`.
    private func chatsTab(on stack: UINavigationController) throws -> ChatsTabCoordinator {
        let realmManager = try profile()
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let files = OCTSubmanagerFilesMock()
        let coordinator = ChatsTabCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects,
                                              submanagerChats: chats, submanagerGroups: groups, submanagerFiles: files,
                                              submanagerUser: user, submanagerFriends: friends,
                                              navigationController: stack)
        kept += [realmManager, groups, friends, chats, objects, user, files, coordinator]
        return coordinator
    }

    /// A folder of the test's own, removed after the test.
    private func folder() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("qr-codes-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: directory)
        }
        return directory
    }

    /// A profile's database of the test's own.
    private func profile() throws -> OCTRealmManager {
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let database = try folder().appendingPathComponent("profile.realm")
        return try XCTUnwrap(realmManagerClass.init(databaseFileURL: database, encryptionKey: nil))
    }

    /// A file of the test's own holding `data`.
    private func file(_ data: Data, named name: String) throws -> URL {
        let url = try folder().appendingPathComponent(name)
        try data.write(to: url)
        return url
    }

    // MARK: - The cameras

    /// A stack that keeps what is put over it instead of showing it: a camera that never comes on the screen asks for
    /// no camera.
    final class Presenting: UINavigationController {
        private(set) var shown: UIViewController?

        override func present(_ viewControllerToPresent: UIViewController, animated flag: Bool,
                              completion: (() -> Void)? = nil) {
            shown = viewControllerToPresent
            completion?()
        }

        override func dismiss(animated flag: Bool, completion: (() -> Void)? = nil) {
            shown = nil
            completion?()
        }
    }

    /// The camera a coordinator put over `stack`, in its own navigation.
    static func scanner(shownBy stack: Presenting) throws -> QRScannerController {
        let navigation = try XCTUnwrap(stack.shown as? UINavigationController, "no camera")
        return try XCTUnwrap(navigation.viewControllers.first as? QRScannerController, "no camera")
    }

    /// Gives what UIKit lets go later up to 2 seconds of the main loop to go: what `held` names still here then is held
    /// by something.
    static func letGo(_ held: () -> AnyObject?) {
        let deadline = Date(timeIntervalSinceNow: 2)
        while held() != nil && Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
    }

    // MARK: - The vectors and the codes

    /// A case of tools/links/qr_vectors.json: the texts of the codes of one picture and what they give.
    struct Case {
        let id: String
        let texts: [String]
        let expect: [String: Any]

        var outcome: String {
            return expect["outcome"] as? String ?? ""
        }
    }

    /// The cases of tools/links/qr_vectors.json, from the checkout.
    static func cases() throws -> [Case] {
        let vectors = try AppearanceCascadeTests.json("tools/links/qr_vectors.json")
        let items = try XCTUnwrap(vectors["cases"] as? [[String: Any]])
        XCTAssertFalse(items.isEmpty)
        return try items.map { item in
            Case(id: try XCTUnwrap(item["id"] as? String),
                 texts: try XCTUnwrap(item["texts"] as? [String]),
                 expect: try XCTUnwrap(item["expect"] as? [String: Any]))
        }
    }

    /// What docs/LINKS.md section 4.1 says of a link of ours refused ("damaged", "update"); nil for one that opens or
    /// is none of ours.
    static func message(of link: String) -> String? {
        guard case .refused(let refusal, _) = KhandaqLink.parse(link), refusal.isOurs else {
            return nil
        }
        return refusal.message?.rawValue
    }

    /// The QR code of `text`, `module` points a module, with no ground.
    static func code(_ text: String, module: CGFloat) throws -> CIImage {
        let filter = try XCTUnwrap(CIFilter(name: "CIQRCodeGenerator"))
        filter.setValue(Data(text.utf8), forKey: "inputMessage")
        filter.setValue("M", forKey: "inputCorrectionLevel")
        return try XCTUnwrap(filter.outputImage).transformed(by: CGAffineTransform(scaleX: module, y: module))
    }

    /// The QR codes of `texts` side by side, `module` pixels a module, on a white ground with eight modules around
    /// each, as a photo of printed codes is; `size` makes the ground that large, the codes in its corner.
    static func picture(_ texts: [String], module: CGFloat = 10, size: CGSize? = nil) throws -> CGImage {
        let gap = module * 8
        var codes = CIImage.empty()
        var x = gap
        var height: CGFloat = 0
        for text in texts {
            let code = try AirQrCodesTests.code(text, module: module)
            let place = CGAffineTransform(translationX: x - code.extent.minX, y: gap - code.extent.minY)
            codes = code.transformed(by: place).composited(over: codes)
            x += code.extent.width + gap
            height = max(height, code.extent.height)
        }
        let bounds = CGRect(origin: .zero, size: size ?? CGSize(width: max(x, gap * 2), height: height + gap * 2))
        let framed = codes.composited(over: CIImage(color: CIColor(red: 1, green: 1, blue: 1)).cropped(to: bounds))
        return try XCTUnwrap(CIContext().createCGImage(framed, from: bounds))
    }

    /// A photo of the QR codes of `texts`, as the picker gives one decoded.
    static func photo(_ texts: [String]) throws -> UIImage {
        return UIImage(cgImage: try picture(texts))
    }

    /// The PNG of a picture.
    static func png(_ picture: CGImage) throws -> Data {
        return try XCTUnwrap(UIImagePNGRepresentation(UIImage(cgImage: picture)))
    }

    /// The PNG of a black picture `width` by `height`, one bit a pixel and its rows stored uncompressed, so that its
    /// file is as large as its rows: the system reads the size of such a file from its header, and refuses a small
    /// file whose header says its picture is far larger.
    static func blackPng(width: UInt32, height: UInt32) -> Data {
        let rows = [UInt8](repeating: 0, count: ((Int(width) + 7) / 8 + 1) * Int(height))
        // zlib: its header, the rows in stored blocks of at most 65535 bytes, the last one marked, and their Adler-32.
        var stream: [UInt8] = [0x78, 0x01]
        var start = 0
        repeat {
            let length = UInt16(min(Int(UInt16.max), rows.count - start))
            let inverse = ~length
            let last: UInt8 = start + Int(length) == rows.count ? 1 : 0
            stream += [last, UInt8(length & 0xFF), UInt8(length >> 8), UInt8(inverse & 0xFF), UInt8(inverse >> 8)]
            stream += rows[start..<(start + Int(length))]
            start += Int(length)
        } while start < rows.count
        stream += AirQrCodesTests.bigEndian(AirQrCodesTests.adler32(rows))
        // The size, a depth of one bit, grey, deflate, the one way of filtering and no interlace.
        var header = AirQrCodesTests.bigEndian(width)
        header += AirQrCodesTests.bigEndian(height)
        header += [1, 0, 0, 0, 0]
        var bytes: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]
        bytes += AirQrCodesTests.chunk("IHDR", header)
        bytes += AirQrCodesTests.chunk("IDAT", stream)
        bytes += AirQrCodesTests.chunk("IEND", [])
        return Data(bytes)
    }

    /// A chunk of PNG: the length of its data, its type, its data and the CRC-32 of its type and data.
    static func chunk(_ type: String, _ data: [UInt8]) -> [UInt8] {
        let typed = Array(type.utf8) + data
        var bytes = AirQrCodesTests.bigEndian(UInt32(data.count))
        bytes += typed
        bytes += AirQrCodesTests.bigEndian(AirQrCodesTests.crc32(typed))
        return bytes
    }

    static func bigEndian(_ value: UInt32) -> [UInt8] {
        return [24, 16, 8, 0].map { UInt8(truncatingIfNeeded: value >> UInt32($0)) }
    }

    /// The CRC-32 of PNG's chunks, a byte at a time, through what its eight steps make of each byte.
    static func crc32(_ bytes: [UInt8]) -> UInt32 {
        let steps: [UInt32] = (UInt32(0)..<256).map { byte -> UInt32 in
            var crc = byte
            for _ in 0..<8 {
                crc = (crc >> 1) ^ (0xEDB8_8320 & (0 &- (crc & 1)))
            }
            return crc
        }
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in bytes {
            crc = steps[Int((crc ^ UInt32(byte)) & 0xFF)] ^ (crc >> 8)
        }
        return ~crc
    }

    /// The Adler-32 of zlib's data.
    static func adler32(_ bytes: [UInt8]) -> UInt32 {
        var sum: UInt32 = 1
        var sumOfSums: UInt32 = 0
        for byte in bytes {
            sum = (sum + UInt32(byte)) % 65521
            sumOfSums = (sumOfSums + sum) % 65521
        }
        return (sumOfSums << 16) | sum
    }

    /// What a picture file was read as, in words a failure shows.
    static func described(_ picture: AirQrCodes.Picture) -> String {
        switch picture {
            case .read(let image):
                return "read \(image.width)x\(image.height)"
            case .tooLarge:
                return "too large"
            case .unreadable:
                return "unreadable"
        }
    }

    /// The first view under `root`, itself included, with the accessibility identifier.
    static func find(_ identifier: String, in root: UIView) -> UIView? {
        if root.accessibilityIdentifier == identifier {
            return root
        }
        for subview in root.subviews {
            if let found = find(identifier, in: subview) {
                return found
            }
        }
        return nil
    }

    /// The words a view shows, its own and those of the labels under it.
    static func texts(in root: UIView) -> [String] {
        let own = (root as? UILabel)?.text.map { [$0] } ?? []
        return own + root.subviews.flatMap { texts(in: $0) }
    }
}

/// Stands in for OCTManager: the coordinator of Contacts keeps it, and its camera asks nothing of it.
private final class ContactsManager: NSObject, OCTManager {
    let bootstrap: OCTSubmanagerBootstrap = OCTSubmanagerBootstrapMock()
    let calls: OCTSubmanagerCalls = OCTSubmanagerCallsMock()
    let chats: OCTSubmanagerChats
    let files: OCTSubmanagerFiles = OCTSubmanagerFilesMock()
    let friends: OCTSubmanagerFriends
    let groups: OCTSubmanagerGroups
    let objects: OCTSubmanagerObjects
    let user: OCTSubmanagerUser = OCTSubmanagerUserMock()

    init(realm: RLMRealm) {
        chats = OCTSubmanagerChatsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = realm
        self.friends = friends
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        self.groups = groups
        objects = OCTSubmanagerObjectsMock(realm: realm)
        super.init()
    }

    func configuration() -> OCTManagerConfiguration {
        return OCTManagerConfiguration()
    }

    func exportToxSaveFile() throws -> String {
        return ""
    }

    func changeEncryptPassword(_ newPassword: String, oldPassword: String) -> Bool {
        return false
    }

    func isManagerEncrypted(withPassword password: String) -> Bool {
        return false
    }

    func setIdleIteration(allowed: Bool) {}
    func holdToxcorePace() {}
}
