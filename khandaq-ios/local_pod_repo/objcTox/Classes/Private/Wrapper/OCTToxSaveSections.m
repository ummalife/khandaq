// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTToxSaveSections.h"

/// toxcore/state.h: STATE_COOKIE_GLOBAL, STATE_COOKIE_TYPE, STATE_TYPE_DHT, STATE_TYPE_TCP_RELAY, STATE_TYPE_PATH_NODE
/// and STATE_TYPE_END.
static const uint32_t kOCTSaveCookieGlobal = 0x15ed1b1f;
static const uint32_t kOCTSaveCookieType = 0x01ce;
static const uint16_t kOCTSaveTypeDHT = 2;
static const uint16_t kOCTSaveTypeTCPRelay = 10;
static const uint16_t kOCTSaveTypePathNode = 11;
static const uint16_t kOCTSaveTypeEnd = 255;
/// The 4 zero bytes and the global cookie before the first section (tox_load).
static const NSUInteger kOCTSaveHeadLength = 8;
/// A section's length, and its type with the cookie of a section (state_load).
static const NSUInteger kOCTSaveSectionHeadLength = 8;

static uint32_t OCTSaveLittleEndian32(const uint8_t *bytes)
{
    return (uint32_t)bytes[0] | ((uint32_t)bytes[1] << 8) | ((uint32_t)bytes[2] << 16) | ((uint32_t)bytes[3] << 24);
}

static BOOL OCTSaveIsNetworkType(uint16_t type)
{
    return (type == kOCTSaveTypeDHT) || (type == kOCTSaveTypeTCPRelay) || (type == kOCTSaveTypePathNode);
}

@implementation OCTToxSaveSections

+ (NSArray<NSNumber *> *)networkTypes
{
    return @[@(kOCTSaveTypeDHT), @(kOCTSaveTypeTCPRelay), @(kOCTSaveTypePathNode)];
}

+ (nullable NSData *)dataWithoutNetworkSections:(nullable NSData *)data parsed:(nullable BOOL *)parsed
{
    if (parsed) {
        *parsed = NO;
    }

    if (! data) {
        return nil;
    }

    const uint8_t *bytes = data.bytes;
    const NSUInteger length = data.length;

    if ((length < kOCTSaveHeadLength) || (OCTSaveLittleEndian32(bytes) != 0) ||
        (OCTSaveLittleEndian32(bytes + 4) != kOCTSaveCookieGlobal)) {
        return data;
    }

    NSMutableData *kept = [NSMutableData dataWithBytes:bytes length:kOCTSaveHeadLength];
    NSUInteger offset = kOCTSaveHeadLength;
    BOOL cut = NO;

    // As state_load reads it: a section needs its whole head and its whole length, and the cookie of a section.
    while ((length - offset) >= kOCTSaveSectionHeadLength) {
        const uint32_t sectionLength = OCTSaveLittleEndian32(bytes + offset);
        const uint32_t typeAndCookie = OCTSaveLittleEndian32(bytes + offset + 4);

        if (((typeAndCookie >> 16) != kOCTSaveCookieType) ||
            (sectionLength > (length - offset - kOCTSaveSectionHeadLength))) {
            return data;
        }

        const uint16_t type = (uint16_t)(typeAndCookie & 0xFFFF);
        const NSUInteger end = offset + kOCTSaveSectionHeadLength + sectionLength;

        if (OCTSaveIsNetworkType(type)) {
            cut = YES;
        }
        else {
            [kept appendBytes:(bytes + offset) length:(end - offset)];
        }
        offset = end;

        if (type == kOCTSaveTypeEnd) {
            // toxcore reads no further: what follows stays as it was.
            [kept appendBytes:(bytes + offset) length:(length - offset)];
            if (parsed) {
                *parsed = YES;
            }
            return cut ? [kept copy] : data;
        }
    }

    if (offset != length) {
        // A tail shorter than the head of a section, which toxcore refuses.
        return data;
    }

    if (parsed) {
        *parsed = YES;
    }
    return cut ? [kept copy] : data;
}

@end
