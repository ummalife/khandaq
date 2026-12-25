// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopicBook.h"
#import "OCTForumTopicRules.h"
#import "OCTGroupPhoto.h"
#import "OCTLogging.h"
#import "OCTNgcKeyValue.h"

#import <Realm/Realm.h>

NSString *const kOCTForumTopicHeldPrefix = @"kqfth_";

static NSString *OCTFTBHex(NSData *data)
{
    static const char digits[] = "0123456789ABCDEF";
    const uint8_t *bytes = data.bytes;
    NSMutableString *out = [NSMutableString stringWithCapacity:data.length * 2];
    for (NSUInteger i = 0; i < data.length; i++) {
        [out appendFormat:@"%c%c", digits[(bytes[i] >> 4) & 0x0F], digits[bytes[i] & 0x0F]];
    }
    return out;
}

static int OCTFTBHexDigit(unichar c)
{
    if (c >= '0' && c <= '9') {
        return c - '0';
    }
    if (c >= 'a' && c <= 'f') {
        return c - 'a' + 10;
    }
    if (c >= 'A' && c <= 'F') {
        return c - 'A' + 10;
    }
    return -1;
}

/// The bytes of a hex text; nil for one of an odd length or with a character that is no hex digit.
static NSData *OCTFTBBytes(NSString *hex)
{
    if (hex.length % 2 != 0) {
        return nil;
    }
    NSMutableData *out = [NSMutableData dataWithLength:hex.length / 2];
    uint8_t *bytes = out.mutableBytes;
    for (NSUInteger i = 0; i < out.length; i++) {
        const int high = OCTFTBHexDigit([hex characterAtIndex:2 * i]);
        const int low = OCTFTBHexDigit([hex characterAtIndex:2 * i + 1]);
        if (high < 0 || low < 0) {
            return nil;
        }
        bytes[i] = (uint8_t)((high << 4) | low);
    }
    return out;
}

@implementation OCTForumTopicBook

+ (nullable NSString *)keyOfGroupId:(nullable NSString *)groupId
{
    if (! [OCTGroupPhoto isChatId:groupId]) {
        return nil;
    }
    return [kOCTForumTopicHeldPrefix stringByAppendingString:groupId.uppercaseString];
}

+ (NSString *)valueOfHeld:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
{
    NSArray<NSString *> *ids = [held.allKeys sortedArrayUsingComparator:^NSComparisonResult(NSString *a, NSString *b) {
        return [a compare:b options:NSLiteralSearch];
    }];
    NSMutableData *records = [NSMutableData data];
    for (NSString *topicId in ids) {
        NSData *record = [OCTForumTopicListRules recordOfTopic:held[topicId] topicId:topicId];
        if (record != nil) {
            [records appendData:record];
        }
    }
    return OCTFTBHex(records);
}

+ (NSDictionary<NSString *, OCTForumTopicHeld *> *)heldOfValue:(nullable NSString *)value
{
    NSMutableDictionary<NSString *, OCTForumTopicHeld *> *held = [NSMutableDictionary new];
    NSData *records = value.length > 0 ? OCTFTBBytes(value) : nil;
    NSUInteger from = 0;
    while (from < records.length) {
        OCTForumTopicRecordRead *read = [OCTForumTopicListRules readRecord:records from:from];
        if (read.topic == nil || read.topicId == nil) {
            // Never written so: what follows is not read as records either.
            OCTLogWarn(@"forum topics: a held record does not read (%@)", read.reason);
            break;
        }
        held[read.topicId] = read.topic;
        from += read.length;
    }
    return held;
}

+ (NSDictionary<NSString *, OCTForumTopicHeld *> *)heldOfGroupId:(nullable NSString *)groupId realm:(RLMRealm *)realm
{
    NSString *key = [self keyOfGroupId:groupId];
    OCTNgcKeyValue *row = (key != nil && realm != nil) ? [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key] : nil;
    return [self heldOfValue:row.value];
}

+ (OCTForumTopicOffer *)offerTopic:(OCTForumTopicHeld *)topic
                           topicId:(NSString *)topicId
                           groupId:(NSString *)groupId
                             realm:(RLMRealm *)realm
{
    NSString *key = [self keyOfGroupId:groupId];
    if (key == nil || topic == nil || realm == nil || ! [OCTForumTopicRules isTopicId:topicId]) {
        return [[OCTForumTopicOffer alloc] initWithOutcome:kOCTForumTopicOutcomeUnchanged gone:nil];
    }
    OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key];
    NSMutableDictionary<NSString *, OCTForumTopicHeld *> *held = [[self heldOfValue:row.value] mutableCopy];
    OCTForumTopicOffer *offer = [OCTForumTopicListRules offer:held topicId:topicId came:topic];
    if ([offer.outcome isEqualToString:kOCTForumTopicOutcomeTaken]) {
        [self write:held key:key row:row realm:realm];
    }
    return offer;
}

+ (NSArray<OCTForumTopicOffer *> *)offerTopics:(NSArray<OCTForumTopicHeld *> *)topics
                                      topicIds:(NSArray<NSString *> *)topicIds
                                       groupId:(NSString *)groupId
                                         realm:(RLMRealm *)realm
{
    NSMutableArray<OCTForumTopicOffer *> *offers = [NSMutableArray arrayWithCapacity:topics.count];
    NSString *key = [self keyOfGroupId:groupId];
    if (key == nil || realm == nil || topics.count != topicIds.count) {
        for (NSUInteger i = 0; i < topics.count; i++) {
            [offers addObject:[[OCTForumTopicOffer alloc] initWithOutcome:kOCTForumTopicOutcomeUnchanged gone:nil]];
        }
        return offers;
    }
    OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key];
    NSMutableDictionary<NSString *, OCTForumTopicHeld *> *held = [[self heldOfValue:row.value] mutableCopy];
    BOOL taken = NO;
    for (NSUInteger i = 0; i < topics.count; i++) {
        NSString *topicId = topicIds[i];
        OCTForumTopicOffer *offer = [OCTForumTopicRules isTopicId:topicId]
            ? [OCTForumTopicListRules offer:held topicId:topicId came:topics[i]]
            : [[OCTForumTopicOffer alloc] initWithOutcome:kOCTForumTopicOutcomeUnchanged gone:nil];
        taken = taken || [offer.outcome isEqualToString:kOCTForumTopicOutcomeTaken];
        [offers addObject:offer];
    }
    if (taken) {
        [self write:held key:key row:row realm:realm];
    }
    return offers;
}

/// What the profile holds for the group written in the write open now, as its row or a new one.
+ (void)write:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
          key:(NSString *)key
          row:(nullable OCTNgcKeyValue *)row
        realm:(RLMRealm *)realm
{
    NSString *value = [self valueOfHeld:held];
    if (row == nil) {
        OCTNgcKeyValue *added = [OCTNgcKeyValue new];
        added.uniqueIdentifier = key;
        added.value = value;
        [realm addObject:added];
    }
    else {
        row.value = value;
    }
}

+ (BOOL)forgetGroupId:(nullable NSString *)groupId realm:(RLMRealm *)realm
{
    NSString *key = [self keyOfGroupId:groupId];
    OCTNgcKeyValue *row = (key != nil && realm != nil) ? [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key] : nil;
    if (row == nil) {
        return NO;
    }
    [realm deleteObject:row];
    return YES;
}

@end
