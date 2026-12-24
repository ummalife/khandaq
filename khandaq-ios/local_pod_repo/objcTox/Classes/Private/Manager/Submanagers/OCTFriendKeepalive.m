// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTFriendKeepalive.h"
#import "OCTProfileDefaults.h"

#import <time.h>

const uint8_t kOCTFriendKeepalivePacketId = 185;
const uint8_t kOCTFriendKeepaliveFlagReassembles = 0x01;
const int64_t kOCTFriendKeepaliveIntervalMs = 30000;
const int64_t kOCTFriendKeepaliveGraceMs = 10000;
const NSUInteger kOCTFriendKeepaliveMessageBytes = 1334;

/// The profile's settings: what the last keepalive of each friend heard said, by their public key in upper case.
static NSString *const kOCTFriendKeepaliveRememberedKey = @"KQChunksFriends";

@interface OCTFriendKeepaliveTick ()

- (instancetype)initWithSendTo:(NSArray<NSNumber *> *)sendTo graceOver:(NSArray<NSNumber *> *)graceOver;

@end

@implementation OCTFriendKeepaliveTick

- (instancetype)initWithSendTo:(NSArray<NSNumber *> *)sendTo graceOver:(NSArray<NSNumber *> *)graceOver
{
    self = [super init];
    if (self) {
        _sendTo = [sendTo copy];
        _graceOver = [graceOver copy];
    }
    return self;
}

@end

@implementation OCTFriendKeepalive {
    /// By friend number: what their keepalive said since their link came up.
    NSMutableDictionary<NSNumber *, NSNumber *> *_live;
    /// By friend number: when their link came up, as seen here.
    NSMutableDictionary<NSNumber *, NSNumber *> *_linkUpMs;
    /// By friend number: when our last keepalive went to them on this link.
    NSMutableDictionary<NSNumber *, NSNumber *> *_lastSentMs;
    /// The friends whose link has been up for the grace with no keepalive: told once a link.
    NSMutableSet<NSNumber *> *_pastGrace;
}

- (instancetype)init
{
    self = [super init];
    if (self) {
        _live = [NSMutableDictionary new];
        _linkUpMs = [NSMutableDictionary new];
        _lastSentMs = [NSMutableDictionary new];
        _pastGrace = [NSMutableSet new];
    }
    return self;
}

#pragma mark - The packet and the rule

+ (NSData *)packet
{
    const uint8_t bytes[2] = { kOCTFriendKeepalivePacketId, kOCTFriendKeepaliveFlagReassembles };
    return [NSData dataWithBytes:bytes length:sizeof(bytes)];
}

+ (BOOL)packetSaysReassembles:(NSData *)packet
{
    if (packet.length < 2) {
        return NO;
    }
    const uint8_t *bytes = packet.bytes;
    return bytes[0] == kOCTFriendKeepalivePacketId && (bytes[1] & kOCTFriendKeepaliveFlagReassembles) != 0;
}

+ (OCTLongTextGoes)goesWithBytes:(NSUInteger)bytes
                          online:(BOOL)online
                        onlineMs:(int64_t)onlineMs
                            live:(nullable NSNumber *)live
                      remembered:(nullable NSNumber *)remembered
{
    if (bytes <= kOCTFriendKeepaliveMessageBytes) {
        return OCTLongTextGoesOne;
    }
    const BOOL rememberedYes = (remembered != nil) && remembered.boolValue;
    if (online) {
        if (live != nil && live.boolValue) {
            return OCTLongTextGoesChunks;
        }
        if (live == nil && rememberedYes && onlineMs < kOCTFriendKeepaliveGraceMs) {
            return OCTLongTextGoesWaits;
        }
        return OCTLongTextGoesParts;
    }
    return rememberedYes ? OCTLongTextGoesWaits : OCTLongTextGoesParts;
}

#pragma mark - What is remembered

+ (nullable NSNumber *)rememberedOfPublicKey:(nullable NSString *)publicKey
{
    if (publicKey.length == 0) {
        return nil;
    }
    id value = [OCTProfileDefaults dictionaryForKey:kOCTFriendKeepaliveRememberedKey][publicKey.uppercaseString];
    return [value isKindOfClass:[NSNumber class]] ? @([value boolValue]) : nil;
}

+ (nullable NSNumber *)remember:(BOOL)reassembles ofPublicKey:(NSString *)publicKey
{
    if (publicKey.length == 0) {
        return nil;
    }
    NSString *key = publicKey.uppercaseString;
    NSDictionary *kept = [OCTProfileDefaults dictionaryForKey:kOCTFriendKeepaliveRememberedKey] ?: @{};
    id value = kept[key];
    NSNumber *before = [value isKindOfClass:[NSNumber class]] ? @([value boolValue]) : nil;
    if (before == nil || before.boolValue != reassembles) {
        NSMutableDictionary *changed = [kept mutableCopy];
        changed[key] = @(reassembles);
        [OCTProfileDefaults setObject:changed forKey:kOCTFriendKeepaliveRememberedKey];
    }
    return before;
}

+ (int64_t)nowMs
{
    return (int64_t)(clock_gettime_nsec_np(CLOCK_MONOTONIC) / NSEC_PER_MSEC);
}

#pragma mark - Live

- (BOOL)friendNumber:(uint32_t)friendNumber saidReassembles:(BOOL)reassembles
{
    @synchronized(self) {
        NSNumber *key = @(friendNumber);
        NSNumber *before = _live[key];
        _live[key] = @(reassembles);
        return before == nil || before.boolValue != reassembles;
    }
}

- (void)friendNumber:(uint32_t)friendNumber linkUp:(BOOL)up atMs:(int64_t)nowMs
{
    @synchronized(self) {
        NSNumber *key = @(friendNumber);
        if (! up) {
            [self forgetLinkOf:key];
        }
        else if (_linkUpMs[key] == nil) {
            // TCP and UDP are one link: up from the first time it was seen up.
            _linkUpMs[key] = @(nowMs);
        }
    }
}

- (nullable NSNumber *)liveOfFriendNumber:(uint32_t)friendNumber
{
    @synchronized(self) {
        return _live[@(friendNumber)];
    }
}

- (int64_t)linkedMsOfFriendNumber:(uint32_t)friendNumber atMs:(int64_t)nowMs
{
    @synchronized(self) {
        NSNumber *up = _linkUpMs[@(friendNumber)];
        return up ? MAX((int64_t)0, nowMs - up.longLongValue) : 0;
    }
}

- (OCTFriendKeepaliveTick *)tickAtMs:(int64_t)nowMs friendNumbers:(NSArray<NSNumber *> *)friendNumbers linked:(NSSet<NSNumber *> *)linked
{
    NSMutableArray<NSNumber *> *sendTo = [NSMutableArray new];
    NSMutableArray<NSNumber *> *graceOver = [NSMutableArray new];

    @synchronized(self) {
        NSSet<NSNumber *> *present = [NSSet setWithArray:friendNumbers];
        NSMutableSet<NSNumber *> *known = [NSMutableSet setWithArray:_live.allKeys];
        [known addObjectsFromArray:_linkUpMs.allKeys];
        [known addObjectsFromArray:_lastSentMs.allKeys];
        [known unionSet:_pastGrace];
        for (NSNumber *key in known) {
            if (! [present containsObject:key]) {
                [self forgetLinkOf:key];
            }
        }

        for (NSNumber *key in friendNumbers) {
            if (! [linked containsObject:key]) {
                [self forgetLinkOf:key];
                continue;
            }
            NSNumber *up = _linkUpMs[key];
            if (! up) {
                // A link seen up before its callback said so is up from now.
                up = @(nowMs);
                _linkUpMs[key] = up;
            }
            if (_live[key] == nil && nowMs - up.longLongValue >= kOCTFriendKeepaliveGraceMs && ! [_pastGrace containsObject:key]) {
                [_pastGrace addObject:key];
                [graceOver addObject:key];
            }
            NSNumber *sent = _lastSentMs[key];
            if (sent == nil || nowMs - sent.longLongValue >= kOCTFriendKeepaliveIntervalMs) {
                [sendTo addObject:key];
            }
        }
    }

    return [[OCTFriendKeepaliveTick alloc] initWithSendTo:sendTo graceOver:graceOver];
}

- (void)sentToFriendNumber:(uint32_t)friendNumber atMs:(int64_t)nowMs
{
    @synchronized(self) {
        _lastSentMs[@(friendNumber)] = @(nowMs);
    }
}

#pragma mark - Private, under the lock

/// The link of the friend went: what their keepalive said on it, when it came up and our last keepalive on it go too.
- (void)forgetLinkOf:(NSNumber *)key
{
    [_live removeObjectForKey:key];
    [_linkUpMs removeObjectForKey:key];
    [_lastSentMs removeObjectForKey:key];
    [_pastGrace removeObject:key];
}

@end
