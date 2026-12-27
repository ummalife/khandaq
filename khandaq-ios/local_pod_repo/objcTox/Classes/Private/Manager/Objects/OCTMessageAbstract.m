// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTMessageAbstract.h"
#import "OCTMessageText.h"
#import "OCTMessageFile.h"
#import "OCTMessageCall.h"
#import "OCTPersonTextPlace.h"

const NSUInteger kOCTMostEarlierVersions = 20;
const NSUInteger kOCTMostEarlierVersionsBytes = 32 * 1024;
/// The most bytes a string of the database takes (Realm's Table::max_string_size): it throws past them, in the middle
/// of the write. Only the versions of a note of Saved Messages of many megabytes come near.
static const NSUInteger kMostBytesOfString = 0xFFFFF8 - 9;

/// The keys of a version in earlierVersionsJSON.
static NSString *const kVersionPlace = @"n";
static NSString *const kVersionText = @"t";
static NSString *const kVersionWritten = @"at";
static NSString *const kVersionFirst = @"o";

@interface OCTMessageAbstract ()

@end

/// KHANDAQ (MSG-47): whether `message` is a text of a person in a chat with them. A row of a group names no contact,
/// but for a text of a member that came back from a backup: it names its author's key there and has no peer
/// (ProfileBackupRestore). Its text keeps that key, as the text of every member does (OCTMessageText
/// groupSenderPubkey), and no text of a person keeps one; so it is dated as a text of a group is (MSG-35,
/// docs/MESSAGE-TIME-AND-EDITS.md 2.5), never by the rule of a person's text.
static BOOL OCTIsTextOfPerson(OCTMessageAbstract *message)
{
    return message.senderUniqueIdentifier.length > 0 && message.groupSenderPeerId == 0 && ! message.groupHistorySync
           && ! message.groupSystemMessage && message.messageText != nil
           && message.messageText.groupSenderPubkey.length == 0;
}

@implementation OCTMessageAbstract

#pragma mark -  Class methods

/// KHANDAQ (task 48 C1, 23.12.2026): the messages of a chat are found by an index of their chat. Without it, a query of
/// one chat (its screen, a text that comes in and its dedup) compared the chat of every message of the history, again
/// after each write of a message. No version of the schema goes with it: an index needs no migration (Realm Core,
/// ObjectStore::needs_migration), so Realm adds it as it opens a profile of the same version, and a build without it
/// takes it off the same way and opens the profile as before (OldProfileMigrationTests).
/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 35, 44 and 46): and by an index of their topic, so that the
/// rows of one topic (its screen, its latest row in the list, its unread count) are found without comparing the place of
/// every row of the group; a topic id is 16 hex digits, General (nil) is read through the chat's index. No version of the
/// schema either, for the same reason (ForumTopicIndexTests open a profile of version 58 without it).
+ (NSArray *)indexedProperties
{
    return @[@"chatUniqueIdentifier", @"forumTopic"];
}

#pragma mark -  Public

- (NSDate *)date
{
    if (self.dateInterval <= 0) {
        return nil;
    }

    return [NSDate dateWithTimeIntervalSince1970:self.dateInterval];
}

- (BOOL)isOutgoing
{
    if (self.groupSystemMessage) {
        return NO;
    }

    // KHANDAQ (audit F-6): a history-synced row is by definition someone else's message (the sync
    // handler drops packets carrying our own pubkey). Its groupSenderPeerId is 0 whenever the author
    // is not in our roster at insert time — offline, already left, or an outright forged pubkey — and
    // the peer-id test below then rendered that message as OUR OWN outgoing bubble, which also made it
    // look editable / deletable-for-everyone by us.
    if (self.groupHistorySync) {
        return NO;
    }

    if (self.groupSenderPeerId > 0) {
        return NO;
    }

    return (self.senderUniqueIdentifier == nil);
}

- (NSTimeInterval)outgoingSentDateInterval
{
    return (self.sortTimestamp > 0) ? self.sortTimestamp : self.dateInterval;
}

- (NSTimeInterval)shownDateInterval
{
    const BOOL ours = [self isOutgoing];
    const NSTimeInterval sent = MAX(0.0, ours ? self.dateInterval : self.tssent);
    const NSTimeInterval came = ours ? 0.0 : MAX(0.0, self.dateInterval);

    if (ours || came == 0) {
        return sent > 0 ? sent : came;
    }
    // KHANDAQ (MSG-47, rule 2): a text of a person that stands where it came, never more than the window before it came.
    if (sent > 0 && self.sortTimestamp == self.dateInterval && OCTIsTextOfPerson(self)) {
        return MIN(came, MAX(sent, came - kOCTLiveTextWindow));
    }
    return sent > 0 ? MIN(sent, came) : came;
}

- (NSTimeInterval)replyDateInterval
{
    if (OCTIsTextOfPerson(self)) {
        return (self.tssent > 0) ? self.tssent : self.dateInterval;
    }
    return [self shownDateInterval];
}

- (NSTimeInterval)wordsDateInterval
{
    return (self.edited && self.editedTimestamp > 0) ? self.editedTimestamp : [self shownDateInterval];
}

- (void)applyEditWithText:(NSString *)text editedAt:(NSTimeInterval)editedAt
{
    NSString *replaced = self.messageText.text;

    if (replaced.length > 0 && ! [replaced isEqualToString:text]) {
        [self keepEarlierVersion:replaced];
    }

    // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 2): new words drop the signature their author
    // sent of the old ones; the author's signature of the new words, right after the edit, is kept again.
    if (! [replaced isEqualToString:text]) {
        self.messageText.authorSigTs = 0;
        self.messageText.authorSig = nil;
    }

    self.messageText.text = text;
    self.edited = YES;
    self.editedTimestamp = editedAt;
}

+ (NSArray<RLMSortDescriptor *> *)chatOrderSortDescriptorsAscending:(BOOL)ascending
{
    return @[
        [RLMSortDescriptor sortDescriptorWithKeyPath:@"sortTimestamp" ascending:ascending],
        [RLMSortDescriptor sortDescriptorWithKeyPath:@"dateInterval" ascending:ascending],
    ];
}

- (NSString *)description
{
    NSString *string = nil;

    if (self.messageText) {
        string = [self.messageText description];
    }
    else if (self.messageFile) {
        string = [self.messageFile description];
    }
    else if (self.messageCall) {
        string = [self.messageCall description];
    }

    return [NSString stringWithFormat:@"OCTMessageAbstract with date %@, %@", self.date, string];
}

#pragma mark -  Private

/// Keeps `text`, the words the message has now, as its newest earlier version, within the bounds.
- (void)keepEarlierVersion:(NSString *)text
{
    NSMutableArray<NSDictionary *> *versions = [[self earlierVersions] mutableCopy];
    NSMutableDictionary *version = [NSMutableDictionary dictionary];

    version[kVersionPlace] = @([versions.lastObject[kVersionPlace] integerValue] + 1);
    version[kVersionText] = text;
    version[kVersionWritten] = @([self wordsDateInterval]);
    if (! self.edited) {
        version[kVersionFirst] = @YES;
    }
    [versions addObject:version];

    [versions removeObjectsAtIndexes:[OCTMessageAbstract indexesPastBoundsOfVersions:versions]];

    NSData *json = [NSJSONSerialization dataWithJSONObject:versions options:0 error:nil];
    while (json.length > kMostBytesOfString) {
        [versions removeObjectAtIndex:0];
        json = [NSJSONSerialization dataWithJSONObject:versions options:0 error:nil];
    }

    if (json) {
        self.earlierVersionsJSON = [[NSString alloc] initWithData:json encoding:NSUTF8StringEncoding];
    }
}

/// The versions kept, the oldest first; none for a value that is no list of them.
- (NSArray<NSDictionary *> *)earlierVersions
{
    NSData *json = [self.earlierVersionsJSON dataUsingEncoding:NSUTF8StringEncoding];
    NSArray *stored = json.length > 0 ? [NSJSONSerialization JSONObjectWithData:json options:0 error:nil] : nil;

    if (! [stored isKindOfClass:[NSArray class]]) {
        return @[];
    }

    NSPredicate *whole = [NSPredicate predicateWithBlock:^BOOL (id version, NSDictionary *bindings) {
        return [version isKindOfClass:[NSDictionary class]]
               && [version[kVersionPlace] isKindOfClass:[NSNumber class]]
               && [version[kVersionText] isKindOfClass:[NSString class]];
    }];
    return [stored filteredArrayUsingPredicate:whole];
}

/// Which of `versions`, the oldest first, go so that the rest keep within kOCTMostEarlierVersions and
/// kOCTMostEarlierVersionsBytes: the oldest go first, never the message's first words nor the newest.
+ (NSIndexSet *)indexesPastBoundsOfVersions:(NSArray<NSDictionary *> *)versions
{
    NSUInteger count = versions.count;
    NSUInteger bytes = 0;

    for (NSDictionary *version in versions) {
        bytes += [version[kVersionText] lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    }

    NSMutableIndexSet *gone = [NSMutableIndexSet indexSet];

    for (NSUInteger index = 0; index + 1 < versions.count; index++) {
        if (count <= kOCTMostEarlierVersions && bytes <= kOCTMostEarlierVersionsBytes) {
            break;
        }
        if ([versions[index][kVersionFirst] boolValue]) {
            continue;
        }
        [gone addIndex:index];
        count--;
        bytes -= [versions[index][kVersionText] lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    }

    return gone;
}

@end
