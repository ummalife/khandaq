// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupFileRecordServer.h"
#import "OCTGroupFileRecord.h"
#import "OCTGroupFileSignature.h"
#import "OCTNewMemberHistory.h"
#import "OCTNgcGroupFileTransfer.h"
#import "OCTNgcHistSig.h"

@interface OCTGroupFileRecordFile ()
@property (nonatomic, copy, readwrite, nullable) NSData *record;
@end

@implementation OCTGroupFileRecordFile

- (instancetype)init
{
    self = [super init];
    if (self) {
        _rowId = @"";
        _fileId = [NSData data];
        _authorKey = [NSData data];
        _authorName = [NSData data];
        _fileName = @"";
        _names = @[];
    }
    return self;
}

@end

/// The row keeps a signature of its file: its hash, the signature and the hash of its tail.
static BOOL OCTGroupFileRecordKeepsSignature(OCTGroupFileRecordFile *file)
{
    return file.fileSha256.length == kOCTGroupFileSignatureHashLength
           && file.signature.length == kOCTNgcHistSigSignatureSize
           && file.tailSha256.length == kOCTGroupFileSignatureHashLength;
}

/// The row says its file has a tail: the hash of one, not of no bytes.
static BOOL OCTGroupFileRecordHasTail(OCTGroupFileRecordFile *file)
{
    return file.tailSha256.length == kOCTGroupFileSignatureHashLength
           && ! [file.tailSha256 isEqualToData:OCTNgcHistSigSha256([NSData data])];
}

/// The tail the row keeps, when it is of the hash the row says; else nil.
static NSData *OCTGroupFileRecordKeptTail(OCTGroupFileRecordFile *file)
{
    if (! OCTGroupFileRecordHasTail(file) || file.tail.length == 0) {
        return nil;
    }
    return [OCTNgcHistSigSha256(file.tail) isEqualToData:file.tailSha256] ? file.tail : nil;
}

/// The names a record may carry: none empty, over 255 bytes or with a zero byte, each once.
static NSArray<NSData *> *OCTGroupFileRecordNames(OCTGroupFileRecordFile *file)
{
    NSMutableArray<NSData *> *names = [NSMutableArray array];
    for (NSData *name in file.names) {
        if (name.length > 0 && name.length <= kOCTGroupFileSignatureNameField && ! memchr(name.bytes, 0, name.length)
            && ! [names containsObject:name]) {
            [names addObject:name];
        }
    }
    return names;
}

@interface OCTGroupFileRecordPlan ()
/// Oldest first: by place, then as given.
@property (nonatomic, strong) NSMutableArray<OCTGroupFileRecordFile *> *files;
@end

@implementation OCTGroupFileRecordPlan

+ (instancetype)planOfFiles:(NSArray<OCTGroupFileRecordFile *> *)files
                    groupId:(NSData *)groupId
                   askerKey:(NSData *)askerKey
                    session:(BOOL)session
                 signingKey:(NSData *(^)(OCTGroupFileRecordFile *file))signingKey
{
    // The one that stands last first: the cap keeps the order given for files of the same ts (Android: the one stored
    // last).
    NSMutableArray<OCTGroupFileRecordFile *> *entries = [NSMutableArray array];
    NSMutableArray<NSData *> *recordNames = [NSMutableArray array];
    NSMutableArray<NSNumber *> *signedOnes = [NSMutableArray array];
    for (OCTGroupFileRecordFile *file in files.reverseObjectEnumerator) {
        file.record = nil;
        NSArray<NSData *> *names = OCTGroupFileRecordNames(file);
        if (file.fileId.length != kOCTGroupFileSignatureHashLength || file.authorKey.length != kOCTNgcHistSigPubKeySize
            || ! [OCTGroupFileRecord takesSize:file.size] || (askerKey && [file.authorKey isEqualToData:askerKey])
            || names.count == 0) {
            continue;
        }
        // A session sends a file whole up to 36,701 bytes and a voice note up to 1 MiB: those get none.
        if (session && (file.size <= kOCTNewMemberHistoryWholeFileMax
                        || ([OCTNewMemberHistory isVoiceNote:file.fileName] && file.size <= kOCTNewMemberHistoryVoiceMax))) {
            continue;
        }
        const BOOL single = ! [OCTNgcGroupFileTransfer shouldUseChunkedTransferForFileSize:file.size];
        NSData *signedName = nil;
        NSData *key = OCTGroupFileRecordKeepsSignature(file) && signingKey ? signingKey(file) : nil;
        for (NSData *name in key.length == kOCTNgcHistSigPubKeySize ? names : @[]) {
            NSData *preimage = [OCTGroupFileSignature preimageWithGroupId:groupId
                                                                authorKey:file.authorKey
                                                                   fileId:file.fileId
                                                                timestamp:(uint64_t)file.sigTs
                                                                     size:file.size
                                                               fileSha256:file.fileSha256
                                                                     name:name
                                                               tailSha256:file.tailSha256];
            if (preimage && OCTNgcHistSigVerify(preimage, file.signature, key)) {
                signedName = name;
                break;
            }
        }
        // The 130 minutes send a file of one packet whole too (01 03): its record only when signed. A long part sends
        // no bytes of a file: the record of each of its files only when signed.
        if (! signedName && (single || file.longCatchUp) && ! session) {
            continue;
        }
        [entries addObject:file];
        [recordNames addObject:signedName ?: names.firstObject];
        [signedOnes addObject:@(signedName != nil)];
    }

    NSMutableArray<OCTGroupFileRecordCandidate *> *candidates = [NSMutableArray arrayWithCapacity:entries.count];
    for (NSUInteger i = 0; i < entries.count; i++) {
        OCTGroupFileRecordFile *file = entries[i];
        const BOOL isSigned = signedOnes[i].boolValue;
        // A session withholds every tail: only whether there is one counts.
        const NSUInteger tailLength = session ? (OCTGroupFileRecordHasTail(file) ? 1 : 0) : OCTGroupFileRecordKeptTail(file).length;
        [candidates addObject:[[OCTGroupFileRecordCandidate alloc] initWithTimestamp:isSigned ? (uint64_t)file.sigTs : file.sentTs
                                                                         tailLength:tailLength
                                                                           isSigned:isSigned
                                                                        longCatchUp:file.longCatchUp]];
    }
    NSArray<NSNumber *> *served = [OCTGroupFileRecord servedOfCandidates:candidates session:session];

    OCTGroupFileRecordPlan *plan = [[self alloc] initPlan];
    for (NSUInteger i = 0; i < entries.count; i++) {
        const OCTGroupFileRecordServed what = (OCTGroupFileRecordServed)served[i].integerValue;
        if (what == OCTGroupFileRecordServedNone) {
            continue;
        }
        OCTGroupFileRecordFile *file = entries[i];
        file.record = [self recordOfFile:file name:recordNames[i] isSigned:signedOnes[i].boolValue served:what];
        if (file.record) {
            [plan.files insertObject:file atIndex:0];
        }
    }
    // Oldest first, in the order given for the same place.
    [plan.files sortWithOptions:NSSortStable usingComparator:^NSComparisonResult(OCTGroupFileRecordFile *a, OCTGroupFileRecordFile *b) {
        if (a.place != b.place) {
            return a.place < b.place ? NSOrderedAscending : NSOrderedDescending;
        }
        if (a.placeAfter != b.placeAfter) {
            return a.placeAfter < b.placeAfter ? NSOrderedAscending : NSOrderedDescending;
        }
        return NSOrderedSame;
    }];
    return plan;
}

/**
 * The 02 53 of a file, or nil when it cannot be built. Its tail goes when the serve gives it one; a tail it does not
 * send is withheld, its hash said; a file without a tail says the hash of no bytes. A record not signed keeps the hash
 * and the tail its row keeps, as Android's does.
 */
+ (NSData *)recordOfFile:(OCTGroupFileRecordFile *)file
                    name:(NSData *)name
                isSigned:(BOOL)isSigned
                  served:(OCTGroupFileRecordServed)served
{
    uint8_t flags = file.holds ? kOCTGroupFileRecordFlagHolds : 0;
    if (isSigned) {
        flags |= kOCTGroupFileRecordFlagSigned;
    }
    NSData *tailSha256 = OCTNgcHistSigSha256([NSData data]);
    NSData *tail = [NSData data];
    if (OCTGroupFileRecordHasTail(file)) {
        tailSha256 = file.tailSha256;
        NSData *kept = OCTGroupFileRecordKeptTail(file);
        if (served == OCTGroupFileRecordServedTail && kept) {
            tail = kept;
        }
        else {
            flags |= kOCTGroupFileRecordFlagWithheld;
        }
    }
    return [OCTGroupFileRecord packetWithFileId:file.fileId
                                      authorKey:file.authorKey
                                      timestamp:isSigned ? (uint64_t)file.sigTs : file.sentTs
                                     authorName:file.authorName
                                          flags:flags
                                           size:file.size
                                     fileSha256:isSigned ? file.fileSha256 : nil
                                      signature:isSigned ? file.signature : nil
                                           name:name
                                     tailSha256:tailSha256
                                           tail:tail];
}

- (instancetype)initPlan
{
    self = [super init];
    if (self) {
        _files = [NSMutableArray array];
    }
    return self;
}

- (NSUInteger)left
{
    return self.files.count;
}

- (OCTGroupFileRecordFile *)takeFileOfRow:(NSString *)rowId
{
    for (NSUInteger i = 0; i < self.files.count; i++) {
        OCTGroupFileRecordFile *file = self.files[i];
        if (rowId.length > 0 && [file.rowId isEqualToString:rowId]) {
            [self.files removeObjectAtIndex:i];
            return file;
        }
    }
    return nil;
}

- (NSArray<OCTGroupFileRecordFile *> *)takeFilesBeforePlace:(double)place after:(double)placeAfter
{
    NSUInteger count = 0;
    for (OCTGroupFileRecordFile *file in self.files) {
        if (file.place > place || (file.place == place && file.placeAfter >= placeAfter)) {
            break;
        }
        count++;
    }
    NSArray<OCTGroupFileRecordFile *> *taken = [self.files subarrayWithRange:NSMakeRange(0, count)];
    [self.files removeObjectsInRange:NSMakeRange(0, count)];
    return taken;
}

- (NSArray<OCTGroupFileRecordFile *> *)takeFilesLeft
{
    NSArray<OCTGroupFileRecordFile *> *taken = [self.files copy];
    [self.files removeAllObjects];
    return taken;
}

- (OCTGroupFileRecordPlan *)takeLongCatchUp
{
    OCTGroupFileRecordPlan *plan = [[OCTGroupFileRecordPlan alloc] initPlan];
    for (OCTGroupFileRecordFile *file in self.files) {
        if (file.longCatchUp) {
            [plan.files addObject:file];
        }
    }
    [self.files removeObjectsInArray:plan.files];
    return plan;
}

@end
