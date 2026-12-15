// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (NOT-03, docs/WAKE.md): the senders' contract of waking a contact's phone, as the desktop's Air::Wake and the
 * reference tools/wake/build_wake_vectors.py have it: what is kept of a packet 181 (section 2), the request (4), what
 * an answer means (W7), and the plan of a profile's wakes (W1 to W9). Pure: no network, no clock, no storage. Every
 * vector of tools/wake/wake_vectors.json runs against it (WakeVectorsTests).
 */

typedef NS_ENUM(NSInteger, OCTWakeAddressKind) {
    /// `https://push.khandaq.org/toxfcm/fcm.php?...id=`: a device token.
    OCTWakeAddressKindToken = 0,
    /// `https://push.khandaq.org/wake?...r=`: a route id of the relay.
    OCTWakeAddressKindRoute,
};

/// W7: what an answer of the relay means.
typedef NS_ENUM(NSInteger, OCTWakeMeaning) {
    /// 2xx: the slot is used.
    OCTWakeMeaningThrough = 0,
    /// 429: this address waits 1 min, doubling, at most 2 h; the slot is kept.
    OCTWakeMeaningAddressBackoff,
    /// 401, 403: our signature; every wake of the profile waits 1 min, doubling, at most 2 h.
    OCTWakeMeaningProfileBackoff,
    /// 400, 404, 410: the relay does not know the address; nothing goes to it until a new packet 181.
    OCTWakeMeaningDead,
    /// Any other status: the slot is used.
    OCTWakeMeaningUsed,
    /// No answer (network, timeout, TLS refused, an answer over 8 KiB): the same slot again in 60 s.
    OCTWakeMeaningNone,
};

/// What is kept of a packet 181 (section 2).
@interface OCTWakeAddress : NSObject

@property (nonatomic, readonly) OCTWakeAddressKind kind;
/// The route id, or the token with its %XX escapes decoded.
@property (nonatomic, readonly, copy) NSString *identifier;
/// The capability, empty when the address has none.
@property (nonatomic, readonly, copy) NSString *capability;

- (instancetype)init NS_UNAVAILABLE;

@end

@interface OCTWakeRules : NSObject

/// The slots of W4 in ms after the newest thing that waits: at once, 45 s, 2, 5, 12 and 30 min, 1, 2, 4 and 6 h.
@property (class, nonatomic, readonly) NSArray<NSNumber *> *slotsMs;
@property (class, nonatomic, readonly) int64_t coalesceMs;
@property (class, nonatomic, readonly) int64_t retryMs;
@property (class, nonatomic, readonly) int64_t backoffFirstMs;
@property (class, nonatomic, readonly) int64_t backoffMaxMs;
@property (class, nonatomic, readonly) int64_t addressDays;
/// W10, section 4: what a call's wake asks the push services to keep it for, in seconds.
@property (class, nonatomic, readonly) int64_t callTtlSeconds;
/// The longest address, the limit of a packet 181 after its id.
@property (class, nonatomic, readonly) NSUInteger maxBytes;
/// The URL every wake goes to.
@property (class, nonatomic, readonly) NSString *wakeURL;

/// The address the bytes of a packet 181 after its id make (A1 to A7), or nil and the rule that refuses them in
/// `refusal`: size, utf8, character, prefix, query, twice, shape, route, token or cap.
+ (nullable OCTWakeAddress *)addressFromBytes:(nullable NSData *)bytes refusal:(NSString *_Nullable *_Nullable)refusal;

/// The same for an address kept as text (its UTF-8); nil refuses as `utf8`.
+ (nullable OCTWakeAddress *)addressFromText:(nullable NSString *)text refusal:(NSString *_Nullable *_Nullable)refusal;

/// The body of the wake, byte for byte: {"r":...,"sender":...,"cap":...} or {"token":...}; `cap` only with one.
+ (NSData *)bodyForAddress:(OCTWakeAddress *)address sender:(NSString *)sender;

/// What the signature signs: `<id or r>\n<sender>\n<ts>`.
+ (NSString *)preimageForAddress:(OCTWakeAddress *)address sender:(NSString *)sender timestamp:(int64_t)timestamp;

/// The lowercase hex HMAC-SHA256 of the pre-image under `secret`.
+ (NSString *)signatureWithSecret:(NSString *)secret
                          address:(OCTWakeAddress *)address
                           sender:(NSString *)sender
                        timestamp:(int64_t)timestamp;

/// W7; a status below 0 is no answer.
+ (OCTWakeMeaning)meaningOfStatus:(NSInteger)status;

/// The name the vectors give a meaning: through, address_backoff, profile_backoff, dead, used, none.
+ (NSString *)nameOfMeaning:(OCTWakeMeaning)meaning;

/// 1 min for the first refusal in a row, doubling, at most 2 h.
+ (int64_t)backoffMsForStrikes:(NSInteger)strikes;

/// W7: how long the address waits after no answer, counting those in a row: 1 min, doubling, at most 2 h.
+ (int64_t)missMsForMisses:(NSInteger)misses;

/// The last slot reached since `newest`, never one missed before it (Android's slotToSend); -1 for none.
+ (NSInteger)slotToSendFromNewest:(int64_t)newest now:(int64_t)now nextSlot:(NSInteger)nextSlot;

- (instancetype)init NS_UNAVAILABLE;

@end

/**
 * The plan of one profile's wakes (section 3). Its facts come as they change; what it remembers of the schedule lives
 * in memory only (W9). Times are Unix milliseconds. Main thread.
 */
@interface OCTWakePlan : NSObject

/// W2: our own node is online.
@property (nonatomic, assign) BOOL nodeOnline;

/// W2: the contact is online for Tox (a live link counts).
- (void)setContact:(NSString *)key online:(BOOL)online;
/// W1: the newest text of ours that waits for the contact, 0 for none.
- (void)setContact:(NSString *)key waitingSince:(int64_t)ms;
/// W1: Wait and call runs for the contact since, 0 for not.
- (void)setContact:(NSString *)key callSince:(int64_t)ms;
/// W3: a packet 181 accepted at `ms`: the address lives again and its backoff is gone.
- (void)setContact:(NSString *)key addressCameAt:(int64_t)ms;
/// W3 as kept across starts: the time the address came (0: none) and whether the relay said it is dead.
- (void)setContact:(NSString *)key addressAt:(int64_t)ms dead:(BOOL)dead;
/// The contact removed or blocked: nothing of them stays.
- (void)removeContact:(NSString *)key;
/// A start of the app: what is in memory goes (W9); our node is offline until it says otherwise.
- (void)restart;

/// The contacts the plan knows.
- (NSArray<NSString *> *)contacts;
/// W3 at `now`: the contact has an address that is alive and came within 180 days.
- (BOOL)canWakeContact:(NSString *)key at:(int64_t)now;
- (BOOL)isDeadContact:(NSString *)key;

/// The next contact a wake is due for at `now`, in the order of their keys, or nil. Its wake is then in flight
/// (W8: it is due for nothing more) until -answer:forContact:at:.
- (nullable NSString *)nextDueAt:(int64_t)now;
/// The answer of the wake in flight for the contact.
- (void)answer:(OCTWakeMeaning)meaning forContact:(NSString *)key at:(int64_t)now;
/// Whether a wake outside the plan (a file, a reaction, a group) may go to the contact at `now`: a usable address, our
/// node online, no backoff, no wait after no answer and no wake in flight.
- (BOOL)mayWakeOutsideThePlan:(NSString *)key at:(int64_t)now;
/// Such a wake goes: it is in flight (W8) until -answerOutsideThePlan:forContact:at:.
- (void)beginWakeOutsideThePlan:(NSString *)key;
/// W7 for it: the address and profile backoffs, a dead address; no slot moves.
- (void)answerOutsideThePlan:(OCTWakeMeaning)meaning forContact:(NSString *)key at:(int64_t)now;

/// The earliest time after `now` at which a check could wake somebody, nil for none until a fact changes.
- (nullable NSNumber *)nextCheckAfter:(int64_t)now;

@end

NS_ASSUME_NONNULL_END
