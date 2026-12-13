// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTAutoDelete.h"

@class OCTChat;
@class OCTMessageAbstract;
@class OCTRealmManager;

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
    /// The person has not been online since it was made (or it went less than a minute ago).
    OCTAutoDeleteNoticeWaiting = 1,
    /// They were online a minute after toxcore took our packet, and nothing came back: their app keeps the messages.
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

/// What a device holds for a chat with a person (section 5.1, rule 1).
@interface OCTAutoDeleteHeld : NSObject
@property (nonatomic, strong, readonly) OCTAutoDeleteTimer *timer;
/// The last 16 changes taken, oldest first: OCTAutoDeleteChange objects (untyped as OCTAutoDelete keepChanges says).
@property (nonatomic, copy, readonly) NSArray *changes;
/// Whether the contact holds our change: nil when nothing was said of it.
@property (nonatomic, strong, readonly, nullable) NSNumber *confirmed;
- (instancetype)initWithTimer:(OCTAutoDeleteTimer *)timer
                      changes:(NSArray<OCTAutoDeleteChange *> *)changes
                    confirmed:(nullable NSNumber *)confirmed NS_DESIGNATED_INITIALIZER;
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
/// When our timer last went to the person in this run (Unix ms; 0: not yet).
- (int64_t)sentAtOfFriendKey:(NSString *)friendKey NS_SWIFT_NAME(sentAt(friendKey:));
/// What the choices say of our change (section 11, rule 3).
- (OCTAutoDeleteNotice)noticeOfFriendKey:(NSString *)friendKey online:(BOOL)online NS_SWIFT_NAME(notice(friendKey:online:));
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

@end

NS_ASSUME_NONNULL_END
