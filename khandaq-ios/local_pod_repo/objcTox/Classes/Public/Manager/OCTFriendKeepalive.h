// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1 and 4.2): the keepalive, the friend custom lossless packet 185, [185][flags].
 * The flag 0x01 says that its sender puts chunks (182, OCTMessageChunks) together; a packet of one byte, or one without
 * the flag, says no. This client sends [185][0x01] to every friend whose link is up, as soon as the link comes up and then
 * every kOCTFriendKeepaliveIntervalMs, from the loop that runs Tox (OCTTox) and from nothing else: while iOS lets the app
 * run, in the foreground, in the background and during a push wake. A phone asleep sends nothing, so Android sees its
 * link go with toxcore's own pings and never starts its network again for it (4.4).
 *
 * What a friend's keepalive said since their link came up is live, kept here by friend number; what their last one said
 * is remembered with the profile by their public key (rememberedOfPublicKey:). Both decide how a text longer than one
 * Tox message goes to them (goesWithBytes:...). Android's ConnectionHealthMonitor and DirectTextRoute are the other side;
 * AntidoteTests holds this one to tools/long-texts/long_text_vectors.json.
 */
FOUNDATION_EXPORT const uint8_t kOCTFriendKeepalivePacketId;
FOUNDATION_EXPORT const uint8_t kOCTFriendKeepaliveFlagReassembles;
/// A keepalive goes to a friend whose link is up this often, the first as soon as it comes up.
FOUNDATION_EXPORT const int64_t kOCTFriendKeepaliveIntervalMs;
/// How long after a friend's link came up a whole text that waits gives their first keepalive.
FOUNDATION_EXPORT const int64_t kOCTFriendKeepaliveGraceMs;
/// The most bytes of text one Tox message carries: 1372 less the 38 msgV3 keeps for its id and time.
FOUNDATION_EXPORT const NSUInteger kOCTFriendKeepaliveMessageBytes;

/// How one message of a text to a person goes (docs/LONG-TEXTS.md 4.1).
typedef NS_ENUM(NSInteger, OCTLongTextGoes) {
    /// As one Tox message: at most kOCTFriendKeepaliveMessageBytes.
    OCTLongTextGoesOne,
    /// Whole, in chunks, now.
    OCTLongTextGoesChunks,
    /// Whole, once the friend's keepalive says they put chunks together.
    OCTLongTextGoesWaits,
    /// In parts of one Tox message each.
    OCTLongTextGoesParts,
};

/// What one pass of the keepalives found.
@interface OCTFriendKeepaliveTick : NSObject

/// The friends due a keepalive now.
@property (copy, nonatomic, readonly) NSArray<NSNumber *> *sendTo;
/// The friends whose link has been up for kOCTFriendKeepaliveGraceMs with no keepalive: told once a link.
@property (copy, nonatomic, readonly) NSArray<NSNumber *> *graceOver;

@end

@interface OCTFriendKeepalive : NSObject

/// The keepalive this client sends: [185][0x01].
+ (NSData *)packet;

/// Whether a keepalive says that its sender puts chunks together.
+ (BOOL)packetSaysReassembles:(NSData *)packet NS_SWIFT_NAME(saysReassembles(_:));

/**
 * How a message of `bytes` bytes of UTF-8 goes to a friend: whether their link is up and for how long, what their
 * keepalive said on it (nil while none came) and what is remembered of them (nil for a friend never heard).
 */
+ (OCTLongTextGoes)goesWithBytes:(NSUInteger)bytes
                          online:(BOOL)online
                        onlineMs:(int64_t)onlineMs
                            live:(nullable NSNumber *)live
                      remembered:(nullable NSNumber *)remembered
    NS_SWIFT_NAME(goes(bytes:online:onlineMs:live:remembered:));

/// What the last keepalive of the friend with `publicKey` said, as the profile open now keeps it; nil if never heard.
/// The main thread.
+ (nullable NSNumber *)rememberedOfPublicKey:(nullable NSString *)publicKey NS_SWIFT_NAME(remembered(publicKey:));

/// Keeps what a keepalive of the friend with `publicKey` said, and returns what was kept before. The main thread.
+ (nullable NSNumber *)remember:(BOOL)reassembles ofPublicKey:(NSString *)publicKey
    NS_SWIFT_NAME(remember(_:publicKey:));

/// Milliseconds on a steady clock that counts the device's sleep: the clock of everything here.
+ (int64_t)nowMs;

/**
 * A keepalive of `friendNumber` said whether they put chunks together. Returns whether that is news since their link
 * came up: it is their first, or it says otherwise than the one before it.
 */
- (BOOL)friendNumber:(uint32_t)friendNumber saidReassembles:(BOOL)reassembles
    NS_SWIFT_NAME(friendNumber(_:saidReassembles:));

/// The link of `friendNumber` came up, or went: a link that goes takes with it what their keepalive said on it.
- (void)friendNumber:(uint32_t)friendNumber linkUp:(BOOL)up atMs:(int64_t)nowMs
    NS_SWIFT_NAME(friendNumber(_:linkUp:atMs:));

/// What the keepalive of `friendNumber` said since their link came up: nil while none came.
- (nullable NSNumber *)liveOfFriendNumber:(uint32_t)friendNumber NS_SWIFT_NAME(live(friendNumber:));

/// How long the link of `friendNumber` has been up at `nowMs`, as seen here; 0 for one not seen up yet.
- (int64_t)linkedMsOfFriendNumber:(uint32_t)friendNumber atMs:(int64_t)nowMs
    NS_SWIFT_NAME(linkedMs(friendNumber:atMs:));

/**
 * One pass at `nowMs` over the friends `friendNumbers`, of whom `linked` have their link up: who is due a keepalive, and
 * whose link has been up for kOCTFriendKeepaliveGraceMs with none. A friend whose link is not up is forgotten until it is,
 * and one no longer in the list for good: their number may come back as another person.
 */
- (OCTFriendKeepaliveTick *)tickAtMs:(int64_t)nowMs friendNumbers:(NSArray<NSNumber *> *)friendNumbers linked:(NSSet<NSNumber *> *)linked
    NS_SWIFT_NAME(tick(atMs:friendNumbers:linked:));

/// The keepalive went to `friendNumber` at `nowMs`.
- (void)sentToFriendNumber:(uint32_t)friendNumber atMs:(int64_t)nowMs NS_SWIFT_NAME(sent(friendNumber:atMs:));

@end

NS_ASSUME_NONNULL_END
