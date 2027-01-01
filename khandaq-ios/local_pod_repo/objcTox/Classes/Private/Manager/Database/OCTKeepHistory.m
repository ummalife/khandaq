// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTKeepHistory.h"

NSString *const kOCTKeepHistoryKindKept = @"kept";
NSString *const kOCTKeepHistoryKindRestored = @"restored";
NSString *const kOCTKeepHistoryKindFallback = @"fallback";
NSString *const kOCTKeepHistoryFallbackKey = @"kqkeep_fallback";
NSString *const kOCTKeepHistoryNoticeKey = @"kqkeep_notice";
NSString *const kOCTKeepHistoryNoticeKept = @"kept";
NSString *const kOCTKeepHistoryNoticeRestored = @"restored";
const unsigned long long kOCTKeepHistorySpaceMargin = 200ull * 1024 * 1024;
const NSInteger kOCTKeepHistoryMaxUnfinishedAttempts = 2;

@implementation OCTKeepHistoryRow
@end

/// The declarations of docs/KEEP-HISTORY.md, before the rules: every answer is the one of a build that keeps nothing.
@implementation OCTKeepHistory

+ (NSString *)nameForBase:(NSString *)base
                     kind:(NSString *)kind
                     date:(NSDate *)date
                 existing:(NSArray<NSString *> *)existing
{
    return @"";
}

+ (BOOL)isCandidateName:(NSString *)name base:(NSString *)base
{
    return NO;
}

+ (OCTKeepHistoryFailure)failureOfError:(NSError *)error
{
    return OCTKeepHistoryFailureUnopenable;
}

+ (OCTKeepHistoryDecision)decisionForCandidate:(NSString *)candidate
                                    liveExists:(BOOL)liveExists
                                liveFallbackOf:(NSString *)liveFallbackOf
                                     copyBytes:(unsigned long long)copyBytes
                                     freeBytes:(unsigned long long)freeBytes
                                    unfinished:(NSInteger)unfinished
                                  attemptBuild:(NSString *)attemptBuild
                                         build:(NSString *)build
                                    copySchema:(NSNumber *)copySchema
                                     appSchema:(uint64_t)appSchema
{
    return OCTKeepHistoryDecisionMerge;
}

+ (BOOL)row:(OCTKeepHistoryRow *)row duplicatesRow:(OCTKeepHistoryRow *)other
{
    return NO;
}

+ (BOOL)beginAttemptForCopyAtPath:(NSString *)path build:(NSString *)build
{
    return YES;
}

+ (void)endAttemptForCopyAtPath:(NSString *)path
{}

+ (BOOL)prepareDatabaseAtURL:(NSURL *)url encryptionKey:(NSData *)encryptionKey error:(NSError **)error
{
    return YES;
}

+ (BOOL)folderHoldsHistoryOfDatabaseAtPath:(NSString *)path
{
    return NO;
}

+ (void)setFreeBytesReaderForTesting:(unsigned long long (^)(NSString *folder))reader
{}

+ (void)setBuildForTesting:(NSString *)build
{}

@end
