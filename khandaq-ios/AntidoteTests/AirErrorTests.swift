// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 Errors and confirmations (redesign stage 3, E21): every error says what failed and what to do, never
 a bare "Error" or "Internal error"; an error without a code, or with a code this build does not know,
 still has words and never crashes; the technical code waits under "Details" and stays out of the
 words; a confirmation comes from below with the verb on its button.
 */
class AirErrorTests: XCTestCase {
    private let bare = [String(localized: "error_title"),
                        String(localized: "error_internal_message"),
                        String(localized: "error_general_unknown_message")]

    func testEveryErrorSaysWhatFailedEvenWithoutACode() {
        for type in ErrorHandlerType.allCases {
            guard let alert = errorAlert(for: type, error: nil) else {
                XCTFail("\(type) says nothing")
                continue
            }
            XCTAssertFalse(alert.title.isEmpty, "\(type) has no title")
            XCTAssertFalse(bare.contains(alert.title), "\(type) is titled \(alert.title)")
            XCTAssertFalse(bare.contains(alert.message ?? ""), "\(type) says \(alert.message ?? "")")
            XCTAssertNil(alert.details, "\(type) has details without an error")
        }
    }

    func testACodeThisBuildDoesNotKnowNeitherCrashesNorShows() {
        let unknown = NSError(domain: "KhandaqTestDomain", code: 9_999, userInfo: nil)
        for type in ErrorHandlerType.allCases {
            guard let alert = errorAlert(for: type, error: unknown) else {
                XCTFail("\(type) says nothing")
                continue
            }
            XCTAssertFalse(bare.contains(alert.title), "\(type) is titled \(alert.title)")
            XCTAssertEqual(alert.details, "KhandaqTestDomain 9999", "\(type) loses the code")
            for words in [alert.title, alert.message ?? ""] {
                XCTAssertFalse(words.contains("9999"), "\(type) shows the code in its words")
                XCTAssertFalse(words.contains("KhandaqTestDomain"), "\(type) shows the domain in its words")
            }
        }
    }

    func testAKnownCodeKeepsItsSentenceUnderTheTitleOfTheOperation() {
        let tooLong = NSError(domain: "me.dvor.objcTox.OCTToxErrorDomain", code: OCTToxErrorFriendAdd.tooLong.rawValue, userInfo: nil)
        let alert = errorAlert(for: .toxAddFriend, error: tooLong)
        XCTAssertEqual(alert?.title, String(localized: "error_failed_add_contact"))
        XCTAssertEqual(alert?.message, String(localized: "error_contact_request_too_long"))
        XCTAssertEqual(alert?.details, "me.dvor.objcTox.OCTToxErrorDomain \(OCTToxErrorFriendAdd.tooLong.rawValue)")
    }

    func testAnEmptyErrorAsksToTryAgainAndToSupportOnlyWithACode() {
        XCTAssertEqual(errorAlert(for: .routeAudioToSpeaker, error: nil)?.message, String(localized: "error_try_again_message"))
        let code = NSError(domain: "KhandaqTestDomain", code: 1, userInfo: nil)
        XCTAssertEqual(errorAlert(for: .routeAudioToSpeaker, error: code)?.message, String(localized: "error_try_again_support_message"))
        XCTAssertEqual(errorAlert(for: .routeAudioToSpeaker, error: nil)?.title, String(localized: "error_failed_speaker"))
    }

    func testAGroupFileThePersonCancelledSaysNothing() {
        let cancelled = NSError(domain: "OCTNgcGroupFileTransferErrorDomain", code: 4, userInfo: nil)
        XCTAssertNil(errorAlert(for: .sendFileToFriend, error: cancelled))
        let tooLarge = NSError(domain: "OCTNgcGroupFileTransferErrorDomain", code: 1, userInfo: nil)
        XCTAssertEqual(errorAlert(for: .sendFileToFriend, error: tooLarge)?.title, String(localized: "error_failed_send_file"))
        XCTAssertEqual(errorAlert(for: .sendFileToFriend, error: tooLarge)?.message, String(localized: "group_file_too_large"))
    }

    func testASentenceAloneIsTheTitle() {
        let words = UIAlertController.errorWords(message: String(localized: "group_file_send_failed"))
        XCTAssertEqual(words.title, String(localized: "group_file_send_failed"))
        XCTAssertNil(words.message)

        let empty = UIAlertController.errorWords(message: String(localized: "error_internal_message"))
        XCTAssertEqual(empty.title, String(localized: "error_failed_generic"))
        XCTAssertEqual(empty.message, String(localized: "error_try_again_message"))
    }

    func testAConfirmationComesFromBelowWithTheVerbOnItsButton() {
        let sheet = AirConfirm.sheet(title: "Delete the chat?",
                                     message: "The conversation will be deleted from this device; the contact stays.",
                                     verb: "Delete",
                                     source: nil) {}
        XCTAssertEqual(sheet.preferredStyle, .actionSheet)
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" }, ["Delete", String(localized: "alert_cancel")])
        XCTAssertEqual(sheet.actions.first?.style, .destructive)
        XCTAssertEqual(sheet.actions.last?.style, .cancel)

        let quiet = AirConfirm.sheet(title: nil, message: nil, verb: "Log out", style: .default, source: nil) {}
        XCTAssertEqual(quiet.actions.first?.style, .default)
    }

    /// Inbox #51: iOS 27 shows the iOS 26 design whatever the app asks, and a confirmation is a popover there, by its
    /// source. A question of a whole screen (Log out, Remove contact, Import a profile) took the screen's bounds for its
    /// source and stood squeezed in the navigation bar over the title; one anchored to a control stood as a narrow
    /// see-through popover by it, without its Cancel (TF 143033). On a phone a question has no source now and comes up
    /// from below with its Cancel. On an iPad, which needs a source, it points at its control, or from below without an
    /// arrow at a whole screen, or at a bar button.
    func testAQuestionComesFromBelowOnAPhoneAndPointsAtItsSourceOnAnIpad() throws {
        let screen = UIViewController()
        let navigation = UINavigationController(rootViewController: UIViewController())
        ThemeChrome.apply(to: navigation, theme: ThemeAppearance.resolvedTheme())
        navigation.pushViewController(screen, animated: false)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = navigation
        window.isHidden = false
        defer {
            navigation.presentedViewController?.dismiss(animated: false, completion: nil)
            window.isHidden = true
        }
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        let control = UIButton(type: .system)
        control.frame = CGRect(x: 16, y: 240, width: 160, height: 44)
        screen.view.addSubview(control)

        let byControl = AirConfirm.sheet(title: "Turn UDP off?", message: nil, verb: "Turn off", source: control) {}
        XCTAssertNil(byControl.popoverPresentationController?.sourceView, "a popover by its control on a phone")
        XCTAssertEqual(byControl.actions.map { $0.style }, [.destructive, .cancel])

        // A question as an iPad presents it: in a popover (an action sheet has none on a phone of the compatible design).
        func ipadSheet() -> UIViewController {
            let sheet = UIViewController()
            sheet.modalPresentationStyle = .popover
            return sheet
        }
        let atControl = ipadSheet()
        AirConfirm.place(atControl, at: control, idiom: .pad)
        let controlPopover = try XCTUnwrap(atControl.popoverPresentationController)
        XCTAssertTrue(controlPopover.sourceView === control)
        XCTAssertEqual(controlPopover.sourceRect, control.bounds)
        let atScreen = ipadSheet()
        AirConfirm.place(atScreen, at: screen.view, idiom: .pad)
        let screenPopover = try XCTUnwrap(atScreen.popoverPresentationController)
        XCTAssertTrue(screenPopover.sourceView === screen.view)
        XCTAssertEqual(screenPopover.sourceRect, CGRect(x: screen.view.bounds.midX, y: screen.view.bounds.maxY, width: 0, height: 0))
        XCTAssertEqual(screenPopover.permittedArrowDirections, [])
        let item = UIBarButtonItem(title: "Delete", style: .plain, target: nil, action: nil)
        let atItem = ipadSheet()
        AirConfirm.place(atItem, at: nil, barButtonItem: item, idiom: .pad)
        XCTAssertTrue(try XCTUnwrap(atItem.popoverPresentationController).barButtonItem === item)
        let onPhone = ipadSheet()
        AirConfirm.place(onPhone, at: control, barButtonItem: item, idiom: .phone)
        XCTAssertNil(onPhone.popoverPresentationController?.sourceView)
        XCTAssertNil(onPhone.popoverPresentationController?.barButtonItem)

        let sheet = AirConfirm.sheet(title: "Log out?", message: "The profile stays on this iPhone.", verb: "Log out",
                                     style: .default, source: screen.view) {}
        XCTAssertNil(sheet.popoverPresentationController?.sourceView, "a popover over the title on a phone")
        screen.present(sheet, animated: false, completion: nil)
        let deadline = Date().addingTimeInterval(5)
        while (navigation.presentedViewController == nil || navigation.presentedViewController?.isBeingPresented == true)
                  && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertTrue(navigation.presentedViewController === sheet, "the question was not shown")
        let frame = sheet.view.convert(sheet.view.bounds, to: window)
        XCTAssertGreaterThanOrEqual(frame.minY, navigation.navigationBar.frame.maxY - 0.5, "over the title")
        XCTAssertLessThanOrEqual(frame.maxY, window.bounds.maxY + 0.5, "below the screen")
    }
}
