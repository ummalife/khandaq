// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTNewMemberHistory.h"
#import "OCTNewMemberHistoryStore.h"
#import "OCTNgcGroupHistSync.h"

@class OCTChat;
@class OCTMessageAbstract;

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (inbox #137): the new member's side of the history for new members (docs/DESIGN-history-new-members.md,
 * sections 3 and 5), Android's NewMemberHistoryClient: the attempt that asks one member at a time, the lowest key first
 * (`02 60`), the session it opens on a serving answer (`02 61`), the rows it takes in it (the window of the history sync,
 * the previews of `02 62`, the voice notes of `02 63` and `02 64`), the end of a serve (`02 65` or 30 s without a
 * packet) and what it asks next. Everything runs on the main thread, where the callbacks of toxcore and the writes of the
 * profile are; what toxcore and the profile say comes in through the blocks the submanager sets.
 */
@interface OCTNewMemberHistoryClient : NSObject <OCTNgcGroupHistSyncSessionWindow>

- (instancetype)initWithStore:(OCTNewMemberHistoryStore *)store NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

/// The group's chat id, upper case; nil when toxcore does not hold the group.
@property (nonatomic, copy, nullable) NSString *_Nullable (^chatIdForGroupNumberBlock)(uint32_t groupNumber);
/// The number toxcore gives the group now; -1 when it does not hold it.
@property (nonatomic, copy, nullable) int64_t (^groupNumberForChatIdBlock)(NSString *chatIdHex);
/// The peers toxcore lists in the group, with whether they are online, observers or keys of ours.
@property (nonatomic, copy, nullable) NSArray<OCTNewMemberHistoryPeer *> *_Nonnull (^peersBlock)(uint32_t groupNumber);
/// Whether this device is an observer of the group, which toxcore lets send no custom packet (rule 15).
@property (nonatomic, copy, nullable) BOOL (^selfIsObserverBlock)(uint32_t groupNumber);
/// The key of a peer, upper case; nil when toxcore does not know it.
@property (nonatomic, copy, nullable) NSString *_Nullable (^peerKeyBlock)(uint32_t groupNumber, uint32_t peerId);
/// A private lossless packet to the member of that key; NO when toxcore did not take it.
@property (nonatomic, copy, nullable) BOOL (^sendBlock)(uint32_t groupNumber, NSString *peerKey, NSData *packet);
/// A file of the session kept as a file of history sync is (OCTNgcGroupHistSync -storeNewMemberFile...).
@property (nonatomic, copy, nullable) OCTMessageAbstract *_Nullable (^storeFileBlock)(uint32_t groupNumber,
                                                                                        uint32_t peerId,
                                                                                        OCTNewMemberHistoryFileRow *row,
                                                                                        NSData *bytes);
/// A row of a session was stored: it is read (rule 29).
@property (nonatomic, copy, nullable) void (^rowReadBlock)(OCTMessageAbstract *message, OCTChat *chat);
/// Unix seconds now; the system clock when nil.
@property (nonatomic, copy, nullable) NSTimeInterval (^clockBlock)(void);

/// This device joined a group it did not hold (`newMember`), or made one or came back to one it held (rule 8).
- (void)joinedChatId:(NSString *)chatIdHex newMember:(BOOL)newMember;
/// The device left the group: what it kept for it goes, and so does its attempt.
- (void)leftChatId:(nullable NSString *)chatIdHex;
/// A peer of the group came online, or the device connected to it: a waiting attempt asks (rule 16).
- (void)peersChangedInGroupNumber:(uint32_t)groupNumber;
/// A peer left the group: the attempt goes on without it (rules 17 and 18).
- (void)peerLeftGroupNumber:(uint32_t)groupNumber peerKey:(nullable NSString *)peerKey;
/// A packet `02 61` to `02 65` from a peer of a group.
- (void)handlePacket:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId;

/// The open session of the group, nil when there is none.
- (nullable OCTNewMemberHistorySession *)openSessionForChatId:(nullable NSString *)chatIdHex;

@end

NS_ASSUME_NONNULL_END
