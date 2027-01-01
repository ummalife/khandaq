// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Realm/Realm.h>

#import "OCTGroupCaptionFields.h"
#import "OCTBeginCaption.h"
#import "OCTLargeFileRules.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageFile.h"
#import "OCTNgcHistSig.h"
#import "OCTNgcKeyValue.h"
#import "OCTRealmManager.h"

NSString *const kOCTGroupCaptionFieldsSinceKey = @"kqfcap_since";
NSString *const kOCTGroupCaptionFieldsKeptPrefix = @"kqfcap:";
const NSUInteger kOCTGroupCaptionFieldsSweptMost = 1000;
const NSUInteger kOCTGroupCaptionFieldsWayTries = 120;
const uint64_t kOCTGroupCaptionFieldsWayPauseMs = 25;

/// The bytes of a BEGIN of v1 before its tail (docs/LARGE-FILES.md section 11.3).
static const NSUInteger kOCTGroupCaptionFieldsBeginV1Head = 315;
/// From a file of ours to the first row of its caption, and from a row of it to the next (docs/LONG-TEXTS.md 7.1); and
/// how far after the file its rows are looked for: more rows than a caption has (Android's GroupCaptionRows).
static const int64_t kOCTGroupCaptionFieldsRowGapMs = 1;
static const int64_t kOCTGroupCaptionFieldsRowsWithinMs = 512;

/// The time of a row of ours in whole ms, as the rows of a caption are dated after their file.
static int64_t OCTGroupCaptionFieldsRowMs(NSTimeInterval dateInterval)
{
    return (int64_t)llround(dateInterval * 1000.0);
}

@implementation OCTGroupCaptionFields

+ (OCTGroupCaptionWay)wayOfFileRow:(nullable OCTMessageAbstract *)fileRow
{
    NSData *mark = (fileRow == nil || fileRow.isInvalidated) ? nil : fileRow.messageFile.beginCaptionTail;
    if (mark == nil) {
        return OCTGroupCaptionWayNotTaken;
    }
    return mark.length == 0 ? OCTGroupCaptionWayTexts : OCTGroupCaptionWayFields;
}

+ (NSString *)keptKeyOfFileRowIdentifier:(NSString *)uniqueIdentifier
{
    return [kOCTGroupCaptionFieldsKeptPrefix stringByAppendingString:uniqueIdentifier ?: @""];
}

+ (nullable NSData *)keptOfFileRow:(nullable OCTMessageAbstract *)fileRow realmManager:(OCTRealmManager *)realmManager
{
    if ([self wayOfFileRow:fileRow] != OCTGroupCaptionWayFields || fileRow.uniqueIdentifier.length == 0) {
        return nil;
    }
    NSData *mark = fileRow.messageFile.beginCaptionTail;
    NSString *value = [realmManager ngcValueForKey:[self keptKeyOfFileRowIdentifier:fileRow.uniqueIdentifier]];
    NSData *kept = value.length > 0 ? [[NSData alloc] initWithBase64EncodedString:value options:0] : nil;
    if (kept.length == 0) {
        return nil;
    }
    NSData *hash = OCTNgcHistSigSha256(kept);
    return (hash.length > 0 && [hash isEqualToData:mark]) ? kept : nil;
}

+ (BOOL)messages:(nullable NSArray<NSData *> *)messages haveRoomInVersion:(uint8_t)version
{
    NSData *field = messages.count > 0 ? [OCTBeginCaption captionFieldOfMessages:messages] : nil;
    if (field == nil) {
        return NO;
    }
    if (version == kOCTLargeFileVersionV1) {
        return [OCTBeginCaption posterRoomOfField:field] >= 0;
    }
    return version == kOCTLargeFileVersionV2 && kOCTLargeFileBeginV2Length + field.length <= kOCTBeginV2MostBytes;
}

+ (nullable NSData *)keptOfMessages:(NSArray<NSData *> *)messages
                            version:(uint8_t)version
                           filePath:(NSString *)filePath
                           fileName:(NSString *)fileName
                             fileId:(NSData *)fileId
{
    NSData *field = messages.count > 0 ? [OCTBeginCaption captionFieldOfMessages:messages] : nil;
    if (field == nil) {
        return nil;
    }
    if (version == kOCTLargeFileVersionV2) {
        return kOCTLargeFileBeginV2Length + field.length <= kOCTBeginV2MostBytes ? field : nil;
    }
    const NSInteger room = [OCTBeginCaption posterRoomOfField:field];
    if (version != kOCTLargeFileVersionV1 || room < 0) {
        return nil;
    }
    // The tail of its picture, its poster within what the field leaves, or none; a tail of kind 00 for a file with no
    // picture and for one whose picture cannot be read.
    NSData *picture = filePath.length > 0 ? [OCTBeginTail tailOfFileAtPath:filePath
                                                                       name:fileName ?: @""
                                                                     fileId:fileId
                                                             posterMaxBytes:(NSUInteger)room]
                                          : nil;
    if (picture == nil) {
        return [OCTBeginTail writeKind:kOCTBeginTailKindNone width:0 height:0 durationMs:0 poster:nil fields:field];
    }
    NSMutableData *kept = [picture mutableCopy];
    [kept appendData:field];
    return kept.length <= kOCTBeginTailMostBytes ? kept : nil;
}

+ (nullable NSData *)beginOfBegin:(NSData *)begin version:(uint8_t)version kept:(nullable NSData *)kept
{
    const NSUInteger head = version == kOCTLargeFileVersionV2 ? kOCTLargeFileBeginV2Length
                                                              : kOCTGroupCaptionFieldsBeginV1Head;
    if ((version != kOCTLargeFileVersionV1 && version != kOCTLargeFileVersionV2) || begin.length < head) {
        return nil;
    }
    if (kept == nil) {
        return begin;
    }
    NSMutableData *out = [[begin subdataWithRange:NSMakeRange(0, head)] mutableCopy];
    [out appendData:kept];
    return out;
}

+ (NSArray<OCTMessageAbstract *> *)captionRowsOfOwnFileRow:(OCTMessageAbstract *)fileRow
                                              realmManager:(OCTRealmManager *)realmManager
{
    if (fileRow == nil || fileRow.isInvalidated || ! fileRow.messageFile || ! [fileRow isOutgoing]
        || fileRow.chatUniqueIdentifier.length == 0 || fileRow.uniqueIdentifier.length == 0 || realmManager == nil) {
        return @[];
    }

    // The rows of ours of its chat from 1 ms before it to past the last a caption can have, in the order of their
    // times, as -[OCTSubmanagerGroupsImpl ownGroupFileOfCaptionRow:chat:] reads them the other way.
    const int64_t fileMs = OCTGroupCaptionFieldsRowMs(fileRow.dateInterval);
    NSPredicate *near = [NSPredicate predicateWithFormat:
                         @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil AND groupSenderPeerId == 0"
                         @" AND dateInterval >= %@ AND dateInterval <= %@", fileRow.chatUniqueIdentifier,
                         @((double)(fileMs - kOCTGroupCaptionFieldsRowGapMs) / 1000.0),
                         @((double)(fileMs + kOCTGroupCaptionFieldsRowsWithinMs + kOCTGroupCaptionFieldsRowGapMs)
                           / 1000.0)];
    RLMResults *ours = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:near]
                        sortedResultsUsingKeyPath:@"dateInterval" ascending:YES];

    // From the row after the file on, each a text of ours to the whole group 1 ms after the row before it, the first
    // a caption.
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray new];
    OCTMessageAbstract *before = nil;
    for (OCTMessageAbstract *row in ours) {
        if (row.isInvalidated || ! [row isOutgoing]) {
            continue;
        }
        if (before == nil) {
            if ([row.uniqueIdentifier isEqualToString:fileRow.uniqueIdentifier]) {
                before = row;
            }
            continue;
        }
        if (! row.messageText || row.groupPrivateMessage || (rows.count == 0 && ! row.isCaption)
            || OCTGroupCaptionFieldsRowMs(row.dateInterval) - OCTGroupCaptionFieldsRowMs(before.dateInterval)
                   != kOCTGroupCaptionFieldsRowGapMs) {
            break;
        }
        [rows addObject:row];
        before = row;
    }
    return rows;
}

+ (BOOL)captionOfRows:(NSArray<OCTMessageAbstract *> *)rows goesAsTextsForFileRow:(OCTMessageAbstract *)fileRow
{
    NSString *fileRowId = (fileRow == nil || fileRow.isInvalidated) ? nil : fileRow.uniqueIdentifier;
    if (rows.count == 0 || fileRowId.length == 0) {
        return YES;
    }
    for (OCTMessageAbstract *row in rows) {
        if (row.isInvalidated) {
            return YES;
        }
        const BOOL waits = row.groupPendingSend && row.beginCaptionOf == nil;
        const BOOL marked = [row.beginCaptionOf isEqualToString:fileRowId];
        if (! waits && ! marked) {
            return YES;
        }
    }
    return NO;
}

+ (BOOL)writeWayOfFileRow:(OCTMessageAbstract *)fileRow
              captionRows:(NSArray<OCTMessageAbstract *> *)rows
                     kept:(nullable NSData *)kept
             realmManager:(OCTRealmManager *)realmManager
{
    if (fileRow == nil || fileRow.isInvalidated || ! fileRow.messageFile || fileRow.uniqueIdentifier.length == 0
        || realmManager == nil) {
        return NO;
    }
    NSArray<OCTMessageAbstract *> *marked = rows ?: @[];
    NSData *mark = [NSData data];
    NSDictionary<NSString *, NSString *> *values = @{};
    if (marked.count > 0 && kept.length > 0) {
        mark = OCTNgcHistSigSha256(kept);
        if (mark.length == 0) {
            return NO;
        }
        values = @{[self keptKeyOfFileRowIdentifier:fileRow.uniqueIdentifier]: [kept base64EncodedStringWithOptions:0]};
    }
    return [realmManager writeOwnCaptionWayOfFileRow:fileRow captionRows:marked mark:mark values:values];
}

+ (BOOL)writeWentWithoutOfFileRow:(OCTMessageAbstract *)fileRow
                      captionRows:(NSArray<OCTMessageAbstract *> *)rows
                     realmManager:(OCTRealmManager *)realmManager
{
    NSData *mark = (fileRow == nil || fileRow.isInvalidated) ? nil : fileRow.messageFile.beginCaptionTail;
    if (mark == nil || rows.count == 0 || fileRow.uniqueIdentifier.length == 0 || realmManager == nil) {
        return NO;
    }
    return [realmManager writeOwnCaptionWayOfFileRow:fileRow captionRows:rows mark:mark values:@{}];
}

+ (int64_t)sinceOfRealmManager:(OCTRealmManager *)realmManager nowSeconds:(int64_t)nowSeconds
{
    if (realmManager == nil) {
        return 0;
    }
    const long long kept = [[realmManager ngcValueForKey:kOCTGroupCaptionFieldsSinceKey] longLongValue];
    if (kept > 0) {
        return (int64_t)kept;
    }
    if (nowSeconds <= 0 || ! [realmManager setNgcValue:[NSString stringWithFormat:@"%lld", (long long)nowSeconds]
                                                forKey:kOCTGroupCaptionFieldsSinceKey]) {
        return 0;
    }
    return nowSeconds;
}

+ (void)removeKeptOfMessages:(id<NSFastEnumeration>)messages realm:(RLMRealm *)realm
{
    if (messages == nil || realm == nil) {
        return;
    }
    RLMResults *kept = [OCTNgcKeyValue objectsInRealm:realm
                                                where:@"uniqueIdentifier BEGINSWITH %@",
                                                      kOCTGroupCaptionFieldsKeptPrefix];
    if (kept.count == 0) {
        return;
    }
    NSMutableSet<NSString *> *going = [NSMutableSet new];
    for (OCTMessageAbstract *message in messages) {
        if (! message.isInvalidated && message.uniqueIdentifier.length > 0) {
            [going addObject:message.uniqueIdentifier];
        }
    }
    NSMutableArray<OCTNgcKeyValue *> *gone = [NSMutableArray new];
    for (OCTNgcKeyValue *row in kept) {
        NSString *identifier = [row.uniqueIdentifier substringFromIndex:kOCTGroupCaptionFieldsKeptPrefix.length];
        if ([going containsObject:identifier]) {
            [gone addObject:row];
        }
    }
    if (gone.count > 0) {
        [realm deleteObjects:gone];
    }
}

+ (NSUInteger)sweepKeptInRealm:(RLMRealm *)realm
{
    if (realm == nil) {
        return 0;
    }
    RLMResults *kept = [OCTNgcKeyValue objectsInRealm:realm
                                                where:@"uniqueIdentifier BEGINSWITH %@",
                                                      kOCTGroupCaptionFieldsKeptPrefix];
    NSMutableArray<OCTNgcKeyValue *> *swept = [NSMutableArray new];
    for (OCTNgcKeyValue *row in kept) {
        if (swept.count >= kOCTGroupCaptionFieldsSweptMost) {
            break;
        }
        NSString *identifier = [row.uniqueIdentifier substringFromIndex:kOCTGroupCaptionFieldsKeptPrefix.length];
        OCTMessageAbstract *file = identifier.length > 0 ? [OCTMessageAbstract objectInRealm:realm
                                                                                forPrimaryKey:identifier]
                                                         : nil;
        if (file == nil || file.isInvalidated || ! file.messageFile || ! [file isOutgoing]) {
            [swept addObject:row];
        }
    }
    if (swept.count > 0) {
        [realm deleteObjects:swept];
    }
    return swept.count;
}

@end
