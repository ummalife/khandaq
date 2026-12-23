// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNgcHistoryCatchUp.h"

const uint64_t kOCTNgcHistoryCatchUpTakenSeconds = 200 * 60;
const uint64_t kOCTNgcHistoryCatchUpProvedTakenSeconds = 24 * 60 * 60 + 5 * 60;
const uint64_t kOCTNgcHistoryCatchUpAheadSeconds = 5 * 60;
const int64_t kOCTNgcHistoryCatchUpNoRequest = -2;
const int64_t kOCTNgcHistoryCatchUpPlain = -1;
const NSTimeInterval kOCTNgcHistoryCatchUpLongPartGap = 30 * 60;
const NSUInteger kOCTNgcHistoryCatchUpTrackedMembers = 2000;
const NSUInteger kOCTNgcHistoryCatchUpLongRows = 500;
const NSUInteger kOCTNgcHistoryCatchUpLongBytes = 512 * 1024;
const NSUInteger kOCTNgcHistoryCatchUpLongPartRead = 4 * 500;

/// The request (01 01): magic(6) | 01 | 01, and since(8, big-endian) after them in its long form.
static const uint8_t kOCTNgcHistoryCatchUpMagic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const NSUInteger kOCTNgcHistoryCatchUpPlainLength = 8;
static const NSUInteger kOCTNgcHistoryCatchUpLongLength = 16;
/// How far back a long request asks, and the minutes a serve sends of its own (rules 35 and 36).
static const uint64_t kOCTNgcHistoryCatchUpDaySeconds = 24 * 60 * 60;
static const NSTimeInterval kOCTNgcHistoryCatchUpRecentSeconds = 130 * 60;
/// A history text (01 02): magic(6) | 01 | 02 | id(4) | the author's key(32) | ...
static const NSUInteger kOCTNgcHistoryCatchUpTextAuthorAt = 12;
static const NSUInteger kOCTNgcHistoryCatchUpTextAuthorLength = 32;

@implementation OCTNgcHistoryCatchUp

+ (OCTNgcHistoryCatchUpAge)ageOfRowAt:(uint64_t)timestamp now:(uint64_t)now
{
    // Unsigned on both sides: a time of 8 bytes with its top bit set is far ahead, not before 1970.
    if (timestamp > now) {
        return timestamp - now <= kOCTNgcHistoryCatchUpAheadSeconds ? OCTNgcHistoryCatchUpAgeTaken
                                                                     : OCTNgcHistoryCatchUpAgeDropped;
    }

    const uint64_t age = now - timestamp;

    if (age <= kOCTNgcHistoryCatchUpTakenSeconds) {
        return OCTNgcHistoryCatchUpAgeTaken;
    }

    return age <= kOCTNgcHistoryCatchUpProvedTakenSeconds ? OCTNgcHistoryCatchUpAgeProved
                                                          : OCTNgcHistoryCatchUpAgeDropped;
}

+ (int64_t)sinceOfRequest:(NSData *)data now:(uint64_t)now
{
    const uint8_t *bytes = data.bytes;

    if (data.length < kOCTNgcHistoryCatchUpPlainLength
        || memcmp(bytes, kOCTNgcHistoryCatchUpMagic, sizeof(kOCTNgcHistoryCatchUpMagic)) != 0
        || bytes[6] != 0x01 || bytes[7] != 0x01) {
        return kOCTNgcHistoryCatchUpNoRequest;
    }

    if (data.length != kOCTNgcHistoryCatchUpLongLength) {
        return kOCTNgcHistoryCatchUpPlain;
    }

    uint64_t since = 0;

    for (NSUInteger i = kOCTNgcHistoryCatchUpPlainLength; i < kOCTNgcHistoryCatchUpLongLength; i++) {
        since = (since << 8) | bytes[i];
    }

    if (since > now) {
        return kOCTNgcHistoryCatchUpPlain;
    }

    const uint64_t dayBack = now > kOCTNgcHistoryCatchUpDaySeconds ? now - kOCTNgcHistoryCatchUpDaySeconds : 0;
    return (int64_t)MAX(since, dayBack);
}

+ (BOOL)isDueAfter:(NSNumber *)last gap:(NSTimeInterval)gap now:(NSTimeInterval)now
{
    if (last == nil) {
        return YES;
    }

    const NSTimeInterval since = now - last.doubleValue;
    return since < 0 || since >= gap;
}

+ (BOOL)claimLongPartOfMember:(NSString *)member
                          now:(NSTimeInterval)now
                    longParts:(NSMutableDictionary<NSString *, NSNumber *> *)longParts
{
    if (member.length == 0 || longParts == nil
        || ! [self isDueAfter:longParts[member] gap:kOCTNgcHistoryCatchUpLongPartGap now:now]) {
        return NO;
    }

    if (longParts.count >= kOCTNgcHistoryCatchUpTrackedMembers && longParts[member] == nil) {
        NSSet<NSString *> *over = [longParts keysOfEntriesPassingTest:^BOOL (NSString *key, NSNumber *last,
                                                                              BOOL *stop) {
            return [self isDueAfter:last gap:kOCTNgcHistoryCatchUpLongPartGap now:now];
        }];
        [longParts removeObjectsForKeys:over.allObjects];

        if (longParts.count >= kOCTNgcHistoryCatchUpTrackedMembers) {
            return NO;
        }
    }

    longParts[member] = @(now);
    return YES;
}

+ (NSString *)authorOfHistoryText:(NSData *)packet
{
    if (packet.length < kOCTNgcHistoryCatchUpTextAuthorAt + kOCTNgcHistoryCatchUpTextAuthorLength) {
        return nil;
    }

    const uint8_t *bytes = packet.bytes;

    if (memcmp(bytes, kOCTNgcHistoryCatchUpMagic, sizeof(kOCTNgcHistoryCatchUpMagic)) != 0
        || bytes[6] != 0x01 || bytes[7] != 0x02) {
        return nil;
    }

    NSMutableString *hex = [NSMutableString stringWithCapacity:2 * kOCTNgcHistoryCatchUpTextAuthorLength];

    for (NSUInteger i = 0; i < kOCTNgcHistoryCatchUpTextAuthorLength; i++) {
        [hex appendFormat:@"%02X", bytes[kOCTNgcHistoryCatchUpTextAuthorAt + i]];
    }

    return hex;
}

@end

@interface OCTNgcHistoryLongPart ()

@property (nonatomic, assign, readwrite) BOOL full;
@property (nonatomic, assign, readwrite) NSUInteger texts;
@property (nonatomic, assign, readwrite) NSUInteger bytes;

@end

@implementation OCTNgcHistoryLongPart

- (instancetype)initWithAskerPubHex:(NSString *)askerPubHex
                              since:(uint64_t)since
                                now:(NSTimeInterval)now
                          firstSeen:(NSTimeInterval)firstSeen
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _askerPubHex = [askerPubHex copy];
    _now = now;
    _after = MAX((NSTimeInterval)since, firstSeen);
    _until = now - kOCTNgcHistoryCatchUpRecentSeconds;
    _readsRows = askerPubHex.length > 0 && firstSeen > 0 && _after < _until;
    return self;
}

- (BOOL)takesTextAt:(NSTimeInterval)timestamp
       authorPubHex:(NSString *)authorPubHex
             served:(BOOL)served
             edited:(BOOL)edited
         signedCopy:(BOOL)signedCopy
              bytes:(NSUInteger)bytes
{
    if (! self.readsRows || self.full || timestamp <= self.after || timestamp > self.until) {
        return NO;
    }

    if (! served || edited || ! signedCopy || authorPubHex.length == 0
        || [authorPubHex caseInsensitiveCompare:self.askerPubHex] == NSOrderedSame) {
        return NO;
    }

    if (self.texts >= kOCTNgcHistoryCatchUpLongRows || bytes > kOCTNgcHistoryCatchUpLongBytes - self.bytes) {
        self.full = YES;
        return NO;
    }

    self.texts++;
    self.bytes += bytes;
    return YES;
}

@end
