// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupPasswordJoin.h"

NSString *const kOCTGroupInvitationCard = @"card";
NSString *const kOCTGroupInvitationTake = @"take";
NSString *const kOCTGroupInvitationTakeByItself = @"takeByItself";
NSString *const kOCTGroupInvitationLeave = @"leave";
NSString *const kOCTGroupInvitationJoinById = @"joinById";
NSString *const kOCTGroupInvitationRefuseTooLong = @"refuseTooLong";
NSString *const kOCTGroupInvitationRefuseEmpty = @"refuseEmpty";

/// Section 2, rule 1: what NGC takes.
static const NSUInteger kOCTGroupPasswordLimitBytes = 32;

@interface OCTGroupInvitationStep ()
@property (nonatomic, copy, readwrite) NSArray<NSString *> *actions;
@property (nonatomic, copy, readwrite, nullable) NSString *password;
@end

@implementation OCTGroupInvitationStep

+ (instancetype)stepWithActions:(NSArray<NSString *> *)actions password:(nullable NSString *)password
{
    OCTGroupInvitationStep *step = [OCTGroupInvitationStep new];
    step.actions = actions;
    step.password = password;
    return step;
}

@end

@implementation OCTGroupPasswordJoin

/// Section 2, rule 2: Unicode Zs, Zl and Zp, and U+0009 to U+000D (as the reference's is_space).
+ (NSCharacterSet *)passwordSpaces
{
    static NSCharacterSet *spaces;
    static dispatch_once_t once;

    dispatch_once(&once, ^{
        NSMutableCharacterSet *set = [NSMutableCharacterSet new];
        [set addCharactersInRange:NSMakeRange(0x09, 5)];   // U+0009 to U+000D
        [set addCharactersInRange:NSMakeRange(0x20, 1)];
        [set addCharactersInRange:NSMakeRange(0xA0, 1)];
        [set addCharactersInRange:NSMakeRange(0x1680, 1)];
        [set addCharactersInRange:NSMakeRange(0x2000, 11)]; // U+2000 to U+200A
        [set addCharactersInRange:NSMakeRange(0x2028, 2)];  // Zl, Zp
        [set addCharactersInRange:NSMakeRange(0x202F, 1)];
        [set addCharactersInRange:NSMakeRange(0x205F, 1)];
        [set addCharactersInRange:NSMakeRange(0x3000, 1)];
        spaces = [set copy];
    });

    return spaces;
}

+ (NSString *)cleanPassword:(NSString *)typed fits:(BOOL *)fits
{
    NSString *clean = [typed ?: @"" stringByTrimmingCharactersInSet:[self passwordSpaces]];

    if (fits) {
        *fits = [clean lengthOfBytesUsingEncoding:NSUTF8StringEncoding] <= kOCTGroupPasswordLimitBytes;
    }

    return clean;
}

- (OCTGroupInvitationStep *)invitedFrom:(NSString *)inviter
{
    if (self.waits) {
        // 9.5 and rule 8: the answer the join waits for, taken by itself with the password kept, once.
        OCTGroupInvitationStep *step = [OCTGroupInvitationStep stepWithActions:@[kOCTGroupInvitationTakeByItself]
                                                                      password:self.held ?: @""];
        self.waits = NO;
        self.inviter = inviter;
        self.line = nil;
        self.asks = NO;
        return step;
    }

    self.card = inviter;
    return [OCTGroupInvitationStep stepWithActions:@[kOCTGroupInvitationCard] password:nil];
}

- (OCTGroupInvitationStep *)joinTyped:(NSString *)typed
{
    // 9.1: Join (nothing typed), or Join with a password; white space only is Join.
    BOOL fits = YES;
    NSString *clean = typed ? [OCTGroupPasswordJoin cleanPassword:typed fits:&fits] : @"";

    if (! fits) {
        return [OCTGroupInvitationStep stepWithActions:@[kOCTGroupInvitationRefuseTooLong] password:nil];
    }

    NSString *password = clean.length > 0 ? clean : (self.held ?: @"");
    self.held = password.length > 0 ? password : nil;
    self.inviter = self.card;
    self.waits = NO;
    self.line = nil;
    self.asks = NO;

    return [OCTGroupInvitationStep stepWithActions:@[kOCTGroupInvitationTake] password:password];
}

- (void)refusedForPassword:(BOOL)password
{
    if (password) {
        // 9.2: never taken again by itself (rule 2); the password refused is dropped, the join waits no more.
        self.held = nil;
        self.waits = NO;
        self.line = nil;
        self.asks = YES;
    }
    else {
        self.asks = NO;
    }
}

- (OCTGroupInvitationStep *)enterTyped:(NSString *)typed
{
    // 9.3: a password is needed, as the group refused ours.
    BOOL fits = YES;
    NSString *clean = [OCTGroupPasswordJoin cleanPassword:typed fits:&fits];

    if (! fits) {
        return [OCTGroupInvitationStep stepWithActions:@[kOCTGroupInvitationRefuseTooLong] password:nil];
    }

    if (clean.length == 0) {
        return [OCTGroupInvitationStep stepWithActions:@[kOCTGroupInvitationRefuseEmpty] password:nil];
    }

    self.held = clean;
    self.waits = YES;
    self.line = self.inviter;
    self.asks = NO;

    return [OCTGroupInvitationStep stepWithActions:@[kOCTGroupInvitationLeave, kOCTGroupInvitationJoinById]
                                          password:clean];
}

- (void)reset
{
    self.held = nil;
    self.waits = NO;
    self.line = nil;
    self.asks = NO;
}

- (BOOL)keepsAnything
{
    return self.held.length > 0 || self.waits || self.asks || self.line.length > 0 || self.inviter.length > 0;
}

- (NSString *)serialized
{
    NSMutableDictionary<NSString *, id> *values = [NSMutableDictionary dictionary];

    if (self.held.length > 0) {
        values[@"held"] = self.held;
    }

    if (self.waits) {
        values[@"waits"] = @YES;
    }

    if (self.inviter.length > 0) {
        values[@"inviter"] = self.inviter;
    }

    if (self.line.length > 0) {
        values[@"line"] = self.line;
    }

    NSData *data = [NSJSONSerialization dataWithJSONObject:values options:NSJSONWritingSortedKeys error:nil];
    return data ? [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding] : @"{}";
}

+ (instancetype)fromSerialized:(NSString *)serialized
{
    OCTGroupPasswordJoin *join = [OCTGroupPasswordJoin new];
    NSData *data = [serialized dataUsingEncoding:NSUTF8StringEncoding];
    id object = data ? [NSJSONSerialization JSONObjectWithData:data options:0 error:nil] : nil;

    if (! [object isKindOfClass:[NSDictionary class]]) {
        return join;
    }

    NSDictionary *values = object;
    id held = values[@"held"];
    id waits = values[@"waits"];
    id inviter = values[@"inviter"];
    id line = values[@"line"];

    join.held = [held isKindOfClass:[NSString class]] && [held length] > 0 ? held : nil;
    join.waits = [waits isKindOfClass:[NSNumber class]] && [waits boolValue];
    join.inviter = [inviter isKindOfClass:[NSString class]] && [inviter length] > 0 ? inviter : nil;
    join.line = [line isKindOfClass:[NSString class]] && [line length] > 0 ? line : nil;

    return join;
}

@end
