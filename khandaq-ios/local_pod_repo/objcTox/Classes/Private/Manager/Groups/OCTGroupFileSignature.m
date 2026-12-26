// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <CommonCrypto/CommonDigest.h>
#import <time.h>
#import <unistd.h>

#import "OCTGroupFileSignature.h"
#import "OCTNgcHistSig.h"
#import "OCTSpaceFiles.h"

const NSUInteger kOCTGroupFileSignaturePreimageLength = 220;
const NSUInteger kOCTGroupFileSignatureNameField = 255;
const NSUInteger kOCTGroupFileSignatureMaxTail = 15 + 12288;
const NSUInteger kOCTGroupFileSignatureHashLength = 32;
const uint8_t kOCTGroupFileSignaturePacketId = 0x52;
const NSUInteger kOCTGroupFileSignaturePacketLength = 144;
const int64_t kOCTGroupFileSignatureOfferKeptMs = 120000;
const NSUInteger kOCTGroupFileSignatureOffersMost = 256;
const NSUInteger kOCTGroupFileSignatureHashPiece = 64 * 1024;

static NSString *const kOCTGroupFileSignatureDomain = @"KQ-FILESIG-1";
static const uint8_t kNgcMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const uint8_t kSignedVersion = 0x02;
static const NSUInteger kHeadLength = 8;
static const NSUInteger kSignatureLength = 64;
/// The fields of a BEGIN of v1 (01 12) and of a 01 11, as both lay them out.
static const uint8_t kOfferVersion = 0x01;
static const uint8_t kSinglePacket = 0x11;
static const uint8_t kBeginPacket = 0x12;
static const NSUInteger kAtFileId = 8;
static const NSUInteger kAtCreated = 40;
static const NSUInteger kAtName = 44;
static const NSUInteger kAtSize = 299;
/// A 01 11: the bytes of its file after its first 299.
static const NSUInteger kSingleHeader = 299;
/// A BEGIN of v1 before its tail.
static const NSUInteger kBeginHeader = 315;
/// The longest packet of a file a member takes (OCTNgcGroupFileTransfer).
static const NSUInteger kLongestPacket = 37000;
/// How often a stop that asks the main queue asks it at most.
static const uint64_t kMainQueueAskNs = NSEC_PER_SEC;
/// How often an ask for a file another read has under way looks at its own stop.
static const NSTimeInterval kSharedReadWait = 0.1;

static NSString *OCTGroupFileSignatureUpperHex(NSData *data)
{
    static const char digits[] = "0123456789ABCDEF";
    const uint8_t *bytes = data.bytes;
    NSMutableString *out = [NSMutableString stringWithCapacity:data.length * 2];
    for (NSUInteger i = 0; i < data.length; i++) {
        [out appendFormat:@"%c%c", digits[bytes[i] >> 4], digits[bytes[i] & 0x0f]];
    }
    return out;
}

static uint64_t OCTGroupFileSignatureReadBigEndian(const uint8_t *bytes, NSUInteger length)
{
    uint64_t value = 0;
    for (NSUInteger i = 0; i < length; i++) {
        value = (value << 8) | bytes[i];
    }
    return value;
}

@interface OCTGroupFileSignaturePacket ()
- (instancetype)initWithFileId:(NSData *)fileId
                     timestamp:(uint64_t)timestamp
                    fileSha256:(NSData *)fileSha256
                     signature:(NSData *)signature;
@end

@implementation OCTGroupFileSignaturePacket

- (instancetype)initWithFileId:(NSData *)fileId
                     timestamp:(uint64_t)timestamp
                    fileSha256:(NSData *)fileSha256
                     signature:(NSData *)signature
{
    self = [super init];
    if (self) {
        _fileId = [fileId copy];
        _fileIdHex = OCTGroupFileSignatureUpperHex(fileId);
        _timestamp = timestamp;
        _fileSha256 = [fileSha256 copy];
        _signature = [signature copy];
    }
    return self;
}

@end

@interface OCTGroupFileOffer ()
- (instancetype)initWithFileId:(NSData *)fileId
                       created:(uint64_t)created
                          size:(uint64_t)size
                          name:(NSData *)name
                          tail:(NSData *)tail
                    dataSha256:(nullable NSData *)dataSha256;
@end

@implementation OCTGroupFileOffer

- (instancetype)initWithFileId:(NSData *)fileId
                       created:(uint64_t)created
                          size:(uint64_t)size
                          name:(NSData *)name
                          tail:(NSData *)tail
                    dataSha256:(nullable NSData *)dataSha256
{
    self = [super init];
    if (self) {
        _fileId = [fileId copy];
        _fileIdHex = OCTGroupFileSignatureUpperHex(fileId);
        _created = created;
        _size = size;
        _name = [name copy];
        _tail = [tail copy];
        _dataSha256 = [dataSha256 copy];
    }
    return self;
}

@end

/// A read of a file for its hash under way (sha256OfStoredFileAtPath:stop:): the asks for the same file wait for it and
/// take its hash. Guarded by OCTGroupFileHashReadsLock.
@interface OCTGroupFileHashRead : NSObject
@property (nonatomic, assign) BOOL done;
@property (nonatomic, copy, nullable) NSData *sha256;
@end

@implementation OCTGroupFileHashRead
@end

/// What a stop that asks the main queue (stopAskingMainQueue:) knows: its answer, and when it asked last.
@interface OCTGroupFileMainQueueStop : NSObject
@property (atomic, assign) BOOL stopped;
@property (atomic, assign) BOOL asking;
@property (atomic, assign) uint64_t askedAtNs;
@end

@implementation OCTGroupFileMainQueueStop
@end

static NSCondition *OCTGroupFileHashReadsLock(void)
{
    static NSCondition *lock;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        lock = [NSCondition new];
    });
    return lock;
}

/// The reads under way, by the standardized path of their file. Under OCTGroupFileHashReadsLock.
static NSMutableDictionary<NSString *, OCTGroupFileHashRead *> *OCTGroupFileHashReads(void)
{
    static NSMutableDictionary<NSString *, OCTGroupFileHashRead *> *reads;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        reads = [NSMutableDictionary new];
    });
    return reads;
}

@implementation OCTGroupFileSignature

+ (nullable NSData *)preimageWithGroupId:(NSData *)groupId
                               authorKey:(NSData *)authorKey
                                  fileId:(NSData *)fileId
                               timestamp:(uint64_t)timestamp
                                    size:(uint64_t)size
                              fileSha256:(NSData *)fileSha256
                                    name:(NSData *)name
                                    tail:(NSData *)tail
{
    if (tail == nil || tail.length > kOCTGroupFileSignatureMaxTail) {
        return nil;
    }
    return [self preimageWithGroupId:groupId
                           authorKey:authorKey
                              fileId:fileId
                           timestamp:timestamp
                                size:size
                          fileSha256:fileSha256
                                name:name
                          tailSha256:OCTNgcHistSigSha256(tail)];
}

+ (nullable NSData *)preimageWithGroupId:(NSData *)groupId
                               authorKey:(NSData *)authorKey
                                  fileId:(NSData *)fileId
                               timestamp:(uint64_t)timestamp
                                    size:(uint64_t)size
                              fileSha256:(NSData *)fileSha256
                                    name:(NSData *)name
                              tailSha256:(NSData *)tailSha256
{
    if (groupId.length != kOCTNgcHistSigGroupIdSize || authorKey.length != kOCTNgcHistSigPubKeySize
        || fileId.length != kOCTGroupFileSignatureHashLength || fileSha256.length != kOCTGroupFileSignatureHashLength
        || name == nil || name.length > kOCTGroupFileSignatureNameField
        || (name.length > 0 && memchr(name.bytes, 0, name.length) != NULL)
        || tailSha256.length != kOCTGroupFileSignatureHashLength) {
        return nil;
    }
    NSMutableData *out = [NSMutableData dataWithCapacity:kOCTGroupFileSignaturePreimageLength];
    [out appendData:[kOCTGroupFileSignatureDomain dataUsingEncoding:NSASCIIStringEncoding]];
    [out appendData:groupId];
    [out appendData:authorKey];
    [out appendData:fileId];
    // The time and the size take 8 bytes each, big-endian: a BEGIN says its time in 4 and a 01 03 its size in none.
    uint8_t numbers[16];
    for (int i = 0; i < 8; i++) {
        numbers[i] = (uint8_t)(timestamp >> (56 - 8 * i));
        numbers[8 + i] = (uint8_t)(size >> (56 - 8 * i));
    }
    [out appendBytes:numbers length:sizeof(numbers)];
    [out appendData:fileSha256];
    [out appendData:OCTNgcHistSigSha256(name)];
    [out appendData:tailSha256];
    return out.length == kOCTGroupFileSignaturePreimageLength ? out : nil;
}

#pragma mark - The packet (rule 2)

+ (nullable NSData *)packetWithFileId:(NSData *)fileId
                            timestamp:(uint64_t)timestamp
                           fileSha256:(NSData *)fileSha256
                            signature:(NSData *)signature
{
    if (fileId.length != kOCTGroupFileSignatureHashLength || fileSha256.length != kOCTGroupFileSignatureHashLength
        || signature.length != kSignatureLength) {
        return nil;
    }
    NSMutableData *made = [NSMutableData dataWithCapacity:kOCTGroupFileSignaturePacketLength];
    [made appendBytes:kNgcMagic length:sizeof(kNgcMagic)];
    const uint8_t head[2] = {kSignedVersion, kOCTGroupFileSignaturePacketId};
    [made appendBytes:head length:sizeof(head)];
    [made appendData:fileId];
    uint8_t timeBytes[8];
    for (int i = 0; i < 8; i++) {
        timeBytes[i] = (uint8_t)(timestamp >> (56 - 8 * i));
    }
    [made appendBytes:timeBytes length:sizeof(timeBytes)];
    [made appendData:fileSha256];
    [made appendData:signature];
    return made;
}

+ (BOOL)isFileSignaturePacket:(NSData *)data
{
    if (data.length < kHeadLength) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    return memcmp(bytes, kNgcMagic, sizeof(kNgcMagic)) == 0 && bytes[6] == kSignedVersion
           && bytes[7] == kOCTGroupFileSignaturePacketId;
}

+ (nullable OCTGroupFileSignaturePacket *)readPacket:(NSData *)data
{
    if (data.length != kOCTGroupFileSignaturePacketLength || ! [self isFileSignaturePacket:data]) {
        return nil;
    }
    const NSUInteger timeAt = kHeadLength + kOCTGroupFileSignatureHashLength;
    const NSUInteger hashAt = timeAt + 8;
    const NSUInteger signatureAt = hashAt + kOCTGroupFileSignatureHashLength;
    return [[OCTGroupFileSignaturePacket alloc]
        initWithFileId:[data subdataWithRange:NSMakeRange(kHeadLength, kOCTGroupFileSignatureHashLength)]
             timestamp:OCTGroupFileSignatureReadBigEndian((const uint8_t *)data.bytes + timeAt, 8)
            fileSha256:[data subdataWithRange:NSMakeRange(hashAt, kOCTGroupFileSignatureHashLength)]
             signature:[data subdataWithRange:NSMakeRange(signatureAt, kSignatureLength)]];
}

#pragma mark - The offers (rule 3)

+ (nullable OCTGroupFileOffer *)offerOfPacket:(NSData *)data
{
    if (data.length < kSingleHeader) {
        return nil;
    }
    const uint8_t *bytes = data.bytes;
    if (memcmp(bytes, kNgcMagic, sizeof(kNgcMagic)) != 0 || bytes[6] != kOfferVersion
        || (bytes[7] != kSinglePacket && bytes[7] != kBeginPacket)) {
        return nil;
    }
    const BOOL single = bytes[7] == kSinglePacket;
    if (single ? (data.length == kSingleHeader || data.length > kLongestPacket)
               : (data.length < kBeginHeader || data.length - kBeginHeader > kOCTGroupFileSignatureMaxTail)) {
        return nil;
    }
    NSUInteger nameEnd = kAtName;
    while (nameEnd < kAtName + kOCTGroupFileSignatureNameField && bytes[nameEnd] != 0) {
        nameEnd++;
    }
    NSData *name = [data subdataWithRange:NSMakeRange(kAtName, nameEnd - kAtName)];
    NSData *fileId = [data subdataWithRange:NSMakeRange(kAtFileId, kOCTGroupFileSignatureHashLength)];
    const uint64_t created = OCTGroupFileSignatureReadBigEndian(bytes + kAtCreated, 4);
    if (single) {
        // The bytes of the packet, at most 36,701: hashed where they came, never read again from a file.
        NSData *fileData = [data subdataWithRange:NSMakeRange(kSingleHeader, data.length - kSingleHeader)];
        return [[OCTGroupFileOffer alloc] initWithFileId:fileId
                                                 created:created
                                                    size:fileData.length
                                                    name:name
                                                    tail:[NSData data]
                                              dataSha256:OCTNgcHistSigSha256(fileData)];
    }
    return [[OCTGroupFileOffer alloc] initWithFileId:fileId
                                             created:created
                                                size:OCTGroupFileSignatureReadBigEndian(bytes + kAtSize, 8)
                                                name:name
                                                tail:[data subdataWithRange:NSMakeRange(kBeginHeader,
                                                                                        data.length - kBeginHeader)]
                                          dataSha256:nil];
}

+ (nullable NSData *)preimageWithGroupId:(NSData *)groupId
                               authorKey:(NSData *)authorKey
                                   offer:(OCTGroupFileOffer *)offer
                               timestamp:(uint64_t)timestamp
                              fileSha256:(NSData *)fileSha256
{
    return [self preimageWithGroupId:groupId
                           authorKey:authorKey
                              fileId:offer.fileId
                           timestamp:timestamp
                                size:offer.size
                          fileSha256:fileSha256
                                name:offer.name
                                tail:offer.tail];
}

#pragma mark - The hash of a kept file

+ (nullable NSData *)sha256OfStoredFileAtPath:(NSString *)path
{
    return [self sha256OfStoredFileAtPath:path stop:nil];
}

+ (nullable NSData *)sha256OfStoredFileAtPath:(NSString *)path stop:(nullable BOOL (^)(void))stop
{
    if (path.length == 0) {
        return nil;
    }
    NSString *key = path.stringByStandardizingPath;
    NSCondition *lock = OCTGroupFileHashReadsLock();
    NSMutableDictionary<NSString *, OCTGroupFileHashRead *> *reads = OCTGroupFileHashReads();

    while (YES) {
        [lock lock];
        OCTGroupFileHashRead *read = reads[key];
        const BOOL ours = read == nil;
        if (ours) {
            read = [OCTGroupFileHashRead new];
            reads[key] = read;
        }
        [lock unlock];

        if (ours) {
            NSData *sha256 = [self readSha256OfStoredFileAtPath:path stop:stop];
            [lock lock];
            read.sha256 = sha256;
            read.done = YES;
            [reads removeObjectForKey:key];
            [lock broadcast];
            [lock unlock];
            return sha256;
        }

        // Another read of the file is under way: its hash is this one's.
        BOOL stopped = NO;
        [lock lock];
        while (! read.done && ! stopped) {
            @autoreleasepool {
                [lock waitUntilDate:[NSDate dateWithTimeIntervalSinceNow:kSharedReadWait]];
            }
            if (! read.done && stop) {
                [lock unlock];
                stopped = stop();
                [lock lock];
            }
        }
        NSData *sha256 = read.sha256;
        [lock unlock];

        if (stopped) {
            return nil;
        }
        if (sha256) {
            return sha256;
        }
        // That read stopped, or the file could not be read: this ask reads it, while it is there.
        if (access(path.fileSystemRepresentation, F_OK) != 0 || (stop && stop())) {
            return nil;
        }
    }
}

/// The read itself, one piece at a time; nil once the file is gone or `stop` says YES.
+ (nullable NSData *)readSha256OfStoredFileAtPath:(NSString *)path stop:(nullable BOOL (^)(void))stop
{
    const char *fileSystemPath = path.fileSystemRepresentation;
    const BOOL sealed = [OCTSpaceFiles isInSpace:path];
    int64_t size = -1;
    NSFileHandle *handle = nil;

    if (sealed) {
        size = [OCTSpaceFiles plainSizeOfFileAtPath:path];
        if (size < 0) {
            return nil;
        }
    }
    else {
        handle = [NSFileHandle fileHandleForReadingAtPath:path];
        if (! handle) {
            return nil;
        }
    }

    CC_SHA256_CTX context;
    CC_SHA256_Init(&context);
    uint64_t offset = 0;
    BOOL whole = YES;

    while (YES) {
        @autoreleasepool {
            // A file deleted while it is read, or one whose row went, has no hash anybody waits for.
            if (fileSystemPath == NULL || access(fileSystemPath, F_OK) != 0 || (stop && stop())) {
                whole = NO;
                break;
            }
            NSData *piece = nil;
            if (sealed) {
                if (offset >= (uint64_t)size) {
                    break;
                }
                piece = [OCTSpaceFiles readRangeOfFileAtPath:path offset:offset length:kOCTGroupFileSignatureHashPiece];
                if (piece.length == 0) {
                    whole = NO;
                    break;
                }
            }
            else {
                NSError *error = nil;
                piece = [handle readDataUpToLength:kOCTGroupFileSignatureHashPiece error:&error];
                if (error) {
                    whole = NO;
                    break;
                }
                if (piece.length == 0) {
                    break;
                }
            }
            CC_SHA256_Update(&context, piece.bytes, (CC_LONG)piece.length);
            offset += piece.length;
        }
    }
    [handle closeFile];

    if (! whole) {
        return nil;
    }
    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256_Final(digest, &context);
    return [NSData dataWithBytes:digest length:sizeof(digest)];
}

+ (BOOL (^)(void))stopAskingMainQueue:(BOOL (^)(void))gone
{
    OCTGroupFileMainQueueStop *state = [OCTGroupFileMainQueueStop new];
    BOOL (^question)(void) = [gone copy];

    return ^BOOL {
        if (state.stopped) {
            return YES;
        }
        const uint64_t now = clock_gettime_nsec_np(CLOCK_UPTIME_RAW);
        if (! state.asking && (state.askedAtNs == 0 || now - state.askedAtNs >= kMainQueueAskNs)) {
            state.asking = YES;
            state.askedAtNs = now;
            dispatch_async(dispatch_get_main_queue(), ^{
                if (question()) {
                    state.stopped = YES;
                }
                state.asking = NO;
            });
        }
        return state.stopped;
    };
}

@end

/// An offer that waits: when it came here, and the 02 52 that verified over it.
@interface OCTGroupFileOfferCame : NSObject
@property (nonatomic, strong) OCTGroupFileOffer *offer;
@property (nonatomic, assign) int64_t atMs;
@property (nonatomic, strong, nullable) OCTGroupFileSignaturePacket *held;
@end

@implementation OCTGroupFileOfferCame
@end

@interface OCTGroupFileOffers ()
/// The offers that wait, by group, file and peer (offerKey), and their keys in the order they came.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupFileOfferCame *> *came;
@property (nonatomic, strong) NSMutableArray<NSString *> *order;
@end

@implementation OCTGroupFileOffers

- (instancetype)init
{
    self = [super init];
    if (self) {
        _came = [NSMutableDictionary new];
        _order = [NSMutableArray new];
    }
    return self;
}

+ (nullable NSString *)offerKeyOfFileIdHex:(NSString *)fileIdHex fromKey:(NSString *)fromKey groupKey:(NSString *)groupKey
{
    if (fileIdHex.length == 0 || fromKey.length == 0 || groupKey.length == 0) {
        return nil;
    }
    return [NSString stringWithFormat:@"%@|%@|%@", groupKey.uppercaseString, fileIdHex.uppercaseString,
                                      fromKey.uppercaseString];
}

- (void)noteOffer:(OCTGroupFileOffer *)offer fromKey:(NSString *)fromKey groupKey:(NSString *)groupKey nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    NSString *key = [self.class offerKeyOfFileIdHex:offer.fileIdHex fromKey:fromKey groupKey:groupKey];
    if (! key) {
        return;
    }
    if (self.came[key]) {
        [self.came removeObjectForKey:key];
        [self.order removeObject:key];
    }
    while (self.order.count >= kOCTGroupFileSignatureOffersMost) {
        [self.came removeObjectForKey:self.order.firstObject];
        [self.order removeObjectAtIndex:0];
    }
    OCTGroupFileOfferCame *came = [OCTGroupFileOfferCame new];
    came.offer = offer;
    came.atMs = nowMs;
    self.came[key] = came;
    [self.order addObject:key];
}

- (nullable OCTGroupFileOffer *)offerOfFileIdHex:(NSString *)fileIdHex
                                         fromKey:(NSString *)fromKey
                                        groupKey:(NSString *)groupKey
                                           nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    NSString *key = [self.class offerKeyOfFileIdHex:fileIdHex fromKey:fromKey groupKey:groupKey];
    return key ? self.came[key].offer : nil;
}

- (nullable NSData *)tailOfBeginOfFileIdHex:(NSString *)fileIdHex
                                    fromKey:(NSString *)fromKey
                                   groupKey:(NSString *)groupKey
                                       size:(uint64_t)size
                                      nowMs:(int64_t)nowMs
{
    OCTGroupFileOffer *offer = [self offerOfFileIdHex:fileIdHex fromKey:fromKey groupKey:groupKey nowMs:nowMs];
    return (offer && ! offer.dataSha256 && offer.size == size) ? offer.tail : nil;
}

- (void)holdPacket:(OCTGroupFileSignaturePacket *)packet
           ofOffer:(OCTGroupFileOffer *)offer
           fromKey:(NSString *)fromKey
          groupKey:(NSString *)groupKey
{
    NSString *key = [self.class offerKeyOfFileIdHex:offer.fileIdHex fromKey:fromKey groupKey:groupKey];
    OCTGroupFileOfferCame *came = key ? self.came[key] : nil;
    if (came.offer == offer) {
        came.held = packet;
    }
}

- (nullable OCTGroupFileSignaturePacket *)heldPacketOfFileIdHex:(NSString *)fileIdHex
                                                        fromKey:(NSString *)fromKey
                                                       groupKey:(NSString *)groupKey
                                                          nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    NSString *key = [self.class offerKeyOfFileIdHex:fileIdHex fromKey:fromKey groupKey:groupKey];
    return key ? self.came[key].held : nil;
}

- (NSUInteger)countAtMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    return self.came.count;
}

/// The offers that came more than kOCTGroupFileSignatureOfferKeptMs ago go, and so do those more than that after now: the
/// clock was set back since.
- (void)forgetAtMs:(int64_t)nowMs
{
    NSMutableArray<NSString *> *gone = nil;
    for (NSString *key in self.order) {
        const int64_t at = self.came[key].atMs;
        const int64_t since = nowMs >= at ? nowMs - at : at - nowMs;
        if (since > kOCTGroupFileSignatureOfferKeptMs) {
            if (! gone) {
                gone = [NSMutableArray new];
            }
            [gone addObject:key];
        }
    }
    if (gone) {
        [self.came removeObjectsForKeys:gone];
        [self.order removeObjectsInArray:gone];
    }
}

@end
