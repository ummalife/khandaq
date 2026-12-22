// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTGroupHiddenList.h"

NS_ASSUME_NONNULL_BEGIN

/**
 * What OCTGroupHiddenLists needs of the app: its clock and its waits, toxcore, the rows of the profile, the group's log
 * and its screens. Called on the main thread. Groups by their chat id in upper case; members by their key in the group
 * in upper case. A role is an OCTToxGroupRole, -1 when toxcore cannot say.
 */
@protocol OCTGroupHiddenListsPlatform <NSObject>

- (int64_t)hiddenListNowMs NS_SWIFT_NAME(hiddenListNowMs());
/// A number from 0 to bound - 1.
- (uint32_t)hiddenListRandom:(uint32_t)bound NS_SWIFT_NAME(hiddenListRandom(_:));
/// Runs `block` on the main thread `seconds` later; what it returns cancels it.
- (dispatch_block_t)hiddenListAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block NS_SWIFT_NAME(hiddenListAfter(_:run:));
/// The group's number in toxcore now; -1 when toxcore does not have it.
- (int64_t)hiddenListGroupNumberOfChatId:(NSString *)chatId NS_SWIFT_NAME(hiddenListGroupNumber(chatId:));
- (nullable NSString *)hiddenListChatIdOfGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(hiddenListChatId(groupNumber:));
/// Whether the group is connected on this device, as its other settings ask (rule 2).
- (BOOL)hiddenListConnected:(uint32_t)groupNumber NS_SWIFT_NAME(hiddenListConnected(_:));
- (NSInteger)hiddenListSelfRole:(uint32_t)groupNumber NS_SWIFT_NAME(hiddenListSelfRole(_:));
- (NSInteger)hiddenListRoleOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber NS_SWIFT_NAME(hiddenListRole(peer:group:));
- (nullable NSString *)hiddenListKeyOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber NS_SWIFT_NAME(hiddenListKey(peer:group:));
/// The number of the member of that key while toxcore reaches it; -1 otherwise.
- (int64_t)hiddenListPeerOfKey:(NSString *)key group:(uint32_t)groupNumber NS_SWIFT_NAME(hiddenListPeer(key:group:));
- (BOOL)hiddenListSendToGroup:(uint32_t)groupNumber packet:(NSData *)packet NS_SWIFT_NAME(hiddenListSend(group:packet:));
- (BOOL)hiddenListSendToPeer:(uint32_t)peerId group:(uint32_t)groupNumber packet:(NSData *)packet
    NS_SWIFT_NAME(hiddenListSend(peer:group:packet:));
/// The line of rule 26 in the group's log, naming the peer; peerId -1: ourselves.
- (void)hiddenListLineInGroup:(uint32_t)groupNumber peerId:(int64_t)peerId hidden:(BOOL)hidden
    NS_SWIFT_NAME(hiddenListLine(group:peerId:hidden:));
/// A row of the profile's key-value table (rule 27); nil for none.
- (nullable NSString *)hiddenListValueForKey:(NSString *)key NS_SWIFT_NAME(hiddenListValue(key:));
- (BOOL)hiddenListSetValue:(NSString *)value forKey:(NSString *)key NS_SWIFT_NAME(hiddenListSet(value:key:));
- (void)hiddenListRemoveValueForKey:(NSString *)key NS_SWIFT_NAME(hiddenListRemove(key:));
/// The state the device holds for the group changed: its screens read it again.
- (void)hiddenListChangedOfChatId:(NSString *)chatId NS_SWIFT_NAME(hiddenListChanged(chatId:));

@end

/**
 * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md sections 4 and 7): a group's hidden member list on this device, over the
 * rules of OCTGroupHiddenList: the state that comes by either path (rules 8 to 12), what a founder or moderator sends to
 * a peer that joins, at once and again 5 to 11 s later (rule 14), and a change made here with its line and its pace of
 * 30 s (rules 7, 13, 15 and 26). The state is kept per group in rows of the profile (rule 27), never in a backup (rule
 * 29). Main thread only, as toxcore's callbacks of objcTox. Logs say what happened by the group's number. The same as
 * Android's GroupHiddenList.java.
 */
@interface OCTGroupHiddenLists : NSObject

@property (nonatomic, weak, nullable) id<OCTGroupHiddenListsPlatform> platform;

- (instancetype)initWithPlatform:(id<OCTGroupHiddenListsPlatform>)platform NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

/// `kqhl_`: every row of the store starts with it; the group's chat id in upper case follows.
+ (NSString *)rowPrefix;

/// A packet of this contract from a peer, by either path (rule 12).
- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId NS_SWIFT_NAME(packet(_:groupNumber:peerId:));
/// toxcore's peer join (rule 14).
- (void)peerJoinedGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId NS_SWIFT_NAME(peerJoined(groupNumber:peerId:));

/// The state this device holds for the group; nil for none, for Khandaq Community and for anything but a chat id.
- (nullable OCTGroupHiddenListState *)heldForChatId:(nullable NSString *)chatId NS_SWIFT_NAME(held(chatId:));
/// Whether the list is hidden from us (rule 17), `ourRole` as toxcore gives it (-1 for a group we left).
- (BOOL)hiddenFromChatId:(nullable NSString *)chatId ourRole:(NSInteger)ourRole NS_SWIFT_NAME(hiddenFrom(chatId:ourRole:));

/// Done when this device may hide or show the list now; NotAllowed or NotConnected otherwise (rules 1 to 3).
- (OCTGroupHiddenListResult)allowedForChatId:(nullable NSString *)chatId NS_SWIFT_NAME(allowed(chatId:));
/// A change made here: kept, its line, then the state to the group at the pace of rule 15. What is held already is Done
/// with nothing sent.
- (OCTGroupHiddenListResult)changeChatId:(nullable NSString *)chatId hidden:(BOOL)hidden NS_SWIFT_NAME(change(chatId:hidden:));

/// The group went from this device (rule 28): its state and its wait go.
- (void)forgetChatId:(nullable NSString *)chatId NS_SWIFT_NAME(forget(chatId:));

@end

NS_ASSUME_NONNULL_END
