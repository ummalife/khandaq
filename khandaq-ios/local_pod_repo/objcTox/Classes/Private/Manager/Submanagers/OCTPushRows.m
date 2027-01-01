// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTPushRows.h"

#import <CommonCrypto/CommonDigest.h>

const NSUInteger kOCTPushRowCharacters = 140;
const NSUInteger kOCTPushRowCutBytes = 836;
const int64_t kOCTPushRowStaleMs = 48LL * 3600 * 1000;
const int64_t kOCTPushRowMarkMs = 49LL * 3600 * 1000;
const int64_t kOCTPushRowOrphanMs = 2LL * 60 * 1000;
const NSUInteger kOCTPushRowMaxKept = 128;
NSString *const kOCTPushRowMarkKeyPrefix = @"kq_push_mark:";

NSString *const kOCTPushRowPutRow = @"row";
NSString *const kOCTPushRowPutStale = @"stale";
NSString *const kOCTPushRowPutEmpty = @"empty";
NSString *const kOCTPushRowPutHeld = @"held";
NSString *const kOCTPushRowPutMarked = @"marked";
NSString *const kOCTPushRowPutCame = @"came";
NSString *const kOCTPushRowPutNobody = @"nobody";
NSString *const kOCTPushRowPutEnded = @"ended";

NSString *const kOCTPushRowTakenByHash = @"hash";
NSString *const kOCTPushRowTakenByWords = @"words";

/// The length of a msgV3 hash in hex digits.
static const NSUInteger kOCTPushRowHashHexLength = 64;
/// The bytes of the digest a key of words keeps.
static const NSUInteger kOCTPushRowWordKeyBytes = 16;

@implementation OCTPushRowCandidate

- (instancetype)initWithIdentifier:(NSString *)identifier
                              text:(NSString *)text
                           hashHex:(NSString *)hashHex
                               cut:(BOOL)cut
                            timeMs:(int64_t)timeMs
                         arrivalMs:(int64_t)arrivalMs
{
    self = [super init];
    if (! self) {
        return nil;
    }
    _identifier = [identifier copy];
    _text = [text copy];
    _hashHex = [hashHex copy];
    _cut = cut;
    _timeMs = timeMs;
    _arrivalMs = arrivalMs;
    return self;
}

@end

@interface OCTPushRowTake ()

- (instancetype)initWithRow:(OCTPushRowCandidate *)row how:(NSString *)how;

@end

@implementation OCTPushRowTake

- (instancetype)initWithRow:(OCTPushRowCandidate *)row how:(NSString *)how
{
    self = [super init];
    if (! self) {
        return nil;
    }
    _row = row;
    _how = [how copy];
    return self;
}

@end

@implementation OCTPushRows

+ (NSUInteger)characterCountOfString:(NSString *)text
{
    __block NSUInteger count = 0;
    [text enumerateSubstringsInRange:NSMakeRange(0, text.length)
                             options:(NSStringEnumerationByComposedCharacterSequences | NSStringEnumerationSubstringNotRequired)
                          usingBlock:^(NSString *substring, NSRange range, NSRange enclosing, BOOL *stop) {
        count += 1;
    }];
    return count;
}

/// The first `count` characters of `text`, counted as characterCountOfString: counts them.
+ (NSString *)firstCharacters:(NSUInteger)count ofString:(NSString *)text
{
    NSUInteger end = 0;
    NSUInteger taken = 0;
    while (end < text.length && taken < count) {
        end = NSMaxRange([text rangeOfComposedCharacterSequenceAtIndex:end]);
        taken += 1;
    }
    return [text substringToIndex:end];
}

+ (NSString *)trimmed:(NSString *)text
{
    return [text stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
}

+ (BOOL)isCutBody:(NSString *)body plaintextBytes:(NSUInteger)plaintextBytes
{
    return [self characterCountOfString:body] >= kOCTPushRowCharacters || plaintextBytes > kOCTPushRowCutBytes;
}

+ (int64_t)rowTimeMsOfTs:(int64_t)ts cameMs:(int64_t)cameMs
{
    return MIN(ts * 1000, cameMs);
}

+ (BOOL)isStaleTs:(int64_t)ts cameMs:(int64_t)cameMs
{
    return ts * 1000 < cameMs - kOCTPushRowStaleMs;
}

+ (NSString *)oneLine:(NSString *)text
{
    NSString *line = text ?: @"";
    for (NSString *end in @[@"\r\n", @"\n", @"\r"]) {
        line = [line stringByReplacingOccurrencesOfString:end
                                               withString:@" "
                                                  options:NSLiteralSearch
                                                    range:NSMakeRange(0, line.length)];
    }
    return [self trimmed:line];
}

+ (NSString *)wordsOfText:(NSString *)text
{
    return [self oneLine:[self firstCharacters:kOCTPushRowCharacters ofString:[self trimmed:text ?: @""]]];
}

+ (BOOL)isRowWithBody:(NSString *)body cut:(BOOL)cut takenByText:(NSString *)text shown:(NSString *)shown
{
    NSString *said = [self oneLine:body];
    if (said.length == 0) {
        return NO;
    }
    NSMutableArray<NSString *> *forms = [NSMutableArray arrayWithCapacity:2];
    if (shown != nil) {
        [forms addObject:shown];
    }
    if (text != nil) {
        [forms addObject:text];
    }
    for (NSString *form in forms) {
        NSString *words = [self wordsOfText:form];
        if (cut) {
            if ([words rangeOfString:said options:(NSLiteralSearch | NSAnchoredSearch)].location == 0) {
                return YES;
            }
        }
        else if ([words isEqualToString:said]) {
            return YES;
        }
    }
    return NO;
}

+ (BOOL)isHashHex:(NSString *)text
{
    if (text.length != kOCTPushRowHashHexLength) {
        return NO;
    }
    NSCharacterSet *notHex = [[NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdefABCDEF"] invertedSet];
    return [text rangeOfCharacterFromSet:notHex].location == NSNotFound;
}

+ (NSString *)hashOfEventKey:(NSString *)eventKey
{
    if (! [eventKey hasPrefix:@"t:"]) {
        return nil;
    }
    NSString *hash = [eventKey substringFromIndex:2];
    return [self isHashHex:hash] ? hash.uppercaseString : nil;
}

+ (NSString *)keyOfHash:(NSString *)hashHex
{
    return [@"t:" stringByAppendingString:hashHex.uppercaseString];
}

+ (NSString *)keyOfPid:(NSString *)pid
{
    return [@"p:" stringByAppendingString:pid.lowercaseString];
}

+ (NSString *)keyOfSender:(NSString *)senderKey said:(NSString *)said
{
    NSString *joined = [NSString stringWithFormat:@"%@\n%@", senderKey.uppercaseString, said];
    NSData *bytes = [joined dataUsingEncoding:NSUTF8StringEncoding];
    unsigned char digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(bytes.bytes, (CC_LONG)bytes.length, digest);
    NSMutableString *key = [NSMutableString stringWithString:@"w:"];
    for (NSUInteger index = 0; index < kOCTPushRowWordKeyBytes; index++) {
        [key appendFormat:@"%02x", digest[index]];
    }
    return key;
}

+ (BOOL)isMarkTakenAt:(NSNumber *)takenAtMs countingAtMs:(int64_t)atMs
{
    return takenAtMs != nil && atMs - takenAtMs.longLongValue < kOCTPushRowMarkMs;
}

+ (BOOL)keepsMarkTakenAtMs:(int64_t)takenAtMs nowMs:(int64_t)nowMs
{
    return nowMs - takenAtMs < kOCTPushRowMarkMs;
}

+ (NSString *)putOutcomeWithPid:(NSString *)pid
                        hashHex:(NSString *)hashHex
                           body:(NSString *)body
                             ts:(int64_t)ts
                         cameMs:(int64_t)cameMs
                      senderKey:(NSString *)senderKey
                  chatHoldsHash:(BOOL)chatHoldsHash
                          marks:(id<OCTPushRowMarks>)marks
{
    if ([self isStaleTs:ts cameMs:cameMs]) {
        return kOCTPushRowPutStale;
    }
    NSString *said = body.length > 0 ? [self oneLine:body] : @"";
    if (said.length == 0) {
        return kOCTPushRowPutEmpty;
    }
    NSString *hash = hashHex.length > 0 ? hashHex.uppercaseString : nil;
    NSString *key = hash ? [self keyOfHash:hash] : [self keyOfPid:pid ?: @""];
    NSString *outcome = nil;
    if (hash) {
        if (chatHoldsHash) {
            outcome = kOCTPushRowPutHeld;
        }
        else if ([self isMarkTakenAt:[marks takenAtOfKey:key] countingAtMs:cameMs]) {
            outcome = kOCTPushRowPutMarked;
        }
    }
    else if ([self isMarkTakenAt:[marks takenAtOfKey:key] countingAtMs:cameMs]) {
        outcome = kOCTPushRowPutMarked;
    }
    else {
        // A text that came over Tox said it: its mark is used up, so that the next preview that says the same is a row
        // again.
        NSString *wordKey = [self keyOfSender:senderKey said:said];
        if ([self isMarkTakenAt:[marks takenAtOfKey:wordKey] countingAtMs:cameMs]) {
            [marks forgetKey:wordKey];
            outcome = kOCTPushRowPutCame;
        }
    }
    [marks setTakenAt:cameMs forKey:key];
    return outcome ?: kOCTPushRowPutRow;
}

+ (OCTPushRowTake *)takeByTextWithHash:(NSString *)hashHex
                                  text:(NSString *)text
                                 shown:(NSString *)shown
                                 among:(NSArray<OCTPushRowCandidate *> *)rows
{
    NSArray<OCTPushRowCandidate *> *waiting =
        [rows sortedArrayWithOptions:NSSortStable usingComparator:^NSComparisonResult(OCTPushRowCandidate *a,
                                                                                      OCTPushRowCandidate *b) {
        if (a.timeMs != b.timeMs) {
            return a.timeMs < b.timeMs ? NSOrderedAscending : NSOrderedDescending;
        }
        if (a.arrivalMs != b.arrivalMs) {
            return a.arrivalMs < b.arrivalMs ? NSOrderedAscending : NSOrderedDescending;
        }
        return NSOrderedSame;
    }];
    if (hashHex.length > 0) {
        for (OCTPushRowCandidate *row in waiting) {
            if (row.hashHex.length > 0 && [row.hashHex caseInsensitiveCompare:hashHex] == NSOrderedSame) {
                return [[OCTPushRowTake alloc] initWithRow:row how:kOCTPushRowTakenByHash];
            }
        }
    }
    for (OCTPushRowCandidate *row in waiting) {
        if ([self isRowWithBody:row.text cut:row.cut takenByText:text shown:shown]) {
            return [[OCTPushRowTake alloc] initWithRow:row how:kOCTPushRowTakenByWords];
        }
    }
    return nil;
}

+ (NSArray<NSString *> *)keysOfTextWithHash:(NSString *)hashHex
                                       text:(NSString *)text
                                      shown:(NSString *)shown
                                  senderKey:(NSString *)senderKey
{
    NSMutableOrderedSet<NSString *> *keys = [NSMutableOrderedSet orderedSet];
    if (hashHex.length > 0) {
        [keys addObject:[self keyOfHash:hashHex]];
    }
    NSMutableArray<NSString *> *forms = [NSMutableArray arrayWithCapacity:2];
    if (shown != nil) {
        [forms addObject:shown];
    }
    if (text != nil) {
        [forms addObject:text];
    }
    for (NSString *form in forms) {
        NSString *words = [self wordsOfText:form];
        if (words.length > 0) {
            [keys addObject:[self keyOfSender:senderKey said:words]];
        }
    }
    return keys.array;
}

+ (BOOL)isOrphanRowTimeMs:(int64_t)rowTimeMs
               textTimeMs:(int64_t)textTimeMs
            textArrivalMs:(int64_t)textArrivalMs
                    nowMs:(int64_t)nowMs
{
    return textTimeMs > rowTimeMs && textArrivalMs + kOCTPushRowOrphanMs <= nowMs;
}

@end
