// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTObject.h"

/// The times of a row: when it was stored here (dateInterval), when it was sent (tssent), when it was received (tsrcvd).
typedef NS_ENUM(NSInteger, OCTForumTopicDatedTime) {
    OCTForumTopicDatedTimeStored = 0,
    OCTForumTopicDatedTimeSent = 1,
    OCTForumTopicDatedTimeReceived = 2,
};

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33; schema 58): a time of a row of a group with topics, by its
 * second, which an index reads: the rows near the time a reply's head names are read by the 11 seconds around it, never
 * through the rows of the group (task 48). Only the groups this device knows to have topics keep them
 * (OCTForumTopicPlaces); every other row pays nothing for them.
 *
 * A row keeps one for each of its times the quote over a reply dates it by (ReplyTargetMatcher): when it was stored
 * here, and when it was sent (tssent) or received (tsrcvd) when that is known. The uniqueIdentifier is
 * "<message>|<n>", n the time (identifierOfMessage:time:), so the times of a row deleted are found by their key.
 */
@interface OCTForumTopicDated : OCTObject

/// The second of the time, Unix, as the time is cut (floor).
@property int64_t second;

/// The chat of the row, read in memory: an index of it would make the reads go through the chat.
@property (nonnull) NSString *chatUniqueIdentifier;

@property (nonnull) NSString *messageUniqueIdentifier;

+ (nonnull NSString *)identifierOfMessage:(nonnull NSString *)messageUniqueIdentifier
                                     time:(OCTForumTopicDatedTime)time NS_SWIFT_NAME(identifier(ofMessage:time:));

@end

RLM_ARRAY_TYPE(OCTForumTopicDated)
