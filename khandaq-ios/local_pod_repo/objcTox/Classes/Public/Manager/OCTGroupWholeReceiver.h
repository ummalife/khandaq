// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): what a member of this version makes of the texts of a group and of
 * the maps (02 6E, OCTGroupWholeMap) their authors sent before them, as Android's GroupWholeReceiver does. The maps
 * wait for their parts in the order they came, at most 8 of one member and 64 of the group, a new one pushing out the
 * one that came first, each for 60 s from when it came. A text of a member is tried against the map of theirs that
 * took a part, then against those that took none, in the order they came: it is a map's next part when its UTF-8 has
 * that part's length, the block of a topic it opens with not counted, and, after the first part, it opens with the
 * block the first opened with. A map that took a part ends when a text of its author is not its next part; one that
 * took none waits on. A map that ends gives the texts it took back, each a message of its own; one that has all its
 * parts makes a whole when the SHA-256 of them put together, without their blocks, is the map's and they are UTF-8,
 * as toxcore gives words.
 *
 * One receiver for each group, in memory alone (7.4: after a restart no map waits). It stores, shows and notifies
 * nothing itself: each call says what notifies and when, and which texts are a whole (OCTGroupWholeNotice), and the app
 * does it. A text it takes holds its notification until a notice names it. The time is the app's, in ms, the same clock
 * for every call; a call first ends the maps past their 60 s, as the timer would have (tick:). Any thread, one call at
 * a time.
 *
 * tools/long-texts/build_long_text_vectors.py (Receiver: on_map, on_text, tick) is the same receiver of the live path;
 * LongTextVectorsTests holds the two together (wholeRuns), and GroupWholeReceiverTests what the runs do not reach.
 * The receive path of a group holds one for each group a map of which waits (OCTGroupWholeReceive).
 */

/// The maps of one member that wait at most (7.4).
FOUNDATION_EXPORT const NSUInteger kOCTGroupWholeReceiverMapsPerMember;
/// The maps of a group that wait at most (7.4).
FOUNDATION_EXPORT const NSUInteger kOCTGroupWholeReceiverMapsPerGroup;
/// A map waits this long from when it came (7.4).
FOUNDATION_EXPORT const int64_t kOCTGroupWholeReceiverMapWaitMs;

/**
 * What the app does: the rows notify at this time, as one message. For a whole, its rows in the order of its parts, its
 * words (the block of its first part and its parts put together without theirs) and its map as it came; for a text of
 * its own, its row alone, and no words and no map.
 */
@interface OCTGroupWholeNotice : NSObject

@property (nonatomic, assign, readonly) int64_t at;
/// The rows as the app named them when it gave their texts, in the order of the parts.
@property (nonatomic, copy, readonly) NSArray<NSString *> *rows;
/// The words of a whole, every character as its UTF-8 came, a U+FEFF they open with too; nil for a text of its own.
@property (nonatomic, copy, readonly, nullable) NSString *words;
@property (nonatomic, copy, readonly, nullable) NSData *map;

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/**
 * The history-signing key the member of `memberKey` (their key in the group, in the case the app gave it) announced in
 * the group, as this device learned it (OCTNgcSignedHistory learnedSigningKeyForGroupNumber:authorPubHex:); nil while
 * it knows none.
 */
typedef NSData *_Nullable (^OCTGroupWholeSigningKeyBlock)(NSString *memberKey);

@interface OCTGroupWholeReceiver : NSObject

/// The receiver of the group whose chat id is `groupId`, in hex of either case; `signingKey` gives its members' keys.
- (instancetype)initWithGroupId:(NSString *)groupId
                     signingKey:(OCTGroupWholeSigningKeyBlock)signingKey NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/**
 * A map of the group, `data`, from `member`: the sender toxcore names, which is its author (7.3). Dropped when its form
 * is wrong (7.3 rule 1) or its signature does not verify with its author's key, when that is known (rule 2,
 * OCTGroupWholeMap admits:groupId:authorKey:signingKey:). It pushes out the first of its author's when 8 of theirs
 * wait, and the first of the group's when 64 wait; their texts notify now.
 */
- (NSArray<OCTGroupWholeNotice *> *)map:(nullable NSData *)data
                             fromMember:(nullable NSString *)member
                                     at:(int64_t)at NS_SWIFT_NAME(map(_:from:at:));

/**
 * A text of `member` to the group, its words as toxcore gave them (UTF-8), stored as `row`: a private message is none,
 * and a copy of a text here, dropped before, never comes here (7.4). Taken as the next part of a map of theirs, it
 * holds its notification, and no notice names it yet unless it was the last part; not taken, it notifies now.
 */
- (NSArray<OCTGroupWholeNotice *> *)text:(NSData *)words
                                     row:(NSString *)row
                              fromMember:(nullable NSString *)member
                                      at:(int64_t)at NS_SWIFT_NAME(text(_:row:from:at:));

/// The timer: the maps whose 60 s are past by `now` end, in the order they came; their texts notify at that end.
- (NSArray<OCTGroupWholeNotice *> *)tick:(int64_t)now NS_SWIFT_NAME(tick(_:));

/// The client stops (7.4): every map ends now, as at its 60 s, and the texts it took notify now.
- (NSArray<OCTGroupWholeNotice *> *)ends:(int64_t)now NS_SWIFT_NAME(ends(_:));

/// When the first of the maps that wait ends, its 60 s past, for the timer; -1 when none waits.
- (int64_t)firstEnd;

/**
 * Whether a text of `member`, its words as toxcore gave them (UTF-8), would be taken now as the next part of a map of
 * theirs that waits, as text:row:fromMember:at: tries it; nothing changes. The receive path asks before its checks of a
 * copy by the words alone, which pass such a text (7.4): two parts of a whole may hold the same words.
 */
- (BOOL)takes:(NSData *)words fromMember:(nullable NSString *)member at:(int64_t)at NS_SWIFT_NAME(takes(_:from:at:));

/**
 * The words of a whole made of these texts as they are now, each its UTF-8 (7.4): the block of a topic the first
 * opens with, when it does, and the texts put together without theirs; nil when a text after the first does not open
 * with the block the first opened with, or with none as that one did, and for bytes that are no UTF-8. The words of a
 * notice are these of its texts as they came (LONG-TEXTS.md 7.6a: a text edited while its map waited makes none).
 */
+ (nullable NSString *)wordsOfTexts:(NSArray<NSData *> *)texts NS_SWIFT_NAME(words(ofTexts:));

/// The bytes of the block of a topic a text opens with, its UTF-8 (docs/DESIGN-group-topics.md 12.2), its line feed
/// with it; 0 for none. A map of the history weighs its parts without theirs (OCTGroupWholeRelayed).
+ (NSUInteger)blockBytesOfText:(NSData *)words NS_SWIFT_NAME(blockBytes(ofText:));

@end

NS_ASSUME_NONNULL_END
