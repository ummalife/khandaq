// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTOnlineSeenSenders.h"
#import "OCTOnlineSeen.h"
#import "OCTRealmManager.h"

/// About once a second (12.1, rule 5).
static const NSTimeInterval kOCTOnlineSeenRetryInterval = 1.0;

#pragma mark - To contacts

@interface OCTOnlineSeenContacts ()

@property (weak, nonatomic) OCTRealmManager *realmManager;
@property (copy, nonatomic) BOOL (^send)(OCTToxFriendNumber friendNumber, NSData *packet);
@property (copy, nonatomic) BOOL (^connected)(OCTToxFriendNumber friendNumber);
/// The contacts whose packet toxcore refused, and those a try is set for.
@property (strong, nonatomic) NSMutableSet<NSNumber *> *waiting;
@property (strong, nonatomic) NSMutableSet<NSNumber *> *scheduled;

@end

@implementation OCTOnlineSeenContacts

- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager
                                send:(BOOL (^)(OCTToxFriendNumber, NSData *))send
                           connected:(BOOL (^)(OCTToxFriendNumber))connected
{
    self = [super init];
    if (self) {
        _realmManager = realmManager;
        _send = [send copy];
        _connected = [connected copy];
        _waiting = [NSMutableSet new];
        _scheduled = [NSMutableSet new];
        _schedule = ^(NSTimeInterval delay, dispatch_block_t block) {
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(delay * NSEC_PER_SEC)), dispatch_get_main_queue(), block);
        };
    }
    return self;
}

- (void)linkOf:(OCTToxFriendNumber)friendNumber
     movedFrom:(OCTToxConnectionStatus)before
            to:(OCTToxConnectionStatus)after
{
    if (after == OCTToxConnectionStatusNone) {
        // The link went: a refused packet waits no more, the next connection says it again.
        [self.waiting removeObject:@(friendNumber)];
        return;
    }
    if (before != OCTToxConnectionStatusNone) {
        return;
    }
    OCTRealmManager *realmManager = self.realmManager;
    if (realmManager != nil && [OCTOnlineSeen changedIn:realmManager]) {
        [self sendTo:friendNumber];
    }
}

- (void)settingChangedFrom:(NSString *)before to:(NSString *)after online:(NSArray<NSNumber *> *)online
{
    if ([OCTOnlineSeen asksContacts:before] == [OCTOnlineSeen asksContacts:after]) {
        // Nothing new for contacts: a refused packet goes at its next try, with the flags of that moment.
        return;
    }
    for (NSNumber *friendNumber in online) {
        [self sendTo:friendNumber.unsignedIntValue];
    }
}

- (BOOL)waitsFor:(OCTToxFriendNumber)friendNumber
{
    return [self.waiting containsObject:@(friendNumber)];
}

/// The flags of this moment to the contact; one toxcore refuses waits for the next try.
- (void)sendTo:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = self.realmManager;
    if (realmManager == nil) {
        return;
    }
    NSData *packet = [OCTOnlineSeen contactPacketForSetting:[OCTOnlineSeen settingIn:realmManager]];
    if (self.send(friendNumber, packet)) {
        [self.waiting removeObject:@(friendNumber)];
        return;
    }
    [self.waiting addObject:@(friendNumber)];
    [self scheduleTryFor:friendNumber];
}

- (void)scheduleTryFor:(OCTToxFriendNumber)friendNumber
{
    NSNumber *key = @(friendNumber);
    if ([self.scheduled containsObject:key]) {
        return;
    }
    [self.scheduled addObject:key];
    __weak OCTOnlineSeenContacts *weakSelf = self;
    self.schedule(kOCTOnlineSeenRetryInterval, ^{
        OCTOnlineSeenContacts *contacts = weakSelf;
        if (contacts == nil) {
            return;
        }
        [contacts.scheduled removeObject:key];
        if (! [contacts.waiting containsObject:key]) {
            return;
        }
        if (! contacts.connected(friendNumber)) {
            [contacts.waiting removeObject:key];
            return;
        }
        [contacts sendTo:friendNumber];
    });
}

@end

#pragma mark - To members

@interface OCTOnlineSeenMembers ()

@property (weak, nonatomic) OCTRealmManager *realmManager;
/// The members who asked before their row was written, as "<chat>:<lowercase key>"; only those who ask.
@property (strong, nonatomic) NSMutableSet<NSString *> *waiting;

@end

@implementation OCTOnlineSeenMembers

- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager
{
    self = [super init];
    if (self) {
        _realmManager = realmManager;
        _waiting = [NSMutableSet new];
    }
    return self;
}

- (NSData *)packetForJoinAsObserver:(BOOL)observer
{
    OCTRealmManager *realmManager = self.realmManager;
    if (observer || realmManager == nil || ! [OCTOnlineSeen changedIn:realmManager]) {
        return nil;
    }
    return [OCTOnlineSeen memberPacketForSetting:[OCTOnlineSeen settingIn:realmManager]];
}

- (NSData *)groupPacketForChangeFrom:(NSString *)before to:(NSString *)after observer:(BOOL)observer
{
    if (observer || [OCTOnlineSeen asksMembers:before] == [OCTOnlineSeen asksMembers:after]) {
        return nil;
    }
    return [OCTOnlineSeen memberPacketForSetting:after];
}

- (NSString *)memberOfKey:(NSString *)publicKeyHex inChat:(NSString *)chatUniqueIdentifier
{
    return [NSString stringWithFormat:@"%@:%@", chatUniqueIdentifier, publicKeyHex.lowercaseString];
}

- (BOOL)memberWithKey:(NSString *)publicKeyHex inChat:(NSString *)chatUniqueIdentifier asks:(BOOL)asks
{
    OCTRealmManager *realmManager = self.realmManager;
    if (realmManager == nil || publicKeyHex.length != 64 || chatUniqueIdentifier.length == 0) {
        return NO;
    }
    NSString *member = [self memberOfKey:publicKeyHex inChat:chatUniqueIdentifier];
    NSNumber *onDisk = [realmManager groupMemberHidesOnlineForChatUniqueIdentifier:chatUniqueIdentifier
                                                                       publicKeyHex:publicKeyHex];
    if (onDisk != nil) {
        [self.waiting removeObject:member];
        if (onDisk.boolValue == asks) {
            return NO;
        }
        [realmManager setGroupMemberHidesOnline:asks forChatUniqueIdentifier:chatUniqueIdentifier publicKeyHex:publicKeyHex];
        return YES;
    }
    // No row yet: the request may come before the join of its sender (12.2, rule 5). Only a request is kept (12.5,
    // rule 3).
    const BOOL waited = [self.waiting containsObject:member];
    if (asks) {
        [self.waiting addObject:member];
    }
    else {
        [self.waiting removeObject:member];
    }
    return waited != asks;
}

- (BOOL)rowsWrittenInChat:(NSString *)chatUniqueIdentifier
{
    OCTRealmManager *realmManager = self.realmManager;
    if (realmManager == nil || chatUniqueIdentifier.length == 0 || self.waiting.count == 0) {
        return NO;
    }
    NSString *prefix = [chatUniqueIdentifier stringByAppendingString:@":"];
    BOOL wrote = NO;
    for (NSString *member in [self.waiting allObjects]) {
        if (! [member hasPrefix:prefix]) {
            continue;
        }
        NSString *publicKeyHex = [member substringFromIndex:prefix.length];
        if ([realmManager setGroupMemberHidesOnline:YES forChatUniqueIdentifier:chatUniqueIdentifier publicKeyHex:publicKeyHex]) {
            [self.waiting removeObject:member];
            wrote = YES;
        }
    }
    return wrote;
}

- (void)memberWithKey:(NSString *)publicKeyHex goneFromChat:(NSString *)chatUniqueIdentifier
{
    if (publicKeyHex.length == 0 || chatUniqueIdentifier.length == 0) {
        return;
    }
    [self.waiting removeObject:[self memberOfKey:publicKeyHex inChat:chatUniqueIdentifier]];
}

- (BOOL)memberWithKeyAsks:(NSString *)publicKeyHex inChat:(NSString *)chatUniqueIdentifier
{
    if ([self memberWithKeyWaits:publicKeyHex inChat:chatUniqueIdentifier]) {
        return YES;
    }
    return [[self.realmManager groupMemberHidesOnlineForChatUniqueIdentifier:chatUniqueIdentifier
                                                                 publicKeyHex:publicKeyHex] boolValue];
}

- (BOOL)memberWithKeyWaits:(NSString *)publicKeyHex inChat:(NSString *)chatUniqueIdentifier
{
    if (publicKeyHex.length == 0 || chatUniqueIdentifier.length == 0) {
        return NO;
    }
    return [self.waiting containsObject:[self memberOfKey:publicKeyHex inChat:chatUniqueIdentifier]];
}

- (NSArray<NSString *> *)waitingKeysInChat:(NSString *)chatUniqueIdentifier
{
    if (chatUniqueIdentifier.length == 0 || self.waiting.count == 0) {
        return @[];
    }
    NSString *prefix = [chatUniqueIdentifier stringByAppendingString:@":"];
    NSMutableArray<NSString *> *keys = [NSMutableArray new];
    for (NSString *member in self.waiting) {
        if ([member hasPrefix:prefix]) {
            [keys addObject:[member substringFromIndex:prefix.length]];
        }
    }
    return keys;
}

@end
