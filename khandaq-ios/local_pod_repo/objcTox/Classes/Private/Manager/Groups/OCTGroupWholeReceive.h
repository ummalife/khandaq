// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * What OCTGroupWholeReceive needs of the app: its clock and its waits, the signing keys its members announced, the rows
 * of the profile and the notice of what notifies. Main thread. A group is its chat id in hex, a member their key in the
 * group in hex, a row the uniqueIdentifier of its message.
 */
@protocol OCTGroupWholeReceivePlatform <NSObject>

/// The time of the maps, in ms: a clock that counts the sleep too, as their 60 s do.
- (int64_t)wholeNowMs NS_SWIFT_NAME(wholeNowMs());

/// Runs `block` on the main thread `delayMs` later, the sleep counted.
- (void)wholeAfterMs:(int64_t)delayMs run:(dispatch_block_t)block NS_SWIFT_NAME(wholeAfter(ms:run:));

/// The history-signing key the member announced in the group, as this device learned it; nil while it knows none.
- (nullable NSData *)wholeSigningKeyOfMember:(NSString *)member groupId:(NSString *)groupId
    NS_SWIFT_NAME(wholeSigningKey(member:groupId:));

/**
 * The rows, in the order of the parts, become one whole of `author` with these words and this map (docs/LONG-TEXTS.md
 * 7.4 and 7.9): NO, and nothing changed, when one of them is gone, is no text of `author` in the group or a part of a
 * whole already, or when the texts as they are now make other words (7.6a).
 */
- (BOOL)wholeBindRows:(NSArray<NSString *> *)rows
              groupId:(NSString *)groupId
               author:(NSString *)author
                words:(NSString *)words
                  map:(NSData *)map NS_SWIFT_NAME(wholeBind(rows:groupId:author:words:map:));

/// Whether the row is still stored: one deleted, its history cleared or its group left notifies nothing.
- (BOOL)wholeRowStored:(NSString *)row NS_SWIFT_NAME(wholeRowStored(_:));

/// The rows notify now as one message: a whole bound (`whole`, its rows in the order of its parts), or a text a map
/// gave back, a message of its own (its row alone).
- (void)wholeNotifyRows:(NSArray<NSString *> *)rows groupId:(NSString *)groupId whole:(BOOL)whole
    NS_SWIFT_NAME(wholeNotify(rows:groupId:whole:));

@end

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the live path of the wholes of a group, between the callbacks of
 * toxcore and the receiver of each group (OCTGroupWholeReceiver), in memory alone, as Android's GroupWholeReceive.
 * A map (02 6E) is taken from the member toxcore names as its sender, who is its author (7.3), after the check of the
 * observers: not from us. A text of a member, once stored, goes to the receiver of its group while a map of the group
 * waits; one a map takes holds its notification (holdsRow:) until a notice of the receiver names it. A whole binds its
 * rows (wholeBindRows:) and notifies once; a text given back notifies then as it would have when it came, one the
 * receive path has in hand excepted, which it notifies itself. A row gone by then notifies nothing, and a whole with a
 * row gone is none: its texts that are there are messages of their own. One timer at a time ends the maps at their
 * 60 s; the end of the session ends them all (ends), and none waits after it. Main thread.
 */
@interface OCTGroupWholeReceive : NSObject

@property (nonatomic, weak, nullable) id<OCTGroupWholeReceivePlatform> platform;

- (instancetype)initWithPlatform:(id<OCTGroupWholeReceivePlatform>)platform NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/// A map of the group, `data`, from `member`, the sender toxcore names; dropped by the receiver when its form is wrong
/// or its signature does not verify with the member's signing key, when one is known (7.3).
- (void)map:(NSData *)data groupId:(NSString *)groupId fromMember:(NSString *)member
    NS_SWIFT_NAME(map(_:groupId:from:));

/// Whether a text of `member` to the group would be taken now as the next part of a map of theirs that waits: the
/// checks of a copy by the words alone pass it (7.4). NO, and nothing looked at, while no map of the group waits.
- (BOOL)takesText:(NSString *)words groupId:(NSString *)groupId fromMember:(NSString *)member
    NS_SWIFT_NAME(takes(_:groupId:from:));

/**
 * A text of `member` to the group, stored as `row` by the receive path, its words as toxcore gave them; a private
 * message is none, and neither is a copy, which is dropped before. While no map of the group waits it costs one look
 * in memory. Taken by a map, it holds its notification; given back at once, it is the receive path's to notify.
 */
- (void)text:(NSString *)words row:(NSString *)row groupId:(NSString *)groupId fromMember:(NSString *)member
    NS_SWIFT_NAME(text(_:row:groupId:from:));

/// Whether a map that waits took the text stored as `row`, its notification held.
- (BOOL)holdsRow:(nullable NSString *)row NS_SWIFT_NAME(holds(_:));

/// The session ends: every map ends now, as at its 60 s, and the texts it took notify now.
- (void)ends;

@end

NS_ASSUME_NONNULL_END
