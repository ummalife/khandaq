// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupCaptionFields.h"
#import "OCTMessageAbstract.h"
#import "OCTRealmManager.h"

NSString *const kOCTGroupCaptionFieldsSinceKey = @"kqfcap_since";
NSString *const kOCTGroupCaptionFieldsKeptPrefix = @"kqfcap:";
const NSUInteger kOCTGroupCaptionFieldsSweptMost = 1000;
const NSUInteger kOCTGroupCaptionFieldsWayTries = 120;
const uint64_t kOCTGroupCaptionFieldsWayPauseMs = 25;

@implementation OCTGroupCaptionFields

+ (OCTGroupCaptionWay)wayOfFileRow:(nullable OCTMessageAbstract *)fileRow
{
    return OCTGroupCaptionWayNotTaken;
}

+ (NSString *)keptKeyOfFileRowIdentifier:(NSString *)uniqueIdentifier
{
    return [kOCTGroupCaptionFieldsKeptPrefix stringByAppendingString:uniqueIdentifier ?: @""];
}

+ (nullable NSData *)keptOfFileRow:(nullable OCTMessageAbstract *)fileRow realmManager:(OCTRealmManager *)realmManager
{
    return nil;
}

+ (BOOL)messages:(nullable NSArray<NSData *> *)messages haveRoomInVersion:(uint8_t)version
{
    return NO;
}

+ (nullable NSData *)keptOfMessages:(NSArray<NSData *> *)messages
                            version:(uint8_t)version
                           filePath:(NSString *)filePath
                           fileName:(NSString *)fileName
                             fileId:(NSData *)fileId
{
    return nil;
}

+ (nullable NSData *)beginOfBegin:(NSData *)begin version:(uint8_t)version kept:(nullable NSData *)kept
{
    return nil;
}

+ (NSArray<OCTMessageAbstract *> *)captionRowsOfOwnFileRow:(OCTMessageAbstract *)fileRow
                                              realmManager:(OCTRealmManager *)realmManager
{
    return @[];
}

+ (BOOL)captionOfRows:(NSArray<OCTMessageAbstract *> *)rows goesAsTextsForFileRow:(OCTMessageAbstract *)fileRow
{
    return YES;
}

+ (BOOL)writeWayOfFileRow:(OCTMessageAbstract *)fileRow
              captionRows:(NSArray<OCTMessageAbstract *> *)rows
                     kept:(nullable NSData *)kept
             realmManager:(OCTRealmManager *)realmManager
{
    return NO;
}

+ (BOOL)writeWentWithoutOfFileRow:(OCTMessageAbstract *)fileRow
                      captionRows:(NSArray<OCTMessageAbstract *> *)rows
                     realmManager:(OCTRealmManager *)realmManager
{
    return NO;
}

+ (int64_t)sinceOfRealmManager:(OCTRealmManager *)realmManager nowSeconds:(int64_t)nowSeconds
{
    return 0;
}

+ (void)removeKeptOfMessages:(id<NSFastEnumeration>)messages realm:(RLMRealm *)realm
{
}

+ (NSUInteger)sweepKeptInRealm:(RLMRealm *)realm
{
    return 0;
}

@end
