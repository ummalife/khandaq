// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTNewMemberHistory.h"

NS_ASSUME_NONNULL_BEGIN

typedef NSString *_Nullable (^OCTNewMemberHistoryStoreGetBlock)(NSString *key);
typedef BOOL (^OCTNewMemberHistoryStoreSetBlock)(NSString *key, NSString *value);
typedef void (^OCTNewMemberHistoryStoreRemoveBlock)(NSString *key);
typedef NSDictionary<NSString *, NSString *> *_Nonnull (^OCTNewMemberHistoryStorePrefixBlock)(NSString *prefix);

/**
 * KHANDAQ (inbox #137): what a device keeps for the history of new members (docs/DESIGN-history-new-members.md), in rows
 * of the profile's key-value table (OCTNgcKeyValue, Android's preferences of NewMemberHistoryStore): the setting it holds
 * for a group (section 1), the founder's own choice, when it joined a group and whether its attempt still waits (rules
 * 8, 20, 21), the serves it made (rule 22), and the rows it keeps as previews (rule 31). Groups by their chat id, members
 * and message ids by their hex, any case. Every time is Unix seconds, given by the caller. Thread-safe.
 */
@interface OCTNewMemberHistoryStore : NSObject

/// `kqnmh_`: every row of the store starts with it.
+ (NSString *)rowPrefix;

- (instancetype)initWithGetBlock:(OCTNewMemberHistoryStoreGetBlock)getBlock
                        setBlock:(OCTNewMemberHistoryStoreSetBlock)setBlock
                     removeBlock:(OCTNewMemberHistoryStoreRemoveBlock)removeBlock
                     prefixBlock:(OCTNewMemberHistoryStorePrefixBlock)prefixBlock
    NS_DESIGNATED_INITIALIZER NS_SWIFT_NAME(init(get:set:remove:prefix:));
- (instancetype)init NS_UNAVAILABLE;

#pragma mark The setting

/// The setting this device holds for the group: Visible for Khandaq Community, else what the founder said, Unknown when
/// it said nothing.
- (OCTNewMemberHistorySetting)heldForChatId:(nullable NSString *)chatIdHex NS_SWIFT_NAME(held(chatId:));
/// Keeps a value heard from the founder; anything but Visible or Hidden is not kept.
- (void)hold:(OCTNewMemberHistorySetting)value forChatId:(nullable NSString *)chatIdHex NS_SWIFT_NAME(hold(_:chatId:));
/// The founder's own choice on this device, Unknown when it never chose (rule 6).
- (OCTNewMemberHistorySetting)ownForChatId:(nullable NSString *)chatIdHex NS_SWIFT_NAME(own(chatId:));
/// The founder chose: its own choice, and the value it holds.
- (void)chooseVisible:(BOOL)visible forChatId:(nullable NSString *)chatIdHex NS_SWIFT_NAME(choose(visible:chatId:));

#pragma mark The join and the attempt

/// This device joined the group at `now`: its record starts here, and a new member's attempt waits (rule 8); a group
/// made here, or one the device held already, has no attempt.
- (void)joinedChatId:(nullable NSString *)chatIdHex at:(NSTimeInterval)now newMember:(BOOL)newMember NS_SWIFT_NAME(joined(chatId:at:newMember:));
/// When this device joined the group, whole seconds; 0 when it does not know.
- (uint64_t)joinedAtForChatId:(nullable NSString *)chatIdHex NS_SWIFT_NAME(joinedAt(chatId:));
/// When the attempt of a new member began; 0 when there is none (rule 20).
- (NSTimeInterval)attemptSinceForChatId:(nullable NSString *)chatIdHex NS_SWIFT_NAME(attemptSince(chatId:));
- (void)attemptOverForChatId:(nullable NSString *)chatIdHex NS_SWIFT_NAME(attemptOver(chatId:));
/// The groups whose attempt still waits, upper case.
- (NSArray<NSString *> *)attempts;
/// The device left the group: the setting, the join, the attempt, its serves to members and its previews go; a later join
/// is new again. The count of the device's serves stays: it is the device's, not the group's.
- (void)forgetChatId:(nullable NSString *)chatIdHex NS_SWIFT_NAME(forget(chatId:));

#pragma mark The serves (rule 22)

/// The times of this device's serves within the day before `now`, oldest first.
- (NSArray<NSNumber *> *)servesAt:(NSTimeInterval)now NS_SWIFT_NAME(serves(at:));
- (NSInteger)servesInLastHourAt:(NSTimeInterval)now NS_SWIFT_NAME(servesInLastHour(at:));
- (NSInteger)servesInLastDayAt:(NSTimeInterval)now NS_SWIFT_NAME(servesInLastDay(at:));
/// Whether this device served that member of that group within the day before `now`.
- (BOOL)servedMember:(nullable NSString *)memberKey inChatId:(nullable NSString *)chatIdHex at:(NSTimeInterval)now NS_SWIFT_NAME(served(member:chatId:at:));
- (void)recordServeOfMember:(nullable NSString *)memberKey inChatId:(nullable NSString *)chatIdHex at:(NSTimeInterval)now NS_SWIFT_NAME(recordServe(member:chatId:at:));

#pragma mark Previews (rule 31)

- (BOOL)isPreviewInChatId:(nullable NSString *)chatIdHex msgId:(nullable NSString *)msgIdHex NS_SWIFT_NAME(isPreview(chatId:msgId:));
- (void)markPreview:(BOOL)preview inChatId:(nullable NSString *)chatIdHex msgId:(nullable NSString *)msgIdHex NS_SWIFT_NAME(markPreview(_:chatId:msgId:));

@end

NS_ASSUME_NONNULL_END
