// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTBeginCaption.h"

const NSUInteger kOCTBeginFieldHeader = 3;
const uint8_t kOCTBeginFieldCaption = 0x01;
const NSUInteger kOCTBeginCaptionMostMessages = 14;
const NSUInteger kOCTBeginCaptionMessageMostBytes = 1372;
const uint8_t kOCTBeginTailKindNone = 0x00;
const NSUInteger kOCTBeginTailMostBytes = 15 + 12288;
const NSUInteger kOCTBeginV2MostBytes = 37000;

// KHANDAQ (GRP-37): declared as the reader iOS had, which read no field of a BEGIN: no caption, none waiting.

@interface OCTBeginCaption ()
@property (nonatomic, copy, readwrite) NSArray<NSData *> *messages;
@property (nonatomic, copy, readwrite) NSArray<NSString *> *texts;
@property (nonatomic, copy, readwrite) NSData *tailSha256;
@end

@implementation OCTBeginCaption

+ (NSUInteger)fieldsOffsetOfBegin:(NSData *)begin
{
    return NSNotFound;
}

+ (NSDictionary<NSNumber *, NSData *> *)fieldsOfData:(NSData *)data
{
    return @{};
}

+ (nullable NSArray<NSData *> *)messagesOfCaptionValue:(NSData *)value
{
    return nil;
}

+ (nullable OCTBeginCaption *)captionOfBegin:(NSData *)begin
{
    return nil;
}

+ (nullable OCTBeginCaption *)captionOfRecordWithFileId:(NSData *)fileId name:(NSData *)name tail:(NSData *)tail
{
    return nil;
}

+ (NSArray<NSNumber *> *)rowTimesMsOfFileRowMs:(int64_t)fileRowMs count:(NSUInteger)count
{
    return @[];
}

@end

@implementation OCTBeginCaptions

- (void)noteCaption:(OCTBeginCaption *)caption
          fileIdHex:(NSString *)fileIdHex
            fromKey:(NSString *)fromKey
           groupKey:(NSString *)groupKey
              nowMs:(int64_t)nowMs
{
}

- (nullable OCTBeginCaption *)captionOfFileIdHex:(NSString *)fileIdHex
                                         fromKey:(NSString *)fromKey
                                        groupKey:(NSString *)groupKey
                                           nowMs:(int64_t)nowMs
{
    return nil;
}

- (NSUInteger)countAtMs:(int64_t)nowMs
{
    return 0;
}

@end
