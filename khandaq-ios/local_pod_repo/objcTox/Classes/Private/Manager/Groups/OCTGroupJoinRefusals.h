// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// Why the members of a group do not let us in, as toxcore says it (tox_group_join_fail_cb).
typedef NS_ENUM(NSInteger, OCTGroupRefusal) {
    OCTGroupRefusalUnknown = 0,
    OCTGroupRefusalPeerLimit = 1,
    OCTGroupRefusalInvalidPassword = 2,
};

/**
 * KHANDAQ (parity GRP-05, docs/GROUP-SETTINGS.md section 4): the groups whose members refused us, by their chat ids:
 * whether the person is told, and when the join is tried again by itself. The desktop's Air::GroupJoinRefusals, the
 * same rules and the same vectors (tools/groups/group_settings_vectors.json, refusal_cases).
 *
 * - A wrong password of a group we were never in (not a member): not tried again until the person does something
 *   about it, or the app starts again. No password of theirs comes by itself.
 * - Any other refusal is tried again after +retryDelaysMs, longer each time: the founder may raise the limit or take
 *   back the password a member missed the change of, and one member who was away refuses by what they know, while
 *   the others would let us in.
 * - The person is told of the first refusal, and of the first one for another reason; never again at each try.
 *
 * Only records, no toxcore and no clock of its own: the caller says what time it is, on one monotonic clock in
 * milliseconds. Chat ids are compared without regard to case. Thread-safe.
 */
@interface OCTGroupJoinRefusals : NSObject

/// The waits after the first refusal for one reason, the second, the third, and each later one, in milliseconds:
/// 20 s, 1 min, 3 min, 10 min.
+ (NSArray<NSNumber *> *)retryDelaysMs;

/// A refusal came. YES when the person is told: the first, or one for another reason than the last.
- (BOOL)noteChatIdHex:(NSString *)chatIdHex
               reason:(OCTGroupRefusal)reason
               member:(BOOL)member
                nowMs:(int64_t)nowMs NS_SWIFT_NAME(note(chatIdHex:reason:member:nowMs:));

/// Whether the group is not reconnected by itself now: it refused us, and it is asked again only in its time.
- (BOOL)holdsChatIdHex:(NSString *)chatIdHex NS_SWIFT_NAME(holds(chatIdHex:));

/// The chat ids to try again now, sorted; the next try of each is counted from now (the longest wait: a try nobody
/// answers means nobody who could is online).
- (NSArray<NSString *> *)takeDueAtMs:(int64_t)nowMs NS_SWIFT_NAME(takeDue(atMs:));

/// When the group is tried again by itself; -1 when it is not (a wrong password of a group we were never in), or
/// when it did not refuse us.
- (int64_t)dueMsForChatIdHex:(NSString *)chatIdHex NS_SWIFT_NAME(dueMs(chatIdHex:));

/// The earliest try of any group; -1 when none is due by itself.
- (int64_t)nextDueMs;

/// The refusals for the last reason, one after another; 0 when the group did not refuse us.
- (NSInteger)timesForChatIdHex:(NSString *)chatIdHex NS_SWIFT_NAME(times(chatIdHex:));

/// We are in, the group is left, the person asked for it again, or an invitation to it was taken.
- (void)forgetChatIdHex:(NSString *)chatIdHex NS_SWIFT_NAME(forget(chatIdHex:));

@end

NS_ASSUME_NONNULL_END
