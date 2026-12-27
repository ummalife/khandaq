// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTTox;
@class OCTPushPreviewGroup;

NS_ASSUME_NONNULL_BEGIN

/// Kinds of a preview (`k`) and of a reacted message (`rk`), docs/PUSH_PREVIEWS.md.
FOUNDATION_EXPORT NSString *const kOCTPushPreviewKindText;
FOUNDATION_EXPORT NSString *const kOCTPushPreviewKindVoice;
FOUNDATION_EXPORT NSString *const kOCTPushPreviewKindVideo;
FOUNDATION_EXPORT NSString *const kOCTPushPreviewKindPhoto;
FOUNDATION_EXPORT NSString *const kOCTPushPreviewKindFile;
FOUNDATION_EXPORT NSString *const kOCTPushPreviewKindReaction;
/// KHANDAQ (NOT-03, docs/WAKE.md W10): a call, who calls and when.
FOUNDATION_EXPORT NSString *const kOCTPushPreviewKindCall;

/// Keychain service of this device's own preview items: the master key (account `master`), the allowed
/// senders (account `allow`), and the settings the notification service extension reads (accounts `show`
/// and `lang`).
FOUNDATION_EXPORT NSString *const kOCTPushPreviewKeychainService;

/// The `/wake` body fields a sealed preview travels in.
FOUNDATION_EXPORT NSString *const kOCTPushPreviewWakeFieldPreview;
FOUNDATION_EXPORT NSString *const kOCTPushPreviewWakeFieldPid;
/// KHANDAQ (NOT-03, docs/WAKE.md section 4 and W10): a call's wake's hour for the push services, whole seconds.
FOUNDATION_EXPORT NSString *const kOCTPushPreviewWakeFieldTtl;

/**
 * KHANDAQ (0.2.64): end-to-end encrypted push previews (docs/PUSH_PREVIEWS.md).
 *
 * A wake push may carry what the event was (the text, or that it is a voice message, a video, a photo,
 * a file or a reaction), sealed on the sender's device with a key only the recipient's device can
 * derive. The relay, Google and Apple carry an opaque string.
 *
 * The recipient half: a random master key `M` per installation, kept in the Keychain where the
 * notification service extension can read it, and the per-contact key `K = HMAC-SHA256(M, label || P)`
 * handed to each contact in lossless packet 190/01. The sender half: the `K` a contact handed us, used
 * to seal a preview for that contact's device.
 */
@interface OCTPushPreview : NSObject

#pragma mark - Our own keys

/// This installation's master key, created on first use. Nil when the Keychain cannot keep it (before
/// the first unlock after a restart, for one): a key the extension could not read must not be published.
+ (nullable NSData *)masterKey;

/// `K` for the contact with this Tox public key (64 hex), derived from `masterKey`.
+ (nullable NSData *)perContactKeyWithMasterKey:(NSData *)masterKey publicKeyHex:(NSString *)publicKeyHex;

/// Packet 190/01 (`BE 01 01 K`) for that contact, or nil without a master key or with a malformed key. The
/// contact goes on the list of allowed senders first; nil when it cannot.
+ (nullable NSData *)keyPacketForFriendPublicKey:(NSString *)publicKeyHex;

/// The contacts this device handed its key to and still has: the only senders whose previews the notification
/// service extension shows. `allowSenderPublicKey:` adds one (NO when the list cannot be written now);
/// `forgetFriendPublicKey:` takes one off.
+ (BOOL)allowSenderPublicKey:(NSString *)publicKeyHex;
+ (BOOL)isAllowedSenderPublicKey:(NSString *)publicKeyHex;

/// A profile was deleted: the master key goes, and with it every key its contacts were given, together with the
/// allowed senders, the keys contacts sent, their group presence and their group wake sets. A new master key is
/// made the next time one is handed out.
+ (void)resetAll;

/**
 * KHANDAQ (task 18, I8, I9; docs/DESIGN-spaces.md 5.1, 10): whether the profile open now gives its contacts a wake URL
 * of its own (packet 181) and wakes itself. YES in the main space; the second space registers no push until the route
 * ids of R2, and its contacts get no address of this device from it.
 */
@property (class) BOOL ownPushRegistered;

/**
 * KHANDAQ (SEC-05; docs/DESIGN-spaces.md 9.2, 10; docs/WAKE.md 5.8): the main space's notification level is Off. Off
 * registers no push: its contacts get no wake URL of this device, it wakes nothing of its own, and the app deletes
 * its push token, so the address contacts already hold wakes nothing either. NO until the app says otherwise.
 */
@property (class) BOOL ownPushOff;

/**
 * KHANDAQ (SEC-05, R2 I4; docs/WAKE.md 2.1 P2, P6): the second space is open and registers push by route ids only: its
 * own level is not Off (the app says so as it opens and as its level changes). NO in the main space.
 */
@property (class) BOOL secondPushRegistered;

/**
 * KHANDAQ (SEC-05): the token our wake URL may carry now: `token` while the open profile registers push
 * (ownPushRegistered, or secondPushRegistered: the second space, by route ids only, OCTPushRoutes) and the main
 * space's level is not Off (ownPushOff), nil otherwise. Every URL of our own and every packet that goes with it (181,
 * 190/01 to 190/03) asks this first.
 */
+ (nullable NSString *)ownWakeToken:(nullable NSString *)token;

/**
 * KHANDAQ (task 18, I9): what this class holds in memory for the profile that was open (its M, the captions of albums
 * being sent, the lines of files being forwarded) is let go: another space opens. Nothing stored is touched.
 */
+ (void)forgetHeld;

#pragma mark - Group presence

/// `SHA-256("khandaq group presence v1" || chat_id || peer_pk)[0:16]` as 32 lowercase hex.
+ (nullable NSString *)groupPresenceHashForChatIdHex:(NSString *)chatIdHex peerPublicKeyHex:(NSString *)peerPublicKeyHex;

/// The presence hashes of every group this Tox instance is in and knows its own peer key for.
+ (NSArray<NSString *> *)ownGroupPresenceHashesWithTox:(OCTTox *)tox;

/// Packet 190/02 listing `hashes` (the first 64 well-formed ones).
+ (NSData *)groupPresencePacketWithHashes:(NSArray<NSString *> *)hashes;

#pragma mark - Group message wakes

/// KHANDAQ (0.2.69, group message wakes): packet 190/03 listing `hashes` (the first 64 well-formed ones).
+ (NSData *)groupWakePacketWithHashes:(NSArray<NSString *> *)hashes;

/**
 * KHANDAQ (0.2.69, group message wakes): the 190/03 set for a friend whose stored 190/02 set is
 * `friendPresenceHashes` (docs/PUSH_PREVIEWS.md, "Group message wakes"): the presence hash of each of `groups`, in
 * their order, but a muted group and a group in which a member muted here is that friend (the presence hash of the
 * member's key there is in `friendPresenceHashes`). The first 64.
 */
+ (NSArray<NSString *> *)groupWakeHashesForGroups:(NSArray<OCTPushPreviewGroup *> *)groups
                             friendPresenceHashes:(nullable NSArray<NSString *> *)friendPresenceHashes;

/**
 * KHANDAQ (0.2.69, group message wakes): whom a message of ours to the group with this chat id wakes, as contact
 * public key (the key of `contactWakeSets`) → the member key (lower case) the contact is woken for. A member counts
 * when it is one of `memberKeys`, is not connected (`connectedKeys`), is not us (`ownKey`) and has not left
 * (`leftKeys`); it wakes the one contact whose 190/03 set in `contactWakeSets` holds the presence hash of the group
 * and that key. A hash two contacts hold wakes neither: one of them replayed the other's. A contact is woken for one
 * member at most, the first in `memberKeys`. Whether the contact is away and can be woken is for the caller.
 */
+ (NSDictionary<NSString *, NSString *> *)groupWakeMembersForChatIdHex:(NSString *)chatIdHex
                                                           memberKeys:(NSArray<NSString *> *)memberKeys
                                                        connectedKeys:(NSArray<NSString *> *)connectedKeys
                                                               ownKey:(nullable NSString *)ownKey
                                                             leftKeys:(NSArray<NSString *> *)leftKeys
                                                      contactWakeSets:(NSDictionary<NSString *, NSArray<NSString *> *> *)contactWakeSets;

/// KHANDAQ (0.2.69, group message wakes): the event key of a group text, `gt:` + the message id (8 uppercase hex,
/// big-endian) + `:` + the sender's public key in the group (64 uppercase hex); nil without such a key.
+ (nullable NSString *)groupTextEventKeyWithMessageId:(uint32_t)messageId senderPeerKeyHex:(nullable NSString *)senderPeerKeyHex;

/// KHANDAQ (0.2.69, group message wakes): the event key of a group file, `gf:` + its 32-byte hash (64 uppercase
/// hex); nil without one.
+ (nullable NSString *)groupFileEventKeyWithMsgIdHex:(nullable NSString *)msgIdHex;

/**
 * KHANDAQ (0.2.69, group message wakes): the preview fields of a wake for a message of ours to a group: `fields` (the
 * kind, our name, our clock) with the body `b` and the group's name `g` when there are any, its chat id `gid` and the
 * event key `h`. A text that waits has no event key, since toxcore gives a text its id only when it goes: it carries
 * `gp`, our key in the group (`senderPeerKeyHex`), instead, and the recipient knows it by that key and what it says.
 * Nil for a chat id that is not 64 hex, and without an event key for anything but a text with a 64-hex sender key.
 */
+ (nullable NSDictionary<NSString *, id> *)groupWakeFieldsWithFields:(NSDictionary<NSString *, id> *)fields
                                                                body:(nullable NSString *)body
                                                           groupName:(nullable NSString *)groupName
                                                           chatIdHex:(nullable NSString *)chatIdHex
                                                            eventKey:(nullable NSString *)eventKey
                                                    senderPeerKeyHex:(nullable NSString *)senderPeerKeyHex;

#pragma mark - Incoming packet 190

/// The `K` a contact sent in packet 190/01 (the whole packet, id byte included), or nil.
+ (nullable NSData *)peerKeyFromPacket:(NSData *)packet;

/// The hashes a contact sent in packet 190/02 (the whole packet, id byte included), or nil.
+ (nullable NSArray<NSString *> *)groupPresenceHashesFromPacket:(NSData *)packet;

/// The hashes a contact sent in packet 190/03 (the whole packet, id byte included), or nil.
+ (nullable NSArray<NSString *> *)groupWakeHashesFromPacket:(NSData *)packet;

#pragma mark - What contacts sent us

+ (void)storePeerKey:(NSData *)key forFriendPublicKey:(NSString *)publicKeyHex;
+ (nullable NSData *)peerKeyForFriendPublicKey:(NSString *)publicKeyHex;
+ (void)storeGroupPresence:(NSArray<NSString *> *)hashes forFriendPublicKey:(NSString *)publicKeyHex;
+ (BOOL)friendPublicKey:(NSString *)publicKeyHex hasGroupPresenceHash:(NSString *)hash;
/// The 190/02 set the contact sent last, empty without one.
+ (NSArray<NSString *> *)groupPresenceHashesForFriendPublicKey:(NSString *)publicKeyHex;
/// KHANDAQ (0.2.69, group message wakes): the 190/03 set the contact sent last replaces the one before.
+ (void)storeGroupWake:(NSArray<NSString *> *)hashes forFriendPublicKey:(NSString *)publicKeyHex;
/// The 190/03 set the contact sent last, empty without one: a client before 0.2.69 is never woken for a group
/// message.
+ (NSArray<NSString *> *)groupWakeHashesForFriendPublicKey:(NSString *)publicKeyHex;
/// Drops the key, the group presence and the group wake set of a contact that was removed (or blocked), and takes
/// it off the allowed senders.
+ (void)forgetFriendPublicKey:(NSString *)publicKeyHex;

#pragma mark - Message text

/// The app's reading of a message text for a notification, with reply and mention markup taken out
/// (GroupMentionHelper.notificationPreviewText). Without one the text goes as it is.
@property (class, nonatomic, copy, nullable) NSString * (^previewTextSanitizer)(NSString *text);

/// `text` as the sanitizer reads it, trimmed; empty when nothing is left.
+ (NSString *)previewTextFromMessageText:(nullable NSString *)text;

/// KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md section 4): the member keys (64 hex, upper case) that the
/// mention block of a group text lists (`[KQ|m|<key>:<handle>;...][KQ/m]`, DESIGN-group-contacts-private-mentions.md
/// §3), in order; empty without a block.
+ (NSArray<NSString *> *)mentionedMemberKeysInText:(nullable NSString *)text;

/// KHANDAQ (GRP-08, section 4 rule 1): `m` of the preview of `kind` that wakes the contact whose member in the group has
/// the key `memberKeyHex`: `@1` for a text whose block lists that key (`mentionedKeys`, any case), nil (no `m`)
/// otherwise.
+ (nullable NSNumber *)mentionFieldForKind:(NSString *)kind
                             mentionedKeys:(NSArray<NSString *> *)mentionedKeys
                              memberKeyHex:(nullable NSString *)memberKeyHex;

#pragma mark - Building a preview

/// `voice`, `video`, `photo` or `file`, from a file name (docs/PUSH_PREVIEWS.md "Kinds from a file"): a video by its
/// extension or by the type iOS reports for it, a movie that is not audio; a photo by its extension alone.
+ (NSString *)kindForFileName:(nullable NSString *)fileName;

/// KHANDAQ (14.12.2026, design/DESIGN.md "Files, voice and calls on the phone"; tools/video-messages voiceNames):
/// whether `name`, the name a file came with, is a voice note's by the one rule of every client: it ends with
/// `.file.m4a`, in any case, after at least one other character; or it is the name Android keeps a voice note under
/// when its own is taken already, and forwards it under (`.file.m4a`, `_`, 30 to 43 letters and digits, `.m4a`). The
/// letters are the Latin ones alone. Every part of the app that tells a voice note by its name asks this.
+ (BOOL)isVoiceNoteName:(nullable NSString *)name NS_SWIFT_NAME(isVoiceNoteName(_:));

/// The first `limit` user-perceived characters of `text`, never splitting one.
+ (NSString *)prefixOfString:(nullable NSString *)text characters:(NSUInteger)limit;

/// The compact JSON plaintext, fields in the order of the spec, at most 900 bytes (the text is
/// shortened, then the names, then the text dropped, until it fits). Nil without `k`.
+ (nullable NSData *)plaintextWithFields:(NSDictionary<NSString *, id> *)fields;

/// `base64url(0x01 || nonce || ciphertext || tag)`; a random nonce when `nonce` is nil.
+ (nullable NSString *)sealPlaintext:(NSData *)plaintext key:(NSData *)key nonce:(nullable NSData *)nonce;

/// The relay's event id: `hex(HMAC-SHA256(K, "khandaq push event v1" || eventKey))[0:32]`, or 32
/// random hex characters when there is no event key.
+ (NSString *)pidForEventKey:(nullable NSString *)eventKey key:(NSData *)key;

/// `preview` and `pid` for a wake to the contact with this public key, or nil when the contact has not
/// sent us a key (an older client: its wake stays the generic one).
+ (nullable NSDictionary<NSString *, NSString *> *)wakeFieldsForFriendPublicKey:(NSString *)publicKeyHex
                                                                          fields:(NSDictionary<NSString *, id> *)fields;

/// KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md, A call): the same under the event id `pid` (32 lowercase hex): a call's,
/// random once per call and the same for its retries. Nil as above, or for a pid of another shape.
+ (nullable NSDictionary<NSString *, NSString *> *)wakeFieldsForFriendPublicKey:(NSString *)publicKeyHex
                                                                          fields:(NSDictionary<NSString *, id> *)fields
                                                                             pid:(NSString *)pid;

/// KHANDAQ (NOT-03): a new call's event id, 32 random lowercase hex characters.
+ (NSString *)newCallEventId;

#pragma mark - Albums (DESIGN-media-albums.md, section 5.6)

/// KHANDAQ (media albums): whether a file whose 32-byte id is `idHex` (the Tox file id of a file to a person, the id of
/// a group file) wakes anybody. An item of an album other than item 0 does not: the album wakes once, at item 0. Any
/// other id does, as before.
+ (BOOL)albumFileWakes:(nullable NSString *)idHex;

/// KHANDAQ (media albums): when `idHex` is item 0 of an album, `fields` say what the whole album holds: `k` is `photo`,
/// or `video` when every item is a video; `al` the album id (16 lowercase hex), `an` how many items, `av` how many
/// videos, `ac` the caption kept for the album (setAlbumCaption:forAlbumIdHex:), and no `b`. Any other id leaves
/// `fields` as they are.
+ (void)addAlbumWakeFields:(NSMutableDictionary<NSString *, id> *)fields forFileIdHex:(nullable NSString *)idHex;

/// KHANDAQ (media albums): keeps the caption of an album being sent, for the wake of its item 0 (`ac`), in memory for
/// this run; nil or empty forgets it. `albumIdHex` is the album id, 16 hex.
+ (void)setAlbumCaption:(nullable NSString *)caption forAlbumIdHex:(NSString *)albumIdHex;

#pragma mark - A forwarded file (docs/PUSH_PREVIEWS.md, docs/DESIGN-forward-multi.md 5.1)

/// KHANDAQ (15.12.2026): keeps whom the line of a file forwarded in this run names (`name`, "" for a line that names
/// nobody) and its words, for the wake of the file, which its line does not wake (`fn`, `fc`), in memory for this run.
/// `idHex` is the file's 32-byte id (the Tox file id of a file to a person, the id of a group file), or the album id
/// (16 hex) of an album forwarded, whose words are its caption (`ac`). A nil `name` forgets it.
+ (void)setForwardedName:(nullable NSString *)name words:(nullable NSString *)words forIdHex:(NSString *)idHex;

/// KHANDAQ (15.12.2026): `fields` of the wake of the file whose id is `idHex` get `fn` and `fc` when it was forwarded
/// in this run with its line (setForwardedName:words:forIdHex:); item 0 of an album forwarded, whose `fields` already
/// hold `al` (addAlbumWakeFields:forFileIdHex:), by its album id, `fn` only. Any other file leaves `fields` as they are.
+ (void)addForwardWakeFields:(NSMutableDictionary<NSString *, id> *)fields forFileIdHex:(nullable NSString *)idHex;

#pragma mark - A topic of a group (docs/DESIGN-group-topics.md 12.10)

/// KHANDAQ (GRP-16, rule 37): `fields` of the wake of a group event in the topic `topicId` get `tid`, the topic id (16
/// lowercase hex), and `tt`, the first 48 characters of `title`, the title held here, when there is one. Nothing for
/// General (nil) or an id that is no topic's. Over 900 bytes `tt` goes whole first (rule 39), and `tid` is never cut.
+ (void)addForumTopicWakeFields:(NSMutableDictionary<NSString *, id> *)fields
                        topicId:(nullable NSString *)topicId
                          title:(nullable NSString *)title NS_SWIFT_NAME(addForumTopicWakeFields(_:topicId:title:));

@end

/**
 * KHANDAQ (0.2.69, group message wakes): one group of this device as the 190/03 set for a friend sees it
 * (+[OCTPushPreview groupWakeHashesForGroups:friendPresenceHashes:]).
 */
@interface OCTPushPreviewGroup : NSObject

@property (nonatomic, copy, readonly) NSString *chatIdHex;
/// This device's own peer key in the group.
@property (nonatomic, copy, readonly) NSString *ownPeerKeyHex;
/// The group is muted on this device.
@property (nonatomic, readonly) BOOL muted;
/// The keys of the members muted on this device in the group.
@property (nonatomic, copy, readonly) NSArray<NSString *> *mutedMemberKeyHexes;

- (instancetype)initWithChatIdHex:(NSString *)chatIdHex
                    ownPeerKeyHex:(NSString *)ownPeerKeyHex
                            muted:(BOOL)muted
              mutedMemberKeyHexes:(NSArray<NSString *> *)mutedMemberKeyHexes NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

NS_ASSUME_NONNULL_END
