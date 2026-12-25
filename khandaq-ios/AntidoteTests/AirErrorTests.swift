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
        XCTAssertEqual(alert?.message, String(localized: "air_nc_message_too_long"))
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

        // KHANDAQ (task 23): the app runs on an iPad too, where the sheet points at its source.
        let onIpad = UIDevice.current.userInterfaceIdiom == .pad
        let byControl = AirConfirm.sheet(title: "Turn UDP off?", message: nil, verb: "Turn off", source: control) {}
        if onIpad {
            XCTAssertTrue(byControl.popoverPresentationController?.sourceView === control, "no place by its control on an iPad")
        }
        else {
            XCTAssertNil(byControl.popoverPresentationController?.sourceView, "a popover by its control on a phone")
        }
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

        let sheet = AirConfirm.sheet(title: "Log out?", message: "The profile stays on this device.", verb: "Log out",
                                     style: .default, source: screen.view) {}
        if onIpad {
            XCTAssertTrue(sheet.popoverPresentationController?.sourceView === screen.view, "no place on the screen on an iPad")
        }
        else {
            XCTAssertNil(sheet.popoverPresentationController?.sourceView, "a popover over the title on a phone")
        }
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

    /// KHANDAQ (MED-14, 25.12.2026): a navigation controller shown over a window with no screen in it, or a tab bar
    /// controller with none chosen, is itself what an alert comes over. The walk up to the top began again at the root
    /// of the window of the app from nothing, so it named a controller of another window, and with such a stack over
    /// the window of the app it went round for ever.
    func testAStackWithNoScreenShownOverAWindowIsWhatAnAlertComesOver() throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let root = UIViewController()
        window.rootViewController = root
        window.isHidden = false
        defer {
            root.dismiss(animated: false, completion: nil)
            window.isHidden = true
        }
        func settle(until done: () -> Bool) {
            let deadline = Date().addingTimeInterval(5)
            while !done() && Date() < deadline {
                RunLoop.current.run(until: Date().addingTimeInterval(0.02))
            }
        }

        for empty in [UINavigationController(), UITabBarController()] {
            root.present(empty, animated: false, completion: nil)
            settle { root.presentedViewController === empty && !empty.isBeingPresented }
            XCTAssertTrue(root.presentedViewController === empty, "a \(type(of: empty)) was not shown")
            let top = UIAlertController.visibleViewController(root)
            let what = top.map { "a \(type(of: $0))" } ?? "nothing"
            XCTAssertTrue(top === empty, "over a \(type(of: empty)) with no screen an alert came over \(what)")
            root.dismiss(animated: false, completion: nil)
            settle { root.presentedViewController == nil }
        }
    }

    /// KHANDAQ (task 23): a question that comes with no place (Delete and Remove in a row's menu of Air did) takes the
    /// screen it comes over on an iPad, which threw for an action sheet without one before iPadOS 26 and stands it in
    /// the middle as an alert since; one with its place keeps it, and a phone gets none.
    func testAQuestionWithoutAPlaceTakesTheScreenOnAnIpad() throws {
        // The view of a screen, as the list's is: a whole screen is pointed at from below at the middle of its bottom.
        let controller = UIViewController()
        let screen: UIView = controller.view
        screen.frame = CGRect(x: 0, y: 0, width: 820, height: 1180)
        let control = UIButton(type: .system)
        control.frame = CGRect(x: 16, y: 240, width: 160, height: 44)
        screen.addSubview(control)
        func popoverSheet() -> UIViewController {
            let sheet = UIViewController()
            sheet.modalPresentationStyle = .popover
            return sheet
        }

        let loose = popoverSheet()
        AirConfirm.placeIfLoose(loose, at: screen, idiom: .pad)
        let loosePopover = try XCTUnwrap(loose.popoverPresentationController)
        XCTAssertTrue(loosePopover.sourceView === screen, "a question with no place has none on an iPad")
        XCTAssertEqual(loosePopover.sourceRect, CGRect(x: 410, y: 1180, width: 0, height: 0))
        XCTAssertEqual(loosePopover.permittedArrowDirections, [])

        let byControl = popoverSheet()
        AirConfirm.place(byControl, at: control, idiom: .pad)
        AirConfirm.placeIfLoose(byControl, at: screen, idiom: .pad)
        XCTAssertTrue(byControl.popoverPresentationController?.sourceView === control, "the row it points at was taken away")

        let item = UIBarButtonItem(title: "Delete", style: .plain, target: nil, action: nil)
        let byItem = popoverSheet()
        AirConfirm.place(byItem, at: nil, barButtonItem: item, idiom: .pad)
        AirConfirm.placeIfLoose(byItem, at: screen, idiom: .pad)
        XCTAssertNil(byItem.popoverPresentationController?.sourceView)
        XCTAssertTrue(byItem.popoverPresentationController?.barButtonItem === item)

        let onPhone = popoverSheet()
        AirConfirm.placeIfLoose(onPhone, at: screen, idiom: .phone)
        XCTAssertNil(onPhone.popoverPresentationController?.sourceView)

        // The questions of Air's rows themselves: with the row, its place; without it, none until the list gives one.
        let row = UITableViewCell()
        let withRow = AirConfirm.sheet(title: "Delete the chat?", message: nil, verb: "Delete", source: row) {}
        AirConfirm.placeIfLoose(withRow, at: screen, idiom: .pad)
        if AirConfirm.pointsAtSource() {
            XCTAssertTrue(withRow.popoverPresentationController?.sourceView === row)
        }
    }
}

/**
 KHANDAQ (task 23, 06.12.2026): the iPad runs the app at its own size (TARGETED_DEVICE_FAMILY 1,2); it ran it as a
 scaled iPhone with black bars and huge buttons. It takes the phone's one stack with Air at its root, and the screens
 that stay upright on a phone turn with it. Run on an iPad simulator and on an iPhone one: each holds its own half.
 */
class TabletLayoutTests: XCTestCase {
    private var isPad: Bool {
        return UIDevice.current.userInterfaceIdiom == .pad
    }

    func testEveryDeviceTakesTheStackOfThePhone() {
        // The split of Antidote's iPad layout holds the screens from before the redesign.
        XCTAssertEqual(InterfaceIdiom.current(), .iPhone)
    }

    func testTheScreensUprightOnAPhoneTurnWithAnIpad() {
        let expected: UIInterfaceOrientationMask = isPad ? .all : .portrait
        let navigation = PortraitNavigationController(rootViewController: UIViewController())
        XCTAssertEqual(navigation.supportedInterfaceOrientations, expected)
        XCTAssertEqual(navigation.shouldAutorotate, isPad)
        let pin = EnterPinController(theme: ThemeAppearance.resolvedTheme(), state: .validatePin(validPin: "1234"))
        XCTAssertEqual(pin.supportedInterfaceOrientations, expected)
        XCTAssertEqual(pin.shouldAutorotate, isPad)
        XCTAssertEqual(InterfaceIdiom.uprightOnPhone, expected)
        XCTAssertEqual(InterfaceIdiom.turnsOnTablet, isPad)
    }

    /// The screens of sections (Settings, You, a dossier) stand in a column no wider than the text measure, in the
    /// middle of a wide screen; a phone keeps 16 from its edges (design/DESIGN.md "Air on the phone").
    func testTheScreensOfSectionsStandInAColumnOfTheTextMeasure() {
        for (size, width) in [(CGSize(width: 1180, height: 820), KQSize.textMeasure), (CGSize(width: 820, height: 1180), KQSize.textMeasure),
                              (CGSize(width: 390, height: 844), 358), (CGSize(width: 320, height: 568), 288)] {
            let settings = SettingsMainController(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: nil)
            let window = UIWindow(frame: CGRect(origin: .zero, size: size))
            window.rootViewController = settings
            window.isHidden = false
            settings.view.frame = window.bounds
            settings.view.layoutIfNeeded()
            let column = settings.column.convert(settings.column.bounds, to: settings.view)
            XCTAssertEqual(column.width, width, accuracy: 0.5, "\(size)")
            XCTAssertEqual(column.midX, size.width / 2, accuracy: 0.5, "\(size)")
            window.isHidden = true
        }
    }

    /// No words of the app call the device an iPhone: the app runs on an iPad too.
    func testNoWordsCallTheDeviceAnIphone() throws {
        for language in ["en", "ru", "ar", "zh"] {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                      forLocalization: language), language)
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String], language)
            let iphone = table.filter { _, value in
                ["iphone", "айфон", "ايفون", "آيفون"].contains { value.lowercased().contains($0) }
            }
            XCTAssertEqual(iphone.keys.sorted(), [], "\(language): words that say iPhone on an iPad")
        }
    }

    /// The words about the device the app runs on call it a device: on an iPad "this phone" is as wrong as "iPhone".
    /// The phone of the other person (a signal goes to their phone) stays a phone.
    func testTheWordsOfThisDeviceDoNotCallItAPhone() throws {
        let ownDevice = ["settings_longer_bg_mode_description", "air_you_delete_message_format",
                         "air_network_meaning_connecting", "air_network_meaning_offline", "air_compose_hint_self_offline",
                         "air_lock_no_answer", "air_you_logout_message_device", "air_signin_key_missing"]
        for language in ["en", "ru", "ar", "zh"] {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                      forLocalization: language), language)
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String], language)
            for key in ownDevice {
                let value = try XCTUnwrap(table[key], "\(language): no \(key)").lowercased()
                XCTAssertFalse(["phone", "телефон", "هاتف", "手机"].contains { value.contains($0) },
                               "\(language): \(key) calls this device a phone")
            }
        }
    }

    func testTheAppIsBuiltForTheIpad() throws {
        // The built Info.plist as it is written: a bundle reads the keys of its own device only.
        let url = try XCTUnwrap(Bundle.main.url(forResource: "Info", withExtension: "plist"))
        let info = try XCTUnwrap(PropertyListSerialization.propertyList(from: Data(contentsOf: url), options: [], format: nil)
                                     as? [String: Any])
        // UIDeviceFamily: 1 the iPhone, 2 the iPad.
        let families = try XCTUnwrap(info["UIDeviceFamily"] as? [Int])
        XCTAssertEqual(Set(families), [1, 2])
        // Every orientation on an iPad, and no full-screen-only switch that keeps it out of Split View.
        let orientations = info["UISupportedInterfaceOrientations~ipad"] as? [String] ?? []
        XCTAssertEqual(Set(orientations), ["UIInterfaceOrientationPortrait", "UIInterfaceOrientationPortraitUpsideDown",
                                           "UIInterfaceOrientationLandscapeLeft", "UIInterfaceOrientationLandscapeRight"])
        XCTAssertNil(info["UIRequiresFullScreen"])
        XCTAssertNil(info["UIRequiresFullScreen~ipad"])
    }
}
