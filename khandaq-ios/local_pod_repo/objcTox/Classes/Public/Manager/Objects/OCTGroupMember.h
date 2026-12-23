// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTObject.h"

/**
 * KHANDAQ (inbox #50, 29.11.2026): a member of a group as this device knew them, by their key in the group.
 *
 * OCTGroupPeer keeps what toxcore lists now, by peer id, and toxcore lists after a start only the members that have
 * reconnected (its saved peers have no names and are not peers until they connect): a group of 19 read 7 after a
 * restart and grew back slowly. These rows keep the members over a start, by key, since NGC keys are per group and
 * stable while peer ids are not; the members toxcore does not list now are shown offline. A member that left (said
 * so, or was kicked) is deleted, and so are the members of a group you left or removed. You are never one of them.
 *
 * The uniqueIdentifier is "<chatUniqueIdentifier>:<publicKeyHex>".
 */
@interface OCTGroupMember : OCTObject

@property (nonnull) NSString *chatUniqueIdentifier;

/**
 * The member's key in the group, 64 lowercase hex.
 */
@property (nonnull) NSString *publicKeyHex;

/**
 * The name toxcore last gave the member; nil until it gave one.
 */
@property (nullable) NSString *name;

/**
 * The member's role when toxcore last listed them (`OCTToxGroupRole` raw value).
 */
@property int32_t role;

/**
 * When this device last saw the member online (Unix epoch seconds), 0 when it never did.
 */
@property NSTimeInterval lastSeenDateInterval;

/**
 * KHANDAQ (docs/NETWORK.md C6 rule 36): when this device first saw the member online in the group (Unix epoch
 * seconds), 0 until it did: a member listed offline, a new name alone and a member kept before schema 57 are not seen.
 * The long catch-up serves the member only rows written after it.
 */
@property NSTimeInterval firstSeenDateInterval;

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.5, rule 2): the member asks the Khandaq apps not to show that they are
 * online (bit 0 of their packet 0x72). Each packet replaces it; it stays while they are offline or an observer and goes
 * with the row when they are gone. NO while they never asked or said 00.
 */
@property BOOL hidesOnline;

@end

RLM_ARRAY_TYPE(OCTGroupMember)
