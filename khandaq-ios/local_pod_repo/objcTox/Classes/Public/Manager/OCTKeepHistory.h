// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (docs/KEEP-HISTORY.md): what a failed open of a profile's database comes to (keep_vectors.json,
 * "realmErrors").
 */
typedef NS_ENUM(NSInteger, OCTKeepHistoryFailure) {
    /// A newer version of the app wrote the file: nothing of the profile is touched and the start stops.
    OCTKeepHistoryFailureNewer = 0,
    /// The file cannot be reached now (no access, open elsewhere, a lock of another version): nothing is touched and
    /// the start stops; a later start tries again.
    OCTKeepHistoryFailureUnavailable = 1,
    /// The file does not open: it is kept aside under a name of its own, and an empty database takes its place.
    OCTKeepHistoryFailureUnopenable = 2,
};

/**
 * KHANDAQ (docs/KEEP-HISTORY.md): what a start does with a copy of the database it may take back (keep_vectors.json,
 * "recovery").
 */
typedef NS_ENUM(NSInteger, OCTKeepHistoryDecision) {
    /// The folder has no room for a clone of the copy and the margin: a later start tries, no try is counted.
    OCTKeepHistoryDecisionSkipSpace = 0,
    /// Two tries of this build did not end: this build leaves the copy, a later build tries.
    OCTKeepHistoryDecisionSkipAttempts = 1,
    /// A newer version wrote the copy: a later build takes it back.
    OCTKeepHistoryDecisionSkipNewer = 2,
    /// The copy takes the place of the database, with what the database held since.
    OCTKeepHistoryDecisionSwap = 3,
    /// The copy goes into the database.
    OCTKeepHistoryDecisionMerge = 4,
};

/// The kinds of a copy, in its name: kept aside, taken back, and a database made in place of a copy once the copy took
/// its place again.
FOUNDATION_EXPORT NSString *const kOCTKeepHistoryKindKept;
FOUNDATION_EXPORT NSString *const kOCTKeepHistoryKindRestored;
FOUNDATION_EXPORT NSString *const kOCTKeepHistoryKindFallback;
/// The row of the profile's table of keys and values (OCTNgcKeyValue) of a database made in place of a copy: the name
/// of that copy.
FOUNDATION_EXPORT NSString *const kOCTKeepHistoryFallbackKey;
/// The row of what the chat list says once: kOCTKeepHistoryNoticeKept or kOCTKeepHistoryNoticeRestored.
FOUNDATION_EXPORT NSString *const kOCTKeepHistoryNoticeKey;
FOUNDATION_EXPORT NSString *const kOCTKeepHistoryNoticeKept;
FOUNDATION_EXPORT NSString *const kOCTKeepHistoryNoticeRestored;
/// The room a start needs beside the size of a copy before it takes the copy back: 200 MB.
FOUNDATION_EXPORT const unsigned long long kOCTKeepHistorySpaceMargin;
/// The tries of one build that did not end after which that build no longer takes the copy back: 2, one fewer than the
/// failed starts after which the app forgets the profile it signs in to.
FOUNDATION_EXPORT const NSInteger kOCTKeepHistoryMaxUnfinishedAttempts;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md): a message as the rule of duplicates reads it (keep_vectors.json, "duplicates"): its
 * key, its chat and author, its kind (text, action, file, call or other), its words, the time it was stored, the hashes
 * of a message (msgV3 and of a group) and the id of a file.
 */
@interface OCTKeepHistoryRow : NSObject

@property (copy, nonatomic) NSString *uniqueIdentifier;
@property (copy, nonatomic) NSString *chat;
@property (copy, nonatomic, nullable) NSString *sender;
@property (copy, nonatomic) NSString *kind;
@property (copy, nonatomic, nullable) NSString *text;
@property (assign, nonatomic) NSTimeInterval date;
@property (copy, nonatomic, nullable) NSString *msgv3;
@property (copy, nonatomic, nullable) NSString *groupMsgId;
@property (copy, nonatomic, nullable) NSString *fileId;

@end

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, section iOS): an update never loses the history of a profile. A database a newer
 * version wrote is left as it is and the start stops; one that cannot be reached now is left as it is; one that never
 * opens is kept aside under a name of its own and never removed. Each start, before the profile opens, takes a copy
 * kept aside back: in place of the database made for it, with what that database held since, or into the database.
 */
@interface OCTKeepHistory : NSObject

/// The name a copy of `kind` takes beside the database named `base`: the UTC second of `date`, and a number when an
/// entry of the folder has that name already, whatever its case.
+ (NSString *)nameForBase:(NSString *)base
                     kind:(NSString *)kind
                     date:(NSDate *)date
                 existing:(NSArray<NSString *> *)existing NS_SWIFT_NAME(name(forBase:kind:date:existing:));

/// Whether the entry `name` of the folder is a copy of the database `base` a start takes back: the copy an earlier
/// build moved aside (.corrupt) or a copy kept aside, never a side file of them.
+ (BOOL)isCandidateName:(NSString *)name base:(NSString *)base NS_SWIFT_NAME(isCandidate(name:base:));

/// What the failed open `error` comes to.
+ (OCTKeepHistoryFailure)failureOfError:(nullable NSError *)error NS_SWIFT_NAME(failure(of:));

/// What a start does with the copy `candidate`: the database is there or not and was made in place of the copy named
/// `liveFallbackOf`; the copy takes `copyBytes`, the folder has `freeBytes`; `unfinished` tries of the build
/// `attemptBuild` did not end; this build is `build`; the copy is of the schema `copySchema` (nil: not read yet) and
/// this build writes `appSchema`.
+ (OCTKeepHistoryDecision)decisionForCandidate:(NSString *)candidate
                                    liveExists:(BOOL)liveExists
                                liveFallbackOf:(nullable NSString *)liveFallbackOf
                                     copyBytes:(unsigned long long)copyBytes
                                     freeBytes:(unsigned long long)freeBytes
                                    unfinished:(NSInteger)unfinished
                                  attemptBuild:(nullable NSString *)attemptBuild
                                         build:(NSString *)build
                                    copySchema:(nullable NSNumber *)copySchema
                                     appSchema:(uint64_t)appSchema;

/// Whether the message `row` of a copy is the message `other` the database holds.
+ (BOOL)row:(OCTKeepHistoryRow *)row duplicatesRow:(OCTKeepHistoryRow *)other NS_SWIFT_NAME(row(_:duplicates:));

/// Counts a try of this build to take back the copy at `path`, beside it. NO, nothing counted, when two tries of this
/// build did not end.
+ (BOOL)beginAttemptForCopyAtPath:(NSString *)path build:(NSString *)build
    NS_SWIFT_NAME(beginAttempt(forCopyAtPath:build:));

/// The try ended, taken back or not: its count goes.
+ (void)endAttemptForCopyAtPath:(NSString *)path NS_SWIFT_NAME(endAttempt(forCopyAtPath:));

/**
 * Before the profile's database at `url` opens, off the main thread: stops, touching nothing, when a newer version
 * wrote it (OCTManagerInitErrorDatabaseNewerThanApp) or it cannot be reached now
 * (OCTManagerInitErrorDatabaseUnavailable); else puts back the file of a compaction that did not end, keeping the file
 * it replaces, and takes back each copy kept aside that it can. A copy it cannot take back now stays for a later start.
 */
+ (BOOL)prepareDatabaseAtURL:(NSURL *)url encryptionKey:(nullable NSData *)encryptionKey error:(NSError **)error
    NS_SWIFT_NAME(prepareDatabase(at:encryptionKey:));

/// Whether the folder of the database at `path` holds a copy of its history beside it: kept aside, taken back, made in
/// place of a copy, moved aside by an earlier build, being taken back, or the file of a compaction. The key of such a
/// profile's database is never removed.
+ (BOOL)folderHoldsHistoryOfDatabaseAtPath:(NSString *)path NS_SWIFT_NAME(folderHoldsHistory(ofDatabaseAtPath:));

/// Whether the entry `name` of the folder of the database `base` is kept there with its history, or is a side file of
/// one: a copy of any kind, the copy an earlier build moved aside, the clone being taken back, the count of the tries,
/// the file as it was before a compaction and the mark of a compaction. The database's key keeps the copies as it keeps
/// the database, the rest hold no message; a start reads each as it was written (OCTSpaceFiles leaves them).
+ (BOOL)isKeptFileName:(NSString *)name base:(NSString *)base NS_SWIFT_NAME(isKeptFile(name:base:));

/// Tests: the free bytes of a folder, nil for the volume's.
+ (void)setFreeBytesReaderForTesting:(nullable unsigned long long (^)(NSString *folder))reader;
/// Tests: the build number, nil for the app's CFBundleVersion.
+ (void)setBuildForTesting:(nullable NSString *)build;

@end

NS_ASSUME_NONNULL_END
