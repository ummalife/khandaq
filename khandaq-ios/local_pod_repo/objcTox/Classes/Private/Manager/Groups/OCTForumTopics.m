// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopics.h"

@implementation OCTForumTopics

- (instancetype)initWithPlatform:(id<OCTForumTopicsPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
    }
    return self;
}

- (BOOL)takeEventOfRow:(nullable OCTMessageAbstract *)row inChat:(nullable OCTChat *)chat own:(BOOL)own
{
    return NO;
}

@end
