// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopicRules.h"

// KHANDAQ (GRP-16, red before the code): the constants and the shapes are here; every rule returns what fails and
// names itself, until the code comes.

NSString *const kOCTForumTopicBlockPrefix = @"[KQ|t|";
NSString *const kOCTForumTopicEventPrefix = @"[KQ|tc|";
const NSUInteger kOCTForumTopicIdDigits = 16;
const NSUInteger kOCTForumTopicTitleMaxBytes = 128;
const NSUInteger kOCTForumTopicIconMaxBytes = 64;
const NSUInteger kOCTForumTopicAtMaxDigits = 20;

NSString *const kOCTForumTopicOpNew = @"new";
NSString *const kOCTForumTopicOpEdit = @"edit";
NSString *const kOCTForumTopicOpClose = @"close";
NSString *const kOCTForumTopicOpOpen = @"open";

NSString *const kOCTForumTopicNone = @"none";
NSString *const kOCTForumTopicGeneral = @"general";

@implementation OCTForumTopicBlock

- (instancetype)initWithTopic:(NSString *)topic reason:(NSString *)reason rest:(NSString *)rest
{
    self = [super init];
    if (self) {
        _topic = [topic copy];
        _reason = [reason copy];
        _rest = [rest copy];
    }
    return self;
}

@end

@implementation OCTForumTopicEvent

- (instancetype)initWithTopic:(NSString *)topic op:(NSString *)op at:(uint64_t)at icon:(NSString *)icon title:(NSString *)title
{
    self = [super init];
    if (self) {
        _topic = [topic copy];
        _op = [op copy];
        _at = at;
        _icon = [icon copy];
        _title = [title copy];
    }
    return self;
}

@end

@implementation OCTForumTopicEventRead

- (instancetype)initWithEvent:(OCTForumTopicEvent *)event reason:(NSString *)reason
{
    self = [super init];
    if (self) {
        _event = event;
        _reason = [reason copy];
    }
    return self;
}

@end

@implementation OCTForumTopicMessage
@end

@implementation OCTForumTopicRules

+ (OCTForumTopicBlock *)readBlock:(NSString *)text
{
    return [[OCTForumTopicBlock alloc] initWithTopic:nil reason:@"rule 4 is not here yet" rest:text ?: @""];
}

+ (NSString *)withoutBlock:(NSString *)text
{
    return text;
}

+ (NSString *)writeBlockOfTopic:(NSString *)topic text:(NSString *)text
{
    return nil;
}

+ (BOOL)isTopicId:(NSString *)identifier
{
    return NO;
}

+ (BOOL)findsOutsideBlock:(NSString *)text needle:(NSString *)needle
{
    return YES;
}

+ (OCTForumTopicEventRead *)readEvent:(NSString *)text
{
    return [[OCTForumTopicEventRead alloc] initWithEvent:nil reason:@"rule 7 is not here yet"];
}

+ (NSString *)writeEventOfTopic:(NSString *)topic
                             op:(NSString *)op
                             at:(uint64_t)at
                           icon:(NSString *)icon
                          title:(NSString *)title
                       sentence:(NSString *)sentenceTemplate
                        unnamed:(NSString *)unnamed
                      heldTitle:(NSString *)heldTitle
{
    return nil;
}

+ (NSString *)sentence:(NSString *)sentenceTemplate title:(NSString *)title unnamed:(NSString *)unnamed
{
    return @"rule 6 is not here yet";
}

+ (BOOL)opNames:(NSString *)op
{
    return NO;
}

+ (BOOL)iconOk:(NSString *)icon
{
    return NO;
}

+ (NSString *)titleOfBytes:(NSData *)raw
{
    return nil;
}

+ (BOOL)validUtf8:(NSData *)bytes
{
    return NO;
}

+ (NSString *)base64url:(NSData *)raw
{
    return @"";
}

+ (NSData *)dataOfBase64url:(NSString *)text
{
    return nil;
}

+ (NSString *)fileTopicOfId:(NSString *)fileIdHex inGroup:(BOOL)group
{
    return nil;
}

+ (NSString *)standsIn:(OCTForumTopicMessage *)message
{
    return @"rule 33 is not here yet";
}

@end
