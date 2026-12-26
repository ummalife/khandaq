// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupWholeReceiver.h"

const NSUInteger kOCTGroupWholeReceiverMapsPerMember = 8;
const NSUInteger kOCTGroupWholeReceiverMapsPerGroup = 64;
const int64_t kOCTGroupWholeReceiverMapWaitMs = 60000;

@interface OCTGroupWholeNotice ()

- (instancetype)initWithAt:(int64_t)at
                      rows:(NSArray<NSString *> *)rows
                     words:(nullable NSString *)words
                       map:(nullable NSData *)map NS_DESIGNATED_INITIALIZER;

@end

@implementation OCTGroupWholeNotice

- (instancetype)initWithAt:(int64_t)at
                      rows:(NSArray<NSString *> *)rows
                     words:(nullable NSString *)words
                       map:(nullable NSData *)map
{
    self = [super init];
    if (self) {
        _at = at;
        _rows = [rows copy];
        _words = [words copy];
        _map = [map copy];
    }
    return self;
}

@end

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): not yet; each text is a message of its own, as before.
@implementation OCTGroupWholeReceiver

- (instancetype)initWithGroupId:(NSString *)groupId signingKey:(OCTGroupWholeSigningKeyBlock)signingKey
{
    return [super init];
}

- (NSArray<OCTGroupWholeNotice *> *)map:(nullable NSData *)data fromMember:(nullable NSString *)member at:(int64_t)at
{
    return @[];
}

- (NSArray<OCTGroupWholeNotice *> *)text:(NSData *)words
                                     row:(NSString *)row
                              fromMember:(nullable NSString *)member
                                      at:(int64_t)at
{
    return @[[[OCTGroupWholeNotice alloc] initWithAt:at rows:@[row ?: @""] words:nil map:nil]];
}

- (NSArray<OCTGroupWholeNotice *> *)tick:(int64_t)now
{
    return @[];
}

- (NSArray<OCTGroupWholeNotice *> *)ends:(int64_t)now
{
    return @[];
}

- (int64_t)firstEnd
{
    return -1;
}

@end
