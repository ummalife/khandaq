// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTAutoDelete.h"

@class OCTChat;
@class OCTMessageAbstract;
@class OCTRealmManager;
@class RLMRealm;

NS_ASSUME_NONNULL_BEGIN

/// Where the end of a message came from (OCTMessageAbstract.autoDeleteSource).
typedef NS_ENUM(NSInteger, OCTAutoDeleteSource) {
    /// Judged here by the kept changes of a chat with a person (section 6, rule 6): judged again at each change taken.
    OCTAutoDeleteSourceJudged = 0,
    /// Relayed by a server of a group's history (section 8, rule 1): it stands until its author's own comes.
    OCTAutoDeleteSourceRelayed = 1,
    /// Its author's, final (section 6, rule 1); ours sent under a timer too.
    OCTAutoDeleteSourceAuthor = 2,
};

/// What the choices of a chat with a person say of our change (section 11, rule 3).
typedef NS_ENUM(NSInteger, OCTAutoDeleteNotice) {
    /// Confirmed, or not ours, or none.
    OCTAutoDeleteNoticeConfirmed = 0,
    /// Toxcore has not taken our packet for the person since the change, or took it less than a minute ago.
    OCTAutoDeleteNoticeWaiting = 1,
    /// A minute went by after toxcore took our packet and nothing came back, online or not: their app keeps the
    /// messages.
    OCTAutoDeleteNoticeUnsupported = 2,
};

/// The key of the payload of a service line of a timer (OCTMessageText.groupSystemPayload): {"autoDelete": line key,
/// "period": seconds}.
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLinePayloadKey;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLinePeriodKey;
/// The key of the default timer in the profile's key-value rows (section 10).
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteDefaultKey;
/// The prefix of the timer of a chat with a person in the profile's key-value rows, then the person's key (upper case).
FOUNDATION_EXPORT NSString *const kOCTAutoDeletePersonKeyPrefix;
/// KHANDAQ (the audit of MSG-34, 2e): posted on the main thread each time the book keeps what it holds for a chat with
/// a person (a change made or taken, ours sent back, its send taken or waiting again), as the desktop's heldChanged;
/// userInfo kOCTAutoDeleteFriendKeyKey: the person's key (upper case).
FOUNDATION_EXPORT NSNotificationName const kOCTAutoDeleteHeldDidChangeNotification;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteFriendKeyKey;

/// What a device holds for a chat with a person (section 5.1, rule 1).
@interface OCTAutoDeleteHeld : NSObject
@property (nonatomic, strong, readonly) OCTAutoDeleteTimer *timer;
/// The last 16 changes taken, oldest first: OCTAutoDeleteChange objects (untyped as OCTAutoDelete keepChanges says).
@property (nonatomic, copy, readonly) NSArray *changes;
/// Whether the contact holds our change: nil when nothing was said of it.
@property (nonatomic, strong, readonly, nullable) NSNumber *confirmed;
/// KHANDAQ (the audit of MSG-34, 2e; section 11, rule 3): when toxcore took our change that the person has not sent
/// back, Unix ms; 0 for none. Kept, so that an app that never answered stays unsupported after a start.
@property (nonatomic, assign, readonly) int64_t sentAtMs;
- (instancetype)initWithTimer:(OCTAutoDeleteTimer *)timer
                      changes:(NSArray<OCTAutoDeleteChange *> *)changes
                    confirmed:(nullable NSNumber *)confirmed;
- (instancetype)initWithTimer:(OCTAutoDeleteTimer *)timer
                      changes:(NSArray<OCTAutoDeleteChange *> *)changes
                    confirmed:(nullable NSNumber *)confirmed
                     sentAtMs:(int64_t)sentAtMs NS_DESIGNATED_INITIALIZER;
/// The same, toxcore having taken our change for the person at atMs; 0: not yet.
- (OCTAutoDeleteHeld *)sending:(int64_t)atMs NS_SWIFT_NAME(sending(_:));
- (instancetype)init NS_UNAVAILABLE;
/// The JSON the profile keeps; nil for a value that is not one.
+ (nullable OCTAutoDeleteHeld *)heldFromJSON:(nullable NSString *)json NS_SWIFT_NAME(held(json:));
- (NSString *)JSONString NS_SWIFT_NAME(jsonString());
@end

/**
 * KHANDAQ (task 31, 13.12.2026): auto-delete on this device (docs/AUTO-DELETE.md): the timers of the chats with a person
 * and their packets (165), the ends of the messages (166) and when each goes, the service lines, and which messages are
 * due. The rules are OCTAutoDelete's; this keeps what they decide, in the profile's database: a timer in the key-value
 * rows (kOCTAutoDeletePersonKeyPrefix), the end of a message on its row (OCTMessageAbstract.autoDeleteExpires).
 *
 * Main thread. The chats submanager owns one (OCTSubmanagerChats.autoDeleteBook), sends its packets and deletes what is
 * due; a test makes one over a Realm of its own with blocks of its own.
 */
@interface OCTAutoDeleteBook : NSObject

- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

/// Sends a friend custom lossless packet to the person of this key: YES when toxcore took it. Nil sends nothing.
@property (nonatomic, copy, nullable) BOOL (^sendPacket)(NSString *friendPublicKey, NSData *packet);
/// Our own public key (64 hex), for the order of two changes made at one time.
@property (nonatomic, copy, nullable) NSString *_Nullable (^ourPublicKey)(void);
/// Unix milliseconds now; the system clock without it.
@property (nonatomic, copy, nullable) int64_t (^clock)(void);
/// Told each end stored, so that the sweep is planned for the nearest.
@property (nonatomic, copy, nullable) void (^planned)(int64_t expiresMs);

- (int64_t)nowMs;

#pragma mark - The default (section 10)

/// The default timer of new chats, seconds; 0 is off. Kept with the profile.
@property (nonatomic, assign) int64_t defaultPeriod;

#pragma mark - A chat with a person (section 5.1)

/// Whether the chat may have a timer of a chat with a person: a contact's, not Saved Messages, not our own key.
- (BOOL)isPersonChatWithTimer:(nullable OCTChat *)chat NS_SWIFT_NAME(isPersonChatWithTimer(_:));
/// The friend's key of a chat with a person (upper case); nil for any other chat.
- (nullable NSString *)friendKeyOfChat:(nullable OCTChat *)chat NS_SWIFT_NAME(friendKey(of:));
/// What this device holds for the chat with the person of this key.
- (OCTAutoDeleteHeld *)heldOfFriendKey:(NSString *)friendKey NS_SWIFT_NAME(held(friendKey:));
/// When toxcore took our change that the person has not sent back (Unix ms; 0: not yet), as the book keeps it.
- (int64_t)sentAtOfFriendKey:(NSString *)friendKey NS_SWIFT_NAME(sentAt(friendKey:));
/**
 * What the row and the choices say of our change (section 11, rule 3), as the desktop's noticeOf: waiting until a
 * minute went by after toxcore took it, unsupported after that while nothing came back, online or not; a change
 * taken less than a minute before the person went offline waits for their next connection.
 */
- (OCTAutoDeleteNotice)noticeOfFriendKey:(NSString *)friendKey NS_SWIFT_NAME(notice(friendKey:));
/**
 * A change of the chat's timer made on this device (its row, Apply to chats, the default). Nothing happens when it
 * changes nothing; otherwise it is kept, its line shows, it goes to the person and the messages without an end of their
 * own are judged again. nil for a chat without a timer.
 */
- (nullable OCTAutoDeleteOutcome *)changePeriod:(int64_t)period inChat:(OCTChat *)chat byDefault:(BOOL)byDefault
    NS_SWIFT_NAME(change(period:in:byDefault:));
/// A contact added here begins with the default timer (section 10, rule 2): nothing when it is off or the chat holds one.
- (void)beginWithDefaultInChat:(OCTChat *)chat NS_SWIFT_NAME(beginWithDefault(in:));
/// A packet 165 from the person of the chat.
- (void)takeTimerPacket:(NSData *)packet inChat:(OCTChat *)chat;
/// The person's connection changed: the ends waiting for their messages are forgotten, and once they are online the
/// timer this device holds goes to them (section 5.1, rule 6).
- (void)connectionOfChat:(OCTChat *)chat changedOnline:(BOOL)online;

#pragma mark - The ends of messages (section 6)

/// A packet 166 from the person of the chat: for a message of theirs here, or one still to come.
- (void)takeEndPacket:(NSData *)packet inChat:(OCTChat *)chat;
/**
 * Before a message of theirs is stored: YES when it came after its end (section 6, rule 4), so that it is never stored;
 * the end that waited for it is then forgotten. `anchorHex` is its msgV3 id or Tox file id; `timeMs` its own time.
 */
- (BOOL)refusesTheirMessageInChat:(OCTChat *)chat anchorHex:(nullable NSString *)anchorHex timeMs:(int64_t)timeMs;
/**
 * KHANDAQ (the audit of MSG-34, 2j; docs/AUTO-DELETE.md 6.4 and 7.3): a message refused as it came after its end was
 * never kept, and the notification a push preview showed for it while the app was away must go too: posts
 * kOCTAutoDeleteDidRemoveMessagesNotification on `center` with that event alone (as a push preview names it in
 * `khq_ev`). Nothing for a nil key or center.
 */
+ (void)postRefusedEvent:(nullable NSString *)eventKey center:(nullable NSNotificationCenter *)center;
/// After a message stored here that carries no end we sent (theirs, or a call line): its end, as section 6 decides.
- (void)judgeNewMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat;
/// The period a message of ours written at `atMs` goes with: the change in force then (0: none).
- (int64_t)periodOfOursInChat:(OCTChat *)chat atMs:(int64_t)atMs;
/// Keeps the end ours went with (sent + period) on its row; nothing for a period of 0.
- (void)markOurs:(OCTMessageAbstract *)message sentSeconds:(int64_t)sentSeconds period:(int64_t)period;
/// The packet 166 that goes before each send of a message of ours (a text, a file's offer); nil when it has no end.
- (nullable NSData *)endPacketOfOurMessage:(OCTMessageAbstract *)message;
/// Every message of the chat still here without an end of its own, judged again by the kept changes (rule 6).
- (void)rejudgeChat:(OCTChat *)chat;

#pragma mark - Our own timer in a group, and the ends of its messages (sections 5.2, 6 and 8)

/// The prefix of our own timer in a group in the profile's key-value rows, then the group's chat id (upper case).
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteGroupKeyPrefix;
/// An end of a group that came before its message waits this long, at most kOCTAutoDeleteGroupPendingMost a group.
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteGroupPendingMs;
FOUNDATION_EXPORT const NSUInteger kOCTAutoDeleteGroupPendingMost;

/// Sends a group custom packet, lossless: to the group (peerKey nil) or to one member privately. YES when toxcore took it.
@property (nonatomic, copy, nullable) BOOL (^sendGroupPacket)(OCTChat *chat, NSString *_Nullable peerKey, NSData *packet);
/// Our own key in the group (64 hex), for the author of our ends.
@property (nonatomic, copy, nullable) NSString *_Nullable (^ourGroupKey)(OCTChat *chat);
/// How the rows of a group go at their end: as a delete for this device goes there (the groups submanager: their
/// files, the mark that keeps them deleted against a serve). Nil: the rows alone go.
@property (nonatomic, copy, nullable) void (^removeGroupMessages)(NSArray<OCTMessageAbstract *> *messages, OCTChat *chat);

/// The group's chat id (upper case) of a group that may hold our own timer: not Khandaq Community; nil otherwise.
- (nullable NSString *)groupKeyOfChat:(nullable OCTChat *)chat NS_SWIFT_NAME(groupKey(of:));
/// Our own period in the group, seconds; 0 is off.
- (int64_t)ownPeriodInChat:(OCTChat *)chat NS_SWIFT_NAME(ownPeriod(in:));
/// A change of our own timer in the group made here (its row, Apply to chats, the default): it applies to the messages
/// we send from now on, its line stands on this device only, nothing goes. The key of the line, nil when nothing changed.
- (nullable NSString *)setOwnPeriod:(int64_t)period inChat:(OCTChat *)chat byDefault:(BOOL)byDefault
    NS_SWIFT_NAME(setOwn(period:in:byDefault:));
/// A group this device created or joined begins with the default as our own timer, unless one was kept for it.
- (void)beginGroupWithDefaultInChat:(OCTChat *)chat NS_SWIFT_NAME(beginGroupWithDefault(in:));
/// A message of ours sent in the group now: under our own timer it keeps its end (its sending + the period).
- (void)markOurGroupMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat;
/// The 02 68 of a row of the group with an end: ours, or one this device holds the end of a member's for (a serve).
- (nullable NSData *)groupEndPacketOfMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat;
/// A row of the group that the serve of the member `serverKey` (64 hex) brings, right before it is stored: the only
/// member whose relayed end may name it, within kOCTAutoDeleteRelayWindowMs of now (section 8, rule 1; version 2.1).
- (void)noteServedRowInChat:(OCTChat *)chat
                  authorKey:(nullable NSString *)authorKey
                       kind:(OCTAutoDeleteKind)kind
                  anchorHex:(nullable NSString *)anchorHex
                  serverKey:(nullable NSString *)serverKey
    NS_SWIFT_NAME(noteServedRow(in:authorKey:kind:anchorHex:serverKey:));
/// A packet 02 68 from the member `senderKey` of the group: first hand when its author sent it; relayed only privately
/// from the member whose serve stored that row here, within the window (noteServedRow), else ignored.
- (void)takeGroupEndPacket:(NSData *)packet
                    inChat:(OCTChat *)chat
                 senderKey:(nullable NSString *)senderKey
                 privately:(BOOL)privately;
/// Before a member's message of the group is stored: YES when the end that waited for it says it ended.
- (BOOL)refusesGroupMessageInChat:(OCTChat *)chat
                        authorKey:(nullable NSString *)authorKey
                             kind:(OCTAutoDeleteKind)kind
                        anchorHex:(nullable NSString *)anchorHex;
/// After a member's message of the group is stored: the end that waited for it, if one did.
- (void)judgeGroupMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat authorKey:(nullable NSString *)authorKey;
/// The ends of our own messages of the group that go again to a member who joins, oldest first (section 6, rule 2).
- (NSArray<NSData *> *)groupEndPacketsToResendInChat:(OCTChat *)chat NS_SWIFT_NAME(groupEndPacketsToResend(in:));
/// The 32-byte anchor of a row of a group, hex, and its kind: a text by its message id, a file by its id; nil without.
+ (nullable NSString *)groupAnchorHexOfMessage:(OCTMessageAbstract *)message kind:(nullable OCTAutoDeleteKind *)kind;
/// The rows of a group's history served now: none past its end or with 60 s or less left (section 8, rule 1).
+ (NSPredicate *)servedPredicateAtMs:(int64_t)nowMs NS_SWIFT_NAME(servedPredicate(atMs:));

#pragma mark - What is due (section 6, rule 8)

/// The messages whose end came by `nowMs`, oldest end first, at most `limit`.
- (NSArray<OCTMessageAbstract *> *)dueMessagesAtMs:(int64_t)nowMs limit:(NSUInteger)limit;
/// The nearest end after `nowMs` (0: none).
- (int64_t)nextEndAfterMs:(int64_t)nowMs;
/// The messages shown at `nowMs`: none past its end, whether it went yet or not.
+ (NSPredicate *)shownPredicateAtMs:(int64_t)nowMs NS_SWIFT_NAME(shownPredicate(atMs:));
/// Whether a message is past its end at `nowMs`.
+ (BOOL)isMessage:(nullable OCTMessageAbstract *)message hiddenAtMs:(int64_t)nowMs NS_SWIFT_NAME(isHidden(_:atMs:));
/// The line key and the period of a service line of a timer; nil for any other row.
+ (nullable NSDictionary<NSString *, id> *)linePayloadOfMessage:(nullable OCTMessageAbstract *)message
    NS_SWIFT_NAME(linePayload(of:));

#pragma mark - A restored backup (section 8, rule 3)

/// The timers a backup brings, written into the database a restore makes, inside its write transaction: a person's
/// held JSON under kOCTAutoDeletePersonKeyPrefix, our own period of a group under kOCTAutoDeleteGroupKeyPrefix, the
/// default under kOCTAutoDeleteDefaultKey. A key of anything else, or an empty value, is left out.
+ (void)restoreTimers:(NSDictionary<NSString *, NSString *> *)timers inRealm:(RLMRealm *)realm
    NS_SWIFT_NAME(restore(timers:in:));

@end

NS_ASSUME_NONNULL_END
