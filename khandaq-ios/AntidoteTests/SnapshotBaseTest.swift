// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

class SnapshotBaseTest: FBSnapshotTestCase {
    var theme: Theme!

    var image: UIImage {
        get {
            let bundle = Bundle(for: type(of: self))
            return UIImage(named: "icon", in:bundle, compatibleWith: nil)!
        }
    }

    override func setUp() {
        super.setUp()
        TestRunTrail.shared.start()

        // Reference images belong in the repository next to this file, not inside the built test
        // bundle — that default is why every snapshot test failed with "reference image not found".
        // Derived from #file so it holds no matter how the tests are launched (scheme environment
        // variables do not reach the test process when the scheme reuses the launch action's).
        let referenceDir = URL(fileURLWithPath: #file)
                .deletingLastPathComponent()
                .appendingPathComponent("ReferenceImages")
                .path
        setenv("FB_REFERENCE_IMAGE_DIR", referenceDir, 1)

        // Re-record after a deliberate visual change: FB_RECORD_MODE=1 in the scheme's test action.
        recordMode = (ProcessInfo.processInfo.environment["FB_RECORD_MODE"] == "1")

        // The reference images are English. Without pinning the language the snapshots render in
        // whatever the machine/simulator happens to be set to (a QA pass left this one on ru/ar) and
        // every text-bearing cell "differs from the reference" for no reason at all.
        // Only the string lookup is pinned — AppLanguage.set() would also force a layout direction on
        // UIView.appearance(), which is exactly what verifyView() flips per snapshot.
        if let english = Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)) {
            Bundle.setLanguageBundle(english)
        }


        let filepath = Bundle.main.path(forResource: "default-theme", ofType: "yaml")!
        let yamlString = try! NSString(contentsOfFile:filepath, encoding:String.Encoding.utf8.rawValue) as String

        theme = try! Theme(yamlString: yamlString)
    }

    /// KHANDAQ (20.12.2026, main): on iOS 27 a test of the list of IOS27Pictures is skipped, with its reason.
    override func setUpWithError() throws {
        try super.setUpWithError()
        if let reason = IOS27Pictures.reasonToSkip(self) {
            throw XCTSkip(reason)
        }
    }

    /// KHANDAQ (20.12.2026, main): every picture of a test is compared here (FBSnapshotVerifyView), with the tolerance
    /// of this system (IOS27Pictures.tolerance) where the test asks for less.
    override func compareSnapshot(of view: UIView!, referenceImagesDirectory: String!, identifier: String!,
                                  tolerance: CGFloat) throws {
        try super.compareSnapshot(of: view, referenceImagesDirectory: referenceImagesDirectory, identifier: identifier,
                                  tolerance: max(tolerance, IOS27Pictures.tolerance))
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): the identifier of a picture of a navigation bar on this system. The bar of iOS 27
    /// is 54 points high (44 on iOS 26), its title lower and the actions of a conversation drawn on it, so its pictures
    /// are their own there, named for the system ("light-ios27", recorded on 27.2); those of iOS 26 keep their names.
    func perSystem(_ identifier: String) -> String {
        if #available(iOS 27.0, *) {
            return identifier + "-ios27"
        }
        return identifier
    }

    func verifyView(_ view: UIView) {
        FBSnapshotVerifyView(view, identifier: "normal")

        view.forceRightToLeft()
        FBSnapshotVerifyView(view, identifier: "right-to-left")
    }
}

/// KHANDAQ (20.12.2026, main): the pictures of the tests on iOS 27. iOS 26.5 is their gate: each picture there is the
/// reference pixel for pixel, every test runs; only the six pictures of Photos and videos of ChatGallerySnapshotTest
/// may differ there, in up to 26 pixels each (ChatGallerySnapshotTest.mediaTolerance, 30.12.2026), and the three
/// pictures of the recents while there are none of EmojiPanelSnapshotTest, in up to 9 pixels each (its
/// emptyRecentsTolerance, 01.01.2027). iOS 27 draws the same screens with their edges a step or two of a channel off
/// (27.2, window ihpb: 415 of the 561 pictures that differed, at most 0.30 % of their pixels): there, and only there, a
/// picture passes with up to 0.3 % of its pixels different (FBSnapshotTestCase's tolerance, the share of the pixels
/// that differ, whatever by how much). The tests whose pictures differ in more than that are skipped there, each with
/// its reason, all in the list below, so XCTest counts them; their pictures are checked on 26.5. Only the navigation
/// bars have pictures of their own on iOS 27 (perSystem: HeaderBarSnapshotTest and GroupHeaderSnapshotTest; and the
/// dossier's question of Clear history, whose popover iOS 27 alone draws).
enum IOS27Pictures {
    /// The share of a picture's pixels that may differ on this system.
    static var tolerance: CGFloat {
        if #available(iOS 27.0, *) {
            return 0.003
        }
        return 0
    }

    enum Reason: String {
        /// 14 pictures: the height of the cell, so the size of the picture.
        case taller = "iOS 27 fits the cell 2 to 3 pixels taller, so its picture has another size (27.2)"
        /// 105 pictures: from 0.33 to 63 % of the picture.
        case otherwise = "iOS 27 draws this screen otherwise in more than 0.3 % of its picture (27.2)"
        /// 29 pictures: under 0.3 % of the picture, but by more than a step or two of a channel.
        case detail = "iOS 27 draws a detail of this picture otherwise, by more than the edges' step (27.2)"
    }

    /// The tests skipped on iOS 27, by "class.test" (window ihpb, 27.2: 68 tests, 146 pictures past the tolerance; since,
    /// the two of the list of what a search found, inbox #181, window list1: 1.5 % of each, the list 8 points lower
    /// under the taller field of the system's search, its rows the same; and New call and the contacts to invite, inbox
    /// #127, window two1: 11 to 37 % of each, the list 54 points lower).
    ///
    /// Those 54 points are the height of the status bar, and only a picture has them (window top1, 26.5 and 27.2). The
    /// window of a picture has no scene, and iOS 27 keeps that height free at its top however low it is, iOS 26 only in
    /// a window as tall as a phone. In the app the list begins as far under the bar on both: 8 points in New call (its
    /// search; window newcallb), 27.3 in Invite, 16 in New group.
    static let skipped: [String: Reason] = [
        "AirRowDensityTests.testTheCompactRowAtTheUsualAndTheLargestTextSize": .taller,
        "ChatListCellSnapshotTest.testAPinnedChatWithALongName": .taller,
        "ChatListCellSnapshotTest.testAPinnedChatWithALongNameInTheDark": .taller,
        "ChatListCellSnapshotTest.testDefault": .taller,
        "ChatListCellSnapshotTest.testLongMessage": .taller,
        "ChatListCellSnapshotTest.testUnread": .taller,
        "ChatMovableDateCellSnapshotTest.testDefault": .taller,
        "ChatMovableDateCellSnapshotTest.testPanned": .taller,
        "AirGroupScreensSnapshotTest.testGroupSettingsOfTheFounder": .otherwise,
        "AirGroupScreensSnapshotTest.testMemberRowsOnOnePlate": .otherwise,
        "AirGroupScreensSnapshotTest.testTheInviteList": .otherwise,
        "AirGroupScreensSnapshotTest.testTheMembersScreen": .otherwise,
        "AirGroupScreensSnapshotTest.testTheMembersScreenInArabic": .otherwise,
        "AirGroupScreensSnapshotTest.testThePasswordAskedFromBelow": .otherwise,
        "AirGroupScreensSnapshotTest.testThePasswordRefusedFromBelow": .otherwise,
        "ChatEditingBarSnapshotTest.testTheSelectBar": .otherwise,
        "ChatEditingBarSnapshotTest.testTheSelectBarInArabic": .otherwise,
        "ChatGallerySnapshotTest.testFilesAndVoiceMessages": .otherwise,
        "ChatGallerySnapshotTest.testInArabic": .otherwise,
        "ChatGallerySnapshotTest.testPhotosAndVideos": .otherwise,
        "ChatGallerySnapshotTest.testTheNewestDayAsAMosaic": .otherwise,
        "ChatPickRowsSnapshotTest.testNewCall": .otherwise,
        "ChatPickRowsSnapshotTest.testTheContactsToInvite": .otherwise,
        "ChatPickRowsSnapshotTest.testTheForwardPicker": .otherwise,
        "ChatPickRowsSnapshotTest.testTheGroupsOfAFileOpenedInKhandaq": .otherwise,
        "ChatPreviewSnapshotTest.testAGroupsPreviewInTheDark": .otherwise,
        "ChatPreviewSnapshotTest.testAGroupsPreviewNamesItsAuthors": .otherwise,
        "ChatPreviewSnapshotTest.testAPreviewQuotesRepliesAndShowsPhotos": .otherwise,
        "ChatPreviewSnapshotTest.testAPreviewShowsVideosAndPlaces": .otherwise,
        "ChatPreviewSnapshotTest.testAPreviewShowsVideosAndPlacesInTheDark": .otherwise,
        "ChatSearchSnapshotTest.testTheListOfWhatTheSearchOfAGroupFound": .otherwise,
        "ChatSearchSnapshotTest.testTheListOfWhatTheSearchOfAGroupFoundInTheDark": .otherwise,
        "ChatSearchSnapshotTest.testTheSearchOfAConversationWithOnePerson": .otherwise,
        "ChatSearchSnapshotTest.testTheSearchOfAConversationWithOnePersonInTheDark": .otherwise,
        "ChatSearchSnapshotTest.testTheSearchOfAGroup": .otherwise,
        "ChatSearchSnapshotTest.testTheSearchOfAGroupInTheDark": .otherwise,
        "SettingsScreensSnapshotTest.testAChatsWallpaperWithItsSolidColour": .otherwise,
        "SettingsScreensSnapshotTest.testAppearance": .otherwise,
        "SettingsScreensSnapshotTest.testAppearanceAtTheLargestInterfaceSize": .otherwise,
        "SettingsScreensSnapshotTest.testAppearanceInEveryThemeOnEverySide": .otherwise,
        "SettingsScreensSnapshotTest.testAppearanceInTheDarkOnTheNarrowestPhone": .otherwise,
        "SettingsScreensSnapshotTest.testCalls": .otherwise,
        "SettingsScreensSnapshotTest.testChatWallpaperAtAFitLine": .otherwise,
        "SettingsScreensSnapshotTest.testChats": .otherwise,
        "SettingsScreensSnapshotTest.testDataAndStorage": .otherwise,
        "SettingsScreensSnapshotTest.testHelp": .otherwise,
        "SettingsScreensSnapshotTest.testNetwork": .otherwise,
        "SettingsScreensSnapshotTest.testNotifications": .otherwise,
        "SettingsScreensSnapshotTest.testSounds": .otherwise,
        "SettingsScreensSnapshotTest.testTransfer": .otherwise,
        "AirEntryTextCellSnapshotTest.testGroupEntryOfAnUnconfirmedAuthorHasTheQuestionTile": .detail,
        "AirNetworkSnapshotTest.testTheBandOfARequestInTheDark": .detail,
        "AirRowDensityTests.testTheRowsOfTheChatListInArabic": .detail,
        "AirRowDensityTests.testTheRowsOfTheChatListInTheKitsLook": .detail,
        "CallScreenSnapshotTest.testWaitingForSomeoneOffline": .detail,
        "CallSelfViewScreenTest.testAnUprightScreenShowsYouUprightInAnUprightBox": .detail,
        "CallSelfViewScreenTest.testBackFromTheBackgroundYouStayUprightWhereYouLeftTheBox": .detail,
        "ChatContextMenuSnapshotTest.testAMediumIncomingMessageIsShownWhole": .detail,
        "ChatContextMenuSnapshotTest.testAShortIncomingMessageKeepsItsPlace": .detail,
        "ChatContextMenuSnapshotTest.testAVeryLongIncomingMessageShowsItsBeginningAndFades": .detail,
        "ChatContextMenuSnapshotTest.testAVeryLongOutgoingMessageInTheDark": .detail,
        "ChatContextMenuSnapshotTest.testTheMenuOfAMediumOutgoingMessageRisesOverTheKeyboardInTheDark": .detail,
        "ChatContextMenuSnapshotTest.testTheMenuOfAMessageWithALink": .detail,
        "ChatContextMenuSnapshotTest.testTheMenuOfAVeryLongMessageRisesOverTheKeyboard": .detail,
        "ChatContextMenuSnapshotTest.testTheMenuOfOurMessageWithALinkInTheDark": .detail,
        "ChatContextMenuSnapshotTest.testTheNewestOutgoingMessageRisesOverTheFieldInTheDark": .detail,
        "InAppBandKindsSnapshotTest.testTheBandOfARequest": .detail,
        "MediaScreensSnapshotTest.testThePreviewBeforeSending": .detail,
        "SettingsScreensSnapshotTest.testTheTextPreviewAtTheLargestSizeWithTheLargestScale": .detail,
        "SettingsScreensSnapshotTest.testTheTextPreviewInTheSystemsLatinAndNaskh": .detail,
        "YouScreenSnapshotTest.testYouAtTheLargestTextSize": .detail,
    ]

    /// Why `test` is skipped on this system, nil where it runs.
    static func reasonToSkip(_ test: XCTestCase) -> String? {
        guard #available(iOS 27.0, *) else {
            return nil
        }
        return skipped[key(of: test)].map { "\($0.rawValue); its pictures are checked on iOS 26.5" }
    }

    /// "class.test" of `test`, from XCTest's name of it, "-[Module.Class test]"; the selector of a test that throws
    /// ends in "AndReturnError:", taken off should it show there.
    static func key(of test: XCTestCase) -> String {
        let words = test.name.trimmingCharacters(in: CharacterSet(charactersIn: "-[]")).split(separator: " ")
        var method = words.last.map(String.init) ?? test.name
        let throwing = "AndReturnError:"
        if method.hasSuffix(throwing) {
            method.removeLast(throwing.count)
        }
        return "\(String(describing: type(of: test))).\(method)"
    }
}

/// KHANDAQ (20.12.2026): the list of IOS27Pictures holds on every system the tests run on: each entry a test of a
/// snapshot class (a test renamed would run on iOS 27 again and the count of the skipped would be wrong), and before
/// iOS 27 nothing skipped and no picture let differ.
final class IOS27PicturesTests: XCTestCase {
    func testEverySkippedTestIsATestOfASnapshotClass() {
        for key in IOS27Pictures.skipped.keys.sorted() {
            let parts = key.split(separator: ".").map(String.init)
            guard parts.count == 2 else {
                XCTFail("\(key): not class.test")
                continue
            }
            guard let type = NSClassFromString("AntidoteTests.\(parts[0])") as? SnapshotBaseTest.Type else {
                XCTFail("\(key): no snapshot class \(parts[0])")
                continue
            }
            let test = class_getInstanceMethod(type, NSSelectorFromString(parts[1]))
                ?? class_getInstanceMethod(type, NSSelectorFromString(parts[1] + "AndReturnError:"))
            XCTAssertNotNil(test, "\(key): no such test")
        }
    }

    func testATestIsKnownByItsClassAndItsMethod() {
        XCTAssertEqual(IOS27Pictures.key(of: self), "IOS27PicturesTests.testATestIsKnownByItsClassAndItsMethod")
    }

    func testOnlyIOS27SkipsATestOrLetsAPictureDiffer() {
        let listed = ChatListCellSnapshotTest(selector: NSSelectorFromString("testDefault"))
        XCTAssertEqual(IOS27Pictures.key(of: listed), "ChatListCellSnapshotTest.testDefault")
        XCTAssertNil(IOS27Pictures.reasonToSkip(self))
        if #available(iOS 27.0, *) {
            XCTAssertEqual(Double(IOS27Pictures.tolerance), 0.003, accuracy: 1e-9)
            XCTAssertNotNil(IOS27Pictures.reasonToSkip(listed))
        }
        else {
            XCTAssertEqual(Double(IOS27Pictures.tolerance), 0)
            XCTAssertNil(IOS27Pictures.reasonToSkip(listed))
        }
    }
}

/// KHANDAQ (TestFlight 143031): the classes whose tests ran in this process, in their order, from the first snapshot test
/// on. A test that fails on what an earlier test left behind (a keyboard still up) names the class that ran before it.
final class TestRunTrail: NSObject, XCTestObservation {
    static let shared = TestRunTrail()

    private var started = false
    private var classes: [String] = []

    func start() {
        guard !started else {
            return
        }
        started = true
        XCTestObservationCenter.shared.addTestObserver(self)
    }

    func testCaseDidFinish(_ testCase: XCTestCase) {
        let name = String(describing: type(of: testCase))
        if classes.last != name {
            classes.append(name)
        }
    }

    /// The class whose tests ran last before those of `testCase`, nil when the trail began after it.
    func classBefore(_ testCase: XCTestCase) -> String? {
        let name = String(describing: type(of: testCase))
        return classes.last { $0 != name }
    }
}

// KHANDAQ (calls stage, 26.11): not private, so the screenshots of the call stage mirror the whole
// screen the way an Arabic phone does.
extension UIView {
    /// The view and every view under it right to left as a phone in Arabic draws them: each view's
    /// semanticContentAttribute, as the in-app language turns them, and the direction of the traits, as the app gives
    /// its windows (AppLanguage.applyDirection): the window's when the view stands in a window of the test, the view's
    /// own otherwise. KHANDAQ (19.12.2026, main, the RTL audit): only the views were turned, so a picture from the right
    /// kept every glyph that mirrors (an arrow, a chevron, Reply) pointing as from the left, and the way back that
    /// pointed the wrong way on a phone in Arabic passed so.
    func forceRightToLeft() {
        turnEveryViewRightToLeft()
        if let window = window, window !== UIApplication.shared.delegate?.window ?? nil {
            AppLanguage.applyDirection(to: window, language: "ar")
        }
        else if #available(iOS 17.0, *) {
            traitOverrides.layoutDirection = .rightToLeft
        }
        if #available(iOS 17.0, *) {
            updateTraitsIfNeeded()
        }
    }

    private func turnEveryViewRightToLeft() {
        semanticContentAttribute = .forceRightToLeft
        for view in subviews {
            view.turnEveryViewRightToLeft()
        }
    }
}
