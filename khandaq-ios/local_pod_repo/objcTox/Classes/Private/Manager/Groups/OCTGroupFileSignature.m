// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <CommonCrypto/CommonDigest.h>

#import "OCTGroupFileSignature.h"
#import "OCTLargeFileRules.h"
#import "OCTNgcHistSig.h"
#import "OCTSpaceFiles.h"

const NSUInteger kOCTGroupFileSignaturePreimageLength = 220;
const NSUInteger kOCTGroupFileSignatureNameField = 255;
const NSUInteger kOCTGroupFileSignatureMaxTail = 15 + 12288;
const NSUInteger kOCTGroupFileSignatureHashLength = 32;

static NSString *const kOCTGroupFileSignatureDomain = @"KQ-FILESIG-1";
/// The bytes of a sealed file read at once for its hash, as OCTLargeFileRules reads a plain one.
static const NSUInteger kOCTGroupFileSignatureReadPiece = 4 * 1024 * 1024;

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

+ (nullable NSData *)sha256OfStoredFileAtPath:(NSString *)path
{
    if (path.length == 0) {
        return nil;
    }
    if (! [OCTSpaceFiles isInSpace:path]) {
        return [OCTLargeFileRules sha256OfFileAtPath:path];
    }
    const int64_t size = [OCTSpaceFiles plainSizeOfFileAtPath:path];
    if (size < 0) {
        return nil;
    }
    CC_SHA256_CTX context;
    CC_SHA256_Init(&context);
    uint64_t offset = 0;
    while (offset < (uint64_t)size) {
        @autoreleasepool {
            NSData *piece = [OCTSpaceFiles readRangeOfFileAtPath:path offset:offset length:kOCTGroupFileSignatureReadPiece];
            if (piece.length == 0) {
                return nil;
            }
            CC_SHA256_Update(&context, piece.bytes, (CC_LONG)piece.length);
            offset += piece.length;
        }
    }
    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256_Final(digest, &context);
    return [NSData dataWithBytes:digest length:sizeof(digest)];
}

@end
