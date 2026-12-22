// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTSubmanagerUserImpl.h"
#import "OCTContactIdPacket.h"
#import "OCTTox.h"
#import "OCTManagerConstants.h"
#import "OCTOnlineSeen.h"
#import "OCTRealmManager.h"
#import "OCTSettingsStorageObject.h"
#import "OCTSubmanagerDataSource.h"

@interface OCTSubmanagerUserImpl ()
@property (nonatomic, assign) BOOL wasOffline;
@end

@implementation OCTSubmanagerUserImpl
@synthesize delegate = _delegate;
@synthesize dataSource = _dataSource;

- (instancetype)init
{
    self = [super init];

    if (self) {
        _wasOffline = YES;
    }

    return self;
}

#pragma mark -  Properties

- (OCTToxConnectionStatus)connectionStatus
{
    return [self.dataSource managerGetTox].connectionStatus;
}

- (NSString *)userAddress
{
    return [self.dataSource managerGetTox].userAddress;
}

- (OCTToxCapabilities)capabilities
{
    return [self.dataSource managerGetTox].capabilities;
}

- (NSString *)publicKey
{
    return [self.dataSource managerGetTox].publicKey;
}

#pragma mark -  Public

- (OCTToxNoSpam)nospam
{
    return [self.dataSource managerGetTox].nospam;
}

- (void)setNospam:(OCTToxNoSpam)nospam
{
    OCTTox *tox = [self.dataSource managerGetTox];
    const BOOL changed = tox.nospam != nospam;
    tox.nospam = nospam;
    [self.dataSource managerSaveTox];

    // KHANDAQ (29.11.2026, DESIGN-contact-ids.md §1): a new antispam is a new ID: it goes to every contact online now;
    // the others get it at their next connection.
    if (! changed) {
        return;
    }
    for (NSNumber *number in [tox friendsArray]) {
        OCTToxFriendNumber friendNumber = number.unsignedIntValue;
        if ([tox friendConnectionStatusWithFriendNumber:friendNumber error:nil] != OCTToxConnectionStatusNone) {
            [OCTContactIdPacket sendOwnAddressWithTox:tox toFriendNumber:friendNumber];
        }
    }
}

- (OCTToxUserStatus)userStatus
{
    return [self.dataSource managerGetTox].userStatus;
}

- (void)setUserStatus:(OCTToxUserStatus)userStatus
{
    [self.dataSource managerGetTox].userStatus = userStatus;
    [self.dataSource managerSaveTox];
}

- (NSString *)onlineSeenBy
{
    return [OCTOnlineSeen settingIn:[self.dataSource managerGetRealmManager]];
}

- (void)setOnlineSeenBy:(NSString *)onlineSeenBy
{
    NSString *setting = [OCTOnlineSeen settingOf:onlineSeenBy];
    NSString *before = [OCTOnlineSeen choose:setting in:[self.dataSource managerGetRealmManager]];

    if (before == nil) {
        return;
    }

    // KHANDAQ (PRS-02, 12.1 and 12.2): the friends and the groups submanagers send what the change asks for.
    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTOnlineSeenChangedNotification
                                                                  object:nil
                                                                userInfo:@{
        kOCTOnlineSeenBeforeKey: before,
        kOCTOnlineSeenAfterKey: setting,
    }];
}

- (BOOL)onlineSeenByChanged
{
    return [OCTOnlineSeen changedIn:[self.dataSource managerGetRealmManager]];
}

- (NSTimeInterval)onlineSeenRestoredAt
{
    return [OCTOnlineSeen restoredAtIn:[self.dataSource managerGetRealmManager]];
}

- (BOOL)setUserName:(NSString *)name error:(NSError **)error
{
    // KHANDAQ (names, docs/NAMES.md §3.3): the core refuses an own name that breaks a rule; the screens never send one.
    NSString *valid = OCTValidatedOwnName(name);

    if (name && ! valid) {
        if (error) {
            *error = [NSError errorWithDomain:kOCTManagerErrorDomain
                                         code:OCTOwnNameErrorRefused
                                     userInfo:@{NSLocalizedDescriptionKey : @"The name breaks a rule of an own name"}];
        }
        return NO;
    }

    if ([[self.dataSource managerGetTox] setNickname:valid error:error]) {
        [self.dataSource managerSaveTox];
        return YES;
    }

    return NO;
}

- (NSString *)userName
{
    return [[self.dataSource managerGetTox] userName];
}

- (BOOL)setUserStatusMessage:(NSString *)statusMessage error:(NSError **)error
{
    if ([[self.dataSource managerGetTox] setUserStatusMessage:statusMessage error:error]) {
        [self.dataSource managerSaveTox];
        return YES;
    }

    return NO;
}

- (NSString *)userStatusMessage
{
    return [[self.dataSource managerGetTox] userStatusMessage];
}

- (BOOL)setUserAvatar:(NSData *)avatar error:(NSError **)error
{
    if (avatar && (avatar.length > kOCTManagerMaxAvatarSize)) {
        if (error) {
            *error = [NSError errorWithDomain:kOCTManagerErrorDomain
                                         code:OCTSetUserAvatarErrorTooBig
                                     userInfo:@{
                          NSLocalizedDescriptionKey : @"Cannot set user avatar",
                          NSLocalizedFailureReasonErrorKey : @"Avatar is too big",
                      }];
        }
        return NO;
    }

    OCTRealmManager *realmManager = self.dataSource.managerGetRealmManager;

    [realmManager updateObject:realmManager.settingsStorage withBlock:^(OCTSettingsStorageObject *object) {
        object.userAvatarData = avatar;
    }];

    [self.dataSource.managerGetNotificationCenter postNotificationName:kOCTUserAvatarWasUpdatedNotification object:nil];

    return YES;
}

- (NSData *)userAvatar
{
    return self.dataSource.managerGetRealmManager.settingsStorage.userAvatarData;
}

#pragma mark -  OCTToxDelegate

- (void)tox:(OCTTox *)tox connectionStatus:(OCTToxConnectionStatus)connectionStatus
{
    const BOOL isOnline = (connectionStatus != OCTToxConnectionStatusNone);

    if (isOnline && self.wasOffline) {
        [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTSelfConnectionBecameOnlineNotification
                                                                        object:nil];
    }

    self.wasOffline = ! isOnline;

    if (isOnline) {
        [self.dataSource managerSaveTox];
    }

    [self.delegate submanagerUser:self connectionStatusUpdate:connectionStatus];
}

@end
