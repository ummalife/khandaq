// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTRealmManager;
@class RLMRealm;

NS_ASSUME_NONNULL_BEGIN

/// KHANDAQ (PRS-02): the friend custom lossless packet of the request to a contact.
FOUNDATION_EXPORT const uint8_t kOCTOnlineSeenContactPacketId;
/// KHANDAQ (PRS-02): the id of the NGC custom packet of the request to a group, after its header and version 01.
FOUNDATION_EXPORT const uint8_t kOCTOnlineSeenMemberPacketId;
/// KHANDAQ (PRS-02): the three values of the setting, as the profile and its backup keep them.
FOUNDATION_EXPORT NSString *const kOCTOnlineSeenEveryone;
FOUNDATION_EXPORT NSString *const kOCTOnlineSeenContacts;
FOUNDATION_EXPORT NSString *const kOCTOnlineSeenNobody;
/// KHANDAQ (PRS-02): posted on the manager's notification center when the setting of the profile changed. userInfo:
/// the setting before (kOCTOnlineSeenBeforeKey) and after (kOCTOnlineSeenAfterKey).
FOUNDATION_EXPORT NSNotificationName const kOCTOnlineSeenChangedNotification;
FOUNDATION_EXPORT NSString *const kOCTOnlineSeenBeforeKey;
FOUNDATION_EXPORT NSString *const kOCTOnlineSeenAfterKey;
/// KHANDAQ (PRS-02, 12.5 rule 5): the rows of the profile's table of keys and values that keep the setting, its mark
/// `changed` ("1") and the time of the last restore (seconds since 1970, as text).
FOUNDATION_EXPORT NSString *const kOCTOnlineSeenSettingKey;
FOUNDATION_EXPORT NSString *const kOCTOnlineSeenChangedKey;
FOUNDATION_EXPORT NSString *const kOCTOnlineSeenRestoredKey;

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md sections 6 and 12; on Android OnlineSeenBy and OnlineAsks): who sees
 * that we are online, a setting of the profile, and the two packets that ask for it. Tox shows our connection to every
 * contact and to every member of our groups whatever a setting says, so this one asks the other Khandaq apps not to
 * show it: My contacts asks the members of groups, Nobody asks contacts and members, Everyone asks nobody.
 *
 *   to a contact   A3 | 4B 51 ("KQ") | 01 | flags              5 bytes, the friend custom lossless packet 163
 *   to a group     66 77 88 11 34 35 | 01 | 72 | flags         9 bytes, an NGC custom packet, lossless
 *
 * Bit 0 of the flags: do not show that I am online. The other bits go as 0 and are ignored as they come; another
 * length, mark, version or id is dropped (12.3). The setting, its mark `changed` and the time of a restore stand in the
 * profile's table of keys and values (12.5, rule 5), where the default of auto-delete is.
 */
@interface OCTOnlineSeen : NSObject

/// The setting kept as `value`: one of the three values exactly, Everyone for anything else.
+ (NSString *)settingOf:(nullable id)value NS_SWIFT_NAME(setting(of:));
/// Whether contacts are asked under `setting` (Nobody).
+ (BOOL)asksContacts:(NSString *)setting NS_SWIFT_NAME(asksContacts(_:));
/// Whether the members of groups are (My contacts and Nobody).
+ (BOOL)asksMembers:(NSString *)setting NS_SWIFT_NAME(asksMembers(_:));

/// The packet to a contact under `setting`.
+ (NSData *)contactPacketForSetting:(NSString *)setting NS_SWIFT_NAME(contactPacket(setting:));
/// The packet to a member, or to a whole group, under `setting`.
+ (NSData *)memberPacketForSetting:(NSString *)setting NS_SWIFT_NAME(memberPacket(setting:));
/// Whether the contact who sent these bytes asks not to be shown online; nil for a packet that is dropped.
+ (nullable NSNumber *)contactAsksFromBytes:(nullable const uint8_t *)bytes length:(size_t)length
    NS_SWIFT_NAME(contactAsks(bytes:length:));
+ (nullable NSNumber *)contactAsksFromData:(nullable NSData *)data NS_SWIFT_NAME(contactAsks(data:));
/// The same of a member of a group.
+ (nullable NSNumber *)memberAsksFromData:(nullable NSData *)data NS_SWIFT_NAME(memberAsks(data:));

/// The setting of the profile; Everyone until it was chosen.
+ (NSString *)settingIn:(OCTRealmManager *)realmManager NS_SWIFT_NAME(setting(in:));
/// Whether the setting of the profile was ever changed, or the profile restored (the mark `changed`): a profile without
/// it sends neither packet to anybody, and its backup leaves the setting out.
+ (BOOL)changedIn:(OCTRealmManager *)realmManager NS_SWIFT_NAME(changed(in:));
/// When the profile was last restored from a backup or a Tox save moved in (12.9, rule 3), in seconds since 1970; 0
/// when never.
+ (NSTimeInterval)restoredAtIn:(OCTRealmManager *)realmManager NS_SWIFT_NAME(restoredAt(in:));

/// Keeps `setting` as the choice of the profile, with the mark `changed`, and returns the one before it; nil when it is
/// the one kept already, which changes nothing, the mark included.
+ (nullable NSString *)choose:(NSString *)setting in:(OCTRealmManager *)realmManager NS_SWIFT_NAME(choose(_:in:));

/**
 * 12.9, rules 1 and 2: a restored backup, or a Tox save moved in, before toxcore starts. Writes `setting` (nil: what
 * the profile keeps stays), the mark `changed` whatever the file said, and `date` as the time of the restore into the
 * profile's `realm`, inside the write transaction the caller holds, as OCTAutoDeleteBook restores its timers.
 */
+ (void)restoreSetting:(nullable NSString *)setting at:(NSDate *)date inRealm:(RLMRealm *)realm
    NS_SWIFT_NAME(restore(setting:at:in:));

/// The mark `changed` and `date` as the time of the restore, written through the profile's realm manager.
+ (void)markRestoredAt:(NSDate *)date in:(OCTRealmManager *)realmManager NS_SWIFT_NAME(markRestored(at:in:));

/**
 * 12.9, rule 6: a Tox save moved into the new folder `directory` before its profile first opens. Its store is made
 * as it opens, so a file there keeps `date` until then (takeImportIn:directory:). Returns whether it was written.
 */
+ (BOOL)noteImportIn:(NSString *)directory at:(NSDate *)date NS_SWIFT_NAME(noteImport(in:at:));

/// As the profile in `directory` opens, before toxcore starts: a Tox save moved in there sets the mark and the time of
/// the restore it noted, and its file goes. Returns whether one was there.
+ (BOOL)takeImportIn:(OCTRealmManager *)realmManager directory:(NSString *)directory
    NS_SWIFT_NAME(takeImport(in:directory:));

/**
 * 12.9, rule 5, at each start before toxcore starts: an iPhone back from an iCloud or Finder backup has the profile of
 * that day back. A file those backups leave out stands in `directory`, the profile's own folder, and the store says
 * that it is there: when the store says so and the file is not there, the profile came back from such a backup, so the
 * mark is set, `now` is the time of the restore, and the file goes back. Returns whether it found a restore.
 */
+ (BOOL)checkBackupRestoreIn:(OCTRealmManager *)realmManager directory:(NSString *)directory now:(NSDate *)now
    NS_SWIFT_NAME(checkBackupRestore(in:directory:now:));

@end

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 2): what decides whether the presence of a member of a group
 * shows approximately, as objcTox read it (OCTSubmanagerGroups onlineSeenOfMembersInChat:). The rule itself is the
 * app's.
 */
@interface OCTOnlineSeenMember : NSObject

/// The member asks not to be shown online (their 0x72, on their row or waiting for it).
@property (nonatomic, assign, readonly) BOOL asks;
/// Whether the contact of ours behind the member (the exchange of IDs) asks the same; nil when no contact stands
/// behind them.
@property (nonatomic, strong, readonly, nullable) NSNumber *contactAsks;
/// Whether the link with that contact is up now; NO when there is none.
@property (nonatomic, assign, readonly) BOOL contactOnline;

- (instancetype)initWithAsks:(BOOL)asks contactAsks:(nullable NSNumber *)contactAsks contactOnline:(BOOL)contactOnline;
- (instancetype)init NS_UNAVAILABLE;

@end

NS_ASSUME_NONNULL_END
