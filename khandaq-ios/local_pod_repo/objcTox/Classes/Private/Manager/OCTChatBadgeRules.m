// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTChatBadgeRules.h"

static OCTChatBadgeNamesUs gNamesUs;
static OCTChatBadgeIsBlocked gIsBlocked;

@implementation OCTChatBadgeRules

+ (OCTChatBadgeNamesUs)namesUs
{
    @synchronized(self) {
        return gNamesUs;
    }
}

+ (void)setNamesUs:(OCTChatBadgeNamesUs)namesUs
{
    @synchronized(self) {
        gNamesUs = [namesUs copy];
    }
}

+ (OCTChatBadgeIsBlocked)isBlocked
{
    @synchronized(self) {
        return gIsBlocked;
    }
}

+ (void)setIsBlocked:(OCTChatBadgeIsBlocked)isBlocked
{
    @synchronized(self) {
        gIsBlocked = [isBlocked copy];
    }
}

+ (BOOL)isBlockedKey:(NSString *)key
{
    OCTChatBadgeIsBlocked isBlocked = [self isBlocked];
    if (! isBlocked || key.length == 0) {
        return NO;
    }
    return isBlocked(key);
}

+ (BOOL)reactionCountsOnOurs:(BOOL)ours fromUs:(BOOL)fromUs blocked:(BOOL)blocked
{
    return ours && ! fromUs && ! blocked;
}

+ (BOOL)mentionsUsInGroup:(BOOL)group
                     ours:(BOOL)ours
                isPrivate:(BOOL)isPrivate
            authorBlocked:(BOOL)authorBlocked
                  namesUs:(BOOL)namesUs
{
    return group && ! ours && ! isPrivate && ! authorBlocked && namesUs;
}

+ (BOOL)text:(NSString *)text namesOneOf:(NSArray<NSString *> *)ourKeys
{
    OCTChatBadgeNamesUs namesUs = [self namesUs];
    if (! namesUs || text.length == 0 || ourKeys.count == 0) {
        return NO;
    }
    return namesUs(text, ourKeys);
}

+ (OCTChatBadgeMentionEdit)mentionAfterEditListed:(BOOL)listed unseen:(BOOL)unseen mentionsUsNow:(BOOL)mentionsUsNow
{
    if (listed && ! mentionsUsNow) {
        return OCTChatBadgeMentionEditDrop;
    }
    if (! listed && unseen && mentionsUsNow) {
        return OCTChatBadgeMentionEditAdd;
    }
    return OCTChatBadgeMentionEditNone;
}

@end
