// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTMessageText.h"

@interface OCTMessageText ()

@end

@implementation OCTMessageText

#pragma mark -  Class methods

/// KHANDAQ (task 48 B, 24.12.2026): messageId, the id of a text, is indexed too. Whether a group keeps a text of an id
/// (the dedup of every text that comes in, #114) compared the id of each text of its chat, to answer no for a new text;
/// now -[OCTRealmManager anyTextHasMessageId:] answers that through the index first. No version of the schema goes
/// with it, as with the index of the chat of a message (OCTMessageAbstract): an index needs no migration, so Realm adds
/// it as it opens a profile of the same version, and a build without it takes it off the same way
/// (OldProfileMigrationTests).
+ (NSArray *)indexedProperties {
    return @[@"msgv3HashHex", @"isDelivered", @"sentPush", @"messageId"];
}

#pragma mark -  Public

- (NSString *)description
{
    NSString *description = [super description];

    const NSUInteger maxSymbols = 3;
    NSString *text = self.text.length > maxSymbols ? ([self.text substringToIndex:maxSymbols]) : @"";

    return [description stringByAppendingFormat:@"OCTMessageText %@..., length %lu", text, (unsigned long)self.text.length];
}

@end
