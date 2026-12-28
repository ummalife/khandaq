// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UniformTypeIdentifiers
import XCTest
@testable import Antidote

/// E12: requests and group invitations are cards above the sections, and "Decline" is undone from a
/// toast instead of being asked about first.
class AirRequestTests: XCTestCase {
    private let key = String(repeating: "A", count: 64)

    func testInvitationsStandWithRequestsNewestFirst() {
        let contact = AirRequest(id: "r1", publicKey: key, message: "Hi", timeText: "", date: 100)
        XCTAssertEqual(contact.kind, .contact, "a card is a contact request unless it says otherwise")
        let invite = AirRequest(id: "i1", publicKey: key, message: "", timeText: "", date: 200,
                                kind: .group(name: "Book club", inviter: "Amina", inviterOnline: false))
        let older = AirRequest(id: "r0", publicKey: key, message: "", timeText: "", date: 50)

        let snapshot = AirListBuilder.build(entries: [], requests: [contact, invite, older], filter: .all, query: "")
        XCTAssertEqual(snapshot.counts.requests, 3)
        XCTAssertEqual(snapshot.sections.first?.kind, .requests)
        XCTAssertEqual(snapshot.sections.first?.items.map { $0.id }, ["request:i1", "request:r1", "request:r0"])
        XCTAssertNil(snapshot.emptyState, "an invitation alone is something to answer, not an empty list")

        let filtered = AirListBuilder.build(entries: [], requests: [invite], filter: .requests, query: "")
        XCTAssertEqual(filtered.sections.first?.items.count, 1)
        let searching = AirListBuilder.build(entries: [], requests: [invite], filter: .all, query: "Book")
        XCTAssertTrue(searching.sections.isEmpty, "cards stay out of a search")
    }

    func testUndoTakesBackADeclineAndOnlyAMissedUndoCommitsIt() {
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        var undone = 0
        var committed = 0

        // "Undo" pressed: the decline never happens.
        let first = AirToast.show("Request declined", actionTitle: "Undo", seconds: 5, in: host,
                                  action: { undone += 1 }, expired: { committed += 1 })
        actionButton(in: first)?.sendActions(for: .touchUpInside)
        XCTAssertEqual(undone, 1)
        XCTAssertEqual(committed, 0)

        // A second decline while the first toast is up: the first is committed as the new one comes.
        AirToast.show("Request declined", actionTitle: "Undo", seconds: 5, in: host,
                      action: { undone += 1 }, expired: { committed += 1 })
        let third = AirToast.show("Invitation declined", actionTitle: "Undo", seconds: 5, in: host,
                                  action: { undone += 1 }, expired: { committed += 1 })
        XCTAssertEqual(committed, 1)

        // Its time runs out: committed once, and only once.
        third.dismiss(animated: false)
        third.dismiss(animated: false)
        XCTAssertEqual(committed, 2)
        XCTAssertEqual(undone, 1)
        XCTAssertNil(actionButton(in: third)?.window)
    }

    /// Stage 5: at the accessibility text sizes the two answers of a card stand one above the other at
    /// the card's width (side by side, a one-word answer broke inside the word), and the tag beside the
    /// time wraps whole instead of losing its tail. At the usual sizes they stay side by side.
    func testCardAnswersStackAtTheAccessibilityTextSizes() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        let invite = AirRequest(id: "i1", publicKey: key, message: "", timeText: "8:55", date: 200,
                                kind: .group(name: "Book club", inviter: "Amina", inviterOnline: true))

        let usual = layOutCard(invite, category: .large)
        XCTAssertEqual(usual.join.minY, usual.decline.minY, accuracy: 0.5, "the answers left their line at the usual size")
        // KHANDAQ (redesign v2, C02; Android d973a2321): Decline, then Join (Accept), as wide.
        XCTAssertLessThan(usual.decline.maxX, usual.join.minX, "Decline does not stand before Join")
        XCTAssertEqual(usual.join.width, usual.decline.width, accuracy: 0.5, "the answers differ in width")

        let large = layOutCard(invite, category: .accessibilityExtraLarge)
        XCTAssertGreaterThanOrEqual(large.join.minY, large.decline.maxY, "the answers still share a line at AX3")
        XCTAssertEqual(large.join.width, large.decline.width, accuracy: 0.5, "the stacked answers differ in width")
        XCTAssertFalse(large.tagCut, "the tag lost its tail beside the time")
    }

    @available(iOS 17.0, *)
    private func layOutCard(_ request: AirRequest, category: UIContentSizeCategory) -> (join: CGRect, decline: CGRect, tagCut: Bool) {
        let width: CGFloat = 375
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 900))
        window.traitOverrides.preferredContentSizeCategory = category
        let cell = AirRequestCell(style: .default, reuseIdentifier: AirRequestCell.reuseIdentifier)
        window.addSubview(cell)
        window.isHidden = false
        cell.configure(with: request)
        let fitting = cell.contentView.systemLayoutSizeFitting(CGSize(width: width, height: 0),
                                                               withHorizontalFittingPriority: .required,
                                                               verticalFittingPriority: .fittingSizeLevel)
        cell.frame = CGRect(x: 0, y: 0, width: width, height: ceil(fitting.height))
        cell.layoutIfNeeded()

        let join = view(in: cell, identifier: "air.invite.join")
        let decline = view(in: cell, identifier: "air.invite.decline")
        XCTAssertNotNil(join)
        XCTAssertNotNil(decline)
        let tag = headerLabel(in: cell)
        XCTAssertNotNil(tag)
        var tagCut = true
        if let tag = tag {
            let needed = tag.sizeThatFits(CGSize(width: tag.bounds.width, height: .greatestFiniteMagnitude)).height
            tagCut = needed > tag.bounds.height + 0.5
        }
        window.isHidden = true
        return (join.map { $0.convert($0.bounds, to: cell) } ?? .zero,
                decline.map { $0.convert($0.bounds, to: cell) } ?? .zero,
                tagCut)
    }

    private func view(in root: UIView, identifier: String) -> UIView? {
        if root.accessibilityIdentifier == identifier {
            return root
        }
        for subview in root.subviews {
            if let found = view(in: subview, identifier: identifier) {
                return found
            }
        }
        return nil
    }

    private func headerLabel(in root: UIView) -> UILabel? {
        if let label = root as? UILabel, label.accessibilityTraits & UIAccessibilityTraitHeader != 0 {
            return label
        }
        for subview in root.subviews {
            if let found = headerLabel(in: subview) {
                return found
            }
        }
        return nil
    }

    private func actionButton(in view: UIView) -> UIButton? {
        if let button = view as? UIButton, button.accessibilityIdentifier == "air.toast.action" {
            return button
        }
        for subview in view.subviews {
            if let found = actionButton(in: subview) {
                return found
            }
        }
        return nil
    }
}

/**
 Stage 5, the full pass at the largest text sizes (AX3 and AX5) on the narrow and the usual phone: on the
 screens where it went wrong no word breaks inside itself and no words stand out of their plate. Your
 name and the line under it beside the tile, the letters of the tile ("..."), the pills, the tag of a
 card beside its time, a toast with Undo, the hours of the band of a conversation, the words of the link
 picture in the dossier, the head of a run in the transcript, and the name and reach of a row of Air.
 */
class AirLargeTextLayoutTests: XCTestCase {
    private let sizes: [UIContentSizeCategory] = [.accessibilityExtraLarge, .accessibilityExtraExtraExtraLarge]
    private let widths: [CGFloat] = [375, 402]
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        // Russian has the longest words of the four languages.
        AppLanguage.set("ru")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testAirHeaderKeepsWholeWordsAndThePillsHoldTheirWords() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        for category in sizes {
            for width in widths {
                let context = "\(category.rawValue) at \(width)"
                let header = AirHeaderView()
                let window = host(header, width: width, category: category)
                header.selfView.configure(name: "Самир Валиев", photo: nil)
                header.selfView.setNetwork(.relay, animated: false)
                header.setCounts(AirCounts(requests: 4, transit: 4), animated: false)
                window.layoutIfNeeded()

                assertWholeWords(in: header, context)
                for pill in header.pills.values {
                    for label in labels(in: pill) where label.isVisible && !(label.text ?? "").isEmpty {
                        let frame = label.convert(label.bounds, to: pill)
                        XCTAssertTrue(pill.bounds.insetBy(dx: -0.5, dy: -0.5).contains(frame),
                                      "\"\(label.text ?? "")\" stands out of its pill (\(context))")
                    }
                }
                // KHANDAQ (redesign v2, C02): the brand, your photo and the pen stand on one row, the word clear of
                // the buttons, Lock beside them too.
                header.setLockShown(true)
                window.layoutIfNeeded()
                let tile = header.selfView.tileView.convert(header.selfView.tileView.bounds, to: header)
                let create = header.addButton.convert(header.addButton.bounds, to: header)
                let lock = header.lockButton.convert(header.lockButton.bounds, to: header)
                let word = header.brandWord.convert(header.brandWord.bounds, to: header)
                XCTAssertEqual(create.midY, tile.midY, accuracy: 0.5, "the pen left your photo's row (\(context))")
                XCTAssertEqual(lock.midY, tile.midY, accuracy: 0.5, "Lock left your photo's row (\(context))")
                XCTAssertEqual(word.midY, tile.midY, accuracy: 1, "the word left your photo's row (\(context))")
                XCTAssertLessThanOrEqual(word.maxX, lock.minX + 0.5, "the word runs under Lock (\(context))")
                header.setLockShown(false)

                // RU wave 1 (C5): the longest line, on a restricted network, keeps its words too.
                header.selfView.setNetwork(.restricted, animated: false)
                window.layoutIfNeeded()
                assertWholeWords(in: header, context + ", restricted")
                window.isHidden = true
            }
        }
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md): with Online the five pills are wider than the
    /// screen. The strip starts where reading starts, All whole at the start edge, at the right in Arabic as well:
    /// a scroll view opens at its left end, which there is the far end of the strip.
    func testThePillStripStartsWhereReadingStartsWithAllWhole() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        for category in [UIContentSizeCategory.large] + sizes {
            for width: CGFloat in [320, 390] {
                for rightToLeft in [false, true] {
                    let context = "\(category.rawValue) at \(width)" + (rightToLeft ? ", right to left" : "")
                    let header = AirHeaderView()
                    if rightToLeft {
                        header.forceRightToLeft()
                    }
                    let window = host(header, width: width, category: category)
                    header.setFilter(.all)
                    window.layoutIfNeeded()

                    let all = try XCTUnwrap(header.pills[.all])
                    let frame = all.convert(all.bounds, to: header)
                    XCTAssertTrue(header.bounds.insetBy(dx: -0.5, dy: -0.5).contains(frame),
                                  "All is cut by an edge (\(context))")
                    let fromStart = rightToLeft ? width - frame.maxX : frame.minX
                    XCTAssertEqual(fromStart, KQSpace.x16, accuracy: 0.5,
                                   "the strip does not start at its start (\(context))")
                    window.isHidden = true
                }
            }
        }
    }

    func testACardAndAToastWithUndoKeepWholeWords() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        let invite = AirRequest(id: "i1", publicKey: String(repeating: "A", count: 64), message: "", timeText: "10:04", date: 200,
                                kind: .group(name: "Книжный клуб", inviter: "Амина Сафина", inviterOnline: true))
        for category in sizes {
            for width in widths {
                let context = "\(category.rawValue) at \(width)"
                // As the list lays a card out: the cell in a window of these traits, as tall as it asks.
                let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 1600))
                window.traitOverrides.preferredContentSizeCategory = category
                let cell = AirRequestCell(style: .default, reuseIdentifier: AirRequestCell.reuseIdentifier)
                window.addSubview(cell)
                window.isHidden = false
                cell.configure(with: invite)
                let fitting = cell.contentView.systemLayoutSizeFitting(CGSize(width: width, height: 0),
                                                                       withHorizontalFittingPriority: .required,
                                                                       verticalFittingPriority: .fittingSizeLevel)
                cell.frame = CGRect(x: 0, y: 0, width: width, height: ceil(fitting.height))
                cell.layoutIfNeeded()
                assertWholeWords(in: cell.contentView, context)
                window.isHidden = true

                let screen = UIView()
                let toastWindow = host(screen, width: width, category: category, height: 600)
                let toast = AirToast.show("Запрос отклонён", actionTitle: "Отменить", seconds: 60, in: screen)
                toastWindow.layoutIfNeeded()
                assertWholeWords(in: toast, context)
                toast.dismiss(animated: false)
                toastWindow.isHidden = true
            }
        }
    }

    func testTheLinkPictureKeepsItsWordsWhole() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        // Task 19A: the band under the bar went; its presence line is the one under the name in the title.
        for category in sizes {
            for width in widths {
                let context = "\(category.rawValue) at \(width)"
                let path = AirPathView()
                let pathWindow = host(path, width: width - 2 * KQSpace.x16, category: category)
                path.configure(state: .relay, initials: "АС", name: "Амина Сафина")
                pathWindow.layoutIfNeeded()
                for label in labels(in: path) where label.numberOfLines == 0 {
                    assertWholeWords(of: label, context)
                    let needed = label.sizeThatFits(CGSize(width: label.bounds.width, height: .greatestFiniteMagnitude)).height
                    XCTAssertLessThanOrEqual(needed, label.bounds.height + 0.5, "\"\(label.text ?? "")\" is cut (\(context))")
                }
                pathWindow.isHidden = true
            }
        }
    }

    /// KHANDAQ (redesign v2, C02; docs/DESIGN-online-badge.md O1): the words of the reach left the row for the dot on
    /// the tile and VoiceOver; the row keeps its name and its time whole at the largest sizes, and says the reach.
    func testARowKeepsTheWholeNameAndTimeAtTheLargestSizes() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        let person = AirEntry(id: "p1", kind: .direct, title: "Тимур Ахмедов", reach: .relay,
                              preview: "Хорошо, я буду у тебя в половине восьмого", previewStyle: .message,
                              lastDelivery: .delivered, timeText: "10:57", activity: 1, transitCount: 4, unreadCount: 2,
                              isFavorite: false, avatarData: nil, tone: 0)
        let group = AirEntry(id: "g1", kind: .group, title: "Книжный клуб", reach: .group(online: 4),
                             preview: "Конечно, чем больше, тем лучше", previewStyle: .message,
                             lastDelivery: nil, timeText: "9:38", activity: 1, transitCount: 0, unreadCount: 0,
                             isFavorite: false, avatarData: nil, tone: 1)
        for entry in [person, group] {
            for category in sizes {
                for width in widths {
                    let context = "\(entry.title), \(category.rawValue) at \(width)"
                    // As the list lays a row out: the cell in a window of these traits, as tall as it asks.
                    let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 1600))
                    window.traitOverrides.preferredContentSizeCategory = category
                    let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
                    window.addSubview(cell)
                    window.isHidden = false
                    cell.configure(with: entry, photo: nil)
                    let fitting = cell.contentView.systemLayoutSizeFitting(CGSize(width: width, height: 0),
                                                                           withHorizontalFittingPriority: .required,
                                                                           verticalFittingPriority: .fittingSizeLevel)
                    cell.frame = CGRect(x: 0, y: 0, width: width, height: ceil(fitting.height))
                    cell.layoutIfNeeded()

                    let reach = AirRowCell.reachText(entry.reach)
                    XCTAssertTrue(cell.accessibilityLabel?.contains(reach) ?? false, "VoiceOver lost the reach (\(context))")
                    let whole = labels(in: cell.contentView).filter { $0.isVisible && [entry.title, entry.timeText].contains($0.text ?? "") }
                    XCTAssertEqual(whole.count, 2, "the name or the time is not on the row (\(context))")
                    for label in whole {
                        assertWholeWords(of: label, context)
                        // One line cut with "..." asks for no more height, only for more width.
                        if label.numberOfLines == 1 {
                            XCTAssertLessThanOrEqual(label.intrinsicContentSize.width, label.bounds.width + 0.5,
                                                     "\"\(label.text ?? "")\" is cut (\(context))")
                        }
                        let needed = label.sizeThatFits(CGSize(width: label.bounds.width, height: .greatestFiniteMagnitude)).height
                        XCTAssertLessThanOrEqual(needed, label.bounds.height + 0.5, "\"\(label.text ?? "")\" is cut (\(context))")
                        let frame = label.convert(label.bounds, to: cell.contentView)
                        XCTAssertTrue(cell.contentView.bounds.insetBy(dx: -0.5, dy: -0.5).contains(frame),
                                      "\"\(label.text ?? "")\" stands out of the row (\(context))")
                    }
                    window.isHidden = true
                }
            }
        }
    }

    func testTheHintUnderTheFieldShowsAllItsWordsAtTheLargestSizes() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        let long = "Подождёт в пути: Максимилиан не в сети. Уйдёт само"
        for category in sizes {
            for width in widths {
                let context = "\(category.rawValue) at \(width)"
                // As the composer holds it: 16 points in from both edges, as tall as its words ask.
                let container = UIView()
                let hint = AirComposeHintView()
                hint.translatesAutoresizingMaskIntoConstraints = false
                container.addSubview(hint)
                NSLayoutConstraint.activate([
                    hint.topAnchor.constraint(equalTo: container.topAnchor),
                    hint.bottomAnchor.constraint(equalTo: container.bottomAnchor),
                    hint.leadingAnchor.constraint(equalTo: container.leadingAnchor, constant: KQSpace.x16),
                    hint.trailingAnchor.constraint(equalTo: container.trailingAnchor, constant: -KQSpace.x16),
                ])
                let window = host(container, width: width, category: category)
                // The conversation opens with a short hint and the person's state changes it later.
                hint.setHint(AirComposeHint(text: "Уйдёт сразу: Юсуф в сети", dot: .live), animated: false)
                window.layoutIfNeeded()
                assertNothingCut(in: hint, context)

                hint.setHint(AirComposeHint(text: long, dot: .transit), animated: false)
                window.layoutIfNeeded()
                assertWholeWords(in: hint, context)
                assertNothingCut(in: hint, context)

                // The length counter at the end leaves the words less room.
                hint.setCounter(remaining: 120)
                window.layoutIfNeeded()
                assertWholeWords(in: hint, context)
                assertNothingCut(in: hint, context)
                window.isHidden = true
            }
        }
    }

    func testTheComposerGivesItsHintTheRoomOfAllItsWordsUnderTheSelectionToolbar() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let theme = try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
        for category in sizes {
            for width in widths {
                let context = "\(category.rawValue) at \(width)"
                let input = ChatInputView(theme: theme)
                input.useAirStyle()
                let window = host(input, width: width, category: category)
                // As a conversation holds the composer: the toolbar of the selection mode lies over it,
                // edge to edge, hidden. It hugs its 44 points at the default priority; it pressed a long
                // hint to the room of one line at AX5 and of two at AX3.
                let toolbar = UIToolbar()
                toolbar.isHidden = true
                toolbar.translatesAutoresizingMaskIntoConstraints = false
                window.addSubview(toolbar)
                NSLayoutConstraint.activate([
                    toolbar.topAnchor.constraint(equalTo: input.topAnchor),
                    toolbar.bottomAnchor.constraint(equalTo: input.bottomAnchor),
                    toolbar.leadingAnchor.constraint(equalTo: input.leadingAnchor),
                    toolbar.trailingAnchor.constraint(equalTo: input.trailingAnchor),
                ])
                let hint = try XCTUnwrap(input.hintView)
                hint.setHint(AirComposeHint(text: "Подождёт в пути: Максимилиан не в сети. Уйдёт само", dot: .transit), animated: false)
                window.layoutIfNeeded()
                assertWholeWords(in: hint, context)
                assertNothingCut(in: hint, context)
                window.isHidden = true
            }
        }
    }

    func testTheOpenTrayScrollsItsExplanationWithTheMessagesAtTheLargestSizes() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        let detail = "Уйдут сами, как только Юсуф появится в сети. Телефон получит сигнал без текста и заберёт их сам."
        let items = (1...4).map { AirQueueItem(id: "q\($0)", text: "Буду у тебя в 19:\($0)0", time: "11:1\($0)", status: .transit) }
        for category in [UIContentSizeCategory.large] + sizes {
            let tray = AirTrayView()
            let window = host(tray, width: 402, category: category)
            tray.configure(items: items, collapsed: "4 в пути", expanded: "В пути: 4 сообщения", detail: detail)
            tray.setExpanded(true, animated: false)
            window.layoutIfNeeded()
            let explanation = try XCTUnwrap(labels(in: tray).first { $0.text == detail })
            let scroll = try XCTUnwrap(scrollViews(in: tray).first)
            XCTAssertEqual(explanation.isDescendant(of: scroll), category.isAccessibilityCategory,
                           "the explanation \(category.isAccessibilityCategory ? "stays out of" : "went into") the scroll (\(category.rawValue))")
            XCTAssertTrue(explanation.isVisible, "the open tray lost its explanation (\(category.rawValue))")
            XCTAssertFalse(scroll.isHidden, "the open tray hides its messages (\(category.rawValue))")
            // The messages come back after the explanation when the tray is configured again.
            tray.configure(items: Array(items.prefix(2)), collapsed: "2 в пути", expanded: "В пути: 2 сообщения", detail: detail)
            window.layoutIfNeeded()
            XCTAssertTrue(explanation.isVisible, "a new configuration took the explanation away (\(category.rawValue))")
            XCTAssertEqual(labels(in: tray).filter { ($0.text ?? "").hasPrefix("Буду у тебя") }.count, 2,
                           "the messages are not all in the tray (\(category.rawValue))")
            window.isHidden = true
        }
    }

    /// KHANDAQ (redesign v2, C03 queue; the kit's .tray): at the corners of a card of the phone, the reason on the
    /// heading's line in the colour of waiting, folded and open; no mark on an entry (VoiceOver still hears it waits),
    /// its time in the colour of waiting; the pencil only on an entry that can be edited, and its tap edits it.
    func testTheTrayIsTheKitsTrayWithThePencilOnWhatCanBeEdited() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        var editable = AirQueueItem(id: "q1", text: "Bring water", time: "12:30", status: .transit)
        editable.editable = true
        let photo = AirQueueItem(id: "q2", text: "Photo", time: "12:31", status: .transit)
        let tray = AirTrayView()
        let window = host(tray, width: 402, category: .large)
        let reason = "They go when Amina is online"
        tray.configure(items: [editable, photo], collapsed: "2 in transit", expanded: "In transit: 2", detail: reason)
        window.layoutIfNeeded()
        let words = try XCTUnwrap(labels(in: tray).first { $0.text == reason }, "no reason")
        XCTAssertTrue(words.isVisible, "the folded tray hides why they wait")
        XCTAssertEqual(words.textColor, KQColor.transit)
        tray.setExpanded(true, animated: false)
        window.layoutIfNeeded()
        XCTAssertTrue(words.isVisible, "the open tray hides why they wait")
        let rows = tray.descendants(AirEntryRowView.self)
        XCTAssertEqual(rows.count, 2)
        for row in rows {
            XCTAssertTrue(row.mark.isHidden, "an entry has a mark of its own")
            XCTAssertEqual(row.timeLabel.textColor, KQColor.transit)
            XCTAssertTrue(row.accessibilityValue?.contains(AirEntryStatus.transit.spokenText ?? "?") ?? false,
                          "VoiceOver no longer hears that it waits")
        }
        let pencil = try XCTUnwrap(rows.first { $0.textLabel.text == "Bring water" }?.editButton)
        XCTAssertFalse(pencil.isHidden, "no pencil on a text that can be edited")
        XCTAssertEqual(pencil.accessibilityLabel, String(localized: "chat_edit_action"))
        XCTAssertEqual(rows.first { $0.textLabel.text == "Photo" }?.editButton.isHidden, true, "a pencil on a photo")
        var acted: [(String, AirTrayAction)] = []
        tray.onItemAction = { id, action in
            acted.append((id, action))
        }
        pencil.sendActions(for: .touchUpInside)
        XCTAssertEqual(acted.map { $0.0 }, ["q1"])
        XCTAssertEqual(acted.first?.1, .edit)
        window.isHidden = true
    }

    /// KHANDAQ (redesign v2, C03 delivery; mockup delivery-light): each refused message stands on the kit's refused
    /// bubble, the failure fill in the shape of a bubble of ours, its tail corner at its author's end (mirrored right to
    /// left), its words in ink, its time in the second ink, the red mark and Retry in danger under the words.
    func testARefusedMessageStandsOnTheRefusedBubble() throws {
        let items = [AirQueueItem(id: "f1", text: "I will pick you up", time: "12:04", status: .failed)]
        let list = AirFailedListView()
        list.frame = CGRect(x: 0, y: 0, width: 390, height: 200)
        list.configure(items: items)
        list.layoutIfNeeded()
        let bubble = try XCTUnwrap(list.descendant(withIdentifier: "air.chat.failed.bubble"), "no refused bubble")
        let fill = try XCTUnwrap(bubble.descendants(AirBubbleFillView.self).first, "no fill under it")
        XCTAssertEqual(fill.color, KQColor.dangerSoft)
        XCTAssertEqual(fill.corners, AirFailedListView.refusedCorners(rightToLeft: false))
        XCTAssertEqual(AirFailedListView.refusedCorners(rightToLeft: false).bottomRight, KQRadius.tail)
        XCTAssertEqual(AirFailedListView.refusedCorners(rightToLeft: true).bottomLeft, KQRadius.tail)
        let row = try XCTUnwrap(bubble.descendants(AirEntryRowView.self).first)
        XCTAssertEqual(row.textLabel.textColor, KQColor.ink)
        XCTAssertEqual(row.timeLabel.textColor, KQColor.ink2)
        XCTAssertEqual(row.mark.status, .failed)
        let retry = try XCTUnwrap(bubble.descendant(withIdentifier: "air.chat.failed.retry"))
        XCTAssertEqual(retry.accessibilityLabel, String(localized: "air_failed_retry"))
    }

    func testTheTrayFoldsAwayWithTheKeyboardAndComesBackWithItsMessages() {
        let items = (1...2).map { AirQueueItem(id: "q\($0)", text: "Буду у тебя в 19:\($0)0", time: "11:1\($0)", status: .transit) }
        let tray = AirTrayView()
        tray.configure(items: items, collapsed: "2 в пути", expanded: "В пути: 2 сообщения", detail: "")
        XCTAssertFalse(tray.isHidden)
        tray.foldsAway = true
        XCTAssertTrue(tray.isHidden, "the tray stayed with the keyboard up")
        // A message sent meanwhile goes into the tray without bringing it back.
        let more = items + [AirQueueItem(id: "q3", text: "Ещё одно", time: "11:20", status: .transit)]
        tray.configure(items: more, collapsed: "3 в пути", expanded: "В пути: 3 сообщения", detail: "")
        XCTAssertTrue(tray.isHidden, "a new message brought the tray back with the keyboard up")
        tray.foldsAway = false
        XCTAssertFalse(tray.isHidden, "the tray did not come back with its messages")
        tray.configure(items: [], collapsed: "", expanded: "", detail: "")
        XCTAssertTrue(tray.isHidden, "an empty tray is on the screen")
        tray.foldsAway = true
        tray.foldsAway = false
        XCTAssertTrue(tray.isHidden, "an empty tray came back after the keyboard")
    }

    /// KHANDAQ (owner, 28.11.2026): the time left the head of a run for the end of the entry; at the largest sizes the
    /// author wraps at its words.
    func testTheAuthorOverARunWrapsAtItsWordsAtTheLargestSizes() {
        let label = UILabel()
        AirEntryMetrics.show(author: "Максимилиан", color: KQColor.ink, category: .accessibilityExtraExtraExtraLarge, in: label)
        XCTAssertEqual(label.text, "Максимилиан", "the head starts with the time again")
        XCTAssertEqual(label.numberOfLines, 0, "the head must wrap at its words")

        AirEntryMetrics.show(author: "Максимилиан", color: KQColor.ink, category: .large, in: label)
        XCTAssertEqual(label.text, "Максимилиан")
        XCTAssertEqual(label.numberOfLines, 2)
        // The author's name at the message size (use author-name, 14/600 since f8310aee9; it was the label 15/600),
        // the same face as the role at M.
        XCTAssertSameFace(label.font, KQTypeScale.font(.authorName))
        XCTAssertEqual(label.font.pointSize, KQTypeScale.font(.authorName).pointSize, accuracy: 0.001,
                       "the head left its font on the author")
    }

    /// The controls that keep their size while the text grows show their glyph and name large on a long
    /// press (the Large Content Viewer): every icon button of Air, the paperclip, the microphone and the
    /// arrow of the field, and the title of a conversation with the whole name.
    func testTheControlsThatKeepTheirSizeShowLargeOnALongPress() throws {
        let button = AirIconButton(icon: "paperclip", label: "Прикрепить файл")
        assertShowsLargeContent(button, title: "Прикрепить файл", "an icon button")
        let paperclip = button.largeContentImage
        button.setIcon("mic")
        XCTAssertNotNil(button.largeContentImage)
        XCTAssertFalse(button.largeContentImage === paperclip, "the viewer kept the glyph the button had before")
        button.accessibilityLabel = "Голосовое сообщение"
        XCTAssertEqual(button.largeContentTitle, "Голосовое сообщение", "the viewer kept the name the button had before")

        let input = try airComposer()
        for identifier in ["air.chat.attach", "air.chat.voice", "air.chat.send"] {
            let control = try XCTUnwrap(input.descendant(withIdentifier: identifier), identifier)
            XCTAssertFalse((control.accessibilityLabel ?? "").isEmpty, identifier)
            assertShowsLargeContent(control, title: control.accessibilityLabel, identifier)
        }

        // The microphone records while it is held: the hold runs together with the viewer, never instead of it.
        let voice = try XCTUnwrap(input.descendant(withIdentifier: "air.chat.voice"))
        let hold = try XCTUnwrap(voice.gestureRecognizers?.compactMap { $0 as? UILongPressGestureRecognizer }
                                    .first { abs($0.minimumPressDuration - 0.25) < 0.001 }, "the hold that records")
        let viewer = try XCTUnwrap(voice.interactions.compactMap { $0 as? UILargeContentViewerInteraction }.first)
        let delegate = try XCTUnwrap(hold.delegate, "nothing lets the hold run with the viewer")
        XCTAssertEqual(delegate.gestureRecognizer?(hold, shouldRecognizeSimultaneouslyWith: viewer.gestureRecognizerForExclusionRelationship),
                       true, "the viewer would take the hold away")
        for other in voice.gestureRecognizers ?? [] where other !== hold {
            XCTAssertEqual(delegate.gestureRecognizer?(hold, shouldRecognizeSimultaneouslyWith: other), true,
                           "the hold does not run with \(type(of: other))")
        }

        let title = ChatPrivateTitleView()
        let name = "Максимилиан Александрович Константинопольский"
        title.configure(name: name, style: .person(initials: "МК", tone: 1), photo: nil)
        assertShowsLargeContent(title, title: name, "the title of a conversation", glyph: false)
    }

    /// At the accessibility sizes the glyphs of the field grow to 28 points in their 44 point targets; at the
    /// other sizes they keep the size of the design (the composer's 22, icon-composer, since task 42), so the
    /// store frames, taken at the default size, stay as they are.
    func testTheGlyphsOfTheFieldGrowWithTheTextAtTheAccessibilitySizesOnly() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        let composerGlyph = CGSize(width: KQSize.iconComposer, height: KQSize.iconComposer)
        let design: [String: CGSize] = [
            "air.chat.attach": composerGlyph,
            "air.chat.voice": composerGlyph,
            "air.chat.send": composerGlyph,
        ]
        let grown = CGSize(width: AirLargeContent.grownGlyph, height: AirLargeContent.grownGlyph)
        XCTAssertEqual(grown.width, 28)
        let categories: [UIContentSizeCategory] = [.large, .extraExtraExtraLarge, .accessibilityMedium,
                                                   .accessibilityExtraLarge, .accessibilityExtraExtraExtraLarge]
        for category in categories {
            let input = try airComposer()
            let window = host(input, width: 402, category: category)
            for (identifier, size) in design {
                let context = "\(identifier) at \(category.rawValue)"
                let control = try XCTUnwrap(input.descendant(withIdentifier: identifier), context)
                XCTAssertEqual(control.bounds.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos), context)
                let glyph: CGSize
                if let button = control as? UIButton {
                    glyph = try XCTUnwrap(button.image(for: .normal), context).size
                }
                else {
                    glyph = try XCTUnwrap(control.subviews.compactMap { $0 as? UIImageView }.first, context).bounds.size
                }
                XCTAssertEqual(glyph, category.isAccessibilityCategory ? grown : size, context)
            }
            window.isHidden = true
        }
    }

    /// A navigation bar shows the viewer for the views of its items itself, from their properties: the title
    /// and the buttons of a conversation's header keep the properties there and leave the interaction to the
    /// bar (with one of its own the title showed nothing at AX5), and a button out of a bar has its own
    /// again. The buttons of the headers and the round buttons of the older screens (back, add) are the bar's own
    /// items, named by their titles (HeaderBarItemsTests).
    func testTheViewsOfABarLeaveTheViewerToTheBar() throws {
        let root = UIViewController()
        let navigation = UINavigationController(rootViewController: root)
        let title = ChatPrivateTitleView()
        let name = "Максимилиан Александрович Константинопольский"
        title.configure(name: name, style: .person(initials: "МК", tone: 1), photo: nil)
        let search = AirIconButton(icon: "search", label: "Поиск")
        root.navigationItem.leftBarButtonItems = [UIBarButtonItem(customView: title)]
        root.navigationItem.rightBarButtonItems = [UIBarButtonItem(customView: search)]
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 402, height: 874))
        window.rootViewController = navigation
        window.isHidden = false
        window.layoutIfNeeded()

        for (view, expected, context) in [(title as UIView, name, "the title"), (search as UIView, "Поиск", "a header button")] {
            XCTAssertNotNil(view.window, "\(context) is not in the bar")
            XCTAssertTrue(view.showsLargeContentViewer, "\(context) does not show in the viewer of the bar")
            XCTAssertEqual(view.largeContentTitle, expected, "\(context) has another name in the viewer")
            XCTAssertFalse(view.interactions.contains { $0 is UILargeContentViewerInteraction },
                           "\(context) keeps an interaction of its own in the bar")
        }
        XCTAssertNotNil(search.largeContentImage, "the header button has no glyph in the viewer")

        root.navigationItem.rightBarButtonItems = nil
        root.view.addSubview(search)
        window.layoutIfNeeded()
        XCTAssertTrue(search.interactions.contains { $0 is UILargeContentViewerInteraction },
                      "a button out of a bar has no interaction of the viewer")
        window.isHidden = true

        // KHANDAQ (TF 143033): the back button of the stacks is the bar's own item (StackBack, since 19.12.2026 for every
        // pushed screen), which the bar shows in the viewer from its title and image.
        let back = StackBack.makeItem(target: nil, action: #selector(KhandaqNavigationController.goBackFromTheBar))
        XCTAssertNil(back.customView, "the back button is a view of its own again")
        XCTAssertEqual(back.title, String(localized: "air_back"), "the back button has no name in the viewer")
        XCTAssertNotNil(back.image, "the back button has no glyph in the viewer")
    }

    // MARK: - Helpers

    private func airComposer() throws -> ChatInputView {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let theme = try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
        let input = ChatInputView(theme: theme)
        input.useAirStyle()
        return input
    }

    private func assertShowsLargeContent(_ view: UIView, title: String?, _ context: String, glyph: Bool = true,
                                         file: StaticString = #file, line: UInt = #line) {
        XCTAssertTrue(view.showsLargeContentViewer, "\(context) does not show in the Large Content Viewer", file: file, line: line)
        XCTAssertEqual(view.largeContentTitle, title, "\(context) has another name in the viewer", file: file, line: line)
        XCTAssertTrue(view.interactions.contains { $0 is UILargeContentViewerInteraction },
                      "\(context) has no interaction of the viewer", file: file, line: line)
        if glyph {
            XCTAssertNotNil(view.largeContentImage, "\(context) has no glyph in the viewer", file: file, line: line)
            XCTAssertTrue(view.scalesLargeContentImage, "\(context) shows its glyph small in the viewer", file: file, line: line)
        }
    }

    @available(iOS 17.0, *)
    private func host(_ view: UIView, width: CGFloat, category: UIContentSizeCategory, height: CGFloat = 1200) -> UIWindow {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: height))
        window.traitOverrides.preferredContentSizeCategory = category
        view.translatesAutoresizingMaskIntoConstraints = false
        window.addSubview(view)
        NSLayoutConstraint.activate([
            view.topAnchor.constraint(equalTo: window.topAnchor),
            view.leadingAnchor.constraint(equalTo: window.leadingAnchor),
            view.trailingAnchor.constraint(equalTo: window.trailingAnchor),
        ])
        if height < 1200 {
            view.bottomAnchor.constraint(equalTo: window.bottomAnchor).isActive = true
        }
        window.isHidden = false
        window.layoutIfNeeded()
        return window
    }

    private func scrollViews(in root: UIView) -> [UIScrollView] {
        var found: [UIScrollView] = []
        if let scroll = root as? UIScrollView {
            found.append(scroll)
        }
        for subview in root.subviews {
            found += scrollViews(in: subview)
        }
        return found
    }

    private func labels(in root: UIView) -> [UILabel] {
        var found: [UILabel] = []
        if let label = root as? UILabel {
            found.append(label)
        }
        for subview in root.subviews {
            found += labels(in: subview)
        }
        return found
    }

    private func assertWholeWords(in root: UIView, _ context: String, file: StaticString = #file, line: UInt = #line) {
        for label in labels(in: root) where label.isVisible {
            assertWholeWords(of: label, context, file: file, line: line)
        }
    }

    /// Every word of the label fits its width at the label's own font: a word wider than the line has
    /// to break inside itself.
    private func assertWholeWords(of label: UILabel, _ context: String, file: StaticString = #file, line: UInt = #line) {
        let text = label.attributedText ?? NSAttributedString(string: label.text ?? "")
        let string = text.string as NSString
        guard string.length > 0, label.bounds.width > 0 else {
            return
        }
        string.enumerateSubstrings(in: NSRange(location: 0, length: string.length), options: .byWords) { _, range, _, _ in
            let width = ceil(text.attributedSubstring(from: range).size().width)
            XCTAssertLessThanOrEqual(width, ceil(label.bounds.width) + 1,
                                     "\"\(string.substring(with: range))\" breaks inside itself in \"\(text.string)\" (\(context))",
                                     file: file, line: line)
        }
    }

    /// No visible label of the view needs more height than it has: nothing is cut with "...".
    private func assertNothingCut(in root: UIView, _ context: String, file: StaticString = #file, line: UInt = #line) {
        for label in labels(in: root) where label.isVisible && !(label.text ?? "").isEmpty {
            let needed = label.sizeThatFits(CGSize(width: label.bounds.width, height: .greatestFiniteMagnitude)).height
            XCTAssertLessThanOrEqual(needed, label.bounds.height + 0.5, "\"\(label.text ?? "")\" is cut (\(context))",
                                     file: file, line: line)
        }
    }
}

private extension UIView {
    /// Every view of `type` under this one, depth first.
    func descendants<T: UIView>(_ type: T.Type) -> [T] {
        return subviews.flatMap { [$0 as? T].compactMap { $0 } + $0.descendants(type) }
    }

    /// The first view under this one, itself included, with the accessibility identifier.
    func descendant(withIdentifier identifier: String) -> UIView? {
        if accessibilityIdentifier == identifier {
            return self
        }
        for subview in subviews {
            if let found = subview.descendant(withIdentifier: identifier) {
                return found
            }
        }
        return nil
    }

    /// Shown on the screen: neither it nor any view above it is hidden.
    var isVisible: Bool {
        var view: UIView? = self
        while let current = view {
            if current.isHidden || current.alpha < 0.01 {
                return false
            }
            view = current.superview
        }
        return window != nil
    }
}

/// Stage 5: the first hold of the microphone asks iOS, and the answer comes after the finger has left the
/// button. Allowed then, the recording started on the answer went on with nobody holding it.
class VoiceHoldGateTests: XCTestCase {
    func testAHoldWithTheMicrophoneAllowedRecordsAtOnce() {
        var gate = VoiceHoldGate()
        let hold = gate.begin()
        XCTAssertTrue(gate.isHeld)
        XCTAssertTrue(gate.mayRecord(for: hold), "the hold did not record with the microphone allowed")
    }

    func testTheAnswerAfterTheHoldStartsNoRecording() {
        var gate = VoiceHoldGate()
        let hold = gate.begin()
        gate.end()
        XCTAssertFalse(gate.isHeld)
        XCTAssertFalse(gate.mayRecord(for: hold), "allowed after the hold had ended, a recording started")
    }

    func testTheAnswerForAnEarlierHoldStartsNoRecording() {
        var gate = VoiceHoldGate()
        let first = gate.begin()
        gate.end()
        let second = gate.begin()
        XCTAssertFalse(gate.mayRecord(for: first), "the answer for an earlier hold started a recording")
        XCTAssertTrue(gate.mayRecord(for: second), "the hold that is on did not record")
    }
}

/// Tester 8249: the timer of a locked recording stood still while a finger dragged or held the chat, and
/// a recording could not be paused.
class VoiceRecordingClockTests: XCTestCase {
    func testTheTimeRunsFromTheStart() {
        var clock = VoiceRecordingClock()
        let start = Date(timeIntervalSinceReferenceDate: 1_000)
        XCTAssertNil(clock.elapsed(at: start), "a clock that never started showed a time")
        clock.start(at: start)
        XCTAssertTrue(clock.isRunning)
        XCTAssertEqual(clock.elapsed(at: start.addingTimeInterval(7.5)) ?? -1, 7.5, accuracy: 0.001)
    }

    func testAPausedStretchIsLeftOut() {
        var clock = VoiceRecordingClock()
        let start = Date(timeIntervalSinceReferenceDate: 1_000)
        clock.start(at: start)
        clock.pause(at: start.addingTimeInterval(4))
        XCTAssertFalse(clock.isRunning)
        XCTAssertEqual(clock.elapsed(at: start.addingTimeInterval(30)) ?? -1, 4, accuracy: 0.001,
                       "the time went on while the recording was paused")
        clock.resume(at: start.addingTimeInterval(30))
        XCTAssertEqual(clock.elapsed(at: start.addingTimeInterval(33)) ?? -1, 7, accuracy: 0.001,
                       "after the pause the time did not go on from where it stood")
    }

    func testRepeatedPausesAndResumesAddUp() {
        var clock = VoiceRecordingClock()
        let start = Date(timeIntervalSinceReferenceDate: 1_000)
        clock.start(at: start)
        clock.pause(at: start.addingTimeInterval(2))
        clock.pause(at: start.addingTimeInterval(5))
        clock.resume(at: start.addingTimeInterval(10))
        clock.resume(at: start.addingTimeInterval(11))
        clock.pause(at: start.addingTimeInterval(13))
        clock.resume(at: start.addingTimeInterval(20))
        // Recorded: 0-2, 10-13 and 20-21; the second pause and the second resume change nothing.
        XCTAssertEqual(clock.elapsed(at: start.addingTimeInterval(21)) ?? -1, 6, accuracy: 0.001)
    }

    func testANewRecordingStartsAtZero() {
        var clock = VoiceRecordingClock()
        let start = Date(timeIntervalSinceReferenceDate: 1_000)
        clock.start(at: start)
        clock.pause(at: start.addingTimeInterval(3))
        clock.reset()
        XCTAssertNil(clock.elapsed(at: start.addingTimeInterval(4)))
        clock.start(at: start.addingTimeInterval(50))
        XCTAssertEqual(clock.elapsed(at: start.addingTimeInterval(51)) ?? -1, 1, accuracy: 0.001)
    }

    func testTheRecordingTimerTicksWhileTheChatIsDragged() {
        var ticks = 0
        let timer = ChatInputView.scheduleRecordingTimer(interval: 0.05) { _ in
            ticks += 1
        }
        defer {
            timer.invalidate()
        }
        // While a finger drags a scroll view the main loop runs in the tracking mode. One run of the loop
        // returns after the first source it serves, so run it until the timer ticks or the time is up.
        let deadline = Date(timeIntervalSinceNow: 1.0)
        while ticks == 0 && Date() < deadline {
            _ = RunLoop.main.run(mode: RunLoopMode.UITrackingRunLoopMode, before: deadline)
        }
        XCTAssertGreaterThan(ticks, 0, "the timer stood still while the chat was dragged")
    }
}

/// Stage 5: "Share" into Khandaq. The extension hands what is shared to the app through the app group's
/// inbox, which exists only while both targets declare the group: without it every share failed.
class ShareInboxTests: XCTestCase {
    override func tearDown() {
        ShareInboxStorage.clearPendingShare()
        super.tearDown()
    }

    func testTheAppGroupContainerIsThere() {
        XCTAssertNotNil(ShareInboxStorage.containerURL(),
                        "no container of group.org.khandaq.messenger: the app does not declare the app group")
    }

    func testAPendingShareIsKeptTakenAndCleared() {
        let payload = ShareInboxPayload(version: 1, createdAt: 1, items: [
            ShareInboxItem(type: .text, text: "Salam", fileName: nil, relativePath: nil),
        ])
        XCTAssertTrue(ShareInboxStorage.savePendingShare(payload), "the share was not kept")
        XCTAssertEqual(ShareInboxStorage.loadPendingShare()?.items.first?.text, "Salam")
        ShareInboxStorage.clearPendingShare()
        XCTAssertNil(ShareInboxStorage.loadPendingShare(), "the share stayed after it was taken")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): the photos and videos of a share go through the preview of the
    /// chat it goes to; a document, an animation, a voice note and a text go as before.
    func testThePhotosAndVideosOfAShareGoThroughThePreview() {
        func file(_ name: String) -> ShareInboxItem {
            return ShareInboxItem(type: .file, text: nil, fileName: name, relativePath: "inbox/" + name)
        }
        for name in ["IMG_1.jpg", "IMG_2.HEIC", "shot.png", "clip.mov", "clip.mp4"] {
            XCTAssertTrue(ShareInboxStorage.isPhotoOrVideo(file(name)), name)
        }
        for name in ["paper.pdf", "notes.txt", "smile.gif", "voice.m4a", "archive.zip", "noext"] {
            XCTAssertFalse(ShareInboxStorage.isPhotoOrVideo(file(name)), name)
        }
        XCTAssertFalse(ShareInboxStorage.isPhotoOrVideo(ShareInboxItem(type: .text, text: "IMG_1.jpg", fileName: "IMG_1.jpg",
                                                                       relativePath: nil)))
    }

    /// KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG of a share goes as a file, without the preview of the
    /// chat, as a document does; it went through the preview as a photo.
    func testAnSVGOfAShareGoesAsAFile() {
        func file(_ name: String) -> ShareInboxItem {
            return ShareInboxItem(type: .file, text: nil, fileName: name, relativePath: "inbox/" + name)
        }
        XCTAssertEqual(["drawing.svg", "Plan.SVG", "map.svgz"].map { ShareInboxStorage.isPhotoOrVideo(file($0)) },
                       [false, false, false])
        XCTAssertTrue(ShareInboxStorage.isPhotoOrVideo(file("drawing.png")))
    }

    /// Saved Messages keeps every file as it came; a photo or a video that is not in the inbox goes as before.
    func testOnlyThePhotosAndVideosInTheInboxGoThroughThePreviewOfAChat() {
        let items = ["IMG_1.jpg", "paper.pdf", "clip.mov"].map {
            ShareInboxItem(type: .file, text: nil, fileName: $0, relativePath: "inbox/" + $0)
        } + [ShareInboxItem(type: .file, text: nil, fileName: "gone.jpg", relativePath: nil)]
        let inbox: (ShareInboxItem) -> String? = { $0.relativePath.map { "/inbox/" + $0 } }
        XCTAssertEqual(ShareInboxStorage.throughPreview(items, toSavedMessages: false, at: inbox), [true, false, true, false])
        XCTAssertEqual(ShareInboxStorage.throughPreview(items, toSavedMessages: true, at: inbox), [false, false, false, false])
    }

    /// The items of the preview are read out of the inbox before it is cleared: a photo's bytes, a video copied to a file
    /// of its own (the preview removes the copy of an item it drops); one that cannot be read goes as a file, as before.
    func testTheItemsOfThePreviewOutliveTheInbox() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("share-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 3), format: format).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 4, height: 3))
        }
        try XCTUnwrap(UIImageJPEGRepresentation(picture, 0.9)).write(to: folder.appendingPathComponent("IMG_1.jpg"))
        try Data([0, 0, 0, 20]).write(to: folder.appendingPathComponent("clip.mov"))
        try Data([1, 2, 3]).write(to: folder.appendingPathComponent("broken.jpg"))
        let shared = ["IMG_1.jpg", "clip.mov", "broken.jpg"].map {
            ShareInboxItem(type: .file, text: nil, fileName: $0, relativePath: $0)
        }

        let read = SharedMediaHandoff.previewItems(of: shared) { folder.appendingPathComponent($0.relativePath ?? "").path }
        try FileManager.default.removeItem(at: folder)

        XCTAssertEqual(read.items.count, 2)
        XCTAssertEqual(read.unread.map { $0.fileName }, ["broken.jpg"], "a photo that cannot be read is lost")
        guard case .image(let photo, let photoName)? = read.items.first else {
            return XCTFail("no photo")
        }
        XCTAssertEqual(photoName, "IMG_1.jpg")
        XCTAssertEqual(photo.size, CGSize(width: 4, height: 3))
        guard case .video(let copy, let clipName) = read.items[1] else {
            return XCTFail("no video")
        }
        XCTAssertEqual(clipName, "clip.mov")
        XCTAssertTrue(FileManager.default.fileExists(atPath: copy.path), "the video went with the inbox")
        try? FileManager.default.removeItem(at: copy)
    }

    /// KHANDAQ (task 14, MED-14): a shared video over the limit is weighed as a picked one is and refused before the
    /// preview, named, rather than sent as a file or made smaller after Send; one under it still goes to the preview.
    func testASharedVideoOverTheLimitIsRefusedAsAPickedOne() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("share-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        let bytes = VideoSendPreprocessor.maxInputBytes + 1
        // Of that length without its bytes: a sparse file.
        for name in ["big.mov", "huge.mp4"] {
            let url = folder.appendingPathComponent(name)
            XCTAssertTrue(FileManager.default.createFile(atPath: url.path, contents: nil))
            let handle = try FileHandle(forWritingTo: url)
            try handle.truncate(atOffset: UInt64(bytes))
            try handle.close()
        }
        try Data([0, 0, 0, 20]).write(to: folder.appendingPathComponent("clip.mov"))
        let shared = ["big.mov", "clip.mov", "huge.mp4"].map {
            ShareInboxItem(type: .file, text: nil, fileName: $0, relativePath: $0)
        }

        let read = SharedMediaHandoff.previewItems(of: shared) { folder.appendingPathComponent($0.relativePath ?? "").path }

        XCTAssertEqual(read.refusal, .fileTooLarge(name: "big.mov", bytes: bytes), "the first video over the limit is not named")
        XCTAssertEqual(read.unread.map { $0.fileName }, [], "a video over the limit goes as a file")
        XCTAssertEqual(read.items.count, 1)
        guard case .video(let copy, let name)? = read.items.first else {
            return XCTFail("the video under the limit did not go to the preview")
        }
        XCTAssertEqual(name, "clip.mov")
        try? FileManager.default.removeItem(at: copy)
    }

    /// What waits for a chat keeps why a shared video was refused, the first one, and a refusal alone waits too: the chat
    /// says it once it is on screen.
    func testTheHandoffKeepsWhyAVideoWasRefused() throws {
        let handoff = SharedMediaHandoff()
        let tooLarge = VideoSendError.fileTooLarge(name: "big.mov", bytes: 600_000_000)
        handoff.hand([], toChat: "nothing")
        XCTAssertNil(handoff.take(forChat: "nothing"), "nothing to say waits")
        handoff.hand([], problem: tooLarge, toChat: "alone")
        let alone = try XCTUnwrap(handoff.take(forChat: "alone"), "a refusal alone does not wait")
        XCTAssertEqual(alone.items.count, 0)
        XCTAssertEqual(alone.problem as? VideoSendError, tooLarge)
        handoff.hand([.image(UIImage(), fileName: "a.jpg")], problem: tooLarge, toChat: "both")
        handoff.hand([.image(UIImage(), fileName: "b.jpg")], problem: VideoSendError.noRoom(name: "c.mov"), toChat: "both")
        let both = try XCTUnwrap(handoff.take(forChat: "both"))
        XCTAssertEqual(both.items.count, 2)
        XCTAssertEqual(both.problem as? VideoSendError, tooLarge, "a later refusal took the place of the first")
    }

    /// The share extension takes twenty photos, videos and files at once, as the attach sheet does.
    func testTheShareExtensionTakesTwenty() throws {
        let plugIns = try XCTUnwrap(Bundle.main.builtInPlugInsURL)
        let info = try XCTUnwrap(NSDictionary(contentsOf: plugIns.appendingPathComponent("shareextension.appex/Info.plist")),
                                 "no share extension in the app")
        let attributes = (info["NSExtension"] as? [String: Any])?["NSExtensionAttributes"] as? [String: Any]
        let rule = try XCTUnwrap(attributes?["NSExtensionActivationRule"] as? [String: Any])
        for key in ["NSExtensionActivationSupportsImageWithMaxCount", "NSExtensionActivationSupportsMovieWithMaxCount",
                    "NSExtensionActivationSupportsFileWithMaxCount"] {
            XCTAssertEqual(rule[key] as? Int, 20, key)
        }
    }

    /// Texts, a page link, a file that answers under a text type (a .txt from Files) and a picture as
    /// plain data: all of them, in the order they were given, the texts that follow one another as one.
    /// The file's link travels as a property list on iOS: read as plain data it gave no file at all.
    func testEverythingSharedIsReadInTheOrderGiven() throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: directory)
        }
        let notes = directory.appendingPathComponent("notes.txt")
        try Data("Hike on Saturday at nine".utf8).write(to: notes)
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 4)).pngData { context in
            UIColor.white.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 4, height: 4))
        }

        let item = NSExtensionItem()
        item.attributedContentText = NSAttributedString(string: " A note above it ")
        item.attachments = [
            NSItemProvider(item: "Second text" as NSString, typeIdentifier: UTType.plainText.identifier),
            NSItemProvider(item: URL(string: "https://example.org/page")! as NSURL, typeIdentifier: UTType.url.identifier),
            try XCTUnwrap(NSItemProvider(contentsOf: notes)),
            NSItemProvider(item: picture as NSData, typeIdentifier: UTType.png.identifier),
        ]

        let collected = expectation(description: "collected")
        var items = [ShareInboxItem]()
        ShareInboxCollector.collect([item]) { result in
            items = result
            collected.fulfill()
        }
        wait(for: [collected], timeout: 10)

        XCTAssertEqual(items.map { $0.type }, [.text, .file, .file])
        XCTAssertEqual(items.compactMap { $0.text }, ["A note above it\nSecond text\nhttps://example.org/page"])
        XCTAssertEqual(items.compactMap { $0.fileName }, ["notes.txt", "photo.png"])
        for file in items where file.type == .file {
            let path = try XCTUnwrap(ShareInboxStorage.absolutePath(for: file))
            XCTAssertTrue(FileManager.default.fileExists(atPath: path), "\(file.fileName ?? "") is not in the inbox")
        }
        guard items.count == 3 else {
            return
        }
        let notesPath = try XCTUnwrap(ShareInboxStorage.absolutePath(for: items[1]))
        XCTAssertEqual(try String(contentsOfFile: notesPath, encoding: .utf8), "Hike on Saturday at nine")
    }

    /// Another app shared again before the question about the first share was answered: answering it
    /// takes only the first share's files, and the newer share waits for its own question.
    func testANewerShareWaitsWhenTheEarlierOneIsTaken() throws {
        let first = try XCTUnwrap(ShareInboxStorage.storeFileData(Data("one".utf8), suggestedName: "one.txt"))
        let earlier = ShareInboxPayload(version: 1, createdAt: 1, items: [first])
        XCTAssertTrue(ShareInboxStorage.savePendingShare(earlier))
        let second = try XCTUnwrap(ShareInboxStorage.storeFileData(Data("two".utf8), suggestedName: "two.txt"))
        let later = ShareInboxPayload(version: 1, createdAt: 2, items: [second])
        XCTAssertTrue(ShareInboxStorage.savePendingShare(later))
        let firstPath = try XCTUnwrap(ShareInboxStorage.absolutePath(for: first))
        let secondPath = try XCTUnwrap(ShareInboxStorage.absolutePath(for: second))

        ShareInboxStorage.clearPendingShare(earlier)
        XCTAssertEqual(ShareInboxStorage.loadPendingShare()?.createdAt, 2, "the newer share was lost")
        XCTAssertFalse(FileManager.default.fileExists(atPath: firstPath), "the earlier share's file stayed")
        XCTAssertTrue(FileManager.default.fileExists(atPath: secondPath), "the newer share's file went")

        ShareInboxStorage.clearPendingShare(later)
        XCTAssertNil(ShareInboxStorage.loadPendingShare())
        XCTAssertFalse(FileManager.default.fileExists(atPath: secondPath))
    }

    func testTextsThatFollowOneAnotherAreOneMessage() {
        let title = ShareInboxItem(type: .text, text: "Stage 5", fileName: nil, relativePath: nil)
        let link = ShareInboxItem(type: .text, text: "https://example.org/page", fileName: nil, relativePath: nil)
        let file = ShareInboxItem(type: .file, text: nil, fileName: "notes.txt", relativePath: "inbox/notes.txt")
        let joined = ShareInboxCollector.joinedTexts([title, link, file, title])
        XCTAssertEqual(joined.map { $0.type }, [.text, .file, .text])
        XCTAssertEqual(joined.compactMap { $0.text }, ["Stage 5\nhttps://example.org/page", "Stage 5"])
    }

    /// A shared text has no counter under a field: one that does not fit a message goes in parts that
    /// do, ended between words, instead of being cut short by objcTox.
    func testALongTextGoesInPartsThatFit() {
        XCTAssertEqual(AirComposeLimit.parts(of: "Salam"), ["Salam"])

        let words = Array(repeating: "привет", count: 600).joined(separator: " ")
        let parts = AirComposeLimit.parts(of: words)
        XCTAssertGreaterThan(parts.count, 1)
        for part in parts {
            XCTAssertLessThanOrEqual(part.utf8.count, AirComposeLimit.bytes)
            XCTAssertTrue(part.split(separator: " ").allSatisfy { $0 == "привет" }, "a word was cut")
        }
        XCTAssertEqual(parts.joined(separator: " "), words)

        // A line break in the second half ends the part there.
        let lines = String(repeating: "a", count: 1000) + "\n" + String(repeating: "b c ", count: 200)
        XCTAssertEqual(AirComposeLimit.parts(of: lines).first, String(repeating: "a", count: 1000))

        // Without a space, at the last whole character that fits: two bytes each here.
        let unbroken = String(repeating: "ж", count: 1000)
        let halves = AirComposeLimit.parts(of: unbroken)
        XCTAssertEqual(halves.map { $0.count }, [667, 333])
        XCTAssertEqual(halves.joined(), unbroken)
    }

    func testTheSameTextTwiceIsSentOnce() {
        let text = ShareInboxItem(type: .text, text: "Salam", fileName: nil, relativePath: nil)
        XCTAssertEqual(ShareInboxCollector.deduplicated([text, text]).count, 1)
    }

    /// QA-Live 2026-11-13: a shared text toxcore refuses waits in its chat with "Retry", as one from the
    /// composer does, instead of an alert that the closing "Send to" sheet can swallow. Without a person
    /// to send to again nothing is kept, and the caller shows the error.
    func testARefusedSharedTextWaitsInItsChatWithRetry() {
        let sends = AirFailedSends()
        XCTAssertTrue(sends.keepRefusedShare("https://khandaq.org/", toChat: "chat-a", hasPerson: true))
        XCTAssertEqual(sends.items(forChat: "chat-a").map { $0.text }, ["https://khandaq.org/"])

        XCTAssertFalse(sends.keepRefusedShare("https://khandaq.org/", toChat: "chat-b", hasPerson: false),
                       "a chat whose person was removed kept a text nobody can be sent it again")
        XCTAssertTrue(sends.items(forChat: "chat-b").isEmpty)
        XCTAssertFalse(sends.keepRefusedShare("", toChat: "chat-a", hasPerson: true))
        XCTAssertEqual(sends.items(forChat: "chat-a").count, 1)
    }

    func testALongTextIsShortenedAtAWordAboveTheChats() {
        let words = Array(repeating: "word", count: 100).joined(separator: " ")
        let payload = ShareInboxPayload(version: 1, createdAt: 1, items: [
            ShareInboxItem(type: .text, text: words, fileName: nil, relativePath: nil),
            ShareInboxItem(type: .file, text: nil, fileName: "notes.txt", relativePath: "inbox/notes.txt"),
        ])
        let lines = ShareInboxStorage.summary(of: payload).components(separatedBy: "\n")
        XCTAssertEqual(lines.count, 2)
        XCTAssertLessThanOrEqual(lines[0].count, 300)
        XCTAssertTrue(lines[0].hasSuffix("word"), "the text was cut inside a word")
        XCTAssertEqual(lines[1], "notes.txt")
    }

    // MARK: - SYS-01: a file the extension could not read (docs/DESIGN-forward-multi.md section 7.1)

    /// What the collector gives for `extensionItems`, once every provider has answered.
    private func collected(_ extensionItems: [NSExtensionItem]) -> [ShareInboxItem] {
        let done = expectation(description: "collected")
        var items = [ShareInboxItem]()
        ShareInboxCollector.collect(extensionItems) { result in
            items = result
            done.fulfill()
        }
        wait(for: [done], timeout: 10)
        return items
    }

    /// A folder of the test's own, removed as the test ends.
    private func folder() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("share-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: directory)
        }
        return directory
    }

    /// A file the extension could not read keeps its place among the others: a file with no copy in the inbox, under
    /// the name its provider gave, so that the chat it goes to says it was not sent; the others are read in their
    /// order. Before, it was left out without a word.
    func testAFileThatCouldNotBeReadKeepsItsPlaceAmongTheOthers() throws {
        let notes = try folder().appendingPathComponent("notes.txt")
        try Data("Lesson at nine".utf8).write(to: notes)
        let refused = NSItemProvider()
        refused.suggestedName = "Lessons.pdf"
        refused.registerDataRepresentation(forTypeIdentifier: UTType.pdf.identifier, visibility: .all) { completion in
            completion(nil, CocoaError(.fileReadNoPermission))
            return nil
        }
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 4)).pngData { context in
            UIColor.white.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 4, height: 4))
        }
        let item = NSExtensionItem()
        item.attachments = [
            try XCTUnwrap(NSItemProvider(contentsOf: notes)),
            refused,
            NSItemProvider(item: picture as NSData, typeIdentifier: UTType.png.identifier),
        ]

        let items = collected([item])

        XCTAssertEqual(items.map { $0.type }, [.file, .file, .file], "the file that could not be read was left out")
        XCTAssertEqual(items.map { $0.fileName }, ["notes.txt", "Lessons.pdf", "photo.png"], "not in the order given")
        XCTAssertEqual(items.map { $0.relativePath == nil }, [false, true, false],
                       "not only the file that could not be read is without a copy in the inbox")
        for file in items where file.relativePath != nil {
            let path = try XCTUnwrap(ShareInboxStorage.absolutePath(for: file))
            XCTAssertTrue(FileManager.default.fileExists(atPath: path), "\(file.fileName ?? "") is not in the inbox")
        }
    }

    /// A file gone by the time the extension reads it is kept as one not read, after the text that came with it.
    func testAFileGoneBeforeItIsReadIsKeptAsNotRead() throws {
        let plan = try folder().appendingPathComponent("plan.txt")
        try Data("Meet at the station".utf8).write(to: plan)
        let gone = try XCTUnwrap(NSItemProvider(contentsOf: plan))
        try FileManager.default.removeItem(at: plan)
        let item = NSExtensionItem()
        item.attributedContentText = NSAttributedString(string: "For the lesson")
        item.attachments = [gone]

        let items = collected([item])

        XCTAssertEqual(items.map { $0.type }, [.text, .file], "the file that was gone was left out")
        guard items.count == 2 else {
            return
        }
        XCTAssertEqual(items[0].text, "For the lesson")
        XCTAssertNil(items[1].relativePath, "a file that was gone has a copy in the inbox")
    }

    /// The sealed inbox (spaces on, docs/DESIGN-spaces.md 9.6) keeps a share with a file that could not be read: its
    /// other files are sealed and it is kept, the file not read in its place. Before, a file without a copy refused the
    /// whole share, and nothing of it went.
    func testASealedShareKeepsAFileThatWasNotRead() throws {
        let container = try folder()
        let inbox = container.appendingPathComponent("inbox", isDirectory: true)
        try FileManager.default.createDirectory(at: inbox, withIntermediateDirectories: true, attributes: nil)
        let keychain = ShareTestKeychain()
        XCTAssertNotNil(ShareInboxSeal.publish(in: container, keychain: keychain))
        try Data("Lesson at nine".utf8).write(to: inbox.appendingPathComponent("notes.txt"))
        let payload = ShareInboxPayload(version: 1, createdAt: 1_765_000_000, items: [
            ShareInboxItem(type: .file, text: nil, fileName: "notes.txt", relativePath: "inbox/notes.txt"),
            ShareInboxItem(type: .file, text: nil, fileName: "Lessons.pdf", relativePath: nil),
        ])

        XCTAssertTrue(ShareInboxSeal.sealShare(payload, in: container), "a file not read refused the whole share")
        XCTAssertTrue(ShareInboxSeal.isSealedFile(inbox.appendingPathComponent("notes.txt")),
                      "the file that was read is in the clear in the group")
        let opened = try XCTUnwrap(ShareInboxSeal.openShare(in: container, keychain: keychain),
                                   "the share was not kept")
        XCTAssertEqual(opened.items.map { $0.fileName }, ["notes.txt", "Lessons.pdf"])
        XCTAssertEqual(opened.items.map { $0.relativePath }, ["inbox/notes.txt", nil])
    }

    /// The question of where a share goes does not name a file that could not be read: that file does not go.
    func testTheQuestionOfAShareDoesNotNameAFileThatWasNotRead() {
        let payload = ShareInboxPayload(version: 1, createdAt: 1, items: [
            ShareInboxItem(type: .text, text: "For the lesson", fileName: nil, relativePath: nil),
            ShareInboxItem(type: .file, text: nil, fileName: "Lessons.pdf", relativePath: nil),
            ShareInboxItem(type: .file, text: nil, fileName: "notes.txt", relativePath: "inbox/notes.txt"),
        ])
        XCTAssertEqual(ShareInboxStorage.summary(of: payload), "For the lesson\nnotes.txt",
                       "the question names a file that does not go")
    }

    /// A share of files none of which could be read has nothing to go: it is not kept, and the sheet of the extension
    /// says so at once. One with something to go is kept with the file not read in its place, sealed or not.
    func testAShareWithNothingToGoIsNotKept() throws {
        let notRead = ShareInboxItem(type: .file, text: nil, fileName: "Lessons.pdf", relativePath: nil)
        let nothing = ShareInboxPayload(version: 1, createdAt: 1, items: [notRead])
        XCTAssertFalse(ShareInboxStorage.savePendingShare(nothing), "a share with nothing to go was kept")
        XCTAssertNil(ShareInboxStorage.loadPendingShare(), "a share with nothing to go waits for a chat")

        let text = ShareInboxItem(type: .text, text: "For the lesson", fileName: nil, relativePath: nil)
        let some = ShareInboxPayload(version: 1, createdAt: 2, items: [text, notRead])
        XCTAssertTrue(ShareInboxStorage.savePendingShare(some), "a share with a text and a file not read was not kept")
        let kept = try XCTUnwrap(ShareInboxStorage.loadPendingShare(),
                                 "a share with a text and a file not read is lost")
        XCTAssertEqual(kept.items.map { $0.type }, [.text, .file])
        XCTAssertEqual(kept.items.map { $0.relativePath }, [nil, nil])
    }

    /// A file whose provider does not answer within the limit (30 s, as Android's) is one not read, in its place; the
    /// others are read and the share goes on. Before, the sheet waited for it for ever. What it gives after the limit
    /// is not kept in the inbox.
    func testAFileThatDoesNotComeWithinTheLimitIsNotReadAndTheOthersAre() throws {
        let limit = ShareInboxCollector.readLimit
        ShareInboxCollector.readLimit = 0.5
        defer {
            ShareInboxCollector.readLimit = limit
        }
        let notes = try folder().appendingPathComponent("notes.txt")
        try Data("Lesson at nine".utf8).write(to: notes)
        let held = NSLock()
        var answer: ((Data?, Error?) -> Void)?
        let slow = NSItemProvider()
        slow.suggestedName = "Lessons.pdf"
        slow.registerDataRepresentation(forTypeIdentifier: UTType.pdf.identifier, visibility: .all) { completion in
            held.lock()
            answer = completion
            held.unlock()
            return nil
        }
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 4)).pngData { context in
            UIColor.white.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 4, height: 4))
        }
        let item = NSExtensionItem()
        item.attachments = [
            try XCTUnwrap(NSItemProvider(contentsOf: notes)),
            slow,
            NSItemProvider(item: picture as NSData, typeIdentifier: UTType.png.identifier),
        ]

        let items = collected([item])

        XCTAssertEqual(items.map { $0.fileName }, ["notes.txt", "Lessons.pdf", "photo.png"], "not in the order given")
        XCTAssertEqual(items.map { $0.relativePath == nil }, [false, true, false],
                       "not only the file that did not come is without a copy in the inbox")
        let inbox = try XCTUnwrap(ShareInboxStorage.inboxDirectoryURL())
        let kept = try FileManager.default.contentsOfDirectory(atPath: inbox.path).sorted()
        held.lock()
        let late = answer
        held.unlock()
        let lateAnswer = try XCTUnwrap(late, "the slow provider was not asked")
        lateAnswer(Data("%PDF-1.4 Lessons".utf8), nil)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 1))
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: inbox.path).sorted(), kept,
                       "what came after the limit was kept in the inbox")
    }

    /// The reading of one provider gives its items once. At the limit it cancels the load it waits for, a load that
    /// starts later too, and gives what an answer with nothing gives there; an answer that comes after is not kept,
    /// and a file it put in the inbox goes.
    func testAReadingPastItsLimitCancelsItsLoadAndKeepsNothingThatComesAfter() throws {
        var given: [[ShareInboxItem]] = []
        let reading = ShareInboxCollector.Reading { given.append($0) }
        let load = Progress(totalUnitCount: 1)
        reading.waits(failing: ShareInboxCollector.notRead(named: "Lessons.pdf"))
        reading.runs(load)
        XCTAssertFalse(reading.isOver)

        reading.expire()

        XCTAssertTrue(load.isCancelled, "the load waited for was not cancelled")
        XCTAssertTrue(reading.isOver)
        XCTAssertEqual(given.map { $0.map { $0.fileName } }, [["Lessons.pdf"]])
        XCTAssertEqual(given.map { $0.map { $0.relativePath } }, [[nil]], "the file that did not come has a copy")
        let next = Progress(totalUnitCount: 1)
        reading.runs(next)
        XCTAssertTrue(next.isCancelled, "a load started after the limit runs on")
        let late = try XCTUnwrap(ShareInboxStorage.storeFileData(Data("%PDF-1.4".utf8), suggestedName: "Lessons.pdf"))
        let path = try XCTUnwrap(ShareInboxStorage.absolutePath(for: late))
        reading.answer([late])
        XCTAssertFalse(FileManager.default.fileExists(atPath: path), "what came after the limit stayed in the inbox")
        reading.expire()
        XCTAssertEqual(given.count, 1, "the reading gave its items more than once")

        var read: [[ShareInboxItem]] = []
        let inTime = ShareInboxCollector.Reading { read.append($0) }
        let answered = Progress(totalUnitCount: 1)
        inTime.waits(failing: ShareInboxCollector.notRead(named: "plan.txt"))
        inTime.runs(answered)
        let notes = try XCTUnwrap(ShareInboxStorage.storeFileData(Data("Lesson".utf8), suggestedName: "notes.txt"))
        inTime.answer([notes])
        inTime.expire()
        XCTAssertEqual(read.map { $0.map { $0.fileName } }, [[notes.fileName]], "an answer in time was not given once")
        XCTAssertFalse(answered.isCancelled, "a load that answered in time was cancelled")
        let notesPath = try XCTUnwrap(ShareInboxStorage.absolutePath(for: notes))
        XCTAssertTrue(FileManager.default.fileExists(atPath: notesPath), "a file read in time went")
    }

    /// The words of a file of a share that was not sent are Android's (air_file_prepare_failed): its English, Russian,
    /// Arabic and Chinese word for word, and a translation of their own in every language the app offers.
    func testTheWordsOfAFileNotSentAreAndroidsInEveryLanguage() throws {
        let android = ["en": "The file was not sent. Try again", "ru": "Файл не отправился. Попробуйте ещё раз",
                       "ar": "لم يُرسل الملف. حاول مرة أخرى", "zh": "文件未发送，请重试"]
        let missing = "\u{1}missing"
        for language in AppLanguageList.offered {
            let table = try XCTUnwrap(AppStrings.table(language), "the app holds no words of \(language)")
            let words = table.localizedString(forKey: "air_file_prepare_failed", value: missing, table: nil)
            XCTAssertNotEqual(words, missing, "\(language) has no words for a file of a share that was not sent")
            if let same = android[language] {
                XCTAssertEqual(words, same, "\(language): not Android's words")
            }
        }
    }
}

/// The app's private key of the sealed inbox, kept in memory for a test.
private final class ShareTestKeychain: ShareInboxKeychain {
    private var data: Data?

    func read() -> Data? {
        return data
    }

    func write(_ key: Data) -> Bool {
        data = key
        return true
    }
}

/// SYS-01 (docs/DESIGN-forward-multi.md 7.1): a file of a share that was not read is said where the share went, in
/// Android's words: under the field of the one chat it went to, as Android's AirComposerNotice says it, once nothing
/// stands over that chat; in the toast of a share to several chats, which stays until it is closed.
final class ShareNotSentTests: XCTestCase {
    private let words = "The file was not sent. Try again"
    private var said: [String] = []
    private var windows: [UIWindow] = []
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var secondsBefore: TimeInterval = 0

    override func setUp() {
        super.setUp()
        postBefore = SpokenGate.post
        secondsBefore = AirComposeHintView.noticeSeconds
        SpokenGate.post = { [weak self] notification, argument in
            guard notification == UIAccessibilityAnnouncementNotification else {
                return
            }
            self?.said.append((argument as? NSAttributedString)?.string ?? (argument as? String) ?? "")
        }
        // Past the cross-fade of the words (0.2 s), with room for a slow run.
        AirComposeHintView.noticeSeconds = 1.5
    }

    override func tearDown() {
        if let post = postBefore {
            SpokenGate.post = post
        }
        AirComposeHintView.noticeSeconds = secondsBefore
        windows.forEach { $0.isHidden = true }
        windows = []
        super.tearDown()
    }

    /// `controller` on the screen, in a window of the test's.
    private func shown(_ controller: UIViewController) {
        let window = UIWindow(frame: UIScreen.main.bounds)
        window.windowScene = AppDelegate.shared.window?.windowScene
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        windows.append(window)
    }

    /// `view` at the bottom of a screen of the test's, as the composer stands.
    private func shownAtTheBottom(_ view: UIView) {
        let screen = UIViewController()
        view.translatesAutoresizingMaskIntoConstraints = false
        screen.view.addSubview(view)
        NSLayoutConstraint.activate([
            view.leadingAnchor.constraint(equalTo: screen.view.leadingAnchor, constant: KQSpace.x16),
            view.trailingAnchor.constraint(equalTo: screen.view.trailingAnchor, constant: -KQSpace.x16),
            view.bottomAnchor.constraint(equalTo: screen.view.safeAreaLayoutGuide.bottomAnchor),
        ])
        shown(screen)
    }

    /// Runs the main loop until `done` holds or `seconds` pass; whether it holds.
    private func runLoop(for seconds: TimeInterval, until done: () -> Bool) -> Bool {
        let deadline = Date(timeIntervalSinceNow: seconds)
        while !done() && Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.02))
        }
        return done()
    }

    private func views(in view: UIView) -> [UIView] {
        return [view] + view.subviews.flatMap { views(in: $0) }
    }

    /// The line under the field says a file not sent in place of its hint, in the colour of a failure, and says it to
    /// VoiceOver once it shows; a hint that changes meanwhile waits, and comes back after the words' time.
    func testTheLineUnderTheFieldSaysAFileNotSentThenGivesItsHintBack() throws {
        let hint = AirComposeHintView()
        shownAtTheBottom(hint)
        hint.setHint(AirComposeHint(text: "Connecting to the network", dot: .transit), animated: false)

        hint.showNotice(words)

        XCTAssertEqual(hint.notice, words)
        XCTAssertEqual(hint.accessibilityLabel, words, "the line does not read the words")
        XCTAssertTrue(hint.saysSomething)
        let line = try XCTUnwrap(views(in: hint).compactMap { $0 as? UILabel }.first { $0.text == words },
                                 "the line does not show the words")
        XCTAssertEqual(line.textColor, KQColor.danger, "the words are not in the colour of a failure")
        XCTAssertTrue(runLoop(for: 2) { said == [words] }, "the words were not said once as they showed: \(said)")

        hint.setHint(AirComposeHint.none, animated: true)
        XCTAssertEqual(hint.accessibilityLabel, words, "a new hint took the place of the words")

        XCTAssertTrue(runLoop(for: 3) { hint.notice == nil }, "the words stayed past their time")
        XCTAssertEqual(hint.accessibilityLabel ?? "", "", "the line did not give its newest hint back")
        XCTAssertFalse(hint.saysSomething, "the line kept the room of words it says no more")
        XCTAssertEqual(line.textColor, KQColor.ink2, "the hint came back in the colour of a failure")
        XCTAssertEqual(said, [words], "the words were said again")
    }

    /// Typing gives the line back to the conversation before the words' time, as on Android.
    func testTypingInTheFieldGivesTheLineBack() throws {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let theme = try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
        let input = ChatInputView(theme: theme)
        input.useAirStyle()
        shownAtTheBottom(input)
        let hint = try XCTUnwrap(input.hintView, "the field has no line under it")
        let field = try XCTUnwrap(views(in: input).compactMap { $0 as? UITextView }.first, "no field")
        AirComposeHintView.noticeSeconds = 60
        hint.showNotice(words)
        XCTAssertEqual(hint.notice, words)

        field.text = "Salam"
        input.textViewDidChange(field)

        XCTAssertNil(hint.notice, "the words stayed as the person typed")
    }

    /// The words wait for the chat the share went to, once: another chat does not take them, and another space's
    /// opening forgets them.
    func testTheWordsWaitForTheirChatOnce() {
        let handoff = SharedMediaHandoff()
        let came = expectation(forNotification: SharedMediaHandoff.didChange, object: handoff, handler: nil)
        handoff.handNotice(words, toChat: "amina")
        wait(for: [came], timeout: 1)
        XCTAssertNil(handoff.takeNotice(forChat: "karim"), "another chat took the words")
        XCTAssertEqual(handoff.takeNotice(forChat: "amina"), words)
        XCTAssertNil(handoff.takeNotice(forChat: "amina"), "the words came twice")

        handoff.handNotice("", toChat: "amina")
        XCTAssertNil(handoff.takeNotice(forChat: "amina"), "no words waited")
        handoff.handNotice(words, toChat: "amina")
        handoff.forgetAll()
        XCTAssertNil(handoff.takeNotice(forChat: "amina"), "the words waited past their space")
    }

    /// The words come under the field once nothing stands over the chat: the send preview of the same share, which
    /// comes first, goes before them.
    func testTheWordsComeOnceNothingStandsOverTheChat() {
        let handoff = SharedMediaHandoff()
        let chat = UIViewController()
        shown(chat)
        var shownWords: [String] = []
        handoff.handNotice(words, toChat: "amina")
        chat.present(UIViewController(), animated: false)
        XCTAssertNotNil(chat.presentedViewController)

        handoff.deliverNotice(toChat: "amina", over: chat) { shownWords.append($0) }
        XCTAssertEqual(shownWords, [], "the words came under what stands over the chat")

        chat.dismiss(animated: false)
        XCTAssertTrue(runLoop(for: 2) { chat.presentedViewController == nil })
        handoff.deliverNotice(toChat: "amina", over: chat) { shownWords.append($0) }
        handoff.deliverNotice(toChat: "amina", over: chat) { shownWords.append($0) }
        XCTAssertEqual(shownWords, [words], "the words did not come once")
    }

    /// PWR-01: while something stands over the chat the words look again for a while only (a minute in the app), then
    /// wait: they come as what stood over the chat closes. Before, they looked again every half second for ever.
    func testTheWordsLookAgainForAWhileOnlyAndComeAsWhatStoodOverTheChatCloses() {
        let handoff = SharedMediaHandoff(center: NotificationCenter())
        handoff.lookEvery = 0.05
        handoff.lookFor = 0.4
        handoff.appIsActive = { true }
        let chat = UIViewController()
        shown(chat)
        var shownWords: [String] = []
        handoff.handNotice(words, toChat: "amina")
        chat.present(UIViewController(), animated: false)

        handoff.deliverNotice(toChat: "amina", over: chat) { shownWords.append($0) }
        XCTAssertTrue(handoff.isLooking(forChat: "amina"), "the words do not look again under what stands over them")
        XCTAssertTrue(runLoop(for: 3) { !handoff.isLooking(forChat: "amina") },
                      "the words looked again past their time")
        XCTAssertEqual(shownWords, [], "the words came under what stands over the chat")

        chat.dismiss(animated: false)
        XCTAssertTrue(runLoop(for: 2) { shownWords == [words] },
                      "the words did not come as what stood over the chat closed: \(shownWords)")
        XCTAssertFalse(handoff.isLooking(forChat: "amina"))
    }

    /// PWR-01: what tells that something over a chat closed is a view of no size, hidden, that takes no touch and
    /// that VoiceOver does not read. It tells once, after its container has left the window, and takes itself out
    /// of that container.
    func testTheWatchOfWhatStandsOverTheChatIsUnseenAndGoesOnceItTells() {
        let screen = UIViewController()
        shown(screen)
        let container = UIView(frame: screen.view.bounds)
        screen.view.addSubview(container)
        var told = 0
        let watch = PresentationEndWatch { told += 1 }
        container.addSubview(watch)
        XCTAssertTrue(watch.isHidden, "the watch is seen")
        XCTAssertEqual(watch.frame, .zero, "the watch has a size")
        XCTAssertFalse(watch.isUserInteractionEnabled, "the watch takes touches")
        XCTAssertFalse(watch.isAccessibilityElement, "VoiceOver reads the watch")
        XCTAssertTrue(watch.accessibilityElementsHidden, "VoiceOver reads what is in the watch")

        container.removeFromSuperview()
        XCTAssertEqual(told, 0, "the watch told while its container was still leaving the window")
        XCTAssertTrue(runLoop(for: 1) { told == 1 }, "the watch did not tell that its container left the window")
        XCTAssertNil(watch.superview, "the watch stayed in the container after it told")

        let again = UIView()
        screen.view.addSubview(again)
        again.addSubview(watch)
        again.removeFromSuperview()
        _ = runLoop(for: 0.2) { told > 1 }
        XCTAssertEqual(told, 1, "the watch told twice")
    }

    /// PWR-01: with the app not in front the words do not look again. Its coming to the front lets the chats look
    /// again (didChange) while words wait, and only then; the words look again from there and come.
    func testTheWordsDoNotLookAgainWhileTheAppIsNotInFront() {
        let center = NotificationCenter()
        let handoff = SharedMediaHandoff(center: center)
        handoff.lookEvery = 0.05
        var active = false
        handoff.appIsActive = { active }
        var changes = 0
        let watch = NotificationCenter.default.addObserver(forName: SharedMediaHandoff.didChange, object: handoff,
                                                           queue: nil) { _ in changes += 1 }
        defer {
            NotificationCenter.default.removeObserver(watch)
        }
        let chat = UIViewController()
        shown(chat)
        var shownWords: [String] = []
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        _ = runLoop(for: 0.2) { changes > 0 }
        XCTAssertEqual(changes, 0, "the app coming to the front made the chats look with no words waiting")

        handoff.handNotice(words, toChat: "amina")
        chat.present(UIViewController(), animated: false)
        handoff.deliverNotice(toChat: "amina", over: chat) { shownWords.append($0) }
        XCTAssertFalse(handoff.isLooking(forChat: "amina"), "the words looked again with the app not in front")

        active = true
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertTrue(runLoop(for: 1) { changes == 2 }, "the app coming to the front did not make the chats look")
        handoff.deliverNotice(toChat: "amina", over: chat) { shownWords.append($0) }
        XCTAssertTrue(handoff.isLooking(forChat: "amina"), "the words do not look again with the app in front")
        chat.dismiss(animated: false)
        XCTAssertTrue(runLoop(for: 2) { shownWords == [words] }, "the words were lost: \(shownWords)")
    }

    /// Under a lock the words neither come nor look again: they wait for it to go, which lets the chats look again.
    func testTheWordsWaitUnderALockAndComeOnceItGoes() {
        let center = NotificationCenter()
        let handoff = SharedMediaHandoff(center: center)
        handoff.appIsActive = { true }
        var locked = true
        handoff.underLock = { _ in locked }
        var changes = 0
        let watch = NotificationCenter.default.addObserver(forName: SharedMediaHandoff.didChange, object: handoff,
                                                           queue: nil) { _ in changes += 1 }
        defer {
            NotificationCenter.default.removeObserver(watch)
        }
        let chat = UIViewController()
        shown(chat)
        var shownWords: [String] = []
        handoff.handNotice(words, toChat: "amina")

        handoff.deliverNotice(toChat: "amina", over: chat) { shownWords.append($0) }
        XCTAssertEqual(shownWords, [], "the words came under the lock")
        XCTAssertFalse(handoff.isLooking(forChat: "amina"), "the words look again under the lock")

        locked = false
        center.post(name: .khandaqLockCoverDidChange, object: nil)
        XCTAssertTrue(runLoop(for: 1) { changes == 2 }, "the lock going did not make the chats look")
        handoff.deliverNotice(toChat: "amina", over: chat) { shownWords.append($0) }
        XCTAssertEqual(shownWords, [words], "the words were lost under the lock")
    }

    /// A share to several chats opens none: the toast of the result says the file not sent once, and stays until it is
    /// closed. A share read whole says nothing of it.
    func testAShareToSeveralChatsSaysAFileNotSentInItsToast() {
        let outcomes = [ForwardTargets.Outcome(id: "a", title: "Amina", went: true, refusal: ""),
                        ForwardTargets.Outcome(id: "k", title: "Karim", went: true, refusal: "")]
        let result = ForwardTargets.result(outcomes, deleted: 0, notRead: true)
        XCTAssertEqual(result.lines.map { $0.kind }, [.forwarded, .notRead])
        XCTAssertTrue(result.held, "the toast went by itself")
        XCTAssertTrue(result.sound)
        XCTAssertNil(result.open)
        XCTAssertEqual(MessageForwarder.toastText(result), "Forwarded to chats: 2\n" + words)

        let whole = ForwardTargets.result(outcomes, deleted: 0)
        XCTAssertEqual(whole.lines.map { $0.kind }, [.forwarded], "a share read whole said a file not sent")
        XCTAssertFalse(whole.held)
    }

    /// What can go of a share: a text, or a file with its copy in the inbox. A file without one is counted as not read,
    /// and so is one sealed whose copy does not open.
    func testTheFilesOfAShareWithoutACopyAreCountedAsNotRead() {
        let text = ShareInboxItem(type: .text, text: "For the lesson", fileName: nil, relativePath: nil)
        let notes = ShareInboxItem(type: .file, text: nil, fileName: "notes.txt", relativePath: "inbox/notes.txt")
        let notRead = ShareInboxItem(type: .file, text: nil, fileName: "Lessons.pdf", relativePath: nil)
        let sealed = ShareInboxItem(type: .file, text: nil, fileName: "plan.txt", relativePath: "inbox/plan.txt")
        XCTAssertEqual([text, notes, notRead, sealed].map { ShareInboxStorage.canGo($0) }, [true, true, false, true])
        let path: (ShareInboxItem) -> String? = { item in
            item.relativePath == "inbox/plan.txt" ? nil : item.relativePath.map { "/group/" + $0 }
        }
        XCTAssertEqual(ShareInboxStorage.filesNotRead([text, notes, notRead, sealed], at: path), 2)
        XCTAssertEqual(ShareInboxStorage.filesNotRead([text, notes], at: path), 0)
    }
}
