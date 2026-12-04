// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 19 B, 04.12.2026): the rules of docs/DESIGN-chatlist-badges.md §2 that decide whether something that
 * came makes a mark of the chat list. Pure: the places that store a reaction or a group message ask them, and the tests
 * run the vectors of tools/chatlist-badges through them.
 */

/// What an edit does to the mention mark of its message (§2.2.5).
typedef NS_ENUM(NSInteger, OCTChatBadgeMentionEdit) {
    OCTChatBadgeMentionEditNone = 0,
    OCTChatBadgeMentionEditAdd = 1,
    OCTChatBadgeMentionEditDrop = 2,
};

/**
 * Whether the words of a group message name one of our keys in its mention block, or reply to a message of ours by the
 * key its reply head carries. The app sets it: the mention block and the reply head are read in Swift
 * (GroupMentionHelper, MessageReplyHelper), and objcTox does not parse them a second time.
 */
typedef BOOL (^OCTChatBadgeNamesUs)(NSString *text, NSArray<NSString *> *ourKeys);

/// Whether this device blocks the key (§2.1.5, §2.2): the app keeps the block list, and objcTox asks it.
typedef BOOL (^OCTChatBadgeIsBlocked)(NSString *key);

@interface OCTChatBadgeRules : NSObject

/// Set once by the app; nil (a test of objcTox alone) finds no mention.
@property (class, nonatomic, copy, nullable) OCTChatBadgeNamesUs namesUs;

/// Set once by the app; nil blocks nobody.
@property (class, nonatomic, copy, nullable) OCTChatBadgeIsBlocked isBlocked;

/// Asks isBlocked; NO without it, or without a key.
+ (BOOL)isBlockedKey:(nullable NSString *)key;

/// §2.1: a reaction to a message counts when the message is ours and the reaction is someone else's, from a key this
/// device does not block.
+ (BOOL)reactionCountsOnOurs:(BOOL)ours fromUs:(BOOL)fromUs blocked:(BOOL)blocked;

/// §2.2: a message is an unread mention of us when it is someone else's message in a group, not a private one, not from
/// a blocked or hidden member, and it names our key or replies to us.
+ (BOOL)mentionsUsInGroup:(BOOL)group
                     ours:(BOOL)ours
                isPrivate:(BOOL)isPrivate
            authorBlocked:(BOOL)authorBlocked
                  namesUs:(BOOL)namesUs;

/// Asks namesUs; NO without it, or without a key.
+ (BOOL)text:(nullable NSString *)text namesOneOf:(NSArray<NSString *> *)ourKeys;

/// §2.2.5: an edit that takes our key out takes the mark; one that puts it into a message not seen yet makes one.
+ (OCTChatBadgeMentionEdit)mentionAfterEditListed:(BOOL)listed unseen:(BOOL)unseen mentionsUsNow:(BOOL)mentionsUsNow;

@end

NS_ASSUME_NONNULL_END
