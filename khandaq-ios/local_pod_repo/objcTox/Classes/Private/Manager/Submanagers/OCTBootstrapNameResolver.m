// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTBootstrapNameResolver.h"
#import "OCTBootstrapPlanner.h"

/// Rule 57: what was found is used for 30 minutes.
static const NSTimeInterval kOCTBootstrapNameFreshTime = 30.0 * 60.0;

/// What is known of one name. Guarded by its resolver.
@interface OCTBootstrapNameEntry : NSObject

/// The first IPv4 and the first IPv6 address of the last lookup that found any; empty until one did.
@property (copy, nonatomic) NSArray<NSString *> *addresses;
/// When the last lookup was asked for.
@property (assign, nonatomic) NSTimeInterval askedAt;
/// The last lookup found nothing: the next ask looks again, and gets what one found before meanwhile.
@property (assign, nonatomic) BOOL failed;
/// A lookup is out: no other is asked for the name until it ends, across a forget too.
@property (assign, nonatomic) BOOL pending;

@end

@implementation OCTBootstrapNameEntry
@end

@implementation OCTBootstrapNameResolver {
    dispatch_queue_t _queue;
    OCTBootstrapNameLookup _lookup;
    NSMutableDictionary<NSString *, OCTBootstrapNameEntry *> *_entries;
    /// Rises with every forget: what a lookup asked before it finds is dropped.
    NSUInteger _generation;
}

+ (NSTimeInterval)freshTime
{
    return kOCTBootstrapNameFreshTime;
}

- (instancetype)initWithQueue:(dispatch_queue_t)queue lookup:(OCTBootstrapNameLookup)lookup
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _queue = queue;
    _lookup = [lookup copy];
    _entries = [NSMutableDictionary new];

    return self;
}

- (NSArray<NSString *> *)addressesOfName:(NSString *)name at:(NSTimeInterval)now lookUp:(BOOL)lookUp
{
    NSString *key = name.lowercaseString;

    @synchronized(self) {
        OCTBootstrapNameEntry *entry = _entries[key];

        if (! entry) {
            if (! lookUp) {
                return @[];
            }
            entry = [OCTBootstrapNameEntry new];
            entry.addresses = @[];
            _entries[key] = entry;
        }

        const BOOL due = (entry.addresses.count == 0) || entry.failed ||
                         ((now - entry.askedAt) >= kOCTBootstrapNameFreshTime);

        if (lookUp && ! entry.pending && due) {
            entry.askedAt = now;
            entry.pending = YES;

            const NSUInteger asked = _generation;
            OCTBootstrapNameLookup lookup = _lookup;
            __weak OCTBootstrapNameResolver *weakSelf = self;

            dispatch_async(_queue, ^{
                NSArray<NSString *> *answer = lookup(key);

                [weakSelf finishEntry:entry answer:answer asked:asked];
            });
        }

        return entry.addresses;
    }
}

- (OCTOwnNodeLookup)lookupOfName:(NSString *)name
{
    @synchronized(self) {
        OCTBootstrapNameEntry *entry = _entries[name.lowercaseString];

        if (entry.failed) {
            return OCTOwnNodeLookupNotFound;
        }

        return (entry.addresses.count > 0) ? OCTOwnNodeLookupFound : OCTOwnNodeLookupPending;
    }
}

- (void)forget
{
    @synchronized(self) {
        _generation++;

        for (OCTBootstrapNameEntry *entry in _entries.allValues) {
            entry.addresses = @[];
            entry.failed = NO;
        }
    }
}

#pragma mark -  Private

- (void)finishEntry:(OCTBootstrapNameEntry *)entry answer:(NSArray<NSString *> *)answer asked:(NSUInteger)asked
{
    NSString *ipv4 = nil;
    NSString *ipv6 = nil;

    for (id address in answer) {
        NSString *literal = [address isKindOfClass:[NSString class]] ?
                            [OCTBootstrapPlanner canonicalIPLiteral:address] : nil;

        if (! literal) {
            continue;
        }

        if ([literal containsString:@":"]) {
            ipv6 = ipv6 ?: literal;
        }
        else {
            ipv4 = ipv4 ?: literal;
        }
    }

    NSMutableArray<NSString *> *found = [NSMutableArray new];

    if (ipv4) {
        [found addObject:ipv4];
    }
    if (ipv6) {
        [found addObject:ipv6];
    }

    @synchronized(self) {
        entry.pending = NO;

        if (asked != _generation) {
            // Asked on a network forgotten since: the next ask looks again.
            return;
        }

        if (found.count > 0) {
            entry.addresses = found;
        }
        entry.failed = (found.count == 0);
    }
}

@end
