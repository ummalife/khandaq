// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTGroupWholeMap.h"

NS_ASSUME_NONNULL_BEGIN

/// A text of a group as the rows of the profile keep it: its row, its words as stored, and whether it may be a part.
@interface OCTGroupWholeRelayedRow : NSObject

/// The uniqueIdentifier of its message.
@property (nonatomic, copy, readonly) NSString *row;
/// Its words as stored, in UTF-8.
@property (nonatomic, copy, readonly) NSData *words;
/// Of no whole yet, and taken by no map of the group that waits (OCTGroupWholeReceive holdsRow:).
@property (nonatomic, assign, readonly) BOOL free;

- (instancetype)initWithRow:(NSString *)row words:(NSData *)words free:(BOOL)free NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// What a member takes of a map of the history: the author's map as it came, what it says, its author and the ids.
@interface OCTGroupWholeRelayedRead : NSObject

/// The author's map as it came, the first 106 + 2N bytes of the packet.
@property (nonatomic, copy, readonly) NSData *map;
/// What the map says: the bytes of each part, their hash, and what its author signed (7.3).
@property (nonatomic, strong, readonly) OCTGroupWholeMapRead *says;
/// The author's key in the group, in capitals.
@property (nonatomic, copy, readonly) NSString *author;
/// The message id of each part, in their order, 8 digits of hex in small letters.
@property (nonatomic, copy, readonly) NSArray<NSString *> *ids;

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/**
 * What OCTGroupWholeRelayed needs of the app: its clock, the signing keys the members announced and the rows of the
 * profile. Main thread. A group is its chat id in hex, a member their key in the group in hex, a row the
 * uniqueIdentifier of its message. The clock, the keys and the bind are those of OCTGroupWholeReceivePlatform, by the
 * same selectors.
 */
@protocol OCTGroupWholeRelayedPlatform <NSObject>

/// The time of the maps, in ms: a clock that counts the sleep too, as their 60 s do.
- (int64_t)wholeNowMs NS_SWIFT_NAME(wholeNowMs());
/// The history-signing key the member announced in the group, as this device learned it; nil while it knows none.
- (nullable NSData *)wholeSigningKeyOfMember:(NSString *)member groupId:(NSString *)groupId
    NS_SWIFT_NAME(wholeSigningKey(member:groupId:));
/**
 * The first text of `author` to the group under the message id (8 digits of hex) that the profile keeps, the one that
 * came first; nil when there is none. A file, a private message or a line of the group is no text.
 */
- (nullable OCTGroupWholeRelayedRow *)wholeTextOfAuthor:(NSString *)author
                                              messageId:(NSString *)messageId
                                                groupId:(NSString *)groupId
    NS_SWIFT_NAME(wholeText(author:messageId:groupId:));
/// The rows, in the order of the parts, become one whole of `author` with these words and this map (7.4 and 7.9); NO,
/// and nothing changed, when they are not texts of `author` in the group that may be one.
- (BOOL)wholeBindRows:(NSArray<NSString *> *)rows
              groupId:(NSString *)groupId
               author:(NSString *)author
                words:(NSString *)words
                  map:(NSData *)map NS_SWIFT_NAME(wholeBind(rows:groupId:author:words:map:));

@end

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the map of a whole as a member serves it with the history of a
 * group, the private packet 02 6E, as Android's GroupWholeRelayed: the map its author sent the group (7.3,
 * OCTGroupWholeMap), the author's key in the group and the message id of each part, in their order.
 *
 *     map(106 + 2N) | author_pub(32) | N x message id(4)
 *
 * 138 + 6N bytes. A member drops one whose map is to be dropped by 7.3 rule 1, whose author's history-signing key it
 * does not know, or whose signature does not verify: who served it says nothing of who wrote it. It keeps the others
 * in memory alone, at most 64 for a group, a new one pushing out the one that came first, each for 60 s, until it
 * holds a text of that author under each of its ids. It looks for them when the map comes and when a row of the
 * history (01 02) of that author under one of its ids comes, stored or found here already; a live text that comes
 * after the map does not make it look. Once it holds them all, the map is done: those texts are a whole, bound as a
 * live one is, when each is free, they open with one block of a topic or with none, and their lengths and the SHA-256
 * of them put together, without their blocks, are the map's. A whole made so notifies nothing. The end of the
 * session drops every map.
 *
 * tools/long-texts/build_long_text_vectors.py (relayed_map, read_relayed, Receiver.on_relayed, on_history and
 * try_relayed) is the same; LongTextVectorsTests holds the two together (relayedWrites, relayedReads and the runs of
 * the history). Main thread.
 */
@interface OCTGroupWholeRelayed : NSObject

@property (nonatomic, weak, nullable) id<OCTGroupWholeRelayedPlatform> platform;

- (instancetype)initWithPlatform:(id<OCTGroupWholeRelayedPlatform>)platform NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/**
 * The map of the history of a whole, as a serve sends it: its author's map as it came, the author's key and the
 * message id of each part, in their order. nil when the map is to be dropped by 7.3 rule 1, when the key is not 32
 * bytes of hex, or when there is not one id of 4 bytes of hex for each part.
 */
+ (nullable NSData *)packetWithMap:(nullable NSData *)map
                            author:(nullable NSString *)author
                               ids:(nullable NSArray<NSString *> *)ids NS_SWIFT_NAME(packet(map:author:ids:));

/**
 * A map of the history as a member takes it, or nil to drop it: its map is to be dropped by 7.3 rule 1, or what
 * follows it is not the author's key and one id for each part, no fewer bytes and no more.
 */
+ (nullable OCTGroupWholeRelayedRead *)readPacket:(nullable NSData *)data NS_SWIFT_NAME(read(_:));

/// Whether a packet is a row of the history, 01 02, of any length.
+ (BOOL)isHistoryRowPacket:(nullable NSData *)data NS_SWIFT_NAME(isHistoryRow(_:));

/// A map of the history of the group, `data`, from the member that serves it: kept unless it is to be dropped, and it
/// looks for its texts at once.
- (void)relayed:(NSData *)data groupId:(NSString *)groupId NS_SWIFT_NAME(relayed(_:groupId:));

/**
 * A row of the history of the group (01 02), `data`, once the receive path handled it, stored or found here already:
 * the message id of its text at 8 and its author's key at 12. Another packet, or one too short for both, says nothing.
 */
- (void)historyRow:(NSData *)data groupId:(NSString *)groupId NS_SWIFT_NAME(historyRow(_:groupId:));

/// A row of the history of the group came: a text of `author` under the message id. Each map kept of that author that
/// names the id looks for its texts; no other does.
- (void)historyOfAuthor:(NSString *)author
              messageId:(NSString *)messageId
                groupId:(NSString *)groupId NS_SWIFT_NAME(history(author:messageId:groupId:));

/// The session ends: no map is kept after it.
- (void)ends;

@end

NS_ASSUME_NONNULL_END
