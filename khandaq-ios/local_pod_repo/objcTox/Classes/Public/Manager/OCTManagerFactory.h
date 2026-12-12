// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

@class OCTManagerConfiguration;
@class RLMRealm;
@protocol OCTManager;

@interface OCTManagerFactory : NSObject

/**
 * Create manager with configuration. There is no way to change configuration after init method. If you'd like to
 * change it you have to recreate OCTManager.
 *
 * @param configuration Configuration to be used.
 * @param encryptPassword Password used to encrypt/decrypt tox save file and database.
 *        Tox file will be encrypted automatically if it wasn't encrypted before.
 * @param successBlock Block called on success with initialized OCTManager. Will be called on main thread.
 * @param failureBlock Block called on failure. Will be called on main thread.
 *     @param error If an error occurs, this pointer is set to an actual error object containing the error information.
 *     See OCTManagerInitError for all error codes.
 *
 * @warning This method should be called on main thread.
 */
+ (void)managerWithConfiguration:(OCTManagerConfiguration *)configuration
                 encryptPassword:(NSString *)encryptPassword
                    successBlock:(nullable void (^)(id<OCTManager> manager))successBlock
                    failureBlock:(nullable void (^)(NSError *error))failureBlock;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md section 6): the database of a profile restored from a backup, made in its
 * folder before the profile is ever opened: its key sealed with the password, as the first start makes one, and an
 * empty database of the current schema, which the restore fills. Nil when the folder already has a database or a key,
 * or when either could not be made. The realm belongs to the calling thread.
 */
+ (nullable RLMRealm *)restoreDatabaseWithConfiguration:(OCTManagerConfiguration *)configuration
                                               password:(NSString *)password
                                                  error:(NSError **)error;

/**
 * KHANDAQ (PRF-02): the profile's own picture and its settings (ProfileSettings as archived), written into a database
 * restoreDatabaseWithConfiguration made, in a write transaction of its own.
 */
+ (BOOL)restoreSettingsInRealm:(RLMRealm *)realm
                userAvatarData:(nullable NSData *)avatar
           genericSettingsData:(nullable NSData *)settings
                         error:(NSError **)error;

@end

NS_ASSUME_NONNULL_END
