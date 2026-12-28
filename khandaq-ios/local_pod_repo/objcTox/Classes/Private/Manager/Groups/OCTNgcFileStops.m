// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNgcFileStops.h"

const NSUInteger kOCTNgcFileStopsFilesMost = 64;
const NSUInteger kOCTNgcFileStopsMembersMost = 512;
const NSUInteger kOCTNgcFileStopsAnswersMost = 256;
const uint64_t kOCTNgcFileStopsAnswerGapMs = 5000;

@interface OCTNgcFileStops ()
/// The members that stopped each file, by the file's key in lower case, the members' in upper case; and the keys of
/// the files, the least used first. Guarded by the object.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableSet<NSString *> *> *files;
@property (nonatomic, strong) NSMutableArray<NSString *> *fileOrder;
/// When a BEGIN of a file from a member was answered last, in ms, by "file|MEMBER"; and those keys, the least used
/// first. Guarded by the object.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *answers;
@property (nonatomic, strong) NSMutableArray<NSString *> *answerOrder;
@end

/// `key` was used: it goes to the end of `order`. Under the lock of the object.
static void OCTNgcFileStopsUse(NSMutableArray<NSString *> *order, NSString *key)
{
    [order removeObject:key];
    [order addObject:key];
}

@implementation OCTNgcFileStops

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _files = [NSMutableDictionary new];
    _fileOrder = [NSMutableArray new];
    _answers = [NSMutableDictionary new];
    _answerOrder = [NSMutableArray new];

    return self;
}

/// The members that stopped the file of `fileKey`, nil for none; a look is a use. Under the lock of the object.
- (nullable NSMutableSet<NSString *> *)membersOfFileKey:(NSString *)fileKey
{
    NSMutableSet<NSString *> *members = self.files[fileKey];
    if (members) {
        OCTNgcFileStopsUse(self.fileOrder, fileKey);
    }
    return members;
}

- (BOOL)stopFile:(nullable NSString *)file member:(nullable NSString *)member
{
    if (file.length == 0 || member.length == 0) {
        return NO;
    }
    NSString *fileKey = file.lowercaseString;
    NSString *memberKey = member.uppercaseString;

    @synchronized (self) {
        NSMutableSet<NSString *> *members = [self membersOfFileKey:fileKey];
        if (! members) {
            members = [NSMutableSet set];
            self.files[fileKey] = members;
            [self.fileOrder addObject:fileKey];
            while (self.fileOrder.count > kOCTNgcFileStopsFilesMost) {
                [self.files removeObjectForKey:self.fileOrder.firstObject];
                [self.fileOrder removeObjectAtIndex:0];
            }
        }
        if (members.count >= kOCTNgcFileStopsMembersMost || [members containsObject:memberKey]) {
            return NO;
        }
        [members addObject:memberKey];
        return YES;
    }
}

- (BOOL)asksFile:(nullable NSString *)file member:(nullable NSString *)member
{
    if (file.length == 0 || member.length == 0) {
        return NO;
    }
    NSString *fileKey = file.lowercaseString;
    NSString *memberKey = member.uppercaseString;

    @synchronized (self) {
        NSMutableSet<NSString *> *members = [self membersOfFileKey:fileKey];
        if (! [members containsObject:memberKey]) {
            return NO;
        }
        [members removeObject:memberKey];
        if (members.count == 0) {
            [self.files removeObjectForKey:fileKey];
            [self.fileOrder removeObject:fileKey];
        }
        return YES;
    }
}

- (BOOL)hasFile:(nullable NSString *)file member:(nullable NSString *)member
{
    if (file.length == 0 || member.length == 0) {
        return NO;
    }

    @synchronized (self) {
        return [[self membersOfFileKey:file.lowercaseString] containsObject:member.uppercaseString];
    }
}

- (BOOL)anyOfFile:(nullable NSString *)file
{
    if (file.length == 0) {
        return NO;
    }

    @synchronized (self) {
        return [self membersOfFileKey:file.lowercaseString].count > 0;
    }
}

- (BOOL)mayAnswerFile:(nullable NSString *)file member:(nullable NSString *)member atMs:(uint64_t)nowMs
{
    if (file.length == 0 || member.length == 0) {
        return NO;
    }
    NSString *key = [NSString stringWithFormat:@"%@|%@", file.lowercaseString, member.uppercaseString];

    @synchronized (self) {
        NSNumber *last = self.answers[key];
        if (last) {
            OCTNgcFileStopsUse(self.answerOrder, key);
            const uint64_t lastMs = last.unsignedLongLongValue;
            if (nowMs < lastMs || nowMs - lastMs < kOCTNgcFileStopsAnswerGapMs) {
                return NO;
            }
        }
        else {
            [self.answerOrder addObject:key];
        }
        self.answers[key] = @(nowMs);
        while (self.answerOrder.count > kOCTNgcFileStopsAnswersMost) {
            [self.answers removeObjectForKey:self.answerOrder.firstObject];
            [self.answerOrder removeObjectAtIndex:0];
        }
        return YES;
    }
}

@end
