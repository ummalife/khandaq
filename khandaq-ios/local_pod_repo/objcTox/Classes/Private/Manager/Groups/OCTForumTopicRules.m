// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopicRules.h"

NSString *const kOCTForumTopicBlockPrefix = @"[KQ|t|";
NSString *const kOCTForumTopicEventPrefix = @"[KQ|tc|";
const NSUInteger kOCTForumTopicIdDigits = 16;
const NSUInteger kOCTForumTopicTitleMaxBytes = 128;
const NSUInteger kOCTForumTopicIconMaxBytes = 64;
const NSUInteger kOCTForumTopicAtMaxDigits = 20;

NSString *const kOCTForumTopicOpNew = @"new";
NSString *const kOCTForumTopicOpEdit = @"edit";
NSString *const kOCTForumTopicOpClose = @"close";
NSString *const kOCTForumTopicOpOpen = @"open";

NSString *const kOCTForumTopicNone = @"none";
NSString *const kOCTForumTopicGeneral = @"general";

static NSString *const kOCTFTZeroId = @"0000000000000000";
/// What an event's name loses for an older client (MessageReplyHelper.footer): the end of a quote.
static NSString *const kOCTFTFooter = @"[KQ/end]";
static const NSUInteger kOCTFTFileIdBytes = 32;
/// The topic tag of a file alone (rule 12): "KQT" and version 1.
static const uint8_t kOCTFTTopicTag[4] = {0x4B, 0x51, 0x54, 0x01};
/// The tags of today that a file id may be (ForwardLine, MediaAlbum, VideoMessage), version 1 each.
static const uint8_t kOCTFTForwardMagic[3] = {0x4B, 0x51, 0x46};
static const uint8_t kOCTFTAlbumMagic[3] = {0x4B, 0x51, 0x41};
static const uint8_t kOCTFTCircleMagic[3] = {0x4B, 0x51, 0x56};
static const uint8_t kOCTFTTagVersion = 1;
/// Rule 13: the bit of the flags that says a tag carries a topic, the flags' byte, and where the id stands.
static const uint8_t kOCTFTAlbumTopicBit = 0x04;
static const NSUInteger kOCTFTAlbumFlagsAt = 15;
static const NSUInteger kOCTFTAlbumTopicAt = 16;
static const uint8_t kOCTFTForwardTopicBit = 0x01;
static const NSUInteger kOCTFTForwardFlagsAt = 13;
static const NSUInteger kOCTFTForwardTopicAt = 14;
static const uint8_t kOCTFTCircleTopicBit = 0x02;
static const NSUInteger kOCTFTCircleFlagsAt = 10;
static const NSUInteger kOCTFTCircleTopicAt = 20;
static const NSUInteger kOCTFTTopicIdBytes = 8;

/// `text` starts with `prefix`, unit by unit, as Java's startsWith compares.
static BOOL OCTFTStartsWith(NSString *text, NSString *prefix)
{
    return text.length >= prefix.length && [[text substringToIndex:prefix.length] isEqualToString:prefix];
}

static BOOL OCTFTIsIdDigit(UTF32Char c)
{
    return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
}

/// Unicode category Cc: U+0000 to U+001F and U+007F to U+009F.
static BOOL OCTFTIsControl(UTF32Char c)
{
    return c < 0x20 || (c >= 0x7F && c <= 0x9F);
}

/// The code point of `text` at `at`, a pair of surrogates as one; a lone surrogate as itself. `units` takes its length.
static UTF32Char OCTFTCodePointAt(NSString *text, NSUInteger at, NSUInteger *units)
{
    const unichar high = [text characterAtIndex:at];
    if (CFStringIsSurrogateHighCharacter(high) && at + 1 < text.length) {
        const unichar low = [text characterAtIndex:at + 1];
        if (CFStringIsSurrogateLowCharacter(low)) {
            *units = 2;
            return CFStringGetLongCharacterForSurrogatePair(high, low);
        }
    }
    *units = 1;
    return high;
}

/// The text of `raw`, which validUtf8: took, every code point as it is: the decoding of NSString drops a U+FEFF that
/// opens the bytes, which a title keeps, as the reference reads it (bytes.decode("utf-8")).
static NSString *OCTFTStringOfValidUtf8(NSData *raw)
{
    const uint8_t *b = raw.bytes;
    const NSUInteger length = raw.length;
    // A code point takes no more units of UTF-16 than bytes of UTF-8.
    NSMutableData *buffer = [NSMutableData dataWithLength:MAX(length, (NSUInteger)1) * sizeof(unichar)];
    unichar *units = buffer.mutableBytes;
    NSUInteger count = 0;
    NSUInteger i = 0;
    while (i < length) {
        const uint8_t b0 = b[i];
        NSUInteger more = 0;
        UTF32Char c = b0;
        if (b0 >= 0xF0) {
            more = 3;
            c = b0 & 0x07;
        }
        else if (b0 >= 0xE0) {
            more = 2;
            c = b0 & 0x0F;
        }
        else if (b0 >= 0xC0) {
            more = 1;
            c = b0 & 0x1F;
        }
        if (i + more >= length) {
            return nil;
        }
        for (NSUInteger k = 1; k <= more; k++) {
            c = (c << 6) | (b[i + k] & 0x3F);
        }
        i += more + 1;
        if (c >= 0x10000) {
            c -= 0x10000;
            units[count++] = (unichar)(0xD800 + (c >> 10));
            units[count++] = (unichar)(0xDC00 + (c & 0x3FF));
        }
        else {
            units[count++] = (unichar)c;
        }
    }
    return [[NSString alloc] initWithCharacters:units length:count];
}

/// `text` with the ASCII letters A to Z in small letters, every other unit as it is.
static NSString *OCTFTAsciiLower(NSString *text)
{
    const NSUInteger length = text.length;
    if (length == 0) {
        return @"";
    }
    NSMutableData *buffer = [NSMutableData dataWithLength:length * sizeof(unichar)];
    unichar *units = buffer.mutableBytes;
    [text getCharacters:units range:NSMakeRange(0, length)];
    for (NSUInteger i = 0; i < length; i++) {
        if (units[i] >= 'A' && units[i] <= 'Z') {
            units[i] = (unichar)(units[i] + ('a' - 'A'));
        }
    }
    return [[NSString alloc] initWithCharacters:units length:length];
}

/// The bytes of a hex text of either case and of an even length; nil for any other.
static NSData *OCTFTBytesOfHex(NSString *hex)
{
    if (hex == nil || hex.length % 2 != 0) {
        return nil;
    }
    NSMutableData *out = [NSMutableData dataWithLength:hex.length / 2];
    uint8_t *bytes = out.mutableBytes;
    for (NSUInteger i = 0; i < out.length; i++) {
        int digits[2];
        for (NSUInteger k = 0; k < 2; k++) {
            const unichar c = [hex characterAtIndex:2 * i + k];
            if (c >= '0' && c <= '9') {
                digits[k] = c - '0';
            }
            else if (c >= 'a' && c <= 'f') {
                digits[k] = c - 'a' + 10;
            }
            else if (c >= 'A' && c <= 'F') {
                digits[k] = c - 'A' + 10;
            }
            else {
                return nil;
            }
        }
        bytes[i] = (uint8_t)((digits[0] << 4) | digits[1]);
    }
    return out;
}

static BOOL OCTFTAllZero(const uint8_t *bytes, NSUInteger from, NSUInteger to)
{
    for (NSUInteger i = from; i < to; i++) {
        if (bytes[i] != 0) {
            return NO;
        }
    }
    return YES;
}

static BOOL OCTFTStartsWithMagic(const uint8_t *bytes, const uint8_t magic[3])
{
    return bytes[0] == magic[0] && bytes[1] == magic[1] && bytes[2] == magic[2];
}

/// What a file id of 32 bytes is as the tags of today read it (Android's ForwardLine.read, which reads an album, a
/// forward and a circle as their documents do): "forward", "album", "circle", or nil for none of them.
static NSString *OCTFTKindOfTag(const uint8_t *tag)
{
    if (tag[3] != kOCTFTTagVersion) {
        return nil;
    }
    if (OCTFTStartsWithMagic(tag, kOCTFTForwardMagic)) {
        const uint8_t index = tag[12];
        if (OCTFTAllZero(tag, 4, 12) || (index != 0x00 && index != 0xFF)) {
            return nil;
        }
        return @"forward";
    }
    if (OCTFTStartsWithMagic(tag, kOCTFTAlbumMagic)) {
        const uint8_t index = tag[12];
        const uint8_t count = tag[13];
        const uint8_t videos = tag[14];
        if (OCTFTAllZero(tag, 4, 12) || count < 2 || count > 20 || videos > count || ! (index < count || index == 0xFF)) {
            return nil;
        }
        return @"album";
    }
    if (OCTFTStartsWithMagic(tag, kOCTFTCircleMagic)) {
        const uint32_t duration = ((uint32_t)tag[4] << 24) | ((uint32_t)tag[5] << 16) | ((uint32_t)tag[6] << 8) | tag[7];
        const uint32_t side = ((uint32_t)tag[8] << 8) | tag[9];
        if (duration < 1000 || duration > 60000 || side < 1 || side > 2160) {
            return nil;
        }
        return @"circle";
    }
    return nil;
}

/// `at`: 1 to 20 ASCII digits, the first not 0, below 2^64; NO for any other.
static BOOL OCTFTReadAt(NSString *text, uint64_t *at)
{
    const NSUInteger length = text.length;
    if (length < 1 || length > kOCTForumTopicAtMaxDigits || [text characterAtIndex:0] == '0') {
        return NO;
    }
    uint64_t value = 0;
    for (NSUInteger i = 0; i < length; i++) {
        const unichar c = [text characterAtIndex:i];
        if (c < '0' || c > '9') {
            return NO;
        }
        const uint64_t digit = (uint64_t)(c - '0');
        if (value > (UINT64_MAX - digit) / 10) {
            return NO;
        }
        value = value * 10 + digit;
    }
    *at = value;
    return YES;
}

static BOOL OCTFTIsOp(NSString *op)
{
    return [op isEqualToString:kOCTForumTopicOpNew] || [op isEqualToString:kOCTForumTopicOpEdit]
           || [op isEqualToString:kOCTForumTopicOpClose] || [op isEqualToString:kOCTForumTopicOpOpen];
}

@implementation OCTForumTopicBlock

- (instancetype)initWithTopic:(NSString *)topic reason:(NSString *)reason rest:(NSString *)rest
{
    self = [super init];
    if (self) {
        _topic = [topic copy];
        _reason = [reason copy];
        _rest = [rest copy];
    }
    return self;
}

@end

@implementation OCTForumTopicEvent

- (instancetype)initWithTopic:(NSString *)topic op:(NSString *)op at:(uint64_t)at icon:(NSString *)icon title:(NSString *)title
{
    self = [super init];
    if (self) {
        _topic = [topic copy];
        _op = [op copy];
        _at = at;
        _icon = [icon copy];
        _title = [title copy];
    }
    return self;
}

@end

@implementation OCTForumTopicEventRead

- (instancetype)initWithEvent:(OCTForumTopicEvent *)event reason:(NSString *)reason
{
    self = [super init];
    if (self) {
        _event = event;
        _reason = [reason copy];
    }
    return self;
}

@end

@implementation OCTForumTopicMessage
@end

@implementation OCTForumTopicRules

#pragma mark - The block (12.2)

+ (OCTForumTopicBlock *)readBlock:(NSString *)text
{
    NSString *whole = text ?: @"";
    if (! OCTFTStartsWith(whole, kOCTForumTopicBlockPrefix)) {
        return [[OCTForumTopicBlock alloc] initWithTopic:nil reason:@"prefix" rest:whole];
    }
    // By code points, as the reference counts them: 16 after the prefix, and "]" the next one.
    const NSUInteger length = whole.length;
    const NSUInteger start = kOCTForumTopicBlockPrefix.length;
    NSUInteger at = start;
    NSUInteger digits = 0;
    BOOL hex = YES;
    while (digits < kOCTForumTopicIdDigits && at < length) {
        NSUInteger units = 1;
        const UTF32Char c = OCTFTCodePointAt(whole, at, &units);
        hex = hex && OCTFTIsIdDigit(c);
        at += units;
        digits++;
    }
    if (digits < kOCTForumTopicIdDigits || at >= length || [whole characterAtIndex:at] != ']') {
        return [[OCTForumTopicBlock alloc] initWithTopic:nil reason:@"length" rest:whole];
    }
    if (! hex) {
        return [[OCTForumTopicBlock alloc] initWithTopic:nil reason:@"hex" rest:whole];
    }
    NSString *topic = [whole substringWithRange:NSMakeRange(start, at - start)];
    if ([topic isEqualToString:kOCTFTZeroId]) {
        return [[OCTForumTopicBlock alloc] initWithTopic:nil reason:@"zero" rest:whole];
    }
    NSUInteger rest = at + 1;
    if (rest < length && [whole characterAtIndex:rest] == '\n') {
        rest++;
    }
    return [[OCTForumTopicBlock alloc] initWithTopic:topic reason:nil rest:[whole substringFromIndex:rest]];
}

+ (NSString *)withoutBlock:(NSString *)text
{
    if (text == nil) {
        return nil;
    }
    OCTForumTopicBlock *block = [self readBlock:text];
    return block.topic == nil ? text : block.rest;
}

+ (NSString *)writeBlockOfTopic:(NSString *)topic text:(NSString *)text
{
    if (! [self isTopicId:topic]) {
        return nil;
    }
    return [NSString stringWithFormat:@"%@%@]\n%@", kOCTForumTopicBlockPrefix, topic, text];
}

+ (BOOL)isTopicId:(NSString *)identifier
{
    if (identifier.length != kOCTForumTopicIdDigits || [identifier isEqualToString:kOCTFTZeroId]) {
        return NO;
    }
    for (NSUInteger i = 0; i < identifier.length; i++) {
        if (! OCTFTIsIdDigit([identifier characterAtIndex:i])) {
            return NO;
        }
    }
    return YES;
}

+ (BOOL)findsOutsideBlock:(NSString *)text needle:(NSString *)needle
{
    OCTForumTopicBlock *block = [self readBlock:text];
    if (block.topic == nil || needle.length == 0) {
        return YES;
    }
    return [OCTFTAsciiLower(block.rest) rangeOfString:OCTFTAsciiLower(needle) options:NSLiteralSearch].location != NSNotFound;
}

#pragma mark - The event (12.3)

+ (OCTForumTopicEventRead *)readEvent:(NSString *)text
{
    if (text == nil || ! OCTFTStartsWith(text, kOCTForumTopicEventPrefix)) {
        return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"prefix"];
    }
    const NSRange end = [text rangeOfString:@"]" options:NSLiteralSearch];
    if (end.location == NSNotFound) {
        return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"end"];
    }
    const NSUInteger from = @"[KQ|".length;
    NSArray<NSString *> *fields = [[text substringWithRange:NSMakeRange(from, end.location - from)]
                                   componentsSeparatedByString:@"|"];
    if (fields.count != 6) {
        return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"fields"];
    }
    NSString *topic = fields[1];
    NSString *op = fields[2];
    NSString *icon = fields[4];
    NSString *title64 = fields[5];
    if (! [self isTopicId:topic]) {
        return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"id"];
    }
    if (! OCTFTIsOp(op)) {
        return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"op"];
    }
    uint64_t at = 0;
    if (! OCTFTReadAt(fields[3], &at)) {
        return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"at"];
    }
    if ([self opNames:op]) {
        if (! [self iconOk:icon]) {
            return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"icon"];
        }
        NSData *raw = [self dataOfBase64url:title64];
        NSString *title = raw == nil ? nil : [self titleOfBytes:raw];
        if (title == nil) {
            return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"title"];
        }
        OCTForumTopicEvent *event = [[OCTForumTopicEvent alloc] initWithTopic:topic op:op at:at icon:icon title:title];
        return [[OCTForumTopicEventRead alloc] initWithEvent:event reason:nil];
    }
    if (icon.length > 0) {
        return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"icon"];
    }
    if (title64.length > 0) {
        return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"title"];
    }
    OCTForumTopicEvent *event = [[OCTForumTopicEvent alloc] initWithTopic:topic op:op at:at icon:@"" title:nil];
    return [[OCTForumTopicEventRead alloc] initWithEvent:event reason:nil];
}

+ (NSString *)writeEventOfTopic:(NSString *)topic
                             op:(NSString *)op
                             at:(uint64_t)at
                           icon:(NSString *)icon
                          title:(NSString *)title
                       sentence:(NSString *)sentenceTemplate
                        unnamed:(NSString *)unnamed
                      heldTitle:(NSString *)heldTitle
{
    if (! [self isTopicId:topic] || ! OCTFTIsOp(op)) {
        return nil;
    }
    const BOOL naming = [self opNames:op];
    NSData *titleBytes = [title dataUsingEncoding:NSUTF8StringEncoding];
    if (naming && (titleBytes == nil || ! [self iconOk:icon] || [self titleOfBytes:titleBytes] == nil)) {
        return nil;
    }
    NSString *event = [NSString stringWithFormat:@"%@%@|%@|%llu|%@|%@]", kOCTForumTopicEventPrefix, topic, op,
                       (unsigned long long)at, naming ? icon : @"", naming ? [self base64url:titleBytes] : @""];
    return [NSString stringWithFormat:@"%@\n%@", event,
            [self sentence:sentenceTemplate title:(naming ? title : heldTitle) unnamed:unnamed]];
}

+ (NSString *)sentence:(NSString *)sentenceTemplate title:(NSString *)title unnamed:(NSString *)unnamed
{
    NSString *name = title ?: unnamed;
    while ([name rangeOfString:kOCTFTFooter options:NSLiteralSearch].location != NSNotFound) {
        name = [name stringByReplacingOccurrencesOfString:kOCTFTFooter
                                               withString:@""
                                                  options:NSLiteralSearch
                                                    range:NSMakeRange(0, name.length)];
    }
    return [sentenceTemplate stringByReplacingOccurrencesOfString:@"%1"
                                                       withString:name
                                                          options:NSLiteralSearch
                                                            range:NSMakeRange(0, sentenceTemplate.length)];
}

+ (BOOL)opNames:(NSString *)op
{
    return [op isEqualToString:kOCTForumTopicOpNew] || [op isEqualToString:kOCTForumTopicOpEdit];
}

+ (BOOL)iconOk:(NSString *)icon
{
    if (icon.length == 0) {
        return YES;
    }
    if ([icon lengthOfBytesUsingEncoding:NSUTF8StringEncoding] > kOCTForumTopicIconMaxBytes) {
        return NO;
    }
    BOOL wide = NO;
    for (NSUInteger i = 0; i < icon.length;) {
        NSUInteger units = 1;
        const UTF32Char c = OCTFTCodePointAt(icon, i, &units);
        i += units;
        if (OCTFTIsControl(c) || c == 0xFFFD || (c >= 0xD800 && c <= 0xDFFF)) {
            return NO;
        }
        if (c >= 0x80) {
            wide = YES;
        }
        else if (c != '#' && c != '*' && ! (c >= '0' && c <= '9')) {
            // Below U+0080 a keycap alone: # * 0 to 9.
            return NO;
        }
    }
    return wide;
}

+ (NSString *)titleOfBytes:(NSData *)raw
{
    if (raw.length < 1 || raw.length > kOCTForumTopicTitleMaxBytes || ! [self validUtf8:raw]) {
        return nil;
    }
    NSString *title = OCTFTStringOfValidUtf8(raw);
    if (title == nil) {
        return nil;
    }
    for (NSUInteger i = 0; i < title.length;) {
        NSUInteger units = 1;
        const UTF32Char c = OCTFTCodePointAt(title, i, &units);
        i += units;
        if (OCTFTIsControl(c)) {
            return nil;
        }
    }
    return title;
}

+ (BOOL)validUtf8:(NSData *)bytes
{
    const uint8_t *b = bytes.bytes;
    const NSUInteger length = bytes.length;
    NSUInteger i = 0;
    while (i < length) {
        const uint8_t b0 = b[i];
        if (b0 < 0x80) {
            i++;
            continue;
        }
        NSUInteger more;
        uint8_t low = 0x80;
        uint8_t high = 0xBF;
        if (b0 >= 0xC2 && b0 <= 0xDF) {
            more = 1;
        }
        else if (b0 == 0xE0) {
            more = 2;
            low = 0xA0;
        }
        else if ((b0 >= 0xE1 && b0 <= 0xEC) || b0 == 0xEE || b0 == 0xEF) {
            more = 2;
        }
        else if (b0 == 0xED) {
            more = 2;
            high = 0x9F;
        }
        else if (b0 == 0xF0) {
            more = 3;
            low = 0x90;
        }
        else if (b0 >= 0xF1 && b0 <= 0xF3) {
            more = 3;
        }
        else if (b0 == 0xF4) {
            more = 3;
            high = 0x8F;
        }
        else {
            return NO;
        }
        if (i + more >= length) {
            return NO;
        }
        for (NSUInteger k = 1; k <= more; k++) {
            const uint8_t bk = b[i + k];
            const uint8_t lo = k == 1 ? low : 0x80;
            const uint8_t hi = k == 1 ? high : 0xBF;
            if (bk < lo || bk > hi) {
                return NO;
            }
        }
        i += more + 1;
    }
    return YES;
}

+ (NSString *)textOfUtf8:(NSData *)raw
{
    return [self validUtf8:raw] ? OCTFTStringOfValidUtf8(raw) : nil;
}

+ (NSString *)base64url:(NSData *)raw
{
    NSString *standard = [raw base64EncodedStringWithOptions:0];
    NSMutableString *out = [NSMutableString stringWithCapacity:standard.length];
    for (NSUInteger i = 0; i < standard.length; i++) {
        const unichar c = [standard characterAtIndex:i];
        if (c == '=') {
            break;
        }
        [out appendFormat:@"%C", (unichar)(c == '+' ? '-' : (c == '/' ? '_' : c))];
    }
    return out;
}

+ (NSData *)dataOfBase64url:(NSString *)text
{
    NSMutableString *standard = [NSMutableString stringWithCapacity:text.length + 2];
    for (NSUInteger i = 0; i < text.length; i++) {
        const unichar c = [text characterAtIndex:i];
        const BOOL letter = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
        if (! letter && ! (c >= '0' && c <= '9') && c != '-' && c != '_') {
            return nil;
        }
        [standard appendFormat:@"%C", (unichar)(c == '-' ? '+' : (c == '_' ? '/' : c))];
    }
    if (text.length % 4 == 1) {
        return nil;
    }
    while (standard.length % 4 != 0) {
        [standard appendString:@"="];
    }
    NSData *raw = [[NSData alloc] initWithBase64EncodedString:standard options:0];
    if (raw == nil) {
        return nil;
    }
    return [[self base64url:raw] isEqualToString:text] ? raw : nil;
}

#pragma mark - The files (12.4)

+ (NSString *)fileTopicOfId:(NSString *)fileIdHex inGroup:(BOOL)group
{
    if (! group) {
        return nil;
    }
    NSData *data = OCTFTBytesOfHex(fileIdHex);
    if (data.length != kOCTFTFileIdBytes) {
        return nil;
    }
    const uint8_t *tag = data.bytes;
    NSUInteger at = NSNotFound;
    if (memcmp(tag, kOCTFTTopicTag, sizeof(kOCTFTTopicTag)) == 0) {
        at = 4;
    }
    else {
        NSString *kind = OCTFTKindOfTag(tag);
        if ([kind isEqualToString:@"album"] && (tag[kOCTFTAlbumFlagsAt] & kOCTFTAlbumTopicBit) != 0) {
            at = kOCTFTAlbumTopicAt;
        }
        else if ([kind isEqualToString:@"forward"] && (tag[kOCTFTForwardFlagsAt] & kOCTFTForwardTopicBit) != 0) {
            at = kOCTFTForwardTopicAt;
        }
        else if ([kind isEqualToString:@"circle"] && (tag[kOCTFTCircleFlagsAt] & kOCTFTCircleTopicBit) != 0) {
            at = kOCTFTCircleTopicAt;
        }
    }
    if (at == NSNotFound) {
        return nil;
    }
    NSMutableString *topic = [NSMutableString stringWithCapacity:kOCTForumTopicIdDigits];
    for (NSUInteger i = at; i < at + kOCTFTTopicIdBytes; i++) {
        [topic appendFormat:@"%02x", tag[i]];
    }
    return [topic isEqualToString:kOCTFTZeroId] ? nil : [topic copy];
}

+ (NSString *)fileIdIn:(NSString *)fileIdHex topic:(NSString *)topic
{
    NSData *data = OCTFTBytesOfHex(fileIdHex);
    if (! [self isTopicId:topic] || data.length != kOCTFTFileIdBytes) {
        return fileIdHex;
    }
    NSMutableData *out = [data mutableCopy];
    uint8_t *tag = out.mutableBytes;
    NSString *kind = OCTFTKindOfTag(tag);
    NSUInteger at = 0;
    if ([kind isEqualToString:@"album"]) {
        tag[kOCTFTAlbumFlagsAt] |= kOCTFTAlbumTopicBit;
        at = kOCTFTAlbumTopicAt;
    }
    else if ([kind isEqualToString:@"forward"]) {
        tag[kOCTFTForwardFlagsAt] |= kOCTFTForwardTopicBit;
        at = kOCTFTForwardTopicAt;
    }
    else if ([kind isEqualToString:@"circle"]) {
        tag[kOCTFTCircleFlagsAt] |= kOCTFTCircleTopicBit;
        at = kOCTFTCircleTopicAt;
    }
    else {
        memcpy(tag, kOCTFTTopicTag, sizeof(kOCTFTTopicTag));
        at = sizeof(kOCTFTTopicTag);
    }
    NSData *topicBytes = OCTFTBytesOfHex(topic);
    memcpy(tag + at, topicBytes.bytes, kOCTFTTopicIdBytes);
    NSMutableString *hex = [NSMutableString stringWithCapacity:2 * kOCTFTFileIdBytes];
    for (NSUInteger i = 0; i < kOCTFTFileIdBytes; i++) {
        [hex appendFormat:@"%02X", tag[i]];
    }
    return [hex copy];
}

#pragma mark - Where a message stands (12.8)

+ (NSString *)standsIn:(OCTForumTopicMessage *)message
{
    if (message.isPrivate) {
        return kOCTForumTopicNone;
    }
    switch (message.kind) {
        case OCTForumTopicKindEdit:
        case OCTForumTopicKindReaction:
        case OCTForumTopicKindDeletion:
            return message.targetStandsIn ?: kOCTForumTopicGeneral;
        case OCTForumTopicKindFile:
        case OCTForumTopicKindCaption:
        case OCTForumTopicKindForwardLine:
            return [self fileTopicOfId:message.fileId inGroup:YES] ?: kOCTForumTopicGeneral;
        case OCTForumTopicKindText:
            break;
    }
    OCTForumTopicEventRead *event = [self readEvent:message.text];
    if (event.event != nil) {
        return event.event.topic;
    }
    if (message.quotedStandsIn != nil) {
        return message.quotedStandsIn;
    }
    return [self readBlock:message.text].topic ?: kOCTForumTopicGeneral;
}

@end
