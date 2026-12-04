// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTFileReoffer.h"

const uint8_t kOCTFileReofferPacketId = 164;
const NSUInteger kOCTFileReofferPacketLength = 4 + 32;
const NSTimeInterval kOCTFileReofferFileGap = 60.0;
const NSTimeInterval kOCTFileReofferWindow = 10.0 * 60.0;
const NSUInteger kOCTFileReofferWindowMax = 8;
const NSTimeInterval kOCTFileReofferWait = 30.0;
const NSUInteger kOCTFileReofferAsksLimit = 64;

static const NSUInteger kFileIdLength = 32;
static const uint8_t kVersion = 1;

@implementation OCTFileReoffer

+ (nullable NSData *)packetWithFileId:(NSData *)fileId
{
    if (fileId.length != kFileIdLength) {
        return nil;
    }
    NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTFileReofferPacketLength];
    const uint8_t head[4] = {kOCTFileReofferPacketId, 'K', 'Q', kVersion};
    [packet appendBytes:head length:sizeof(head)];
    [packet appendData:fileId];
    return packet;
}

+ (nullable NSData *)fileIdOfPacket:(NSData *)packet
{
    if (packet.length != kOCTFileReofferPacketLength) {
        return nil;
    }
    const uint8_t *bytes = packet.bytes;
    if (bytes[0] != kOCTFileReofferPacketId || bytes[1] != 'K' || bytes[2] != 'Q' || bytes[3] != kVersion) {
        return nil;
    }
    return [packet subdataWithRange:NSMakeRange(4, kFileIdLength)];
}

+ (BOOL)servesOfferedToThem:(BOOL)offeredToThem
                       here:(BOOL)here
                       same:(BOOL)same
              cancelledHere:(BOOL)cancelledHere
           friendNotBlocked:(BOOL)friendNotBlocked
                deletedHere:(BOOL)deletedHere
{
    return offeredToThem && here && same && !cancelledHere && friendNotBlocked && !deletedHere;
}

@end

@interface OCTFileReofferBudget ()

@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *lastByFile;
@property (nonatomic, strong) NSMutableArray<NSNumber *> *answered;

@end

@implementation OCTFileReofferBudget

- (instancetype)init
{
    self = [super init];
    if (self) {
        _lastByFile = [NSMutableDictionary new];
        _answered = [NSMutableArray new];
    }
    return self;
}

- (BOOL)answerFileKey:(NSString *)fileKey at:(NSTimeInterval)now
{
    @synchronized(self) {
        while (self.answered.count > 0 && self.answered.firstObject.doubleValue <= now - kOCTFileReofferWindow) {
            [self.answered removeObjectAtIndex:0];
        }
        NSNumber *last = self.lastByFile[fileKey];
        if ((last != nil && now - last.doubleValue < kOCTFileReofferFileGap)
            || self.answered.count >= kOCTFileReofferWindowMax) {
            return NO;
        }
        // A bound that changes no answer: a file answered a gap ago or more is free again anyway.
        if (self.lastByFile.count > 256) {
            for (NSString *key in self.lastByFile.allKeys) {
                if (now - self.lastByFile[key].doubleValue >= kOCTFileReofferFileGap) {
                    [self.lastByFile removeObjectForKey:key];
                }
            }
        }
        self.lastByFile[fileKey] = @(now);
        [self.answered addObject:@(now)];
        return YES;
    }
}

@end

@interface OCTFileReofferAsk : NSObject

@property (nonatomic, copy) NSString *fileKey;
@property (nonatomic, assign) NSTimeInterval askedAt;
@property (nonatomic, assign) BOOL told;

@end

@implementation OCTFileReofferAsk
@end

@interface OCTFileReofferAsks ()

@property (nonatomic, strong) NSMutableArray<OCTFileReofferAsk *> *asks;

@end

@implementation OCTFileReofferAsks

- (instancetype)init
{
    self = [super init];
    if (self) {
        _asks = [NSMutableArray new];
    }
    return self;
}

- (nullable OCTFileReofferAsk *)askOf:(NSString *)fileKey
{
    for (OCTFileReofferAsk *ask in self.asks) {
        if ([ask.fileKey isEqualToString:fileKey]) {
            return ask;
        }
    }
    return nil;
}

- (void)askFileKey:(NSString *)fileKey
{
    @synchronized(self) {
        OCTFileReofferAsk *kept = [self askOf:fileKey];
        if (kept) {
            kept.askedAt = -1;
            kept.told = NO;
            return;
        }
        if (self.asks.count >= kOCTFileReofferAsksLimit) {
            [self.asks removeObjectAtIndex:0];
        }
        OCTFileReofferAsk *ask = [OCTFileReofferAsk new];
        ask.fileKey = fileKey;
        ask.askedAt = -1;
        [self.asks addObject:ask];
    }
}

- (NSArray<NSString *> *)dueFileKeys
{
    @synchronized(self) {
        NSMutableArray<NSString *> *keys = [NSMutableArray new];
        for (OCTFileReofferAsk *ask in self.asks) {
            if (ask.askedAt < 0) {
                [keys addObject:ask.fileKey];
            }
        }
        return keys;
    }
}

- (void)markWent:(NSString *)fileKey at:(NSTimeInterval)now
{
    @synchronized(self) {
        [self askOf:fileKey].askedAt = now;
    }
}

- (NSArray<NSString *> *)unansweredFileKeysAt:(NSTimeInterval)now
{
    @synchronized(self) {
        NSMutableArray<NSString *> *keys = [NSMutableArray new];
        for (OCTFileReofferAsk *ask in self.asks) {
            if (ask.askedAt >= 0 && !ask.told && now - ask.askedAt >= kOCTFileReofferWait) {
                ask.told = YES;
                [keys addObject:ask.fileKey];
            }
        }
        return keys;
    }
}

- (BOOL)takeFileKey:(NSString *)fileKey
{
    @synchronized(self) {
        OCTFileReofferAsk *kept = [self askOf:fileKey];
        if (!kept) {
            return NO;
        }
        [self.asks removeObject:kept];
        return YES;
    }
}

- (BOOL)isEmpty
{
    @synchronized(self) {
        return self.asks.count == 0;
    }
}

@end
