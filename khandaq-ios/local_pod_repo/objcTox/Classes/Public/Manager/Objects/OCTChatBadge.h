// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTObject.h"

/**
 * KHANDAQ (task 19 B, 04.12.2026): a mark of the chat list (docs/DESIGN-chatlist-badges.md §6): a new reaction of
 * someone else to a message of ours, or an unread mention of us in a group, from the moment it came until its message
 * is seen on this device. Per device: nothing carries it to another.
 *
 * The uniqueIdentifier is "<kind>:<messageUniqueIdentifier>:<actor>" (no actor for a mention), so one person has one
 * reaction mark per message, as on the wire, and a message one mention mark.
 */
typedef NS_ENUM(NSInteger, OCTChatBadgeKind) {
    OCTChatBadgeKindReaction = 1,
    OCTChatBadgeKindMention = 2,
};

@interface OCTChatBadge : OCTObject

@property (nonnull) NSString *chatUniqueIdentifier;

/// The uniqueIdentifier of the message the mark is on.
@property (nonnull) NSString *messageUniqueIdentifier;

/// OCTChatBadgeKind.
@property NSInteger kind;

/// Who reacted (their key, upper case), or who wrote the mention.
@property (nonnull) NSString *actor;

/// The emoji of a reaction; empty for a mention.
@property (nonnull) NSString *emoji;

/// Where the message stands in the log (its sortTimestamp, else its date): the first in the log leads.
@property NSTimeInterval messageOrder;

/// When the mark came: the newest reaction gives the emoji of the row.
@property NSTimeInterval cameDateInterval;

+ (nonnull NSString *)identifierForKind:(OCTChatBadgeKind)kind
                messageUniqueIdentifier:(nonnull NSString *)messageUniqueIdentifier
                                  actor:(nullable NSString *)actor;

@end

RLM_ARRAY_TYPE(OCTChatBadge)
