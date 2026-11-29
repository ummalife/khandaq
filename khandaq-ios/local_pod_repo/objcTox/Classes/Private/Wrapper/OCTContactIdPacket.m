// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTContactIdPacket.h"
#import "OCTGroupContactExchange.h"
#import "OCTTox.h"
#import "OCTTox+Private.h"

const uint8_t kOCTContactIdPacketId = 161;
const NSUInteger kOCTContactIdPacketLength = 42;

static const uint8_t kOCTContactIdVersion = 1;
static const NSUInteger kOCTContactIdAddressOffset = 4;
static const NSUInteger kOCTContactIdAddressLength = 38;
static const NSUInteger kOCTContactIdKeyLength = 32;

static int OCTContactIdHexValue(unichar character)
{
    if (character >= '0' && character <= '9') {
        return character - '0';
    }
    if (character >= 'A' && character <= 'F') {
        return character - 'A' + 10;
    }
    if (character >= 'a' && character <= 'f') {
        return character - 'a' + 10;
    }
    return -1;
}

@implementation OCTContactIdPacket

+ (nullable NSData *)packetWithAddressHex:(NSString *)addressHex
{
    if (addressHex.length != kOCTContactIdAddressLength * 2 || ! [OCTGroupContactExchange isValidAddressHex:addressHex]) {
        return nil;
    }

    uint8_t packet[42] = { kOCTContactIdPacketId, 'K', 'Q', kOCTContactIdVersion };
    for (NSUInteger i = 0; i < kOCTContactIdAddressLength; i++) {
        int high = OCTContactIdHexValue([addressHex characterAtIndex:i * 2]);
        int low = OCTContactIdHexValue([addressHex characterAtIndex:i * 2 + 1]);
        if (high < 0 || low < 0) {
            return nil;
        }
        packet[kOCTContactIdAddressOffset + i] = (uint8_t)((high << 4) | low);
    }
    return [NSData dataWithBytes:packet length:sizeof(packet)];
}

+ (nullable NSString *)addressHexFromBytes:(const uint8_t *)bytes
                                    length:(size_t)length
                        senderPublicKeyHex:(NSString *)senderPublicKeyHex
{
    // 1. the length.
    if (bytes == NULL || length != kOCTContactIdPacketLength) {
        return nil;
    }
    // 2. the magic and the version: a later version comes with its own rules, and one not known here is dropped.
    if (bytes[0] != kOCTContactIdPacketId || bytes[1] != 'K' || bytes[2] != 'Q' || bytes[3] != kOCTContactIdVersion) {
        return nil;
    }
    NSMutableString *addressHex = [NSMutableString stringWithCapacity:kOCTContactIdAddressLength * 2];
    for (NSUInteger i = 0; i < kOCTContactIdAddressLength; i++) {
        [addressHex appendFormat:@"%02X", bytes[kOCTContactIdAddressOffset + i]];
    }
    // 3. the check of the address.
    if (! [OCTGroupContactExchange isValidAddressHex:addressHex]) {
        return nil;
    }
    // 4. the key of the address is the key of the contact it came from.
    NSString *key = [addressHex substringToIndex:kOCTContactIdKeyLength * 2];
    if (senderPublicKeyHex.length != kOCTContactIdKeyLength * 2
        || [key caseInsensitiveCompare:senderPublicKeyHex] != NSOrderedSame) {
        return nil;
    }
    return [addressHex copy];
}

+ (BOOL)sendOwnAddressWithTox:(OCTTox *)tox toFriendNumber:(OCTToxFriendNumber)friendNumber
{
    NSData *packet = [self packetWithAddressHex:tox.userAddress ?: @""];
    if (packet == nil) {
        return NO;
    }
    return [tox sendLosslessPacketWithFriendNumber:friendNumber bytes:packet error:nil];
}

@end
