// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTPushPreview.h"
#import "OCTFileTools.h"
#import "OCTForumTopicRules.h"
#import "OCTProfileDefaults.h"
#import "OCTTox.h"

#import <CommonCrypto/CommonDigest.h>
#import <CommonCrypto/CommonHMAC.h>
#import <Security/Security.h>
#import <UniformTypeIdentifiers/UniformTypeIdentifiers.h>
#import <libsodium/crypto_aead_chacha20poly1305.h>

NSString *const kOCTPushPreviewKindText = @"text";
NSString *const kOCTPushPreviewKindVoice = @"voice";
NSString *const kOCTPushPreviewKindVideo = @"video";
NSString *const kOCTPushPreviewKindPhoto = @"photo";
NSString *const kOCTPushPreviewKindFile = @"file";
NSString *const kOCTPushPreviewKindReaction = @"reaction";
NSString *const kOCTPushPreviewKindCall = @"call";
NSString *const kOCTPushPreviewKeychainService = @"org.khandaq.push.preview";
NSString *const kOCTPushPreviewWakeFieldPreview = @"preview";
NSString *const kOCTPushPreviewWakeFieldPid = @"pid";
NSString *const kOCTPushPreviewWakeFieldTtl = @"ttl";

static NSString *const kOCTPushPreviewMasterAccount = @"master";
/// The contacts this device handed its K to and still has, their public keys, 32 bytes each: the only senders
/// whose previews the notification service extension shows (PushPreviewStore.allowsSender). A contact removed or
/// blocked keeps the K it was given and the wake URL, and without this list its wakes would still put its name and
/// words on the lock screen.
static NSString *const kOCTPushPreviewAllowedAccount = @"allow";
/// Where the keys contacts sent us are kept, one item per contact (account = their public key).
static NSString *const kOCTPushPreviewPeerService = @"org.khandaq.push.preview.peer";
/// KHANDAQ (task 57): the service of the previews the push extension keeps for the app (PushRowStore).
static NSString *const kOCTPushRowsKeychainService = @"org.khandaq.push.rows";
static NSString *const kOCTGroupPresenceDefaultsPrefix = @"khandaq.groupPresence.";
static NSString *const kOCTGroupWakeDefaultsPrefix = @"khandaq.groupWake.";
/// M once read or made in this process; resetAll drops it with the stored one.
static NSData *sOCTPushPreviewMasterKey = nil;
/// KHANDAQ (task 18, I9): whether the open profile gives contacts a wake URL of its own (ownPushRegistered).
static BOOL sOCTOwnPushRegistered = YES;
/// KHANDAQ (SEC-05): whether the main space's level is Off (ownPushOff).
static BOOL sOCTOwnPushOff = NO;
/// KHANDAQ (SEC-05, R2 I4): whether the open second space registers push by route ids (secondPushRegistered).
static BOOL sOCTSecondPushRegistered = NO;
static NSMutableDictionary<NSString *, NSString *> *OCTPushPreviewAlbumCaptions(void);
static NSMutableDictionary<NSString *, NSArray<NSString *> *> *OCTPushPreviewForwardLines(void);

enum {
    kOCTPushPreviewPacketId = 190,
    kOCTPushPreviewSubtypeKey = 0x01,
    kOCTPushPreviewSubtypePresence = 0x02,
    kOCTPushPreviewSubtypeWake = 0x03,
    kOCTPushPreviewPacketVersion = 0x01,
    kOCTPushPreviewSealVersion = 0x01,
    kOCTPushPreviewKeyLength = 32,
    kOCTPushPreviewPublicKeyLength = 32,
    kOCTPushPreviewChatIdLength = 32,
    kOCTPushPreviewGroupFileIdLength = 32,
    kOCTPushPreviewPresenceHashLength = 16,
    kOCTPushPreviewPresenceMaxHashes = 64,
    kOCTPushPreviewNonceLength = 12,
    kOCTPushPreviewTagLength = 16,
    kOCTPushPreviewPidLength = 16,
    kOCTPushPreviewMaxPlaintextBytes = 900,
    kOCTPushPreviewMaxSealedCharacters = 1400,
};

static const char kOCTPushPreviewKeyLabel[] = "khandaq push preview key v1";
static const char kOCTPushPreviewAssociatedData[] = "khandaq push preview v1";
static const char kOCTPushPreviewEventLabel[] = "khandaq push event v1";
static const char kOCTGroupPresenceLabel[] = "khandaq group presence v1";

#pragma mark - Hex

static int OCTPushPreviewHexValue(unichar c)
{
    if (c >= '0' && c <= '9') {
        return c - '0';
    }
    if (c >= 'a' && c <= 'f') {
        return c - 'a' + 10;
    }
    if (c >= 'A' && c <= 'F') {
        return c - 'A' + 10;
    }
    return -1;
}

/// The bytes of a hex string of exactly `length` bytes, nil for any other shape.
static NSData *OCTPushPreviewDataFromHex(NSString *hex, NSUInteger length)
{
    if (! [hex isKindOfClass:[NSString class]] || hex.length != length * 2) {
        return nil;
    }
    NSMutableData *data = [NSMutableData dataWithLength:length];
    uint8_t *bytes = data.mutableBytes;
    for (NSUInteger i = 0; i < length; i++) {
        int high = OCTPushPreviewHexValue([hex characterAtIndex:2 * i]);
        int low = OCTPushPreviewHexValue([hex characterAtIndex:2 * i + 1]);
        if (high < 0 || low < 0) {
            return nil;
        }
        bytes[i] = (uint8_t)((high << 4) | low);
    }
    return data;
}

static NSString *OCTPushPreviewHex(const uint8_t *bytes, NSUInteger length)
{
    static const char digits[] = "0123456789abcdef";
    NSMutableString *hex = [NSMutableString stringWithCapacity:length * 2];
    for (NSUInteger i = 0; i < length; i++) {
        [hex appendFormat:@"%c%c", digits[bytes[i] >> 4], digits[bytes[i] & 0x0F]];
    }
    return hex;
}

/// A contact's public key as the account name of their items: 64 uppercase hex, nil for anything else.
static NSString *OCTPushPreviewAccount(NSString *publicKeyHex)
{
    if (OCTPushPreviewDataFromHex(publicKeyHex, kOCTPushPreviewPublicKeyLength) == nil) {
        return nil;
    }
    return publicKeyHex.uppercaseString;
}

#pragma mark - Keychain

/// kSecAttrAccessible stays out of the query: in a search it is a predicate, not an attribute (the trap
/// described in OCTPushUrlValidator.m).
/// KHANDAQ (task 18, I8): while the second space is open, its own items stand where these were: in its store, sealed
/// in its folder (OCTProfileDefaults), never in the Keychain the main space and the extension read.
static NSString *OCTPushPreviewSpaceKey(NSString *service, NSString *account)
{
    return [NSString stringWithFormat:@"keychain/%@/%@", service, account];
}

static NSData *OCTPushPreviewKeychainRead(NSString *service, NSString *account, OSStatus *outStatus)
{
    if ([OCTProfileDefaults spaceStore] != nil) {
        id held = [OCTProfileDefaults objectForKey:OCTPushPreviewSpaceKey(service, account)];
        NSData *value = [held isKindOfClass:[NSData class]] ? held : nil;
        if (outStatus != NULL) {
            *outStatus = value != nil ? errSecSuccess : errSecItemNotFound;
        }
        return value;
    }
    NSDictionary *query = @{
        (__bridge id)kSecClass : (__bridge id)kSecClassGenericPassword,
        (__bridge id)kSecAttrService : service,
        (__bridge id)kSecAttrAccount : account,
        (__bridge id)kSecReturnData : @YES,
        (__bridge id)kSecMatchLimit : (__bridge id)kSecMatchLimitOne,
    };
    CFTypeRef result = NULL;
    OSStatus status = SecItemCopyMatching((__bridge CFDictionaryRef)query, &result);
    if (outStatus != NULL) {
        *outStatus = status;
    }
    if (status != errSecSuccess || result == NULL) {
        if (result != NULL) {
            CFRelease(result);
        }
        return nil;
    }
    id value = (__bridge_transfer id)result;
    return [value isKindOfClass:[NSData class]] ? value : nil;
}

/// KHANDAQ (task 18, X2): the Keychain group the app shares with the push extension, from KhandaqKeychainPrefix in the
/// Info.plist (PushKeychainGroup on the Swift side); nil when the build names no prefix.
static NSString *OCTPushPreviewSharedAccessGroup(void)
{
    id prefix = [[NSBundle mainBundle] objectForInfoDictionaryKey:@"KhandaqKeychainPrefix"];
    if (! [prefix isKindOfClass:[NSString class]]) {
        return nil;
    }
    return [(NSString *)prefix stringByAppendingString:@"org.khandaq.messenger.push"];
}

/// Device-only and readable after the first unlock: a push arrives in the background, the extension
/// reads these items then, and a backup must not carry them to another device. The items of the preview service go
/// into the group shared with the extension; the keys contacts sent (the peer service) stay in the app's own group.
/// The delete before the add takes every copy, in whichever group.
static BOOL OCTPushPreviewKeychainWrite(NSString *service, NSString *account, NSData *value)
{
    if ([OCTProfileDefaults spaceStore] != nil) {
        [OCTProfileDefaults setObject:value forKey:OCTPushPreviewSpaceKey(service, account)];
        return YES;
    }
    NSDictionary *base = @{
        (__bridge id)kSecClass : (__bridge id)kSecClassGenericPassword,
        (__bridge id)kSecAttrService : service,
        (__bridge id)kSecAttrAccount : account,
    };
    SecItemDelete((__bridge CFDictionaryRef)base);
    NSMutableDictionary *add = [base mutableCopy];
    add[(__bridge id)kSecValueData] = value;
    add[(__bridge id)kSecAttrAccessible] = (__bridge id)kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly;
    NSString *shared = OCTPushPreviewSharedAccessGroup();
    if (shared != nil && [service isEqualToString:kOCTPushPreviewKeychainService]) {
        add[(__bridge id)kSecAttrAccessGroup] = shared;
    }
    return SecItemAdd((__bridge CFDictionaryRef)add, NULL) == errSecSuccess;
}

static void OCTPushPreviewKeychainDelete(NSString *service, NSString *account)
{
    if ([OCTProfileDefaults spaceStore] != nil) {
        [OCTProfileDefaults removeObjectForKey:OCTPushPreviewSpaceKey(service, account)];
        return;
    }
    NSDictionary *query = @{
        (__bridge id)kSecClass : (__bridge id)kSecClassGenericPassword,
        (__bridge id)kSecAttrService : service,
        (__bridge id)kSecAttrAccount : account,
    };
    SecItemDelete((__bridge CFDictionaryRef)query);
}

#pragma mark - Allowed senders

/// The stored list, or an empty one when there is none yet; nil when it cannot be read now (the device locked
/// since a restart, say), and then nothing may be written over it. A list whose length is not a whole number of
/// keys is no list: it starts again, and every contact goes back on it the next time it connects.
static NSData *OCTPushPreviewAllowedRead(void)
{
    OSStatus status = errSecSuccess;
    NSData *held = OCTPushPreviewKeychainRead(kOCTPushPreviewKeychainService, kOCTPushPreviewAllowedAccount, &status);
    if (held == nil) {
        return status == errSecItemNotFound ? [NSData data] : nil;
    }
    return (held.length % kOCTPushPreviewPublicKeyLength == 0) ? held : [NSData data];
}

static BOOL OCTPushPreviewAllowedContains(NSData *held, NSData *publicKey)
{
    if (publicKey.length != kOCTPushPreviewPublicKeyLength) {
        return NO;
    }
    const uint8_t *bytes = held.bytes;
    for (NSUInteger offset = 0; offset + kOCTPushPreviewPublicKeyLength <= held.length; offset += kOCTPushPreviewPublicKeyLength) {
        if (memcmp(bytes + offset, publicKey.bytes, kOCTPushPreviewPublicKeyLength) == 0) {
            return YES;
        }
    }
    return NO;
}

#pragma mark - JSON

/// One JSON string literal, quotes included, escaped by Foundation.
static NSString *OCTPushPreviewJSONString(NSString *value)
{
    NSJSONWritingOptions options = 0;
    if (@available(iOS 13.0, macOS 10.15, *)) {
        options |= NSJSONWritingWithoutEscapingSlashes;
    }
    NSData *data = [NSJSONSerialization dataWithJSONObject:@[value] options:options error:nil];
    NSString *wrapped = data ? [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding] : nil;
    if (wrapped.length < 4 || ! [wrapped hasPrefix:@"["] || ! [wrapped hasSuffix:@"]"]) {
        return nil;
    }
    return [wrapped substringWithRange:NSMakeRange(1, wrapped.length - 2)];
}

/// Fields in the order of the spec, so that one input always gives the same bytes (the test vectors
/// compare them).
static NSData *OCTPushPreviewSerialize(NSDictionary<NSString *, id> *fields)
{
    // KHANDAQ (media albums): `al`, `an`, `av` and `ac` after the fields of 0.2.69, (15.12.2026) a forwarded file's
    // `fn` and `fc`, and (GRP-16, rule 37) the topic's `tid` and `tt`; a receiver that does not know them reads the
    // rest as before.
    NSArray<NSString *> *order = @[@"v", @"k", @"b", @"rk", @"e", @"n", @"g", @"gid", @"gp", @"m", @"ts", @"h",
                                   @"al", @"an", @"av", @"ac", @"fn", @"fc", @"tid", @"tt"];
    NSMutableString *json = [NSMutableString stringWithString:@"{"];
    BOOL first = YES;
    for (NSString *name in order) {
        id value = fields[name];
        NSString *encoded = nil;
        if ([value isKindOfClass:[NSString class]]) {
            encoded = OCTPushPreviewJSONString(value);
            if (encoded == nil) {
                return nil;
            }
        }
        else if ([value isKindOfClass:[NSNumber class]]) {
            encoded = [NSString stringWithFormat:@"%lld", [value longLongValue]];
        }
        else {
            continue;
        }
        [json appendFormat:@"%@\"%@\":%@", first ? @"" : @",", name, encoded];
        first = NO;
    }
    [json appendString:@"}"];
    return [json dataUsingEncoding:NSUTF8StringEncoding];
}

#pragma mark - Hash lists

/// KHANDAQ (0.2.69, group message wakes): `BE <subtype> 01 <n> <n × 16-byte hashes>`, the shape 190/02 and 190/03
/// share: the first 64 well-formed `hashes`.
static NSData *OCTPushPreviewHashListPacket(uint8_t subtype, NSArray<NSString *> *hashes)
{
    NSMutableData *body = [NSMutableData new];
    uint8_t count = 0;
    for (NSString *hash in hashes) {
        if (count == kOCTPushPreviewPresenceMaxHashes) {
            break;
        }
        NSData *bytes = OCTPushPreviewDataFromHex(hash, kOCTPushPreviewPresenceHashLength);
        if (bytes == nil) {
            continue;
        }
        [body appendData:bytes];
        count++;
    }

    NSMutableData *packet = [NSMutableData dataWithCapacity:4 + body.length];
    const uint8_t header[4] = { kOCTPushPreviewPacketId, subtype, kOCTPushPreviewPacketVersion, count };
    [packet appendBytes:header length:sizeof(header)];
    [packet appendData:body];
    return packet;
}

/// The hashes of a 190/`subtype` packet in lower case hex, nil for any other shape.
static NSArray<NSString *> *OCTPushPreviewHashListFromPacket(uint8_t subtype, NSData *packet)
{
    if (packet.length < 4) {
        return nil;
    }
    const uint8_t *bytes = packet.bytes;
    if (bytes[0] != kOCTPushPreviewPacketId || bytes[1] != subtype || bytes[2] != kOCTPushPreviewPacketVersion) {
        return nil;
    }
    NSUInteger count = bytes[3];
    if (count > kOCTPushPreviewPresenceMaxHashes || packet.length != 4 + count * kOCTPushPreviewPresenceHashLength) {
        return nil;
    }
    NSMutableArray<NSString *> *hashes = [NSMutableArray arrayWithCapacity:count];
    for (NSUInteger i = 0; i < count; i++) {
        [hashes addObject:OCTPushPreviewHex(bytes + 4 + i * kOCTPushPreviewPresenceHashLength, kOCTPushPreviewPresenceHashLength)];
    }
    return hashes;
}

/// The set a contact sent last (190/02 or 190/03, by the defaults prefix) replaces the one before; an empty one
/// removes it.
static void OCTPushPreviewStoreHashList(NSString *prefix, NSArray<NSString *> *hashes, NSString *publicKeyHex)
{
    NSString *account = OCTPushPreviewAccount(publicKeyHex);
    if (account == nil) {
        return;
    }
    NSString *defaultsKey = [prefix stringByAppendingString:account];
    if (hashes.count == 0) {
        [OCTProfileDefaults removeObjectForKey:defaultsKey];
        return;
    }
    if ([[OCTProfileDefaults arrayForKey:defaultsKey] isEqualToArray:hashes]) {
        return;
    }
    [OCTProfileDefaults setObject:hashes forKey:defaultsKey];
}

static NSArray<NSString *> *OCTPushPreviewStoredHashList(NSString *prefix, NSString *publicKeyHex)
{
    NSString *account = OCTPushPreviewAccount(publicKeyHex);
    if (account == nil) {
        return @[];
    }
    NSMutableArray<NSString *> *hashes = [NSMutableArray new];
    for (id hash in [OCTProfileDefaults arrayForKey:[prefix stringByAppendingString:account]]) {
        if ([hash isKindOfClass:[NSString class]]) {
            [hashes addObject:hash];
        }
    }
    return hashes;
}

@implementation OCTPushPreview

#pragma mark - Our own keys

+ (NSData *)masterKey
{
    @synchronized(self) {
        if (sOCTPushPreviewMasterKey != nil) {
            return sOCTPushPreviewMasterKey;
        }

        OSStatus status = errSecSuccess;
        NSData *stored = OCTPushPreviewKeychainRead(kOCTPushPreviewKeychainService, kOCTPushPreviewMasterAccount, &status);
        if (stored.length == kOCTPushPreviewKeyLength) {
            sOCTPushPreviewMasterKey = stored;
            return sOCTPushPreviewMasterKey;
        }
        if (stored == nil && status != errSecItemNotFound) {
            // Not readable now (locked since a restart, say). A new key would orphan every key already
            // handed to contacts, so nothing is published until the stored one can be read.
            return nil;
        }

        uint8_t fresh[kOCTPushPreviewKeyLength];
        if (SecRandomCopyBytes(kSecRandomDefault, sizeof(fresh), fresh) != errSecSuccess) {
            return nil;
        }
        NSData *key = [NSData dataWithBytes:fresh length:sizeof(fresh)];
        memset(fresh, 0, sizeof(fresh));

        if (! OCTPushPreviewKeychainWrite(kOCTPushPreviewKeychainService, kOCTPushPreviewMasterAccount, key)) {
            return nil;
        }
        sOCTPushPreviewMasterKey = key;
        return sOCTPushPreviewMasterKey;
    }
}

+ (BOOL)allowSenderPublicKey:(NSString *)publicKeyHex
{
    NSData *publicKey = OCTPushPreviewDataFromHex(publicKeyHex, kOCTPushPreviewPublicKeyLength);
    if (publicKey == nil) {
        return NO;
    }
    @synchronized(self) {
        NSData *held = OCTPushPreviewAllowedRead();
        if (held == nil) {
            return NO;
        }
        if (OCTPushPreviewAllowedContains(held, publicKey)) {
            return YES;
        }
        NSMutableData *updated = [held mutableCopy];
        [updated appendData:publicKey];
        return OCTPushPreviewKeychainWrite(kOCTPushPreviewKeychainService, kOCTPushPreviewAllowedAccount, updated);
    }
}

+ (BOOL)isAllowedSenderPublicKey:(NSString *)publicKeyHex
{
    NSData *publicKey = OCTPushPreviewDataFromHex(publicKeyHex, kOCTPushPreviewPublicKeyLength);
    NSData *held = publicKey ? OCTPushPreviewAllowedRead() : nil;
    return held != nil && OCTPushPreviewAllowedContains(held, publicKey);
}

+ (BOOL)ownPushRegistered
{
    @synchronized(self) {
        return sOCTOwnPushRegistered;
    }
}

+ (void)setOwnPushRegistered:(BOOL)ownPushRegistered
{
    @synchronized(self) {
        sOCTOwnPushRegistered = ownPushRegistered;
    }
}

+ (BOOL)ownPushOff
{
    @synchronized(self) {
        return sOCTOwnPushOff;
    }
}

+ (void)setOwnPushOff:(BOOL)ownPushOff
{
    @synchronized(self) {
        sOCTOwnPushOff = ownPushOff;
    }
}

+ (BOOL)secondPushRegistered
{
    @synchronized(self) {
        return sOCTSecondPushRegistered;
    }
}

+ (void)setSecondPushRegistered:(BOOL)secondPushRegistered
{
    @synchronized(self) {
        sOCTSecondPushRegistered = secondPushRegistered;
    }
}

+ (nullable NSString *)ownWakeToken:(nullable NSString *)token
{
    @synchronized(self) {
        return ((sOCTOwnPushRegistered || sOCTSecondPushRegistered) && ! sOCTOwnPushOff) ? token : nil;
    }
}

+ (void)forgetHeld
{
    @synchronized(self) {
        sOCTPushPreviewMasterKey = nil;
    }
    NSMutableDictionary *captions = OCTPushPreviewAlbumCaptions();
    @synchronized(captions) {
        [captions removeAllObjects];
    }
    // KHANDAQ (15.12.2026): and the lines of the files it was forwarding.
    NSMutableDictionary *lines = OCTPushPreviewForwardLines();
    @synchronized(lines) {
        [lines removeAllObjects];
    }
}

+ (void)resetAll
{
    @synchronized(self) {
        sOCTPushPreviewMasterKey = nil;
        OCTPushPreviewKeychainDelete(kOCTPushPreviewKeychainService, kOCTPushPreviewMasterAccount);
        OCTPushPreviewKeychainDelete(kOCTPushPreviewKeychainService, kOCTPushPreviewAllowedAccount);
        // Every key a contact sent, in one go: the query names the service and no account.
        NSDictionary *peers = @{
            (__bridge id)kSecClass : (__bridge id)kSecClassGenericPassword,
            (__bridge id)kSecAttrService : kOCTPushPreviewPeerService,
        };
        SecItemDelete((__bridge CFDictionaryRef)peers);
        // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): and every preview the push extension
        // kept for the app, in whichever group it is: a profile deleted or replaced takes them.
        NSDictionary *keptRows = @{
            (__bridge id)kSecClass : (__bridge id)kSecClassGenericPassword,
            (__bridge id)kSecAttrService : kOCTPushRowsKeychainService,
        };
        SecItemDelete((__bridge CFDictionaryRef)keptRows);
        NSUserDefaults *defaults = [NSUserDefaults standardUserDefaults];
        for (NSString *key in defaults.dictionaryRepresentation.allKeys) {
            if ([key hasPrefix:kOCTGroupPresenceDefaultsPrefix] || [key hasPrefix:kOCTGroupWakeDefaultsPrefix]) {
                [defaults removeObjectForKey:key];
            }
        }
    }
}

+ (NSData *)perContactKeyWithMasterKey:(NSData *)masterKey publicKeyHex:(NSString *)publicKeyHex
{
    NSData *publicKey = OCTPushPreviewDataFromHex(publicKeyHex, kOCTPushPreviewPublicKeyLength);
    if (masterKey.length != kOCTPushPreviewKeyLength || publicKey == nil) {
        return nil;
    }

    NSMutableData *message = [NSMutableData dataWithBytes:kOCTPushPreviewKeyLabel length:strlen(kOCTPushPreviewKeyLabel)];
    [message appendData:publicKey];

    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CCHmac(kCCHmacAlgSHA256, masterKey.bytes, masterKey.length, message.bytes, message.length, digest);
    return [NSData dataWithBytes:digest length:sizeof(digest)];
}

+ (NSData *)keyPacketForFriendPublicKey:(NSString *)publicKeyHex
{
    NSData *masterKey = [self masterKey];
    NSData *key = masterKey ? [self perContactKeyWithMasterKey:masterKey publicKeyHex:publicKeyHex] : nil;
    // The contact goes on the list of senders whose previews are shown before the key goes to them, and the key
    // goes only to someone on it.
    if (key == nil || ! [self allowSenderPublicKey:publicKeyHex]) {
        return nil;
    }

    NSMutableData *packet = [NSMutableData dataWithCapacity:3 + kOCTPushPreviewKeyLength];
    const uint8_t header[3] = { kOCTPushPreviewPacketId, kOCTPushPreviewSubtypeKey, kOCTPushPreviewPacketVersion };
    [packet appendBytes:header length:sizeof(header)];
    [packet appendData:key];
    return packet;
}

#pragma mark - Group presence

+ (NSString *)groupPresenceHashForChatIdHex:(NSString *)chatIdHex peerPublicKeyHex:(NSString *)peerPublicKeyHex
{
    NSData *chatId = OCTPushPreviewDataFromHex(chatIdHex, kOCTPushPreviewChatIdLength);
    NSData *peerKey = OCTPushPreviewDataFromHex(peerPublicKeyHex, kOCTPushPreviewPublicKeyLength);
    if (chatId == nil || peerKey == nil) {
        return nil;
    }

    NSMutableData *input = [NSMutableData dataWithBytes:kOCTGroupPresenceLabel length:strlen(kOCTGroupPresenceLabel)];
    [input appendData:chatId];
    [input appendData:peerKey];

    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(input.bytes, (CC_LONG)input.length, digest);
    return OCTPushPreviewHex(digest, kOCTPushPreviewPresenceHashLength);
}

+ (NSArray<NSString *> *)ownGroupPresenceHashesWithTox:(OCTTox *)tox
{
    NSMutableArray<NSString *> *hashes = [NSMutableArray new];
    for (NSNumber *number in [tox groupNumbers]) {
        OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)number.unsignedIntValue;
        NSString *chatId = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
        NSString *selfKey = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
        NSString *hash = (chatId && selfKey) ? [self groupPresenceHashForChatIdHex:chatId peerPublicKeyHex:selfKey] : nil;
        if (hash != nil && ! [hashes containsObject:hash]) {
            [hashes addObject:hash];
        }
        if (hashes.count == kOCTPushPreviewPresenceMaxHashes) {
            break;
        }
    }
    return hashes;
}

+ (NSData *)groupPresencePacketWithHashes:(NSArray<NSString *> *)hashes
{
    return OCTPushPreviewHashListPacket(kOCTPushPreviewSubtypePresence, hashes);
}

#pragma mark - Group message wakes

+ (NSData *)groupWakePacketWithHashes:(NSArray<NSString *> *)hashes
{
    return OCTPushPreviewHashListPacket(kOCTPushPreviewSubtypeWake, hashes);
}

+ (NSArray<NSString *> *)groupWakeHashesForGroups:(NSArray<OCTPushPreviewGroup *> *)groups
                             friendPresenceHashes:(NSArray<NSString *> *)friendPresenceHashes
{
    NSMutableSet<NSString *> *friendPresence = [NSMutableSet new];
    for (id hash in friendPresenceHashes) {
        if ([hash isKindOfClass:[NSString class]]) {
            [friendPresence addObject:[hash lowercaseString]];
        }
    }

    NSMutableArray<NSString *> *hashes = [NSMutableArray new];
    for (OCTPushPreviewGroup *group in groups) {
        if (hashes.count == kOCTPushPreviewPresenceMaxHashes) {
            break;
        }
        NSString *hash = [self groupPresenceHashForChatIdHex:group.chatIdHex peerPublicKeyHex:group.ownPeerKeyHex];
        if (hash == nil || group.muted || [hashes containsObject:hash]) {
            continue;
        }
        // KHANDAQ (0.2.69, group message wakes): the friend's own 190/02 set tells which member there it is, so a
        // member muted here wakes nothing of ours for the friend that member is.
        BOOL friendMutedThere = NO;
        for (NSString *memberKey in group.mutedMemberKeyHexes) {
            NSString *memberHash = [self groupPresenceHashForChatIdHex:group.chatIdHex peerPublicKeyHex:memberKey];
            if (memberHash != nil && [friendPresence containsObject:memberHash]) {
                friendMutedThere = YES;
                break;
            }
        }
        if (! friendMutedThere) {
            [hashes addObject:hash];
        }
    }
    return hashes;
}

+ (NSDictionary<NSString *, NSString *> *)groupWakeMembersForChatIdHex:(NSString *)chatIdHex
                                                           memberKeys:(NSArray<NSString *> *)memberKeys
                                                        connectedKeys:(NSArray<NSString *> *)connectedKeys
                                                               ownKey:(NSString *)ownKey
                                                             leftKeys:(NSArray<NSString *> *)leftKeys
                                                      contactWakeSets:(NSDictionary<NSString *, NSArray<NSString *> *> *)contactWakeSets
{
    NSMutableSet<NSString *> *notWoken = [NSMutableSet new];
    for (NSString *key in [connectedKeys arrayByAddingObjectsFromArray:leftKeys]) {
        [notWoken addObject:key.lowercaseString];
    }
    if (ownKey.length > 0) {
        [notWoken addObject:ownKey.lowercaseString];
    }

    NSMutableDictionary<NSString *, NSMutableSet<NSString *> *> *claimants = [NSMutableDictionary new];
    for (NSString *contact in contactWakeSets) {
        for (id hash in contactWakeSets[contact]) {
            if (! [hash isKindOfClass:[NSString class]]) {
                continue;
            }
            NSString *lower = [hash lowercaseString];
            NSMutableSet<NSString *> *holders = claimants[lower];
            if (holders == nil) {
                holders = [NSMutableSet new];
                claimants[lower] = holders;
            }
            [holders addObject:contact];
        }
    }

    NSMutableDictionary<NSString *, NSString *> *woken = [NSMutableDictionary new];
    for (NSString *memberKey in memberKeys) {
        NSString *key = memberKey.lowercaseString;
        if ([notWoken containsObject:key]) {
            continue;
        }
        NSString *hash = [self groupPresenceHashForChatIdHex:chatIdHex peerPublicKeyHex:key];
        NSSet<NSString *> *holders = hash ? claimants[hash] : nil;
        if (holders.count != 1) {
            continue;
        }
        NSString *contact = holders.anyObject;
        if (woken[contact] == nil) {
            woken[contact] = key;
        }
    }
    return woken;
}

+ (NSString *)groupTextEventKeyWithMessageId:(uint32_t)messageId senderPeerKeyHex:(NSString *)senderPeerKeyHex
{
    if (OCTPushPreviewDataFromHex(senderPeerKeyHex, kOCTPushPreviewPublicKeyLength) == nil) {
        return nil;
    }
    return [NSString stringWithFormat:@"gt:%08X:%@", messageId, senderPeerKeyHex.uppercaseString];
}

+ (NSString *)groupFileEventKeyWithMsgIdHex:(NSString *)msgIdHex
{
    if (OCTPushPreviewDataFromHex(msgIdHex, kOCTPushPreviewGroupFileIdLength) == nil) {
        return nil;
    }
    return [@"gf:" stringByAppendingString:msgIdHex.uppercaseString];
}

+ (NSDictionary<NSString *, id> *)groupWakeFieldsWithFields:(NSDictionary<NSString *, id> *)fields
                                                       body:(NSString *)body
                                                  groupName:(NSString *)groupName
                                                  chatIdHex:(NSString *)chatIdHex
                                                   eventKey:(NSString *)eventKey
                                           senderPeerKeyHex:(NSString *)senderPeerKeyHex
{
    if (OCTPushPreviewDataFromHex(chatIdHex, kOCTPushPreviewChatIdLength) == nil) {
        return nil;
    }
    NSMutableDictionary<NSString *, id> *group = [fields mutableCopy] ?: [NSMutableDictionary dictionary];
    [group removeObjectsForKeys:@[@"h", @"gp"]];
    if (body.length > 0) {
        group[@"b"] = body;
    }
    if (groupName.length > 0) {
        group[@"g"] = groupName;
    }
    group[@"gid"] = chatIdHex.uppercaseString;

    if (eventKey.length > 0) {
        group[@"h"] = eventKey;
        return group;
    }
    // A text that waits: the recipient tells it by its sender's key in the group and what it says.
    NSString *senderKey = OCTPushPreviewAccount(senderPeerKeyHex);
    if (senderKey == nil || ! [group[@"k"] isEqual:kOCTPushPreviewKindText]) {
        return nil;
    }
    group[@"gp"] = senderKey;
    return group;
}

#pragma mark - A topic of a group

+ (void)addForumTopicWakeFields:(NSMutableDictionary<NSString *, id> *)fields
                        topicId:(nullable NSString *)topicId
                          title:(nullable NSString *)title
{
    [fields removeObjectsForKeys:@[@"tid", @"tt"]];
    if (! [OCTForumTopicRules isTopicId:topicId]) {
        return;
    }
    fields[@"tid"] = topicId;
    NSString *kept = [self prefixOfString:title characters:48];
    if (kept.length > 0) {
        fields[@"tt"] = kept;
    }
}

#pragma mark - Incoming packet 190

+ (NSData *)peerKeyFromPacket:(NSData *)packet
{
    if (packet.length != 3 + kOCTPushPreviewKeyLength) {
        return nil;
    }
    const uint8_t *bytes = packet.bytes;
    if (bytes[0] != kOCTPushPreviewPacketId || bytes[1] != kOCTPushPreviewSubtypeKey || bytes[2] != kOCTPushPreviewPacketVersion) {
        return nil;
    }
    return [packet subdataWithRange:NSMakeRange(3, kOCTPushPreviewKeyLength)];
}

+ (NSArray<NSString *> *)groupPresenceHashesFromPacket:(NSData *)packet
{
    return OCTPushPreviewHashListFromPacket(kOCTPushPreviewSubtypePresence, packet);
}

+ (NSArray<NSString *> *)groupWakeHashesFromPacket:(NSData *)packet
{
    return OCTPushPreviewHashListFromPacket(kOCTPushPreviewSubtypeWake, packet);
}

#pragma mark - What contacts sent us

+ (void)storePeerKey:(NSData *)key forFriendPublicKey:(NSString *)publicKeyHex
{
    NSString *account = OCTPushPreviewAccount(publicKeyHex);
    if (account == nil || key.length != kOCTPushPreviewKeyLength) {
        return;
    }
    // The same key comes again on every reconnect: nothing to write then.
    if ([OCTPushPreviewKeychainRead(kOCTPushPreviewPeerService, account, NULL) isEqualToData:key]) {
        return;
    }
    OCTPushPreviewKeychainWrite(kOCTPushPreviewPeerService, account, key);
}

+ (NSData *)peerKeyForFriendPublicKey:(NSString *)publicKeyHex
{
    NSString *account = OCTPushPreviewAccount(publicKeyHex);
    if (account == nil) {
        return nil;
    }
    NSData *key = OCTPushPreviewKeychainRead(kOCTPushPreviewPeerService, account, NULL);
    return key.length == kOCTPushPreviewKeyLength ? key : nil;
}

+ (void)storeGroupPresence:(NSArray<NSString *> *)hashes forFriendPublicKey:(NSString *)publicKeyHex
{
    OCTPushPreviewStoreHashList(kOCTGroupPresenceDefaultsPrefix, hashes, publicKeyHex);
}

+ (NSArray<NSString *> *)groupPresenceHashesForFriendPublicKey:(NSString *)publicKeyHex
{
    return OCTPushPreviewStoredHashList(kOCTGroupPresenceDefaultsPrefix, publicKeyHex);
}

+ (void)storeGroupWake:(NSArray<NSString *> *)hashes forFriendPublicKey:(NSString *)publicKeyHex
{
    OCTPushPreviewStoreHashList(kOCTGroupWakeDefaultsPrefix, hashes, publicKeyHex);
}

+ (NSArray<NSString *> *)groupWakeHashesForFriendPublicKey:(NSString *)publicKeyHex
{
    return OCTPushPreviewStoredHashList(kOCTGroupWakeDefaultsPrefix, publicKeyHex);
}

+ (BOOL)friendPublicKey:(NSString *)publicKeyHex hasGroupPresenceHash:(NSString *)hash
{
    NSString *account = OCTPushPreviewAccount(publicKeyHex);
    if (account == nil || hash.length != kOCTPushPreviewPresenceHashLength * 2) {
        return NO;
    }
    NSString *defaultsKey = [kOCTGroupPresenceDefaultsPrefix stringByAppendingString:account];
    return [[OCTProfileDefaults arrayForKey:defaultsKey] containsObject:hash.lowercaseString];
}

+ (void)forgetFriendPublicKey:(NSString *)publicKeyHex
{
    NSString *account = OCTPushPreviewAccount(publicKeyHex);
    if (account == nil) {
        return;
    }
    OCTPushPreviewKeychainDelete(kOCTPushPreviewPeerService, account);
    [OCTProfileDefaults removeObjectForKey:[kOCTGroupPresenceDefaultsPrefix stringByAppendingString:account]];
    [OCTProfileDefaults removeObjectForKey:[kOCTGroupWakeDefaultsPrefix stringByAppendingString:account]];

    // Removed or blocked: whatever they still send is not shown.
    NSData *publicKey = OCTPushPreviewDataFromHex(publicKeyHex, kOCTPushPreviewPublicKeyLength);
    @synchronized(self) {
        NSData *held = OCTPushPreviewAllowedRead();
        if (held == nil || ! OCTPushPreviewAllowedContains(held, publicKey)) {
            return;
        }
        NSMutableData *kept = [NSMutableData dataWithCapacity:held.length];
        const uint8_t *bytes = held.bytes;
        for (NSUInteger offset = 0; offset + kOCTPushPreviewPublicKeyLength <= held.length; offset += kOCTPushPreviewPublicKeyLength) {
            if (memcmp(bytes + offset, publicKey.bytes, kOCTPushPreviewPublicKeyLength) != 0) {
                [kept appendBytes:bytes + offset length:kOCTPushPreviewPublicKeyLength];
            }
        }
        if (kept.length == 0) {
            OCTPushPreviewKeychainDelete(kOCTPushPreviewKeychainService, kOCTPushPreviewAllowedAccount);
        }
        else {
            OCTPushPreviewKeychainWrite(kOCTPushPreviewKeychainService, kOCTPushPreviewAllowedAccount, kept);
        }
    }
}

#pragma mark - Message text

static NSString * (^sOCTPushPreviewTextSanitizer)(NSString *) = nil;

+ (NSString * (^)(NSString *))previewTextSanitizer
{
    @synchronized(self) {
        return sOCTPushPreviewTextSanitizer;
    }
}

+ (void)setPreviewTextSanitizer:(NSString * (^)(NSString *))previewTextSanitizer
{
    @synchronized(self) {
        sOCTPushPreviewTextSanitizer = [previewTextSanitizer copy];
    }
}

+ (NSArray<NSString *> *)mentionedMemberKeysInText:(NSString *)text
{
    if (! [text isKindOfClass:[NSString class]]) {
        return @[];
    }
    NSRange open = [text rangeOfString:@"[KQ|m|"];
    if (open.location == NSNotFound) {
        return @[];
    }
    NSUInteger start = NSMaxRange(open);
    NSRange close = [text rangeOfString:@"][KQ/m]" options:0 range:NSMakeRange(start, text.length - start)];
    if (close.location == NSNotFound) {
        return @[];
    }
    NSString *payload = [text substringWithRange:NSMakeRange(start, close.location - start)];
    NSMutableArray<NSString *> *keys = [NSMutableArray array];
    for (NSString *entry in [payload componentsSeparatedByString:@";"]) {
        NSRange colon = [entry rangeOfString:@":"];
        NSString *key = colon.location == NSNotFound ? entry : [entry substringToIndex:colon.location];
        if (OCTPushPreviewDataFromHex(key, kOCTPushPreviewPublicKeyLength) != nil) {
            [keys addObject:key.uppercaseString];
        }
    }
    return keys;
}

+ (NSNumber *)mentionFieldForKind:(NSString *)kind
                    mentionedKeys:(NSArray<NSString *> *)mentionedKeys
                     memberKeyHex:(NSString *)memberKeyHex
{
    if (! [kind isEqualToString:kOCTPushPreviewKindText] || memberKeyHex.length == 0) {
        return nil;
    }
    for (NSString *key in mentionedKeys) {
        if ([key caseInsensitiveCompare:memberKeyHex] == NSOrderedSame) {
            return @1;
        }
    }
    return nil;
}

+ (NSString *)previewTextFromMessageText:(NSString *)text
{
    if (! [text isKindOfClass:[NSString class]] || text.length == 0) {
        return @"";
    }
    NSString * (^sanitizer)(NSString *) = [self previewTextSanitizer];
    NSString *read = sanitizer ? sanitizer(text) : text;
    if (! [read isKindOfClass:[NSString class]]) {
        return @"";
    }
    return [read stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
}

#pragma mark - Building a preview

#pragma mark - Albums

/// The most items an album holds (DESIGN-media-albums.md 2.1; 20 since 03.12.2026, the owner's task 14), as
/// MediaAlbum.maxCount of the app.
static const uint8_t OCTPushPreviewAlbumMaxCount = 20;

/// What the tag of an album says (DESIGN-media-albums.md 2.1): "KQA", version 1, an album id that is not all zero,
/// count 2 to 20, videos at most count, and an index below count for a file (or 0xFF, the caption, for a text). NO for an
/// ordinary id.
static BOOL OCTPushPreviewReadAlbumTag(NSString *idHex,
                                       BOOL asText,
                                       NSString *__autoreleasing *albumIdHex,
                                       NSUInteger *index,
                                       NSUInteger *count,
                                       NSUInteger *videos)
{
    NSData *data = OCTPushPreviewDataFromHex(idHex, 32);
    if (data == nil) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    if (bytes[0] != 0x4B || bytes[1] != 0x51 || bytes[2] != 0x41 || bytes[3] != 0x01) {
        return NO;
    }
    BOOL zero = YES;
    for (NSUInteger i = 4; i < 12; i++) {
        if (bytes[i] != 0) {
            zero = NO;
        }
    }
    uint8_t tagIndex = bytes[12];
    uint8_t tagCount = bytes[13];
    uint8_t tagVideos = bytes[14];
    if (zero || tagCount < 2 || tagCount > OCTPushPreviewAlbumMaxCount || tagVideos > tagCount) {
        return NO;
    }
    if (tagIndex == 0xFF ? ! asText : (asText || tagIndex >= tagCount)) {
        return NO;
    }
    if (albumIdHex) {
        *albumIdHex = OCTPushPreviewHex(bytes + 4, 8);
    }
    if (index) {
        *index = tagIndex;
    }
    if (count) {
        *count = tagCount;
    }
    if (videos) {
        *videos = tagVideos;
    }
    return YES;
}

/// The captions of the albums being sent in this run, by album id.
static NSMutableDictionary<NSString *, NSString *> *OCTPushPreviewAlbumCaptions(void)
{
    static NSMutableDictionary<NSString *, NSString *> *captions;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        captions = [NSMutableDictionary dictionary];
    });
    return captions;
}

+ (BOOL)albumFileWakes:(NSString *)idHex
{
    NSUInteger index = 0;
    if (! OCTPushPreviewReadAlbumTag(idHex, NO, NULL, &index, NULL, NULL)) {
        return YES;
    }
    return index == 0;
}

+ (void)addAlbumWakeFields:(NSMutableDictionary<NSString *, id> *)fields forFileIdHex:(NSString *)idHex
{
    NSString *albumIdHex = nil;
    NSUInteger index = 0;
    NSUInteger count = 0;
    NSUInteger videos = 0;
    if (fields == nil || ! OCTPushPreviewReadAlbumTag(idHex, NO, &albumIdHex, &index, &count, &videos) || index != 0) {
        return;
    }
    fields[@"k"] = videos == count ? kOCTPushPreviewKindVideo : kOCTPushPreviewKindPhoto;
    [fields removeObjectForKey:@"b"];
    fields[@"al"] = albumIdHex;
    fields[@"an"] = @(count);
    fields[@"av"] = @(videos);
    NSString *caption = nil;
    NSMutableDictionary<NSString *, NSString *> *captions = OCTPushPreviewAlbumCaptions();
    @synchronized (captions) {
        caption = captions[albumIdHex];
    }
    NSString *shown = [self previewTextFromMessageText:caption];
    if (shown.length > 0) {
        fields[@"ac"] = shown;
    }
}

/// KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): whom the lines of the files forwarded in this run name and their
/// words, by the file's 32-byte id or an album's id, in upper case.
static NSMutableDictionary<NSString *, NSArray<NSString *> *> *OCTPushPreviewForwardLines(void)
{
    static NSMutableDictionary<NSString *, NSArray<NSString *> *> *lines;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        lines = [NSMutableDictionary dictionary];
    });
    return lines;
}

+ (void)setForwardedName:(NSString *)name words:(NSString *)words forIdHex:(NSString *)idHex
{
    NSString *key = idHex.uppercaseString;
    if ((key.length != 64 || OCTPushPreviewDataFromHex(key, 32) == nil)
        && (key.length != 16 || OCTPushPreviewDataFromHex(key, 8) == nil)) {
        return;
    }
    NSMutableDictionary<NSString *, NSArray<NSString *> *> *lines = OCTPushPreviewForwardLines();
    @synchronized (lines) {
        if (! [name isKindOfClass:[NSString class]]) {
            [lines removeObjectForKey:key];
            return;
        }
        // A file wakes within moments of its Send; a run keeps the last few, as the captions of albums.
        if (lines.count >= 32) {
            [lines removeAllObjects];
        }
        lines[key] = @[[name copy], [words isKindOfClass:[NSString class]] ? [words copy] : @""];
    }
}

+ (void)addForwardWakeFields:(NSMutableDictionary<NSString *, id> *)fields forFileIdHex:(NSString *)idHex
{
    if (fields == nil) {
        return;
    }
    NSString *albumIdHex = [fields[@"al"] isKindOfClass:[NSString class]] ? fields[@"al"] : nil;
    NSString *key = (albumIdHex ?: idHex).uppercaseString;
    if (key.length == 0) {
        return;
    }
    NSArray<NSString *> *line = nil;
    NSMutableDictionary<NSString *, NSArray<NSString *> *> *lines = OCTPushPreviewForwardLines();
    @synchronized (lines) {
        line = lines[key];
    }
    if (line == nil) {
        return;
    }
    fields[@"fn"] = line[0];
    // An album's words are its caption, `ac`.
    NSString *words = albumIdHex == nil ? [self previewTextFromMessageText:line[1]] : @"";
    if (words.length > 0) {
        fields[@"fc"] = words;
    }
}

+ (void)setAlbumCaption:(NSString *)caption forAlbumIdHex:(NSString *)albumIdHex
{
    NSString *key = albumIdHex.lowercaseString;
    if (OCTPushPreviewDataFromHex(key, 8) == nil) {
        return;
    }
    NSMutableDictionary<NSString *, NSString *> *captions = OCTPushPreviewAlbumCaptions();
    @synchronized (captions) {
        if (caption.length == 0) {
            [captions removeObjectForKey:key];
            return;
        }
        // An album's item 0 wakes within moments of its Send; a run keeps the last few.
        if (captions.count >= 32) {
            [captions removeAllObjects];
        }
        captions[key] = [caption copy];
    }
}

+ (NSString *)kindForFileName:(NSString *)fileName
{
    NSString *lower = fileName.lowercaseString ?: @"";
    if ([self isVoiceNoteName:fileName]) {
        return kOCTPushPreviewKindVoice;
    }
    NSString *extension = lower.pathExtension;
    if ([@[@"mp4", @"mov", @"m4v", @"webm", @"mkv", @"3gp", @"avi"] containsObject:extension]
        || [self platformReportsVideoForName:fileName]) {
        return kOCTPushPreviewKindVideo;
    }
    // KHANDAQ (12.12.2026, docs/PUSH_PREVIEWS.md): avif too.
    if ([@[@"jpg", @"jpeg", @"png", @"gif", @"heic", @"heif", @"webp", @"avif"] containsObject:extension]) {
        return kOCTPushPreviewKindPhoto;
    }
    return kOCTPushPreviewKindFile;
}

// KHANDAQ (28.12.2026, docs/PUSH_PREVIEWS.md "Kinds from a file"): the video type the platform reports for a name,
// as Android's push takes the MIME type it guesses from the name (video/*). Here the type of the extension of the
// name as it is shown (fileUTIFromFileName takes it so too) conforms to public.movie and not to public.audio: audio
// stays a file on any version of iOS that would declare a type both. On iOS 26.5 none of 196 extensions probed is
// both, an m4a being audio alone. An extension iOS does not know gives a dynamic type of public.data.
+ (BOOL)platformReportsVideoForName:(NSString *)fileName
{
    NSString *extension = [OCTFileTools displaySafeFileName:fileName].lowercaseString.pathExtension;
    if (extension.length == 0) {
        return NO;
    }
    UTType *type = [UTType typeWithFilenameExtension:extension];
    return [type conformsToType:UTTypeMovie] && ! [type conformsToType:UTTypeAudio];
}

+ (BOOL)isVoiceNoteName:(NSString *)name
{
    if (! [name isKindOfClass:[NSString class]]) {
        return NO;
    }
    static NSRegularExpression *rule;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        // At least one character of any kind, then .file.m4a, or Android's .file.m4a, _, 30 to 43 letters and digits
        // and .m4a: letters written out, the Latin ones alone, never a case-insensitive match, which takes some others.
        rule = [NSRegularExpression
            regularExpressionWithPattern:@"\\A.+\\.[Ff][Ii][Ll][Ee]\\.[Mm]4[Aa](?:_[A-Za-z0-9]{30,43}\\.[Mm]4[Aa])?\\z"
                                 options:NSRegularExpressionDotMatchesLineSeparators
                                   error:NULL];
    });
    return [rule firstMatchInString:name options:0 range:NSMakeRange(0, name.length)] != nil;
}

+ (NSString *)prefixOfString:(NSString *)text characters:(NSUInteger)limit
{
    if (! [text isKindOfClass:[NSString class]] || text.length == 0 || limit == 0) {
        return @"";
    }
    __block NSUInteger count = 0;
    __block NSUInteger end = 0;
    [text enumerateSubstringsInRange:NSMakeRange(0, text.length)
                             options:NSStringEnumerationByComposedCharacterSequences | NSStringEnumerationSubstringNotRequired
                          usingBlock:^(NSString *substring, NSRange range, NSRange enclosingRange, BOOL *stop) {
        if (count == limit) {
            *stop = YES;
            return;
        }
        count++;
        end = NSMaxRange(range);
    }];
    return [text substringToIndex:end];
}

+ (NSData *)plaintextWithFields:(NSDictionary<NSString *, id> *)fields
{
    NSString *kind = fields[@"k"];
    if (! [kind isKindOfClass:[NSString class]] || kind.length == 0) {
        return nil;
    }

    NSMutableDictionary<NSString *, id> *current = [fields mutableCopy];
    current[@"v"] = @1;

    NSUInteger bodyLimit = [kind isEqualToString:kOCTPushPreviewKindReaction] ? 80 : 140;
    void (^limitText)(NSString *, NSUInteger) = ^(NSString *name, NSUInteger limit) {
        NSString *value = current[name];
        if ([value isKindOfClass:[NSString class]]) {
            NSString *shortened = [self prefixOfString:value characters:limit];
            if (shortened.length > 0) {
                current[name] = shortened;
            }
            else {
                [current removeObjectForKey:name];
            }
        }
    };
    limitText(@"b", bodyLimit);
    limitText(@"n", 48);
    limitText(@"g", 48);
    // KHANDAQ (media albums): an album's caption is cut as the text is.
    limitText(@"ac", 140);
    // KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): a forwarded file's line, whom it names as `n` is cut and its words
    // as the text; `fn` "" says a line that names nobody and stays.
    NSString *forwardName = current[@"fn"];
    if ([forwardName isKindOfClass:[NSString class]]) {
        current[@"fn"] = [self prefixOfString:forwardName characters:48];
    }
    else {
        [current removeObjectForKey:@"fn"];
        [current removeObjectForKey:@"fc"];
    }
    limitText(@"fc", 140);
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.10 rule 37): the topic of a group event, `tid` a topic id alone,
    // and its title `tt` with it, cut as a name is.
    id topicId = current[@"tid"];
    if (! [topicId isKindOfClass:[NSString class]] || ! [OCTForumTopicRules isTopicId:topicId]) {
        [current removeObjectsForKeys:@[@"tid", @"tt"]];
    }
    limitText(@"tt", 48);

    NSData *data = OCTPushPreviewSerialize(current);

    // KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md "Over 900 bytes"): escapes and four-byte characters can push the
    // longest preview past the limit: `fc` goes whole first, then `ac` whole, then the text is cut, then the group's
    // name, a whole character at a time, and a field with nothing left goes; `n`, `fn` and `k` are never cut. KHANDAQ
    // (GRP-16, rule 39): before all of them `tt` goes whole; `tid` is never cut.
    for (NSString *name in @[@"tt", @"fc", @"ac"]) {
        if (data.length > kOCTPushPreviewMaxPlaintextBytes && current[name] != nil) {
            [current removeObjectForKey:name];
            data = OCTPushPreviewSerialize(current);
        }
    }
    for (NSString *name in @[@"b", @"g"]) {
        if (data.length > kOCTPushPreviewMaxPlaintextBytes && [current[name] isKindOfClass:[NSString class]]) {
            data = [self serializeShortening:name of:current];
        }
    }
    return data.length <= kOCTPushPreviewMaxPlaintextBytes ? data : nil;
}

/// The serialised `fields` with `name` cut to the most whole characters with which it fits, or removed when none
/// fits; `fields` keep what is left of it.
+ (NSData *)serializeShortening:(NSString *)name of:(NSMutableDictionary<NSString *, id> *)fields
{
    NSString *value = fields[name];
    __block NSUInteger characters = 0;
    [value enumerateSubstringsInRange:NSMakeRange(0, value.length)
                              options:NSStringEnumerationByComposedCharacterSequences | NSStringEnumerationSubstringNotRequired
                           usingBlock:^(NSString *substring, NSRange range, NSRange enclosingRange, BOOL *stop) {
        characters++;
    }];
    // The JSON grows with the prefix: the most characters known to fit (low) and the most there can be (high; the
    // whole value does not fit).
    NSUInteger low = 0;
    NSUInteger high = characters == 0 ? 0 : characters - 1;
    while (low < high) {
        NSUInteger middle = low + (high - low + 1) / 2;
        fields[name] = [self prefixOfString:value characters:middle];
        NSData *data = OCTPushPreviewSerialize(fields);
        if (data != nil && data.length <= kOCTPushPreviewMaxPlaintextBytes) {
            low = middle;
        }
        else {
            high = middle - 1;
        }
    }
    if (low > 0) {
        fields[name] = [self prefixOfString:value characters:low];
    }
    else {
        [fields removeObjectForKey:name];
    }
    return OCTPushPreviewSerialize(fields);
}

+ (NSString *)sealPlaintext:(NSData *)plaintext key:(NSData *)key nonce:(NSData *)nonce
{
    if (key.length != kOCTPushPreviewKeyLength || plaintext.length == 0
        || plaintext.length > kOCTPushPreviewMaxPlaintextBytes
        || (nonce != nil && nonce.length != kOCTPushPreviewNonceLength)) {
        return nil;
    }

    uint8_t nonceBytes[kOCTPushPreviewNonceLength];
    if (nonce != nil) {
        memcpy(nonceBytes, nonce.bytes, sizeof(nonceBytes));
    }
    else if (SecRandomCopyBytes(kSecRandomDefault, sizeof(nonceBytes), nonceBytes) != errSecSuccess) {
        return nil;
    }

    NSMutableData *sealed = [NSMutableData dataWithLength:1 + kOCTPushPreviewNonceLength + plaintext.length + kOCTPushPreviewTagLength];
    uint8_t *out = sealed.mutableBytes;
    out[0] = kOCTPushPreviewSealVersion;
    memcpy(out + 1, nonceBytes, sizeof(nonceBytes));

    unsigned long long cipherLength = 0;
    int result = crypto_aead_chacha20poly1305_ietf_encrypt(out + 1 + kOCTPushPreviewNonceLength, &cipherLength,
                                                           plaintext.bytes, plaintext.length,
                                                           (const unsigned char *)kOCTPushPreviewAssociatedData,
                                                           strlen(kOCTPushPreviewAssociatedData),
                                                           NULL, nonceBytes, key.bytes);
    if (result != 0 || cipherLength != plaintext.length + kOCTPushPreviewTagLength) {
        return nil;
    }

    NSString *encoded = [sealed base64EncodedStringWithOptions:0];
    encoded = [encoded stringByReplacingOccurrencesOfString:@"+" withString:@"-"];
    encoded = [encoded stringByReplacingOccurrencesOfString:@"/" withString:@"_"];
    encoded = [encoded stringByReplacingOccurrencesOfString:@"=" withString:@""];
    return encoded.length <= kOCTPushPreviewMaxSealedCharacters ? encoded : nil;
}

+ (NSString *)pidForEventKey:(NSString *)eventKey key:(NSData *)key
{
    uint8_t pid[kOCTPushPreviewPidLength];

    if (eventKey.length > 0 && key.length == kOCTPushPreviewKeyLength) {
        NSMutableData *message = [NSMutableData dataWithBytes:kOCTPushPreviewEventLabel length:strlen(kOCTPushPreviewEventLabel)];
        [message appendData:[eventKey dataUsingEncoding:NSUTF8StringEncoding]];
        uint8_t digest[CC_SHA256_DIGEST_LENGTH];
        CCHmac(kCCHmacAlgSHA256, key.bytes, key.length, message.bytes, message.length, digest);
        memcpy(pid, digest, sizeof(pid));
    }
    else if (SecRandomCopyBytes(kSecRandomDefault, sizeof(pid), pid) != errSecSuccess) {
        arc4random_buf(pid, sizeof(pid));
    }
    return OCTPushPreviewHex(pid, sizeof(pid));
}

+ (NSDictionary<NSString *, NSString *> *)wakeFieldsForFriendPublicKey:(NSString *)publicKeyHex
                                                                 fields:(NSDictionary<NSString *, id> *)fields
{
    return [self wakeFieldsForFriendPublicKey:publicKeyHex fields:fields pidOrNil:nil];
}

+ (NSDictionary<NSString *, NSString *> *)wakeFieldsForFriendPublicKey:(NSString *)publicKeyHex
                                                                 fields:(NSDictionary<NSString *, id> *)fields
                                                                    pid:(NSString *)pid
{
    NSCharacterSet *notHex = [[NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdef"] invertedSet];
    if (pid.length != kOCTPushPreviewPidLength * 2 || [pid rangeOfCharacterFromSet:notHex].location != NSNotFound) {
        return nil;
    }
    return [self wakeFieldsForFriendPublicKey:publicKeyHex fields:fields pidOrNil:pid];
}

+ (NSDictionary<NSString *, NSString *> *)wakeFieldsForFriendPublicKey:(NSString *)publicKeyHex
                                                                 fields:(NSDictionary<NSString *, id> *)fields
                                                               pidOrNil:(NSString *)pid
{
    NSData *key = [self peerKeyForFriendPublicKey:publicKeyHex];
    if (key == nil) {
        return nil;
    }
    NSData *plaintext = [self plaintextWithFields:fields];
    NSString *preview = plaintext ? [self sealPlaintext:plaintext key:key nonce:nil] : nil;
    if (preview == nil) {
        return nil;
    }
    NSString *eventKey = [fields[@"h"] isKindOfClass:[NSString class]] ? fields[@"h"] : nil;
    return @{
        kOCTPushPreviewWakeFieldPreview : preview,
        kOCTPushPreviewWakeFieldPid : pid ?: [self pidForEventKey:eventKey key:key],
    };
}

+ (NSString *)newCallEventId
{
    return [self pidForEventKey:nil key:[NSData data]];
}

@end

@implementation OCTPushPreviewGroup

- (instancetype)initWithChatIdHex:(NSString *)chatIdHex
                    ownPeerKeyHex:(NSString *)ownPeerKeyHex
                            muted:(BOOL)muted
              mutedMemberKeyHexes:(NSArray<NSString *> *)mutedMemberKeyHexes
{
    self = [super init];
    if (self) {
        _chatIdHex = [chatIdHex copy];
        _ownPeerKeyHex = [ownPeerKeyHex copy];
        _muted = muted;
        _mutedMemberKeyHexes = [mutedMemberKeyHexes copy] ?: @[];
    }
    return self;
}

@end
