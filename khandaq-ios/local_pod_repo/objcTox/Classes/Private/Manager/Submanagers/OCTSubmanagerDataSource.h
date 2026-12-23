// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTManagerConfiguration;
@class OCTTox;
@class OCTRealmManager;
@protocol OCTFileStorageProtocol;
@protocol OCTSubmanagerChats;
@protocol OCTSubmanagerFriends;
@protocol OCTSubmanagerFiles;

/**
 * Notification is send when connection status of friend has changed.
 *
 * - object OCTFriend whose status has changed.
 * - userInfo nil
 */
static NSString *const kOCTFriendConnectionStatusChangeNotification = @"kOCTFriendConnectionStatusChangeNotification";

/**
 * Notification is send on user avatar update.
 *
 * - object nil
 * - userInfo nil
 */
static NSString *const kOCTUserAvatarWasUpdatedNotification = @"kOCTUserAvatarWasUpdatedNotification";

/**
 * Send this notifications to schedule cleanup of uploaded/downloaded files. All files without OCTMessageFile
 * will be removed.
 *
 * - object nil
 * - userInfo nil
 */
static NSString *const kOCTScheduleFileTransferCleanupNotification = @"kOCTScheduleFileTransferCleanupNotification";

/**
 * Posted when an urgent network-change rebootstrap pass completes.
 */
static NSString *const kOCTNetworkRebootstrapCompletedNotification = @"kOCTNetworkRebootstrapCompletedNotification";

/**
 * Posted when self connection status transitions from offline to online (DHT connected).
 */
static NSString *const kOCTSelfConnectionBecameOnlineNotification = @"kOCTSelfConnectionBecameOnlineNotification";

@protocol OCTSubmanagerDataSource <NSObject>

- (OCTTox *)managerGetTox;
- (BOOL)managerIsToxConnected;
- (void)managerSaveTox;
- (OCTRealmManager *)managerGetRealmManager;
- (id<OCTFileStorageProtocol>)managerGetFileStorage;
- (NSNotificationCenter *)managerGetNotificationCenter;
- (BOOL)managerUseFauxOfflineMessaging;
- (id<OCTSubmanagerChats>)managerGetChats;
- (id<OCTSubmanagerFriends>)managerGetFriends;
- (id<OCTSubmanagerFiles>)managerGetFiles;

@optional
/// KHANDAQ (NET-02; docs/WAKE.md 5.6): the configuration the manager started its core with, for the way of the calls
/// to the push relay (KhandaqRelayRoute). A data source without it holds them.
- (OCTManagerConfiguration *)managerGetConfiguration;

/// KHANDAQ (task 48): a save of the Tox profile that may wait a few seconds for others, for a contact's link, status,
/// name and status message. The whole profile, every group's state in it, was written at each of them: hundreds of
/// times a minute while contacts came and went. What waits goes with the next save, and at once when the app leaves the
/// screen. A data source without it saves at once (-managerSaveTox).
- (void)managerSaveToxSoon;

@end
