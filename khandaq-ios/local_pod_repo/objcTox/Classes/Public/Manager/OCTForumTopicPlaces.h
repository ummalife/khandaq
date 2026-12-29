// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTChat;
@class OCTMessageAbstract;
@class RLMRealm;

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rules 33 and 34): where a message of a group stands, put on its row
 * once, in the write that stores it (each add of a row of a group in OCTRealmManager, and a profile's backup restored),
 * into OCTMessageAbstract.forumTopic: the id of its topic, nil for General and for a private message. Nothing moves a row
 * after: an edit, a reaction and a deletion change the row they name and not its place, and a file, a caption or a
 * quoted message that comes later leaves the rows stored before it where they are. The same rules as Android's
 * ForumTopicPlaces.java:
 * - a file: in the topic of its id (OCTForumTopicRules fileTopicOfId:inGroup:);
 * - the caption of a photo or an album, the line of a forwarded file: where its file stands, as the row of the file keeps
 *   it, the file as the chat draws them together, among the latest rows of the group the chat shows before it
 *   (kOCTForumTopicLatestRows: a caption and a line come within 5 s of their file). A file stored before the topics
 *   stands in General, whatever its id names, and so do its caption and its line, with it. An event is the caption and
 *   the line of no file;
 * - an event: in the topic that it names;
 * - a reply: where the message that it quotes stands, when it is here, as the quote over the reply finds it; else as a
 *   text;
 * - a text: in the topic of its block, else in General.
 *
 * What a group without topics pays (task 48): a group this device knows to have topics carries a label among the
 * profile's values (OCTNgcKeyValue kOCTForumTopicLabelPrefix and its chat id), put there by the first row of it that
 * carries a topic of its own (a block, an event, the id of a file of a topic) and read as a profile opens. A row of any
 * other group that carries none stands in General with nothing of the profile read: the message it quotes and the file
 * of its caption are rows of its group, which stand in General. So does a row of a member hidden here (hiddenAuthorKeys),
 * whatever it carries, and it puts no label (rules 8, 33 and 42).
 *
 * The rows near the time a reply's head names, and the latest rows before a text, are read by the second of each time
 * of a row (OCTForumTopicDated, indexed): those of a group with topics are kept in the write of each row, and those of
 * the rows stored before its label by a walk of them (kOCTForumTopicWalkPrefix), in writes of their own of
 * kOCTForumTopicRowsPerWalk rows at most, away from the write that labels the group: the realm manager runs it in the
 * background, and a walk stopped goes on where it stopped as the profile opens. A group of hundreds of thousands of
 * rows held that write, and the main thread that makes it, for tens of seconds. The walk takes the rows in the order of
 * their ids, which a pass through the rows of the group reads ten thousand at a time before the writes that take them,
 * outside them: a write of the walk reads none of the other rows of the group, and goes on after the row its record
 * names, by its id. While the walk of a group waits, both are read through the rows of the group: its rows near that
 * time by the same times, its latest rows by their order.
 */

/// What the chat draws, which the app knows. Called in the write that stores the row, on the queue of the realm manager,
/// where a read of the profile's values through objcTox goes on at once (OCTRealmManager -ngcValueForKey:): the groups of
/// the session read there whether the author of a row of the history is proved here.
@protocol OCTForumTopicPlacer <NSObject>

/// The file among `latest` (the latest rows of the group of `text`, its chat, the latest first) whose caption or line
/// `text` is, as the chat draws them together; nil for none.
- (nullable OCTMessageAbstract *)fileOfText:(OCTMessageAbstract *)text
                                amongLatest:(NSArray<OCTMessageAbstract *> *)latest
                                     inChat:(OCTChat *)chat NS_SWIFT_NAME(file(ofText:amongLatest:in:));

/// The time in ms that the head of the reply `text` names; 0 for a text that is no reply or names no time.
- (int64_t)quotedTimeMsOfText:(nullable NSString *)text NS_SWIFT_NAME(quotedTimeMs(ofText:));

/// The message among `dated` (rows of the group dated near the time the head of `reply` names) that `reply` quotes, as
/// the quote over the reply finds it; nil when it is not among them, and when the one the head finds is private or of an
/// author nobody confirmed.
- (nullable OCTMessageAbstract *)messageQuotedBy:(OCTMessageAbstract *)reply
                                      amongDated:(NSArray<OCTMessageAbstract *> *)dated
                                          inChat:(OCTChat *)chat NS_SWIFT_NAME(message(quotedBy:amongDated:in:));

@end

/// The latest rows of a group read for the file of a caption or of a line: those the chat shows within
/// kOCTForumTopicLatestWithinMs before the text and in the second after it, the lines of this device aside.
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicLatestRows;
/// How far before a text, in the order of the chat, the rows read for its file go: the 5 s of a caption and of a line,
/// and the second a time of a row is kept in.
FOUNDATION_EXPORT const int64_t kOCTForumTopicLatestWithinMs;
/// How far from the time a reply's head names a row may be dated and be the one quoted (the quote's slack, 5 s).
FOUNDATION_EXPORT const int64_t kOCTForumTopicQuotedWithinMs;
/// The label of a group with topics among the profile's values: "kqftg_" and the group's chat id in upper case.
FOUNDATION_EXPORT NSString *const kOCTForumTopicLabelPrefix;
/// The walk of the rows of a group stored before its label, among the profile's values: "kqftp_" and the unique
/// identifier of its chat. Put with the label, in the write of the row that labels the group; its value says how far the
/// walk went ("<rows walked>|<the id of the last one>", "0|" before its first write); gone with the last write of the
/// walk, and with the rows of its chat.
FOUNDATION_EXPORT NSString *const kOCTForumTopicWalkPrefix;
/// The rows of a group one write of a walk keeps the times of, at most.
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicRowsPerWalk;

@interface OCTForumTopicPlaces : NSObject

/// The app's rules of the chat. nil (a test, a start before the app set it): a text stands by its own block or event.
@property (class, nonatomic, strong, nullable) id<OCTForumTopicPlacer> placer;

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 33 point 3 and rule 42): the keys of the members hidden here
/// (docs/DESIGN-group-mentions-hidden.md section 3), as the app gave them last: as they change and as a profile opens.
/// Kept as a copy in upper case that nothing changes, read on the queue of the realm manager as a row is placed. Empty
/// before the app gives any.
@property (class, nonatomic, copy) NSSet<NSString *> *hiddenAuthorKeys;

/// The reads of the profile the places made since `resetQueries`: what the place of a row costs.
@property (class, nonatomic, readonly) NSUInteger queries;
+ (void)resetQueries;

/// For tests, since `resetQueries`: the rows the walks went over, the most of them in one write, the longest write of a
/// walk in seconds, and the times kept that were written (a record added, changed or removed as a row was placed, changed
/// or walked).
@property (class, nonatomic, readonly) NSUInteger rowsWalked;
@property (class, nonatomic, readonly) NSUInteger mostRowsWalkedInOneWrite;
@property (class, nonatomic, readonly) NSTimeInterval longestWalkWrite;
@property (class, nonatomic, readonly) NSUInteger timesWritten;
/// For tests, since `resetQueries`: the passes of the walks through the rows of a group, each a query of them gone
/// through.
@property (class, nonatomic, readonly) NSUInteger walkPasses;
/// For tests: while YES, the ids of the rows the walks go over are kept in the order they went over them, since
/// `resetQueries` (walkedRowIds).
@property (class, nonatomic) BOOL recordsWalkedRows;
@property (class, nonatomic, readonly) NSArray<NSString *> *walkedRowIds;
#if DEBUG
/// For tests, since `resetQueries`: the reads the places made of the rows of a group through the index of its chat,
/// every row of the group read for each (the latest rows before a text, the rows near the time a reply names). Counted
/// in Debug builds alone.
@property (class, nonatomic, readonly) NSUInteger chatReads;
#endif

/// The label of the group of `chat`; nil for a chat that is no group or whose chat id is not known yet.
+ (nullable NSString *)labelKeyOfChat:(OCTChat *)chat NS_SWIFT_NAME(labelKey(of:));

/// As a profile opens, before a row of it is stored: the groups with topics, by their labels alone. A walk of the
/// profile goes on from its record alone, what a pass of it read before not taken.
+ (void)readGroupsWithTopicsInRealm:(RLMRealm *)realm NS_SWIFT_NAME(readGroupsWithTopics(in:));

/// Whether this device knows the group of the chat `chatUniqueIdentifier` to have topics.
+ (BOOL)knowsTopicsOfChat:(nullable NSString *)chatUniqueIdentifier NS_SWIFT_NAME(knowsTopics(ofChat:));

/// KHANDAQ (GRP-16, rule 26): the group of `chat` known to have topics from now on, in the write open now, as a row that
/// carries a topic labels it: a topic of a packet taken does (OCTRealmManager offerForumTopics:topicIds:groupId:). The
/// walk of its rows stored before is asked for; a label that names the chat already asks for nothing.
+ (void)labelChat:(OCTChat *)chat realm:(RLMRealm *)realm NS_SWIFT_NAME(label(_:realm:));

/// For tests: no group is known to have topics, and no walk is asked for.
+ (void)forgetGroupsForTest;

/// Whether the walk of a group waits in `realm`: as a profile opens, the realm manager starts it.
+ (BOOL)walksWaitInRealm:(RLMRealm *)realm NS_SWIFT_NAME(walksWait(in:));

/// Whether a write that labelled the group of the chat `chatUniqueIdentifier` asked for the walk of its rows since the
/// last call, which takes it: the realm manager asks after each write that places a row of a group.
+ (BOOL)takeWalkWantedOfChat:(nullable NSString *)chatUniqueIdentifier NS_SWIFT_NAME(takeWalkWanted(ofChat:));

/// One write of a walk, of its own (none may be open in `realm`): the times of the next kOCTForumTopicRowsPerWalk rows of
/// a group whose walk waits, after the row its record names in the order of their ids, kept as they stand, a time kept
/// already not written again. The rows are read before the write by a pass through the rows of the group, ten thousand
/// for the writes after it too, and again in the write when another moved the walk meanwhile. YES while a walk still
/// waits after it; NO when none does, or the write failed.
+ (BOOL)keepTimesOfWaitingRowsInRealm:(RLMRealm *)realm NS_SWIFT_NAME(keepTimesOfWaitingRows(in:));

/// Puts on `row`, about to be added to `realm` in the write open now, where it stands, and keeps its times when its
/// group has topics. Nothing for a row of a chat that is no group.
+ (void)placeRow:(OCTMessageAbstract *)row inChat:(OCTChat *)chat realm:(RLMRealm *)realm NS_SWIFT_NAME(place(_:in:realm:));

/// The times of `row`, a row of a group with topics, kept as they stand now, in the write open now: the realm manager
/// calls it as a row is changed (updateObject:withBlock:), as a member's file is dated by its offer after it is stored.
/// Nothing for a row of any other chat.
+ (void)keepTimesOfRow:(OCTMessageAbstract *)row realm:(RLMRealm *)realm NS_SWIFT_NAME(keepTimes(of:realm:));

/// The times kept of `messages` go with them, in the write open now.
+ (void)removeTimesOfMessages:(NSArray<OCTMessageAbstract *> *)messages
                        realm:(RLMRealm *)realm NS_SWIFT_NAME(removeTimes(of:realm:));

/// The history of `chat` gone, in the write open now: the times of its rows go, and its label when the chat goes too (a
/// history cleared keeps it, rule 21).
+ (void)forgetRowsOfChat:(OCTChat *)chat
           removingLabel:(BOOL)removingLabel
                   realm:(RLMRealm *)realm NS_SWIFT_NAME(forgetRows(of:removingLabel:realm:));

/// The rows of the chat `chatUniqueIdentifier` dated within `withinMs` of `timeMs` by any of their times, read by the
/// index of their seconds, each once, the oldest first; while the walk of its group waits, through the rows of the group
/// by the same times, as the walk's record in the same snapshot says. A while wider than kOCTForumTopicQuotedWithinMs
/// reads nothing.
+ (NSArray<OCTMessageAbstract *> *)rowsOfChat:(NSString *)chatUniqueIdentifier
                                  datedNearMs:(int64_t)timeMs
                                     withinMs:(int64_t)withinMs
                                        realm:(RLMRealm *)realm NS_SWIFT_NAME(rows(ofChat:datedNearMs:withinMs:realm:));

/// The rows of the chat `chatId` the chat shows before `row` within kOCTForumTopicLatestWithinMs and in the second
/// after it, the lines of this device aside, the latest first, rows of the same two times by their ids, at most
/// kOCTForumTopicLatestRows: those whose caption or line `row` may be, as the place of a text reads them, in the write
/// that stores it. Read by the index of the seconds of the times kept; through the rows of the group while its walk
/// waits, the same rows in the same order.
+ (NSArray<OCTMessageAbstract *> *)latestRowsBeforeRow:(OCTMessageAbstract *)row
                                                inChat:(NSString *)chatId
                                                 realm:(RLMRealm *)realm NS_SWIFT_NAME(latestRows(before:inChat:realm:));

@end

NS_ASSUME_NONNULL_END
