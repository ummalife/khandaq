// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTKeepHistory.h"
#import "OCTManagerConstants.h"

NS_ASSUME_NONNULL_BEGIN

/// KHANDAQ (docs/KEEP-HISTORY.md): what the realm manager and the factory share with the start that keeps the history.
@interface OCTKeepHistory ()

/// The error a start stops with: kOCTManagerErrorDomain and `code` (OCTManagerInitErrorDatabaseNewerThanApp or
/// OCTManagerInitErrorDatabaseUnavailable), with the error of the open under NSUnderlyingErrorKey.
+ (NSError *)stopErrorWithCode:(OCTManagerInitError)code underlyingError:(nullable NSError *)underlying;

/// The side files Realm makes beside the database at `path` (.lock, .note, .management) that are not there now.
+ (NSArray<NSString *> *)sideFilesMissingBesideDatabaseAtPath:(NSString *)path;

/// Removes those of `paths` that are there.
+ (void)removeSideFiles:(NSArray<NSString *> *)paths;

/// What the failed open of the database at `path` comes to, the file read again: a schema above this build's is a
/// newer version's, whatever the error says, and a file open elsewhere or gone cannot be reached now.
+ (OCTKeepHistoryFailure)failureOfOpenOfDatabaseAtPath:(NSString *)path
                                         encryptionKey:(nullable NSData *)encryptionKey
                                                 error:(nullable NSError *)error;

/// Moves the database at `path` aside under a name of its own (kept-<time>), never over an entry of the folder, its
/// side files left to the database made in its place: the name, or nil and `error`.
+ (nullable NSString *)keepAsideDatabaseAtPath:(NSString *)path error:(NSError **)error;

/// Writes `values` into the profile's table of keys and values of the database at `path`, opened as the realm manager
/// opens it, in a write of its own.
+ (BOOL)writeValues:(NSDictionary<NSString *, NSString *> *)values
    intoDatabaseAtPath:(NSString *)path
         encryptionKey:(nullable NSData *)encryptionKey
                 error:(NSError **)error;

@end

NS_ASSUME_NONNULL_END
