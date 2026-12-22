// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 45, docs/NETWORK.md rule 55): the sections of a tox save as toxcore lays them out (toxcore/state.h,
 * tox_load): 4 zero bytes and the cookie 0x15ed1b1f, then each section as its length (4 bytes), its type (2 bytes) and
 * the cookie 0x01ce (2 bytes), little endian, and its bytes. toxcore reads nothing after the section of type 255.
 */
@interface OCTToxSaveSections : NSObject

/// The types of the sections that hold nodes of the network, which toxcore contacts as it starts, before any bootstrap
/// pass: 2, the nodes of the DHT; 10, the TCP relays; 11, the nodes of the onion paths.
@property (class, nonatomic, readonly) NSArray<NSNumber *> *networkTypes;

/**
 * The save without the sections of `networkTypes`: every other section byte for byte and in its order, and whatever
 * follows the end as it was. A save that does not read to its end as sections (another cookie, a section longer than
 * what is left, bytes after the last section that are no section, one shorter than the head) comes back as it is:
 * dropping bytes of a save that cannot be read could lose the identity. Nil for nil.
 *
 * @param parsed Set to whether the save read as sections; NULL when not wanted.
 */
+ (nullable NSData *)dataWithoutNetworkSections:(nullable NSData *)data parsed:(nullable BOOL *)parsed;

- (instancetype)init NS_UNAVAILABLE;

@end

NS_ASSUME_NONNULL_END
