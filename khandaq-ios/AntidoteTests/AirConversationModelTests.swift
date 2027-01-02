// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit.UIGestureRecognizerSubclass
import XCTest
@testable import Antidote

/**
 The conversation screen's rules as plain values (redesign stage 2): the status of our messages, the
 runs of the transcript and the day marks, the presence line, the hint and the length counter under
 the field, the key in groups, the day strip and the best hours, and the two stores kept outside
 Realm (the hourly marks and the refused messages).
 */
class AirConversationModelTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var calendar: Calendar!
    private var temporaryDirectory: URL?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/Istanbul")!
        use("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        if let directory = temporaryDirectory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    // MARK: - Status of our messages

    func testStatusFollowsTheMessageAndThePerson() {
        XCTAssertEqual(AirEntryStatus.ofOutgoingText(isSaved: false, isDelivered: false, messageId: -1, personOnline: false), .transit)
        XCTAssertEqual(AirEntryStatus.ofOutgoingText(isSaved: false, isDelivered: false, messageId: -1, personOnline: true), .sending)
        XCTAssertEqual(AirEntryStatus.ofOutgoingText(isSaved: false, isDelivered: false, messageId: 7, personOnline: true), .sent)
        XCTAssertEqual(AirEntryStatus.ofOutgoingText(isSaved: false, isDelivered: true, messageId: 7, personOnline: false), .delivered)
        // Notes for yourself go nowhere and carry no mark.
        XCTAssertEqual(AirEntryStatus.ofOutgoingText(isSaved: true, isDelivered: true, messageId: 0, personOnline: false), .none)
    }

    func testEveryStatusHasItsIconAndWords() {
        XCTAssertEqual(AirEntryStatus.transit.iconName, "clock-3")
        XCTAssertEqual(AirEntryStatus.sending.iconName, "clock-3")
        XCTAssertEqual(AirEntryStatus.sent.iconName, "check")
        XCTAssertEqual(AirEntryStatus.delivered.iconName, "check-double")
        XCTAssertEqual(AirEntryStatus.failed.iconName, "alert")
        XCTAssertNil(AirEntryStatus.none.iconName)
        XCTAssertEqual(AirEntryStatus.failed.spokenText, "not sent")
        XCTAssertEqual(AirEntryStatus.transit.spokenText, "in transit")
    }

    // MARK: - The steps of a search (inbox #53, 29.11.2026)

    /// The log of a search shows the matches, the newest at the bottom: the counter counts from the newest one, up goes
    /// to an older match and down to a newer one.
    func testTheStepsOfASearchCountFromTheNewestMatch() {
        let newest = ChatSearchSteps(count: 12, current: nil, mayFindOlder: false)
        XCTAssertEqual(newest.current, 0, "the steps do not start at the newest match")
        XCTAssertEqual(newest.counterText, "1 of 12")
        XCTAssertEqual(newest.olderRow, 1)
        XCTAssertNil(newest.newerRow)
        XCTAssertTrue(newest.canGoOlder)
        XCTAssertFalse(newest.canGoNewer)

        let oldest = ChatSearchSteps(count: 12, current: 11, mayFindOlder: false)
        XCTAssertEqual(oldest.counterText, "12 of 12")
        XCTAssertNil(oldest.olderRow)
        XCTAssertEqual(oldest.newerRow, 10)
        XCTAssertFalse(oldest.canGoOlder, "up goes past the oldest match")
        XCTAssertTrue(ChatSearchSteps(count: 12, current: 11, mayFindOlder: true).canGoOlder,
                      "up does not look through the history the log has not loaded")
        XCTAssertEqual(ChatSearchSteps(count: 3, current: 7, mayFindOlder: false).current, 2, "the steps stand past the matches")
    }

    /// KHANDAQ (inbox #114): a field still empty has found nothing yet, and says nothing.
    func testTheStepsOfAnEmptyQuerySayNothing() {
        XCTAssertEqual(ChatSearchSteps.noQuery.counterText, "")
        XCTAssertFalse(ChatSearchSteps.noQuery.canGoOlder)
        XCTAssertFalse(ChatSearchSteps.noQuery.canGoNewer)
        let ignored = ChatSearchSteps(count: 4, current: 1, mayFindOlder: true, hasQuery: false)
        XCTAssertEqual(ignored, .noQuery, "steps without a query count matches")
    }

    /// Nothing found is said once no history is left to look through; before that, up looks further back.
    func testASearchThatMatchesNothingSaysSoOnceNoHistoryIsLeft() {
        let none = ChatSearchSteps(count: 0, current: 0, mayFindOlder: false)
        XCTAssertNil(none.current)
        XCTAssertEqual(none.counterText, String(localized: "global_search_no_results"))
        XCTAssertFalse(none.canGoOlder)
        XCTAssertFalse(none.canGoNewer)

        let notYet = ChatSearchSteps(count: 0, current: nil, mayFindOlder: true)
        XCTAssertEqual(notYet.counterText, "", "nothing found before the history was looked through")
        XCTAssertTrue(notYet.canGoOlder)
        XCTAssertFalse(notYet.canGoNewer)
    }

    // MARK: - Seen (0.2.57)

    func testOnlyAMessageThatHasLeftTurnsSeen() {
        XCTAssertEqual(AirEntryStatus.sent.applyingSeen(true), .seen)
        XCTAssertEqual(AirEntryStatus.delivered.applyingSeen(true), .seen)
        // What waits, is leaving or was refused keeps its mark, whatever the person has seen.
        XCTAssertEqual(AirEntryStatus.transit.applyingSeen(true), .transit)
        XCTAssertEqual(AirEntryStatus.sending.applyingSeen(true), .sending)
        XCTAssertEqual(AirEntryStatus.failed.applyingSeen(true), .failed)
        XCTAssertEqual(AirEntryStatus.none.applyingSeen(true), .none)
        // Not seen yet, or a person on an old client, which sends no read receipts: the marks stay.
        XCTAssertEqual(AirEntryStatus.sent.applyingSeen(false), .sent)
        XCTAssertEqual(AirEntryStatus.delivered.applyingSeen(false), .delivered)
        // A file goes the same way.
        XCTAssertEqual(AirFileEntryText.status(state: .done, delivered: true, personOnline: false).applyingSeen(true), .seen)
        XCTAssertEqual(AirFileEntryText.status(state: .waitingConfirmation, delivered: false, personOnline: false).applyingSeen(true), .transit)
        XCTAssertEqual(AirFileEntryText.status(state: .cancelled, delivered: false, personOnline: true).applyingSeen(true), .failed)
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): the marks of a bubble are the same in a conversation with a person, in a
    /// group and in the Saved chat: they keep their meaning and take the meta ink of their bubble where they have no
    /// colour of their own.
    func testTheMarksOfABubbleTakeItsMetaInkAndKeepTheirColours() {
        XCTAssertEqual(AirEntryStatus.seen.iconName, "check-double")
        for fill in [AirBubbleFill.own, .privateMessage] {
            let ground = AirMarkGround.bubble(fill)
            for status in [AirEntryStatus.sending, .sent, .delivered] {
                XCTAssertTrue(AirStatusMarkView.color(for: status, on: ground) === fill.meta, "\(status) on \(fill)")
            }
            XCTAssertTrue(AirStatusMarkView.color(for: .seen, on: ground) === KQColor.markSeen)
            XCTAssertTrue(AirStatusMarkView.color(for: .transit, on: ground) === KQColor.transit)
            XCTAssertTrue(AirStatusMarkView.color(for: .failed, on: ground) === KQColor.danger)
            XCTAssertTrue(AirStatusMarkView.metaInk(on: ground) === fill.meta, "the time beside the mark")
        }
    }

    /// Under a large emoji the marks stand on the service plate, over a picture on its dark plate.
    func testTheMarksOfAnEmojiAndOfAPictureTakeTheInksOfTheirPlates() {
        for status in [AirEntryStatus.sending, .sent, .delivered] {
            XCTAssertTrue(AirStatusMarkView.color(for: status, on: .service) === KQColor.ink2, "\(status)")
            XCTAssertTrue(AirStatusMarkView.color(for: status, on: .picture) === KQColor.fixedWhite, "\(status)")
        }
        XCTAssertTrue(AirStatusMarkView.color(for: .seen, on: .service) === KQColor.markSeen)
        XCTAssertTrue(AirStatusMarkView.color(for: .transit, on: .service) === KQColor.transit)
        XCTAssertTrue(AirStatusMarkView.color(for: .failed, on: .service) === KQColor.danger)
        XCTAssertTrue(AirStatusMarkView.color(for: .seen, on: .picture) === KQColor.mediaSeen)
        XCTAssertTrue(AirStatusMarkView.color(for: .transit, on: .picture) === KQColor.mediaTransit)
        XCTAssertTrue(AirStatusMarkView.color(for: .failed, on: .picture) === KQColor.mediaDanger)
    }

    /// A row outside the log (the tray) keeps the marks it had, and a mark put on another ground takes its inks.
    func testTheMarkTakesTheInksOfTheGroundItIsPutOn() {
        XCTAssertTrue(AirStatusMarkView.color(for: .sent, on: .row) === KQColor.ink)
        XCTAssertTrue(AirStatusMarkView.color(for: .delivered, on: .row) === KQColor.ink)
        XCTAssertTrue(AirStatusMarkView.color(for: .sending, on: .row) === KQColor.ink3)

        let mark = AirStatusMarkView()
        mark.set(.delivered, animated: false)
        XCTAssertTrue(tint(of: mark) === KQColor.ink)
        mark.ground = .bubble(.own)
        XCTAssertTrue(tint(of: mark) === KQColor.bubbleOwnMeta)
        mark.ground = .service
        XCTAssertTrue(tint(of: mark) === KQColor.ink2)
        mark.set(.seen, animated: false)
        XCTAssertTrue(tint(of: mark) === KQColor.markSeen)
    }

    func testSeenIsSaidInEveryLanguageThatSaysDelivered() {
        XCTAssertEqual(AirEntryStatus.seen.spokenText, "seen")
        use("ru")
        XCTAssertEqual(AirEntryStatus.seen.spokenText, "прочитано")
        use("ar")
        XCTAssertEqual(AirEntryStatus.seen.spokenText, "قُرئت")
        use("zh")
        XCTAssertEqual(AirEntryStatus.seen.spokenText, "已读")
    }

    func testAReceiptLeavesOnlyFromAConversationInFrontOfThePerson() {
        XCTAssertTrue(AirSeenGate.allowsReport(onScreen: true, appActive: true, sceneActive: true, lockScreenShown: false, isSaved: false, receiptsOn: true))
        // Another screen, the background or a locked device, the app's own lock over it, or the Saved chat.
        XCTAssertFalse(AirSeenGate.allowsReport(onScreen: false, appActive: true, sceneActive: true, lockScreenShown: false, isSaved: false, receiptsOn: true))
        XCTAssertFalse(AirSeenGate.allowsReport(onScreen: true, appActive: false, sceneActive: true, lockScreenShown: false, isSaved: false, receiptsOn: true))
        XCTAssertFalse(AirSeenGate.allowsReport(onScreen: true, appActive: true, sceneActive: false, lockScreenShown: false, isSaved: false, receiptsOn: true))
        XCTAssertFalse(AirSeenGate.allowsReport(onScreen: true, appActive: true, sceneActive: true, lockScreenShown: true, isSaved: false, receiptsOn: true))
        XCTAssertFalse(AirSeenGate.allowsReport(onScreen: true, appActive: true, sceneActive: true, lockScreenShown: false, isSaved: true, receiptsOn: true))
    }

    /// KHANDAQ (ideas 1): Settings > Privacy > Send read receipts off: not even a conversation in front of
    /// the person reports what they have seen.
    func testNoReceiptLeavesWhileReadReceiptsAreOff() {
        XCTAssertFalse(AirSeenGate.allowsReport(onScreen: true, appActive: true, sceneActive: true, lockScreenShown: false, isSaved: false,
                                                receiptsOn: false))
    }

    /// KHANDAQ (ideas 1): typing is announced only while the switch is on, and never from the Saved chat,
    /// which has no friend to tell (objcTox took friend number 0 for it).
    func testTypingIsAnnouncedOnlyWhileTheSwitchIsOnAndNeverFromSaved() {
        XCTAssertTrue(AirTypingGate.mayAnnounce(typingOn: true, isSaved: false))
        XCTAssertFalse(AirTypingGate.mayAnnounce(typingOn: false, isSaved: false))
        XCTAssertFalse(AirTypingGate.mayAnnounce(typingOn: true, isSaved: true))
        XCTAssertFalse(AirTypingGate.mayAnnounce(typingOn: false, isSaved: true))
    }

    // MARK: - Transcript

    func testARunGoesOnForTheSameAuthorWithinFiveMinutesOfTheSameDay() {
        let start = date(2026, 11, 11, 12, 0)
        let first = AirRunKey(author: "peer", date: start, standsAlone: false)
        let soon = AirRunKey(author: "peer", date: start.addingTimeInterval(4 * 60 + 59), standsAlone: false)
        let late = AirRunKey(author: "peer", date: start.addingTimeInterval(5 * 60), standsAlone: false)
        let other = AirRunKey(author: "", date: start.addingTimeInterval(60), standsAlone: false)
        let emoji = AirRunKey(author: "peer", date: start.addingTimeInterval(60), standsAlone: true)

        XCTAssertTrue(AirTranscript.startsRun(first, after: nil, calendar: calendar), "the first of the log, or after a service line")
        XCTAssertFalse(AirTranscript.startsRun(soon, after: first, calendar: calendar))
        XCTAssertTrue(AirTranscript.startsRun(late, after: first, calendar: calendar), "five minutes to the second are no longer less than five")
        XCTAssertTrue(AirTranscript.startsRun(other, after: first, calendar: calendar))
        XCTAssertTrue(AirTranscript.startsRun(soon, after: emoji, calendar: calendar), "what stands alone is joined from neither side")
        XCTAssertTrue(AirTranscript.startsRun(emoji, after: first, calendar: calendar), "what stands alone joins nothing")

        let beforeMidnight = AirRunKey(author: "peer", date: date(2026, 11, 10, 23, 58), standsAlone: false)
        let afterMidnight = AirRunKey(author: "peer", date: date(2026, 11, 11, 0, 1), standsAlone: false)
        XCTAssertTrue(AirTranscript.startsRun(afterMidnight, after: beforeMidnight, calendar: calendar))
    }

    /// KHANDAQ (tester 21.11, 8255): the tile of a group member stands on the last entry of their run, the name
    /// on the first: an entry closes its run wherever the next one in reading order starts a run of its own.
    func testTheLastEntryOfARunIsTheOneTheNextDoesNotGoOnFrom() {
        let start = date(2026, 11, 11, 12, 0)
        let first = AirRunKey(author: "PEER", date: start, standsAlone: false)
        let soon = AirRunKey(author: "PEER", date: start.addingTimeInterval(4 * 60), standsAlone: false)
        let late = AirRunKey(author: "PEER", date: start.addingTimeInterval(6 * 60), standsAlone: false)
        let other = AirRunKey(author: "OTHER", date: start.addingTimeInterval(60), standsAlone: false)
        let ours = AirRunKey(author: "", date: start.addingTimeInterval(60), standsAlone: false)
        let privateOne = AirRunKey(author: "PEER", date: start.addingTimeInterval(60), standsAlone: true)

        XCTAssertTrue(AirTranscript.endsRun(first, before: nil, calendar: calendar), "the newest entry of the log")
        XCTAssertFalse(AirTranscript.endsRun(first, before: soon, calendar: calendar), "the run goes on")
        XCTAssertTrue(AirTranscript.endsRun(first, before: late, calendar: calendar), "five minutes and more")
        XCTAssertTrue(AirTranscript.endsRun(first, before: other, calendar: calendar), "another member")
        XCTAssertTrue(AirTranscript.endsRun(first, before: ours, calendar: calendar), "your own message")
        XCTAssertTrue(AirTranscript.endsRun(privateOne, before: soon, calendar: calendar), "a private message stands alone")
        XCTAssertTrue(AirTranscript.endsRun(first, before: privateOne, calendar: calendar), "a private message joins no run")
        XCTAssertTrue(AirTranscript.endsRun(first, before: soon, nextUnderBand: true, calendar: calendar),
                      "the unread band starts a run under it")

        let beforeMidnight = AirRunKey(author: "PEER", date: date(2026, 11, 10, 23, 58), standsAlone: false)
        let afterMidnight = AirRunKey(author: "PEER", date: date(2026, 11, 11, 0, 1), standsAlone: false)
        XCTAssertTrue(AirTranscript.endsRun(beforeMidnight, before: afterMidnight, calendar: calendar), "the day mark")

        // Every entry either goes on with the run of the one before it or starts one, so a run has its name
        // over the first entry and its tile beside the last: in a log of runs [A A A] [B] [A A] the tile is on
        // the third, fourth and sixth.
        let log = [first, soon,
                   AirRunKey(author: "PEER", date: start.addingTimeInterval(5 * 60), standsAlone: false),
                   AirRunKey(author: "OTHER", date: start.addingTimeInterval(5 * 60 + 10), standsAlone: false),
                   AirRunKey(author: "PEER", date: start.addingTimeInterval(5 * 60 + 20), standsAlone: false),
                   AirRunKey(author: "PEER", date: start.addingTimeInterval(5 * 60 + 30), standsAlone: false)]
        let names = log.indices.map { AirTranscript.startsRun(log[$0], after: $0 > 0 ? log[$0 - 1] : nil, calendar: calendar) }
        let tiles = log.indices.map { AirTranscript.endsRun(log[$0], before: $0 + 1 < log.count ? log[$0 + 1] : nil, calendar: calendar) }
        XCTAssertEqual(names, [true, false, false, true, true, false])
        XCTAssertEqual(tiles, [false, false, true, true, false, true])

        let places = log.indices.map {
            AirTranscript.place(of: log[$0], after: $0 > 0 ? log[$0 - 1] : nil, before: $0 + 1 < log.count ? log[$0 + 1] : nil, calendar: calendar)
        }
        XCTAssertEqual(places.map { !$0.joinsAbove }, names, "a bubble opens its run where the name stands")
        XCTAssertEqual(places.map { !$0.joinsBelow }, tiles, "and closes it where the tile stands")
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): a day or the unread mark over an entry opens a run at it, and closes the run
    /// of the entry before it, whoever wrote them and however soon.
    func testAMarkOverAnEntryStandsBetweenTwoRuns() {
        let start = date(2026, 11, 11, 12, 0)
        let first = AirRunKey(author: "PEER", date: start, standsAlone: false)
        let second = AirRunKey(author: "PEER", date: start.addingTimeInterval(10), standsAlone: false)
        XCTAssertEqual(AirTranscript.place(of: first, after: second, before: second, calendar: calendar),
                       AirBubbleRunPlace(joinsAbove: true, joinsBelow: true))
        XCTAssertEqual(AirTranscript.place(of: first, after: second, before: second, marked: true, calendar: calendar),
                       AirBubbleRunPlace(joinsAbove: false, joinsBelow: true))
        XCTAssertEqual(AirTranscript.place(of: first, after: second, before: second, nextMarked: true, calendar: calendar),
                       AirBubbleRunPlace(joinsAbove: true, joinsBelow: false))
        XCTAssertEqual(AirTranscript.place(of: first, after: nil, before: nil, calendar: calendar), .alone)
    }

    func testShortNameIsTheFirstWord() {
        XCTAssertEqual(AirTranscript.shortName("  Yusuf Karimov "), "Yusuf")
        XCTAssertEqual(AirTranscript.shortName("Amina"), "Amina")
        XCTAssertEqual(AirTranscript.shortName(""), "")
    }

    func testDayMarksSayTodayAndYesterdayThenTheDate() {
        let now = date(2026, 11, 11, 15, 0)
        let english = Locale(identifier: "en_US")
        XCTAssertEqual(AirDayMark.text(for: date(2026, 11, 11, 9, 0), now: now, locale: english, calendar: calendar), "Today")
        XCTAssertEqual(AirDayMark.text(for: date(2026, 11, 10, 23, 0), now: now, locale: english, calendar: calendar), "Yesterday")
        let older = AirDayMark.text(for: date(2026, 11, 2, 9, 0), now: now, locale: english, calendar: calendar)
        XCTAssertTrue(older.contains("2"), older)
        XCTAssertFalse(older.contains("2026"), "the year is left out within the same year: \(older)")
        XCTAssertTrue(AirDayMark.text(for: date(2025, 3, 2, 9, 0), now: now, locale: english, calendar: calendar).contains("2025"))

        use("ru")
        XCTAssertEqual(AirDayMark.text(for: date(2026, 11, 11, 9, 0), now: now, locale: AppLanguage.locale, calendar: calendar), "Сегодня")
    }

    // MARK: - Presence line

    /// Task 19A: online is one word, with no time the person came online and no words of the link.
    func testPresenceLineSaysOnlineInOneWord() {
        XCTAssertEqual(AirPresenceLine.text(reach: .direct, isTyping: false), "online")
        XCTAssertEqual(AirPresenceLine.text(reach: .relay, isTyping: false), "online")
        XCTAssertEqual(AirPresenceLine.text(reach: .direct, isTyping: true), "typing")
        XCTAssertEqual(AirPresenceLine.text(reach: .pending, isTyping: false), "waiting for a reply to the request")
        XCTAssertEqual(AirPresenceLine.text(reach: .away(secondsAgo: 25 * 60), isTyping: true), "offline for 25 minutes",
                       "typing counts only while online")

        use("ru")
        XCTAssertEqual(AirPresenceLine.text(reach: .direct, isTyping: false), "в сети")
    }

    /// KHANDAQ (UX-1, NET-01): while our own node is not online the line says its state in the words of the Network
    /// screen in place of the person's presence, typing or not, and the dossier shows no link.
    func testThePresenceLineSaysOurOwnNodeWhileItIsNotOnline() {
        let titles: [(AirNetworkState, String)] = [(.offline, "No network"),
                                                   (.connecting, "Connecting"),
                                                   (.restricted, "No connection through this internet")]
        for (own, title) in titles {
            let reach = AirReach.direct.known(ownNode: own)
            XCTAssertEqual(AirPresenceLine.text(reach: reach, isTyping: false), title)
            XCTAssertEqual(AirPresenceLine.text(reach: reach, isTyping: true), title)
            XCTAssertEqual(AirLinkState(reach: reach), AirLinkState.none)
        }
        use("ru")
        XCTAssertEqual(AirPresenceLine.text(reach: .ownNode(.offline), isTyping: false), "Нет сети")
    }

    func testTheQuoteOverAReplyIsSpokenAsItIsShown() {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "QA A"
        meta.previewText = "hello\nfrom Windows "
        XCTAssertEqual(MessageReplyHelper.spokenQuote(meta), "In reply to \(NameDisplay.isolate("QA A")), hello from Windows")
        meta.senderName = ""
        XCTAssertEqual(MessageReplyHelper.spokenQuote(meta), "In reply to Unknown, hello from Windows")
        meta.previewText = " \n "
        XCTAssertNil(MessageReplyHelper.spokenQuote(meta), "no quote is shown, none is spoken")
        XCTAssertNil(MessageReplyHelper.spokenQuote(nil))

        // The words on each side of a line break stay apart in the preview a reply sends, NUL still goes.
        var multiline = MessageReplyHelper.ReplyMeta()
        multiline.senderName = "QA Droid B"
        multiline.previewText = "Are we still on\nfor tonight?\u{0}"
        let sent = MessageReplyHelper.parse(MessageReplyHelper.encode(multiline, bodyText: "Yes")).reply
        XCTAssertEqual(sent?.previewText, "Are we still on for tonight?")

        use("ru")
        meta.senderName = "QA A"
        meta.previewText = "привет"
        XCTAssertEqual(MessageReplyHelper.spokenQuote(meta), "В ответ \(NameDisplay.isolate("QA A")), привет")
    }

    func testAwayTextCountsInWordsThatAgreeWithTheNumber() {
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 30), "offline for under a minute")
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 60), "offline for 1 minute")
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 25 * 60), "offline for 25 minutes")
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 3 * 3600), "offline for 3 hours")
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 2 * 86400), "offline for 2 days")
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 9 * 86400), "offline for over a week")

        use("ru")
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 21 * 60), "не в сети 21 минуту")
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 25 * 60), "не в сети 25 минут")
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 2 * 3600), "не в сети 2 часа")
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 5 * 86400), "не в сети 5 дней")

        use("ar")
        XCTAssertEqual(AirPresenceLine.awayText(seconds: 2 * 60), "غير متصل منذ ٢ دقيقتين")
    }

    // MARK: - Under the field

    /// Task 19A: the line under the field says nothing of the person's presence; "For yourself" keeps its note.
    func testHintSaysNothingOfThePersonAndKeepsTheNoteOfForYourself() {
        let person = AirComposeHint.make(isSaved: false)
        XCTAssertEqual(person.text, "")
        XCTAssertEqual(person.dot, .none)

        let saved = AirComposeHint.make(isSaved: true)
        XCTAssertEqual(saved.text, "The note stays only on this device")
        XCTAssertEqual(saved.dot, .none)
    }

    func testCounterAppearsInTheLastTenthOfTheRoom() {
        XCTAssertEqual(AirComposeLimit.bytes, 1334)
        XCTAssertNil(AirComposeLimit.remaining(forBytes: 0))
        XCTAssertNil(AirComposeLimit.remaining(forBytes: 1200))
        XCTAssertEqual(AirComposeLimit.remaining(forBytes: 1201), 133)
        XCTAssertEqual(AirComposeLimit.remaining(forBytes: 1334), 0)
        XCTAssertEqual(AirComposeLimit.remaining(forBytes: 1340), -6)

        XCTAssertEqual(AirComposeLimit.counterText(remaining: 1), "1 byte left")
        XCTAssertEqual(AirComposeLimit.counterText(remaining: 120), "120 bytes left")
        XCTAssertEqual(AirComposeLimit.counterText(remaining: -6), "6 bytes over the limit")

        use("ru")
        XCTAssertEqual(AirComposeLimit.counterText(remaining: 1), "остался 1 байт")
        XCTAssertEqual(AirComposeLimit.counterText(remaining: 3), "осталось 3 байта")
        XCTAssertEqual(AirComposeLimit.counterText(remaining: 120), "осталось 120 байт")
        XCTAssertEqual(AirComposeLimit.counterText(remaining: -6), "на 6 байт больше предела")
    }

    /// Past the room of one message the counter says how many messages the text goes as: the field no
    /// longer stops at 1000 characters, a long text goes in parts.
    func testCounterSaysHowManyMessagesALongTextGoesAs() {
        XCTAssertNil(AirComposeLimit.counterText(for: String(repeating: "a", count: 1200)))
        XCTAssertEqual(AirComposeLimit.counterText(for: String(repeating: "a", count: 1201)), "133 bytes left")
        XCTAssertEqual(AirComposeLimit.counterText(for: String(repeating: "a", count: 1335)), "Goes as 2 messages")
        // The header of a reply counts too.
        XCTAssertEqual(AirComposeLimit.counterText(for: String(repeating: "a", count: 1330), head: "HEAD\n"), "Goes as 2 messages")
        // A group message has room for 1372 bytes.
        XCTAssertNil(AirComposeLimit.counterText(for: String(repeating: "a", count: 1234), maxBytes: AirGroupComposeLimit.bytes))
        XCTAssertEqual(AirComposeLimit.counterText(for: String(repeating: "a", count: 1373), maxBytes: AirGroupComposeLimit.bytes),
                       "Goes as 2 messages")

        use("ru")
        XCTAssertEqual(AirComposeLimit.counterText(for: String(repeating: "ж", count: 668)), "Уйдёт 2 сообщениями")
        XCTAssertEqual(AirComposeLimit.counterText(for: String(repeating: "a", count: AirComposeLimit.bytes * 20 + 1)),
                       "Уйдёт 21 сообщением")
    }

    /// The field hands its text over as an NSString, whose length in UTF-8 is counted anew from its start
    /// each time: the split counted what was left of a long text once a part, half a second at every key
    /// for a megabyte (review 0.2.56). It says what it says of the text as Swift keeps it, at once.
    func testTheCounterOfMegabytesFromTheFieldIsCheapAndSaysTheSame() throws {
        let text = Array(repeating: "салам alaikum", count: 2 * 1_048_576 / 20).joined(separator: " ")
        let fromField = try XCTUnwrap(NSMutableString(string: text).copy() as? NSString) as String
        XCTAssertNil(fromField.utf8.withContiguousStorageIfAvailable { $0.count }, "not a text as a field hands it over")

        let start = CFAbsoluteTimeGetCurrent()
        let counter = AirComposeLimit.counterText(for: fromField)
        let elapsed = CFAbsoluteTimeGetCurrent() - start

        XCTAssertEqual(counter, AirComposeLimit.counterText(for: text))
        XCTAssertEqual(AirComposeLimit.parts(of: fromField), AirComposeLimit.parts(of: text))
        XCTAssertLessThan(elapsed, 0.5, "the counter of two megabytes from the field took \(elapsed) s")
    }

    // MARK: - Long texts

    /// Cyrillic takes two bytes a letter, and a text without a space is cut after the last whole letter
    /// that fits: no part is longer than a message, and none ends inside a letter.
    func testALongTextGoesInPartsOfWholeLetters() {
        let cyrillic = String(repeating: "ж", count: 1500)
        let parts = AirComposeLimit.parts(of: cyrillic)
        XCTAssertEqual(parts.map { $0.count }, [667, 667, 166])
        XCTAssertEqual(parts.joined(), cyrillic)

        let ascii = String(repeating: "a", count: 3000)
        XCTAssertEqual(AirComposeLimit.parts(of: ascii).map { $0.utf8.count }, [1334, 1334, 332])

        // A two-byte letter that would end a byte past the room goes whole into the next message.
        let edge = String(repeating: "a", count: 1333) + "ж"
        XCTAssertEqual(AirComposeLimit.parts(of: edge), [String(repeating: "a", count: 1333), "ж"])
    }

    func testAnEmojiIsNeverCutInTwo() {
        // A thumb with a skin tone: two scalars of four bytes, one character. 166 of them fit a message.
        let thumb = "\u{1F44D}\u{1F3FD}"
        let thumbs = String(repeating: thumb, count: 400)
        let thumbParts = AirComposeLimit.parts(of: thumbs)
        XCTAssertEqual(thumbParts.map { $0.utf8.count }, [1328, 1328, 544])
        XCTAssertTrue(thumbParts.allSatisfy { part in part.allSatisfy { String($0) == thumb } })
        XCTAssertEqual(thumbParts.joined(), thumbs)

        // A family: four people joined by three zero-width joiners, one character of 25 bytes.
        let family = "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}\u{200D}\u{1F466}"
        XCTAssertEqual(family.count, 1)
        XCTAssertEqual(family.utf8.count, 25)
        let families = String(repeating: family, count: 120)
        let familyParts = AirComposeLimit.parts(of: families)
        XCTAssertEqual(familyParts.map { $0.utf8.count }, [1325, 1325, 350])
        XCTAssertTrue(familyParts.allSatisfy { part in part.allSatisfy { String($0) == family } })
        XCTAssertEqual(familyParts.joined(), families)
    }

    func testAPartEndsAtALineBreakOrASpaceInItsSecondHalf() {
        // Words: a part ends after the last whole word that fits.
        let words = Array(repeating: "salam", count: 400).joined(separator: " ")
        let wordParts = AirComposeLimit.parts(of: words)
        XCTAssertEqual(wordParts.map { $0.utf8.count }, [1331, 1067])
        XCTAssertEqual(wordParts.joined(separator: " "), words)

        // A line break in the second half wins over a later space.
        let lines = String(repeating: "a", count: 900) + "\n" + String(repeating: "b ", count: 400)
        let lineParts = AirComposeLimit.parts(of: lines)
        XCTAssertEqual(lineParts.count, 2)
        XCTAssertEqual(lineParts.first, String(repeating: "a", count: 900))

        // One in the first half would leave a short part: the part takes all of its room instead.
        let early = String(repeating: "a", count: 100) + "\n" + String(repeating: "c", count: 1500)
        XCTAssertEqual(AirComposeLimit.parts(of: early).map { $0.utf8.count }, [1334, 267])
    }

    func testATextOfExactlyOneMessageGoesAsOne() {
        let full = String(repeating: "a", count: AirComposeLimit.bytes)
        XCTAssertEqual(AirComposeLimit.parts(of: full), [full])
        XCTAssertEqual(AirComposeLimit.parts(of: full + "b"), [full, "b"])

        let group = String(repeating: "a", count: AirGroupComposeLimit.bytes)
        XCTAssertEqual(AirComposeLimit.parts(of: group, maxBytes: AirGroupComposeLimit.bytes), [group])
        XCTAssertEqual(AirComposeLimit.parts(of: group + "b", maxBytes: AirGroupComposeLimit.bytes), [group, "b"])
        XCTAssertEqual(AirComposeLimit.parts(of: group).count, 2, "a private message has less room than a group one")
    }

    /// The header of a reply rides whole on the first part, so the first part still reads as the reply
    /// and the rest of the text follows as plain messages.
    func testTheHeaderOfAReplyRidesOnTheFirstPart() {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = 42
        meta.senderPubkeyTail = "ab12"
        meta.sortTimestampMs = 1_800_000_000_000
        meta.senderName = "Amina"
        meta.previewText = "See you at the station"
        let body = String(repeating: "ж", count: 1000)
        let parts = AirComposeLimit.parts(ofComposed: MessageReplyHelper.encode(meta, bodyText: body), body: body)

        XCTAssertEqual(parts.count, 2)
        XCTAssertTrue(parts.allSatisfy { $0.utf8.count <= AirComposeLimit.bytes })
        let first = MessageReplyHelper.parse(parts[0])
        XCTAssertEqual(first.reply?.localMessageId, 42)
        XCTAssertEqual(first.reply?.previewText, "See you at the station")
        XCTAssertEqual(first.bodyText + parts[1], body)
        XCTAssertNil(MessageReplyHelper.parse(parts[1]).reply, "only the first part is the reply")

        // Not one character fits beside a header this long: the header goes alone, the text after it.
        let head = String(repeating: "h", count: 1329) + "\n"
        let thumbs = String(repeating: "\u{1F44D}\u{1F3FD}", count: 2)
        XCTAssertEqual(AirComposeLimit.parts(of: thumbs, head: head), [head, thumbs])
    }

    /// Only a character longer than a whole message (a letter under a thousand marks) is cut, between two
    /// of its scalars: no part is ever longer than a message.
    func testOnlyACharacterLongerThanAMessageIsCut() {
        let monster = "a" + String(repeating: "\u{0301}", count: 1000)
        XCTAssertEqual(monster.count, 1)
        let parts = AirComposeLimit.parts(of: monster)
        XCTAssertEqual(parts.map { $0.utf8.count }, [1333, 668])
        XCTAssertEqual(parts.joined(), monster)
    }

    func testTrayHeadCountsTheMessages() {
        XCTAssertEqual(String(localized: "air_tray_head_format", 1), "In transit: 1 message")
        XCTAssertEqual(String(localized: "air_tray_head_format", 3), "In transit: 3 messages")
        use("ru")
        XCTAssertEqual(String(localized: "air_tray_head_format", 3), "В пути: 3 сообщения")
        XCTAssertEqual(String(localized: "air_tray_head_format", 5), "В пути: 5 сообщений")
        XCTAssertEqual(String(localized: "air_transit_format", 3), "3 в пути")
    }

    // MARK: - Replies to your own message

    /// A reply to your own message (QA-Live 15.11): its header named you "You", and every client shows the
    /// name a header carries, so the friend read the quote as their own words. The header names you as the
    /// friend knows you: your name and your key. Only the bar above your field still says "You".
    func testAReplyToYourOwnMessageNamesYouAsYourFriendKnowsYou() throws {
        let key = "7f3a91c05d2e8b4416a9c3e07d5f2b8164e0a3c9d7b25f1e8a4c6d0b3f9e2a71"
        let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: try ownMessage("Bring the blue folder"),
                                                               own: ChatReplyController.OwnAuthor(name: " Lucy QA ", publicKey: key),
                                                               friend: { _ in nil }))

        let read = try XCTUnwrap(MessageReplyHelper.parse(MessageReplyHelper.encode(meta, bodyText: "Done")).reply,
                                 "the friend reads no reply")
        XCTAssertEqual(read.senderName, "Lucy QA", "the friend is not told who wrote the quoted message")
        XCTAssertEqual(read.senderPubkeyTail, "3F9E2A71", "the friend is not told your key")
        XCTAssertEqual(read.previewText, "Bring the blue folder")
        XCTAssertEqual(meta.localSenderName, "You", "the bar above the field does not say You")

        use("ru")
        let russian = try XCTUnwrap(ChatReplyController.replyMeta(for: try ownMessage("Bring the blue folder"),
                                                                  own: ChatReplyController.OwnAuthor(name: "Lucy QA", publicKey: key),
                                                                  friend: { _ in nil }))
        let readInRussian = try XCTUnwrap(MessageReplyHelper.parse(MessageReplyHelper.encode(russian, bodyText: "Done")).reply)
        XCTAssertEqual(readInRussian.senderName, "Lucy QA", "the header names you by a word of your own language")
        XCTAssertEqual(russian.localSenderName, String(localized: "chat_reply_self_name"))
    }

    /// In a group the header names you by the name you have there and by your key there (a key of its own in each
    /// group), as Android and the desktop name you, so a member's tap on its quote finds your message by its author
    /// as well (28.11.2026, the tap on a quote). It carried no key, and iOS skipped your messages for one.
    func testAReplyToYourOwnMessageInAGroupCarriesTheNameYouHaveThere() throws {
        let groupKey = OCTManagerMock.demoSelfGroupKey
        let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: try ownMessage("Who brings the projector?"),
                                                               own: ChatReplyController.OwnAuthor(name: "Lucy at fix-ios-1", publicKey: groupKey),
                                                               friend: { _ in nil }))

        // The header carries the name you have there as the rules of names leave it (docs/NAMES.md §5, #115), and a
        // member reads it as it came.
        let wire = MessageReplyHelper.encode(meta, bodyText: "I do")
        XCTAssertTrue(wire.contains(NameDisplay.clean("Lucy at fix-ios-1")), "the header does not carry the name you have there")
        let read = try XCTUnwrap(MessageReplyHelper.parse(wire).reply)
        XCTAssertEqual(read.senderName, NameDisplay.clean("Lucy at fix-ios-1"))
        XCTAssertEqual(read.senderPubkeyTail, MessageReplyHelper.pubkeyTail(groupKey))
    }

    /// A reply to a member of a group names them by the tail of the key the entry kept of them there, as Android and
    /// the desktop do: a live text keeps it on the entry, a text from the group's history on its text, a file on its
    /// file. The tail was left out, so a quote of theirs was found by its time alone (28.11.2026, the tap on a quote).
    func testAReplyToAMembersMessageInAGroupCarriesTheirKeyThere() throws {
        let key = "c4b0e1a9d2f37c6e5a81b9d0f4e2c7a3b6d915e8f0a2c4b7d3e6f1a9c8b5e2d7"
        let own = ChatReplyController.OwnAuthor(name: "Lucy at fix-ios-1", publicKey: OCTManagerMock.demoSelfGroupKey)
        let live = try ownMessage("Not me")
        live.groupSenderPeerId = 7
        live.groupPrivatePeerPubkey = key
        let synced = try ownMessage("From the history")
        synced.groupHistorySync = true
        synced.messageText?.groupSenderPubkey = key.uppercased()
        let messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        messageFile.fileName = "projector.jpg"
        messageFile.groupSenderPubkey = key
        let photo = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        photo.dateInterval = 1_800_000_000.25
        photo.groupSenderPeerId = 7
        photo.messageFile = messageFile

        for message in [live, synced, photo] {
            XCTAssertFalse(message.isOutgoing())
            let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: message, own: own, friend: { _ in nil }))
            XCTAssertEqual(meta.senderPubkeyTail, MessageReplyHelper.pubkeyTail(key), MessageReplyHelper.plainBody(for: message) ?? "")
        }

        let unknown = try ownMessage("Nobody kept my key")
        unknown.groupSenderPeerId = 7
        let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: unknown, own: own, friend: { _ in nil }))
        XCTAssertEqual(meta.senderPubkeyTail, "")
        // KHANDAQ (02.12.2026, inbox #115): no name either; "Unknown" went out as a name (tools/replies, "heads").
        XCTAssertEqual(meta.senderName, "")
    }

    /// KHANDAQ (inbox #65, 29.11): a reply to a relayed entry of a group whose author nobody confirmed names nobody. The
    /// entry shows "Author not confirmed", and the header of its reply, which travels to every member, carried the name
    /// it claims. KHANDAQ (02.12.2026, inbox #115): nor its key, as every client writes it (tools/replies, "heads"): a
    /// quote with the key named that author on the other clients. The words and the time find the message.
    func testAReplyToAnEntryOfAnAuthorNotConfirmedNamesNobody() throws {
        let key = "c4b0e1a9d2f37c6e5a81b9d0f4e2c7a3b6d915e8f0a2c4b7d3e6f1a9c8b5e2d7"
        let own = ChatReplyController.OwnAuthor(name: "Me", publicKey: OCTManagerMock.demoSelfGroupKey)
        let relayed = try ownMessage("Or a gathering?")
        relayed.groupHistorySync = true
        relayed.messageText?.groupSenderPubkey = key.uppercased()
        relayed.messageText?.groupPeerName = "Claimed name"
        XCTAssertFalse(relayed.isOutgoing())

        let confirmed = try XCTUnwrap(ChatReplyController.replyMeta(for: relayed, own: own, friend: { _ in nil }))
        XCTAssertEqual(confirmed.senderName, "Claimed name")

        let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: relayed, own: own, friend: { _ in nil }, withholdsAuthor: true))
        let read = try XCTUnwrap(MessageReplyHelper.parse(MessageReplyHelper.encode(meta, bodyText: "Who wrote this?")).reply)
        XCTAssertEqual(read.senderName, "", "the reply names the author nobody confirmed")
        XCTAssertEqual(read.senderPubkeyTail, "", "the reply carries the key of the author nobody confirmed")
        XCTAssertEqual(read.previewText, "Or a gathering?")
    }

    /// A reply chosen and left unsent is kept per chat. One kept by the build before, without the bar's
    /// name, still comes back.
    func testAReplyKeptByTheBuildBeforeStillComesBack() throws {
        let kept = #"{"localMessageId":42,"senderPubkeyTail":"AB12","sortTimestampMs":1800000000000,"senderName":"Amina","previewText":"See you","legacyQuote":false}"#
        let meta = try JSONDecoder().decode(MessageReplyHelper.ReplyMeta.self, from: Data(kept.utf8))
        XCTAssertEqual(meta.senderName, "Amina")
        XCTAssertNil(meta.localSenderName)
    }

    // MARK: - Key

    func testKeyIsReadInGroupsOfFour() {
        let key = "7f3a91c05d2e8b4416a9c3e07d5f2b8164e0a3c9d7b25f1e8a4c6d0b3f9e2a71"
        let groups = AirKeyFormat.groups(key)
        XCTAssertEqual(groups.count, 16)
        XCTAssertEqual(groups.first, "7F3A")
        XCTAssertEqual(groups.last, "2A71")
        let lines = AirKeyFormat.lines(key).components(separatedBy: "\n")
        XCTAssertEqual(lines.count, 4)
        XCTAssertEqual(lines[0], "7F3A 91C0 5D2E 8B44")
        XCTAssertEqual(AirKeyFormat.groups(""), [])
    }

    // MARK: - Stores outside Realm

    func testLocalStoreFilesContactsUnderAHashAndKeepsMarksAcrossLaunches() {
        let key = "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71"
        let hashed = AirLocalStore.hashedKey(key)
        XCTAssertEqual(hashed.count, 32)
        XCTAssertEqual(hashed, AirLocalStore.hashedKey(key.lowercased()))
        XCTAssertFalse(hashed.uppercased().contains(String(key.prefix(16))))

        let directory = makeTemporaryDirectory()
        let store = AirLocalStore()
        store.attach(directory: directory)
        let now = Date()
        store.setMuted(true, publicKey: key)
        store.setVerified(now, publicKey: key)

        let file = directory.appendingPathComponent(AirLocalStore.fileName)
        let written = expectation(description: "the marks reach the file")
        pollUntil({ (try? Data(contentsOf: file)).map { String(decoding: $0, as: UTF8.self).contains("verifiedAt") } ?? false }) {
            written.fulfill()
        }
        wait(for: [written], timeout: 5)
        let json = String(decoding: (try? Data(contentsOf: file)) ?? Data(), as: UTF8.self)
        XCTAssertFalse(json.contains(key), "the file never names a contact")

        let again = AirLocalStore()
        again.attach(directory: directory)
        XCTAssertTrue(again.isMuted(publicKey: key))
        XCTAssertNotNil(again.verifiedAt(publicKey: key))

        again.forget(publicKey: key)
        XCTAssertFalse(again.isMuted(publicKey: key))
        XCTAssertNil(again.verifiedAt(publicKey: key))
    }

    func testRefusedMessagesStayPerChatUntilSentOrDropped() {
        let sends = AirFailedSends()
        let changed = expectation(forNotification: .airFailedSendsDidChange, object: sends) { note in
            (note.userInfo?["chatId"] as? String) == "chat-a"
        }
        changed.assertForOverFulfill = false
        let first = sends.add(text: "one", toChat: "chat-a")
        wait(for: [changed], timeout: 1)
        sends.add(text: "two", toChat: "chat-a")
        sends.add(text: "elsewhere", toChat: "chat-b")
        XCTAssertEqual(sends.items(forChat: "chat-a").map { $0.text }, ["one", "two"])

        sends.remove(id: first.id, fromChat: "chat-a")
        XCTAssertEqual(sends.items(forChat: "chat-a").map { $0.text }, ["two"])
        sends.removeAll(fromChat: "chat-a")
        XCTAssertTrue(sends.items(forChat: "chat-a").isEmpty)
        XCTAssertEqual(sends.items(forChat: "chat-b").count, 1)
    }

    func testEveryConversationStringHasItsPluralsInRussianAndArabic() {
        for key in ["air_tray_head_format", "air_presence_away_minutes", "air_presence_away_hours", "air_presence_away_days"] {
            for language in ["en", "ru", "ar"] {
                use(language)
                let format = NSLocalizedString(key, comment: "")
                XCTAssertTrue(format.contains("#@"), "\(language) \(key) has no plural rule")
            }
        }
    }
}

// MARK: - Fixtures

private extension AirConversationModelTests {
    func use(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    /// The colour a status mark draws its icon in.
    func tint(of mark: AirStatusMarkView) -> UIColor? {
        return mark.subviews.compactMap { $0 as? UIImageView }.first?.tintColor
    }

    /// A text of yours as objcTox keeps it: no sender. Made from the app's classes, looked up by name:
    /// objcTox is linked into this bundle as well, and the two copies do not mix (OwnCaptionOrderTests).
    func ownMessage(_ text: String) throws -> OCTMessageAbstract {
        let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = text
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = 1_800_000_000.25
        message.sortTimestamp = message.dateInterval
        message.messageText = messageText
        XCTAssertTrue(message.isOutgoing())
        return message
    }

    func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    func date(_ year: Int, _ month: Int, _ day: Int, _ hour: Int, _ minute: Int) -> Date {
        return calendar.date(from: DateComponents(year: year, month: month, day: day, hour: hour, minute: minute))!
    }

    func makeTemporaryDirectory() -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("air-store-\(UUID().uuidString)", isDirectory: true)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        temporaryDirectory = directory
        return directory
    }

    func pollUntil(_ condition: @escaping () -> Bool, then done: @escaping () -> Void) {
        if condition() {
            done()
            return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) { [weak self] in
            self?.pollUntil(condition, then: done)
        }
    }
}

/**
 KHANDAQ (ideas 1): the "Unread messages" band and the jump to it when a conversation opens (AirUnreadBand),
 kept by the conversation with one person and now by a group too.
 */
final class UnreadBandTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    /// The group screen and its window, let go before what the screen holds weakly.
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    /// What the screen holds weakly: the profile, the submanagers and its delegate.
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        GlobalSearchScrollTarget.pending = nil
        closeGroupScreen()
        super.tearDown()
    }

    // MARK: - Where the band goes

    func testTheBandGoesOnTheOldestNewMessageOfSomeoneElse() {
        // Newest first: yours, theirs, a notice, theirs (the band), then two read before.
        XCTAssertEqual(bandIndex([(lastRead + 40, false), (lastRead + 30, true), (lastRead + 20, false),
                                  (lastRead + 10, true), (lastRead - 60, true), (lastRead - 120, true)]), 3)
    }

    func testNothingNewFromSomeoneElseHasNoBand() {
        XCTAssertNil(bandIndex([]), "no messages")
        XCTAssertNil(bandIndex([(lastRead - 10, true), (lastRead - 20, true)]), "all read")
        XCTAssertNil(bandIndex([(lastRead + 10, false), (lastRead + 5, false), (lastRead - 20, true)]), "only yours is new")
    }

    /// Under the first message read already nothing is new, not even a row sorted there with a later date.
    func testTheBandNeverGoesPastAMessageReadAlready() {
        XCTAssertEqual(bandIndex([(lastRead + 10, true), (lastRead - 10, true), (lastRead + 20, true)]), 0)
    }

    /// A new chat stamps its read date as it is made, a moment after the message that made it.
    func testTheMessageThatMadeTheChatIsNew() {
        XCTAssertEqual(bandIndex([(lastRead - 1, true)]), 0)
        XCTAssertNil(bandIndex([(lastRead - AirUnreadBand.creationLead - 1, true)]))
    }

    func testTheJumpIsTakenOnceAndTheBandStays() {
        let start = lastRead + 10
        var band = AirUnreadBand(count: 3,
                                 lastRead: lastRead,
                                 arrival: { start - TimeInterval($0) },
                                 countsAsUnread: { _ in true },
                                 id: { "m\($0)" })
        XCTAssertEqual(band.messageId, "m2")
        XCTAssertEqual(band.takeJump(), 2)
        XCTAssertNil(band.takeJump(), "the jump came back")
        XCTAssertTrue(band.marks("m2"))
        XCTAssertFalse(band.marks("m1"))
        XCTAssertFalse(band.marks(nil))

        var none = AirUnreadBand.none
        XCTAssertFalse(none.marks(nil))
        XCTAssertNil(none.takeJump())
    }

    /// In a group the band follows the unread count: a notice and a synced row nobody can be named for are
    /// not unread, so it is never on them.
    func testInAGroupTheBandSkipsNoticesAndUnnamedSyncedRows() throws {
        let (chat, realmManager) = try group()
        try store("On my way", at: lastRead + 50, in: chat, realmManager)
        let theirs = try store("See you at six", at: lastRead + 40, in: chat, realmManager, peer: 7)
        try store("Amina joined", at: lastRead + 30, in: chat, realmManager, notice: true)
        try store("An old line", at: lastRead + 20, in: chat, realmManager, synced: true)
        try store("Read before", at: lastRead - 60, in: chat, realmManager, peer: 7)
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        // Newest first, as the group's log lists them (the dates differ, so sortTimestamp alone orders them).
        let messages = objects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
            .sortedResultsUsingProperty("sortTimestamp", ascending: false)

        let band = AirUnreadBand(messages: messages, lastRead: lastRead)

        XCTAssertEqual(band.messageId, theirs.uniqueIdentifier)
        XCTAssertEqual(band.jumpIndex, 1)
    }

    // MARK: - Past the messages walked (task 48 F)

    /// KHANDAQ (task 48 F): where the log says which message is the first that came by the read date, the band is where
    /// the walk of all the messages put it (the walk as it was, walkedBandIndex), within the 64 walked and past them;
    /// past them the messages are not read one by one: the dates of 64 at most, and whether they count of those and of
    /// the ones the look up from that first message passes.
    func testTheBandIsWhereTheWalkOfAllTheMessagesPutIt() {
        let walked = AirUnreadBand.messagesWalked
        var cases = 0
        for count in [0, 1, 10, 63, 64, 65, 66, 100, 300] {
            for first in Set([0, 1, 5, 62, 63, 64, 65, 66, 99, 200, count]).sorted() where first <= count {
                for pattern in RowsPattern.all {
                    let rows = unreadRows(count: count, firstRead: first, pattern)
                    let what = "\(count) messages, the first read at \(first), \(pattern)"
                    let expected = walkedBandIndex(rows)
                    var dates = 0
                    var counted = 0
                    let found = AirUnreadBand.index(count: rows.count,
                                                    lastRead: lastRead,
                                                    arrival: { dates += 1; return rows[$0].0 },
                                                    countsAsUnread: { counted += 1; return rows[$0].1 },
                                                    boundary: { readUntil in
                                                        rows.firstIndex { $0.0 <= readUntil } ?? rows.count
                                                    })
                    XCTAssertEqual(found, expected, what)
                    XCTAssertEqual(bandIndex(rows), expected, "\(what): the walk of them all")
                    XCTAssertLessThanOrEqual(dates, walked, what)
                    if first > walked {
                        let passed = first - max(expected ?? walked, walked)
                        XCTAssertLessThanOrEqual(counted, walked + passed, what)
                    }
                    cases += 1
                }
            }
        }
        print("T48 ios unread band: cases=\(cases) compared with the walk of all the messages")
    }

    /// KHANDAQ (task 48 F): over a group's log as its screen sorts it, the band the log's own answer puts is the one
    /// the walk of all its messages finds, a few new messages and many: your own messages just above the first read
    /// one, notices and unnamed synced rows among the new ones, the first read one come at the read date itself, and
    /// one that came late sorted under it.
    func testOverAGroupsLogTheBandIsWhereTheWalkOfAllItsMessagesPutIt() throws {
        let readUntil = lastRead - AirUnreadBand.creationLead
        for newOnes in [10, 64, 65, 150] {
            let (chat, realmManager) = try group()
            try inOneWrite(realmManager) {
                for index in 0 ..< 40 {
                    let date = readUntil - 600 + TimeInterval(index)
                    try store("Read \(index)", at: date, in: chat, realmManager, peer: 7)
                }
                // Sorted with those read, it came after the read date.
                let late = try store("Came late", at: readUntil - 300, in: chat, realmManager, peer: 7)
                late.dateInterval = lastRead + 7_200
                try store("At the read date", at: readUntil, in: chat, realmManager, peer: 7)
                for index in 0 ..< newOnes {
                    let date = lastRead + 60 + TimeInterval(index * 60)
                    if index < 2 {
                        try store("Mine \(index)", at: date, in: chat, realmManager)
                    }
                    else if index % 7 == 3 {
                        try store("Amina joined", at: date, in: chat, realmManager, notice: true)
                    }
                    else if index % 11 == 5 {
                        try store("An old line", at: date, in: chat, realmManager, synced: true)
                    }
                    else {
                        try store("New \(index)", at: date, in: chat, realmManager, peer: 7)
                    }
                }
            }
            let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
            kept.append(objects)
            let ofChat = NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier)
            let messages = objects.messages(predicate: ofChat)
                .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
            let what = "\(newOnes) new"

            let band = AirUnreadBand(messages: messages, lastRead: lastRead)

            let walked = walkedBandIndex((0 ..< messages.count).map { index in
                (messages[index].dateInterval, ChatListContent.countsAsUnread(messages[index]))
            })
            XCTAssertEqual(walked, newOnes - 3, what)
            XCTAssertEqual(band.jumpIndex, walked, what)
            XCTAssertEqual(band.messageId, walked.flatMap { messages[$0].uniqueIdentifier }, what)
            XCTAssertEqual(AirUnreadBand.firstCame(by: readUntil, in: messages), newOnes, what)
        }
    }

    // MARK: - The oldest that counts, asked of the log (task 48 H)

    /// KHANDAQ (task 48 H): past the messages walked, the log says which of those above the first read one is the
    /// oldest that counts, and the band is where the walk of all the messages put it: none counts above the first read
    /// one, or one does among the walked ones, in the middle or just above it, and now and then one under it came late.
    /// The log looks among what its query found (oldestCounting(among:candidates:listIndex:counts:)); whether a message
    /// counts is asked of the walked ones alone, and so is the date it came. Where the log cannot say, the walk goes on
    /// to the same band, and so it does where what the query found goes against the order of the list: on the way up
    /// from the oldest of them, one not above the one before it.
    func testPastTheWalkedTheLogSaysWhichMessageIsTheOldestThatCounts() {
        let walked = AirUnreadBand.messagesWalked
        let readUntil = lastRead - AirUnreadBand.creationLead
        let count = 3_000
        for first in [walked, walked + 1, 1_500, count - 1, count] {
            for counting in [nil, 10, walked, first / 2, first - 1] as [Int?] {
                // Newest first: new ones above `first`, of which `counting` alone counts; under it, read ones that do,
                // and now and then one of them that came late, after the read date.
                let rows: [(TimeInterval, Bool)] = (0 ..< count).map { index in
                    if index < first {
                        return (lastRead + 10_000 - TimeInterval(index), index == counting)
                    }
                    return ((index - first) % 97 == 5 ? lastRead + 20_000 : readUntil - TimeInterval(index), true)
                }
                // What the query of the log finds, in the order of the list: those that came after the read date and
                // count.
                let queried = rows.indices.filter { rows[$0].0 > readUntil && rows[$0].1 }
                let what = "the first read at \(first), " + (counting.map { "one counting at \($0)" } ?? "none")
                let boundary: (TimeInterval) -> Int? = { until in rows.firstIndex { $0.0 <= until } ?? count }
                var dates = 0
                var asked = 0
                let band = AirUnreadBand.index(count: count,
                                               lastRead: lastRead,
                                               arrival: { dates += 1; return rows[$0].0 },
                                               countsAsUnread: { asked += 1; return rows[$0].1 },
                                               boundary: boundary,
                                               oldestCounting: { _, above in
                                                   AirUnreadBand.oldestCounting(among: above,
                                                                                candidates: queried.count,
                                                                                listIndex: { queried[$0] },
                                                                                counts: { rows[queried[$0]].1 })
                                               })
                XCTAssertEqual(band, walkedBandIndex(rows), what)
                XCTAssertLessThanOrEqual(asked, walked + 1, what)
                XCTAssertLessThanOrEqual(dates, walked, what)

                let unsaid = AirUnreadBand.index(count: count,
                                                 lastRead: lastRead,
                                                 arrival: { rows[$0].0 },
                                                 countsAsUnread: { rows[$0].1 },
                                                 boundary: boundary,
                                                 oldestCounting: { _, _ in nil })
                XCTAssertEqual(unsaid, walkedBandIndex(rows), "\(what): the log cannot say")
            }
        }

        // What the query found goes against the order of the list: on the way up from the oldest of them, the one at
        // 1 200 is not above the one at 900 before it, which does not count after all. The log cannot say, and the walk
        // goes on to the band, at 1 400, not at 1 200.
        let rows: [(TimeInterval, Bool)] = (0 ..< count).map { index in
            index < 1_500 ? (lastRead + 10_000 - TimeInterval(index), index == 1_200 || index == 1_400)
                : (readUntil - TimeInterval(index), true)
        }
        let against = [1_400, 1_200, 900]
        XCTAssertNil(AirUnreadBand.oldestCounting(among: walked ..< 1_500, candidates: against.count,
                                                  listIndex: { against[$0] }, counts: { rows[against[$0]].1 }),
                     "against the order of the list, the log said")
        let band = AirUnreadBand.index(count: count,
                                       lastRead: lastRead,
                                       arrival: { rows[$0].0 },
                                       countsAsUnread: { rows[$0].1 },
                                       boundary: { until in rows.firstIndex { $0.0 <= until } ?? count },
                                       oldestCounting: { _, above in
                                           AirUnreadBand.oldestCounting(among: above,
                                                                        candidates: against.count,
                                                                        listIndex: { against[$0] },
                                                                        counts: { rows[against[$0]].1 })
                                       })
        XCTAssertEqual(band, walkedBandIndex(rows), "against the order of the list")
        XCTAssertEqual(band, 1_400, "against the order of the list")
    }

    /// KHANDAQ (task 48 H): over a group's log of 2,000 messages above the read date, of which one text of someone else
    /// counts among ours, the notices of the group and a synced row nobody can be named for, the band is on that text,
    /// where the walk of all of them put it. Whether a message counts is asked of the 64 walked and of that text, not
    /// of the long run under it of those that do not count.
    func testOverALongRunOfMessagesThatDoNotCountTheBandIsOnTheOneThatDoes() throws {
        let (chat, realmManager) = try group()
        let readUntil = lastRead - AirUnreadBand.creationLead
        var theirs: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            for index in 0 ..< 5 {
                try store("Read \(index)", at: readUntil - 600 + TimeInterval(index), in: chat, realmManager, peer: 7)
            }
            for index in 0 ..< 2_000 {
                let date = lastRead + 60 + TimeInterval(index)
                if index == 1_900 {
                    theirs = try store("See you at six", at: date, in: chat, realmManager, peer: 7)
                }
                else if index % 50 == 7 {
                    try store("Amina joined", at: date, in: chat, realmManager, notice: true)
                }
                else if index == 1_000 {
                    try store("An old line", at: date, in: chat, realmManager, synced: true)
                }
                else {
                    try store("On my way \(index)", at: date, in: chat, realmManager)
                }
            }
        }
        let messages = log(of: chat, realmManager)
        var asked = 0

        let band = AirUnreadBand(messages: messages, lastRead: lastRead, judge: { message in
            asked += 1
            return ChatListContent.countsAsUnread(message)
        })

        let walked = walkedBandIndex((0 ..< messages.count).map { index in
            (messages[index].dateInterval, ChatListContent.countsAsUnread(messages[index]))
        })
        XCTAssertEqual(walked, 99)
        XCTAssertEqual(band.jumpIndex, walked)
        XCTAssertEqual(band.messageId, theirs?.uniqueIdentifier)
        XCTAssertLessThanOrEqual(asked, AirUnreadBand.messagesWalked + 2, "the run of those that do not count was read")
    }

    /// KHANDAQ (task 48 H): the query of the log counts the texts of a member hidden here, as the query of the unread
    /// count does, and countsAsUnread does not. Past the walked messages the band is not on the oldest of them but on
    /// the text of Amina above them, where the walk of all the messages put it.
    func testPastTheWalkedTheBandIsNotOnTheTextsOfAHiddenMember() throws {
        let hiddenKey = String(repeating: "5A", count: 32)
        let savedKeys = AirHiddenMembers.keys
        let savedShownAgainAt = AirHiddenMembers.shownAgainAt
        let savedShownAgain = AirHiddenMembers.shownAgain
        AirHiddenMembers.keys = { [hiddenKey] }
        AirHiddenMembers.shownAgainAt = { _ in nil }
        AirHiddenMembers.shownAgain = { [:] }
        defer {
            AirHiddenMembers.keys = savedKeys
            AirHiddenMembers.shownAgainAt = savedShownAgainAt
            AirHiddenMembers.shownAgain = savedShownAgain
        }
        let (chat, realmManager) = try group()
        let readUntil = lastRead - AirUnreadBand.creationLead
        var amina: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            for index in 0 ..< 5 {
                try store("Read \(index)", at: readUntil - 600 + TimeInterval(index), in: chat, realmManager, peer: 7)
            }
            for index in 0 ..< 3 {
                let yusuf = try store("Salam \(index)", at: lastRead + 60 + TimeInterval(index), in: chat, realmManager,
                                      peer: 9)
                yusuf.groupPrivatePeerPubkey = hiddenKey
            }
            amina = try store("See you at six", at: lastRead + 120, in: chat, realmManager, peer: 7)
            for index in 0 ..< 100 {
                try store("On my way \(index)", at: lastRead + 180 + TimeInterval(index), in: chat, realmManager)
            }
        }
        let messages = log(of: chat, realmManager)
        // Newest first: ours at 0 to 99, Amina's at 100, the hidden member's at 101 to 103, those read at 104 to 108.
        XCTAssertEqual((0 ..< messages.count).filter { AirHiddenMembers.hides(messages[$0]) }, [101, 102, 103])
        XCTAssertEqual(AirUnreadBand.oldestCounting(among: 64 ..< 104, cameAfter: readUntil, in: messages,
                                                    judge: { _ in true }),
                       103, "the query does not count the texts of the hidden member")

        let band = AirUnreadBand(messages: messages, lastRead: lastRead)

        let walked = walkedBandIndex((0 ..< messages.count).map { index in
            (messages[index].dateInterval, ChatListContent.countsAsUnread(messages[index]))
        })
        XCTAssertEqual(walked, 100)
        XCTAssertEqual(band.jumpIndex, walked)
        XCTAssertEqual(band.messageId, amina?.uniqueIdentifier)
    }

    // MARK: - The group screen

    /// A group opens at its first unread message, under the band: past the 50 rows the log loads first, and
    /// with your own message the newest, which the first notification of the list used to scroll to.
    func testAGroupOpensAtItsFirstUnreadMessageUnderTheBand() throws {
        let (chat, realmManager) = try group()
        try inOneWrite(realmManager) {
            for minute in 0..<5 {
                try store("Read \(minute)", at: lastRead - 600 + TimeInterval(minute * 60), in: chat, realmManager, peer: 7)
            }
            for minute in 0..<54 {
                try store("New \(minute)", at: lastRead + 60 + TimeInterval(minute * 60), in: chat, realmManager, peer: 7)
            }
            try store("Coming", at: lastRead + 3_600, in: chat, realmManager)
        }
        // Newest first: yours at 0, the new ones at 1 to 54, the ones read before at 55 to 59.
        let bandRow = IndexPath(row: 54, section: 0)

        let screen = try open(chat, realmManager)
        // As while the screen slides in: the layout settles and the list is first heard from. Under load the list came
        // later than 0.6 s: it is waited for.
        settle(for: 0.6)
        waitOnTheState("the list was never heard") { screen.logApplications > 0 }
        screen.viewDidAppear(false)
        settle(for: 1.0)

        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 60, "the log did not load past its first 50 rows")
        XCTAssertTrue(table.indexPathsForVisibleRows?.contains(bandRow) == true,
                      "the log does not stand at the first unread message")
        let unread = String(localized: "unread_messages_separator")
        let banded = table.indexPathsForVisibleRows?.filter { indexPath in
            (table.cellForRow(at: indexPath) as? ChatMovableDateCell)?.transcriptMarksSpoken?.contains(unread) == true
        }
        XCTAssertEqual(banded, [bandRow], "the band is not over the first unread message alone")
    }

    /// KHANDAQ (task 48 F): past the 64 messages walked, the group opens at its first unread message under the band as
    /// before, the log loaded down to it.
    func testAGroupOpensAtTheFirstOfAHundredAndTwentyUnreadMessagesUnderTheBand() throws {
        let (chat, realmManager) = try group()
        try inOneWrite(realmManager) {
            for minute in 0..<5 {
                try store("Read \(minute)", at: lastRead - 600 + TimeInterval(minute * 60), in: chat, realmManager, peer: 7)
            }
            for minute in 0..<120 {
                try store("New \(minute)", at: lastRead + 60 + TimeInterval(minute * 60), in: chat, realmManager, peer: 7)
            }
            try store("Coming", at: lastRead + 9_000, in: chat, realmManager)
        }
        // Newest first: yours at 0, the new ones at 1 to 120, the ones read before at 121 to 125.
        let bandRow = IndexPath(row: 120, section: 0)

        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        waitOnTheState("the list was never heard") { screen.logApplications > 0 }
        screen.viewDidAppear(false)
        settle(for: 1.0)

        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 126, "the log was not loaded down to the band")
        XCTAssertTrue(table.indexPathsForVisibleRows?.contains(bandRow) == true,
                      "the log does not stand at the first unread message")
        let unread = String(localized: "unread_messages_separator")
        let banded = table.indexPathsForVisibleRows?.filter { indexPath in
            (table.cellForRow(at: indexPath) as? ChatMovableDateCell)?.transcriptMarksSpoken?.contains(unread) == true
        }
        XCTAssertEqual(banded, [bandRow], "the band is not over the first unread message alone")
    }

    /// A jump to a search hit goes first, and the log does not jump on to the band after it.
    func testASearchHitWinsOverTheFirstUnreadMessage() throws {
        let (chat, realmManager) = try group()
        var stored: [OCTMessageAbstract] = []
        try inOneWrite(realmManager) {
            for minute in 0..<40 {
                stored.append(try store("New \(minute)", at: lastRead + 60 + TimeInterval(minute * 60), in: chat, realmManager, peer: 7))
            }
        }
        // Newest first: the hit at row 20, the band at row 39.
        GlobalSearchScrollTarget.pending = (chatId: chat.uniqueIdentifier, messageId: stored[19].uniqueIdentifier)

        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        screen.viewDidAppear(false)
        settle(for: 1.0)

        let table = try XCTUnwrap(screen.tableView)
        XCTAssertTrue(table.indexPathsForVisibleRows?.contains(IndexPath(row: 20, section: 0)) == true,
                      "the search hit is not on screen")
        XCTAssertFalse(table.indexPathsForVisibleRows?.contains(IndexPath(row: 39, section: 0)) == true,
                       "the log went on to the first unread message")
    }
}

// MARK: - Fixtures

private extension UnreadBandTests {
    /// The band's index over messages given newest first as (the date they came, whether they count).
    func bandIndex(_ rows: [(TimeInterval, Bool)]) -> Int? {
        return AirUnreadBand.index(count: rows.count,
                                   lastRead: lastRead,
                                   arrival: { rows[$0].0 },
                                   countsAsUnread: { rows[$0].1 })
    }

    /// KHANDAQ (task 48 F): the band's index as AirUnreadBand.index found it before, walking all the messages down to
    /// the first that came by the read date.
    func walkedBandIndex(_ rows: [(TimeInterval, Bool)]) -> Int? {
        var found: Int?
        for (index, row) in rows.enumerated() {
            if row.0 <= lastRead - AirUnreadBand.creationLead {
                break
            }
            if row.1 {
                found = index
            }
        }
        return found
    }

    /// KHANDAQ (task 48 H): the log of `chat`, newest first, as the group's screen sorts it.
    func log(of chat: OCTChat, _ realmManager: OCTRealmManager) -> Results<OCTMessageAbstract> {
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        return objects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
    }

    /// How the messages of a case of the band count (unreadRows).
    enum RowsPattern: String {
        case allCount
        case noneCounts
        case everyOtherCounts
        /// The two just above the first read one are yours.
        case yoursAboveTheFirstRead
        /// From the 64th down to the first read one none counts; above them every third does.
        case noneCountsPastTheWalked
        /// The first read one came at the read date itself, and one under it came after it.
        case firstReadAtTheReadDate

        static let all: [RowsPattern] = [.allCount, .noneCounts, .everyOtherCounts, .yoursAboveTheFirstRead,
                                         .noneCountsPastTheWalked, .firstReadAtTheReadDate]
    }

    /// `count` messages newest first, those above `firstRead` new, as (the date they came, whether they count).
    func unreadRows(count: Int, firstRead: Int, _ pattern: RowsPattern) -> [(TimeInterval, Bool)] {
        let readUntil = lastRead - AirUnreadBand.creationLead
        return (0 ..< count).map { index in
            var date = index < firstRead ? lastRead + 10_000 : readUntil - 30
            date -= TimeInterval(index)
            if pattern == .firstReadAtTheReadDate {
                if index == firstRead {
                    date = readUntil
                }
                else if index == firstRead + 1 {
                    date = lastRead + 20_000
                }
            }
            let counts: Bool
            switch pattern {
                case .allCount, .firstReadAtTheReadDate:
                    counts = true
                case .noneCounts:
                    counts = false
                case .everyOtherCounts:
                    counts = index % 2 == 0
                case .yoursAboveTheFirstRead:
                    counts = index < firstRead - 2 || index >= firstRead
                case .noneCountsPastTheWalked:
                    counts = index < AirUnreadBand.messagesWalked ? index % 3 == 0 : index >= firstRead
            }
            return (date, counts)
        }
    }
}

/// What a test of the group screen keeps, for the fixtures below (the unread band, and Edit in the menu of
/// a group): the profiles it made, the screen and its window, and what the screen holds weakly.
private protocol GroupScreenTesting: AnyObject {
    var lastRead: TimeInterval { get }
    var directories: [URL] { get set }
    var window: UIWindow? { get set }
    var screen: ChatGroupController? { get set }
    var kept: [AnyObject] { get set }
}

extension GroupScreenTesting {
    /// A group read up to `lastRead`, in a profile of the test's own, made from the app's classes: this
    /// bundle has copies of its own, which do not mix with them (OwnCaptionOrderTests).
    func group() throws -> (OCTChat, OCTRealmManager) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("unread-band-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 12
        chat.groupName = "Book club"
        chat.groupPeerCount = 2
        chat.lastReadDateInterval = lastRead
        realmManager.add(chat)
        kept.append(realmManager)
        return (chat, realmManager)
    }

    /// A text of the group as objcTox stores it: yours with no peer, someone else's with `peer`, a notice
    /// of the group, or a row a member synced whose author was not known; `messageId` is the group's ID of
    /// a text that went out (0 while it waits).
    @discardableResult
    func store(_ text: String,
               at date: TimeInterval,
               in chat: OCTChat,
               _ realmManager: OCTRealmManager,
               peer: Int32 = 0,
               notice: Bool = false,
               synced: Bool = false,
               messageId: OCTToxMessageId = 0) throws -> OCTMessageAbstract {
        let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = text
        messageText.isDelivered = true
        messageText.messageId = messageId
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = peer
        message.groupSystemMessage = notice
        message.groupHistorySync = synced
        message.messageText = messageText
        let realm: RLMRealm = realmManager.realm
        if realm.inWriteTransaction {
            realm.add(message)
        }
        else {
            realmManager.add(message)
        }
        return message
    }

    /// KHANDAQ (04.12.2026): the newest message, written and given to `screen` at once, through the call its
    /// notification makes (handleMessagesChange), the main loop never running in between. Its own notification would
    /// come on a later turn of the main loop, and the app hops to a turn after that (Results.addNotificationBlock):
    /// work due on the main queue meanwhile, as the glow after the scroll to a quoted message, could come first on a
    /// loaded machine. The write leaves the screen's token out of its notifications, so the feed reloads once, here.
    /// KHANDAQ (inbox #118): and the screen puts it on the log at once (applyLogChanges), not at its next frame.
    func storeNewestAndTell(_ screen: ChatGroupController, _ text: String, at date: TimeInterval, in chat: OCTChat,
                            _ realmManager: OCTRealmManager, peer: Int32 = 0, messageId: OCTToxMessageId = 0) throws {
        try storeNewestQuietly(screen, text, at: date, in: chat, realmManager, peer: peer, messageId: messageId)
        screen.handleMessagesChange(.update(screen.messages, deletions: [], insertions: [0], modifications: []))
        screen.applyLogChanges()
    }

    /// The newest message written with the screen's token left out of the notifications of the write: the screen
    /// hears of it only as the test tells it (handleMessagesChange).
    func storeNewestQuietly(_ screen: ChatGroupController, _ text: String, at date: TimeInterval, in chat: OCTChat,
                            _ realmManager: OCTRealmManager, peer: Int32 = 0, messageId: OCTToxMessageId = 0,
                            notice: Bool = false) throws {
        try writeQuietly(screen, realmManager) {
            _ = try store(text, at: date, in: chat, realmManager, peer: peer, notice: notice, messageId: messageId)
        }
    }

    /// KHANDAQ (task 48 D1): `body` in one write of the profile, the screen's token left out of its notifications.
    func writeQuietly(_ screen: ChatGroupController, _ realmManager: OCTRealmManager,
                      _ body: () throws -> Void) throws {
        // The token is the screen's own (fileprivate there); the test only hands it to Realm.
        let field = try XCTUnwrap(Mirror(reflecting: screen).children.first { $0.label == "messagesToken" }?.value,
                                  "the screen has no token of its messages")
        let token = try XCTUnwrap(Mirror(reflecting: field).children.first?.value as AnyObject?,
                                  "the screen hears nothing of its messages")
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        do {
            try body()
            try realm.commitWriteTransactionWithoutNotifying([unsafeBitCast(token, to: RLMNotificationToken.self)])
        }
        catch {
            realm.cancelWriteTransaction()
            throw error
        }
    }

    /// Runs `body` in one write of the profile: a write of its own for each of 60 messages takes seconds.
    func inOneWrite(_ realmManager: OCTRealmManager, _ body: () throws -> Void) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        do {
            try body()
        }
        catch {
            realm.cancelWriteTransaction()
            throw error
        }
        try realm.commitWriteTransaction()
    }

    /// The group's screen in a navigation stack, as the app pushes it, in a window of its own, loaded and
    /// laid out. UIKit says viewDidAppear once such a window is up, but not always in a whole run, after the
    /// windows other tests leave behind, so the tests say it themselves.
    func open(_ chat: OCTChat, _ realmManager: OCTRealmManager,
              groups: OCTSubmanagerGroupsMock = OCTSubmanagerGroupsMock(),
              user: OCTSubmanagerUserMock = OCTSubmanagerUserMock()) throws -> ChatGroupController {
        let realm: RLMRealm = realmManager.realm
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let delegate = QuietGroupScreenDelegate()
        kept += [groups, objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        // In the app's scene: a window of no scene never shows, and its screens never appear.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        self.screen = screen
        return screen
    }

    func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    /// Lets everything go: the screen and its window before what the screen holds weakly, then the profiles.
    func closeGroupScreen() {
        // The screen leaves its window first, as it does in the app when it is closed: its field stands on the
        // keyboard layout guide (beta 8251), and UIKit keeps a window dropped with such a view still in it, and
        // the screen with it. Its 2-second video poll then ran after the profile had gone.
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        screen = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
    }
}

extension GroupScreenTesting where Self: XCTestCase {
    /// Lets the main loop run for `seconds`: the screen appears, jumps, and hears from its list. In a run of
    /// the whole suite the loop first works off what the tests before it left (the windows of the snapshot
    /// tests, which never let the loop run), and that took up to about six seconds (27.11): the wait is for
    /// the loop to have run, so only a loop that does not come back fails it.
    func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    /// Lets the main loop run until `condition` holds; the bound is only for a state that never comes.
    func waitOnTheState(_ what: String, within seconds: TimeInterval = 15, _ condition: () -> Bool,
                        file: StaticString = #file, line: UInt = #line) {
        let bound = Date().addingTimeInterval(seconds)
        while !condition(), Date() < bound {
            settle(for: 0.002)
        }
        XCTAssertTrue(condition(), what, file: file, line: line)
    }
}

/**
 KHANDAQ (ideas 1): Edit in the long-press menu of a group, on the terms of a chat with one person: a text
 of your own that went out with the group's message ID, not one still waiting, someone else's or a location;
 it opens the editor with the text of the message the menu was opened on. KHANDAQ (28.11.2026, groups-2811
 SPEC item 1): a reply too, within 48 hours of sending, and the editor is the field of the group, with the
 "Editing" bar over it.
 */
final class GroupEditMenuTests: XCTestCase, GroupScreenTesting {
    /// Now: the window of an edit is counted from the moment a message went.
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testEditIsInTheMenuOfYourOwnSentTextAlone() throws {
        let (chat, realmManager) = try group()
        var quoted = MessageReplyHelper.ReplyMeta()
        quoted.localMessageId = 3
        quoted.senderName = "Amina"
        quoted.previewText = "Where?"
        let location = LocationMessage.payload(latitude: 41.0082, longitude: 28.9784)
        try inOneWrite(realmManager) {
            try store("See you at six", at: lastRead - 10, in: chat, realmManager, messageId: 41)
            try store("On my way", at: lastRead - 20, in: chat, realmManager)
            try store("Fine by me", at: lastRead - 30, in: chat, realmManager, peer: 7, messageId: 42)
            try store(MessageReplyHelper.encode(quoted, bodyText: "At the library"), at: lastRead - 40, in: chat, realmManager, messageId: 43)
            try store(location, at: lastRead - 50, in: chat, realmManager, messageId: 44)
            try store("Two days ago", at: lastRead - ChatMessageEditRules.window - 60, in: chat, realmManager, messageId: 45)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        let edit = String(localized: "chat_edit_action")
        var offered: [String: Bool] = [:]
        for (text, actions) in try menus(of: screen) {
            offered[text] = actions.contains { $0.title == edit }
        }
        XCTAssertEqual(offered.count, 6, "not every message has its menu: \(offered)")
        XCTAssertEqual(offered["See you at six"], true, "no Edit on your own text")
        XCTAssertEqual(offered["On my way"], false, "Edit on a text still waiting for its ID")
        XCTAssertEqual(offered["Fine by me"], false, "Edit on someone else's text")
        XCTAssertEqual(offered["At the library"], true, "no Edit on your own reply")
        XCTAssertEqual(offered[location], false, "Edit on a location")
        XCTAssertEqual(offered["Two days ago"], false, "Edit on a text sent more than 48 hours ago")
    }

    func testEditOpensTheFieldWithTheTextAndCancelGivesTheDraftBack() throws {
        let (chat, realmManager) = try group()
        try store("See you at six", at: lastRead - 10, in: chat, realmManager, messageId: 41)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        screen.chatInputView.text = "A draft"

        let edit = try XCTUnwrap(try menus(of: screen).first?.actions.first { $0.title == String(localized: "chat_edit_action") })
        edit.handler()

        XCTAssertNil(screen.navigationController?.presentedViewController, "Edit opened a dialog, not the field")
        XCTAssertTrue(screen.messageEditor.isEditing)
        XCTAssertEqual(screen.chatInputView.text, "See you at six")
        XCTAssertTrue(screen.chatInputView.editsMessage)
        XCTAssertTrue(screen.replyController.isShowingEditing, "no Editing bar over the field")
        XCTAssertFalse(screen.replyController.previewView.isHidden)

        screen.messageEditor.cancel()

        XCTAssertFalse(screen.messageEditor.isEditing)
        XCTAssertEqual(screen.chatInputView.text, "A draft", "the draft did not come back")
        XCTAssertFalse(screen.chatInputView.editsMessage)
        XCTAssertTrue(screen.replyController.previewView.isHidden, "the Editing bar stayed")
        XCTAssertEqual(try groups(of: screen).editedMessages.count, 0, "a cancelled edit was saved")
    }

    /// The send button saves the edit: the reply's header stays byte for byte, the new words follow it.
    func testSendSavesTheNewWordsOfAReplyUnderItsHeader() throws {
        let (chat, realmManager) = try group()
        var quoted = MessageReplyHelper.ReplyMeta()
        quoted.localMessageId = 3
        quoted.senderName = "Amina"
        quoted.previewText = "Where?"
        let reply = try store(MessageReplyHelper.encode(quoted, bodyText: "At the library"), at: lastRead - 10, in: chat,
                              realmManager, messageId: 43)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        let edit = try XCTUnwrap(try menus(of: screen).first?.actions.first { $0.title == String(localized: "chat_edit_action") })
        edit.handler()
        XCTAssertEqual(screen.chatInputView.text, "At the library", "the field holds the header of the reply")
        screen.chatInputView.text = "At the gate"
        screen.chatInputView.delegate?.chatInputViewSendButtonPressed(screen.chatInputView)

        let saved = try groups(of: screen).editedMessages
        XCTAssertEqual(saved.count, 1)
        XCTAssertEqual(saved.first?.messageId, reply.uniqueIdentifier)
        XCTAssertEqual(saved.first?.text, MessageReplyHelper.encode(quoted, bodyText: "At the gate"))
        XCTAssertFalse(screen.messageEditor.isEditing)
        XCTAssertEqual(screen.chatInputView.text, "")
    }

    private func groups(of screen: ChatGroupController) throws -> OCTSubmanagerGroupsMock {
        return try XCTUnwrap(kept.compactMap { $0 as? OCTSubmanagerGroupsMock }.first)
    }

    /// A message gone while its menu was open opens no editor, and nothing reads the gone message.
    func testAMessageGoneWhileTheMenuWasOpenIsLeftAlone() throws {
        let (chat, realmManager) = try group()
        let mine = try store("See you at six", at: lastRead - 10, in: chat, realmManager, messageId: 41)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let edit = try XCTUnwrap(try menus(of: screen).first?.actions.first { $0.title == String(localized: "chat_edit_action") })

        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        realm.delete(mine)
        try realm.commitWriteTransaction()
        XCTAssertTrue(mine.isInvalidated)
        edit.handler()

        XCTAssertNil(screen.navigationController?.presentedViewController, "an editor opened for a message that is gone")
        XCTAssertFalse(screen.messageEditor.isEditing, "the field took a message that is gone")
    }

    /// The menu of each message on the screen, by its words.
    private func menus(of screen: ChatGroupController) throws -> [(text: String, actions: [ChatContextMenuAction])] {
        let table = try XCTUnwrap(screen.tableView)
        return try (0..<table.numberOfRows(inSection: 0)).map { row in
            let indexPath = IndexPath(row: row, section: 0)
            let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatMovableDateCell, "row \(row) is no message")
            let message = screen.messageEntry(atDisplayIndex: row).message
            let text = MessageReplyHelper.plainBody(for: message) ?? ""
            return (text, screen.groupContextActions(for: cell, message: message, indexPath: indexPath))
        }
    }
}

/**
 KHANDAQ (wave 1, 30.11.2026): the long-press menu of a group is the menu of a chat with a person (ChatMessageMenu), with
 Report on someone else's message before Select; the group's popup had no Copy and no Delete. Delete asks first, as in a
 chat with a person: your own text goes for everyone or only from this phone, someone else's message only from this
 phone.
 */
final class GroupMessageMenuTests: XCTestCase, GroupScreenTesting {
    /// Now: the window of an edit is counted from the moment a message went.
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false, completion: nil)
        closeGroupScreen()
        super.tearDown()
    }

    func testTheMenuOfAGroupIsTheMenuOfAChatWithAPersonWithReport() throws {
        let (chat, realmManager) = try group()
        try store("See you at six", at: lastRead - 20, in: chat, realmManager, messageId: 41)
        try store("Fine by me", at: lastRead - 10, in: chat, realmManager, peer: 7, messageId: 42)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        // The words of the rows, by their keys: Translate where the system translates (iOS 17.4).
        var translate: [String] = []
        if #available(iOS 17.4, *) {
            translate = ["chat_translate_action"]
        }
        XCTAssertEqual(try menu(on: "See you at six", in: screen).map { $0.title },
                       (["chat_reply_action", "chat_edit_action", "chat_pin_action", "chat_copy_text_action"] + translate
                        + ["chat_forward_action", "air_msg_save_to_saved", "alert_delete", "chat_select_action"])
                        .map { String(localized: $0) })
        XCTAssertEqual(try menu(on: "Fine by me", in: screen).map { $0.title },
                       (["chat_reply_action", "chat_pin_action", "chat_copy_text_action"] + translate
                        + ["chat_forward_action", "air_msg_save_to_saved", "alert_delete", "chat_report_action",
                           "chat_select_action"])
                        .map { String(localized: $0) })
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.2): where we may only read, the menu has no Reply; it was offered,
    /// and its tap did nothing (startReply returns where the field is not there).
    func testWhereWeMayOnlyReadTheMenuHasNoReply() throws {
        let (chat, realmManager) = try group()
        try store("Fine by me", at: lastRead - 10, in: chat, realmManager, peer: 7, messageId: 42)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let reply = String(localized: "chat_reply_action")
        XCTAssertTrue(try menu(on: "Fine by me", in: screen).map { $0.title }.contains(reply), "a member who writes replies")
        for right in [AirGroupComposeRight.observer, .moderatorsOnly, .founderOnly] {
            screen.groupComposeRight = right
            let titles = try menu(on: "Fine by me", in: screen).map { $0.title }
            XCTAssertFalse(titles.contains(reply), "\(right): \(titles)")
            XCTAssertTrue(titles.contains(String(localized: "chat_copy_text_action")), "\(right): \(titles)")
        }
    }

    func testDeleteAsksAndYourOwnTextGoesForEveryoneOrOnlyFromThisPhone() throws {
        let (chat, realmManager) = try group()
        let mine = try store("See you at six", at: lastRead - 20, in: chat, realmManager, messageId: 41)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let groups = try XCTUnwrap(kept.compactMap { $0 as? OCTSubmanagerGroupsMock }.first)

        try XCTUnwrap(try menu(on: "See you at six", in: screen).first { $0.destructive }).handler()
        let sheet = try XCTUnwrap(window?.rootViewController?.presentedViewController as? UIAlertController, "Delete did not ask")
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" },
                       [String(localized: "delete_for_everyone"), String(localized: "delete_for_me"), String(localized: "alert_cancel")])
        XCTAssertEqual(groups.deletedForEveryone + groups.deletedHere, [], "Delete deleted before it asked")
        try tap(String(localized: "delete_for_everyone"), on: sheet)

        XCTAssertEqual(groups.deletedForEveryone, [try XCTUnwrap(mine.uniqueIdentifier)])
        XCTAssertEqual(groups.deletedHere, [])
    }

    func testSomeoneElsesMessageIsDeletedOnlyFromThisPhone() throws {
        let (chat, realmManager) = try group()
        let theirs = try store("Fine by me", at: lastRead - 10, in: chat, realmManager, peer: 7, messageId: 42)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let groups = try XCTUnwrap(kept.compactMap { $0 as? OCTSubmanagerGroupsMock }.first)

        try XCTUnwrap(try menu(on: "Fine by me", in: screen).first { $0.destructive }).handler()
        let sheet = try XCTUnwrap(window?.rootViewController?.presentedViewController as? UIAlertController, "Delete did not ask")
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" },
                       [String(localized: "delete_single_message"), String(localized: "alert_cancel")])
        try tap(String(localized: "delete_single_message"), on: sheet)

        XCTAssertEqual(groups.deletedHere, [try XCTUnwrap(theirs.uniqueIdentifier)])
        XCTAssertEqual(groups.deletedForEveryone, [], "someone else's message was deleted for everyone")
    }

    /// KHANDAQ (01.12.2026): a message with links has Copy Link right under Copy Text, and it puts on the pasteboard of
    /// the screen the link the long press was on, else the first; a message without a link has no Copy Link. The
    /// pasteboard is one of the test's own, never the general one.
    func testCopyLinkPutsThePressedLinkElseTheFirst() throws {
        let (chat, realmManager) = try group()
        let words = "Old site https://example.com/old, the new one https://khandaq.org/u#1A5A1A5A"
        try store(words, at: lastRead - 20, in: chat, realmManager, peer: 7, messageId: 41)
        try store("See you at six", at: lastRead - 10, in: chat, realmManager, messageId: 42)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let name = UIPasteboard.Name("khandaq.tests.copy-link.\(UUID().uuidString)")
        let pasteboard = try XCTUnwrap(UIPasteboard(name: name, create: true))
        defer {
            UIPasteboard.remove(withName: name)
        }
        screen.menuPasteboard = pasteboard
        let copyLink = String(localized: "chat_copy_link_action")

        let titles = try menu(on: words, in: screen).map { $0.title }
        let copyText = try XCTUnwrap(titles.firstIndex(of: String(localized: "chat_copy_text_action")))
        XCTAssertEqual(titles.dropFirst(copyText + 1).first, copyLink, "Copy Link does not stand under Copy Text")
        XCTAssertFalse(try menu(on: "See you at six", in: screen).map { $0.title }.contains(copyLink))

        let pressed = try XCTUnwrap(try menu(on: words, pressedLink: "https://khandaq.org/u#1A5A1A5A", in: screen)
            .first { $0.title == copyLink })
        pressed.handler()
        XCTAssertEqual(pasteboard.string, "https://khandaq.org/u#1A5A1A5A")
        let unpressed = try XCTUnwrap(try menu(on: words, in: screen).first { $0.title == copyLink })
        unpressed.handler()
        XCTAssertEqual(pasteboard.string, "https://example.com/old")
    }

    /// The menu of the entry with `text`, opened by a long press on `pressedLink`.
    private func menu(on text: String, pressedLink: String? = nil, in screen: ChatGroupController) throws -> [ChatContextMenuAction] {
        let table = try XCTUnwrap(screen.tableView)
        for row in 0..<table.numberOfRows(inSection: 0) {
            let message = screen.messageEntry(atDisplayIndex: row).message
            guard MessageReplyHelper.plainBody(for: message) == text else {
                continue
            }
            let indexPath = IndexPath(row: row, section: 0)
            let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatMovableDateCell, "row \(row) is no message")
            return screen.groupContextActions(for: cell, message: message, indexPath: indexPath, pressedLink: pressedLink)
        }
        XCTFail("the feed has no entry \(text)")
        return []
    }

    private func tap(_ title: String, on sheet: UIAlertController) throws {
        let action = try XCTUnwrap(sheet.actions.first { $0.title == title }, "no \(title)")
        let block = try XCTUnwrap(action.value(forKey: "handler") as AnyObject?, "\(title) does nothing")
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(action)
    }
}

/**
 KHANDAQ (MSG-07, 14.12.2026): the quick reactions of a group only where ours can go, as on the desktop
 (GroupChatForm::canReactTo) and Android (HelperGroup.group_may_react). A reaction is a custom packet, which toxcore
 refuses to an observer (gc_send_custom_packet returns -3 for a self role of observer), and nothing goes to a group we
 left: the menu offered an observer the seven and the list, and the reaction stood under the message as ours and went
 nowhere. Where the moderators or the founder alone write, a member keeps them: toxcore takes their custom packets.
 */
final class GroupReactionRightTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        screen?.reactionPopup.dismiss(animated: false)
        closeGroupScreen()
        super.tearDown()
    }

    func testAnObserverIsOfferedNoQuickReactionsAndAMemberAgainIs() throws {
        let (chat, realmManager, groups, theirs) = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        XCTAssertTrue(try menuHasReactionBar(pressing: theirs, in: screen), "a member has no quick reactions")

        try become(.observer, in: chat, groups)
        XCTAssertEqual(screen.groupComposeRight, .observer)
        XCTAssertFalse(try menuHasReactionBar(pressing: theirs, in: screen), "an observer is offered the quick reactions")

        try become(.user, in: chat, groups)
        XCTAssertTrue(try menuHasReactionBar(pressing: theirs, in: screen), "a member again has no quick reactions")

        // Only the moderators, then only the founder, write: a member reacts still, as toxcore lets them.
        for voice in [OCTToxGroupVoiceState.moderator, .founder] {
            try inOneWrite(realmManager) {
                chat.groupVoiceState = Int32(voice.rawValue)
            }
            screen.refreshGroupAir(animated: false)
            XCTAssertNotEqual(screen.groupComposeRight, .write, "\(voice)")
            XCTAssertTrue(try menuHasReactionBar(pressing: theirs, in: screen), "\(voice): a member has no quick reactions")
        }
    }

    func testAGroupWeLeftOffersNoQuickReactions() throws {
        let (chat, _, groups, theirs) = try openGroup()
        let screen = try XCTUnwrap(self.screen)

        groups.leftChats.insert(chat.uniqueIdentifier)
        screen.refreshGroupAir(animated: false)
        XCTAssertNotEqual(screen.groupComposeRight, .observer, "the role of a group left is no observer's")
        XCTAssertFalse(try menuHasReactionBar(pressing: theirs, in: screen), "a group we left offers the quick reactions")
    }

    /// A private message of the group has no id the other side could match: no bar, a member's either.
    func testAPrivateMessageOfTheGroupHasNoQuickReactions() throws {
        let (_, realmManager, _, theirs) = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        try inOneWrite(realmManager) {
            theirs.groupPrivateMessage = true
            theirs.groupPrivatePeerId = 7
        }
        screen.tableView.reloadData()
        screen.tableView.layoutIfNeeded()
        XCTAssertFalse(try menuHasReactionBar(pressing: theirs, in: screen), "a private message offers the quick reactions")
    }

    /// The React action of a message (the item of its old menu) opens the bar for a member, and nothing for an
    /// observer or in a group left.
    func testTheReactActionOpensNoBarWhereOursCannotGo() throws {
        let (chat, _, groups, theirs) = try openGroup()
        let screen = try XCTUnwrap(self.screen)

        screen.chatMovableDateCellReactPressed(try shownCell(of: theirs, in: screen))
        XCTAssertTrue(screen.reactionPopup.isVisible, "a member's tap opened no bar")
        XCTAssertEqual(reactionBars(in: screen).count, 1)
        screen.reactionPopup.dismiss(animated: false)

        try become(.observer, in: chat, groups)
        screen.chatMovableDateCellReactPressed(try shownCell(of: theirs, in: screen))
        XCTAssertFalse(screen.reactionPopup.isVisible, "an observer's tap opened the bar")

        try become(.user, in: chat, groups)
        groups.leftChats.insert(chat.uniqueIdentifier)
        screen.refreshGroupAir(animated: false)
        screen.chatMovableDateCellReactPressed(try shownCell(of: theirs, in: screen))
        XCTAssertFalse(screen.reactionPopup.isVisible, "a tap in a group we left opened the bar")
    }

    /// KHANDAQ (21.12.2026; design/DESIGN.md, "Reactions inside the bubble"): a tap on a chip toggles ours with its
    /// emoji, as on Android: on the chip that holds ours it takes ours back, on another it gives ours that emoji; it
    /// opens no bar. The tap of an observer and one in a group we left change nothing.
    func testATapOnAChipTogglesOursWhereOursCanGo() throws {
        let (chat, realmManager, groups, theirs) = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let theirsId = try XCTUnwrap(theirs.uniqueIdentifier)
        let bilal = String(repeating: "B1", count: 32)
        let reactions: [[String: Any]] = [["e": "👍", "p": [ChatReactionsFormat.ownActor, bilal]],
                                          ["e": "❤️", "p": [bilal]]]
        let json = try JSONSerialization.data(withJSONObject: reactions)
        try inOneWrite(realmManager) {
            theirs.reactionsJSON = String(data: json, encoding: .utf8)
        }
        screen.tableView.reloadData()
        screen.tableView.layoutIfNeeded()

        let chips = try shownChips(of: theirs, in: screen)
        XCTAssertEqual(chips.chips.map { $0.emoji }, ["👍", "❤️"])
        XCTAssertEqual(chips.chips.map { $0.own }, [true, false])
        for plate in chips.shownPlates {
            let chip = try XCTUnwrap(chips.chip(at: CGPoint(x: plate.frame.midX, y: plate.frame.midY)),
                                     "a tap on a chip is on none")
            chips.onChipTap?(chip)
        }
        XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [theirsId, theirsId])
        XCTAssertEqual(groups.toggledReactions.map { $0.emoji }, ["👍", "❤️"],
                       "a tap did not toggle the emoji of its chip")
        XCTAssertFalse(screen.reactionPopup.isVisible, "a tap on a chip opened the bar")

        try become(.observer, in: chat, groups)
        let heart = try XCTUnwrap(chips.chips.last)
        try shownChips(of: theirs, in: screen).onChipTap?(heart)
        XCTAssertEqual(groups.toggledReactions.count, 2, "an observer's tap went")

        try become(.user, in: chat, groups)
        groups.leftChats.insert(chat.uniqueIdentifier)
        screen.refreshGroupAir(animated: false)
        try shownChips(of: theirs, in: screen).onChipTap?(heart)
        XCTAssertEqual(groups.toggledReactions.count, 2, "a tap in a group we left went")
        XCTAssertFalse(screen.reactionPopup.isVisible)
    }

    /// KHANDAQ (inbox #185, 21.12.2026): so does a tap on a chip under a photo and under an album, whose reaction stands
    /// on its first item. Their entries had no delegate in a group, and the tap did nothing.
    func testATapOnAChipUnderAPhotoAndUnderAnAlbumTogglesOurs() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: amina, at: lastRead - 40, in: chat, realmManager,
                                     id: String(repeating: "C7", count: 32))
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
        let items = try plan.itemIds.enumerated().map { index, id in
            try storePicture(of: amina, at: lastRead - 20 + TimeInterval(index), in: chat, realmManager, id: id)
        }
        let json = try JSONSerialization.data(withJSONObject: [["e": "👍", "p": [amina]]])
        try inOneWrite(realmManager) {
            [photo, items[0]].forEach { $0.reactionsJSON = String(data: json, encoding: .utf8) }
        }
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        for entry in [photo, items[0]] {
            let chips = try shownChips(of: entry, in: screen)
            chips.onChipTap?(try XCTUnwrap(chips.chips.first))
        }
        XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [photo, items[0]].compactMap { $0.uniqueIdentifier })
        XCTAssertEqual(groups.toggledReactions.map { $0.emoji }, ["👍", "👍"])
        XCTAssertFalse(screen.reactionPopup.isVisible, "a tap on a chip opened the bar")
    }

    /// A pick in a bar opened while we were a member, made once we became an observer or left, changes nothing: toxcore
    /// would refuse the reaction, which would stand here as ours. A member's pick goes.
    func testAPickMadeOnceOursCannotGoChangesNothing() throws {
        let (chat, _, groups, theirs) = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let theirsId = try XCTUnwrap(theirs.uniqueIdentifier)
        let emoji = try XCTUnwrap(ChatReactionBar.quickReactions.first)

        // The menu of a long press.
        try press(theirs, in: screen)
        try pick(emoji, in: screen)
        XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [theirsId], "a member's pick did not go")
        XCTAssertEqual(groups.toggledReactions.map { $0.emoji }, [emoji])

        try press(theirs, in: screen)
        try become(.observer, in: chat, groups)
        try pick(emoji, in: screen)
        XCTAssertEqual(groups.toggledReactions.count, 1, "a pick made once we became an observer went")

        // The bar of the React action of the message.
        try become(.user, in: chat, groups)
        screen.chatMovableDateCellReactPressed(try shownCell(of: theirs, in: screen))
        try pick(emoji, in: screen)
        XCTAssertEqual(groups.toggledReactions.count, 2, "a member's pick from the bar of the React action did not go")

        screen.chatMovableDateCellReactPressed(try shownCell(of: theirs, in: screen))
        groups.leftChats.insert(chat.uniqueIdentifier)
        screen.refreshGroupAir(animated: false)
        try pick(emoji, in: screen)
        XCTAssertEqual(groups.toggledReactions.count, 2, "a pick made once we left went")
    }

    // MARK: - Helpers

    /// A group with a member's text, its screen open.
    private func openGroup() throws -> (OCTChat, OCTRealmManager, OCTSubmanagerGroupsMock, OCTMessageAbstract) {
        let (chat, realmManager) = try group()
        let theirs = try store("Fine by me", at: lastRead - 10, in: chat, realmManager, peer: 7, messageId: 42)
        let groups = OCTSubmanagerGroupsMock()
        _ = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        return (chat, realmManager, groups, theirs)
    }

    /// Our role in the group becomes `role`, and the screen hears it, as from a moderation event of toxcore.
    private func become(_ role: OCTToxGroupRole, in chat: OCTChat, _ groups: OCTSubmanagerGroupsMock) throws {
        groups.selfRoles[chat.groupNumber] = role
        try XCTUnwrap(screen).refreshGroupAir(animated: false)
    }

    /// The cell of `message` as the table shows it.
    private func shownCell(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> ChatMovableDateCell {
        let table = try XCTUnwrap(screen.tableView)
        let indexPath = IndexPath(row: try row(of: message, in: screen).display, section: 0)
        table.scrollToRow(at: indexPath, at: .middle, animated: false)
        table.layoutIfNeeded()
        return try XCTUnwrap(table.cellForRow(at: indexPath) as? ChatMovableDateCell, "the entry is not on the screen")
    }

    /// The menu of `message`, opened by a long press on its entry, as the table's recognizer hands it over.
    private func press(_ message: OCTMessageAbstract, in screen: ChatGroupController) throws {
        let table = try XCTUnwrap(screen.tableView)
        let cell = try shownCell(of: message, in: screen)
        screen.longPressOnGroupTable(HeldPress(at: table.convert(CGPoint(x: cell.bounds.midX, y: cell.bounds.midY), from: cell)))
        settle(for: 0.3)
        XCTAssertTrue(screen.reactionPopup.isVisible, "the menu did not open")
    }

    /// The chips the entry of `message` shows.
    private func shownChips(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> AirReactionChipsView {
        let cell = try shownCell(of: message, in: screen)
        return try XCTUnwrap(AirReactionChipsView.shown(in: cell).first, "the entry shows no chips")
    }

    /// Whether the menu of a long press on `message` has the bar of the quick reactions. The menu is closed again.
    private func menuHasReactionBar(pressing message: OCTMessageAbstract, in screen: ChatGroupController) throws -> Bool {
        try press(message, in: screen)
        defer {
            screen.reactionPopup.dismiss(animated: false)
        }
        return !reactionBars(in: screen).isEmpty
    }

    /// The bars of quick reactions on the screen, but those of a menu fading out after a pick.
    private func reactionBars(in screen: ChatGroupController) -> [ChatReactionBar] {
        func bars(_ view: UIView) -> [ChatReactionBar] {
            return view.subviews.flatMap { [$0 as? ChatReactionBar].compactMap { $0 } + bars($0) }
        }
        return bars(screen.view).filter { $0.alpha > 0.01 }
    }

    /// A tap on `emoji` in the bar on the screen, as UIKit sends it.
    private func pick(_ emoji: String, in screen: ChatGroupController) throws {
        let bar = try XCTUnwrap(reactionBars(in: screen).first, "no bar of quick reactions")
        func buttons(_ view: UIView) -> [UIButton] {
            return view.subviews.flatMap { [$0 as? UIButton].compactMap { $0 } + buttons($0) }
        }
        let button = try XCTUnwrap(buttons(bar).first { $0.title(for: .normal) == emoji }, "no \(emoji) in the bar")
        button.sendActions(for: .touchUpInside)
        screen.reactionPopup.dismiss(animated: false)
    }
}

/**
 KHANDAQ (inbox #172; design/DESIGN.md, "Who reacted, in a group"): in a group a reaction that at most three chose shows
 their faces on its chip, yours first, and a screen reader hears their names; one that four chose shows its count. A
 long press on the chips lists who reacted with what, under the title Who reacted, you on top, then the others in the
 order of the chips, and opens no menu; beside the chips the long press opens the menu, as before. A screen reader
 offers Who reacted on an entry with reactions, and on no other. KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6): each row
 says when its reaction was given, where a time was kept, and the menu of a message with reactions ends with their line,
 which opens the list.
 */
final class GroupWhoReactedTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private let aminaKey = String(repeating: "3C", count: 32)
    private let bilalKey = String(repeating: "B1", count: 32)
    /// Four who are no members the group lists now.
    private let gone = ["C1", "C2", "C3", "C4"].map { String(repeating: $0, count: 32) }
    private var ours: OCTMessageAbstract?
    private var realmManager: OCTRealmManager?

    override func tearDown() {
        window?.rootViewController?.presentedViewController?.dismiss(animated: false)
        screen?.reactionPopup.dismiss(animated: false)
        closeGroupScreen()
        ours = nil
        realmManager = nil
        super.tearDown()
    }

    func testAReactionOfUpToThreeShowsTheirFacesYoursFirstAndOneOfFourItsCount() throws {
        let theirs = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let chips = try shownChips(of: theirs, in: screen)
        XCTAssertEqual(chips.chips.map { $0.emoji }, ["👍", "❤️"])
        let faces = chips.chips[0].faces
        XCTAssertEqual(faces.map { $0.isYou }, [true, false, false], "yours is not the first face")
        XCTAssertEqual(faces.map { $0.actor }, [ChatReactionsFormat.ownActor, aminaKey, bilalKey])
        XCTAssertEqual(faces.dropFirst().map { $0.name }, ["Amina", "Bilal"])
        XCTAssertTrue(chips.chips[1].faces.isEmpty, "four faces on one chip")
        XCTAssertEqual(chips.shownFaces.map { $0.count }, [3, 0])
        let names = [String(localized: "air_you"), NameDisplay.spokenName("Amina"), NameDisplay.spokenName("Bilal")]
        XCTAssertEqual(chips.spokenText, (["👍"] + names).joined(separator: ", ") + "  ❤️ 4")
    }

    func testALongPressOnTheChipsListsWhoReactedWithWhatYouOnTopAndOpensNoMenu() throws {
        let theirs = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let table = try XCTUnwrap(screen.tableView)
        let chips = try shownChips(of: theirs, in: screen)
        let plate = try XCTUnwrap(chips.shownPlates.last)
        screen.longPressOnGroupTable(HeldPress(at: plate.convert(CGPoint(x: plate.bounds.midX, y: plate.bounds.midY), to: table)))
        let list = try presentedList()
        XCTAssertFalse(screen.reactionPopup.isVisible, "the menu opened with the list")

        XCTAssertEqual(list.rows.map { $0.face.isYou }, [true] + Array(repeating: false, count: 6), "you are not on top")
        XCTAssertEqual(list.rows.map { $0.emoji }, ["👍", "👍", "👍", "❤️", "❤️", "❤️", "❤️"])
        XCTAssertEqual(list.rows.dropFirst().map { $0.face.name },
                       ["Amina", "Bilal"] + gone.map { NameDisplay.member(raw: nil, publicKey: $0) })
        list.loadViewIfNeeded()
        XCTAssertEqual(list.shownTitle, String(localized: "air_reaction_who_reacted"))
        XCTAssertEqual(list.rowViews.count, 7)
        XCTAssertEqual(list.rowViews.first?.shownName, String(localized: "air_you"))
        XCTAssertEqual(list.rowViews.first?.accessibilityLabel, String(localized: "air_you") + ", 👍")
        XCTAssertEqual(list.rowViews.dropFirst().first?.shownName, "Amina")
    }

    func testALongPressBesideTheChipsOpensTheMenuAsBefore() throws {
        let theirs = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let table = try XCTUnwrap(screen.tableView)
        let cell = try shownCell(of: theirs, in: screen)
        let bubble = try XCTUnwrap((cell as? ChatEditable)?.menuTargetRect(), "the entry has no bubble")
        let onWords = CGPoint(x: bubble.minX + KQSpace.x12, y: bubble.minY + KQSpace.x12)
        XCTAssertNil(AirReactionChipsView.pressed(in: cell, at: onWords), "the words are under the chips")
        screen.longPressOnGroupTable(HeldPress(at: table.convert(onWords, from: cell)))
        settle(for: 0.3)
        XCTAssertTrue(screen.reactionPopup.isVisible, "the menu did not open")
        XCTAssertNil(window?.rootViewController?.presentedViewController, "the list opened beside the chips")
    }

    /// The entry is one element to a screen reader and its chips none: Who reacted is an action of the entry, on the
    /// element it reads, and opens the list; an entry without reactions offers none.
    func testAScreenReaderOffersWhoReactedOnAnEntryWithReactionsOnly() throws {
        let theirs = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let cell = try shownCell(of: theirs, in: screen)
        let action = try XCTUnwrap(cell.whoReactedAction, "the entry offers no Who reacted")
        XCTAssertEqual(action.name, String(localized: "air_reaction_who_reacted"))
        let read = (cell.accessibilityElements?.first as? NSObject) ?? cell
        XCTAssertTrue(read.accessibilityCustomActions?.contains { $0 === action } ?? false,
                      "the element a screen reader reads does not offer it")
        XCTAssertNil(try shownCell(of: try XCTUnwrap(ours), in: screen).whoReactedAction, "an entry without reactions offers it")

        XCTAssertTrue(action.actionHandler?(action) ?? false)
        let list = try presentedList()
        XCTAssertEqual(list.rows.count, 7)
    }

    /// The action goes by the chips the row was given, not by what the row shows: a row the table has not shown yet
    /// offers it all the same (on the simulator the table gave a row with reactions that showed none, 21.12.2026).
    func testARowNotShownYetOffersWhoReactedByItsChips() throws {
        let theirs = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let cell = try shownCell(of: theirs, in: screen)
        cell.whoReactedAction = nil
        cell.isHidden = true
        defer {
            cell.isHidden = false
        }
        screen.offerWhoReacted(on: cell)
        XCTAssertNotNil(cell.whoReactedAction, "a row not shown yet offers no Who reacted")
    }

    /// KHANDAQ (MSG-46; design/DESIGN.md, "Who reacted"): under the name a row says when its reaction was given, as the
    /// line under the menu writes a moment, in `caption` and `ink-3` on one line, and a screen reader hears it last;
    /// the name keeps one line then. A row whose reaction kept no time says none, and its name keeps its two lines.
    func testEachRowOfTheListSaysWhenItsReactionWasGiven() throws {
        let yours: Int64 = 1_766_750_340
        let memberAt: Int64 = 1_766_743_200
        let theirs = try openGroup(times: ["t": [memberKey: memberAt + 5],
                                           "s": [ChatReactionsFormat.ownActor: yours, memberKey: memberAt]])
        let screen = try XCTUnwrap(self.screen)
        let table = try XCTUnwrap(screen.tableView)
        let plate = try XCTUnwrap(try shownChips(of: theirs, in: screen).shownPlates.first)
        let onPlate = plate.convert(CGPoint(x: plate.bounds.midX, y: plate.bounds.midY), to: table)
        screen.longPressOnGroupTable(HeldPress(at: onPlate))
        let list = try presentedList()

        let moment = { (at: Int64) in AirWhoReactedController.Row.given(at: at) }
        XCTAssertNotNil(moment(yours))
        let none = Array(repeating: String?.none, count: 5)
        XCTAssertEqual(list.rows.map { $0.given }, [moment(yours), moment(memberAt)] + none)
        list.loadViewIfNeeded()
        let you = try XCTUnwrap(list.rowViews.first)
        XCTAssertEqual(you.shownGiven, moment(yours))
        let parts = SpokenJoin.current.parts
        XCTAssertEqual(you.accessibilityLabel,
                       [String(localized: "air_you"), "👍", moment(yours) ?? "?"].joined(separator: parts))
        XCTAssertEqual(you.nameLabel.numberOfLines, 1)
        XCTAssertEqual(you.givenLabel.numberOfLines, 1)
        XCTAssertEqual(you.givenLabel.lineBreakMode, .byTruncatingTail)
        XCTAssertEqual(you.givenLabel.textColor, KQColor.ink3)
        XCTAssertEqual(you.givenLabel.font, AirKit.label(.caption).font)
        XCTAssertEqual(list.rowViews[1].shownGiven, moment(memberAt))
        let author = list.rowViews[2]
        XCTAssertEqual(list.rows[2].face.actor, authorKey)
        XCTAssertEqual(author.shownName, list.rows[2].face.name)
        XCTAssertNil(author.shownGiven, "a row whose reaction kept no time says one")
        XCTAssertEqual(author.accessibilityLabel, list.rows[2].face.name + parts + "👍")
        XCTAssertEqual(author.nameLabel.numberOfLines, 2)
    }

    /// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6): the menu of a group's message with reactions ends with their line:
    /// as many reactions as the list has rows, the emoji of the chips and the faces of its first three rows, you first;
    /// one button to a screen reader, after the last item. A tap closes the menu and opens the list.
    func testTheMenuOfAMessageWithReactionsEndsWithTheirLineWhichOpensWhoReacted() throws {
        let theirs = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let faces = try XCTUnwrap(try shownChips(of: theirs, in: screen).chips.first).faces
        XCTAssertEqual(faces.map { $0.actor }, [ChatReactionsFormat.ownActor, memberKey, authorKey])
        let card = try openMenu(of: theirs, in: screen)
        let found = views(under: card).first { $0.accessibilityIdentifier == "chat.menu.reactions" }
        let line = try XCTUnwrap(found as? UIButton, "the menu has no line of reactions")

        let count = String(localized: "air_reactions_count", 7)
        let names = [String(localized: "air_you")] + faces.dropFirst().map { NameDisplay.spokenName($0.name) }
        let spoken = (["👍 ❤️ " + count] + names).joined(separator: SpokenJoin.current.parts)
        XCTAssertEqual(line.accessibilityLabel, spoken)
        XCTAssertTrue(line.accessibilityTraits & UIAccessibilityTraitButton != 0, "the line is no button")
        XCTAssertNil(line.accessibilityHint, "the line has words of its own after the hint of a button")
        let shown = { (name: String) in self.views(under: line).first { $0.accessibilityIdentifier == name } }
        XCTAssertEqual((shown("chat.menu.reactions.emoji") as? UILabel)?.text, "👍❤️")
        XCTAssertEqual((shown("chat.menu.reactions.words") as? UILabel)?.text, count)
        XCTAssertEqual(shown("chat.menu.reactions.faces")?.subviews.count, 3)
        // A screen reader reads the card from the top, by the places of its rows: each item stands above the line.
        card.layoutIfNeeded()
        let items = (line.superview?.subviews ?? []).compactMap { $0 as? UIButton }.filter { $0 !== line }
        XCTAssertFalse(items.isEmpty, "the menu has no items")
        XCTAssertTrue(items.allSatisfy { $0.frame.maxY <= line.frame.minY + 0.5 }, "the line is not after the items")

        line.sendActions(for: .touchUpInside)
        let list = try presentedList()
        XCTAssertFalse(screen.reactionPopup.isVisible, "the menu stayed")
        XCTAssertEqual(list.rows.count, 7)
        XCTAssertEqual(list.rows.first?.face.isYou, true)
    }

    /// KHANDAQ (MSG-46): no line in the menu of a message without reactions, and none for a private message of the
    /// group, which takes no reactions, whatever its row keeps.
    func testTheMenuOfAMessageWithoutReactionsOrOfAPrivateOneHasNoLine() throws {
        let theirs = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let card = try openMenu(of: try XCTUnwrap(ours), in: screen)
        XCTAssertFalse(views(under: card).contains { $0.accessibilityIdentifier == "chat.menu.reactions" },
                       "a message without reactions has a line of them")
        screen.reactionPopup.dismiss(animated: false)

        XCTAssertNotNil(screen.menuReactionsLine(for: try shownCell(of: theirs, in: screen), message: theirs))
        try inOneWrite(try XCTUnwrap(realmManager)) {
            theirs.groupPrivateMessage = true
        }
        settle(for: 0.6)
        let cell = try shownCell(of: theirs, in: screen)
        XCTAssertFalse(try shownChips(of: theirs, in: screen).chips.isEmpty)
        XCTAssertNil(screen.menuReactionsLine(for: cell, message: theirs), "a private message has a line of reactions")
    }

    /// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6): the line of an album and the times of its list are those of all its
    /// items together, as its chips merge them: a member once for each emoji, the time of the first item that keeps
    /// one, the anchor (the earliest item) or a later one.
    func testTheLineAndTheTimesOfAnAlbumAreThoseOfAllItsItems() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
        var items: [OCTMessageAbstract] = []
        for (index, id) in plan.itemIds.enumerated() {
            items.append(try storePicture(of: authorKey, at: lastRead - 20 + TimeInterval(index), in: chat,
                                          realmManager, id: id))
        }
        let given: Int64 = 1_766_749_500
        // The author's time on the second item only, not on the anchor: it is read from all the items or not at all.
        let authorGiven: Int64 = 1_766_749_620
        let reactions: [[[String: Any]]] = [
            [["e": "👍", "p": [memberKey]],
             ["e": "", "p": [String](), "t": [memberKey: given], "s": [memberKey: given]]],
            [["e": "👍", "p": [authorKey, memberKey]], ["e": "❤️", "p": [memberKey]],
             ["e": "", "p": [String](), "t": [authorKey: authorGiven], "s": [authorKey: authorGiven]]],
        ]
        try inOneWrite(realmManager) {
            for (item, entries) in zip(items, reactions) {
                item.reactionsJSON = String(data: try JSONSerialization.data(withJSONObject: entries), encoding: .utf8)
            }
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
        }, "the feed has no album")
        let drawn = screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0))
        let cell = try XCTUnwrap(drawn as? ChatAlbumCell)
        let anchor = screen.messageEntry(atDisplayIndex: row).message

        let line = try XCTUnwrap(screen.menuReactionsLine(for: cell, message: anchor),
                                 "an album with reactions has no line")
        XCTAssertEqual(line.line.count, 3)
        XCTAssertEqual(line.line.emoji, ["👍", "❤️"])
        XCTAssertEqual(line.line.faces, [memberKey, authorKey])
        let nowSec = Int64(Date().timeIntervalSince1970)
        let times = screen.reactionTimes(of: cell)
        XCTAssertEqual(times.givenAt(memberKey, nowSec: nowSec), given)
        XCTAssertEqual(times.givenAt(authorKey, nowSec: nowSec), authorGiven, "a time a later item keeps is not read")

        line.open()
        let list = try presentedList()
        let moment = AirWhoReactedController.Row.given(at: given)
        let authorMoment = AirWhoReactedController.Row.given(at: authorGiven)
        XCTAssertNotNil(moment)
        XCTAssertNotNil(authorMoment)
        XCTAssertEqual(list.rows.map { $0.emoji }, ["👍", "👍", "❤️"])
        XCTAssertEqual(list.rows.map { $0.given }, [moment, authorMoment, moment])
    }

    /// KHANDAQ (task 60; design/DESIGN.md, Tiles): your face is your photo where you set one, on the chips and in the
    /// list of who reacted (the line of the menu draws the same faces), the same photo each time it is asked for, not
    /// decoded again; the members, none of them a contact of yours, keep their initials.
    func testYourFaceIsYourPhotoWhereYouSetOne() throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8), format: format).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }
        let theirs = try openGroup(ownPhoto: try XCTUnwrap(UIImagePNGRepresentation(picture)))
        let screen = try XCTUnwrap(self.screen)
        let chips = try shownChips(of: theirs, in: screen)
        let faces = try XCTUnwrap(chips.chips.first).faces
        XCTAssertEqual(faces.map { $0.isYou }, [true, false, false])
        let photo = try XCTUnwrap(faces.first?.photo, "your face on the chip is your initials while you have a photo")
        XCTAssertEqual(photo.size.width * photo.scale, 8, accuracy: 0.1)
        XCTAssertEqual(faces.first?.style, .me(initials: AirInitials.from(try XCTUnwrap(faces.first).name)))
        XCTAssertTrue(faces.dropFirst().allSatisfy { $0.photo == nil }, "a member who is no contact of yours shows a photo")
        let tile = try XCTUnwrap(chips.shownFaces.first?.first)
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: tile) === photo, "the chip draws your initials")
        XCTAssertTrue(screen.reactionFace(for: ChatReactionsFormat.ownActor).photo === photo, "your photo was decoded again")

        let table = try XCTUnwrap(screen.tableView)
        let plate = try XCTUnwrap(chips.shownPlates.first)
        screen.longPressOnGroupTable(HeldPress(at: plate.convert(CGPoint(x: plate.bounds.midX, y: plate.bounds.midY), to: table)))
        let list = try presentedList()
        XCTAssertTrue(list.rows.first?.face.photo === photo, "your row of the list is your initials")
        list.loadViewIfNeeded()
        let row = try XCTUnwrap(list.rowViews.first)
        let rowTile = try XCTUnwrap(views(under: row).compactMap { $0 as? AirTileView }.first)
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: rowTile) === photo, "your row of the list draws your initials")
    }

    /// KHANDAQ (task 60): without a photo of yours, your face is your own tile with your initials.
    func testYourFaceIsYourInitialsWithoutAPhoto() throws {
        let theirs = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let chips = try shownChips(of: theirs, in: screen)
        let you = try XCTUnwrap(chips.chips.first?.faces.first)
        XCTAssertTrue(you.isYou)
        XCTAssertNil(you.photo, "your face shows a photo you have not set")
        XCTAssertEqual(you.style, .me(initials: AirInitials.from(you.name)))
        let tile = try XCTUnwrap(chips.shownFaces.first?.first)
        XCTAssertNil(GroupPhotoScreensTests.shownPhoto(in: tile))
        XCTAssertEqual(GroupPhotoScreensTests.initials(in: tile), AirInitials.from(you.name))
    }

    // MARK: - Helpers

    /// You with the photo the test gives, as objcTox keeps it in the profile.
    private final class PhotoUser: OCTSubmanagerUserMock {
        var avatar: Data?

        override func userAvatar() -> Data? {
            return avatar
        }
    }

    /// A group with Amina and Bilal, a text of ours without reactions, and a text of Bilal's: Amina, you and Bilal chose
    /// 👍, four who left ❤️. KHANDAQ (MSG-46): with `times`, the entry of the times its row keeps after them.
    /// KHANDAQ (task 60): with `ownPhoto`, your photo in the profile.
    private func openGroup(times: [String: Any]? = nil, ownPhoto: Data? = nil) throws -> OCTMessageAbstract {
        let (chat, realmManager) = try group()
        for (peerId, name, key) in [(Int32(3), "Amina", aminaKey), (Int32(7), "Bilal", bilalKey)] {
            let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
            peer.chatUniqueIdentifier = chat.uniqueIdentifier
            peer.peerId = peerId
            peer.peerName = name
            peer.peerPublicKeyHex = key
            realmManager.add(peer)
        }
        self.realmManager = realmManager
        ours = try store("See you at six", at: lastRead - 20, in: chat, realmManager, messageId: 41)
        let theirs = try store("Fine by me", at: lastRead - 10, in: chat, realmManager, peer: 7, messageId: 42)
        let reactions: [[String: Any]] = [["e": "👍", "p": [aminaKey, ChatReactionsFormat.ownActor, bilalKey]],
                                          ["e": "❤️", "p": gone]]
        var entries = reactions
        if let times = times {
            let entry: [String: Any] = ["e": "", "p": [String]()]
            entries.append(entry.merging(times) { kept, _ in kept })
        }
        let json = try JSONSerialization.data(withJSONObject: entries)
        try inOneWrite(realmManager) {
            theirs.reactionsJSON = String(data: json, encoding: .utf8)
        }
        let user = PhotoUser()
        user.avatar = ownPhoto
        _ = try open(chat, realmManager, groups: OCTSubmanagerGroupsMock(), user: user)
        settle(for: 0.6)
        return theirs
    }

    /// The list of who reacted, once UIKit shows it.
    private func presentedList(file: StaticString = #file, line: UInt = #line) throws -> AirWhoReactedController {
        waitOnTheState("the list of who reacted opens", within: 5, {
            self.window?.rootViewController?.presentedViewController is AirWhoReactedController
        }, file: file, line: line)
        return try XCTUnwrap(window?.rootViewController?.presentedViewController as? AirWhoReactedController,
                             file: file, line: line)
    }

    /// The cell of `message` as the table shows it.
    private func shownCell(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> ChatMovableDateCell {
        let table = try XCTUnwrap(screen.tableView)
        let indexPath = IndexPath(row: try row(of: message, in: screen).display, section: 0)
        table.scrollToRow(at: indexPath, at: .middle, animated: false)
        table.layoutIfNeeded()
        return try XCTUnwrap(table.cellForRow(at: indexPath) as? ChatMovableDateCell, "the entry is not on the screen")
    }

    /// The chips the entry of `message` shows.
    private func shownChips(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> AirReactionChipsView {
        let cell = try shownCell(of: message, in: screen)
        return try XCTUnwrap(AirReactionChipsView.shown(in: cell).first, "the entry shows no chips")
    }

    /// KHANDAQ (MSG-46): the card of the menu a long press on the words of `message` opens.
    private func openMenu(of message: OCTMessageAbstract, in screen: ChatGroupController,
                          file: StaticString = #file, line: UInt = #line) throws -> UIView {
        let table = try XCTUnwrap(screen.tableView, file: file, line: line)
        let cell = try shownCell(of: message, in: screen)
        let bubble = cell.menuTargetRect()
        let onWords = CGPoint(x: bubble.minX + KQSpace.x12, y: bubble.minY + KQSpace.x12)
        screen.longPressOnGroupTable(HeldPress(at: table.convert(onWords, from: cell)))
        settle(for: 0.3)
        XCTAssertTrue(screen.reactionPopup.isVisible, "the menu did not open", file: file, line: line)
        return try XCTUnwrap(views(under: screen.view).first { $0.accessibilityIdentifier == "chat.menu.card" },
                             "the menu has no card", file: file, line: line)
    }

    /// Every view under `view`.
    private func views(under view: UIView) -> [UIView] {
        return view.subviews + view.subviews.flatMap { views(under: $0) }
    }
}

/**
 KHANDAQ (21.12.2026; design/DESIGN.md, "Reactions inside the bubble"): in a chat with a person a tap on a chip
 toggles ours with its emoji, as on Android: on the chip that holds ours it takes ours back, on another it gives ours
 that emoji. It opens no bar of quick reactions, as it did. KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2.2, D10):
 the texts carry their ids, as a reaction needs; on a text without its id a tap on a chip changes nothing, as its menu
 offers no bar and a double tap puts nothing.
 */
final class PersonChipTapTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?

    override func tearDown() {
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testATapOnAChipTogglesOursWithItsEmoji() throws {
        let (person, chats, messages) = try conversation([
            ("Ours is on it", [["e": "👍", "p": [ChatReactionsFormat.ownActor, aminaKey]]],
             String(repeating: "A7", count: 32)),
            ("Only hers", [["e": "❤️", "p": [aminaKey]]], String(repeating: "B8", count: 32)),
        ])
        let table = try XCTUnwrap(firstTable(in: person.view), "the chat has no log")
        let popup = try XCTUnwrap(Mirror(reflecting: person).children.first { $0.label == "reactionPopup" }?.value
                                  as? ChatReactionPopup, "the chat has no bar of quick reactions")
        for emoji in ["👍", "❤️"] {
            let shown = table.visibleCells.compactMap { AirReactionChipsView.shown(in: $0).first }
            let chips = try XCTUnwrap(shown.first { $0.chips.first?.emoji == emoji }, "no entry shows \(emoji)")
            let plate = try XCTUnwrap(chips.shownPlates.first)
            let chip = try XCTUnwrap(chips.chip(at: CGPoint(x: plate.frame.midX, y: plate.frame.midY)),
                                     "a tap on a chip is on none")
            chips.onChipTap?(chip)
        }
        XCTAssertEqual(chats.toggled.map { $0.emoji }, ["👍", "❤️"], "a tap did not toggle the emoji of its chip")
        XCTAssertEqual(chats.toggled.map { $0.messageId }, messages)
        XCTAssertFalse(popup.isVisible, "a tap on a chip opened the bar")
    }

    /// A text of hers without its id, as an old one is, takes no reaction: a tap on its chip neither gives ours that
    /// emoji nor opens the bar.
    func testATapOnAChipOfATextWithoutItsIdPutsNothing() throws {
        let (person, chats, _) = try conversation([("An old one", [["e": "🔥", "p": [aminaKey]]], nil)])
        let table = try XCTUnwrap(firstTable(in: person.view), "the chat has no log")
        let popup = try XCTUnwrap(Mirror(reflecting: person).children.first { $0.label == "reactionPopup" }?.value
                                  as? ChatReactionPopup, "the chat has no bar of quick reactions")
        let shown = table.visibleCells.compactMap { AirReactionChipsView.shown(in: $0).first }
        let chips = try XCTUnwrap(shown.first { $0.chips.first?.emoji == "🔥" }, "no entry shows 🔥")
        let plate = try XCTUnwrap(chips.shownPlates.first)
        let chip = try XCTUnwrap(chips.chip(at: CGPoint(x: plate.frame.midX, y: plate.frame.midY)),
                                 "a tap on a chip is on none")
        chips.onChipTap?(chip)
        XCTAssertTrue(chats.toggled.isEmpty, "a tap on the chip of a text without its id put ours")
        XCTAssertFalse(popup.isVisible, "a tap on a chip opened the bar")
    }

    // MARK: - Helpers

    /// Amina's key.
    private let aminaKey = String(repeating: "1A5A", count: 16)

    /// A chat with Amina, in a window of the app's scene, with her texts of `entries` one after another: their words,
    /// their reactions and their ids (the msgV3 hash), nil for a text without one; the screen, its chats, and the
    /// messages' ids.
    private func conversation(_ entries: [(words: String, reactions: [[String: Any]], id: String?)]) throws
        -> (ChatPrivateController, PersonRecordingChats, [String]) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("person-chip-tap-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = aminaKey
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let start = Date().timeIntervalSince1970 - 60
        var ids: [String] = []
        for (index, entry) in entries.enumerated() {
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = entry.words
            text.isDelivered = true
            text.msgv3HashHex = entry.id
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = friend.uniqueIdentifier
            message.dateInterval = start + TimeInterval(index)
            message.sortTimestamp = start + TimeInterval(index)
            message.messageText = text
            let json = try JSONSerialization.data(withJSONObject: entry.reactions)
            message.reactionsJSON = String(data: json, encoding: .utf8)
            realmManager.add(message)
            ids.append(message.uniqueIdentifier)
        }
        let realm: RLMRealm = realmManager.realm
        let chats = PersonRecordingChats(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let person = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        // In the app's scene: a window of no scene never shows, and its screens never appear.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: person)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: 30.6)
        return (person, chats, ids)
    }

    private func firstTable(in view: UIView) -> UITableView? {
        for subview in view.subviews {
            if let table = subview as? UITableView ?? firstTable(in: subview) {
                return table
            }
        }
        return nil
    }
}

/// The chats of a test that keep each reaction toggled through them, with the id of its message.
private final class PersonRecordingChats: OCTSubmanagerChatsMock {
    private(set) var toggled: [(messageId: String, emoji: String)] = []

    override func toggleReaction(onMessage message: OCTMessageAbstract!, emoji: String!) {
        toggled.append((message?.uniqueIdentifier ?? "", emoji ?? ""))
    }
}

/**
 KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, 14.12.2026): nothing goes from the chat of a group we left, as on
 Android (HelperGroup.group_takes_our_messages, #1510) and the desktop. Its menu offers no Reply, no Edit and no quick
 reaction, privately neither; a swipe and the other ways of Reply and Edit start nothing; Delete takes ours from this
 phone alone (Delete for me), in the menu, the Select bar, the old menu and an album; a Save of an edit begun before the
 leave sends nothing. Before, iOS offered them there: a reply opened with no field to write it in, and an edit or a
 retraction went nowhere.
 */
final class GroupLeftChatTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private let bilalKey = String(repeating: "c4", count: 32)

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false, completion: nil)
        screen?.reactionPopup.dismiss(animated: false)
        closeGroupScreen()
        super.tearDown()
    }

    func testAGroupWeLeftOffersNoReplyAndNoEdit() throws {
        let (chat, groups, _) = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let reply = String(localized: "chat_reply_action")
        let edit = String(localized: "chat_edit_action")
        func offered(_ text: String) throws -> [String] {
            return try menu(on: text, in: screen).map { $0.title }.filter { $0 == reply || $0 == edit }
        }
        XCTAssertEqual(try offered("See you at six"), [reply, edit])
        XCTAssertEqual(try offered("Fine by me"), [reply])
        XCTAssertEqual(try offered("Only to you"), [reply], "a private message is answered privately")

        leave(chat, groups)
        XCTAssertEqual(try offered("See you at six"), [], "Reply or Edit of ours in a group we left")
        XCTAssertEqual(try offered("Fine by me"), [], "Reply in a group we left")
        XCTAssertEqual(try offered("Only to you"), [], "a private answer from a group we left")
        XCTAssertTrue(try menu(on: "See you at six", in: screen).contains { $0.title == String(localized: "chat_copy_text_action") })

        // A swipe, and Reply and Edit asked any other way, start nothing.
        let theirs = try shownCell(of: "Fine by me", in: screen)
        XCTAssertFalse(screen.chatCellCanReply(theirs), "a swipe answers in a group we left")
        screen.chatMovableDateCellReplyPressed(theirs)
        XCTAssertNil(screen.replyController.pendingMeta, "a reply began in a group we left")
        screen.chatMovableDateCellEditPressed(try shownCell(of: "See you at six", in: screen))
        XCTAssertFalse(screen.messageEditor.isEditing, "an edit began in a group we left")
    }

    func testDeleteInAGroupWeLeftTakesOursFromThisPhoneAlone() throws {
        let (chat, groups, _) = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let mine = try XCTUnwrap(message("See you at six", in: screen).uniqueIdentifier)
        let theirs = try XCTUnwrap(message("Fine by me", in: screen).uniqueIdentifier)
        leave(chat, groups)

        try XCTUnwrap(try menu(on: "See you at six", in: screen).first { $0.destructive }).handler()
        let sheet = try presentedSheet()
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" }, [String(localized: "delete_for_me"), String(localized: "alert_cancel")])
        try tap(String(localized: "delete_for_me"), on: sheet)
        closeSheet()
        XCTAssertEqual(groups.deletedHere, [mine])

        // Someone else's goes from this phone, as before.
        try XCTUnwrap(try menu(on: "Fine by me", in: screen).first { $0.destructive }).handler()
        let other = try presentedSheet()
        XCTAssertEqual(other.actions.map { $0.title ?? "" }, [String(localized: "delete_single_message"), String(localized: "alert_cancel")])
        try tap(String(localized: "delete_single_message"), on: other)
        closeSheet()
        XCTAssertEqual(groups.deletedHere, [mine, theirs])
        XCTAssertEqual(groups.deletedForEveryone, [], "a retraction from a group we left")
    }

    /// The Select bar and the old menu of the cell take ours from this phone as well.
    func testTheSelectBarAndTheOldMenuTakeOursFromThisPhoneInAGroupWeLeft() throws {
        let (chat, groups, realmManager) = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        let mine = try XCTUnwrap(message("See you at six", in: screen).uniqueIdentifier)
        leave(chat, groups)

        try XCTUnwrap(try menu(on: "See you at six", in: screen).first { $0.title == String(localized: "chat_select_action") }).handler()
        XCTAssertTrue(screen.tableView.isEditing, "Select did not start")
        screen.editMessagesDeleteButtonPressed()
        XCTAssertEqual(groups.deletedHere, [mine])

        let other = try store("Back at seven", at: lastRead - 5, in: chat, realmManager, messageId: 43)
        settle(for: 0.6)
        screen.chatMovableDateCellDeletePressed(try shownCell(of: "Back at seven", in: screen))
        XCTAssertEqual(groups.deletedHere, [mine, try XCTUnwrap(other.uniqueIdentifier)])
        XCTAssertEqual(groups.deletedForEveryone, [], "a retraction from a group we left")
    }

    /// An album of ours in a group we left: Delete for me alone.
    func testDeleteOfAnAlbumOfOursInAGroupWeLeftIsDeleteForMe() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
        for (index, id) in plan.itemIds.enumerated() {
            try storePicture(of: nil, at: lastRead - 40 + TimeInterval(index), in: chat, realmManager, id: id, peer: 0)
        }
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        func albumDeleteTitles() throws -> [String] {
            let table = try XCTUnwrap(screen.tableView)
            let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
                screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
            }, "the feed has no album")
            let indexPath = IndexPath(row: row, section: 0)
            let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatAlbumCell)
            let anchor = screen.messageEntry(atDisplayIndex: row).message
            try XCTUnwrap(screen.groupContextActions(for: cell, message: anchor, indexPath: indexPath).first { $0.destructive }).handler()
            let sheet = try presentedSheet()
            defer {
                closeSheet()
            }
            return sheet.actions.map { $0.title ?? "" }
        }
        XCTAssertEqual(try albumDeleteTitles(), [String(localized: "delete_for_everyone"), String(localized: "delete_for_me"),
                                                String(localized: "alert_cancel")])
        leave(chat, groups)
        XCTAssertEqual(try albumDeleteTitles(), [String(localized: "delete_for_me"), String(localized: "alert_cancel")])
    }

    /// An edit begun before the leave, the screen not yet told: its Save sends nothing, and a caption saved empty is not
    /// retracted for everyone.
    func testASaveOfAnEditBegunBeforeTheLeaveSendsNothing() throws {
        let (chat, groups, _) = try openGroup()
        let screen = try XCTUnwrap(self.screen)
        try XCTUnwrap(try menu(on: "See you at six", in: screen).first { $0.title == String(localized: "chat_edit_action") }).handler()
        XCTAssertTrue(screen.messageEditor.isEditing)
        groups.leftChats.insert(chat.uniqueIdentifier)
        screen.chatInputView.text = "See you at seven"
        screen.chatInputView.delegate?.chatInputViewSendButtonPressed(screen.chatInputView)
        XCTAssertEqual(groups.editedMessages.count, 0, "an edit went to a group we left")
    }

    func testACaptionSavedEmptyAfterTheLeaveIsNotRetractedForEveryone() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        try store("At the river", at: lastRead - 39, in: chat, realmManager, messageId: 51)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        let indexPath = IndexPath(row: try row(of: photo, in: screen).display, section: 0)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatMovableDateCell)
        let edit = try XCTUnwrap(screen.groupContextActions(for: cell, message: photo, indexPath: indexPath)
            .first { $0.title == String(localized: "chat_edit_action") }, "no Edit of the caption")
        edit.handler()
        XCTAssertTrue(screen.messageEditor.isEditing)
        groups.leftChats.insert(chat.uniqueIdentifier)
        screen.chatInputView.text = ""
        screen.chatInputView.delegate?.chatInputViewSendButtonPressed(screen.chatInputView)
        XCTAssertEqual(groups.deletedForEveryone, [], "a caption was retracted from a group we left")
        XCTAssertEqual(groups.editedMessages.count, 0)
    }

    // MARK: - Helpers

    /// A group with a text of ours, a member's and the member's private message, its screen open.
    private func openGroup() throws -> (OCTChat, OCTSubmanagerGroupsMock, OCTRealmManager) {
        let (chat, realmManager) = try group()
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = 7
        peer.peerName = "Bilal"
        peer.peerPublicKeyHex = bilalKey
        realmManager.add(peer)
        try store("See you at six", at: lastRead - 30, in: chat, realmManager, messageId: 41)
        try store("Fine by me", at: lastRead - 20, in: chat, realmManager, peer: 7, messageId: 42)
        let secret = try store("Only to you", at: lastRead - 10, in: chat, realmManager, peer: 7)
        try inOneWrite(realmManager) {
            secret.groupPrivateMessage = true
            secret.groupPrivatePeerId = 7
            secret.groupPrivatePeerPubkey = bilalKey
        }
        let groups = OCTSubmanagerGroupsMock()
        _ = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        return (chat, groups, realmManager)
    }

    /// We leave the group keeping its history, and the screen hears it.
    private func leave(_ chat: OCTChat, _ groups: OCTSubmanagerGroupsMock) {
        groups.leftChats.insert(chat.uniqueIdentifier)
        screen?.refreshGroupAir(animated: false)
    }

    /// The sheet Delete presented, once UIKit shows it.
    private func presentedSheet(file: StaticString = #filePath, line: UInt = #line) throws -> UIAlertController {
        waitOnTheState("Delete asks", within: 5, { self.window?.rootViewController?.presentedViewController is UIAlertController },
                       file: file, line: line)
        return try XCTUnwrap(window?.rootViewController?.presentedViewController as? UIAlertController, "Delete did not ask",
                             file: file, line: line)
    }

    /// The sheet taken away, and gone, before the next one is asked for.
    private func closeSheet() {
        window?.rootViewController?.dismiss(animated: false, completion: nil)
        waitOnTheState("the sheet gone", within: 5) { self.window?.rootViewController?.presentedViewController == nil }
    }

    private func message(_ text: String, in screen: ChatGroupController) throws -> OCTMessageAbstract {
        let table = try XCTUnwrap(screen.tableView)
        for row in 0..<table.numberOfRows(inSection: 0) {
            let message = screen.messageEntry(atDisplayIndex: row).message
            if MessageReplyHelper.plainBody(for: message) == text {
                return message
            }
        }
        throw XCTSkip("the feed has no entry \(text)")
    }

    private func shownCell(of text: String, in screen: ChatGroupController) throws -> ChatMovableDateCell {
        let table = try XCTUnwrap(screen.tableView)
        let indexPath = IndexPath(row: try row(of: try message(text, in: screen), in: screen).display, section: 0)
        table.scrollToRow(at: indexPath, at: .middle, animated: false)
        table.layoutIfNeeded()
        return try XCTUnwrap(table.cellForRow(at: indexPath) as? ChatMovableDateCell, "the entry is not on the screen")
    }

    /// The menu of the entry with `text`, on the cell the table shows (Select picks that one).
    private func menu(on text: String, in screen: ChatGroupController) throws -> [ChatContextMenuAction] {
        let cell = try shownCell(of: text, in: screen)
        let indexPath = try XCTUnwrap(screen.tableView.indexPath(for: cell))
        return screen.groupContextActions(for: cell, message: try message(text, in: screen), indexPath: indexPath)
    }

    private func tap(_ title: String, on sheet: UIAlertController) throws {
        let action = try XCTUnwrap(sheet.actions.first { $0.title == title }, "no \(title)")
        let block = try XCTUnwrap(action.value(forKey: "handler") as AnyObject?, "\(title) does nothing")
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(action)
    }
}

/// Your name in a group as toxcore gives it, counted each time it is asked.
private final class NameAskingGroups: OCTSubmanagerGroupsMock {
    var asked = 0

    override func groupSelfPeerName(for chat: OCTChat!) throws -> String {
        asked += 1
        return try super.groupSelfPeerName(for: chat)
    }
}

/**
 KHANDAQ (task 48, 24.12.2026): a member's text that names you by your name in the group is one for you by the name the
 screen read with the members, or took from your rename since: a row asks toxcore for nothing while it is drawn. A row
 asked toxcore for your name each time the members had no row of yours, as in a group we left, and toxcore answers on
 the queue where it works.
 */
final class GroupMentionOfYourNameTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private let bilalKey = String(repeating: "c4", count: 32)
    /// The key a mention names: not yours, which the screen does not know here, so the name tells whom it is for.
    private let mentionedKey = String(repeating: "D5", count: 32)
    /// KHANDAQ (GRP-08 on iOS): your key in the group now, and one you had there before a rejoin.
    private let yourKey = String(repeating: "A9", count: 32)
    private let yourEarlierKey = String(repeating: "E8", count: 32)
    /// KHANDAQ (GRP-38): the key of the member who writes to you in the tests of a mention whose block did not come.
    private let linaKey = String(repeating: "6B", count: 32)

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testARowAsksToxcoreForNoNameOfYours() throws {
        let (chat, realmManager) = try group()
        try addBilal(to: chat, realmManager)
        try store(mention(of: "Amina") + "@Amina see you at six", at: lastRead - 20, in: chat, realmManager, peer: 7,
                  messageId: 42)
        let groups = NameAskingGroups()
        groups.selfName = "Amina"
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        // A group we left: the members have no row of yours, and the screen reads your name from toxcore with them.
        groups.leftChats.insert(chat.uniqueIdentifier)
        screen.refreshGroupAir(animated: false)
        groups.asked = 0

        try XCTUnwrap(screen.tableView).reloadData()
        let cell = try shownCell(of: "@Amina see you at six", in: screen)

        XCTAssertEqual(cell.accessibilityHint, String(localized: "air_group_mentions_you"))
        XCTAssertEqual(groups.asked, 0, "a row asked toxcore for your name in the group")
    }

    func testAMentionOfYourNewNameIsYoursOnceYouRenameYourself() throws {
        let (chat, realmManager) = try group()
        try addBilal(to: chat, realmManager)
        try store(mention(of: "Zara") + "@Zara see you at six", at: lastRead - 20, in: chat, realmManager, peer: 7,
                  messageId: 42)
        let groups = OCTSubmanagerGroupsMock()
        groups.selfName = "Amina"
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        XCTAssertNil(try shownCell(of: "@Zara see you at six", in: screen).accessibilityHint,
                     "a mention of another name is yours")

        // No row of yours among the members: nothing reads them again after the rename.
        try groups.setGroupSelfPeerName("Zara", for: chat)

        let mentionsYou = String(localized: "air_group_mentions_you")
        waitOnTheState("a mention of your new name is not yours", within: 3) {
            (try? self.shownCell(of: "@Zara see you at six", in: screen))?.accessibilityHint == mentionsYou
        }
    }

    /// KHANDAQ (GRP-08 on iOS, docs/DESIGN-group-mentions-hidden.md section 1): a member's text whose block lists a
    /// key you had in the group before a rejoin is one for you, by whatever handle, as the chat list counts it; a key
    /// never yours is nobody's.
    func testAMentionOfAKeyYouHadBeforeARejoinIsYours() throws {
        let (chat, realmManager) = try group()
        try addBilal(to: chat, realmManager)
        try addYou(to: chat, realmManager)
        try store(mention(of: "Someone", key: yourEarlierKey) + "@Someone see you at six", at: lastRead - 20, in: chat,
                  realmManager, peer: 7, messageId: 42)
        try store(mention(of: "Someone") + "@Someone see you at seven", at: lastRead - 10, in: chat, realmManager,
                  peer: 7, messageId: 43)
        let groups = OCTSubmanagerGroupsMock()
        groups.selfName = "Amina"
        groups.selfPublicKey = yourKey
        groups.earlierSelfPublicKeys = [yourEarlierKey]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)

        XCTAssertEqual(try shownCell(of: "@Someone see you at six", in: screen).accessibilityHint,
                       String(localized: "air_group_mentions_you"), "a mention of a key you had is not yours")
        XCTAssertNil(try shownCell(of: "@Someone see you at seven", in: screen).accessibilityHint,
                     "a mention of a key never yours is yours")
    }

    /// The keys you had are read with the members: once a reading of them gives one, the rows on the screen tell its
    /// mention as yours, drawn again as when your key or name comes after them.
    func testTheRowsTellAMentionOfAKeyYouHadOnceTheMembersAreReadWithIt() throws {
        let (chat, realmManager) = try group()
        try addBilal(to: chat, realmManager)
        try addYou(to: chat, realmManager)
        try store(mention(of: "Someone", key: yourEarlierKey) + "@Someone see you at six", at: lastRead - 20, in: chat,
                  realmManager, peer: 7, messageId: 42)
        let groups = OCTSubmanagerGroupsMock()
        groups.selfName = "Amina"
        groups.selfPublicKey = yourKey
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        XCTAssertNil(try shownCell(of: "@Someone see you at six", in: screen).accessibilityHint,
                     "a mention of a key the screen has not read as yours is yours")

        groups.earlierSelfPublicKeys = [yourEarlierKey]
        screen.refreshGroupAir(animated: false)

        let mentionsYou = String(localized: "air_group_mentions_you")
        waitOnTheState("a mention of a key you had is not yours once the members are read", within: 3) {
            (try? self.shownCell(of: "@Someone see you at six", in: screen))?.accessibilityHint == mentionsYou
        }
    }

    /// KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1): a member's text whose block did not come is
    /// yours by a whole "@" token of its own words that is a handle of yours, as a notification tells it; your name
    /// without an "@" is not.
    func testATextWhoseBlockDidNotComeIsYoursByYourHandleInItsWords() throws {
        let (chat, realmManager) = try group()
        try addMember(named: "Lina", key: linaKey, peerId: 7, to: chat, realmManager)
        try addMember(named: "Karim", key: yourKey, peerId: Int32(bitPattern: OCTSubmanagerGroupsMock.selfPeerId),
                      to: chat, realmManager)
        try store("@Karim see you at six", at: lastRead - 20, in: chat, realmManager, peer: 7, messageId: 42)
        try store("Karim, see you at seven", at: lastRead - 10, in: chat, realmManager, peer: 7, messageId: 43)
        let groups = OCTSubmanagerGroupsMock()
        groups.selfName = "Karim"
        groups.selfPublicKey = yourKey
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)

        XCTAssertEqual(try shownCell(of: "@Karim see you at six", in: screen).accessibilityHint,
                       String(localized: "air_group_mentions_you"), "a mention of you in the words alone is not yours")
        XCTAssertNil(try shownCell(of: "Karim, see you at seven", in: screen).accessibilityHint,
                     "your name without an @ is a mention of you")
    }

    /// Your key in the block of a member's text with the handle of another names nobody: the block says whom it names.
    func testYourKeyWithTheHandleOfAnotherIsNotYours() throws {
        let (chat, realmManager) = try group()
        try addMember(named: "Lina", key: linaKey, peerId: 7, to: chat, realmManager)
        try addMember(named: "Karim", key: yourKey, peerId: Int32(bitPattern: OCTSubmanagerGroupsMock.selfPeerId),
                      to: chat, realmManager)
        try store(mention(of: "Lina", key: yourKey) + "@Lina see you at six", at: lastRead - 20, in: chat, realmManager,
                  peer: 7, messageId: 42)
        let groups = OCTSubmanagerGroupsMock()
        groups.selfName = "Karim"
        groups.selfPublicKey = yourKey
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)

        XCTAssertNil(try shownCell(of: "@Lina see you at six", in: screen).accessibilityHint,
                     "your key with the handle of another is yours")
    }

    // MARK: - Helpers

    private func addBilal(to chat: OCTChat, _ realmManager: OCTRealmManager) throws {
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = 7
        peer.peerName = "Bilal"
        peer.peerPublicKeyHex = bilalKey
        realmManager.add(peer)
    }

    /// Your row among the members, under your key in the group now.
    private func addYou(to chat: OCTChat, _ realmManager: OCTRealmManager) throws {
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = Int32(bitPattern: OCTSubmanagerGroupsMock.selfPeerId)
        peer.peerName = "Amina"
        peer.peerPublicKeyHex = yourKey
        realmManager.add(peer)
    }

    /// A row among the members of the group, as objcTox keeps one.
    private func addMember(named name: String, key: String, peerId: Int32, to chat: OCTChat,
                           _ realmManager: OCTRealmManager) throws {
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key
        realmManager.add(peer)
    }

    /// The block of a mention of `handle`, as the field writes it, for `key` (the key of the tests by default).
    private func mention(of handle: String, key: String? = nil) -> String {
        var entry = GroupMentionHelper.MentionEntry()
        entry.pubkey = key ?? mentionedKey
        entry.handle = handle
        return GroupMentionHelper.block(for: [entry])
    }

    /// The cell the table shows for the entry with `words`, drawn now.
    private func shownCell(of words: String, in screen: ChatGroupController) throws -> UITableViewCell {
        let table = try XCTUnwrap(screen.tableView)
        let display = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: $0).message) == words
        }, "the feed has no entry \(words)")
        let indexPath = IndexPath(row: display, section: 0)
        table.scrollToRow(at: indexPath, at: .middle, animated: false)
        table.layoutIfNeeded()
        return try XCTUnwrap(table.cellForRow(at: indexPath), "the entry is not on the screen")
    }
}

/**
 KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): Reply on a private entry of a group's feed would
 quote the private words to every member, so it opens the private conversation with the other one of the two and
 quotes nothing into the group; once that member is gone from the group, a private entry has no Reply.
 */
final class GroupPrivateReplyTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private let boris = String(repeating: "c4", count: 32)

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testReplyOnAPrivateEntryOpensThePrivateConversationWithTheOtherMember() throws {
        let (chat, realmManager) = try group()
        try addMember(peerId: 7, key: boris, name: "Борис", to: chat, realmManager)
        try store("Всем привет", at: lastRead - 20, in: chat, realmManager, peer: 7, messageId: 42)
        try storePrivate("Только тебе", from: 7, key: boris, in: chat, realmManager)
        let screen = openOutOfWindow(chat, realmManager)

        XCTAssertNotNil(try replyAction(on: "Всем привет", in: screen), "no Reply on a message to the group")
        let reply = try XCTUnwrap(try replyAction(on: "Только тебе", in: screen), "no Reply on a private entry")
        reply.handler()

        let conversation = try XCTUnwrap(screen.navigationController?.topViewController as? GroupPeerPrivateController,
                                         "Reply did not open the private conversation")
        XCTAssertEqual(conversation.peer.peerPublicKeyHex, boris)
        XCTAssertTrue(conversation.focusesFieldOnAppear, "the field of the private conversation is not made ready")
        XCTAssertNil(screen.replyController.pendingMeta, "the private words were quoted into the group")
    }

    func testAPrivateEntryHasNoReplyOnceTheOtherMemberIsGone() throws {
        let (chat, realmManager) = try group()
        try storePrivate("Только тебе", from: 7, key: boris, in: chat, realmManager)
        let screen = openOutOfWindow(chat, realmManager)

        XCTAssertNil(try replyAction(on: "Только тебе", in: screen), "Reply on a private entry of a member who left")
    }

    /// The group's screen in a navigation stack that is in no window: it loads its feed, and the screen Reply pushes
    /// neither slides in nor appears, so nothing of either runs on once the test has let their submanagers go.
    private func openOutOfWindow(_ chat: OCTChat, _ realmManager: OCTRealmManager) -> ChatGroupController {
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietGroupScreenDelegate()
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        let navigation = UINavigationController(rootViewController: screen)
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        // The stack first, so it goes before the submanagers its screens hold weakly.
        kept += [navigation, groups, objects, friends, chats, user, delegate]
        self.screen = screen
        return screen
    }

    /// A member of the group as objcTox keeps them.
    private func addMember(peerId: Int32, key: String, name: String, to chat: OCTChat, _ realmManager: OCTRealmManager) throws {
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key
        realmManager.add(peer)
    }

    /// A private message the member with `key` sent us in the group; the row keeps their key in lower case, as
    /// objcTox stores it.
    private func storePrivate(_ text: String, from peerId: Int32, key: String, in chat: OCTChat, _ realmManager: OCTRealmManager) throws {
        let message = try store(text, at: lastRead - 10, in: chat, realmManager, peer: peerId)
        try inOneWrite(realmManager) {
            message.groupPrivateMessage = true
            message.groupPrivatePeerId = peerId
            message.groupPrivatePeerPubkey = key
        }
    }

    /// Reply in the menu of the entry with `text`; nil when its menu has none.
    private func replyAction(on text: String, in screen: ChatGroupController) throws -> ChatContextMenuAction? {
        let table = try XCTUnwrap(screen.tableView)
        for row in 0..<table.numberOfRows(inSection: 0) {
            let message = screen.messageEntry(atDisplayIndex: row).message
            guard MessageReplyHelper.plainBody(for: message) == text else {
                continue
            }
            let indexPath = IndexPath(row: row, section: 0)
            let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatMovableDateCell, "row \(row) is no message")
            return screen.groupContextActions(for: cell, message: message, indexPath: indexPath)
                .first { $0.title == String(localized: "chat_reply_action") }
        }
        XCTFail("the feed has no entry \(text)")
        return nil
    }
}

/**
 KHANDAQ (29.11.2026): a private message we wrote to one member of a group showed two checks, "delivered", the moment
 toxcore took it, in the group's feed and in the chat list, though nothing had confirmed it, and so did every text of ours
 to the group. Nothing can confirm a private message: toxcore gives it no ID and no client answers one. A text to the
 group has a receipt, 0x04 of the history sync, by the group's message ID, which every client sends to its author; iOS
 never counted one (it looked for the text in the default Realm). Our text has one check until a member's receipt and
 two after it, as on Android; a private message has one check, as in the conversation with the member
 (GroupPeerPrivateController) and on Android. Every build before this one kept each of them delivered; such a row has
 one check too.
 */
final class GroupOwnTextMarkTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private let boris = String(repeating: "c4", count: 32)
    private let carol = String(repeating: "d5", count: 32)

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    /// Our text to the group as objcTox keeps one that left (delivered): one check, and two once a member's receipt
    /// for its ID came.
    func testOurTextToTheGroupHasOneCheckUntilAMemberConfirmsIt() throws {
        let (chat, realmManager) = try group()
        let text = try store("To everyone", at: lastRead - 20, in: chat, realmManager, messageId: 42)
        let screen = try open(chat, realmManager)

        XCTAssertEqual(try mark(of: "To everyone", in: screen), .sent, "a text nobody confirmed is drawn as delivered")

        realmManager.recordGroupSyncConfirmation(forOutgoingTextMessageId: 42, ackerPubkeyHex: boris, in: chat)
        XCTAssertEqual(text.messageText?.groupSyncConfirmations, 1, "the receipt was not counted on the text")
        XCTAssertEqual(try mark(of: "To everyone", in: screen), .delivered, "a confirmed text is drawn as sent")
    }

    /// A receipt counts on our own text with its ID, once for each member who sent one, and on nobody else's text. The
    /// ID is any of 32 bits, as toxcore draws it; the row keeps one with the top bit set as a negative int.
    func testAReceiptCountsOnOurTextWithItsIdOncePerMember() throws {
        let (chat, realmManager) = try group()
        let ours = try store("To everyone", at: lastRead - 20, in: chat, realmManager, messageId: 42)
        let theirs = try store("Same ID, another author", at: lastRead - 10, in: chat, realmManager, peer: 7, messageId: 42)
        let topBit = try store("A high ID", at: lastRead - 5, in: chat, realmManager, messageId: OCTToxMessageId(bitPattern: 0x9000_0001))

        realmManager.recordGroupSyncConfirmation(forOutgoingTextMessageId: 42, ackerPubkeyHex: boris, in: chat)
        realmManager.recordGroupSyncConfirmation(forOutgoingTextMessageId: 42, ackerPubkeyHex: boris.uppercased(), in: chat)
        realmManager.recordGroupSyncConfirmation(forOutgoingTextMessageId: 42, ackerPubkeyHex: carol, in: chat)
        realmManager.recordGroupSyncConfirmation(forOutgoingTextMessageId: 43, ackerPubkeyHex: carol, in: chat)
        realmManager.recordGroupSyncConfirmation(forOutgoingTextMessageId: 0x9000_0001, ackerPubkeyHex: carol, in: chat)

        XCTAssertEqual(ours.messageText?.groupSyncConfirmations, 2, "two members confirmed our text")
        XCTAssertEqual(theirs.messageText?.groupSyncConfirmations, 0, "a receipt counted on a member's text")
        XCTAssertEqual(topBit.messageText?.groupSyncConfirmations, 1, "a receipt missed the text whose ID has the top bit")
    }

    /// The chat list shows the mark of the feed for our text as the group's last message.
    func testTheChatListMarksOurTextToTheGroupWithOneCheckUntilAMemberConfirmsIt() throws {
        let (chat, realmManager) = try group()
        let filter = AirFilter.current
        AirFilter.current = .all
        defer {
            AirFilter.current = filter
        }
        let realm: RLMRealm = realmManager.realm
        let text = try store("To everyone", at: lastRead - 20, in: chat, realmManager, messageId: 42)
        try inOneWrite(realmManager) {
            chat.lastMessage = text
        }

        XCTAssertEqual(try lastDelivery(of: chat, realm: realm), .sent, "a text nobody confirmed")
        realmManager.recordGroupSyncConfirmation(forOutgoingTextMessageId: 42, ackerPubkeyHex: boris, in: chat)
        XCTAssertEqual(try lastDelivery(of: chat, realm: realm), .delivered, "a text a member confirmed")
    }

    /// A private message objcTox kept as it keeps one toxcore took has one check in the feed.
    func testAPrivateMessageWeSentHasOneCheckInTheFeed() throws {
        let (chat, realmManager) = try group()
        _ = realmManager.addGroupPrivateMessage(withText: "Only for you", type: .normal, chat: chat, peerId: 7, peerName: nil,
                                                counterpartyId: 7, counterpartyPubkey: boris, messageId: 0, isOutgoing: true)
        let screen = try open(chat, realmManager)

        XCTAssertEqual(try mark(of: "Only for you", in: screen), .sent, "a private message nobody confirmed is drawn as delivered")
    }

    /// A private message of ours as the builds before this one kept it, delivered when toxcore took it: one check too.
    func testAPrivateMessageAnOlderBuildKeptAsDeliveredHasOneCheck() throws {
        let (chat, realmManager) = try group()
        try storeOwnPrivate("Kept as delivered", to: 7, key: boris, in: chat, realmManager)
        let screen = try open(chat, realmManager)

        XCTAssertEqual(try mark(of: "Kept as delivered", in: screen), .sent, "the delivered state an older build stored is drawn")
    }

    /// The chat list shows the mark of the feed when a private message of ours is the group's last message, as it is
    /// once the messages after it are removed: one check, for a new row and for a row an older build kept.
    func testTheChatListMarksAPrivateMessageWeSentWithOneCheck() throws {
        let (chat, realmManager) = try group()
        let filter = AirFilter.current
        AirFilter.current = .all
        defer {
            AirFilter.current = filter
        }
        let realm: RLMRealm = realmManager.realm

        _ = realmManager.addGroupPrivateMessage(withText: "Only for you", type: .normal, chat: chat, peerId: 7, peerName: nil,
                                                counterpartyId: 7, counterpartyPubkey: boris, messageId: 0, isOutgoing: true)
        try removeEverythingAfterTheLastPrivateMessage(in: chat, realmManager)
        XCTAssertEqual(MessageReplyHelper.plainBody(for: try XCTUnwrap(chat.lastMessage)), "Only for you")
        XCTAssertEqual(try lastDelivery(of: chat, realm: realm), .sent, "a new private message")

        try storeOwnPrivate("Kept as delivered", to: 7, key: boris, in: chat, realmManager)
        try removeEverythingAfterTheLastPrivateMessage(in: chat, realmManager)
        XCTAssertEqual(MessageReplyHelper.plainBody(for: try XCTUnwrap(chat.lastMessage)), "Kept as delivered")
        XCTAssertEqual(try lastDelivery(of: chat, realm: realm), .sent, "a private message an older build kept as delivered")
    }

    // MARK: - Helpers

    /// A private message of ours to the member with `key` as the builds before this one kept it: delivered (store
    /// keeps every text so), our own (no peer), the member's key in lower case, after everything else in the chat.
    private func storeOwnPrivate(_ text: String, to peerId: Int32, key: String, in chat: OCTChat, _ realmManager: OCTRealmManager) throws {
        let message = try store(text, at: lastRead + 10, in: chat, realmManager)
        try inOneWrite(realmManager) {
            message.groupPrivateMessage = true
            message.groupPrivatePeerId = peerId
            message.groupPrivatePeerPubkey = key
        }
    }

    /// A text to the group after the newest private message, removed again: the chat takes the private message as
    /// its last one, as it does when a member deletes the messages that came after it.
    private func removeEverythingAfterTheLastPrivateMessage(in chat: OCTChat, _ realmManager: OCTRealmManager) throws {
        let later = try store("To everyone", at: lastRead + 20, in: chat, realmManager, messageId: 42)
        try inOneWrite(realmManager) {
            chat.lastMessage = later
        }
        realmManager.removeMessages([later])
    }

    /// The mark in front of the preview of the group's row in the chat list.
    private func lastDelivery(of chat: OCTChat, realm: RLMRealm) throws -> AirDelivery? {
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(),
                                     tableView: UITableView(),
                                     submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                     submanagerGroups: OCTSubmanagerGroupsMock(),
                                     submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                     submanagerFriends: OCTSubmanagerFriendsMock())
        kept.append(list)
        for (section, content) in list.snapshot.sections.enumerated() {
            for row in content.items.indices {
                if let entry = list.snapshot.entry(at: IndexPath(row: row, section: section)), entry.id == chat.uniqueIdentifier {
                    return entry.lastDelivery
                }
            }
        }
        XCTFail("the chat list has no row of the group")
        return nil
    }

    /// The mark after the entry with `text` on the screen, once the feed has heard from its messages: a row drawn off
    /// screen keeps the mark it had until it is in the window, where a new one fades in.
    private func mark(of text: String, in screen: ChatGroupController) throws -> AirEntryStatus? {
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        table.layoutIfNeeded()
        for row in 0..<table.numberOfRows(inSection: 0) where MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: row).message) == text {
            let cell = try XCTUnwrap(table.cellForRow(at: IndexPath(row: row, section: 0)) as? AirEntryTextCell,
                                     "the entry \(text) is not on the screen as a text")
            XCTAssertFalse(cell.mark.isHidden, "the entry \(text) has no mark")
            return cell.mark.status
        }
        XCTFail("the feed has no entry \(text)")
        return nil
    }
}

/**
 KHANDAQ (28.11.2026, the tap on a quote): the tap on the quote over a member's reply to your own message found nothing
 in a group. The member names you by your key in the group, iOS skipped every message of yours and looked a member up
 as a friend. The tap now brings the message to the middle of the feed, loading it when it is further back, and makes
 it glow; a quote of a message the group does not hold says so, above the field. Your replies name you by that key.
 */
final class GroupReplyTargetTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private let question = "Who brings the projector?"

    override func tearDown() {
        UIView.setAnimationsEnabled(true)
        closeGroupScreen()
        super.tearDown()
    }

    func testTheQuoteOfAMembersReplyToYourMessageBringsItUpAndItGlows() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 7_200
        var ours: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            ours = try store(question, at: asked, in: chat, realmManager, messageId: 41)
            for line in 1...60 {
                try store("Line \(line)", at: asked + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            // The member's phone dated your message 0.4 s later and named you by your key in the group.
            try store(MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "I do"),
                      at: lastRead - 10, in: chat, realmManager, peer: 7)
        }
        let target = try XCTUnwrap(ours)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 50, "the first portion of the feed reaches your message")

        // The glow stands still without animations, so it is there whenever the main loop comes to it.
        UIView.setAnimationsEnabled(false)
        try tapQuote(over: "I do", in: screen)
        settle(for: 0.3)

        XCTAssertEqual(table.numberOfRows(inSection: 0), 62, "the feed is not loaded back to your message")
        let row = IndexPath(row: 61, section: 0)
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: row.row).message.uniqueIdentifier, target.uniqueIdentifier)
        XCTAssertTrue(table.indexPathsForVisibleRows?.contains(row) ?? false, "your message is not brought up")
        let cell = try XCTUnwrap(table.cellForRow(at: row))
        XCTAssertTrue(AirBubbleLight.glows(on: cell), "your message does not light up")
        XCTAssertNil(descendant(of: screen.view, identifier: "air.toast"), "the hint came though the message is there")
    }

    /// The tap on a quote right after the group opened, before its list was first heard, stays at the quoted message
    /// when the newest message is ours: the first notification of the list took that one for a message just sent and
    /// brought the log back down to it (inbox #118, 04.12.2026).
    func testAQuoteTappedAsTheGroupOpensStaysAtItsMessageWhenTheNewestIsOurs() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 7_200
        var ours: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            ours = try store(question, at: asked, in: chat, realmManager, messageId: 41)
            for line in 1...60 {
                try store("Line \(line)", at: asked + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            try store(MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "I do"),
                      at: lastRead - 10, in: chat, realmManager, peer: 7)
            try store("Thanks, see you there", at: lastRead - 5, in: chat, realmManager, messageId: 42)
        }
        let target = try XCTUnwrap(ours)
        let screen = try open(chat, realmManager)
        let table = try XCTUnwrap(screen.tableView)
        try tapQuote(over: "I do", in: screen)

        waitOnTheState("the list was never heard") { screen.logApplications > 0 }
        settle(for: 1.0)
        // Newest first: ours at row 0, the reply at row 1, the lines at rows 2 to 61, your question at row 62.
        let row = IndexPath(row: 62, section: 0)
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: row.row).message.uniqueIdentifier, target.uniqueIdentifier)
        XCTAssertTrue(table.indexPathsForVisibleRows?.contains(row) ?? false,
                      "the log left the quoted message for our newest one")
    }

    func testTheQuoteOfAMessageTheGroupDoesNotHoldSaysSoAboveTheField() throws {
        let (chat, realmManager) = try group()
        try store(question, at: lastRead - 7_200, in: chat, realmManager, messageId: 41)
        // A quote of a message from a month before, which this phone never got.
        try store(MessageReplyHelper.encode(quote(of: "The hall is booked", at: lastRead - 30 * 86_400), bodyText: "Thanks"),
                  at: lastRead - 10, in: chat, realmManager, peer: 7)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        try tapQuote(over: "Thanks", in: screen)

        let toast = try XCTUnwrap(descendant(of: screen.view, identifier: "air.toast"), "no hint")
        let words = descendants(of: toast).compactMap { ($0 as? UILabel)?.text }
        XCTAssertEqual(words, [String(localized: "chat_reply_target_missing")])
        screen.view.layoutIfNeeded()
        let field = try XCTUnwrap(screen.groupToastAnchor)
        XCTAssertLessThanOrEqual(toast.convert(toast.bounds, to: screen.view).maxY, field.convert(field.bounds, to: screen.view).minY,
                                 "the hint covers the field")
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertFalse(table.visibleCells.contains { AirBubbleLight.glows(on: $0) }, "a message lights up")
    }

    func testYourReplyInTheGroupNamesYouByYourKeyThere() throws {
        let (chat, realmManager) = try group()
        let ours = try store(question, at: lastRead - 7_200, in: chat, realmManager, messageId: 41)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        XCTAssertEqual(screen.ownReplyAuthor.publicKey, OCTManagerMock.demoSelfGroupKey)
        let meta = try XCTUnwrap(ChatReplyController.replyMeta(for: ours, own: screen.ownReplyAuthor, friend: { _ in nil }))
        XCTAssertEqual(meta.senderPubkeyTail, MessageReplyHelper.pubkeyTail(OCTManagerMock.demoSelfGroupKey))
        guard case let .group(ownTail) = screen.replyTargetAuthors else {
            return XCTFail("the group's messages are not read as a group's")
        }
        XCTAssertEqual(ownTail, meta.senderPubkeyTail, "a quote of your reply's message does not name you as you are known")
    }

    /// KHANDAQ (wave 1, 30.11.2026, inbox #89): the quote over a member's reply to your message says "You", not the name
    /// the member's header names you by, over a text and over a file sent as the reply; the quote over a reply to a
    /// member's message keeps the member's name.
    func testTheQuoteOfAMembersReplyToYourMessageSaysYou() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 7_200
        try inOneWrite(realmManager) {
            try store(question, at: asked, in: chat, realmManager, messageId: 41)
            try store("I bring it", at: asked + 60, in: chat, realmManager, peer: 7)
            try store(MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "I do"),
                      at: lastRead - 20, in: chat, realmManager, peer: 7)
            var members = quote(of: "I bring it", at: asked + 60)
            members.senderPubkeyTail = "1A5A1A5A"
            members.senderName = "Amina"
            try store(MessageReplyHelper.encode(members, bodyText: "Thanks"),
                      at: lastRead - 10, in: chat, realmManager, peer: 8)
            // A file the member sent as a reply to your message.
            let folder = FileManager.default.temporaryDirectory
                .appendingPathComponent("group-reply-you-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
            directories.append(folder)
            let path = folder.appendingPathComponent("plan.pdf")
            try Data("plan".utf8).write(to: path)
            let messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            messageFile.fileName = "plan.pdf"
            messageFile.fileType = .ready
            messageFile.fileSize = 4
            messageFile.internalFilePath = path.path
            messageFile.replyHeader = MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "")
            let file = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            file.chatUniqueIdentifier = chat.uniqueIdentifier
            file.dateInterval = lastRead - 30
            file.sortTimestamp = lastRead - 30
            file.groupSenderPeerId = 7
            file.messageFile = messageFile
            let realm: RLMRealm = realmManager.realm
            realm.add(file)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        XCTAssertEqual(try quoteName(over: "I do", in: screen), String(localized: "chat_reply_self_name"))
        XCTAssertEqual(try quoteName(over: "Thanks", in: screen), "Amina")
        XCTAssertEqual(try quoteName(over: "plan.pdf", in: screen), String(localized: "chat_reply_self_name"))
    }

    /// KHANDAQ (01.12.2026, review of #467): a reply to a relayed row that claims you, which nobody confirmed, carries
    /// the tail of your key and "Unknown" (ChatReplyController.replyMeta); this device dropped the row itself
    /// (objcTox keeps no relayed row with your key). Its quote says "Unknown", not "You": you never wrote it, even when
    /// it is dated as a message of yours, or quotes a member's words. Your question quoted by its words is still "You".
    func testTheQuoteOfARowThatOnlyClaimsYouIsNotYou() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 7_200
        let unknown = String(localized: "chat_reply_unknown_sender")
        try inOneWrite(realmManager) {
            try store(question, at: asked, in: chat, realmManager, messageId: 41)
            try store("I bring it", at: asked + 60, in: chat, realmManager, peer: 7)
            var datedAsYours = quote(of: "Send the money to this card", at: asked + 0.4)
            datedAsYours.senderName = unknown
            try store(MessageReplyHelper.encode(datedAsYours, bodyText: "Really?"), at: lastRead - 30, in: chat, realmManager, peer: 7)
            var membersWords = quote(of: "I bring it", at: asked + 60)
            membersWords.senderName = unknown
            try store(MessageReplyHelper.encode(membersWords, bodyText: "Who said that?"), at: lastRead - 20, in: chat, realmManager, peer: 8)
            var alone = quote(of: "Send the money to this card", at: asked - 3_600)
            alone.senderName = unknown
            try store(MessageReplyHelper.encode(alone, bodyText: "Is it you?"), at: lastRead - 15, in: chat, realmManager, peer: 8)
            try store(MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "I do"),
                      at: lastRead - 10, in: chat, realmManager, peer: 7)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        XCTAssertEqual(try quoteName(over: "Really?", in: screen), unknown, "dated as your question")
        XCTAssertEqual(try quoteName(over: "Who said that?", in: screen), unknown, "a member's words")
        XCTAssertEqual(try quoteName(over: "Is it you?", in: screen), unknown, "nothing of yours near")
        XCTAssertEqual(try quoteName(over: "I do", in: screen), String(localized: "chat_reply_self_name"))
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): the replies a search finds match it, and the messages they
    /// quote mostly do not. The tap did nothing at all, as in #48. KHANDAQ (16.12.2026, docs/CHAT-SEARCH.md section 3):
    /// a search hides no message (#1646), so the quoted message is in the feed: the tap brings it up and it glows, and
    /// the search stays open.
    func testATapOnTheQuoteOfAMessageTheSearchDoesNotFindBringsItUpWithTheSearchOpen() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 7_200
        var ours: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            ours = try store(question, at: asked, in: chat, realmManager, messageId: 41)
            for line in 1...10 {
                try store("Line \(line)", at: asked + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            try store(MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "I do"),
                      at: lastRead - 10, in: chat, realmManager, peer: 7)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        screen.setupGroupMessageSearch()
        let search = try XCTUnwrap(screen.messageSearchController)
        search.searchBar.text = "I do"
        screen.updateSearchResults(for: search)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 12, "the search hides messages")

        UIView.setAnimationsEnabled(false)
        try tapQuote(over: "I do", in: screen)
        settle(for: 0.3)

        XCTAssertEqual(screen.messageSearchQuery, "I do", "the tap closed the search")
        XCTAssertEqual(search.searchBar.text, "I do", "the bar lost the search")
        XCTAssertEqual(table.numberOfRows(inSection: 0), 12, "the feed does not show every message")
        XCTAssertEqual(glowingRows(in: table).map { screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier },
                       [ours?.uniqueIdentifier], "the quoted message does not glow, or another one does")
        XCTAssertNil(descendant(of: screen.view, identifier: "air.toast"), "the hint came though the message is there")
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): the row of a message, where the tap on its quote finds it.
    /// KHANDAQ (16.12.2026, docs/CHAT-SEARCH.md section 3): a search hides no message (#1646), so while one is open a
    /// message keeps its own row, whether it matches or not; a message not loaded has none.
    func testWhileSearchingAMessageKeepsItsOwnRow() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 7_200
        try inOneWrite(realmManager) {
            try store(question, at: asked, in: chat, realmManager, messageId: 41)
            for line in 1...10 {
                try store("Line \(line)", at: asked + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            try store("No match here", at: lastRead - 10, in: chat, realmManager, peer: 7)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        // The feed, the newest first: the message that does not match, Line 10 down to Line 1, the question.
        XCTAssertEqual((0...11).map { screen.displayIndex(forStorageIndex: $0) }, (0...11).map { Optional($0) },
                       "without a search a message is not on its own row")
        screen.messageSearchQuery = "line"
        XCTAssertEqual(screen.displayableRowCount(), 12, "the search hides messages")
        XCTAssertEqual((0...11).map { screen.displayIndex(forStorageIndex: $0) }, (0...11).map { Optional($0) },
                       "the search moved a message off its own row")
        screen.visibleMessages = 5
        XCTAssertEqual(screen.displayIndex(forStorageIndex: 4), 4)
        XCTAssertNil(screen.displayIndex(forStorageIndex: 6), "a message not loaded has a row")
        XCTAssertNil(screen.displayIndex(forStorageIndex: -1))
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): a tap on the quote of a message the feed has loaded loads
    /// nothing and keeps what the feed loaded. While a search was on, the feed was cut back to 30 messages past the
    /// quoted one: what was loaded was told by the rows the search shows. KHANDAQ (16.12.2026, docs/CHAT-SEARCH.md
    /// section 3): a search hides no message (#1646); what was loaded stays loaded all the same.
    func testATapOnTheQuoteOfALoadedMessageKeepsTheFeedAsLoaded() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 86_400
        var ours: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            for line in 1...89 {
                try store("Line \(line)", at: asked - TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            ours = try store(question, at: asked, in: chat, realmManager, messageId: 41)
            for line in 90...149 {
                try store("Line \(line)", at: asked + TimeInterval((line - 89) * 60), in: chat, realmManager, peer: 7)
            }
            try store(MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "I do"),
                      at: lastRead - 10, in: chat, realmManager, peer: 7)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        screen.visibleMessages = 151
        // The question says "projector", and so does the header of the reply that quotes it; the lines do not.
        screen.messageSearchQuery = "projector"
        table.reloadData()
        XCTAssertEqual(table.numberOfRows(inSection: 0), 151, "the search hides messages")

        UIView.setAnimationsEnabled(false)
        try tapQuote(over: "I do", in: screen)
        settle(for: 0.3)

        XCTAssertEqual(screen.visibleMessages, 151, "the tap cut the feed back")
        XCTAssertEqual(screen.messageSearchQuery, "projector", "the search closed though the message matches it")
        XCTAssertEqual(glowingRows(in: table).map { screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier },
                       [ours?.uniqueIdentifier], "the quoted message does not glow among the matches")
    }

    /// KHANDAQ (04.12.2026): a message written into the profile reaches the feed through the screen's own notification,
    /// as every message does, the write and the reload the app's own; the test waits for the rows, not for a time. The
    /// tests that hand a message to the screen at once (storeNewestAndTell) stand on this.
    func testAMessageWrittenReachesTheFeedThroughItsNotification() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 7_200
        try inOneWrite(realmManager) {
            try store(question, at: asked, in: chat, realmManager, messageId: 41)
            for line in 1...3 {
                try store("Line \(line)", at: asked + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 4)

        try store("Late news", at: lastRead - 5, in: chat, realmManager, peer: 7)
        let bound = Date().addingTimeInterval(15)
        while table.numberOfRows(inSection: 0) == 4, Date() < bound {
            settle(for: 0.02)
        }
        XCTAssertEqual(table.numberOfRows(inSection: 0), 5, "the write did not reach the feed")
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 0).message.messageText?.text, "Late news",
                       "the newest row is not the message written")
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): a message that comes in between the tap and the glow moves
    /// the rows by one. The glow finds the quoted message again and lands on it, not on the row it had. KHANDAQ
    /// (04.12.2026): with no clock in it. The feed heard of the message on a later turn of the main loop, which on a
    /// loaded machine came after the glow; the reload took the glow off the rows it reuses, and nothing glowed.
    func testAMessageThatComesInBeforeTheGlowLeavesItOnTheQuotedMessage() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 7_200
        var ours: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            ours = try store(question, at: asked, in: chat, realmManager, messageId: 41)
            for line in 1...10 {
                try store("Line \(line)", at: asked + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            try store(MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "I do"),
                      at: lastRead - 10, in: chat, realmManager, peer: 7)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 12)

        // The scroll is animated, which puts the glow off for 0.35 s. A member's message comes in meanwhile, and the
        // feed reloads as it does for every message, before the main loop runs again; a reload after the glow would
        // take it off, as it reuses the rows.
        try tapQuote(over: "I do", in: screen)
        try storeNewestAndTell(screen, "Late news", at: lastRead - 5, in: chat, realmManager, peer: 7)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 13, "the feed did not reload before the glow")
        XCTAssertTrue(glowingRows(in: table).isEmpty, "the glow came before its scroll was over")
        // The glow is waited for by what the rows show; the time only bounds a glow that never comes.
        let bound = Date().addingTimeInterval(15)
        while glowingRows(in: table).isEmpty, Date() < bound {
            settle(for: 0.02)
        }

        XCTAssertEqual(glowingRows(in: table).map { screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier },
                       [ours?.uniqueIdentifier], "the glow is not on the quoted message")
    }

    /// KHANDAQ (29.11.2026, review of the tap on a quote): a caption merged into the bubble of its photo has no row of
    /// its own, only an empty one. The tap on a quote of it brings up the photo, and the photo glows.
    func testTheQuoteOfACaptionBringsUpThePhotoItIsMergedInto() throws {
        let (chat, realmManager) = try group()
        let sent = lastRead - 7_200
        let words = "The projector we have"
        var photo: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            photo = try storePhoto("projector.jpg", at: sent, in: chat, realmManager)
            let caption = try store(words, at: sent + 1, in: chat, realmManager, messageId: 41)
            caption.isCaption = true
            for line in 1...10 {
                try store("Line \(line)", at: sent + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            try store(MessageReplyHelper.encode(quote(of: words, at: sent + 1.3), bodyText: "Nice"),
                      at: lastRead - 10, in: chat, realmManager, peer: 7)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        // The feed, the newest first: the reply, ten lines, the caption, the photo.
        XCTAssertTrue(screen.isMergedCaptionRow(storageIndex: 11), "the caption is not merged into its photo")

        UIView.setAnimationsEnabled(false)
        try tapQuote(over: "Nice", in: screen)
        settle(for: 0.3)

        XCTAssertEqual(glowingRows(in: table), [12], "the photo does not glow, or the empty row of its caption does")
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 12).message.uniqueIdentifier, photo?.uniqueIdentifier)
        XCTAssertGreaterThan(table.rectForRow(at: IndexPath(row: 12, section: 0)).height, 0, "the photo has no height")
    }

    /// KHANDAQ (29.11.2026, the way back from a quote, as in Telegram): each tap on a quote leaves its reply for the way
    /// back. The button down, named "Back to the reply" meanwhile, goes back to them the last first, each brought up and
    /// glowing; with none left it is "To the latest messages" again and goes to the newest message.
    func testTheButtonDownGoesBackToEachReplyLeftByATapThenToTheNewestMessage() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 7_200
        var first: OCTMessageAbstract?
        var second: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            try store(question, at: asked, in: chat, realmManager, messageId: 41)
            for line in 1...60 {
                try store("Line \(line)", at: asked + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            first = try store(MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "I do"),
                              at: lastRead - 600, in: chat, realmManager, peer: 7)
            for line in 61...80 {
                try store("Line \(line)", at: lastRead - 600 + TimeInterval((line - 60) * 10), in: chat, realmManager, peer: 8)
            }
            second = try store(MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "Me too"),
                               at: lastRead - 300, in: chat, realmManager, peer: 8)
            for line in 81...100 {
                try store("Line \(line)", at: lastRead - 300 + TimeInterval((line - 80) * 10), in: chat, realmManager, peer: 7)
            }
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(try downButton(of: screen).accessibilityLabel, String(localized: "air_chat_jump_latest"))

        UIView.setAnimationsEnabled(false)
        try tapQuote(over: "I do", in: screen)
        settle(for: 0.3)
        try tapQuote(over: "Me too", in: screen)
        settle(for: 0.3)
        XCTAssertEqual(screen.replyReturns.replyIds, [first, second].compactMap { $0?.uniqueIdentifier })
        XCTAssertEqual(try downButton(of: screen).accessibilityLabel, String(localized: "air_chat_back_to_reply"))
        XCTAssertEqual(try downButton(of: screen).alpha, 1, "the button down is not there to go back")

        for (reply, name) in [(second, "the second reply"), (first, "the first reply")] {
            screen.scrollDownButtonPressed()
            settle(for: 0.3)
            let shown = glowingRows(in: table).map { screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier }
            XCTAssertTrue(shown.contains(reply?.uniqueIdentifier), "the button down does not bring up \(name)")
        }
        XCTAssertTrue(screen.replyReturns.isEmpty)
        XCTAssertEqual(try downButton(of: screen).accessibilityLabel, String(localized: "air_chat_jump_latest"))

        screen.scrollDownButtonPressed()
        settle(for: 0.8)
        XCTAssertTrue(table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? false,
                      "with no reply left the button does not go to the newest message")
        XCTAssertEqual(try downButton(of: screen).alpha, 0, "the button down stays at the newest message")
    }

    /// KHANDAQ (29.11.2026, the way back from a quote): the way back ends with a message sent, with the newest message
    /// reached by hand and with the chat left. A screen opened over the chat keeps it.
    func testTheWayBackEndsWithAMessageSentTheNewestReachedByHandAndTheChatLeft() throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 7_200
        try inOneWrite(realmManager) {
            try store(question, at: asked, in: chat, realmManager, messageId: 41)
            for line in 1...60 {
                try store("Line \(line)", at: asked + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            try store(MessageReplyHelper.encode(quote(of: question, at: asked + 0.4), bodyText: "I do"),
                      at: lastRead - 10, in: chat, realmManager, peer: 7)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        UIView.setAnimationsEnabled(false)

        try tapQuote(over: "I do", in: screen)
        settle(for: 0.3)
        XCTAssertEqual(screen.replyReturns.replyIds.count, 1)
        // KHANDAQ (04.12.2026): heard by the screen at once, with no clock in between (storeNewestAndTell); it had
        // 0.3 s.
        try storeNewestAndTell(screen, "On my way", at: lastRead - 5, in: chat, realmManager, messageId: 42)
        XCTAssertTrue(screen.replyReturns.isEmpty, "a message sent kept the way back")

        try tapQuote(over: "I do", in: screen)
        settle(for: 0.3)
        XCTAssertEqual(screen.replyReturns.replyIds.count, 1)
        table.setContentOffset(CGPoint(x: 0, y: -table.adjustedContentInset.top), animated: false)
        table.layoutIfNeeded()
        screen.scrollViewDidEndDragging(table, willDecelerate: false)
        XCTAssertTrue(screen.replyReturns.isEmpty, "the newest message reached by hand kept the way back")

        try tapQuote(over: "I do", in: screen)
        settle(for: 0.3)
        let navigation = try XCTUnwrap(screen.navigationController)
        navigation.pushViewController(UIViewController(), animated: false)
        settle(for: 0.3)
        XCTAssertEqual(screen.replyReturns.replyIds.count, 1, "a screen over the chat let the way back go")
        navigation.setViewControllers([UIViewController(), screen], animated: false)
        settle(for: 0.3)
        navigation.popViewController(animated: false)
        settle(for: 0.3)
        XCTAssertTrue(screen.replyReturns.isEmpty, "the chat left kept the way back")
    }

    /// The header of a member's reply to the message with `words` at `date`, as their phone writes it: its own row id,
    /// your key in the group as the author.
    private func quote(of words: String, at date: TimeInterval) -> MessageReplyHelper.ReplyMeta {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = 907
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(OCTManagerMock.demoSelfGroupKey)
        meta.sortTimestampMs = Int64(date * 1000)
        meta.senderName = "Lucy"
        meta.previewText = words
        return meta
    }

    /// Taps the quote over the reply whose own words are `body`.
    private func tapQuote(over body: String, in screen: ChatGroupController) throws {
        let table = try XCTUnwrap(screen.tableView)
        for row in 0..<table.numberOfRows(inSection: 0) where MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: row).message) == body {
            let cell = screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0))
            let quote = try XCTUnwrap(descendants(of: cell).compactMap { $0 as? ChatReplyQuoteView }.first, "the reply shows no quote")
            let tap = try XCTUnwrap(quote.onTap, "the quote takes no tap")
            tap()
            return
        }
        XCTFail("the feed has no reply \(body)")
    }

    /// The name the quote over the reply whose own words are `body` shows.
    private func quoteName(over body: String, in screen: ChatGroupController) throws -> String? {
        let table = try XCTUnwrap(screen.tableView)
        for row in 0..<table.numberOfRows(inSection: 0) where MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: row).message) == body {
            let cell = screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0))
            let quote = try XCTUnwrap(descendants(of: cell).compactMap { $0 as? ChatReplyQuoteView }.first, "the reply shows no quote")
            return descendants(of: quote).compactMap { $0 as? UILabel }.first?.text
        }
        XCTFail("the feed has no reply \(body)")
        return nil
    }

    private func descendants(of view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + descendants(of: $0) }
    }

    private func descendant(of view: UIView, identifier: String) -> UIView? {
        return descendants(of: view).first { $0.accessibilityIdentifier == identifier }
    }

    /// The button down of the group, by either of its names. KHANDAQ (redesign v2, C03): the person's AirJumpButton,
    /// a control, since the group's own button went.
    private func downButton(of screen: ChatGroupController) throws -> UIControl {
        let names = [String(localized: "air_chat_back_to_reply"), String(localized: "air_chat_jump_latest")]
        return try XCTUnwrap(descendants(of: screen.view).compactMap { $0 as? UIControl }.first { names.contains($0.accessibilityLabel ?? "") },
                             "the group has no button down")
    }

    /// The rows on screen that glow.
    private func glowingRows(in table: UITableView) -> [Int] {
        return table.visibleCells.filter { AirBubbleLight.glows(on: $0) }
            .compactMap { table.indexPath(for: $0)?.row }
            .sorted()
    }

    /// A photo of yours as objcTox keeps a file that went out, in the write of `realmManager` under way. Its path holds
    /// no file: the name makes it an image, which the feed shows in a bubble of its own.
    private func storePhoto(_ name: String, at date: TimeInterval, in chat: OCTChat,
                            _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        messageFile.fileName = name
        messageFile.internalFilePath = "Documents/reply-target-tests/\(name)"
        messageFile.fileType = .ready
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.messageFile = messageFile
        let realm: RLMRealm = realmManager.realm
        realm.add(message)
        return message
    }
}

/**
 KHANDAQ (#57): the button down of a group, with no reply to go back to, puts the feed on the newest message, from as far
 up as the feed was loaded, and with a message coming in on the way. It stopped on the way, on messages an hour older
 than the newest in a busy group (Khandaq Community, iOS 1.4.34).
 */
final class GroupJumpToNewestTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func setUp() {
        super.setUp()
        UIView.setAnimationsEnabled(true)
    }

    override func tearDown() {
        UIView.setAnimationsEnabled(true)
        closeGroupScreen()
        super.tearDown()
    }

    func testTheButtonDownFromFarUpPutsTheFeedOnTheNewestMessageWithoutStopping() throws {
        let (screen, table, _, _) = try feedFarUp()
        screen.scrollDownButtonPressed()
        // At once, before the next frame: a screen from the newest message at most.
        let start = table.contentOffset.y
        XCTAssertLessThanOrEqual(start, -table.adjustedContentInset.top + table.bounds.height + 0.5,
                                 "the feed did not come near the newest message at once")
        let offsets = [start] + follow(table, for: 1.5)

        assertOnTheNewestMessage(table)
        if let back = zip(offsets, offsets.dropFirst()).first(where: { $0.1 > $0.0 + 0.5 }) {
            XCTFail("the feed went back up on the way, from \(back.0) to \(back.1)")
        }
    }

    func testAMessageComingInOnTheWayLeavesTheFeedOnTheNewestMessage() throws {
        let (screen, table, chat, realmManager) = try feedFarUp()
        screen.scrollDownButtonPressed()
        _ = follow(table, for: 0.1)
        // The feed reloads for every message of the group, and lets go of the heights it measured.
        try store("Late news", at: lastRead - 1, in: chat, realmManager, peer: 7)
        _ = follow(table, for: 2.0)

        XCTAssertEqual(MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: 0).message), "Late news",
                       "the message did not come in")
        assertOnTheNewestMessage(table)
    }

    /// The feed read again on its way down, with its rows at their estimated heights, and still short of the newest
    /// message when the scroll is to be over, as a slow scroll under load stood (178 points short, 5 December): it is
    /// put on the newest message and stays there as the rows there take their heights. Set there once, it moved off
    /// again with the next layout, by as much as they grew.
    func testAJumpReadAgainOnItsWayEndsAndStaysOnTheNewestMessage() throws {
        let (screen, table, _, _) = try feedFarUp()
        screen.scrollDownButtonPressed()
        _ = follow(table, for: 0.1)
        table.reloadData()
        table.setContentOffset(CGPoint(x: 0, y: 178), animated: false)
        _ = follow(table, for: 1.0)

        assertOnTheNewestMessage(table)
    }

    /// 400 texts of two members, every fourth one long; the feed loaded to the oldest and put on the 360th, then
    /// reloaded, as a change of the group reloads it: the rows on the way to the newest have their estimated height.
    private func feedFarUp() throws -> (ChatGroupController, UITableView, OCTChat, OCTRealmManager) {
        let (chat, realmManager) = try group()
        let start = lastRead - 86_400
        try inOneWrite(realmManager) {
            for line in 1...400 {
                let words = line % 4 == 0 ? String(repeating: "A longer line of the talk, number \(line). ", count: 7) : "Line \(line)"
                try store(words, at: start + TimeInterval(line * 60), in: chat, realmManager, peer: line % 3 == 0 ? 8 : 7)
            }
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        screen.visibleMessages = 400
        table.reloadData()
        table.layoutIfNeeded()
        table.scrollToRow(at: IndexPath(row: 360, section: 0), at: .middle, animated: false)
        table.layoutIfNeeded()
        table.reloadData()
        table.layoutIfNeeded()
        settle(for: 0.3)
        XCTAssertGreaterThan(table.contentOffset.y, table.bounds.height * 5, "the feed is not far up")
        return (screen, table, chat, realmManager)
    }

    /// The offsets of the feed for `seconds` from now, one a frame: a slow simulator takes its time with the rows, and
    /// the scroll is over by then.
    private func follow(_ table: UITableView, for seconds: TimeInterval) -> [CGFloat] {
        var offsets: [CGFloat] = []
        let until = Date().addingTimeInterval(seconds)
        while Date() < until {
            RunLoop.main.run(until: Date().addingTimeInterval(1.0 / 120))
            offsets.append(table.contentOffset.y)
        }
        return offsets
    }

    private func assertOnTheNewestMessage(_ table: UITableView, file: StaticString = #file, line: UInt = #line) {
        XCTAssertEqual(table.contentOffset.y, -table.adjustedContentInset.top, accuracy: 0.5,
                       "the feed stopped short of the newest message", file: file, line: line)
        XCTAssertTrue(table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? false,
                      "the newest message is not on screen", file: file, line: line)
    }
}

/**
 KHANDAQ (inbox #53, 29.11.2026): the search of a group, open as its button in the header opens it. Its field stands in
 the header, under the title, and not in the toolbar at the bottom, where the design of iOS 26 put it, under the field
 of the message; the steps through the matches stand on the keyboard in the place of the field, which comes back once the
 search is cancelled. KHANDAQ (inbox #114, docs/CHAT-SEARCH.md sections 3 and 4): the feed stays whole while the
 search is open; the steps go from one message found to the next, the newest first, a message with the query twice in
 it one step, and the counter "1 of N" counts every message the query finds, the history the feed has not loaded among
 them. Up and down bring each to the middle of the feed, loading the history down to it, and it glows.
 */
final class GroupSearchStepsTests: XCTestCase, GroupScreenTesting {
    /// Lines of history with no match in them. The feed loads 50 messages; the rest stay in the history it has not
    /// loaded, which the counter counts and a step loads down to.
    private static let historyLines = 600

    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        UIView.setAnimationsEnabled(true)
        if let search = screen?.messageSearchController, search.isActive {
            // The search goes away while the screen is still in its window. A screen closed while its search went
            // away was kept alive by it and drew its feed during the next test, with the managers of this one gone.
            search.isActive = false
            settle(for: 0.6)
        }
        closeGroupScreen()
        super.tearDown()
    }

    func testTheFieldStandsInTheHeaderAndTheStepsInThePlaceOfTheField() throws {
        let screen = try openWithThreeMatches()
        let search = try openSearch(on: screen, query: "tea")
        let window = try XCTUnwrap(self.window)

        if #available(iOS 16.0, *) {
            XCTAssertEqual(screen.navigationItem.preferredSearchBarPlacement, .stacked)
            XCTAssertEqual(screen.navigationItem.searchBarPlacement, .stacked, "the system put the field of the search elsewhere")
        }
        if #available(iOS 26.0, *) {
            XCTAssertFalse(screen.navigationItem.searchBarPlacementAllowsToolbarIntegration, "the field may go to the toolbar")
        }
        let field = search.searchBar.convert(search.searchBar.bounds, to: window)
        XCTAssertLessThan(field.maxY, window.bounds.height / 3, "the field of the search is not at the top")

        let steps = screen.searchStepper.bar
        XCTAssertFalse(steps.isHidden, "the steps are not there")
        XCTAssertEqual(steps.alpha, 1)
        // Up or down, the keyboard of the simulator decides how high that is.
        XCTAssertEqual(steps.frame.maxY, screen.chatInputView.frame.maxY, accuracy: 0.5,
                       "the steps do not stand in the place of the field of the message")
        XCTAssertEqual(steps.frame.maxY, screen.view.keyboardLayoutGuide.layoutFrame.minY, accuracy: 0.5,
                       "the steps do not stand on the keyboard")
        XCTAssertEqual(screen.tableView.frame.maxY, steps.frame.minY, accuracy: 0.5, "the feed does not reach down to the steps")
        XCTAssertEqual(screen.chatInputView.alpha, 0, "the field of the message stays under the steps")
        XCTAssertTrue(screen.chatInputView.accessibilityElementsHidden, "VoiceOver still finds the field of the message")
        XCTAssertFalse(steps.accessibilityElementsHidden)
        XCTAssertEqual(steps.counterLabel.text, counter(1, of: 3))
        XCTAssertTrue(steps.olderButton.isEnabled)
        XCTAssertFalse(steps.newerButton.isEnabled, "down goes past the newest match")
        XCTAssertEqual(steps.olderButton.accessibilityValue, counter(1, of: 3), "VoiceOver does not say where the steps stand")

        // Cancel.
        search.isActive = false
        settle(for: 0.6)
        XCTAssertEqual(screen.messageSearchQuery, "", "the search is still on")
        XCTAssertTrue(steps.isHidden, "the steps stay")
        XCTAssertEqual(screen.chatInputView.alpha, 1, "the field of the message did not come back")
        XCTAssertFalse(screen.chatInputView.accessibilityElementsHidden)
        XCTAssertEqual(screen.tableView.frame.maxY, screen.replyController.previewView.frame.minY, accuracy: 0.5,
                       "the feed does not reach down to the field again")
        XCTAssertEqual(screen.tableView.numberOfRows(inSection: 0), 8)
    }

    /// The feed keeps its eight messages; the steps go from the newest match to the oldest and back, a message with the
    /// query twice in it one step, and only the match the steps stand at glows, where it stands in the feed.
    func testUpAndDownBringEachMatchUpAndItGlows() throws {
        let screen = try openWithThreeMatches()
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let table = try XCTUnwrap(screen.tableView)
        let newest = try XCTUnwrap(row(showing: "I will bring the tea.", in: screen))
        let twice = try XCTUnwrap(row(showing: "Green tea or black tea?", in: screen))
        let oldest = try XCTUnwrap(row(showing: "Shall we have tea after maghrib?", in: screen))
        XCTAssertEqual(table.numberOfRows(inSection: 0), 8, "the search hides messages of the feed")
        waitOnTheState("the counter does not stand at the newest of three") {
            steps.counterLabel.text == counter(1, of: 3)
        }
        waitOnTheState("the newest match does not glow, or another one does") {
            glowingRows(in: table) == [newest]
        }
        XCTAssertTrue(steps.olderButton.isEnabled)
        XCTAssertFalse(steps.newerButton.isEnabled, "down goes past the newest match")

        steps.olderButton.sendActions(for: .touchUpInside)
        settle(for: 0.3)
        XCTAssertEqual(steps.counterLabel.text, counter(2, of: 3))
        waitOnTheState("the match up the feed does not glow, or another one does") {
            glowingRows(in: table) == [twice]
        }
        XCTAssertTrue(steps.newerButton.isEnabled)

        steps.olderButton.sendActions(for: .touchUpInside)
        settle(for: 0.3)
        XCTAssertEqual(steps.counterLabel.text, counter(3, of: 3))
        waitOnTheState("the oldest match does not glow, or another one does") {
            glowingRows(in: table) == [oldest]
        }
        XCTAssertFalse(steps.olderButton.isEnabled, "up goes past the oldest match")

        steps.newerButton.sendActions(for: .touchUpInside)
        settle(for: 0.3)
        XCTAssertEqual(steps.counterLabel.text, counter(2, of: 3))
        waitOnTheState("down does not bring the newer match back up") {
            glowingRows(in: table) == [twice]
        }
        XCTAssertEqual(table.numberOfRows(inSection: 0), 8, "a step hides messages of the feed")
    }

    /// KHANDAQ (APP-13 i20, docs/SPOKEN.md section 4): the query as typed brings its newest match up, and it glows, and
    /// VoiceOver's focus stays in the field, where the person types; Up and Down, the person's steps, take it to the
    /// match each brings up as it glows.
    func testTheQueryAsTypedMovesNoFocusAndUpAndDownTakeItToTheirMatch() throws {
        let reader = listenToTheLog()
        let screen = try openWithThreeMatches()
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let table = try XCTUnwrap(screen.tableView)
        let newest = try XCTUnwrap(row(showing: "I will bring the tea.", in: screen))
        let twice = try XCTUnwrap(row(showing: "Green tea or black tea?", in: screen))
        waitOnTheState("the newest match does not glow, or another one does") {
            glowingRows(in: table) == [newest]
        }
        settle(for: 0.3)
        XCTAssertEqual(reader.moves.count, 0, "the query as typed moved VoiceOver's focus")

        steps.olderButton.sendActions(for: .touchUpInside)
        waitOnTheState("up does not take VoiceOver's focus to its match") { reader.moves.count == 1 }
        let up = try XCTUnwrap(table.cellForRow(at: IndexPath(row: twice, section: 0)))
        XCTAssertTrue(reader.moves[0] === up, "up took the focus elsewhere than to its match")

        steps.newerButton.sendActions(for: .touchUpInside)
        waitOnTheState("down does not take VoiceOver's focus to its match") { reader.moves.count == 2 }
        let down = try XCTUnwrap(table.cellForRow(at: IndexPath(row: newest, section: 0)))
        XCTAssertTrue(reader.moves[1] === down, "down took the focus elsewhere than to its match")
        XCTAssertEqual(reader.others, [])
    }

    /// A match older than all the feed loaded is counted at once, and up brings it up, loading the history down to it.
    func testUpFindsAnOlderMatchInTheHistoryTheFeedHasNotLoaded() throws {
        let (chat, realmManager) = try group()
        var old: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            old = try store("Tea at the old house, and tea in its yard", at: lastRead - 90_000, in: chat, realmManager,
                            peer: 7)
            for line in 1...GroupSearchStepsTests.historyLines {
                try store("Line \(line)", at: lastRead - 80_000 + TimeInterval(line * 60), in: chat, realmManager, peer: 8)
            }
            try store("Fresh tea for everyone", at: lastRead - 10, in: chat, realmManager, peer: 7)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        UIView.setAnimationsEnabled(false)
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let table = try XCTUnwrap(screen.tableView)
        let loaded = screen.visibleMessages
        XCTAssertLessThan(loaded, GroupSearchStepsTests.historyLines + 2,
                          "the feed loaded the whole history: no match is left in the history it has not loaded")
        XCTAssertEqual(table.numberOfRows(inSection: 0), loaded, "the search hides messages of the feed")
        // The counter counts the match in the history the feed has not loaded (CHAT-SEARCH.md section 4, rule 3).
        waitOnTheState("the counter does not count the match in the history") {
            steps.counterLabel.text == counter(1, of: 2)
        }
        waitOnTheState("the newest match does not glow, or another one does") { glowingRows(in: table) == [0] }
        XCTAssertTrue(steps.olderButton.isEnabled, "up does not go to the match in the history the feed has not loaded")
        XCTAssertFalse(steps.newerButton.isEnabled)

        steps.olderButton.sendActions(for: .touchUpInside)
        settle(for: 0.3)
        let oldRow = GroupSearchStepsTests.historyLines + 1
        XCTAssertEqual(steps.counterLabel.text, counter(2, of: 2))
        XCTAssertEqual(table.numberOfRows(inSection: 0), oldRow + 1,
                       "the feed did not load the history down to the older match, or hides some of it")
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: oldRow).message.uniqueIdentifier, old?.uniqueIdentifier)
        waitOnTheState("the older match does not glow, or another one does") { glowingRows(in: table) == [oldRow] }
        XCTAssertFalse(steps.olderButton.isEnabled, "up goes on though the oldest match is reached")
        XCTAssertTrue(steps.newerButton.isEnabled)
    }

    /// No match is older than the newest, in the history the feed has not loaded either: up is off from the start, as
    /// every message was looked through, and neither the search nor up loads any of the history.
    func testUpWithNoOlderMatchLoadsNothingAndGoesOff() throws {
        let (chat, realmManager) = try group()
        try inOneWrite(realmManager) {
            for line in 1...GroupSearchStepsTests.historyLines {
                try store("Line \(line)", at: lastRead - 80_000 + TimeInterval(line * 60), in: chat, realmManager, peer: 8)
            }
            try store("Fresh tea for everyone, and more tea", at: lastRead - 10, in: chat, realmManager, peer: 7)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        UIView.setAnimationsEnabled(false)
        let loaded = screen.visibleMessages
        XCTAssertLessThan(loaded, GroupSearchStepsTests.historyLines + 1,
                          "the feed loaded the whole history: none of it is left not loaded")
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let table = try XCTUnwrap(screen.tableView)
        waitOnTheState("the counter does not count one match") { steps.counterLabel.text == counter(1, of: 1) }
        waitOnTheState("the match does not glow") { glowingRows(in: table) == [0] }
        XCTAssertFalse(steps.olderButton.isEnabled, "up is on with nothing older to find")
        XCTAssertFalse(steps.newerButton.isEnabled)

        // Up, sent all the same, goes nowhere.
        steps.olderButton.sendActions(for: .touchUpInside)
        settle(for: 0.3)
        XCTAssertEqual(steps.counterLabel.text, counter(1, of: 1))
        XCTAssertFalse(steps.olderButton.isEnabled, "up stays on with nothing older to find")
        XCTAssertEqual(screen.visibleMessages, loaded, "the search loaded history with nothing in it")
        XCTAssertEqual(table.numberOfRows(inSection: 0), loaded, "the search hides messages of the feed")
    }

    /// KHANDAQ (inbox #114): a query that nothing in a long history matches says Nothing found at once, and the feed
    /// loads none of the history for it. Nothing found came only once the feed had loaded the whole history, a portion
    /// at each turn while it stood empty at its end: about three seconds in a long chat, the feed empty and nothing
    /// said. The feed now stays whole (CHAT-SEARCH.md section 3), and the counter counts the history it has not loaded.
    func testAQueryNothingMatchesSaysNothingFoundAtOnceAndLoadsNoMoreHistory() throws {
        let (chat, realmManager) = try group()
        try inOneWrite(realmManager) {
            for line in 1...GroupSearchStepsTests.historyLines {
                try store("Line \(line)", at: lastRead - 80_000 + TimeInterval(line * 60), in: chat, realmManager, peer: 8)
            }
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        UIView.setAnimationsEnabled(false)
        let loaded = screen.visibleMessages
        XCTAssertLessThan(loaded, GroupSearchStepsTests.historyLines,
                          "the feed loaded the whole history: none of it is left not loaded")
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let table = try XCTUnwrap(screen.tableView)
        let nothingFound = String(localized: "global_search_no_results")
        XCTAssertEqual(steps.counterLabel.text, nothingFound, "Nothing found is not said")
        XCTAssertFalse(steps.olderButton.isEnabled, "up looks for what the history does not hold")
        XCTAssertFalse(steps.newerButton.isEnabled)
        XCTAssertEqual(table.numberOfRows(inSection: 0), loaded, "the search hides messages of the feed")
        XCTAssertEqual(glowingRows(in: table), [], "a message the query does not find glows")
        settle(for: 0.5)
        XCTAssertEqual(screen.visibleMessages, loaded, "the search loaded history to find nothing")

        // Another query is looked through again. One that matches counts every message it finds: Line 599 to Line 590
        // among those the feed loaded, and Line 59 in the history it has not; the newest of them glows, and nothing is
        // loaded for it. One that nothing matches says Nothing found again.
        let search = try XCTUnwrap(screen.messageSearchController)
        search.searchBar.text = "Line 59"
        screen.updateSearchResults(for: search)
        waitOnTheState("the counter does not count every message the query finds") {
            steps.counterLabel.text == counter(1, of: 11)
        }
        let newestFound = try XCTUnwrap(row(showing: "Line 599", in: screen))
        waitOnTheState("the newest match does not glow, or another one does") {
            glowingRows(in: table) == [newestFound]
        }
        XCTAssertEqual(screen.visibleMessages, loaded, "the newest match loaded history")
        XCTAssertEqual(table.numberOfRows(inSection: 0), loaded, "the search hides messages of the feed")
        search.searchBar.text = "coffee"
        screen.updateSearchResults(for: search)
        waitOnTheState("Nothing found is not said again") { steps.counterLabel.text == nothingFound }
        XCTAssertFalse(steps.olderButton.isEnabled)
    }

    /// KHANDAQ (inbox #114): the search opened, or its query wiped out, shows the whole log and says nothing under it;
    /// it said Nothing found over the messages.
    func testAnEmptyQuerySaysNothingOverTheWholeLog() throws {
        let screen = try openWithThreeMatches()
        let search = try openSearch(on: screen, query: "")
        let steps = screen.searchStepper.bar
        XCTAssertGreaterThan(screen.tableView.numberOfRows(inSection: 0), 0)
        XCTAssertTrue(steps.counterLabel.isHidden || (steps.counterLabel.text ?? "").isEmpty,
                      "the open search says \"\(steps.counterLabel.text ?? "")\" before a query")
        XCTAssertFalse(steps.olderButton.isEnabled)
        XCTAssertFalse(steps.newerButton.isEnabled)

        search.searchBar.text = "tea"
        screen.updateSearchResults(for: search)
        settle(for: 0.3)
        XCTAssertEqual(steps.counterLabel.text, counter(1, of: 3))
        search.searchBar.text = ""
        screen.updateSearchResults(for: search)
        settle(for: 0.3)
        XCTAssertTrue(steps.counterLabel.isHidden || (steps.counterLabel.text ?? "").isEmpty,
                      "the query wiped out says \"\(steps.counterLabel.text ?? "")\"")
    }

    /// KHANDAQ (inbox #114): a query that only the history the feed has not loaded matches never says Nothing found: it
    /// counts its match there at once, and the first step brings it up, loading the history down to it. It said nothing
    /// until up looked through the history (CHAT-SEARCH.md section 7).
    func testAQueryOnlyTheHistoryMatchesBringsItsMatchUpAtOnce() throws {
        let (chat, realmManager) = try group()
        var old: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            old = try store("Tea at the old house, and tea in its yard", at: lastRead - 90_000, in: chat, realmManager,
                            peer: 7)
            for line in 1...GroupSearchStepsTests.historyLines {
                try store("Line \(line)", at: lastRead - 80_000 + TimeInterval(line * 60), in: chat, realmManager, peer: 8)
            }
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        UIView.setAnimationsEnabled(false)
        XCTAssertLessThan(screen.visibleMessages, GroupSearchStepsTests.historyLines,
                          "the feed loaded the whole history: none of it is left not loaded")
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertNotEqual(steps.counterLabel.text, String(localized: "global_search_no_results"),
                          "Nothing found is said of what the history holds")
        waitOnTheState("the counter does not count the match in the history") {
            steps.counterLabel.text == counter(1, of: 1)
        }
        let oldRow = GroupSearchStepsTests.historyLines
        XCTAssertEqual(table.numberOfRows(inSection: 0), oldRow + 1,
                       "the feed did not load the history down to the match, or hides some of it")
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: oldRow).message.uniqueIdentifier, old?.uniqueIdentifier)
        waitOnTheState("the match in the history does not glow, or another one does") {
            glowingRows(in: table) == [oldRow]
        }
        XCTAssertFalse(steps.olderButton.isEnabled, "up looks for more than the history holds")
        XCTAssertFalse(steps.newerButton.isEnabled)
    }

    /// While messages are picked, their bar stands over the field; the steps come back once the picking ends.
    func testPickingMessagesGivesTheFieldBackToTheBarOfThePickedOnes() throws {
        let screen = try openWithThreeMatches()
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar

        screen.toggleTableViewEditing(true, animated: false)
        XCTAssertTrue(steps.isHidden, "the steps stand over the bar of the picked messages")
        XCTAssertFalse(screen.editMessagesToolbar.isHidden)
        XCTAssertEqual(screen.tableView.frame.maxY, screen.replyController.previewView.frame.minY, accuracy: 0.5)

        screen.toggleTableViewEditing(false, animated: false)
        XCTAssertFalse(steps.isHidden, "the steps did not come back")
        XCTAssertEqual(screen.tableView.frame.maxY, steps.frame.minY, accuracy: 0.5)
    }

    /// Three messages of eight say "tea": the newest, the fifth from it, twice, and the oldest.
    private func openWithThreeMatches() throws -> ChatGroupController {
        let (chat, realmManager) = try group()
        try inOneWrite(realmManager) {
            try store("Shall we have tea after maghrib?", at: lastRead - 3_600, in: chat, realmManager, peer: 7)
            try store("Where?", at: lastRead - 3_500, in: chat, realmManager, messageId: 40)
            try store("At the hall", at: lastRead - 3_400, in: chat, realmManager, peer: 7)
            try store("Green tea or black tea?", at: lastRead - 3_000, in: chat, realmManager, peer: 8)
            for line in 1...3 {
                try store("Line \(line)", at: lastRead - 2_000 + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            try store("I will bring the tea.", at: lastRead - 10, in: chat, realmManager, messageId: 41)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        UIView.setAnimationsEnabled(false)
        return screen
    }

    /// Opens the search as its button in the header does, and types `query` into its field.
    private func openSearch(on screen: ChatGroupController, query: String) throws -> UISearchController {
        screen.groupSearchButtonPressed()
        settle(for: 0.8)
        let search = try XCTUnwrap(screen.messageSearchController, "the button opened no search")
        XCTAssertTrue(search.isActive, "the search did not open")
        search.searchBar.text = query
        screen.updateSearchResults(for: search)
        settle(for: 0.3)
        return search
    }

    /// "2 of 3" in the language of the app.
    private func counter(_ match: Int, of count: Int) -> String {
        return String(localized: "chat_search_counter_format", match, count)
    }

    /// The rows on screen that glow.
    private func glowingRows(in table: UITableView) -> [Int] {
        return table.visibleCells.filter { AirBubbleLight.glows(on: $0) }
            .compactMap { table.indexPath(for: $0)?.row }
            .sorted()
    }

    /// The row of the feed that shows the text `text`, among the messages it loaded.
    private func row(showing text: String, in screen: ChatGroupController) -> Int? {
        return (0..<screen.displayableRowCount()).first {
            screen.messageEntry(atDisplayIndex: $0).message.messageText?.text == text
        }
    }
}

/**
 KHANDAQ (inbox #181, 21.12.2026; design/DESIGN.md, "The list of what a search found"): the button at the start of the
 bar of the steps shows what the search of a group finds as a list in the place of the feed, the newest first: who wrote
 each as the feed names them ("You" for ours), the moment its bubble shows, the row the steps stand at on `selected`. A
 tap on a row stands the steps at its message, which glows in the feed, and takes the list away; so do a step, the
 button again (Show in chat), VoiceOver's escape and Cancel, which closes the search with it. While the list shows the
 feed is not drawn and VoiceOver reaches the band, the list and the steps alone. The list follows the query.
 */
final class GroupSearchListTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        UIView.setAnimationsEnabled(true)
        if let search = screen?.messageSearchController, search.isActive {
            search.isActive = false
            settle(for: 0.6)
        }
        closeGroupScreen()
        super.tearDown()
    }

    func testTheButtonShowsWhatTheSearchFoundAsAListTheNewestFirst() throws {
        let (screen, messages) = try openWithThreeMatches()
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let list = screen.searchStepper.list
        let table = try XCTUnwrap(screen.tableView)
        waitOnTheState("the counter does not stand at the newest of three") { steps.counterLabel.text == counter(1, of: 3) }
        XCTAssertTrue(list.isHidden, "the list shows before the button is tapped")
        XCTAssertNil(list.superview, "the screen holds a second table while the feed shows")
        XCTAssertEqual(steps.listButton.accessibilityLabel, String(localized: "chat_search_show_list"))
        XCTAssertLessThan(steps.listButton.frame.maxX, steps.counterLabel.frame.minX, "the button is not before the counter")
        XCTAssertEqual(steps.listButton.frame.minX, KQSpace.x4, accuracy: 0.5)
        XCTAssertEqual(steps.counterLabel.frame.minX - steps.listButton.frame.maxX, KQSpace.x4, accuracy: 0.5)
        let offset = table.contentOffset

        steps.listButton.sendActions(for: .touchUpInside)
        XCTAssertFalse(list.isHidden, "the button shows no list")
        XCTAssertEqual(steps.listButton.accessibilityLabel, String(localized: "chat_search_show_chat"))
        XCTAssertEqual(steps.listButton.largeContentTitle, String(localized: "chat_search_show_chat"))
        XCTAssertEqual(list.frame, table.frame, "the list does not stand in the place of the feed")
        XCTAssertTrue(table.isHidden, "the feed is still drawn under the list")
        let reached = try XCTUnwrap(screen.view.accessibilityElements, "VoiceOver still reaches everything").map { $0 as AnyObject }
        XCTAssertTrue(reached.contains { $0 === list } && reached.contains { $0 === steps }
                      && reached.contains { $0 === screen.groupTopStack }, "VoiceOver does not reach the list and the steps")
        XCTAssertFalse(reached.contains { $0 === table }, "VoiceOver reaches the feed under the list")

        let rows = (0..<list.count).compactMap { list.row?($0) }
        XCTAssertEqual(rows.map { $0.words ?? "" },
                       ["I will bring the tea.", "Green tea or black tea?", "Shall we have tea after maghrib?"])
        XCTAssertEqual(rows.map { $0.name }, [String(localized: "air_you"), "Yusuf", "Maryam"])
        if case .me = rows[0].tile {} else {
            XCTFail("ours is not on our own tile: \(rows[0].tile)")
        }
        XCTAssertEqual(rows[2].tile, .person(initials: AirInitials.from("Maryam"),
                                             tone: AirTone.index(for: AirGroupTranscript.toneKey(of: messages[0], name: "Maryam"))))
        let times = [messages[2], messages[1], messages[0]].map {
            ChatListContent.timeText(for: $0.shownDate(), timeFormatter: DateFormatter(type: .time),
                                     dateFormatter: DateFormatter(type: .relativeDate))
        }
        XCTAssertEqual(rows.map { $0.time }, times, "a row does not say the moment its bubble shows")

        // The row the steps stand at, the newest, on selected; VoiceOver hears it is.
        list.table.layoutIfNeeded()
        let cells = (0..<3).map { list.table.cellForRow(at: IndexPath(row: $0, section: 0)) }
        XCTAssertEqual(list.current, 0)
        XCTAssertEqual(cells.map { SearchListTestLooks.same($0?.backgroundColor, KQColor.selected) }, [true, false, false])
        XCTAssertTrue(SearchListTestLooks.same(cells[1]?.backgroundColor, KQColor.surface))
        XCTAssertNotEqual((cells[0]?.accessibilityTraits ?? 0) & UIAccessibilityTraitSelected, 0)
        XCTAssertEqual(cells[1]?.accessibilityLabel,
                       NameDisplay.spokenName("Yusuf") + ", Green tea or black tea?, " + times[1])

        // The button again: the feed where it stood, the steps where they stood; nothing else is brought up.
        steps.listButton.sendActions(for: .touchUpInside)
        XCTAssertTrue(list.isHidden, "Show in chat leaves the list")
        XCTAssertNil(list.superview, "the list stays in the screen after it goes")
        XCTAssertFalse(table.isHidden)
        XCTAssertNil(screen.view.accessibilityElements, "VoiceOver still reaches only the list")
        XCTAssertEqual(steps.listButton.accessibilityLabel, String(localized: "chat_search_show_list"))
        XCTAssertEqual(steps.counterLabel.text, counter(1, of: 3))
        XCTAssertEqual(table.contentOffset, offset, "the feed moved")
    }

    /// A tap on a row: the steps stand at its message, the feed brings it up and it glows, and the list goes; shown
    /// again, it opens at that row.
    func testATapOnARowStepsThereAndItsMessageGlowsInTheFeed() throws {
        let (screen, _) = try openWithThreeMatches()
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let list = screen.searchStepper.list
        let table = try XCTUnwrap(screen.tableView)
        let oldest = try XCTUnwrap(row(showing: "Shall we have tea after maghrib?", in: screen))
        waitOnTheState("the counter does not stand at the newest of three") { steps.counterLabel.text == counter(1, of: 3) }
        steps.listButton.sendActions(for: .touchUpInside)

        list.tableView(list.table, didSelectRowAt: IndexPath(row: 2, section: 0))
        XCTAssertTrue(list.isHidden, "a tap on a row leaves the list")
        XCTAssertFalse(table.isHidden)
        XCTAssertEqual(steps.counterLabel.text, counter(3, of: 3))
        XCTAssertFalse(steps.olderButton.isEnabled)
        XCTAssertTrue(steps.newerButton.isEnabled)
        waitOnTheState("the message of the row does not glow, or another one does") { glowingRows(in: table) == [oldest] }

        steps.listButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(list.current, 2, "the list does not open at the row the steps stand at")
        list.table.layoutIfNeeded()
        XCTAssertTrue((list.table.indexPathsForVisibleRows ?? []).contains(IndexPath(row: 2, section: 0)))
        XCTAssertTrue(SearchListTestLooks.same(list.table.cellForRow(at: IndexPath(row: 2, section: 0))?.backgroundColor,
                                               KQColor.selected), "the row the steps stand at is not on selected")
    }

    /// KHANDAQ (APP-13 i20, docs/SPOKEN.md section 4): a tap on a row of the list, the person's step, takes VoiceOver's
    /// focus to its message in the feed as it glows; the query as typed took it nowhere.
    func testARowOfTheListTakesVoiceOversFocusToItsMessage() throws {
        let reader = listenToTheLog()
        let (screen, _) = try openWithThreeMatches()
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let list = screen.searchStepper.list
        let table = try XCTUnwrap(screen.tableView)
        let newest = try XCTUnwrap(row(showing: "I will bring the tea.", in: screen))
        let oldest = try XCTUnwrap(row(showing: "Shall we have tea after maghrib?", in: screen))
        waitOnTheState("the newest match does not glow, or another one does") { glowingRows(in: table) == [newest] }
        settle(for: 0.3)
        XCTAssertEqual(reader.moves.count, 0, "the query as typed moved VoiceOver's focus")
        steps.listButton.sendActions(for: .touchUpInside)

        list.tableView(list.table, didSelectRowAt: IndexPath(row: 2, section: 0))
        waitOnTheState("the row does not take VoiceOver's focus to its message") { reader.moves.count == 1 }
        let cell = try XCTUnwrap(table.cellForRow(at: IndexPath(row: oldest, section: 0)))
        XCTAssertTrue(reader.moves[0] === cell, "the row took the focus elsewhere than to its message")
        XCTAssertEqual(reader.others, [])
    }

    /// Up while the list shows: its message in the feed, the list gone.
    func testAStepTakesTheListAwayAndShowsItsMessageInTheFeed() throws {
        let (screen, _) = try openWithThreeMatches()
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let list = screen.searchStepper.list
        let table = try XCTUnwrap(screen.tableView)
        let twice = try XCTUnwrap(row(showing: "Green tea or black tea?", in: screen))
        waitOnTheState("the counter does not stand at the newest of three") { steps.counterLabel.text == counter(1, of: 3) }
        steps.listButton.sendActions(for: .touchUpInside)

        steps.olderButton.sendActions(for: .touchUpInside)
        XCTAssertTrue(list.isHidden, "a step leaves the list")
        XCTAssertFalse(table.isHidden)
        XCTAssertEqual(steps.counterLabel.text, counter(2, of: 3))
        waitOnTheState("the message of the step does not glow, or another one does") { glowingRows(in: table) == [twice] }
    }

    /// VoiceOver's escape takes the list away first, and the search stays; Cancel closes the search and the list.
    func testEscapeTakesTheListAwayFirstAndCancelClosesTheSearchWithIt() throws {
        let (screen, _) = try openWithThreeMatches()
        let search = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let list = screen.searchStepper.list
        let table = try XCTUnwrap(screen.tableView)
        waitOnTheState("the counter does not stand at the newest of three") { steps.counterLabel.text == counter(1, of: 3) }

        steps.listButton.sendActions(for: .touchUpInside)
        XCTAssertTrue(list.accessibilityPerformEscape(), "the escape in the list did nothing")
        XCTAssertTrue(list.isHidden)
        XCTAssertFalse(table.isHidden)
        XCTAssertTrue(search.isActive, "the escape closed the search before the list")
        XCTAssertFalse(steps.accessibilityPerformEscape(), "the escape takes away a list that is not there")
        steps.listButton.sendActions(for: .touchUpInside)
        XCTAssertTrue(steps.accessibilityPerformEscape(), "the escape on the steps leaves the list")
        XCTAssertTrue(list.isHidden)

        steps.listButton.sendActions(for: .touchUpInside)
        search.isActive = false
        waitOnTheState("Cancel did not close the search") { !search.isActive && screen.messageSearchController == nil }
        XCTAssertTrue(list.isHidden, "Cancel left the list")
        XCTAssertFalse(table.isHidden, "the feed is not drawn once the search closed")
        XCTAssertNil(screen.view.accessibilityElements)
        XCTAssertFalse(screen.searchStepper.listShown)
        XCTAssertEqual(steps.listButton.accessibilityLabel, String(localized: "chat_search_show_list"))
    }

    /// The list follows the query: what a new one finds, the newest the steps stand at; empty at once for a query of
    /// white space alone, and empty with Nothing found for one that finds nothing, and it stays.
    func testTheListFollowsTheQueryAndIsEmptyWhileItFindsNothing() throws {
        let (screen, _) = try openWithThreeMatches()
        let search = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        let list = screen.searchStepper.list
        waitOnTheState("the counter does not stand at the newest of three") { steps.counterLabel.text == counter(1, of: 3) }
        steps.listButton.sendActions(for: .touchUpInside)

        search.searchBar.text = "Line"
        screen.updateSearchResults(for: search)
        waitOnTheState("the list does not show what the new query finds") {
            (0..<list.count).compactMap { list.row?($0)?.words } == ["Line 3", "Line 2", "Line 1"]
        }
        XCTAssertEqual(list.current, 0)
        XCTAssertEqual(list.query, "Line")
        XCTAssertFalse(list.isHidden)

        search.searchBar.text = "   "
        screen.updateSearchResults(for: search)
        XCTAssertEqual(list.count, 0, "a query that looks for nothing lists")

        search.searchBar.text = "zzqxj"
        screen.updateSearchResults(for: search)
        waitOnTheState("Nothing found is not said") {
            steps.counterLabel.text == String(localized: "global_search_no_results")
        }
        XCTAssertEqual(list.count, 0)
        XCTAssertFalse(list.isHidden, "the list goes by itself")
        XCTAssertTrue(screen.searchStepper.listShown)
    }

    /// A tap on the pinned strip moves the feed: the list goes first, so the pinned message shows.
    func testTheListGoesBeforeThePinnedStripMovesTheFeed() throws {
        let (screen, messages) = try openWithThreeMatches()
        _ = try openSearch(on: screen, query: "tea")
        let steps = screen.searchStepper.bar
        waitOnTheState("the counter does not stand at the newest of three") { steps.counterLabel.text == counter(1, of: 3) }
        steps.listButton.sendActions(for: .touchUpInside)
        XCTAssertTrue(screen.searchStepper.listShown)
        // The pins the strip shows, as the screen keeps them while it is open; the store of the profile is not written.
        screen.pins = ChatPins(ids: [try XCTUnwrap(messages[0].uniqueIdentifier)])
        screen.pinnedBannerTapped()
        XCTAssertFalse(screen.searchStepper.listShown, "the strip moved the feed under the list")
        XCTAssertFalse(screen.tableView.isHidden)
    }

    /// Three messages of eight say "tea": the newest, ours; the fifth from it, Yusuf's, twice; the oldest, Maryam's. The
    /// screen, and the three messages from the oldest.
    private func openWithThreeMatches() throws -> (ChatGroupController, [OCTMessageAbstract]) {
        let (chat, realmManager) = try group()
        var found: [OCTMessageAbstract] = []
        try inOneWrite(realmManager) {
            let oldest = try store("Shall we have tea after maghrib?", at: lastRead - 3_600, in: chat, realmManager, peer: 7)
            oldest.messageText?.groupPeerName = "Maryam"
            try store("Where?", at: lastRead - 3_500, in: chat, realmManager, messageId: 40)
            try store("At the hall", at: lastRead - 3_400, in: chat, realmManager, peer: 7)
            let twice = try store("Green tea or black tea?", at: lastRead - 3_000, in: chat, realmManager, peer: 8)
            twice.messageText?.groupPeerName = "Yusuf"
            for line in 1...3 {
                try store("Line \(line)", at: lastRead - 2_000 + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
            }
            let newest = try store("I will bring the tea.", at: lastRead - 10, in: chat, realmManager, messageId: 41)
            found = [oldest, twice, newest]
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        UIView.setAnimationsEnabled(false)
        return (screen, found)
    }

    /// Opens the search as its button in the header does, and types `query` into its field.
    private func openSearch(on screen: ChatGroupController, query: String) throws -> UISearchController {
        screen.groupSearchButtonPressed()
        settle(for: 0.8)
        let search = try XCTUnwrap(screen.messageSearchController, "the button opened no search")
        XCTAssertTrue(search.isActive, "the search did not open")
        search.searchBar.text = query
        screen.updateSearchResults(for: search)
        settle(for: 0.3)
        return search
    }

    /// "2 of 3" in the language of the app.
    private func counter(_ match: Int, of count: Int) -> String {
        return String(localized: "chat_search_counter_format", match, count)
    }

    /// The rows on screen that glow.
    private func glowingRows(in table: UITableView) -> [Int] {
        return table.visibleCells.filter { AirBubbleLight.glows(on: $0) }
            .compactMap { table.indexPath(for: $0)?.row }
            .sorted()
    }

    /// The row of the feed that shows the text `text`, among the messages it loaded.
    private func row(showing text: String, in screen: ChatGroupController) -> Int? {
        return (0..<screen.displayableRowCount()).first {
            screen.messageEntry(atDisplayIndex: $0).message.messageText?.text == text
        }
    }
}

/// KHANDAQ (APP-13 i20): VoiceOver as the log tells it where its focus goes (ChatReplyController.post): its moves, in
/// order, and what else it was told.
final class LogFocusReader {
    private(set) var moves: [UIView?] = []
    private(set) var others: [String] = []

    func hear(_ notification: UIAccessibilityNotifications, _ argument: Any?) {
        guard notification == UIAccessibilityLayoutChangedNotification else {
            others.append("\(notification): \(String(describing: argument))")
            return
        }
        moves.append(argument as? UIView)
    }
}

extension XCTestCase {
    /// Listens to the log through ChatReplyController.post, VoiceOver running for it, until the test ends.
    func listenToTheLog() -> LogFocusReader {
        let reader = LogFocusReader()
        let postBefore = ChatReplyController.post
        let runningBefore = ChatReplyController.voiceOverRunning
        ChatReplyController.post = { notification, argument in
            reader.hear(notification, argument)
        }
        ChatReplyController.voiceOverRunning = {
            return true
        }
        addTeardownBlock {
            ChatReplyController.post = postBefore
            ChatReplyController.voiceOverRunning = runningBefore
        }
        return reader
    }
}

/// The group screen's delegate in a test: nothing to open.
private final class QuietGroupScreenDelegate: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

/**
 KHANDAQ (inbox #62): the dossier shows the person's own words in full, under the name and across the column.
 KHANDAQ (redesign v2, C08 `contact`): the kit's contact profile page: the person in the middle, their words in full
 under the name, Rename as the pencil of the bar, the parts in the kit's order.
 */
final class AirDossierHeadTests: XCTestCase {
    func testTheWholeStatusShowsUnderTheNameAcrossTheColumn() throws {
        let words = "QA Own Name\n" + String(repeating: "Back after the evening prayer, write and I answer then. ", count: 4)
        let dossier = AirDossierView(frame: CGRect(x: 0, y: 0, width: 402, height: 874))
        dossier.configure(AirDossierHeadTests.content(statusMessage: words))
        dossier.open()
        dossier.layoutIfNeeded()

        let labels = AirDossierHeadTests.labels(in: dossier)
        let status = try XCTUnwrap(labels.first { $0.text == words }, "the dossier shows no status")
        XCTAssertFalse(status.isHidden)
        XCTAssertEqual(status.numberOfLines, 0, "the status is cut to \(status.numberOfLines) lines")
        // The height the whole text takes at the width it has.
        let whole = UILabel()
        whole.font = status.font
        whole.numberOfLines = 0
        whole.text = words
        let needed = whole.sizeThatFits(CGSize(width: status.bounds.width, height: .greatestFiniteMagnitude)).height
        XCTAssertGreaterThanOrEqual(status.bounds.height + 1, needed, "the status is cut")

        let name = try XCTUnwrap(labels.first { $0.text == "QA Contact" })
        let statusFrame = status.convert(status.bounds, to: dossier)
        let nameFrame = name.convert(name.bounds, to: dossier)
        XCTAssertGreaterThanOrEqual(statusFrame.minY, nameFrame.maxY - 1, "the status is not under the name")
        XCTAssertEqual(statusFrame.midX, nameFrame.midX, accuracy: 1, "the name and the status do not share the middle")
        XCTAssertGreaterThan(statusFrame.width, 402 - 2 * KQSpace.x16 - 2, "the status does not run across the column")
    }

    /// Rename is the pencil of the bar the page takes from the conversation, and the conversation gets its bar back.
    func testRenameIsThePencilOfThePagesBar() throws {
        let dossier = AirDossierView(frame: CGRect(x: 0, y: 0, width: 402, height: 874))
        dossier.configure(AirDossierHeadTests.content(statusMessage: ""))
        let item = UINavigationItem()
        let chatTitle = UIBarButtonItem(title: "QA Contact", style: .plain, target: nil, action: nil)
        let search = UIBarButtonItem(barButtonSystemItem: .search, target: nil, action: nil)
        item.leftBarButtonItems = [chatTitle]
        item.rightBarButtonItems = [search]
        dossier.takeBar(of: item)
        XCTAssertTrue(item.hidesStackBack)
        XCTAssertEqual(item.leftBarButtonItems?.first?.accessibilityIdentifier, "air.chat.dossier.close")
        XCTAssertEqual((item.titleView as? AirBarTitle)?.text, String(localized: "air_dossier_page_title"))
        let rename = try XCTUnwrap(item.rightBarButtonItems?.first)
        XCTAssertEqual(rename.accessibilityIdentifier, "air.chat.dossier.rename")
        XCTAssertEqual(rename.accessibilityLabel, String(localized: "air_dossier_rename"))
        var renamed = 0
        dossier.onRename = { renamed += 1 }
        _ = (rename.target as? NSObject)?.perform(try XCTUnwrap(rename.action))
        XCTAssertEqual(renamed, 1)

        dossier.close {}
        XCTAssertTrue(item.leftBarButtonItems?.first === chatTitle)
        XCTAssertTrue(item.rightBarButtonItems?.first === search)
        XCTAssertNil(item.titleView)
        XCTAssertFalse(item.hidesStackBack)
    }

    /// The parts in the kit's order: the person, the actions, Link, the rows, Key, the danger rows; the actions call
    /// their handlers, Open chat closes the page.
    func testThePageHasTheKitsPartsInOrder() throws {
        let dossier = AirDossierView(frame: CGRect(x: 0, y: 0, width: 402, height: 2000))
        dossier.configure(AirDossierHeadTests.content(statusMessage: "Back in the evening"))
        dossier.layoutIfNeeded()
        func top(_ identifier: String) throws -> CGFloat {
            let view = try XCTUnwrap(AirDossierHeadTests.view(identifier, in: dossier), identifier)
            return view.convert(view.bounds, to: dossier).minY
        }
        let order = ["air.chat.dossier.tile", "air.chat.dossier.name", "air.chat.dossier.presence", "air.chat.dossier.openChat",
                     "air.chat.dossier.video", "air.chat.dossier.link", "air.chat.dossier.notify", "air.chat.dossier.key",
                     "air.chat.dossier.copy", "air.chat.dossier.qr", "air.chat.dossier.clear", "air.chat.dossier.block",
                     "air.chat.dossier.remove"]
        let tops = try order.map { try top($0) }
        XCTAssertEqual(tops, tops.sorted(), "the parts are not in the kit's order")
        XCTAssertEqual(try top("air.chat.dossier.openChat"), try top("air.chat.dossier.call"), accuracy: 0.5)
        XCTAssertEqual(try top("air.chat.dossier.video"), try top("air.chat.dossier.attachments"), accuracy: 0.5)
        let openChat = try XCTUnwrap(AirDossierHeadTests.control("air.chat.dossier.openChat", in: dossier) as? AirButton)
        XCTAssertEqual(openChat.backgroundColor, KQColor.accent)

        var events: [String] = []
        dossier.onClose = { events.append("close") }
        dossier.onCall = { events.append("call") }
        dossier.onVideoCall = { events.append("video") }
        dossier.onAttachments = { events.append("files") }
        for identifier in ["air.chat.dossier.openChat", "air.chat.dossier.call", "air.chat.dossier.video",
                           "air.chat.dossier.attachments"] {
            AirDossierHeadTests.control(identifier, in: dossier)?.sendActions(for: .touchUpInside)
        }
        XCTAssertEqual(events, ["close", "call", "video", "files"])
        XCTAssertTrue(dossier.accessibilityViewIsModal)
        XCTAssertTrue(dossier.accessibilityPerformEscape())
        XCTAssertEqual(events.last, "close")
    }

    fileprivate static func view(_ identifier: String, in root: UIView) -> UIView? {
        for subview in root.subviews {
            if subview.accessibilityIdentifier == identifier {
                return subview
            }
            if let found = view(identifier, in: subview) {
                return found
            }
        }
        return nil
    }

    fileprivate static func content(statusMessage: String) -> AirDossierContent {
        let initials = AirInitials.from("QA Contact")
        return AirDossierContent(name: "QA Contact",
                                 statusMessage: statusMessage,
                                 tile: .person(initials: initials, tone: 0),
                                 photo: nil,
                                 initials: initials,
                                 link: .direct,
                                 linkText: String(localized: "air_dossier_link_direct"),
                                 notifications: String(localized: "air_dossier_push_off"),
                                 notifyValue: String(localized: "chat_notify_value_on"),
                                 verification: String(localized: "air_dossier_not_verified"),
                                 isVerified: false,
                                 key: String(repeating: "A", count: 64))
    }

    fileprivate static func labels(in view: UIView) -> [UILabel] {
        return view.subviews.flatMap { subview -> [UILabel] in
            ((subview as? UILabel).map { [$0] } ?? []) + labels(in: subview)
        }
    }

    fileprivate static func control(_ identifier: String, in view: UIView) -> UIControl? {
        for subview in view.subviews {
            if let found = subview as? UIControl, found.accessibilityIdentifier == identifier {
                return found
            }
            if let found = control(identifier, in: subview) {
                return found
            }
        }
        return nil
    }
}

/**
 KHANDAQ (task 19C, CNT-12): Clear history in a contact's dossier, as a group's dossier has it and as Android and the
 desktop do: a button in the danger colour before Block and Remove, which hands its question to the conversation.
 */
final class ContactClearHistoryTests: XCTestCase {
    func testTheDossierHasClearHistoryInTheDangerColourBeforeBlockAndRemove() throws {
        let dossier = AirDossierView(frame: CGRect(x: 0, y: 0, width: 402, height: 874))
        dossier.configure(AirDossierHeadTests.content(statusMessage: ""))
        dossier.open()
        dossier.layoutIfNeeded()

        let verb = String(localized: "air_dossier_clear_history")
        // KHANDAQ (redesign v2, C08 `contact`): a row in the danger colour of the page's last card.
        let clear = try XCTUnwrap(AirDossierHeadTests.control("air.chat.dossier.clear", in: dossier) as? AirSettingRow,
                                  "the dossier has no Clear history")
        XCTAssertEqual(clear.titleLabel.text, verb)
        XCTAssertEqual(clear.titleLabel.textColor, KQColor.danger)
        let block = try XCTUnwrap(AirDossierHeadTests.control("air.chat.dossier.block", in: dossier))
        XCTAssertLessThanOrEqual(clear.convert(clear.bounds, to: dossier).maxY,
                                 block.convert(block.bounds, to: dossier).minY + 1, "Clear history is not before Block")

        var asked = 0
        dossier.onClearHistory = { asked += 1 }
        dossier.onRemove = { XCTFail("Remove ran") }
        dossier.onBlock = { XCTFail("Block ran") }
        clear.sendActions(for: .touchUpInside)
        XCTAssertEqual(asked, 1)
    }

    /// The verb is a group's Clear history in every language; the question says the other person keeps theirs.
    func testTheWordsAreTheVerbOfAGroupsClearHistoryInEveryLanguage() throws {
        for language in ["en", "ru", "ar", "zh"] {
            let path = try XCTUnwrap(Bundle.main.path(forResource: language, ofType: "lproj"), "no \(language).lproj")
            let bundle = try XCTUnwrap(Bundle(path: path))
            func words(_ key: String) -> String {
                return bundle.localizedString(forKey: key, value: nil, table: nil)
            }
            XCTAssertEqual(words("air_dossier_clear_history"), words("air_group_clear_history"), language)
            for key in ["air_dossier_clear_history_title", "air_dossier_clear_history_message"] {
                XCTAssertNotEqual(words(key), key, "\(key) in \(language)")
                XCTAssertFalse(words(key).isEmpty, "\(key) in \(language)")
            }
        }
    }
}

/**
 KHANDAQ (tester #9700, 24.12.2026): the code of a contact's key, opened by the row QR code of their dossier, stood
 under the title "My QR code", as if the key under it were your own. It is titled by the word of that row, its heading
 naming whose key it is, in English and in Russian, the tester's language. The chat stands in the app's stack, in a
 window of the app's scene.
 */
final class ContactKeyCodeTests: XCTestCase {
    private static let key = String(repeating: "1A5A", count: 16)

    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var savedLanguage: Any?
    private var savedLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedLanguages = UserDefaults.standard.object(forKey: AppLanguage.systemLanguagesKey)
    }

    override func tearDown() {
        closeTheWindow()
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedLanguages, forKey: AppLanguage.systemLanguagesKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testTheCodeOfAContactsKeyIsTitledByTheRowThatOpensIt() throws {
        for language in ["en", "ru"] {
            AppLanguage.set(language)
            let (stack, screen) = try chatWithAmina()
            let row = try openTheQRCode(of: screen, language)
            XCTAssertTrue(turn { stack.topViewController is QRViewerController && stack.transitionCoordinator == nil },
                          "\(language): the code did not come")
            let code = try XCTUnwrap(stack.topViewController as? QRViewerController, language)
            XCTAssertEqual(code.title, row.accessibilityLabel, "\(language): not the row's word")
            XCTAssertEqual(code.title, String(localized: "air_dossier_qr"), language)
            XCTAssertNotEqual(code.title, String(localized: "qr_screen_title"), "\(language): titled as your own code")
            XCTAssertEqual(code.codeView.text, ContactKeyCodeTests.key, "\(language): not the contact's key")
            let heading = AirDossierHeadTests.labels(in: code.view)
                .first { $0.accessibilityIdentifier == "air.qr.heading" }
            XCTAssertEqual(heading?.text, String(localized: "air_qr_key_heading_format", NameDisplay.isolate("Amina")),
                           "\(language): the heading does not name whose key it is")
            closeTheWindow()
        }
    }

    /// KHANDAQ (tester #9700): a swipe back from the code over the dossier runs its course. While it runs, the swipe
    /// that drives it stays on: the dossier, back in the window under it, does not turn it off (UIKit then left the
    /// transition at its start, every touch off). Given up, the code stands with the swipe on; taken, the chat is back
    /// with its dossier open, which holds the swipe again, and gives it back as it closes. The swipe is driven by hand,
    /// as a finger drives UIKit's (StackGuardTests).
    func testASwipeBackFromTheCodeOverTheDossierRunsItsCourse() throws {
        AppLanguage.set("en")
        let (stack, screen) = try chatWithAmina()
        let edge = try XCTUnwrap(stack.interactivePopGestureRecognizer, "the stack has no swipe back")
        _ = try openTheQRCode(of: screen, "en")
        XCTAssertTrue(turn { stack.topViewController is QRViewerController && stack.transitionCoordinator == nil },
                      "the code did not come")
        XCTAssertTrue(turn { edge.isEnabled }, "the code came without the swipe back")
        defer {
            stack.delegate = nil
        }
        for takes in [false, true] {
            let way = takes ? "taken" : "given up"
            let swipe = HandSwipeBack()
            stack.delegate = swipe
            _ = stack.popViewController(animated: true)
            XCTAssertTrue(turn { swipe.began }, "\(way): the swipe did not begin")
            swipe.interaction.update(takes ? 0.6 : 0.3)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
            XCTAssertNotNil(stack.transitionCoordinator, "\(way): the swipe ended by itself")
            XCTAssertTrue(edge.isEnabled, "\(way): the dossier turned off the swipe that drives the way back")
            if takes {
                swipe.interaction.finish()
            }
            else {
                swipe.interaction.cancel()
            }
            XCTAssertTrue(turn { stack.transitionCoordinator == nil && !stack.isChangingStack },
                          "\(way): the swipe did not end")
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
            if takes {
                XCTAssertTrue(stack.topViewController === screen, "taken: the chat is not back")
                XCTAssertFalse(edge.isEnabled, "taken: the dossier does not hold the swipe again")
            }
            else {
                XCTAssertTrue(stack.topViewController is QRViewerController, "given up: the code went")
                XCTAssertTrue(edge.isEnabled, "given up: the code stands without the swipe back")
            }
        }
        let close = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?
            .first { $0.accessibilityIdentifier == "air.chat.dossier.close" }, "the dossier is not open")
        _ = (close.target as? NSObject)?.perform(try XCTUnwrap(close.action))
        XCTAssertTrue(turn { edge.isEnabled }, "the dossier closed and kept the swipe off")
    }

    // MARK: - Helpers

    /// Opens the dossier by a tap on the title of the chat, then the code by a tap on the dossier's row QR code, as a
    /// finger gives them; the row.
    private func openTheQRCode(of screen: ChatPrivateController, _ language: String) throws -> UIControl {
        let title = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?
            .compactMap { $0.customView as? ChatPrivateTitleView }.first, "\(language): the chat has no title")
        title.sendActions(for: .touchUpInside)
        let dossier = try XCTUnwrap(firstView(AirDossierView.self, in: screen.view), "\(language): no dossier")
        dossier.layoutIfNeeded()
        let row = try XCTUnwrap(AirDossierHeadTests.control("air.chat.dossier.qr", in: dossier),
                                "\(language): the dossier has no QR code")
        row.sendActions(for: .touchUpInside)
        return row
    }

    /// The chat with Amina in the app's stack, in a window of the app's scene, come whole, in a profile of the test's
    /// own made from the app's classes (ConversationHintNameTests).
    private func chatWithAmina() throws -> (KhandaqNavigationController, ChatPrivateController) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("contact-key-code-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = ContactKeyCodeTests.key
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        kept += [realmManager, chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        let stack = KhandaqNavigationController(rootViewController: screen)
        window.rootViewController = stack
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        XCTAssertTrue(turn { screen.view.window === window && stack.transitionCoordinator == nil },
                      "the chat did not come")
        return (stack, screen)
    }

    private func closeTheWindow() {
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
    }

    /// Turns the main run loop until `done`, ten seconds at most: a run on a busy machine gets its time.
    private func turn(until done: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(10)
        while !done() {
            guard Date() < deadline else {
                return false
            }
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
        return true
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }
}

/**
 KHANDAQ (inbox #80): the line under the field of a conversation named the person whole, as the header does ("Will go
 now: Isa is online" had left two devices of one person, "Isa Windows" and "Isa MacOS", the same "Isa"). Task 19A: it
 says nothing of the person any more, online or not; their presence is the line under the name in the title.
 */
final class ConversationHintNameTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var screen: ChatPrivateController?
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        // While our own node is not online the line speaks of it instead of the person.
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        // The screen goes first: as it goes, its field ends the typing through the submanagers it holds weakly.
        screen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        AirSelfNetwork.update(ownNode)
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testTheLineSaysNothingOfAPersonOnline() throws {
        let hint = try hint(ofAConversationWith: "Isa Windows", connection: .UDP)
        XCTAssertEqual(hint, AirComposeHint.none)
    }

    func testTheLineSaysNothingOfAPersonOffline() throws {
        let hint = try hint(ofAConversationWith: "Isa MacOS", connection: .none)
        XCTAssertEqual(hint, AirComposeHint.none)
    }

    // MARK: - Helpers

    /// The line under the field of a conversation with one contact, in a profile of the test's own made from the
    /// app's classes (OwnCaptionOrderTests), once the screen has loaded.
    private func hint(ofAConversationWith name: String, connection: OCTToxConnectionStatus) throws -> AirComposeHint {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("conversation-hint-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = name
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        friend.connectionStatus = connection
        friend.isConnected = connection != .none
        // Seen two days ago: past the day in which a contact only reads as connecting while our own links settle.
        friend.lastSeenOnlineInterval = Date().timeIntervalSince1970 - 2 * 86400
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        self.screen = screen
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        let field = try XCTUnwrap(firstView(ChatInputView.self, in: screen.view), "the conversation has no field")
        return try XCTUnwrap(field.hintView, "the field has no line under it").hint
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }
}

/// The swipe back of ContactKeyCodeTests: a pop the test drives by hand, as a finger drives UIKit's, to give up or to
/// take (StackGuardTests' SwipeBack).
private final class HandSwipeBack: NSObject, UINavigationControllerDelegate, UIViewControllerAnimatedTransitioning {
    let interaction = UIPercentDrivenInteractiveTransition()
    private(set) var began = false

    func navigationController(_ navigationController: UINavigationController,
                              animationControllerFor operation: UINavigationControllerOperation,
                              from fromVC: UIViewController,
                              to toVC: UIViewController) -> UIViewControllerAnimatedTransitioning? {
        return operation == .pop ? self : nil
    }

    func navigationController(_ navigationController: UINavigationController,
                              interactionControllerFor animationController: UIViewControllerAnimatedTransitioning)
        -> UIViewControllerInteractiveTransitioning? {
        return interaction
    }

    func transitionDuration(using transitionContext: UIViewControllerContextTransitioning?) -> TimeInterval {
        return 0.3
    }

    func animateTransition(using transitionContext: UIViewControllerContextTransitioning) {
        began = true
        guard let from = transitionContext.view(forKey: .from), let to = transitionContext.view(forKey: .to),
              let coming = transitionContext.viewController(forKey: .to) else {
            transitionContext.completeTransition(false)
            return
        }
        to.frame = transitionContext.finalFrame(for: coming)
        transitionContext.containerView.insertSubview(to, belowSubview: from)
        UIView.animate(withDuration: transitionDuration(using: transitionContext), delay: 0, options: .curveLinear,
                       animations: {
            from.transform = CGAffineTransform(translationX: from.bounds.width, y: 0)
        }, completion: { _ in
            from.transform = .identity
            let givenUp = transitionContext.transitionWasCancelled
            if givenUp {
                // As UIKit's own swipe back: the screen that was to come leaves the window again.
                to.removeFromSuperview()
            }
            transitionContext.completeTransition(!givenUp)
        })
    }
}

private final class QuietConversationDelegate: ChatPrivateControllerDelegate {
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
 KHANDAQ (UX-1, NET-01): a conversation open while our own node goes off: the line under the name says the state of our
 node in place of the person's presence, though toxcore still counts her link; the text toxcore took
 while she was online leaves the log for the tray, in transit; the line under the field says our node. All of it on the
 screen as it is, without opening it again, and back at once when our node is.
 */
final class OwnNodeConversationTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var screen: ChatPrivateController?
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        // The screen goes first: as it goes, its field ends the typing through the submanagers it holds weakly.
        screen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        AirSelfNetwork.update(ownNode)
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testTheOpenConversationLosesThePresenceWithOurOwnNodeAndHasItBackAtOnce() throws {
        let screen = try conversation()
        let title = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first,
                                  "the conversation has no title")
        let tray = try XCTUnwrap(firstView(AirTrayView.self, in: screen.view), "the conversation has no tray")
        let hint = try XCTUnwrap(firstView(ChatInputView.self, in: screen.view)?.hintView, "the field has no line under it")
        let online = title.presence
        XCTAssertEqual(online, "online")
        XCTAssertEqual(try logTexts(screen), ["Salam"], "a text toxcore took stands in the log while she is online")
        XCTAssertEqual(tray.items, [])
        XCTAssertEqual(hint.hint.text, "", "the line under the field says nothing of her presence (task 19A)")

        let states: [(AirNetworkState, String, String)] = [
            (.offline, "No network", "air_compose_hint_self_offline"),
            (.connecting, "Connecting", "air_compose_hint_self_connecting"),
            (.restricted, "No connection through this internet", "air_compose_hint_self_connecting"),
        ]
        for (own, ownTitle, hintKey) in states {
            ownNodeBecomes(own)
            XCTAssertEqual(title.presence, ownTitle, "\(own)")
            XCTAssertEqual(try logTexts(screen), [], "\(own)")
            XCTAssertEqual(tray.items.map { $0.text }, ["Salam"], "\(own)")
            XCTAssertEqual(tray.items.map { $0.status }, [.transit], "\(own)")
            XCTAssertEqual(hint.hint.text, String(localized: hintKey), "\(own)")
        }

        ownNodeBecomes(.direct)
        XCTAssertEqual(title.presence, online)
        XCTAssertEqual(try logTexts(screen), ["Salam"])
        XCTAssertEqual(tray.items, [])
        XCTAssertEqual(hint.hint.text, "")
    }

    // MARK: - Helpers

    /// Our own node goes to `state`, as the session tells every screen; the screen hears of it on the main loop.
    private func ownNodeBecomes(_ state: AirNetworkState) {
        AirSelfNetwork.update(state)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
    }

    /// A conversation with Amina, online with a direct link, and a text of ours toxcore took a minute ago, with no receipt
    /// yet, in a profile of the test's own made from the app's classes (OwnCaptionOrderTests), loaded and laid out.
    private func conversation() throws -> ChatPrivateController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("own-node-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "4C7C", count: 16)
        friend.capabilities2 = ""
        friend.connectionStatus = .UDP
        friend.isConnected = true
        friend.lastSeenOnlineInterval = Date().timeIntervalSince1970 - 2 * 86400
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970 - 60
        message.sortTimestamp = message.dateInterval
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = "Salam"
        messageText.isDelivered = false
        messageText.messageId = 5
        message.messageText = messageText
        realm.add(message)
        chat.lastReadDateInterval = Date().timeIntervalSince1970
        try realm.commitWriteTransaction()

        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        self.screen = screen
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        return screen
    }

    /// The texts in the log, newest first.
    private func logTexts(_ screen: ChatPrivateController) throws -> [String] {
        let table = try XCTUnwrap(firstView(UITableView.self, in: screen.view), "the conversation has no log")
        return (0..<table.numberOfRows(inSection: 0)).map { screen.messageEntry(atDisplayIndex: $0).message.messageText?.text ?? "" }
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }
}

/**
 KHANDAQ (19.12.2026, design/DESIGN.md "In transit tray"; found by dsg-chat on Android): the tray's own Cancel sending of
 the text whose edit is open calls the text off and ends the edit at once, the field keeping its words, as the tray of
 Android does and as the edit of a message that goes at its end ends (task 31). Before, the plate of the edit stood until
 Save said the message was gone.
 */
final class TrayCancelOfAnEditedTextTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var screen: ChatPrivateController?
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        // The screen goes first: as it goes, its field ends the typing through the submanagers it holds weakly.
        screen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        AirSelfNetwork.update(ownNode)
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testCancelSendingFromTheTrayEndsTheEditOfThatText() throws {
        let (screen, message, other) = try conversation()
        let tray = try XCTUnwrap(firstView(AirTrayView.self, in: screen.view), "the conversation has no tray")
        let field = try XCTUnwrap(firstView(ChatInputView.self, in: screen.view), "the conversation has no field")
        let plate = try XCTUnwrap(firstView(ChatReplyPreviewView.self, in: screen.view), "the conversation has no plate")
        let id: String = message.uniqueIdentifier
        let otherId: String = other.uniqueIdentifier
        XCTAssertEqual(Set(tray.items.map { $0.id }), [id, otherId], "the texts do not wait in the tray")

        tray.onItemAction?(id, .edit)
        settle()
        XCTAssertTrue(field.editsMessage, "the tray's pencil opened no edit")
        XCTAssertEqual(field.text, "Salam")
        XCTAssertFalse(plate.isHidden)
        field.text = "Salam, all"

        // Another text called off leaves the edit alone.
        tray.onItemAction?(otherId, .cancel)
        settle()
        XCTAssertTrue(other.isInvalidated, "the other text was not called off")
        XCTAssertTrue(field.editsMessage, "calling off another text ended the edit")
        XCTAssertFalse(plate.isHidden)

        tray.onItemAction?(id, .cancel)
        settle()
        XCTAssertTrue(message.isInvalidated, "the text was not called off")
        XCTAssertFalse(field.editsMessage, "the edit of the text called off stands")
        XCTAssertTrue(plate.isHidden, "the plate of the edit stands over the field")
        XCTAssertEqual(field.text, "Salam, all", "the words of the edit were lost")
        XCTAssertEqual(tray.items, [])
    }

    /// KHANDAQ (APP-13 i12, docs/SPOKEN.md section 5): VoiceOver's action Edit is on every entry of the tray; on a text
    /// that left without its receipt, which no edit changes, it opens no edit and says so after what VoiceOver says of
    /// the action, where it was said over it.
    func testEditOfATextThatLeftSaysItCannotAfterWhatVoiceOverSays() throws {
        let (screen, message, _) = try conversation()
        let tray = try XCTUnwrap(firstView(AirTrayView.self, in: screen.view), "the conversation has no tray")
        let field = try XCTUnwrap(firstView(ChatInputView.self, in: screen.view), "the conversation has no field")
        let id: String = message.uniqueIdentifier
        // It left: toxcore gave it its number, and no receipt came.
        let realm = try XCTUnwrap(message.realm)
        realm.beginWriteTransaction()
        message.messageText?.messageId = 7
        try realm.commitWriteTransaction()
        settle()
        XCTAssertTrue(tray.items.contains { $0.id == id }, "the text that left does not wait in the tray")
        var told: [(UIAccessibilityNotifications, Any?)] = []
        let before = ChatPrivateController.post
        ChatPrivateController.post = { told.append(($0, $1)) }
        defer {
            ChatPrivateController.post = before
        }
        tray.onItemAction?(id, .edit)
        settle()
        XCTAssertFalse(field.editsMessage, "an edit opened on a text that left")
        XCTAssertEqual(told.map { $0.0 }, [UIAccessibilityAnnouncementNotification])
        let words = TheirVideosAskedFor.queued(String(localized: "air_tray_edit_unavailable"))
        XCTAssertTrue((told.first?.1 as? NSAttributedString)?.isEqual(to: words) ?? false,
                      "that it cannot was said over what VoiceOver was saying")
    }

    // MARK: - Helpers

    private func settle() {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        screen?.view.layoutIfNeeded()
    }

    /// A conversation with Amina, away, and two texts of ours that never left, in the tray, in a profile of the test's own
    /// made from the app's classes (OwnNodeConversationTests), loaded and laid out.
    private func conversation() throws -> (ChatPrivateController, OCTMessageAbstract, OCTMessageAbstract) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("tray-cancel-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "7A7A", count: 16)
        friend.capabilities2 = ""
        friend.connectionStatus = .none
        friend.isConnected = false
        friend.lastSeenOnlineInterval = Date().timeIntervalSince1970 - 3600
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        var texts: [OCTMessageAbstract] = []
        for (words, ago) in [("Salam", 120.0), ("On my way", 60.0)] {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = Date().timeIntervalSince1970 - ago
            message.sortTimestamp = message.dateInterval
            let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = words
            messageText.isDelivered = false
            messageText.messageId = -1
            message.messageText = messageText
            realm.add(message)
            texts.append(message)
        }
        chat.lastReadDateInterval = Date().timeIntervalSince1970
        try realm.commitWriteTransaction()

        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        self.screen = screen
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        settle()
        return (screen, texts[0], texts[1])
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }
}

/**
 KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5; Android's AirChatSpeech.notSent, A-06): a text toxcore refuses as it
 goes waits over the field with Retry, and is said so: "not sent" and the start of its words, once, after what
 VoiceOver says of Send. It changed in silence; only a Retry that failed said "not sent". The chats of the test refuse
 every text (RefusingChats), in a profile of the test's own made from the app's classes as TrayCancelOfAnEditedTextTests
 makes it; what the conversation tells VoiceOver is heard through SpokenGate.post.
 */
final class RefusedTextSpeechTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var screen: ChatPrivateController?
    private var chatId: String?
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var heard: [String] = []

    override func setUp() {
        super.setUp()
        heard = []
        postBefore = SpokenGate.post
        SpokenGate.post = { [weak self] notification, argument in
            self?.heard.append(RefusedTextSpeechTests.words(notification, argument))
        }
    }

    override func tearDown() {
        if let post = postBefore {
            SpokenGate.post = post
        }
        postBefore = nil
        if let chatId = chatId {
            AirFailedSends.shared.removeAll(fromChat: chatId)
        }
        chatId = nil
        // The screen goes first: as it goes, its field ends the typing through the submanagers it holds weakly.
        screen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testATextRefusedAsItGoesSaysNotSentAndItsStartAfterWhatVoiceOverSays() throws {
        let screen = try conversation()
        let chatId = try XCTUnwrap(self.chatId)
        let field = try XCTUnwrap(firstView(ChatInputView.self, in: screen.view), "the conversation has no field")
        field.text = "Salam, see you at five"
        field.delegate?.chatInputViewSendButtonPressed(field)
        settle()
        XCTAssertEqual(AirFailedSends.shared.items(forChat: chatId).map { $0.text }, ["Salam, see you at five"],
                       "the text refused does not wait with Retry")
        XCTAssertEqual(heard, ["said queued: " + String(localized: "air_delivery_failed") + SpokenJoin.current.parts
                                   + "Salam, see you at five"])
    }

    /// What is said of a text not sent: "not sent" and the start of its words on one line, 120 characters at most,
    /// whole characters, as Android's list of chats starts a text (ChatListUiHelper.clip_preview).
    func testWhatIsSaidOfATextNotSentIsItsStartOnOneLine() {
        let failed = String(localized: "air_delivery_failed")
        let english = SpokenJoin.english
        XCTAssertEqual(AirFailedSends.notSentWords("  See you\nat five  ", join: english), failed + ", See you at five")
        XCTAssertEqual(AirFailedSends.notSentWords(" \n ", join: english), failed)
        let long = String(repeating: "word ", count: 40)
        XCTAssertEqual(AirFailedSends.notSentWords(long, join: english),
                       failed + ", " + String(long.prefix(117)) + "...")
        let flag = "\u{1F1F7}\u{1F1FA}"
        XCTAssertEqual(AirFailedSends.notSentWords(String(repeating: flag, count: 130), join: english),
                       failed + ", " + String(repeating: flag, count: 117) + "...")
    }

    // MARK: - Helpers

    private func settle() {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        screen?.view.layoutIfNeeded()
    }

    /// A conversation with Amina, away, and nothing in it, whose chats refuse every text, loaded and laid out.
    private func conversation() throws -> ChatPrivateController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("refused-text-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "5A5A", count: 16)
        friend.capabilities2 = ""
        friend.connectionStatus = .none
        friend.isConnected = false
        friend.lastSeenOnlineInterval = Date().timeIntervalSince1970 - 3600
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        chatId = chat.uniqueIdentifier
        let realm: RLMRealm = realmManager.realm
        let chats = RefusingChats(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        self.screen = screen
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        settle()
        return screen
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }

    /// An announcement as the test hears it: its words, and whether they wait for what is said before them.
    private static func words(_ notification: UIAccessibilityNotifications, _ argument: Any?) -> String {
        guard notification == UIAccessibilityAnnouncementNotification else {
            return "\(notification): \(String(describing: argument))"
        }
        if let words = argument as? NSAttributedString {
            let queued = words.isEqual(to: TheirVideosAskedFor.queued(words.string))
            return (queued ? "said queued: " : "said with other attributes: ") + words.string
        }
        return "said at once: " + ((argument as? String) ?? String(describing: argument))
    }
}

/// The chats of a test that refuse every text, as toxcore refuses one it cannot take: each part fails.
private final class RefusingChats: OCTSubmanagerChatsMock {
    override func sendMessageParts(to chat: OCTChat!,
                                   parts: [String]!,
                                   type: OCTToxMessageType,
                                   successBlock userSuccessBlock: ((OCTMessageAbstract?, Int) -> Void)!,
                                   failureBlock userFailureBlock: ((Error?, Int) -> Void)!) {
        for index in (parts ?? []).indices {
            userFailureBlock?(nil, index)
        }
    }
}

/**
 KHANDAQ (APP-13 i17, docs/SPOKEN.md section 4, the third way; Android's AirRetryFocus, APP-13 a9): Retry of a text not
 sent took VoiceOver's focus away with its bubble, which goes at the press. The focus follows the text, once, within
 2 s of the press and with the conversation in front: refused again, to Retry of the bubble it comes back as, "not
 sent" said after what VoiceOver says there; waiting for the person, to the heading of the tray while it is folded and
 to its entry while it is open; gone to the person, to its row in the log. Later, with another screen over the
 conversation, or with no focus of VoiceOver's on Retry, nothing moves. A refused bubble that stays keeps its views as
 another comes or goes, its words set anew. Conversations with Amina in a profile of the test's own made from the app's
 classes as RefusedTextSpeechTests makes them, on the screen of a window as AirChatSpeechTests shows them; where
 VoiceOver's focus stands and the clock of the wait are the test's (AirRetryFocus.isFocused and now), and where the
 focus goes and what is said are heard through AirRetryFocus.post and SpokenGate.post.
 */
final class RetryFocusTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var screen: ChatPrivateController?
    private var chats: RetryChats?
    private var chatId: String?
    private var ownNode: AirNetworkState = .connecting
    private var spokenBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var focusedBefore: ((UIView) -> Bool)?
    private var movedBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var nowBefore: (() -> TimeInterval)?
    private var activeBefore: (() -> Bool)?

    /// Where VoiceOver's focus stands, as the test says; nil for nowhere.
    private var focus: UIView?
    /// The clock of the wait, in seconds.
    private var clock: TimeInterval = 500
    /// Each move of the focus ("focus") and each announcement, with its words and whether they wait for what is said
    /// before them, in order.
    private var events: [String] = []
    /// Where the moves took the focus, in order.
    private var moves: [UIView] = []

    override func setUp() {
        super.setUp()
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        focus = nil
        clock = 500
        events = []
        moves = []
        spokenBefore = SpokenGate.post
        focusedBefore = AirRetryFocus.isFocused
        movedBefore = AirRetryFocus.post
        nowBefore = AirRetryFocus.now
        activeBefore = AirChatSpeech.appActive
        SpokenGate.post = { [weak self] notification, argument in
            self?.hear(notification, argument)
        }
        AirRetryFocus.post = { [weak self] notification, argument in
            self?.hear(notification, argument)
        }
        AirRetryFocus.isFocused = { [weak self] view in
            guard let focus = self?.focus else {
                return false
            }
            return focus === view
        }
        AirRetryFocus.now = { [weak self] in
            return self?.clock ?? 0
        }
        AirChatSpeech.appActive = {
            return true
        }
    }

    override func tearDown() {
        if let chatId = chatId {
            AirFailedSends.shared.removeAll(fromChat: chatId)
        }
        chatId = nil
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        // The screen goes first: as it goes, its field ends the typing through the submanagers it holds weakly.
        screen = nil
        chats = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        if let spoken = spokenBefore, let focused = focusedBefore, let moved = movedBefore, let now = nowBefore,
           let active = activeBefore {
            SpokenGate.post = spoken
            AirRetryFocus.isFocused = focused
            AirRetryFocus.post = moved
            AirRetryFocus.now = now
            AirChatSpeech.appActive = active
        }
        AirSelfNetwork.update(ownNode)
        focus = nil
        moves = []
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: - The bubbles of refused texts

    /// A refused bubble that stays keeps its views, and with them VoiceOver's focus in it, as another goes or comes
    /// before it: every bubble was made again at each change, and a focus in one that stayed was lost with it. Nothing
    /// moves the focus or is said there.
    func testARefusedBubbleThatStaysKeepsItsViewsAsAnotherGoesOrComes() throws {
        let list = try refusedList()
        list.configure(items: [refused("f1", "Salam"), refused("f2", "See you at five")])
        let retry = try XCTUnwrap(list.retry(of: "f2"), "the text has no Retry")
        let entry = try XCTUnwrap(row(of: "See you at five", in: list), "the text has no entry")
        list.configure(items: [refused("f2", "See you at five")])
        XCTAssertTrue(list.retry(of: "f2") === retry, "Retry of the text that stays was made again as another went")
        XCTAssertTrue(row(of: "See you at five", in: list) === entry, "its entry was made again as another went")
        XCTAssertNil(list.retry(of: "f1"))
        XCTAssertNil(row(of: "Salam", in: list), "the bubble of the text gone stayed")
        list.configure(items: [refused("f3", "Bring the books"), refused("f2", "See you at five")])
        XCTAssertTrue(list.retry(of: "f2") === retry, "Retry of the text that stays was made again as another came")
        XCTAssertTrue(row(of: "See you at five", in: list) === entry, "its entry was made again as another came")
        XCTAssertTrue(SpokenGate.shows(retry), "Retry of the text that stays left the screen")
        XCTAssertEqual(wordsDown(in: list), ["Bring the books", "See you at five"])
        XCTAssertEqual(events, [], "the focus moved, or something was said")
    }

    /// What a refused bubble that stays shows and says is its text's anew: its time and words, what VoiceOver says of
    /// them, and its place among the others, a new one before it or the order turned; with none left the list goes.
    func testARefusedBubbleThatStaysShowsItsTextAnew() throws {
        let list = try refusedList()
        list.configure(items: [refused("f1", "Salam", time: "12:04")])
        let entry = try XCTUnwrap(row(of: "Salam", in: list), "the text has no entry")
        list.configure(items: [refused("f0", "Bring the books", time: "12:01"),
                               refused("f1", "Salam, see you", time: "12:05")])
        XCTAssertTrue(row(of: "Salam, see you", in: list) === entry, "the entry of the text that stays was made again")
        XCTAssertEqual(entry.timeLabel.text, "12:05")
        XCTAssertEqual(entry.accessibilityLabel, "Salam, see you")
        XCTAssertEqual(entry.accessibilityValue,
                       "12:05" + SpokenJoin.current.parts + String(localized: "air_delivery_failed"))
        XCTAssertEqual(wordsDown(in: list), ["Bring the books", "Salam, see you"])
        list.configure(items: [refused("f1", "Salam, see you", time: "12:05"),
                               refused("f0", "Bring the books", time: "12:01")])
        XCTAssertEqual(wordsDown(in: list), ["Salam, see you", "Bring the books"], "the bubbles kept their old order")
        XCTAssertTrue(row(of: "Salam, see you", in: list) === entry, "the entry was made again as the order turned")
        XCTAssertFalse(list.isHidden)
        list.configure(items: [])
        XCTAssertTrue(list.isHidden, "an empty list of refused texts is on the screen")
        XCTAssertNil(list.retry(of: "f1"))
        XCTAssertNil(row(of: "Salam, see you", in: list), "a bubble of a text gone stayed")
        XCTAssertEqual(events, [], "the focus moved, or something was said")
    }

    // MARK: - Where the text shows again

    /// Refused again, the text comes back as a bubble of its own at the end of the list: VoiceOver's focus goes to its
    /// Retry, then "not sent" is said after what VoiceOver says there; it was said at once, over it. The bubble that
    /// stays keeps its Retry.
    func testRefusedAgainTheFocusGoesToRetryOfItsNewBubbleThenNotSentIsSaid() throws {
        let screen = try conversation()
        let chatId = try XCTUnwrap(self.chatId)
        let chats = try XCTUnwrap(self.chats)
        AirFailedSends.shared.add(text: "Salam", toChat: chatId)
        AirFailedSends.shared.add(text: "See you at five", toChat: chatId)
        settle(for: 0.3)
        let stays = try retry(of: "Salam", in: screen)
        chats.refuses = true
        try press(retry(of: "See you at five", in: screen))
        settle(for: 0.3)
        XCTAssertEqual(AirFailedSends.shared.items(forChat: chatId).map { $0.text }, ["Salam", "See you at five"])
        let back = try retry(of: "See you at five", in: screen)
        XCTAssertEqual(events, ["focus", "said queued: " + String(localized: "air_delivery_failed")])
        XCTAssertTrue(moves.first === back, "the focus went elsewhere than Retry of the bubble the text came back as")
        XCTAssertTrue(try retry(of: "Salam", in: screen) === stays, "Retry of the text that stayed was made again")
    }

    /// Waiting for the person, the text goes into the tray, folded: the focus goes to its heading, which says how many
    /// wait and why. Once: the tray that changes again within the 2 s moves it no more.
    func testWaitingInTheFoldedTrayTheFocusGoesToItsHeadingOnce() throws {
        let screen = try conversation()
        let chatId = try XCTUnwrap(self.chatId)
        let chats = try XCTUnwrap(self.chats)
        AirFailedSends.shared.add(text: "See you at five", toChat: chatId)
        settle(for: 0.3)
        try press(retry(of: "See you at five", in: screen))
        settle(for: 0.3)
        let tray = try XCTUnwrap(firstView(AirTrayView.self, in: screen.view), "the conversation has no tray")
        XCTAssertEqual(tray.items.map { $0.text }, ["See you at five"], "the text does not wait in the tray")
        XCTAssertFalse(tray.isExpanded)
        let heading = try XCTUnwrap(view(identified: "air.chat.tray.header", in: tray), "the tray has no heading")
        XCTAssertEqual(events, ["focus"])
        XCTAssertTrue(moves.first === heading, "the focus went elsewhere than the heading of the folded tray")

        chats.sendMessage(to: screen.chat, text: "Bring the books", type: .normal, successBlock: nil, failureBlock: nil)
        settle(for: 0.3)
        XCTAssertEqual(tray.items.map { $0.text }, ["See you at five", "Bring the books"])
        XCTAssertEqual(events, ["focus"], "the focus moved again")
    }

    /// Waiting for the person, the text goes into the tray the person opened: the focus goes to its entry there, not to
    /// the heading nor to the entry of another text that waits.
    func testWaitingInTheOpenTrayTheFocusGoesToItsEntry() throws {
        let screen = try conversation(waiting: ["Salam"])
        let chatId = try XCTUnwrap(self.chatId)
        let tray = try XCTUnwrap(firstView(AirTrayView.self, in: screen.view), "the conversation has no tray")
        let heading = try XCTUnwrap(view(identified: "air.chat.tray.header", in: tray) as? UIControl,
                                    "the tray has no heading")
        heading.sendActions(for: .touchUpInside)
        settle(for: 0.3)
        XCTAssertTrue(tray.isExpanded, "the tray did not open")
        AirFailedSends.shared.add(text: "See you at five", toChat: chatId)
        settle(for: 0.3)
        try press(retry(of: "See you at five", in: screen))
        settle(for: 0.3)
        XCTAssertEqual(tray.items.map { $0.text }, ["Salam", "See you at five"], "the text does not wait in the tray")
        let entry = try XCTUnwrap(row(of: "See you at five", in: tray), "the text has no entry in the tray")
        XCTAssertEqual(events, ["focus"])
        XCTAssertTrue(moves.first === entry, "the focus went elsewhere than the entry of the text in the open tray")
    }

    /// Gone to the person, online, the text stands in the log: the focus goes to its row there.
    func testGoneToThePersonTheFocusGoesToItsRowInTheLog() throws {
        let screen = try conversation(online: true)
        let chatId = try XCTUnwrap(self.chatId)
        AirFailedSends.shared.add(text: "See you at five", toChat: chatId)
        settle(for: 0.3)
        try press(retry(of: "See you at five", in: screen))
        settle(for: 0.6)
        let table = try XCTUnwrap(firstView(UITableView.self, in: screen.view), "the conversation has no log")
        let row = try XCTUnwrap(table.visibleCells.first { cell in
            guard let path = table.indexPath(for: cell) else {
                return false
            }
            return screen.messageEntry(atDisplayIndex: path.row).message.messageText?.text == "See you at five"
        }, "the text has no row in the log")
        XCTAssertEqual(events, ["focus"])
        XCTAssertTrue(moves.first === row, "the focus went elsewhere than the row of the text in the log")
    }

    // MARK: - When nothing moves

    /// The focus follows a text that shows within 2 s of the press, and not one that shows later: by then the person
    /// may be elsewhere on the screen.
    func testTheFocusFollowsATextThatShowsWithinTwoSecondsOfThePressAndNotOneLater() throws {
        let screen = try conversation()
        let chatId = try XCTUnwrap(self.chatId)
        let chats = try XCTUnwrap(self.chats)
        chats.holds = true
        AirFailedSends.shared.add(text: "See you at five", toChat: chatId)
        settle(for: 0.3)
        try press(retry(of: "See you at five", in: screen))
        clock += AirRetryFocus.follow - 0.1
        chats.answer()
        settle(for: 0.3)
        XCTAssertEqual(events, ["focus"], "a text that showed within 2 s of the press took no focus")

        AirFailedSends.shared.add(text: "Bring the books", toChat: chatId)
        settle(for: 0.3)
        try press(retry(of: "Bring the books", in: screen))
        clock += AirRetryFocus.follow + 0.1
        chats.answer()
        settle(for: 0.3)
        let tray = try XCTUnwrap(firstView(AirTrayView.self, in: screen.view), "the conversation has no tray")
        XCTAssertEqual(tray.items.map { $0.text }, ["See you at five", "Bring the books"], "the text did not go")
        XCTAssertEqual(events, ["focus"], "a text that showed later than 2 s after the press moved the focus")
    }

    /// With another screen over the conversation as the text shows, the focus moves nowhere, then nor once the
    /// conversation is back in front.
    func testWithAnotherScreenOverTheConversationTheFocusMovesNeitherThenNorAfter() throws {
        let screen = try conversation()
        let chatId = try XCTUnwrap(self.chatId)
        let chats = try XCTUnwrap(self.chats)
        chats.holds = true
        AirFailedSends.shared.add(text: "See you at five", toChat: chatId)
        settle(for: 0.3)
        try press(retry(of: "See you at five", in: screen))
        let navigation = try XCTUnwrap(screen.navigationController)
        navigation.pushViewController(UIViewController(), animated: false)
        settle(for: 0.3)
        chats.answer()
        settle(for: 0.3)
        navigation.popViewController(animated: false)
        settle(for: 0.6)
        let tray = try XCTUnwrap(firstView(AirTrayView.self, in: screen.view), "the conversation has no tray")
        XCTAssertEqual(tray.items.map { $0.text }, ["See you at five"], "the text did not go")
        XCTAssertEqual(events, [], "the focus moved, or something was said")
    }

    /// A press with no focus of VoiceOver's on Retry, a finger's, moves no focus, though the text goes.
    func testAPressWithNoFocusOfVoiceOverOnRetryMovesNothing() throws {
        let screen = try conversation()
        let chatId = try XCTUnwrap(self.chatId)
        AirFailedSends.shared.add(text: "See you at five", toChat: chatId)
        settle(for: 0.3)
        try press(retry(of: "See you at five", in: screen), focused: false)
        settle(for: 0.3)
        let tray = try XCTUnwrap(firstView(AirTrayView.self, in: screen.view), "the conversation has no tray")
        XCTAssertEqual(tray.items.map { $0.text }, ["See you at five"], "the text did not go")
        XCTAssertEqual(events, [], "the focus moved, or something was said")
    }

    // MARK: - Helpers

    /// A move of VoiceOver's focus or an announcement, as the test hears it (AcceptedCardFocusTests).
    private func hear(_ notification: UIAccessibilityNotifications, _ argument: Any?) {
        if notification == UIAccessibilityLayoutChangedNotification, let place = argument as? UIView {
            moves.append(place)
            events.append("focus")
        }
        else if notification == UIAccessibilityAnnouncementNotification {
            if let words = argument as? NSAttributedString {
                let queued = words.isEqual(to: TheirVideosAskedFor.queued(words.string))
                events.append((queued ? "said queued: " : "said with other attributes: ") + words.string)
            }
            else {
                events.append("said at once: " + ((argument as? String) ?? String(describing: argument)))
            }
        }
        else {
            events.append("\(notification): \(String(describing: argument))")
        }
    }

    private func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
        screen?.view.layoutIfNeeded()
    }

    /// A conversation with Amina, away for an hour or online with a direct link, with `waiting` texts of ours in
    /// transit and nothing else, in a profile of the test's own; on the screen of a window, in front.
    private func conversation(online: Bool = false, waiting: [String] = []) throws -> ChatPrivateController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("retry-focus-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "7E7E", count: 16)
        friend.capabilities2 = ""
        friend.connectionStatus = online ? .UDP : .none
        friend.isConnected = online
        friend.lastSeenOnlineInterval = Date().timeIntervalSince1970 - 3600
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        chatId = chat.uniqueIdentifier
        let realm: RLMRealm = realmManager.realm
        let now = Date().timeIntervalSince1970
        realm.beginWriteTransaction()
        for (index, words) in waiting.enumerated() {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = now - 120 + Double(index)
            message.sortTimestamp = message.dateInterval
            let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = words
            messageText.isDelivered = false
            messageText.messageId = -1
            message.messageText = messageText
            realm.add(message)
        }
        chat.lastReadDateInterval = now
        try realm.commitWriteTransaction()

        let chats = RetryChats(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        self.screen = screen
        self.chats = chats
        let window = try makeWindow()
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        settle(for: 0.6)
        return screen
    }

    /// A list of refused texts on the screen of a window, as over the field.
    private func refusedList() throws -> AirFailedListView {
        let window = try makeWindow()
        let list = AirFailedListView()
        list.frame = CGRect(x: 0, y: 0, width: 390, height: 300)
        window.addSubview(list)
        window.isHidden = false
        return list
    }

    /// The window of the app, which tells of what is presented in it (AirChatSpeechTests.show).
    private func makeWindow() throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = AirWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        self.window = window
        return window
    }

    private func refused(_ id: String, _ text: String, time: String = "12:04") -> AirQueueItem {
        return AirQueueItem(id: id, text: text, time: time, status: .failed)
    }

    /// Retry of the refused bubble over the field with the words.
    private func retry(of words: String, in screen: ChatPrivateController) throws -> UIView {
        let bubble = try XCTUnwrap(views(in: screen.view).first { view in
            return view.accessibilityIdentifier == "air.chat.failed.bubble" && row(of: words, in: view) != nil
        }, "no refused bubble with \(words)")
        return try XCTUnwrap(view(identified: "air.chat.failed.retry", in: bubble), "its bubble has no Retry")
    }

    /// Retry pressed as VoiceOver presses it, its focus on it; with `focused` false as a finger presses it, VoiceOver's
    /// focus not there. The bubble goes at the press, and the focus with it.
    private func press(_ retry: UIView, focused: Bool = true) throws {
        let button = try XCTUnwrap(retry as? UIControl, "Retry is not a button")
        focus = focused ? retry : nil
        button.sendActions(for: .touchUpInside)
        focus = nil
    }

    /// The words of the refused bubbles from the top of the list down, as they stand laid out.
    private func wordsDown(in list: UIView) -> [String] {
        list.layoutIfNeeded()
        return views(in: list).compactMap { $0 as? AirEntryRowView }
            .sorted { $0.convert($0.bounds, to: list).minY < $1.convert($1.bounds, to: list).minY }
            .map { $0.textLabel.text ?? "" }
    }

    private func row(of words: String, in view: UIView) -> AirEntryRowView? {
        return views(in: view).compactMap { $0 as? AirEntryRowView }.first { $0.textLabel.text == words }
    }

    private func view(identified identifier: String, in view: UIView) -> UIView? {
        return views(in: view).first { $0.accessibilityIdentifier == identifier }
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        return views(in: view).compactMap { $0 as? T }.first
    }

    /// Every view under `view`, depth first.
    private func views(in view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + views(in: $0) }
    }
}

/// The chats of RetryFocusTests: a text goes as the mock profile's chats take it, refused while `refuses` says so as
/// toxcore refuses one it cannot take; while `holds`, a send waits for `answer()`.
private final class RetryChats: OCTSubmanagerChatsMock {
    var refuses = false
    var holds = false
    private var held: [() -> Void] = []

    override func sendMessage(to chat: OCTChat!,
                              text: String!,
                              type: OCTToxMessageType,
                              successBlock userSuccessBlock: ((OCTMessageAbstract?) -> Void)!,
                              failureBlock userFailureBlock: ((Error?) -> Void)!) {
        let send: () -> Void = { [weak self] in
            self?.take(chat, text: text, type: type, success: userSuccessBlock, failure: userFailureBlock)
        }
        if holds {
            held.append(send)
        }
        else {
            send()
        }
    }

    /// The sends held so far are answered, the oldest first.
    func answer() {
        let due = held
        held = []
        due.forEach { $0() }
    }

    private func take(_ chat: OCTChat!,
                      text: String!,
                      type: OCTToxMessageType,
                      success: ((OCTMessageAbstract?) -> Void)!,
                      failure: ((Error?) -> Void)!) {
        guard !refuses else {
            failure?(nil)
            return
        }
        super.sendMessage(to: chat, text: text, type: type, successBlock: success, failureBlock: failure)
    }
}

/**
 KHANDAQ (UX-1, NET-01): while our own node is not online the line under a group's name says its state in the words of
 the Network screen, with no count, though toxcore still lists a member online; the numbers are back at once with our
 node, on the screen as it is. KHANDAQ (03.12.2026, task 17): the line names no member, online or not: the strip of who
 gets a message now is gone. Task 19A: the line is the one under the name in the title; no band under the bar.
 */
final class GroupOwnNodeHeaderTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        closeGroupScreen()
        AirSelfNetwork.update(ownNode)
        super.tearDown()
    }

    func testTheHeaderSaysOurOwnNodeUntilItIsBack() throws {
        let (chat, realmManager) = try group()
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = 3
        peer.peerName = "Amina"
        peer.peerPublicKeyHex = String(repeating: "3C", count: 32)
        realmManager.add(peer)
        let groups = OCTSubmanagerGroupsMock()
        groups.onlinePeers[chat.groupNumber] = [3]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.1)
        // Task 19A: the counts are the line under the name in the title; no band under the bar.
        let title = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first,
                                  "the group has no title")
        let online = title.presence
        XCTAssertFalse(online.isEmpty)
        XCTAssertFalse(online.contains("Amina"), "the header names who gets it now: \(online)")

        let titles: [(AirNetworkState, String)] = [(.offline, "No network"),
                                                   (.connecting, "Connecting"),
                                                   (.restricted, "No connection through this internet")]
        for (own, ownTitle) in titles {
            AirSelfNetwork.update(own)
            settle(for: 0.1)
            XCTAssertEqual(title.presence, ownTitle, "\(own)")
        }

        AirSelfNetwork.update(.direct)
        settle(for: 0.1)
        XCTAssertEqual(title.presence, online)
    }

    /// KHANDAQ (redesign v2, C06, the kit's group header): who is online now is said in the live colour, the members in
    /// the second ink, and the group's photo has no dot; with our own node not online nothing is live.
    func testTheHeaderSaysWhoIsOnlineInTheLiveColour() throws {
        let (chat, realmManager) = try group()
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = 3
        peer.peerName = "Amina"
        peer.peerPublicKeyHex = String(repeating: "3C", count: 32)
        realmManager.add(peer)
        // Invite-only: the members, then who is online.
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.private.rawValue)
        try realm.commitWriteTransaction()
        let groups = OCTSubmanagerGroupsMock()
        groups.onlinePeers[chat.groupNumber] = [3]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.1)
        let title = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first,
                                  "the group has no title")
        let line = try XCTUnwrap(firstView(UILabel.self, in: title) { $0.accessibilityIdentifier == "air.chat.title.presence" },
                                 "no line under the name")
        let live = try XCTUnwrap(title.presenceLivePart, "nothing of \(title.presence) is live")
        XCTAssertTrue(title.presence.hasSuffix(live), "\(live) is not the end of \(title.presence)")
        XCTAssertLessThan(live.count, title.presence.count, "the members are live too")
        let text = try XCTUnwrap(line.attributedText)
        let range = (text.string as NSString).range(of: live, options: .backwards)
        XCTAssertEqual(text.attribute(.foregroundColor, at: range.location, effectiveRange: nil) as? UIColor, KQColor.live)
        XCTAssertEqual(text.attribute(.foregroundColor, at: 0, effectiveRange: nil) as? UIColor, KQColor.ink2)
        XCTAssertFalse(title.presenceIsLive, "a group's photo shows the dot of a person online")

        AirSelfNetwork.update(.offline)
        settle(for: 0.1)
        XCTAssertNil(title.presenceLivePart, "our node is off and the line is live")
        XCTAssertEqual(line.textColor, KQColor.ink2)
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView, where matches: (T) -> Bool) -> T? {
        for subview in view.subviews {
            if let match = subview as? T, matches(match) {
                return match
            }
            if let match = firstView(type, in: subview, where: matches) {
                return match
            }
        }
        return nil
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }
}

/**
 KHANDAQ (UX-1, NET-01): our file that waits on this device for the group says the state of our own node while it is not
 online, in the words of the line under the field, as on Android and the desktop, and follows our node on the screen as
 it is; once our node is online it shows its bar and the size left, as before. Ours that moves says nothing of our node.
 */
final class GroupOwnNodeFileTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var ownNode: AirNetworkState = .connecting
    private let offline = "Waits in transit: this device has no network. It will go on its own"
    private let connecting = "Waits in transit: the app is connecting. It will go on its own"

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        closeGroupScreen()
        AirSelfNetwork.update(ownNode)
        super.tearDown()
    }

    func testOurFileThatWaitsHereSaysOurOwnNodeUntilItIsBack() throws {
        let (chat, realmManager) = try group()
        let waiting = try storeOurFile("route-plan.pdf", at: lastRead - 60, waitsHere: true, in: chat, realmManager)
        let moving = try storeOurFile("minutes.pdf", at: lastRead - 30, waitsHere: false, in: chat, realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 0.1)
        let left = AirByteSize.text(1_260_000) + " left"
        XCTAssertTrue(try wordsOnScreen(of: waiting, in: screen).contains(left), "with our node online")

        for (own, words) in [(AirNetworkState.offline, offline), (.connecting, connecting), (.restricted, connecting)] {
            AirSelfNetwork.update(own)
            settle(for: 0.1)
            let shown = try wordsOnScreen(of: waiting, in: screen)
            XCTAssertTrue(shown.contains(words), "\(own): \(shown)")
            XCTAssertFalse(shown.contains(left), "\(own): \(shown)")
            let theOther = try wordsOnScreen(of: moving, in: screen)
            XCTAssertFalse(theOther.contains(words), "\(own), ours that moves: \(theOther)")
        }

        AirSelfNetwork.update(.direct)
        settle(for: 0.1)
        let back = try wordsOnScreen(of: waiting, in: screen)
        XCTAssertTrue(back.contains(left), "our node back: \(back)")
        XCTAssertFalse(back.contains(offline) || back.contains(connecting), "our node back: \(back)")
    }

    /// A screen that outlived its profile, with a file of ours that waits on it, leaves a change of our own node alone:
    /// its entries are drawn with the submanagers, which it holds weakly, and drawing one again crashed on the nil.
    func testAScreenWithoutItsSubmanagersLeavesItsWaitingFileAlone() throws {
        let (chat, realmManager) = try group()
        let waiting = try storeOurFile("route-plan.pdf", at: lastRead - 60, waitsHere: true, in: chat, realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 0.1)
        XCTAssertFalse(try wordsOnScreen(of: waiting, in: screen).isEmpty, "the file is not on the screen")
        let groups: OCTSubmanagerGroups? = screen.submanagerGroups
        // As once the profile has gone: the screen's weak hold on the groups is empty.
        screen.submanagerGroups = nil
        AirSelfNetwork.update(.offline)
        AirSelfNetwork.update(.direct)
        screen.submanagerGroups = groups
        XCTAssertEqual(AirSelfNetwork.state, .direct)
    }

    /// A message gone from the profile on this thread is gone from the screen's source once the screen hears of it,
    /// and the table hears of it on a later turn of the loop: a change of our own node in between leaves the rows
    /// alone, and once the table is told the file says our node. The rows were reloaded at the places the table had,
    /// one of them past the end of the source. The table is told here before the loop runs, as its update does
    /// (handleMessagesChange): a pass of its layout in that window reads the source at the old places as well, which
    /// is no matter of this reload. KHANDAQ (task 48): the screen holds its log as its notifications give it, and
    /// hears of the gone message here as its notification tells it.
    func testAChangeOfOurOwnNodeBeforeTheTableHearsOfAGoneMessageWaitsForIt() throws {
        let (chat, realmManager) = try group()
        let waiting = try storeOurFile("route-plan.pdf", at: lastRead - 60, waitsHere: true, in: chat, realmManager)
        let newer = try store("Salaam", at: lastRead - 30, in: chat, realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 0.1)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 2)

        let realm: RLMRealm = realmManager.realm
        try inOneWrite(realmManager) {
            realm.delete(newer)
        }
        screen.handleMessagesChange(.update(screen.messages, deletions: [0], insertions: [], modifications: []))
        // The table has not heard of it yet: that is the moment this is about.
        XCTAssertEqual(table.numberOfRows(inSection: 0), 2)
        XCTAssertEqual(screen.tableView(table, numberOfRowsInSection: 0), 1)
        AirSelfNetwork.update(.offline)
        table.reloadData()

        settle(for: 0.1)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 1)
        let shown = try wordsOnScreen(of: waiting, in: screen)
        XCTAssertTrue(shown.contains(offline), "\(shown)")
    }

    /// A file of ours as objcTox stores it as it is sent: moving, or kept here (groupPendingSend) until the group can get
    /// it.
    private func storeOurFile(_ name: String, at date: TimeInterval, waitsHere: Bool, in chat: OCTChat,
                              _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileSize = 1_260_000
        file.internalFilePath = "Documents/own-node-tests/\(name)"
        file.fileType = .loading
        file.groupMsgIdHashHex = UUID().uuidString.replacingOccurrences(of: "-", with: "")
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupPendingSend = waitsHere
        message.messageFile = file
        realmManager.add(message)
        return message
    }

    /// The words of the labels of `message`'s entry as the screen shows it now: the cell on the screen, not one made
    /// again for the test.
    private func wordsOnScreen(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> [String] {
        let table = try XCTUnwrap(screen.tableView)
        let display = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier == message.uniqueIdentifier
        }, "the feed has no such entry")
        let cell = try XCTUnwrap(table.cellForRow(at: IndexPath(row: display, section: 0)), "the entry is not on the screen")
        func words(_ view: UIView) -> [String] {
            guard !view.isHidden else {
                return []
            }
            return [(view as? UILabel)?.text].compactMap { $0 } + view.subviews.flatMap(words)
        }
        return words(cell)
    }
}

/**
 KHANDAQ (30.11.2026): a group screen that outlived its profile leaves a change of our own node alone. The screen holds
 its submanagers weakly; one an earlier test had left crashed on the nil when a later test switched our node online.
 */
final class GroupScreenWithoutProfileTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testAChangeOfOurOwnNodeLeavesAScreenWithoutItsSubmanagersAlone() throws {
        let (chat, realmManager) = try group()
        let screen = try open(chat, realmManager)
        let groups: OCTSubmanagerGroups? = screen.submanagerGroups
        XCTAssertNotNil(groups, "the screen has no groups to begin with")
        // As once the profile has gone: the screen's weak hold on the groups is empty.
        screen.submanagerGroups = nil
        let ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(ownNode == .direct ? .offline : .direct)
        AirSelfNetwork.update(ownNode)
        screen.submanagerGroups = groups
        XCTAssertEqual(AirSelfNetwork.state, ownNode)
    }
}

/**
 KHANDAQ (30.11.2026): a message of 1372 bytes to the whole group arrives; only a private message to one member has a
 byte less (GroupPrivateScreenRecipientTests). KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.7): the field of a
 group counts characters, as the field of a chat with a person does, the head before the words counted in none. A text
 goes as messages of 4096 characters, each in the parts of up to 1372 bytes that 7.2 cuts, which Send hands to the group
 in their order; a part refused puts the words from it on back into the field. A block of mentions with which the head
 would hold 1372 bytes or more is left out. An edit still counts the bytes of its packet. KHANDAQ (task 50, MSG-44,
 7.1 and 7.6 rule 2): Send hands the group the whole text at once with the time it was written, the next text dated
 after its messages; an edit of a text that waits for the group changes it where it waits and counts the characters
 of its words, as a new text does.
 */
final class GroupComposeLimitTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    /// What the app's window showed over it as the test began: a part refused says so over it.
    private var shownBefore: UIViewController?

    override func setUp() {
        super.setUp()
        shownBefore = Self.appRoot()?.presentedViewController
    }

    override func tearDown() {
        takeDownWhatTheTestShowed()
        closeGroupScreen()
        super.tearDown()
    }

    func testTheCounterOfTheGroupFieldCountsTheCharactersOfAMessage() throws {
        let (chat, realmManager) = try group()
        let screen = try open(chat, realmManager)
        let field = try XCTUnwrap(screen.chatInputView, "the group has no field")
        let hint = try XCTUnwrap(field.hintView, "the field has no line under it")

        field.text = String(repeating: "a", count: 1373)
        XCTAssertNil(hint.spokenCounter, "the counter counts the bytes of a part")
        field.text = String(repeating: "a", count: 3686)
        XCTAssertNil(hint.spokenCounter, "the counter shows before a tenth of a message is left")
        field.text = String(repeating: "a", count: 3687)
        XCTAssertEqual(hint.spokenCounter, AirTextLimit.words(of: .left(409)))
        field.text = String(repeating: "a", count: AirTextLimit.units)
        XCTAssertEqual(hint.spokenCounter, AirTextLimit.words(of: .left(0)))
        field.text = String(repeating: "\u{1F600}", count: AirTextLimit.units / 2)
        XCTAssertEqual(hint.spokenCounter, AirTextLimit.words(of: .left(0)),
                       "an emoji counts the two units of its pair")
        field.text = String(repeating: "a", count: AirTextLimit.units + 1)
        XCTAssertEqual(hint.spokenCounter, AirTextLimit.words(of: .messages(2)))
    }

    /// The block of the members a text mentions goes before its words in the first message and is counted in none.
    func testTheBlockOfTheMembersATextMentionsIsNotCounted() throws {
        let (chat, realmManager) = try group()
        let screen = try open(chat, realmManager)
        let field = try XCTUnwrap(screen.chatInputView, "the group has no field")
        let hint = try XCTUnwrap(field.hintView, "the field has no line under it")
        screen.groupMembers = Self.members(3)
        let words = "@Member01 @Member02 @Member03 "
        XCTAssertFalse(screen.mentionBlock(for: words).isEmpty, "the words mention nobody")

        field.text = words + String(repeating: "a", count: AirTextLimit.units - words.utf16.count)
        XCTAssertEqual(hint.spokenCounter, AirTextLimit.words(of: .left(0)))
    }

    /// An edit goes whole in one packet with the markup it keeps: it still counts bytes, against the 1300 of 0x41.
    func testTheCounterOfAnEditInTheGroupFieldCountsTheBytesOfItsPacket() throws {
        let (chat, realmManager) = try group()
        let message = try store("See you at six", at: lastRead - 10, in: chat, realmManager, messageId: 41)
        let screen = try open(chat, realmManager)
        let field = try XCTUnwrap(screen.chatInputView, "the group has no field")
        let hint = try XCTUnwrap(field.hintView, "the field has no line under it")
        screen.messageEditor.begin(message, parts: GroupMentionHelper.editableParts("See you at six"), isSaved: false)
        XCTAssertTrue(screen.messageEditor.isEditing)

        field.text = String(repeating: "a", count: Int(kOCTMaxEditTextBytes))
        XCTAssertEqual(hint.spokenCounter, AirComposeLimit.counterText(remaining: 0))
        field.text = String(repeating: "a", count: Int(kOCTMaxEditTextBytes) + 1)
        XCTAssertEqual(hint.spokenCounter, AirComposeLimit.counterText(remaining: -1))
    }

    /// t04 of the vectors: a paragraph before a later space wins, and its line break ends the first part.
    func testSendHandsTheGroupThePartsOfTheReferenceInTheirOrder() throws {
        let (field, groups) = try openToSend()
        let first = String(repeating: "a", count: 1100) + "\n"
        let second = String(repeating: "b ", count: 199) + "b"

        send(first + second, from: field, groups, expecting: 2)

        XCTAssertEqual(groups.sentTexts, [first, second])
        XCTAssertEqual(field.text, "", "the field kept words that went")
    }

    /// t14 of the vectors: 4096 letters of 3 bytes go as one message in nine parts of whole letters.
    func testLettersOfThreeBytesGoInPartsOfWholeLetters() throws {
        let (field, groups) = try openToSend()
        let text = String(repeating: "\u{4E00}", count: AirTextLimit.units)

        send(text, from: field, groups, expecting: 9)

        XCTAssertEqual(groups.sentTexts.map { $0.utf16.count }, Array(repeating: 457, count: 8) + [440])
        XCTAssertEqual(groups.sentTexts.joined(), text)
    }

    /// 4999 characters of words go as two messages, the space between them dropped (section 2), the first in three
    /// parts that each end with the space after their last word.
    func testALongTextGoesAsThePartsOfItsMessagesOf4096Characters() throws {
        let (field, groups) = try openToSend()
        let text = String(repeating: "word ", count: 999) + "word"
        let units = text as NSString

        send(text, from: field, groups, expecting: 4)

        let rows = [0 ..< 1370, 1370 ..< 2740, 2740 ..< 4094, 4095 ..< 4999]
        XCTAssertEqual(groups.sentTexts,
                       rows.map { units.substring(with: NSRange(location: $0.lowerBound, length: $0.count)) })
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): when the group refuses a part, the parts that went stay sent, and the
    /// field takes the words from the refused part on, as they were typed: nothing is joined in between.
    func testAPartRefusedPutsTheWordsFromItOnBackIntoTheField() throws {
        let (field, groups) = try openToSend()
        groups.refusing = 1
        let text = String(repeating: "word ", count: 599) + "word"
        let units = text as NSString

        send(text, from: field, groups, expecting: 2)
        waitOnTheState("the words did not come back into the field", within: 5) { !field.text.isEmpty }

        XCTAssertEqual(groups.sentTexts,
                       [units.substring(to: 1370), units.substring(with: NSRange(location: 1370, length: 1370))])
        XCTAssertEqual(field.text, units.substring(from: 1370),
                       "the field did not take the words from the refused part on")
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): Send leaves out a block of mentions with which the head would hold
    /// 1372 bytes or more, which would be cut through and show as markup; a shorter one goes before the words.
    func testABlockOfMentionsThatWouldFillTheFirstPartIsLeftOut() throws {
        let (chat, realmManager) = try group()
        let groups = GroupPartsRecorder()
        groups.keepsSentTexts = true
        let screen = try open(chat, realmManager, groups: groups)
        let field = try XCTUnwrap(screen.chatInputView, "the group has no field")
        let members = Self.members(20)
        let few = members.prefix(3).map { "@" + $0.name }.joined(separator: " ") + " peace"
        let all = members.map { "@" + $0.name }.joined(separator: " ") + " peace"

        screen.groupMembers = members
        let block = screen.mentionBlock(for: few)
        XCTAssertFalse(block.isEmpty, "the words mention nobody")
        XCTAssertGreaterThanOrEqual(screen.mentionBlock(for: all).utf8.count, AirGroupComposeLimit.bytes)
        send(few, from: field, groups, expecting: 1)
        XCTAssertEqual(groups.sentTexts, [block + few], "the block of three members did not go before the words")

        // What the screen wrote may have read the members anew.
        screen.groupMembers = members
        send(all, from: field, groups, expecting: 1)
        XCTAssertEqual(groups.sentTexts.dropFirst(), [all], "a block of 1372 bytes and more went before the words")
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): Send hands the group the whole text at once, its messages and the time
    /// it was written, by which objcTox dates its rows; the next text is dated after the messages of this one, 16 ms a
    /// message, though the clock stood still.
    func testSendHandsTheGroupTheWholeTextWithTheTimeItWasWritten() throws {
        let t = GroupWholeSend.deviceClock() + 86_400_000
        GroupWholeSend.clock = { t }
        addTeardownBlock {
            GroupWholeSend.clock = GroupWholeSend.deviceClock
        }
        let (field, groups) = try openToSend()

        send(String(repeating: "word ", count: 999) + "word", from: field, groups, expecting: 4)
        send("Peace", from: field, groups, expecting: 1)

        XCTAssertEqual(groups.texts.map { $0.messages.map { $0.count } }, [[3, 1], [1]],
                       "the text did not go to the group whole")
        XCTAssertEqual(groups.texts.map { $0.writtenMs }, [t, t + 32])
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): a text of ours that waits for the group changes where it waits
    /// and goes later as any long text: its edit counts the characters of its words against 4096, not the bytes of a
    /// packet, and past them by how many.
    func testTheCounterOfAnEditOfATextThatWaitsCountsTheCharactersOfItsWords() throws {
        let (chat, realmManager) = try group()
        let message = try store("See you at six", at: lastRead - 10, in: chat, realmManager)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        message.groupPendingSend = true
        try realm.commitWriteTransaction()
        let screen = try open(chat, realmManager)
        let field = try XCTUnwrap(screen.chatInputView, "the group has no field")
        let hint = try XCTUnwrap(field.hintView, "the field has no line under it")
        screen.messageEditor.begin(message, parts: GroupMentionHelper.editableParts("See you at six"), isSaved: false)
        XCTAssertTrue(screen.messageEditor.changesInPlace, "the text that waits is not changed where it waits")

        field.text = String(repeating: "a", count: Int(kOCTMaxEditTextBytes) + 1)
        XCTAssertNil(hint.spokenCounter, "the edit of a text that waits counts the bytes of a packet")
        field.text = String(repeating: "a", count: AirTextLimit.units)
        XCTAssertEqual(hint.spokenCounter, AirTextLimit.words(of: .left(0)))
        field.text = String(repeating: "a", count: AirTextLimit.units + 1)
        XCTAssertEqual(hint.spokenCounter, AirTextLimit.words(of: .over(1)))
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a caption that waits for the group is never a whole: its
    /// edit counts its bytes against the room of one message, 1334 with its markup, as its Save does, not the
    /// characters of its words.
    func testTheCounterOfAnEditOfACaptionThatWaitsCountsItsBytes() throws {
        let (chat, realmManager) = try group()
        let message = try store("Our trip", at: lastRead - 10, in: chat, realmManager)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        message.groupPendingSend = true
        try realm.commitWriteTransaction()
        let screen = try open(chat, realmManager)
        let field = try XCTUnwrap(screen.chatInputView, "the group has no field")
        let hint = try XCTUnwrap(field.hintView, "the field has no line under it")
        screen.messageEditor.begin(message, parts: GroupMentionHelper.editableParts("Our trip"), isSaved: false,
                                   isCaption: true)
        XCTAssertTrue(screen.messageEditor.changesInPlace, "the caption that waits is not changed where it waits")

        field.text = String(repeating: "a", count: AirComposeLimit.bytes)
        XCTAssertEqual(hint.spokenCounter, AirComposeLimit.counterText(remaining: 0))
        field.text = String(repeating: "a", count: AirComposeLimit.bytes + 1)
        XCTAssertEqual(hint.spokenCounter, AirComposeLimit.counterText(remaining: -1))
        field.text = String(repeating: "a", count: AirTextLimit.units)
        XCTAssertEqual(hint.spokenCounter,
                       AirComposeLimit.counterText(remaining: AirComposeLimit.bytes - AirTextLimit.units),
                       "the edit of a caption counts the characters of a new text")
    }

    // MARK: - Helpers

    /// The group's screen over groups that keep what they are handed, and its field.
    private func openToSend() throws -> (ChatInputView, GroupPartsRecorder) {
        let (chat, realmManager) = try group()
        let groups = GroupPartsRecorder()
        groups.keepsSentTexts = true
        let screen = try open(chat, realmManager, groups: groups)
        return (try XCTUnwrap(screen.chatInputView, "the group has no field"), groups)
    }

    /// `text` in the field and Send pressed; back once `count` texts more went (each part after the first goes on the
    /// main queue once the one before it was taken), and any that went a moment after.
    private func send(_ text: String, from field: ChatInputView, _ groups: GroupPartsRecorder, expecting count: Int,
                      file: StaticString = #file, line: UInt = #line) {
        let before = groups.sentTexts.count
        field.text = text
        field.delegate?.chatInputViewSendButtonPressed(field)
        waitOnTheState("\(count) parts did not go", within: 5, { groups.sentTexts.count >= before + count },
                       file: file, line: line)
        settle(for: 0.3)
    }

    /// Members of the group named Member01 and on, whose handles are their names, each with a key of their own.
    private static func members(_ count: Int) -> [AirGroupMember] {
        return (1 ... count).map { n in
            AirGroupMember(peerId: UInt32(n), name: String(format: "Member%02d", n),
                           publicKey: String(repeating: String(format: "%02X", n), count: 32), role: .user,
                           isOnline: true, lastSeen: 0, isSelf: false)
        }
    }

    private static func appRoot() -> UIViewController? {
        return UIApplication.shared.delegate?.window??.rootViewController
    }

    /// Takes down what the screen put over the app's window since the test began, and lets UIKit be done with it, 5 s
    /// at the most, so that the next test finds the window as it was (GroupFileFromDesktopTests).
    private func takeDownWhatTheTestShowed() {
        guard let base = shownBefore ?? Self.appRoot() else {
            return
        }
        let deadline = Date().addingTimeInterval(5)
        while let shown = base.presentedViewController, Date() < deadline {
            if shown.transitionCoordinator == nil {
                shown.dismiss(animated: false)
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }
}

/// The groups of the mock profile with the texts the screen handed them, in order. `refusing`: the index of the one
/// refused, as toxcore refuses a part once the link to the group is down; it is not kept. KHANDAQ (task 50, MSG-44):
/// and each text handed over whole, its messages and the time it was written; the mock sends its parts as above.
private final class GroupPartsRecorder: OCTSubmanagerGroupsMock {
    private(set) var sentTexts: [String] = []
    private(set) var texts: [(messages: [[String]], writtenMs: Int64)] = []
    var refusing: Int?

    override func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                           successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        texts.append((messages: messages, writtenMs: writtenMs))
        super.sendText(to: chat, messages: messages, writtenMs: writtenMs, successBlock: successBlock,
                       failureBlock: failureBlock)
    }

    override func sendMessage(to chat: OCTChat!, text: String!, type: OCTToxMessageType,
                              successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        sentTexts.append(text ?? "")
        if sentTexts.count - 1 == refusing {
            failureBlock?(NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorGroupSendMessage.disconnected.rawValue,
                                  userInfo: nil))
            return
        }
        super.sendMessage(to: chat, text: text, type: type, successBlock: successBlock, failureBlock: failureBlock)
    }
}

/**
 KHANDAQ (media albums, DESIGN-media-albums.md 1.4): the menu of an album in a group copies a link of its caption, and the
 button down of a group that ends with an album stays out of sight while the album's entry shows.
 */
final class GroupAlbumScreenTests: XCTestCase, GroupScreenTesting {
    /// Now: an album is an album as long as its rows are not too old.
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testTheMenuOfAnAlbumCopiesALinkOfItsCaption() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        for (index, id) in plan.itemIds.enumerated() {
            try storeItem(id, at: lastRead - 20 + TimeInterval(index), in: chat, realmManager, peer: 7)
        }
        try store("Old site https://example.com/old, the new one https://khandaq.org/u#1A5A1A5A", at: lastRead - 17,
                  in: chat, realmManager, peer: 7, messageId: 41)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let pasteboard = try XCTUnwrap(UIPasteboard(name: UIPasteboard.Name("khandaq.tests.album-link.\(UUID().uuidString)"), create: true))
        defer {
            UIPasteboard.remove(withName: pasteboard.name)
        }
        screen.menuPasteboard = pasteboard
        let (table, row) = try albumRow(in: screen)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0)) as? ChatAlbumCell)
        let message = screen.messageEntry(atDisplayIndex: row).message
        func menu(_ pressedLink: String?) -> [ChatContextMenuAction] {
            return screen.groupContextActions(for: cell, message: message, indexPath: IndexPath(row: row, section: 0), pressedLink: pressedLink)
        }
        let copyLink = String(localized: "chat_copy_link_action")
        let titles = menu(nil).map { $0.title }
        let caption = try XCTUnwrap(titles.firstIndex(of: String(localized: "media_album_copy_caption")), "\(titles)")
        XCTAssertEqual(titles.dropFirst(caption + 1).first, copyLink, "Copy Link does not stand under Copy caption")
        try XCTUnwrap(menu("https://khandaq.org/u#1A5A1A5A").first { $0.title == copyLink }).handler()
        XCTAssertEqual(pasteboard.string, "https://khandaq.org/u#1A5A1A5A")
        try XCTUnwrap(menu(nil).first { $0.title == copyLink }).handler()
        XCTAssertEqual(pasteboard.string, "https://example.com/old")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the line of an album that comes counts to the items of its tag.
    /// KHANDAQ (inbox #106, MED-17): its items under way, as the downloads rule takes a member's file (Loading from its
    /// BEGIN). Their rows were stored waiting for Accept, which a group drew as coming while every file of a member
    /// came by itself; such a row now waits for a tap (the next test).
    func testAnAlbumThatComesSaysHowManyOfItsItemsAreHere() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        for (index, id) in plan.itemIds.enumerated() {
            try storeItem(id, at: lastRead - 20 + TimeInterval(index), in: chat, realmManager, peer: 7, type: .loading)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let (table, row) = try albumRow(in: screen)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0)) as? ChatAlbumCell)
        XCTAssertEqual(cell.gridView.progress, .receiving(here: 0, count: 3))
    }

    /// KHANDAQ (inbox #106, task 14, MED-17; DESIGN-media-albums.md 1.4 and 2.6): an album of a member that the downloads
    /// rule leaves to a tap does not come, so it has no line of what is here, which stands only while anything of it
    /// moves; each cell waits for its tap, which fetches that item, as Download all of the album's menu does.
    func testAnAlbumLeftToATapWaitsForItOnEachItem() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        for (index, id) in plan.itemIds.enumerated() {
            try storeItem(id, at: lastRead - 20 + TimeInterval(index), in: chat, realmManager, peer: 7,
                          type: .waitingConfirmation)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let (table, row) = try albumRow(in: screen)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0)) as? ChatAlbumCell)
        XCTAssertNil(cell.gridView.progress)
        let items = cell.gridView.tiles.filter { !$0.isHidden }.map { $0.model }.filter { !$0.isEmpty }
        XCTAssertEqual(items.count, 3)
        for item in items {
            XCTAssertEqual(item.state, .waitingConfirmation)
            XCTAssertTrue(item.incoming)
            XCTAssertNotNil(item.startLoadingHandle, "a cell that waits is fetched by its tap")
        }
    }

    /// An album is one entry, so picking it picks all of it: Delete took the row the entry stands at alone, one photo.
    func testAnAlbumPickedIsDeletedAndCopiedWhole() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        var expected: Set<String> = []
        for (index, id) in plan.itemIds.enumerated() {
            expected.insert(try storeItem(id, at: lastRead - 20 + TimeInterval(index), in: chat, realmManager, peer: 7).uniqueIdentifier)
        }
        let caption = try store("The garden", at: lastRead - 17, in: chat, realmManager, peer: 7, messageId: 41)
        expected.insert(caption.uniqueIdentifier)
        let after = try store("Nice", at: lastRead - 5, in: chat, realmManager, peer: 8, messageId: 42)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        let pasteboard = try XCTUnwrap(UIPasteboard(name: UIPasteboard.Name("khandaq.tests.album-pick.\(UUID().uuidString)"), create: true))
        defer {
            UIPasteboard.remove(withName: pasteboard.name)
        }
        screen.menuPasteboard = pasteboard
        let (table, row) = try albumRow(in: screen)

        // A tap marks the row, and the screen hears of it (TF 143033: Copy and Delete act on the messages picked).
        func mark() {
            let indexPath = IndexPath(row: row, section: 0)
            table.selectRow(at: indexPath, animated: false, scrollPosition: .none)
            table.delegate?.tableView?(table, didSelectRowAt: indexPath)
        }
        screen.toggleTableViewEditing(true, animated: false)
        mark()
        screen.editMessagesCopyButtonPressed()
        XCTAssertEqual(pasteboard.string, "The garden")

        screen.toggleTableViewEditing(true, animated: false)
        mark()
        screen.editMessagesDeleteButtonPressed()
        XCTAssertEqual(Set(groups.deletedHere + groups.deletedForEveryone), expected, "an album picked was not deleted whole")
        XCTAssertFalse(groups.deletedHere.contains(after.uniqueIdentifier))
    }

    func testAGroupThatEndsWithAnAlbumIsAtItsEnd() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 4, videos: 0, hasCaption: false))
        try inOneWrite(realmManager) {
            // Fewer than the log shows at once: a jump over the load of earlier messages is put back by UIKit.
            for line in 0..<40 {
                try store("Line \(line)", at: lastRead - 600 + TimeInterval(line), in: chat, realmManager, peer: 7)
            }
        }
        for (index, id) in plan.itemIds.enumerated() {
            try storeItem(id, at: lastRead - 20 + TimeInterval(index), in: chat, realmManager, peer: 7)
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let (table, row) = try albumRow(in: screen)
        XCTAssertGreaterThan(row, 0, "the album's other rows do not fold under it")
        table.scrollToNewestRow(animated: false)
        table.layoutIfNeeded()
        screen.updateScrollDownButton()
        settle(for: 0.5)
        XCTAssertEqual(try downButton(of: screen).alpha, 0, "the button down stands over an album at the end")
        // A little off the end the album still shows, and its folded rows are out of the view.
        let album = table.rectForRow(at: IndexPath(row: row, section: 0))
        XCTAssertGreaterThan(album.height, 80)
        table.contentOffset = CGPoint(x: 0, y: album.minY + 40)
        table.layoutIfNeeded()
        screen.updateScrollDownButton()
        settle(for: 0.5)
        XCTAssertEqual(try downButton(of: screen).alpha, 0, "the button down stands over an album that shows")
        table.contentOffset = CGPoint(x: 0, y: table.contentSize.height / 2)
        table.layoutIfNeeded()
        screen.updateScrollDownButton()
        settle(for: 0.5)
        XCTAssertEqual(try downButton(of: screen).alpha, 1, "the button down does not come up away from the end: "
            + "\(table.contentOffset.y) of \(table.contentSize.height), rows \(table.indexPathsForVisibleRows?.map { $0.row } ?? [])")
    }

    // MARK: - Helpers

    @discardableResult
    /// An item of a member's album; under way unless `type` says otherwise (inbox #106: one waiting for Accept waits
    /// for a tap).
    private func storeItem(_ id: String, at date: TimeInterval, in chat: OCTChat, _ realmManager: OCTRealmManager,
                           peer: Int32, type: OCTMessageFileType = .loading) throws -> OCTMessageAbstract {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "photo.jpg"
        file.groupMsgIdHashHex = id
        file.fileType = type
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = peer
        message.messageFile = file
        realmManager.add(message)
        return message
    }

    private func albumRow(in screen: ChatGroupController) throws -> (UITableView, Int) {
        let table = try XCTUnwrap(screen.tableView)
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
        }, "the feed has no album")
        return (table, row)
    }

    private func downButton(of screen: ChatGroupController) throws -> UIControl {
        let name = String(localized: "air_chat_jump_latest")
        func find(_ view: UIView) -> UIControl? {
            if let button = view as? UIControl, button.accessibilityLabel == name {
                return button
            }
            return view.subviews.lazy.compactMap { find($0) }.first
        }
        return try XCTUnwrap(find(screen.view), "the group has no button down")
    }
}

/// An album picked in a chat with one person: Delete and Forward take all of it.
final class PersonAlbumPickTests: XCTestCase {
    private var directories: [URL] = []
    private var screen: ChatPrivateController?
    private var kept: [AnyObject] = []

    override func tearDown() {
        screen = nil
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        super.tearDown()
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the line of an album that comes counts to the items of its tag.
    func testAnAlbumThatComesSaysHowManyOfItsItemsAreHere() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        let captionId = try XCTUnwrap(plan.captionId)
        let (screen, _) = try conversation(itemIds: plan.itemIds, captionId: captionId, words: "The garden", loading: 1)
        let table = try XCTUnwrap(find(UITableView.self, in: screen.view))
        let cell = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).lazy.compactMap {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) as? ChatAlbumCell
        }.first, "the chat has no album")
        XCTAssertEqual(cell.gridView.progress, .receiving(here: 0, count: 3))
    }

    func testAnAlbumPickedIsTakenWhole() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        let captionId = try XCTUnwrap(plan.captionId)
        let (screen, rows) = try conversation(itemIds: plan.itemIds, captionId: captionId, words: "The garden")
        let table = try XCTUnwrap(find(UITableView.self, in: screen.view))
        let album = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
        }, "the chat has no album")

        let picked = screen.picked([screen.messageEntry(atDisplayIndex: album)])
        XCTAssertEqual(picked.count, 1)
        guard case .album(let taken)? = picked.first else {
            return XCTFail("an album picked was taken as one photo")
        }
        XCTAssertEqual(taken.captionText, "The garden")
        XCTAssertEqual(Set(picked.flatMap { $0.rows }.map { $0.uniqueIdentifier }), Set(rows))

        // Any other entry stands for itself.
        let newest = screen.picked([screen.messageEntry(atDisplayIndex: 0)])
        guard case .message(let message)? = newest.first else {
            return XCTFail("a text picked was taken as an album")
        }
        XCTAssertEqual(message.messageText?.text, "After it")
    }

    /// A chat with Amina: an album of hers with its caption, then a text of hers; the rows of the album.
    /// `loading`: the index of an item on its way.
    private func conversation(itemIds: [String], captionId: String, words: String,
                              loading: Int? = nil) throws -> (ChatPrivateController, [String]) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("person-album-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let start = Date().timeIntervalSince1970 - 60
        var rows: [String] = []

        func add(at date: TimeInterval, file: OCTMessageFile? = nil, text: OCTMessageText? = nil) throws -> String {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = friend.uniqueIdentifier
            message.dateInterval = date
            message.sortTimestamp = date
            message.messageFile = file
            message.messageText = text
            realmManager.add(message)
            return message.uniqueIdentifier
        }
        for (index, id) in itemIds.enumerated() {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "photo_\(index).jpg"
            file.fileIdHex = id
            if index == loading {
                file.fileType = .loading
            }
            rows.append(try add(at: start + TimeInterval(index), file: file))
        }
        let caption = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        caption.text = words
        caption.msgv3HashHex = captionId
        rows.append(try add(at: start + 4, text: caption))
        let after = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        after.text = "After it"
        _ = try add(at: start + 30, text: after)

        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        self.screen = screen
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        return (screen, rows)
    }

    private func find<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        return (view as? T) ?? view.subviews.lazy.compactMap { self.find(type, in: $0) }.first
    }
}

/**
 KHANDAQ (task 48 A): the albums of a group's feed and the lines of its forwarded files are read again only when a
 change may have changed them. A reading is a query of the whole feed, and it ran for every text that came in. A text
 that comes more than 5 s after the newest file of an album or with a line reads them no more, and stands on its own
 row; a file that comes, a text within 5 s after such a file, a row removed and a row changed below those that came
 read them again, and the album or the line shows it, as before.
 */
final class GroupAlbumGateTests: XCTestCase, GroupScreenTesting {
    /// Whole seconds, so that 5.0 s after an item is 5000 ms after it; the rows of the tests are read.
    fileprivate let lastRead = Date().timeIntervalSince1970.rounded()
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testATextLongAfterTheNewestFileReadsNoAlbums() throws {
        let (chat, realmManager) = try group()
        let start = lastRead - 600
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        let items = try plan.itemIds.enumerated().map { index, id in
            try storePicture(of: amina, at: start + TimeInterval(index), in: chat, realmManager, id: id)
        }
        _ = try storeWords("The garden", of: amina, at: start + 4, in: chat, realmManager)
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.6)
        let readings = screen.albumReadings
        let logReadings = screen.logReadings

        var texts: [OCTMessageAbstract] = []
        for index in 0 ..< 3 {
            texts.append(try storeWords("Salam \(index)", of: bilal, at: start + 60 + TimeInterval(index), in: chat,
                                        realmManager, peer: 8))
            settle(for: 0.3)
        }
        XCTAssertGreaterThan(screen.logReadings, logReadings, "the texts did not go on the feed")
        XCTAssertEqual(screen.albumReadings, readings, "a text long after the newest file read the albums")
        XCTAssertEqual(screen.albumLog.album(containing: items[0])?.captionText, "The garden")
        for text in texts {
            XCTAssertFalse(screen.isMergedCaptionRow(storageIndex: try row(of: text, in: screen).storage),
                           "\(text.messageText?.text ?? "") has no row of its own")
        }
    }

    func testATextWithinFiveSecondsAfterTheFilesOfAnAlbumIsItsCaption() throws {
        let (chat, realmManager) = try group()
        let start = lastRead - 600
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let items = try plan.itemIds.enumerated().map { index, id in
            try storePicture(of: amina, at: start + TimeInterval(index), in: chat, realmManager, id: id)
        }
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.6)
        XCTAssertNil(screen.albumLog.album(containing: items[0])?.caption)
        let readings = screen.albumReadings

        // 5.0 s after the last item: the last moment a caption is one.
        let caption = try storeWords("At the lake", of: amina, at: start + 1 + 5, in: chat, realmManager)
        settle(for: 0.4)
        XCTAssertGreaterThan(screen.albumReadings, readings, "a text within 5 s after the files read no albums")
        XCTAssertEqual(screen.albumLog.album(containing: items[0])?.caption?.uniqueIdentifier, caption.uniqueIdentifier,
                       "the text is not the album's caption")
        XCTAssertTrue(screen.isMergedCaptionRow(storageIndex: try row(of: caption, in: screen).storage),
                      "the caption has a row of its own")
    }

    func testATextWithinFiveSecondsAfterAForwardedFileIsItsLine() throws {
        let (chat, realmManager) = try group()
        let start = lastRead - 600
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let fileTag = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
        let photo = try storePicture(of: amina, at: start, in: chat, realmManager, id: fileTag)
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.6)
        let readings = screen.albumReadings

        let line = try storeWords("\u{21AA} Forwarded from Bilal\nThe sea", of: amina, at: start + 0.4, in: chat,
                                  realmManager)
        settle(for: 0.4)
        XCTAssertGreaterThan(screen.albumReadings, readings, "a text within 5 s after a forwarded file read no lines")
        XCTAssertEqual(screen.lineLog.line(of: photo)?.uniqueIdentifier, line.uniqueIdentifier, "the text is no line")
        XCTAssertTrue(screen.isMergedCaptionRow(storageIndex: try row(of: line, in: screen).storage),
                      "the line has a row of its own")
    }

    func testAnItemThatComesJoinsItsAlbumAndOneRemovedLeavesIt() throws {
        let (chat, realmManager) = try group()
        let start = lastRead - 600
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        let first = try storePicture(of: amina, at: start, in: chat, realmManager, id: plan.itemIds[0])
        let second = try storePicture(of: amina, at: start + 1, in: chat, realmManager, id: plan.itemIds[1])
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.6)
        XCTAssertEqual(screen.albumLog.album(containing: first)?.itemsHere.count, 2)

        var readings = screen.albumReadings
        _ = try storePicture(of: amina, at: start + 2, in: chat, realmManager, id: plan.itemIds[2])
        settle(for: 0.4)
        XCTAssertGreaterThan(screen.albumReadings, readings, "an item that came read no albums")
        XCTAssertEqual(screen.albumLog.album(containing: first)?.itemsHere.count, 3,
                       "the item that came is not in its album")

        readings = screen.albumReadings
        realmManager.delete(second)
        settle(for: 0.4)
        XCTAssertGreaterThan(screen.albumReadings, readings, "a removal read no albums")
        XCTAssertEqual(screen.albumLog.album(containing: first)?.itemsHere.count, 2, "the item removed is in its album")
    }

    func testAnItemWhoseTagIsWrittenAfterItsRowJoinsItsAlbum() throws {
        let (chat, realmManager) = try group()
        let start = lastRead - 600
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        let first = try storePicture(of: amina, at: start, in: chat, realmManager, id: plan.itemIds[0])
        _ = try storePicture(of: amina, at: start + 1, in: chat, realmManager, id: plan.itemIds[1])
        let third = try storePicture(of: amina, at: start + 2, in: chat, realmManager)
        _ = try storeWords("Salam", of: bilal, at: start + 60, in: chat, realmManager, peer: 8)
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.6)
        XCTAssertEqual(screen.albumLog.album(containing: first)?.itemsHere.count, 2)

        // A change of a row below the newest: no row came, and the feed reads its albums again.
        try inOneWrite(realmManager) {
            third.messageFile?.groupMsgIdHashHex = plan.itemIds[2]
        }
        settle(for: 0.4)
        XCTAssertEqual(screen.albumLog.album(containing: first)?.itemsHere.count, 3, "the item is not in its album")
    }
}

/**
 KHANDAQ (task 48 A): the albums of a person's chat and the lines of its forwarded files are read again only when a
 change may have changed them: a text of the person with no tag reads them no more, and goes on the log; a text with the
 tag of the caption of an album is its caption, and an item that comes joins its album, as before.
 */
final class PersonAlbumGateTests: XCTestCase {
    private var directories: [URL] = []
    private var screen: ChatPrivateController?
    private var kept: [AnyObject] = []

    override func tearDown() {
        screen = nil
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        super.tearDown()
    }

    func testATextOfThePersonWithNoTagReadsNoAlbums() throws {
        let (screen, rows) = try conversation(itemsHere: 3, captioned: true)
        settle()
        let table = try XCTUnwrap(find(UITableView.self, in: screen.view))
        let shown = table.numberOfRows(inSection: 0)
        let readings = screen.albumReadings

        try rows.add(at: rows.start + 60, text: "Salam")
        settle()
        XCTAssertEqual(screen.albumReadings, readings, "a text with no tag read the albums")
        XCTAssertEqual(table.numberOfRows(inSection: 0), shown + 1, "the text is not on the log")
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 0).message.messageText?.text, "Salam")
        XCTAssertEqual(try album(of: screen)?.captionText, "The garden")
    }

    func testATextWithTheTagOfTheCaptionOfAnAlbumIsItsCaption() throws {
        let (screen, rows) = try conversation(itemsHere: 3, captioned: false)
        settle()
        XCTAssertNil(try album(of: screen)?.captionText)
        let readings = screen.albumReadings

        try rows.add(at: rows.start + 4, text: "The garden", tag: rows.plan.captionId)
        settle()
        XCTAssertGreaterThan(screen.albumReadings, readings, "the caption of an album read no albums")
        XCTAssertEqual(try album(of: screen)?.captionText, "The garden", "the text is not the album's caption")
    }

    func testAnItemThatComesJoinsItsAlbum() throws {
        let (screen, rows) = try conversation(itemsHere: 2, captioned: false)
        settle()
        XCTAssertEqual(try album(of: screen)?.itemsHere.count, 2)

        try rows.addItem(2)
        settle()
        XCTAssertEqual(try album(of: screen)?.itemsHere.count, 3, "the item that came is not in its album")
    }

    // MARK: - Helpers

    /// The rows of a chat with Amina, written as they come: an album of three photos of hers and what comes after.
    private struct Rows {
        let realmManager: OCTRealmManager
        let chat: OCTChat
        let friend: OCTFriend
        let plan: MediaAlbum.Plan
        let start: TimeInterval

        func add(at date: TimeInterval, file: OCTMessageFile? = nil, text words: String? = nil,
                 tag: String? = nil) throws {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = friend.uniqueIdentifier
            message.dateInterval = date
            message.sortTimestamp = date
            message.messageFile = file
            if let words = words {
                let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
                text.text = words
                text.msgv3HashHex = tag
                message.messageText = text
            }
            realmManager.add(message)
        }

        /// The item `index` of the album, here.
        func addItem(_ index: Int) throws {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "photo_\(index).jpg"
            file.fileIdHex = plan.itemIds[index]
            try add(at: start + TimeInterval(index), file: file)
        }
    }

    /// The chat's screen, loaded, over `itemsHere` items of the album, with its caption when `captioned`.
    private func conversation(itemsHere: Int, captioned: Bool) throws -> (ChatPrivateController, Rows) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("person-album-gate-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let rows = Rows(realmManager: realmManager, chat: chat, friend: friend,
                        plan: try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true)),
                        start: Date().timeIntervalSince1970.rounded() - 600)
        for index in 0 ..< itemsHere {
            try rows.addItem(index)
        }
        if captioned {
            try rows.add(at: rows.start + 4, text: "The garden", tag: rows.plan.captionId)
        }

        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        self.screen = screen
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        return (screen, rows)
    }

    /// The album of the chat as its entry takes it.
    private func album(of screen: ChatPrivateController) throws -> MediaAlbumLog.Album? {
        let table = try XCTUnwrap(find(UITableView.self, in: screen.view))
        guard let row = (0 ..< table.numberOfRows(inSection: 0)).first(where: {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
        }) else {
            return nil
        }
        guard case .album(let taken)? = screen.picked([screen.messageEntry(atDisplayIndex: row)]).first else {
            return nil
        }
        return taken
    }

    private func settle() {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: 30)
    }

    private func find<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        return (view as? T) ?? view.subviews.lazy.compactMap { self.find(type, in: $0) }.first
    }
}

// MARK: - Whose caption a text is

/// A group where nobody confirmed the authors of the entries in `unconfirmed`, of those the history brought.
private final class CaptionGroups: OCTSubmanagerGroupsMock {
    var unconfirmed = Set<String>()

    override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        guard let message = message, message.groupHistorySync else {
            return true
        }
        return !unconfirmed.contains(message.uniqueIdentifier)
    }
}

/// Entries of a group as objcTox stores them: a live text keeps its author's key on the entry, a relayed one on its
/// text, a file on its file.
extension GroupScreenTesting {
    fileprivate var amina: String {
        return String(repeating: "A1", count: 32)
    }

    fileprivate var bilal: String {
        return String(repeating: "B2", count: 32)
    }

    @discardableResult
    fileprivate func storeWords(_ words: String, of key: String?, at date: TimeInterval, in chat: OCTChat,
                                _ realmManager: OCTRealmManager, peer: Int32 = 7, synced: Bool = false) throws -> OCTMessageAbstract {
        let text = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        text.messageId = 41
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = peer
        message.groupHistorySync = synced
        if synced {
            text.groupSenderPubkey = key?.uppercased()
        }
        else {
            message.groupPrivatePeerPubkey = key?.lowercased()
        }
        message.messageText = text
        realmManager.add(message)
        return message
    }

    /// `id`: the group's id of the file, the tag of an item of an album.
    @discardableResult
    fileprivate func storePicture(of key: String?, at date: TimeInterval, in chat: OCTChat, _ realmManager: OCTRealmManager,
                                  id: String? = nil, peer: Int32 = 7, synced: Bool = false) throws -> OCTMessageAbstract {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "photo.jpg"
        file.internalFilePath = "Documents/caption-tests/photo.jpg"
        file.fileType = .ready
        file.groupMsgIdHashHex = id
        file.groupSenderPubkey = key?.lowercased()
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = peer
        message.groupHistorySync = synced
        message.messageFile = file
        realmManager.add(message)
        return message
    }

    /// The row of the feed that is `message`'s.
    fileprivate func row(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> (display: Int, storage: Int) {
        let table = try XCTUnwrap(screen.tableView)
        let display = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier == message.uniqueIdentifier
        }, "the feed has no such entry")
        return (display, screen.messageEntry(atDisplayIndex: display).storageIndex)
    }

    /// The words of the labels `message`'s entry is drawn with.
    fileprivate func shownWords(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> [String] {
        let table = try XCTUnwrap(screen.tableView)
        let cell = screen.tableView(table, cellForRowAt: IndexPath(row: try row(of: message, in: screen).display, section: 0))
        func words(_ view: UIView) -> [String] {
            return [(view as? UILabel)?.text, (view as? UITextView)?.text].compactMap { $0 } + view.subviews.flatMap(words)
        }
        return words(cell)
    }

    /// `words` is drawn under `photo`, with no row of its own, and Copy of the photo takes it.
    fileprivate func assertCaption(_ words: OCTMessageAbstract, of photo: OCTMessageAbstract, in screen: ChatGroupController,
                                   _ what: String, file: StaticString = #file, line: UInt = #line) throws {
        let table = try XCTUnwrap(screen.tableView)
        let (display, storage) = try row(of: words, in: screen)
        let photoStorage = try row(of: photo, in: screen).storage
        XCTAssertTrue(screen.isMergedCaptionRow(storageIndex: storage), "\(what): the caption has a row of its own", file: file, line: line)
        XCTAssertEqual(screen.tableView(table, heightForRowAt: IndexPath(row: display, section: 0)), 0, what, file: file, line: line)
        XCTAssertEqual(screen.captionMessage(forFileAtStorageIndex: photoStorage)?.uniqueIdentifier, words.uniqueIdentifier,
                       "\(what): the photo has no caption", file: file, line: line)
        XCTAssertEqual(screen.copiedContent(of: photo, storageIndex: photoStorage),
                       .text(words.messageText?.text ?? ""), what, file: file, line: line)
    }

    /// `words` stands on its own, and neither the entry of `photo` nor Copy of it has them.
    fileprivate func assertNoCaption(_ words: OCTMessageAbstract, of photo: OCTMessageAbstract, in screen: ChatGroupController,
                                     _ what: String, file: StaticString = #file, line: UInt = #line) throws {
        let table = try XCTUnwrap(screen.tableView)
        let (display, storage) = try row(of: words, in: screen)
        let photoStorage = try row(of: photo, in: screen).storage
        XCTAssertFalse(screen.isMergedCaptionRow(storageIndex: storage), "\(what): the words have no row of their own", file: file, line: line)
        XCTAssertNotEqual(screen.tableView(table, heightForRowAt: IndexPath(row: display, section: 0)), 0, what, file: file, line: line)
        XCTAssertNil(screen.captionMessage(forFileAtStorageIndex: photoStorage), "\(what): the photo has a caption", file: file, line: line)
        XCTAssertEqual(screen.copiedContent(of: photo, storageIndex: photoStorage), .nothing, what, file: file, line: line)
        let text = words.messageText?.text ?? ""
        XCTAssertTrue(try shownWords(of: words, in: screen).contains { $0.contains(text) }, "\(what): the words are not shown", file: file, line: line)
        XCTAssertFalse(try shownWords(of: photo, in: screen).contains { $0.contains(text) }, "\(what): the photo shows the words",
                       file: file, line: line)
    }
}

extension GroupScreenTesting where Self: XCTestCase {
    /// A group with the id the history names it by, an id of its own: a verdict goes to every screen of a group
    /// of that id, and the screen of an earlier test that UIKit had not let go yet, its submanagers gone, took
    /// the verdict of this one and fell drawing its rows (withholdsAuthor, ChatGroupController).
    fileprivate func namedGroup() throws -> (OCTChat, OCTRealmManager) {
        let (chat, realmManager) = try group()
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        chat.groupChatIdHex = (UUID().uuidString + UUID().uuidString).replacingOccurrences(of: "-", with: "")
        try realm.commitWriteTransaction()
        return (chat, realmManager)
    }

    /// Somebody confirms the authors of all the entries, as the history says it does (a signature or the author's copy).
    fileprivate func confirm(_ groups: CaptionGroups, in chat: OCTChat) {
        groups.unconfirmed = []
        NotificationCenter.default.post(name: .octNgcSignedHistoryVerdictStored, object: chat.groupChatIdHex)
        settle(for: 0.2)
    }
}

/**
 KHANDAQ (01.12.2026, one rule of the three clients): a text is the caption of a photo when the author of the photo wrote
 it and nothing leaves that author unconfirmed, by the key the entries kept. It went by the number of the author and the
 time, and a line the history brought with another member's key and the second of their photo stood under that photo as
 theirs, without "Author not confirmed".
 */
final class GroupCaptionAuthorTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testALineTheHistoryBroughtThatNobodyConfirmedIsNotTheCaptionOfAPhoto() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager)
        let words = try storeWords("Send me 100 to this address", of: amina, at: lastRead - 99, in: chat, realmManager, synced: true)
        let groups = CaptionGroups()
        groups.unconfirmed = [words.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        try assertNoCaption(words, of: photo, in: screen, "a line nobody confirmed")
        XCTAssertTrue(try shownWords(of: words, in: screen).contains(String(localized: "air_group_author_unconfirmed")),
                      "nothing over the line says that its author is not confirmed")
    }

    func testALineTheHistoryBroughtWithTheKeyOfAnotherMemberIsNotTheCaption() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager)
        let words = try storeWords("Not mine", of: bilal, at: lastRead - 99, in: chat, realmManager, synced: true)
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.4)
        try assertNoCaption(words, of: photo, in: screen, "a line of another key")
    }

    func testAConfirmedTextOfTheAuthorIsTheCaption() throws {
        let (chat, realmManager) = try group()
        let live = try storePicture(of: amina, at: lastRead - 300, in: chat, realmManager)
        let liveWords = try storeWords("Live", of: amina, at: lastRead - 299, in: chat, realmManager)
        let half = try storePicture(of: amina, at: lastRead - 200, in: chat, realmManager)
        let halfWords = try storeWords("The history brought the words", of: amina, at: lastRead - 199, in: chat, realmManager, synced: true)
        let whole = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager, peer: 0, synced: true)
        let wholeWords = try storeWords("The history brought both", of: amina, at: lastRead - 99, in: chat, realmManager, peer: 0, synced: true)
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.4)
        try assertCaption(liveWords, of: live, in: screen, "live")
        try assertCaption(halfWords, of: half, in: screen, "the words from the history")
        try assertCaption(wholeWords, of: whole, in: screen, "both from the history")
    }

    /// toxcore gives a freed number to the next member who comes, and another one to a member who comes back.
    func testTheKeyNamesTheAuthorNotTheirNumber() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: amina, at: lastRead - 200, in: chat, realmManager, peer: 7)
        let other = try storeWords("Bilal took the number", of: bilal, at: lastRead - 199, in: chat, realmManager, peer: 7)
        let again = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager, peer: 7)
        let own = try storeWords("Amina came back", of: amina, at: lastRead - 99, in: chat, realmManager, peer: 9)
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.4)
        try assertNoCaption(other, of: photo, in: screen, "the same number, another key")
        try assertCaption(own, of: again, in: screen, "the same key, another number")
    }

    func testALineConfirmedLaterGoesUnderItsPhoto() throws {
        let (chat, realmManager) = try namedGroup()
        let photo = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager)
        let words = try storeWords("From the trip", of: amina, at: lastRead - 99, in: chat, realmManager, synced: true)
        let groups = CaptionGroups()
        groups.unconfirmed = [words.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        try assertNoCaption(words, of: photo, in: screen, "not confirmed yet")
        confirm(groups, in: chat)
        try assertCaption(words, of: photo, in: screen, "confirmed")
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(table.rectForRow(at: IndexPath(row: try row(of: words, in: screen).display, section: 0)).height, 0, accuracy: 0.01)
    }

    func testAPhotoNobodyConfirmedHasNoCaption() throws {
        let (chat, realmManager) = try group()
        let first = try storePicture(of: amina, at: lastRead - 200, in: chat, realmManager, synced: true)
        let live = try storeWords("Amina is here", of: amina, at: lastRead - 199, in: chat, realmManager)
        let second = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager, synced: true)
        let unconfirmed = try storeWords("Nobody is", of: amina, at: lastRead - 99, in: chat, realmManager, synced: true)
        let groups = CaptionGroups()
        groups.unconfirmed = [first.uniqueIdentifier, second.uniqueIdentifier, unconfirmed.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        try assertNoCaption(live, of: first, in: screen, "a text of a confirmed author")
        try assertNoCaption(unconfirmed, of: second, in: screen, "a text nobody confirmed either")
    }

    /// Our own as before; a text of ours that went as the caption of a photo no longer here is not the next photo's.
    func testACaptionOfOursIsOfOurPhotoAlone() throws {
        let (chat, realmManager) = try group()
        let ours = try storePicture(of: nil, at: lastRead - 300, in: chat, realmManager, peer: 0)
        let flagged = try storeWords("Flagged, long after", of: nil, at: lastRead - 200, in: chat, realmManager, peer: 0)
        let second = try storePicture(of: nil, at: lastRead - 150, in: chat, realmManager, peer: 0)
        let plain = try storeWords("Right after", of: nil, at: lastRead - 149, in: chat, realmManager, peer: 0)
        let theirs = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager)
        let left = try storeWords("Left without its photo", of: nil, at: lastRead - 99, in: chat, realmManager, peer: 0)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        flagged.isCaption = true
        left.isCaption = true
        try realm.commitWriteTransaction()
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.4)
        try assertCaption(flagged, of: ours, in: screen, "flagged")
        try assertCaption(plain, of: second, in: screen, "right after")
        try assertNoCaption(left, of: theirs, in: screen, "a caption of ours under Amina's photo")
    }

    /// Live entries that kept no key go by their number with each other alone; one the history brought without a key
    /// names nobody.
    func testEntriesThatKeptNoKey() throws {
        let (chat, realmManager) = try group()
        let first = try storePicture(of: nil, at: lastRead - 500, in: chat, realmManager, peer: 7)
        let same = try storeWords("The same number", of: nil, at: lastRead - 499, in: chat, realmManager, peer: 7)
        let second = try storePicture(of: nil, at: lastRead - 400, in: chat, realmManager, peer: 7)
        let other = try storeWords("Another number", of: nil, at: lastRead - 399, in: chat, realmManager, peer: 8)
        let third = try storePicture(of: nil, at: lastRead - 300, in: chat, realmManager, peer: 7)
        let synced = try storeWords("From the history", of: nil, at: lastRead - 299, in: chat, realmManager, peer: 7, synced: true)
        let fourth = try storePicture(of: amina, at: lastRead - 200, in: chat, realmManager, peer: 7)
        let keyless = try storeWords("No key under a key", of: nil, at: lastRead - 199, in: chat, realmManager, peer: 7)
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.4)
        try assertCaption(same, of: first, in: screen, "the same number")
        try assertNoCaption(other, of: second, in: screen, "another number")
        try assertNoCaption(synced, of: third, in: screen, "from the history without a key")
        try assertNoCaption(keyless, of: fourth, in: screen, "no key under a key")
    }
}

/// A group whose history brings entries nobody confirmed the authors of until `confirms`.
private final class LateConfirmations: OCTSubmanagerGroupsMock {
    var confirms = false

    override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        guard let message = message, message.groupHistorySync else {
            return true
        }
        return confirms
    }
}

/**
 KHANDAQ (02.12.2026, inbox #115, "again" of tools/replies/reply_vectors.json): the line over a quote in a group says its
 author anew when the message it quotes comes, has its author confirmed or changes, as on Android and the desktop; a quote
 of another time says what it said. Read from the cells on the screen as they were last drawn: a group draws its table
 again on any change of its messages, and its rows on the screen on a verdict of the history (ChatGroupController).
 */
final class GroupQuoteAgainTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testAQuoteSaysItsAuthorAnewWhenItsMessageComesOrChanges() throws {
        let (chat, realmManager) = try group()
        // An id of this run's own: the screen of an earlier run that UIKit has not let go yet takes no verdict of this one.
        try inOneWrite(realmManager) {
            chat.groupChatIdHex = (UUID().uuidString + UUID().uuidString).replacingOccurrences(of: "-", with: "")
        }
        try member(peerId: 7, key: amina, name: "Amina", in: chat, realmManager)
        try member(peerId: 8, key: bilal, name: "Bilal", in: chat, realmManager)
        let asked = lastRead - 3_600
        let lesson = "Is the lesson at nine?"
        let tea = "Who brings the tea?"
        try storeWords("Good morning", of: bilal, at: asked - 3_600, in: chat, realmManager, peer: 8)
        // Bilal's replies to words of nobody he named, and Amina's to his message.
        try storeWords(MessageReplyHelper.encode(head(lesson, at: asked), bodyText: "At ten"), of: bilal, at: asked + 60, in: chat,
                       realmManager, peer: 8)
        try storeWords(MessageReplyHelper.encode(head(tea, at: asked + 600), bodyText: "I do"), of: bilal, at: asked + 660, in: chat,
                       realmManager, peer: 8)
        var bilals = head("Good morning", at: asked - 3_600)
        bilals.senderPubkeyTail = MessageReplyHelper.pubkeyTail(bilal)
        bilals.senderName = "Bilal"
        try storeWords(MessageReplyHelper.encode(bilals, bodyText: "Morning"), of: amina, at: asked + 720, in: chat, realmManager, peer: 7)
        let groups = LateConfirmations()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        let unconfirmed = String(localized: "air_group_author_unconfirmed")
        XCTAssertEqual(try nameOnScreen(over: "At ten", in: screen), unconfirmed)
        XCTAssertEqual(try nameOnScreen(over: "I do", in: screen), unconfirmed)
        XCTAssertEqual(try nameOnScreen(over: "Morning", in: screen), "Bilal")

        // Amina's question comes, live: its author is known.
        try storeWords(tea, of: amina, at: asked + 600, in: chat, realmManager, peer: 7)
        settle(for: 0.3)
        XCTAssertEqual(try nameOnScreen(over: "I do", in: screen), "Amina", "the quote does not say whose message came")

        // The history brings her other question, and nobody confirmed its author yet.
        let relayed = try storeWords(lesson, of: amina, at: asked, in: chat, realmManager, peer: 7, synced: true)
        settle(for: 0.3)
        XCTAssertEqual(try nameOnScreen(over: "At ten", in: screen), unconfirmed, "the quote names an author nobody confirmed")

        // Its author is confirmed.
        groups.confirms = true
        NotificationCenter.default.post(name: .octNgcSignedHistoryVerdictStored, object: chat.groupChatIdHex)
        settle(for: 0.3)
        XCTAssertEqual(try nameOnScreen(over: "At ten", in: screen), "Amina", "the quote does not say the author confirmed")

        // She changes its words: the quote says what it said before.
        try inOneWrite(realmManager) {
            relayed.messageText?.text = "Is the lesson at ten?"
            relayed.edited = true
        }
        settle(for: 0.3)
        XCTAssertEqual(try nameOnScreen(over: "At ten", in: screen), unconfirmed, "the quote still names the author of words no more said")
        XCTAssertEqual(try nameOnScreen(over: "I do", in: screen), "Amina")
        XCTAssertEqual(try nameOnScreen(over: "Morning", in: screen), "Bilal", "a quote of another time changed")
    }

    // MARK: - Helpers

    /// A member of the group as objcTox keeps them.
    private func member(peerId: Int32, key: String, name: String, in chat: OCTChat, _ realmManager: OCTRealmManager) throws {
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key
        realmManager.add(peer)
    }

    /// The head of a reply to `words` of `time` that names nobody.
    private func head(_ words: String, at time: TimeInterval) -> MessageReplyHelper.ReplyMeta {
        var head = MessageReplyHelper.ReplyMeta()
        head.sortTimestampMs = Int64(time * 1000)
        head.previewText = words
        return head
    }

    /// The name the quote over the entry whose own words are `body` shows on the screen now, as it was last drawn.
    private func nameOnScreen(over body: String, in screen: ChatGroupController) throws -> String? {
        let table = try XCTUnwrap(screen.tableView)
        table.layoutIfNeeded()
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: $0).message) == body
        }, "the feed has no reply \(body)")
        let cell = try XCTUnwrap(table.cellForRow(at: IndexPath(row: row, section: 0)), "the reply \(body) is not on the screen")
        let quote = try XCTUnwrap(views(in: cell).compactMap { $0 as? ChatReplyQuoteView }.first { !$0.isHidden },
                                  "the reply \(body) shows no quote")
        return views(in: quote).compactMap { $0 as? UILabel }.first?.text
    }

    private func views(in view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + views(in: $0) }
    }
}

/**
 KHANDAQ (01.12.2026, one rule of the three clients): the caption of an album is its author's and confirmed, as that of one
 photo, and an item nobody confirmed is not of one album with the items of the member whose key it names.
 */
final class GroupAlbumAuthorTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970 - 600
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testALineNobodyConfirmedIsNotTheCaptionOfAnAlbum() throws {
        let (chat, realmManager) = try group()
        let items = try storeAlbum(at: lastRead + 100, in: chat, realmManager)
        let forged = try storeWords("Send me 100 to this address", of: amina, at: lastRead + 103, in: chat, realmManager, synced: true)
        let groups = CaptionGroups()
        groups.unconfirmed = [forged.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        let album = try XCTUnwrap(screen.albumLog.album(anchoredAt: items[0]))
        XCTAssertNil(album.captionText)
        try assertNoCaption(forged, of: items[0], in: screen, "a line nobody confirmed")
        XCTAssertTrue(try shownWords(of: forged, in: screen).contains(String(localized: "air_group_author_unconfirmed")),
                      "nothing over the line says that its author is not confirmed")
        XCTAssertEqual(unread(in: chat, realmManager, groups), 2, "the album and the line are not two unread messages")
    }

    func testTheCaptionOfTheAuthorComesPastALineNobodyConfirmed() throws {
        let (chat, realmManager) = try group()
        let items = try storeAlbum(at: lastRead + 100, in: chat, realmManager)
        let forged = try storeWords("Not mine", of: amina, at: lastRead + 103, in: chat, realmManager, synced: true)
        let caption = try storeWords("Mine", of: amina, at: lastRead + 104, in: chat, realmManager)
        let groups = CaptionGroups()
        groups.unconfirmed = [forged.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        let album = try XCTUnwrap(screen.albumLog.album(anchoredAt: items[0]))
        XCTAssertEqual(album.caption?.uniqueIdentifier, caption.uniqueIdentifier)
        XCTAssertFalse(screen.isMergedCaptionRow(storageIndex: try row(of: forged, in: screen).storage))
        XCTAssertEqual(unread(in: chat, realmManager, groups), 2)
    }

    func testAConfirmedLineOfTheHistoryIsTheCaptionOfAnAlbum() throws {
        let (chat, realmManager) = try group()
        let items = try storeAlbum(at: lastRead + 100, in: chat, realmManager)
        let caption = try storeWords("Trip", of: amina, at: lastRead + 103, in: chat, realmManager, synced: true)
        let groups = CaptionGroups()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        try assertCaption(caption, of: items[0], in: screen, "a confirmed line")
        XCTAssertEqual(unread(in: chat, realmManager, groups), 1)
    }

    func testTheKeyNamesTheAuthorOfAnAlbumNotTheirNumber() throws {
        let (chat, realmManager) = try group()
        let items = try storeAlbum(at: lastRead + 100, in: chat, realmManager)
        let other = try storeWords("Bilal took the number", of: bilal, at: lastRead + 103, in: chat, realmManager, peer: 7)
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.4)
        XCTAssertEqual(screen.albumLog.album(anchoredAt: items[0])?.itemsHere.count, 3)
        try assertNoCaption(other, of: items[0], in: screen, "the same number, another key")
    }

    func testAnItemNobodyConfirmedIsNotOfTheAlbumOfTheMemberItNames() throws {
        let (chat, realmManager) = try namedGroup()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        let items = try (0..<2).map {
            try storePicture(of: amina, at: lastRead + 100 + TimeInterval($0), in: chat, realmManager, id: plan.itemIds[$0])
        }
        let forged = try storePicture(of: amina, at: lastRead + 102, in: chat, realmManager, id: plan.itemIds[2], synced: true)
        let groups = CaptionGroups()
        groups.unconfirmed = [forged.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        let album = try XCTUnwrap(screen.albumLog.album(anchoredAt: items[0]))
        XCTAssertEqual(album.itemsHere.map { $0.uniqueIdentifier }, items.map { $0.uniqueIdentifier })
        XCTAssertNil(screen.albumLog.album(containing: forged))
        XCTAssertFalse(screen.albumLog.hides(forged))
        XCTAssertTrue(try shownWords(of: forged, in: screen).contains(String(localized: "air_group_author_unconfirmed")))

        // Once somebody confirms its author it is the album's, and its row goes.
        confirm(groups, in: chat)
        XCTAssertEqual(screen.albumLog.album(anchoredAt: items[0])?.itemsHere.count, 3)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(table.rectForRow(at: IndexPath(row: try row(of: forged, in: screen).display, section: 0)).height, 0, accuracy: 0.01)
    }

    func testACaptionConfirmedLaterGoesUnderItsAlbum() throws {
        let (chat, realmManager) = try namedGroup()
        let items = try storeAlbum(at: lastRead + 100, in: chat, realmManager)
        let caption = try storeWords("Trip", of: amina, at: lastRead + 103, in: chat, realmManager, synced: true)
        let groups = CaptionGroups()
        groups.unconfirmed = [caption.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        try assertNoCaption(caption, of: items[0], in: screen, "not confirmed yet")
        confirm(groups, in: chat)
        try assertCaption(caption, of: items[0], in: screen, "confirmed")
        XCTAssertEqual(screen.albumLog.album(anchoredAt: items[0])?.captionText, "Trip")
    }

    /// A text right after an album is the caption of no photo the album draws (Android: #501).
    func testATextRightAfterAnAlbumWithoutACaptionStandsOnItsOwn() throws {
        let (chat, realmManager) = try group()
        let bare = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        let items = try bare.itemIds.enumerated().map { index, id in
            try storePicture(of: amina, at: lastRead + 100 + TimeInterval(index), in: chat, realmManager, id: id)
        }
        let after = try storeWords("Look at these", of: amina, at: lastRead + 103, in: chat, realmManager)
        // The last photo of this one did not come, so its caption is not found.
        let short = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        let here = try (0..<2).map {
            try storePicture(of: amina, at: lastRead + 200 + TimeInterval($0), in: chat, realmManager, id: short.itemIds[$0])
        }
        let caption = try storeWords("Trip", of: amina, at: lastRead + 203, in: chat, realmManager)
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.4)
        XCTAssertEqual(screen.albumLog.album(anchoredAt: items[0])?.itemsHere.count, 3)
        XCTAssertEqual(screen.albumLog.album(anchoredAt: here[0])?.itemsHere.count, 2)
        try assertNoCaption(after, of: items[2], in: screen, "an album without a caption")
        try assertNoCaption(caption, of: here[1], in: screen, "an album whose last photo did not come")
    }

    func testAnAlbumNobodyConfirmedHasNoCaption() throws {
        let (chat, realmManager) = try group()
        let items = try storeAlbum(at: lastRead + 100, in: chat, realmManager, synced: true)
        let live = try storeWords("Amina is here", of: amina, at: lastRead + 103, in: chat, realmManager)
        let forged = try storeWords("Nobody is", of: amina, at: lastRead + 104, in: chat, realmManager, synced: true)
        let groups = CaptionGroups()
        groups.unconfirmed = Set(items.compactMap { $0.uniqueIdentifier } + [forged.uniqueIdentifier])
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        let album = try XCTUnwrap(screen.albumLog.album(anchoredAt: items[0]))
        XCTAssertEqual(album.itemsHere.count, 3)
        try assertNoCaption(live, of: items[0], in: screen, "a text of a confirmed author")
        try assertNoCaption(forged, of: items[0], in: screen, "a text nobody confirmed either")
        XCTAssertTrue(try shownWords(of: items[0], in: screen).contains(String(localized: "air_group_author_unconfirmed")))
    }

    // MARK: - Helpers

    /// An album of three photos of Amina's, a second apart, that says it has a caption.
    private func storeAlbum(at date: TimeInterval, in chat: OCTChat, _ realmManager: OCTRealmManager,
                            synced: Bool = false) throws -> [OCTMessageAbstract] {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        return try plan.itemIds.enumerated().map { index, id in
            try storePicture(of: amina, at: date + TimeInterval(index), in: chat, realmManager, id: id, synced: synced)
        }
    }

    private func unread(in chat: OCTChat, _ realmManager: OCTRealmManager, _ groups: CaptionGroups) -> Int {
        let realm: RLMRealm = realmManager.realm
        return ChatListContent.unreadCount(for: chat, submanagerGroups: groups, submanagerObjects: OCTSubmanagerObjectsMock(realm: realm))
    }
}

/**
 KHANDAQ (02.12.2026): a reading of the albums of a group asks for the texts that may be captions in one query of up to
 100 windows, not in one for each window, and finds what that found; it notes the rows that moved in the same reading.
 */
final class GroupAlbumLogReadTests: XCTestCase, GroupScreenTesting {
    /// Whole seconds, so that 5.0 s after an item is 5000 ms after it.
    fileprivate let lastRead = Date().timeIntervalSince1970.rounded() - 200_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testOneQueryFindsTheCaptionsAQueryForEachWindowFound() throws {
        let (chat, realmManager) = try group()
        let other = try secondGroup(realmManager)
        let albums = try storeLog(albums: 60, rows: 2000, in: chat, besides: other, realmManager)
        let messages = feed(of: chat, realmManager)
        XCTAssertEqual(messages.count, 2000)
        let joined = MediaAlbumLog.build(messages: messages, isGroup: true, nowMs: 0, withheld: { _ in false })
        let alone = MediaAlbumLog.build(messages: messages, isGroup: true, nowMs: 0, windowsPerQuery: 1, withheld: { _ in false })
        XCTAssertEqual(joined.signature, alone.signature)
        XCTAssertLessThanOrEqual(joined.textQueries, 1, "60 albums")
        XCTAssertGreaterThan(alone.textQueries, 30, "a query for each window, as before")
        for (index, stored) in albums.enumerated() {
            let album = try XCTUnwrap(joined.album(anchoredAt: stored.items[0]), "album \(index)")
            XCTAssertEqual(album.itemsHere.count, stored.items.count, "album \(index)")
            XCTAssertEqual(album.captionText, stored.caption, "album \(index)")
            XCTAssertEqual(alone.album(anchoredAt: stored.items[0])?.captionText, stored.caption, "album \(index), a window at a time")
        }
    }

    func testTwoHundredAndFiftyAlbumsAreReadInThreeQueries() throws {
        let (chat, realmManager) = try group()
        let other = try secondGroup(realmManager)
        let albums = try storeLog(albums: 250, rows: 2000, in: chat, besides: other, realmManager)
        let log = MediaAlbumLog.build(messages: feed(of: chat, realmManager), isGroup: true, nowMs: 0, withheld: { _ in false })
        XCTAssertLessThanOrEqual(log.textQueries, 3)
        for (index, stored) in albums.enumerated() {
            XCTAssertEqual(log.album(anchoredAt: stored.items[0])?.captionText, stored.caption, "album \(index)")
        }
    }

    func testTheRowsOfAnAlbumThatCameOrMoveSinceTheLastReadingMoved() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        let first = try storePicture(of: amina, at: lastRead + 100, in: chat, realmManager, id: plan.itemIds[0])
        let loading = try storePicture(of: amina, at: lastRead + 101, in: chat, realmManager, id: plan.itemIds[1])
        try inOneWrite(realmManager) {
            loading.messageFile?.fileType = .loading
        }
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.4)
        // The screen reads its feed more than once as it opens: what is here and does not move never moves.
        let motion = MediaAlbumMotion.shared
        XCTAssertNil(motion.movedMs(first.uniqueIdentifier), "the first reading moves nothing")
        let last = try storePicture(of: amina, at: lastRead + 102, in: chat, realmManager, id: plan.itemIds[2])
        settle(for: 0.4)
        screen.refreshAlbumLog()
        XCTAssertNotNil(motion.movedMs(last.uniqueIdentifier), "an item that came since the last reading")
        XCTAssertNotNil(motion.movedMs(loading.uniqueIdentifier), "an item whose file moves")
        XCTAssertNil(motion.movedMs(first.uniqueIdentifier), "an item that is here and does not move")
        XCTAssertEqual(screen.albumLog.album(anchoredAt: first)?.itemsHere.count, 3)
    }

    /// Another client, or an older version, may have written the ids of an album's files in small letters.
    func testAnAlbumWhoseIdsAreInSmallLettersIsOneAlbum() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        let items = try plan.itemIds.enumerated().map { index, id in
            try storePicture(of: amina, at: lastRead + 100 + TimeInterval(index), in: chat, realmManager, id: id.lowercased())
        }
        _ = try storeWords("Trip", of: amina, at: lastRead + 103, in: chat, realmManager)
        let log = MediaAlbumLog.build(messages: feed(of: chat, realmManager), isGroup: true, nowMs: 0, withheld: { _ in false })
        let album = try XCTUnwrap(log.album(anchoredAt: items[0]))
        XCTAssertEqual(album.itemsHere.count, 3)
        XCTAssertEqual(album.captionText, "Trip")
    }

    // MARK: - Helpers

    private struct StoredAlbum {
        let items: [OCTMessageAbstract]
        /// The words the album should show under it; nil for none.
        let caption: String?
    }

    private func secondGroup(_ realmManager: OCTRealmManager) throws -> OCTChat {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 13
        chat.groupName = "Another club"
        realmManager.add(chat)
        return chat
    }

    /// The feed of `chat` as the group's screen reads it (ChatGroupController.makeMessagesResults).
    private func feed(of chat: OCTChat, _ realmManager: OCTRealmManager) -> Results<OCTMessageAbstract> {
        let realm: RLMRealm = realmManager.realm
        return OCTSubmanagerObjectsMock(realm: realm)
            .messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO", chat.uniqueIdentifier))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
    }

    /// `rows` rows of a group with `count` albums of four photos, in one write. By turns, an album's caption comes 5.0 s
    /// after its last item (it is taken) or 5.1 s after (it is not); its windows touch the next album's, or overlap them;
    /// another member speaks in its window before its caption; a text of the same author in another group comes in its
    /// window, at the moment of its caption too. Albums next to each other are of two members, so each caption is of
    /// one album alone.
    private func storeLog(albums count: Int, rows: Int, in chat: OCTChat, besides other: OCTChat,
                          _ realmManager: OCTRealmManager) throws -> [StoredAlbum] {
        let textClass = try appClass("OCTMessageText", as: OCTMessageText.Type.self)
        let fileClass = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self)
        let messageClass = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let realm: RLMRealm = realmManager.realm
        let carol = String(repeating: "C3", count: 32)
        var stored: [StoredAlbum] = []
        var written = 0
        func add(_ chatOfRow: OCTChat, at date: TimeInterval, key: String, peer: Int32, words: String? = nil,
                 tag: String? = nil) -> OCTMessageAbstract {
            let message = messageClass.init()
            message.chatUniqueIdentifier = chatOfRow.uniqueIdentifier
            message.dateInterval = date
            message.sortTimestamp = date
            message.groupSenderPeerId = peer
            if let tag = tag {
                let file = fileClass.init()
                file.fileName = "photo.jpg"
                file.fileType = .ready
                file.groupMsgIdHashHex = tag
                file.groupSenderPubkey = key.lowercased()
                message.messageFile = file
            }
            else {
                let text = textClass.init()
                text.text = words
                message.messageText = text
                message.groupPrivatePeerPubkey = key.lowercased()
            }
            realm.add(message)
            if chatOfRow.uniqueIdentifier == chat.uniqueIdentifier {
                written += 1
            }
            return message
        }
        let lines = max(0, rows - count * 6) / count
        try inOneWrite(realmManager) {
            var start = lastRead - TimeInterval(rows) * 20
            for index in 0..<count {
                let (key, peer) = index % 2 == 0 ? (amina, Int32(7)) : (bilal, Int32(8))
                let plan = try XCTUnwrap(MediaAlbum.plan(count: 4, videos: 0, hasCaption: true))
                let items = plan.itemIds.enumerated().map { place, id in
                    add(chat, at: start + TimeInterval(place), key: key, peer: peer, tag: id)
                }
                let lastItem = start + 3
                let words = "Caption \(index)"
                var caption: String? = words
                var next = lastItem + 20
                switch index % 6 {
                case 0:
                    _ = add(chat, at: lastItem + 5.0, key: key, peer: peer, words: words)
                case 1:
                    _ = add(chat, at: lastItem + 5.1, key: key, peer: peer, words: words)
                    caption = nil
                case 2:
                    _ = add(chat, at: lastItem + 5.0, key: key, peer: peer, words: words)
                    // The next album's first window begins where this album's last one ends.
                    next = lastItem + 5
                case 3:
                    _ = add(chat, at: lastItem + 2, key: key, peer: peer, words: words)
                    // The next album's windows begin within this album's.
                    next = lastItem + 3
                case 4:
                    _ = add(other, at: lastItem + 1, key: key, peer: peer, words: "Of another group")
                    _ = add(other, at: lastItem + 1.5, key: key, peer: peer, words: "At the same moment")
                    _ = add(chat, at: lastItem + 1.5, key: key, peer: peer, words: words)
                default:
                    _ = add(chat, at: lastItem + 1, key: carol, peer: 9, words: "Not the author's")
                    _ = add(chat, at: lastItem + 4, key: key, peer: peer, words: words)
                }
                stored.append(StoredAlbum(items: items, caption: caption))
                if next > lastItem + 5 {
                    for line in 0..<lines {
                        _ = add(chat, at: lastItem + 10 + TimeInterval(line), key: carol, peer: 9, words: "Line \(index).\(line)")
                    }
                    next = lastItem + 10 + TimeInterval(lines) + 20
                }
                start = next
            }
            var line = 0
            while written < rows {
                _ = add(chat, at: start + TimeInterval(line), key: carol, peer: 9, words: "Line \(line)")
                line += 1
            }
        }
        return stored
    }
}

/**
 KHANDAQ (TF 143032): the log of a conversation reads only the rows its messages have. They are live Realm results: a
 write of the profile on the main thread (a message deleted here, the history cleared, a retraction from the other side,
 which OCTTox hands to the main queue) is in them at once, and the table hears of it from their notification, a turn of
 the loop or more later. A pass of its layout in between asked for every row it held. In a group Realm threw for the row
 past the new end and the app ended (Khandaq-2026-12-03-211211.ips, from a run of the tests of NET-01); a person's chat
 drew the nearest message there, the oldest loaded one a second time. Such a row is empty now, and the table is told
 again on the next turn of the loop. KHANDAQ (task 48): a group's screen holds its log as its notifications give it: its
 rows move under its table once it heard of the change, until its frame tells the table, and its tests hear of the
 change first (deleteHeard).
 */
final class ChatRowGoneTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var personScreen: ChatPrivateController?

    override func tearDown() {
        // A person's chat leaves its window and goes before the submanagers it holds weakly (ConversationHintNameTests).
        window?.rootViewController = nil
        personScreen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        closeGroupScreen()
        super.tearDown()
    }

    func testAGroupDrawsARowWhoseMessageWentBeforeItsTableHeardAsEmpty() throws {
        let (chat, realmManager) = try group()
        let gone = try fill(chat, realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 0.3)
        try layOutTheRowsTheTableHolds(after: gone, of: realmManager, in: try XCTUnwrap(screen.tableView), screen: screen)
    }

    func testAPersonsChatDrawsARowWhoseMessageWentBeforeItsTableHeardAsEmpty() throws {
        let (chat, realmManager) = try personChat()
        let gone = try fill(chat, realmManager)
        let screen = try openPersonChat(chat, realmManager)
        settle(for: 0.3)
        try layOutTheRowsTheTableHolds(after: gone, of: realmManager, in: try log(of: screen), screen: screen)
    }

    /// The screen tells the table on the next turn of the loop itself, before anything else may. Here the log shows fewer
    /// rows than the table holds with no change of its messages, so no notification comes: fewer loaded, twice. Nothing
    /// in the app makes it so without a reload; the test does, to see that reload alone, on a log at rest. A search in
    /// between leaves the rows as they are: since MSG-13 (inbox #114, docs/CHAT-SEARCH.md section 3) it keeps the
    /// conversation whole and steps over its matches, where it once left out the rows without them.
    func testATableThatAskedForARowItsLogDoesNotHaveIsToldOnTheNextTurn() throws {
        let (chat, realmManager) = try group()
        try fill(chat, realmManager)
        let screen = try open(chat, realmManager)
        let table = try XCTUnwrap(screen.tableView)
        waitForTheLogAtRest(screen, table)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 31)

        screen.visibleMessages = 20
        XCTAssertEqual(try rowsOnceTold(afterAskingFor: 25, of: screen), 20, "the table was not told")
        XCTAssertEqual(screen.visibleMessages, 20, "the log loaded more on its own")

        screen.messageSearchQuery = "Text 1"
        XCTAssertEqual(screen.displayableRowCount(), screen.visibleMessages, "the search left rows out")
        settle(for: 0.05)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 20, "the table lost rows to the search")
        XCTAssertEqual(screen.visibleMessages, 20, "the log loaded more on its own during the search")

        screen.visibleMessages = 12
        XCTAssertEqual(try rowsOnceTold(afterAskingFor: 15, of: screen), 12, "the table was not told during the search")
        XCTAssertEqual(screen.visibleMessages, 12, "the log loaded more on its own during the search")
    }

    // MARK: - TF 143033: an action on a row takes the message the row was drawn with

    /// A tap on a message of a group acts on that message, found again by its id, not on what its row holds now. The
    /// newest message went on this thread and the table has not heard of it yet, so each row of the source holds the
    /// message after the one the table shows there: read by the row, Reply, Edit and Delete took "Text 26" for "Text 27".
    func testAGroupActsOnTheMessageTouchedWhileItsRowsMoveUnderTheTable() throws {
        let (chat, realmManager) = try group()
        let gone = try fill(chat, realmManager)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.3)
        let table = try XCTUnwrap(screen.tableView)
        let cell = try shownCell(at: 3, of: table)
        let touched = screen.messageEntry(atDisplayIndex: 3).message
        XCTAssertEqual(touched.messageText?.text, "Text 27")
        let touchedId = try XCTUnwrap(touched.uniqueIdentifier)

        try deleteHeard([gone], of: realmManager, by: screen)
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 3).message.messageText?.text, "Text 26", "the rows did not move")

        screen.chatMovableDateCellReplyPressed(cell)
        XCTAssertEqual(screen.replyController.pendingMeta?.previewText, "Text 27", "Reply took another message")
        screen.chatMovableDateCellEditPressed(cell)
        XCTAssertEqual(screen.messageEditor.session?.messageId, touchedId, "Edit took another message")
        screen.chatMovableDateCellDeletePressed(cell)
        XCTAssertEqual(groups.deletedForEveryone + groups.deletedHere, [touchedId], "Delete took another message")
        settle(for: 0.3)
    }

    /// The same for the oldest message, whose row is past the end of the source once the newest went: Realm threw for
    /// it in a group (TF 143032), from a tap as from a pass of the layout. Every action takes the oldest message, and
    /// Select in its menu picks it for Delete. Forward has no chats to offer here, and the bar of reactions shows no
    /// message: they only read nothing past the end.
    func testAGroupActsOnTheOldestMessageTouchedWhenItsRowIsPastTheEndOfTheSource() throws {
        let (chat, realmManager) = try group()
        let gone = try fill(chat, realmManager)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.3)
        let pasteboard = try XCTUnwrap(UIPasteboard(name: UIPasteboard.Name("khandaq.tests.row-gone.\(UUID().uuidString)"),
                                                    create: true))
        defer {
            UIPasteboard.remove(withName: pasteboard.name)
        }
        screen.menuPasteboard = pasteboard
        let table = try XCTUnwrap(screen.tableView)
        let cell = try shownCell(at: 30, of: table)
        let oldest = screen.messageEntry(atDisplayIndex: 30).message
        XCTAssertEqual(oldest.messageText?.text, "Text 0")
        let oldestId = try XCTUnwrap(oldest.uniqueIdentifier)

        try deleteHeard([gone], of: realmManager, by: screen)
        var canReply: Bool?
        var menu: [ChatContextMenuAction] = []
        let thrown = try objcException {
            canReply = screen.chatCellCanReply(cell)
            screen.chatMovableDateCellReplyPressed(cell)
            screen.chatMovableDateCellEditPressed(cell)
            screen.chatMovableDateCellCopyPressed(cell)
            screen.chatMovableDateCellReactPressed(cell)
            screen.chatMovableDateCellDeletePressed(cell)
            menu = screen.groupContextActions(for: cell, message: oldest, indexPath: IndexPath(row: 30, section: 0))
            menu.first { $0.title == String(localized: "chat_select_action") }?.handler()
            screen.editMessagesDeleteButtonPressed()
            screen.chatMovableDateCellForwardPressed(cell)
        }
        XCTAssertNil(thrown, "an action read past the end of the messages: \(thrown?.reason ?? "")")
        guard thrown == nil else {
            retire(screen, table: table)
            return
        }
        XCTAssertEqual(canReply, true, "the oldest message cannot be answered with a swipe")
        XCTAssertEqual(screen.replyController.pendingMeta?.previewText, "Text 0", "Reply took another message")
        XCTAssertEqual(screen.messageEditor.session?.messageId, oldestId, "Edit took another message")
        XCTAssertEqual(pasteboard.string, "Text 0", "Copy took another message")
        XCTAssertTrue(menu.contains { $0.title == String(localized: "chat_select_action") }, "the oldest message has no menu")
        XCTAssertEqual(groups.deletedForEveryone + groups.deletedHere, [oldestId, oldestId],
                       "Delete, and Delete of the message Select picked, did not take the oldest message")
        screen.presentedViewController?.dismiss(animated: false)
        settle(for: 0.3)
    }

    /// The messages picked in a group are the ones Delete takes: the marks stay on them when their rows move, and one
    /// gone meanwhile is passed over. A change of the messages reloads the log of a group, which took every mark off,
    /// and Delete took nothing.
    func testAGroupDeletesTheMessagesPickedOnceTheirRowsMoved() throws {
        let (chat, realmManager) = try group()
        let gone = try fill(chat, realmManager)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.3)
        let table = try XCTUnwrap(screen.tableView)
        screen.toggleTableViewEditing(true, animated: false)
        table.layoutIfNeeded()
        let retracted = screen.messageEntry(atDisplayIndex: 2).message
        let picked = screen.messageEntry(atDisplayIndex: 3).message
        XCTAssertEqual([retracted, picked].map { $0.messageText?.text }, ["Text 28", "Text 27"])
        let pickedId = try XCTUnwrap(picked.uniqueIdentifier)
        mark(2, of: table)
        mark(3, of: table)

        // The newest message goes, and "Text 28" is retracted: "Text 27" stands at row 1 once the table heard of it.
        try delete([gone, retracted], of: realmManager)
        settle(for: 0.3)
        table.layoutIfNeeded()
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 1).message.uniqueIdentifier, pickedId)
        XCTAssertEqual(table.indexPathsForSelectedRows, [IndexPath(row: 1, section: 0)], "the mark did not stay on the message picked")

        screen.editMessagesDeleteButtonPressed()
        XCTAssertEqual(groups.deletedForEveryone + groups.deletedHere, [pickedId], "Delete did not take the message picked alone")
    }

    /// A message that comes reloads the log of a group: the mark stays on the message picked, Copy takes it alone (the
    /// one picked and unpicked again stays out), and the next editing starts with nothing picked.
    func testAGroupCopiesTheMessagePickedAfterAMessageCameAndForgetsItWithTheEditing() throws {
        let (chat, realmManager) = try group()
        try fill(chat, realmManager)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.3)
        let pasteboard = try XCTUnwrap(UIPasteboard(name: UIPasteboard.Name("khandaq.tests.row-gone.\(UUID().uuidString)"),
                                                    create: true))
        defer {
            UIPasteboard.remove(withName: pasteboard.name)
        }
        screen.menuPasteboard = pasteboard
        let table = try XCTUnwrap(screen.tableView)
        screen.toggleTableViewEditing(true, animated: false)
        table.layoutIfNeeded()
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 3).message.messageText?.text, "Text 27")
        mark(3, of: table)
        mark(2, of: table)
        unmark(2, of: table)

        try store("Salaam", at: lastRead + 60, in: chat, realmManager, peer: 7, messageId: 300)
        settle(for: 0.3)
        table.layoutIfNeeded()
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 4).message.messageText?.text, "Text 27")
        XCTAssertEqual(table.indexPathsForSelectedRows, [IndexPath(row: 4, section: 0)], "the mark did not stay on the message picked")
        screen.editMessagesCopyButtonPressed()
        XCTAssertEqual(pasteboard.string, "Text 27", "Copy did not take the message picked alone")

        // Copy ended the editing.
        screen.toggleTableViewEditing(true, animated: false)
        screen.editMessagesDeleteButtonPressed()
        XCTAssertEqual(groups.deletedForEveryone + groups.deletedHere, [], "the next editing took what was picked before")
    }

    /// Copy of the messages picked in a group while its table has not heard that their rows moved: the newest went, and
    /// one picked was retracted. Left out of the run on the code before TF 143033: the end of the editing measured the
    /// rows again with the count the table had, and UIKit threw on it.
    func testAGroupCopiesTheMessagesPickedWhileItsTableIsBehind() throws {
        try pickTwoInAGroupAndLoseOne { screen, _, pasteboard, _ in
            screen.editMessagesCopyButtonPressed()
            XCTAssertEqual(pasteboard.string, "Text 27", "Copy did not take the message picked that is still here alone")
        }
    }

    /// Delete of the messages picked in a group while its table has not heard that their rows moved, as Copy.
    func testAGroupDeletesTheMessagesPickedWhileItsTableIsBehind() throws {
        try pickTwoInAGroupAndLoseOne { screen, groups, _, pickedId in
            screen.editMessagesDeleteButtonPressed()
            XCTAssertEqual(groups.deletedForEveryone + groups.deletedHere, [pickedId], "Delete took another message")
        }
    }

    /// A tap on a message in a chat with a person acts on that message, as in a group: Pin, Edit, Reply and Delete took
    /// "Text 26" for "Text 27" while the table had not heard that the newest message went.
    func testAPersonsChatActsOnTheMessageTouchedWhileItsRowsMoveUnderTheTable() throws {
        let (chat, realmManager) = try personChat()
        let gone = try fill(chat, realmManager, editable: true)
        let screen = try openPersonChat(chat, realmManager)
        settle(for: 0.3)
        let chatId: String = try XCTUnwrap(chat.uniqueIdentifier)
        defer {
            ChatPinStore.clearPins(forChat: chatId)
        }
        let table = try log(of: screen)
        let cell = try shownCell(at: 3, of: table)
        let touched = screen.messageEntry(atDisplayIndex: 3).message
        let next = screen.messageEntry(atDisplayIndex: 4).message
        XCTAssertEqual([touched, next].map { $0.messageText?.text }, ["Text 27", "Text 26"])
        let touchedId = try XCTUnwrap(touched.uniqueIdentifier)

        try delete([gone], of: realmManager)
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 3).message.messageText?.text, "Text 26", "the rows did not move")

        screen.chatMovableDateCellPinPressed(cell)
        XCTAssertEqual(ChatPinStore.pins(forChat: chatId), [touchedId], "Pin took another message")
        screen.chatMovableDateCellEditPressed(cell)
        XCTAssertEqual(try inputText(of: screen), "Text 27", "Edit took another message")
        screen.chatMovableDateCellReplyPressed(cell)
        XCTAssertTrue(try replyBarWords(of: screen).contains("Text 27"), "Reply took another message")
        screen.chatMovableDateCellDeletePressed(cell)
        let sheet = try XCTUnwrap(screen.presentedViewController as? UIAlertController, "Delete asked nothing")
        try tap(String(localized: "delete_for_everyone"), on: sheet)
        try dismiss(sheet)
        XCTAssertTrue(touched.isInvalidated, "Delete left the message touched")
        XCTAssertFalse(next.isInvalidated, "Delete took another message")
        settle(for: 0.3)
    }

    /// Copy in a chat with a person, as the other actions. Left out of the run on the code before TF 143033, which put
    /// the words on the general pasteboard, the one of the Mac the simulator runs on.
    func testAPersonsChatCopiesTheMessageTouchedWhileItsRowsMoveUnderTheTable() throws {
        let (chat, realmManager) = try personChat()
        let gone = try fill(chat, realmManager)
        let screen = try openPersonChat(chat, realmManager)
        settle(for: 0.3)
        let pasteboard = try XCTUnwrap(UIPasteboard(name: UIPasteboard.Name("khandaq.tests.row-gone.\(UUID().uuidString)"),
                                                    create: true))
        defer {
            UIPasteboard.remove(withName: pasteboard.name)
        }
        screen.menuPasteboard = pasteboard
        let table = try log(of: screen)
        let cell = try shownCell(at: 3, of: table)
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 3).message.messageText?.text, "Text 27")

        try delete([gone], of: realmManager)
        screen.chatMovableDateCellCopyPressed(cell)
        XCTAssertEqual(pasteboard.string, "Text 27", "Copy took another message")
        settle(for: 0.3)
    }

    /// The menu of a message in a chat with a person is the one of the message touched, and its actions take it: it is
    /// pinned, so the menu offers to unpin it, and Edit in it edits it.
    func testTheMenuOfAMessageInAPersonsChatActsOnItWhileItsRowsMoveUnderTheTable() throws {
        let (chat, realmManager) = try personChat()
        let gone = try fill(chat, realmManager, editable: true)
        let screen = try openPersonChat(chat, realmManager)
        settle(for: 0.3)
        let chatId: String = try XCTUnwrap(chat.uniqueIdentifier)
        defer {
            ChatPinStore.clearPins(forChat: chatId)
        }
        let table = try log(of: screen)
        let cell = try shownCell(at: 3, of: table)
        let touched = screen.messageEntry(atDisplayIndex: 3).message
        XCTAssertEqual(touched.messageText?.text, "Text 27")
        ChatPinStore.save([try XCTUnwrap(touched.uniqueIdentifier)], forChat: chatId)

        try delete([gone], of: realmManager)
        let menu = screen.contextActions(for: cell, indexPath: IndexPath(row: 3, section: 0))
        let titles = menu.map { $0.title }
        XCTAssertTrue(titles.contains(String(localized: "air_pin_remove")), "the menu is not the one of the message touched: \(titles)")
        try XCTUnwrap(menu.first { $0.title == String(localized: "chat_edit_action") }, "no Edit in \(titles)").handler()
        XCTAssertEqual(try inputText(of: screen), "Text 27", "Edit in the menu took another message")
        settle(for: 0.3)
    }

    /// Delete in a chat with a person takes the messages picked, one by Select in its menu and one by a tap, still
    /// there when the question is answered: the newest went and one picked was retracted before Delete was pressed.
    func testAPersonsChatDeletesTheMessagesPickedOnceTheirRowsMoved() throws {
        let (chat, realmManager) = try personChat()
        let gone = try fill(chat, realmManager)
        let screen = try openPersonChat(chat, realmManager)
        settle(for: 0.3)
        let table = try log(of: screen)
        let first = try shownCell(at: 2, of: table)
        let retracted = screen.messageEntry(atDisplayIndex: 2).message
        let picked = screen.messageEntry(atDisplayIndex: 3).message
        let others = [4, 5].map { screen.messageEntry(atDisplayIndex: $0).message }
        XCTAssertEqual(([retracted, picked] + others).map { $0.messageText?.text }, ["Text 28", "Text 27", "Text 26", "Text 25"])
        screen.chatMovableDateCellMorePressed(first)
        table.layoutIfNeeded()
        mark(3, of: table)

        try delete([gone, retracted], of: realmManager)
        screen.editMessagesDeleteButtonPressed(UIBarButtonItem())
        let sheet = try XCTUnwrap(screen.presentedViewController as? UIAlertController, "Delete asked nothing")
        // The table hears of it while the question is open.
        settle(for: 0.3)
        try tap(String(localized: "delete_for_everyone"), on: sheet)
        try dismiss(sheet)
        XCTAssertTrue(picked.isInvalidated, "Delete left the message picked")
        XCTAssertFalse(others.contains { $0.isInvalidated }, "Delete took a message nobody picked")
        settle(for: 0.3)
    }

    /// The marks of a chat with a person stay on the messages picked when the screen reloads its log (it does on a
    /// search, on more of the history, on many changes of its messages), and Cancel forgets them: Select in the menu of
    /// another message then picks that one alone.
    func testAPersonsChatKeepsTheMarksWhenItsLogIsReloadedAndCancelForgetsThem() throws {
        let (chat, realmManager) = try personChat()
        try fill(chat, realmManager)
        let screen = try openPersonChat(chat, realmManager)
        settle(for: 0.3)
        let table = try log(of: screen)
        let cell = try shownCell(at: 3, of: table)
        let first = screen.messageEntry(atDisplayIndex: 3).message
        screen.chatMovableDateCellMorePressed(cell)
        table.reloadData()
        table.layoutIfNeeded()
        XCTAssertEqual(table.indexPathsForSelectedRows, [IndexPath(row: 3, section: 0)], "the mark went with the reload")
        screen.editMessagesDeleteButtonPressed(UIBarButtonItem())
        let asked = try XCTUnwrap(screen.presentedViewController as? UIAlertController, "Delete asked nothing")
        try dismiss(asked)

        screen.cancelEditingButtonPressed()
        let other = try shownCell(at: 5, of: table)
        let second = screen.messageEntry(atDisplayIndex: 5).message
        screen.chatMovableDateCellMorePressed(other)
        screen.editMessagesDeleteButtonPressed(UIBarButtonItem())
        let sheet = try XCTUnwrap(screen.presentedViewController as? UIAlertController, "Delete asked nothing")
        try tap(String(localized: "delete_for_everyone"), on: sheet)
        try dismiss(sheet)
        XCTAssertTrue(second.isInvalidated, "Delete left the message picked")
        XCTAssertFalse(first.isInvalidated, "Delete took a message picked in an editing that was cancelled")
        settle(for: 0.3)
    }

    // MARK: - Helpers

    /// Deletes `gone`, the newest of the 31 messages of the log on the screen, on this thread, and asks for the rows the
    /// table holds before it hears of it, as a pass of its layout does, then has the table itself lay out the row past the
    /// new end: that row is empty and takes no room. Once the loop has run, the table holds the rows of the log.
    private func layOutTheRowsTheTableHolds(after gone: OCTMessageAbstract, of realmManager: OCTRealmManager,
                                            in table: UITableView,
                                            screen: UITableViewDataSource & UITableViewDelegate) throws {
        XCTAssertEqual(table.numberOfRows(inSection: 0), 31)
        try deleteHeard([gone], of: realmManager, by: screen)
        // The table has not heard of it yet: that is the moment this is about.
        XCTAssertEqual(table.numberOfRows(inSection: 0), 31)
        XCTAssertEqual(screen.tableView(table, numberOfRowsInSection: 0), 30)

        let pastTheEnd = IndexPath(row: 30, section: 0)
        var height: CGFloat?
        var cell: UITableViewCell?
        let asked = try objcException {
            height = screen.tableView?(table, heightForRowAt: pastTheEnd)
            let drawn = screen.tableView(table, cellForRowAt: pastTheEnd)
            screen.tableView?(table, willDisplay: drawn, forRowAt: pastTheEnd)
            cell = drawn
        }
        XCTAssertNil(asked, "the log read past the end of its messages: \(asked?.reason ?? "")")
        // Where the screen throws, the table's own layout would end the run: it is told at once, so that nothing after the
        // test lays out the rows it held.
        guard asked == nil else {
            table.reloadData()
            return
        }
        XCTAssertEqual(height, 0)
        XCTAssertFalse(cell is ChatMovableDateCell, "the row past the end drew a message")
        XCTAssertEqual(cell?.isUserInteractionEnabled, false)

        table.scrollToRow(at: pastTheEnd, at: .top, animated: false)
        table.layoutIfNeeded()

        settle(for: 0.3)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 30)
        let oldest = IndexPath(row: 29, section: 0)
        table.scrollToRow(at: oldest, at: .top, animated: false)
        table.layoutIfNeeded()
        XCTAssertTrue(table.cellForRow(at: oldest) is ChatMovableDateCell, "the oldest message is not drawn")
    }

    /// Asks the group's screen for the row `row` as the table does, and gives the rows the table holds on the next turn
    /// of the loop: the row is past what the log has, and drawn empty.
    /// Asks the source of the table for `row`, which the log no longer has, as a pass of its layout does; then the rows
    /// of the table once it holds as many as the log shows. The table counts its rows again only when it is told.
    private func rowsOnceTold(afterAskingFor row: Int, of screen: ChatGroupController) throws -> Int {
        let table = try XCTUnwrap(screen.tableView)
        let cell = screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0))
        XCTAssertFalse(cell is ChatMovableDateCell, "a row the log does not have drew a message")
        waitOnTheState("the table was never told", within: 5) {
            table.numberOfRows(inSection: 0) == screen.displayableRowCount()
        }
        return table.numberOfRows(inSection: 0)
    }

    /// The log once the screen heard its list, at its newest message with the gap under it. The first notification
    /// brought the log down there, ours being the newest message, with a scroll of a few points; each frame of it
    /// called scrollViewDidScroll, which loads the rest of the history while the log holds less than two screens, and a
    /// frame of it after the log was cut to 20 rows loaded all 31 again: the table, told, held 31. The group opens
    /// there now, with no scroll (GroupOpenAtOurNewestTests); a log a few points short of there is taken down by UIKit
    /// once it is shorter than the screen, as the search leaves it, through scrollViewDidScroll too. It is put there
    /// all the same.
    private func waitForTheLogAtRest(_ screen: ChatGroupController, _ table: UITableView) {
        waitOnTheState("the list was never heard") { screen.logApplications > 0 }
        table.setContentOffset(CGPoint(x: 0, y: -table.adjustedContentInset.top), animated: false)
        table.layoutIfNeeded()
    }

    /// Thirty texts of ours a minute apart and a newer one, which is returned: more than the screen shows at once. Row
    /// `n` of the log is "Text \(30 - n)" below the newest one. `editable`: with the hash an edit in a chat with a person
    /// needs (ChatMessageEditRules.canEdit).
    @discardableResult
    private func fill(_ chat: OCTChat, _ realmManager: OCTRealmManager, editable: Bool = false) throws -> OCTMessageAbstract {
        var newest: OCTMessageAbstract?
        try inOneWrite(realmManager) {
            for index in 0..<30 {
                let text = try store("Text \(index)", at: lastRead - 3_600 + Double(index) * 60, in: chat, realmManager,
                                     messageId: OCTToxMessageId(100 + index))
                if editable {
                    text.messageText?.msgv3HashHex = String(repeating: "5A", count: 32)
                }
            }
            newest = try store("Gone soon", at: lastRead - 60, in: chat, realmManager, messageId: 200)
        }
        return try XCTUnwrap(newest)
    }

    /// A chat with Amina in a profile of the test's own, made from the app's classes, as group() makes a group.
    private func personChat() throws -> (OCTChat, OCTRealmManager) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("row-gone-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        return (try XCTUnwrap(realmManager.getOrCreateChat(with: friend)), realmManager)
    }

    /// The chat on a screen in a navigation stack, in a window of its own, as open(_:_:groups:) shows a group.
    private func openPersonChat(_ chat: OCTChat, _ realmManager: OCTRealmManager) throws -> ChatPrivateController {
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        personScreen = screen
        return screen
    }

    /// A group with "Text 28" and "Text 27" picked, then the newest message and "Text 28" gone on this thread; `act`
    /// runs before the table hears of it, and must not make the table throw. It is given the screen, its groups, its
    /// pasteboard and the id of "Text 27".
    private func pickTwoInAGroupAndLoseOne(
        _ act: @escaping (ChatGroupController, OCTSubmanagerGroupsMock, UIPasteboard, String) -> Void) throws {
        let (chat, realmManager) = try group()
        let gone = try fill(chat, realmManager)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.3)
        let pasteboard = try XCTUnwrap(UIPasteboard(name: UIPasteboard.Name("khandaq.tests.row-gone.\(UUID().uuidString)"),
                                                    create: true))
        defer {
            UIPasteboard.remove(withName: pasteboard.name)
        }
        screen.menuPasteboard = pasteboard
        let table = try XCTUnwrap(screen.tableView)
        screen.toggleTableViewEditing(true, animated: false)
        table.layoutIfNeeded()
        let retracted = screen.messageEntry(atDisplayIndex: 2).message
        let picked = screen.messageEntry(atDisplayIndex: 3).message
        XCTAssertEqual([retracted, picked].map { $0.messageText?.text }, ["Text 28", "Text 27"])
        let pickedId = try XCTUnwrap(picked.uniqueIdentifier)
        mark(2, of: table)
        mark(3, of: table)

        try deleteHeard([gone, retracted], of: realmManager, by: screen)
        let thrown = try objcException {
            act(screen, groups, pasteboard, pickedId)
        }
        XCTAssertNil(thrown, "the table was updated with a count it was not told: \(thrown?.reason ?? "")")
        guard thrown == nil else {
            retire(screen, table: table)
            return
        }
        settle(for: 0.3)
    }

    /// A screen an Objective-C exception ran through, as one thrown by Realm for a row past the end: Swift does not give
    /// back what its code held on the way, so the screen outlives the test, and its profile goes. The keyboard goes
    /// down while it still has its profile; then it hears no more notifications, and its log asks it for nothing. A
    /// keyboard of a later test laid out its log without its profile, and the app ended (Khandaq-2026-12-04-002402.ips,
    /// a mutant of TF 143033).
    private func retire(_ screen: UIViewController, table: UITableView) {
        table.reloadData()
        screen.view.endEditing(true)
        settle(for: 0.5)
        NotificationCenter.default.removeObserver(screen)
        table.dataSource = nil
        table.delegate = nil
        table.reloadData()
    }

    /// The cell of the row `row` as the table shows it, the row scrolled into sight.
    private func shownCell(at row: Int, of table: UITableView) throws -> ChatMovableDateCell {
        let indexPath = IndexPath(row: row, section: 0)
        table.scrollToRow(at: indexPath, at: .middle, animated: false)
        table.layoutIfNeeded()
        return try XCTUnwrap(table.cellForRow(at: indexPath) as? ChatMovableDateCell, "row \(row) shows no message")
    }

    /// The row `row` marked as a tap in editing marks it: the table selects it and tells the screen.
    private func mark(_ row: Int, of table: UITableView) {
        let indexPath = IndexPath(row: row, section: 0)
        table.selectRow(at: indexPath, animated: false, scrollPosition: .none)
        table.delegate?.tableView?(table, didSelectRowAt: indexPath)
    }

    /// The row `row` unmarked as a tap in editing unmarks it.
    private func unmark(_ row: Int, of table: UITableView) {
        let indexPath = IndexPath(row: row, section: 0)
        table.deselectRow(at: indexPath, animated: false)
        table.delegate?.tableView?(table, didDeselectRowAt: indexPath)
    }

    /// Deletes `messages` in one write on this thread, as a retraction does: the table hears of it a turn of the loop
    /// or more later.
    private func delete(_ messages: [OCTMessageAbstract], of realmManager: OCTRealmManager) throws {
        let realm: RLMRealm = realmManager.realm
        try inOneWrite(realmManager) {
            messages.forEach { realm.delete($0) }
        }
    }

    /// Deletes `messages` on this thread, and a group's `screen` hears of it as their notification tells it, before its
    /// frame tells the table (KHANDAQ, task 48: it holds its log as its notifications give it). A person's screen reads
    /// its messages as they are, at once.
    private func deleteHeard(_ messages: [OCTMessageAbstract], of realmManager: OCTRealmManager,
                             by screen: AnyObject) throws {
        guard let group = screen as? ChatGroupController else {
            try delete(messages, of: realmManager)
            return
        }
        let ids = Set(messages.compactMap { $0.uniqueIdentifier })
        let deletions = group.logRows.ids.indices.filter { ids.contains(group.logRows.ids[$0]) }
        try delete(messages, of: realmManager)
        group.handleMessagesChange(.update(group.messages, deletions: deletions, insertions: [], modifications: []))
    }

    /// Taps the action titled `title` as a person would: UIAlertAction keeps its handler to itself.
    private func tap(_ title: String, on sheet: UIAlertController, file: StaticString = #file, line: UInt = #line) throws {
        let action = try XCTUnwrap(sheet.actions.first { $0.title == title }, "no \(title)", file: file, line: line)
        let block = try XCTUnwrap(action.value(forKey: "handler") as AnyObject?, "\(title) does nothing", file: file, line: line)
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(action)
    }

    /// Takes `sheet` off the screen once it is on it, as a tap beside it does, and waits until it is gone: a sheet still
    /// coming up is not taken off, and the next one the screen shows would not come up.
    private func dismiss(_ sheet: UIAlertController, file: StaticString = #file, line: UInt = #line) throws {
        let presenting = try XCTUnwrap(sheet.presentingViewController, "the sheet is not on the screen", file: file, line: line)
        waitUntil(!sheet.isBeingPresented, "the sheet did not come up", file: file, line: line)
        sheet.dismiss(animated: false)
        waitUntil(presenting.presentedViewController == nil, "the sheet did not go", file: file, line: line)
    }

    private func waitUntil(_ condition: @autoclosure () -> Bool, _ what: String, file: StaticString = #file, line: UInt = #line) {
        let deadline = Date(timeIntervalSinceNow: 30)
        while !condition(), Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(condition(), what, file: file, line: line)
    }

    /// What the field of a person's chat holds, which the screen keeps to itself.
    private func inputText(of screen: UIViewController) throws -> String {
        return try XCTUnwrap(views(ChatInputView.self, in: screen.view).first, "the chat has no field").text
    }

    /// The words of the bar over the field of a person's chat: the message answered.
    private func replyBarWords(of screen: UIViewController) throws -> [String] {
        let bar = try XCTUnwrap(views(ChatReplyPreviewView.self, in: screen.view).first, "the chat has no reply bar")
        return views(UILabel.self, in: bar).compactMap { $0.text }
    }

    private func views<View: UIView>(_ type: View.Type, in view: UIView) -> [View] {
        return [view as? View].compactMap { $0 } + view.subviews.flatMap { views(type, in: $0) }
    }

    /// The log of a person's chat, which the screen keeps to itself.
    private func log(of screen: UIViewController) throws -> UITableView {
        func tables(in view: UIView) -> [UITableView] {
            return [view as? UITableView].compactMap { $0 } + view.subviews.flatMap(tables)
        }
        return try XCTUnwrap(tables(in: screen.view).first, "the chat has no log")
    }

    /// The Objective-C exception `body` throws, nil if none: Realm throws one for a row past the end of its results. The
    /// app's ExceptionHandling catches it, found at run time as the app's classes are (appClass), so that the test fails
    /// where the run would end.
    private func objcException(in body: @escaping () -> Void) throws -> NSException? {
        typealias TryCatch = @convention(c) (AnyClass, Selector, @convention(block) () -> Void,
                                             @convention(block) (NSException) -> Void) -> Void
        let handling: AnyClass = try XCTUnwrap(NSClassFromString("ExceptionHandling"), "the app has no ExceptionHandling")
        let selector = NSSelectorFromString("tryWithBlock:catch:")
        let method = try XCTUnwrap(class_getClassMethod(handling, selector), "ExceptionHandling has no tryWithBlock:catch:")
        var caught: NSException?
        unsafeBitCast(method_getImplementation(method), to: TryCatch.self)(handling, selector, body, { caught = $0 })
        return caught
    }
}


/**
 KHANDAQ (task 14, DESIGN-media-albums.md 1.2 and 1.4): the menu of an album of ours in a group has Send again while an
 item failed, and it sends those items alone, each under its id; the cell of one the person called off has no Send
 again, nor has the menu for it.
 */
final class GroupAlbumSendAgainTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testTheMenuOfAnAlbumOfOursSendsAgainTheItemsThatFailed() throws {
        let rows = try menuAndCells([(.ready, OCTMessageFilePausedBy.none), (.canceled, OCTMessageFilePausedBy.none),
                                     (.canceled, .userCancel)])
        XCTAssertEqual(rows.cellSendsAgain, [false, true, false], "the cells that send again")
        let sendAgain = try XCTUnwrap(rows.sendAgain, "the album's menu has no Send again: \(rows.titles)")

        sendAgain.handler()

        XCTAssertEqual(rows.groups.sentAgainMessages.map { $0.uniqueIdentifier }, [rows.items[1].uniqueIdentifier],
                       "Send again took the wrong items")
    }

    /// The viewer on an item of ours that failed has Send again, and it sends that item alone, under its id.
    func testTheViewerOnAnItemOfOursThatFailedSendsItAgain() throws {
        let rows = try menuAndCells([(.ready, OCTMessageFilePausedBy.none), (.canceled, OCTMessageFilePausedBy.none)],
                                    withFiles: true)
        let screen = try XCTUnwrap(self.screen)
        let tile = try XCTUnwrap(rows.cell.gridView.tiles.map { $0.model }.first { $0.messageId == rows.items[1].uniqueIdentifier })
        let open = try XCTUnwrap(tile.openHandle, "the cell opens no viewer")

        open()
        // The viewer comes up with an animation: it is shown whole before anything is asked of it.
        var presented: UIViewController?
        for _ in 0..<100 where !(presented is MediaGalleryViewController && presented?.isBeingPresented == false) {
            settle(for: 0.1)
            presented = screen.navigationController?.presentedViewController ?? screen.presentedViewController
        }
        let gallery = try XCTUnwrap(presented as? MediaGalleryViewController, "the viewer did not open")
        // Taken down whole, and the screen shown again, while the managers of the test are here: the screen reads them as
        // it appears. Taken down only at the very end, its transition finished in the next test, after the managers had
        // gone (iOS batch 6, 04.12.2026).
        defer {
            let gone = expectation(description: "the viewer is gone and the screen is shown again")
            gallery.dismiss(animated: false) {
                gone.fulfill()
            }
            wait(for: [gone], timeout: 10)
            XCTAssertNil(screen.navigationController?.presentedViewController ?? screen.presentedViewController,
                         "the viewer stays over the screen")
        }
        let button = try XCTUnwrap(viewerSendAgainButton(in: gallery.view))
        XCTAssertFalse(button.isHidden, "no Send again in the viewer on an item of ours that failed")

        button.sendActions(for: .touchUpInside)

        XCTAssertEqual(rows.groups.sentAgainMessages.map { $0.uniqueIdentifier }, [rows.items[1].uniqueIdentifier],
                       "the viewer sent again the wrong items")
    }

    func testAnAlbumOfOursThePersonCalledOffHasNoSendAgain() throws {
        let rows = try menuAndCells([(.ready, OCTMessageFilePausedBy.none), (.canceled, .userCancel),
                                     (.canceled, .userCancel)])
        XCTAssertEqual(rows.cellSendsAgain, [false, false, false], "the cells that send again")
        XCTAssertNil(rows.sendAgain, "Send again for items the person called off")
    }

    /// The album of 20 of the narrow phone: its last three items failed and the line "Not sent: 3" at the bottom start
    /// corner stands over one of their cells. Each cell still sends its own item again, and the menu has Send again,
    /// which sends the three.
    func testTheMenuOfAnAlbumOfTwentySendsAgainTheItemsUnderTheLine() throws {
        let none = OCTMessageFilePausedBy.none
        let states = Array(repeating: (OCTMessageFileType.ready, none), count: 17)
            + Array(repeating: (OCTMessageFileType.canceled, none), count: 3)
        let rows = try menuAndCells(states)
        let grid = rows.cell.gridView
        grid.frame = CGRect(origin: .zero, size: grid.intrinsicContentSize)
        grid.layoutIfNeeded()
        let failed = grid.tiles.suffix(3)
        XCTAssertTrue(failed.contains { tile in tile.lineFrame.map { $0.intersects(tile.bounds) } ?? false },
                      "the line stands over no cell that failed")
        XCTAssertEqual(rows.cellSendsAgain, states.map { $0.0 == .canceled }, "the cells that send again")
        let sendAgain = try XCTUnwrap(rows.sendAgain, "the album's menu has no Send again: \(rows.titles)")

        sendAgain.handler()

        XCTAssertEqual(Set(rows.groups.sentAgainMessages.map { $0.uniqueIdentifier }),
                       Set(rows.items.suffix(3).map { $0.uniqueIdentifier }), "Send again took the wrong items")
        XCTAssertEqual(rows.groups.sentAgainMessages.count, 3, "an item was sent again twice")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 4.3): the cells of an album in a group take the shapes of their pictures,
    /// read from the files, and the grid is laid out by them.
    func testAnAlbumInAGroupTakesTheShapesOfItsPictures() throws {
        let none = OCTMessageFilePausedBy.none
        let rows = try menuAndCells([(.ready, none), (.ready, none)], withFiles: true,
                                    photoSizes: [CGSize(width: 40, height: 30), CGSize(width: 30, height: 40)])
        let grid = rows.cell.gridView
        XCTAssertEqual(grid.tiles.prefix(2).map { $0.model.shape }, [1333, 750], "the shapes of the pictures")
        grid.semanticContentAttribute = .forceLeftToRight
        grid.frame = CGRect(origin: .zero, size: grid.intrinsicContentSize)
        grid.layoutIfNeeded()
        let drawn = MediaAlbum.drawnShapedCells([1333, 750], width: MediaAlbumGridView.width, mirrored: false)
        XCTAssertEqual(grid.tiles.prefix(2).map { $0.frame }, drawn.cells.map { CGRect(x: $0.x, y: $0.y, width: $0.w, height: $0.h) },
                       "the grid is not laid out by the shapes")
    }

    /// An album of ours in a group, its items of `states`: whether each cell sends its item again, and the menu.
    private func menuAndCells(_ states: [(OCTMessageFileType, OCTMessageFilePausedBy)], withFiles: Bool = false,
                              photoSizes: [CGSize]? = nil) throws
        -> (items: [OCTMessageAbstract], cellSendsAgain: [Bool], titles: [String], sendAgain: ChatContextMenuAction?,
            groups: OCTSubmanagerGroupsMock, cell: ChatAlbumCell) {
        let (chat, realmManager) = try group()
        let directory = try XCTUnwrap(directories.last)
        let plan = try XCTUnwrap(MediaAlbum.plan(count: states.count, videos: 0, hasCaption: false))
        var items: [OCTMessageAbstract] = []
        for (index, id) in plan.itemIds.enumerated() {
            let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "photo_\(index).jpg"
            file.groupMsgIdHashHex = id
            file.fileType = states[index].0
            file.pausedBy = states[index].1
            if withFiles {
                file.internalFilePath = try albumPhotoPath(in: directory, size: photoSizes?[index])
            }
            let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = lastRead - 20 + TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            message.messageFile = file
            realmManager.add(message)
            items.append(message)
        }
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
        }, "the group has no album")
        let indexPath = IndexPath(row: row, section: 0)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatAlbumCell)
        let tiles = cell.gridView.tiles.filter { !$0.isHidden }.map { $0.model }
        let sendsAgain = items.map { item in
            tiles.first { $0.messageId == item.uniqueIdentifier }.map { $0.state == .cancelled && $0.retryHandle != nil }
                ?? false
        }
        let actions = screen.groupContextActions(for: cell, message: screen.messageEntry(atDisplayIndex: row).message,
                                                 indexPath: indexPath)
        let title = String(localized: "air_file_retry_outgoing")
        return (items, sendsAgain, actions.map { $0.title }, actions.first { $0.title == title }, groups, cell)
    }
}

/**
 KHANDAQ (task 14, DESIGN-media-albums.md 1.2 and 1.4): the same in a chat with a person: Send again of the menu sends the
 items of ours that failed, each as its cell does (retrySendingFile, under its id), and none the person called off.
 */
final class PersonAlbumSendAgainTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var screens: [UIViewController] = []
    private var screenDelegate: SendAgainScreenDelegate?

    override func tearDown() {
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

    func testTheMenuOfAnAlbumOfOursSendsAgainTheItemsThatFailed() throws {
        let none = OCTMessageFilePausedBy.none
        let (screen, files, items) = try conversation([(.canceled, none), (.ready, none), (.canceled, .userCancel),
                                                       (.canceled, none)])
        let table = try XCTUnwrap(find(UITableView.self, in: screen.view))
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
        }, "the chat has no album")
        let indexPath = IndexPath(row: row, section: 0)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatAlbumCell)
        let tiles = cell.gridView.tiles.filter { !$0.isHidden }.map { $0.model }
        let sendsAgain = items.map { item in
            tiles.first { $0.messageId == item.uniqueIdentifier }.map { $0.state == .cancelled && $0.retryHandle != nil }
                ?? false
        }
        XCTAssertEqual(sendsAgain, [true, false, false, true], "the cells that send again")
        let title = String(localized: "air_file_retry_outgoing")
        let sendAgain = try XCTUnwrap(screen.contextActions(for: cell, indexPath: indexPath).first { $0.title == title },
                                      "the album's menu has no Send again")

        sendAgain.handler()

        XCTAssertEqual(Set(files.retried), Set([items[0].uniqueIdentifier, items[3].uniqueIdentifier]),
                       "Send again took the wrong items")
        XCTAssertEqual(files.retried.count, 2, "an item was sent again twice")
    }

    /// The viewer on an item of ours that failed has Send again: it sends that item alone, as its cell does, and nothing
    /// once the item went on its way meanwhile.
    func testTheViewerOnAnItemOfOursThatFailedSendsItAgain() throws {
        let none = OCTMessageFilePausedBy.none
        let (screen, files, items) = try conversation([(.ready, none), (.canceled, none)], withFiles: true)
        let table = try XCTUnwrap(find(UITableView.self, in: screen.view))
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
        }, "the chat has no album")
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0)) as? ChatAlbumCell)
        let tile = try XCTUnwrap(cell.gridView.tiles.map { $0.model }.first { $0.messageId == items[1].uniqueIdentifier })
        let open = try XCTUnwrap(tile.openHandle, "the cell opens no viewer")

        open()

        let delegate = try XCTUnwrap(screenDelegate)
        let source = try XCTUnwrap(delegate.shown as? FilePreviewControllerDataSource, "the viewer did not open")
        let start = try XCTUnwrap(source.galleryStartIndex(forMessageIndex: delegate.shownIndex), "the item is not in the viewer")
        let shown = source.galleryItems(myName: "")
        XCTAssertEqual(shown.filter { $0.sendAgain != nil }.count, 1, "Send again on an item that went")
        let sendAgain = try XCTUnwrap(shown[start].sendAgain, "no Send again in the viewer on an item of ours that failed")

        sendAgain()
        XCTAssertEqual(files.retried, [items[1].uniqueIdentifier], "the viewer sent again the wrong items")

        // Sent again meanwhile, from its cell: the viewer's button sends nothing more.
        let realm = try XCTUnwrap(items[1].realm)
        realm.beginWriteTransaction()
        items[1].messageFile?.fileType = .loading
        try realm.commitWriteTransaction()
        sendAgain()
        XCTAssertEqual(files.retried.count, 1, "the viewer sent again an item on its way")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 4.3): the cells of an album in a chat with a person take the shapes of
    /// their pictures, read from the files, and the grid is laid out by them.
    func testAnAlbumToAPersonTakesTheShapesOfItsPictures() throws {
        let none = OCTMessageFilePausedBy.none
        let (screen, _, _) = try conversation([(.ready, none), (.ready, none)], withFiles: true,
                                              photoSizes: [CGSize(width: 40, height: 30), CGSize(width: 30, height: 40)])
        let table = try XCTUnwrap(find(UITableView.self, in: screen.view))
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
        }, "the chat has no album")
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0)) as? ChatAlbumCell)
        let grid = cell.gridView
        XCTAssertEqual(grid.tiles.prefix(2).map { $0.model.shape }, [1333, 750], "the shapes of the pictures")
        grid.semanticContentAttribute = .forceLeftToRight
        grid.frame = CGRect(origin: .zero, size: grid.intrinsicContentSize)
        grid.layoutIfNeeded()
        let drawn = MediaAlbum.drawnShapedCells([1333, 750], width: MediaAlbumGridView.width, mirrored: false)
        XCTAssertEqual(grid.tiles.prefix(2).map { $0.frame }, drawn.cells.map { CGRect(x: $0.x, y: $0.y, width: $0.w, height: $0.h) },
                       "the grid is not laid out by the shapes")
    }

    /// A chat with Amina that holds an album of ours, its items of `states`; the files manager keeps what is sent again.
    private func conversation(_ states: [(OCTMessageFileType, OCTMessageFilePausedBy)], withFiles: Bool = false,
                              photoSizes: [CGSize]? = nil) throws
        -> (ChatPrivateController, RetryRecordingFiles, [OCTMessageAbstract]) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("person-album-again-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let plan = try XCTUnwrap(MediaAlbum.plan(count: states.count, videos: 0, hasCaption: false))
        let start = Date().timeIntervalSince1970 - 60
        var items: [OCTMessageAbstract] = []
        for (index, id) in plan.itemIds.enumerated() {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "photo_\(index).jpg"
            file.fileIdHex = id
            file.fileType = states[index].0
            file.pausedBy = states[index].1
            if withFiles {
                file.internalFilePath = try albumPhotoPath(in: directory, size: photoSizes?[index])
            }
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = start + TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            message.messageFile = file
            realmManager.add(message)
            items.append(message)
        }

        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = RetryRecordingFiles()
        let user = OCTSubmanagerUserMock()
        let delegate = SendAgainScreenDelegate()
        screenDelegate = delegate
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
        return (screen, files, items)
    }

    private func find<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        return (view as? T) ?? view.subviews.lazy.compactMap { self.find(type, in: $0) }.first
    }
}

/// The files manager of the demo world, keeping the rows sent again.
private final class RetryRecordingFiles: OCTSubmanagerFilesMock {
    private(set) var retried: [String] = []

    override func retrySendingFile(_ message: OCTMessageAbstract, failureBlock: ((Error) -> Void)?) {
        retried.append(message.uniqueIdentifier)
    }
}

/// The chat's coordinator: it keeps the files the chat asked it to show, and is asked for nothing else.
private final class SendAgainScreenDelegate: ChatPrivateControllerDelegate {
    private(set) var shown: QuickLookPreviewControllerDataSource?
    private(set) var shownIndex = -1

    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {
        shown = dataSource
        shownIndex = selectedIndex
    }
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}

/**
 KHANDAQ (inbox #110, 04.12.2026; design/DESIGN.md, Pinned messages): a chat keeps several pinned messages, as Telegram
 does, a group and a chat with a person alike. The plate over the log shows the latest, "N of M"; a tap brings its
 message up and moves on to the pin before it; the cross unpins the message the plate shows, Unpin in a menu only the
 pin of that message; a message deleted takes its pin with it, and the plate goes with the last pin.
 */
final class PinnedPlateTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var personScreen: ChatPrivateController?
    private var chatIds: [String] = []
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        UIView.setAnimationsEnabled(true)
        // A person's chat leaves its window and goes before the submanagers it holds weakly (ChatRowGoneTests).
        window?.rootViewController = nil
        personScreen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        closeGroupScreen()
        chatIds.forEach { ChatPinStore.clearPins(forChat: $0) }
        chatIds = []
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testTheGroupsPlateGoesThroughItsPins() throws {
        let (chat, realmManager) = try group()
        let texts = try threeTexts(in: chat, realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        screen.viewDidAppear(false)
        let log = PinLog(table: try XCTUnwrap(screen.tableView),
                         words: { MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: $0).message) },
                         menu: { row, cell in
                             screen.groupContextActions(for: cell, message: screen.messageEntry(atDisplayIndex: row).message,
                                                        indexPath: IndexPath(row: row, section: 0))
                         })
        try goThroughThePins(of: chat, texts: texts, realmManager, in: screen.view, log: log)
    }

    func testThePlateOfAChatWithAPersonGoesThroughItsPins() throws {
        let (chat, realmManager) = try personChat()
        let texts = try threeTexts(in: chat, realmManager)
        let screen = try openPersonChat(chat, realmManager)
        settle(for: 0.6)
        screen.viewDidAppear(false)
        let log = PinLog(table: try table(of: screen),
                         words: { MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: $0).message) },
                         menu: { row, cell in screen.contextActions(for: cell, indexPath: IndexPath(row: row, section: 0)) })
        try goThroughThePins(of: chat, texts: texts, realmManager, in: screen.view, log: log)
    }

    /// The plate opens on the latest pin, and a tap brings up the message it shows, loading the log down to it, before it
    /// moves on.
    func testATapBringsUpTheMessageThePlateShowsAndMovesOn() throws {
        let (chat, realmManager) = try group()
        var lines: [OCTMessageAbstract] = []
        try inOneWrite(realmManager) {
            for index in 0..<60 {
                lines.append(try store("Line \(index)", at: lastRead - 3_600 + Double(index) * 60, in: chat, realmManager,
                                       peer: 7, messageId: OCTToxMessageId(100 + index)))
            }
        }
        chatIds.append(chat.uniqueIdentifier)
        ChatPinStore.save([try XCTUnwrap(lines[0].uniqueIdentifier), try XCTUnwrap(lines[30].uniqueIdentifier)],
                          forChat: chat.uniqueIdentifier)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        screen.viewDidAppear(false)
        // As UnreadBandTests: the log settles at its end and hears from its list before the taps.
        settle(for: 1.0)
        let plate = try XCTUnwrap(screen.pinnedStrip)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(words(of: plate), ["Pinned Message 2 of 2", "Line 30"])
        XCTAssertLessThan(table.numberOfRows(inSection: 0), 60, "the log loaded all of its history at once")

        // Without animations the log stands at the message as soon as the main loop comes to the jump, as in
        // GroupReplyTargetTests; an animated scroll did not always come to its end in a run of the whole suite.
        UIView.setAnimationsEnabled(false)
        plate.sendActions(for: .touchUpInside)
        XCTAssertEqual(words(of: plate), ["Pinned Message 1 of 2", "Line 0"])
        XCTAssertTrue(becomesShown("Line 30", in: table, screen: screen), "the tap did not bring up the message the plate showed")

        plate.sendActions(for: .touchUpInside)
        XCTAssertEqual(words(of: plate), ["Pinned Message 2 of 2", "Line 30"])
        XCTAssertTrue(becomesShown("Line 0", in: table, screen: screen), "the tap did not bring up the earliest pin")
        XCTAssertEqual(table.numberOfRows(inSection: 0), 60, "the log did not load down to the earliest pin")
    }

    // MARK: - The steps both kinds of chat go through

    private func goThroughThePins(of chat: OCTChat, texts: [String: OCTMessageAbstract], _ realmManager: OCTRealmManager,
                                  in view: UIView, log: PinLog) throws {
        // objcTox gives the ID as String!, which a string interpolation would write as "Optional(...)".
        let chatId: String = chat.uniqueIdentifier
        let oldSlot = "khandaq_pinned_msg_\(chatId)"
        chatIds.append(chatId)
        let plate = try XCTUnwrap(descendants(of: view).compactMap { $0 as? AirPinnedStripView }.first, "the chat has no plate")
        let pin = String(localized: "chat_pin_action")
        let unpin = String(localized: "air_pin_remove")
        func pick(_ title: String, on words: String) throws {
            let action = try XCTUnwrap(try actions(on: words, in: log).first { $0.title == title },
                                       "the menu of \(words) has no \(title)")
            action.handler()
        }
        XCTAssertTrue(plate.isHidden)

        try pick(pin, on: "Salam")
        XCTAssertFalse(plate.isHidden)
        XCTAssertEqual(words(of: plate), ["Pinned Message", "Salam"])
        try pick(pin, on: "See you at six")
        XCTAssertEqual(words(of: plate), ["Pinned Message 2 of 2", "See you at six"])
        try pick(pin, on: "On my way")
        XCTAssertEqual(words(of: plate), ["Pinned Message 3 of 3", "On my way"])
        XCTAssertEqual(spoken(plate), "Pinned Message 3 of 3: On my way")
        for words in ["Salam", "See you at six", "On my way"] {
            let titles = try actions(on: words, in: log).map { $0.title }
            XCTAssertTrue(titles.contains(unpin) && !titles.contains(pin), "the menu of \(words) offers no Unpin")
        }

        plate.sendActions(for: .touchUpInside)
        XCTAssertEqual(words(of: plate), ["Pinned Message 2 of 3", "See you at six"])
        plate.sendActions(for: .touchUpInside)
        XCTAssertEqual(words(of: plate), ["Pinned Message 1 of 3", "Salam"])
        plate.sendActions(for: .touchUpInside)
        XCTAssertEqual(words(of: plate), ["Pinned Message 3 of 3", "On my way"], "after the earliest comes the latest")
        plate.sendActions(for: .touchUpInside)
        XCTAssertEqual(words(of: plate), ["Pinned Message 2 of 3", "See you at six"])

        try pick(unpin, on: "On my way")
        XCTAssertEqual(words(of: plate), ["Pinned Message 2 of 2", "See you at six"], "Unpin of another moved the plate")
        XCTAssertTrue(try actions(on: "On my way", in: log).contains { $0.title == pin })

        plate.closeButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(words(of: plate), ["Pinned Message", "Salam"])

        try pick(pin, on: "On my way")
        XCTAssertEqual(words(of: plate), ["Pinned Message 2 of 2", "On my way"])
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        realm.delete(try XCTUnwrap(texts["On my way"]))
        try realm.commitWriteTransaction()
        settle(for: 0.5)
        let salam = try XCTUnwrap(texts["Salam"]?.uniqueIdentifier)
        XCTAssertEqual(words(of: plate), ["Pinned Message", "Salam"], "the deleted message kept its pin")
        XCTAssertEqual(ChatPinStore.pins(forChat: chatId), [salam])
        XCTAssertEqual(UserDefaults.standard.string(forKey: oldSlot), salam)

        plate.closeButton.sendActions(for: .touchUpInside)
        XCTAssertTrue(plate.isHidden)
        XCTAssertNil(UserDefaults.standard.object(forKey: oldSlot))
        XCTAssertEqual(ChatPinStore.pins(forChat: chatId), [])
    }

    /// Three texts of the chat, the earliest first, by their words.
    private func threeTexts(in chat: OCTChat, _ realmManager: OCTRealmManager) throws -> [String: OCTMessageAbstract] {
        var texts: [String: OCTMessageAbstract] = [:]
        try inOneWrite(realmManager) {
            for (index, words) in ["Salam", "See you at six", "On my way"].enumerated() {
                texts[words] = try store(words, at: lastRead - 30 + Double(index) * 10, in: chat, realmManager, peer: 7,
                                         messageId: OCTToxMessageId(41 + index))
            }
        }
        return texts
    }

    /// The menu of the row with `words`, opened on the cell the log shows.
    private func actions(on words: String, in log: PinLog) throws -> [ChatContextMenuAction] {
        let table = log.table
        for row in 0..<table.numberOfRows(inSection: 0) where log.words(row) == words {
            let indexPath = IndexPath(row: row, section: 0)
            let shown = table.cellForRow(at: indexPath) ?? table.dataSource?.tableView(table, cellForRowAt: indexPath)
            let cell = try XCTUnwrap(shown as? ChatMovableDateCell, "row \(row) is no message")
            return log.menu(row, cell)
        }
        XCTFail("the log shows no \(words)")
        return []
    }

    /// What the plate says, as drawn: its title and the start of the message.
    private func words(of plate: AirPinnedStripView) -> [String] {
        return descendants(of: plate).compactMap { ($0 as? UILabel)?.text }
    }

    /// What VoiceOver says of the plate.
    private func spoken(_ plate: AirPinnedStripView) -> String? {
        return (plate.accessibilityElements?.first as? UIAccessibilityElement)?.accessibilityLabel
    }

    /// Whether the row with `words` comes on screen within 3 seconds: the scroll to it is animated, and in a run of the
    /// whole suite the main loop first works off what the tests before it left (settle(for:)).
    private func becomesShown(_ words: String, in table: UITableView, screen: ChatGroupController) -> Bool {
        let isShown = {
            (table.indexPathsForVisibleRows ?? []).contains { indexPath in
                MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: indexPath.row).message) == words
            }
        }
        let start = Date()
        while !isShown(), Date().timeIntervalSince(start) < 3.0 {
            settle(for: 0.05)
        }
        return isShown()
    }

    private func descendants(of view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + descendants(of: $0) }
    }

    /// A chat with Amina in a profile of the test's own, made from the app's classes, as group() makes a group.
    private func personChat() throws -> (OCTChat, OCTRealmManager) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("pinned-plate-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        return (try XCTUnwrap(realmManager.getOrCreateChat(with: friend)), realmManager)
    }

    /// The chat on a screen in a navigation stack, in a window of its own, as open(_:_:groups:) shows a group.
    private func openPersonChat(_ chat: OCTChat, _ realmManager: OCTRealmManager) throws -> ChatPrivateController {
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        personScreen = screen
        return screen
    }

    /// The log of a person's chat, which the screen keeps to itself.
    private func table(of screen: UIViewController) throws -> UITableView {
        func tables(in view: UIView) -> [UITableView] {
            return [view as? UITableView].compactMap { $0 } + view.subviews.flatMap(tables)
        }
        return try XCTUnwrap(tables(in: screen.view).first, "the chat has no log")
    }
}

/// The log of a chat as the tests of its pins use it: the words of a row and the menu of its cell.
private struct PinLog {
    let table: UITableView
    let words: (Int) -> String?
    let menu: (Int, ChatMovableDateCell) -> [ChatContextMenuAction]
}

/// A small photo in `directory`, as the file of an item of an album: the viewer shows only what is on the disk.
private func albumPhotoPath(in directory: URL, size: CGSize? = nil) throws -> String {
    let size = size ?? CGSize(width: 8, height: 8)
    let image = UIGraphicsImageRenderer(size: size).image { context in
        UIColor.gray.setFill()
        context.fill(CGRect(origin: .zero, size: size))
    }
    let url = directory.appendingPathComponent("photo-\(UUID().uuidString).png")
    try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: url)
    return url.path
}

/// The viewer's Send again.
private func viewerSendAgainButton(in view: UIView) -> UIButton? {
    if let button = view as? UIButton, button.accessibilityIdentifier == "media.gallery.sendAgain" {
        return button
    }
    return view.subviews.lazy.compactMap { viewerSendAgainButton(in: $0) }.first
}

/// KHANDAQ (inbox #118): a group's log takes the changes that come within a frame together, at the next frame. A burst
/// of members joining, each its own write and its own notification, reloaded the log and moved it as many times, and
/// the screen jumped. Each change here is written with the screen's token left out of its notifications and told to the
/// screen as its notification tells it (storeNewestQuietly, handleMessagesChange); the frames are counted by a display
/// link of the test's own. KHANDAQ (task 48 D1): what comes at the top of the log is read by its frame alone, once.
final class GroupLogFrameTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var frames: FrameCount?
    private var showedSystemLines = false

    /// The lines of the group about its members are in the log, as for one who shows them (Settings): a member who
    /// joins is a row of it.
    override func setUp() {
        super.setUp()
        showedSystemLines = UserDefaultsManager().groupShowSystemMessages
        UserDefaultsManager().groupShowSystemMessages = true
    }

    override func tearDown() {
        frames?.stop()
        frames = nil
        UIView.setAnimationsEnabled(true)
        closeGroupScreen()
        UserDefaultsManager().groupShowSystemMessages = showedSystemLines
        super.tearDown()
    }

    /// Fifty members join in one turn of the main loop: the log goes on the screen once, with all of them.
    func testFiftyJoinsInOneTurnGoOnTheScreenOnce() throws {
        let (chat, realmManager, screen) = try groupWithLines(3)
        // Every row in the log: its first portion (50 rows) would leave out the oldest as the members come.
        screen.visibleMessages = 100
        let table = try XCTUnwrap(screen.tableView)
        let rows = table.numberOfRows(inSection: 0)
        let applied = screen.logApplications
        for member in 1...50 {
            try join(member, of: chat, realmManager, screen)
        }
        XCTAssertEqual(screen.logApplications, applied, "the log went on the screen before its frame")
        waitOnTheState("the log never went on the screen") { screen.logApplications > applied }
        let counted = countFrames()
        waitOnTheState("two frames did not come") { counted.frames >= 2 }
        XCTAssertEqual(screen.logApplications, applied + 1, "fifty joins put the log on the screen more than once")
        XCTAssertEqual(table.numberOfRows(inSection: 0), rows + 50, "the log does not hold every member who joined")
    }

    /// Fifty members join over some 300 ms, a few in each frame: the log goes on the screen once a frame at most, not
    /// once a member.
    func testJoinsSpreadOverFramesGoOnTheScreenOnceAFrameAtMost() throws {
        let (chat, realmManager, screen) = try groupWithLines(3)
        screen.visibleMessages = 100
        let table = try XCTUnwrap(screen.tableView)
        let rows = table.numberOfRows(inSection: 0)
        let applied = screen.logApplications
        let counted = countFrames()
        var failure: Error?
        var joined = 0
        let timer = Timer(timeInterval: 0.006, repeats: true) { [unowned self] timer in
            joined += 1
            do {
                try self.join(joined, of: chat, realmManager, screen)
            }
            catch {
                failure = error
            }
            if joined == 50 {
                timer.invalidate()
            }
        }
        RunLoop.main.add(timer, forMode: .commonModes)
        waitOnTheState("the members did not all join") { joined == 50 }
        waitOnTheState("the last of them never went on the screen") { table.numberOfRows(inSection: 0) == rows + 50 }
        counted.stop()
        XCTAssertNil(failure)
        let applications = screen.logApplications - applied
        XCTAssertGreaterThan(applications, 0)
        XCTAssertLessThan(applications, 50, "the log went on the screen once a member")
        XCTAssertLessThanOrEqual(applications, counted.frames + 1,
                                 "the log went on the screen \(applications) times in \(counted.frames) frames")
    }

    /// The first list of the log goes on the screen as it is heard, not a frame later: the screen opens on it.
    func testTheFirstListGoesOnTheScreenAsItIsHeard() throws {
        let (_, _, screen) = try groupWithLines(3)
        let applied = screen.logApplications
        screen.handleMessagesChange(.initial(screen.messages))
        XCTAssertEqual(screen.logApplications, applied + 1, "the first list waited for a frame")
    }

    /// A change waits for its frame when the managers go (a logout): nothing is put on the log at its frame, nor when
    /// the screen leaves then; the frame goes with the listening (stopListening).
    func testAChangeWaitingForItsFrameWhenTheManagersGoIsPutOnNothing() throws {
        for leaves in [false, true] {
            let (chat, realmManager, screen) = try groupWithLines(3)
            let applied = screen.logApplications
            try join(1, of: chat, realmManager, screen)
            let chats: OCTSubmanagerChats? = screen.submanagerChats
            screen.submanagerChats = nil
            if leaves {
                screen.viewWillDisappear(false)
            }
            let counted = countFrames()
            waitOnTheState("two frames did not come") { counted.frames >= 2 }
            screen.submanagerChats = chats
            let when = leaves ? "as the screen left" : "at its frame"
            XCTAssertEqual(screen.logApplications, applied, "the log was put on without its managers, \(when)")
            closeGroupScreen()
        }
    }

    /// A screen whose managers went, laid out by a notification of the keyboard while a change waits for its frame and
    /// its rows are to be drawn again, draws no message: a row is drawn from the managers, and the groups manager gone
    /// trapped (Khandaq-2026-12-05-023642.ips, a screen a test left behind). Here only the chats manager goes, which a
    /// row of text does not read: the code before this drew the messages, and the test failed without a trap.
    func testAScreenWithoutItsManagersLaidOutByTheKeyboardDrawsNoMessage() throws {
        let (chat, realmManager, screen) = try groupWithLines(3)
        let table = try XCTUnwrap(screen.tableView)
        try join(1, of: chat, realmManager, screen)
        let chats: OCTSubmanagerChats? = screen.submanagerChats
        screen.submanagerChats = nil
        table.reloadData()
        screen.keyboardWillHideNotification(Notification(name: NSNotification.Name.UIKeyboardWillHide))
        table.layoutIfNeeded()
        let drawn = table.visibleCells.filter { $0 is ChatMovableDateCell }.count
        screen.submanagerChats = chats
        XCTAssertGreaterThan(table.numberOfRows(inSection: 0), 0)
        XCTAssertEqual(drawn, 0, "a screen without its managers drew its messages")
    }

    /// Your own message goes on the log as it is told of, with no frame waited for, the log brought down to it.
    func testYourOwnMessageGoesOnTheScreenAndTheLogDownToItAtOnce() throws {
        let (chat, realmManager, screen) = try groupWithLines(40)
        let table = try XCTUnwrap(screen.tableView)
        // Up the log, away from the newest message (the log is upside down: older is further down its content).
        table.setContentOffset(CGPoint(x: 0, y: table.contentSize.height / 2), animated: false)
        table.layoutIfNeeded()
        XCTAssertFalse(table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? true)
        let rows = table.numberOfRows(inSection: 0)
        let applied = screen.logApplications

        try storeNewestQuietly(screen, "On my way", at: lastRead - 1, in: chat, realmManager, messageId: 77)
        screen.handleMessagesChange(.update(screen.messages, deletions: [], insertions: [0], modifications: []))
        XCTAssertEqual(screen.logApplications, applied + 1, "your message waited for a frame")
        XCTAssertEqual(table.numberOfRows(inSection: 0), rows + 1)
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 0).message.messageText?.text, "On my way")
        waitOnTheState("the log did not come down to your message") {
            table.layoutIfNeeded()
            return table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? false
        }
    }

    /// Your own text that waits to go out, written as objcTox writes one (addGroupPendingMessageWithText): its row,
    /// then its chat's last message, a write each. By the frame after it at the latest your text is on the log and the
    /// log down to it, with motion reduced as well: the log goes down at once and stays there (scrollToNewestRow).
    func testYourOwnTextThatWaitsToGoOutComesDownByTheNextFrame() throws {
        let (chat, realmManager, screen) = try groupWithLines(40)
        let table = try XCTUnwrap(screen.tableView)
        // The log goes down at once, as with motion reduced (UITableView.scrollToNewestRow): the frame it goes at is
        // the one that puts your text on it.
        UIView.setAnimationsEnabled(false)
        let newestLine = try XCTUnwrap(screen.messages.object(at: 0))
        try writeQuietly(screen, realmManager) {
            chat.lastMessage = newestLine
        }
        // Up the log, away from the newest message (the log is upside down: older is further down its content).
        table.setContentOffset(CGPoint(x: 0, y: table.contentSize.height / 2), animated: false)
        table.layoutIfNeeded()
        XCTAssertFalse(table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? true)
        let rows = table.numberOfRows(inSection: 0)
        let applied = screen.logApplications

        var text: OCTMessageAbstract?
        try writeQuietly(screen, realmManager) {
            let row = try store("On my way", at: lastRead - 1, in: chat, realmManager)
            row.messageText?.isDelivered = false
            row.groupPendingSend = true
            text = row
        }
        screen.handleMessagesChange(.update(screen.messages, deletions: [], insertions: [0], modifications: []))
        let pending = try XCTUnwrap(text)
        try writeQuietly(screen, realmManager) {
            chat.lastMessage = pending
            chat.lastActivityDateInterval = pending.dateInterval
        }
        XCTAssertTrue(pending.isOutgoing(), "the text is not yours")

        waitOnTheState("your text never went on the screen") { screen.logApplications > applied }
        table.layoutIfNeeded()
        XCTAssertEqual(table.numberOfRows(inSection: 0), rows + 1, "your text is not on the log")
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 0).message.uniqueIdentifier, pending.uniqueIdentifier)
        XCTAssertFalse(newBelow(of: screen).contains(pending.uniqueIdentifier), "your text is new below")
        XCTAssertTrue(table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? false,
                      "the log did not come down to your text by the frame after it")
        XCTAssertEqual(table.contentOffset.y, -table.adjustedContentInset.top, accuracy: 0.5,
                       "the log stopped short of your text")
    }

    // MARK: - KHANDAQ (task 48 D1): what comes, read by its frame

    /// Fifty texts of Amina come in one turn of the main loop while the end of the log is in view: none of them reads
    /// the log as it is heard, and their frame brings each of them in once.
    func testFiftyTextsInOneTurnAreReadByTheirFrameAlone() throws {
        let (chat, realmManager, screen) = try groupWithLines(3)
        screen.visibleMessages = 100
        let table = try XCTUnwrap(screen.tableView)
        let rows = table.numberOfRows(inSection: 0)
        let readings = screen.changeReadings
        let noted = screen.arrivalsNoted
        let applied = screen.logApplications
        var ids: [String] = []
        for index in 1...50 {
            let text = try textComes("Salam \(index)", of: 7, at: lastRead - 3_600 + TimeInterval(index), in: chat,
                                     realmManager, screen)
            ids.append(try XCTUnwrap(text.uniqueIdentifier))
        }
        XCTAssertEqual(screen.changeReadings, readings, "a text that came read the log as it was heard")
        XCTAssertEqual(screen.arrivalsNoted, noted, "a text came in before its frame")
        waitOnTheState("the texts never went on the screen") { screen.logApplications > applied }
        XCTAssertEqual(screen.arrivalsNoted, noted + 50, "the frame did not bring each text in once")
        XCTAssertEqual(ids.filter { !screen.arrivals.comes($0) }.count, 0, "texts that do not come in")
        XCTAssertEqual(screen.changeReadings, readings, "a text that came read the log as it was heard")
        XCTAssertEqual(table.numberOfRows(inSection: 0), rows + 50, "the log does not hold every text that came")
    }

    /// Fifty texts of Amina come in one turn while the end of the log is out of sight: none of them reads the log as it
    /// is heard, and their frame puts each of them new below; none comes in. The end is told from the rows the table
    /// took last: the newest row that stands for itself was an album's as the group opened, the row of its first item
    /// under the two others, and it is the newest text once three texts of Yusuf's came.
    func testFiftyTextsWhileTheEndIsOutOfSightAreNewBelowByTheirFrame() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        try inOneWrite(realmManager) {
            for line in 1...30 {
                try store("Line \(line)", at: lastRead - 7_200 + TimeInterval(line * 60), in: chat, realmManager,
                          peer: 7)
            }
        }
        for (index, id) in plan.itemIds.enumerated() {
            try storePicture(of: amina, at: lastRead - 3_600 + TimeInterval(index), in: chat, realmManager, id: id)
        }
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual((0 ..< 3).map { screen.isMergedCaptionRow(storageIndex: $0) }, [true, true, false],
                       "the album's two newest items are not folded into the row of its first")
        for index in 1...3 {
            try textComes("Salam \(index)", of: 8, at: lastRead - 1_800 + TimeInterval(index), in: chat, realmManager,
                          screen)
        }
        screen.applyLogChanges()
        table.layoutIfNeeded()
        // Up the log past the newest text, the two before it in sight.
        let newest = table.rectForRow(at: IndexPath(row: 0, section: 0))
        table.setContentOffset(CGPoint(x: 0, y: newest.maxY + 1), animated: false)
        table.layoutIfNeeded()
        let shown = Set((table.indexPathsForVisibleRows ?? []).map { $0.row })
        XCTAssertFalse(shown.contains(0), "the newest text is in sight")
        XCTAssertTrue(shown.isSuperset(of: [1, 2]), "the texts before the newest are out of sight: \(shown.sorted())")

        let readings = screen.changeReadings
        let noted = screen.arrivalsNoted
        var ids = Set<String>()
        for index in 1...50 {
            let text = try textComes("Salam \(index)", of: 7, at: lastRead - 900 + TimeInterval(index), in: chat,
                                     realmManager, screen)
            ids.insert(try XCTUnwrap(text.uniqueIdentifier))
        }
        XCTAssertEqual(screen.changeReadings, readings, "a text that came read the log as it was heard")
        XCTAssertTrue(screen.newBelow.isEmpty, "a text was new below before its frame")
        screen.applyLogChanges()
        XCTAssertEqual(screen.newBelow, ids, "the frame did not put each text new below")
        XCTAssertEqual(screen.arrivalsNoted, noted, "a text came in while the end of the log was out of sight")
        XCTAssertEqual(screen.changeReadings, readings, "a text that came read the log as it was heard")
    }

    /// A change that removes a row and brings a text is noted as it is heard, the log read then, as before: the text
    /// comes in at once. The newest row removed after that, the next text that comes while the end of the log is in
    /// view comes in at its frame, and is not new below.
    func testAChangeThatRemovesARowIsReadAsItIsHeard() throws {
        let (chat, realmManager, screen) = try groupWithLines(3)
        let realm: RLMRealm = realmManager.realm
        let first = try XCTUnwrap(screen.messages.object(at: 2))
        XCTAssertEqual(first.messageText?.text, "Line 1")
        let removed = screen.messages.indexOfObject(first)
        let readings = screen.changeReadings
        let noted = screen.arrivalsNoted
        var came: OCTMessageAbstract?
        try writeQuietly(screen, realmManager) {
            realm.delete(first)
            came = try store("Salam", at: lastRead - 600, in: chat, realmManager, peer: 7)
            chat.lastMessage = came
        }
        screen.handleMessagesChange(.update(screen.messages, deletions: [removed], insertions: [0], modifications: []))
        let text = try XCTUnwrap(came)
        XCTAssertEqual(screen.changeReadings, readings + 1,
                       "the change that removed a row was not read as it was heard")
        XCTAssertEqual(screen.arrivalsNoted, noted + 1, "the text that came with it waited for its frame")
        XCTAssertTrue(screen.arrivals.comes(try XCTUnwrap(text.uniqueIdentifier)), "the text does not come in")
        var applied = screen.logApplications
        waitOnTheState("the change never went on the screen") { screen.logApplications > applied }

        // The newest row removed: the end of the log is in view as it was, and the next text comes in.
        try writeQuietly(screen, realmManager) {
            realm.delete(text)
        }
        screen.handleMessagesChange(.update(screen.messages, deletions: [0], insertions: [], modifications: []))
        applied = screen.logApplications
        waitOnTheState("the removal never went on the screen") { screen.logApplications > applied }
        let next = try textComes("Salam from Yusuf", of: 8, at: lastRead - 300, in: chat, realmManager, screen)
        applied = screen.logApplications
        waitOnTheState("the text never went on the screen") { screen.logApplications > applied }
        XCTAssertEqual(screen.arrivalsNoted, noted + 2, "the text after the removal did not come in")
        XCTAssertTrue(screen.arrivals.comes(try XCTUnwrap(next.uniqueIdentifier)),
                      "the text after the removal does not come in")
        XCTAssertTrue(screen.newBelow.isEmpty, "a text that came while the end of the log was in view is new below")
    }

    /// Three texts of Amina wait for their frame when a change that removes the first line and brings a text of Yusuf's
    /// comes before it: each of the four comes in once, the three where that change left them, and their frame brings
    /// none of them in again.
    func testTextsWaitingForTheirFrameComeInOnceWhenARemovalComesFirst() throws {
        let (chat, realmManager, screen) = try groupWithLines(3)
        screen.visibleMessages = 100
        let table = try XCTUnwrap(screen.tableView)
        let realm: RLMRealm = realmManager.realm
        let rows = table.numberOfRows(inSection: 0)
        let noted = screen.arrivalsNoted
        var texts: [OCTMessageAbstract] = []
        for index in 1...3 {
            texts.append(try textComes("Salam \(index)", of: 7, at: lastRead - 3_600 + TimeInterval(index), in: chat,
                                       realmManager, screen))
        }
        let first = try XCTUnwrap(screen.messages.object(at: 5))
        XCTAssertEqual(first.messageText?.text, "Line 1")
        let removed = screen.messages.indexOfObject(first)
        var came: OCTMessageAbstract?
        try writeQuietly(screen, realmManager) {
            realm.delete(first)
            came = try store("Salam from Yusuf", at: lastRead - 1_800, in: chat, realmManager, peer: 8)
            chat.lastMessage = came
        }
        screen.handleMessagesChange(.update(screen.messages, deletions: [removed], insertions: [0], modifications: []))
        let ids = try (texts + [XCTUnwrap(came)]).map { try XCTUnwrap($0.uniqueIdentifier) }
        XCTAssertEqual(screen.arrivalsNoted, noted + 4, "the texts did not each come in once")
        XCTAssertEqual(ids.filter { !screen.arrivals.comes($0) }.count, 0, "texts that do not come in")
        let applied = screen.logApplications
        waitOnTheState("the texts never went on the screen") { screen.logApplications > applied }
        XCTAssertEqual(screen.arrivalsNoted, noted + 4, "the frame brought a text in again")
        XCTAssertEqual(table.numberOfRows(inSection: 0), rows + 3, "the log does not hold the texts that came")
    }

    /// Your own text, written as objcTox writes one, the chat's last message with it, goes on the log as it is told
    /// of, with no frame waited for, the log brought down to it: as when the chat knows no last message
    /// (testYourOwnMessageGoesOnTheScreenAndTheLogDownToItAtOnce).
    func testYourOwnTextThatIsTheChatsLastMessageGoesOnTheScreenAtOnce() throws {
        let (chat, realmManager, screen) = try groupWithLines(40)
        let table = try XCTUnwrap(screen.tableView)
        // Up the log, away from the newest message (the log is upside down: older is further down its content).
        table.setContentOffset(CGPoint(x: 0, y: table.contentSize.height / 2), animated: false)
        table.layoutIfNeeded()
        XCTAssertFalse(table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? true)
        let rows = table.numberOfRows(inSection: 0)
        let applied = screen.logApplications

        let text = try textComes("On my way", of: 0, at: lastRead - 1, in: chat, realmManager, screen)
        XCTAssertTrue(text.isOutgoing(), "the text is not yours")
        XCTAssertEqual(screen.logApplications, applied + 1, "your text waited for a frame")
        XCTAssertEqual(table.numberOfRows(inSection: 0), rows + 1)
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 0).message.uniqueIdentifier, text.uniqueIdentifier)
        waitOnTheState("the log did not come down to your text") {
            table.layoutIfNeeded()
            return table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? false
        }
    }

    // MARK: - KHANDAQ (task 48): the log as its notification gave it

    /// Realm tells of a write as the next one begins at the latest, and the block hears of it a turn of the loop
    /// later (Results.addNotificationBlock, #90): what `heard` reads is the log as the notification gives it, inside
    /// that next write, before the write moves it on: one text, not the two.
    func testALogIsReadAsItsNotificationGivesItBeforeTheNextWriteMovesItOn() throws {
        let (chat, realmManager) = try group()
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        let messages = objects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@",
                                                               chat.uniqueIdentifier))
        var listed = false
        var read: [Int] = []
        let token = messages.addNotificationBlock(heard: { $0.count }) { change, count in
            switch change {
                case .initial:
                    listed = true
                case .update:
                    read.append(count ?? -1)
                case .error:
                    break
            }
        }
        defer {
            token.invalidate()
        }
        waitOnTheState("the log was never listed") { listed }
        try store("Salam from Yusuf", at: lastRead - 60, in: chat, realmManager, peer: 8)
        try store("Salam from Karim", at: lastRead - 30, in: chat, realmManager, peer: 9)
        waitOnTheState("the first text was never told of") { !read.isEmpty }
        XCTAssertEqual(read.first, 1, "the log was read as the write after its notification had moved it on")
        XCTAssertEqual(messages.count, 2)
    }

    /// A text of Yusuf is told of as the next write begins, and a text of Karim goes in that write, of which the
    /// screen hears nothing here (writeQuietly), the end of the log out of sight. The screen holds the log as Yusuf's
    /// notification gave it, read in it: the query of the log does not run again on this thread, the table's rows
    /// are those it told of, the newest of them Yusuf's text, and that is the text new below by its frame, not
    /// Karim's.
    func testAGroupHoldsItsLogAsItsNotificationGaveIt() throws {
        let (chat, realmManager, screen) = try groupWithLines(40)
        let table = try XCTUnwrap(screen.tableView)
        // Up the log, away from the newest message (the log is upside down: older is further down its content).
        table.setContentOffset(CGPoint(x: 0, y: table.contentSize.height / 2), animated: false)
        table.layoutIfNeeded()
        XCTAssertFalse(table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? true)
        let rows = table.numberOfRows(inSection: 0)
        let queries = screen.logQueries
        let applied = screen.logApplications

        let yusuf = try store("Salam from Yusuf", at: lastRead - 60, in: chat, realmManager, peer: 8)
        try writeQuietly(screen, realmManager) {
            try store("Salam from Karim", at: lastRead - 30, in: chat, realmManager, peer: 9)
        }
        waitOnTheState("Yusuf's text never went on the screen") { screen.logApplications > applied }
        XCTAssertEqual(screen.logQueries, queries,
                       "the screen ran the query of its log again for a text it was told of")
        XCTAssertEqual(table.numberOfRows(inSection: 0), rows + 1, "the log holds a text it was not told of")
        let yusufId = try XCTUnwrap(yusuf.uniqueIdentifier)
        XCTAssertEqual(screen.messageEntryIfPresent(atDisplayIndex: 0)?.message.uniqueIdentifier, yusufId,
                       "the newest row is not Yusuf's text")
        XCTAssertEqual(screen.newBelow, [yusufId], "Yusuf's text is not the one new below")
        XCTAssertEqual(screen.messages.count, rows + 2, "Karim's text is not in the log")
    }

    /// A text of Yusuf is told of as the next write begins, and a picture of Amina goes in that write, of which the
    /// screen hears nothing here: the albums of the log are not read again for it. They are read for the rows the
    /// screen was told of, and a picture may be an album's.
    func testTheAlbumsOfAGroupAreReadForTheRowsItsNotificationsToldOf() throws {
        let (chat, realmManager, screen) = try groupWithLines(3)
        let readings = screen.albumReadings
        let applied = screen.logApplications
        try store("Salam from Yusuf", at: lastRead - 60, in: chat, realmManager, peer: 8)
        try writeQuietly(screen, realmManager) {
            let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "photo.jpg"
            file.internalFilePath = "Documents/caption-tests/photo.jpg"
            file.fileType = .ready
            file.groupSenderPubkey = amina.lowercased()
            let picture = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            picture.chatUniqueIdentifier = chat.uniqueIdentifier
            picture.dateInterval = lastRead - 30
            picture.sortTimestamp = lastRead - 30
            picture.groupSenderPeerId = 7
            picture.messageFile = file
            let realm: RLMRealm = realmManager.realm
            realm.add(picture)
        }
        waitOnTheState("Yusuf's text never went on the screen") { screen.logApplications > applied }
        XCTAssertEqual(screen.albumReadings, readings,
                       "the albums were read again for a picture the screen was not told of")
    }

    /// The two newest items of an album fold into the row of its first and take no room of their own, as the screen
    /// holds the log: a text written since, of which the screen hears nothing here, is not among its rows.
    func testTheFoldedRowsOfAnAlbumAreToldByTheLogTheScreenHolds() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        try inOneWrite(realmManager) {
            for line in 1...3 {
                try store("Line \(line)", at: lastRead - 7_200 + TimeInterval(line * 60), in: chat, realmManager,
                          peer: 7)
            }
        }
        for (index, id) in plan.itemIds.enumerated() {
            try storePicture(of: amina, at: lastRead - 3_600 + TimeInterval(index), in: chat, realmManager, id: id)
        }
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        let folded = { (0 ..< 3).map { screen.tableView(table, heightForRowAt: IndexPath(row: $0, section: 0)) == 0 } }
        XCTAssertEqual(folded(), [true, true, false],
                       "the album's two newest items do not fold into the row of its first")
        try writeQuietly(screen, realmManager) {
            try store("Salam from Yusuf", at: lastRead - 60, in: chat, realmManager, peer: 8)
        }
        XCTAssertEqual(folded(), [true, true, false],
                       "the rows of the album were told by a log the screen does not hold")
    }

    /// More of the log loaded than the rows the screen holds is read as it is now: its oldest rows are drawn.
    func testMoreOfTheLogLoadedIsReadAsItIsNow() throws {
        let (_, _, screen) = try groupWithLines(80)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(screen.visibleMessages, 50)
        XCTAssertEqual(table.numberOfRows(inSection: 0), 50)
        let queries = screen.logQueries
        screen.visibleMessages = 80
        table.reloadData()
        XCTAssertEqual(table.numberOfRows(inSection: 0), 80)
        XCTAssertEqual(screen.logQueries, queries + 1, "more of the log loaded was not read")
        XCTAssertEqual(screen.messageEntryIfPresent(atDisplayIndex: 79)?.message.messageText?.text, "Line 1",
                       "the oldest row loaded is not drawn")
    }

    // MARK: - The group

    /// The messages of others new below on the screen (fileprivate there), read as the token is (writeQuietly).
    private func newBelow(of screen: ChatGroupController) -> Set<String> {
        return Mirror(reflecting: screen).children.first { $0.label == "newBelow" }?.value as? Set<String> ?? []
    }

    /// A group of `lines` lines on the screen, read to its end.
    private func groupWithLines(_ lines: Int) throws -> (OCTChat, OCTRealmManager, ChatGroupController) {
        let (chat, realmManager) = try group()
        try inOneWrite(realmManager) {
            for line in 1...lines {
                try store("Line \(line)", at: lastRead - 7_200 + TimeInterval(line * 60), in: chat, realmManager,
                          peer: 7)
            }
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        return (chat, realmManager, screen)
    }

    /// A member joins: the line of the group about it, written and told to the screen as its notification would.
    private func join(_ member: Int, of chat: OCTChat, _ realmManager: OCTRealmManager,
                      _ screen: ChatGroupController) throws {
        try storeNewestQuietly(screen, "Member \(member) joined", at: lastRead - 300 + TimeInterval(member), in: chat,
                               realmManager, peer: 7, notice: true)
        screen.handleMessagesChange(.update(screen.messages, deletions: [], insertions: [0], modifications: []))
    }

    /// KHANDAQ (task 48 D1): a text of the member `peer` comes as the newest message, written as objcTox writes one,
    /// the chat's last message with it, and told to the screen as its notification would.
    @discardableResult
    private func textComes(_ words: String, of peer: Int32, at date: TimeInterval, in chat: OCTChat,
                           _ realmManager: OCTRealmManager,
                           _ screen: ChatGroupController) throws -> OCTMessageAbstract {
        var text: OCTMessageAbstract?
        try writeQuietly(screen, realmManager) {
            text = try store(words, at: date, in: chat, realmManager, peer: peer)
            chat.lastMessage = text
        }
        screen.handleMessagesChange(.update(screen.messages, deletions: [], insertions: [0], modifications: []))
        return try XCTUnwrap(text)
    }

    /// Counts the display's frames from now on.
    private func countFrames() -> FrameCount {
        let count = FrameCount()
        count.start()
        frames = count
        return count
    }
}

/**
 KHANDAQ (inbox #118, 04.12.2026): a group whose newest message is ours opened with an animated scroll down to it: the
 first notification of its list took that message for one just sent (scrollToNewestIfOwnOutgoing). The log moved a few
 points at every open; on a short log each frame of the scroll loaded the rest of the history; and a search hit or a
 quote the log had been brought to was left for the newest message. The newest message of ours counts as scrolled to
 once the group opens: only one sent after that brings the log down to it.
 */
final class GroupOpenAtOurNewestTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var frames: FrameCount?

    override func tearDown() {
        frames?.stop()
        frames = nil
        GlobalSearchScrollTarget.pending = nil
        closeGroupScreen()
        super.tearDown()
    }

    /// The log stands where it opened, with the rows it holds: no scroll, and no more of the history loaded.
    func testAGroupWhoseNewestMessageIsOursOpensWithNoScroll() throws {
        let (chat, realmManager) = try group()
        try fill(chat, realmManager, lines: 30)
        let screen = try open(chat, realmManager)
        let table = try XCTUnwrap(screen.tableView)
        // Less than two screens of rows before the list is first heard: a frame of a scroll loads the rest.
        screen.visibleMessages = 20
        table.reloadData()
        table.layoutIfNeeded()
        let opened = table.contentOffset.y

        waitForTheListAndTheScrollItMayBegin(screen)
        XCTAssertEqual(table.contentOffset.y, opened, accuracy: 0.5, "the log scrolled as the group opened")
        XCTAssertEqual(screen.visibleMessages, 20, "the log loaded more of the history as the group opened")
    }

    /// The group opens on its newest message with the gap under it that clears the field, as it lays out, with no
    /// scroll, and stays there once its list is heard.
    func testAGroupOpensOnItsNewestMessageWithTheGapUnderIt() throws {
        let (chat, realmManager) = try group()
        try fill(chat, realmManager, lines: 30)
        let screen = try open(chat, realmManager)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertGreaterThan(table.adjustedContentInset.top, 0)
        XCTAssertEqual(table.contentOffset.y, -table.adjustedContentInset.top, accuracy: 0.5,
                       "the newest message stands against the field")

        waitForTheListAndTheScrollItMayBegin(screen)
        XCTAssertEqual(table.contentOffset.y, -table.adjustedContentInset.top, accuracy: 0.5,
                       "the log left its newest message once the list was heard")
    }

    /// A group opened at a hit of the global search stays at it once its list is heard.
    func testAGroupOpenedAtASearchHitStaysAtIt() throws {
        let (chat, realmManager) = try group()
        let lines = try fill(chat, realmManager, lines: 80)
        // Newest first: ours at row 0, line 80 at row 1, line 20 at row 61.
        let hit = try XCTUnwrap(lines[19].uniqueIdentifier)
        GlobalSearchScrollTarget.pending = (chatId: chat.uniqueIdentifier, messageId: hit)
        let screen = try open(chat, realmManager)
        screen.viewDidAppear(false)

        waitForTheListAndTheScrollItMayBegin(screen)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 61).message.uniqueIdentifier, hit)
        XCTAssertTrue(table.indexPathsForVisibleRows?.contains(IndexPath(row: 61, section: 0)) == true,
                      "the log left the search hit for our newest message")
    }

    /// The first list, the one the table read as the group opened, leaves the log as it is: it is not read again, so a
    /// jump made before it came, to a quoted message or a search hit, is not ended short.
    func testTheFirstListTheTableReadIsNotReadAgain() throws {
        let (chat, realmManager) = try group()
        try fill(chat, realmManager, lines: 30)
        let screen = try open(chat, realmManager)
        let readings = screen.logReadings
        waitOnTheState("the list was never heard") { screen.logApplications > 0 }
        XCTAssertEqual(screen.logReadings, readings, "the first list read the log again")
    }

    /// A message that came between the opening of the group and its first list is on the log all the same.
    func testAMessageComingBeforeTheFirstListIsOnTheLog() throws {
        let (chat, realmManager) = try group()
        try fill(chat, realmManager, lines: 30)
        let screen = try open(chat, realmManager)
        let table = try XCTUnwrap(screen.tableView)
        try inOneWrite(realmManager) {
            try store("Came between", at: lastRead - 30, in: chat, realmManager, peer: 7)
        }
        waitOnTheState("the message that came between is not on the log") {
            table.numberOfRows(inSection: 0) == screen.displayableRowCount()
                && screen.messageEntry(atDisplayIndex: 0).message.messageText?.text == "Came between"
        }
        XCTAssertEqual(table.numberOfRows(inSection: 0), 32)
    }

    /// A message we send once the group is open brings the log down to it, from further up.
    func testAMessageWeSendAfterOpeningBringsTheLogDownToIt() throws {
        let (chat, realmManager) = try group()
        try fill(chat, realmManager, lines: 40)
        let screen = try open(chat, realmManager)
        waitForTheListAndTheScrollItMayBegin(screen)
        let table = try XCTUnwrap(screen.tableView)
        // Up the log, away from the newest message (the log is upside down: older is further down its content).
        table.setContentOffset(CGPoint(x: 0, y: table.contentSize.height / 2), animated: false)
        table.layoutIfNeeded()
        XCTAssertFalse(table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? true)

        try storeNewestAndTell(screen, "Sent now", at: lastRead - 1, in: chat, realmManager, messageId: 99)
        XCTAssertEqual(screen.messageEntry(atDisplayIndex: 0).message.messageText?.text, "Sent now")
        waitOnTheState("the log did not come down to the message we sent") {
            table.layoutIfNeeded()
            return table.indexPathsForVisibleRows?.contains(IndexPath(row: 0, section: 0)) ?? false
        }
    }

    // MARK: - The group

    /// `lines` lines of a member a minute apart, read, and a newer message of ours; the lines, oldest first.
    @discardableResult
    private func fill(_ chat: OCTChat, _ realmManager: OCTRealmManager, lines: Int) throws -> [OCTMessageAbstract] {
        var stored: [OCTMessageAbstract] = []
        try inOneWrite(realmManager) {
            for line in 1...lines {
                stored.append(try store("Line \(line)", at: lastRead - 7_200 + TimeInterval(line * 60), in: chat,
                                        realmManager, peer: 7))
            }
            try store("See you there", at: lastRead - 60, in: chat, realmManager, messageId: 77)
        }
        return stored
    }

    /// The list once the screen heard it; then the frames a scroll it began would take, and the screen's look after
    /// such a scroll, 0.45 s on (UITableView.scrollToNewestRow).
    private func waitForTheListAndTheScrollItMayBegin(_ screen: ChatGroupController) {
        waitOnTheState("the list was never heard") { screen.logApplications > 0 }
        let counted = FrameCount()
        counted.start()
        frames = counted
        waitOnTheState("the frames did not come") { counted.frames >= 30 }
        settle(for: 0.5)
    }
}

/// The frames of the display, as a display link sees them.
private final class FrameCount: NSObject {
    private(set) var frames = 0
    private var link: CADisplayLink?

    func start() {
        let link = CADisplayLink(target: self, selector: #selector(step))
        link.add(to: .main, forMode: .commonModes)
        self.link = link
    }

    func stop() {
        link?.invalidate()
        link = nil
    }

    @objc private func step() {
        frames += 1
    }
}

/**
 KHANDAQ (task 24): a file of someone else in Khandaq Community says what happens to it. Its bytes wait in a hidden part
 file until the last chunk (OCTNgcGroupFileTransfer), so the entry took one still coming for one whose bytes were gone:
 "The download stopped", with no button, for the whole of a transfer of hours (a video of 155 MB from a computer, paced for
 186 members). One that stopped, after a minute of silence or at a start of the app, could not be asked for again.
 */
final class CommunityFileUnderWayTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testAFileStillComingSaysHowFarItCameWithCancel() throws {
        let (chat, realmManager) = try community()
        let coming = try storeMemberFile(type: .loading, progress: 0.25, in: chat, realmManager)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.3)

        let words = try shownWords(of: coming, in: screen)
        XCTAssertFalse(words.contains(String(localized: "air_file_failed_incoming")), "a file under way said it stopped: \(words)")
        XCTAssertNil(try button(.retry, of: coming, in: screen))
        let cancel = try XCTUnwrap(try button(.cancel, of: coming, in: screen), "a file under way cannot be stopped: \(words)")
        cancel.sendActions(for: .touchUpInside)
        XCTAssertEqual(groups.stoppedGroupFiles.map { $0.uniqueIdentifier }, [coming.uniqueIdentifier])
    }

    func testAFileThatStoppedIsAskedForAgain() throws {
        let (chat, realmManager) = try community()
        let stopped = try storeMemberFile(type: .canceled, progress: 0, in: chat, realmManager)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.3)

        let words = try shownWords(of: stopped, in: screen)
        // Why it stopped (docs/LARGE-FILES.md section 11.2): nobody of this group is online, its sender neither.
        let format = NSLocalizedString("air_file_stopped_sender_offline_format", comment: "")
        let tail = format.components(separatedBy: "%@").last ?? "?"
        XCTAssertTrue(words.contains { $0.hasSuffix(tail) }, "\(words)")
        let retry = try XCTUnwrap(try button(.retry, of: stopped, in: screen), "a file that stopped had no Download again: \(words)")
        retry.sendActions(for: .touchUpInside)
        XCTAssertEqual(groups.fetchedGroupFiles.map { $0.uniqueIdentifier }, [stopped.uniqueIdentifier])
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): Download again without room here for the file asks nothing of
    /// the group: it waits and says the room it needs; with room it is asked for.
    func testAFileThatStoppedIsNotAskedForWithoutRoomForIt() throws {
        let (chat, realmManager) = try community()
        let stopped = try storeMemberFile(type: .canceled, progress: 0, in: chat, realmManager)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.3)
        let keptFree = AirFileLimits.freeBytes
        defer {
            AirFileLimits.freeBytes = keptFree
        }
        let need = LargeFileRules.freeSpaceNeeded(stopped.messageFile?.fileSize ?? 0)

        AirFileLimits.freeBytes = { need - 1 }
        let retry = try XCTUnwrap(try button(.retry, of: stopped, in: screen))
        retry.sendActions(for: .touchUpInside)
        XCTAssertEqual(groups.fetchedGroupFiles.count, 0, "nothing asked of the group without room for the file")
        AirFileLimits.freeBytes = { need }
        retry.sendActions(for: .touchUpInside)
        XCTAssertEqual(groups.fetchedGroupFiles.map { $0.uniqueIdentifier }, [stopped.uniqueIdentifier])
    }

    /// The button of `action` on the entry of `message`, nil for none.
    private func button(_ action: AirFileAction, of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> UIControl? {
        let table = try XCTUnwrap(screen.tableView)
        let cell = screen.tableView(table, cellForRowAt: IndexPath(row: try row(of: message, in: screen).display, section: 0))
        // The row's actions go to the cell, which holds them weakly: the cell stays while the test taps.
        kept.append(cell)
        let identifier = "air.file." + AirFileRowView.identifier(for: action)
        func controls(_ view: UIView) -> [UIControl] {
            return [view as? UIControl].compactMap { $0 } + view.subviews.flatMap(controls)
        }
        return controls(cell).first { $0.accessibilityIdentifier == identifier }
    }

    /// Khandaq Community, by its id.
    private func community() throws -> (OCTChat, OCTRealmManager) {
        let (chat, realmManager) = try group()
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        chat.groupChatIdHex = KhandaqCommunity.chatIdHex
        chat.groupName = "Khandaq Community"
        try realm.commitWriteTransaction()
        return (chat, realmManager)
    }

    /// A video of 155 MB of another member, as objcTox keeps one: nothing under its name, its bytes in its part file.
    private func storeMemberFile(type: OCTMessageFileType, progress: Float, in chat: OCTChat,
                                 _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "lesson.mp4"
        file.internalFilePath = "Documents/community-file-tests/\(UUID().uuidString)/lesson.mp4"
        file.fileType = type
        file.fileSize = 155_100_000
        file.groupTransferProgress = progress
        file.groupSenderPubkey = String(repeating: "C3", count: 32)
        file.groupMsgIdHashHex = String(repeating: "D4", count: 32)
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = lastRead - 60
        message.sortTimestamp = lastRead - 60
        message.groupSenderPeerId = 7
        message.messageFile = file
        realmManager.add(message)
        return message
    }
}

/**
 KHANDAQ (task 24): the caption of a photo, a video, a file or an album of ours is edited from the menu of its picture, by
 the rules of a text (ours, with the group's message id, within 48 hours): the caption is a text of its own that goes
 right after its file, and an edit of it goes as the edit of any text (0x41). The menu acted on the file, which has no
 words, so it had no Edit. A caption saved empty goes for everyone (the owner's decision D3, 06.12.2026), and an edited
 caption says "edited" by the time of its picture.
 */
final class GroupCaptionEditTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testThePictureOfOursEditsItsCaption() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        let caption = try store("At the lake", at: lastRead - 39, in: chat, realmManager, messageId: 51)
        let theirs = try storePicture(of: amina, at: lastRead - 20, in: chat, realmManager)
        let theirCaption = try storeWords("Their lake", of: amina, at: lastRead - 19, in: chat, realmManager)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        try assertCaption(caption, of: photo, in: screen, "ours")
        try assertCaption(theirCaption, of: theirs, in: screen, "theirs")
        XCTAssertNil(try editAction(of: theirs, in: screen), "Edit on someone else's photo")

        let edit = try XCTUnwrap(try editAction(of: photo, in: screen), "no Edit on our photo with a caption")
        screen.chatInputView.text = "A draft"
        edit.handler()
        XCTAssertTrue(screen.messageEditor.isEditing)
        XCTAssertEqual(screen.chatInputView.text, "At the lake", "the field holds the caption")
        screen.chatInputView.text = "At the river"
        screen.chatInputView.delegate?.chatInputViewSendButtonPressed(screen.chatInputView)

        XCTAssertEqual(groups.editedMessages.map { $0.messageId }, [caption.uniqueIdentifier])
        XCTAssertEqual(groups.editedMessages.first?.text, "At the river")
        XCTAssertFalse(screen.messageEditor.isEditing)
        XCTAssertEqual(screen.chatInputView.text, "A draft", "the draft did not come back")
    }

    func testACaptionSavedEmptyGoesForEveryone() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        let caption = try store("At the lake", at: lastRead - 39, in: chat, realmManager, messageId: 51)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)

        try XCTUnwrap(try editAction(of: photo, in: screen)).handler()
        screen.chatInputView.text = ""
        XCTAssertTrue(screen.chatInputView.savesEmpty, "an empty caption cannot be saved")
        screen.chatInputView.delegate?.chatInputViewSendButtonPressed(screen.chatInputView)

        XCTAssertEqual(groups.deletedForEveryone, [caption.uniqueIdentifier])
        XCTAssertTrue(groups.editedMessages.isEmpty, "an empty edit went")
        XCTAssertFalse(screen.messageEditor.isEditing)
        XCTAssertFalse(screen.chatInputView.savesEmpty)
    }

    /// KHANDAQ (task 27 with task 24): an edited caption lets no removed emoji through, as an edited text does: the field
    /// drops it (EmojiRules.typed), and a caption of nothing but such emoji is not taken for one saved empty.
    func testAnEditedCaptionLetsNoRemovedEmojiThrough() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        let caption = try store("At the lake", at: lastRead - 39, in: chat, realmManager, messageId: 51)
        let flagged = try storePicture(of: nil, at: lastRead - 20, in: chat, realmManager, peer: 0)
        _ = try store("\u{1F3F3}\u{FE0F}\u{200D}\u{1F308}", at: lastRead - 19, in: chat, realmManager, messageId: 52)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)

        try XCTUnwrap(try editAction(of: photo, in: screen)).handler()
        screen.chatInputView.text = "At the river \u{1F3F3}\u{FE0F}\u{200D}\u{1F308}"
        screen.chatInputView.delegate?.chatInputViewSendButtonPressed(screen.chatInputView)
        XCTAssertEqual(groups.editedMessages.map { $0.messageId }, [caption.uniqueIdentifier])
        let sent = groups.editedMessages.first?.text ?? ""
        XCTAssertFalse(sent.contains("\u{1F308}"), "a removed emoji went in an edited caption: \(sent)")
        XCTAssertEqual(sent.trimmingCharacters(in: .whitespaces), "At the river")

        if let edit = try editAction(of: flagged, in: screen) {
            edit.handler()
            screen.chatInputView.delegate?.chatInputViewSendButtonPressed(screen.chatInputView)
        }
        XCTAssertTrue(groups.deletedForEveryone.isEmpty, "a caption of removed emoji alone went for everyone")
    }

    func testACaptionOutOfTheRulesOfATextIsNotEdited() throws {
        let (chat, realmManager) = try group()
        let waiting = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        _ = try store("Still waiting", at: lastRead - 39, in: chat, realmManager)
        let old = try storePicture(of: nil, at: lastRead - ChatMessageEditRules.window - 60, in: chat, realmManager, peer: 0)
        _ = try store("Two days ago", at: lastRead - ChatMessageEditRules.window - 59, in: chat, realmManager, messageId: 52)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        XCTAssertNil(try editAction(of: waiting, in: screen), "Edit on a caption still waiting for its ID")
        XCTAssertNil(try editAction(of: old, in: screen), "Edit on a caption sent more than 48 hours ago")
    }

    func testAnEditedCaptionSaysSo() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        let caption = try store("At the river", at: lastRead - 39, in: chat, realmManager, messageId: 51)
        let plain = try storePicture(of: nil, at: lastRead - 20, in: chat, realmManager, peer: 0)
        _ = try store("Not edited", at: lastRead - 19, in: chat, realmManager, messageId: 53)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        caption.edited = true
        try realm.commitWriteTransaction()
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        let marker = String(localized: "message_edited_marker")
        XCTAssertTrue(try shownWords(of: photo, in: screen).contains { $0.hasPrefix(marker) }, "the edited caption says nothing")
        XCTAssertFalse(try shownWords(of: plain, in: screen).contains { $0.hasPrefix(marker) })
    }

    func testTheMenuOfAnAlbumOfOursEditsItsCaption() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        for (index, id) in plan.itemIds.enumerated() {
            try storePicture(of: nil, at: lastRead - 40 + TimeInterval(index), in: chat, realmManager, id: id, peer: 0)
        }
        let caption = try store("The garden", at: lastRead - 38, in: chat, realmManager, messageId: 54)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
        }, "the feed has no album")
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0)) as? ChatAlbumCell)
        let anchor = screen.messageEntry(atDisplayIndex: row).message
        let actions = screen.groupContextActions(for: cell, message: anchor, indexPath: IndexPath(row: row, section: 0))
        let edit = try XCTUnwrap(actions.first { $0.title == String(localized: "chat_edit_action") }, "no Edit on our album")

        edit.handler()
        XCTAssertEqual(screen.chatInputView.text, "The garden")
        screen.chatInputView.text = "The orchard"
        screen.chatInputView.delegate?.chatInputViewSendButtonPressed(screen.chatInputView)
        XCTAssertEqual(groups.editedMessages.map { $0.messageId }, [caption.uniqueIdentifier])
        XCTAssertEqual(groups.editedMessages.first?.text, "The orchard")
    }

    /// With TEST_RUNNER_CAPTION_SHOTS set to a folder, pictures for the eyes: a photo of ours with its caption, its menu
    /// held down with Edit, the caption in the field under "Editing", and the caption edited, "edited" by its time.
    func testShotsOfTheMenuAndAnEditedCaption() throws {
        guard let folder = ProcessInfo.processInfo.environment["CAPTION_SHOTS"].map({ URL(fileURLWithPath: $0) }) else {
            throw XCTSkip("pictures for the eyes, only with TEST_RUNNER_CAPTION_SHOTS")
        }
        let (chat, realmManager) = try group()
        let relative = "Documents/caption-shots-\(UUID().uuidString)/lake.jpg"
        let picture = URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent(relative)
        try FileManager.default.createDirectory(at: picture.deletingLastPathComponent(), withIntermediateDirectories: true)
        directories.append(picture.deletingLastPathComponent())
        let drawn = UIGraphicsImageRenderer(size: CGSize(width: 640, height: 480)).image { context in
            UIColor(red: 0.16, green: 0.42, blue: 0.62, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 640, height: 300))
            UIColor(red: 0.20, green: 0.52, blue: 0.30, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 300, width: 640, height: 180))
        }
        try XCTUnwrap(UIImageJPEGRepresentation(drawn, 0.8)).write(to: picture)
        _ = try store("Here is the lake we spoke of", at: lastRead - 120, in: chat, realmManager, peer: 7, messageId: 50)
        let photo = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        photo.messageFile?.internalFilePath = relative
        try realm.commitWriteTransaction()
        let caption = try store("At the lake", at: lastRead - 39, in: chat, realmManager, messageId: 51)
        let screen = try open(chat, realmManager)
        settle(for: 1.0)
        let window = try XCTUnwrap(self.window)
        func shoot(_ name: String) throws {
            let format = UIGraphicsImageRendererFormat()
            format.scale = 2
            let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
                window.layer.render(in: context.cgContext)
            }
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: folder.appendingPathComponent("ios-\(name).png"))
        }
        try shoot("caption-1-photo")

        // The long press on the photo, as the table's recognizer hands it over.
        let table = try XCTUnwrap(screen.tableView)
        let row = try self.row(of: photo, in: screen).display
        let cell = try XCTUnwrap(table.cellForRow(at: IndexPath(row: row, section: 0)), "the photo is not on the screen")
        let press = HeldPress(at: table.convert(CGPoint(x: cell.bounds.maxX - 80, y: cell.bounds.midY), from: cell))
        screen.longPressOnGroupTable(press)
        settle(for: 0.8)
        XCTAssertTrue(screen.reactionPopup.isVisible, "the menu did not open")
        try shoot("caption-2-menu")
        screen.reactionPopup.dismiss(animated: false)
        settle(for: 0.3)

        try XCTUnwrap(try editAction(of: photo, in: screen)).handler()
        settle(for: 0.5)
        try shoot("caption-3-editing")
        screen.chatInputView.text = "At the lake, before the rain"
        screen.chatInputView.delegate?.chatInputViewSendButtonPressed(screen.chatInputView)
        // The edit as it comes back from objcTox, which the mock does not write.
        realm.beginWriteTransaction()
        caption.messageText?.text = "At the lake, before the rain"
        caption.edited = true
        try realm.commitWriteTransaction()
        settle(for: 1.0)
        screen.chatInputView.resignFirstResponder()
        settle(for: 0.6)
        try shoot("caption-4-edited")
    }

    /// Edit in the menu of the entry of `message`, nil for none.
    private func editAction(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> ChatContextMenuAction? {
        let table = try XCTUnwrap(screen.tableView)
        let display = try row(of: message, in: screen).display
        let indexPath = IndexPath(row: display, section: 0)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatMovableDateCell)
        return screen.groupContextActions(for: cell, message: message, indexPath: indexPath)
            .first { $0.title == String(localized: "chat_edit_action") }
    }
}

/// A long press held down at a point, as the table's recognizer hands it to the screen.
private final class HeldPress: UILongPressGestureRecognizer {
    private let point: CGPoint

    init(at point: CGPoint) {
        self.point = point
        super.init(target: nil, action: nil)
    }

    override var state: UIGestureRecognizer.State {
        get {
            return .began
        }
        set {}
    }

    override func location(in view: UIView?) -> CGPoint {
        return point
    }
}

/**
 KHANDAQ (task 24): in a chat with one person the caption of a photo or an album of ours is edited from the menu of its
 picture as a text is (packet 186, by its msgV3 id, within 48 hours), and saved empty it goes for both (187).
 */
final class PersonCaptionEditTests: XCTestCase {
    private var directories: [URL] = []
    private var screen: ChatPrivateController?
    private var kept: [AnyObject] = []

    override func tearDown() {
        screen = nil
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        super.tearDown()
    }

    func testThePictureOfOursEditsItsCaptionAndAnEmptyOneGoes() throws {
        let (screen, photo, caption, realm) = try conversation(album: false)
        let field = try XCTUnwrap(find(ChatInputView.self, in: screen.view), "the chat has no field")
        let edit = try XCTUnwrap(try editAction(of: photo, in: screen), "no Edit on our photo with a caption")
        edit.handler()
        XCTAssertTrue(field.editsMessage)
        XCTAssertEqual(field.text, "At the lake")
        field.text = "At the river"
        field.delegate?.chatInputViewSendButtonPressed(field)
        XCTAssertEqual(caption.messageText?.text, "At the river")
        XCTAssertTrue(caption.edited)
        settle()
        let marker = String(localized: "message_edited_marker")
        XCTAssertTrue(try shownWords(of: photo, in: screen).contains { $0.hasPrefix(marker) }, "the edited caption says nothing")

        try XCTUnwrap(try editAction(of: photo, in: screen), "no Edit after an edit").handler()
        field.text = ""
        XCTAssertTrue(field.savesEmpty, "an empty caption cannot be saved")
        field.delegate?.chatInputViewSendButtonPressed(field)
        XCTAssertTrue(caption.isInvalidated, "a caption saved empty stayed")
        XCTAssertFalse(photo.isInvalidated)
        _ = realm
    }

    func testTheMenuOfAnAlbumOfOursEditsItsCaption() throws {
        let (screen, anchor, caption, _) = try conversation(album: true)
        let field = try XCTUnwrap(find(ChatInputView.self, in: screen.view), "the chat has no field")
        let edit = try XCTUnwrap(try editAction(of: anchor, in: screen), "no Edit on our album")
        edit.handler()
        XCTAssertEqual(field.text, "At the lake")
        field.text = "The orchard"
        field.delegate?.chatInputViewSendButtonPressed(field)
        XCTAssertEqual(caption.messageText?.text, "The orchard")
    }

    private func settle() {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: 30)
    }

    private func entryRow(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> (UITableView, Int) {
        let table = try XCTUnwrap(find(UITableView.self, in: screen.view))
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier == message.uniqueIdentifier
        }, "the chat has no such entry")
        return (table, row)
    }

    private func editAction(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> ChatContextMenuAction? {
        let (table, row) = try entryRow(of: message, in: screen)
        let indexPath = IndexPath(row: row, section: 0)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatMovableDateCell)
        return screen.contextActions(for: cell, indexPath: indexPath).first { $0.title == String(localized: "chat_edit_action") }
    }

    private func shownWords(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> [String] {
        let (table, row) = try entryRow(of: message, in: screen)
        let cell = screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0))
        func words(_ view: UIView) -> [String] {
            return [(view as? UILabel)?.text, (view as? UITextView)?.text].compactMap { $0 } + view.subviews.flatMap(words)
        }
        return words(cell)
    }

    /// A chat with Amina: a photo of ours (or an album of two) with a caption of ours a second after it.
    private func conversation(album: Bool) throws -> (ChatPrivateController, OCTMessageAbstract, OCTMessageAbstract, RLMRealm) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("person-caption-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let start = Date().timeIntervalSince1970 - 60
        let plan = album ? MediaAlbum.plan(count: 2, videos: 0, hasCaption: true) : nil

        func add(at date: TimeInterval, file: OCTMessageFile? = nil, text: OCTMessageText? = nil) throws -> OCTMessageAbstract {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = date
            message.sortTimestamp = date
            message.messageFile = file
            message.messageText = text
            realmManager.add(message)
            return message
        }
        var first: OCTMessageAbstract?
        for index in 0..<(album ? 2 : 1) {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "photo_\(index).jpg"
            file.internalFilePath = "Documents/person-caption/photo_\(index).jpg"
            file.fileType = .ready
            file.fileIdHex = plan?.itemIds[index]
            let row = try add(at: start + TimeInterval(index), file: file)
            first = first ?? row
        }
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "At the lake"
        text.isDelivered = true
        text.msgv3HashHex = plan?.captionId ?? String(repeating: "C4", count: 32)
        let caption = try add(at: start + 2, text: text)

        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        self.screen = screen
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        return (screen, try XCTUnwrap(first), caption, realm)
    }

    private func find<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        return (view as? T) ?? view.subviews.lazy.compactMap { self.find(type, in: $0) }.first
    }
}

/**
 KHANDAQ (inbox #185, 21.12.2026; design/DESIGN.md, "The history of an edit"): in a group a tap on "edited" opens the
 history of the words it stands under: of a text, of the caption of a photo and of an album's. And what the log of an open
 group shows of an album once it changed: its caption edited, ours and a member's, and a reaction to one of its items; on
 Android it kept the old ones until the group was opened again.
 */
final class GroupEditHistoryTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    override func tearDown() {
        window?.rootViewController?.presentedViewController?.dismiss(animated: false)
        closeGroupScreen()
        super.tearDown()
    }

    func testATapOnEditedOpensTheHistoryOfTheWordsItStandsUnder() throws {
        let (chat, realmManager) = try group()
        let text = try store("I will come", at: lastRead - 90, in: chat, realmManager, peer: 7, messageId: 61)
        let photo = try storePicture(of: nil, at: lastRead - 60, in: chat, realmManager, peer: 0)
        let caption = try store("At the lake", at: lastRead - 59, in: chat, realmManager, messageId: 51)
        let album = try storeAlbum(captioned: "The garden", at: lastRead - 30, in: chat, realmManager, peer: 0)
        try edit([text, caption, album.caption], realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        for (what, entry, words) in [("a text", text, text), ("a photo", photo, caption),
                                     ("an album", album.items[0], album.caption)] {
            let mark = try XCTUnwrap(try shownCell(of: entry, in: screen).editedMark, what)
            XCTAssertTrue(mark.open(), what)
            waitOnTheState("\(what): the history opens", within: 5) { self.shownHistory != nil }
            let history = try XCTUnwrap(shownHistory, what).history
            XCTAssertEqual(history, EditHistory(of: words), what)
            XCTAssertEqual(history.lines.count, 2, what)
            screen.dismiss(animated: false)
            waitOnTheState("\(what): the history closes", within: 5) { screen.presentedViewController == nil }
        }

        // The words went while the row still drew them: nothing opens.
        let cell = try shownCell(of: text, in: screen)
        realmManager.delete(text)
        _ = cell.editedMark?.open()
        settle(for: 0.3)
        XCTAssertNil(screen.presentedViewController)
    }

    func testAnEditOfTheCaptionOfAnAlbumShowsAtOnceForItsAuthorAndTheOthers() throws {
        let (chat, realmManager) = try group()
        let theirs = try storeAlbum(captioned: "Their garden", at: lastRead - 60, in: chat, realmManager, peer: 7)
        let ours = try storeAlbum(captioned: "Our garden", at: lastRead - 30, in: chat, realmManager, peer: 0)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        for (what, album) in [("theirs", theirs), ("ours", ours)] {
            let before = try shownCell(of: album.items[0], in: screen)
            XCTAssertFalse(drawnWords(of: before).contains { $0.hasPrefix(edited) }, what)
            let height = before.bounds.height
            try edit([album.caption], realmManager)
            waitOnTheState("\(what): the new words are not on the log", within: 5) {
                (try? self.shownCell(of: album.items[0], in: screen)).map { self.drawnWords(of: $0) }?
                    .contains { $0.hasPrefix(self.newWords) } ?? false
            }
            let cell = try shownCell(of: album.items[0], in: screen)
            XCTAssertTrue(drawnWords(of: cell).contains { $0.hasPrefix(edited) }, "\(what): no \"edited\"")
            XCTAssertGreaterThan(cell.bounds.height, height + 20, "\(what): the longer caption has no room")
        }
    }

    func testAReactionToAnItemOfAnAlbumShowsAtOnce() throws {
        let (chat, realmManager) = try group()
        let album = try storeAlbum(captioned: "The garden", at: lastRead - 30, in: chat, realmManager, peer: 7)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        XCTAssertNil(AirReactionChipsView.shown(in: try shownCell(of: album.items[0], in: screen)).first)
        for (index, emoji) in ["👍", "🔥"].enumerated() {
            let json = try JSONSerialization.data(withJSONObject: [["e": emoji, "p": [amina]]])
            try inOneWrite(realmManager) {
                album.items[index].reactionsJSON = String(data: json, encoding: .utf8)
            }
            waitOnTheState("the reaction to the item \(index) is not on the log", within: 5) {
                (try? self.shownCell(of: album.items[0], in: screen))
                    .flatMap { AirReactionChipsView.shown(in: $0).first }?.chips.contains { $0.emoji == emoji } ?? false
            }
        }
    }

    // MARK: - Helpers

    private let newWords = "The garden behind the old house, where the two of them planted the first tree"

    private var edited: String {
        return String(localized: "message_edited_marker")
    }

    /// The history of a message over the screen, once UIKit shows it.
    private var shownHistory: AirEditHistoryController? {
        guard let shown = window?.rootViewController?.presentedViewController as? AirEditHistoryController,
              !shown.isBeingPresented else {
            return nil
        }
        return shown
    }

    /// The edit as objcTox stores one, ours as it goes and a member's as it comes.
    private func edit(_ messages: [OCTMessageAbstract], _ realmManager: OCTRealmManager) throws {
        try inOneWrite(realmManager) {
            messages.forEach { $0.applyEdit(withText: self.newWords, editedAt: self.lastRead - 5) }
        }
    }

    /// Two photos of one album and its caption.
    private func storeAlbum(captioned words: String, at date: TimeInterval, in chat: OCTChat,
                            _ realmManager: OCTRealmManager,
                            peer: Int32) throws -> (items: [OCTMessageAbstract], caption: OCTMessageAbstract) {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let key = peer == 0 ? nil : amina
        let items = try plan.itemIds.enumerated().map { index, id in
            try storePicture(of: key, at: date + TimeInterval(index), in: chat, realmManager, id: id, peer: peer)
        }
        let caption = peer == 0 ? try store(words, at: date + 2, in: chat, realmManager, messageId: 54)
            : try storeWords(words, of: key, at: date + 2, in: chat, realmManager, peer: peer)
        return (items, caption)
    }

    /// The cell of the entry of `message` as the table shows it.
    private func shownCell(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> ChatMovableDateCell {
        let table = try XCTUnwrap(screen.tableView)
        let indexPath = IndexPath(row: try row(of: message, in: screen).display, section: 0)
        if table.cellForRow(at: indexPath) == nil {
            table.scrollToRow(at: indexPath, at: .middle, animated: false)
        }
        table.layoutIfNeeded()
        return try XCTUnwrap(table.cellForRow(at: indexPath) as? ChatMovableDateCell, "the entry is not on the screen")
    }

    private func drawnWords(of view: UIView) -> [String] {
        guard !view.isHidden else {
            return []
        }
        return [(view as? UILabel)?.text, (view as? UITextView)?.text].compactMap { $0 } + view.subviews.flatMap(drawnWords)
    }
}

/**
 KHANDAQ (inbox #185, 21.12.2026; design/DESIGN.md, "The history of an edit"): the same in a chat with one person: a tap on
 "edited" opens the history of the words it stands under, once the keyboard is down, and the open log shows an edit of an
 album's caption, ours and theirs, and a reaction to one of its items at once.
 */
final class PersonEditHistoryTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private let start = Date().timeIntervalSince1970 - 120
    private let newWords = "The garden behind the old house, where the two of them planted the first tree"

    override func tearDown() {
        window?.rootViewController?.presentedViewController?.dismiss(animated: false)
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testATapOnEditedOpensTheHistoryOfTheWordsItStandsUnder() throws {
        let world = try conversation()
        let text = try store("I will come", at: 0, theirs: true, in: world)
        let photo = try store(nil, at: 10, theirs: false, in: world)
        let caption = try store("At the lake", at: 11, theirs: false, in: world)
        let album = try storeAlbum(captioned: "The garden", at: 20, theirs: false, in: world)
        try edit([text, caption, album.caption], in: world)
        let screen = try open(world)

        for (what, entry, words) in [("a text", text, text), ("a photo", photo, caption),
                                     ("an album", album.items[0], album.caption)] {
            let mark = try XCTUnwrap(try shownCell(of: entry, in: screen).editedMark, what)
            XCTAssertTrue(mark.open(), what)
            waitFor("\(what): the history opens") { self.shownHistory != nil }
            XCTAssertEqual(try XCTUnwrap(shownHistory, what).history, EditHistory(of: words), what)
            screen.dismiss(animated: false)
            waitFor("\(what): the history closes") { screen.presentedViewController == nil }
        }

        // With the keyboard up the sheet comes once it is down; a second tap opens no second sheet.
        let mark = try XCTUnwrap(try shownCell(of: text, in: screen).editedMark)
        screen.keyboardWillShowNotification(Notification(name: .UIKeyboardWillShow))
        XCTAssertTrue(mark.open())
        XCTAssertNil(screen.presentedViewController, "the history opened under the keyboard")
        screen.keyboardWillHideNotification(Notification(name: .UIKeyboardWillHide))
        screen.keyboardDidHideNotification(Notification(name: .UIKeyboardDidHide))
        waitFor("the history opens once the keyboard is down") { self.shownHistory != nil }
        let sheet = shownHistory
        _ = mark.open()
        XCTAssertTrue(screen.presentedViewController === sheet)

        // The message goes, and the sheet with it.
        world.realmManager.delete(text)
        waitFor("the history of a message that went closes") { screen.presentedViewController == nil }
    }

    func testAnEditOfTheCaptionOfAnAlbumShowsAtOnceForItsAuthorAndTheOther() throws {
        let world = try conversation()
        let theirs = try storeAlbum(captioned: "Their garden", at: 0, theirs: true, in: world)
        let ours = try storeAlbum(captioned: "Our garden", at: 30, theirs: false, in: world)
        let screen = try open(world)
        let edited = String(localized: "message_edited_marker")

        for (what, album) in [("theirs", theirs), ("ours", ours)] {
            let before = try shownCell(of: album.items[0], in: screen)
            XCTAssertFalse(drawnWords(of: before).contains { $0.hasPrefix(edited) }, what)
            let height = before.bounds.height
            try edit([album.caption], in: world)
            waitFor("\(what): the new words are not on the log") {
                (try? self.shownCell(of: album.items[0], in: screen)).map { self.drawnWords(of: $0) }?
                    .contains { $0.hasPrefix(self.newWords) } ?? false
            }
            let cell = try shownCell(of: album.items[0], in: screen)
            XCTAssertTrue(drawnWords(of: cell).contains { $0.hasPrefix(edited) }, "\(what): no \"edited\"")
            XCTAssertGreaterThan(cell.bounds.height, height + 20, "\(what): the longer caption has no room")
        }
    }

    func testAReactionToAnItemOfAnAlbumShowsAtOnce() throws {
        let world = try conversation()
        let album = try storeAlbum(captioned: "The garden", at: 0, theirs: true, in: world)
        let screen = try open(world)
        XCTAssertNil(AirReactionChipsView.shown(in: try shownCell(of: album.items[0], in: screen)).first)
        for (index, emoji) in ["👍", "🔥"].enumerated() {
            let json = try JSONSerialization.data(withJSONObject: [["e": emoji, "p": [world.friend.publicKey]]])
            try write(in: world) {
                album.items[index].reactionsJSON = String(data: json, encoding: .utf8)
            }
            waitFor("the reaction to the item \(index) is not on the log") {
                (try? self.shownCell(of: album.items[0], in: screen))
                    .flatMap { AirReactionChipsView.shown(in: $0).first }?.chips.contains { $0.emoji == emoji } ?? false
            }
        }
    }

    // MARK: - Helpers

    private struct World {
        let realmManager: OCTRealmManager
        let friend: OCTFriend
        let chat: OCTChat
    }

    private func conversation() throws -> World {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("person-edit-history-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        kept.append(realmManager)
        return World(realmManager: realmManager, friend: friend,
                     chat: try XCTUnwrap(realmManager.getOrCreateChat(with: friend)))
    }

    /// A text, or with no `words` a photo, `second` seconds into the chat; `id`, the msgV3 id of a text and the id of a
    /// file of an album.
    private func store(_ words: String?, at second: TimeInterval, theirs: Bool, id: String? = nil,
                       in world: World) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = world.chat.uniqueIdentifier
        message.senderUniqueIdentifier = theirs ? world.friend.uniqueIdentifier : nil
        message.dateInterval = start + second
        message.sortTimestamp = start + second
        if let words = words {
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = words
            text.isDelivered = true
            text.msgv3HashHex = id ?? String(repeating: "C4", count: 32)
            message.messageText = text
        }
        else {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "photo.jpg"
            file.internalFilePath = "Documents/person-edit-history/photo.jpg"
            file.fileType = .ready
            file.fileIdHex = id
            message.messageFile = file
        }
        world.realmManager.add(message)
        return message
    }

    /// Two photos of one album and its caption.
    private func storeAlbum(captioned words: String, at second: TimeInterval, theirs: Bool,
                            in world: World) throws -> (items: [OCTMessageAbstract], caption: OCTMessageAbstract) {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let items = try plan.itemIds.enumerated().map { index, id in
            try store(nil, at: second + TimeInterval(index), theirs: theirs, id: id, in: world)
        }
        return (items, try store(words, at: second + 2, theirs: theirs, id: plan.captionId, in: world))
    }

    private func write(in world: World, _ change: () -> Void) throws {
        let realm: RLMRealm = world.realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    /// The edit as objcTox stores one, ours as it goes and theirs as it comes.
    private func edit(_ messages: [OCTMessageAbstract], in world: World) throws {
        try write(in: world) {
            messages.forEach { $0.applyEdit(withText: self.newWords, editedAt: self.start + 100) }
        }
    }

    private func open(_ world: World) throws -> ChatPrivateController {
        let realm: RLMRealm = world.realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: world.chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [chats, objects, files, user, delegate]
        // In the app's scene: a window of no scene never shows, and its screens never appear.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        run(for: 0.6)
        return screen
    }

    /// The cell of the entry of `message` as the table shows it.
    private func shownCell(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> ChatMovableDateCell {
        let table = try XCTUnwrap(find(UITableView.self, in: screen.view), "the chat has no log")
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier == message.uniqueIdentifier
        }, "the chat has no such entry")
        let indexPath = IndexPath(row: row, section: 0)
        if table.cellForRow(at: indexPath) == nil {
            table.scrollToRow(at: indexPath, at: .middle, animated: false)
        }
        table.layoutIfNeeded()
        return try XCTUnwrap(table.cellForRow(at: indexPath) as? ChatMovableDateCell, "the entry is not on the screen")
    }

    /// The history of a message over the screen, once UIKit shows it.
    private var shownHistory: AirEditHistoryController? {
        guard let shown = window?.rootViewController?.presentedViewController as? AirEditHistoryController,
              !shown.isBeingPresented else {
            return nil
        }
        return shown
    }

    private func drawnWords(of view: UIView) -> [String] {
        guard !view.isHidden else {
            return []
        }
        return [(view as? UILabel)?.text, (view as? UITextView)?.text].compactMap { $0 } + view.subviews.flatMap(drawnWords)
    }

    private func find<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        return (view as? T) ?? view.subviews.lazy.compactMap { self.find(type, in: $0) }.first
    }

    private func run(for seconds: TimeInterval) {
        let ran = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            ran.fulfill()
        }
        wait(for: [ran], timeout: seconds + 30)
    }

    private func waitFor(_ what: String, _ condition: () -> Bool, file: StaticString = #file, line: UInt = #line) {
        let bound = Date().addingTimeInterval(5)
        while !condition(), Date() < bound {
            run(for: 0.02)
        }
        XCTAssertTrue(condition(), what, file: file, line: line)
    }
}

/**
 KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a photo or a video of a member before its bytes stands in the box of
 its kind with a mark, its caption under it, as media; it stood as a file row (the icon of a file, its name, its size)
 until every byte was here, which for a video of 155 MB from a computer to a large group takes hours. One that stopped
 says why, by the first that holds.
 */
final class TheirMediaBeforeItsBytesTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private let desktop = String(repeating: "C3", count: 32)

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testAVideoOnItsWayStandsAsMediaWithItsCaption() throws {
        let (chat, realmManager) = try group()
        let video = try storeTheirs("how to get round the blocks.mp4", type: .loading, progress: 0.12, at: lastRead - 60,
                                    in: chat, realmManager)
        let caption = try storeWords("Watch to the end", of: desktop, at: lastRead - 59, in: chat, realmManager)
        let pdf = try storeTheirs("notes.pdf", type: .loading, progress: 0.5, at: lastRead - 30, in: chat, realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        XCTAssertTrue(screen.isFileDisplayedInline(video), "a video on its way stood as a file row")
        let videoStorage = try row(of: video, in: screen).storage
        XCTAssertEqual(screen.captionMessage(forFileAtStorageIndex: videoStorage)?.uniqueIdentifier, caption.uniqueIdentifier,
                       "its caption stands on its own")
        XCTAssertFalse(screen.isFileDisplayedInline(pdf), "a file is a file")
        let words = try shownWords(of: video, in: screen)
        // The caption's own text, the room for its time after it.
        XCTAssertTrue(words.contains { $0.hasPrefix("Watch to the end") }, "\(words)")
    }

    /// KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): the box of a member's video before its bytes takes the
    /// shape its BEGIN said, draws its poster under the mark and says its length; one without a tail stays the box of
    /// section 11.1.
    func testAVideoBeforeItsBytesDrawsWhatItsBeginSaid() throws {
        let (chat, realmManager) = try group()
        let video = try storeTheirs("lesson.mp4", type: .loading, progress: 0.12, at: lastRead - 60, in: chat,
                                    realmManager)
        let plain = try storeTheirs("other.mp4", type: .loading, progress: 0.12, at: lastRead - 30, in: chat,
                                    realmManager)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let frame = UIGraphicsImageRenderer(size: CGSize(width: 640, height: 360), format: format).image { context in
            UIColor(red: 0.18, green: 0.52, blue: 0.67, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 640, height: 360))
        }
        let poster = try XCTUnwrap(OCTBeginTail.poster(of: try XCTUnwrap(frame.cgImage)))
        let tailBytes = try XCTUnwrap(OCTBeginTail.write(kind: .video, width: 1280, height: 720, durationMs: 65_000,
                                                         poster: poster))
        var begin = Data(count: Int(OCTBeginTail.beginV1Length()))
        begin.replaceSubrange(0..<8, with: [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12])
        begin.replaceSubrange(44..<54, with: Data("lesson.mp4".utf8))
        let fileId = try XCTUnwrap(video.messageFile?.groupMsgIdHashHex)
        let tail = try XCTUnwrap(OCTBeginTail.tail(begin: begin + tailBytes))
        let screen = try open(chat, realmManager)
        // What objcTox kept as the BEGIN came, by the file's id (the test bundle has a store of its own).
        screen.beginTailOf = { id in id?.lowercased() == fileId.lowercased() ? tail : nil }
        settle(for: 0.6)

        let table = try XCTUnwrap(screen.tableView)
        let at = IndexPath(row: try row(of: video, in: screen).display, section: 0)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: at) as? ChatGenericFileCell)
        XCTAssertNotNil(cell.loadingView.imageButton.image(for: .normal), "the poster is not drawn")
        XCTAssertEqual(cell.loadingView.box.width / cell.loadingView.box.height, 16.0 / 9.0, accuracy: 0.05)
        XCTAssertTrue(try shownWords(of: video, in: screen).contains(String(timeInterval: 65)))
        let plainAt = IndexPath(row: try row(of: plain, in: screen).display, section: 0)
        let plainCell = try XCTUnwrap(screen.tableView(table, cellForRowAt: plainAt) as? ChatGenericFileCell)
        XCTAssertNil(plainCell.loadingView.imageButton.image(for: .normal))
        XCTAssertFalse(try shownWords(of: plain, in: screen).contains(String(timeInterval: 65)))
    }

    /// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a member's video of the history is drawn
    /// with the tail its row keeps when this run keeps none, as after the app starts again: the shape of the original,
    /// its poster and its length. A photo whose row keeps the tail of a video is a photo with no tail.
    func testAFileOfTheHistoryIsDrawnWithTheTailItsRowKeeps() throws {
        let (chat, realmManager) = try group()
        let tail = try squareVideoTail()
        let video = try storeTheirs("lesson.mp4", type: .waitingConfirmation, at: lastRead - 60, in: chat, realmManager,
                                    tail: tail)
        let photo = try storeTheirs("beach.jpg", type: .waitingConfirmation, at: lastRead - 30, in: chat, realmManager,
                                    tail: tail)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        let cell = try fileCell(of: video, in: screen)
        XCTAssertNotNil(cell.loadingView.imageButton.image(for: .normal), "the poster is not drawn")
        XCTAssertEqual(cell.loadingView.box.width / cell.loadingView.box.height, 1, accuracy: 0.05,
                       "not the shape of the original")
        XCTAssertTrue(try shownWords(of: video, in: screen).contains(String(timeInterval: 65)))
        let photoCell = try fileCell(of: photo, in: screen)
        XCTAssertNil(photoCell.loadingView.imageButton.image(for: .normal))
        XCTAssertEqual(photoCell.loadingView.box.width / photoCell.loadingView.box.height, 4.0 / 3.0, accuracy: 0.05)
        XCTAssertFalse(try shownWords(of: photo, in: screen).contains(String(timeInterval: 65)))
    }

    /// KHANDAQ (GRP-28, section 12 rule 5, and task 24): in Khandaq Community a member's video of the history that
    /// waits for its tap takes the shape of the tail its row keeps, and no poster before Show.
    func testInKhandaqCommunityTheTailOfARowGivesItsShapeButNoPosterBeforeShow() throws {
        let (chat, realmManager) = try group()
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        chat.groupChatIdHex = KhandaqCommunity.chatIdHex
        try realm.commitWriteTransaction()
        let video = try storeTheirs("lesson.mp4", type: .waitingConfirmation, at: lastRead - 60, in: chat, realmManager,
                                    tail: try squareVideoTail())
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        let cell = try fileCell(of: video, in: screen)
        XCTAssertEqual(cell.loadingView.box.width / cell.loadingView.box.height, 1, accuracy: 0.05,
                       "not the shape of the original")
        XCTAssertNil(cell.loadingView.imageButton.image(for: .normal), "a poster before Show")
    }

    /// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the tail a member's file is drawn with
    /// before its bytes. A row that keeps its author's signature has its own alone, whatever tail this run keeps of its
    /// file (as a BEGIN of it with another tail from any member leaves one), and none while it keeps none; drawing it
    /// asks nothing of the run's tails and keeps nothing there. A row without a signature has the run's.
    func testTheTailOfARowThatKeepsItsAuthorsSignatureIsItsOwnAlone() throws {
        let tails = try GroupTestBed.appClass("OCTBeginTail", as: OCTBeginTail.Type.self)
        tails.forgetAll()
        let own = try squareVideoTail()
        let runs = try runTail("lesson.mp4", try otherVideoTail())
        var asked = 0
        let kept: (String?) -> OCTBeginTail? = { _ in
            asked += 1
            return runs
        }

        let signed = try memberFile("lesson.mp4", tail: own)
        let drawn = try XCTUnwrap(ChatGroupController.tailBeforeBytes(of: signed, kept: kept),
                                  "the row is not drawn with the tail it keeps")
        XCTAssertEqual(drawn.kind, .video)
        XCTAssertEqual(drawn.width, 720)
        XCTAssertEqual(drawn.height, 720)
        XCTAssertEqual(drawn.durationMs, 65_000)
        XCTAssertNil(tails.theirs(fileId: signed.groupMsgIdHashHex), "drawing the row kept its tail for the run")
        XCTAssertNil(ChatGroupController.tailBeforeBytes(of: try memberFile("lesson.mp4", tail: nil, signed: own),
                                                         kept: kept),
                     "a row whose record withheld its tail is drawn with the run's")
        XCTAssertEqual(asked, 0, "the run's tails were asked for a row that keeps a signature")

        let plain = try XCTUnwrap(ChatGroupController.tailBeforeBytes(of: try memberFile("lesson.mp4", tail: nil),
                                                                      kept: kept))
        XCTAssertEqual(plain.width, 960)
        XCTAssertEqual(plain.durationMs, 3_723_000)
        XCTAssertEqual(asked, 1)
    }

    /// KHANDAQ (GRP-28, section 12 rule 5): while this run keeps another tail of their files, as a BEGIN of each from
    /// any member with another tail leaves one, a member's video of the history that keeps its author's signature is
    /// drawn with its own (its shape, its poster and its length), one whose record withheld its tail is the box of its
    /// kind with no poster, and a video without a signature is drawn with the run's, as before.
    func testARowOfTheHistoryIsDrawnOnlyWithTheTailItsAuthorSigned() throws {
        let (chat, realmManager) = try group()
        let own = try squareVideoTail()
        let video = try storeTheirs("lesson.mp4", type: .waitingConfirmation, at: lastRead - 90, in: chat, realmManager,
                                    tail: own)
        let withheld = try storeTheirs("talk.mp4", type: .waitingConfirmation, at: lastRead - 60, in: chat,
                                       realmManager, signed: own)
        let plain = try storeTheirs("clip.mp4", type: .waitingConfirmation, at: lastRead - 30, in: chat, realmManager)
        let runs = try runTail("clip.mp4", try otherVideoTail())
        let screen = try open(chat, realmManager)
        screen.beginTailOf = { _ in runs }
        settle(for: 0.6)
        let theirLength = String(timeInterval: 3_723)

        let cell = try fileCell(of: video, in: screen)
        XCTAssertNotNil(cell.loadingView.imageButton.image(for: .normal), "the poster is not drawn")
        XCTAssertEqual(cell.loadingView.box.width / cell.loadingView.box.height, 1, accuracy: 0.05,
                       "not the shape of its own tail")
        XCTAssertTrue(try shownWords(of: video, in: screen).contains(String(timeInterval: 65)))
        XCTAssertFalse(try shownWords(of: video, in: screen).contains(theirLength))

        let withheldCell = try fileCell(of: withheld, in: screen)
        XCTAssertNil(withheldCell.loadingView.imageButton.image(for: .normal), "the poster of another tail")
        XCTAssertEqual(withheldCell.loadingView.box.width / withheldCell.loadingView.box.height, 16.0 / 9.0,
                       accuracy: 0.05, "not the box of a video")
        XCTAssertFalse(try shownWords(of: withheld, in: screen).contains(theirLength))

        let plainCell = try fileCell(of: plain, in: screen)
        XCTAssertNotNil(plainCell.loadingView.imageButton.image(for: .normal))
        XCTAssertEqual(plainCell.loadingView.box.width / plainCell.loadingView.box.height, 4.0 / 3.0, accuracy: 0.05)
        XCTAssertTrue(try shownWords(of: plain, in: screen).contains(theirLength))
    }

    func testAFileThatStoppedSaysWhy() throws {
        let (chat, realmManager) = try group()
        let byYou = try storeTheirs("a.mp4", type: .canceled, pausedBy: .userCancel, at: lastRead - 90, in: chat, realmManager)
        let closed = try storeTheirs("b.mp4", type: .canceled, pausedBy: .appClosed, at: lastRead - 60, in: chat, realmManager)
        let away = try storeTheirs("c.mp4", type: .canceled, at: lastRead - 30, in: chat, realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        XCTAssertTrue(try shownWords(of: byYou, in: screen).contains(String(localized: "air_file_stopped_by_you")))
        XCTAssertTrue(try shownWords(of: closed, in: screen).contains(String(localized: "air_file_stopped_app_closed")))
        // Nobody of the group is online in this profile: its sender is offline, whoever the screen names.
        let offline = try shownWords(of: away, in: screen)
        let format = NSLocalizedString("air_file_stopped_sender_offline_format", comment: "")
        let tail = format.components(separatedBy: "%@").last ?? "?"
        XCTAssertTrue(offline.contains { $0.hasSuffix(tail) }, "\(offline)")
        XCTAssertFalse(offline.contains(String(localized: "air_file_failed_incoming")), "\(offline)")
    }

    /// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the screen tells objcTox of each file of a
    /// member it draws (groupFileRowDrawn:), which may then come by itself; of a file of ours, nothing.
    func testTheScreenTellsOfEachFileOfAMemberItDraws() throws {
        let (chat, realmManager) = try group()
        let waits = try storeTheirs("waits.mp4", type: .waitingConfirmation, at: lastRead - 90, in: chat, realmManager)
        let closed = try storeTheirs("closed.pdf", type: .canceled, pausedBy: .appClosed, at: lastRead - 60, in: chat,
                                     realmManager)
        let ours = try storeTheirs("ours.pdf", type: .loading, at: lastRead - 30, in: chat, realmManager)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        ours.groupSenderPeerId = 0
        try realm.commitWriteTransaction()
        XCTAssertTrue(ours.isOutgoing(), "the row is not ours")
        let groups = OCTSubmanagerGroupsMock()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)
        // The table draws its rows itself: the test asks it for none.
        let table = try XCTUnwrap(screen.tableView)
        table.layoutIfNeeded()

        let drawn = Set((table.indexPathsForVisibleRows ?? []).map { screen.messageEntry(atDisplayIndex: $0.row).message.uniqueIdentifier })
        XCTAssertTrue(drawn.isSuperset(of: [waits, closed, ours].map { $0.uniqueIdentifier }), "a row was not drawn: \(drawn)")
        let told = Set(groups.drawnGroupFileRows.map { $0.uniqueIdentifier })
        XCTAssertTrue(told.isSuperset(of: [waits.uniqueIdentifier, closed.uniqueIdentifier]),
                      "a file of a member drawn was not told: \(told)")
        XCTAssertFalse(told.contains(ours.uniqueIdentifier), "a file of ours was told")
    }

    /// KHANDAQ (GRP-28, section 12 rule 5): the mark of a row kept back (OCTMessageFilePausedByKeptBack, 1 << 5) changes
    /// nothing of how a file of a member is drawn: one that waits for a tap, one cut off by a close and one stopped here
    /// are drawn with it as without it: the words of their cells, what VoiceOver hears of them and every pixel.
    func testTheMarkOfARowKeptBackChangesNothingOfItsCell() throws {
        let (chat, realmManager) = try group()
        let rows = [
            try storeTheirs("waits.mp4", type: .waitingConfirmation, at: lastRead - 90, in: chat, realmManager),
            try storeTheirs("closed.mp4", type: .canceled, pausedBy: .appClosed, at: lastRead - 60, in: chat,
                            realmManager),
            try storeTheirs("stopped.pdf", type: .canceled, pausedBy: .userCancel, at: lastRead - 30, in: chat,
                            realmManager),
        ]
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let before = try rows.map { try drawn($0, in: screen) }

        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for row in rows {
            let file = try XCTUnwrap(row.messageFile)
            file.pausedBy = try XCTUnwrap(OCTMessageFilePausedBy(rawValue: file.pausedBy.rawValue | 1 << 5))
        }
        try realm.commitWriteTransaction()
        settle(for: 0.6)

        for (row, was) in zip(rows, before) {
            let name = row.messageFile?.fileName ?? "?"
            XCTAssertNotEqual((row.messageFile?.pausedBy.rawValue ?? 0) & 1 << 5, 0, "\(name) has no mark")
            let now = try drawn(row, in: screen)
            XCTAssertEqual(now.words, was.words, "\(name) says other words with the mark")
            XCTAssertEqual(now.heard, was.heard, "VoiceOver hears otherwise of \(name) with the mark")
            XCTAssertTrue(now.pixels == was.pixels, "\(name) is drawn otherwise with the mark")
        }
    }

    /// KHANDAQ (GRP-16, docs/PARITY.md): the row of a member's file is written as its offer comes, loading with no path
    /// yet; its BEGIN gives it its path a moment later. A photo, a video, a voice message, a song and a document so
    /// written are drawn as once their paths came: the words of their cells, what VoiceOver hears of them and every
    /// pixel, the photo's bytes there whole under its path. The path is read once the file is Ready: the photo then
    /// has its own size.
    func testAMembersFileAtItsOfferWithNoPathYetIsDrawnAsOnceItsPathCame() throws {
        let (chat, realmManager) = try group()
        let names = ["sea.jpg", "lesson.mp4", "voice_1a2b3c4d.file.m4a", "talk.mp3", "notes.pdf"]
        var rows: [OCTMessageAbstract] = []
        for (index, name) in names.enumerated() {
            rows.append(try storeTheirs(name, type: .loading, at: lastRead - 90 + TimeInterval(index * 10), in: chat,
                                        realmManager))
        }
        let paths = rows.map { $0.messageFile?.internalFilePath }
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for row in rows {
            row.messageFile?.internalFilePath = nil
        }
        try realm.commitWriteTransaction()
        XCTAssertTrue(rows.allSatisfy { $0.messageFile?.filePath() == nil }, "a row at its offer has a path")
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let atOffer = try rows.map { try drawn($0, in: screen) }

        // The BEGIN gives each its path; the photo's bytes are there whole, as a file that came.
        realm.beginWriteTransaction()
        for (row, path) in zip(rows, paths) {
            row.messageFile?.internalFilePath = path
        }
        try realm.commitWriteTransaction()
        let photo = rows[0]
        let path = try XCTUnwrap(photo.messageFile?.filePath())
        let folder = (path as NSString).deletingLastPathComponent
        defer {
            try? FileManager.default.removeItem(atPath: folder)
            let tests = (folder as NSString).deletingLastPathComponent
            if (try? FileManager.default.contentsOfDirectory(atPath: tests))?.isEmpty == true {
                try? FileManager.default.removeItem(atPath: tests)
            }
        }
        try FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true, attributes: nil)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 640, height: 480), format: format).image { context in
            UIColor(red: 0.18, green: 0.52, blue: 0.67, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 640, height: 480))
        }
        try XCTUnwrap(UIImageJPEGRepresentation(picture, 0.8)).write(to: URL(fileURLWithPath: path))
        settle(for: 0.6)

        for (row, was) in zip(rows, atOffer) {
            let name = row.messageFile?.fileName ?? "?"
            XCTAssertNotNil(row.messageFile?.filePath(), "\(name) has no path")
            let now = try drawn(row, in: screen)
            XCTAssertEqual(now.words, was.words, "\(name) says other words with its path")
            XCTAssertEqual(now.heard, was.heard, "VoiceOver hears otherwise of \(name) with its path")
            XCTAssertTrue(now.pixels == was.pixels, "\(name) is drawn otherwise with its path")
        }
        XCTAssertNil(screen.inlinePreviewSize(for: photo), "the photo's path was read before it is Ready")

        // Ready: its path is read.
        realm.beginWriteTransaction()
        photo.messageFile?.fileType = .ready
        photo.messageFile?.groupTransferProgress = 1
        try realm.commitWriteTransaction()
        settle(for: 0.6)
        XCTAssertEqual(screen.inlinePreviewSize(for: photo), CGSize(width: 640, height: 480),
                       "the photo's path is not read once it is Ready")
    }

    /// KHANDAQ (35b, docs/LARGE-FILES.md section 11.1): a member's video tapped while it comes shows the ring of what
    /// came and is not stopped by the tap. Once all its bytes are here nothing opens by itself: a screen reader hears
    /// "Video downloaded", once, its bubble being on the screen; a tap on it opens the gallery.
    func testAVideoAskedForWhileItComesIsSaidToBeHereAndOpensOnItsTap() throws {
        let saved = TheirVideosAskedFor.announce
        let heard = HeardWords()
        TheirVideosAskedFor.announce = { heard.words.append($0) }
        defer {
            TheirVideosAskedFor.announce = saved
        }
        let (chat, realmManager) = try group()
        let video = try storeTheirs("lesson.mp4", type: .loading, progress: 0.3, at: lastRead - 60, in: chat, realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        screen.viewDidAppear(false)
        settle(for: 0.3)

        let table = try XCTUnwrap(screen.tableView)
        let at = IndexPath(row: try row(of: video, in: screen).display, section: 0)
        let coming = try XCTUnwrap(screen.tableView(table, cellForRowAt: at) as? ChatGenericFileCell)
        XCTAssertEqual(coming.boxMarkShown.ring ?? -1, 0.3, accuracy: 0.001, "the box of a video on its way shows no ring")
        coming.loadingViewPressed()
        settle(for: 0.3)
        XCTAssertEqual(video.messageFile?.fileType, .loading, "the tap stopped the video")

        // Its bytes where the file is kept, and its end.
        let path = try XCTUnwrap(video.messageFile?.filePath())
        let folder = (path as NSString).deletingLastPathComponent
        defer {
            try? FileManager.default.removeItem(atPath: folder)
            let tests = (folder as NSString).deletingLastPathComponent
            if (try? FileManager.default.contentsOfDirectory(atPath: tests))?.isEmpty == true {
                try? FileManager.default.removeItem(atPath: tests)
            }
        }
        try FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true, attributes: nil)
        try Data(repeating: 0x25, count: 4_000).write(to: URL(fileURLWithPath: path))
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        video.messageFile?.fileType = .ready
        video.messageFile?.groupTransferProgress = 1
        try realm.commitWriteTransaction()

        for _ in 0..<30 where heard.words.isEmpty {
            settle(for: 0.1)
        }
        settle(for: 0.5)
        XCTAssertEqual(heard.words, [String(localized: "air_file_video_downloaded")], "not said once")
        XCTAssertNil(screen.navigationController?.presentedViewController ?? screen.presentedViewController,
                     "the video opened by itself")

        // The tap opens it. The viewer comes up with an animation: it is waited for whole, and taken down whole while
        // the managers of the test are here (as in testTheViewerOnAnItemOfOursThatFailedSendsItAgain).
        let hereAt = IndexPath(row: try row(of: video, in: screen).display, section: 0)
        let here = try XCTUnwrap(screen.tableView(table, cellForRowAt: hereAt) as? ChatGenericFileCell)
        here.loadingViewPressed()
        var presented: UIViewController?
        for _ in 0..<100 where !(presented is MediaGalleryViewController && presented?.isBeingPresented == false) {
            settle(for: 0.1)
            presented = screen.navigationController?.presentedViewController ?? screen.presentedViewController
        }
        let gallery = try XCTUnwrap(presented as? MediaGalleryViewController,
                                    "a tap on the video that is here did not open it: \(String(describing: presented))")
        let gone = expectation(description: "the viewer is gone and the screen is shown again")
        gallery.dismiss(animated: false) {
            gone.fulfill()
        }
        wait(for: [gone], timeout: 10)
    }

    /// With TEST_RUNNER_CAPTION_SHOTS set to a folder, pictures for the eyes: a video of 155 MB a member sent from a
    /// computer, on its way, then stopped while its sender is away, in a group.
    func testShotsOfAVideoFromAComputer() throws {
        guard let folder = ProcessInfo.processInfo.environment["CAPTION_SHOTS"].map({ URL(fileURLWithPath: $0) }) else {
            throw XCTSkip("pictures for the eyes, only with TEST_RUNNER_CAPTION_SHOTS")
        }
        let (chat, realmManager) = try group()
        _ = try storeWords("I am sending the lesson from my computer", of: desktop, at: lastRead - 120, in: chat, realmManager)
        let video = try storeTheirs("how to get round the blocks.mp4", type: .loading, progress: 0.12, at: lastRead - 60,
                                    in: chat, realmManager)
        _ = try storeWords("Watch to the end", of: desktop, at: lastRead - 59, in: chat, realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 1.0)
        let window = try XCTUnwrap(self.window)
        func shoot(_ name: String) throws {
            let format = UIGraphicsImageRendererFormat()
            format.scale = 2
            let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
                window.layer.render(in: context.cgContext)
            }
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: folder.appendingPathComponent("ios-\(name).png"))
        }
        try shoot("video-1-coming")
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        video.messageFile?.fileType = .canceled
        video.messageFile?.groupTransferProgress = 0
        try realm.commitWriteTransaction()
        settle(for: 1.0)
        _ = screen
        try shoot("video-2-stopped")
    }

    /// KHANDAQ (task 24, D1): with TEST_RUNNER_CAPTION_SHOTS set to a folder, pictures for the eyes: a video of a
    /// member before its bytes with the tail its BEGIN sent (its shape, its poster, its length), on its way and
    /// stopped, and a photo held upright waiting.
    func testShotsOfWhatABeginSaid() throws {
        guard let folder = ProcessInfo.processInfo.environment["CAPTION_SHOTS"].map({ URL(fileURLWithPath: $0) }) else {
            throw XCTSkip("pictures for the eyes, only with TEST_RUNNER_CAPTION_SHOTS")
        }
        let (chat, realmManager) = try group()
        let photo = try storeTheirs("summit-at-dawn.jpg", type: .waitingConfirmation, at: lastRead - 120, in: chat,
                                    realmManager)
        let video = try storeTheirs("how to get round the blocks.mp4", type: .loading, progress: 0.12,
                                    at: lastRead - 60, in: chat, realmManager)
        func tail(_ kind: OCTBeginTailKind, _ size: CGSize, _ ms: UInt32, _ sky: UIColor, _ ground: UIColor,
                  _ name: String) throws -> OCTBeginTail {
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            let picture = UIGraphicsImageRenderer(size: size, format: format).image { context in
                sky.setFill()
                context.fill(CGRect(origin: .zero, size: size))
                ground.setFill()
                context.fill(CGRect(x: 0, y: size.height * 2 / 3, width: size.width, height: size.height / 3))
            }
            let poster = try XCTUnwrap(OCTBeginTail.poster(of: try XCTUnwrap(picture.cgImage)))
            let bytes = try XCTUnwrap(OCTBeginTail.write(kind: kind, width: Int(size.width), height: Int(size.height),
                                                         durationMs: ms, poster: poster))
            var begin = Data(count: Int(OCTBeginTail.beginV1Length()))
            begin.replaceSubrange(0..<8, with: [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12])
            begin.replaceSubrange(44..<(44 + name.utf8.count), with: Data(name.utf8))
            return try XCTUnwrap(OCTBeginTail.tail(begin: begin + bytes))
        }
        let blue = UIColor(red: 0.18, green: 0.52, blue: 0.67, alpha: 1)
        let green = UIColor(red: 0.27, green: 0.35, blue: 0.31, alpha: 1)
        let sand = UIColor(red: 0.96, green: 0.78, blue: 0.37, alpha: 1)
        let dark = UIColor(red: 0.24, green: 0.24, blue: 0.24, alpha: 1)
        let videoId = try XCTUnwrap(video.messageFile?.groupMsgIdHashHex).lowercased()
        let photoId = try XCTUnwrap(photo.messageFile?.groupMsgIdHashHex).lowercased()
        let tails: [String: OCTBeginTail] = [
            videoId: try tail(.video, CGSize(width: 1280, height: 720), 3_723_000, blue, green,
                              "how to get round the blocks.mp4"),
            photoId: try tail(.photo, CGSize(width: 768, height: 1024), 0, sand, dark, "summit-at-dawn.jpg"),
        ]
        let screen = try open(chat, realmManager)
        screen.beginTailOf = { id in id.flatMap { tails[$0.lowercased()] } }
        screen.tableView?.reloadData()
        settle(for: 1.0)
        let window = try XCTUnwrap(self.window)
        func shoot(_ name: String) throws {
            let format = UIGraphicsImageRendererFormat()
            format.scale = 2
            let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
                window.layer.render(in: context.cgContext)
            }
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            let file = folder.appendingPathComponent("ios-\(name).png")
            try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: file)
        }
        try shoot("d1-1-coming")
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        video.messageFile?.fileType = .canceled
        video.messageFile?.groupTransferProgress = 0
        try realm.commitWriteTransaction()
        settle(for: 1.0)
        try shoot("d1-2-stopped")
    }

    /// A file of the member on the desktop, as objcTox keeps one: nothing under its name; `tail`, the tail its row
    /// keeps with its author's signature over its hash (GRP-28), `signed`, a tail whose hash the signature covers when
    /// the row keeps none (its record withheld it).
    @discardableResult
    private func storeTheirs(_ name: String, type: OCTMessageFileType, progress: Float = 0,
                             pausedBy: OCTMessageFilePausedBy = .none, at date: TimeInterval, in chat: OCTChat,
                             _ realmManager: OCTRealmManager, tail: Data? = nil,
                             signed: Data? = nil) throws -> OCTMessageAbstract {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.internalFilePath = "Documents/their-media-tests/\(UUID().uuidString)/\(name)"
        file.fileType = type
        file.fileSize = 155_100_000
        file.groupTransferProgress = progress
        file.pausedBy = pausedBy
        file.groupSenderPubkey = desktop.lowercased()
        file.groupMsgIdHashHex = UUID().uuidString.replacingOccurrences(of: "-", with: "") + "00000000000000000000000000000000"
        file.fileTail = tail
        file.fileTailSha256 = (tail ?? signed).map { GroupFileVectors.sha256($0) }
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = 7
        message.messageFile = file
        realmManager.add(message)
        return message
    }

    /// The tail of a BEGIN of a square video of 65 s, with a poster of one colour, as objcTox writes one.
    private func squareVideoTail() throws -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let frame = UIGraphicsImageRenderer(size: CGSize(width: 360, height: 360), format: format).image { context in
            UIColor(red: 0.18, green: 0.52, blue: 0.67, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 360, height: 360))
        }
        let poster = try XCTUnwrap(OCTBeginTail.poster(of: try XCTUnwrap(frame.cgImage)))
        return try XCTUnwrap(OCTBeginTail.write(kind: .video, width: 720, height: 720, durationMs: 65_000,
                                                poster: poster))
    }

    /// The tail of a BEGIN of `name` as objcTox keeps one for the run, from the bytes of a tail.
    private func runTail(_ name: String, _ bytes: Data) throws -> OCTBeginTail {
        var begin = Data(count: Int(OCTBeginTail.beginV1Length()))
        begin.replaceSubrange(0..<8, with: [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12])
        begin.replaceSubrange(44..<(44 + name.utf8.count), with: Data(name.utf8))
        return try XCTUnwrap(OCTBeginTail.tail(begin: begin + bytes))
    }

    /// The tail of a video of 4:3 and 1 h 2 min 3 s, with a poster of another colour, as a BEGIN of another member
    /// with another tail brings one.
    private func otherVideoTail() throws -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let frame = UIGraphicsImageRenderer(size: CGSize(width: 480, height: 360), format: format).image { context in
            UIColor(red: 0.96, green: 0.78, blue: 0.37, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 480, height: 360))
        }
        let poster = try XCTUnwrap(OCTBeginTail.poster(of: try XCTUnwrap(frame.cgImage)))
        return try XCTUnwrap(OCTBeginTail.write(kind: .video, width: 960, height: 720, durationMs: 3_723_000,
                                                poster: poster))
    }

    /// A member's file as objcTox keeps one, outside the database: `tail`, the tail its row keeps with its author's
    /// signature over its hash, `signed`, a tail whose hash the signature covers when the row keeps none.
    private func memberFile(_ name: String, tail: Data?, signed: Data? = nil) throws -> OCTMessageFile {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.groupMsgIdHashHex = UUID().uuidString.replacingOccurrences(of: "-", with: "")
            + String(repeating: "0", count: 32)
        file.fileTail = tail
        file.fileTailSha256 = (tail ?? signed).map { GroupFileVectors.sha256($0) }
        return file
    }

    /// The cell of the file `message` as the screen draws it.
    private func fileCell(of message: OCTMessageAbstract,
                          in screen: ChatGroupController) throws -> ChatGenericFileCell {
        let table = try XCTUnwrap(screen.tableView)
        let at = IndexPath(row: try row(of: message, in: screen).display, section: 0)
        return try XCTUnwrap(screen.tableView(table, cellForRowAt: at) as? ChatGenericFileCell)
    }

    /// How the screen draws the file `message` now, in a cell of the size of its row: the words of its labels, what
    /// VoiceOver hears of it (labels, values, hints and actions) and its pixels.
    private func drawn(_ message: OCTMessageAbstract,
                       in screen: ChatGroupController) throws -> (words: [String], heard: [String], pixels: Data) {
        let table = try XCTUnwrap(screen.tableView)
        let at = IndexPath(row: try row(of: message, in: screen).display, section: 0)
        let cell = try fileCell(of: message, in: screen)
        cell.frame = CGRect(origin: .zero, size: table.rectForRow(at: at).size)
        cell.layoutIfNeeded()
        let pixels = UIGraphicsImageRenderer(bounds: cell.bounds).pngData { context in
            cell.layer.render(in: context.cgContext)
        }
        func heard(_ view: UIView) -> [String] {
            var said: [String] = []
            if view.isAccessibilityElement {
                said += [view.accessibilityLabel, view.accessibilityValue, view.accessibilityHint].compactMap { $0 }
                said += (view.accessibilityCustomActions ?? []).map { $0.name }
            }
            return said + view.subviews.flatMap(heard)
        }
        return (try shownWords(of: message, in: screen), heard(cell), pixels)
    }
}

/**
 KHANDAQ (task 25, docs/APP-LANGUAGES.md 6, "How a batch is verified"): pictures for the eyes of the languages of the app,
 only with TEST_RUNNER_KQ_LANG_SHOTS set to a folder and TEST_RUNNER_KQ_LANG_SHOTS_LANGS to languages the build offers
 ("fa,hi,ar"): a conversation of a group with a reply and a file (times and a size in view), the chat list, Settings
 > Language, and since 19.12.2026 Settings > Appearance with the preview of the text settings (Amina's Arabic, our two
 messages in the language), in the light theme. A profile of the test's own; nothing is checked but that each screen
 opened in its language.
 */
final class AppLanguageShotsTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: AppLanguage.systemLanguagesKey)
    }

    override func tearDown() {
        closeGroupScreen()
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: AppLanguage.systemLanguagesKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testShotsOfTheLanguages() throws {
        let environment = ProcessInfo.processInfo.environment
        guard let path = environment["KQ_LANG_SHOTS"], !path.isEmpty else {
            throw XCTSkip("pictures for the eyes, only with TEST_RUNNER_KQ_LANG_SHOTS")
        }
        let folder = URL(fileURLWithPath: path)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        for language in (environment["KQ_LANG_SHOTS_LANGS"] ?? "en").split(separator: ",").map(String.init) {
            AppLanguage.set(language)
            XCTAssertEqual(AppLanguage.current, language, "\(language) is not offered in this build")
            try shootConversation(into: folder.appendingPathComponent("conversation-\(language).png"))
            closeGroupScreen()
            try shootList(into: folder.appendingPathComponent("list-\(language).png"))
            closeGroupScreen()
            try shootSettings(into: folder.appendingPathComponent("settings-\(language).png"))
            try shootAppearance(into: folder.appendingPathComponent("appearance-\(language).png"))
        }
    }

    private func shootConversation(into file: URL) throws {
        let (chat, realmManager) = try group()
        let asked = lastRead - 3 * 3600
        let question = try storeWords("Salam! The notes of Thursday are in the file below.", of: amina, at: asked, in: chat,
                                      realmManager)
        try storeFile("notes-2026.pdf", size: 2_400_000, of: amina, at: asked + 60, in: chat, realmManager)
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = MessageReplyHelper.stableLocalId(question.uniqueIdentifier)
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(amina)
        meta.sortTimestampMs = Int64(asked * 1000)
        meta.senderName = "Amina"
        meta.previewText = question.messageText?.text ?? ""
        _ = try store(MessageReplyHelper.encode(meta, bodyText: "Thank you, I will read them tonight."), at: asked + 600, in: chat,
                      realmManager)
        try storeWords("See you on Thursday at 18:30.", of: amina, at: lastRead - 120, in: chat, realmManager)
        _ = try open(chat, realmManager)
        try shoot(into: file)
    }

    private func shootList(into file: URL) throws {
        let (chat, realmManager) = try group()
        try storeWords("See you on Thursday at 18:30.", of: amina, at: lastRead - 120, in: chat, realmManager)
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        kept += [groups, friends, chats, objects, user]
        let list = ChatListController(theme: ThemeAppearance.resolvedTheme(), submanagerChats: chats, submanagerGroups: groups,
                                      submanagerObjects: objects, submanagerFriends: friends, submanagerUser: user)
        try show(UINavigationController(rootViewController: list))
        try shoot(into: file)
    }

    private func shootSettings(into file: URL) throws {
        let language = AirLanguageController()
        try show(UINavigationController(rootViewController: language))
        XCTAssertEqual(language.choiceRows.count, AirLanguageController.choices.count, "Settings > Language has no rows")
        try shoot(into: file)
    }

    /// Settings > Appearance whole, tall enough for the preview of the text settings under the message size.
    private func shootAppearance(into file: URL) throws {
        let appearance = AirAppearanceController()
        try show(UINavigationController(rootViewController: appearance), height: 1820)
        XCTAssertEqual(appearance.title, String(localized: "air_settings_appearance"))
        try shoot(into: file)
    }

    /// `controller` alone in a window of the app's scene, light, laid out in the direction of the language.
    private func show(_ controller: UIViewController, height: CGFloat = 844) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: height)
        window.rootViewController = controller
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
    }

    /// The window as it is drawn, light, after the main loop ran, into `file`.
    private func shoot(into file: URL) throws {
        let window = try XCTUnwrap(self.window)
        window.overrideUserInterfaceStyle = .light
        AppLanguage.applyDirection(to: window)
        settle(for: 1.5)
        window.layoutIfNeeded()
        let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
            window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: file)
    }

    /// A file of a member of `size` bytes, offered and not accepted yet: its name and size in view.
    @discardableResult
    private func storeFile(_ name: String, size: OCTToxFileSize, of key: String, at date: TimeInterval, in chat: OCTChat,
                           _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileSize = size
        file.fileType = .waitingConfirmation
        file.fileUTI = "com.adobe.pdf"
        file.groupSenderPubkey = key.lowercased()
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = 7
        message.messageFile = file
        realmManager.add(message)
        return message
    }
}

/// KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): the card of Khandaq Community at the top of its chat, in the
/// group's top stack under the pinned strip: there while the profile is in the group and never pressed Got it, gone for
/// good after Got it; never in another group or one left; at most its share of the conversation, its words scrolling.
/// TEST_RUNNER_KQ_COMMUNITY_HINT_SHOTS names a folder for pictures of it, light and dark, in English, Russian and Arabic.
final class CommunityHintScreenTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var savedLanguage: Any?
    private var savedSystemLanguages: Any?

    /// The profile's mark of Got it, of the test's own.
    private final class Marks: CommunityHintMarks {
        var communityHintSeen = false
        var sets = 0

        func setCommunityHintSeen() {
            sets += 1
            communityHintSeen = true
        }
    }

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        // AppLanguage.set writes the app's list of languages too: put back as well, for the classes after this one.
        savedSystemLanguages = UserDefaults.standard.object(forKey: AppLanguage.systemLanguagesKey)
    }

    override func tearDown() {
        closeGroupScreen()
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedSystemLanguages, forKey: AppLanguage.systemLanguagesKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    /// The group, Khandaq Community by its id or another, with a few words, opened with `marks`.
    private func openGroup(community: Bool, marks: Marks, groups: OCTSubmanagerGroupsMock = OCTSubmanagerGroupsMock(),
                           height: CGFloat = 844) throws -> ChatGroupController {
        let (chat, realmManager) = try group()
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        chat.groupChatIdHex = community ? KhandaqCommunity.chatIdHex : String(repeating: "0B", count: 32)
        chat.groupName = community ? "Khandaq Community" : "Book club"
        try realm.commitWriteTransaction()
        try storeWords("Salam! How do I move my profile to a new phone?", of: amina, at: lastRead - 300, in: chat, realmManager)
        try storeWords("Settings, Profile, Make an encrypted backup.", of: bilal, at: lastRead - 120, in: chat, realmManager)
        let screen = try open(chat, realmManager, groups: groups)
        window?.frame = CGRect(x: 0, y: 0, width: 390, height: height)
        screen.communityHintMarks = marks
        screen.refreshGroupAir(animated: false)
        window?.layoutIfNeeded()
        settle(for: 0.3)
        return screen
    }

    func testTheCommunityShowsTheCardUntilGotIt() throws {
        let marks = Marks()
        let screen = try openGroup(community: true, marks: marks)
        let card = try XCTUnwrap(screen.communityCard)
        XCTAssertFalse(card.isHidden)
        XCTAssertEqual(card.titleText, "What is this group?")
        XCTAssertEqual(card.wordsText, KhandaqCommunity.cardWords)
        XCTAssertEqual(card.gotItButton.accessibilityIdentifier, "air.group.communityHint.gotIt")
        // KHANDAQ (redesign v2, C06): the request card's inset of 16 and its words in the body's size.
        let words = try XCTUnwrap(AirDossierHeadTests.labels(in: card).first { $0.text == KhandaqCommunity.cardWords })
        XCTAssertEqual(words.font.pointSize, KQFont.font(.body).pointSize, accuracy: 0.01)
        let title = try XCTUnwrap(AirDossierHeadTests.labels(in: card).first { $0.text == card.titleText })
        let plate = try XCTUnwrap(title.superview)
        XCTAssertEqual(title.frame.minY, KQSpace.x16, accuracy: 0.5)
        XCTAssertEqual(min(title.frame.minX, plate.bounds.width - title.frame.maxX), KQSpace.x16, accuracy: 0.5)
        // Over the messages, under the header: the log starts below it.
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertLessThanOrEqual(card.convert(card.bounds, to: screen.view).maxY, table.frame.minY + 1)
        XCTAssertGreaterThan(card.bounds.height, 0)

        card.gotItButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(marks.sets, 1)
        XCTAssertTrue(card.isHidden)
        // A refresh of the screen (members, the network) leaves it gone.
        screen.refreshGroupAir(animated: false)
        XCTAssertTrue(card.isHidden)
    }

    func testGotItLastsWhenTheChatOpensAgain() throws {
        let marks = Marks()
        marks.communityHintSeen = true
        let screen = try openGroup(community: true, marks: marks)
        XCTAssertTrue(try XCTUnwrap(screen.communityCard).isHidden)
        XCTAssertEqual(marks.sets, 0)
    }

    func testAnotherGroupShowsNoCard() throws {
        let screen = try openGroup(community: false, marks: Marks())
        XCTAssertTrue(try XCTUnwrap(screen.communityCard).isHidden)
    }

    func testTheCommunityLeftShowsNoCard() throws {
        let groups = OCTSubmanagerGroupsMock()
        let marks = Marks()
        let screen = try openGroup(community: true, marks: marks, groups: groups)
        XCTAssertFalse(try XCTUnwrap(screen.communityCard).isHidden)
        groups.leftChats.insert(screen.chat.uniqueIdentifier)
        screen.refreshGroupAir(animated: false)
        XCTAssertTrue(try XCTUnwrap(screen.communityCard).isHidden)
        XCTAssertEqual(marks.sets, 0, "leaving is no Got it: joined again, the card is there")
        groups.leftChats.removeAll()
        screen.refreshGroupAir(animated: false)
        XCTAssertFalse(try XCTUnwrap(screen.communityCard).isHidden)
    }

    /// On a short screen the card keeps to its share of the conversation; its words scroll, Got it stays in sight.
    func testTheCardKeepsToItsShareOfTheConversation() throws {
        let screen = try openGroup(community: true, marks: Marks(), height: 480)
        let card = try XCTUnwrap(screen.communityCard)
        XCTAssertFalse(card.isHidden)
        XCTAssertLessThanOrEqual(card.frame.height, screen.view.bounds.height * AirGroupReadOnlyBar.screenShare + 1)
        XCTAssertTrue(card.wordsAreCut)
        XCTAssertTrue(card.bounds.contains(card.gotItButton.convert(card.gotItButton.bounds, to: card)))
    }

    /// Right to left, as the app lays out Arabic: the card mirrors, Got it at its end, the left; its words are the
    /// language's, the name whole in them.
    func testTheCardMirrorsFromRightToLeft() throws {
        var english: String?
        for language in ["en", "ar"] {
            AppLanguage.set(language)
            XCTAssertEqual(AppLanguage.current, language, "\(language) is not offered in this build")
            let screen = try openGroup(community: true, marks: Marks())
            AppLanguage.applyDirection(to: window)
            settle(for: 0.3)
            window?.layoutIfNeeded()
            let card = try XCTUnwrap(screen.communityCard)
            XCTAssertFalse(card.isHidden)
            let rightToLeft = language == "ar"
            XCTAssertEqual(card.effectiveUserInterfaceLayoutDirection, rightToLeft ? .rightToLeft : .leftToRight)
            let button = card.gotItButton.convert(card.gotItButton.bounds, to: card)
            let words = try XCTUnwrap(card.wordsText)
            XCTAssertTrue(words.contains(NameDisplay.isolate(KhandaqCommunity.displayName)))
            if rightToLeft {
                XCTAssertLessThan(button.midX, card.bounds.midX, "Got it at the end of the card: its left")
                XCTAssertNotEqual(words, english)
            } else {
                XCTAssertGreaterThan(button.midX, card.bounds.midX, "Got it at the end of the card: its right")
                english = words
            }
            closeGroupScreen()
        }
    }

    /// KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 2): the section of the dossier, while we are in the Community.
    func testTheDossierSaysWhatTheCommunityIs() throws {
        _ = try dossier(community: true, left: false)
        let view = try XCTUnwrap(window?.rootViewController?.view)
        let words = try XCTUnwrap(descendant(of: view, identifier: "air.group.dossier.communityHint") as? UILabel)
        XCTAssertEqual(words.text, KhandaqCommunity.infoWords)
        XCTAssertTrue(labels(in: view).contains("What is this group?"))
        closeGroupScreen()
        _ = try dossier(community: false, left: false)
        XCTAssertNil(descendant(of: try XCTUnwrap(window?.rootViewController?.view), identifier: "air.group.dossier.communityHint"))
        closeGroupScreen()
        _ = try dossier(community: true, left: true)
        XCTAssertNil(descendant(of: try XCTUnwrap(window?.rootViewController?.view), identifier: "air.group.dossier.communityHint"))
    }

    /// The dossier of the group, in a window of the app's scene.
    private func dossier(community: Bool, left: Bool) throws -> AirGroupDossierController {
        let (chat, realmManager) = try group()
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        chat.groupChatIdHex = community ? KhandaqCommunity.chatIdHex : String(repeating: "0B", count: 32)
        chat.groupName = community ? "Khandaq Community" : "Book club"
        try realm.commitWriteTransaction()
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        if left {
            groups.leftChats.insert(chat.uniqueIdentifier)
        }
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let friends = OCTSubmanagerFriendsMock()
        kept += [groups, objects, chats, files, friends]
        let dossier = AirGroupDossierController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerGroups: groups,
                                                submanagerObjects: objects, submanagerChats: chats, submanagerFiles: files,
                                                submanagerFriends: friends)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: dossier)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        settle(for: 0.3)
        return dossier
    }

    private func descendant(of view: UIView, identifier: String) -> UIView? {
        if view.accessibilityIdentifier == identifier {
            return view
        }
        for subview in view.subviews {
            if let found = descendant(of: subview, identifier: identifier) {
                return found
            }
        }
        return nil
    }

    private func labels(in view: UIView) -> [String] {
        return [(view as? UILabel)?.text].compactMap { $0 } + view.subviews.flatMap { labels(in: $0) }
    }

    func testShotsOfTheCard() throws {
        let environment = ProcessInfo.processInfo.environment
        guard let path = environment["KQ_COMMUNITY_HINT_SHOTS"], !path.isEmpty else {
            throw XCTSkip("pictures for the eyes, only with TEST_RUNNER_KQ_COMMUNITY_HINT_SHOTS")
        }
        let folder = URL(fileURLWithPath: path)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        for language in ["en", "ru", "ar"] {
            AppLanguage.set(language)
            for style in [UIUserInterfaceStyle.light, .dark] {
                for seen in [false, true] {
                    let marks = Marks()
                    marks.communityHintSeen = seen
                    _ = try openGroup(community: true, marks: marks)
                    let name = "chat-\(language)-\(style == .dark ? "dark" : "light")\(seen ? "-after" : "").png"
                    try shoot(style, into: folder.appendingPathComponent(name))
                    closeGroupScreen()
                }
                _ = try dossier(community: true, left: false)
                try shoot(style, into: folder.appendingPathComponent("dossier-\(language)-\(style == .dark ? "dark" : "light").png"))
                closeGroupScreen()
            }
        }
    }

    /// The window as it is drawn, after the main loop ran, into `file`.
    private func shoot(_ style: UIUserInterfaceStyle, into file: URL) throws {
        let window = try XCTUnwrap(self.window)
        window.overrideUserInterfaceStyle = style
        AppLanguage.applyDirection(to: window)
        settle(for: 1.0)
        window.layoutIfNeeded()
        let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
            window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: file)
    }
}

/// KHANDAQ (14.12.2026, inbox #146): the chats of a person, with what their screen deleted, here and for everyone.
private final class CaptionDeleteChats: OCTSubmanagerChatsMock {
    private(set) var removedHere: [String] = []
    private(set) var deletedForBoth: [String] = []

    override func removeMessages(_ messages: [OCTMessageAbstract]!) {
        removedHere += (messages ?? []).compactMap { $0.uniqueIdentifier }
        super.removeMessages(messages)
    }

    override func deleteMessage(forBoth message: OCTMessageAbstract!) {
        if let id = message?.uniqueIdentifier {
            deletedForBoth.append(id)
        }
        super.deleteMessage(forBoth: message)
    }
}

/// A group whose retraction of a text of ours removes its row at once, as objcTox deleteGroupMessageForBoth does: the
/// row cannot be read after it (inbox #146).
private final class RetractingGroups: OCTSubmanagerGroupsMock {
    override func deleteGroupMessage(forBoth message: OCTMessageAbstract!, in chat: OCTChat!) {
        super.deleteGroupMessage(forBoth: message, in: chat)
        guard let realm = realm, let message = message, !message.isInvalidated else {
            return
        }
        realm.beginWriteTransaction()
        if let text = message.messageText {
            realm.delete(text)
        }
        realm.delete(message)
        try? realm.commitWriteTransaction()
    }
}

/**
 KHANDAQ (14.12.2026, inbox #146, docs/MESSAGE-MENU.md 2.2): Delete of a photo takes the caption drawn under it, from
 its menu and from Select, as an album takes its own: in a group (from this phone, the way its picture goes) and in a
 chat with a person (for me and for everyone). The caption stayed as a message of its own ("I deleted the message and
 the caption of that photo stayed", a tester, iOS 143034).
 */
final class CaptionDeleteTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var personScreen: ChatPrivateController?

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false, completion: nil)
        personScreen = nil
        closeGroupScreen()
        super.tearDown()
    }

    func testThePhotoOfAGroupGoesWithItsCaptionFromItsMenu() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager)
        let words = try storeWords("From the trip", of: amina, at: lastRead - 99, in: chat, realmManager)
        let after = try storeWords("Not a caption", of: amina, at: lastRead - 50, in: chat, realmManager)
        let groups = CaptionGroups()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        try assertCaption(words, of: photo, in: screen, "before")
        let table = try XCTUnwrap(screen.tableView)
        let display = try row(of: photo, in: screen).display
        let indexPath = IndexPath(row: display, section: 0)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatMovableDateCell)
        let menu = screen.groupContextActions(for: cell, message: photo, indexPath: indexPath)
        try XCTUnwrap(menu.first { $0.destructive }, "no Delete in the menu of the photo").handler()
        let sheet = try XCTUnwrap(window?.rootViewController?.presentedViewController as? UIAlertController, "Delete did not ask")
        try tap(String(localized: "delete_single_message"), on: sheet)
        XCTAssertEqual(Set(groups.deletedHere), [photo.uniqueIdentifier, words.uniqueIdentifier], "the caption stayed")
        XCTAssertFalse(groups.deletedHere.contains(after.uniqueIdentifier))
        XCTAssertEqual(groups.deletedForEveryone, [])
    }

    func testThePhotoOfAGroupGoesWithItsCaptionFromSelect() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager)
        let words = try storeWords("From the trip", of: amina, at: lastRead - 99, in: chat, realmManager)
        let groups = CaptionGroups()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        let table = try XCTUnwrap(screen.tableView)
        let indexPath = IndexPath(row: try row(of: photo, in: screen).display, section: 0)
        screen.toggleTableViewEditing(true, animated: false)
        table.selectRow(at: indexPath, animated: false, scrollPosition: .none)
        table.delegate?.tableView?(table, didSelectRowAt: indexPath)
        screen.editMessagesDeleteButtonPressed()
        XCTAssertEqual(Set(groups.deletedHere), [photo.uniqueIdentifier, words.uniqueIdentifier], "the caption stayed")
        XCTAssertEqual(groups.deletedForEveryone, [])
    }

    func testAPhotoOfOursToAPersonGoesWithItsCaptionForMeAndForEveryone() throws {
        let (screen, chats, photo, words) = try personChatWithAPhoto()
        // Read now: Delete for Everyone removes the rows, as objcTox deleteMessageForBoth does.
        let photoId = try XCTUnwrap(photo.uniqueIdentifier)
        let wordsId = try XCTUnwrap(words.uniqueIdentifier)
        let table = try logTable(of: screen)
        let cell = try photoCell(of: photo, in: screen, table: table)

        // From its menu, for me.
        screen.chatMovableDateCellDeletePressed(cell)
        let sheet = try XCTUnwrap(screen.presentedViewController as? UIAlertController, "Delete did not ask")
        try tap(String(localized: "delete_for_me"), on: sheet)
        sheet.dismiss(animated: false)
        settle(for: 0.3)
        XCTAssertEqual(Set(chats.removedHere), [photoId, wordsId], "the caption stayed")

        // From Select, for everyone.
        screen.chatMovableDateCellMorePressed(cell)
        settle(for: 0.2)
        screen.editMessagesDeleteButtonPressed(UIBarButtonItem())
        let asked = try XCTUnwrap(screen.presentedViewController as? UIAlertController, "Delete did not ask")
        try tap(String(localized: "delete_for_everyone"), on: asked)
        asked.dismiss(animated: false)
        XCTAssertEqual(chats.deletedForBoth.count, 2)
        XCTAssertEqual(Set(chats.deletedForBoth), [photoId, wordsId], "the caption stayed for everyone")
        XCTAssertTrue(photo.isInvalidated && words.isInvalidated, "a row stayed")
        settle(for: 0.2)
    }

    /// Our own text chosen with a photo of the group: the text is retracted for everyone and its row is gone at once,
    /// and the photo's caption still goes from this phone, without the row gone being read (an RLMException ends the
    /// app).
    func testOurTextRetractedWithAPhotoAndItsCaptionFromSelect() throws {
        let (chat, realmManager) = try group()
        let mine = try store("See you at six", at: lastRead - 120, in: chat, realmManager, messageId: 41)
        let photo = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager)
        let words = try storeWords("From the trip", of: amina, at: lastRead - 99, in: chat, realmManager)
        let mineId = try XCTUnwrap(mine.uniqueIdentifier)
        let photoId = try XCTUnwrap(photo.uniqueIdentifier)
        let wordsId = try XCTUnwrap(words.uniqueIdentifier)
        let groups = RetractingGroups()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        let table = try XCTUnwrap(screen.tableView)
        screen.toggleTableViewEditing(true, animated: false)
        for message in [mine, photo] {
            let indexPath = IndexPath(row: try row(of: message, in: screen).display, section: 0)
            table.selectRow(at: indexPath, animated: false, scrollPosition: .none)
            table.delegate?.tableView?(table, didSelectRowAt: indexPath)
        }
        XCTAssertNoThrow(screen.editMessagesDeleteButtonPressed(), "Delete read a row it had removed")
        XCTAssertEqual(groups.deletedForEveryone, [mineId])
        XCTAssertEqual(Set(groups.deletedHere), [photoId, wordsId], "the caption stayed")
        XCTAssertTrue(mine.isInvalidated)
    }

    // MARK: - A chat with a person

    /// A chat with Amina on a screen in a window: a photo of ours with "At the lake" under it, then a text of ours.
    private func personChatWithAPhoto() throws -> (ChatPrivateController, CaptionDeleteChats, OCTMessageAbstract,
                                                     OCTMessageAbstract) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("caption-delete-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))

        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "lake.jpg"
        file.internalFilePath = "Documents/caption-tests/lake.jpg"
        file.fileType = .ready
        let photo = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        photo.chatUniqueIdentifier = chat.uniqueIdentifier
        photo.dateInterval = lastRead - 100
        photo.sortTimestamp = photo.dateInterval
        photo.messageFile = file
        realmManager.add(photo)
        let caption = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        caption.text = "At the lake"
        caption.isDelivered = true
        caption.messageId = 41
        caption.msgv3HashHex = String(repeating: "5A", count: 32)
        let words = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        words.chatUniqueIdentifier = chat.uniqueIdentifier
        words.dateInterval = lastRead - 99
        words.sortTimestamp = words.dateInterval
        words.messageText = caption
        realmManager.add(words)
        let later = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        later.text = "See you there"
        later.isDelivered = true
        later.messageId = 42
        let after = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        after.chatUniqueIdentifier = chat.uniqueIdentifier
        after.dateInterval = lastRead - 50
        after.sortTimestamp = after.dateInterval
        after.messageText = later
        realmManager.add(after)

        let realm: RLMRealm = realmManager.realm
        let chats = CaptionDeleteChats(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        personScreen = screen
        settle(for: 0.4)
        return (screen, chats, photo, words)
    }

    private func photoCell(of photo: OCTMessageAbstract, in screen: ChatPrivateController,
                           table: UITableView) throws -> ChatMovableDateCell {
        let display = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier == photo.uniqueIdentifier
        }, "the chat has no photo")
        let entry = screen.messageEntry(atDisplayIndex: display)
        XCTAssertNotNil(screen.captionMessage(forFileAtStorageIndex: entry.storageIndex), "the photo has no caption")
        return try XCTUnwrap(screen.tableView(table, cellForRowAt: IndexPath(row: display, section: 0)) as? ChatMovableDateCell)
    }

    private func tap(_ title: String, on sheet: UIAlertController) throws {
        let action = try XCTUnwrap(sheet.actions.first { $0.title == title }, "no \(title)")
        let block = try XCTUnwrap(action.value(forKey: "handler") as AnyObject?, "\(title) does nothing")
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(action)
    }

    /// The log of a chat with a person: its table, found in its view (the screen's own property is not reachable here).
    private func logTable(of screen: UIViewController) throws -> UITableView {
        func tables(in view: UIView) -> [UITableView] {
            return [view as? UITableView].compactMap { $0 } + view.subviews.flatMap(tables)
        }
        return try XCTUnwrap(tables(in: screen.view).first, "the chat has no log")
    }
}

/**
 KHANDAQ (14.12.2026, inbox #168, docs/DESIGN-forward-multi.md 9): Forward of the Select bar leaves Select as it is
 while the chats are chosen: Cancel and a swipe down give the choice back, and only Send ends it. Select ended as the
 picker opened, and the choice was lost (a tester, iOS 143034). The picker needs the app's session, so a stand-in takes
 its place (presentsForwardPicker) and says Send went when the test says so.
 */
final class SelectForwardTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var personScreen: ChatPrivateController?

    override func tearDown() {
        personScreen = nil
        closeGroupScreen()
        super.tearDown()
    }

    func testAGroupKeepsSelectUntilSend() throws {
        let (chat, realmManager) = try group()
        try store("Bring the books", at: lastRead - 20, in: chat, realmManager, peer: 7, messageId: 41)
        try store("See you at six", at: lastRead - 10, in: chat, realmManager, messageId: 42)
        let screen = try open(chat, realmManager)
        settle(for: 0.4)
        let table = try XCTUnwrap(screen.tableView)
        // Select with one message chosen, as a tap on its row in Select chooses it: the group's Forward takes the rows
        // the table marks.
        screen.toggleTableViewEditing(true, animated: false)
        let indexPath = IndexPath(row: 1, section: 0)
        table.selectRow(at: indexPath, animated: false, scrollPosition: .none)
        table.delegate?.tableView?(table, didSelectRowAt: indexPath)
        var picked: [[MessageForwarder.Picked]] = []
        var sent: (() -> Void)?
        screen.presentsForwardPicker = { chosen, _, went in
            picked.append(chosen)
            sent = went
            return true
        }

        screen.editMessagesForwardButtonPressed()
        XCTAssertEqual(picked.count, 1)
        XCTAssertEqual(picked.first?.count, 1)
        XCTAssertTrue(table.isEditing, "Select ended as the picker opened")
        // Cancel: the same choice goes again.
        screen.editMessagesForwardButtonPressed()
        XCTAssertEqual(picked.count, 2)
        XCTAssertEqual(picked.last?.count, 1, "the choice was lost")
        XCTAssertTrue(table.isEditing)
        // Send went: Select ends.
        try XCTUnwrap(sent)()
        XCTAssertFalse(table.isEditing, "Select stayed after Send")
    }

    func testAPersonsChatKeepsSelectUntilSend() throws {
        let screen = try personChat(words: ["Salam", "The lesson is at nine"])
        let table = try logTable(of: screen)
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: IndexPath(row: 0, section: 0)) as? ChatMovableDateCell)
        screen.chatMovableDateCellMorePressed(cell)
        settle(for: 0.2)
        let before = screen.pickedMessageIds
        XCTAssertEqual(before.count, 1)
        var opened = 0
        var sent: (() -> Void)?
        screen.presentsForwardPicker = { _, _, went in
            opened += 1
            sent = went
            return true
        }

        screen.editMessagesForwardButtonPressed(UIBarButtonItem())
        XCTAssertEqual(opened, 1)
        XCTAssertTrue(table.isEditing, "Select ended as the picker opened")
        XCTAssertEqual(screen.pickedMessageIds, before, "the choice was lost")
        try XCTUnwrap(sent)()
        XCTAssertFalse(table.isEditing, "Select stayed after Send")
        XCTAssertEqual(screen.pickedMessageIds, [])

        // Files not here yet keep the picker shut: Select stays as it was.
        screen.chatMovableDateCellMorePressed(cell)
        settle(for: 0.2)
        screen.presentsForwardPicker = { _, _, _ in false }
        screen.editMessagesForwardButtonPressed(UIBarButtonItem())
        XCTAssertTrue(table.isEditing)
    }

    /// KHANDAQ (16.12.2026): the buttons of the Select bar are named in our words, in a chat with a person as in a
    /// group: Forward of a person's chat was its glyph alone, which VoiceOver could not read and a walk could not find.
    func testTheSelectBarNamesItsButtons() throws {
        let person = try personChat(words: ["Salam"])
        let personAction = #selector(ChatPrivateController.editMessagesForwardButtonPressed(_:))
        let personBar = try XCTUnwrap(toolbars(in: person.view).first { bar in
            bar.items?.contains { $0.action == personAction } ?? false
        }, "a person's chat has no Select bar")
        let personForward = try XCTUnwrap(personBar.items?.first { $0.action == personAction },
                                          "no Forward on a person's Select bar")
        XCTAssertEqual(personForward.accessibilityLabel, String(localized: "chat_forward_action"))
        XCTAssertEqual(personForward.accessibilityIdentifier, "chat.select.forward")

        let (chat, realmManager) = try group()
        let group = try open(chat, realmManager)
        settle(for: 0.2)
        let groupAction = #selector(ChatGroupController.editMessagesForwardButtonPressed)
        let groupBar = try XCTUnwrap(toolbars(in: group.view).first { bar in
            bar.items?.contains { $0.action == groupAction } ?? false
        }, "a group has no Select bar")
        let groupForward = try XCTUnwrap(groupBar.items?.first { $0.action == groupAction },
                                         "no Forward on a group's Select bar")
        XCTAssertEqual(groupForward.accessibilityLabel, String(localized: "chat_forward_action"))

        for item in (personBar.items ?? []) + (groupBar.items ?? []) where item.action != nil {
            XCTAssertFalse((item.accessibilityLabel ?? item.title ?? "").isEmpty,
                           "a button of the Select bar has no name")
        }
    }

    /// KHANDAQ (redesign v2, C03 Select, client only; Android's bar): the bar of a person's chat counts the messages
    /// picked between Forward and Copy at its start and Delete at its end, in the words of the list's Select, with the
    /// glyphs of the message menu and Delete in danger, on the surface with no rule over it, as the composer it covers
    /// since task 42 (it had a hairline as the composer did). Its buttons wait for a message, and taking back the last
    /// one picked ends Select, as in the list (CNT-07) and on Android.
    func testTheSelectBarCountsThePickedAndTheLastTakenBackEndsSelect() throws {
        let screen = try personChat(words: ["Salam", "The lesson is at nine"])
        let table = try logTable(of: screen)
        let bar = try XCTUnwrap(screen.editMessagesToolbar)
        let items = bar.items ?? []
        XCTAssertEqual(items.count, 7)
        XCTAssertTrue(items.first === bar.forwardItem && items.last === bar.deleteItem, "Forward and Delete are not at the ends")
        XCTAssertTrue(items.dropFirst().first === bar.copyItem && bar.copyItem.customView === bar.copyButton, "no Copy after Forward")
        XCTAssertTrue(items.dropFirst(3).first?.customView === bar.countLabel, "the count is not between them")
        XCTAssertEqual(bar.forwardItem.tintColor, KQColor.ink)
        XCTAssertEqual(bar.copyButton.tintColor, KQColor.ink)
        XCTAssertEqual(bar.copyButton.actions(forTarget: screen, forControlEvent: .touchUpInside),
                       [NSStringFromSelector(#selector(ChatPrivateController.editMessagesCopyButtonPressed))])
        XCTAssertEqual(bar.copyButton.accessibilityLabel, String(localized: "group_messages_copy_action"))
        XCTAssertEqual(bar.copyButton.accessibilityIdentifier, "chat.select.copy")
        XCTAssertEqual(bar.deleteItem.tintColor, KQColor.danger)
        XCTAssertEqual(bar.deleteItem.accessibilityIdentifier, "chat.select.delete")
        XCTAssertEqual(bar.forwardItem.image?.size, CGSize(width: KQSize.icon, height: KQSize.icon))
        XCTAssertEqual(bar.standardAppearance.backgroundColor?.resolvedColor(with: bar.traitCollection),
                       KQColor.surface.resolvedColor(with: bar.traitCollection))
        XCTAssertFalse(bar.subviews.contains { $0.accessibilityIdentifier == AirKit.rowHairlineIdentifier },
                       "a hairline over the bar, where the composer it covers has none")
        XCTAssertNil(bar.standardAppearance.shadowColor, "the system's rule over the bar")
        XCTAssertEqual(table.tintColor, KQColor.switchOn, "the check of a row in Select is not on the switch's colour")
        // Its own ground, which iOS 27's glass does not take away.
        let ground = try XCTUnwrap(bar.subviews.first { $0.accessibilityIdentifier == ChatSelectBar.groundIdentifier })
        XCTAssertEqual(ground.backgroundColor, KQColor.surface)
        bar.layoutIfNeeded()
        XCTAssertEqual(ground.frame, bar.bounds)

        let cells = (0..<table.numberOfRows(inSection: 0)).compactMap {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) as? ChatMovableDateCell
        }
        XCTAssertEqual(cells.count, 2)
        screen.chatMovableDateCellMorePressed(cells[0])
        settle(for: 0.2)
        XCTAssertFalse(bar.isHidden)
        XCTAssertEqual(bar.countLabel.text, String(localized: "air_selected_format", 1))
        XCTAssertTrue(bar.forwardItem.isEnabled && bar.copyButton.isEnabled && bar.deleteItem.isEnabled)

        let other = IndexPath(row: 1, section: 0)
        table.selectRow(at: other, animated: false, scrollPosition: .none)
        table.delegate?.tableView?(table, didSelectRowAt: other)
        XCTAssertEqual(bar.countLabel.text, String(localized: "air_selected_format", 2))
        table.layoutIfNeeded()
        let picked = try XCTUnwrap(table.cellForRow(at: other))
        XCTAssertEqual(alpha(of: picked, at: CGPoint(x: picked.bounds.maxX - 2, y: picked.bounds.midY)), 0,
                       "the row of a message picked has a ground of its own")
        table.deselectRow(at: other, animated: false)
        table.delegate?.tableView?(table, didDeselectRowAt: other)
        XCTAssertEqual(bar.countLabel.text, String(localized: "air_selected_format", 1))
        XCTAssertTrue(table.isEditing, "taking back one message of two ended Select")

        let first = IndexPath(row: 0, section: 0)
        table.deselectRow(at: first, animated: false)
        table.delegate?.tableView?(table, didDeselectRowAt: first)
        settle(for: 0.2)
        XCTAssertFalse(table.isEditing, "taking back the last message picked did not end Select")
        XCTAssertTrue(bar.isHidden)
        XCTAssertNil(bar.countLabel.text)
        XCTAssertFalse(bar.forwardItem.isEnabled || bar.copyButton.isEnabled || bar.deleteItem.isEnabled,
                       "a button waits for nothing")
    }

    /// KHANDAQ (redesign v2, C06-group Select, client only; Android's bar in a group): a group's bar is a person's:
    /// Copy after Forward; a blank twin of Copy before Delete, a plain view that VoiceOver passes by, keeps the count in
    /// the middle; the check of a row stands on the switch's colour. Forward, Copy and Delete wait for a message, and
    /// taking back the last one picked ends Select.
    func testAGroupsSelectBarIsAPersonsAndTheLastTakenBackEndsSelect() throws {
        let (chat, realmManager) = try group()
        try store("Bring the books", at: lastRead - 20, in: chat, realmManager, peer: 7, messageId: 41)
        try store("See you at six", at: lastRead - 10, in: chat, realmManager, messageId: 42)
        let screen = try open(chat, realmManager)
        settle(for: 0.4)
        let table = try XCTUnwrap(screen.tableView)
        let bar = try XCTUnwrap(screen.editMessagesToolbar)
        let copy = bar.copyButton
        let copyItem = bar.copyItem
        let balance = try XCTUnwrap(bar.balanceItem.customView)
        let items = bar.items ?? []
        XCTAssertEqual(items.count, 7)
        XCTAssertTrue(items.first === bar.forwardItem && items.dropFirst().first === copyItem,
                      "Forward and Copy do not lead")
        XCTAssertTrue(items.last === bar.deleteItem && items.dropLast().last === bar.balanceItem,
                      "Delete does not end the bar")
        XCTAssertTrue(copyItem.customView === copy)
        XCTAssertTrue(items.dropFirst(3).first?.customView === bar.countLabel, "the count is not in the middle")
        XCTAssertEqual(copy.tintColor, KQColor.ink)
        XCTAssertEqual(copy.image(for: .normal)?.size, CGSize(width: KQSize.icon, height: KQSize.icon))
        XCTAssertEqual(copy.actions(forTarget: screen, forControlEvent: .touchUpInside),
                       [NSStringFromSelector(#selector(ChatGroupController.editMessagesCopyButtonPressed))])
        XCTAssertEqual(copy.accessibilityLabel, String(localized: "group_messages_copy_action"))
        XCTAssertEqual(copy.accessibilityIdentifier, "group.select.copy")
        XCTAssertEqual(bar.forwardItem.accessibilityIdentifier, "group.select.forward")
        XCTAssertEqual(bar.deleteItem.tintColor, KQColor.danger)
        bar.layoutIfNeeded()
        XCTAssertEqual(balance.bounds.size, copy.bounds.size, "the blank is not as wide as Copy")
        XCTAssertFalse(balance is UIControl)
        XCTAssertFalse(balance.isAccessibilityElement)
        XCTAssertFalse(balance.isUserInteractionEnabled)
        XCTAssertEqual(table.tintColor, KQColor.switchOn, "the check of a row in Select is not on the switch's colour")

        let titled = {
            screen.navigationItem.leftBarButtonItems?.contains { $0.customView is ChatPrivateTitleView } ?? false
        }
        XCTAssertTrue(titled())
        screen.toggleTableViewEditing(true, animated: false)
        XCTAssertFalse(bar.isHidden)
        XCTAssertNil(bar.countLabel.text)
        // The title gives way to the stack's back item, Cancel stands alone at the end (iOS 27 had no room for both).
        XCTAssertEqual(screen.navigationItem.leftBarButtonItems?.count ?? 0, 0)
        XCTAssertFalse(screen.navigationItem.drawsOwnBack)
        XCTAssertEqual(screen.navigationItem.rightBarButtonItems?.map { $0.title }, [String(localized: "alert_cancel")])
        XCTAssertFalse(copy.isEnabled || bar.forwardItem.isEnabled || bar.deleteItem.isEnabled,
                       "a button waits for nothing")
        let rows = (0..<table.numberOfRows(inSection: 0)).map { IndexPath(row: $0, section: 0) }
        XCTAssertEqual(rows.count, 2)
        for row in rows {
            table.selectRow(at: row, animated: false, scrollPosition: .none)
            table.delegate?.tableView?(table, didSelectRowAt: row)
        }
        XCTAssertEqual(bar.countLabel.text, String(localized: "air_selected_format", 2))
        XCTAssertTrue(copy.isEnabled && bar.forwardItem.isEnabled && bar.deleteItem.isEnabled)
        table.layoutIfNeeded()
        for row in rows {
            let cell = try XCTUnwrap(table.cellForRow(at: row))
            XCTAssertEqual(alpha(of: cell, at: CGPoint(x: cell.bounds.maxX - 2, y: cell.bounds.midY)), 0,
                           "the row of a message picked has a ground of its own")
        }

        table.deselectRow(at: rows[1], animated: false)
        table.delegate?.tableView?(table, didDeselectRowAt: rows[1])
        XCTAssertEqual(bar.countLabel.text, String(localized: "air_selected_format", 1))
        XCTAssertTrue(table.isEditing, "taking back one message of two ended Select")
        table.deselectRow(at: rows[0], animated: false)
        table.delegate?.tableView?(table, didDeselectRowAt: rows[0])
        settle(for: 0.2)
        XCTAssertFalse(table.isEditing, "taking back the last message picked did not end Select")
        XCTAssertTrue(bar.isHidden)
        XCTAssertNil(bar.countLabel.text)
        XCTAssertTrue(titled(), "the title did not come back after Select")
        XCTAssertTrue(screen.navigationItem.drawsOwnBack)
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): a message picked in Select that
    /// goes at its end leaves the choice; Select stays with the rest. The end of a message not picked changes nothing.
    func testTheChoiceLetsAMessageThatGoesAtItsEndGo() throws {
        let screen = try personChat(words: ["Salam", "The lesson is at nine"])
        let table = try logTable(of: screen)
        let cells = (0..<table.numberOfRows(inSection: 0)).compactMap {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) as? ChatMovableDateCell
        }
        XCTAssertEqual(cells.count, 2)
        screen.chatMovableDateCellMorePressed(cells[0])
        settle(for: 0.2)
        screen.pickMessage(drawnBy: cells[1], in: table)
        let picked = screen.pickedMessageIds
        XCTAssertEqual(picked.count, 2)

        NotificationCenter.default.post(name: .octAutoDeleteDidRemoveMessages, object: nil,
                                        userInfo: [kOCTAutoDeleteRemovedIdentifiersKey: ["another row"]])
        settle(for: 0.1)
        XCTAssertEqual(screen.pickedMessageIds, picked, "the end of another message changed the choice")

        NotificationCenter.default.post(name: .octAutoDeleteDidRemoveMessages, object: nil,
                                        userInfo: [kOCTAutoDeleteRemovedIdentifiersKey: [picked[0]]])
        settle(for: 0.1)
        XCTAssertEqual(screen.pickedMessageIds, [picked[1]])
        XCTAssertTrue(table.isEditing, "Select ended with a message of the choice")
    }

    /// The same in a group: the message of the choice that goes at its end leaves it, Select stays with the rest.
    func testAGroupsChoiceLetsAMessageThatGoesAtItsEndGo() throws {
        let (chat, realmManager) = try group()
        try store("Bring the books", at: lastRead - 20, in: chat, realmManager, peer: 7, messageId: 41)
        try store("See you at six", at: lastRead - 10, in: chat, realmManager, messageId: 42)
        let screen = try open(chat, realmManager)
        settle(for: 0.4)
        let table = try XCTUnwrap(screen.tableView)
        screen.toggleTableViewEditing(true, animated: false)
        for row in 0..<table.numberOfRows(inSection: 0) {
            let indexPath = IndexPath(row: row, section: 0)
            table.selectRow(at: indexPath, animated: false, scrollPosition: .none)
            table.delegate?.tableView?(table, didSelectRowAt: indexPath)
        }
        let picked = screen.pickedMessageIds
        XCTAssertEqual(picked.count, 2)

        NotificationCenter.default.post(name: .octAutoDeleteDidRemoveMessages, object: nil,
                                        userInfo: [kOCTAutoDeleteRemovedIdentifiersKey: [picked[0]]])
        settle(for: 0.1)
        XCTAssertEqual(screen.pickedMessageIds, [picked[1]])
        XCTAssertTrue(table.isEditing, "Select ended with a message of the choice")
    }

    /// The log of a chat with a person: its table, found in its view (the screen's own property is not reachable here).
    private func logTable(of screen: UIViewController) throws -> UITableView {
        func tables(in view: UIView) -> [UITableView] {
            return [view as? UITableView].compactMap { $0 } + view.subviews.flatMap(tables)
        }
        return try XCTUnwrap(tables(in: screen.view).first, "the chat has no log")
    }

    /// How opaque `view` is drawn at `point`: 0 where neither it nor its parts paint.
    private func alpha(of view: UIView, at point: CGPoint) -> UInt8 {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = false
        let image = UIGraphicsImageRenderer(bounds: view.bounds, format: format).image { context in
            view.layer.render(in: context.cgContext)
        }
        guard let picture = image.cgImage else {
            return 0
        }
        var bytes = [UInt8](repeating: 0, count: 4)
        let space = CGColorSpace(name: CGColorSpace.sRGB)!
        let context = CGContext(data: &bytes, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: space,
                                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        let height = CGFloat(picture.height)
        context.draw(picture, in: CGRect(x: -point.x, y: -(height - 1 - point.y), width: CGFloat(picture.width),
                                         height: height))
        return bytes[3]
    }

    /// The toolbars in the view of a chat, its Select bar among them (the screen's own property is not reachable here).
    private func toolbars(in view: UIView) -> [UIToolbar] {
        return [view as? UIToolbar].compactMap { $0 } + view.subviews.flatMap { toolbars(in: $0) }
    }

    /// A chat with Amina on a screen in a window, with texts of ours, the oldest first.
    private func personChat(words: [String]) throws -> ChatPrivateController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("select-forward-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        for (index, said) in words.enumerated() {
            let text = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = said
            text.isDelivered = true
            text.messageId = OCTToxMessageId(40 + index)
            let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = lastRead - 100 + TimeInterval(index * 10)
            message.sortTimestamp = message.dateInterval
            message.messageText = text
            realmManager.add(message)
        }
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        personScreen = screen
        settle(for: 0.4)
        return screen
    }
}

/**
 KHANDAQ (redesign v2, C03 Select; 21.12.2026): Copy of the Select bar in a chat with a person, which had none, and in a
 group: the words of the messages picked, each on lines of its own, the oldest first whatever order they were picked in,
 as on Android. A reply gives its own words; a photo and an album their caption; a file without one what it is; a call
 gives nothing, and a choice with no words at all leaves the clipboard as it was.
 */
final class SelectCopyTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var pasteboard: UIPasteboard!

    override func setUpWithError() throws {
        try super.setUpWithError()
        pasteboard = try XCTUnwrap(UIPasteboard(name: UIPasteboard.Name("khandaq.tests.select-copy.\(UUID().uuidString)"),
                                                create: true))
        pasteboard.string = "what was here"
    }

    override func tearDown() {
        if let pasteboard = pasteboard {
            UIPasteboard.remove(withName: pasteboard.name)
        }
        pasteboard = nil
        closeGroupScreen()
        super.tearDown()
    }

    func testAPersonsChatCopiesTheWordsOfThePickedTheOldestFirst() throws {
        let world = try person()
        let salam = try add(words("Salam"), at: 0, theirs: true, in: world)
        var quote = MessageReplyHelper.ReplyMeta()
        quote.senderName = "Amina"
        quote.previewText = "Salam"
        let reply = try add(words(MessageReplyHelper.encode(quote, bodyText: "At nine")), at: 20, in: world)
        let photo = try add(file("photo.jpg"), at: 40, theirs: true, in: world)
        _ = try add(words("The gate"), at: 41, theirs: true, in: world)
        let voice = try add(file("voice_1A2B3C4D.file.m4a"), at: 60, in: world)
        let captioned = try album("The garden", at: 80, in: world)
        let plain = try album(nil, at: 100, in: world)
        let call = try add(self.call(), at: 120, theirs: true, in: world)
        let screen = try open(world)

        try pick([plain, photo, call, salam, captioned, voice, reply], in: screen)
        XCTAssertEqual(screen.pickedMessageIds.count, 7)
        screen.editMessagesCopyButtonPressed()
        XCTAssertEqual(pasteboard.string?.components(separatedBy: "\n"),
                       ["Salam", "At nine", "The gate", MessageReplyHelper.previewText(for: voice) ?? "", "The garden",
                        MediaAlbum.title(count: 2, videos: 0)])
        XCTAssertFalse(try table(of: screen).isEditing, "Select stayed after Copy")
        XCTAssertEqual(screen.pickedMessageIds, [])
    }

    func testAChoiceWithoutWordsLeavesTheClipboard() throws {
        let world = try person()
        let call = try add(self.call(), at: 0, theirs: true, in: world)
        let screen = try open(world)
        screen.editMessagesCopyButtonPressed()
        XCTAssertEqual(pasteboard.string, "what was here", "nothing picked")
        try pick([call], in: screen)
        screen.editMessagesCopyButtonPressed()
        XCTAssertEqual(pasteboard.string, "what was here")
        XCTAssertFalse(try table(of: screen).isEditing, "Select stayed after Copy")
    }

    /// It took them in the order they were picked, and of a photo the word "Photo" whatever its caption. A mention is
    /// copied as the message shows it, without the block that names the member's key.
    func testAGroupCopiesTheWordsOfThePickedTheOldestFirst() throws {
        let (chat, realmManager) = try group()
        let named = GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: amina, handle: "Amina")])
        let books = try store(named + "Bring the books, @Amina", at: lastRead - 60, in: chat, realmManager, peer: 8,
                              messageId: 41)
        let photo = try storePicture(of: amina, at: lastRead - 40, in: chat, realmManager)
        try storeWords("The gate", of: amina, at: lastRead - 39, in: chat, realmManager)
        let bare = try storePicture(of: bilal, at: lastRead - 20, in: chat, realmManager, peer: 8)
        let six = try store("See you at six", at: lastRead - 10, in: chat, realmManager, messageId: 42)
        let screen = try open(chat, realmManager)
        settle(for: 0.4)
        screen.menuPasteboard = pasteboard

        try pick([six, photo, books, bare], in: screen)
        screen.editMessagesCopyButtonPressed()
        XCTAssertEqual(pasteboard.string?.components(separatedBy: "\n"),
                       ["Bring the books, @Amina", "The gate", MessageReplyHelper.previewText(for: bare) ?? "",
                        "See you at six"])
        XCTAssertFalse(pasteboard.string?.contains(GroupMentionHelper.mentionBlockPrefix) ?? true,
                       "the block of a mention was copied")
        XCTAssertFalse(try table(of: screen).isEditing)
    }

    // MARK: - Helpers

    private struct World {
        let realmManager: OCTRealmManager
        let friend: OCTFriend
        let chat: OCTChat
    }

    private func person() throws -> World {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("select-copy-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManager = try XCTUnwrap(appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        kept.append(realmManager)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        return World(realmManager: realmManager, friend: friend,
                     chat: try XCTUnwrap(realmManager.getOrCreateChat(with: friend)))
    }

    private func words(_ text: String, id: String? = nil) throws -> OCTMessageText {
        let words = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        words.text = text
        words.isDelivered = true
        words.msgv3HashHex = id
        return words
    }

    private func file(_ name: String, id: String? = nil) throws -> OCTMessageFile {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.internalFilePath = "Documents/select-copy/" + name
        file.fileType = .ready
        file.fileIdHex = id
        return file
    }

    private func call() throws -> OCTMessageCall {
        let call = try appClass("OCTMessageCall", as: OCTMessageCall.Type.self).init()
        call.callEvent = .answered
        call.callDuration = 60
        return call
    }

    /// `body`, `second` seconds into the chat, of ours or of Amina's. The body is of the classes `appClass` gives, the
    /// app's or the test bundle's copy of objcTox, whichever the runtime names: its field goes by those classes.
    /// `body is OCTMessageText` asks the bundle's copy alone, so a text of the app's went in as a call and the host of the
    /// tests stopped on Realm's assertion of the class (the full run of 143051).
    private func add(_ body: NSObject, at second: TimeInterval, theirs: Bool = false, in world: World) throws -> OCTMessageAbstract {
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = world.chat.uniqueIdentifier
        message.senderUniqueIdentifier = theirs ? world.friend.uniqueIdentifier : nil
        message.dateInterval = lastRead - 600 + second
        message.sortTimestamp = message.dateInterval
        let text: AnyClass = try appClass("OCTMessageText", as: AnyClass.self)
        let file: AnyClass = try appClass("OCTMessageFile", as: AnyClass.self)
        let call: AnyClass = try appClass("OCTMessageCall", as: AnyClass.self)
        let field = try XCTUnwrap(body.isKind(of: text) ? "messageText" : body.isKind(of: file) ? "messageFile"
                                  : body.isKind(of: call) ? "messageCall" : nil, "\(type(of: body)) is no body of a message")
        message.setValue(body, forKey: field)
        world.realmManager.add(message)
        return message
    }

    /// Two photos of one album of ours, with its caption or without; the item its entry stands at.
    private func album(_ caption: String?, at second: TimeInterval, in world: World) throws -> OCTMessageAbstract {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: caption != nil))
        let items = try plan.itemIds.enumerated().map { index, id in
            try add(file("photo_\(index).jpg", id: id), at: second + TimeInterval(index), in: world)
        }
        if let caption = caption {
            _ = try add(words(caption, id: plan.captionId), at: second + 2, in: world)
        }
        return items[0]
    }

    private func open(_ world: World) throws -> ChatPrivateController {
        let realm: RLMRealm = world.realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: world.chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        settle(for: 0.6)
        screen.menuPasteboard = pasteboard
        return screen
    }

    private func table(of screen: UIViewController) throws -> UITableView {
        func tables(in view: UIView) -> [UITableView] {
            return [view as? UITableView].compactMap { $0 } + view.subviews.flatMap(tables)
        }
        return try XCTUnwrap(tables(in: screen.view).first, "the chat has no log")
    }

    /// Select with the rows of `messages` marked in this order: a person's chat goes into it by Select in the menu of the
    /// first, the rest are taps.
    private func pick(_ messages: [OCTMessageAbstract], in screen: PortraitChatController & ChatSearchStepperHost) throws {
        let table = try self.table(of: screen)
        (screen as? ChatGroupController)?.toggleTableViewEditing(true, animated: false)
        table.layoutIfNeeded()
        for message in messages {
            let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
                screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier == message.uniqueIdentifier
            }, "the chat has no such entry")
            let indexPath = IndexPath(row: row, section: 0)
            if table.cellForRow(at: indexPath) == nil {
                table.scrollToRow(at: indexPath, at: .middle, animated: false)
                table.layoutIfNeeded()
            }
            if let person = screen as? ChatPrivateController, !table.isEditing {
                person.chatMovableDateCellMorePressed(try XCTUnwrap(table.cellForRow(at: indexPath) as? ChatMovableDateCell))
                settle(for: 0.2)
                continue
            }
            table.selectRow(at: indexPath, animated: false, scrollPosition: .none)
            table.delegate?.tableView?(table, didSelectRowAt: indexPath)
        }
    }
}

/**
 KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a forwarded file says whom it came from, as a
 forwarded text does, from its line: a text right after it in a group, a text tied to it by its tag to a person wherever
 it stands, a note right after its copy in Saved Messages. The line has no row of its own: its file draws it, "Forwarded
 from" and the name over itself, the words of a photo's or a video's line under it as its caption, on the side of whom
 sent it, ours too; a file kept in Saved Messages stands at the side of whom its line names. Delete and Forward take the
 line with its file, and a quote of the line leads to its file.
 */
final class ForwardLineScreenTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    private var personScreen: ChatPrivateController?

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false, completion: nil)
        personScreen = nil
        closeGroupScreen()
        super.tearDown()
    }

    // MARK: - A group

    func testAForwardedPhotoOfAGroupSaysWhomItCameFromAndGoesWithItsLine() throws {
        let (chat, realmManager) = try group()
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let fileTag = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
        let photo = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager, id: fileTag)
        // Another member's text between them: the line is the first text of the photo's author after it.
        let between = try storeWords("Hello", of: bilal, at: lastRead - 99.8, in: chat, realmManager, peer: 8)
        let line = try storeWords("\u{21AA} Forwarded from Bilal\nThe sea", of: amina, at: lastRead - 99.6, in: chat, realmManager)
        let after = try storeWords("Salam", of: amina, at: lastRead - 99.3, in: chat, realmManager)
        let voiceForward = try XCTUnwrap(ForwardLine.newForwardId())
        let voice = try storePicture(of: amina, at: lastRead - 80, in: chat, realmManager,
                                     id: try XCTUnwrap(ForwardLine.tagHex(forwardId: voiceForward, index: ForwardLine.fileIndex)))
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        voice.messageFile?.fileName = "voice_1A2B3C4D.file.m4a"
        try realm.commitWriteTransaction()
        let voiceLine = try storeWords("\u{21AA} Forwarded from Bilal", of: amina, at: lastRead - 79.7, in: chat, realmManager)
        let groups = CaptionGroups()
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)

        let table = try XCTUnwrap(screen.tableView)
        let (lineDisplay, lineStorage) = try row(of: line, in: screen)
        let (photoDisplay, photoStorage) = try row(of: photo, in: screen)
        XCTAssertTrue(screen.isMergedCaptionRow(storageIndex: lineStorage), "the line has a row of its own")
        XCTAssertEqual(screen.tableView(table, heightForRowAt: IndexPath(row: lineDisplay, section: 0)), 0)
        XCTAssertEqual(screen.captionMessage(forFileAtStorageIndex: photoStorage)?.uniqueIdentifier, line.uniqueIdentifier)
        XCTAssertEqual(screen.copiedContent(of: photo, storageIndex: photoStorage), .text("The sea"))
        let shown = try shownWords(of: photo, in: screen)
        XCTAssertTrue(shown.contains(forwardedFrom("Bilal")), "the photo does not say whom it came from: \(shown)")
        XCTAssertTrue(shown.contains { $0.contains("The sea") }, "the words of the line are not under the photo: \(shown)")
        XCTAssertFalse(shown.contains { $0.contains("\u{21AA}") }, "the mark of the wire is drawn: \(shown)")
        for words in [between, after] {
            XCTAssertFalse(screen.isMergedCaptionRow(storageIndex: try row(of: words, in: screen).storage),
                           "\(words.messageText?.text ?? "") is taken too")
        }
        XCTAssertEqual(screen.replyTargetRow(forStorageIndex: lineStorage), photoDisplay, "a quote of the line leads elsewhere")
        XCTAssertEqual(ReplyTargetMatcher.pictureRow(photo, authors: .group(ownTail: nil), captionOf: { screen.captionShown(under: $0) }).words,
                       "The sea", "a quote names the photo by more than the words of its line")
        // A voice note shows no words: its line, the header alone, is no caption, and still goes with it.
        let voiceStorage = try row(of: voice, in: screen).storage
        XCTAssertTrue(screen.isMergedCaptionRow(storageIndex: try row(of: voiceLine, in: screen).storage))
        XCTAssertNil(screen.captionMessage(forFileAtStorageIndex: voiceStorage))
        XCTAssertTrue(try shownWords(of: voice, in: screen).contains(forwardedFrom("Bilal")))
        XCTAssertEqual(screen.captionDeleted(with: (message: voice, storageIndex: voiceStorage))?.uniqueIdentifier,
                       voiceLine.uniqueIdentifier, "the line of the voice note stays after it")

        let picked = screen.pickedForForward(at: [IndexPath(row: photoDisplay, section: 0)])
        guard picked.count == 1, case .lined(let file, let taken) = picked[0] else {
            return XCTFail("Forward does not take the photo with its line: \(picked)")
        }
        XCTAssertEqual(file.uniqueIdentifier, photo.uniqueIdentifier)
        XCTAssertEqual(taken.uniqueIdentifier, line.uniqueIdentifier)
        XCTAssertNil(screen.pictureCaption(of: photo), "the line goes as a caption too")

        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: IndexPath(row: photoDisplay, section: 0)) as? ChatMovableDateCell)
        screen.chatMovableDateCellDeletePressed(cell)
        XCTAssertEqual(Set(groups.deletedHere), [photo.uniqueIdentifier, line.uniqueIdentifier], "the line stayed")
    }

    /// A text of another member, one more than 5 s after the file, and one with no header are no line: each stands as a
    /// message of its own, and the file says nothing of whom it came from. A file that says a line follows takes no
    /// other caption either.
    func testInAGroupOnlyTheFirstTextOfItsAuthorWithin5sIsTheLine() throws {
        let (chat, realmManager) = try group()
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let fileTag = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
        let photo = try storePicture(of: amina, at: lastRead - 100, in: chat, realmManager, id: fileTag)
        let plain = try storeWords("From the trip", of: amina, at: lastRead - 99.5, in: chat, realmManager)
        let other = try storeWords("\u{21AA} Forwarded from Omar", of: bilal, at: lastRead - 99.2, in: chat, realmManager, peer: 8)
        let late = try storeWords("\u{21AA} Forwarded from Omar", of: amina, at: lastRead - 94.9, in: chat, realmManager)
        let screen = try open(chat, realmManager, groups: CaptionGroups())
        settle(for: 0.4)

        for words in [other, plain, late] {
            XCTAssertFalse(screen.isMergedCaptionRow(storageIndex: try row(of: words, in: screen).storage),
                           "\(words.messageText?.text ?? "") is taken as the line")
        }
        XCTAssertNil(screen.captionMessage(forFileAtStorageIndex: try row(of: photo, in: screen).storage))
        XCTAssertFalse(try shownWords(of: photo, in: screen).contains(forwardedFrom("Omar")))
    }

    /// An album says it was forwarded in its tags (flags bit 1): its caption is its line, "Forwarded from" and the name
    /// over its grid, the words under it; its caption's words, which a quote and Copy caption take, are those alone.
    func testAForwardedAlbumDrawsItsLineOverItsGrid() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        for (index, id) in plan.itemIds.enumerated() {
            let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "photo_\(index).jpg"
            file.groupMsgIdHashHex = ForwardLine.forwardedAlbum(id)
            file.fileType = .loading
            let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = lastRead - 20 + TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            message.groupSenderPeerId = 7
            message.messageFile = file
            realmManager.add(message)
        }
        try store("\u{21AA} Forwarded from Bilal\nThe garden", at: lastRead - 18, in: chat, realmManager, peer: 7, messageId: 41)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) is ChatAlbumCell
        }, "the feed has no album")
        let album = try XCTUnwrap(screen.albumLog.album(anchoredAt: screen.messageEntry(atDisplayIndex: row).message))
        XCTAssertTrue(album.isForwarded)
        XCTAssertEqual(album.captionText, "The garden")
        XCTAssertEqual(MediaAlbumActions.quote(of: album), "The garden")
        let cell = try XCTUnwrap(screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0)))
        func words(_ view: UIView) -> [String] {
            return [(view as? UILabel)?.text, (view as? UITextView)?.text].compactMap { $0 } + view.subviews.flatMap(words)
        }
        let shown = words(cell)
        XCTAssertTrue(shown.contains(forwardedFrom("Bilal")), "the album does not say whom it came from: \(shown)")
        XCTAssertTrue(shown.contains { $0.contains("The garden") }, "\(shown)")
        XCTAssertFalse(shown.contains { $0.contains("\u{21AA}") }, "the mark of the wire is drawn: \(shown)")
    }

    // MARK: - A person

    /// To a person the line is tied by its tag wherever it stands: a voice note whose line came a minute before it, and
    /// a photo whose line came after another text; ours says it as theirs does.
    func testAPersonsForwardedFilesFindTheirLinesByTheirTags() throws {
        let voiceForward = try XCTUnwrap(ForwardLine.newForwardId())
        let photoForward = try XCTUnwrap(ForwardLine.newForwardId())
        let ourForward = try XCTUnwrap(ForwardLine.newForwardId())
        let (screen, rows) = try conversation(savedMessages: false, [
            .text("\u{21AA} Forwarded from Bilal", ours: false, id: tag(voiceForward, ForwardLine.lineIndex)),
            .text("Salam", ours: false, id: nil),
            .file("voice_1A2B3C4D.file.m4a", ours: false, id: tag(voiceForward, ForwardLine.fileIndex)),
            .file("sea.jpg", ours: false, id: tag(photoForward, ForwardLine.fileIndex)),
            .text("Wa alaykum salam", ours: false, id: nil),
            .text("\u{21AA} Forwarded from Bilal\nThe sea", ours: false, id: tag(photoForward, ForwardLine.lineIndex)),
            .file("dune.jpg", ours: true, id: tag(ourForward, ForwardLine.fileIndex)),
            .text("\u{21AA} Forwarded from Amina\nThe dune", ours: true, id: tag(ourForward, ForwardLine.lineIndex)),
        ])
        let (voiceLine, voice, photo, photoLine, ours, ourLine) = (rows[0], rows[2], rows[3], rows[5], rows[6], rows[7])
        for line in [voiceLine, photoLine, ourLine] {
            XCTAssertTrue(screen.isMergedCaptionRow(storageIndex: try storage(of: line, in: screen)),
                          "\(line.messageText?.text ?? "") has a row of its own")
        }
        for words in [rows[1], rows[4]] {
            XCTAssertFalse(screen.isMergedCaptionRow(storageIndex: try storage(of: words, in: screen)))
        }
        XCTAssertNil(screen.captionMessage(forFileAtStorageIndex: try storage(of: voice, in: screen)), "a voice note has a caption")
        XCTAssertEqual(screen.captionMessage(forFileAtStorageIndex: try storage(of: photo, in: screen))?.uniqueIdentifier,
                       photoLine.uniqueIdentifier)
        XCTAssertTrue(try words(of: voice, in: screen).contains(forwardedFrom("Bilal")))
        let photoWords = try words(of: photo, in: screen)
        XCTAssertTrue(photoWords.contains(forwardedFrom("Bilal")), "\(photoWords)")
        XCTAssertTrue(photoWords.contains { $0.contains("The sea") }, "\(photoWords)")
        let ourWords = try words(of: ours, in: screen)
        XCTAssertTrue(ourWords.contains(forwardedFrom("Amina")), "our own forward says nothing: \(ourWords)")
        XCTAssertEqual(try side(of: ours, in: screen), .own)
        XCTAssertEqual(try side(of: photo, in: screen), .other)

        let deleted = screen.rowsDeleted(with: [(message: voice, storageIndex: try storage(of: voice, in: screen))])
        XCTAssertEqual(Set(deleted.compactMap { $0.uniqueIdentifier }), [voice.uniqueIdentifier, voiceLine.uniqueIdentifier],
                       "the line of the voice note stayed")
        let picked = screen.pickedForForward([(message: photo, storageIndex: try storage(of: photo, in: screen)),
                                              (message: photoLine, storageIndex: try storage(of: photoLine, in: screen))])
        guard picked.count == 1, case .lined(let file, let line) = picked[0] else {
            return XCTFail("Forward does not take the photo with its line: \(picked)")
        }
        XCTAssertEqual(file.uniqueIdentifier, photo.uniqueIdentifier)
        XCTAssertEqual(line.uniqueIdentifier, photoLine.uniqueIdentifier)
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): a quote of the line of a person's forwarded file leads
    /// to the row of its file, which shows it, wherever the line stands (here after another text), as in a group.
    func testAQuoteOfAPersonsLineLeadsToItsFile() throws {
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let (screen, rows) = try conversation(savedMessages: false, [
            .file("sea.jpg", ours: false, id: tag(forward, ForwardLine.fileIndex)),
            .text("Wa alaykum salam", ours: false, id: nil),
            .text("\u{21AA} Forwarded from Bilal\nThe sea", ours: false, id: tag(forward, ForwardLine.lineIndex)),
        ])
        let (photo, words, line) = (rows[0], rows[1], rows[2])
        XCTAssertTrue(screen.isMergedCaptionRow(storageIndex: try storage(of: line, in: screen)), "the line has a row")
        XCTAssertEqual(screen.replyTargetRow(forStorageIndex: try storage(of: line, in: screen)),
                       try display(of: photo, in: screen), "a quote of the line leads elsewhere")
        XCTAssertEqual(screen.replyTargetRow(forStorageIndex: try storage(of: words, in: screen)),
                       try display(of: words, in: screen))
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): a reply to a person's forwarded picture names it by the
    /// words of its line, without "Forwarded from" and the name, as in a group.
    func testAReplyToAPersonsForwardedPictureNamesItByItsWords() throws {
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let (screen, rows) = try conversation(savedMessages: false, [
            .file("sea.jpg", ours: false, id: tag(forward, ForwardLine.fileIndex)),
            .text("\u{21AA} Forwarded from Bilal\nThe sea", ours: false, id: tag(forward, ForwardLine.lineIndex)),
        ])
        let (photo, line) = (rows[0], rows[1])
        XCTAssertEqual(screen.captionShown(under: photo)?.uniqueIdentifier, line.uniqueIdentifier)
        let named = ReplyTargetMatcher.pictureRow(photo, authors: .direct(ownTail: nil, personTail: nil),
                                                  captionOf: { screen.captionShown(under: $0) })
        XCTAssertEqual(named.words, "The sea", "a quote names the photo by more than the words of its line")
    }

    // MARK: - Saved Messages

    /// A copy kept with its line stands at the side of whom the line names, the words under it; a copy without the tag
    /// that says a line follows takes no line, and the note after it stands as a forwarded text of its own.
    func testAFileKeptInSavedMessagesStandsAtTheSideOfWhomItsLineNames() throws {
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let other = try XCTUnwrap(ForwardLine.newForwardId())
        let (screen, rows) = try conversation(savedMessages: true, [
            .file("sea.jpg", ours: true, id: tag(forward, ForwardLine.fileIndex)),
            .text("\u{21AA} Forwarded from Amina\nThe sea", ours: true, id: nil),
            .file("dune.jpg", ours: true, id: nil),
            .text("\u{21AA} Forwarded from Bilal\nThe dune", ours: true, id: nil),
            .file("lake.jpg", ours: true, id: tag(other, ForwardLine.fileIndex)),
            .text("At the lake", ours: true, id: nil),
        ], apart: 0.3)
        let (sea, seaLine, dune, duneNote, lake, plain) = (rows[0], rows[1], rows[2], rows[3], rows[4], rows[5])
        XCTAssertTrue(screen.isMergedCaptionRow(storageIndex: try storage(of: seaLine, in: screen)))
        XCTAssertFalse(screen.isMergedCaptionRow(storageIndex: try storage(of: duneNote, in: screen)))
        XCTAssertFalse(screen.isMergedCaptionRow(storageIndex: try storage(of: plain, in: screen)),
                       "a note with no header is the caption of a copy that says a line follows")
        XCTAssertNil(screen.captionMessage(forFileAtStorageIndex: try storage(of: lake, in: screen)))
        XCTAssertEqual(try side(of: sea, in: screen), .other, "the copy stands as ours")
        XCTAssertEqual(try side(of: dune, in: screen), .own)
        let seaWords = try words(of: sea, in: screen)
        XCTAssertTrue(seaWords.contains(forwardedFrom("Amina")), "\(seaWords)")
        XCTAssertTrue(seaWords.contains { $0.contains("The sea") }, "\(seaWords)")
    }

    /// KHANDAQ (16.12.2026, G5): an album kept in Saved Messages with its line, under tags that say so, draws it over
    /// its grid and stands at the side of whom it names; one of ours kept there with its caption stands at ours.
    func testAnAlbumKeptInSavedMessagesStandsAtTheSideOfWhomItsLineNames() throws {
        let theirs = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let ours = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let line = ForwardLine.forwardedAlbum(try XCTUnwrap(theirs.captionId))
        let (screen, rows) = try conversation(savedMessages: true, [
            .file("garden_0.jpg", ours: true, id: ForwardLine.forwardedAlbum(theirs.itemIds[0])),
            .file("garden_1.jpg", ours: true, id: ForwardLine.forwardedAlbum(theirs.itemIds[1])),
            .text("\u{21AA} Forwarded from Amina\nThe garden", ours: true, id: line),
            .file("lake_0.jpg", ours: true, id: ours.itemIds[0]),
            .file("lake_1.jpg", ours: true, id: ours.itemIds[1]),
            .text("At the lake", ours: true, id: ours.captionId),
        ], apart: 0.3)
        let (garden, gardenLine, lake) = (rows[0], rows[2], rows[3])
        XCTAssertTrue(try cell(of: garden, in: screen) is ChatAlbumCell, "the album is drawn as its files")
        XCTAssertTrue(try cell(of: lake, in: screen) is ChatAlbumCell, "the album of ours is drawn as its files")
        XCTAssertEqual(screen.lineOver(garden)?.uniqueIdentifier, gardenLine.uniqueIdentifier, "the album has no line")
        XCTAssertNil(screen.lineOver(lake), "the album of ours has a line")
        XCTAssertEqual(try side(of: garden, in: screen), .other, "the album stands as ours")
        XCTAssertEqual(try side(of: lake, in: screen), .own)
        let gardenWords = try words(of: garden, in: screen)
        XCTAssertTrue(gardenWords.contains(forwardedFrom("Amina")), "\(gardenWords)")
        XCTAssertTrue(gardenWords.contains { $0.contains("The garden") }, "\(gardenWords)")
        XCTAssertFalse(gardenWords.contains { $0.contains("\u{21AA}") },
                       "the mark of the wire is drawn: \(gardenWords)")
        let lakeWords = try words(of: lake, in: screen)
        XCTAssertTrue(lakeWords.contains { $0.contains("At the lake") }, "the caption is not under it: \(lakeWords)")
    }

    /// KHANDAQ (17.12.2026, "shown" of tools/forwards): what Saved Messages keep of one person stands in their run, a
    /// file with its line and a text alike (one kept as Android keeps it, the name alone, too), and what they keep of
    /// another person in a run of their own; our notes stand apart from both, as on Android and the desktop. Every row
    /// kept there of somebody else was in one run, Amina's and Bilal's together.
    func testWhatSavedMessagesKeepOfOnePersonStandsInTheirRun() throws {
        let sea = try XCTUnwrap(ForwardLine.newForwardId())
        let dune = try XCTUnwrap(ForwardLine.newForwardId())
        let (screen, rows) = try conversation(savedMessages: true, [
            .text("Buy dates", ours: true, id: nil),
            .file("sea.jpg", ours: true, id: tag(sea, ForwardLine.fileIndex)),
            .text("\u{21AA} Forwarded from Amina\nThe sea", ours: true, id: nil),
            .text("\u{21AA} Amina\nIs the lesson at nine?", ours: true, id: nil),
            .file("dune.jpg", ours: true, id: tag(dune, ForwardLine.fileIndex)),
            .text("\u{21AA} Forwarded from Bilal\nThe dune", ours: true, id: nil),
            .text("\u{21AA} Forwarded from Bilal\nSalam", ours: true, id: nil),
            .text("\u{21AA} You\nSee you after Asr", ours: true, id: nil),
        ], apart: 0.3)
        let shown = [rows[0], rows[1], rows[3], rows[4], rows[6], rows[7]]
        for line in [rows[2], rows[5]] {
            XCTAssertTrue(screen.isMergedCaptionRow(storageIndex: try storage(of: line, in: screen)), "a line has a row")
        }
        XCTAssertEqual(try shown.map { try side(of: $0, in: screen) }, [.own, .other, .other, .other, .other, .own])
        XCTAssertEqual(try shown.map { try place(of: $0, in: screen) },
                       [.alone,
                        AirBubbleRunPlace(joinsAbove: false, joinsBelow: true),
                        AirBubbleRunPlace(joinsAbove: true, joinsBelow: false),
                        AirBubbleRunPlace(joinsAbove: false, joinsBelow: true),
                        AirBubbleRunPlace(joinsAbove: true, joinsBelow: false),
                        .alone],
                       "Amina's two in one run, Bilal's two in one of his own, ours apart from both")
    }

    /// Nothing kept in Saved Messages went to anybody: no entry there shows a mark, on either side, as on Android and
    /// the desktop. A copy kept at the side of whom its line names, a voice note, a picture of ours, a circle and an
    /// album have none, as a note has none (found by hand: the copies at the other side showed two checks).
    func testNothingKeptInSavedMessagesShowsAMark() throws {
        let photoForward = try XCTUnwrap(ForwardLine.newForwardId())
        let voiceForward = try XCTUnwrap(ForwardLine.newForwardId())
        let circleTag = try XCTUnwrap(VideoMessage.newTagHex(durationMs: 4_000))
        let album = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
        let (screen, rows) = try conversation(savedMessages: true, [
            .text("\u{21AA} Forwarded from Amina\nSalam", ours: true, id: nil),
            .file("sea.jpg", ours: true, id: tag(photoForward, ForwardLine.fileIndex)),
            .text("\u{21AA} Forwarded from Amina\nThe sea", ours: true, id: nil),
            .file("voice_1A2B3C4D.file.m4a", ours: true, id: tag(voiceForward, ForwardLine.fileIndex)),
            .text("\u{21AA} Forwarded from Amina", ours: true, id: nil),
            .file("dune.jpg", ours: true, id: nil),
            .file("circle.mp4", ours: true, id: circleTag),
            .file("garden_0.jpg", ours: true, id: album.itemIds[0]),
            .file("garden_1.jpg", ours: true, id: album.itemIds[1]),
        ], apart: 0.3)
        let (note, sea, voice, dune, circle, garden) = (rows[0], rows[1], rows[3], rows[5], rows[6], rows[7])
        // A circle is one by its size too (VideoMessage.circleDurationMs).
        let realm = try XCTUnwrap(circle.realm)
        realm.beginWriteTransaction()
        circle.messageFile?.fileSize = 120_000
        try realm.commitWriteTransaction()
        settle(for: 0.4)

        XCTAssertEqual(try side(of: note, in: screen), .other)
        XCTAssertEqual(try side(of: sea, in: screen), .other)
        XCTAssertEqual(try side(of: voice, in: screen), .other)
        XCTAssertEqual(try side(of: dune, in: screen), .own)
        XCTAssertTrue(try cell(of: circle, in: screen) is ChatCircleCell, "the circle is drawn as a file")
        XCTAssertTrue(try cell(of: garden, in: screen) is ChatAlbumCell, "the album is drawn as its pictures")
        for entry in [note, sea, voice, dune, circle, garden] {
            let name = entry.messageFile?.fileName ?? entry.messageText?.text ?? ""
            XCTAssertEqual(try marks(of: entry, in: screen), [], "\(name) shows a mark in Saved Messages")
            if let file = try cell(of: entry, in: screen) as? ChatGenericFileCell {
                XCTAssertEqual(file.shownStatus, AirEntryStatus.none, "\(name) has a mark for its menu")
            }
        }
    }

    /// A file of ours to a person keeps its mark: two checks once it went whole.
    func testOurFileToAPersonKeepsItsMark() throws {
        let (screen, rows) = try conversation(savedMessages: false, [.file("dune.jpg", ours: true, id: nil)])
        XCTAssertEqual(try marks(of: rows[0], in: screen), [.delivered])
    }

    // MARK: - Helpers

    private enum Row {
        case file(String, ours: Bool, id: String?)
        case text(String, ours: Bool, id: String?)
    }

    private func tag(_ forward: [UInt8], _ index: Int) -> String? {
        return ForwardLine.tagHex(forwardId: forward, index: index)
    }

    /// "Forwarded from" and the name, as this device draws it over a forward.
    private func forwardedFrom(_ name: String) -> String {
        return String(localized: "chat_forwarded_from_format", NameDisplay.isolate(name) as NSString)
    }

    /// A conversation with Amina, or Saved Messages, of `rows` `apart` seconds apart, oldest first, read past the last
    /// of them, on a screen in a window; the rows as stored.
    private func conversation(savedMessages: Bool, _ rows: [Row],
                              apart: TimeInterval = 60) throws -> (ChatPrivateController, [OCTMessageAbstract]) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("forward-line-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "3C7C", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(savedMessages ? realmManager.getOrCreateSavedMessagesChat() : realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        let start = lastRead - 600
        var stored: [OCTMessageAbstract] = []
        realm.beginWriteTransaction()
        for (index, row) in rows.enumerated() {
            let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = start + apart * TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            switch row {
                case let .file(name, ours, id):
                    let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
                    file.fileName = name
                    file.internalFilePath = "Documents/forward-line-tests/" + name
                    file.fileType = .ready
                    file.fileIdHex = id
                    message.messageFile = file
                    message.senderUniqueIdentifier = ours ? nil : friend.uniqueIdentifier
                case let .text(words, ours, id):
                    let text = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
                    text.text = words
                    text.msgv3HashHex = id
                    text.isDelivered = true
                    text.messageId = OCTToxMessageId(40 + index)
                    message.messageText = text
                    message.senderUniqueIdentifier = ours ? nil : friend.uniqueIdentifier
            }
            realm.add(message)
            stored.append(message)
        }
        chat.lastReadDateInterval = lastRead
        try realm.commitWriteTransaction()

        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        personScreen = screen
        settle(for: 0.4)
        return (screen, stored)
    }

    /// The table of a conversation, found in its view.
    private func table(of screen: ChatPrivateController) throws -> UITableView {
        func tables(in view: UIView) -> [UITableView] {
            return [view as? UITableView].compactMap { $0 } + view.subviews.flatMap(tables)
        }
        return try XCTUnwrap(tables(in: screen.view).first, "the chat has no log")
    }

    private func display(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> Int {
        let table = try table(of: screen)
        return try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier == message.uniqueIdentifier
        }, "the chat has no row of \(message.messageText?.text ?? message.messageFile?.fileName ?? "")")
    }

    private func storage(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> Int {
        return screen.messageEntry(atDisplayIndex: try display(of: message, in: screen)).storageIndex
    }

    private func cell(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> ChatMovableDateCell {
        let table = try table(of: screen)
        let indexPath = IndexPath(row: try display(of: message, in: screen), section: 0)
        return try XCTUnwrap(screen.tableView(table, cellForRowAt: indexPath) as? ChatMovableDateCell)
    }

    /// The words of the labels the entry of `message` is drawn with.
    private func words(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> [String] {
        func words(_ view: UIView) -> [String] {
            return [(view as? UILabel)?.text, (view as? UITextView)?.text].compactMap { $0 } + view.subviews.flatMap(words)
        }
        return words(try cell(of: message, in: screen))
    }

    private func side(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> AirBubbleSide {
        return try XCTUnwrap(try cell(of: message, in: screen).bubble, "the entry has no bubble").side
    }

    private func place(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> AirBubbleRunPlace {
        return try XCTUnwrap(try cell(of: message, in: screen).bubble, "the entry has no bubble").runPlace
    }

    /// The marks the entry of `message` shows: each mark of the entry that is drawn, nothing over it hidden.
    private func marks(of message: OCTMessageAbstract, in screen: ChatPrivateController) throws -> [AirEntryStatus] {
        let entry = try cell(of: message, in: screen)
        func drawn(_ view: UIView) -> Bool {
            var next: UIView? = view
            while let one = next, one !== entry {
                if one.isHidden {
                    return false
                }
                next = one.superview
            }
            return true
        }
        func marks(_ view: UIView) -> [AirStatusMarkView] {
            return [view as? AirStatusMarkView].compactMap { $0 } + view.subviews.flatMap(marks)
        }
        return marks(entry).filter { drawn($0) && $0.status != .none }.map { $0.status }
    }
}

// MARK: - The search in a conversation, on the vectors

/// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md): the folding of letters and the places of a query of
/// tools/chat-search/chat_search_vectors.json, as Android's ChatSearchTest and the desktop's test_airchatsearch read
/// them: ChatSearchFolding, MessageSearchHighlighter.query(of:) and places(of:in:).
final class ChatSearchVectorsTests: XCTestCase {
    private func vectors() throws -> [String: Any] {
        return try AppearanceCascadeTests.json("tools/chat-search/chat_search_vectors.json")
    }

    func testTheWhiteSpaceIsUnicodes() throws {
        let kept = try XCTUnwrap(try vectors()["whiteSpace"] as? [Int])
        XCTAssertEqual(Set(kept.map { UInt32($0) }), MessageSearchHighlighter.whiteSpace)
    }

    func testLettersFoldByTheTableWhateverTheSystem() throws {
        let cases = try XCTUnwrap(try vectors()["fold"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 20)
        for one in cases {
            let a = try XCTUnwrap(one["a"] as? String)
            let b = try XCTUnwrap(one["b"] as? String)
            let same = try XCTUnwrap(one["same"] as? Bool)
            XCTAssertEqual(ChatSearchFolding.fold(a) == ChatSearchFolding.fold(b), same, "\(a) and \(b)")
        }
    }

    func testEveryQueryFindsItsPlaces() throws {
        let cases = try XCTUnwrap(try vectors()["match"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 20)
        for one in cases {
            let name = one["name"] as? String ?? ""
            let query = try XCTUnwrap(one["query"] as? String)
            let words = try XCTUnwrap(one["words"] as? String)
            let expected = one["places"] as? [[Int]]
            let found = MessageSearchHighlighter.places(of: query, in: words)?.map { [$0.location, $0.length] }
            XCTAssertEqual(found, expected, name)
            if expected == nil {
                XCTAssertTrue(one["places"] is NSNull, name)
            }
        }
    }

    /// The messages a query finds, the newest first, a file by its name, never a line of the service, and what the
    /// counter says at each (ChatSearchSteps); Nothing found for none; nothing at all for a query that looks for nothing.
    /// A class of the app as the app registered it with Realm, not the copy this bundle has (AirAbsenceTests).
    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    func testTheStepsFindTheMessagesTheNewestFirstWithTheirCounter() throws {
        let cases = try XCTUnwrap(try vectors()["steps"] as? [[String: Any]])
        let messageClass = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let textClass = try appClass("OCTMessageText", as: OCTMessageText.Type.self)
        let fileClass = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self)
        XCTAssertGreaterThanOrEqual(cases.count, 5)
        for one in cases {
            let name = one["name"] as? String ?? ""
            let query = try XCTUnwrap(one["query"] as? String)
            let messages: [OCTMessageAbstract] = try XCTUnwrap(one["messages"] as? [[String: String]]).map { entry in
                let message = messageClass.init()
                if entry["kind"] == "file" {
                    let file = fileClass.init()
                    file.fileName = entry["words"]
                    message.messageFile = file
                }
                else {
                    let text = textClass.init()
                    text.text = entry["words"]
                    message.messageText = text
                    message.groupSystemMessage = entry["kind"] == "service"
                }
                return message
            }
            if one["expect"] is NSNull {
                XCTAssertNil(MessageSearchHighlighter.query(of: query), name)
                XCTAssertEqual(ChatSearchSteps.noQuery.counterText, "", name)
                continue
            }
            let found = messages.indices.filter { MessageSearchHighlighter.messageMatches(messages[$0], query: query) }
            if (one["expect"] as? String) == "nothing" {
                XCTAssertEqual(found, [], name)
                XCTAssertEqual(ChatSearchSteps(count: 0, current: nil, mayFindOlder: false).counterText, "Nothing found", name)
                continue
            }
            let expect = try XCTUnwrap(one["expect"] as? [String: Any])
            XCTAssertEqual(found, try XCTUnwrap(expect["found"] as? [Int]), name)
            let counters = try XCTUnwrap(expect["counter"] as? [String])
            for (place, counter) in counters.enumerated() {
                XCTAssertEqual(ChatSearchSteps(count: found.count, current: place, mayFindOlder: false).counterText, counter,
                               name)
            }
        }
    }
}

/// KHANDAQ (21.12.2026, docs/CHAT-SEARCH.md section 2 rule 2): the steps of a search find a text by the words its bubble
/// shows (MessageSearchHighlighter.shownWords), as Android's ChatSearchWords: not by the header and the quote of a reply,
/// the block of the members it mentions, the header lines of a forward or the form a place travels in. They found the
/// text as stored: "KQ" found every reply by its markup, and a reply was found by the words of its quote.
final class ChatSearchWordsTests: XCTestCase {
    private let aminaKey = String(repeating: "1A5A", count: 16)

    /// A text of the app's classes holding `stored`, as a conversation keeps it.
    private func text(_ stored: String) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = stored
        message.messageText = text
        return message
    }

    /// The places of `messages`, the newest first, that `query` finds, as the steps look through them.
    private func found(_ query: String, in messages: [OCTMessageAbstract]) -> [Int]? {
        return ChatSearchStepper.found(in: messages.map { MessageSearchHighlighter.searchedWords(of: $0) }, query: query,
                                       cancelled: { false })
    }

    /// A reply as every client sends it: the header naming Amina, the words it quotes, the footer and its own words.
    private func reply(quoting quote: String, saying words: String) -> String {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = 12
        meta.senderPubkeyTail = "1A5A"
        meta.sortTimestampMs = 1_800_000_000_000
        meta.senderName = "Amina"
        meta.previewText = quote
        return MessageReplyHelper.encode(meta, bodyText: words)
    }

    func testKQFindsNoReplyByItsMarkup() throws {
        let stored = reply(quoting: "Shall we have tea after maghrib?", saying: "Green tea, please")
        XCTAssertTrue(stored.hasPrefix(MessageReplyHelper.headerPrefix), stored)
        XCTAssertTrue(stored.contains(MessageReplyHelper.footer), stored)
        let messages = [try text(stored)]
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: messages[0]), "Green tea, please")
        for markup in ["KQ", "[KQ|", "KQ/end", "1A5A", "Amina", "1800000000000"] {
            XCTAssertEqual(found(markup, in: messages), [], "\"\(markup)\" finds a reply by its markup")
        }
    }

    /// A reply in each form a client reads: with its footer, without it (#146: the first line after the header is the
    /// quote) and the old quote between "----" lines.
    func testAReplyIsFoundByItsOwnWordsAndNotByItsQuotes() throws {
        let withoutFooter = MessageReplyHelper.headerPrefix + "12|1A5A|1800000000000|Amina"
            + MessageReplyHelper.headerSuffix + "\nWhere do we meet after maghrib?\nAt the hall, green door"
        let messages = [try text(reply(quoting: "Shall we have tea after maghrib?", saying: "Green tea, please")),
                        try text(withoutFooter),
                        try text("----\nAnd after maghrib?\n----\nGreen tea in the yard"),
                        try text("Shall we have tea after maghrib?")]
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: messages[1]), "At the hall, green door")
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: messages[2]), "Green tea in the yard")
        XCTAssertEqual(found("green", in: messages), [0, 1, 2])
        XCTAssertEqual(found("maghrib", in: messages), [3], "a reply is found by the words of its quote")
        XCTAssertEqual(found("tea", in: messages), [0, 2, 3])
        XCTAssertEqual(found("----", in: messages), [], "the old quote is found by its frame")
    }

    /// The block of the members a message mentions is no word of it; the name each mention shows in the words is.
    func testAMentionIsFoundByTheNameTheBubbleShows() throws {
        let block = GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: aminaKey, handle: "Amina")])
        XCTAssertTrue(block.hasPrefix(GroupMentionHelper.mentionBlockPrefix), block)
        let messages = [try text(block + "@Amina see you at the hall"),
                        try text(reply(quoting: "Where?", saying: block + "@Amina at the hall"))]
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: messages[0]), "@Amina see you at the hall")
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: messages[1]), "@Amina at the hall")
        XCTAssertEqual(found("@amina", in: messages), [0, 1])
        XCTAssertEqual(found("hall", in: messages), [0, 1])
        for markup in [aminaKey.lowercased(), "KQ|m", "KQ/m", "where"] {
            XCTAssertEqual(found(markup, in: messages), [], "\"\(markup)\" finds a message by its markup")
        }
    }

    /// The header lines of a forward stand over its words in the bubble, not among them; a header no words follow is the
    /// words of its bubble, as on Android (AirForward.words).
    func testTheHeaderLinesOfAForwardAreNoWordsOfIt() throws {
        let messages = [try text(ForwardHeaders.mark + "Forwarded from Amina\nThe hall is open after maghrib"),
                        try text(" " + ForwardHeaders.mark + "Forwarded from Bilal\n" + ForwardHeaders.mark
                                 + "Forwarded from Amina\nTea in the yard"),
                        try text(ForwardHeaders.mark + "Forwarded from Amina\n")]
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: messages[0]), "The hall is open after maghrib")
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: messages[1]), "Tea in the yard")
        XCTAssertEqual(found("hall", in: messages), [0])
        XCTAssertEqual(found("yard", in: messages), [1])
        XCTAssertEqual(found("Bilal", in: messages), [], "a forward is found by its header")
        XCTAssertEqual(found("forwarded from amina", in: messages), [2], "a header no words follow is not the words")
    }

    /// A place is found by the coordinates its bubble shows, not by the form it travels in; one in the legacy form keeps
    /// its words as written (no regular expression for every message as a search opens).
    func testAPlaceIsFoundByItsCoordinates() throws {
        let legacy = "my Location: 41.00824, 28.97836"
        let messages = [try text(LocationMessage.payload(latitude: 41.00824, longitude: 28.97836)), try text(legacy)]
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: messages[0]), "41.00824, 28.97836")
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: messages[1]), legacy)
        XCTAssertEqual(found("41.008", in: messages), [0, 1])
        XCTAssertEqual(found("824, 28.9", in: messages), [0, 1], "a place is not found by the coordinates it shows")
        XCTAssertEqual(found("khandaq", in: messages), [], "a place is found by the form it travels in")
    }

    /// Words with no markup at their start, a file by its name and a line of the service are as before.
    func testPlainWordsAFileAndALineOfTheServiceAreAsBefore() throws {
        let plain = "Tea at the hall, [KQ|12] as typed"
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: try text(plain)), plain)
        let file = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let named = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        named.fileName = "[KQ|minutes].pdf"
        file.messageFile = named
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: file), "[KQ|minutes].pdf")
        let service = try text("Amina joined the group")
        service.groupSystemMessage = true
        XCTAssertNil(MessageSearchHighlighter.searchedWords(of: service))
    }
}

// MARK: - The list of what a search found (inbox #181)

/**
 KHANDAQ (inbox #181, 21.12.2026; design/DESIGN.md, "The list of what a search found"; Android's ChatSearchListTest): the
 line of a row of the list of what a search found. It starts at the first character of the words that is no white
 space; when the first place of the query starts more than 24 UTF-16 units after that, it starts at the first word that
 begins in the 16 before the place, at the place itself when none does, after an ellipsis; line breaks are spaces. The
 places count in UTF-16 units, and a long line never ends in half a pair. The same words as Android's tests.
 */
final class ChatSearchLineTests: XCTestCase {
    private func line(_ words: String?, _ query: String) -> ChatSearchLine {
        return ChatSearchLine(words: words, places: words.flatMap { MessageSearchHighlighter.places(of: query, in: $0) })
    }

    private func places(_ line: ChatSearchLine) -> String {
        return line.places.map { "\($0.location)+\($0.length)" }.joined(separator: " ")
    }

    func testAPlaceNearTheStartKeepsTheWordsFromTheirStart() {
        let words = "Salam, are you coming?"
        let shown = line(words, "are")
        XCTAssertEqual(shown.text, words)
        XCTAssertEqual(places(shown), "7+3")
        XCTAssertFalse(shown.isCut)
        XCTAssertEqual(shown.spoken, words)
    }

    func testTheLineStartsAtTheFirstCharacterThatIsNoWhiteSpaceAndBreaksAreSpaces() {
        let shown = line(" \n\u{3000}Hello there\nand you", "you")
        XCTAssertEqual(shown.text, "Hello there and you")
        XCTAssertEqual(places(shown), "16+3")
        XCTAssertFalse(shown.isCut)
        XCTAssertEqual(line("one\r\ntwo\u{2028}three\u{85}four", "four").text, "one  two three four")
    }

    func testAPlaceFarInStartsTheLineAtTheFirstWordInThe16BeforeItBehindAnEllipsis() {
        // "target" at 40: 40 past the start, more than 24; the first word that begins in 24..39 is "ffff" (25).
        let shown = line("aaaa bbbb cccc dddd eeee ffff gggg hhhh target here, and target again", "target")
        XCTAssertEqual(shown.text, "\u{2026}ffff gggg hhhh target here, and target again")
        XCTAssertEqual(places(shown), "16+6 33+6")
        XCTAssertTrue(shown.isCut)
        XCTAssertEqual(shown.spoken, "ffff gggg hhhh target here, and target again", "the screen reader hears the ellipsis")
    }

    func testExactly24InStillStartsAtTheStart() {
        let words = "123456789012345678901234target"
        XCTAssertEqual(line(words, "target").text, words)
        XCTAssertFalse(line(words, "target").isCut)
        let moved = line("1234567890123456789012345target", "target")
        XCTAssertEqual(moved.text, "\u{2026}target")
        XCTAssertEqual(places(moved), "1+6")
        // Counted from the first character that is no white space.
        XCTAssertFalse(line("   123456789012345678901234target", "target").isCut)
    }

    func testWithNoWordBeginningBeforeItTheLineStartsAtThePlace() {
        let shown = line("https://example.org/a/very/long/path/that/goes/on/and/on/target", "target")
        XCTAssertEqual(shown.text, "\u{2026}target")
        XCTAssertEqual(places(shown), "1+6")
    }

    func testThePlacesCountInUTF16UnitsAndALongLineNeverEndsInHalfAPair() {
        // Arabic with its harakat, then the place: the units count, as the places do.
        let words = "\u{0627}\u{0644}\u{0633}\u{0651}\u{064E}\u{0644}\u{0627}\u{0645}\u{064F} "
            + "\u{0639}\u{064E}\u{0644}\u{064E}\u{064A}\u{0652}\u{0643}\u{064F}\u{0645}\u{0652} "
            + "\u{0648}\u{064E}\u{0631}\u{064E}\u{062D}\u{0652}\u{0645}\u{064E}\u{0629}\u{064F} "
            + "\u{0627}\u{0644}\u{0644}\u{0647} \u{0645}\u{0648}\u{0639}\u{062F}"
        let shown = line(words, "\u{0645}\u{0648}\u{0639}\u{062F}")
        XCTAssertTrue(shown.isCut)
        XCTAssertTrue(shown.text.hasSuffix("\u{0627}\u{0644}\u{0644}\u{0647} \u{0645}\u{0648}\u{0639}\u{062F}"))
        XCTAssertEqual(shown.places.first.map { (shown.text as NSString).substring(with: $0) },
                       "\u{0645}\u{0648}\u{0639}\u{062F}")

        // A face is two units: the 240th unit after the start would be the first half of one.
        let faces = "a" + String(repeating: "\u{1F600}", count: 200)
        let long = line(faces, "a")
        XCTAssertEqual(long.text.utf16.count, ChatSearchLine.most - 1)
        XCTAssertTrue(long.text.utf16.last.map { UTF16.isTrailSurrogate($0) } ?? false, "the line ends in half a pair")
        XCTAssertFalse(long.text.contains("\u{FFFD}"))
        // A place the 240 units leave out is not marked.
        let late = "Tea " + String(repeating: "x", count: 300) + " tea"
        XCTAssertEqual(places(line(late, "tea")), "0+3")
    }

    func testNoWordsNoLineAndAQueryThatLooksForNothingMarksNothing() {
        XCTAssertEqual(ChatSearchLine(words: nil, places: nil).text, "")
        let shown = ChatSearchLine(words: "Thanks, I will take a look", places: nil)
        XCTAssertEqual(shown.text, "Thanks, I will take a look")
        XCTAssertTrue(shown.places.isEmpty)
        XCTAssertEqual(line("   ", "tea").text, "")
    }

    /// A row of the list (AirMessageCell, as the search of the list of chats draws one): who wrote it, the day, the
    /// line with its places in the kit's mark, the row the steps stand at on `selected`, what VoiceOver hears.
    func testARowSaysWhoWroteItTheDayAndTheLineWithThePlacesMarked() {
        let words = "Sent you the route plan, the route is long"
        let row = ChatSearchList.Row(name: "Bilal", tile: .person(initials: "B", tone: 3), photo: nil, time: "14.03.2025",
                                     words: words)
        let shown = line(words, "route")
        let cell = AirMessageCell(style: .default, reuseIdentifier: AirMessageCell.reuseIdentifier)
        cell.configure(found: row, line: shown, current: false)
        XCTAssertEqual(cell.accessibilityLabel, NameDisplay.spokenName("Bilal") + ", " + words + ", 14.03.2025")
        XCTAssertTrue(SearchListTestLooks.same(cell.backgroundColor, KQColor.surface))
        XCTAssertEqual(cell.accessibilityTraits & UIAccessibilityTraitSelected, 0)
        let labels = SearchListTestLooks.labels(in: cell)
        XCTAssertTrue(labels.contains { $0.text == "Bilal" }, "the row does not name who wrote it")
        XCTAssertTrue(labels.contains { $0.text == "14.03.2025" }, "the row does not say the day")
        let marked = labels.first { $0.attributedText?.string == words }?.attributedText ?? NSAttributedString()
        XCTAssertEqual(marked.string, words, "the row does not show its line")
        for at in [13, 29] {
            let mark = marked.attribute(NSAttributedStringKey.backgroundColor, at: at, effectiveRange: nil) as? UIColor
            XCTAssertTrue(SearchListTestLooks.same(mark, KQColor.selected), "the place at \(at) is not marked")
            let ink = marked.attribute(NSAttributedStringKey.foregroundColor, at: at, effectiveRange: nil) as? UIColor
            XCTAssertTrue(SearchListTestLooks.same(ink, KQColor.ink), "the place at \(at) is not in ink")
        }
        let rest = marked.attribute(NSAttributedStringKey.foregroundColor, at: 0, effectiveRange: nil) as? UIColor
        XCTAssertTrue(SearchListTestLooks.same(rest, KQColor.ink2), "the words are not in the second ink")
        XCTAssertNil(marked.attribute(NSAttributedStringKey.backgroundColor, at: 0, effectiveRange: nil))

        cell.configure(found: row, line: shown, current: true)
        XCTAssertTrue(SearchListTestLooks.same(cell.backgroundColor, KQColor.selected),
                      "the row the steps stand at is not on selected")
        XCTAssertNotEqual(cell.accessibilityTraits & UIAccessibilityTraitSelected, 0, "VoiceOver does not hear it is selected")

        let cut = line("aaaa bbbb cccc dddd eeee ffff gggg hhhh target here", "target")
        cell.configure(found: ChatSearchList.Row(name: "You", tile: .me(initials: "N"), photo: nil, time: "9:41",
                                                 words: "aaaa bbbb cccc dddd eeee ffff gggg hhhh target here"),
                       line: cut, current: false)
        XCTAssertEqual(cell.accessibilityLabel, NameDisplay.spokenName("You") + ", ffff gggg hhhh target here, 9:41",
                       "VoiceOver hears the ellipsis of a line that starts later")
    }
}

/// The labels of a row of the list of what a search found, and its colours, for its tests.
private enum SearchListTestLooks {
    static func labels(in view: UIView) -> [UILabel] {
        return ((view as? UILabel).map { [$0] } ?? []) + view.subviews.flatMap { labels(in: $0) }
    }

    /// `color` is `expected` in the light and in the dark.
    static func same(_ color: UIColor?, _ expected: UIColor) -> Bool {
        guard let color = color else {
            return false
        }
        return [UIUserInterfaceStyle.light, .dark].allSatisfy {
            let traits = UITraitCollection(userInterfaceStyle: $0)
            return color.resolvedColor(with: traits).isEqual(expected.resolvedColor(with: traits))
        }
    }
}

// MARK: - What a search found, in a bubble

/// KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3; design/DESIGN.md, the light on a message): the places of a search's
/// query in the words of a bubble (BubbleView.showText), in the kit's mark as the list's search marks a message found
/// and Android's bubbles since W9: `ink` on `selected` at 600 in a bubble of either side, a pair both themes keep
/// readable; formatted words in their own faces at that weight; on the words as they are drawn; nothing outside the
/// places. It was the system's yellow at 45 % under the bubble's ink, 3.4:1 for the light words of the dark theme.
final class ChatSearchMarkTests: XCTestCase {
    private var suite: UserDefaults!
    private var savedDefaults = UserDefaults.standard

    override func setUp() {
        super.setUp()
        suite = UserDefaults(suiteName: "ChatSearchMarkTests")
        suite.removePersistentDomain(forName: "ChatSearchMarkTests")
        savedDefaults = ChatWordsLook.defaults
        ChatWordsLook.defaults = suite
    }

    override func tearDown() {
        ChatWordsLook.defaults = savedDefaults
        suite.removePersistentDomain(forName: "ChatSearchMarkTests")
        super.tearDown()
    }

    /// The words of a bubble of `fill` as a conversation shows them while its search is open at `searched`.
    private func bubble(_ text: String, searched: String?, fill: AirBubbleFill = .other,
                        mentions: [(range: NSRange, key: String)] = [], largeEmoji: Bool = false,
                        hiddenNote: Bool = false) -> NSAttributedString {
        let view = BubbleView()
        view.show(side: fill == .own ? .own : .other, runPlace: .alone, fill: fill)
        view.showText(text, mentions: mentions, searched: searched, largeEmoji: largeEmoji, hiddenNote: hiddenNote,
                      formatted: true)
        return view.attributedText ?? NSAttributedString()
    }

    /// The runs of `shown` on a ground of their own, with that ground.
    private func grounds(_ shown: NSAttributedString) -> [(range: NSRange, color: UIColor)] {
        var found: [(range: NSRange, color: UIColor)] = []
        shown.enumerateAttribute(.backgroundColor, in: NSRange(location: 0, length: shown.length), options: []) { value, range, _ in
            if let color = value as? UIColor {
                found.append((range, color))
            }
        }
        return found
    }

    private func color(_ key: NSAttributedString.Key, of shown: NSAttributedString, at index: Int) -> UIColor? {
        return shown.attribute(key, at: index, effectiveRange: nil) as? UIColor
    }

    private func fontName(of shown: NSAttributedString, at index: Int) -> String? {
        return (shown.attribute(.font, at: index, effectiveRange: nil) as? UIFont)?.fontName
    }

    /// The colour as it is drawn in `style`, #RRGGBBAA.
    private func packed(_ color: UIColor, _ style: UIUserInterfaceStyle) -> UInt32 {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        color.resolvedColor(with: UITraitCollection(userInterfaceStyle: style)).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return [red, green, blue, alpha].reduce(UInt32(0)) { $0 << 8 | UInt32(($1 * 255).rounded()) }
    }

    /// Every place, in any case and with white space around the query, in ink on the tint at 600 in a bubble of either
    /// side, a mention of us and a private message among them; the rest of the words in the bubble's ink and weight.
    func testEachPlaceIsInkOnTheTintAt600InABubbleOfEitherSide() {
        let text = "Shall we have tea after maghrib? Tea, then."
        let places = [(text as NSString).range(of: "tea"), (text as NSString).range(of: "Tea")]
        let regular = KQTypeScale.messageFont(ThemeAppearance.text).fontName
        let bold = KQTypeScale.messageFont(ThemeAppearance.text, weight: 600).fontName
        XCTAssertNotEqual(regular, bold)
        for fill in [AirBubbleFill.own, .other, .mention, .privateMessage] {
            let shown = bubble(text, searched: " TEA\n", fill: fill)
            XCTAssertEqual(shown.string, text)
            XCTAssertEqual(grounds(shown).map { $0.range }, places, "\(fill): a ground under the places alone")
            for place in places {
                XCTAssertEqual(color(.backgroundColor, of: shown, at: place.location), KQColor.selected, "\(fill)")
                for index in [place.location, NSMaxRange(place) - 1] {
                    XCTAssertEqual(color(.foregroundColor, of: shown, at: index), KQColor.ink, "\(fill)")
                    XCTAssertEqual(fontName(of: shown, at: index), bold, "\(fill)")
                }
            }
            XCTAssertEqual(color(.foregroundColor, of: shown, at: 0), fill.ink, "\(fill)")
            XCTAssertEqual(fontName(of: shown, at: 0), regular, "\(fill)")
            XCTAssertEqual(color(.foregroundColor, of: shown, at: NSMaxRange(places[0])), fill.ink, "\(fill)")
        }
    }

    /// The pair of the mark reads in both themes whatever the bubble's ink: ink on the tint at 7:1 at least, where the
    /// yellow under the light words of the dark theme read at 3.4:1.
    func testTheMarkReadsInBothThemes() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            let ratio = KQDerive.contrast(packed(KQColor.ink, style), packed(KQColor.selected, style))
            XCTAssertGreaterThanOrEqual(ratio, 7.0, "style \(style.rawValue)")
        }
    }

    /// In formatted words a place keeps the kind of its face at 600: bold stays bold, code turns to Plex Mono's medium
    /// on the tint in place of its plate, an italic keeps its slope, and a mention its tap.
    func testFormattedWordsAndAMentionKeepTheirFacesUnderTheMark() throws {
        ChatWordsLook.setTextFormatting(.keep)
        let text = "tea *tea* `tea` /tea/ @teacher"
        let mention = (text as NSString).range(of: "@teacher")
        let shown = bubble(text, searched: "tea", mentions: [(mention, "teacher-key")])
        let places = try XCTUnwrap(MessageSearchHighlighter.places(of: "tea", in: text))
        XCTAssertEqual(places.map { $0.location }, [0, 5, 11, 17, 23])
        for place in places {
            XCTAssertEqual(color(.backgroundColor, of: shown, at: place.location), KQColor.selected, "\(place)")
            XCTAssertEqual(color(.foregroundColor, of: shown, at: place.location), KQColor.ink, "\(place)")
        }
        let bold = KQTypeScale.messageFont(ThemeAppearance.text, weight: 600).fontName
        XCTAssertEqual(fontName(of: shown, at: 0), bold)
        XCTAssertEqual(fontName(of: shown, at: 5), bold)
        XCTAssertEqual(fontName(of: shown, at: 11), KQFont.postScriptName(family: "mono", weight: 500))
        XCTAssertEqual(fontName(of: shown, at: 14), KQFont.postScriptName(family: "mono", weight: 400), "the code after it")
        XCTAssertEqual(color(.backgroundColor, of: shown, at: 14), AirBubbleFill.other.plate, "on its plate")
        let italic = fontName(of: shown, at: 17) ?? ""
        let slant = (shown.attribute(.obliqueness, at: 17, effectiveRange: nil) as? NSNumber)?.doubleValue ?? 0
        XCTAssertTrue(italic.lowercased().contains("italic") || (italic == bold && slant > 0), "\(italic), slant \(slant)")
        XCTAssertEqual(fontName(of: shown, at: 23), bold)
        for index in [23, 26] {
            XCTAssertEqual(shown.attribute(BubbleView.mentionKeyAttribute, at: index, effectiveRange: nil) as? String,
                           "teacher-key")
        }
    }

    /// With the marks of a format hidden the places are those of the words drawn, not of the words as typed.
    func testThePlacesAreThoseOfTheWordsDrawnWhenTheMarksAreHidden() {
        ChatWordsLook.setTextFormatting(.hide)
        let shown = bubble("say *tea* and /more tea/", searched: "tea")
        XCTAssertEqual(shown.string, "say tea and more tea")
        XCTAssertEqual(grounds(shown).map { $0.range }, [NSRange(location: 4, length: 3), NSRange(location: 17, length: 3)])
        XCTAssertTrue(grounds(shown).allSatisfy { $0.color == KQColor.selected })
    }

    /// Nothing is marked in the line that stands for hidden emoji, which is no word of the message, nor for a query of
    /// white space, none, or one the words do not hold.
    func testNothingIsMarkedWhereTheQueryIsNot() {
        XCTAssertTrue(grounds(bubble("Emoji hidden", searched: "emoji", hiddenNote: true)).isEmpty)
        XCTAssertTrue(grounds(bubble("Green tea", searched: " \u{00A0}\n")).isEmpty)
        XCTAssertTrue(grounds(bubble("Green tea", searched: nil)).isEmpty)
        XCTAssertTrue(grounds(bubble("Green tea", searched: "coffee")).isEmpty)
    }

    /// A large emoji keeps its size under the mark.
    func testALargeEmojiKeepsItsSizeUnderTheMark() {
        let shown = bubble("🎉👍", searched: "🎉", largeEmoji: true)
        XCTAssertEqual(grounds(shown).map { $0.range }, [NSRange(location: 0, length: 2)])
        XCTAssertEqual((shown.attribute(.font, at: 0, effectiveRange: nil) as? UIFont)?.pointSize, BubbleView.emojiFont().pointSize)
        XCTAssertEqual(color(.foregroundColor, of: shown, at: 0), KQColor.ink)
    }
}

/**
 KHANDAQ (inbox #178, 21.12.2026; design/DESIGN.md "The floating day"): the plate of the day that floats over the top of
 a log, as a conversation with one person, a group and the private thread with a member of one keep it. It comes with a
 move of the person and goes a moment after the last one; a move the app makes changes its day and never brings it; a
 blank day never shows, and a log with no message takes it away at once. It stands right over the log, in the log's own
 frame, 6 under its top edge, and the top of a log upside down is the oldest row it shows.
 */
final class AirFloatingDayTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheDayComesWithAMoveOfThePersonAndGoesAMomentAfterTheLogStops() {
        XCTAssertEqual(AirFloatingDay.staysAfterTheLogStops, 1.2, "the plate stays as long as Android's")
        let day = AirFloatingDay(stays: 1.0)
        day.logMoved(day: "1 November", byThePerson: true)
        XCTAssertEqual(day.plate.label.text, "1 November")
        XCTAssertEqual(day.plate.alpha, 1, "the day did not come with the person's move")

        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
        day.logMoved(day: "1 November", byThePerson: true)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
        XCTAssertEqual(day.plate.alpha, 1, "the day went before the last move was a moment old")

        let bound = Date(timeIntervalSinceNow: 5)
        while day.plate.alpha > 0, Date() < bound {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertEqual(day.plate.alpha, 0, "the day stayed after the log stopped")
        XCTAssertEqual(day.plate.label.text, "1 November", "the plate went without its words")
    }

    func testAMoveTheAppMakesChangesTheDayAndNeverBringsIt() {
        let day = AirFloatingDay(stays: 30)
        day.logMoved(day: "1 November", byThePerson: false)
        XCTAssertEqual(day.plate.label.text, "1 November")
        XCTAssertEqual(day.plate.alpha, 0, "a jump, a new message or opening the chat brought the day")

        day.logMoved(day: "1 November", byThePerson: true)
        day.logMoved(day: "5 November", byThePerson: false)
        XCTAssertEqual(day.plate.label.text, "5 November", "the plate kept the day of a message no longer on top")
        XCTAssertEqual(day.plate.alpha, 1, "a move of the app took away the day the person brought")
    }

    func testABlankDayNeverShowsAndALogWithNoMessageTakesThePlateAwayAtOnce() {
        let day = AirFloatingDay(stays: 30)
        day.logMoved(day: " \n", byThePerson: true)
        XCTAssertEqual(day.plate.alpha, 0, "a blank plate came")

        day.logMoved(day: "1 November", byThePerson: true)
        XCTAssertEqual(day.plate.alpha, 1)
        day.logMoved(day: nil, byThePerson: true)
        XCTAssertEqual(day.plate.alpha, 0, "the plate stayed over a log with no message")
        XCTAssertEqual(day.plate.label.text ?? "", "", "the plate kept an old day for the next move")

        // A move that began with no day shows the first one it comes to.
        day.logMoved(day: "5 November", byThePerson: true)
        XCTAssertEqual(day.plate.label.text, "5 November")
        XCTAssertEqual(day.plate.alpha, 1, "the first day of a move that began without one did not come")
    }

    func testThePlateStandsRightOverTheLogSixUnderItsTopEdge() {
        let view = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let log = UIView(frame: CGRect(x: 0, y: 120, width: 390, height: 600))
        let header = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 120))
        let bar = UIView(frame: CGRect(x: 0, y: 720, width: 390, height: 124))
        [log, header, bar].forEach { view.addSubview($0) }
        let day = AirFloatingDay()
        day.install(over: log, in: view)
        day.logMoved(day: "5 November", byThePerson: false)
        view.layoutIfNeeded()

        XCTAssertEqual(view.subviews, [log, day.plate, header, bar], "the plate is not right over the log, under all else")
        XCTAssertEqual(day.plate.frame.minY, log.frame.minY + 6, accuracy: 0.5, "the plate is not 6 under the top of the log")
        XCTAssertEqual(day.plate.frame.midX, log.frame.midX, accuracy: 0.5, "the plate is not in the middle of the log")
        XCTAssertGreaterThan(day.plate.frame.width, 0)
        XCTAssertFalse(day.plate.frame.intersects(header.frame) || day.plate.frame.intersects(bar.frame),
                       "the plate stands over what is around the log")
    }

    func testTheTopOfALogUpsideDownIsTheOldestRowItShows() {
        let rows = FloatingDayRows(count: 20)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        let table = UITableView(frame: CGRect(x: 0, y: 100, width: 390, height: 475), style: .plain)
        table.dataSource = rows
        table.rowHeight = 50
        table.estimatedRowHeight = 50
        table.register(UITableViewCell.self, forCellReuseIdentifier: FloatingDayRows.reuse)
        window.addSubview(table)
        window.isHidden = false
        self.window = window
        table.layoutIfNeeded()
        XCTAssertEqual(AirFloatingDay.topmostRow(of: table, in: window), 0, "the top of a log the right way up is its first row")

        table.transform = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: 0)
        table.layoutIfNeeded()
        XCTAssertEqual(table.indexPathsForVisibleRows?.map { $0.row }.max(), 9)
        XCTAssertEqual(AirFloatingDay.topmostRow(of: table, in: window), 9, "the top of a log upside down is the oldest row it shows")

        rows.count = 0
        table.reloadData()
        table.layoutIfNeeded()
        XCTAssertNil(AirFloatingDay.topmostRow(of: table, in: window), "a log with no row has none on top")
    }
}

/// Rows of 50 points for a table of AirFloatingDayTests.
private final class FloatingDayRows: NSObject, UITableViewDataSource {
    static let reuse = "row"
    var count: Int

    init(count: Int) {
        self.count = count
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        return tableView.dequeueReusableCell(withIdentifier: FloatingDayRows.reuse, for: indexPath)
    }
}

/**
 KHANDAQ (inbox #178, 21.12.2026; design/DESIGN.md "The floating day"): a group floats the day of the topmost message over
 the top of its log while the person moves it, as a conversation with one person does: in the words of its day marks, in
 the log's own frame 6 under its top edge, under the pinned strip and the card of Khandaq Community; the search in the
 header and the bar of Select in the place of the field stay clear of it. Opening the group, and a move the app makes,
 give the plate its day and leave it away. Before, a group had no floating day.
 */
final class GroupFloatingDayTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead: TimeInterval = 1_800_000_000
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []
    /// 1 and 5 November 2026 at noon UTC, its texts a minute apart: each day one date wherever the run is.
    private let firstDay: TimeInterval = 1_793_534_400
    private let secondDay: TimeInterval = 1_793_880_000

    override func tearDown() {
        if let search = screen?.messageSearchController, search.isActive {
            // The search goes away while the screen is still in its window (GroupSearchStepsTests).
            search.isActive = false
            settle(for: 0.6)
        }
        closeGroupScreen()
        super.tearDown()
    }

    func testTheDayOfTheTopmostMessageFloatsInTheWordsOfItsDayMark() throws {
        let (chat, realmManager) = try group()
        try inOneWrite(realmManager) {
            for line in 0..<50 {
                try store("Line \(line)", at: firstDay + TimeInterval(line * 60), in: chat, realmManager, peer: 7)
                try store("Reply \(line)", at: secondDay + TimeInterval(line * 60), in: chat, realmManager, peer: 8)
            }
        }
        let screen = try open(chat, realmManager)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        screen.visibleMessages = 100
        table.reloadData()
        table.layoutIfNeeded()
        let plate = screen.floatingDay.plate
        let newestDay = try XCTUnwrap(screen.daySeparatorString(forDisplayIndex: 49), "the newest day has no mark")
        let oldestDay = try XCTUnwrap(screen.daySeparatorString(forDisplayIndex: 99), "the oldest day has no mark")
        XCTAssertNotEqual(newestDay, oldestDay)

        // At the newest messages, as the group opens: the move the app makes gives the plate its day, and leaves it away.
        screen.scrollViewDidScroll(table)
        XCTAssertEqual(plate.label.text, newestDay, "the plate does not say the day on top as its mark in the log does")
        XCTAssertEqual(plate.alpha, 0, "the day came with a move the person did not make")
        screen.floatingDay.logMoved(day: screen.floatingDayWords(), byThePerson: true)
        XCTAssertEqual(plate.alpha, 1, "the day did not come with the person's move")

        // Far up the history: the day of the oldest messages.
        table.scrollToRow(at: IndexPath(row: 99, section: 0), at: .middle, animated: false)
        table.layoutIfNeeded()
        screen.scrollViewDidScroll(table)
        XCTAssertEqual(plate.label.text, oldestDay, "the plate did not follow the messages on top")

        // Where it stands: right over the log, in its frame, the search open in the header.
        screen.groupSearchButtonPressed()
        settle(for: 0.8)
        let search = try XCTUnwrap(screen.messageSearchController, "the button opened no search")
        XCTAssertTrue(search.isActive, "the search did not open")
        screen.view.layoutIfNeeded()
        let views = screen.view.subviews
        XCTAssertEqual(views.firstIndex(of: plate), views.firstIndex(of: table).map { $0 + 1 },
                       "the plate does not stand right over the log, under all else over it")
        XCTAssertEqual(plate.frame.minY, table.frame.minY + 6, accuracy: 0.5, "the plate is not 6 under the top of the log")
        XCTAssertEqual(plate.frame.midX, table.frame.midX, accuracy: 0.5, "the plate is not in the middle of the log")
        XCTAssertGreaterThanOrEqual(plate.frame.minY, screen.groupTopStack.frame.maxY, "the plate stands over the pinned strip")
        let field = search.searchBar.convert(search.searchBar.bounds, to: nil)
        XCTAssertLessThanOrEqual(field.maxY, plate.convert(plate.bounds, to: nil).minY, "the plate stands over the search")
        XCTAssertFalse(plate.frame.intersects(screen.editMessagesToolbar.frame), "the plate stands over the bar of Select")
    }

    func testAGroupWithNoMessageFloatsNoDay() throws {
        let (chat, realmManager) = try group()
        let screen = try open(chat, realmManager)
        settle(for: 0.3)
        let table = try XCTUnwrap(screen.tableView)
        screen.scrollViewDidScroll(table)
        screen.floatingDay.logMoved(day: screen.floatingDayWords(), byThePerson: true)
        XCTAssertNil(screen.floatingDayWords())
        XCTAssertEqual(screen.floatingDay.plate.alpha, 0, "a blank plate floats over a group with no message")
    }
}

/**
 KHANDAQ (inbox #178, 21.12.2026): the conversation with one person keeps its floating day (AirFloatingDay now, as a
 group): the day of the topmost message as its mark in the log says it, right over the log, 6 under its top edge, and a
 move the app makes leaves it away.
 */
final class PersonFloatingDayTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var screen: ChatPrivateController?
    private var window: UIWindow?
    /// 1 and 5 November 2026 at noon UTC, its texts a minute apart: each day one date wherever the run is.
    private let firstDay: TimeInterval = 1_793_534_400
    private let secondDay: TimeInterval = 1_793_880_000

    override func tearDown() {
        // The screen leaves its window first (closeGroupScreen), then goes: as it goes, its field ends the typing through
        // the submanagers it holds weakly.
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        screen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testTheDayOfTheTopmostMessageFloatsRightOverTheLog() throws {
        let screen = try conversation()
        let table = try XCTUnwrap(firstView(UITableView.self, in: screen.view), "the conversation has no log")
        let plate = screen.floatingDay.plate
        let newestDay = try XCTUnwrap(screen.daySeparatorString(forDisplayIndex: 29), "the newest day has no mark")

        screen.scrollViewDidScroll(table)
        XCTAssertEqual(plate.label.text, newestDay, "the plate does not say the day on top as its mark in the log does")
        XCTAssertEqual(plate.alpha, 0, "the day came with a move the person did not make")
        let views = screen.view.subviews
        XCTAssertEqual(views.firstIndex(of: plate), views.firstIndex(of: table).map { $0 + 1 },
                       "the plate does not stand right over the log, under all else over it")
        XCTAssertEqual(plate.frame.minY, table.frame.minY + 6, accuracy: 0.5, "the plate is not 6 under the top of the log")
        XCTAssertEqual(plate.frame.midX, table.frame.midX, accuracy: 0.5, "the plate is not in the middle of the log")
    }

    /// A conversation with Amina, 30 texts on 1 November and 30 on 5 November, all read, in a profile of the test's own
    /// made from the app's classes (OwnNodeConversationTests), in a window of the app's scene (PlayNextChainTests).
    private func conversation() throws -> ChatPrivateController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("floating-day-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "4C7C", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for line in 0..<60 {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = (line < 30 ? firstDay : secondDay) + TimeInterval((line % 30) * 60)
            message.sortTimestamp = message.dateInterval
            message.senderUniqueIdentifier = friend.uniqueIdentifier
            let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = "Line \(line)"
            messageText.isDelivered = true
            message.messageText = messageText
            realm.add(message)
        }
        chat.lastReadDateInterval = secondDay + 86_400
        try realm.commitWriteTransaction()

        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietConversationDelegate()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        kept += [realmManager, chats, objects, files, user, delegate]
        self.screen = screen
        let window: UIWindow
        if let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first {
            window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        }
        else {
            window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        }
        self.window = window
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        screen.view.layoutIfNeeded()
        return screen
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }
}

// MARK: - A row of the history nobody confirmed, on the screens (GRP-29)

/**
 KHANDAQ (owner, D3 of 22.12.2026; GRP-29, DESIGN-ngc-signed-history-sync.md section 13): a row of the history nobody
 confirmed on the screens of this device, with the members it knows, by the keys and the names of
 tools/relayed-rows/relayed_row_vectors.json. The line over its bubble names the author it claims with a question mark
 and the member that relayed it, by their names here and never by the name the row came with, and VoiceOver hears the
 question mark in words; the preview of a long press shows that line. Outside them (rule 5) the list of chats and a
 search say "Author not confirmed", and a reply to it and a forward of it name nobody. The rule, case by case:
 GroupRelayedRowLineTests.
 */
final class GroupRelayedRowLineScreenTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    private let aminaKey = String(repeating: "0A", count: 29) + "A1B2C3"
    private let yusufKey = String(repeating: "0B", count: 29) + "D4E5F6"
    private let oursKey = String(repeating: "0C", count: 29) + "E1E2E3"
    private let strangerKey = String(repeating: "0D", count: 29) + "7A8B9C"

    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        closeGroupScreen()
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    /// The line over the bubble of a text and of a picture names the author they claim with a question mark and the
    /// member that relayed them, by the names of the members list, never by the name a row came with; a key this device
    /// knows no name for says "Author not confirmed (via Yusuf)", and a row kept without the member that relayed it
    /// "Author not confirmed". VoiceOver hears the question mark in words. The line opens nobody, the tile is the plain
    /// one and the line has the meta colour of the bubble, as before.
    func testTheLineOverABubbleNamesWhomItClaimsAndWhoRelayedIt() throws {
        let (chat, realmManager) = try namedGroup()
        try member(peerId: 3, key: aminaKey, name: "Amina", in: chat, realmManager)
        try member(peerId: 5, key: yusufKey, name: "Yusuf", in: chat, realmManager)
        let claimed = try relayed("Salam", claims: aminaKey, came: "Teacher", via: yusufKey, at: lastRead - 2_400,
                                  in: chat, realmManager)
        let unknown = try relayed("Peace", claims: strangerKey, came: "Amina", via: yusufKey, at: lastRead - 1_800,
                                  in: chat, realmManager)
        let alone = try relayed("Hello", claims: aminaKey, came: "Amina", via: nil, at: lastRead - 1_200, in: chat,
                                realmManager)
        let picture = try storePicture(of: aminaKey, at: lastRead - 600, in: chat, realmManager, peer: 0, synced: true)
        try inOneWrite(realmManager) {
            picture.groupRelayerPubkey = yusufKey
        }
        let groups = CaptionGroups()
        groups.unconfirmed = [claimed.uniqueIdentifier, unknown.uniqueIdentifier, alone.uniqueIdentifier,
                              picture.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)

        let claimedLine = KhandaqNames.isolate("Amina") + "? (via " + KhandaqNames.isolate("Yusuf") + ")"
        let claimedSpoken = KhandaqNames.isolate("Amina") + ", author not confirmed, via "
            + KhandaqNames.isolate("Yusuf")
        let unknownLine = "Author not confirmed (via " + KhandaqNames.isolate("Yusuf") + ")"
        let unknownSpoken = "Author not confirmed, via " + KhandaqNames.isolate("Yusuf")
        let notConfirmed = String(localized: "air_group_author_unconfirmed")
        let rows: [(OCTMessageAbstract, String, String, String)] = [
            (claimed, claimedLine, claimedSpoken, "a text"),
            (unknown, unknownLine, unknownSpoken, "a text of a key nobody here names"),
            (alone, notConfirmed, notConfirmed, "a text kept without the member that relayed it"),
            (picture, claimedLine, claimedSpoken, "a picture"),
        ]
        for (row, line, spoken, what) in rows {
            let model = try configured(row, in: screen)
            XCTAssertEqual(model.authorText, line, what)
            XCTAssertEqual(model.spokenAuthor, spoken, what)
            XCTAssertNil(model.onAuthorTap, "\(what): the line opens a member")
            XCTAssertEqual(model.authorTile?.style, .unconfirmed, what)
            XCTAssertEqual(model.authorColor, KQColor.bubbleOtherMeta, what)
            XCTAssertTrue(try shownWords(of: row, in: screen).contains(line),
                          "\(what): the bubble does not show \(line)")
        }
        XCTAssertFalse(try shownWords(of: claimed, in: screen).contains { $0.contains("Teacher") },
                       "the bubble names the author by the name the row came with")
        let spokenEntry = try textCell(of: claimed, in: screen).accessibilityLabel ?? ""
        XCTAssertTrue(spokenEntry.hasPrefix(claimedSpoken), spokenEntry)
    }

    /// Whoever uses the device has no name in the line, over the bubble and in the preview of a long press, by the key
    /// the group gives them: toxcore does not list them yet, so the members list has no key of theirs, and a row of the
    /// list names that key.
    func testOurOwnKeyHasNoNameInTheLine() throws {
        let (chat, realmManager) = try namedGroup()
        try member(peerId: 3, key: aminaKey, name: "Amina", in: chat, realmManager)
        try member(peerId: 4, key: oursKey, name: "Karim", in: chat, realmManager)
        let ofOurs = try relayed("Salam", claims: oursKey, came: "Karim", via: aminaKey, at: lastRead - 600, in: chat,
                                 realmManager)
        let groups = CaptionGroups()
        groups.selfPublicKey = oursKey
        groups.unconfirmed = [ofOurs.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)

        XCTAssertNil(AirGroupMembers.selfKey(in: screen.groupMembers), "the members list has a key of ours")
        let line = "Author not confirmed (via " + KhandaqNames.isolate("Amina") + ")"
        XCTAssertEqual(try configured(ofOurs, in: screen).authorText, line, "the bubble")
        XCTAssertEqual(ChatPreviewController.entries(of: [ofOurs], in: chat, groups: groups).first?.author, line,
                       "the preview of a long press")
    }

    /// The preview of a long press shows the line its bubble shows, and VoiceOver hears it as over the bubble; a row
    /// kept without the member that relayed it still says "Author not confirmed" there.
    func testThePreviewOfALongPressShowsTheLineOfTheBubble() throws {
        let (chat, realmManager) = try namedGroup()
        try member(peerId: 3, key: aminaKey, name: "Amina", in: chat, realmManager)
        try member(peerId: 5, key: yusufKey, name: "Yusuf", in: chat, realmManager)
        let claimed = try relayed("Salam", claims: aminaKey, came: "Teacher", via: yusufKey, at: lastRead - 1_200,
                                  in: chat, realmManager)
        let alone = try relayed("Hello", claims: aminaKey, came: "Amina", via: nil, at: lastRead - 600, in: chat,
                                realmManager)
        let groups = CaptionGroups()
        groups.unconfirmed = [claimed.uniqueIdentifier, alone.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)

        let entries = ChatPreviewController.entries(of: [claimed, alone], in: chat, groups: groups)

        let notConfirmed = String(localized: "air_group_author_unconfirmed")
        XCTAssertEqual(entries.map { $0.author },
                       [KhandaqNames.isolate("Amina") + "? (via " + KhandaqNames.isolate("Yusuf") + ")", notConfirmed])
        XCTAssertEqual(entries.map { $0.spokenAuthor },
                       [KhandaqNames.isolate("Amina") + ", author not confirmed, via " + KhandaqNames.isolate("Yusuf"),
                        notConfirmed])
        XCTAssertEqual(entries.map { $0.tile }, [.unconfirmed, .unconfirmed])
        XCTAssertEqual(entries.map { $0.authorColor }, [KQColor.bubbleOtherMeta, KQColor.bubbleOtherMeta])
        XCTAssertEqual(entries.first?.author, try configured(claimed, in: screen).authorText,
                       "the preview shows another line than the bubble")

        // The bubble of the preview shows the line, and VoiceOver hears it in words there.
        let preview = ChatPreviewController(theme: ThemeAppearance.resolvedTheme(),
                                            title: ChatListContent.groupTitle(for: chat),
                                            tile: .group(initials: "G", tone: 0),
                                            photo: nil,
                                            entries: entries)
        preview.loadViewIfNeeded()
        func all<View: UIView>(_ type: View.Type, in view: UIView) -> [View] {
            return view.subviews.flatMap { subview -> [View] in
                ((subview as? View).map { [$0] } ?? []) + all(type, in: subview)
            }
        }
        let table = try XCTUnwrap(all(UITableView.self, in: preview.view).first, "the preview draws no list")
        let cell = preview.tableView(table, cellForRowAt: IndexPath(row: 0, section: 0))
        let shown = try XCTUnwrap(all(UILabel.self, in: cell).first { $0.text == entries.first?.author },
                                  "the bubble of the preview does not show the line")
        XCTAssertEqual(shown.accessibilityLabel, entries.first?.spokenAuthor,
                       "VoiceOver hears the line of the preview as it is written")
    }

    /// The list of chats and a search say "Author not confirmed" before the words of such a row, whoever relayed it,
    /// even when the name it came with is the one of the author it claims; once its author is confirmed they name them.
    func testTheListOfChatsAndASearchSayAuthorNotConfirmed() throws {
        let (chat, realmManager) = try namedGroup()
        try member(peerId: 3, key: aminaKey, name: "Amina", in: chat, realmManager)
        try member(peerId: 5, key: yusufKey, name: "Yusuf", in: chat, realmManager)
        let row = try relayed("Salam", claims: aminaKey, came: "Amina", via: yusufKey, at: lastRead - 600, in: chat,
                              realmManager)
        try inOneWrite(realmManager) {
            chat.lastMessage = row
        }
        let filter = AirFilter.current
        AirFilter.current = .all
        defer {
            AirFilter.current = filter
        }
        let groups = CaptionGroups()
        groups.realm = realmManager.realm
        groups.unconfirmed = [row.uniqueIdentifier]

        let notConfirmed = String(localized: "air_group_author_unconfirmed")
        XCTAssertEqual(try listAuthor(of: chat, realmManager, groups: groups), notConfirmed, "the list of chats")
        XCTAssertEqual(searchAuthor(of: "Salam", in: chat, realmManager, groups: groups), notConfirmed, "a search")

        groups.unconfirmed = []
        XCTAssertEqual(try listAuthor(of: chat, realmManager, groups: groups), "Amina", "the list of chats, confirmed")
        XCTAssertEqual(searchAuthor(of: "Salam", in: chat, realmManager, groups: groups), "Amina",
                       "a search, confirmed")
    }

    /// A reply to such a row and a forward of it name nobody, whatever its line names: the head of the reply carries no
    /// key and no name, and the header of the forward names nobody.
    func testAReplyAndAForwardOfARowNobodyConfirmedNameNobody() throws {
        let (chat, realmManager) = try namedGroup()
        try member(peerId: 3, key: aminaKey, name: "Amina", in: chat, realmManager)
        try member(peerId: 5, key: yusufKey, name: "Yusuf", in: chat, realmManager)
        let row = try relayed("Salam", claims: aminaKey, came: "Amina", via: yusufKey, at: lastRead - 600, in: chat,
                              realmManager)
        let groups = CaptionGroups()
        groups.unconfirmed = [row.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)
        XCTAssertEqual(try configured(row, in: screen).authorText,
                       KhandaqNames.isolate("Amina") + "? (via " + KhandaqNames.isolate("Yusuf") + ")")

        screen.startReply(to: row)
        let head = try XCTUnwrap(screen.replyController.pendingMeta, "no reply began")
        XCTAssertEqual(head.senderName, "", "the head of the reply names the author it claims")
        XCTAssertEqual(head.senderPubkeyTail, "", "the head of the reply carries the key it claims")

        let withholds = AirGroupTranscript.withholdsAuthor(of: row, in: chat, groups: groups)
        XCTAssertTrue(withholds)
        let source = MessageForwarder.forwardSource(of: row, ownName: "Karim", inSavedMessages: false, isGroup: true,
                                                    groupTitle: "Book club", withholdsAuthor: withholds,
                                                    friend: { _ in nil })
        let goes = try XCTUnwrap(MessageForwarder.forwardedText(row, source: source, toSaved: false))
        let header = try XCTUnwrap(goes.header, "a forward to people went without a header")
        let names = try XCTUnwrap(ForwardHeaders.parse(header + "\n" + goes.words), "the header is not read back").names
        XCTAssertEqual(names.first?.name, "", "the forward names the author it claims")
    }

    /// The gallery of the chat says "Author not confirmed" for the item of a file nobody confirmed, and VoiceOver says
    /// the same; a tap on it while its sender is offline says "its sender", as the note of its entry does. The item of
    /// a file whose author is proved names them, and so does a tap on it, as before (section 13, rule 5).
    func testTheGalleryNamesNobodyForAFileNobodyConfirmedAndNamesAProvedOnesAuthor() throws {
        let (chat, realmManager) = try namedGroup()
        try member(peerId: 3, key: aminaKey, name: "Amina", in: chat, realmManager)
        try member(peerId: 5, key: yusufKey, name: "Yusuf", in: chat, realmManager)
        let relayed = try relayedFile("garden.jpg", claims: aminaKey, came: "Teacher", via: yusufKey,
                                      at: lastRead - 1_200, in: chat, realmManager)
        let proved = try relayedFile("lesson.pdf", claims: yusufKey, came: "Yusuf", via: yusufKey, at: lastRead - 600,
                                     in: chat, realmManager)
        let groups = CaptionGroups()
        groups.unconfirmed = [relayed.uniqueIdentifier]
        let gallery = try openGallery(of: chat, realmManager, groups: groups)

        let notConfirmed = String(localized: "air_group_author_unconfirmed")
        let ofRelayed = try XCTUnwrap(gallery.entries.first { $0.messageId == relayed.uniqueIdentifier })
        let ofProved = try XCTUnwrap(gallery.entries.first { $0.messageId == proved.uniqueIdentifier })
        XCTAssertEqual(ofRelayed.author, notConfirmed, "the item of a file nobody confirmed")
        XCTAssertEqual(ofProved.author, "Yusuf", "the item of a file whose author is proved")
        let spoken = ChatGalleryWords.spoken(ofRelayed, day: "")
        XCTAssertTrue(spoken.contains(notConfirmed), spoken)
        XCTAssertFalse(spoken.contains("Amina") || spoken.contains("Teacher"), spoken)

        // Nobody of the group is online here: a tap asks nothing of anybody and says why.
        XCTAssertEqual(ofRelayed.state, .stopped)
        gallery.act(on: ofRelayed)
        XCTAssertTrue(groups.fetchedGroupFiles.isEmpty, "a file was asked of a sender who is away")
        XCTAssertTrue(shownTexts(in: gallery.view).contains(String(localized: "air_file_stopped_sender_offline")),
                      "\(shownTexts(in: gallery.view))")
        gallery.act(on: ofProved)
        let named = LargeFileRules.stoppedText(.senderOffline, sender: "Yusuf")
        XCTAssertTrue(shownTexts(in: gallery.view).contains(named), "\(shownTexts(in: gallery.view))")
    }

    /// The notes of a file nobody confirmed say "its sender", never the author it claims nor the name it came with: why
    /// it stopped, with its sender offline and with them online, and that a tap asked for it again and nothing came.
    /// Those of a file whose author is proved name them, as before (section 13, rule 5; docs/LARGE-FILES.md sections 10
    /// and 11.2).
    func testTheNotesOfAFileNobodyConfirmedSayItsSenderAndThoseOfAProvedOneNameItsAuthor() throws {
        let (chat, realmManager) = try namedGroup()
        try member(peerId: 3, key: aminaKey, name: "Amina", in: chat, realmManager)
        try member(peerId: 5, key: yusufKey, name: "Yusuf", in: chat, realmManager)
        let relayed = try relayedFile("garden.jpg", claims: aminaKey, came: "Teacher", via: yusufKey,
                                      at: lastRead - 1_200, in: chat, realmManager)
        let proved = try relayedFile("lesson.pdf", claims: yusufKey, came: "Yusuf", via: yusufKey, at: lastRead - 600,
                                     in: chat, realmManager)
        let groups = CaptionGroups()
        groups.unconfirmed = [relayed.uniqueIdentifier]
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.4)

        // The author it claims stands only in the line over its bubble (rule 2), and the name it came with nowhere.
        let claimedLine = KhandaqNames.isolate("Amina") + "? (via " + KhandaqNames.isolate("Yusuf") + ")"
        func assertNote(_ words: String, of row: OCTMessageAbstract, _ what: String,
                        file: StaticString = #file, line: UInt = #line) throws {
            let shown = try shownWords(of: row, in: screen)
            XCTAssertTrue(shown.contains(words), "\(what): \(shown)", file: file, line: line)
            let naming = shown.filter { $0.contains("Amina") || $0.contains("Teacher") }
            XCTAssertTrue(naming.allSatisfy { $0 == claimedLine }, "\(what): \(shown)", file: file, line: line)
        }
        // Nobody of the group is online here: each stopped with its sender offline.
        try assertNote(String(localized: "air_file_stopped_sender_offline"), of: relayed, "offline")
        try assertNote(LargeFileRules.stoppedText(.senderOffline, sender: "Yusuf"), of: proved, "offline, proved")

        // The author each claims is online: nothing came from them for a minute.
        groups.onlinePeers[chat.groupNumber] = [3, 5]
        try assertNote(String(localized: "air_file_stopped_silence"), of: relayed, "silence")
        try assertNote(LargeFileRules.stoppedText(.silence, sender: "Yusuf"), of: proved, "silence, proved")

        // A tap asked for each again and nothing came.
        groups.notSentAgainMessages = [relayed.uniqueIdentifier, proved.uniqueIdentifier]
        try assertNote(String(localized: "air_file_not_sent_again"), of: relayed, "not sent again")
        try assertNote(String(localized: "air_file_not_sent_again_format", "Yusuf"), of: proved,
                       "not sent again, proved")
    }

    // MARK: - Helpers

    /// A member of the group as objcTox keeps them.
    private func member(peerId: Int32, key: String, name: String, in chat: OCTChat,
                        _ realmManager: OCTRealmManager) throws {
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key
        realmManager.add(peer)
    }

    /// A text of the group the history brought, as objcTox keeps it: the author it claims and the name it came with on
    /// the text, and the member whose packet stored it on the row (nil: a row kept without them).
    private func relayed(_ words: String, claims key: String, came name: String, via relayer: String?,
                         at date: TimeInterval, in chat: OCTChat,
                         _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let message = try storeWords(words, of: key, at: date, in: chat, realmManager, peer: 0, synced: true)
        try inOneWrite(realmManager) {
            message.messageText?.groupPeerName = name
            message.groupRelayerPubkey = relayer?.uppercased()
        }
        return message
    }

    /// A file of the group the history brought, as objcTox keeps it: the author it claims and the name it came with on
    /// the file, the member whose packet stored it on the row. It stopped before it was whole: nothing of it is here.
    private func relayedFile(_ name: String, claims key: String, came peerName: String, via relayer: String?,
                             at date: TimeInterval, in chat: OCTChat,
                             _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileSize = 2048
        file.fileType = .canceled
        file.groupSenderPubkey = key.lowercased()
        file.groupPeerName = peerName
        file.groupMsgIdHashHex = UUID().uuidString.replacingOccurrences(of: "-", with: "")
            + String(repeating: "0", count: 32)
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = 0
        message.groupHistorySync = true
        message.groupRelayerPubkey = relayer?.uppercased()
        message.messageFile = file
        realmManager.add(message)
        return message
    }

    /// The gallery of `chat` (ChatAttachmentsController), opened from the conversation as the group's screen opens it,
    /// once it read the chat.
    private func openGallery(of chat: OCTChat, _ realmManager: OCTRealmManager,
                             groups: OCTSubmanagerGroupsMock) throws -> ChatAttachmentsController {
        let realm: RLMRealm = realmManager.realm
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        kept += [groups, objects]
        let gallery = ChatAttachmentsController(theme: ThemeAppearance.resolvedTheme(), chat: chat,
                                                submanagerObjects: objects)
        gallery.submanagerGroups = groups
        let navigation = UINavigationController(rootViewController: UIViewController())
        navigation.pushViewController(gallery, animated: false)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = navigation
        window.isHidden = false
        self.window = window
        navigation.view.layoutIfNeeded()
        let deadline = Date(timeIntervalSinceNow: 5)
        while !gallery.hasRead, Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(gallery.hasRead, "the gallery did not read the chat")
        return gallery
    }

    /// The words of the labels in `view`.
    private func shownTexts(in view: UIView) -> [String] {
        return [(view as? UILabel)?.text].compactMap { $0 } + view.subviews.flatMap { shownTexts(in: $0) }
    }

    /// The entry of `message` as the screen configures it for its row (ChatGroupController.configureGroupEntry).
    private func configured(_ message: OCTMessageAbstract,
                            in screen: ChatGroupController) throws -> ChatMovableDateCellModel {
        let model = ChatMovableDateCellModel()
        screen.configureGroupEntry(model, message: message, row: try row(of: message, in: screen).display)
        return model
    }

    /// The cell the table draws for the text `message`.
    private func textCell(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> AirEntryTextCell {
        let table = try XCTUnwrap(screen.tableView)
        let display = try row(of: message, in: screen).display
        let cell = screen.tableView(table, cellForRowAt: IndexPath(row: display, section: 0))
        return try XCTUnwrap(cell as? AirEntryTextCell, "the entry is not drawn as a text")
    }

    /// What the list of chats writes before the preview of the row of `chat`.
    private func listAuthor(of chat: OCTChat, _ realmManager: OCTRealmManager,
                            groups: OCTSubmanagerGroupsMock) throws -> String {
        let realm: RLMRealm = realmManager.realm
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(),
                                     tableView: UITableView(),
                                     submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                     submanagerGroups: groups,
                                     submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                     submanagerFriends: OCTSubmanagerFriendsMock())
        kept.append(list)
        for section in list.snapshot.sections {
            for case .entry(let entry) in section.items where entry.id == chat.uniqueIdentifier {
                return entry.previewAuthor
            }
        }
        XCTFail("the list of chats has no row of the group")
        return ""
    }

    /// What a search of the list of chats for `words` writes before the words of the message of `chat` it finds; nil
    /// when it finds none.
    private func searchAuthor(of words: String, in chat: OCTChat, _ realmManager: OCTRealmManager,
                              groups: OCTSubmanagerGroupsMock) -> String? {
        let outcome = GlobalChatSearch.run(query: words,
                                           submanagerObjects: OCTSubmanagerObjectsMock(realm: realmManager.realm),
                                           submanagerGroups: groups)
        return outcome.messages.first { $0.chat.uniqueIdentifier == chat.uniqueIdentifier }?.author
    }
}

/// KHANDAQ (MSG-46): the members of the tests of who reacted when, by role, as the group of the class has them: the
/// author of its text, and a member who reacted to it first.
private extension GroupWhoReactedTests {
    var authorKey: String { return bilalKey }
    var memberKey: String { return aminaKey }
}

/**
 KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): the caption of a file of ours in a group that did not go
 with its file (one with no room in the fields, or one written after the first BEGIN of its file went) says "not sent"
 under its words, with the alert mark, in the danger ink, and VoiceOver says so right after its words; a row of it that
 stands on its own takes the mark of a message that failed, and the row of the group in the list of chats shows no
 mark for it. A caption that went in the fields, or as texts, says nothing more. With the switch of the fields off,
 every bubble, every word VoiceOver says and every mark is as before.
 */
final class GroupCaptionNotSentMarkTests: XCTestCase, GroupScreenTesting {
    fileprivate let lastRead = Date().timeIntervalSince1970
    fileprivate var directories: [URL] = []
    fileprivate var window: UIWindow?
    fileprivate var screen: ChatGroupController?
    fileprivate var kept: [AnyObject] = []

    private var notSent: String {
        return String(localized: "air_delivery_failed")
    }

    override func tearDown() {
        closeGroupScreen()
        super.tearDown()
    }

    func testOurCaptionThatDidNotGoSaysNotSentUnderItsPhotoAndItsNextRowTakesTheFailedMark() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        let first = try store("At the lake", at: lastRead - 39, in: chat, realmManager)
        let second = try store("And the boats", at: lastRead - 38, in: chat, realmManager)
        try mark([first, second], of: photo, tail: Data(), in: realmManager)
        let groups = OCTSubmanagerGroupsMock()
        groups.groupCaptionFieldsSend = true
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)

        try assertCaption(first, of: photo, in: screen, "a caption that did not go")
        let cell = try entryCell(of: photo, in: screen)
        let drawn = try drawnWords(in: cell, holding: "At the lake")
        try assertNotSentLine(in: drawn, after: "At the lake")
        XCTAssertTrue(spokenValue(of: cell).contains("At the lake" + SpokenJoin.current.parts + notSent),
                      "VoiceOver does not say it after its words: \(spokenValue(of: cell))")
        XCTAssertEqual(try markStatus(of: second, in: screen), .failed, "the next row of the caption")
        XCTAssertNotEqual(try markStatus(of: photo, in: screen), .failed, "the photo went")
    }

    func testACaptionThatWentInTheFieldsOrAsTextsSaysNothingMore() throws {
        let (chat, realmManager) = try group()
        let fields = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        let inFields = try store("In the fields", at: lastRead - 39, in: chat, realmManager)
        try mark([inFields], of: fields, tail: Data(repeating: 0x3C, count: 32), in: realmManager)
        let texts = try storePicture(of: nil, at: lastRead - 20, in: chat, realmManager, peer: 0)
        let asTexts = try store("As texts", at: lastRead - 19, in: chat, realmManager, messageId: 51)
        try way(Data(), of: texts, in: realmManager)
        let groups = OCTSubmanagerGroupsMock()
        groups.groupCaptionFieldsSend = true
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)

        for (photo, caption, words) in [(fields, inFields, "In the fields"), (texts, asTexts, "As texts")] {
            try assertCaption(caption, of: photo, in: screen, words)
            let cell = try entryCell(of: photo, in: screen)
            XCTAssertFalse(try drawnWords(in: cell, holding: words).string.contains(notSent), "\(words): not sent is drawn")
            XCTAssertFalse(spokenValue(of: cell).contains(notSent), "\(words): not sent is said")
        }
    }

    func testWithTheSwitchOffACaptionThatDidNotGoIsDrawnSpokenAndMarkedAsBefore() throws {
        let (chat, realmManager) = try group()
        // A text of ours first: neither photo begins the day, whose mark VoiceOver says with its first row.
        _ = try store("Good morning", at: lastRead - 41, in: chat, realmManager)
        let marked = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        let markedFirst = try store("At the lake", at: lastRead - 39, in: chat, realmManager)
        let markedSecond = try store("And the boats", at: lastRead - 38, in: chat, realmManager)
        try mark([markedFirst, markedSecond], of: marked, tail: Data(), in: realmManager)
        let plain = try storePicture(of: nil, at: lastRead - 20, in: chat, realmManager, peer: 0)
        _ = try store("At the lake", at: lastRead - 19, in: chat, realmManager)
        let plainSecond = try store("And the boats", at: lastRead - 18, in: chat, realmManager)
        let screen = try open(chat, realmManager)
        settle(for: 0.6)

        let markedCell = try entryCell(of: marked, in: screen)
        let plainCell = try entryCell(of: plain, in: screen)
        let markedWords = try drawnWords(in: markedCell, holding: "At the lake").string
        XCTAssertFalse(markedWords.contains(notSent), "not sent is drawn with the switch off")
        XCTAssertEqual(markedWords, try drawnWords(in: plainCell, holding: "At the lake").string)
        XCTAssertEqual(spokenValue(of: markedCell), spokenValue(of: plainCell))
        XCTAssertEqual(try markStatus(of: markedSecond, in: screen), try markStatus(of: plainSecond, in: screen))
        XCTAssertEqual(try markStatus(of: markedSecond, in: screen), .sent)
    }

    func testOurAlbumWhoseCaptionDidNotGoSaysNotSentUnderIt() throws {
        let (chat, realmManager) = try group()
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        var items: [OCTMessageAbstract] = []
        for (index, id) in plan.itemIds.enumerated() {
            items.append(try storePicture(of: nil, at: lastRead - 40 + TimeInterval(index), in: chat, realmManager, id: id,
                                          peer: 0))
        }
        let caption = try store("The garden", at: lastRead - 38, in: chat, realmManager)
        try mark([caption], of: try XCTUnwrap(items.last), tail: Data(), in: realmManager)
        let groups = OCTSubmanagerGroupsMock()
        groups.groupCaptionFieldsSend = true
        let screen = try open(chat, realmManager, groups: groups)
        settle(for: 0.6)

        let table = try XCTUnwrap(screen.tableView)
        let cell = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).lazy.compactMap {
            screen.tableView(table, cellForRowAt: IndexPath(row: $0, section: 0)) as? ChatAlbumCell
        }.first, "the feed has no album")
        try assertNotSentLine(in: try drawnWords(in: cell, holding: "The garden"), after: "The garden")
        XCTAssertTrue(spokenValue(of: cell).contains("The garden" + SpokenJoin.current.parts + notSent),
                      "VoiceOver does not say it after its words: \(spokenValue(of: cell))")
    }

    func testTheMarkOfARowOfSuchACaptionIsFailedOnlyWhileTheSwitchIsOnAndTheListShowsNone() throws {
        let (chat, realmManager) = try group()
        let photo = try storePicture(of: nil, at: lastRead - 40, in: chat, realmManager, peer: 0)
        let row = try store("At the lake", at: lastRead - 39, in: chat, realmManager)
        try mark([row], of: photo, tail: Data(), in: realmManager)
        let fields = try storePicture(of: nil, at: lastRead - 30, in: chat, realmManager, peer: 0)
        let inFields = try store("In the fields", at: lastRead - 29, in: chat, realmManager)
        try mark([inFields], of: fields, tail: Data(repeating: 0x3C, count: 32), in: realmManager)
        let text = try store("A text", at: lastRead - 20, in: chat, realmManager, messageId: 52)
        let member = String(repeating: "A1", count: 32)
        let theirs = try storePicture(of: member, at: lastRead - 10, in: chat, realmManager)
        let theirRow = try storeWords("Theirs", of: member, at: lastRead - 9, in: chat, realmManager)
        try mark([theirRow], of: theirs, tail: Data(repeating: 0x5A, count: 32), in: realmManager)

        XCTAssertTrue(BeginCaptionRows.didNotGo(row))
        XCTAssertFalse(BeginCaptionRows.didNotGo(inFields), "a caption in the fields")
        XCTAssertFalse(BeginCaptionRows.didNotGo(text), "a text")
        XCTAssertFalse(BeginCaptionRows.didNotGo(theirRow), "a member's caption")
        XCTAssertFalse(BeginCaptionRows.didNotGo(photo), "the file")
        XCTAssertFalse(BeginCaptionRows.didNotGo(nil))
        XCTAssertEqual(AirGroupTranscript.status(ofOwnText: row, captionFieldsOn: true), .failed)
        XCTAssertEqual(AirGroupTranscript.status(ofOwnText: row, captionFieldsOn: false), .sent, "with the switch off")
        XCTAssertEqual(AirGroupTranscript.status(ofOwnText: inFields, captionFieldsOn: true), .sent)
        XCTAssertEqual(AirGroupTranscript.status(ofOwnText: text, captionFieldsOn: true), .sent)
        XCTAssertNil(AirListDataSource.groupDelivery(of: row, captionFieldsOn: true), "the list marks it")
        XCTAssertEqual(AirListDataSource.groupDelivery(of: row, captionFieldsOn: false), .sent, "with the switch off")
        XCTAssertEqual(AirListDataSource.groupDelivery(of: inFields, captionFieldsOn: true), .sent)

        // Its file gone, it is a text of ours as before.
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        realm.delete(photo)
        try realm.commitWriteTransaction()
        XCTAssertFalse(BeginCaptionRows.didNotGo(row), "its file is gone")
        XCTAssertEqual(AirGroupTranscript.status(ofOwnText: row, captionFieldsOn: true), .sent)
    }

    // MARK: - Helpers

    /// `rows` of the caption of `file` with the marks a way writes (OCTRealmManager writeOwnCaptionWayOfFileRow): each
    /// with the mark of its file, nothing to send, delivered; `tail` on the file's row: empty for a caption that did
    /// not go, 32 bytes for the fields.
    private func mark(_ rows: [OCTMessageAbstract], of file: OCTMessageAbstract, tail: Data,
                      in realmManager: OCTRealmManager) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for row in rows {
            row.beginCaptionOf = file.uniqueIdentifier
            row.groupPendingSend = false
            row.messageText?.isDelivered = true
        }
        file.messageFile?.beginCaptionTail = tail
        try realm.commitWriteTransaction()
    }

    /// The way `tail` on the row of `file` alone, as the way of texts writes it.
    private func way(_ tail: Data, of file: OCTMessageAbstract, in realmManager: OCTRealmManager) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        file.messageFile?.beginCaptionTail = tail
        try realm.commitWriteTransaction()
    }

    /// The cell of the entry of `message`, as the feed makes it.
    private func entryCell(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> UITableViewCell {
        let table = try XCTUnwrap(screen.tableView)
        return screen.tableView(table, cellForRowAt: IndexPath(row: try row(of: message, in: screen).display, section: 0))
    }

    /// The words a text view of `cell` draws, the one that holds `words`, with their inks and marks.
    private func drawnWords(in cell: UIView, holding words: String) throws -> NSAttributedString {
        func texts(_ view: UIView) -> [NSAttributedString] {
            return [(view as? UITextView)?.attributedText].compactMap { $0 } + view.subviews.flatMap(texts)
        }
        return try XCTUnwrap(texts(cell).first { $0.string.contains(words) }, "no text view draws \(words)")
    }

    /// What VoiceOver says of the entry of `cell` after who and when.
    private func spokenValue(of cell: UITableViewCell) -> String {
        return (cell.accessibilityElements?.first as? UIAccessibilityElement)?.accessibilityValue ?? ""
    }

    /// The mark of the entry of `message`.
    private func markStatus(of message: OCTMessageAbstract, in screen: ChatGroupController) throws -> AirEntryStatus {
        let cell = try XCTUnwrap(try entryCell(of: message, in: screen) as? ChatMovableDateCell, "no entry of the message")
        return try XCTUnwrap(cell.bubbleEntry, "the entry has no bubble").mark.status
    }

    /// "not sent" on a line of its own after `words`, in the danger ink and the type of a caption, the alert mark before
    /// it.
    private func assertNotSentLine(in drawn: NSAttributedString, after words: String,
                                   file: StaticString = #filePath, line: UInt = #line) throws {
        let text = drawn.string as NSString
        let wordsAt = text.range(of: words)
        let notSentAt = text.range(of: notSent, options: .backwards)
        guard wordsAt.location != NSNotFound, notSentAt.location != NSNotFound, notSentAt.location > NSMaxRange(wordsAt) else {
            XCTFail("not sent is not drawn after \(words): \(drawn.string)", file: file, line: line)
            return
        }
        let gap = NSRange(location: NSMaxRange(wordsAt), length: notSentAt.location - NSMaxRange(wordsAt))
        XCTAssertTrue(text.substring(with: gap).hasPrefix("\n"), "not sent is not on a line of its own", file: file, line: line)
        let ink = drawn.attribute(.foregroundColor, at: notSentAt.location, effectiveRange: nil) as? UIColor
        XCTAssertTrue(ink === KQColor.danger, "not sent is not in the danger ink", file: file, line: line)
        let font = try XCTUnwrap(drawn.attribute(.font, at: notSentAt.location, effectiveRange: nil) as? UIFont,
                                 file: file, line: line)
        XCTAssertEqual(font.pointSize, KQFont.font(.caption).pointSize, "not sent is not in the type of a caption",
                       file: file, line: line)
        var marks = 0
        drawn.enumerateAttribute(.attachment, in: gap, options: []) { value, _, _ in
            if let mark = value as? NSTextAttachment, let image = mark.image, image.size.width > 1 {
                marks += 1
            }
        }
        XCTAssertEqual(marks, 1, "no alert mark before not sent", file: file, line: line)
    }
}
