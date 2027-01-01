// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// KHANDAQ (task 15): what the window of a new version and the required screen say (docs/UPDATES.md section 8). The
/// notes and the detail are plain text, their lines kept.
struct AirUpdateWords {
    let title: String
    let current: String
    let latest: String
    /// Required only: the sentence of the minimum's reason, and its detail in the interface's language.
    let reason: String?
    let detail: String?
    let notes: String?
    /// The page the manifest names, only an https address of khandaq.org the reader accepted.
    let notesURL: URL?

    /// A version read left to right in an Arabic sentence too.
    static func leftToRight(_ text: String) -> String {
        return "\u{2066}" + text + "\u{2069}"
    }

    /// The words for entry and decision; required also for required-busy. language is the interface's.
    init(entry: UpdateEntry, decision: UpdateDecision, shortVersion: String, running: String, language: String?) {
        let required = decision.action == .required || decision.why == "required-busy"
        if required {
            title = String(localized: "update_title_required")
        }
        else if decision.kind == UpdatePolicy.important {
            title = String(localized: "update_title_important")
        }
        else {
            title = String(localized: "update_title")
        }
        current = String(localized: "update_current", AirUpdateWords.leftToRight(shortVersion + " (" + running + ")"))
        let latestText = entry.version + " (" + UpdatePolicy.axisText(UpdatePolicy.ios, entry.axis) + ")"
        latest = String(localized: "update_new", AirUpdateWords.leftToRight(latestText))
        if required, let minimum = entry.minimum {
            let reasonKey: String = minimum.reason == "compatibility" ? "update_reason_compatibility"
                                                                      : "update_reason_security"
            reason = String(localized: reasonKey)
            detail = UpdatePolicy.pickNotes(minimum.detail, language).flatMap { minimum.detail[$0] }
        }
        else {
            reason = nil
            detail = nil
        }
        notes = UpdatePolicy.pickNotes(entry.notes, language).flatMap { entry.notes[$0] }
        if UpdatePolicy.notesUrlOk(entry.notesUrl), let address = entry.notesUrl, let url = URL(string: address),
           url.scheme == "https", url.host == "khandaq.org" {
            notesURL = url
        }
        else {
            notesURL = nil
        }
    }
}

/**
 KHANDAQ (task 15): the window of a new version (docs/UPDATES.md section 8), a card from below as a link's card is
 (AirLinkSheets.showCard): the title of its kind, the person's version and the new one ("1.4.35 (143040)"), what is new
 in the language of the interface with "More on khandaq.org" when the manifest names a page, then Update on the ink
 button and Later. A swipe down is Later too, as the desktop's cross. While a call, a voice recording or a file
 transfer goes on, Update is off and a line says why; the card looks again every 2 s.
 */
final class AirUpdateWindowController: AirScrollController, UIAdaptivePresentationControllerDelegate {
    static let pollSeconds: TimeInterval = 2

    /// Update was pressed with nothing busy; the card is already going.
    var onUpdate: (() -> Void)?
    /// Later, or the card swiped away.
    var onLater: (() -> Void)?
    /// Busy now: UpdateFlow gives its own (UpdateBusy.busy).
    var isBusy: () -> Bool = {
        return UpdateBusy.busy()
    }

    let words: AirUpdateWords
    let updateButton = AirButton(style: .ink, title: String(localized: "update_update"))
    let laterButton = AirButton(style: .normal, title: String(localized: "update_later"))
    let busyNote = AirKit.note(String(localized: "update_busy"))
    /// Where Update and Later stand (AirUpdateFoot).
    private(set) var foot: AirUpdateFoot!
    private var timer: Timer?
    /// Update or Later was pressed: the dismissal that follows is not a swipe.
    private var answered = false

    init(words: AirUpdateWords) {
        self.words = words
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "update.window.screen"
        AirUpdateLayout.addWords(words, to: self, identifier: "update.window")

        updateButton.accessibilityIdentifier = "update.window.update"
        updateButton.addTarget(self, action: #selector(updateTapped), for: .touchUpInside)
        laterButton.accessibilityIdentifier = "update.window.later"
        laterButton.addTarget(self, action: #selector(laterTapped), for: .touchUpInside)
        busyNote.accessibilityIdentifier = "update.window.busy"
        foot = AirUpdateFoot(section: addSection(nil, views: [updateButton, busyNote, laterButton]), of: self)
        refresh()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        navigationController?.setNavigationBarHidden(true, animated: false)
    }

    override func viewIsAppearing(_ animated: Bool) {
        super.viewIsAppearing(animated)
        // KHANDAQ (accessibility, task 38): at the accessibility sizes of the text the card opens at its full height,
        // where its words and buttons have room (docs/UPDATES.md section 8); it can still be pulled down to half.
        // Here and not in viewWillAppear: only now is the size of the text the card's own.
        if traitCollection.preferredContentSizeCategory.isAccessibilityCategory,
           let sheet = navigationController?.sheetPresentationController {
            sheet.selectedDetentIdentifier = .large
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        foot.place()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: AirUpdateWindowController.pollSeconds, repeats: true) { [weak self] _ in
            self?.refresh()
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        timer?.invalidate()
        timer = nil
    }

    /// Update is off while busy, and the line says why.
    func refresh() {
        let busy = isBusy()
        updateButton.isEnabled = !busy
        busyNote.isHidden = !busy
    }

    @objc private func updateTapped() {
        guard !isBusy() else {
            refresh()
            return
        }
        answered = true
        let update = onUpdate
        close {
            update?()
        }
    }

    @objc private func laterTapped() {
        answered = true
        onLater?()
        close(nil)
    }

    private func close(_ then: (() -> Void)?) {
        let presented: UIViewController = navigationController ?? self
        guard let presenting = presented.presentingViewController else {
            then?()
            return
        }
        presenting.dismiss(animated: true, completion: then)
    }

    /// Swiped away: Later, the card is already gone.
    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        timer?.invalidate()
        timer = nil
        if !answered {
            answered = true
            onLater?()
        }
    }
}

/**
 KHANDAQ (task 15): "Update Khandaq to continue", the screen over the app when this version is below a minimum of a
 verified manifest fetched within 7 days (docs/UPDATES.md section 4): the reason in the app's own words, the
 manifest's detail, both versions, what is new, and Update. There is no Later and it cannot be swiped away. While a
 call, a voice recording or a file transfer goes on, Update is off and a line says why. When Update fails (no store
 opens) the screen says so, names the store, and offers Continue for now, which holds until the app starts again. It
 goes by itself when a newer verified manifest lifts the minimum.
 */
final class AirUpdateRequiredController: AirScrollController {
    /// Update was pressed with nothing busy; failed(store) tells that the store did not open.
    var onUpdate: ((_ failed: @escaping (String) -> Void) -> Void)?
    /// Continue for now, offered after a failed Update.
    var onContinue: (() -> Void)?
    /// Whether this version is still below a minimum (UpdateCheck.decide says required).
    var stillRequired: () -> Bool = {
        return true
    }
    /// Busy now: UpdateFlow gives its own (UpdateBusy.busy).
    var isBusy: () -> Bool = {
        return UpdateBusy.busy()
    }

    let words: AirUpdateWords
    let updateButton = AirButton(style: .ink, title: String(localized: "update_update"))
    let note = AirKit.note("")
    let continueButton = AirButton(style: .normal, title: String(localized: "update_continue"))
    /// Where Update and Continue for now stand (AirUpdateFoot).
    private(set) var foot: AirUpdateFoot!
    private var timer: Timer?
    /// Update failed here: Continue for now is offered, and the failure stays said.
    private(set) var failed = false
    private var failure: String?

    init(words: AirUpdateWords) {
        self.words = words
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
        isModalInPresentation = true
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "update.required.screen"
        AirUpdateLayout.addWords(words, to: self, identifier: "update.required")

        updateButton.accessibilityIdentifier = "update.required.update"
        updateButton.addTarget(self, action: #selector(updateTapped), for: .touchUpInside)
        note.accessibilityIdentifier = "update.required.note"
        continueButton.accessibilityIdentifier = "update.required.continue"
        continueButton.addTarget(self, action: #selector(continueTapped), for: .touchUpInside)
        continueButton.isHidden = true
        foot = AirUpdateFoot(section: addSection(nil, views: [updateButton, note, continueButton]), of: self)
        refresh()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        navigationController?.setNavigationBarHidden(true, animated: false)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        foot.place()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: AirUpdateWindowController.pollSeconds, repeats: true) { [weak self] _ in
            self?.refresh()
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        timer?.invalidate()
        timer = nil
    }

    /// What a check changed: the screen goes when this version is no longer below a minimum.
    func changed() {
        if !failed && !stillRequired() {
            close(nil)
        }
    }

    /// Update is off while busy and the line says why; after a failure the line says that.
    func refresh() {
        let busy = isBusy()
        updateButton.isEnabled = !busy
        let line: String? = busy ? String(localized: "update_busy") : failure
        note.text = line
        note.isHidden = (line ?? "").isEmpty
        continueButton.isHidden = !failed
    }

    @objc private func updateTapped() {
        guard !isBusy() else {
            refresh()
            return
        }
        onUpdate?({ [weak self] store in
            guard let self = self else {
                return
            }
            self.failed = true
            self.failure = String(localized: "update_store_failed", store)
            self.refresh()
        })
    }

    @objc private func continueTapped() {
        onContinue?()
        close(nil)
    }

    private func close(_ then: (() -> Void)?) {
        let presented: UIViewController = navigationController ?? self
        guard let presenting = presented.presentingViewController else {
            then?()
            return
        }
        presenting.dismiss(animated: true, completion: then)
    }
}

/**
 KHANDAQ (docs/KEEP-HISTORY.md, D1): the screen of a profile whose database a newer version of the app wrote, which
 this version leaves as it is: what happened and what to do, the version of this app, Update on the ink button (the
 TestFlight app, where the newer version is: UpdateFlow, D10) and Close. It writes nothing into the profile's folder.
 As it shows, the start is marked as ended, as the sign-in page marks it, so that the app does not forget the profile
 it signs in to (LaunchRecovery). When TestFlight does not open, a line says to open it.
 */
final class AirKeepNewerController: AirScrollController {
    /// Update was pressed; failed(store) tells that the store did not open.
    var onUpdate: ((_ failed: @escaping (String) -> Void) -> Void)?
    /// Close was pressed; the screen goes.
    var onClose: (() -> Void)?

    let shortVersion: String
    let updateButton = AirButton(style: .ink, title: String(localized: "update_update"))
    let note = AirKit.note("")
    let closeButton = AirButton(style: .normal, title: String(localized: "qr_close_button"))
    /// Where Update and Close stand (AirUpdateFoot).
    private(set) var foot: AirUpdateFoot!

    init(shortVersion: String) {
        self.shortVersion = shortVersion
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
        isModalInPresentation = true
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Whether `error` is the stop of a start at a database a newer version wrote (objcTox, OCTKeepHistory).
    static func isNewerDatabase(_ error: Error) -> Bool {
        let error = error as NSError
        return error.domain == kOCTManagerErrorDomain && error.code == OCTManagerInitError.databaseNewerThanApp.rawValue
    }

    /// The screen, Update opening the TestFlight app through `flow` (no profile is open here: nothing holds it);
    /// `closed` runs once Close took it away.
    static func make(flow: UpdateFlow = .shared, closed: (() -> Void)? = nil) -> AirKeepNewerController {
        let screen = AirKeepNewerController(shortVersion: UpdateFlow.shortVersion)
        screen.onUpdate = { failed in
            flow.openStore(channel: UpdatePolicy.testFlight, failed: failed)
        }
        screen.onClose = closed
        return screen
    }

    /// The screen over `host` (make).
    static func present(over host: UIViewController, closed: (() -> Void)? = nil) {
        host.present(make(closed: closed), animated: true, completion: nil)
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "keep.newer.screen"
        AirUpdateLayout.addKeepNewerWords(shortVersion: shortVersion, to: self, identifier: "keep.newer")

        updateButton.accessibilityIdentifier = "keep.newer.update"
        updateButton.addTarget(self, action: #selector(updateTapped), for: .touchUpInside)
        note.accessibilityIdentifier = "keep.newer.note"
        note.isHidden = true
        closeButton.accessibilityIdentifier = "keep.newer.close"
        closeButton.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)
        foot = AirUpdateFoot(section: addSection(nil, views: [updateButton, note, closeButton]), of: self)
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        navigationController?.setNavigationBarHidden(true, animated: false)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        foot.place()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        LaunchRecovery.markLaunchCompleted()
    }

    @objc private func updateTapped() {
        onUpdate?({ [weak self] store in
            guard let self = self else {
                return
            }
            self.note.text = String(localized: "update_store_failed", store)
            self.note.isHidden = false
        })
    }

    @objc private func closeTapped() {
        let closed = onClose
        let presented: UIViewController = navigationController ?? self
        guard let presenting = presented.presentingViewController else {
            closed?()
            return
        }
        presenting.dismiss(animated: true) {
            closed?()
        }
    }
}

/// KHANDAQ (docs/KEEP-HISTORY.md, D3 and D5): what the chat list says once of the history of the profile: kept aside
/// or back in the chats. In the app, over the chat list, never as a notification of the system.
enum KeepNotice {
    /// How long the notice stays: two sentences to read.
    static let seconds: TimeInterval = 8

    /// The words of the notice the profile kept, nil for none.
    static func text(for notice: String?) -> String? {
        if notice == kOCTKeepHistoryNoticeKept {
            return String(localized: "keep_kept_notice")
        }
        if notice == kOCTKeepHistoryNoticeRestored {
            return String(localized: "keep_restored_notice")
        }
        return nil
    }

    /// Takes the notice of the profile, once, and shows it over `host`. Under a lock it is not taken: it shows as the
    /// lock goes (ChatListController), or the next time the chat list shows.
    static func show(objects: OCTSubmanagerObjects?, in host: UIView) {
        guard let objects = objects, !PinAuthorizationCoordinator.isUnderLock(host) else {
            return
        }
        guard let words = text(for: objects.takeKeepNotice()) else {
            return
        }
        AirToast.show(words, seconds: seconds, in: host)
    }
}

/**
 KHANDAQ (accessibility, task 38): where the buttons of the window and of the required screen stand, so that they stay
 in sight at any size of the text, on a small phone, in the card at half height and on a phone on its side
 (docs/UPDATES.md section 8). While the column fits the room the screen shows, up to the end of its buttons, they end
 it as before. When it does not, they stand in a foot at the bottom, on the page's ground under a hairline, and only
 the words above them scroll; unless the foot, its margins and the safe area under it in, would take more than half of
 the height, when everything scrolls as one column again. The words come before the buttons for VoiceOver either way.
 */
final class AirUpdateFoot {
    /// The foot, on the screen while the buttons stand in it.
    let bar = UIView()
    /// The section of the buttons, the last of the column or the foot's.
    let section: UIStackView
    private(set) var inFoot = false
    private unowned let screen: AirScrollController

    init(section: UIStackView, of screen: AirScrollController) {
        self.section = section
        self.screen = screen
        bar.backgroundColor = KQColor.bg
        bar.accessibilityIdentifier = "update.foot"
        let rule = UIView()
        rule.backgroundColor = KQColor.line
        bar.addSubview(rule)
        rule.snp.makeConstraints {
            $0.leading.trailing.top.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }
    }

    /**
     Whether the buttons stand in the foot: the column up to the end of its buttons (`column`, its margin over it in) is
     taller than the room the scroll shows, the `height` of the screen without its safe `top` and `bottom`, and the
     foot (`foot`, its margins and the safe area under it in) takes no more than half of the height under the safe top.
     */
    static func standsInFoot(column: CGFloat, foot: CGFloat, height: CGFloat, top: CGFloat, bottom: CGFloat) -> Bool {
        guard column > height - top - bottom + 0.5 else {
            return false
        }
        return 2 * foot <= height - top
    }

    /// Measures the column and the buttons at the width of the column, and puts the buttons where they belong; the
    /// screen asks after each layout of its view.
    func place() {
        let view: UIView = screen.view
        let safe = view.safeAreaInsets
        let width = AirScrollController.columnWidth(safeWidth: view.bounds.width - safe.left - safe.right)
        guard view.bounds.height > 0, width > 0 else {
            return
        }
        let buttons = section.isHidden ? 0 : AirUpdateFoot.height(of: section, width: width)
        var column = AirUpdateFoot.height(of: screen.column, width: width)
        if inFoot && buttons > 0 {
            column += screen.column.spacing + buttons
        }
        // The column stands 16 under the top of the scroll (AirScrollController).
        let wanted = AirUpdateFoot.standsInFoot(column: KQSpace.x16 + column,
                                                foot: KQStroke.hairline + 2 * KQSpace.x12 + buttons + safe.bottom,
                                                height: view.bounds.height, top: safe.top, bottom: safe.bottom)
        if wanted != inFoot {
            move(toFoot: wanted)
        }
    }

    private func move(toFoot: Bool) {
        inFoot = toFoot
        let view: UIView = screen.view
        section.snp.removeConstraints()
        if toFoot {
            screen.column.removeArrangedSubview(section)
            section.removeFromSuperview()
            view.addSubview(bar)
            bar.snp.makeConstraints {
                $0.leading.trailing.bottom.equalToSuperview()
                // As low as its buttons let it: an AirButton grows with its words and has no height of its own, and
                // nothing else holds the foot's, so the layout could give it the whole screen.
                $0.height.equalTo(0).priority(.low)
            }
            bar.addSubview(section)
            section.snp.makeConstraints {
                $0.top.equalToSuperview().offset(KQStroke.hairline + KQSpace.x12)
                $0.bottom.equalTo(bar.safeAreaLayoutGuide).offset(-KQSpace.x12)
                $0.centerX.equalTo(view.safeAreaLayoutGuide)
                $0.width.equalTo(screen.column)
            }
            screen.scroll.snp.remakeConstraints {
                $0.top.leading.trailing.equalToSuperview()
                $0.bottom.equalTo(bar.snp.top)
            }
        }
        else {
            section.removeFromSuperview()
            bar.snp.removeConstraints()
            bar.removeFromSuperview()
            screen.column.addArrangedSubview(section)
            screen.scroll.snp.remakeConstraints {
                $0.edges.equalToSuperview()
            }
        }
    }

    /// The height `view` takes at `width`, its lines wrapped.
    private static func height(of view: UIView, width: CGFloat) -> CGFloat {
        return view.systemLayoutSizeFitting(CGSize(width: width, height: UILayoutFittingCompressedSize.height),
                                            withHorizontalFittingPriority: .required,
                                            verticalFittingPriority: .fittingSizeLevel).height
    }
}

/// The parts the window and the required screen share.
private enum AirUpdateLayout {
    static func addWords(_ words: AirUpdateWords, to screen: AirScrollController, identifier: String) {
        let title = text(words.title, role: .heading)
        title.accessibilityTraits = UIAccessibilityTraitHeader
        title.accessibilityIdentifier = identifier + ".title"
        var head: [UIView] = [title]
        if let reason = words.reason {
            let sentence = text(reason, role: .body)
            sentence.accessibilityIdentifier = identifier + ".reason"
            head.append(sentence)
        }
        if let detail = words.detail {
            let more = AirKit.body(detail)
            more.accessibilityIdentifier = identifier + ".detail"
            head.append(more)
        }
        let versions = AirKit.body(words.current + "\n" + words.latest)
        versions.accessibilityIdentifier = identifier + ".versions"
        head.append(versions)
        screen.addSection(nil, views: [AirKit.column(head, spacing: KQSpace.x8)])

        var notes: [UIView] = []
        if let notesText = words.notes {
            let body = text(notesText, role: .body)
            body.accessibilityIdentifier = identifier + ".notes"
            notes.append(body)
        }
        if let url = words.notesURL {
            let more = AirQuietButton(title: String(localized: "update_more"), color: KQColor.ink)
            more.accessibilityIdentifier = identifier + ".more"
            more.onTap {
                UIApplication.shared.open(url, options: [:], completionHandler: nil)
            }
            notes.append(AirKit.leading(more))
        }
        if !notes.isEmpty {
            let heading: String? = words.notes == nil ? nil : String(localized: "update_whats_new")
            screen.addSection(heading, views: notes)
        }
    }

    /// KHANDAQ (docs/KEEP-HISTORY.md, D1): the words of the screen of a database a newer version wrote: the title of
    /// the required screen, what happened and what to do, and the version of this app.
    static func addKeepNewerWords(shortVersion: String, to screen: AirScrollController, identifier: String) {
        let title = text(String(localized: "update_title_required"), role: .heading)
        title.accessibilityTraits = UIAccessibilityTraitHeader
        title.accessibilityIdentifier = identifier + ".title"
        let body = text(String(localized: "keep_newer_body"), role: .body)
        body.accessibilityIdentifier = identifier + ".body"
        let version = AirKit.body(String(localized: "update_current", AirUpdateWords.leftToRight(shortVersion)))
        version.accessibilityIdentifier = identifier + ".version"
        screen.addSection(nil, views: [AirKit.column([title, body, version], spacing: KQSpace.x8)])
    }

    /// Words of a role of the type scale in ink, on as many lines as they take.
    private static func text(_ words: String, role: KQFontRole) -> UILabel {
        let view = UILabel()
        view.font = KQFont.font(role)
        view.adjustsFontForContentSizeCategory = true
        view.textColor = KQColor.ink
        view.numberOfLines = 0
        view.text = words
        return view
    }
}
