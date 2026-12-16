// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"
#import "OCTManagerConstants.h"

NS_ASSUME_NONNULL_BEGIN
@class OCTManagerConfiguration;

@protocol OCTSubmanagerBootstrap;
@protocol OCTSubmanagerCalls;
@protocol OCTSubmanagerChats;
@protocol OCTSubmanagerFiles;
@protocol OCTSubmanagerFriends;
@protocol OCTSubmanagerGroups;
@protocol OCTSubmanagerObjects;
@protocol OCTSubmanagerUser;

@protocol OCTManager <NSObject>

/**
 * Submanager responsible for connecting to other nodes.
 */
@property (strong, nonatomic, readonly) id<OCTSubmanagerBootstrap> bootstrap;

/**
 * Submanager with all video/calling methods.
 */
@property (strong, nonatomic, readonly) id<OCTSubmanagerCalls> calls;

/**
 * Submanager with all chats methods.
 */
@property (strong, nonatomic, readonly) id<OCTSubmanagerChats> chats;

/**
 * Submanager with all files methods.
 */
@property (strong, nonatomic, readonly) id<OCTSubmanagerFiles> files;

/**
 * Submanager with all friends methods.
 */
@property (strong, nonatomic, readonly) id<OCTSubmanagerFriends> friends;

/**
 * Submanager with NGC group chat methods.
 */
@property (strong, nonatomic, readonly) id<OCTSubmanagerGroups> groups;

/**
 * Submanager with all objects methods.
 */
@property (strong, nonatomic, readonly) id<OCTSubmanagerObjects> objects;

/**
 * Submanager with all user methods.
 */
@property (strong, nonatomic, readonly) id<OCTSubmanagerUser> user;

/**
 * Configuration used by OCTManager.
 *
 * @return Copy of configuration used by manager.
 */
- (OCTManagerConfiguration *)configuration;

/**
 * Copies tox save file to temporary directory and return path to it.
 *
 * @param error NSFileManager error in case if file cannot be copied.
 *
 * @return Temporary path of current tox save file.
 */
- (nullable NSString *)exportToxSaveFileAndReturnError:(NSError *__nullable *__nullable)error;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4.2): the Tox save as toxcore gives it now, not encrypted: the identity
 * section of a backup, which the backup's own password protects. Never written to disk by objcTox. Optional, so the
 * managers of the tests need not have it.
 */
@optional
- (nonnull NSData *)plainToxSaveData;
@required

/**
 * Set password to encrypt tox save file and database.
 *
 * @param newPassword New password used to encrypt tox save file and database.
 * @param oldPassword Old password.
 *
 * @return YES on success, NO on failure (if old password doesn't match).
 */
- (BOOL)changeEncryptPassword:(nonnull NSString *)newPassword oldPassword:(nonnull NSString *)oldPassword;

/**
 * Checks if manager is encrypted with given password.
 *
 * @param password Password to verify.
 *
 * @return YES if manager is encrypted with given password, NO otherwise.
 */
- (BOOL)isManagerEncryptedWithPassword:(nonnull NSString *)password;

/**
 * KHANDAQ (task 10, power P5): whether tox_iterate may run at the idle pace (OCTTox idleIterationAllowed): YES in the
 * background with no call and no file transfer. The app sets it as it goes to the background, wakes there and comes
 * to the front.
 */
- (void)setIdleIterationAllowed:(BOOL)allowed NS_SWIFT_NAME(setIdleIteration(allowed:));

/**
 * KHANDAQ (PWR-01, 16.12.2026): holds toxcore's pace 30 s from now (OCTTox holdToxcorePace), as the chat list becomes
 * the only screen.
 */
- (void)holdToxcorePace NS_SWIFT_NAME(holdToxcorePace());

@end

NS_ASSUME_NONNULL_END
