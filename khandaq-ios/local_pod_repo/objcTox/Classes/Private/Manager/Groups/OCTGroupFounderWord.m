// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupFounderWord.h"

const NSTimeInterval kOCTGroupFounderWordWaitSeconds = 10 * 60;
const NSUInteger kOCTGroupFounderWordNonceDraws = 16;

@implementation OCTGroupFounderWord

- (instancetype)initWithPlatform:(id<OCTGroupFounderWordPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
    }
    return self;
}

- (BOOL)packet:(nullable NSData *)data friendNumber:(OCTToxFriendNumber)friendNumber
{
    return NO;
}

- (void)answeredContact:(nullable NSString *)contactKey subject:(nullable NSData *)subject yes:(BOOL)yes
{
}

- (void)contactWent:(nullable NSString *)contactKey
{
}

- (void)peerCameGroupNumber:(uint32_t)groupNumber
{
}

- (void)groupGoneChatId:(nullable NSString *)chatIdHex
{
}

- (BOOL)standsForChatId:(nullable NSString *)chatIdHex
{
    return NO;
}

- (void)askChatId:(nullable NSString *)chatIdHex
           member:(nullable NSString *)memberKey
             role:(NSInteger)role
           answer:(void (^)(OCTGroupFounderWordOutcome outcome))answer
{
}

@end
