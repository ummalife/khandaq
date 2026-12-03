// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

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
        addSection(nil, views: [updateButton, busyNote, laterButton])
        refresh()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        navigationController?.setNavigationBarHidden(true, animated: false)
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
        addSection(nil, views: [updateButton, note, continueButton])
        refresh()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        navigationController?.setNavigationBarHidden(true, animated: false)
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
