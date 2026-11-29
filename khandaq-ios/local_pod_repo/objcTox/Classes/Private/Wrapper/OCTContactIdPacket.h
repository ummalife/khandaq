// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"

@class OCTTox;

NS_ASSUME_NONNULL_BEGIN

/// KHANDAQ (29.11.2026, DESIGN-contact-ids.md §1): the lossless custom packet id of our ID to a contact.
extern const uint8_t kOCTContactIdPacketId;
/// KHANDAQ (29.11.2026): the packet is exactly this long; any other length is not one.
extern const NSUInteger kOCTContactIdPacketLength;

/**
 * KHANDAQ (29.11.2026, DESIGN-contact-ids.md §1): our whole ID to a contact, the "KQ" lossless packet 161 that every
 * Khandaq client sends to each of its contacts once per connection and after a new antispam. toxcore keeps only the
 * key of a contact and never tells their antispam; the ID this packet brings is kept for Copy only.
 *
 *   [0] 161   [1] 'K'   [2] 'Q'   [3] version 1   [4..41] the sender's own address: key 32, antispam 4, check 2
 *
 * The family of the packets 186 to 191. A client older than this drops it: its lossless callback has no branch for it.
 */
@interface OCTContactIdPacket : NSObject

/// The packet of `addressHex` (76 hex characters, either case); nil for anything that is not a Tox address whose
/// check holds.
+ (nullable NSData *)packetWithAddressHex:(NSString *)addressHex;

/**
 * The address (76 hex characters, upper case) a packet from the contact with the key `senderPublicKeyHex` carries.
 * Nil, checked in this order: a length other than 42, another magic or version, an address whose check does not
 * hold, an address whose key is not the sender's.
 */
+ (nullable NSString *)addressHexFromBytes:(const uint8_t *)bytes
                                    length:(size_t)length
                        senderPublicKeyHex:(NSString *)senderPublicKeyHex;

/// Sends our own ID to that friend. NO when our address does not make a packet or toxcore refused it (the friend is
/// not online): it goes at their next connection, and nothing else is retried.
+ (BOOL)sendOwnAddressWithTox:(OCTTox *)tox toFriendNumber:(OCTToxFriendNumber)friendNumber;

@end

NS_ASSUME_NONNULL_END
