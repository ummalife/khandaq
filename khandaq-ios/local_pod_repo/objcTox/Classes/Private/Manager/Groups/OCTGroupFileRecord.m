// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupFileRecord.h"
#import "OCTGroupFileSignature.h"
#import "OCTLargeFileRules.h"
#import "OCTNgcHistSig.h"
#import "OCTNgcHskStore.h"

const uint8_t kOCTGroupFileRecordPacketId = 0x53;
const NSUInteger kOCTGroupFileRecordHeaderLength = 499;
const uint8_t kOCTGroupFileRecordFlagSigned = 0x01;
const uint8_t kOCTGroupFileRecordFlagHolds = 0x02;
const uint8_t kOCTGroupFileRecordFlagWithheld = 0x04;
const NSUInteger kOCTGroupFileRecordsAServe = 64;
const NSUInteger kOCTGroupFileRecordTailsAServe = 512 * 1024;

static const uint8_t kOCTGroupFileRecordMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const uint8_t kOCTGroupFileRecordVersion = 0x02;
static const uint8_t kOCTGroupFileRecordFlagsKnown = 0x07;
static const NSUInteger kAtFileId = 8;
static const NSUInteger kAtAuthor = 40;
static const NSUInteger kAtTimestamp = 72;
static const NSUInteger kAtAuthorName = 80;
static const NSUInteger kAtFlags = 105;
static const NSUInteger kAtSize = 106;
static const NSUInteger kAtSha256 = 114;
static const NSUInteger kAtSignature = 146;
static const NSUInteger kAtName = 210;
static const NSUInteger kAtTailSha256 = 465;
static const NSUInteger kAtTailLength = 497;
static const NSUInteger kAuthorNameField = 25;
static const NSUInteger kSignatureLength = 64;

static uint64_t OCTGroupFileRecordU64(const uint8_t *bytes)
{
    uint64_t value = 0;
    for (NSUInteger i = 0; i < 8; i++) {
        value = (value << 8) | bytes[i];
    }
    return value;
}

static void OCTGroupFileRecordPutU64(uint8_t *out, uint64_t value)
{
    for (int i = 0; i < 8; i++) {
        out[i] = (uint8_t)(value >> (56 - 8 * i));
    }
}

/// The bytes of a field of `length` at `offset` up to its first zero byte, all of them when it has none.
static NSData *OCTGroupFileRecordUpToZero(const uint8_t *bytes, NSUInteger offset, NSUInteger length)
{
    const uint8_t *zero = memchr(bytes + offset, 0, length);
    return [NSData dataWithBytes:bytes + offset length:zero ? (NSUInteger)(zero - (bytes + offset)) : length];
}

static NSString *OCTGroupFileRecordUpperHex(NSData *data)
{
    return [[OCTNgcHskStore hexFromData:data] uppercaseString] ?: @"";
}

@interface OCTGroupFileRecordPacket ()
- (instancetype)initWithBytes:(const uint8_t *)bytes length:(NSUInteger)length flags:(uint8_t)flags;
@end

@implementation OCTGroupFileRecordPacket

- (instancetype)initWithBytes:(const uint8_t *)bytes length:(NSUInteger)length flags:(uint8_t)flags
{
    self = [super init];
    if (self) {
        _fileId = [NSData dataWithBytes:bytes + kAtFileId length:kOCTGroupFileSignatureHashLength];
        _fileIdHex = [OCTGroupFileRecordUpperHex(_fileId) copy];
        _authorKey = [NSData dataWithBytes:bytes + kAtAuthor length:kOCTNgcHistSigPubKeySize];
        _authorKeyHex = [OCTGroupFileRecordUpperHex(_authorKey) copy];
        _timestamp = OCTGroupFileRecordU64(bytes + kAtTimestamp);
        _authorName = OCTGroupFileRecordUpToZero(bytes, kAtAuthorName, kAuthorNameField);
        _flags = flags;
        _size = OCTGroupFileRecordU64(bytes + kAtSize);
        if ((flags & kOCTGroupFileRecordFlagSigned) != 0) {
            _fileSha256 = [NSData dataWithBytes:bytes + kAtSha256 length:kOCTGroupFileSignatureHashLength];
            _signature = [NSData dataWithBytes:bytes + kAtSignature length:kSignatureLength];
        }
        _name = OCTGroupFileRecordUpToZero(bytes, kAtName, kOCTGroupFileSignatureNameField);
        _tailSha256 = [NSData dataWithBytes:bytes + kAtTailSha256 length:kOCTGroupFileSignatureHashLength];
        _tail = [NSData dataWithBytes:bytes + kOCTGroupFileRecordHeaderLength
                               length:length - kOCTGroupFileRecordHeaderLength];
    }
    return self;
}

- (BOOL)isSigned
{
    return (self.flags & kOCTGroupFileRecordFlagSigned) != 0;
}

- (BOOL)holds
{
    return (self.flags & kOCTGroupFileRecordFlagHolds) != 0;
}

- (BOOL)withheld
{
    return (self.flags & kOCTGroupFileRecordFlagWithheld) != 0;
}

- (NSString *)displayName
{
    NSString *name = self.name.length > 0 ? [[NSString alloc] initWithData:self.name encoding:NSUTF8StringEncoding]
                                          : nil;
    return name.length > 0 ? name : @"file";
}

@end

@implementation OCTGroupFileRecordCandidate

- (instancetype)initWithTimestamp:(uint64_t)timestamp
                       tailLength:(NSUInteger)tailLength
                         isSigned:(BOOL)isSigned
                      longCatchUp:(BOOL)longCatchUp
{
    self = [super init];
    if (self) {
        _timestamp = timestamp;
        _tailLength = tailLength;
        _isSigned = isSigned;
        _longCatchUp = longCatchUp;
    }
    return self;
}

@end

@implementation OCTGroupFileRecord

/// Whether the tail that came agrees with its hash and the flags: a withheld tail sends none, and its hash is never the
/// hash of no bytes; any other tail has that hash.
+ (BOOL)tail:(NSData *)tail agreesWithHash:(NSData *)tailSha256 flags:(uint8_t)flags
{
    if ((flags & kOCTGroupFileRecordFlagWithheld) != 0) {
        return tail.length == 0 && ! [tailSha256 isEqualToData:OCTNgcHistSigSha256([NSData data])];
    }
    return [tailSha256 isEqualToData:OCTNgcHistSigSha256(tail)];
}

+ (nullable NSData *)packetWithFileId:(NSData *)fileId
                            authorKey:(NSData *)authorKey
                            timestamp:(uint64_t)timestamp
                           authorName:(NSData *)authorName
                                flags:(uint8_t)flags
                                 size:(uint64_t)size
                           fileSha256:(nullable NSData *)fileSha256
                            signature:(nullable NSData *)signature
                                 name:(NSData *)name
                           tailSha256:(NSData *)tailSha256
                                 tail:(NSData *)tail
{
    const BOOL isSigned = (flags & kOCTGroupFileRecordFlagSigned) != 0;
    if (fileId.length != kOCTGroupFileSignatureHashLength || authorKey.length != kOCTNgcHistSigPubKeySize
        || authorName == nil || authorName.length > kAuthorNameField || name == nil
        || name.length > kOCTGroupFileSignatureNameField || (name.length > 0 && memchr(name.bytes, 0, name.length))
        || tailSha256.length != kOCTGroupFileSignatureHashLength || tail == nil
        || tail.length > kOCTGroupFileSignatureMaxTail || (flags & ~kOCTGroupFileRecordFlagsKnown) != 0) {
        return nil;
    }
    if (isSigned && (fileSha256.length != kOCTGroupFileSignatureHashLength || signature.length != kSignatureLength)) {
        return nil;
    }
    if (! [self tail:tail agreesWithHash:tailSha256 flags:flags]) {
        return nil;
    }
    NSMutableData *packet = [NSMutableData dataWithLength:kOCTGroupFileRecordHeaderLength + tail.length];
    uint8_t *out = packet.mutableBytes;
    memcpy(out, kOCTGroupFileRecordMagic, sizeof(kOCTGroupFileRecordMagic));
    out[6] = kOCTGroupFileRecordVersion;
    out[7] = kOCTGroupFileRecordPacketId;
    memcpy(out + kAtFileId, fileId.bytes, fileId.length);
    memcpy(out + kAtAuthor, authorKey.bytes, authorKey.length);
    OCTGroupFileRecordPutU64(out + kAtTimestamp, timestamp);
    if (authorName.length > 0) {
        memcpy(out + kAtAuthorName, authorName.bytes, authorName.length);
    }
    out[kAtFlags] = flags;
    OCTGroupFileRecordPutU64(out + kAtSize, size);
    // Unsigned: zeros for the hash and the signature, as the buffer holds them.
    if (isSigned) {
        memcpy(out + kAtSha256, fileSha256.bytes, fileSha256.length);
        memcpy(out + kAtSignature, signature.bytes, signature.length);
    }
    if (name.length > 0) {
        memcpy(out + kAtName, name.bytes, name.length);
    }
    memcpy(out + kAtTailSha256, tailSha256.bytes, tailSha256.length);
    out[kAtTailLength] = (uint8_t)(tail.length >> 8);
    out[kAtTailLength + 1] = (uint8_t)tail.length;
    if (tail.length > 0) {
        memcpy(out + kOCTGroupFileRecordHeaderLength, tail.bytes, tail.length);
    }
    return packet;
}

+ (BOOL)isFileRecordPacket:(NSData *)data
{
    if (data.length < 8) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    return memcmp(bytes, kOCTGroupFileRecordMagic, sizeof(kOCTGroupFileRecordMagic)) == 0
           && bytes[6] == kOCTGroupFileRecordVersion && bytes[7] == kOCTGroupFileRecordPacketId;
}

+ (nullable OCTGroupFileRecordPacket *)readPacket:(NSData *)data
{
    if (data.length < kOCTGroupFileRecordHeaderLength || ! [self isFileRecordPacket:data]) {
        return nil;
    }
    const uint8_t *bytes = data.bytes;
    const NSUInteger n = ((NSUInteger)bytes[kAtTailLength] << 8) | bytes[kAtTailLength + 1];
    if (n > kOCTGroupFileSignatureMaxTail || data.length != kOCTGroupFileRecordHeaderLength + n) {
        return nil;
    }
    const uint8_t flags = bytes[kAtFlags] & kOCTGroupFileRecordFlagsKnown;
    NSData *tailSha256 = [data subdataWithRange:NSMakeRange(kAtTailSha256, kOCTGroupFileSignatureHashLength)];
    NSData *tail = [data subdataWithRange:NSMakeRange(kOCTGroupFileRecordHeaderLength, n)];
    if (! [self tail:tail agreesWithHash:tailSha256 flags:flags]) {
        return nil;
    }
    return [[OCTGroupFileRecordPacket alloc] initWithBytes:bytes length:data.length flags:flags];
}

+ (BOOL)takesSize:(uint64_t)size
{
    return size >= 1 && size <= kOCTLargeFileV1GroupCapBytes;
}

+ (NSArray<NSNumber *> *)servedOfCandidates:(NSArray<OCTGroupFileRecordCandidate *> *)candidates session:(BOOL)session
{
    NSMutableArray<NSNumber *> *served = [NSMutableArray arrayWithCapacity:candidates.count];
    NSMutableArray<NSNumber *> *allowed = [NSMutableArray array];
    for (NSUInteger i = 0; i < candidates.count; i++) {
        [served addObject:@(OCTGroupFileRecordServedNone)];
        if (candidates[i].isSigned || ! candidates[i].longCatchUp) {
            [allowed addObject:@(i)];
        }
    }
    // Stable: those of the same ts keep the order given.
    [allowed sortWithOptions:NSSortStable usingComparator:^NSComparisonResult(NSNumber *a, NSNumber *b) {
        const uint64_t ta = candidates[a.unsignedIntegerValue].timestamp;
        const uint64_t tb = candidates[b.unsignedIntegerValue].timestamp;
        return ta == tb ? NSOrderedSame : (ta > tb ? NSOrderedAscending : NSOrderedDescending);
    }];
    NSUInteger spent = 0;
    BOOL withholding = session;
    for (NSUInteger k = 0; k < MIN(kOCTGroupFileRecordsAServe, allowed.count); k++) {
        const NSUInteger i = allowed[k].unsignedIntegerValue;
        const NSUInteger tail = candidates[i].tailLength;
        if (tail == 0) {
            served[i] = @(OCTGroupFileRecordServedBare);
        }
        else if (withholding || spent + tail > kOCTGroupFileRecordTailsAServe) {
            served[i] = @(OCTGroupFileRecordServedWithheld);
            withholding = YES;
        }
        else {
            served[i] = @(OCTGroupFileRecordServedTail);
            spent += tail;
        }
    }
    return served;
}

@end
