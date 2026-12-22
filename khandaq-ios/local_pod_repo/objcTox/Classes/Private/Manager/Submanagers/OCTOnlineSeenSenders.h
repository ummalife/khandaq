// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"

@class OCTRealmManager;

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.1; on Android OnlineAskSender): packet 163 to each contact once per
 * connection while the setting has its mark, and at once to the contacts online when a change of the setting changes
 * what contacts are asked. One that toxcore refuses (its queue for that contact is full) goes again about once a second
 * with the flags of that moment, until toxcore takes it or the contact's link goes. Owned by the friends submanager; on
 * the main queue.
 */
@interface OCTOnlineSeenContacts : NSObject

/// `send` hands toxcore a packet for a friend and says whether it took it; `connected` says whether a friend's link is
/// up now.
- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager
                                send:(BOOL (^)(OCTToxFriendNumber friendNumber, NSData *packet))send
                           connected:(BOOL (^)(OCTToxFriendNumber friendNumber))connected;
- (instancetype)init NS_UNAVAILABLE;

/// Runs `block` after `delay` seconds: dispatch_after on the main queue unless a test puts its own.
@property (copy, nonatomic) void (^schedule)(NSTimeInterval delay, dispatch_block_t block);

/// The link to a contact went from `before` to `after`: from none to a relay or a direct one is a new connection, a move
/// between those two is the same one, and none is the end of it.
- (void)linkOf:(OCTToxFriendNumber)friendNumber
     movedFrom:(OCTToxConnectionStatus)before
            to:(OCTToxConnectionStatus)after;
/// The setting changed from `before` to `after`, with the contacts in `online` linked now.
- (void)settingChangedFrom:(NSString *)before to:(NSString *)after online:(NSArray<NSNumber *> *)online;
/// Whether a refused packet waits for the next try to the contact.
- (BOOL)waitsFor:(OCTToxFriendNumber)friendNumber;

@end

/**
 * KHANDAQ (PRS-02, 12.2 and 12.5, rule 2; on Android OnlineAskSender and OnlineAsks): what goes to members, and what
 * each member asked. A request that comes before the member's row waits in memory and goes to disk with the row, never
 * without one: a stranger with a new key each time adds nothing beyond the rows of members. Owned by the groups
 * submanager; on the main queue.
 */
@interface OCTOnlineSeenMembers : NSObject

- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager;
- (instancetype)init NS_UNAVAILABLE;

/// The private packet for a member who joined: nil when nothing goes (the setting never changed, or we are an observer).
- (nullable NSData *)packetForJoinAsObserver:(BOOL)observer;
/// The packet for a whole group when the setting changed from `before` to `after`: nil when what members are asked did
/// not change, or we are an observer there.
- (nullable NSData *)groupPacketForChangeFrom:(NSString *)before to:(NSString *)after observer:(BOOL)observer;

/// The member with `publicKeyHex` in the chat `chatUniqueIdentifier` said whether they ask; returns whether what is
/// kept of them changed.
- (BOOL)memberWithKey:(NSString *)publicKeyHex inChat:(NSString *)chatUniqueIdentifier asks:(BOOL)asks;
/// The rows of the members of a chat were written: what waited for them goes to disk. Returns whether any did.
- (BOOL)rowsWrittenInChat:(NSString *)chatUniqueIdentifier;
/// The member left or was removed, and their row went: what waited for them goes too.
- (void)memberWithKey:(NSString *)publicKeyHex goneFromChat:(NSString *)chatUniqueIdentifier;
/// Whether the member asks, on disk or waiting in memory.
- (BOOL)memberWithKeyAsks:(NSString *)publicKeyHex inChat:(NSString *)chatUniqueIdentifier;
/// Whether what they asked waits in memory for their row.
- (BOOL)memberWithKeyWaits:(NSString *)publicKeyHex inChat:(NSString *)chatUniqueIdentifier;
/// The keys (lower case) of the members of the chat whose requests wait in memory for their rows.
- (NSArray<NSString *> *)waitingKeysInChat:(NSString *)chatUniqueIdentifier;

@end

NS_ASSUME_NONNULL_END
