// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupWholeReceiver.h"
#import "OCTGroupWholeMap.h"
#import "OCTNgcHistSig.h"
#import "OCTNgcHskStore.h"

const NSUInteger kOCTGroupWholeReceiverMapsPerMember = 8;
const NSUInteger kOCTGroupWholeReceiverMapsPerGroup = 64;
const int64_t kOCTGroupWholeReceiverMapWaitMs = 60000;

/// "[KQ|t|": the block of a topic opens so (docs/DESIGN-group-topics.md 12.2, rule 1).
static const char kBlockHead[] = "[KQ|t|";
static const NSUInteger kBlockHeadLength = 6;
/// The topic id of a block: 16 of 0123456789abcdef (rule 4).
static const NSUInteger kTopicIdDigits = 16;

/**
 * The bytes of the block of a topic `words` open with (docs/DESIGN-group-topics.md 12.2, rule 4), its line feed with
 * it: "[KQ|t|", 16 of 0123456789abcdef not all 0, then "]"; 0 for none. A block is ASCII alone, so its bytes are its
 * characters, as Android's GroupWholeReceiver.blockBytes reads them with ForumTopicRules.readBlock.
 */
static NSUInteger OCTGroupWholeBlockBytes(NSData *words)
{
    const uint8_t *bytes = words.bytes;
    const NSUInteger close = kBlockHeadLength + kTopicIdDigits;
    if (words.length <= close || memcmp(bytes, kBlockHead, kBlockHeadLength) != 0) {
        return 0;
    }
    BOOL zero = YES;
    for (NSUInteger i = kBlockHeadLength; i < close; i++) {
        const uint8_t c = bytes[i];
        if (! ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
            return 0;
        }
        zero = zero && c == '0';
    }
    if (zero || bytes[close] != ']') {
        return 0;
    }
    return (close + 1 < words.length && bytes[close + 1] == '\n') ? close + 2 : close + 1;
}

/**
 * The words of a whole, every character as its UTF-8 came; nil for bytes that are no UTF-8. CoreFoundation's UTF-8
 * drops EF BB BF that opens the bytes it reads, as a mark of their order, whatever it is asked; one ASCII byte before
 * them keeps the U+FEFF they open with a character of the words, as Android's UTF-8 keeps it.
 */
static NSString *_Nullable OCTGroupWholeWords(NSData *utf8)
{
    NSMutableData *bytes = [NSMutableData dataWithBytes:"." length:1];
    [bytes appendData:utf8];
    NSString *words = [[NSString alloc] initWithData:bytes encoding:NSUTF8StringEncoding];
    return [words substringFromIndex:1];
}

@interface OCTGroupWholeNotice ()

- (instancetype)initWithAt:(int64_t)at
                      rows:(NSArray<NSString *> *)rows
                     words:(nullable NSString *)words
                       map:(nullable NSData *)map NS_DESIGNATED_INITIALIZER;

@end

@implementation OCTGroupWholeNotice

- (instancetype)initWithAt:(int64_t)at
                      rows:(NSArray<NSString *> *)rows
                     words:(nullable NSString *)words
                       map:(nullable NSData *)map
{
    self = [super init];
    if (self) {
        _at = at;
        _rows = [rows copy];
        _words = [words copy];
        _map = [map copy];
    }
    return self;
}

@end

/// A text a map took: its row, the block of a topic it opens with and its part, its UTF-8 without the block.
@interface OCTGroupWholeTaken : NSObject

@property (nonatomic, copy, readonly) NSString *row;
@property (nonatomic, copy, readonly) NSData *block;
@property (nonatomic, copy, readonly) NSData *part;

- (instancetype)initWithRow:(NSString *)row words:(NSData *)words;

@end

@implementation OCTGroupWholeTaken

- (instancetype)initWithRow:(NSString *)row words:(NSData *)words
{
    self = [super init];
    if (self) {
        const NSUInteger block = OCTGroupWholeBlockBytes(words);
        _row = [row copy];
        _block = [words subdataWithRange:NSMakeRange(0, block)];
        _part = [words subdataWithRange:NSMakeRange(block, words.length - block)];
    }
    return self;
}

@end

/// A map that waits: its author, when it came, what it says, its bytes as they came, the texts it took.
@interface OCTGroupWholeWaiting : NSObject

@property (nonatomic, copy, readonly) NSString *member;
@property (nonatomic, assign, readonly) int64_t at;
@property (nonatomic, strong, readonly) OCTGroupWholeMapRead *read;
@property (nonatomic, copy, readonly) NSData *packet;
@property (nonatomic, strong, readonly) NSMutableArray<OCTGroupWholeTaken *> *taken;

- (instancetype)initWithMember:(NSString *)member
                            at:(int64_t)at
                          read:(OCTGroupWholeMapRead *)read
                        packet:(NSData *)packet;

@end

@implementation OCTGroupWholeWaiting

- (instancetype)initWithMember:(NSString *)member
                            at:(int64_t)at
                          read:(OCTGroupWholeMapRead *)read
                        packet:(NSData *)packet
{
    self = [super init];
    if (self) {
        _member = [member copy];
        _at = at;
        _read = read;
        _packet = [packet copy];
        _taken = [NSMutableArray new];
    }
    return self;
}

@end

@interface OCTGroupWholeReceiver ()

/// The group's chat id, for the signature of a map; nil when the app gave no hex, and then no signature verifies.
@property (nonatomic, copy, readonly, nullable) NSData *groupId;
@property (nonatomic, copy, readonly) OCTGroupWholeSigningKeyBlock signingKey;
/// The maps that wait, in the order they came.
@property (nonatomic, strong, readonly) NSMutableArray<OCTGroupWholeWaiting *> *waiting;

@end

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the receiver of a group, as Android's GroupWholeReceiver.
@implementation OCTGroupWholeReceiver

- (instancetype)initWithGroupId:(NSString *)groupId signingKey:(OCTGroupWholeSigningKeyBlock)signingKey
{
    self = [super init];
    if (self) {
        _groupId = [OCTNgcHskStore dataFromHex:groupId];
        _signingKey = [signingKey copy];
        _waiting = [NSMutableArray new];
    }
    return self;
}

- (NSArray<OCTGroupWholeNotice *> *)map:(nullable NSData *)data fromMember:(nullable NSString *)member at:(int64_t)at
{
    @synchronized(self) {
        NSMutableArray<OCTGroupWholeNotice *> *out = [NSMutableArray new];
        [self expire:at into:out];
        OCTGroupWholeMapRead *read = data != nil ? [OCTGroupWholeMap readPacket:data] : nil;
        if (read == nil || member == nil || ! [self admits:read member:member]) {
            return out;
        }
        NSString *author = member.uppercaseString;
        NSArray<OCTGroupWholeWaiting *> *theirs = [self theirs:author];
        if (theirs.count >= kOCTGroupWholeReceiverMapsPerMember) {
            [self end:theirs.firstObject at:at into:out];
        }
        if (self.waiting.count >= kOCTGroupWholeReceiverMapsPerGroup) {
            [self end:self.waiting.firstObject at:at into:out];
        }
        [self.waiting addObject:[[OCTGroupWholeWaiting alloc] initWithMember:author at:at read:read packet:data]];
        return out;
    }
}

- (NSArray<OCTGroupWholeNotice *> *)text:(NSData *)words
                                     row:(NSString *)row
                              fromMember:(nullable NSString *)member
                                      at:(int64_t)at
{
    @synchronized(self) {
        NSMutableArray<OCTGroupWholeNotice *> *out = [NSMutableArray new];
        [self expire:at into:out];
        OCTGroupWholeTaken *text = [[OCTGroupWholeTaken alloc] initWithRow:row ?: @"" words:words ?: [NSData data]];
        for (OCTGroupWholeWaiting *waits in [self triedBy:member]) {
            const NSUInteger k = waits.taken.count;
            if ([self waits:waits takes:text]) {
                [waits.taken addObject:text];
                if (k + 1 == waits.read.lengths.count) {
                    [self.waiting removeObjectIdenticalTo:waits];
                    [self finish:waits at:at into:out];
                }
                return out;
            }
            if (k > 0) {
                [self end:waits at:at into:out];
            }
        }
        [out addObject:[[OCTGroupWholeNotice alloc] initWithAt:at rows:@[text.row] words:nil map:nil]];
        return out;
    }
}

- (NSArray<OCTGroupWholeNotice *> *)tick:(int64_t)now
{
    @synchronized(self) {
        NSMutableArray<OCTGroupWholeNotice *> *out = [NSMutableArray new];
        [self expire:now into:out];
        return out;
    }
}

- (NSArray<OCTGroupWholeNotice *> *)ends:(int64_t)now
{
    @synchronized(self) {
        NSMutableArray<OCTGroupWholeNotice *> *out = [NSMutableArray new];
        for (OCTGroupWholeWaiting *waits in [self.waiting copy]) {
            [self end:waits at:now into:out];
        }
        return out;
    }
}

- (int64_t)firstEnd
{
    @synchronized(self) {
        int64_t first = -1;
        for (OCTGroupWholeWaiting *waits in self.waiting) {
            const int64_t end = waits.at + kOCTGroupWholeReceiverMapWaitMs;
            if (first < 0 || end < first) {
                first = end;
            }
        }
        return first;
    }
}

- (BOOL)takes:(NSData *)words fromMember:(nullable NSString *)member at:(int64_t)at
{
    @synchronized(self) {
        // As text: tries it, a map past its 60 s by `at` left out: the maps that do not take it would end, which
        // changes none of the others.
        OCTGroupWholeTaken *text = [[OCTGroupWholeTaken alloc] initWithRow:@"" words:words ?: [NSData data]];
        for (OCTGroupWholeWaiting *waits in [self triedBy:member]) {
            if (waits.at + kOCTGroupWholeReceiverMapWaitMs > at && [self waits:waits takes:text]) {
                return YES;
            }
        }
        return NO;
    }
}

+ (nullable NSString *)wordsOfTexts:(NSArray<NSData *> *)texts
{
    NSMutableData *whole = nil;
    NSData *block = nil;
    for (NSData *words in texts) {
        OCTGroupWholeTaken *text = [[OCTGroupWholeTaken alloc] initWithRow:@"" words:words];
        if (whole == nil) {
            block = text.block;
            whole = [NSMutableData dataWithData:block];
        }
        else if (! [text.block isEqualToData:block]) {
            return nil;
        }
        [whole appendData:text.part];
    }
    return whole != nil ? OCTGroupWholeWords(whole) : nil;
}

+ (NSUInteger)blockBytesOfText:(NSData *)words
{
    return OCTGroupWholeBlockBytes(words);
}

#pragma mark - Private

/// The maps of `member` a text of theirs is tried against: the one that took a part, then those that took none, in
/// the order they came (7.4 rule 2).
- (NSArray<OCTGroupWholeWaiting *> *)triedBy:(nullable NSString *)member
{
    NSArray<OCTGroupWholeWaiting *> *theirs = member != nil ? [self theirs:member.uppercaseString] : @[];
    NSMutableArray<OCTGroupWholeWaiting *> *tried = [NSMutableArray arrayWithCapacity:theirs.count];
    for (OCTGroupWholeWaiting *waits in theirs) {
        if (waits.taken.count > 0) {
            [tried addObject:waits];
        }
    }
    for (OCTGroupWholeWaiting *waits in theirs) {
        if (waits.taken.count == 0) {
            [tried addObject:waits];
        }
    }
    return tried;
}

/// Whether `text` is the next part of the map: that part's length, the block of a topic not counted, and after the
/// first part the block the first opened with, or none as it did.
- (BOOL)waits:(OCTGroupWholeWaiting *)waits takes:(OCTGroupWholeTaken *)text
{
    const NSUInteger k = waits.taken.count;
    return k < waits.read.lengths.count
        && text.part.length == waits.read.lengths[k].unsignedIntegerValue
        && (k == 0 || [text.block isEqualToData:waits.taken.firstObject.block]);
}

/// Rule 2 of 7.3 for a map of `member`, by the key the app knows for them (OCTGroupWholeMap admits:).
- (BOOL)admits:(OCTGroupWholeMapRead *)read member:(NSString *)member
{
    NSData *signingKey = self.signingKey ? self.signingKey(member) : nil;
    return [OCTGroupWholeMap admits:read
                            groupId:self.groupId
                          authorKey:[OCTNgcHskStore dataFromHex:member]
                         signingKey:signingKey];
}

/// The maps past their 60 s by `now` end, in the order they came, each at its 60th second.
- (void)expire:(int64_t)now into:(NSMutableArray<OCTGroupWholeNotice *> *)out
{
    for (OCTGroupWholeWaiting *waits in [self.waiting copy]) {
        if (waits.at + kOCTGroupWholeReceiverMapWaitMs <= now) {
            [self end:waits at:waits.at + kOCTGroupWholeReceiverMapWaitMs into:out];
        }
    }
}

/// The maps of `author` that wait, in the order they came.
- (NSArray<OCTGroupWholeWaiting *> *)theirs:(NSString *)author
{
    NSMutableArray<OCTGroupWholeWaiting *> *theirs = [NSMutableArray new];
    for (OCTGroupWholeWaiting *waits in self.waiting) {
        if ([waits.member isEqualToString:author]) {
            [theirs addObject:waits];
        }
    }
    return theirs;
}

/// A map that ends: the texts it took are messages of their own, each notified at `at`.
- (void)end:(OCTGroupWholeWaiting *)waits at:(int64_t)at into:(NSMutableArray<OCTGroupWholeNotice *> *)out
{
    [self.waiting removeObjectIdenticalTo:waits];
    for (OCTGroupWholeTaken *text in waits.taken) {
        [out addObject:[[OCTGroupWholeNotice alloc] initWithAt:at rows:@[text.row] words:nil map:nil]];
    }
}

/// A map with all its parts: a whole when their hash is the map's and they are UTF-8, its texts messages of their own
/// otherwise.
- (void)finish:(OCTGroupWholeWaiting *)waits at:(int64_t)at into:(NSMutableArray<OCTGroupWholeNotice *> *)out
{
    NSMutableData *parts = [NSMutableData new];
    NSMutableArray<NSString *> *rows = [NSMutableArray arrayWithCapacity:waits.taken.count];
    for (OCTGroupWholeTaken *text in waits.taken) {
        [parts appendData:text.part];
        [rows addObject:text.row];
    }
    NSString *words = nil;
    if ([OCTNgcHistSigSha256(parts) isEqualToData:waits.read.sha]) {
        NSMutableData *whole = [NSMutableData dataWithData:waits.taken.firstObject.block];
        [whole appendData:parts];
        words = OCTGroupWholeWords(whole);
    }
    if (words == nil) {
        for (NSString *row in rows) {
            [out addObject:[[OCTGroupWholeNotice alloc] initWithAt:at rows:@[row] words:nil map:nil]];
        }
        return;
    }
    [out addObject:[[OCTGroupWholeNotice alloc] initWithAt:at rows:rows words:words map:waits.packet]];
}

@end
