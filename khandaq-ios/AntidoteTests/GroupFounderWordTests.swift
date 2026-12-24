// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.2): the founder's word on an admin's device (OCTGroupFounderWord),
 with toxcore, the clock and the main thread played here (FounderWordWorld). A word that we are its admin is asked about
 by member proof, of the key that toxcore gives as the group's founder, and stands on its contact's yes within 10 s; a
 no, no answer, a word taken back and its contact gone offline take it away (rules 50 and 51). While it stands, a change
 of role goes to that contact as a why 07 with a nonce, and its why 08 says what came of it, or 10 s say that the
 founder did not answer (rule 52). A word that comes before toxcore lists the founder waits for it, one for a group,
 while its contact is online and for 10 minutes at most, and is checked again from the start; a group left or deleted
 takes the words away, a new session holds none of the last one's, and a word from no contact or about a group not held
 is dropped at once. What rule 58 drops changes nothing. As Android's GroupFounderWordTest; where the app meets toxcore
 is read in GroupModerationWiringTests and run in GroupFounderWordStoreTests.
 */
final class GroupFounderWordTests: XCTestCase {
    static let group = GroupModerationRuntimeTests.group
    /// The key in the group of the peer that toxcore gives as its founder.
    static let founder = GroupModerationRuntimeTests.founder
    /// A member, with letters in their key.
    static let member = String(repeating: "C3D4E5F6A7B8C9D0", count: 4)
    /// The contact that gives the word, and another one.
    static let f = "F0E1D2C3B4A5968778695A4B3C2D1E0FF0E1D2C3B4A5968778695A4B3C2D1E0F"
    static let other = "0F1E2D3C4B5A69788796A5B4C3D2E1F00F1E2D3C4B5A69788796A5B4C3D2E1F0"
    static let fn: OCTToxFriendNumber = 5
    static let otherFn: OCTToxFriendNumber = 6
    static let groupNumber: UInt32 = 3

    private var tox = FounderWordWorld()
    private var word: OCTGroupFounderWord!
    private var told: [OCTGroupFounderWordOutcome] = []
    /// Each outcome told, and whether it came by the platform's main thread.
    private var toldOnMain: [Bool] = []

    private var answer: (OCTGroupFounderWordOutcome) -> Void {
        return { [unowned self] outcome in
            self.told.append(outcome)
            self.toldOnMain.append(self.tox.inMain)
        }
    }

    override func setUp() {
        super.setUp()
        tox = FounderWordWorld()
        tox.friends[Self.fn] = Self.f
        tox.friends[Self.otherFn] = Self.other
        tox.groups[Self.group] = Self.groupNumber
        tox.founders[Self.groupNumber] = Self.founder
        word = OCTGroupFounderWord(platform: tox)
        told = []
        toldOnMain = []
    }

    override func tearDown() {
        word = nil
        super.tearDown()
    }

    // MARK: - The word (rules 50 and 51)

    func testAWordThatWeAreItsAdminIsAskedAboutAndStandsOnTheYesOfItsContact() throws {
        XCTAssertTrue(receive(Self.fn, wordPacket(1)))
        XCTAssertEqual(tox.sent.count, 1, "one question of member proof, to the contact of the word")
        XCTAssertEqual(try sent(0).friendNumber, Self.fn)
        let question = try XCTUnwrap(Self.proof(try sent(0).packet))
        XCTAssertEqual(question.why, .question)
        XCTAssertEqual(question.subject, founderSubject, "about the key that toxcore gives as the founder")
        XCTAssertFalse(word.stands(chatId: Self.group), "not before the yes")

        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertTrue(word.stands(chatId: Self.group))
        XCTAssertTrue(word.stands(chatId: Self.group.lowercased()), "by the group's id in any case")
        XCTAssertFalse(word.stands(chatId: GroupModerationRuntimeTests.newcomer), "another group")
        XCTAssertFalse(word.stands(chatId: nil))
    }

    func testANoOrNoAnswerIn10SDropsTheWord() {
        receive(Self.fn, wordPacket(1))
        word.answered(contact: Self.f, subject: founderSubject, yes: false)
        XCTAssertFalse(word.stands(chatId: Self.group))
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertFalse(word.stands(chatId: Self.group), "a yes after the no asks nothing and makes nothing stand")

        receive(Self.fn, wordPacket(1))
        tox.advance(10_000)
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertFalse(word.stands(chatId: Self.group), "a yes past 10 s")

        receive(Self.fn, wordPacket(1))
        tox.advance(9_999)
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertTrue(word.stands(chatId: Self.group), "a yes within 10 s")
        XCTAssertEqual(kOCTGroupModerationWordCheckSeconds, 10)
    }

    func testAWordTakenBackOrItsContactGoneOfflineTakesTheItemsAway() {
        stand()
        receive(Self.fn, wordPacket(0))
        XCTAssertFalse(word.stands(chatId: Self.group), "you are no longer my admin")
        XCTAssertEqual(tox.sent.count, 1, "a word that we are not its admin asks nothing")

        stand()
        word.contactWent(Self.f.lowercased())
        XCTAssertFalse(word.stands(chatId: Self.group))
        // The question out goes with its contact too: a yes after it makes nothing stand.
        receive(Self.fn, wordPacket(1))
        word.contactWent(Self.f)
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertFalse(word.stands(chatId: Self.group), "the question out went with its contact")

        // The word of another contact does not take away the one that stands, nor does it going offline, its no, or no
        // answer to the question about it.
        stand()
        receive(Self.otherFn, wordPacket(0))
        word.contactWent(Self.other)
        word.contactWent(nil)
        XCTAssertTrue(word.stands(chatId: Self.group))
        receive(Self.otherFn, wordPacket(1))
        word.answered(contact: Self.other, subject: founderSubject, yes: false)
        receive(Self.otherFn, wordPacket(1))
        tox.advance(10_000)
        XCTAssertTrue(word.stands(chatId: Self.group))
    }

    func testAWordThatComesBeforeItsFounderIsListedWaitsAndIsCheckedAgainFromTheStart() {
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        XCTAssertTrue(tox.sent.isEmpty, "no founder that toxcore lists: nothing to ask about yet")
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertFalse(word.stands(chatId: Self.group))
        // A peer of another group joins, though toxcore lists that group's founder, and one of the group while toxcore
        // still lists none of it: nothing yet, and the word still waits.
        tox.founders[Self.groupNumber + 1] = Self.member
        word.peerCame(groupNumber: Self.groupNumber + 1)
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertTrue(tox.sent.isEmpty)
        tox.founders[Self.groupNumber + 1] = nil
        // The founder joins: the word is asked about now, once, and stands on the yes alone.
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertEqual(tox.sent.count, 1)
        XCTAssertEqual(tox.sent.first?.friendNumber, Self.fn)
        XCTAssertFalse(word.stands(chatId: Self.group), "not before the yes")
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertEqual(tox.sent.count, 1)
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertTrue(word.stands(chatId: Self.group))

        // From the start: a contact that is one no longer, or a group no longer held, asks nothing, and the word that
        // waited is gone.
        word.contactWent(Self.f)
        tox.sent.removeAll()
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        tox.friends[Self.fn] = nil
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        tox.friends[Self.fn] = Self.f
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertTrue(tox.sent.isEmpty, "no longer a contact")
        // A join of any group drops it, not only one of its own.
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        tox.friends[Self.fn] = nil
        word.peerCame(groupNumber: Self.groupNumber + 1)
        tox.friends[Self.fn] = Self.f
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertTrue(tox.sent.isEmpty, "a join of another group while it was no contact")
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        tox.groups.removeAll()
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        tox.groups[Self.group] = Self.groupNumber
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertTrue(tox.sent.isEmpty, "the group no longer held")
        XCTAssertFalse(word.stands(chatId: Self.group))

        // A word that waits goes with its contact, and with the word taken back.
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        word.contactWent(Self.f)
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertTrue(tox.sent.isEmpty)
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        receive(Self.fn, wordPacket(0))
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertTrue(tox.sent.isEmpty)
        XCTAssertFalse(word.stands(chatId: Self.group))
    }

    func testAWordFromNoContactOrAboutAGroupThatWeDoNotHoldIsDroppedAtOnce() {
        tox.groups.removeAll()
        receive(Self.fn, wordPacket(1))
        tox.groups[Self.group] = Self.groupNumber
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertTrue(tox.sent.isEmpty, "nothing waited for the group")

        tox.founders.removeAll()
        receive(99, wordPacket(1))
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertTrue(tox.sent.isEmpty, "nothing waited for the founder")
        XCTAssertFalse(word.stands(chatId: Self.group))
    }

    func testOneWordWaitsForAGroupAndANewerOneTakesItsPlace() {
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        receive(Self.otherFn, wordPacket(1))
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertEqual(tox.sent.count, 1, "the newer word alone is asked about")
        XCTAssertEqual(tox.sent.first?.friendNumber, Self.otherFn)
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertFalse(word.stands(chatId: Self.group))
        word.answered(contact: Self.other, subject: founderSubject, yes: true)
        XCTAssertTrue(word.stands(chatId: Self.group))

        // Another contact taking its word back leaves the one that waits.
        word.contactWent(Self.other)
        XCTAssertFalse(word.stands(chatId: Self.group))
        tox.sent.removeAll()
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        receive(Self.otherFn, wordPacket(0))
        word.contactWent(Self.other)
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertEqual(tox.sent.count, 1)
        XCTAssertEqual(tox.sent.first?.friendNumber, Self.fn)
    }

    /// A newer word takes the place of the one that waits also when its founder is there and it is asked at once.
    func testANewerWordAskedAboutAtOnceTakesThePlaceOfTheOneThatWaits() {
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        // toxcore gives the founder before a join is told: the newer word is asked about at once.
        tox.founders[Self.groupNumber] = Self.founder
        receive(Self.otherFn, wordPacket(1))
        XCTAssertEqual(tox.sent.count, 1)
        XCTAssertEqual(tox.sent.first?.friendNumber, Self.otherFn)
        // A join after it asks the older contact nothing: its word went.
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertEqual(tox.sent.count, 1)
    }

    func testAWordThatWaitsGoes10MinutesAfterItCame() {
        XCTAssertEqual(kOCTGroupFounderWordWaitSeconds, 600)
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        tox.advance(600_000)
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertTrue(tox.sent.isEmpty, "past its 10 minutes")
        XCTAssertFalse(word.stands(chatId: Self.group))

        // Within them it is asked about; a newer word waits 10 minutes of its own.
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        tox.advance(300_000)
        receive(Self.fn, wordPacket(1))
        tox.advance(599_999)
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertEqual(tox.sent.count, 1)
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertTrue(word.stands(chatId: Self.group))
        // The word that stands is held while its contact is online, past the minutes of the one that waited.
        tox.advance(600_000)
        XCTAssertTrue(word.stands(chatId: Self.group))
    }

    func testAGroupLeftOrDeletedTakesTheWordsAwayAndANewSessionHoldsNoneOfTheLastOnes() {
        // A word that waits and one that stands go with their group.
        tox.founders.removeAll()
        receive(Self.fn, wordPacket(1))
        word.groupGone(chatId: Self.group.lowercased())
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        XCTAssertTrue(tox.sent.isEmpty)
        stand()
        word.groupGone(chatId: Self.group)
        XCTAssertFalse(word.stands(chatId: Self.group))
        // A question out when the group goes makes nothing stand.
        receive(Self.fn, wordPacket(1))
        word.groupGone(chatId: Self.group)
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertFalse(word.stands(chatId: Self.group))
        // Another group going takes nothing of this one.
        stand()
        word.groupGone(chatId: GroupModerationRuntimeTests.newcomer)
        word.groupGone(chatId: nil)
        XCTAssertTrue(word.stands(chatId: Self.group))

        // A new session is a new groups submanager, with a word of its own: the last one's word goes with it, and what
        // it waited for, asked about or asked of the founder comes to nothing more.
        weak var last: OCTGroupFounderWord?
        last = word
        autoreleasepool {
            tox.sent.removeAll()
            tox.nonces = [5]
            word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
            receive(Self.fn, wordPacket(1))
            tox.founders.removeAll()
            receive(Self.otherFn, wordPacket(1))
            XCTAssertEqual(tox.sent.count, 2, "the change of role and the question about the founder")
            word = OCTGroupFounderWord(platform: tox)
        }
        XCTAssertNil(last, "the word of the last session stayed")
        tox.advance(600_000)
        XCTAssertTrue(told.isEmpty, "a change of role asked in the last session was told")
        XCTAssertFalse(word.stands(chatId: Self.group))
        tox.founders[Self.groupNumber] = Self.founder
        word.peerCame(groupNumber: Self.groupNumber)
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertEqual(tox.sent.count, 2, "the word that waited in the last session was asked about")
        XCTAssertFalse(word.stands(chatId: Self.group))
    }

    func testAWordGivenAgainIsAskedAboutAgainAndTheOneThatStandsStaysUntilTheAnswer() {
        stand()
        receive(Self.fn, wordPacket(1))
        XCTAssertEqual(tox.sent.count, 2)
        XCTAssertTrue(word.stands(chatId: Self.group))
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertTrue(word.stands(chatId: Self.group))
        receive(Self.fn, wordPacket(1))
        word.answered(contact: Self.f, subject: founderSubject, yes: false)
        XCTAssertFalse(word.stands(chatId: Self.group), "the no of the new question drops it")
    }

    func testTheYesOfAnotherContactOrAboutAnotherKeyMakesNothingStand() {
        receive(Self.fn, wordPacket(1))
        word.answered(contact: Self.other, subject: founderSubject, yes: true)
        XCTAssertFalse(word.stands(chatId: Self.group))
        word.answered(contact: Self.f, subject: OCTGroupMemberProof.subject(chatIdHex: Self.group, memberPublicKeyHex: Self.member),
                      yes: true)
        word.answered(contact: Self.f, subject: nil, yes: true)
        word.answered(contact: nil, subject: founderSubject, yes: true)
        XCTAssertFalse(word.stands(chatId: Self.group))
        word.answered(contact: Self.f.lowercased(), subject: founderSubject, yes: true)
        XCTAssertTrue(word.stands(chatId: Self.group), "the wait went on")
    }

    func testTheFoundersPacketsAreReadHereAndRule58DropsChangeNothing() throws {
        // Why 06, 07 and 08 are the word's, whatever came of them; why 01 to 05 and other packets are not.
        XCTAssertTrue(receive(Self.fn, OCTGroupModeration.roleAskPacket(chatId: chatId, member: Self.bytes(Self.member), role: 1,
                                                                         nonce: 7)))
        XCTAssertTrue(receive(Self.fn, OCTGroupModeration.resultPacket(nonce: 7, result: 0)))
        let proof = try XCTUnwrap(OCTGroupMemberProof.packet(why: .yes, subject: founderSubject))
        XCTAssertFalse(receive(Self.fn, proof))
        var invite = wordPacket(1)
        invite[4] = 0x01
        XCTAssertFalse(receive(Self.fn, invite))
        var other = wordPacket(1)
        other[0] = 0xA1
        XCTAssertFalse(receive(Self.fn, other))
        XCTAssertFalse(word.packet(nil, friendNumber: Self.fn))
        XCTAssertFalse(receive(Self.fn, Data()))
        XCTAssertTrue(tox.sent.isEmpty, "a why 07 asks nothing of an app")

        // A word of another length, or whose admin is neither 00 nor 01, asks nothing.
        let longer = wordPacket(1) + Data([0])
        XCTAssertTrue(receive(Self.fn, longer))
        let shorter = Data(wordPacket(1).dropLast())
        XCTAssertTrue(receive(Self.fn, shorter))
        XCTAssertTrue(receive(Self.fn, wordPacket(2)))
        XCTAssertTrue(tox.sent.isEmpty)
        // Nor does one from a number that is no friend.
        XCTAssertTrue(receive(99, wordPacket(1)))
        XCTAssertTrue(tox.sent.isEmpty)
        // toxcore's length is the packet's (OCTTox hands over that many bytes, GroupModerationWiringTests): one that
        // holds.
        XCTAssertTrue(receive(Self.fn, wordPacket(1)))
        XCTAssertEqual(tox.sent.count, 1)

        // A word dropped does not take away the one that stands.
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertTrue(word.stands(chatId: Self.group))
        receive(Self.fn, wordPacket(2))
        receive(Self.fn, longer)
        XCTAssertTrue(word.stands(chatId: Self.group))
    }

    // MARK: - A change of role asked (rule 52)

    func testAChangeOfRoleGoesToTheFoundersContactWithANonceAndItsAnswerIsToldOnce() throws {
        stand()
        tox.nonces = [0xFFFF_FFF0]
        word.ask(chatId: Self.group.lowercased(), member: Self.member.lowercased(), role: OCTToxGroupRole.moderator.rawValue,
                 answer: answer)
        XCTAssertEqual(tox.sent.count, 2)
        let asked = try sent(1)
        XCTAssertEqual(asked.friendNumber, Self.fn)
        let read = OCTGroupModeration.readProof(asked.packet)
        XCTAssertFalse(read.dropped)
        XCTAssertEqual(read.why, OCTGroupModerationWhy.roleAsk.rawValue)
        XCTAssertEqual(read.chatId, chatId)
        XCTAssertEqual(read.member, Self.bytes(Self.member))
        XCTAssertEqual(read.role, 1)
        XCTAssertEqual(read.nonce, 0xFFFF_FFF0)
        XCTAssertTrue(told.isEmpty, "nothing before the answer")

        receive(Self.fn, OCTGroupModeration.resultPacket(nonce: 0xFFFF_FFF0, result: 0))
        XCTAssertEqual(told, [.done])
        XCTAssertEqual(toldOnMain, [true], "on the main thread")
        // The same answer again, and the end of the wait, tell nothing more.
        receive(Self.fn, OCTGroupModeration.resultPacket(nonce: 0xFFFF_FFF0, result: 0))
        tox.advance(10_000)
        XCTAssertEqual(told.count, 1)
    }

    func testTheAnswersOfTheFounderAreToldAsRule52Says() throws {
        stand()
        let values: [UInt8] = [0, 1, 2, 3, 4, 5, 6, 7, 255]
        let outcomes: [OCTGroupFounderWordOutcome] = [.done, .notHere, .failed, .failed, .failed, .failed, .failed, .failed,
                                                      .failed]
        for (i, value) in values.enumerated() {
            told.removeAll()
            let nonce = UInt32(100 + i)
            tox.nonces = [nonce]
            word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.user.rawValue, answer: answer)
            XCTAssertEqual(OCTGroupModeration.readProof(try XCTUnwrap(tox.sent.last).packet).role, OCTToxGroupRole.user.rawValue)
            receive(Self.fn, OCTGroupModeration.resultPacket(nonce: nonce, result: value))
            XCTAssertEqual(told, [outcomes[i]], "result \(value)")
        }
    }

    func testNoAnswerIn10SSaysThatTheFounderDidNotAnswer() {
        stand()
        tox.nonces = [41]
        word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        tox.advance(9_999)
        XCTAssertTrue(told.isEmpty)
        tox.advance(1)
        XCTAssertEqual(told, [.noAnswer])
        XCTAssertEqual(toldOnMain, [true])
        XCTAssertEqual(kOCTGroupModerationRoleAnswerSeconds, 10)
        // A late answer is no longer waited for (rule 58).
        receive(Self.fn, OCTGroupModeration.resultPacket(nonce: 41, result: 0))
        XCTAssertEqual(told.count, 1)
    }

    func testAWhy08OfANonceNotWaitedForOrFromAnotherContactIsDropped() {
        stand()
        tox.nonces = [77]
        word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        receive(Self.fn, OCTGroupModeration.resultPacket(nonce: 78, result: 0))
        receive(Self.otherFn, OCTGroupModeration.resultPacket(nonce: 77, result: 0))
        receive(99, OCTGroupModeration.resultPacket(nonce: 77, result: 0))
        receive(Self.fn, OCTGroupModeration.resultPacket(nonce: 77, result: 0) + Data([0]))
        XCTAssertTrue(told.isEmpty)
        receive(Self.fn, OCTGroupModeration.resultPacket(nonce: 77, result: 1))
        XCTAssertEqual(told, [.notHere])
    }

    func testTwoChangesAskedAtOnceHaveTwoNoncesAndEachAnswerIsItsOwn() throws {
        stand()
        tox.nonces = [9, 9, 10]
        var first: [OCTGroupFounderWordOutcome] = []
        var second: [OCTGroupFounderWordOutcome] = []
        word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.moderator.rawValue) { first.append($0) }
        word.ask(chatId: Self.group, member: GroupModerationRuntimeTests.user2, role: OCTToxGroupRole.moderator.rawValue) {
            second.append($0)
        }
        XCTAssertEqual(OCTGroupModeration.readProof(try sent(1).packet).nonce, 9)
        XCTAssertEqual(OCTGroupModeration.readProof(try sent(2).packet).nonce, 10, "a nonce that waits already is drawn again")
        receive(Self.fn, OCTGroupModeration.resultPacket(nonce: 10, result: 0))
        XCTAssertTrue(first.isEmpty)
        XCTAssertEqual(second, [.done])
        receive(Self.fn, OCTGroupModeration.resultPacket(nonce: 9, result: 4))
        XCTAssertEqual(first, [.failed])

        // 16 draws at most: the 16th finds one free, and one that finds none fails at once and sends nothing.
        XCTAssertEqual(kOCTGroupFounderWordNonceDraws, 16)
        tox.nonces = [20] + Array(repeating: 20, count: 15) + [21]
        word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        XCTAssertEqual(tox.sent.count, 5)
        XCTAssertEqual(OCTGroupModeration.readProof(try sent(4).packet).nonce, 21)
        XCTAssertTrue(told.isEmpty)
        tox.nonces = Array(repeating: 21, count: 16) + [22]
        word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        XCTAssertEqual(told, [.failed])
        XCTAssertEqual(tox.sent.count, 5)
        XCTAssertEqual(tox.nonces, [22], "more than 16 draws")
    }

    func testAChangeOfRoleWithoutAWordThatStandsGoesNowhereAndFails() {
        word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        XCTAssertTrue(tox.sent.isEmpty)
        XCTAssertEqual(told, [.failed])
        XCTAssertEqual(toldOnMain, [true])

        // Nor for a group or a member that is no key.
        stand()
        told.removeAll()
        word.ask(chatId: "../x", member: Self.member, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        word.ask(chatId: Self.group, member: String(Self.member.dropLast()), role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        word.ask(chatId: Self.group, member: nil, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        XCTAssertEqual(told, [.failed, .failed, .failed])
        XCTAssertEqual(tox.sent.count, 1)

        // One that toxcore does not take fails at once too.
        told.removeAll()
        tox.sends = false
        word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        XCTAssertEqual(told, [.failed])
        tox.advance(10_000)
        XCTAssertEqual(told.count, 1)

        // And one whose contact is no contact now.
        told.removeAll()
        tox.sends = true
        tox.friends[Self.fn] = nil
        word.ask(chatId: Self.group, member: Self.member, role: OCTToxGroupRole.moderator.rawValue, answer: answer)
        XCTAssertEqual(told, [.failed])
        XCTAssertEqual(tox.sent.count, 1)
    }

    // MARK: - Helpers

    /// The word stands: given by F and checked.
    private func stand(file: StaticString = #filePath, line: UInt = #line) {
        receive(Self.fn, wordPacket(1))
        word.answered(contact: Self.f, subject: founderSubject, yes: true)
        XCTAssertTrue(word.stands(chatId: Self.group), file: file, line: line)
    }

    /// The packet that went `index`-th; a failure of the test, not a crash of the run, when fewer went.
    private func sent(_ index: Int, file: StaticString = #filePath, line: UInt = #line) throws -> FounderWordWorld.Sent {
        return try XCTUnwrap(tox.sent.indices.contains(index) ? tox.sent[index] : nil, "no packet \(index)", file: file, line: line)
    }

    @discardableResult
    private func receive(_ friendNumber: OCTToxFriendNumber, _ packet: Data) -> Bool {
        return word.packet(packet, friendNumber: friendNumber)
    }

    private func wordPacket(_ admin: UInt8) -> Data {
        return OCTGroupModeration.wordPacket(chatId: chatId, admin: admin)
    }

    private var chatId: Data {
        return Self.bytes(Self.group)
    }

    private var founderSubject: Data {
        return OCTGroupMemberProof.subject(chatIdHex: Self.group, memberPublicKeyHex: Self.founder) ?? Data()
    }

    static func bytes(_ hex: String) -> Data {
        return OCTNewMemberHistory.data(hex: hex) ?? Data()
    }

    /// Member proof's question or answer in a packet that went.
    static func proof(_ packet: Data) -> OCTGroupMemberProofPacket? {
        return packet.withUnsafeBytes { raw -> OCTGroupMemberProofPacket? in
            guard let base = raw.bindMemory(to: UInt8.self).baseAddress else {
                return nil
            }
            return OCTGroupMemberProof.parse(bytes: base, length: packet.count)
        }
    }
}

/// toxcore, the clock and the main thread of a test: the word's packets to friends by number.
final class FounderWordWorld: NSObject, OCTGroupFounderWordPlatform {
    struct Sent {
        let friendNumber: OCTToxFriendNumber
        let packet: Data
    }

    private final class Task {
        let at: Int64
        let run: () -> Void
        var cancelled = false

        init(at: Int64, run: @escaping () -> Void) {
            self.at = at
            self.run = run
        }
    }

    var friends: [OCTToxFriendNumber: String] = [:]
    /// The groups toxcore holds, by their chat id in upper case.
    var groups: [String: UInt32] = [:]
    var founders: [UInt32: String] = [:]
    /// The nonces drawn, in their order; 1 once none is left.
    var nonces: [UInt32] = []
    var sent: [Sent] = []
    /// Whether toxcore takes a packet.
    var sends = true
    /// Whether what runs now came by founderWordOnMain.
    private(set) var inMain = false
    private(set) var now: Int64 = 0
    private var tasks: [Task] = []

    /// The clock goes on, and what was due runs, the earliest first.
    func advance(_ ms: Int64) {
        let end = now + ms
        while true {
            var next: Task?
            for task in tasks where !task.cancelled && task.at <= end && (next == nil || task.at < next!.at) {
                next = task
            }
            guard let due = next else {
                break
            }
            tasks.removeAll { $0 === due }
            now = max(now, due.at)
            due.run()
        }
        now = end
    }

    func founderWordKey(friend friendNumber: OCTToxFriendNumber) -> String? {
        return friends[friendNumber]
    }

    func founderWordFriend(key contactKey: String) -> Int64 {
        return friends.first { $0.value.caseInsensitiveCompare(contactKey) == .orderedSame }.map { Int64($0.key) } ?? -1
    }

    func founderWordSend(_ packet: Data, friend friendNumber: OCTToxFriendNumber) -> Bool {
        guard sends else {
            return false
        }
        sent.append(Sent(friendNumber: friendNumber, packet: packet))
        return true
    }

    func founderWordGroupNumber(chatId: String) -> Int64 {
        return groups[chatId.uppercased()].map { Int64($0) } ?? -1
    }

    func founderWordFounderKey(group groupNumber: UInt32) -> String? {
        return founders[groupNumber]
    }

    func founderWordNonce() -> UInt32 {
        return nonces.isEmpty ? 1 : nonces.removeFirst()
    }

    func founderWordAfter(_ seconds: TimeInterval, run block: @escaping () -> Void) -> () -> Void {
        let task = Task(at: now + Int64((seconds * 1000).rounded()), run: block)
        tasks.append(task)
        return { task.cancelled = true }
    }

    func founderWordOnMain(_ block: @escaping () -> Void) {
        inMain = true
        defer { inMain = false }
        block()
    }
}
