// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 31, 13.12.2026): the rules of auto-delete (docs/AUTO-DELETE.md), as tools/auto-delete states them: the
 * periods and their names, the three packets, the timer of a chat with a person and how two changes settle, our own
 * timer in a group, the end of a message, which of two ends a device keeps, the ends a member sends again to one who
 * joins, the time left, and the default timer of a chat that begins.
 *
 * Pure: no database, no toxcore. AutoDeleteVectorsTests runs every case of tools/auto-delete/auto_delete_vectors.json
 * against it. Times are Unix milliseconds unless named seconds; an end of 0 is none (the message never goes by a timer).
 * The same rules as Android's AutoDelete.java.
 */

FOUNDATION_EXPORT const int64_t kOCTAutoDeleteMinute;
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteHour;
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteDay;
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteWeek;
/// A month is 31 days (section 15): "1 month" never ends before the same day of the next month.
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteMonth;
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteYear;
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteMinPeriod;
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteMaxPeriod;

/// A served message, or one whose end goes again, has more than this left (sections 6 and 8).
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteServeMarginMs;
/// The changes of a chat with a person a device keeps, for the messages that come without an end.
FOUNDATION_EXPORT const NSUInteger kOCTAutoDeleteKeptChanges;
/// The ends of our own messages of a group sent again to a member who joins: the newest 32 of 7 days.
FOUNDATION_EXPORT const NSUInteger kOCTAutoDeleteResendMost;
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteResendWindowMs;
/// A contact online this long after our change went, without an answer, does not support auto-delete.
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteUnconfirmedAfterMs;
/// Ends of theirs that wait for their message: at most this many a contact (section 6, rule 3).
FOUNDATION_EXPORT const NSUInteger kOCTAutoDeletePendingPerContact;

/// Friend custom lossless packet ids (DESIGN-contact-ids.md, "Why 161").
FOUNDATION_EXPORT const uint8_t kOCTAutoDeleteTimerPacketId;
FOUNDATION_EXPORT const uint8_t kOCTAutoDeleteEndPacketId;
/// The NGC custom packet id under version 2 (DESIGN-ngc-signed-history-sync.md 5.1).
FOUNDATION_EXPORT const uint8_t kOCTAutoDeleteGroupEndPacketId;
FOUNDATION_EXPORT const NSUInteger kOCTAutoDeleteTimerPacketLength;
FOUNDATION_EXPORT const NSUInteger kOCTAutoDeleteEndPacketLength;
FOUNDATION_EXPORT const NSUInteger kOCTAutoDeleteGroupEndPacketLength;

typedef NS_ENUM(uint8_t, OCTAutoDeleteKind) {
    OCTAutoDeleteKindText = 1,
    OCTAutoDeleteKindFile = 2,
    /// A private text of a group, by the id its author gave it (02 68 only; section 6, rules 2 and 3a).
    OCTAutoDeleteKindPrivate = 3,
};

/// How long before its end a private text without an id may have come to take the end's (section 6, rule 3a).
FOUNDATION_EXPORT const int64_t kOCTAutoDeletePrivateBindMs;
/// How long before or after a row of a serve was stored here the relayed end of that row may come from the member who
/// served it (section 8, rule 1; version 2.1).
FOUNDATION_EXPORT const int64_t kOCTAutoDeleteRelayWindowMs;

/// Who made the change a chat holds.
typedef NS_ENUM(NSInteger, OCTAutoDeleteChanger) {
    OCTAutoDeleteChangerNobody = 0,
    OCTAutoDeleteChangerMe = 1,
    OCTAutoDeleteChangerThem = 2,
};

// The keys of the service lines (sections 5.1 and 5.2).
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLineOurSet;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLineOurOff;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLineOurDefault;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLineTheirSet;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLineTheirOff;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLineTheirDefault;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLineOwnSet;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLineOwnOff;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteLineOwnDefault;

// How a chat begins (section 10).
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteBeginsContact;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteBeginsGroupCreated;
FOUNDATION_EXPORT NSString *const kOCTAutoDeleteBeginsGroupJoined;

/// A period's name: off, or a count of the largest unit that measures it exactly (section 1, rule 3).
@interface OCTAutoDeleteName : NSObject
/// "off", "minute", "hour", "day", "week", "month" or "year".
@property (nonatomic, copy, readonly) NSString *unit;
@property (nonatomic, assign, readonly) int64_t count;
- (instancetype)initWithUnit:(NSString *)unit count:(int64_t)count NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

/// The timer a device holds for a chat with a person: the change it took last (section 5.1).
@interface OCTAutoDeleteTimer : NSObject
@property (nonatomic, assign, readonly) int64_t period;
@property (nonatomic, assign, readonly) int64_t version;
@property (nonatomic, assign, readonly) OCTAutoDeleteChanger changer;
@property (nonatomic, assign, readonly) int64_t atMs;
@property (nonatomic, assign, readonly) BOOL byDefault;
@property (nonatomic, assign, readonly) BOOL isOn;
/// A chat with no change: version 0, off.
@property (class, nonatomic, readonly) OCTAutoDeleteTimer *unset;
- (instancetype)initWithPeriod:(int64_t)period
                       version:(int64_t)version
                       changer:(OCTAutoDeleteChanger)changer
                          atMs:(int64_t)atMs
                     byDefault:(BOOL)byDefault NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

/// A packet 165 as read: the change it names, its changer seen from the side that reads it.
@interface OCTAutoDeleteTimerPacket : NSObject
@property (nonatomic, assign, readonly) int64_t period;
@property (nonatomic, assign, readonly) int64_t version;
@property (nonatomic, assign, readonly) int64_t atMs;
@property (nonatomic, assign, readonly) BOOL byReceiver;
@property (nonatomic, assign, readonly) BOOL byDefault;
- (instancetype)init NS_UNAVAILABLE;
@end

/// An end as a packet carries it (166, or 02 68 with its author).
@interface OCTAutoDeleteEndPacket : NSObject
@property (nonatomic, assign, readonly) OCTAutoDeleteKind kind;
/// 32 bytes.
@property (nonatomic, copy, readonly) NSData *anchor;
/// 32 bytes in a group's end; nil in a person's.
@property (nonatomic, copy, readonly, nullable) NSData *author;
@property (nonatomic, assign, readonly) int64_t sentSeconds;
@property (nonatomic, assign, readonly) int64_t period;
/// The anchor in upper-case hex, as the rows keep msgV3 ids and Tox file ids.
@property (nonatomic, copy, readonly) NSString *anchorHex;
@property (nonatomic, copy, readonly, nullable) NSString *authorHex;
- (instancetype)initWithKind:(OCTAutoDeleteKind)kind
                      anchor:(NSData *)anchor
                      author:(nullable NSData *)author
                 sentSeconds:(int64_t)sentSeconds
                      period:(int64_t)period NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

/// What taking a packet 165, or making a change, comes to.
@interface OCTAutoDeleteOutcome : NSObject
@property (nonatomic, strong, readonly) OCTAutoDeleteTimer *held;
/// The key of the service line, or nil for none.
@property (nonatomic, copy, readonly, nullable) NSString *line;
/// Whether this device sends the timer it holds now (an answer, or a change of ours).
@property (nonatomic, assign, readonly) BOOL sends;
/// Whether the contact holds what we hold; nil when the packet said nothing of it.
@property (nonatomic, strong, readonly, nullable) NSNumber *confirmed;
- (instancetype)init NS_UNAVAILABLE;
@end

/// A change a device keeps, for the messages of a chat with a person that come without an end.
@interface OCTAutoDeleteChange : NSObject
@property (nonatomic, assign, readonly) int64_t version;
@property (nonatomic, assign, readonly) int64_t period;
@property (nonatomic, assign, readonly) int64_t atMs;
/// Who made it, for the backup (Nobody when not kept).
@property (nonatomic, assign, readonly) OCTAutoDeleteChanger changer;
@property (nonatomic, assign, readonly) BOOL byDefault;
- (instancetype)initWithVersion:(int64_t)version period:(int64_t)period atMs:(int64_t)atMs;
- (instancetype)initWithVersion:(int64_t)version
                         period:(int64_t)period
                           atMs:(int64_t)atMs
                        changer:(OCTAutoDeleteChanger)changer
                      byDefault:(BOOL)byDefault NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

/// An end a device holds for a message, and whether its author sent it (section 6, rule 1).
@interface OCTAutoDeleteHeldEnd : NSObject
@property (nonatomic, assign, readonly) BOOL firstHand;
@property (nonatomic, assign, readonly) int64_t expiresMs;
- (instancetype)initWithFirstHand:(BOOL)firstHand expiresMs:(int64_t)expiresMs NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

/// One of our own messages of a group, for the ends sent again to a member who joins.
@interface OCTAutoDeleteOwn : NSObject
@property (nonatomic, copy, readonly) NSString *identifier;
@property (nonatomic, assign, readonly) int64_t sentSeconds;
@property (nonatomic, assign, readonly) int64_t expiresMs;
/// A private message: its end never goes again (section 6, rule 2).
@property (nonatomic, assign, readonly) BOOL isPrivate;
- (instancetype)initWithIdentifier:(NSString *)identifier sentSeconds:(int64_t)sentSeconds expiresMs:(int64_t)expiresMs;
- (instancetype)initWithIdentifier:(NSString *)identifier
                       sentSeconds:(int64_t)sentSeconds
                         expiresMs:(int64_t)expiresMs
                         isPrivate:(BOOL)isPrivate NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

/// A private text an author sent us, for the end of kind 3 that may name it (section 6, rule 3a).
@interface OCTAutoDeletePrivateText : NSObject
/// When it came here, by this device's clock.
@property (nonatomic, assign, readonly) int64_t arrivedMs;
/// Its anchor (64 hex) when it has an id; nil when it has none yet.
@property (nonatomic, copy, readonly, nullable) NSString *anchorHex;
- (instancetype)initWithArrivedMs:(int64_t)arrivedMs anchorHex:(nullable NSString *)anchorHex NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
@end

@interface OCTAutoDelete : NSObject

/// The first page of the choices, in order: Off, 1 hour, 1 day, 1 week, 1 month (section 1).
@property (class, nonatomic, readonly) NSArray<NSNumber *> *offered;
/// Other period: 2, 3, 6 and 12 hours, 2 to 6 days, 2 and 3 weeks, 2 to 11 months, 1 year.
@property (class, nonatomic, readonly) NSArray<NSNumber *> *other;

#pragma mark - Periods (section 1)

/// A period a packet may carry: whole minutes from 1 minute to 365 days.
+ (BOOL)isValidPeriod:(int64_t)seconds NS_SWIFT_NAME(isValid(period:));
+ (OCTAutoDeleteName *)nameOfPeriod:(int64_t)seconds NS_SWIFT_NAME(name(period:));
/// The time left, for the line under the menu (section 9): whole days, else hours, else minutes, at least 1 minute.
+ (OCTAutoDeleteName *)remainingUntil:(int64_t)expiresMs now:(int64_t)nowMs NS_SWIFT_NAME(remaining(until:now:));

#pragma mark - Packets (section 4)

+ (NSData *)timerPacketWithPeriod:(int64_t)period
                          version:(int64_t)version
                             atMs:(int64_t)atMs
                       byReceiver:(BOOL)byReceiver
                        byDefault:(BOOL)byDefault
    NS_SWIFT_NAME(timerPacket(period:version:atMs:byReceiver:byDefault:));
/// The packet 165 this device sends for the timer it holds (on each connection, and as an answer).
+ (NSData *)timerPacketOfTimer:(OCTAutoDeleteTimer *)held NS_SWIFT_NAME(timerPacket(of:));
+ (nullable OCTAutoDeleteTimerPacket *)readTimerPacket:(NSData *)data NS_SWIFT_NAME(readTimer(_:));
/// nil for an anchor that is not 32 bytes.
+ (nullable NSData *)endPacketWithKind:(OCTAutoDeleteKind)kind
                                anchor:(NSData *)anchor
                           sentSeconds:(int64_t)sentSeconds
                                period:(int64_t)period
    NS_SWIFT_NAME(endPacket(kind:anchor:sentSeconds:period:));
+ (nullable OCTAutoDeleteEndPacket *)readEndPacket:(NSData *)data NS_SWIFT_NAME(readEnd(_:));
/// nil for an anchor or an author that is not 32 bytes.
+ (nullable NSData *)groupEndPacketWithKind:(OCTAutoDeleteKind)kind
                                     anchor:(NSData *)anchor
                                     author:(NSData *)author
                                sentSeconds:(int64_t)sentSeconds
                                     period:(int64_t)period
    NS_SWIFT_NAME(groupEndPacket(kind:anchor:author:sentSeconds:period:));
+ (nullable OCTAutoDeleteEndPacket *)readGroupEndPacket:(NSData *)data NS_SWIFT_NAME(readGroupEnd(_:));
/// A group text is named by its message id, big-endian, then 28 zero bytes (docs/PUSH_PREVIEWS.md).
+ (NSData *)textAnchorOfGroupMessageId:(uint32_t)messageId NS_SWIFT_NAME(textAnchor(groupMessageId:));
/// 32 bytes from 64 hex digits; nil otherwise.
+ (nullable NSData *)anchorFromHex:(nullable NSString *)hex NS_SWIFT_NAME(anchor(hex:));
+ (NSString *)hexOfData:(NSData *)data NS_SWIFT_NAME(hex(_:));

#pragma mark - Who may have a timer (section 2)

/// Whether the chat's info offers a timer: in a group, our own, to every member who may write.
+ (BOOL)offersTimerToPerson:(BOOL)person
                      saved:(BOOL)saved
                  community:(BOOL)community
                    contact:(BOOL)contact
                    blocked:(BOOL)blocked
                     member:(BOOL)member
                       role:(nullable NSString *)role
    NS_SWIFT_NAME(offersTimer(person:saved:community:contact:blocked:member:role:));

#pragma mark - The timer of a chat with a person (section 5.1)

+ (NSString *)lineOfPeriod:(int64_t)period byDefault:(BOOL)byDefault ours:(BOOL)ours
    NS_SWIFT_NAME(line(period:byDefault:ours:));
/// One change: the same version, changer and time.
+ (BOOL)isSameChange:(OCTAutoDeleteTimer *)a as:(OCTAutoDeleteTimer *)b NS_SWIFT_NAME(isSameChange(_:_:));
/**
 * Whether a change wins over the one held: the higher version; at one version the later time; at one time the lower
 * key of its changer. meKeyLower: our key is the lower of the two.
 */
+ (BOOL)change:(OCTAutoDeleteTimer *)candidate winsOver:(OCTAutoDeleteTimer *)held meKeyLower:(BOOL)meKeyLower
    NS_SWIFT_NAME(wins(_:over:meKeyLower:));
/// A change made on this device.
+ (OCTAutoDeleteOutcome *)setHeld:(OCTAutoDeleteTimer *)held period:(int64_t)period nowMs:(int64_t)nowMs byDefault:(BOOL)byDefault
    NS_SWIFT_NAME(set(held:period:nowMs:byDefault:));
/// A packet 165 from the contact.
+ (OCTAutoDeleteOutcome *)takeHeld:(OCTAutoDeleteTimer *)held packet:(NSData *)data meKeyLower:(BOOL)meKeyLower
    NS_SWIFT_NAME(take(held:packet:meKeyLower:));
/// Whether our key is the lower of the two, byte by byte (section 5.1, rule 3); keys in hex.
+ (BOOL)isKey:(NSString *)ourKey lowerThan:(NSString *)theirKey NS_SWIFT_NAME(isKey(_:lowerThan:));

#pragma mark - Our own timer in a group (section 5.2)

/// The line of a change of our own timer in a group, on this device only; nil when nothing changes.
+ (nullable NSString *)ownLineFromPeriod:(int64_t)heldPeriod toPeriod:(int64_t)period byDefault:(BOOL)byDefault
    NS_SWIFT_NAME(ownLine(from:to:byDefault:));

#pragma mark - When a message goes (section 6)

/// The period of a message without an end: of the change of the highest version made at or before its time.
+ (int64_t)periodAtTimeMs:(int64_t)timeMs changes:(nullable NSArray<OCTAutoDeleteChange *> *)changes
    NS_SWIFT_NAME(period(atMs:changes:));
/// The changes kept after one more is taken: the newest kOCTAutoDeleteKeptChanges by version, OCTAutoDeleteChange
/// objects. Untyped, as every array of objects objcTox returns to Swift: the tests hold objcTox twice (the app's copy and
/// theirs), and an array of one copy's objects does not bridge to a Swift array of the other's class.
+ (NSArray *)keepChanges:(nullable NSArray<OCTAutoDeleteChange *> *)changes
                   taken:(OCTAutoDeleteChange *)taken NS_SWIFT_NAME(keep(_:taken:));
/**
 * The end of a message of a chat with a person (Unix ms; 0: none). An end its packet carried counts from its sending,
 * never longer here than the period from its arrival; without one, the kept changes decide.
 */
+ (int64_t)personEndOurs:(BOOL)ours
                  timeMs:(int64_t)timeMs
               arrivedMs:(int64_t)arrivedMs
                     end:(nullable OCTAutoDeleteEndPacket *)end
                 changes:(nullable NSArray<OCTAutoDeleteChange *> *)changes
    NS_SWIFT_NAME(personEnd(ours:timeMs:arrivedMs:end:changes:));
/// The end of a message of a group: only the one its author gave it (0: none, it never goes).
+ (int64_t)groupEndOurs:(BOOL)ours arrivedMs:(int64_t)arrivedMs end:(nullable OCTAutoDeleteEndPacket *)end
    NS_SWIFT_NAME(groupEnd(ours:arrivedMs:end:));
/// Whether a device keeps a message: it has no end, or its end is still ahead.
+ (BOOL)keepsExpires:(int64_t)expiresMs nowMs:(int64_t)nowMs NS_SWIFT_NAME(keeps(expiresMs:nowMs:));
/// Whether a member serves a row of the group's history: more than 60 s left (section 8).
+ (BOOL)servesExpires:(int64_t)expiresMs nowMs:(int64_t)nowMs NS_SWIFT_NAME(serves(expiresMs:nowMs:));
/// Which end of a message a device keeps: the author's first is final, a relayed one stands until it comes.
+ (OCTAutoDeleteHeldEnd *)takeEndHeld:(nullable OCTAutoDeleteHeldEnd *)held incoming:(OCTAutoDeleteHeldEnd *)incoming
    NS_SWIFT_NAME(takeEnd(held:incoming:));
/// The ends sent again to a member who joins: of the last 7 days, more than 60 s left, never a private one, the newest
/// 32, oldest first (OCTAutoDeleteOwn objects, untyped as keepChanges says).
+ (NSArray *)resendOwn:(NSArray<OCTAutoDeleteOwn *> *)own nowMs:(int64_t)nowMs NS_SWIFT_NAME(resend(_:nowMs:));
/// The private text an end of kind 3 names (section 6, rule 3a), of `texts`, in the order they came: taken only
/// privately and first hand; the text its anchor names, else the newest without an anchor that came at most 60 s
/// before the end, which then takes the anchor (`takesAnchor`). -1: dropped (it never waits).
+ (NSInteger)bindPrivateEndAnchor:(NSString *)anchorHex
                        arrivedMs:(int64_t)arrivedMs
                        privately:(BOOL)privately
                        firstHand:(BOOL)firstHand
                            texts:(NSArray<OCTAutoDeletePrivateText *> *)texts
                      takesAnchor:(nullable BOOL *)takesAnchor
    NS_SWIFT_NAME(bindPrivateEnd(anchor:arrivedMs:privately:firstHand:texts:takesAnchor:));
/// Whether a device takes an end of a group from the member `senderKey` for a row of `authorKey` (section 8, rule 1;
/// version 2.1): the author's own (first hand) always; a relayed one only privately, from the member whose serve stored
/// that row here (`servedByKey`, nil for a row that came otherwise), at most 60 s before or after `storedMs`.
+ (BOOL)takesGroupEndFrom:(NSString *)senderKey
                   author:(NSString *)authorKey
                privately:(BOOL)privately
                arrivedMs:(int64_t)arrivedMs
                 servedBy:(nullable NSString *)servedByKey
                 storedMs:(int64_t)storedMs
    NS_SWIFT_NAME(takesGroupEnd(from:author:privately:arrivedMs:servedBy:storedMs:));

#pragma mark - A chat that begins (section 10)

/// The timer of a chat with a person that begins with the default; nil when the default does not apply.
+ (nullable OCTAutoDeleteTimer *)defaultTimerBegins:(NSString *)begins defaultPeriod:(int64_t)defaultPeriod nowMs:(int64_t)nowMs
    NS_SWIFT_NAME(defaultTimer(begins:defaultPeriod:nowMs:));
/// Our own period in a group that begins with the default; 0 when the default does not apply.
+ (int64_t)defaultOwnBegins:(NSString *)begins defaultPeriod:(int64_t)defaultPeriod
    NS_SWIFT_NAME(defaultOwn(begins:defaultPeriod:));

- (instancetype)init NS_UNAVAILABLE;

@end

NS_ASSUME_NONNULL_END
