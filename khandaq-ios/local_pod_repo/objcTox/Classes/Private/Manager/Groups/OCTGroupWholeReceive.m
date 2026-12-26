// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupWholeReceive.h"

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the live path of the wholes of a group, as Android's
/// GroupWholeReceive. Not yet: it takes no map, holds no text and tells the app of nothing.
@implementation OCTGroupWholeReceive

- (instancetype)initWithPlatform:(id<OCTGroupWholeReceivePlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
    }
    return self;
}

- (void)map:(NSData *)data groupId:(NSString *)groupId fromMember:(NSString *)member
{
}

- (BOOL)takesText:(NSString *)words groupId:(NSString *)groupId fromMember:(NSString *)member
{
    return NO;
}

- (void)text:(NSString *)words row:(NSString *)row groupId:(NSString *)groupId fromMember:(NSString *)member
{
}

- (BOOL)holdsRow:(nullable NSString *)row
{
    return NO;
}

- (void)ends
{
}

@end
