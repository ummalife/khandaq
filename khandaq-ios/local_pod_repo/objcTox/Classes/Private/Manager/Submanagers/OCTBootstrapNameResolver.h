// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTSubmanagerBootstrap.h"

NS_ASSUME_NONNULL_BEGIN

/// The addresses of a name as IP literals, in the order the resolver gives them; empty when it finds none. Blocks.
typedef NSArray<NSString *> *_Nonnull (^OCTBootstrapNameLookup)(NSString *name);

/**
 * KHANDAQ (task 45, docs/NETWORK.md rules 8 and 57): the addresses of the names of the nodes a caller added, kept as
 * Android's BootstrapHostResolver keeps them. A pass asks for the addresses of a name and takes what was found before:
 * it never waits. A name with nothing found, one whose last lookup found nothing and one looked up `freshTime` ago or
 * more are looked up again, on the queue given and never on the asker's, one lookup at a time for each name. Another
 * network forgets every result: what the old network's resolver answered need not hold on this one. Safe on any thread.
 */
@interface OCTBootstrapNameResolver : NSObject

/// How long found addresses are used before the name is looked up again: 30 minutes.
@property (class, nonatomic, readonly) NSTimeInterval freshTime;

- (instancetype)initWithQueue:(dispatch_queue_t)queue lookup:(OCTBootstrapNameLookup)lookup NS_DESIGNATED_INITIALIZER;

- (instancetype)init NS_UNAVAILABLE;

/**
 * What the last lookup of `name` that found any address found: its first IPv4 and its first IPv6 address, as IP
 * literals, either of them missing when it found none of that family; empty until a lookup found any. With `lookUp` it
 * asks for a lookup when one is due. `now` is in seconds on a clock that only goes forward.
 */
- (NSArray<NSString *> *)addressesOfName:(NSString *)name at:(NSTimeInterval)now lookUp:(BOOL)lookUp;

/// What the lookups of `name` came to so far.
- (OCTOwnNodeLookup)lookupOfName:(NSString *)name;

/// Another network: every result is forgotten, and what a lookup out now finds is dropped; the next ask looks again.
- (void)forget;

@end

NS_ASSUME_NONNULL_END
