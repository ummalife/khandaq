// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// What the client does at a step of an invitation (the `actions` of tools/groups/group_settings_v2_vectors.json).
FOUNDATION_EXPORT NSString *const kOCTGroupInvitationCard;          ///< the invitation waits as a card
FOUNDATION_EXPORT NSString *const kOCTGroupInvitationTake;          ///< the invitation is taken (Join)
FOUNDATION_EXPORT NSString *const kOCTGroupInvitationTakeByItself;  ///< taken by itself, the answer a join waits for
FOUNDATION_EXPORT NSString *const kOCTGroupInvitationLeave;         ///< the instance the invitation began is left
FOUNDATION_EXPORT NSString *const kOCTGroupInvitationJoinById;      ///< the group is joined by its ID
FOUNDATION_EXPORT NSString *const kOCTGroupInvitationRefuseTooLong; ///< refused as typed: past 32 bytes
FOUNDATION_EXPORT NSString *const kOCTGroupInvitationRefuseEmpty;   ///< refused as typed: Enter password takes none

/// One step: what is done, and the password toxcore is given then (nil when nothing is taken or joined).
@interface OCTGroupInvitationStep : NSObject

@property (nonatomic, copy, readonly) NSArray<NSString *> *actions;
@property (nonatomic, copy, readonly, nullable) NSString *password;

@end

/**
 * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rules 8 and 9, and section 2, rule 6): one group taken by an
 * invitation, step by step, as the reference of tools/groups/build_group_settings_v2.py runs it.
 *
 * - An invitation waits as a card, or, while a join of the group by its ID that Enter password began waits, it is the
 *   answer that join waits for and is taken by itself with the password kept, once (9.5).
 * - Join takes it with what was typed (Join with a password), else with the password kept for the group, else none
 *   (rule 8); past 32 bytes it is refused as typed and nothing is taken (section 2, rule 1).
 * - A refusal for the password drops the password kept and offers Enter password (9.2); any other leaves them.
 * - Enter password leaves the instance and joins the group by its ID with the password typed, which is kept, and the
 *   join waits for an invitation (9.3, 9.5) while the line of 9.4 asks the contact whose invitation was taken last.
 * - The group synced, or left: nothing of this is kept.
 *
 * Whether a refusal is told, and the wait after it, are the runs of OCTGroupJoinRefusals. Inviters are whatever the
 * caller names them by (the contact's key in the app). Not thread-safe: one queue at a time.
 */
@interface OCTGroupPasswordJoin : NSObject

/// The password kept beside the chat id: one typed on an invitation, or kept for a join by its ID; nil for none.
@property (nonatomic, copy, nullable) NSString *held;
/// A join by its ID waits for an invitation, taken by itself (9.5).
@property (nonatomic, assign) BOOL waits;
/// Who sent the invitation on the card.
@property (nonatomic, copy, nullable) NSString *card;
/// Who sent the invitation taken last.
@property (nonatomic, copy, nullable) NSString *inviter;
/// The last refusal was for the password: Enter password is offered (9.2).
@property (nonatomic, assign) BOOL asks;
/// Rule 9.4: the inviter the line asks while the join by its ID waits; nil for no line.
@property (nonatomic, copy, nullable) NSString *line;

/// Section 2, rules 1 and 2: the password with its white space around taken off (Unicode Zs, Zl, Zp and U+0009 to
/// U+000D), and whether it fits in 32 bytes of UTF-8.
+ (NSString *)cleanPassword:(NSString *)typed fits:(nullable BOOL *)fits NS_SWIFT_NAME(cleanPassword(_:fits:));

/// An invitation from `inviter` came.
- (OCTGroupInvitationStep *)invitedFrom:(NSString *)inviter NS_SWIFT_NAME(invited(from:));
/// Join (`typed` nil) or Join with a password on the card.
- (OCTGroupInvitationStep *)joinTyped:(nullable NSString *)typed NS_SWIFT_NAME(join(typed:));
/// The members refused the group, for its password or for another reason.
- (void)refusedForPassword:(BOOL)password NS_SWIFT_NAME(refused(forPassword:));
/// Enter password, offered after a refusal for the password only (`asks`).
- (OCTGroupInvitationStep *)enterTyped:(NSString *)typed NS_SWIFT_NAME(enter(typed:));
/// The group synced, or was left.
- (void)reset;

/// Whether anything is kept: a password, a join that waits, an offer or a line.
@property (nonatomic, assign, readonly) BOOL keepsAnything;

/// What is kept between starts of the app (section 2, rule 6; 9.6): the password, the join that waits and the line.
- (NSString *)serialized;
+ (instancetype)fromSerialized:(nullable NSString *)serialized;

@end

NS_ASSUME_NONNULL_END
