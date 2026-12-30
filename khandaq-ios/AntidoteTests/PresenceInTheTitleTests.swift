// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 Task 19A (MSG-22, GRP-14, APP-09 in docs/PARITY.md): a person's presence and a group's counts are said in one place,
 the line under the name in the title. No band under the bar, no day strip, no "Last 24 hours" in the dossier, nothing
 of the person's presence under the field, no hours of presence kept. A group says "9 members, 4 online" (no "now"), and
 under its field only what keeps a message waiting. Video follows the call. Each screen is shown as the app shows it,
 with our own node online.
 */
final class PresenceInTheTitleTests: XCTestCase {
    private let screens = HeaderScreens()
    private var ownNode: AirNetworkState = .connecting
    private var directories: [URL] = []

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        // Our own node back while the screens still have their submanagers, then the screens go.
        AirSelfNetwork.update(ownNode)
        screens.close()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: - A person

    func testAPersonOnlineIsOneWordUnderTheNameAndNothingElseSaysIt() throws {
        let screen = try screens.openPersonChat(over: "Chats", connection: .UDP)
        settle(0.4)
        let line = try XCTUnwrap(view(in: screen.navigationController?.navigationBar, "air.chat.title.presence") as? UILabel,
                                 "no line under the name")
        XCTAssertFalse(line.isHidden)
        XCTAssertEqual(line.text, "online", "no time they came online and no words of the link")
        XCTAssertEqual(title(of: screen)?.accessibilityValue, "online")
        // KHANDAQ (redesign v2, C03, onlineChat): the word in the live colour and the dot on the photo.
        XCTAssertEqual(line.textColor, KQColor.live)
        XCTAssertEqual(onlineDot(of: screen)?.isHidden, false, "no dot on the photo of someone online")
        XCTAssertEqual(title(of: screen)?.presenceIsLive, true)
        XCTAssertNil(view(in: screen.view, "air.chat.band"), "a band under the bar says it again")
        XCTAssertEqual(try hint(of: screen).hint.text, "", "the line under the field speaks of the person")
    }

    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): back on the screen after more than 30 s, a person
    /// toxcore lists online reads "connecting" under the name, with no dot, until a packet of theirs counts.
    func testAPersonOnlineReadsConnectingUntilHeardFromAfterAReturn() throws {
        defer {
            ReturnCheck.shared.forget()
        }
        // The person of the test has no friend number of their own: 0.
        ReturnCheck.shared.returned(selfOnline: true, connected: [0], watch: 1)
        let screen = try screens.openPersonChat(over: "Chats", connection: .UDP)
        settle(0.4)
        let line = try XCTUnwrap(view(in: screen.navigationController?.navigationBar, "air.chat.title.presence") as? UILabel,
                                 "no line under the name")
        XCTAssertEqual(line.text, "connecting", "a person not heard from since the return read online")
        XCTAssertEqual(onlineDot(of: screen)?.isHidden, true, "a dot on the photo of a person not heard from")

        ReturnCheck.shared.friend(0, dropped: false, watch: 1)
        AirSelfNetwork.update(.direct, contactsChanged: true)
        settle(0.4)
        XCTAssertEqual(line.text, "online")
        XCTAssertEqual(onlineDot(of: screen)?.isHidden, false, "no dot on the photo of a person heard from")
    }

    func testAPersonOfflineSaysForHowLongAndTheCallsStayEnabled() throws {
        // Two days: within a day of our own node connecting a person offline may still be "connecting".
        let screen = try screens.openPersonChat(over: "Chats", lastSeen: Date().timeIntervalSince1970 - 2 * 86400 - 600)
        settle(0.4)
        let line = try XCTUnwrap(view(in: screen.navigationController?.navigationBar, "air.chat.title.presence") as? UILabel,
                                 "no line under the name")
        XCTAssertEqual(line.text, "offline for 2 days")
        XCTAssertEqual(line.textColor, KQColor.ink2)
        XCTAssertEqual(onlineDot(of: screen)?.isHidden, true, "a dot on the photo of someone offline")
        XCTAssertEqual(try hint(of: screen).hint.text, "", "\"Waits in transit: Amina is offline\" under the field")
        let items = screen.navigationItem.headerActions
        let call = try XCTUnwrap(items.first { $0.accessibilityIdentifier == "air.chat.call" })
        // Redesign v2 (the kit's chat header): the video call is an entry of "⋯", as its button stands.
        let video = try XCTUnwrap(screen.headerMoreEntries().compactMap { $0 as? UIAction }
            .first { $0.accessibilityIdentifier == "air.chat.video" }, "no video call in \"⋯\"")
        XCTAssertTrue(call.isEnabled)
        XCTAssertFalse(video.attributes.contains(.disabled), "video follows the call: for someone offline it offers to wait")
    }

    func testTheDossierKeepsTheLinkAndHasNoLastDay() throws {
        let screen = try screens.openPersonChat(over: "Chats", connection: .UDP)
        settle(0.3)
        let title = try XCTUnwrap(title(of: screen))
        title.sendActions(for: .touchUpInside)
        settle(0.8)
        let dossier = try XCTUnwrap(view(in: screen.view, "air.chat.dossier"), "the dossier did not open")
        let texts = labels(in: dossier)
        XCTAssertTrue(texts.contains(String(localized: "air_dossier_link_title")), "the Link section went")
        XCTAssertFalse(texts.contains("Last 24 hours"), "the dossier keeps Last day")
        XCTAssertFalse(texts.contains { $0.hasPrefix("usually online") }, "the dossier says when the person is usually online")
    }

    // MARK: - A group

    func testAGroupSaysItsCountsUnderItsNameAndHasNoBand() throws {
        let screen = try screens.openGroup(over: "Chats")
        settle(0.4)
        let line = try XCTUnwrap(view(in: screen.navigationController?.navigationBar, "air.chat.title.presence") as? UILabel,
                                 "no line under the name")
        XCTAssertFalse(line.isHidden)
        XCTAssertFalse((line.text ?? "").isEmpty)
        XCTAssertEqual(title(of: screen)?.accessibilityValue, line.text)
        XCTAssertNil(view(in: screen.view, "air.group.band"), "a band under the bar says the counts again")
    }

    func testAGroupsHeaderSaysHowManyAreOnlineWithoutNow() {
        func header(_ reach: AirGroupReach) -> String {
            return reach.headerText
        }
        XCTAssertEqual(header(AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true)), "9 members, 4 online")
        XCTAssertEqual(header(AirGroupReach(peerCount: 9, knownMembers: 9, online: 0, connected: true)), "9 members, only you online")
        XCTAssertEqual(header(AirGroupReach(peerCount: 52, knownMembers: 0, online: 0, connected: true, isPublic: true)),
                       "only you online")
        XCTAssertEqual(header(AirGroupReach(peerCount: 128, knownMembers: 128, online: 37, connected: true)), "128 members, 37 online")
        use("ru")
        XCTAssertEqual(header(AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true)), "9 участников, 4 в сети")
        XCTAssertEqual(header(AirGroupReach(peerCount: 52, knownMembers: 0, online: 0, connected: true, isPublic: true)),
                       "в сети только вы")
    }

    func testUnderAGroupsFieldOnlyWhatKeepsAMessageWaiting() {
        // Someone gets it now: nothing under the field (the dossier says who).
        let speaking = [AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: true),
                        AirGroupReach(peerCount: 5, knownMembers: 5, online: 4, connected: true),
                        AirGroupReach(peerCount: 2, knownMembers: 2, online: 1, connected: true),
                        AirGroupReach(peerCount: 52, knownMembers: 0, online: 7, connected: true, isPublic: true)]
        for reach in speaking {
            XCTAssertEqual(reach.hint.text, "", "\(reach.hintKind)")
        }
        // What keeps it waiting stays: no connection, alone, nobody online.
        XCTAssertEqual(AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: false).hint.text,
                       String(localized: "air_group_hint_offline"))
        XCTAssertEqual(AirGroupReach(peerCount: 1, knownMembers: 1, online: 0, connected: true).hint.text,
                       String(localized: "air_group_hint_alone"))
        XCTAssertEqual(AirGroupReach(peerCount: 9, knownMembers: 9, online: 0, connected: true).hint.text,
                       String(localized: "air_group_hint_none"))
        // The dossier's note says the hint only for those three; nobody online in a public group is one of them.
        XCTAssertEqual(AirGroupReach(peerCount: 52, knownMembers: 0, online: 0, connected: true, isPublic: true).noteText,
                       String(localized: "air_group_hint_none"))
        XCTAssertEqual(AirGroupReach(peerCount: 9, knownMembers: 9, online: 4, connected: false).noteText,
                       String(localized: "air_group_hint_offline"))
    }

    /// KHANDAQ (redesign v2, C06): the live part of the line alone takes the live colour, and it does not show the dot.
    func testTheLivePartOfTheLineAloneIsInTheLiveColour() throws {
        let titleView = ChatPrivateTitleView()
        let line = try XCTUnwrap(view(in: titleView, "air.chat.title.presence") as? UILabel, "no line under the name")
        let dot = try XCTUnwrap(titleView.subviews.compactMap { $0 as? AirOnlineDot }.first, "no dot")
        func colour(of word: String) -> UIColor? {
            let text = line.attributedText ?? NSAttributedString()
            let range = (text.string as NSString).range(of: word)
            guard range.location != NSNotFound else {
                return nil
            }
            return text.attribute(.foregroundColor, at: range.location, effectiveRange: nil) as? UIColor
        }

        // A member online: the presence after the role, and the dot.
        titleView.presence = "founder, online"
        titleView.presenceIsLive = true
        titleView.presenceLivePart = "online"
        XCTAssertEqual(colour(of: "founder"), KQColor.ink2, "the role is in the live colour")
        XCTAssertEqual(colour(of: "online"), KQColor.live)
        XCTAssertFalse(dot.isHidden, "no dot on the photo of a member online")
        XCTAssertEqual(titleView.accessibilityValue, "founder, online")

        // A group: the online part of its counts without a dot.
        titleView.presenceIsLive = false
        titleView.presence = "12 members, 3 online"
        titleView.presenceLivePart = "3 online"
        XCTAssertEqual(colour(of: "12 members"), KQColor.ink2)
        XCTAssertEqual(colour(of: "3 online"), KQColor.live)
        XCTAssertTrue(dot.isHidden, "a dot on the photo of a group")

        // A part the line does not hold: the whole line in ink-2; no part: the whole line by presenceIsLive.
        titleView.presenceLivePart = "online now"
        XCTAssertEqual(line.textColor, KQColor.ink2)
        XCTAssertEqual(colour(of: "3 online"), KQColor.ink2)
        titleView.presenceLivePart = nil
        titleView.presenceIsLive = true
        titleView.presence = "online"
        XCTAssertEqual(line.text, "online")
        XCTAssertEqual(line.textColor, KQColor.live)
    }

    func testAMembersStatusIsTheLineUnderTheirNameInPrivateMessages() throws {
        let screen = try screens.openMemberPrivate(over: "Book club")
        settle(0.4)
        let line = try XCTUnwrap(view(in: screen.navigationController?.navigationBar, "air.chat.title.presence") as? UILabel,
                                 "no line under the name")
        XCTAssertFalse((line.text ?? "").isEmpty)
        XCTAssertEqual(title(of: screen)?.accessibilityValue, line.text)
        XCTAssertNil(view(in: screen.view, "air.group.private.band"), "a band under the bar says it again")
    }

    // MARK: - On a person's bars (task 56, APP-15 level 2b)

    /// KHANDAQ (task 56, APP-15 level 2b): on a person's bars the title of a conversation takes their roles, case by
    /// case of the vectors: the name `bar-ink`, the line under it `bar-ink-2` and online `bar-live` (the whole line, or
    /// the online part of a group's counts), the dot on the photo `bar-live` cut into the bar (its ring `bar`), the
    /// timer of auto-delete `bar-ink-2` on a disc of `bar`, the way back `bar-ink-2`, the plate of a press
    /// `bar-selected`. On the other side, with no bars, the name keeps the theme's ink.
    func testOnBarsTheTitleOfAConversationTakesTheirRoles() throws {
        defer {
            KQBarCase.restore()
        }
        for bars in try KQPaletteTests.barCases() {
            bars.use()
            let title = ChatPrivateTitleView()
            let window = bars.placed(title, size: CGSize(width: 402, height: 120))
            defer {
                window.isHidden = true
            }
            title.configure(name: "Book club", style: .group(initials: "BC", tone: 2), photo: nil)
            title.presence = "offline for 2 days"
            title.setAutoDelete(period: 86_400)
            KQBarCase.settle(title)

            let name = try XCTUnwrap(label(in: title, text: "Book club"), "\(bars.name): no name")
            bars.expect(name.textColor, is: .barInk, "the name")
            bars.expect(name.textColor, as: KQColor.ink, on: bars.otherTraits, "the name on the other side")
            let line = try XCTUnwrap(view(in: title, "air.chat.title.presence") as? UILabel, "\(bars.name): no line")
            bars.expect(line.textColor, is: .barInk2, "the line under the name")
            title.presenceIsLive = true
            title.presence = "online"
            bars.expect(line.textColor, is: .barLive, "online under the name")
            title.presenceIsLive = false
            title.presence = "12 members, 3 online"
            title.presenceLivePart = "3 online"
            bars.expect(colour(of: "12 members", in: line), is: .barInk2, "the counts of a group")
            bars.expect(colour(of: "3 online", in: line), is: .barLive, "the online part of the counts")

            let dot = try XCTUnwrap(title.subviews.compactMap { $0 as? AirOnlineDot }.first, "\(bars.name): no dot")
            bars.expect(dot.backgroundColor, is: .barLive, "the dot on the photo")
            bars.expect(layer: dot.layer.borderColor, is: .bar, "the ring of the dot")
            let timer = try XCTUnwrap(view(in: title, "air.chat.title.autodelete"), "\(bars.name): no timer")
            bars.expect(timer.backgroundColor, is: .bar, "the disc of the timer")
            let glyph = try XCTUnwrap(timer.subviews.compactMap { $0 as? UIImageView }.first, "\(bars.name): no glyph")
            bars.expect(glyph.tintColor, is: .barInk2, "the glyph of the timer")
            let back = try XCTUnwrap(view(in: title, StackBack.identifier), "\(bars.name): no way back")
            bars.expect(back.tintColor, is: .barInk2, "the way back")
            title.isHighlighted = true
            bars.expect(title.backgroundColor, is: .barSelected, "the plate of a press")
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2b): without bars (Air, a person's screens alone) the title of a conversation
    /// keeps the theme's own colours, as before the bars, on both sides: the name in ink, the line in ink-2 and online
    /// in the live colour, the dot in its own colour ringed in the surface, the timer in ink-2 on the surface, the way
    /// back in ink-2, the plate of a press `selected`.
    func testWithoutBarsTheTitleOfAConversationStaysAsBefore() throws {
        defer {
            KQBarCase.restore()
        }
        let palettes = [KQPalette(theme: "air", black: false),
                        KQPalette(base: "air", black: false, light: KQSeeds(screens: 0xFFF4E0FF), dark: KQSeeds())]
        for (index, palette) in palettes.enumerated() {
            for style in [UIUserInterfaceStyle.light, .dark] {
                KQBarCase.use(palette, dark: style == .dark)
                let context = "palette \(index + 1), interface style \(style.rawValue)"
                let title = ChatPrivateTitleView()
                let window = KQBarCase.placed(title, size: CGSize(width: 402, height: 120), style: style)
                defer {
                    window.isHidden = true
                }
                title.configure(name: "Book club", style: .group(initials: "BC", tone: 2), photo: nil)
                title.presence = "offline for 2 days"
                title.setAutoDelete(period: 86_400)
                KQBarCase.settle(title)

                let name = try XCTUnwrap(label(in: title, text: "Book club"), context)
                XCTAssertEqual(name.textColor, KQColor.ink, context)
                let line = try XCTUnwrap(view(in: title, "air.chat.title.presence") as? UILabel, context)
                XCTAssertEqual(line.textColor, KQColor.ink2, context)
                title.presenceIsLive = true
                title.presence = "online"
                XCTAssertEqual(line.textColor, KQColor.live, context)
                let dot = try XCTUnwrap(title.subviews.compactMap { $0 as? AirOnlineDot }.first, context)
                XCTAssertEqual(dot.backgroundColor, KQColor.liveDot, context)
                func drawn(_ colour: UIColor) -> String {
                    return KQBarCase.hex(KQBarCase.packed(colour, dot.traitCollection))
                }
                let ring = dot.layer.borderColor.map { drawn(UIColor(cgColor: $0)) }
                XCTAssertEqual(ring, drawn(KQColor.surface), "\(context): the ring")
                let timer = try XCTUnwrap(view(in: title, "air.chat.title.autodelete"), context)
                XCTAssertEqual(timer.backgroundColor, KQColor.surface, context)
                XCTAssertEqual(timer.subviews.compactMap { $0 as? UIImageView }.first?.tintColor, KQColor.ink2, context)
                let back = try XCTUnwrap(view(in: title, StackBack.identifier), context)
                XCTAssertEqual(back.tintColor, KQColor.ink2, context)
                title.isHighlighted = true
                XCTAssertEqual(title.backgroundColor, KQColor.selected, context)
            }
        }
    }

    // MARK: - No hours kept

    /// An air-local.json written before task 19A, with the hours a contact was seen online: it opens with its marks, and
    /// the hours leave it at the next write ("hours" stays, empty, for a version before task 19A to read it); a contact
    /// that kept only hours goes.
    func testAFileWithHoursOpensWithItsMarksAndLosesTheHoursAtTheNextWrite() throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("air-hours-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let amina = String(repeating: "1A5A", count: 16)
        let yusuf = String(repeating: "2B6B", count: 16)
        let hour = Int(Date().timeIntervalSince1970) / 3600 * 3600
        let old: [String: Any] = [
            "version": 2,
            "contacts": [
                AirLocalStore.hashedKey(amina): ["hours": [hour - 3600, hour], "muted": true, "verifiedAt": 1_790_000_000.0],
                AirLocalStore.hashedKey(yusuf): ["hours": [hour], "muted": false],
            ],
        ]
        let url = directory.appendingPathComponent(AirLocalStore.fileName)
        try JSONSerialization.data(withJSONObject: old).write(to: url)

        let store = AirLocalStore(sealing: PresencePlainSealing())
        store.attach(directory: directory)
        XCTAssertTrue(store.isMuted(publicKey: amina))
        XCTAssertNotNil(store.verifiedAt(publicKey: amina))

        store.setVerified(Date(timeIntervalSince1970: 1_790_100_000), publicKey: amina)
        store.flush()
        let written = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let contacts = try XCTUnwrap(written["contacts"] as? [String: [String: Any]])
        let kept = try XCTUnwrap(contacts[AirLocalStore.hashedKey(amina)])
        XCTAssertEqual(kept["hours"] as? [Int], [], "the hours stay in the file")
        XCTAssertEqual(kept["muted"] as? Bool, true)
        XCTAssertNil(contacts[AirLocalStore.hashedKey(yusuf)], "a contact that kept only hours stays in the file")
        store.detach()
    }

    // MARK: - Helpers

    /// The dot of the person online on the photo of the title.
    private func onlineDot(of screen: UIViewController) -> AirOnlineDot? {
        return title(of: screen)?.subviews.compactMap { $0 as? AirOnlineDot }.first
    }

    private func title(of screen: UIViewController) -> ChatPrivateTitleView? {
        return screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first
    }

    private func hint(of screen: UIViewController) throws -> AirComposeHintView {
        return try XCTUnwrap(view(in: screen.view, "air.chat.hint") as? AirComposeHintView, "the field has no line under it")
    }

    private func view(in root: UIView?, _ identifier: String) -> UIView? {
        guard let root = root else {
            return nil
        }
        if root.accessibilityIdentifier == identifier {
            return root
        }
        return root.subviews.lazy.compactMap { self.view(in: $0, identifier) }.first
    }

    /// The label of `view` that shows `text`.
    private func label(in view: UIView, text: String) -> UILabel? {
        if let label = view as? UILabel, label.text == text {
            return label
        }
        return view.subviews.lazy.compactMap { self.label(in: $0, text: text) }.first
    }

    /// The colour of `word` in the words of `label`; nil where they do not hold it.
    private func colour(of word: String, in label: UILabel) -> UIColor? {
        let text = label.attributedText ?? NSAttributedString()
        let range = (text.string as NSString).range(of: word)
        guard range.location != NSNotFound else {
            return nil
        }
        return text.attribute(.foregroundColor, at: range.location, effectiveRange: nil) as? UIColor
    }

    private func labels(in root: UIView) -> [String] {
        var texts: [String] = []
        if let label = root as? UILabel, let text = label.text, !label.isHidden {
            texts.append(text)
        }
        for subview in root.subviews where !subview.isHidden {
            texts += labels(in: subview)
        }
        return texts
    }

    /// The app in `language` for the rest of the test, as AirGroupModelTests switches it; put back afterwards.
    private func use(_ language: String) {
        let before = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        let appleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
        addTeardownBlock {
            UserDefaults.standard.set(before, forKey: AppLanguage.storageKey)
            UserDefaults.standard.set(appleLanguages, forKey: "AppleLanguages")
            AppLanguage.applyAtLaunch()
        }
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

/// A sealing that keeps the plain text, for a store of the test's own.
private struct PresencePlainSealing: AirSealing {
    func seal(_ data: Data, keyId: String) -> Data? {
        return data
    }

    func open(_ data: Data, keyId: String) -> AirUnsealed {
        return .opened(data)
    }
}
