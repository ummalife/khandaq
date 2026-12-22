// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTOnlineSeen.h"
#import "OCTOnlineSeenSenders.h"
#import "OCTLogging.h"
#import "OCTNgcKeyValue.h"
#import "OCTRealmManager.h"

#import <Realm/Realm.h>

const uint8_t kOCTOnlineSeenContactPacketId = 163;
const uint8_t kOCTOnlineSeenMemberPacketId = 0x72;
NSString *const kOCTOnlineSeenEveryone = @"everyone";
NSString *const kOCTOnlineSeenContacts = @"contacts";
NSString *const kOCTOnlineSeenNobody = @"nobody";
NSNotificationName const kOCTOnlineSeenChangedNotification = @"kOCTOnlineSeenChangedNotification";
NSString *const kOCTOnlineSeenBeforeKey = @"before";
NSString *const kOCTOnlineSeenAfterKey = @"after";

/// The rows of the profile's table of keys and values (12.5, rule 5): the setting, its mark and the time of a restore.
static NSString *const kOCTOnlineSeenSettingKey = @"kqonline_seen";
static NSString *const kOCTOnlineSeenChangedKey = @"kqonline_changed";
static NSString *const kOCTOnlineSeenRestoredKey = @"kqonline_restored";
/// 12.9, rule 5: the store says that the file below stands in the folder of the profile.
static NSString *const kOCTOnlineSeenFileKey = @"kqonline_file";
static NSString *const kOCTOnlineSeenFileName = @"kq-online-seen-here";
/// 12.9, rule 6: a Tox save moved into a new folder says so by this file until the profile first opens.
static NSString *const kOCTOnlineSeenImportedFileName = @"kq-online-seen-imported";

static const uint8_t kOCTOnlineSeenDoNotShow = 0x01;
static const uint8_t kOCTOnlineSeenContactHeader[] = {163, 0x4B, 0x51, 0x01};
static const uint8_t kOCTOnlineSeenMemberHeader[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x72};

@implementation OCTOnlineSeen

#pragma mark - The setting

+ (NSString *)settingOf:(id)value
{
    if (! [value isKindOfClass:[NSString class]]) {
        return kOCTOnlineSeenEveryone;
    }
    for (NSString *setting in @[kOCTOnlineSeenEveryone, kOCTOnlineSeenContacts, kOCTOnlineSeenNobody]) {
        if ([value isEqualToString:setting]) {
            return setting;
        }
    }
    return kOCTOnlineSeenEveryone;
}

+ (BOOL)asksContacts:(NSString *)setting
{
    return [setting isEqualToString:kOCTOnlineSeenNobody];
}

+ (BOOL)asksMembers:(NSString *)setting
{
    return [setting isEqualToString:kOCTOnlineSeenContacts] || [setting isEqualToString:kOCTOnlineSeenNobody];
}

#pragma mark - The packets

+ (NSData *)packetWithHeader:(const uint8_t *)header size:(size_t)size asks:(BOOL)asks
{
    NSMutableData *packet = [NSMutableData dataWithBytes:header length:size];
    const uint8_t flags = asks ? kOCTOnlineSeenDoNotShow : 0;
    [packet appendBytes:&flags length:1];
    return [packet copy];
}

+ (NSData *)contactPacketForSetting:(NSString *)setting
{
    return [self packetWithHeader:kOCTOnlineSeenContactHeader
                             size:sizeof(kOCTOnlineSeenContactHeader)
                             asks:[self asksContacts:setting]];
}

+ (NSData *)memberPacketForSetting:(NSString *)setting
{
    return [self packetWithHeader:kOCTOnlineSeenMemberHeader
                             size:sizeof(kOCTOnlineSeenMemberHeader)
                             asks:[self asksMembers:setting]];
}

/// Bit 0 of a packet of exactly `size` + 1 bytes that starts with `header`; nil for anything else.
+ (NSNumber *)readBytes:(const uint8_t *)bytes length:(size_t)length header:(const uint8_t *)header size:(size_t)size
{
    if (bytes == NULL || length != size + 1 || memcmp(bytes, header, size) != 0) {
        return nil;
    }
    return @((bytes[size] & kOCTOnlineSeenDoNotShow) != 0);
}

+ (NSNumber *)contactAsksFromBytes:(const uint8_t *)bytes length:(size_t)length
{
    return [self readBytes:bytes length:length header:kOCTOnlineSeenContactHeader size:sizeof(kOCTOnlineSeenContactHeader)];
}

+ (NSNumber *)contactAsksFromData:(NSData *)data
{
    return [self contactAsksFromBytes:data.bytes length:data.length];
}

+ (NSNumber *)memberAsksFromData:(NSData *)data
{
    return [self readBytes:data.bytes length:data.length header:kOCTOnlineSeenMemberHeader size:sizeof(kOCTOnlineSeenMemberHeader)];
}

#pragma mark - What the profile keeps

+ (NSString *)settingIn:(OCTRealmManager *)realmManager
{
    return [self settingOf:[realmManager ngcValueForKey:kOCTOnlineSeenSettingKey]];
}

+ (BOOL)changedIn:(OCTRealmManager *)realmManager
{
    return [[realmManager ngcValueForKey:kOCTOnlineSeenChangedKey] isEqualToString:@"1"];
}

+ (NSTimeInterval)restoredAtIn:(OCTRealmManager *)realmManager
{
    return MAX(0, [[realmManager ngcValueForKey:kOCTOnlineSeenRestoredKey] doubleValue]);
}

+ (NSString *)choose:(NSString *)setting in:(OCTRealmManager *)realmManager
{
    NSString *after = [self settingOf:setting];
    NSString *before = [self settingIn:realmManager];
    if ([after isEqualToString:before]) {
        return nil;
    }
    [realmManager setNgcValue:after forKey:kOCTOnlineSeenSettingKey];
    [realmManager setNgcValue:@"1" forKey:kOCTOnlineSeenChangedKey];
    OCTLogInfo(@"online seen: the setting changed, contacts asked %d, members asked %d",
               [self asksContacts:after], [self asksMembers:after]);
    return before;
}

/// The row `key` of the table of keys and values in `realm`, inside the caller's write transaction.
+ (void)putValue:(NSString *)value forKey:(NSString *)key inRealm:(RLMRealm *)realm
{
    OCTNgcKeyValue *row = [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key];
    if (row) {
        row.value = value;
    }
    else {
        row = [OCTNgcKeyValue new];
        row.uniqueIdentifier = key;
        row.value = value;
        [realm addObject:row];
    }
}

+ (NSString *)timeOf:(NSDate *)date
{
    return [NSString stringWithFormat:@"%.3f", date.timeIntervalSince1970];
}

+ (void)restoreSetting:(NSString *)setting at:(NSDate *)date inRealm:(RLMRealm *)realm
{
    if (setting != nil) {
        [self putValue:[self settingOf:setting] forKey:kOCTOnlineSeenSettingKey inRealm:realm];
    }
    [self putValue:@"1" forKey:kOCTOnlineSeenChangedKey inRealm:realm];
    [self putValue:[self timeOf:date] forKey:kOCTOnlineSeenRestoredKey inRealm:realm];
}

+ (void)markRestoredAt:(NSDate *)date in:(OCTRealmManager *)realmManager
{
    [realmManager setNgcValue:@"1" forKey:kOCTOnlineSeenChangedKey];
    [realmManager setNgcValue:[self timeOf:date] forKey:kOCTOnlineSeenRestoredKey];
}

/// An empty file at `path` that an iCloud or Finder backup leaves out.
+ (BOOL)putFileAt:(NSString *)path
{
    if (! [[NSData data] writeToFile:path options:NSDataWritingAtomic error:nil]) {
        return NO;
    }
    return [[NSURL fileURLWithPath:path] setResourceValue:@YES forKey:NSURLIsExcludedFromBackupKey error:nil];
}

+ (BOOL)checkBackupRestoreIn:(OCTRealmManager *)realmManager directory:(NSString *)directory now:(NSDate *)now
{
    if (directory.length == 0) {
        return NO;
    }
    NSString *path = [directory stringByAppendingPathComponent:kOCTOnlineSeenFileName];
    const BOOL said = [[realmManager ngcValueForKey:kOCTOnlineSeenFileKey] isEqualToString:@"1"];
    if (said && [[NSFileManager defaultManager] fileExistsAtPath:path]) {
        return NO;
    }
    // The file before the writing: an app killed between the two is no restore at its next start.
    const BOOL put = [self putFileAt:path];
    if (! said) {
        if (put) {
            [realmManager setNgcValue:@"1" forKey:kOCTOnlineSeenFileKey];
        }
        return NO;
    }
    [self markRestoredAt:now in:realmManager];
    OCTLogInfo(@"online seen: the profile came back from a backup of the phone, the setting goes to all again");
    return YES;
}

+ (BOOL)noteImportIn:(NSString *)directory at:(NSDate *)date
{
    NSData *time = [[self timeOf:date] dataUsingEncoding:NSUTF8StringEncoding];
    return [time writeToFile:[directory stringByAppendingPathComponent:kOCTOnlineSeenImportedFileName]
                     options:NSDataWritingAtomic
                       error:nil];
}

+ (BOOL)takeImportIn:(OCTRealmManager *)realmManager directory:(NSString *)directory
{
    if (directory.length == 0) {
        return NO;
    }
    NSString *path = [directory stringByAppendingPathComponent:kOCTOnlineSeenImportedFileName];
    NSData *data = [NSData dataWithContentsOfFile:path];
    if (data == nil) {
        return NO;
    }
    NSString *text = [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding];
    const NSTimeInterval time = text.doubleValue;
    [self markRestoredAt:(time > 0 ? [NSDate dateWithTimeIntervalSince1970:time] : [NSDate date]) in:realmManager];
    [[NSFileManager defaultManager] removeItemAtPath:path error:nil];
    OCTLogInfo(@"online seen: a Tox save moved in, the setting goes to all again");
    return YES;
}

@end

@implementation OCTOnlineSeenMember

- (instancetype)initWithAsks:(BOOL)asks contactAsks:(NSNumber *)contactAsks contactOnline:(BOOL)contactOnline
{
    self = [super init];
    if (self) {
        _asks = asks;
        _contactAsks = contactAsks;
        _contactOnline = contactAsks != nil && contactOnline;
    }
    return self;
}

- (BOOL)isEqual:(id)object
{
    if (! [object isKindOfClass:[OCTOnlineSeenMember class]]) {
        return NO;
    }
    OCTOnlineSeenMember *other = object;
    return other.asks == self.asks && other.contactOnline == self.contactOnline
        && (other.contactAsks == self.contactAsks || [other.contactAsks isEqual:self.contactAsks]);
}

- (NSUInteger)hash
{
    return (self.asks ? 1 : 0) + (self.contactOnline ? 2 : 0) + (self.contactAsks == nil ? 0 : (self.contactAsks.boolValue ? 4 : 8));
}

@end
