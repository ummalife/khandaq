// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (#192, #48 packet copies): the reactions of a message of a group as its row keeps them (reactionsJSON):
 * [{"e":emoji,"p":[actors]}], at most 12 emoji of 128 actors each, then the entry of the times of each member's
 * newest reaction, last: {"e":"","p":[],"t":{"<KEY>":<seconds>}}, and, KHANDAQ (MSG-46), beside them when each
 * reaction as it stands was given: "s":{"<KEY>":<seconds>}. Ours is the actor kKQGroupOwnReactionMarker. The groups
 * submanager reads and writes them with these.
 */

/// The actor that is us among those of a message.
extern NSString *const kKQGroupOwnReactionMarker;

/// The reactions with `actor`'s taken off and, with `add`, `emoji` put on for them; nil when nothing is left.
NSString *_Nullable kqGroupReactionsApplyActor(NSString *_Nullable reactionsJSON, NSString *actor,
                                               NSString *_Nullable emoji, BOOL add);

/// The emoji `actor` holds on the message; nil for none.
NSString *_Nullable kqGroupReactionsActorEmoji(NSString *_Nullable reactionsJSON, NSString *actor);

/// The time of `actor`'s newest reaction kept with the reactions, in seconds; 0 for none.
uint32_t kqGroupReactionsActorTime(NSString *_Nullable reactionsJSON, NSString *_Nullable actor);

/// KHANDAQ (MSG-46): when a reaction that came in a packet with `sentAt` (0 for a packet without a time) was given, as
/// this device dates it at `now`: the time of the packet, never later than now; now for a packet without one.
uint32_t kqGroupReactionsShownTime(uint32_t sentAt, uint32_t now);

/// KHANDAQ (#48 packet copies): the reactions with `actor`'s times: `sentAt`, the time of their newest packet, and,
/// KHANDAQ (MSG-46), `shownAt`, when their reaction as it stands now was given; a time of 0 leaves the one kept. The
/// entry of the times always holds the times of the packets, empty too, by which the others know it. Past 12 x 128
/// actors timed, the times of the oldest other actor who shows no reaction now go first, else those of the oldest
/// other actor, by the later of the two.
NSString *_Nullable kqGroupReactionsWithActorTimes(NSString *_Nullable reactionsJSON, NSString *actor, uint32_t sentAt,
                                                   uint32_t shownAt);

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): the reactions of a whole as it is bound, those of its
/// first part (`first`) and those that came on its later parts before it was one (`later`, in their order), each on
/// the part it named. Of each member the newest by the time it was sent stands, its time with it, as a reaction that
/// comes keeps them; ours where the first holds none. KHANDAQ (MSG-46): a reaction that moves takes along when it was
/// given, and the reaction the first holds of a member, a later part holding it too, moves nobody and was given at the
/// earlier of the two times. Android makes them so (GroupWholeBook.oneReactions).
NSString *_Nullable kqGroupReactionsOfWhole(NSString *_Nullable first, NSArray<NSString *> *later);

NS_ASSUME_NONNULL_END
