// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTWakePlan.h"

@class KhandaqRelayRoute;

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 2): what a profile keeps of each contact's address besides the address itself
 * (OCTFriend.pushToken): when it came and whether the relay said it is dead. In the profile's defaults
 * (OCTProfileDefaults, so the second space keeps its own), never in a log. The time is written when the address
 * changes, when it was dead and at most once a day otherwise.
 */
@interface OCTWakeAddressBook : NSObject

/// The book in the profile's defaults.
+ (instancetype)profileBook;

/// A book over `load` and `save` (the tests' dictionaries).
- (instancetype)initWithLoad:(NSDictionary *_Nullable (^)(void))load save:(void (^)(NSDictionary *_Nullable book))save;

/// When the contact's address came (Unix ms), 0 when the book holds none.
- (int64_t)addressAtForKey:(NSString *)key;
- (BOOL)isDeadForKey:(NSString *)key;
/// A packet 181 accepted at `now`: alive again; the time written when `changed`, when it was dead or a day old.
- (void)addressCameForKey:(NSString *)key changed:(BOOL)changed at:(int64_t)now;
/// An address the book did not hold yet (kept before the book existed): its time is `now`.
- (int64_t)addressAtForKey:(NSString *)key orFirstSeenAt:(int64_t)now;
- (void)markDeadForKey:(NSString *)key;
/// The contact removed or blocked.
- (void)forgetKey:(NSString *)key;

@end

/// What a check knows of one contact now.
@interface OCTWakeFacts : NSObject

@property (nonatomic, copy) NSString *key;
@property (nonatomic, assign) BOOL online;
/// The newest text of ours that waits for them (Unix ms), 0 for none.
@property (nonatomic, assign) int64_t waitingSince;
/// That text and its msgV3 hash, for the preview of a wake.
@property (nonatomic, copy, nullable) NSString *waitingText;
@property (nonatomic, copy, nullable) NSString *waitingHash;
/// KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the second that text was written in, its
/// msgV3 second; 0 when none waits. Its preview says it (ts), so that the row it puts in stands at the text's time.
@property (nonatomic, assign) int64_t waitingSecond;
/// The address as kept (OCTFriend.pushToken).
@property (nonatomic, copy, nullable) NSString *address;

@end

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 3): the wakes of one profile by the contract: the slots of W4 per contact for
 * a text that waits and for Wait and call, W5 to W9, the answers of W7, and the wakes outside the plan (a file, a
 * reaction, a group: one each). Every call goes the way of the profile's core (its route: through its proxy, or
 * nowhere while the network is held). Main thread (a wake outside the plan and Wait and call asked from another thread
 * go to it). Its blocks are set by OCTSubmanagerChatsImpl; the tests set their own.
 */
@interface OCTWakeService : NSObject

- (instancetype)initWithBook:(OCTWakeAddressBook *)book NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

/// The contacts with a text of ours that waits, and those of `keys` (Wait and call, a wake outside the plan).
@property (nonatomic, copy) NSArray<OCTWakeFacts *> *(^facts)(NSSet<NSString *> *keys);
@property (nonatomic, copy) BOOL (^nodeOnline)(void);
@property (nonatomic, copy) KhandaqRelayRoute *(^route)(void);
/// Our own public key, the sender of every wake.
@property (nonatomic, copy) NSString *_Nullable (^ownKey)(void);
/// The sealed preview fields (preview, pid) of a waiting text for the contact, or nil.
@property (nonatomic, copy) NSDictionary<NSString *, NSString *> *_Nullable (^previewFields)(NSString *key, NSString *text,
                                                                                            NSString *_Nullable hash, int64_t second);
/// KHANDAQ (NOT-03, docs/WAKE.md W10): the call preview fields for the contact under the call's event id (sealed, with
/// the hour of section 4), or nil.
@property (nonatomic, copy) NSDictionary<NSString *, NSString *> *_Nullable (^callPreviewFields)(NSString *key,
                                                                                                NSString *callEventId);
/// One request by `route`; `answered` gets the status, -1 for none (network, timeout, TLS refused, over 8 KiB).
@property (nonatomic, copy) void (^send)(NSURLRequest *request, KhandaqRelayRoute *route, void (^answered)(NSInteger status));
@property (nonatomic, copy) int64_t (^now)(void);
@property (nonatomic, copy) void (^log)(NSString *line);
/// Runs `block` at `atMs` (or soon after) on the main thread.
@property (nonatomic, copy) void (^schedule)(int64_t atMs, dispatch_block_t block);
/// The signing secret (Info.plist KhandaqPushRelayAuthSecret), empty for none: then no Authorization.
@property (nonatomic, copy) NSString *secret;

@property (nonatomic, readonly) OCTWakePlan *plan;
@property (nonatomic, readonly) OCTWakeAddressBook *book;

/// Something changed (a text waits, a contact went offline, our node came online): a check soon.
- (void)poke;
/// A check now.
- (void)check;
/// Wait and call for the contact begins now, or ends.
- (void)startCallForKey:(NSString *)key;
- (void)stopCallForKey:(NSString *)key;
/// One wake outside the plan (a file, a reaction, a group) to the contact at `address`, carrying `fields` (preview,
/// pid) when there are any; nothing when its address cannot take one now.
- (void)wakeOnceKey:(NSString *)key address:(nullable NSString *)address previewFields:(nullable NSDictionary<NSString *, NSString *> *)fields;
/// Whether a wake can go to the contact at `address` (D5: the words of Wait and call): an address of the contract,
/// alive, within 180 days, and a route that is not held.
- (BOOL)canWakeKey:(NSString *)key address:(nullable NSString *)address;
/// Whether the contact's phone published an address a wake can take: of the contract, alive, within 180 days (what
/// their notifications are, whatever this profile's network).
- (BOOL)hasAddressForKey:(NSString *)key address:(nullable NSString *)address;
/// The request of a wake to `address` (section 4), with the preview fields when there are any.
- (NSURLRequest *)requestForAddress:(OCTWakeAddress *)address previewFields:(nullable NSDictionary<NSString *, NSString *> *)fields;

@end

NS_ASSUME_NONNULL_END
