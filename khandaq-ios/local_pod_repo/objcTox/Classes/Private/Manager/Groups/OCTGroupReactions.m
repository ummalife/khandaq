// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupReactions.h"

// KHANDAQ (#192): reactions JSON model [{"e":emoji,"p":[actors]}] shared with the 1:1 path
// (duplicated here because the 1:1 helpers are file-static in OCTSubmanagerChatsImpl.m).
NSString *const kKQGroupOwnReactionMarker = @"-OWN-";

// KHANDAQ (#48 packet copies): the time of each member's newest group reaction (0x43 carries it in [73..76]), in
// seconds, by the member's key, kept with the reactions in an entry of no emoji and no actors, last:
// {"e":"","p":[],"t":{"<KEY>":<seconds>}}. The chips skip an entry without actors (ChatReactionsFormat.chips), and
// kqGroupReactionsActorEmoji finds nobody in it. One who took their reaction back keeps the time, so that a copy of an
// older packet, which toxcore may hand over again later, changes nothing. Android keeps it so (HelperMessageReaction).
static NSString *const kKQGroupReactionTimesKey = @"t";
// As many as the members a message keeps the reactions of: 12 emoji of 128 members each.
static const NSUInteger kKQGroupReactionTimesMax = 12 * 128;

NSString *kqGroupReactionsApplyActor(NSString *reactionsJSON, NSString *actor, NSString *emoji, BOOL add)
{
    NSArray *arr = nil;
    if (reactionsJSON.length > 0) {
        arr = [NSJSONSerialization JSONObjectWithData:[reactionsJSON dataUsingEncoding:NSUTF8StringEncoding]
                                              options:0 error:nil];
    }
    if (! [arr isKindOfClass:[NSArray class]]) {
        arr = @[];
    }
    NSMutableArray *out = [NSMutableArray new];
    NSMutableDictionary *target = nil;
    // KHANDAQ (#48 packet copies): the entry of the times stays as it is, last; it is no emoji of the 12.
    NSDictionary *times = nil;
    for (NSDictionary *entry in arr) {
        if ([entry isKindOfClass:[NSDictionary class]] && [entry[kKQGroupReactionTimesKey] isKindOfClass:[NSDictionary class]]) {
            times = entry;
            continue;
        }
        if (! [entry isKindOfClass:[NSDictionary class]] || ! [entry[@"p"] isKindOfClass:[NSArray class]]) {
            continue;
        }
        NSMutableArray *kept = [NSMutableArray new];
        for (NSString *a in entry[@"p"]) {
            if (! [actor isEqualToString:a]) {
                [kept addObject:a];
            }
        }
        if (kept.count > 0) {
            NSMutableDictionary *ne = [@{ @"e" : entry[@"e"] ?: @"", @"p" : kept } mutableCopy];
            [out addObject:ne];
            if (add && [emoji isEqualToString:entry[@"e"]]) {
                target = ne;
            }
        }
    }
    if (add) {
        if (target == nil) {
            if (out.count >= 12) {
                goto serialize;
            }
            target = [@{ @"e" : emoji, @"p" : [NSMutableArray new] } mutableCopy];
            [out addObject:target];
        }
        NSMutableArray *actors = target[@"p"];
        if (actors.count < 128) {
            [actors addObject:actor];
        }
    }
serialize:
    if (times != nil) {
        [out addObject:times];
    }
    if (out.count == 0) {
        return nil;
    }
    NSData *d = [NSJSONSerialization dataWithJSONObject:out options:0 error:nil];
    return d ? [[NSString alloc] initWithData:d encoding:NSUTF8StringEncoding] : nil;
}

NSString *kqGroupReactionsActorEmoji(NSString *reactionsJSON, NSString *actor)
{
    if (reactionsJSON.length == 0) {
        return nil;
    }
    NSArray *arr = [NSJSONSerialization JSONObjectWithData:[reactionsJSON dataUsingEncoding:NSUTF8StringEncoding]
                                                   options:0 error:nil];
    if (! [arr isKindOfClass:[NSArray class]]) {
        return nil;
    }
    for (NSDictionary *entry in arr) {
        if ([entry[@"p"] isKindOfClass:[NSArray class]] && [entry[@"p"] containsObject:actor]) {
            return entry[@"e"];
        }
    }
    return nil;
}

// KHANDAQ (#48 packet copies): a kept time as seconds of a packet; 0 for none or one no packet carries.
static uint32_t kqGroupReactionsTimeValue(id value)
{
    if (! [value isKindOfClass:[NSNumber class]]) {
        return 0;
    }
    long long seconds = [value longLongValue];
    return (seconds > 0 && seconds <= (long long)UINT32_MAX) ? (uint32_t)seconds : 0;
}

/// KHANDAQ (#48 packet copies): the time of the actor's newest group reaction kept with the reactions; 0 for none.
uint32_t kqGroupReactionsActorTime(NSString *reactionsJSON, NSString *actor)
{
    if (reactionsJSON.length == 0 || actor.length == 0) {
        return 0;
    }
    NSArray *arr = [NSJSONSerialization JSONObjectWithData:[reactionsJSON dataUsingEncoding:NSUTF8StringEncoding]
                                                   options:0 error:nil];
    if (! [arr isKindOfClass:[NSArray class]]) {
        return 0;
    }
    for (NSDictionary *entry in arr) {
        if ([entry isKindOfClass:[NSDictionary class]] && [entry[kKQGroupReactionTimesKey] isKindOfClass:[NSDictionary class]]) {
            return kqGroupReactionsTimeValue(entry[kKQGroupReactionTimesKey][actor]);
        }
    }
    return 0;
}

/// KHANDAQ (#48 packet copies): the reactions with `time` as the actor's newest. Past kKQGroupReactionTimesMax the
/// oldest time of another actor who shows no reaction now goes first, else the oldest of another actor.
NSString *kqGroupReactionsWithActorTime(NSString *reactionsJSON, NSString *actor, uint32_t time)
{
    NSArray *arr = nil;
    if (reactionsJSON.length > 0) {
        arr = [NSJSONSerialization JSONObjectWithData:[reactionsJSON dataUsingEncoding:NSUTF8StringEncoding]
                                              options:0 error:nil];
    }
    if (! [arr isKindOfClass:[NSArray class]]) {
        arr = @[];
    }
    NSMutableArray *out = [NSMutableArray new];
    NSMutableSet<NSString *> *shown = [NSMutableSet new];
    NSMutableDictionary<NSString *, id> *times = [NSMutableDictionary new];
    for (NSDictionary *entry in arr) {
        if (! [entry isKindOfClass:[NSDictionary class]]) {
            continue;
        }
        if ([entry[kKQGroupReactionTimesKey] isKindOfClass:[NSDictionary class]]) {
            [times addEntriesFromDictionary:entry[kKQGroupReactionTimesKey]];
            continue;
        }
        if ([entry[@"p"] isKindOfClass:[NSArray class]]) {
            [shown addObjectsFromArray:entry[@"p"]];
        }
        [out addObject:entry];
    }
    times[actor] = @(time);
    while (times.count > kKQGroupReactionTimesMax) {
        NSString *oldest = nil;
        NSString *oldestShown = nil;
        for (NSString *key in times) {
            if ([key isEqual:actor]) {
                continue;
            }
            uint32_t kept = kqGroupReactionsTimeValue(times[key]);
            if ([shown containsObject:key]) {
                if (oldestShown == nil || kept < kqGroupReactionsTimeValue(times[oldestShown])) {
                    oldestShown = key;
                }
            }
            else if (oldest == nil || kept < kqGroupReactionsTimeValue(times[oldest])) {
                oldest = key;
            }
        }
        [times removeObjectForKey:(oldest ?: oldestShown)];
    }
    [out addObject:@{ @"e" : @"", @"p" : @[], kKQGroupReactionTimesKey : times }];
    NSData *d = [NSJSONSerialization dataWithJSONObject:out options:0 error:nil];
    return d ? [[NSString alloc] initWithData:d encoding:NSUTF8StringEncoding] : reactionsJSON;
}

// KHANDAQ (task 50, MSG-44): who the reactions name: each who holds one, in their order, then each whose time they
// keep, in the order of their keys; none where they cannot be read. Android reads them so (GroupWholeBook.actorsOf).
static NSArray<NSString *> *kqGroupReactionsActors(NSString *reactionsJSON)
{
    NSArray *arr = nil;
    if (reactionsJSON.length > 0) {
        arr = [NSJSONSerialization JSONObjectWithData:[reactionsJSON dataUsingEncoding:NSUTF8StringEncoding]
                                              options:0 error:nil];
    }
    if (! [arr isKindOfClass:[NSArray class]]) {
        return @[];
    }
    NSMutableOrderedSet<NSString *> *actors = [NSMutableOrderedSet new];
    for (NSDictionary *entry in arr) {
        if (! [entry isKindOfClass:[NSDictionary class]]) {
            continue;
        }
        if ([entry[@"p"] isKindOfClass:[NSArray class]]) {
            for (id actor in entry[@"p"]) {
                if ([actor isKindOfClass:[NSString class]]) {
                    [actors addObject:actor];
                }
            }
        }
        NSDictionary *times = entry[kKQGroupReactionTimesKey];
        if ([times isKindOfClass:[NSDictionary class]]) {
            [actors addObjectsFromArray:[times.allKeys sortedArrayUsingSelector:@selector(compare:)]];
        }
    }
    return actors.array;
}

NSString *kqGroupReactionsOfWhole(NSString *first, NSArray<NSString *> *later)
{
    NSString *reactions = first;
    for (NSString *part in later) {
        for (NSString *actor in kqGroupReactionsActors(part)) {
            NSString *emoji = kqGroupReactionsActorEmoji(part, actor);
            const BOOL none = kqGroupReactionsActorEmoji(reactions, actor) == nil;
            // Ours keeps no time: the first takes it when it holds none of ours.
            if ([actor isEqualToString:kKQGroupOwnReactionMarker]) {
                if (emoji != nil && none) {
                    reactions = kqGroupReactionsApplyActor(reactions, actor, emoji, YES);
                }
                continue;
            }
            // A member's newest stands, the one they took back too; of the same second, one they hold where the first
            // holds none of theirs.
            const uint32_t time = kqGroupReactionsActorTime(part, actor);
            const uint32_t kept = kqGroupReactionsActorTime(reactions, actor);
            if (time > kept || (time == kept && emoji != nil && none)) {
                reactions = kqGroupReactionsApplyActor(reactions, actor, emoji ?: @"", emoji != nil);
                if (time > kept) {
                    reactions = kqGroupReactionsWithActorTime(reactions, actor, time);
                }
            }
        }
    }
    return reactions;
}
