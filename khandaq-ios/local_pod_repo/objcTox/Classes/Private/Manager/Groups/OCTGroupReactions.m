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
// KHANDAQ (MSG-46, 26.12.2026): when each member's reaction as it stands now was given, as this device dates it, in
// seconds, by the member's key (ours under kKQGroupOwnReactionMarker), in the entry of the times beside the times of
// the packets: {"e":"","p":[],"t":{...},"s":{"<KEY>":<seconds>}}. The time its packet carried, never later than it came
// here (docs/MESSAGE-TIME-AND-EDITS.md 2.4), the time it came for a packet without one, ours when it was picked. It is
// taken when the reaction that shows changes, so that a copy of it and a newer packet of the same reaction leave it.
// The list of who reacted shows it (AirReactionTimes). Android keeps it so (HelperMessageReaction.SHOWN_KEY).
static NSString *const kKQGroupReactionShownKey = @"s";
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

uint32_t kqGroupReactionsShownTime(uint32_t sentAt, uint32_t now)
{
    return (sentAt > 0 && sentAt < now) ? sentAt : now;
}

/// KHANDAQ (MSG-46): the entry of the times among the reactions; nil when none is kept.
static NSDictionary *_Nullable kqGroupReactionsTimesEntry(NSString *_Nullable reactionsJSON)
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
        if ([entry isKindOfClass:[NSDictionary class]]
            && [entry[kKQGroupReactionTimesKey] isKindOfClass:[NSDictionary class]]) {
            return entry;
        }
    }
    return nil;
}

/// KHANDAQ (MSG-46): the time under `key` (kKQGroupReactionTimesKey or kKQGroupReactionShownKey) of the entry of the
/// times kept for `actor`; 0 for none.
static uint32_t kqGroupReactionsKeptTime(NSDictionary *_Nullable entry, NSString *key, NSString *actor)
{
    NSDictionary *times = entry[key];
    return [times isKindOfClass:[NSDictionary class]] ? kqGroupReactionsTimeValue(times[actor]) : 0;
}

/// KHANDAQ (MSG-46): when `actor`'s reaction as it stands now was given, as the reactions keep it; 0 for none.
static uint32_t kqGroupReactionsActorShownTime(NSString *_Nullable reactionsJSON, NSString *actor)
{
    return kqGroupReactionsKeptTime(kqGroupReactionsTimesEntry(reactionsJSON), kKQGroupReactionShownKey, actor);
}

/// KHANDAQ (MSG-46, docs/MESSAGE-MENU.md 3.6): the time the list of who reacted shows for `actor`'s reaction: the one
/// kept for it; for one kept before this device kept that, the time of their newest packet, never later than `now`;
/// 0 for none. AirReactionTimes.givenAt reads it so; Android: HelperMessageReaction.shownAt.
static uint32_t kqGroupReactionsActorShownAt(NSString *_Nullable reactionsJSON, NSString *actor, uint32_t now)
{
    NSDictionary *entry = kqGroupReactionsTimesEntry(reactionsJSON);
    const uint32_t shown = kqGroupReactionsKeptTime(entry, kKQGroupReactionShownKey, actor);
    if (shown > 0) {
        return shown;
    }
    const uint32_t time = kqGroupReactionsKeptTime(entry, kKQGroupReactionTimesKey, actor);
    return time > 0 ? MIN(time, now) : 0;
}

NSString *kqGroupReactionsWithActorTimes(NSString *reactionsJSON, NSString *actor, uint32_t sentAt, uint32_t shownAt)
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
    NSMutableDictionary<NSString *, id> *given = [NSMutableDictionary new];
    for (NSDictionary *entry in arr) {
        if (! [entry isKindOfClass:[NSDictionary class]]) {
            continue;
        }
        if ([entry[kKQGroupReactionTimesKey] isKindOfClass:[NSDictionary class]]) {
            [times addEntriesFromDictionary:entry[kKQGroupReactionTimesKey]];
            if ([entry[kKQGroupReactionShownKey] isKindOfClass:[NSDictionary class]]) {
                [given addEntriesFromDictionary:entry[kKQGroupReactionShownKey]];
            }
            continue;
        }
        if ([entry[@"p"] isKindOfClass:[NSArray class]]) {
            [shown addObjectsFromArray:entry[@"p"]];
        }
        [out addObject:entry];
    }
    if (sentAt != 0) {
        times[actor] = @(sentAt);
    }
    if (shownAt != 0) {
        given[actor] = @(shownAt);
    }
    NSMutableSet<NSString *> *timed = [NSMutableSet setWithArray:times.allKeys];
    [timed addObjectsFromArray:given.allKeys];
    while (timed.count > kKQGroupReactionTimesMax) {
        NSString *oldest = nil;
        NSString *oldestShown = nil;
        uint32_t oldestAge = 0;
        uint32_t oldestShownAge = 0;
        for (NSString *key in timed) {
            if ([key isEqual:actor]) {
                continue;
            }
            const uint32_t age = MAX(kqGroupReactionsTimeValue(times[key]), kqGroupReactionsTimeValue(given[key]));
            if ([shown containsObject:key]) {
                if (oldestShown == nil || age < oldestShownAge) {
                    oldestShown = key;
                    oldestShownAge = age;
                }
            }
            else if (oldest == nil || age < oldestAge) {
                oldest = key;
                oldestAge = age;
            }
        }
        NSString *gone = oldest ?: oldestShown;
        if (gone == nil) {
            break;
        }
        [times removeObjectForKey:gone];
        [given removeObjectForKey:gone];
        [timed removeObject:gone];
    }
    NSMutableDictionary *entry = [@{ @"e" : @"", @"p" : @[], kKQGroupReactionTimesKey : times } mutableCopy];
    if (given.count > 0) {
        entry[kKQGroupReactionShownKey] = given;
    }
    [out addObject:entry];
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

/// KHANDAQ (MSG-46, design/DESIGN.md "Who reacted"): the reactions of a whole as it is bound, whose first holds the
/// reaction of `actor` that the reactions of a later part (`part`) hold too. It is no new one: the actor keeps their
/// place under its emoji, and its chip its place. It was given at the earlier of the two times the list of who reacted
/// shows for it, one kept before that time was kept counting by the time of its packet (kqGroupReactionsActorShownAt),
/// and the time of the actor's newest packet is the newer of the two, by which a copy of an older one changes nothing.
/// Ours as any member's. Android: GroupWholeBook.sameReaction.
static NSString *_Nullable kqGroupReactionsOfSame(NSString *_Nullable reactions, NSString *part, NSString *actor,
                                                  uint32_t now)
{
    const uint32_t kept = kqGroupReactionsActorShownAt(reactions, actor, now);
    const uint32_t other = kqGroupReactionsActorShownAt(part, actor, now);
    const uint32_t given = (other > 0 && (kept == 0 || other < kept)) ? other : kept;
    const uint32_t time = kqGroupReactionsActorTime(part, actor);
    const uint32_t newest = time > kqGroupReactionsActorTime(reactions, actor) ? time : 0;
    if (newest == 0 && given == kqGroupReactionsActorShownTime(reactions, actor)) {
        return reactions;
    }
    return kqGroupReactionsWithActorTimes(reactions, actor, newest, given);
}

NSString *kqGroupReactionsOfWhole(NSString *first, NSArray<NSString *> *later)
{
    NSString *reactions = first;
    const uint32_t now = (uint32_t)[[NSDate date] timeIntervalSince1970];
    for (NSString *part in later) {
        for (NSString *actor in kqGroupReactionsActors(part)) {
            NSString *emoji = kqGroupReactionsActorEmoji(part, actor);
            NSString *held = kqGroupReactionsActorEmoji(reactions, actor);
            const BOOL none = held == nil;
            // KHANDAQ (MSG-46): a reaction that moves takes along when it was given.
            const uint32_t given = emoji != nil ? kqGroupReactionsActorShownTime(part, actor) : 0;
            if (emoji != nil && [emoji isEqualToString:held]) {
                reactions = kqGroupReactionsOfSame(reactions, part, actor, now);
                continue;
            }
            // Ours keeps no time of a packet: the first takes it when it holds none of ours.
            if ([actor isEqualToString:kKQGroupOwnReactionMarker]) {
                if (emoji != nil && none) {
                    reactions = kqGroupReactionsApplyActor(reactions, actor, emoji, YES);
                    if (given != 0) {
                        reactions = kqGroupReactionsWithActorTimes(reactions, actor, 0, given);
                    }
                }
                continue;
            }
            // A member's newest stands, the one they took back too; of the same second, one they hold where the first
            // holds none of theirs.
            const uint32_t time = kqGroupReactionsActorTime(part, actor);
            const uint32_t kept = kqGroupReactionsActorTime(reactions, actor);
            if (time > kept || (time == kept && emoji != nil && none)) {
                reactions = kqGroupReactionsApplyActor(reactions, actor, emoji ?: @"", emoji != nil);
                if (time > kept || given != 0) {
                    reactions = kqGroupReactionsWithActorTimes(reactions, actor, time > kept ? time : 0, given);
                }
            }
        }
    }
    return reactions;
}
