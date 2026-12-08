// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTSpaceFiles.h"

#import <CommonCrypto/CommonDigest.h>
#import <stdio.h>

// The specific public headers of the libsodium pod, as OCTLockCrypto imports them.
#import <libsodium/core.h>
#import <libsodium/crypto_aead_xchacha20poly1305.h>
#import <libsodium/randombytes.h>
#import <libsodium/utils.h>

NSString *const kOCTSpaceFilesMagic = @"KHQFILE1";
const NSUInteger kOCTSpaceFilesChunkSize = 64 * 1024;

static const uint8_t kVersion = 1;
static const size_t kHeaderSize = 32;
static const size_t kIdSize = 16;
static const size_t kTagSize = 16;
static const size_t kKeySize = 32;
static const size_t kNonceSize = 24;
/** The chunk sizes a sealed file may name: a file naming another is not one. */
static const uint32_t kMinChunk = 1024;
static const uint32_t kMaxChunk = 16 * 1024 * 1024;
/** What a file is written as beside its destination before it is moved over. */
static NSString *const kSealSuffix = @".khqseal";

/** The open space: its key, folder and plain folder, and what each plain copy was made from. */
static NSMutableData *sKey = nil;
static NSString *sRoot = nil;
static NSString *sPlainDirectory = nil;
static NSMutableDictionary<NSString *, NSString *> *sMadeFrom = nil;

@implementation OCTSpaceFiles

#pragma mark - The open space

+ (void)openSpaceWithKey:(NSData *)key root:(NSString *)root plainDirectory:(NSString *)plainDirectory
{
    NSParameterAssert(key.length == kKeySize);
    @synchronized(self) {
        [self forgetLocked];
        sKey = [key mutableCopy];
        sRoot = [[root stringByStandardizingPath] copy];
        sPlainDirectory = [[plainDirectory stringByStandardizingPath] copy];
        sMadeFrom = [NSMutableDictionary new];
    }
}

+ (void)closeSpace
{
    NSString *plain = nil;
    @synchronized(self) {
        plain = sPlainDirectory;
        [self forgetLocked];
    }
    if (plain.length > 0) {
        [[NSFileManager defaultManager] removeItemAtPath:plain error:nil];
        [[NSFileManager defaultManager] removeItemAtPath:[self partialFolderOfPlain:plain] error:nil];
    }
}

+ (NSString *)partialFolderOfPlain:(NSString *)plain
{
    return [[plain stringByDeletingLastPathComponent] stringByAppendingPathComponent:@"partial"];
}

+ (nullable NSString *)partialFolderForPath:(NSString *)path
{
    @synchronized(self) {
        if (! [self isInRootLocked:path]) {
            return nil;
        }
        NSString *folder = [self partialFolderOfPlain:sPlainDirectory];
        [[NSFileManager defaultManager] createDirectoryAtPath:folder
                                  withIntermediateDirectories:YES
                                                   attributes:@{NSFileProtectionKey : NSFileProtectionCompleteUnlessOpen}
                                                        error:nil];
        return folder;
    }
}

+ (void)forgetLocked
{
    if (sKey != nil) {
        sodium_memzero(sKey.mutableBytes, sKey.length);
    }
    sKey = nil;
    sRoot = nil;
    sPlainDirectory = nil;
    sMadeFrom = nil;
}

+ (BOOL)isActive
{
    @synchronized(self) {
        return sKey != nil;
    }
}

+ (BOOL)isInSpace:(NSString *)path
{
    @synchronized(self) {
        return [self isInRootLocked:path];
    }
}

+ (BOOL)isInRootLocked:(NSString *)path
{
    if (sKey == nil || path.length == 0) {
        return NO;
    }
    NSString *standard = [path stringByStandardizingPath];
    return [standard hasPrefix:[sRoot stringByAppendingString:@"/"]];
}

#pragma mark - Readers

+ (nullable NSString *)readablePathForPath:(nullable NSString *)path
{
    if (path.length == 0) {
        return path;
    }
    @synchronized(self) {
        if (! [self isInRootLocked:path] || ! [self isSealedFileAtPath:path]) {
            return path;
        }
        NSString *standard = [path stringByStandardizingPath];
        NSString *copy = [self plainPathLocked:standard];
        NSString *stamp = [self stampOf:standard];
        NSFileManager *manager = [NSFileManager defaultManager];
        if (stamp != nil && [sMadeFrom[standard] isEqualToString:stamp] && [manager fileExistsAtPath:copy]) {
            return copy;
        }
        [manager removeItemAtPath:[copy stringByDeletingLastPathComponent] error:nil];
        if (! [manager createDirectoryAtPath:[copy stringByDeletingLastPathComponent]
                 withIntermediateDirectories:YES
                                  attributes:@{NSFileProtectionKey : NSFileProtectionCompleteUnlessOpen}
                                       error:nil]) {
            return path;
        }
        if (! [self openFile:standard into:copy key:sKey]) {
            return path;
        }
        if (stamp != nil) {
            sMadeFrom[standard] = stamp;
        }
        return copy;
    }
}

/** The plain copy of a sealed file: a folder named by the hash of its place in the space, and its own name. */
+ (NSString *)plainPathLocked:(NSString *)standard
{
    NSString *relative = [standard substringFromIndex:sRoot.length + 1];
    NSData *bytes = [relative dataUsingEncoding:NSUTF8StringEncoding];
    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(bytes.bytes, (CC_LONG)bytes.length, digest);
    NSMutableString *hex = [NSMutableString stringWithCapacity:32];
    for (int i = 0; i < 16; i++) {
        [hex appendFormat:@"%02x", digest[i]];
    }
    return [[sPlainDirectory stringByAppendingPathComponent:hex] stringByAppendingPathComponent:[standard lastPathComponent]];
}

/** The size and the time of change of a file, so that a plain copy of what was there before is not given. */
+ (nullable NSString *)stampOf:(NSString *)path
{
    NSDictionary *attributes = [[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil];
    if (attributes == nil) {
        return nil;
    }
    NSDate *changed = attributes[NSFileModificationDate];
    return [NSString stringWithFormat:@"%llu:%.6f", [attributes[NSFileSize] unsignedLongLongValue],
            changed.timeIntervalSince1970];
}

#pragma mark - Writers

+ (BOOL)sealFileAtPath:(NSString *)source toPath:(NSString *)destination keepPlainCopy:(BOOL)keepPlainCopy
{
    NSFileManager *manager = [NSFileManager defaultManager];
    @synchronized(self) {
        if (! [self isInRootLocked:destination]) {
            return [manager moveItemAtPath:source toPath:destination error:nil];
        }
        NSString *standard = [destination stringByStandardizingPath];
        NSString *copy = [self plainPathLocked:standard];
        NSString *copyFolder = [copy stringByDeletingLastPathComponent];
        [manager removeItemAtPath:copyFolder error:nil];
        [sMadeFrom removeObjectForKey:standard];
        if (keepPlainCopy) {
            // The plain file becomes the copy readers get, and is sealed from there: the source may be the
            // destination itself.
            if (! [manager createDirectoryAtPath:copyFolder
                     withIntermediateDirectories:YES
                                      attributes:@{NSFileProtectionKey : NSFileProtectionCompleteUnlessOpen}
                                           error:nil] ||
                ! [manager moveItemAtPath:source toPath:copy error:nil]) {
                return NO;
            }
            if (! [self sealFile:copy into:standard key:sKey]) {
                [manager moveItemAtPath:copy toPath:source error:nil];
                return NO;
            }
            NSString *stamp = [self stampOf:standard];
            if (stamp != nil) {
                sMadeFrom[standard] = stamp;
            }
            return YES;
        }
        if (! [self sealFile:source into:standard key:sKey]) {
            return NO;
        }
        if (! [[source stringByStandardizingPath] isEqualToString:standard]) {
            [manager removeItemAtPath:source error:nil];
        }
        return YES;
    }
}

+ (BOOL)sealInPlace:(NSString *)path
{
    @synchronized(self) {
        if (! [self isInRootLocked:path]) {
            return NO;
        }
        if ([self isSealedFileAtPath:path]) {
            return YES;
        }
        NSString *standard = [path stringByStandardizingPath];
        if (! [self sealFile:standard into:standard key:sKey]) {
            return NO;
        }
        [sMadeFrom removeObjectForKey:standard];
        return YES;
    }
}

+ (NSUInteger)sweepFolderSkipping:(NSSet<NSString *> *)skipNames
{
    NSString *root = nil;
    @synchronized(self) {
        root = sRoot;
    }
    if (root.length == 0) {
        return 0;
    }
    NSFileManager *manager = [NSFileManager defaultManager];
    NSDirectoryEnumerator *walk = [manager enumeratorAtPath:root];
    NSMutableArray<NSString *> *plain = [NSMutableArray new];
    NSString *relative = nil;
    while ((relative = [walk nextObject]) != nil) {
        NSString *name = relative.lastPathComponent;
        NSString *type = walk.fileAttributes[NSFileType];
        if ([skipNames containsObject:name]) {
            if ([type isEqualToString:NSFileTypeDirectory]) {
                [walk skipDescendants];
            }
            continue;
        }
        if (! [type isEqualToString:NSFileTypeRegular]) {
            continue;
        }
        NSString *full = [root stringByAppendingPathComponent:relative];
        if ([name hasSuffix:kSealSuffix]) {
            // Left by a seal cut short: the file it was for is still where it was.
            [manager removeItemAtPath:full error:nil];
            continue;
        }
        // An empty file holds nothing: it is the placeholder that reserves a name for a download.
        if ([walk.fileAttributes[NSFileSize] unsignedLongLongValue] > 0 && ! [self isSealedFileAtPath:full]) {
            [plain addObject:full];
        }
    }
    NSUInteger sealed = 0;
    for (NSString *path in plain) {
        if ([self sealInPlace:path]) {
            sealed += 1;
        }
    }
    return sealed;
}

+ (void)removeFileAtPath:(NSString *)path
{
    NSFileManager *manager = [NSFileManager defaultManager];
    @synchronized(self) {
        if ([self isInRootLocked:path]) {
            NSString *standard = [path stringByStandardizingPath];
            [manager removeItemAtPath:[[self plainPathLocked:standard] stringByDeletingLastPathComponent] error:nil];
            [sMadeFrom removeObjectForKey:standard];
        }
    }
    [manager removeItemAtPath:path error:nil];
}

#pragma mark - The format

+ (BOOL)ready
{
    static int initialized;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        initialized = sodium_init();
    });
    return initialized >= 0;
}

+ (BOOL)isSealedFileAtPath:(NSString *)path
{
    FILE *file = fopen(path.fileSystemRepresentation, "rb");
    if (file == NULL) {
        return NO;
    }
    char head[8];
    size_t read = fread(head, 1, sizeof(head), file);
    fclose(file);
    return read == sizeof(head) && memcmp(head, kOCTSpaceFilesMagic.UTF8String, sizeof(head)) == 0;
}

static void OCTSpaceFilesPutUInt64(uint8_t *out, uint64_t value)
{
    for (int i = 7; i >= 0; i--) {
        out[i] = (uint8_t)(value & 0xFF);
        value >>= 8;
    }
}

/** The nonce of chunk `index`: the file id and the index. */
static void OCTSpaceFilesNonce(uint8_t *nonce, const uint8_t *header, uint64_t index)
{
    memcpy(nonce, header + kHeaderSize - kIdSize, kIdSize);
    OCTSpaceFilesPutUInt64(nonce + kIdSize, index);
}

/** The associated data of chunk `index`: the header, the index, and whether it is the last. */
static void OCTSpaceFilesAssociated(uint8_t *associated, const uint8_t *header, uint64_t index, BOOL last)
{
    memcpy(associated, header, kHeaderSize);
    OCTSpaceFilesPutUInt64(associated + kHeaderSize, index);
    associated[kHeaderSize + 8] = last ? 1 : 0;
}

/** Up to `count` bytes, fewer only at the end of the file. */
static size_t OCTSpaceFilesReadFull(FILE *file, uint8_t *buffer, size_t count)
{
    size_t total = 0;
    while (total < count) {
        size_t read = fread(buffer + total, 1, count - total, file);
        if (read == 0) {
            break;
        }
        total += read;
    }
    return total;
}

/** The temporary file beside `destination`, protected as the space's folder is. */
static FILE *OCTSpaceFilesOpenTemporary(NSString *destination, NSString **temporary)
{
    NSString *path = [destination stringByAppendingString:kSealSuffix];
    NSFileManager *manager = [NSFileManager defaultManager];
    [manager removeItemAtPath:path error:nil];
    [manager createDirectoryAtPath:[destination stringByDeletingLastPathComponent]
       withIntermediateDirectories:YES
                        attributes:nil
                             error:nil];
    if (! [manager createFileAtPath:path
                           contents:nil
                         attributes:@{NSFileProtectionKey : NSFileProtectionCompleteUnlessOpen}]) {
        return NULL;
    }
    *temporary = path;
    return fopen(path.fileSystemRepresentation, "wb");
}

static BOOL OCTSpaceFilesFinish(FILE *out, NSString *temporary, NSString *destination, BOOL ok)
{
    if (fflush(out) != 0 || fsync(fileno(out)) != 0) {
        ok = NO;
    }
    if (fclose(out) != 0) {
        ok = NO;
    }
    if (! ok) {
        [[NSFileManager defaultManager] removeItemAtPath:temporary error:nil];
        return NO;
    }
    // rename(2) moves it over whatever is there, in one step.
    if (rename(temporary.fileSystemRepresentation, destination.fileSystemRepresentation) != 0) {
        [[NSFileManager defaultManager] removeItemAtPath:temporary error:nil];
        return NO;
    }
    return YES;
}

+ (BOOL)sealFile:(NSString *)source into:(NSString *)destination key:(NSData *)key
{
    if (! [self ready] || key.length != kKeySize) {
        return NO;
    }
    FILE *in = fopen(source.fileSystemRepresentation, "rb");
    if (in == NULL) {
        return NO;
    }
    NSString *temporary = nil;
    FILE *out = OCTSpaceFilesOpenTemporary(destination, &temporary);
    if (out == NULL) {
        fclose(in);
        return NO;
    }

    uint8_t header[kHeaderSize];
    memcpy(header, kOCTSpaceFilesMagic.UTF8String, 8);
    header[8] = kVersion;
    header[9] = header[10] = header[11] = 0;
    uint32_t chunk = (uint32_t)kOCTSpaceFilesChunkSize;
    header[12] = (uint8_t)(chunk >> 24);
    header[13] = (uint8_t)(chunk >> 16);
    header[14] = (uint8_t)(chunk >> 8);
    header[15] = (uint8_t)chunk;
    randombytes_buf(header + kHeaderSize - kIdSize, kIdSize);

    BOOL ok = fwrite(header, 1, kHeaderSize, out) == kHeaderSize;
    uint8_t *current = malloc(chunk);
    uint8_t *next = malloc(chunk);
    uint8_t *sealed = malloc(chunk + kTagSize);
    if (current == NULL || next == NULL || sealed == NULL) {
        ok = NO;
    }
    size_t currentLength = ok ? OCTSpaceFilesReadFull(in, current, chunk) : 0;
    uint64_t index = 0;
    while (ok) {
        size_t nextLength = currentLength == chunk ? OCTSpaceFilesReadFull(in, next, chunk) : 0;
        BOOL last = nextLength == 0;
        uint8_t nonce[kNonceSize];
        uint8_t associated[kHeaderSize + 9];
        OCTSpaceFilesNonce(nonce, header, index);
        OCTSpaceFilesAssociated(associated, header, index, last);
        unsigned long long sealedLength = 0;
        if (crypto_aead_xchacha20poly1305_ietf_encrypt(sealed, &sealedLength, current, currentLength, associated,
                                                       sizeof(associated), NULL, nonce, key.bytes) != 0 ||
            fwrite(sealed, 1, (size_t)sealedLength, out) != sealedLength) {
            ok = NO;
            break;
        }
        if (last) {
            break;
        }
        uint8_t *swap = current;
        current = next;
        next = swap;
        currentLength = nextLength;
        index += 1;
    }
    if (ferror(in)) {
        ok = NO;
    }
    if (current != NULL) {
        sodium_memzero(current, chunk);
    }
    if (next != NULL) {
        sodium_memzero(next, chunk);
    }
    free(current);
    free(next);
    free(sealed);
    fclose(in);
    return OCTSpaceFilesFinish(out, temporary, destination, ok);
}

+ (BOOL)openFile:(NSString *)source into:(NSString *)destination key:(NSData *)key
{
    if (! [self ready] || key.length != kKeySize) {
        return NO;
    }
    FILE *in = fopen(source.fileSystemRepresentation, "rb");
    if (in == NULL) {
        return NO;
    }
    uint8_t header[kHeaderSize];
    if (OCTSpaceFilesReadFull(in, header, kHeaderSize) != kHeaderSize ||
        memcmp(header, kOCTSpaceFilesMagic.UTF8String, 8) != 0 || header[8] != kVersion ||
        header[9] != 0 || header[10] != 0 || header[11] != 0) {
        fclose(in);
        return NO;
    }
    uint32_t chunk = ((uint32_t)header[12] << 24) | ((uint32_t)header[13] << 16) | ((uint32_t)header[14] << 8) |
                     (uint32_t)header[15];
    if (chunk < kMinChunk || chunk > kMaxChunk) {
        fclose(in);
        return NO;
    }
    NSString *temporary = nil;
    FILE *out = OCTSpaceFilesOpenTemporary(destination, &temporary);
    if (out == NULL) {
        fclose(in);
        return NO;
    }

    size_t sealedChunk = chunk + kTagSize;
    uint8_t *current = malloc(sealedChunk);
    uint8_t *next = malloc(sealedChunk);
    uint8_t *plain = malloc(chunk);
    BOOL ok = current != NULL && next != NULL && plain != NULL;
    size_t currentLength = ok ? OCTSpaceFilesReadFull(in, current, sealedChunk) : 0;
    uint64_t index = 0;
    while (ok) {
        if (currentLength < kTagSize) {
            // No last chunk: the file was cut short.
            ok = NO;
            break;
        }
        size_t nextLength = currentLength == sealedChunk ? OCTSpaceFilesReadFull(in, next, sealedChunk) : 0;
        BOOL last = nextLength == 0;
        uint8_t nonce[kNonceSize];
        uint8_t associated[kHeaderSize + 9];
        OCTSpaceFilesNonce(nonce, header, index);
        OCTSpaceFilesAssociated(associated, header, index, last);
        unsigned long long plainLength = 0;
        if (crypto_aead_xchacha20poly1305_ietf_decrypt(plain, &plainLength, NULL, current, currentLength, associated,
                                                       sizeof(associated), nonce, key.bytes) != 0 ||
            fwrite(plain, 1, (size_t)plainLength, out) != plainLength) {
            ok = NO;
            break;
        }
        if (last) {
            break;
        }
        uint8_t *swap = current;
        current = next;
        next = swap;
        currentLength = nextLength;
        index += 1;
    }
    if (ferror(in)) {
        ok = NO;
    }
    if (plain != NULL) {
        sodium_memzero(plain, chunk);
    }
    free(current);
    free(next);
    free(plain);
    fclose(in);
    return OCTSpaceFilesFinish(out, temporary, destination, ok);
}

@end
