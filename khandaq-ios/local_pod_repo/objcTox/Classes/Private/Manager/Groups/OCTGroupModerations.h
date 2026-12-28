// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTGroupModeration.h"

NS_ASSUME_NONNULL_BEGIN

/**
 * What OCTGroupModerations needs of the app: its clock and its waits, toxcore, the rows of the profile, the line kept
 * with a group that we left, our own leave, and the group's screens. Called on the main thread. Groups by their chat id
 * in upper case; members by their key in the group in upper case. A role is an OCTToxGroupRole, -1 when toxcore cannot
 * say.
 */
@protocol OCTGroupModerationsPlatform <NSObject>

- (int64_t)moderationNowMs NS_SWIFT_NAME(moderationNowMs());
/// A number from 0 to bound - 1.
- (uint32_t)moderationRandom:(uint32_t)bound NS_SWIFT_NAME(moderationRandom(_:));
/// Runs `block` on the main thread `seconds` later; what it returns cancels it.
- (dispatch_block_t)moderationAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block NS_SWIFT_NAME(moderationAfter(_:run:));
/// The group's number in toxcore now; -1 when toxcore does not have it.
- (int64_t)moderationGroupNumberOfChatId:(NSString *)chatId NS_SWIFT_NAME(moderationGroupNumber(chatId:));
- (nullable NSString *)moderationChatIdOfGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(moderationChatId(groupNumber:));
/// Whether the group is connected on this device, as its other settings ask (rule 3).
- (BOOL)moderationConnected:(uint32_t)groupNumber NS_SWIFT_NAME(moderationConnected(_:));
- (NSInteger)moderationSelfRole:(uint32_t)groupNumber NS_SWIFT_NAME(moderationSelfRole(_:));
- (nullable NSString *)moderationSelfKey:(uint32_t)groupNumber NS_SWIFT_NAME(moderationSelfKey(_:));
- (NSInteger)moderationRoleOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber NS_SWIFT_NAME(moderationRole(peer:group:));
- (nullable NSString *)moderationKeyOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber NS_SWIFT_NAME(moderationKey(peer:group:));
/// The number of the member of that key while toxcore reaches it; -1 otherwise.
- (int64_t)moderationPeerOfKey:(NSString *)key group:(uint32_t)groupNumber NS_SWIFT_NAME(moderationPeer(key:group:));
/// The role of a member by key (rule 1): toxcore's while it lists them, else the one kept here for the key, else
/// member.
- (NSInteger)moderationMemberRoleOfKey:(NSString *)key chatId:(NSString *)chatId NS_SWIFT_NAME(moderationMemberRole(key:chatId:));
- (BOOL)moderationSendToGroup:(uint32_t)groupNumber packet:(NSData *)packet NS_SWIFT_NAME(moderationSend(group:packet:));
- (BOOL)moderationSendToPeer:(uint32_t)peerId group:(uint32_t)groupNumber packet:(NSData *)packet
    NS_SWIFT_NAME(moderationSend(peer:group:packet:));
/// toxcore's removal of a member it lists (rules 8 and 28).
- (BOOL)moderationRemovePeer:(uint32_t)peerId group:(uint32_t)groupNumber NS_SWIFT_NAME(moderationRemove(peer:group:));
/// What a deletion or a purge takes from this device's rows (rules 30, 31 and 34); `moment`: taken at the moment of the
/// action, ours or with bit 0.
- (void)moderationApplyEntry:(OCTGroupModerationEntry *)entry chatId:(NSString *)chatId moment:(BOOL)moment
    NS_SWIFT_NAME(moderationApply(entry:chatId:moment:));
/// Our own device leaves the group and keeps it as a group that we left, its line kept already (rule 39).
- (void)moderationLeaveChatId:(NSString *)chatId NS_SWIFT_NAME(moderationLeave(chatId:));
/// KHANDAQ (docs/NETWORK.md rule 74): a ban of another member's key came to hold in the group, at our action or by
/// entries taken (from a manager at a join too): the device forgets when it first saw the key there.
- (void)moderationBanHeldKey:(NSString *)key chatId:(NSString *)chatId NS_SWIFT_NAME(moderationBanHeld(key:chatId:));
/// The line kept with the chat of the group (rules 39 and 40); nil for none.
- (nullable NSString *)moderationLineOfChatId:(NSString *)chatId NS_SWIFT_NAME(moderationLine(chatId:));
- (BOOL)moderationKeepLine:(NSString *)line chatId:(NSString *)chatId NS_SWIFT_NAME(moderationKeep(line:chatId:));
/// A row of the profile's key-value table (rule 73); nil for none.
- (nullable NSString *)moderationValueForKey:(NSString *)key NS_SWIFT_NAME(moderationValue(key:));
- (BOOL)moderationSetValue:(NSString *)value forKey:(NSString *)key NS_SWIFT_NAME(moderationSet(value:key:));
- (void)moderationRemoveValueForKey:(NSString *)key NS_SWIFT_NAME(moderationRemove(key:));
/// What the device holds for the group, or its line, changed: its screens read it again.
- (void)moderationChangedOfChatId:(NSString *)chatId NS_SWIFT_NAME(moderationChanged(chatId:));

@end

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): the entries held for a group at one moment, for a walk of rows that
 * may not read the profile, as a block on the queue of the realm, where a read of it would wait for itself. It says of
 * each row what -[OCTGroupModerations servesOfChatId:author:what:anchor:timeMs:] said when it was made, on any thread
 * and reading nothing else: an entry taken later is not in it. Made by -[OCTGroupModerations serveOfChatId:].
 */
@interface OCTGroupModerationServe : NSObject

- (instancetype)init NS_UNAVAILABLE;

/// servesOfChatId:author:what:anchor:timeMs: of its group, by the entries held when it was made.
- (BOOL)servesAuthor:(nullable NSString *)author
                what:(NSString *)what
              anchor:(nullable NSData *)anchor
              timeMs:(int64_t)timeMs NS_SWIFT_NAME(serves(author:what:anchor:timeMs:));

@end

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md): a group's moderation on this device, over the rules of OCTGroupModeration:
 * the packets `02 6F` and `02 70` as they come (both packet paths of the groups submanager, before the check of an
 * observer), the entries held for each group (rules 11, 16 and 73), the state that goes to a peer that joins and the
 * ban to a banned peer that joins, with its removal (rules 24 and 28), the asks of a joiner and the answers of a manager
 * (rules 25 to 27), a manager's action here (rules 8, 23 and 43), what a deletion or a purge takes from the rows here and
 * what the entries keep out (rules 30 to 37), and our own device removed or banned (rules 39 to 41). The same as
 * Android's GroupModeration.java.
 *
 * The entries of a group are one row of the profile (OCTNgcKeyValue): `kqmod_`, then the group's chat id (toxcore's
 * 32-byte chat id as 64 hex digits) in upper case, as `kqhl_` of the hidden list; its value is the entries held, 74
 * bytes each in ascending order of their bytes, in Base64; no entry, no row. Android keeps the same bytes under
 * `entries:` and the same chat id in lower case, in its own preferences `group_moderation`. The line of a group that
 * removed or banned us is the row `kqgroupout:` and the chat's unique id, next to the mark `kqgroupleft:` of a group
 * left (OCTRealmManager); Android keeps it under `line:`. Each platform's store is its own: none of it travels, and no
 * backup carries it (rule 75).
 *
 * Changes and toxcore's events: the main thread alone, as toxcore's callbacks of objcTox. What is held may be read on any
 * thread: a group's store, once published, is never changed again. Logs name a group by its number and say how many
 * entries came or went, never a key or a name (rule 77).
 */
@interface OCTGroupModerations : NSObject

@property (nonatomic, weak, nullable) id<OCTGroupModerationsPlatform> platform;

- (instancetype)initWithPlatform:(id<OCTGroupModerationsPlatform>)platform NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

/// `kqmod_`: the row of a group's entries starts with it; the group's chat id in upper case follows.
+ (NSString *)rowPrefix;

// ---- toxcore's events ----

/// A packet of this contract from a peer, by either path (rule 22): its role and key as toxcore gives them now.
- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId NS_SWIFT_NAME(packet(_:groupNumber:peerId:));
/// toxcore's peer join of another peer (rules 24 and 28).
- (void)peerJoinedGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId NS_SWIFT_NAME(peerJoined(groupNumber:peerId:));
/// A manager made another peer member, from observer or from moderator: it counts as a peer that joins (rule 24).
- (void)madeMemberGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId NS_SWIFT_NAME(madeMember(groupNumber:peerId:));
/// A join of our own (rule 25): three asks again.
- (void)selfJoinedGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(selfJoined(groupNumber:));
/// toxcore removed us, by its moderation event of a kick whose target is our own peer (rules 39 and 42): the group is
/// left at once, kept with its line.
- (void)removedGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(removed(groupNumber:));

// ---- what is held ----

/// Every entry held for a group, in ascending order of its bytes.
- (NSArray<OCTGroupModerationEntry *> *)heldForChatId:(nullable NSString *)chatId NS_SWIFT_NAME(held(chatId:));
/// Whether a member's key, 64 hex digits of any case, is banned here (rule 11).
- (BOOL)isBannedKey:(nullable NSString *)key chatId:(nullable NSString *)chatId NS_SWIFT_NAME(isBanned(key:chatId:));
/// The bans held for a group, the newest first (rule 44).
- (NSArray<OCTGroupModerationEntry *> *)bansForChatId:(nullable NSString *)chatId NS_SWIFT_NAME(bans(chatId:));
/// The line kept with a group that we left: kOCTGroupModerationLineRemoved, LineBanned, or nil.
- (nullable NSString *)lineForChatId:(nullable NSString *)chatId NS_SWIFT_NAME(line(chatId:));
/// Rule 40: a join of the group is refused while it is kept with the line of a ban.
- (BOOL)refusesJoinOfChatId:(nullable NSString *)chatId NS_SWIFT_NAME(refusesJoin(chatId:));

// ---- what the entries keep out (rules 32, 36 and 37) ----

/**
 * Rules 32 and 36: whether a message of the group by `author` that comes live is taken: a text by its anchor
 * (OCTGroupModeration textAnchorOfId:), a file by its anchor (fileAnchorOfHex:), an edit or a reaction with none. Its
 * time is now on this device, and while its author is banned here none of it is taken. The author's delete of a message
 * of their own always is. A message of no group, and one whose author has no key, always is; an anchor that is not 32
 * bytes, or 32 zero bytes, names nothing.
 */
- (BOOL)admitsLiveOfChatId:(nullable NSString *)chatId
                    author:(nullable NSString *)author
                      what:(NSString *)what
                    anchor:(nullable NSData *)anchor NS_SWIFT_NAME(admitsLive(chatId:author:what:anchor:));
/// Rule 36: whether a message of the group by `author` that a way of history brings is stored, at the time its author's
/// app wrote for it (`timeMs`), taken as it comes.
- (BOOL)admitsHistoryOfChatId:(nullable NSString *)chatId
                       author:(nullable NSString *)author
                         what:(NSString *)what
                       anchor:(nullable NSData *)anchor
                       timeMs:(int64_t)timeMs NS_SWIFT_NAME(admitsHistory(chatId:author:what:anchor:timeMs:));
/// Rule 37: whether a row of the group held here is served, by any way of history: none for which rule 36 holds, even
/// one stored before its entry came, at its time as the chat shows it (`timeMs`). A message private to the group is no
/// message of the group: it is not asked of.
- (BOOL)servesOfChatId:(nullable NSString *)chatId
                author:(nullable NSString *)author
                  what:(NSString *)what
                anchor:(nullable NSData *)anchor
                timeMs:(int64_t)timeMs NS_SWIFT_NAME(serves(chatId:author:what:anchor:timeMs:));
/// Rule 37 for a walk of rows that may not read the profile: the entries held for the group now, read here once
/// (OCTGroupModerationServe). Nil for a group of no id or with nothing held, which serves every row. On a thread that
/// may read the platform, before the walk.
- (nullable OCTGroupModerationServe *)serveOfChatId:(nullable NSString *)chatId NS_SWIFT_NAME(serve(chatId:));

// ---- an action made here ----

/// A manager's action (rules 1, 3, 8, 13, 23 and 43): done once its entries are held and went to the group. The removal
/// of a member it bans is a step of its own, -removeBannedOfChatId:action:.
- (OCTGroupModerationActionResult)moderateChatId:(nullable NSString *)chatId
                                          action:(OCTGroupModerationAction *)action NS_SWIFT_NAME(moderate(chatId:action:));
/// Rule 8, step 3, once the entries of a moderation went and ours after them by `01 42`, whether those went or not:
/// the member of each ban among the action's is removed while the ban is held and toxcore lists them. A moderator that
/// the founder bans is made a member first, by toxcore.
- (void)removeBannedOfChatId:(nullable NSString *)chatId
                      action:(OCTGroupModerationAction *)action NS_SWIFT_NAME(removeBanned(chatId:action:));

// ---- gone (rule 74) ----

/// The group went from this device, deleted or left with its history deleted: its entries, its asks and its waits go.
/// Its line goes with the chat's row, in the same write.
- (void)forgetChatId:(nullable NSString *)chatId NS_SWIFT_NAME(forget(chatId:));

@end

/// What OCTGroupModerations reads of an action: its entries in their order, each made from what the device holds then.
@interface OCTGroupModerationAction ()

@property (nonatomic, assign, readonly) NSUInteger count;
- (OCTGroupModerationKind)kindAtIndex:(NSUInteger)index;
/// The key, in upper case.
- (NSString *)keyAtIndex:(NSUInteger)index;
/// The entry, its `at` after what `store` holds for its key (rule 13); nil for a key that is not 64 hex digits.
- (nullable OCTGroupModerationEntry *)entryAtIndex:(NSUInteger)index
                                             store:(OCTGroupModerationStore *)store
                                               now:(uint64_t)now;

@end

NS_ASSUME_NONNULL_END
