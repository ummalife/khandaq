// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTAutoDeleteBook.h"
#import "OCTChatBadgeRules.h"
#import "OCTSubmanagerChatsImpl.h"
#import "OCTWakeService.h"
#import "OCTManagerConfiguration.h"
#import "OCTPushUrlValidator.h"
#import "OCTPushPreview.h"
#import "OCTPushRows.h"
#import "OCTPushRoutes.h"
#import "OCTProfileDefaults.h"
#import "OCTFriendKeepalive.h"
#import "OCTMessageChunks.h"
#import "OCTEditSlices.h"
#import "OCTSubmanagerFriends.h"
#import "OCTSubmanagerFiles.h"
#import "OCTTox.h"
#import "OCTRealmManager.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageText.h"
#import "OCTMessageFile.h"
#import "OCTMessageCall.h"
#import "OCTChat.h"
#import "OCTFriend.h"
#import "OCTGroupPeer.h"
#import "OCTLogging.h"
#import "OCTSendMessageOperation.h"
#import "OCTSeenReceipt.h"
#import "OCTTox+Private.h"
#import "OCTToxOptions+Private.h"
#import <CommonCrypto/CommonHMAC.h>
#import <QuartzCore/QuartzCore.h>
#import <Security/Security.h>
#if __has_include(<Firebase/Firebase.h>)
#import <Firebase/Firebase.h>
#define OCTHasFirebase 1
#else
#define OCTHasFirebase 0
#endif

#if OCTHasFirebase
/// KHANDAQ (task 18, I9; docs/DESIGN-spaces.md 10): our own FCM token, for the profile that registers push; the second
/// space registers none until R2, so for it there is no token to give anyone (OCTPushPreview.ownPushRegistered).
/// KHANDAQ (SEC-05): nor for the main space at Off (OCTPushPreview.ownPushOff).
static inline NSString *OCTOwnFCMToken(void)
{
    return [OCTPushPreview ownWakeToken:[FIRMessaging messaging].FCMToken];
}
#endif

static void triggerPush(NSString *used_pushToken,
                        NSString *msgv3HashHex,
                        OCTSubmanagerChatsImpl *strongSelf,
                        OCTChat *chat,
                        OCTSubmanagerChatsImpl *sender);
static void triggerPushWithPreview(NSString *used_pushToken,
                                   NSString *msgv3HashHex,
                                   OCTSubmanagerChatsImpl *strongSelf,
                                   OCTChat *chat,
                                   NSDictionary<NSString *, NSString *> *previewFields,
                                   int maxAttempts,
                                   OCTSubmanagerChatsImpl *sender);
static NSString *khandaqAppendRelayAuth(NSString *baseURL);
static NSMutableURLRequest *khandaqBuildWakeRequest(NSString *pushToken);
static void khandaqAddPreviewToWakeRequest(NSMutableURLRequest *request, NSDictionary<NSString *, NSString *> *previewFields);

NSNotificationName const kOCTMessageReactionNotification = @"kOCTMessageReactionNotification";
NSString *const kOCTMessageReactionChatUniqueIdentifierKey = @"chatUniqueIdentifier";
NSString *const kOCTMessageReactionMessageUniqueIdentifierKey = @"messageUniqueIdentifier";
NSString *const kOCTMessageReactionEmojiKey = @"emoji";
NSString *const kOCTMessageReactionReactorNameKey = @"reactorName";
NSString *const kOCTMessageReactionEventKeyKey = @"eventKey";
NSNotificationName const kOCTAutoDeleteDidRemoveMessagesNotification = @"kOCTAutoDeleteDidRemoveMessagesNotification";
NSString *const kOCTAutoDeleteRemovedIdentifiersKey = @"identifiers";
NSString *const kOCTAutoDeleteRemovedEventKeysKey = @"eventKeys";
NSString *const kOCTAutoDeleteRemovedChatsKey = @"chats";
NSNotificationName const kOCTPushRowTakenNotification = @"kOCTPushRowTakenNotification";
NSString *const kOCTPushRowTakenChatKey = @"chat";
NSString *const kOCTPushRowTakenSenderKey = @"sender";

/// KHANDAQ (task 57): now, in ms since 1970.
static int64_t OCTPushRowsNowMs(void)
{
    return (int64_t)llround([[NSDate date] timeIntervalSince1970] * 1000.0);
}

/**
 * KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the keys the rule of a row from a push asks
 * of, in the profile's key-value rows (kOCTPushRowMarkKeyPrefix and the key, when in ms). Read there; what the rule
 * writes and forgets is held here, for the caller to write in the transaction that goes with it.
 */
@interface OCTRealmPushRowMarks : NSObject <OCTPushRowMarks>

@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, NSString *> *written;
@property (strong, nonatomic, readonly) NSMutableSet<NSString *> *forgotten;

- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager;

@end

@implementation OCTRealmPushRowMarks {
    OCTRealmManager *_realmManager;
}

- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager
{
    self = [super init];
    if (! self) {
        return nil;
    }
    _realmManager = realmManager;
    _written = [NSMutableDictionary dictionary];
    _forgotten = [NSMutableSet set];
    return self;
}

- (NSNumber *)takenAtOfKey:(NSString *)key
{
    NSString *stored = [kOCTPushRowMarkKeyPrefix stringByAppendingString:key];
    if ([self.forgotten containsObject:stored]) {
        return nil;
    }
    NSString *value = self.written[stored] ?: [_realmManager ngcValueForKey:stored];
    return value.length > 0 ? @(value.longLongValue) : nil;
}

- (void)setTakenAt:(int64_t)atMs forKey:(NSString *)key
{
    NSString *stored = [kOCTPushRowMarkKeyPrefix stringByAppendingString:key];
    [self.forgotten removeObject:stored];
    self.written[stored] = [NSString stringWithFormat:@"%lld", (long long)atMs];
}

- (void)forgetKey:(NSString *)key
{
    NSString *stored = [kOCTPushRowMarkKeyPrefix stringByAppendingString:key];
    [self.written removeObjectForKey:stored];
    [self.forgotten addObject:stored];
}

@end
// KHANDAQ (task 31): at most this many messages go in one sweep; the next sweep follows at once.
static const NSUInteger kOCTAutoDeleteSweepMost = 200;
int bin_to_hex(const char *bin_id, size_t bin_id_size, char *output);

#pragma mark - KHANDAQ (audit A47) push.khandaq.org certificate pinning

// KHANDAQ (audit 2026-08-20): this is a CA-ANCHOR RESTRICTION, not leaf/SPKI pinning — it requires
// the host to chain to Let's Encrypt, and does not bind the server's own key. Named accordingly so
// nobody assumes the stronger property.
//
// The anchor set was REFRESHED because the live chain has already moved to LE's new hierarchy:
//   leaf <- YE1 <- Root YE <- ISRG Root X2 <- ISRG Root X1
// Only the cross-signs at the top still let a chain terminate at X1/X2. Because
// SecTrustSetAnchorCertificatesOnly(true) removes the system trust store from the evaluation, the
// chain has to be buildable from what the SERVER sends plus what is embedded here — so the day LE
// trims the cross-signs (the normal end state for a new root), evaluation fails and this delegate
// CANCELS the challenge: push wakeups stop, silently, until the 2027-08-01 expiry falls open.
// Root YE is therefore embedded as a third anchor. Keep this set in step with the Android pin-set
// in res/xml/network_security_config.xml — same policy, expressed twice, drifts silently.
//
// Pin the push wake endpoint to the STABLE Let's Encrypt trust anchors (ISRG Root X1 + X2 + Root YE) using
// Apple's own trust evaluator restricted to those anchors -- no hand-rolled SPKI/ASN.1 that could be
// miscomputed. Defensive by design: any INTERNAL problem (embedded roots fail to load, no server
// trust, host mismatch, or past the hard expiry) FALLS BACK to default validation, so an
// implementation bug can never brick legitimate push; only a genuine cert substitution that fails to
// chain to the ISRG roots is rejected. The roots survive routine LE leaf/intermediate rotation.
// Refresh the embedded roots + expiry in a client release BEFORE the expiry date.
//
// KHANDAQ (audit 2026-08-21, K-08): the note here used to read "the roots (valid to 2035)", which was
// wrong in the direction that matters. Re-derived from the DER below: X1 notAfter 2035-06-04,
// X2 2040-09-17, Root YE 2032-09-02. Root YE — the anchor the chain is MIGRATING TO — is the
// shortest-lived of the three, the opposite of what "valid to 2035" suggests to whoever next has to
// judge how urgent a refresh is. scripts/check-push-ca-anchors.py now fails CI when this set drifts
// from the Android pin-set, when the two copies of the expiry date disagree, or when the expiry comes
// within 120 days.
static NSString *const kKhandaqPushPinnedHost = @"push.khandaq.org";
// ISRG Root X1 (RSA 4096), SHA-256 fp 96:BC:EC:...:08:C6
static NSString *const kKhandaqISRGRootX1B64 = @"MIIFazCCA1OgAwIBAgIRAIIQz7DSQONZRGPgu2OCiwAwDQYJKoZIhvcNAQELBQAwTzELMAkGA1UEBhMCVVMxKTAnBgNVBAoTIEludGVybmV0IFNlY3VyaXR5IFJlc2VhcmNoIEdyb3VwMRUwEwYDVQQDEwxJU1JHIFJvb3QgWDEwHhcNMTUwNjA0MTEwNDM4WhcNMzUwNjA0MTEwNDM4WjBPMQswCQYDVQQGEwJVUzEpMCcGA1UEChMgSW50ZXJuZXQgU2VjdXJpdHkgUmVzZWFyY2ggR3JvdXAxFTATBgNVBAMTDElTUkcgUm9vdCBYMTCCAiIwDQYJKoZIhvcNAQEBBQADggIPADCCAgoCggIBAK3oJHP0FDfzm54rVygch77ct984kIxuPOZXoHj3dcKi/vVqbvYATyjb3miGbESTtrFj/RQSa78f0uoxmyF+0TM8ukj13Xnfs7j/EvEhmkvBioZxaUpmZmyPfjxwv60pIgbz5MDmgK7iS4+3mX6UA5/TR5d8mUgjU+g4rk8Kb4Mu0UlXjIB0ttov0DiNewNwIRt18jA8+o+u3dpjq+sWT8KOEUt+zwvo/7V3LvSye0rgTBIlDHCNAymg4VMk7BPZ7hm/ELNKjD+Jo2FR3qyHB5T0Y3HsLuJvW5iB4YlcNHlsdu87kGJ55tukmi8mxdAQ4Q7e2RCOFvu396j3x+UCB5iPNgiV5+I3lg02dZ77DnKxHZu8A/lJBdiB3QW0KtZB6awBdpUKD9jf1b0SHzUvKBds0pjBqAlkd25HN7rOrFleaJ1/ctaJxQZBKT5ZPt0m9STJEadao0xAH0ahmbWnOlFuhjuefXKnEgV4We0+UXgVCwOPjdAvBbI+e0ocS3MFEvzG6uBQE3xDk3SzynTnjh8BCNAw1FtxNrQHusEwMFxIt4I7mKZ9YIqioymCzLq9gwQbooMDQaHWBfEbwrbwqHyGO0aoSCqI3Haadr8faqU9GY/rOPNk3sgrDQoo//fb4hVC1CLQJ13hef4Y53CIrU7m2Ys6xt0nUW7/vGT1M0NPAgMBAAGjQjBAMA4GA1UdDwEB/wQEAwIBBjAPBgNVHRMBAf8EBTADAQH/MB0GA1UdDgQWBBR5tFnme7bl5AFzgAiIyBpY9umbbjANBgkqhkiG9w0BAQsFAAOCAgEAVR9YqbyyqFDQDLHYGmkgJykIrGF1XIpu+ILlaS/V9lZLubhzEFnTIZd+50xx+7LSYK05qAvqFyFWhfFQDlnrzuBZ6brJFe+GnY+EgPbk6ZGQ3BebYhtF8GaV0nxvwuo77x/Py9auJ/GpsMiu/X1+mvoiBOv/2X/qkSsisRcOj/KKNFtY2PwByVS5uCbMiogziUwthDyC3+6WVwW6LLv3xLfHTjuCvjHIInNzktHCgKQ5ORAzI4JMPJ+GslWYHb4phowim57iaztXOoJwTdwJx4nLCgdNbOhdjsnvzqvHu7UrTkXWStAmzOVyyghqpZXjFaH3pO3JLF+l+/+sKAIuvtd7u+Nxe5AW0wdeRlN8NwdCjNPElpzVmbUq4JUagEiuTDkHzsxHpFKVK7q4+63SM1N95R1NbdWhscdCb+ZAJzVcoyi3B43njTOQ5yOf+1CceWxG1bQVs5ZufpsMljq4Ui0/1lvh+wjChP4kqKOJ2qxq4RgqsahDYVvTH9w7jXbyLeiNdd8XM2w9U/t7y0Ff/9yi0GE44Za4rF2LN9d11TPAmRGunUHBcnWEvgJBQl9nJEiU0Zsnvgc/ubhPgXRR4Xq37Z0j4r7g1SgEEzwxA57demyPxgcYxn/eR44/KJ4EBs+lVDR3veyJm+kXQ99b21/+jh5Xos1AnX5iItreGCc=";
// ISRG Root X2 (ECDSA P-384), SHA-256 fp 69:72:9B:...:14:70
static NSString *const kKhandaqISRGRootX2B64 = @"MIICGzCCAaGgAwIBAgIQQdKd0XLq7qeAwSxs6S+HUjAKBggqhkjOPQQDAzBPMQswCQYDVQQGEwJVUzEpMCcGA1UEChMgSW50ZXJuZXQgU2VjdXJpdHkgUmVzZWFyY2ggR3JvdXAxFTATBgNVBAMTDElTUkcgUm9vdCBYMjAeFw0yMDA5MDQwMDAwMDBaFw00MDA5MTcxNjAwMDBaME8xCzAJBgNVBAYTAlVTMSkwJwYDVQQKEyBJbnRlcm5ldCBTZWN1cml0eSBSZXNlYXJjaCBHcm91cDEVMBMGA1UEAxMMSVNSRyBSb290IFgyMHYwEAYHKoZIzj0CAQYFK4EEACIDYgAEzZvVn4CDCuwJSvMWSj5cz3es3mcFDR0HttwW+1qLFNvicWDEukWVEYmO6gbf9yoWHKS5xcUy4APgHoIYOIvXRdgKam7mAHf7AlF9ItgKbppbd9/w+kHsOdx1ymgHDB/qo0IwQDAOBgNVHQ8BAf8EBAMCAQYwDwYDVR0TAQH/BAUwAwEB/zAdBgNVHQ4EFgQUfEKWrt5LSDv6kviejM9ti6lyN5UwCgYIKoZIzj0EAwMDaAAwZQIwe3lORlCEwkSHRhtFcP9Ymd70/aTSVaYgLXTWNLxBo1BfASdWtL4ndQavEi51mI38AjEAi/V3bNTIZargCyzuFJ0nN6T5U6VR5CmD1/iQMVtCnwr1/q4AaOeMSQ+2b1tbFfLn";
// ISRG Root YE (ECDSA P-384, valid to 2032) — the anchor LE is migrating to. Cross-signed by
// ISRG Root X2 above, verified with `openssl verify -partial_chain -trusted <X2>`, so it chains
// to a key that was already trusted here before it was added.
static NSString *const kKhandaqISRGRootYEB64 = @"MIICpjCCAiugAwIBAgIRAIchZfw0tuX7qK3Vs3BftTowCgYIKoZIzj0EAwMwTzELMAkGA1UEBhMCVVMxKTAnBgNVBAoTIEludGVybmV0IFNlY3VyaXR5IFJlc2VhcmNoIEdyb3VwMRUwEwYDVQQDEwxJU1JHIFJvb3QgWDIwHhcNMjYwNTEzMDAwMDAwWhcNMzIwOTAyMjM1OTU5WjAuMQswCQYDVQQGEwJVUzENMAsGA1UEChMESVNSRzEQMA4GA1UEAxMHUm9vdCBZRTB2MBAGByqGSM49AgEGBSuBBAAiA2IABDwS/6vhrcVqcbBo+wgdI3fwn9x7DNJJOY/lTOti0vkwuRN87RhEhTH17E7XyFjWsPYhIPt/wzOqxTd2b+4ZJNy9ID04YywF9U5zasDVyGSNErVNtz8uSGh5izW87j77GaOB6zCB6DAOBgNVHQ8BAf8EBAMCAQYwEwYDVR0lBAwwCgYIKwYBBQUHAwEwDwYDVR0TAQH/BAUwAwEB/zAdBgNVHQ4EFgQUo8gmWo6hTNA1Y/ybI8g6rlbzT1YwHwYDVR0jBBgwFoAUfEKWrt5LSDv6kviejM9ti6lyN5UwMgYIKwYBBQUHAQEEJjAkMCIGCCsGAQUFBzAChhZodHRwOi8veDIuaS5sZW5jci5vcmcvMBMGA1UdIAQMMAowCAYGZ4EMAQIBMCcGA1UdHwQgMB4wHKAaoBiGFmh0dHA6Ly94Mi5jLmxlbmNyLm9yZy8wCgYIKoZIzj0EAwMDaQAwZgIxAMU19WCtmxVND8UHBZRoma49Z7jPs64Dma0eTu1OChVbB/2J7GV3nvYKAx54uk1G9QIxAO0miLVJu8PLNiXXXkiE/gsK3CTRTF/aeo4bMX42Zw40csRU6AC26hSW1/IWaas6dg==";

#if DEBUG
#pragma mark - KHANDAQ (D1 of 14.12.2026) the relay of a walk, Debug builds only

/// KHANDAQ (docs/WAKE.md 8, as the desktop's WakeRelay): a Debug build may send the calls to the push relay to a relay
/// of its own on the computer: KHANDAQ_QA_WAKE_RELAY, the URL of its /wake (a call keeps its path below it), and
/// KHANDAQ_QA_WAKE_ANCHORS, a PEM file of the CA of its certificate, which then takes the place of the relay's
/// anchors. A Release build never reads them (scripts/check-ios-qa-hooks.py): whoever sets the environment of the
/// process could otherwise send every call to the relay elsewhere and trust a certificate of their own for it.
static NSURLComponents *KhandaqQARelay(void)
{
    NSString *relay = [NSProcessInfo processInfo].environment[@"KHANDAQ_QA_WAKE_RELAY"];
    NSURLComponents *components = relay.length > 0 ? [NSURLComponents componentsWithString:relay] : nil;
    if (components == nil || ! [components.scheme isEqualToString:@"https"] || components.host.length == 0) {
        return nil;
    }
    return components;
}

/// `request` as it goes to the relay of the walk, or as it is.
static NSURLRequest *KhandaqQARelayRequest(NSURLRequest *request)
{
    NSURLComponents *relay = KhandaqQARelay();
    if (relay == nil || ! [request.URL.host isEqualToString:kKhandaqPushPinnedHost]) {
        return request;
    }
    NSURLComponents *target = [NSURLComponents componentsWithURL:request.URL resolvingAgainstBaseURL:NO];
    NSString *base = relay.path ?: @"";
    if ([base hasSuffix:@"/wake"]) {
        base = [base substringToIndex:base.length - @"/wake".length];
    }
    target.scheme = relay.scheme;
    target.host = relay.host;
    target.port = relay.port;
    target.path = [base stringByAppendingString:target.path ?: @""];
    NSMutableURLRequest *moved = [request mutableCopy];
    moved.URL = target.URL;
    return moved;
}

/// The certificates of the PEM file KHANDAQ_QA_WAKE_ANCHORS names; nil without one.
static NSArray *KhandaqQAAnchors(void)
{
    NSString *path = [NSProcessInfo processInfo].environment[@"KHANDAQ_QA_WAKE_ANCHORS"];
    NSString *pem = path.length > 0 ? [NSString stringWithContentsOfFile:path encoding:NSUTF8StringEncoding error:nil] : nil;
    if (pem.length == 0) {
        return nil;
    }
    NSMutableArray *anchors = [NSMutableArray array];
    NSArray<NSString *> *blocks = [pem componentsSeparatedByString:@"-----BEGIN CERTIFICATE-----"];
    for (NSUInteger index = 1; index < blocks.count; index++) {
        NSRange end = [blocks[index] rangeOfString:@"-----END CERTIFICATE-----"];
        if (end.location == NSNotFound) {
            continue;
        }
        NSString *base64 = [blocks[index] substringToIndex:end.location];
        NSData *der = [[NSData alloc] initWithBase64EncodedString:base64
                                                          options:NSDataBase64DecodingIgnoreUnknownCharacters];
        SecCertificateRef certificate = der ? SecCertificateCreateWithData(NULL, (__bridge CFDataRef)der) : NULL;
        if (certificate != NULL) {
            [anchors addObject:(__bridge_transfer id)certificate];
        }
    }
    return anchors.count > 0 ? anchors : nil;
}
#endif

// KHANDAQ (NET-02; docs/WAKE.md 5.6, docs/NETWORK.md rules 47 to 49): the way a call to the push relay goes.
@interface KhandaqRelayRoute ()

- (instancetype)initWithKind:(KhandaqRelayRouteKind)kind
                   proxyType:(OCTToxProxyType)proxyType
                   proxyHost:(NSString *)proxyHost
                   proxyPort:(uint16_t)proxyPort NS_DESIGNATED_INITIALIZER;

@end

@implementation KhandaqRelayRoute

- (instancetype)initWithKind:(KhandaqRelayRouteKind)kind
                   proxyType:(OCTToxProxyType)proxyType
                   proxyHost:(NSString *)proxyHost
                   proxyPort:(uint16_t)proxyPort
{
    self = [super init];
    if (self) {
        _kind = kind;
        _proxyType = proxyType;
        _proxyHost = [proxyHost copy] ?: @"";
        _proxyPort = proxyPort;
    }
    return self;
}

+ (instancetype)directRoute
{
    return [[self alloc] initWithKind:KhandaqRelayRouteKindDirect proxyType:OCTToxProxyTypeNone proxyHost:@"" proxyPort:0];
}

+ (instancetype)heldRoute
{
    return [[self alloc] initWithKind:KhandaqRelayRouteKindHeld proxyType:OCTToxProxyTypeNone proxyHost:@"" proxyPort:0];
}

+ (instancetype)routeThroughProxyOfType:(OCTToxProxyType)type host:(NSString *)host port:(uint16_t)port
{
    if ((type != OCTToxProxyTypeSocks5 && type != OCTToxProxyTypeHTTP) || host.length == 0 || port == 0) {
        return [self heldRoute];
    }
    return [[self alloc] initWithKind:KhandaqRelayRouteKindProxy proxyType:type proxyHost:host proxyPort:port];
}

+ (instancetype)routeOfConfiguration:(OCTManagerConfiguration *)configuration
{
    if (configuration == nil || configuration.networkHeld) {
        return [self heldRoute];
    }
    OCTToxOptions *options = configuration.options;
    if (options.proxyType == OCTToxProxyTypeNone) {
        return [self directRoute];
    }
    return [self routeThroughProxyOfType:options.proxyType host:options.proxyHost port:options.proxyPort];
}

- (nullable NSDictionary<NSString *, id> *)connectionProxyDictionary
{
    switch (self.kind) {
        case KhandaqRelayRouteKindDirect:
            return @{};
        case KhandaqRelayRouteKindHeld:
            return nil;
        case KhandaqRelayRouteKindProxy:
            break;
    }
    if (self.proxyType == OCTToxProxyTypeSocks5) {
        // SOCKS5 with the name of the host: the proxy looks the relay up, never this device.
        return @{
            (__bridge NSString *)kCFStreamPropertySOCKSProxyHost : self.proxyHost,
            (__bridge NSString *)kCFStreamPropertySOCKSProxyPort : @(self.proxyPort),
            (__bridge NSString *)kCFStreamPropertySOCKSVersion : (__bridge NSString *)kCFStreamSocketSOCKSVersion5,
        };
    }
    // An HTTP proxy that answers CONNECT, for https (and http, which no call to the relay uses).
    return @{
        @"HTTPSEnable" : @1,
        @"HTTPSProxy" : self.proxyHost,
        @"HTTPSPort" : @(self.proxyPort),
        @"HTTPEnable" : @1,
        @"HTTPProxy" : self.proxyHost,
        @"HTTPPort" : @(self.proxyPort),
    };
}

- (NSString *)description
{
    // Never the address or the port of the proxy (the logs take descriptions).
    switch (self.kind) {
        case KhandaqRelayRouteKindDirect:
            return @"<KhandaqRelayRoute direct>";
        case KhandaqRelayRouteKindHeld:
            return @"<KhandaqRelayRoute held>";
        case KhandaqRelayRouteKindProxy:
            return (self.proxyType == OCTToxProxyTypeSocks5) ? @"<KhandaqRelayRoute SOCKS5>" : @"<KhandaqRelayRoute HTTP>";
    }
    return @"<KhandaqRelayRoute>";
}

@end

@interface KhandaqPushPinningDelegate : NSObject <NSURLSessionTaskDelegate>
@end

@implementation KhandaqPushPinningDelegate

/// KHANDAQ (NOT-03, docs/WAKE.md section 4): a redirect is an answer, never followed.
- (void)URLSession:(NSURLSession *)session
                          task:(NSURLSessionTask *)task
    willPerformHTTPRedirection:(NSHTTPURLResponse *)response
                    newRequest:(NSURLRequest *)request
             completionHandler:(void (^)(NSURLRequest *_Nullable))completionHandler
{
    completionHandler(nil);
}

+ (NSArray *)anchors
{
    static NSArray *anchors = nil;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        NSMutableArray *certs = [NSMutableArray array];
        NSArray *embedded = @[kKhandaqISRGRootX1B64, kKhandaqISRGRootX2B64, kKhandaqISRGRootYEB64];
        for (NSString *b64 in embedded) {
            NSData *der = [[NSData alloc] initWithBase64EncodedString:b64 options:0];
            if (der == nil) { continue; }
            SecCertificateRef cert = SecCertificateCreateWithData(NULL, (__bridge CFDataRef)der);
            if (cert != NULL) { [certs addObject:(__bridge_transfer id)cert]; }
        }
        // Require EVERY embedded root to parse; otherwise keep anchors nil so we fail OPEN (never
        // brick). Counted against the list rather than a literal, so adding or removing an anchor
        // cannot leave a stale number behind that silently disables the whole restriction.
        anchors = (certs.count == embedded.count) ? [certs copy] : nil;
    });
    return anchors;
}

+ (BOOL)pinningActive
{
    static NSDate *expiry = nil;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        NSDateComponents *c = [[NSDateComponents alloc] init];
        c.year = 2027; c.month = 8; c.day = 1;
        NSCalendar *cal = [NSCalendar calendarWithIdentifier:NSCalendarIdentifierGregorian];
        cal.timeZone = [NSTimeZone timeZoneWithAbbreviation:@"UTC"];
        expiry = [cal dateFromComponents:c];
    });
    return (expiry != nil) && ([[NSDate date] compare:expiry] == NSOrderedAscending);
}

- (void)URLSession:(NSURLSession *)session
didReceiveChallenge:(NSURLAuthenticationChallenge *)challenge
 completionHandler:(void (^)(NSURLSessionAuthChallengeDisposition, NSURLCredential *))completionHandler
{
    SecTrustRef trust = challenge.protectionSpace.serverTrust;
#if DEBUG
    // KHANDAQ (D1): the relay of a walk, with the anchors of its own CA in place of the relay's (Debug builds only).
    NSArray *walkAnchors = KhandaqQAAnchors();
    NSString *walkHost = KhandaqQARelay().host ?: kKhandaqPushPinnedHost;
    if (walkAnchors != nil && trust != NULL
        && [challenge.protectionSpace.authenticationMethod isEqualToString:NSURLAuthenticationMethodServerTrust]
        && [challenge.protectionSpace.host isEqualToString:walkHost]) {
        SecTrustSetAnchorCertificates(trust, (__bridge CFArrayRef)walkAnchors);
        SecTrustSetAnchorCertificatesOnly(trust, true);
        CFErrorRef walkError = NULL;
        bool walkValid = SecTrustEvaluateWithError(trust, &walkError);
        if (walkError != NULL) { CFRelease(walkError); }
        completionHandler(walkValid ? NSURLSessionAuthChallengeUseCredential : NSURLSessionAuthChallengeCancelAuthenticationChallenge,
                          walkValid ? [NSURLCredential credentialForTrust:trust] : nil);
        return;
    }
#endif
    NSArray *anchors = [KhandaqPushPinningDelegate anchors];
    // Fail OPEN (default handling) unless this really is a server-trust challenge for our pinned
    // host, pinning is still in its validity window, and our anchor set loaded.
    if (trust == NULL || anchors == nil ||
        ![challenge.protectionSpace.authenticationMethod isEqualToString:NSURLAuthenticationMethodServerTrust] ||
        ![challenge.protectionSpace.host isEqualToString:kKhandaqPushPinnedHost] ||
        ![KhandaqPushPinningDelegate pinningActive]) {
        completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, nil);
        return;
    }
    // Restrict evaluation to ONLY the ISRG roots and let Apple validate the chain.
    SecTrustSetAnchorCertificates(trust, (__bridge CFArrayRef)anchors);
    SecTrustSetAnchorCertificatesOnly(trust, true);
    CFErrorRef error = NULL;
    bool valid = SecTrustEvaluateWithError(trust, &error);
    if (error != NULL) { CFRelease(error); }
    if (valid) {
        completionHandler(NSURLSessionAuthChallengeUseCredential,
                          [NSURLCredential credentialForTrust:trust]);
    } else {
        completionHandler(NSURLSessionAuthChallengeCancelAuthenticationChallenge, nil);
    }
}

@end

// KHANDAQ (RU wave 1, C4): the wake's own call to the relay; the class is declared in OCTSubmanagerChats.h.
@interface KhandaqPushWakeTransport ()

/// A wake on a new ephemeral session by `route`, pinned by KhandaqPushPinningDelegate.
+ (void)sendWakeRequest:(NSURLRequest *)request
                  route:(KhandaqRelayRoute *)route
             completion:(void (^)(NSData *data, NSURLResponse *response, NSError *error))completion;

@end

@implementation KhandaqPushWakeTransport

+ (id<NSURLSessionDelegate>)pinningDelegate
{
    return [[KhandaqPushPinningDelegate alloc] init];
}

#if DEBUG
+ (NSURLRequest *)walkRequestFor:(NSURLRequest *)request
{
    return KhandaqQARelayRequest(request);
}

+ (nullable NSArray *)walkAnchors
{
    return KhandaqQAAnchors();
}
#endif

+ (void)sendWakeRequest:(NSURLRequest *)request
                  route:(KhandaqRelayRoute *)route
             completion:(void (^)(NSData *data, NSURLResponse *response, NSError *error))completion
{
    [self sendRequest:request
                route:route
        configuration:[NSURLSessionConfiguration ephemeralSessionConfiguration]
             delegate:[self pinningDelegate]
           completion:completion];
}

+ (nullable NSURLSession *)sendRequest:(NSURLRequest *)request
                                 route:(KhandaqRelayRoute *)route
                         configuration:(NSURLSessionConfiguration *)configuration
                              delegate:(nullable id<NSURLSessionDelegate>)delegate
                            completion:(void (^)(NSData *_Nullable data, NSURLResponse *_Nullable response,
                                                 NSError *_Nullable error))completion
{
    // KHANDAQ (NET-02; docs/WAKE.md 5.6, docs/NETWORK.md rule 49): the way of the core. Held: nothing goes, and the caller
    // hears "no answer" (W7); through a proxy: its settings, which a session never leaves for a direct connection.
    NSDictionary<NSString *, id> *proxy = [route connectionProxyDictionary];
    if (proxy == nil) {
        NSError *held = [NSError errorWithDomain:NSURLErrorDomain code:NSURLErrorNotConnectedToInternet userInfo:nil];
        dispatch_async(dispatch_get_global_queue(QOS_CLASS_UTILITY, 0), ^{
            completion(nil, nil, held);
        });
        return nil;
    }
    NSURLSessionConfiguration *own = [configuration copy];
    if (proxy.count > 0) {
        own.connectionProxyDictionary = proxy;
    }
#if DEBUG
    request = KhandaqQARelayRequest(request);
#endif
    // The session keeps its delegate until it is invalidated.
    NSURLSession *session = [NSURLSession sessionWithConfiguration:own delegate:delegate delegateQueue:nil];
    [[session dataTaskWithRequest:request completionHandler:completion] resume];
    [session finishTasksAndInvalidate];
    return session;
}

@end

// KHANDAQ (review 0.2.56): how far ahead of the clock the msgV3 stamp of a text may run (see
// +textStampAfterStamp:now:): far more than a long text needs (a part a second; a megabyte is some 800
// parts), and a clock set back by more than this starts the stamps from it again.
static const NSTimeInterval kOCTTextStampMaxLeadSec = 3600.0;

// KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): how far apart our messages to a person stand in our chat: the messages
// of a text, one after another, and a file after the text before it (+datedMessages:inChat:).
static const NSTimeInterval kOCTMessageDateGap = 0.001;

// KHANDAQ (0.2.57): a read receipt leaves for a friend at most once a second; a later one replaces the one
// that waits (SPEC: coalesce).
static const NSTimeInterval kOCTSeenMinSendInterval = 1.0;
// KHANDAQ (0.2.57): a reported arrival time further ahead of the clock than this was stamped by a clock
// that has since been set back. It is let go, or nothing that came after it would be reported again until
// the clock caught up with it.
static const NSTimeInterval kOCTSeenReportedMaxLeadSec = 300.0;

@interface OCTSubmanagerChatsImpl ()

@property (strong, nonatomic, readonly) NSOperationQueue *sendMessageQueue;
// KHANDAQ (review 0.2.56): the msgV3 stamp of the last text sent to each chat (chat id -> seconds).
@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, NSNumber *> *lastTextStamps;
// KHANDAQ (0.2.57): when a read receipt last left for each friend (public key -> CACurrentMediaTime()).
@property (strong, nonatomic, readonly) NSMutableDictionary<NSString *, NSNumber *> *seenLastSendTimes;
// KHANDAQ (0.2.57): the friends whose waiting read receipt leaves once their second is over (public keys).
@property (strong, nonatomic, readonly) NSMutableSet<NSString *> *seenSendsScheduled;
// KHANDAQ (ideas 1): NO once the person turned read receipts off (setSendsSeenReceipts:).
@property (assign, nonatomic) BOOL sendsSeenReceipts;
// KHANDAQ (GRP-09): the keys groupHiddenMemberKeys gave, in upper case, read on any thread (the voice of a group comes on
// toxcore's); taken again whenever the list changes (refreshGroupHiddenMemberKeys).
@property (atomic, copy) NSSet<NSString *> *hiddenMemberKeyCache;
// KHANDAQ (task 31): auto-delete on this device (docs/AUTO-DELETE.md), made in -configure.
@property (nonatomic, strong, readwrite, nullable) OCTAutoDeleteBook *autoDeleteBook;
// KHANDAQ (NOT-03, docs/WAKE.md): the wakes of this profile by the contract.
@property (nonatomic, strong, readonly) OCTWakeService *wakeService;
@property (nonatomic, strong, nullable) id foregroundObserver;
// KHANDAQ (task 31): the sweep planned for the nearest end, and its time (Unix ms).
@property (nonatomic, strong, nullable) NSTimer *autoDeleteTimer;
@property (nonatomic, assign) int64_t autoDeleteTimerAt;

@end

// KHANDAQ (wave 1, 30.11.2026): the moments receipts came, for the footer of the menu of a message ("read today at
// 15:32", "delivered at 15:30"). They live in the app's defaults by chat, not on the rows of the profile's Realm: no
// schema change and migration (other branches change the schema too), and no write to a message when a receipt
// comes. A read receipt moves the friend's watermark; each move is kept as the range of send times it covered and
// when it came. A delivery is kept by the message's id. The newest kKQMomentsPerChat of each.
static NSString *const kKQSeenMomentsKey = @"KQSeenMoments";
static NSString *const kKQDeliveredMomentsKey = @"KQDeliveredMoments";
static const NSUInteger kKQMomentsPerChat = 300;

static void KQForgetMoments(NSString *key, NSString *chatId)
{
    NSMutableDictionary *all = [[OCTProfileDefaults dictionaryForKey:key] mutableCopy];
    if (all[chatId] == nil) {
        return;
    }
    [all removeObjectForKey:chatId];
    [OCTProfileDefaults setObject:all forKey:key];
}

/// The receipt that moved the watermark of the chat from `from` to `to` came at `at`.
static void KQRecordSeenRange(NSString *chatId, NSTimeInterval from, NSTimeInterval to, NSTimeInterval at)
{
    NSMutableDictionary *all = [[OCTProfileDefaults dictionaryForKey:kKQSeenMomentsKey] mutableCopy] ?: [NSMutableDictionary new];
    NSMutableArray *ranges = [all[chatId] isKindOfClass:[NSArray class]] ? [all[chatId] mutableCopy] : [NSMutableArray new];
    [ranges addObject:@[@(from), @(to), @(at)]];
    if (ranges.count > kKQMomentsPerChat) {
        [ranges removeObjectsInRange:NSMakeRange(0, ranges.count - kKQMomentsPerChat)];
    }
    all[chatId] = ranges;
    [OCTProfileDefaults setObject:all forKey:kKQSeenMomentsKey];
}

static NSDate *KQSeenMoment(NSString *chatId, NSTimeInterval sentTime)
{
    NSArray *ranges = [OCTProfileDefaults dictionaryForKey:kKQSeenMomentsKey][chatId];
    if (! [ranges isKindOfClass:[NSArray class]]) {
        return nil;
    }
    for (NSArray *range in ranges) {
        if (! [range isKindOfClass:[NSArray class]] || range.count != 3) {
            continue;
        }
        if ([range[0] doubleValue] < sentTime && sentTime <= [range[1] doubleValue]) {
            return [NSDate dateWithTimeIntervalSince1970:[range[2] doubleValue]];
        }
    }
    return nil;
}

/// The friend's device confirmed the message with id `messageId` at `at`; the first confirmation counts.
static void KQRecordDelivery(NSString *chatId, NSString *messageId, NSTimeInterval at)
{
    if (chatId.length == 0 || messageId.length == 0) {
        return;
    }
    NSMutableDictionary *all = [[OCTProfileDefaults dictionaryForKey:kKQDeliveredMomentsKey] mutableCopy] ?: [NSMutableDictionary new];
    NSMutableDictionary *moments = [all[chatId] isKindOfClass:[NSDictionary class]] ? [all[chatId] mutableCopy] : [NSMutableDictionary new];
    if (moments[messageId] != nil) {
        return;
    }
    moments[messageId] = @(at);
    if (moments.count > kKQMomentsPerChat) {
        NSArray *oldestFirst = [moments keysSortedByValueUsingSelector:@selector(compare:)];
        [moments removeObjectsForKeys:[oldestFirst subarrayWithRange:NSMakeRange(0, moments.count - kKQMomentsPerChat)]];
    }
    all[chatId] = moments;
    [OCTProfileDefaults setObject:all forKey:kKQDeliveredMomentsKey];
}

void KQRecordFileDelivery(NSString *chatId, NSString *messageId, NSTimeInterval at)
{
    KQRecordDelivery(chatId, messageId, at);
}

#pragma mark - KHANDAQ (task 50) a text longer than one Tox message

/// The message id of a text of ours that went whole in chunks: toxcore gives no message 0, so no receipt of toxcore's
/// is ever taken for it; its msgV3 receipt marks it delivered. Not -1: it left.
static const OCTToxMessageId kOCTChunkedTextMessageId = 0;
/// How many times a chunk is tried before the text waits to go whole again (docs/LONG-TEXTS.md 4.3).
static const NSUInteger kOCTChunkSendTries = 3;
/// The pause after a chunk that did not go, times the tries so far.
static const NSTimeInterval kOCTChunkRetryPause = 0.2;
/// How far apart the rows of the parts of a text that waited stand after its own once it is cut (cutWaitingText:): in its
/// place in the chat, before a text sent with it, which stands a millisecond after it (sendMessages:).
static const NSTimeInterval kOCTCutPartGap = 0.000001;

static NSUInteger OCTUTF8Bytes(NSString *text)
{
    return [text lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
}

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.3): a text of ours that goes whole, in the chunks of 182, instead of as one Tox
 * message: on the serial send queue as any text goes, so that it keeps its place among them, and cancelled as they are
 * (changeQueuedText:). Each chunk goes on the tox queue and is tried up to kOCTChunkSendTries times. Its success says
 * kOCTChunkedTextMessageId once every chunk went, and -1 when one did not: the text then waits to go whole again under
 * the same hash, which the friend's client keeps a text by once.
 */
@interface OCTSendChunksOperation : OCTSendMessageOperation
@end

@implementation OCTSendChunksOperation {
    __weak OCTTox *_chunksTox;
    OCTToxFriendNumber _chunksFriendNumber;
    NSString *_chunksText;
    UInt32 _chunksSent;
    OCTSendMessageOperationSuccessBlock _chunksSuccess;
}

- (instancetype)initWithTox:(OCTTox *)tox
               friendNumber:(OCTToxFriendNumber)friendNumber
                messageType:(OCTToxMessageType)messageType
                    message:(NSString *)message
               msgv3HashHex:(NSString *)msgv3HashHex
                 msgv3tssec:(UInt32)msgv3tssec
               successBlock:(OCTSendMessageOperationSuccessBlock)successBlock
               failureBlock:(OCTSendMessageOperationFailureBlock)failureBlock
{
    self = [super initWithTox:tox
                 friendNumber:friendNumber
                  messageType:messageType
                      message:message
                 msgv3HashHex:msgv3HashHex
                   msgv3tssec:msgv3tssec
                 successBlock:nil
                 failureBlock:nil];
    if (! self) {
        return nil;
    }
    _chunksTox = tox;
    _chunksFriendNumber = friendNumber;
    _chunksText = [message copy];
    _chunksSent = msgv3tssec;
    _chunksSuccess = [successBlock copy];
    return self;
}

- (BOOL)sendPacket:(NSData *)packet tox:(OCTTox *)tox tries:(NSUInteger)tries
{
    for (NSUInteger attempt = 0; attempt < tries; attempt++) {
        __block BOOL sent = NO;
        [tox performSyncBlockOnToxQueue:^{
            sent = [tox sendLosslessPacketWithFriendNumber:self->_chunksFriendNumber bytes:packet error:nil];
        }];
        if (sent) {
            return YES;
        }
        if (attempt + 1 < tries && ! self.cancelled) {
            [NSThread sleepForTimeInterval:kOCTChunkRetryPause * (attempt + 1)];
        }
    }
    return NO;
}

- (void)main
{
    if (self.cancelled) {
        return;
    }

    OCTTox *tox = _chunksTox;
    NSData *hash = [OCTAutoDelete anchorFromHex:self.msgv3HashHex];
    NSArray<NSData *> *packets = (tox && hash) ? [OCTMessageChunks packetsWithHash:hash
                                                                              sent:_chunksSent
                                                                              text:_chunksText
                                                                        chunkBytes:kOCTMessageChunkSendBytes] : nil;
    BOOL sent = packets.count > 0;
    if (sent && self.precedingPacket.length > 0) {
        // Its end under the chat's timer (166) right before it, as before a text (docs/AUTO-DELETE.md 6.2).
        [self sendPacket:self.precedingPacket tox:tox tries:1];
    }
    for (NSData *packet in packets) {
        if (self.cancelled || ! [self sendPacket:packet tox:tox tries:kOCTChunkSendTries]) {
            sent = NO;
            break;
        }
    }

    OCTSendMessageOperationSuccessBlock success = _chunksSuccess;
    const OCTToxMessageId messageId = sent ? kOCTChunkedTextMessageId : -1;
    dispatch_async(dispatch_get_main_queue(), ^{
        if (self.cancelled || ! success) {
            return;
        }
        success(messageId);
    });
}

@end

/// KHANDAQ (task 50): one message of a text to a person: its words, how they go, and the part of the text it is of.
@interface OCTTextMessagePlan : NSObject
@property (copy, nonatomic) NSString *text;
@property (assign, nonatomic) OCTLongTextGoes goes;
@property (assign, nonatomic) NSInteger index;
@end

@implementation OCTTextMessagePlan
@end

/// KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): what became of a text of ours that waited, sent again.
typedef NS_ENUM(NSInteger, OCTResendOutcome) {
    /// It went, or is on its way: as one Tox message, whole in chunks, or in the parts it was cut into.
    OCTResendOutcomeSent,
    /// It waits whole for the friend's keepalive, and so does every text after it that never left.
    OCTResendOutcomeHeld,
    /// It left before, whole in chunks, and goes again in chunks alone; it holds nothing.
    OCTResendOutcomeSkipped,
};

/// A new msgV3 id, 64 hex digits, as a text sent here gets one.
static NSString *OCTNewMsgv3HashHex(void)
{
    uint8_t hash[TOX_MSGV3_MSGID_LENGTH] = {0};
    char hex[(TOX_MSGV3_MSGID_LENGTH * 2) + 1] = {0};
    tox_messagev3_get_new_message_id(hash);
    bin_to_hex((const char *)hash, (size_t)TOX_MSGV3_MSGID_LENGTH, hex);
    return [[NSString alloc] initWithBytes:hex length:(TOX_MSGV3_MSGID_LENGTH * 2) encoding:NSUTF8StringEncoding];
}

/// Whether `idHex` is the tag of an album: with the caption of a file, below.
static BOOL OCTIsAlbumTag(NSString *idHex);

@implementation OCTSubmanagerChatsImpl
@synthesize dataSource = _dataSource;
@synthesize groupHiddenMemberKeys = _groupHiddenMemberKeys;
@synthesize partsOfLongText = _partsOfLongText;

/// KHANDAQ (task 18 R1): the request a wake to `pushUrl` goes as, with `previewFields` when there are any: what
/// triggerPushWithPreview sends, built by the same two functions. AntidoteTests declares it to read the shape of a
/// wake to a route address; nothing else calls it.
+ (nullable NSURLRequest *)khandaqWakeRequestForPushURL:(NSString *)pushUrl
                                          previewFields:(nullable NSDictionary<NSString *, NSString *> *)previewFields
{
    NSMutableURLRequest *request = khandaqBuildWakeRequest(pushUrl);
    if (request != nil) {
        khandaqAddPreviewToWakeRequest(request, previewFields);
    }
    return request;
}

- (KhandaqRelayRoute *)relayRoute
{
    id<OCTSubmanagerDataSource> source = self.dataSource;
    if ([source respondsToSelector:@selector(managerGetConfiguration)]) {
        return [KhandaqRelayRoute routeOfConfiguration:[source managerGetConfiguration]];
    }
    return [KhandaqRelayRoute heldRoute];
}

- (void)sendWakeRequest:(NSURLRequest *)request
             completion:(void (^)(NSData *_Nullable data, NSURLResponse *_Nullable response, NSError *_Nullable error))completion
{
    [KhandaqPushWakeTransport sendWakeRequest:request route:[self relayRoute] completion:completion];
}

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _sendMessageQueue = [NSOperationQueue new];
    _sendMessageQueue.maxConcurrentOperationCount = 1;
    _wakeService = [[OCTWakeService alloc] initWithBook:[OCTWakeAddressBook profileBook]];
    _lastTextStamps = [NSMutableDictionary new];
    _seenLastSendTimes = [NSMutableDictionary new];
    _seenSendsScheduled = [NSMutableSet new];
    _sendsSeenReceipts = YES;

    return self;
}

/**
 * KHANDAQ (review 0.2.56): the msgV3 stamp of a text, whole seconds the receiver sorts it by, given the
 * stamp of the text sent to its chat before it: the clock, or one second after that stamp when the clock
 * has not passed it yet. Texts sent within one second, as the parts of a long text are, then keep their
 * order, and so does a text sent right after them. The stamps were the parts' own (the first one's
 * second plus i), and a text sent next, stamped with the clock, sorted among the last parts once they
 * all arrived late. A stamp more than kOCTTextStampMaxLeadSec ahead (a clock set back) is let go.
 */
+ (UInt32)textStampAfterStamp:(UInt32)lastStamp now:(NSTimeInterval)now
{
    UInt32 clock = (UInt32)MAX(floor(now), 0.0);

    if (lastStamp < clock || (NSTimeInterval)lastStamp - clock >= kOCTTextStampMaxLeadSec) {
        return clock;
    }

    return lastStamp + 1;
}

- (UInt32)nextTextStampForChat:(OCTChat *)chat now:(NSTimeInterval)now
{
    NSString *key = chat.uniqueIdentifier ?: @"";

    @synchronized(self.lastTextStamps) {
        UInt32 stamp = [OCTSubmanagerChatsImpl textStampAfterStamp:self.lastTextStamps[key].unsignedIntValue now:now];
        self.lastTextStamps[key] = @(stamp);
        return stamp;
    }
}

/// KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): what the clock of +now and the floors of the chats are read and set
/// under.
static NSObject *OCTOrderLock(void)
{
    static NSObject *lock;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        lock = [NSObject new];
    });
    return lock;
}

/// The clock a test set (+setNow:); nil for the device's.
static NSTimeInterval (^OCTOrderClock)(void) = nil;

/// KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): the floor of each chat with a person, the soonest moment the next
/// message of ours to it is dated by (chat id -> seconds since 1970), kept in memory as the stamps of its texts are.
static NSMutableDictionary<NSString *, NSNumber *> *OCTOrderFloors(void)
{
    static NSMutableDictionary<NSString *, NSNumber *> *floors;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        floors = [NSMutableDictionary new];
    });
    return floors;
}

+ (NSTimeInterval)datedMessages:(NSUInteger)count inChat:(OCTChat *)chat
{
    NSString *key = (chat.isInvalidated ? nil : chat.uniqueIdentifier) ?: @"";
    const NSTimeInterval now = OCTSubmanagerChatsImpl.now();

    @synchronized(OCTOrderLock()) {
        NSMutableDictionary<NSString *, NSNumber *> *floors = OCTOrderFloors();
        const NSTimeInterval kept = floors[key].doubleValue;
        // A floor an hour or more ahead of the clock (a clock set back) is let go, as the stamp of a text is.
        const NSTimeInterval date = (kept > now && kept - now < kOCTTextStampMaxLeadSec) ? kept : now;
        floors[key] = @(date + MAX(count, (NSUInteger)1) * kOCTMessageDateGap);
        return date;
    }
}

+ (NSTimeInterval (^)(void))now
{
    @synchronized(OCTOrderLock()) {
        if (OCTOrderClock) {
            return OCTOrderClock;
        }
    }
    return ^NSTimeInterval {
        return [[NSDate date] timeIntervalSince1970];
    };
}

+ (void)setNow:(NSTimeInterval (^)(void))now
{
    @synchronized(OCTOrderLock()) {
        OCTOrderClock = [now copy];
    }
}

- (void)dealloc
{
    [self.dataSource.managerGetNotificationCenter removeObserver:self];
    if (self.foregroundObserver != nil) {
        [[NSNotificationCenter defaultCenter] removeObserver:self.foregroundObserver];
    }
}

- (void)configure
{
    [self.dataSource.managerGetNotificationCenter addObserver:self
                                                     selector:@selector(friendConnectionStatusChangeNotification:)
                                                         name:kOCTFriendConnectionStatusChangeNotification
                                                       object:nil];
    [self configureAutoDelete];
    [self configureWakes];
}

#pragma mark -  KHANDAQ (NOT-03) wakes by the contract

/// docs/WAKE.md: the facts of the profile for its wakes, the way of its core, our key and the previews; a check when our
/// node comes online (W9), when a friend's link changes and when the app comes back to the screen (its timers do not
/// run while it is suspended).
- (void)configureWakes
{
    __weak OCTSubmanagerChatsImpl *weakSelf = self;
    OCTWakeService *service = self.wakeService;
    service.facts = ^NSArray<OCTWakeFacts *> *(NSSet<NSString *> *keys) {
        return [weakSelf wakeFactsWithKeys:keys];
    };
    service.nodeOnline = ^BOOL {
        return [weakSelf.dataSource managerIsToxConnected];
    };
    service.route = ^KhandaqRelayRoute * {
        OCTSubmanagerChatsImpl *strongSelf = weakSelf;
        return strongSelf ? [strongSelf relayRoute] : [KhandaqRelayRoute heldRoute];
    };
    service.ownKey = ^NSString *{
        return [[weakSelf.dataSource managerGetTox] publicKey];
    };
    service.previewFields = ^NSDictionary<NSString *, NSString *> *(NSString *key, NSString *text, NSString *hash,
                                                                    int64_t second) {
        return [weakSelf wakePreviewForFriendKey:key text:text hash:hash second:second];
    };
    service.callPreviewFields = ^NSDictionary<NSString *, NSString *> *(NSString *key, NSString *callEventId) {
        return [weakSelf callWakePreviewForFriendKey:key callEventId:callEventId];
    };
    [self.dataSource.managerGetNotificationCenter addObserver:self
                                                     selector:@selector(wakeFactsChanged:)
                                                         name:kOCTSelfConnectionBecameOnlineNotification
                                                       object:nil];
    self.foregroundObserver = [[NSNotificationCenter defaultCenter] addObserverForName:UIApplicationWillEnterForegroundNotification
                                                                                object:nil
                                                                                 queue:[NSOperationQueue mainQueue]
                                                                            usingBlock:^(NSNotification *note) {
        [weakSelf.wakeService poke];
    }];
    [service poke];
}

- (void)wakeFactsChanged:(NSNotification *)notification
{
    [self.wakeService poke];
}

/// The friends with a text of ours that waits (W1: the newest of each, not delivered), and those of `keys`. Main thread.
/// Only the chats with one friend are read: a group stores every member's text without a sender, and the others' as not
/// delivered, so a query of all the texts would walk the whole history of the groups at each check.
- (NSArray<OCTWakeFacts *> *)wakeFactsWithKeys:(NSSet<NSString *> *)keys
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    if (realmManager == nil) {
        return @[];
    }
    NSMutableDictionary<NSString *, OCTFriend *> *friendOfChat = [NSMutableDictionary dictionary];
    for (OCTChat *chat in [realmManager objectsWithClass:[OCTChat class]
                                               predicate:[NSPredicate predicateWithFormat:@"isGroup == NO"]]) {
        if (chat.friends.count == 1) {
            friendOfChat[chat.uniqueIdentifier] = chat.friends.firstObject;
        }
    }
    NSMutableDictionary<NSString *, OCTWakeFacts *> *facts = [NSMutableDictionary dictionary];
    if (friendOfChat.count > 0) {
        NSPredicate *waiting = [NSPredicate predicateWithFormat:
                                @"chatUniqueIdentifier IN %@ AND senderUniqueIdentifier == nil AND messageText != nil "
                                @"AND messageText.isDelivered == NO", friendOfChat.allKeys];
        RLMResults *texts = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:waiting]
                             sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];
        for (OCTMessageAbstract *message in texts) {
            OCTFriend *friend = friendOfChat[message.chatUniqueIdentifier];
            NSString *key = friend.publicKey.uppercaseString;
            if (key.length == 0 || facts[key] != nil) {
                continue;
            }
            OCTWakeFacts *fact = [self wakeFactsOfFriend:friend];
            fact.waitingSince = (int64_t)(message.dateInterval * 1000.0);
            fact.waitingText = message.messageText.text;
            fact.waitingHash = message.messageText.msgv3HashHex;
            fact.waitingSecond = (int64_t)message.tssent;
            facts[key] = fact;
            if (facts.count == friendOfChat.count) {
                break;
            }
        }
    }
    for (NSString *key in keys) {
        if (facts[key] != nil) {
            continue;
        }
        OCTFriend *friend = [realmManager friendWithPublicKey:key];
        if (friend != nil) {
            facts[key] = [self wakeFactsOfFriend:friend];
        }
    }
    return facts.allValues;
}

- (OCTWakeFacts *)wakeFactsOfFriend:(OCTFriend *)friend
{
    OCTWakeFacts *fact = [OCTWakeFacts new];
    fact.key = friend.publicKey.uppercaseString;
    fact.online = friend.isConnected;
    fact.address = friend.pushToken;
    return fact;
}

/// docs/PUSH_PREVIEWS.md: the wake of a waiting text says what was written, sealed for the friend's device; every wake
/// of that text carries the same event id, so it is shown once. KHANDAQ (task 57, "A text's preview in its chat"): and
/// the second it was written in (`second`, its msgV3 second), where the row it puts in stands.
- (nullable NSDictionary<NSString *, NSString *> *)wakePreviewForFriendKey:(NSString *)key
                                                                      text:(NSString *)text
                                                                      hash:(NSString *)hash
                                                                    second:(int64_t)second
{
    NSString *previewText = [OCTPushPreview previewTextFromMessageText:text];
    if (previewText.length == 0) {
        return nil;
    }
    NSMutableDictionary<NSString *, id> *fields = [self pushPreviewFieldsWithKind:kOCTPushPreviewKindText second:second];
    fields[@"b"] = previewText;
    if (hash.length == 64) {
        fields[@"h"] = [@"t:" stringByAppendingString:hash.uppercaseString];
    }
    return [OCTPushPreview wakeFieldsForFriendPublicKey:key fields:fields];
}

/// The key of the friend of `chat`, nil once Realm deleted the chat or the friend (a contact removed while Wait and call
/// waited for them: the service ends that wait itself, OCTWakeService readFactsAt:).
- (nullable NSString *)wakeKeyOfChat:(OCTChat *)chat
{
    if (chat == nil || chat.isInvalidated) {
        return nil;
    }
    OCTFriend *friend = [chat.friends firstObject];
    if (friend == nil || friend.isInvalidated) {
        return nil;
    }
    return friend.publicKey.uppercaseString;
}

- (void)startWakingForCallInChat:(OCTChat *)chat
{
    NSString *key = [self wakeKeyOfChat:chat];
    if (key.length > 0) {
        [self.wakeService startCallForKey:key];
    }
}

- (void)stopWakingForCallInChat:(OCTChat *)chat
{
    NSString *key = [self wakeKeyOfChat:chat];
    if (key.length > 0) {
        [self.wakeService stopCallForKey:key];
    }
}

/// docs/PUSH_PREVIEWS.md, A call: who calls and when, sealed for the friend's device under the call's event id, and
/// the hour the push services keep the wake (docs/WAKE.md section 4); without their key, the hour alone.
- (NSDictionary<NSString *, NSString *> *)callWakePreviewForFriendKey:(NSString *)key
                                                          callEventId:(NSString *)callEventId
{
    NSMutableDictionary<NSString *, NSString *> *fields = [NSMutableDictionary dictionary];
    NSDictionary<NSString *, NSString *> *preview =
        [OCTPushPreview wakeFieldsForFriendPublicKey:key
                                              fields:[self pushPreviewFieldsWithKind:kOCTPushPreviewKindCall]
                                                 pid:callEventId];
    if (preview != nil) {
        [fields addEntriesFromDictionary:preview];
    }
    fields[kOCTPushPreviewWakeFieldTtl] = [NSString stringWithFormat:@"%lld", (long long)OCTWakeRules.callTtlSeconds];
    return fields;
}

- (void)wakeForCallInChat:(OCTChat *)chat
{
    NSString *key = [self wakeKeyOfChat:chat];
    OCTFriend *friend = key.length > 0 ? [chat.friends firstObject] : nil;
    if (friend == nil || friend.pushToken.length == 0) {
        return;
    }
    // Though they are online (docs/WAKE.md W10): a call of its own, its own event id.
    [self.wakeService wakeOnceKey:key
                          address:friend.pushToken
                    previewFields:[self callWakePreviewForFriendKey:key callEventId:[OCTPushPreview newCallEventId]]];
}

- (BOOL)canWakeFriend:(OCTFriend *)friend
{
    return friend != nil && ! friend.isInvalidated
           && [self.wakeService canWakeKey:friend.publicKey.uppercaseString address:friend.pushToken];
}

- (BOOL)friendHasWakeAddress:(OCTFriend *)friend
{
    return friend != nil && ! friend.isInvalidated
           && [self.wakeService hasAddressForKey:friend.publicKey.uppercaseString address:friend.pushToken];
}

#pragma mark -  KHANDAQ (task 31) auto-delete

- (void)configureAutoDelete
{
    OCTAutoDeleteBook *book = [[OCTAutoDeleteBook alloc] initWithRealmManager:[self.dataSource managerGetRealmManager]];
    __weak OCTSubmanagerChatsImpl *weakSelf = self;
    book.sendPacket = ^BOOL (NSString *friendPublicKey, NSData *packet) {
        OCTTox *tox = [weakSelf.dataSource managerGetTox];
        NSError *error;
        const OCTToxFriendNumber friendNumber = [tox friendNumberWithPublicKey:friendPublicKey error:&error];
        if (error) {
            return NO;
        }
        return [tox sendLosslessPacketWithFriendNumber:friendNumber bytes:packet error:nil];
    };
    book.ourPublicKey = ^NSString *{
        return [weakSelf.dataSource managerGetTox].publicKey;
    };
    book.planned = ^(int64_t expiresMs) {
        [weakSelf planAutoDeleteSweepAt:expiresMs];
    };
    self.autoDeleteBook = book;
}

/// Plans a sweep at an end, when it is earlier than the one planned.
- (void)planAutoDeleteSweepAt:(int64_t)atMs
{
    if (atMs <= 0) {
        return;
    }
    dispatch_block_t plan = ^{
        if (self.autoDeleteTimer.isValid && self.autoDeleteTimerAt > 0 && self.autoDeleteTimerAt <= atMs) {
            return;
        }
        [self.autoDeleteTimer invalidate];
        const int64_t now = [self.autoDeleteBook nowMs];
        const NSTimeInterval delay = MAX(0.0, (NSTimeInterval)(atMs - now) / 1000.0) + 0.05;
        __weak OCTSubmanagerChatsImpl *weakSelf = self;
        self.autoDeleteTimerAt = atMs;
        self.autoDeleteTimer = [NSTimer timerWithTimeInterval:delay repeats:NO block:^(NSTimer *timer) {
            weakSelf.autoDeleteTimer = nil;
            weakSelf.autoDeleteTimerAt = 0;
            [weakSelf sweepAutoDelete];
        }];
        [[NSRunLoop mainRunLoop] addTimer:self.autoDeleteTimer forMode:NSRunLoopCommonModes];
    };
    if ([NSThread isMainThread]) {
        plan();
    }
    else {
        dispatch_async(dispatch_get_main_queue(), plan);
    }
}

/// The key a text of a group kept of its author when it came, as the app reads it (AirGroupTranscript.authorKey(of:)):
/// a text of ours the history brought back on the text, a member's live text on its row; nil for one that kept none (our
/// own live text).
static NSString *KQAutoDeleteGroupTextAuthorKey(OCTMessageAbstract *message)
{
    NSString *key = message.messageText.groupSenderPubkey;
    if (key.length > 0) {
        return key;
    }
    return [message isOutgoing] ? nil : message.groupPrivatePeerPubkey;
}

/// The event of a message, as a push preview names it in `khq_ev` (docs/PUSH_PREVIEWS.md): to a person a text "t:" and
/// its msgV3 id, a file "f:" and its Tox file id; in a group as the wakes of a group name them (OCTPushPreview).
static NSString *KQAutoDeleteEventKey(OCTMessageAbstract *message, BOOL inGroup)
{
    // KHANDAQ (the audit of MSG-34, 2j): a message no push preview names (a private message of a group, a row of
    // history, a text without a msgV3 id) keys the app's own notification by its row (NotificationCoordinator
    // eventKey(of:)), so that it goes at the end too.
    NSString *row = message.uniqueIdentifier.length > 0 ? [@"row:" stringByAppendingString:message.uniqueIdentifier] : nil;
    if (inGroup) {
        if (message.groupPrivateMessage || message.groupHistorySync) {
            return row;
        }
        // KHANDAQ (25.12.2026): a member's live text by the key its row kept of its author, as the app names its
        // notification and the push preview its wake; the key of its text alone named none, and they stayed.
        if (message.messageText) {
            return [OCTPushPreview groupTextEventKeyWithMessageId:(uint32_t)message.messageText.messageId
                                                 senderPeerKeyHex:KQAutoDeleteGroupTextAuthorKey(message)] ?: row;
        }
        return [OCTPushPreview groupFileEventKeyWithMsgIdHex:message.messageFile.groupMsgIdHashHex] ?: row;
    }
    if (message.messageFile) {
        NSString *fileId = message.messageFile.fileIdHex;
        return fileId.length == 64 ? [@"f:" stringByAppendingString:fileId.uppercaseString] : row;
    }
    NSString *hash = message.messageText.msgv3HashHex;
    return hash.length == 64 ? [@"t:" stringByAppendingString:hash.uppercaseString] : row;
}

- (void)sweepAutoDelete
{
    OCTAutoDeleteBook *book = self.autoDeleteBook;
    if (! book) {
        return;
    }
    const int64_t now = [book nowMs];
    NSArray<OCTMessageAbstract *> *due = [book dueMessagesAtMs:now limit:kOCTAutoDeleteSweepMost];
    if (due.count > 0) {
        NSMutableArray<NSString *> *identifiers = [NSMutableArray new];
        NSMutableArray<NSString *> *eventKeys = [NSMutableArray new];
        NSMutableSet<NSString *> *chats = [NSMutableSet new];
        NSMutableArray<OCTMessageAbstract *> *gone = [NSMutableArray new];
        // The rows of each group go as a delete for this device goes there (OCTAutoDeleteBook removeGroupMessages).
        NSMutableDictionary<NSString *, NSMutableArray<OCTMessageAbstract *> *> *ofGroups = [NSMutableDictionary new];
        NSMutableDictionary<NSString *, OCTChat *> *groupChats = [NSMutableDictionary new];
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        id<OCTSubmanagerFiles> files = [self.dataSource managerGetFiles];
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 3): the end of a part of a group's whole is the end of
        // the whole: each of its parts goes and is told with its event, so the notification of the whole goes too.
        for (OCTMessageAbstract *message in [realmManager messagesWithTheirGroupWholes:due]) {
            if (message.isInvalidated) {
                continue;
            }
            NSString *chatId = message.chatUniqueIdentifier;
            OCTChat *chat = groupChats[chatId] ?: [realmManager objectWithUniqueIdentifier:chatId class:[OCTChat class]];
            const BOOL inGroup = chat.isGroup;
            // A part of a file still coming, or a file of ours still going, to a person is called off first (section 7,
            // rules 2 and 8); a group's go with the delete of the group (removeGroupMessages).
            OCTMessageFile *file = message.messageFile;
            if (! inGroup && file && (file.fileType == OCTMessageFileTypeLoading || file.fileType == OCTMessageFileTypePaused
                                      || file.fileType == OCTMessageFileTypeWaitingConfirmation)) {
                [files cancelFileTransfer:message error:nil];
            }
            if (message.isInvalidated) {
                continue;
            }
            if (message.uniqueIdentifier) {
                [identifiers addObject:message.uniqueIdentifier];
            }
            NSString *eventKey = KQAutoDeleteEventKey(message, inGroup);
            if (eventKey) {
                [eventKeys addObject:eventKey];
            }
            [chats addObject:chatId];
            if (inGroup && book.removeGroupMessages) {
                groupChats[chatId] = chat;
                NSMutableArray *rows = ofGroups[chatId] ?: [NSMutableArray new];
                [rows addObject:message];
                ofGroups[chatId] = rows;
            }
            else {
                [gone addObject:message];
            }
        }
        OCTLogInfo(@"auto-delete: %lu messages went at their end", (unsigned long)identifiers.count);
        if (gone.count > 0) {
            [self removeMessages:gone];
        }
        for (NSString *chatId in ofGroups) {
            book.removeGroupMessages(ofGroups[chatId], groupChats[chatId]);
        }
        [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTAutoDeleteDidRemoveMessagesNotification
                                                                      object:nil
                                                                              userInfo:@{
                                                                        kOCTAutoDeleteRemovedIdentifiersKey : identifiers,
                                                                        kOCTAutoDeleteRemovedEventKeysKey : eventKeys,
                                                                        kOCTAutoDeleteRemovedChatsKey : chats.allObjects,
                                                                    }];
        if (due.count >= kOCTAutoDeleteSweepMost) {
            [self planAutoDeleteSweepAt:now];
            return;
        }
    }
    const int64_t next = [book nextEndAfterMs:now];
    if (next > 0) {
        [self planAutoDeleteSweepAt:next];
    }
}

// KHANDAQ (task 31): 165 and 166 from a friend (docs/AUTO-DELETE.md section 4).
- (void)tox:(OCTTox *)tox friendAutoDeletePacket:(NSData *)packet friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = publicKey ? [realmManager friendWithPublicKey:publicKey] : nil;
    if (! friend || packet.length == 0) {
        return;
    }
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];
    const uint8_t *bytes = packet.bytes;
    if (bytes[0] == kOCTAutoDeleteTimerPacketId) {
        [self.autoDeleteBook takeTimerPacket:packet inChat:chat];
    }
    else if (bytes[0] == kOCTAutoDeleteEndPacketId) {
        [self.autoDeleteBook takeEndPacket:packet inChat:chat];
    }
}

#pragma mark -  Public

- (OCTChat *)getOrCreateChatWithFriend:(OCTFriend *)friend
{
    return [[self.dataSource managerGetRealmManager] getOrCreateChatWithFriend:friend];
}

- (void)removeMessages:(NSArray<OCTMessageAbstract *> *)messages
{
    [[self.dataSource managerGetRealmManager] removeMessages:messages];
    [self.dataSource.managerGetNotificationCenter postNotificationName:kOCTScheduleFileTransferCleanupNotification object:nil];
}

- (NSArray<NSString *> *)deletedReplyTargetsInChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated) {
        return @[];
    }
    return [[self.dataSource managerGetRealmManager] deletedReplyTargetsInChatWithUniqueIdentifier:chat.uniqueIdentifier];
}

- (void)removeAllMessagesInChat:(OCTChat *)chat removeChat:(BOOL)removeChat
{
    if (chat.uniqueIdentifier.length > 0) {
        KQForgetMoments(kKQSeenMomentsKey, chat.uniqueIdentifier);
        KQForgetMoments(kKQDeliveredMomentsKey, chat.uniqueIdentifier);
    }
    [[self.dataSource managerGetRealmManager] removeAllMessagesInChat:chat removeChat:removeChat];
    [self.dataSource.managerGetNotificationCenter postNotificationName:kOCTScheduleFileTransferCleanupNotification object:nil];
}

- (void)sendOwnPush
{
    NSLog(@"PUSH:sendOwnPush");
#if OCTHasFirebase
    if ([FIRApp defaultApp] == nil) {
        NSLog(@"PUSH:sendOwnPush:firebase not configured");
        return;
    }
    NSString *token = OCTOwnFCMToken();
    if (token.length > 0) {
        // No friend public key: this wakes our OWN device, so there is no relationship to scope a
        // capability to. The relay does not require one from a token that has none registered, and
        // a device that HAS registered is inside its own grace window here — the self-wake path is
        // the one case where the sender and the recipient are the same installation.
        NSString *my_pushToken = [OCTPushUrlValidator ownWakeURLForToken:token friendPublicKey:nil];
        triggerPush(my_pushToken, nil, nil, nil, self);
    } else {
        NSLog(@"PUSH:sendOwnPush:no token");
    }
#else
    NSLog(@"PUSH:sendOwnPush:firebase not configured");
#endif
}

- (void)broadcastOwnPushURLToConnectedFriends
{
    NSLog(@"PUSH:broadcastOwnPushURLToConnectedFriends");
#if OCTHasFirebase
    if ([FIRApp defaultApp] == nil) {
        NSLog(@"PUSH:broadcastOwnPushURL:firebase not configured");
        return;
    }
    NSString *token = OCTOwnFCMToken();
    if (token.length == 0) {
        NSLog(@"PUSH:broadcastOwnPushURL:no token");
        return;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    RLMResults *friends = [realmManager objectsWithClass:[OCTFriend class] predicate:nil];
    NSData *presencePacket = [OCTPushPreview groupPresencePacketWithHashes:[OCTPushPreview ownGroupPresenceHashesWithTox:tox]];
    NSArray<OCTPushPreviewGroup *> *wakeGroups = [self groupWakeGroupsWithTox:tox];
    for (OCTFriend *friend in friends) {
        if (!friend.isConnected) {
            continue;
        }
        // KHANDAQ (re-audit 2026-08-22, K-01): built INSIDE the loop, because the capability is per
        // contact. One URL for everybody would be one bearer token shared by every contact — leak it
        // and there is nothing to attribute and nothing to revoke short of rotating the FCM token.
        // KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P4, P5): the address P4 gives each friend; none to one whose address
        // waits for its 190/04, nothing new (Keep) while a route id is on its way, though the packets 190 still go.
        if ([OCTPushRoutes deferred:friend.publicKey]) {
            continue;
        }
        OCTRouteGive give = OCTRouteGiveNone;
        NSString *address = [OCTPushRoutes ownAddressForFriend:friend.publicKey token:token give:&give];
        if (give == OCTRouteGiveNone || (address == nil && give == OCTRouteGiveToken)) {
            continue;
        }
        if (address != nil) {
            NSError *error = nil;
            [tox sendLosslessPacketWithFriendNumber:friend.friendNumber
                                              pktid:181
                                               data:[@"A" stringByAppendingString:address]
                                              error:&error];
        }

        // KHANDAQ (0.2.64): the preview key and the group presence go with the wake URL (190/01, 190/02).
        NSData *keyPacket = [OCTPushPreview keyPacketForFriendPublicKey:friend.publicKey];
        if (keyPacket != nil) {
            [tox sendLosslessPacketWithFriendNumber:friend.friendNumber bytes:keyPacket error:nil];
        }
        [tox sendLosslessPacketWithFriendNumber:friend.friendNumber bytes:presencePacket error:nil];
        // KHANDAQ (0.2.69, group message wakes): 190/03 goes wherever 190/02 goes.
        [self sendGroupWakeToFriend:friend groups:wakeGroups tox:tox];
    }
#else
    NSLog(@"PUSH:broadcastOwnPushURL:firebase not configured");
#endif
}

- (void)broadcastGroupPresenceToConnectedFriends
{
#if OCTHasFirebase
    if ([FIRApp defaultApp] == nil || OCTOwnFCMToken().length == 0) {
        return; // no wake URL of ours is out there, so nobody could wake us for a reaction anyway
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    NSData *presencePacket = [OCTPushPreview groupPresencePacketWithHashes:[OCTPushPreview ownGroupPresenceHashesWithTox:tox]];
    NSArray<OCTPushPreviewGroup *> *wakeGroups = [self groupWakeGroupsWithTox:tox];
    RLMResults *friends = [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTFriend class] predicate:nil];
    for (OCTFriend *friend in friends) {
        if (friend.isConnected) {
            [tox sendLosslessPacketWithFriendNumber:friend.friendNumber bytes:presencePacket error:nil];
            // KHANDAQ (0.2.69, group message wakes): a group joined or created may wake us too.
            [self sendGroupWakeToFriend:friend groups:wakeGroups tox:tox];
        }
    }
#endif
}

- (void)broadcastGroupWakeToConnectedFriends
{
#if OCTHasFirebase
    if ([FIRApp defaultApp] == nil || OCTOwnFCMToken().length == 0) {
        return; // as for the group presence: no wake URL of ours is out there to wake us with
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    NSArray<OCTPushPreviewGroup *> *wakeGroups = [self groupWakeGroupsWithTox:tox];
    RLMResults *friends = [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTFriend class] predicate:nil];
    for (OCTFriend *friend in friends) {
        if (friend.isConnected) {
            [self sendGroupWakeToFriend:friend groups:wakeGroups tox:tox];
        }
    }
#endif
}

- (void)sendGroupWakeToFriendWithPublicKey:(NSString *)publicKey
{
#if OCTHasFirebase
    if ([FIRApp defaultApp] == nil || OCTOwnFCMToken().length == 0) {
        return;
    }

    OCTFriend *friend = publicKey.length > 0 ? [[self.dataSource managerGetRealmManager] friendWithPublicKey:publicKey] : nil;
    if (friend == nil || ! friend.isConnected) {
        return;
    }
    OCTTox *tox = [self.dataSource managerGetTox];
    [self sendGroupWakeToFriend:friend groups:[self groupWakeGroupsWithTox:tox] tox:tox];
#endif
}

/// KHANDAQ (0.2.69, group message wakes): the friend's own 190/03 set, which leaves out a group where a member muted
/// here is that friend (its 190/02 set tells which member it is).
- (void)sendGroupWakeToFriend:(OCTFriend *)friend groups:(NSArray<OCTPushPreviewGroup *> *)groups tox:(OCTTox *)tox
{
    NSArray<NSString *> *presence = [OCTPushPreview groupPresenceHashesForFriendPublicKey:friend.publicKey];
    NSArray<NSString *> *hashes = [OCTPushPreview groupWakeHashesForGroups:groups friendPresenceHashes:presence];
    [tox sendLosslessPacketWithFriendNumber:friend.friendNumber bytes:[OCTPushPreview groupWakePacketWithHashes:hashes] error:nil];
}

/**
 * KHANDAQ (0.2.69, group message wakes): our groups as the 190/03 sets see them, in the order of the 190/02 set:
 * each group toxcore has with a known own peer key and the app still has a chat for, with whether it is muted and
 * the keys of the members muted in it. A group left loses its chat at once, while toxcore may keep it a few seconds
 * more to resend the leave notice. Main thread.
 */
- (NSArray<OCTPushPreviewGroup *> *)groupWakeGroupsWithTox:(OCTTox *)tox
{
    NSMutableArray<NSArray<NSString *> *> *toxGroups = [NSMutableArray array];
    [tox performSyncBlockOnToxQueue:^{
        for (NSNumber *number in [tox groupNumbers]) {
            OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)number.unsignedIntValue;
            NSString *chatId = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
            NSString *selfKey = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
            if (chatId.length == 64 && selfKey.length == 64) {
                [toxGroups addObject:@[chatId, selfKey]];
            }
        }
    }];

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSArray<NSString *> *hiddenKeys = self.hiddenMemberKeyCache.allObjects ?: @[];
    NSMutableArray<OCTPushPreviewGroup *> *groups = [NSMutableArray array];
    for (NSArray<NSString *> *toxGroup in toxGroups) {
        OCTChat *chat = [realmManager chatWithGroupChatIdHex:toxGroup[0]];
        if (chat == nil) {
            continue;
        }
        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 2): the members muted here by their key, listed or not.
        NSMutableArray<NSString *> *mutedMemberKeys =
            [[[realmManager groupMutedMemberKeysForChat:chat].allObjects sortedArrayUsingSelector:@selector(compare:)] mutableCopy];
        // KHANDAQ (GRP-09, docs/PUSH_PREVIEWS.md): a member hidden here leaves their group out as a member muted does.
        // A key is a member's in one group only, so every hidden key may stand in every group's list.
        [mutedMemberKeys addObjectsFromArray:hiddenKeys];
        [groups addObject:[[OCTPushPreviewGroup alloc] initWithChatIdHex:toxGroup[0]
                                                           ownPeerKeyHex:toxGroup[1]
                                                                   muted:chat.groupNotificationsSilent
                                                     mutedMemberKeyHexes:mutedMemberKeys]];
    }
    return groups;
}

- (NSMutableDictionary<NSString *, id> *)pushPreviewFieldsWithKind:(NSString *)kind
{
    return [self pushPreviewFieldsWithKind:kind second:0];
}

/// KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): `ts` the second the text was written in
/// (`second`), so that the row the preview puts in stands at the text's time; now for anything without one (0).
- (NSMutableDictionary<NSString *, id> *)pushPreviewFieldsWithKind:(NSString *)kind second:(int64_t)second
{
    NSMutableDictionary<NSString *, id> *fields = [NSMutableDictionary dictionary];
    fields[@"k"] = kind;
    NSString *ownName = [[self.dataSource managerGetTox] userName];
    if (ownName.length > 0) {
        fields[@"n"] = ownName;
    }
    fields[@"ts"] = second > 0 ? @((long long)second) : @((long long)[[NSDate date] timeIntervalSince1970]);
    return fields;
}

- (void)sendPreviewWakeToFriend:(OCTFriend *)friend fields:(NSDictionary<NSString *, id> *)fields
{
    if (friend == nil || friend.isConnected) {
        return;
    }
    NSDictionary<NSString *, NSString *> *previewFields = [OCTPushPreview wakeFieldsForFriendPublicKey:friend.publicKey
                                                                                                fields:fields];
    if (previewFields == nil) {
        return;
    }
    // KHANDAQ (NOT-03, D4): one wake outside the plan, by the contract (its address, its answers, the network's way).
    [self.wakeService wakeOnceKey:friend.publicKey.uppercaseString address:friend.pushToken previewFields:previewFields];
}

- (void)triggerWakePushForChat:(OCTChat *)chat fileMessage:(OCTMessageAbstract *)message
{
    NSParameterAssert(chat);

    OCTFriend *friend = [chat.friends firstObject];
    if (friend.pushToken.length == 0 || friend.isConnected) {
        return;
    }

    // KHANDAQ (media albums, DESIGN-media-albums.md 5.6): one wake for an album, at its item 0; its other items wake
    // nobody.
    OCTMessageFile *file = message.messageFile;
    if (! [OCTPushPreview albumFileWakes:file.fileIdHex]) {
        return;
    }

    // KHANDAQ (0.2.64): the wake says whether it is a voice message, a video, a photo or a file (and its
    // name), sealed for the friend's device.
    NSDictionary<NSString *, NSString *> *previewFields = nil;
    if (file != nil && friend.publicKey.length > 0) {
        NSString *kind = [OCTPushPreview kindForFileName:file.fileName];
        NSMutableDictionary<NSString *, id> *fields = [self pushPreviewFieldsWithKind:kind];
        if ([kind isEqualToString:kOCTPushPreviewKindFile] && file.fileName.length > 0) {
            fields[@"b"] = file.fileName;
        }
        // Item 0 of an album says what the whole album holds.
        [OCTPushPreview addAlbumWakeFields:fields forFileIdHex:file.fileIdHex];
        // KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): a forwarded file's line wakes nobody; its wake says it.
        [OCTPushPreview addForwardWakeFields:fields forFileIdHex:file.fileIdHex];
        if (file.fileIdHex.length == 64) {
            fields[@"h"] = [@"f:" stringByAppendingString:file.fileIdHex.uppercaseString];
        }
        previewFields = [OCTPushPreview wakeFieldsForFriendPublicKey:friend.publicKey fields:fields];
    }

    // KHANDAQ (NOT-03, D3): one wake for a file that waits, as Android; it went 9 times 21 s apart.
    [self.wakeService wakeOnceKey:friend.publicKey.uppercaseString address:friend.pushToken previewFields:previewFields];
}

- (void)setGroupHiddenMemberKeys:(NSArray<NSString *> * (^)(void))groupHiddenMemberKeys
{
    _groupHiddenMemberKeys = [groupHiddenMemberKeys copy];
    [self refreshGroupHiddenMemberKeys];
}

- (void)refreshGroupHiddenMemberKeys
{
    NSMutableSet<NSString *> *keys = [NSMutableSet set];
    for (NSString *key in (self.groupHiddenMemberKeys ? self.groupHiddenMemberKeys() : @[])) {
        if ([key isKindOfClass:[NSString class]] && key.length > 0) {
            [keys addObject:key.uppercaseString];
        }
    }
    self.hiddenMemberKeyCache = keys;
}

- (BOOL)isGroupMemberHidden:(NSString *)memberPublicKeyHex
{
    return memberPublicKeyHex.length > 0 && [self.hiddenMemberKeyCache containsObject:memberPublicKeyHex.uppercaseString];
}

- (void)postReactionOnOwnMessage:(OCTMessageAbstract *)message
                           emoji:(NSString *)emoji
                     reactorName:(NSString *)reactorName
                        eventKey:(NSString *)eventKey
{
    if (message.uniqueIdentifier.length == 0 || message.chatUniqueIdentifier.length == 0 || emoji.length == 0) {
        return;
    }
    NSMutableDictionary *userInfo = [NSMutableDictionary dictionary];
    userInfo[kOCTMessageReactionChatUniqueIdentifierKey] = message.chatUniqueIdentifier;
    userInfo[kOCTMessageReactionMessageUniqueIdentifierKey] = message.uniqueIdentifier;
    userInfo[kOCTMessageReactionEmojiKey] = emoji;
    userInfo[kOCTMessageReactionEventKeyKey] = eventKey;
    if (reactorName.length > 0) {
        userInfo[kOCTMessageReactionReactorNameKey] = reactorName;
    }
    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTMessageReactionNotification
                                                                  object:nil
                                                                userInfo:userInfo];
}

/**
 * Wakes a friend who is offline for a message sent to them, again and again until that message is
 * delivered (triggerPush).
 */
- (void)wakeFriendWithPushToken:(NSString *)pushToken
             forMessageWithHash:(NSString *)msgv3HashHex
                           text:(NSString *)text
                         inChat:(OCTChat *)chat
{
    // KHANDAQ (NOT-03, docs/WAKE.md W1 to W4): the text waits now; the plan wakes their phone at once and by the slots
    // of the contract, with the preview of the newest text that waits (wakePreviewForFriendKey:text:hash:second:). It went 9
    // times 21 s apart, also while our own node was offline.
    [self.wakeService poke];
}

- (void)triggerWakePushForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    OCTFriend *friend = [chat.friends firstObject];
    if (friend.pushToken.length == 0 || friend.isConnected) {
        return;
    }

    // KHANDAQ (NOT-03): one wake outside the plan (Wait and call goes by -startWakingForCallInChat:).
    [self.wakeService wakeOnceKey:friend.publicKey.uppercaseString address:friend.pushToken previewFields:nil];
}

- (void)sendMessagePushToChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    // KHANDAQ (NOT-03, docs/WAKE.md W1 to W4): the plan has every text that waits and wakes by its slots; a check is all
    // this asks for now. It woke the friend 9 times 21 s apart for the first text not yet pushed.
    [self.wakeService poke];
}

// KHANDAQ (security NEW-2 / NEW-5): wire the iOS push to the replay-resistant relay auth.
// Mirror byte-for-byte the server (infra/push/relay/app.py _auth_ok) and Android
// (KhandaqPush.withWakeParams): the sender signs the recipient token (id) + sender (from) +
// a unix timestamp (ts), so the auth value differs per request and expires (server enforces a
// freshness window) — it cannot be replayed. Computed here, per request, because the actual
// push URL is built in this pod (the Swift KhandaqPush helper lives in the app target and is
// unreachable from objcTox). Secret comes from Info.plist KhandaqPushRelayAuthSecret; empty =
// dormant (append nothing), matching production where relay auth is still OFF.
//   ts   = unix seconds (integer string)
//   msg  = id + "\n" + from + "\n" + ts   (raw, URL-decoded values, UTF-8)
//   auth = lowercase hex HMAC-SHA256(secret, msg)
/// The relay's HMAC pre-image, in one place.
///
/// KHANDAQ (re-audit 2026-08-22, K-03): factored out because the JSON wake path needs the same
/// signature over the same bytes. Moving the request SHAPE must not move the signature — a client
/// that switches endpoints and starts signing something else looks to the relay exactly like a
/// client carrying the wrong secret, and the adoption counters would report a fleet that never
/// finishes rolling out.
static NSString *khandaqRelayAuthHex(NSString *idValue, NSString *fromValue, NSString *ts)
{
    NSString *secret = [[NSBundle mainBundle] objectForInfoDictionaryKey:@"KhandaqPushRelayAuthSecret"];
    if (secret == nil || secret.length == 0) {
        return nil; // dormant until a secret is provisioned
    }
    NSString *message = [NSString stringWithFormat:@"%@\n%@\n%@", idValue ?: @"", fromValue ?: @"", ts];
    NSData *keyData = [secret dataUsingEncoding:NSUTF8StringEncoding];
    NSData *msgData = [message dataUsingEncoding:NSUTF8StringEncoding];
    unsigned char digest[CC_SHA256_DIGEST_LENGTH];
    CCHmac(kCCHmacAlgSHA256, keyData.bytes, keyData.length, msgData.bytes, msgData.length, digest);
    NSMutableString *authHex = [NSMutableString stringWithCapacity:CC_SHA256_DIGEST_LENGTH * 2];
    for (int i = 0; i < CC_SHA256_DIGEST_LENGTH; i++) {
        [authHex appendFormat:@"%02x", digest[i]];
    }
    return authHex;
}

/// Build the wake request for one recipient's push URL.
///
/// KHANDAQ (re-audit 2026-08-22, K-03). The FCM registration token is a targeting secret — hold it
/// and you can push to that device — and it travelled in the request URI beside the HMAC and the
/// timestamp. nginx redacts that query string, which is worth having and is not the whole path: a
/// URL also reaches crash reporters, intermediary proxies, client diagnostics and anything that logs
/// before our redaction applies. A body reaches none of them by default.
///
/// So a call to OUR relay becomes POST /wake with the token, the sender and the recipient's
/// capability in a JSON body and the authentication in headers. Any other host keeps the old shape
/// byte for byte: a push URL we do not own is not ours to reinterpret, and the legacy tox.zoff.xyz
/// relay speaks only the old form.
///
/// Returns nil when the URL cannot be parsed — a push token is a string a CONTACT sent us, so it is
/// not necessarily a URL at all, and a wake that cannot be built must be skipped rather than crash
/// the process (audit 2026-08-20).
static NSMutableURLRequest *khandaqBuildWakeRequest(NSString *pushToken)
{
    if (pushToken == nil) {
        return nil;
    }

    BOOL isOurs = [pushToken hasPrefix:@"https://push.khandaq.org/toxfcm/fcm.php?"];
    // KHANDAQ (task 18 R1; docs/PUSH_RELAY.md, Route ids): a route address goes as a token address does, the route id
    // in the body ("r") where the token was ("token") and signed in its place. The route id is no token, and no less a
    // way to reach the device, so it leaves the URL the same way.
    NSString *routeId = [OCTPushUrlValidator routeIdInPushURL:pushToken];
    if (!isOurs && routeId == nil) {
        NSString *signed_pushToken = khandaqAppendRelayAuth(pushToken);
        NSURL *pushURL = [NSURL URLWithString:signed_pushToken];
        if (pushURL == nil) {
            return nil;
        }
        NSMutableURLRequest *req = [[NSMutableURLRequest alloc] initWithURL:pushURL];
        [req setHTTPMethod:@"POST"];
        [req setHTTPBody:[@"&text=1" dataUsingEncoding:NSUTF8StringEncoding]];
        return req;
    }

    NSURLComponents *components = [NSURLComponents componentsWithString:pushToken];
    if (components == nil) {
        return nil;
    }
    NSString *idValue = @"";
    NSString *fromValue = @"";
    NSString *capValue = @"";
    for (NSURLQueryItem *item in components.queryItems) {
        if ([item.name isEqualToString:@"id"]) {
            idValue = item.value ?: @"";
        } else if ([item.name isEqualToString:@"from"]) {
            fromValue = item.value ?: @"";
        } else if ([item.name isEqualToString:@"cap"]) {
            capValue = item.value ?: @"";
        }
    }
    if (routeId != nil) {
        idValue = routeId;
    }
    else if (idValue.length < 10) {
        return nil;
    }

    NSURL *wakeURL = [NSURL URLWithString:@"https://push.khandaq.org/wake"];
    NSMutableURLRequest *req = [[NSMutableURLRequest alloc] initWithURL:wakeURL];
    [req setHTTPMethod:@"POST"];
    [req setValue:@"application/json; charset=utf-8" forHTTPHeaderField:@"Content-Type"];

    NSMutableDictionary *body = [NSMutableDictionary dictionary];
    if (routeId != nil) {
        body[@"r"] = routeId;
    }
    else {
        body[@"token"] = idValue;
    }
    body[@"sender"] = fromValue;
    if (capValue.length > 0) {
        // The capability the RECIPIENT minted for us and published in its wake URL. Carried across
        // verbatim; we never mint one for somebody else's device.
        body[@"cap"] = capValue;
    }
    NSError *jsonError = nil;
    NSData *bodyData = [NSJSONSerialization dataWithJSONObject:body options:0 error:&jsonError];
    if (bodyData == nil) {
        NSLog(@"PUSH:could not serialise wake body -> skipping wake");
        return nil;
    }
    [req setHTTPBody:bodyData];

    long long tsInt = (long long)[[NSDate date] timeIntervalSince1970];
    NSString *ts = [NSString stringWithFormat:@"%lld", tsInt];
    NSString *auth = khandaqRelayAuthHex(idValue, fromValue, ts);
    if (auth != nil) {
        [req setValue:[NSString stringWithFormat:@"Bearer %@", auth] forHTTPHeaderField:@"Authorization"];
        [req setValue:ts forHTTPHeaderField:@"X-Khandaq-Ts"];
    }
    return req;
}

/// KHANDAQ (0.2.64): a sealed preview and its event id ride in the JSON body of a wake to our own relay
/// (docs/PUSH_PREVIEWS.md). They are outside the signature, as the spec says: a preview someone altered
/// fails to open on the recipient's device. A wake without a sender, or to any other relay, is left alone.
static void khandaqAddPreviewToWakeRequest(NSMutableURLRequest *request, NSDictionary<NSString *, NSString *> *previewFields)
{
    NSString *preview = previewFields[kOCTPushPreviewWakeFieldPreview];
    NSString *pid = previewFields[kOCTPushPreviewWakeFieldPid];
    if (preview.length == 0 || pid.length == 0 || request.HTTPBody == nil
        || ! [request.URL.absoluteString isEqualToString:@"https://push.khandaq.org/wake"]) {
        return;
    }
    id body = [NSJSONSerialization JSONObjectWithData:request.HTTPBody options:NSJSONReadingMutableContainers error:nil];
    if (! [body isKindOfClass:[NSMutableDictionary class]]) {
        return;
    }
    NSString *sender = body[@"sender"];
    if (! [sender isKindOfClass:[NSString class]] || sender.length == 0) {
        return;
    }
    body[kOCTPushPreviewWakeFieldPreview] = preview;
    body[kOCTPushPreviewWakeFieldPid] = pid;
    NSData *data = [NSJSONSerialization dataWithJSONObject:body options:0 error:nil];
    if (data != nil) {
        [request setHTTPBody:data];
    }
}

static NSString *khandaqAppendRelayAuth(NSString *baseURL)
{
    if (baseURL == nil) {
        return baseURL;
    }
    NSString *secret = [[NSBundle mainBundle] objectForInfoDictionaryKey:@"KhandaqPushRelayAuthSecret"];
    if (secret == nil || secret.length == 0) {
        return baseURL; // dormant until a secret is provisioned
    }
    // Only sign our own relay, and never double-sign.
    if (![baseURL containsString:@"push.khandaq.org"] || [baseURL containsString:@"auth="]) {
        return baseURL;
    }

    NSURLComponents *components = [NSURLComponents componentsWithString:baseURL];
    NSString *idValue = @"";
    NSString *fromValue = @"";
    for (NSURLQueryItem *item in components.queryItems) {
        if ([item.name isEqualToString:@"id"]) {
            idValue = item.value ?: @"";
        } else if ([item.name isEqualToString:@"from"]) {
            fromValue = item.value ?: @"";
        }
    }

    long long tsInt = (long long)[[NSDate date] timeIntervalSince1970];
    NSString *ts = [NSString stringWithFormat:@"%lld", tsInt];

    NSString *message = [NSString stringWithFormat:@"%@\n%@\n%@", idValue, fromValue, ts];
    NSData *keyData = [secret dataUsingEncoding:NSUTF8StringEncoding];
    NSData *msgData = [message dataUsingEncoding:NSUTF8StringEncoding];
    unsigned char digest[CC_SHA256_DIGEST_LENGTH];
    CCHmac(kCCHmacAlgSHA256, keyData.bytes, keyData.length, msgData.bytes, msgData.length, digest);

    NSMutableString *authHex = [NSMutableString stringWithCapacity:CC_SHA256_DIGEST_LENGTH * 2];
    for (int i = 0; i < CC_SHA256_DIGEST_LENGTH; i++) {
        [authHex appendFormat:@"%02x", digest[i]];
    }

    return [NSString stringWithFormat:@"%@&ts=%@&auth=%@", baseURL, ts, authHex];
}

static void triggerPush(NSString *used_pushToken,
                        NSString *msgv3HashHex,
                        OCTSubmanagerChatsImpl *strongSelf,
                        OCTChat *chat,
                        OCTSubmanagerChatsImpl *sender)
{
    triggerPushWithPreview(used_pushToken, msgv3HashHex, strongSelf, chat, nil, 0, sender);
}

/// `previewFields`: the sealed `preview` and its `pid` for our own relay (docs/PUSH_PREVIEWS.md), or nil.
/// `maxAttempts`: how many times to call the relay; 0 keeps the usual retries (9, 21 s apart).
/// `sender`: the submanager whose route each call takes (KHANDAQ NET-02: its core's, never past its proxy).
static void triggerPushWithPreview(NSString *used_pushToken,
                                   NSString *msgv3HashHex,
                                   OCTSubmanagerChatsImpl *strongSelf,
                                   OCTChat *chat,
                                   NSDictionary<NSString *, NSString *> *previewFields,
                                   int maxAttempts,
                                   OCTSubmanagerChatsImpl *sender)
{
    // HINT: call push token (URL) here
    //       best in a background thread
    //
    NSLog(@"PUSH:triggerPush");
    if ((used_pushToken != nil) && (used_pushToken.length > 5)) {

        // Strict push URL whitelist (security audit #10)
        // KHANDAQ (task 18 R1): and a route address of our relay (https://push.khandaq.org/wake?r=<route id>).
        const BOOL isRouteAddress = ([OCTPushUrlValidator routeIdInPushURL:used_pushToken] != nil);
        if (
            ([used_pushToken hasPrefix:@"https://push.khandaq.org/toxfcm/fcm.php?id="] &&
             [used_pushToken containsString:@"id="])
            ||
            ([used_pushToken hasPrefix:@"https://tox.zoff.xyz/toxfcm/fcm.php?id="] &&
             [used_pushToken containsString:@"id="])
            ||
            isRouteAddress
        ) {

            NSString *strong_pushToken = used_pushToken;
            // Our own device (sendOwnPush) is the only wake without a sender; it stops once the app is open.
            const BOOL isSelfWake = (chat == nil && strongSelf == nil);
            if ((strongSelf != nil) && ([strong_pushToken containsString:@"fcm.php?id="] || isRouteAddress) && (![strong_pushToken containsString:@"from="])) {
                NSString *selfPublicKey = [[strongSelf.dataSource managerGetTox] publicKey];
                if ((selfPublicKey != nil) && (selfPublicKey.length > 0)) {
                    strong_pushToken = [NSString stringWithFormat:@"%@%@from=%@",
                        strong_pushToken,
                        ([strong_pushToken containsString:@"?"] ? @"&" : @"?"),
                        selfPublicKey];
                }
            }

            dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT, 0), ^{
                // NSString *strong_pushToken = weak_pushToken;
                int PUSH_URL_TRIGGER_AGAIN_MAX_COUNT = (maxAttempts > 0) ? (maxAttempts - 1) : 8;
                int PUSH_URL_TRIGGER_AGAIN_SECONDS = 21;

                for (int i=0; i<(PUSH_URL_TRIGGER_AGAIN_MAX_COUNT + 1); i++)
                {
                    if (isSelfWake) {
                        __block UIApplicationState as = UIApplicationStateBackground;
                        dispatch_sync(dispatch_get_main_queue(), ^{
                            as =[[UIApplication sharedApplication] applicationState];
                        });

                        if (as == UIApplicationStateActive) {
                            NSLog(@"PUSH:fg->break:1");
                            break;
                        }
                    }
                    // Signed per-request with a fresh timestamp (resends happen up to ~3 min apart),
                    // and — for our own relay — with the token, the sender and the capability in the
                    // BODY rather than the URL. See khandaqBuildWakeRequest.
                    //
                    // KHANDAQ (audit 2026-08-20): the push URL is a string a CONTACT sent us over
                    // the wire, so it is not necessarily a URL at all. +URLWithString: returns nil
                    // for input the platform cannot parse (a raw space is enough on the older
                    // CFURL parser), and -[NSMutableURLRequest initWithURL:nil] raises
                    // NSInvalidArgumentException — inside a bare dispatch_async block, with no
                    // @try anywhere in this file, which terminates the app. A contact could
                    // therefore crash us on demand, repeatedly, by sending one malformed token and
                    // then simply being messaged. A wake push that cannot be built must be skipped;
                    // it must never be able to take the process down.
                    NSMutableURLRequest *urlRequest = khandaqBuildWakeRequest(strong_pushToken);
                    if (urlRequest == nil) {
                        // NSLog, not OCTLogWarn: this is a C function, and that macro needs `self`.
                        NSLog(@"PUSH:push token is not a usable URL -> skipping wake");
                        break;
                    }
                    khandaqAddPreviewToWakeRequest(urlRequest, previewFields);
                    [urlRequest setCachePolicy:NSURLRequestReloadIgnoringCacheData];
                    [urlRequest setTimeoutInterval:10]; // HINT: 10 seconds
                    NSString *userAgent = @"Mozilla/5.0 (Windows NT 6.1; rv:60.0) Gecko/20100101 Firefox/60.0";
                    [urlRequest setValue:userAgent forHTTPHeaderField:@"User-Agent"];
                    [urlRequest setValue:@"no-cache, no-store, must-revalidate" forHTTPHeaderField:@"Cache-Control"];
                    [urlRequest setValue:@"no-cache" forHTTPHeaderField:@"Pragma"];
                    [urlRequest setValue:@"0" forHTTPHeaderField:@"Expires"];

                    // NSLog(@"PUSH:for msgv3HashHex=%@", msgv3HashHex);
                    // NSLog(@"PUSH:for friend.pushToken=%@", strong_pushToken);

                    NSLog(@"calling PUSH URL:CALL:start");
                    [sender sendWakeRequest:urlRequest completion:^(NSData *data, NSURLResponse *response, NSError *error) {
                        NSHTTPURLResponse *httpResponse = (NSHTTPURLResponse *)response;
                        if ((httpResponse.statusCode < 300) && (httpResponse.statusCode > 199)) {
                            NSLog(@"calling PUSH URL:CALL:SUCCESS");
                        }
                        else {
                            NSLog(@"calling PUSH URL:-ERROR:01-");
                        }
                    }];
                    if (i < PUSH_URL_TRIGGER_AGAIN_MAX_COUNT)
                    {
                        NSLog(@"calling PUSH URL:WAIT:start");
                        [NSThread sleepForTimeInterval:PUSH_URL_TRIGGER_AGAIN_SECONDS];
                        NSLog(@"calling PUSH URL:WAIT:done");
                    }

                    if (isSelfWake) {
                        __block UIApplicationState as = UIApplicationStateBackground;
                        dispatch_sync(dispatch_get_main_queue(), ^{
                            as =[[UIApplication sharedApplication] applicationState];
                        });

                        if (as == UIApplicationStateActive) {
                            NSLog(@"PUSH:fg->break:2");
                            break;
                        }
                    }

                    if (msgv3HashHex != nil)
                    {
                        OCTRealmManager *realmManager = [strongSelf.dataSource managerGetRealmManager];
                        __block BOOL msgIsDelivered = NO;

                        NSLog(@"calling PUSH URL:DB check:start");
                        dispatch_sync(dispatch_get_main_queue(), ^{
                            // HINT: only select outgoing messages (senderUniqueIdentifier == NULL)
                            NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageText.msgv3HashHex == %@ AND senderUniqueIdentifier == nil",
                                                      chat.uniqueIdentifier, msgv3HashHex];
                            RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
                            OCTMessageAbstract *message_found = [results firstObject];
                            if (message_found) {
                                if (message_found.messageText) {
                                    msgIsDelivered = message_found.messageText.isDelivered;
                                }
                            }
                            NSLog(@"calling PUSH URL:DB check:end_real");
                        });
                        NSLog(@"calling PUSH URL:DB check:end");

                        if (msgIsDelivered == YES) {
                                // OCTLogInfo(@"PUSH:for msgv3HashHex isDelivered=YES");
                                NSLog(@"PUSH:for msgv3HashHex isDelivered=YES");
                                break;
                        }
                    }
                }
            });
        }
        else {
            NSLog(@"unsafe PUSH URL not allowed:-ERROR:02-");
        }
    }
}

- (void)sendMessageToChat:(OCTChat *)chat
                     text:(NSString *)text
                     type:(OCTToxMessageType)type
             successBlock:(void (^)(OCTMessageAbstract *message))userSuccessBlock
             failureBlock:(void (^)(NSError *error))userFailureBlock
{
    // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): a text longer than one Tox message goes as a part of
    // sendMessagePartsToChat: goes, whole or in messages of its own. The success block is told once all of them are
    // on their way, with the first; the failure block once, at the first that failed.
    if (OCTUTF8Bytes(text) > kOCTFriendKeepaliveMessageBytes) {
        NSArray<OCTTextMessagePlan *> *messages = [self messagesOfParts:@[text] inChat:chat];
        __block NSUInteger left = messages.count;
        __block BOOL failed = NO;
        __block OCTMessageAbstract *first = nil;
        [self sendMessages:messages toChat:chat type:type successBlock:^(OCTMessageAbstract *message, NSInteger index) {
            first = first ?: message;
            left -= 1;
            if (left == 0 && ! failed && userSuccessBlock) {
                userSuccessBlock(first);
            }
        } failureBlock:^(NSError *error, NSInteger index) {
            if (! failed) {
                failed = YES;
                if (userFailureBlock) {
                    userFailureBlock(error);
                }
            }
        }];
        return;
    }

    // KHANDAQ (caption above its own photo): the moment of sending, to the fraction of a second. The
    // text is stored only once the send operation has run, and it sorted by its whole-second msgV3
    // timestamp, so it went before a photo sent a moment earlier: a caption showed above its photo.
    // KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): or the floor of the chat when that is later, after a text or a
    // file sent right before it.
    [self sendMessageToChat:chat
                       text:text
                       type:type
           sentDateInterval:[OCTSubmanagerChatsImpl datedMessages:1 inChat:chat]
                 wakeFriend:YES
               msgv3HashHex:nil
               successBlock:userSuccessBlock
               failureBlock:userFailureBlock];
}

- (void)sendAlbumCaptionToChat:(OCTChat *)chat
                          text:(NSString *)text
                  messageIdHex:(NSString *)messageIdHex
                  successBlock:(void (^)(OCTMessageAbstract *message))userSuccessBlock
                  failureBlock:(void (^)(NSError *error))userFailureBlock
{
    NSParameterAssert(chat);
    NSParameterAssert(text);

    // KHANDAQ (media albums): the msgV3 id is the caption tag, which the friend's device reads the album by; the wake
    // of item 0 covered the caption, so the caption wakes nobody.
    [self sendMessageToChat:chat
                       text:text
                       type:OCTToxMessageTypeNormal
           sentDateInterval:[OCTSubmanagerChatsImpl datedMessages:1 inChat:chat]
                 wakeFriend:NO
               msgv3HashHex:(messageIdHex.length == TOX_MSGV3_MSGID_LENGTH * 2 ? messageIdHex.uppercaseString : nil)
               successBlock:userSuccessBlock
               failureBlock:userFailureBlock];
}

- (void)sendMessagePartsToChat:(OCTChat *)chat
                         parts:(NSArray<NSString *> *)parts
                          type:(OCTToxMessageType)type
                  successBlock:(void (^)(OCTMessageAbstract *message, NSInteger index))userSuccessBlock
                  failureBlock:(void (^)(NSError *error, NSInteger index))userFailureBlock
{
    NSParameterAssert(chat);
    NSParameterAssert(parts);

    // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): each part goes as one message or more (messagesOfParts:inChat:). The
    // blocks are told once a part, by the first of its messages to go or to fail.
    NSMutableIndexSet *succeeded = [NSMutableIndexSet new];
    NSMutableIndexSet *failed = [NSMutableIndexSet new];
    [self sendMessages:[self messagesOfParts:parts inChat:chat]
                toChat:chat
                  type:type
          successBlock:^(OCTMessageAbstract *message, NSInteger index) {
        if (! [succeeded containsIndex:(NSUInteger)index]) {
            [succeeded addIndex:(NSUInteger)index];
            if (userSuccessBlock) {
                userSuccessBlock(message, index);
            }
        }
    }
          failureBlock:^(NSError *error, NSInteger index) {
        if (! [failed containsIndex:(NSUInteger)index]) {
            [failed addIndex:(NSUInteger)index];
            if (userFailureBlock) {
                userFailureBlock(error, index);
            }
        }
    }];
}

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): the messages the parts of a text to the friend of `chat` go as, in order,
 * how each goes read once for the text. A part of at most one Tox message is one; a longer one goes whole, one row, in
 * chunks now or waiting for the friend's keepalive, as long as chunks carry it; to a friend who does not put chunks
 * together it is cut into messages of one Tox message each (partsOfLongText), each a row of its own. While a whole text
 * to the friend waits for their keepalive, this one or one written before it that never left, every message of the
 * text waits with it, in its order (DirectTextRoute.writeIfWholeWaits).
 */
- (NSArray<OCTTextMessagePlan *> *)messagesOfParts:(NSArray<NSString *> *)parts inChat:(OCTChat *)chat
{
    OCTFriend *friend = [chat.friends firstObject];
    NSMutableArray<OCTTextMessagePlan *> *messages = [NSMutableArray new];
    BOOL waitsWhole = NO;
    for (NSUInteger index = 0; index < parts.count; index++) {
        NSString *part = parts[index];
        const OCTLongTextGoes goes = [self goesOfText:part toFriend:friend];
        waitsWhole = waitsWhole || (goes == OCTLongTextGoesWaits);
        for (NSString *text in (goes == OCTLongTextGoesParts) ? [self toxPartsOfText:part] : @[part]) {
            OCTTextMessagePlan *message = [OCTTextMessagePlan new];
            message.text = text;
            message.goes = (goes == OCTLongTextGoesParts) ? OCTLongTextGoesOne : goes;
            message.index = (NSInteger)index;
            [messages addObject:message];
        }
    }
    if ([self friendIsOnline:friend] && [self wholeTextWouldWaitForFriend:friend]
        && (waitsWhole || [self aWholeTextThatNeverLeftIsInChat:chat])) {
        for (OCTTextMessagePlan *message in messages) {
            message.goes = OCTLongTextGoesWaits;
        }
    }
    return messages;
}

/**
 * The messages of one text, sent in order on the serial send queue. A receiver sorts them by their whole-second msgV3
 * timestamps, where messages stamped in the same second tie and can show in any order, so each is stamped at least a
 * second after the one before it (see +textStampAfterStamp:now:); here they sort by the moment of sending, a
 * millisecond apart. Only the first wakes a friend who is offline: the wake-up loop of one message covers the text,
 * and the push relay counts every wake. The blocks are told for each message, with the part it is of.
 * KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): the moment of sending is the floor of the chat when that is later
 * (+datedMessages:inChat:), and the floor is then a millisecond past the last of them.
 */
- (void)sendMessages:(NSArray<OCTTextMessagePlan *> *)messages
              toChat:(OCTChat *)chat
                type:(OCTToxMessageType)type
        successBlock:(void (^)(OCTMessageAbstract *message, NSInteger index))successBlock
        failureBlock:(void (^)(NSError *error, NSInteger index))failureBlock
{
    NSTimeInterval firstSentDateInterval = [OCTSubmanagerChatsImpl datedMessages:messages.count inChat:chat];

    [messages enumerateObjectsUsingBlock:^(OCTTextMessagePlan *message, NSUInteger n, BOOL *stop) {
        const NSInteger index = message.index;
        [self sendMessageToChat:chat
                           text:message.text
                           type:type
               sentDateInterval:firstSentDateInterval + n * kOCTMessageDateGap
                     wakeFriend:(n == 0)
                   msgv3HashHex:nil
                           goes:message.goes
                   successBlock:^(OCTMessageAbstract *sent) {
            if (successBlock) {
                successBlock(sent, index);
            }
        }
                   failureBlock:^(NSError *error) {
            if (failureBlock) {
                failureBlock(error, index);
            }
        }];
    }];
}

/**
 * @param sentDateInterval The moment of sending, to the fraction of a second: the text sorts by it here.
 *        The msgV3 timestamp the receiver sorts it by is its whole seconds, or a second after the stamp
 *        of the text sent to the chat before (+textStampAfterStamp:now:).
 * @param wakeFriend Whether a friend who is offline is woken for this text.
 * @param givenMsgv3HashHex The msgV3 id the text goes with (64 hex, KHANDAQ media albums: an album's caption tag); nil
 *        for a new one.
 */
- (void)sendMessageToChat:(OCTChat *)chat
                     text:(NSString *)text
                     type:(OCTToxMessageType)type
         sentDateInterval:(NSTimeInterval)sentDateInterval
               wakeFriend:(BOOL)wakeFriend
             msgv3HashHex:(NSString *)givenMsgv3HashHex
             successBlock:(void (^)(OCTMessageAbstract *message))userSuccessBlock
             failureBlock:(void (^)(NSError *error))userFailureBlock
{
    [self sendMessageToChat:chat
                       text:text
                       type:type
           sentDateInterval:sentDateInterval
                 wakeFriend:wakeFriend
               msgv3HashHex:givenMsgv3HashHex
                       goes:OCTLongTextGoesOne
               successBlock:userSuccessBlock
               failureBlock:userFailureBlock];
}

/**
 * As above, the text going as `goes` says (KHANDAQ task 50, docs/LONG-TEXTS.md 4.1): one Tox message; whole in chunks
 * (OCTSendChunksOperation); or stored to wait, unsent, for the friend's keepalive or for a whole text before it, as a
 * text waits for a friend who is offline. A text that waits while the friend is online wakes nobody; once it is stored,
 * the texts that waited go if nothing holds them any more (the keepalive may have come while it was on its way).
 */
- (void)sendMessageToChat:(OCTChat *)chat
                     text:(NSString *)text
                     type:(OCTToxMessageType)type
         sentDateInterval:(NSTimeInterval)sentDateInterval
               wakeFriend:(BOOL)wakeFriend
             msgv3HashHex:(NSString *)givenMsgv3HashHex
                     goes:(OCTLongTextGoes)goes
             successBlock:(void (^)(OCTMessageAbstract *message))userSuccessBlock
             failureBlock:(void (^)(NSError *error))userFailureBlock
{
    NSParameterAssert(chat);
    NSParameterAssert(text);

    OCTFriend *friend = [chat.friends firstObject];

    uint8_t *message_v3_hash_bin = calloc(1, TOX_MSGV3_MSGID_LENGTH);
    uint8_t *message_v3_hash_hexstr = calloc(1, (TOX_MSGV3_MSGID_LENGTH * 2) + 1);

    NSString *msgv3HashHex = nil;
    UInt32 msgv3tssec = 0;

    if ((message_v3_hash_bin) && (message_v3_hash_hexstr))
    {
        if (givenMsgv3HashHex.length == TOX_MSGV3_MSGID_LENGTH * 2) {
            msgv3HashHex = givenMsgv3HashHex;
        }
        else {
            tox_messagev3_get_new_message_id(message_v3_hash_bin);
            bin_to_hex((const char *)message_v3_hash_bin, (size_t)TOX_MSGV3_MSGID_LENGTH, message_v3_hash_hexstr);

            msgv3HashHex = [[NSString alloc] initWithBytes:message_v3_hash_hexstr length:(TOX_MSGV3_MSGID_LENGTH * 2) encoding:NSUTF8StringEncoding];
        }

        // HINT: set sent timestamp to now() as unixtimestamp value
        msgv3tssec = [self nextTextStampForChat:chat now:sentDateInterval];

        free(message_v3_hash_bin);
        free(message_v3_hash_hexstr);
     }

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2): under the chat's timer the text carries its end, sent + period, sent its
    // msgV3 stamp; its 166 goes right before it, and again before each resend.
    OCTAutoDeleteBook *autoDelete = self.autoDeleteBook;
    const int64_t autoDeletePeriod = [autoDelete periodOfOursInChat:chat atMs:[autoDelete nowMs]];
    NSData *autoDeletePacket = nil;
    if (autoDeletePeriod > 0 && msgv3tssec > 0) {
        NSData *anchor = [OCTAutoDelete anchorFromHex:msgv3HashHex];
        autoDeletePacket = anchor ? [OCTAutoDelete endPacketWithKind:OCTAutoDeleteKindText
                                                              anchor:anchor
                                                         sentSeconds:msgv3tssec
                                                              period:autoDeletePeriod] : nil;
    }

    __weak OCTSubmanagerChatsImpl *weakSelf = self;
    OCTSendMessageOperationSuccessBlock successBlock = ^(OCTToxMessageId messageId) {
        __strong OCTSubmanagerChatsImpl *strongSelf = weakSelf;

        BOOL sent_push = NO;

        if (messageId == -1) {
            if ((friend.pushToken != nil) && (friend.pushToken.length > 5)) {

                // KHANDAQ (security audit NEW-6): keep this list in lock-step with the strict send
                // whitelist in triggerPush(). triggerPush only ever sends to push.khandaq.org /
                // tox.zoff.xyz, so marking a message as "push sent" for gotify/ntfy friends was a lie —
                // the push was never delivered. Only flag sent_push for hosts we actually push to.
                if (
                    ([friend.pushToken hasPrefix:@"https://push.khandaq.org/toxfcm/fcm.php?id="])
                    ||
                    ([friend.pushToken hasPrefix:@"https://tox.zoff.xyz/toxfcm/fcm.php?id="])
                    ||
                    ([OCTPushUrlValidator routeIdInPushURL:friend.pushToken] != nil)
                ) {
                    sent_push = YES;
                }
            }
        }

        OCTRealmManager *realmManager = [strongSelf.dataSource managerGetRealmManager];
        OCTMessageAbstract *message = [realmManager addMessageWithText:text type:type chat:chat sender:nil messageId:messageId msgv3HashHex:msgv3HashHex sentPush:sent_push tssent:msgv3tssec tsrcvd:0 sentDateInterval:sentDateInterval];
        if (autoDeletePacket) {
            [autoDelete markOurs:message sentSeconds:msgv3tssec period:autoDeletePeriod];
        }

        if (userSuccessBlock) {
            userSuccessBlock(message);
        }
    };

    OCTSendMessageOperationFailureBlock failureBlock = ^(NSError *error) {
        __strong OCTSubmanagerChatsImpl *strongSelf = weakSelf;

        if ((error.code == OCTToxErrorFriendSendMessageFriendNotConnected) &&
            [strongSelf.dataSource managerUseFauxOfflineMessaging]) {
            if (wakeFriend) {
                [strongSelf wakeFriendWithPushToken:friend.pushToken forMessageWithHash:msgv3HashHex text:text inChat:chat];
            }
            successBlock(-1);
            return;
        }

        if (userFailureBlock) {
            userFailureBlock(error);
        }
    };

    // KHANDAQ (UX-1, NET-01): our own node first (head-and-field, "Our own node is off or connecting"): Send lets nothing
    // go while it is not online. toxcore keeps a friend's link for a while after the network goes, and took the text
    // with a message id into a connection that was gone: it showed as sent under "No network". The text waits on this
    // device as one to a friend who is offline does (no message id, not delivered, the wake of the friend as then), and
    // goes once our node and the friend's link are up (-resendUndeliveredMessagesToFriend:, -tickDeliveryWatchdog). It
    // waits its turn on the send queue, so that it is stored after the texts sent before it.
    // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): so does a text that waits whole for the friend's keepalive, or behind a
    // whole text that waits for it.
    const BOOL waitsWhole = (goes == OCTLongTextGoesWaits);
    if (waitsWhole || ! [self.dataSource managerIsToxConnected]) {
        const BOOL wakes = wakeFriend && ! (waitsWhole && friend.isConnected);
        [self.sendMessageQueue addOperationWithBlock:^{
            dispatch_async(dispatch_get_main_queue(), ^{
                __strong OCTSubmanagerChatsImpl *strongSelf = weakSelf;

                if (wakes && [strongSelf.dataSource managerUseFauxOfflineMessaging]) {
                    [strongSelf wakeFriendWithPushToken:friend.pushToken forMessageWithHash:msgv3HashHex text:text inChat:chat];
                }
                successBlock(-1);
                // The keepalive may have come while it was on its way here: then what waited goes now.
                if (waitsWhole && ! friend.isInvalidated && [strongSelf friendIsOnline:friend]
                    && ! [strongSelf wholeTextWouldWaitForFriend:friend]) {
                    [strongSelf sendTextsThatWaitedForFriend:friend];
                }
            });
        }];
        return;
    }

    Class operationClass = (goes == OCTLongTextGoesChunks) ? [OCTSendChunksOperation class] : [OCTSendMessageOperation class];
    OCTSendMessageOperation *operation = [[operationClass alloc] initWithTox:[self.dataSource managerGetTox]
                                                                friendNumber:friend.friendNumber
                                                                 messageType:type
                                                                     message:text
                                                                msgv3HashHex:msgv3HashHex
                                                                  msgv3tssec:msgv3tssec
                                                                successBlock:successBlock
                                                                failureBlock:failureBlock];
    operation.precedingPacket = autoDeletePacket;
    [self.sendMessageQueue addOperation:operation];
}

#pragma mark -  KHANDAQ (task 50) how a text to a person goes

/// Whether our node is online and the link of `friend` is up.
- (BOOL)friendIsOnline:(OCTFriend *)friend
{
    return friend != nil && ! friend.isInvalidated && friend.isConnected && [self.dataSource managerIsToxConnected];
}

/**
 * How a message of `bytes` bytes of UTF-8 goes to `friend` now (docs/LONG-TEXTS.md 4.1): their link, what their
 * keepalive said on it as the loop of Tox keeps it, and what is remembered of them. Nothing is read for one that fits one
 * Tox message.
 */
- (OCTLongTextGoes)goesOfBytes:(NSUInteger)bytes toFriend:(OCTFriend *)friend
{
    if (bytes <= kOCTFriendKeepaliveMessageBytes) {
        return OCTLongTextGoesOne;
    }
    const BOOL online = [self friendIsOnline:friend];
    OCTFriendKeepalive *keepalive = online ? [self.dataSource managerGetTox].keepalive : nil;
    const OCTToxFriendNumber friendNumber = online ? friend.friendNumber : 0;
    return [OCTFriendKeepalive goesWithBytes:bytes
                                      online:online
                                    onlineMs:[keepalive linkedMsOfFriendNumber:friendNumber atMs:[OCTFriendKeepalive nowMs]]
                                        live:[keepalive liveOfFriendNumber:friendNumber]
                                  remembered:(friend.isInvalidated ? nil : [OCTFriendKeepalive rememberedOfPublicKey:friend.publicKey])];
}

/// How `text` goes to `friend` now: whole (in chunks, or waiting for their keepalive) only while chunks carry it.
- (OCTLongTextGoes)goesOfText:(NSString *)text toFriend:(OCTFriend *)friend
{
    const OCTLongTextGoes goes = [self goesOfBytes:OCTUTF8Bytes(text) toFriend:friend];
    if ((goes == OCTLongTextGoesChunks || goes == OCTLongTextGoesWaits) && ! [OCTMessageChunks canCarryText:text]) {
        return OCTLongTextGoesParts;
    }
    return goes;
}

/// Whether a whole text to `friend` waits now for their keepalive (DirectTextRoute.Friend.wholeWaits). Only a friend
/// remembered as putting chunks together is waited for: for anyone else nothing more is read.
- (BOOL)wholeTextWouldWaitForFriend:(OCTFriend *)friend
{
    if (friend == nil || friend.isInvalidated || ! [OCTFriendKeepalive rememberedOfPublicKey:friend.publicKey].boolValue) {
        return NO;
    }
    return [self goesOfBytes:kOCTFriendKeepaliveMessageBytes + 1 toFriend:friend] == OCTLongTextGoesWaits;
}

/// Whether `text` is longer than one Tox message and chunks carry it: whole, it goes in chunks or waits to.
static BOOL OCTTextGoesWhole(NSString *text)
{
    return OCTUTF8Bytes(text) > kOCTFriendKeepaliveMessageBytes && [OCTMessageChunks canCarryText:text];
}

/**
 * Whether `chat` holds a text of ours that never left and goes whole, longer than one Tox message: while the friend's
 * keepalive has not come, it waits (DirectTextRoute.wholeTextWaits). A text that ended under the chat's timer never goes.
 */
- (BOOL)aWholeTextThatNeverLeftIsInChat:(OCTChat *)chat
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil"
                              @" AND messageText.isDelivered == NO AND messageText.messageId == -1",
                              chat.uniqueIdentifier];
    const int64_t autoDeleteNow = [self.autoDeleteBook nowMs];
    for (OCTMessageAbstract *message in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]) {
        if (OCTTextGoesWhole(message.messageText.text) && ! [OCTAutoDeleteBook isMessage:message hiddenAtMs:autoDeleteNow]) {
            return YES;
        }
    }
    return NO;
}

/**
 * `text`, longer than one Tox message, in the messages it goes as to a friend who does not put chunks together, each of
 * one Tox message at most: as partsOfLongText cuts it, or, when that gives none or one too long, after the last whole
 * character that fits.
 */
- (NSArray<NSString *> *)toxPartsOfText:(NSString *)text
{
    NSArray<NSString *> *(^cut)(NSString *) = self.partsOfLongText;
    NSArray<NSString *> *parts = cut ? cut(text) : nil;
    BOOL fits = [parts isKindOfClass:[NSArray class]] && parts.count > 0;
    for (id part in fits ? parts : @[]) {
        if (! [part isKindOfClass:[NSString class]] || [part length] == 0
            || OCTUTF8Bytes(part) > kOCTFriendKeepaliveMessageBytes) {
            fits = NO;
            break;
        }
    }
    if (fits) {
        return parts;
    }

    NSMutableArray<NSString *> *cutHere = [NSMutableArray new];
    NSString *rest = text;
    while (OCTUTF8Bytes(rest) > kOCTFriendKeepaliveMessageBytes) {
        NSData *bytes = [rest dataUsingEncoding:NSUTF8StringEncoding];
        const NSUInteger length = [OCTTox utf8LengthOfMessage:rest fittingLength:kOCTFriendKeepaliveMessageBytes];
        NSString *head = [[NSString alloc] initWithBytes:bytes.bytes length:length encoding:NSUTF8StringEncoding];
        if (head.length == 0) {
            break;
        }
        [cutHere addObject:head];
        rest = [rest substringFromIndex:head.length];
    }
    if (rest.length > 0) {
        [cutHere addObject:rest];
    }
    return cutHere;
}

- (BOOL)setIsTyping:(BOOL)isTyping inChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);

    OCTFriend *friend = [chat.friends firstObject];
    OCTTox *tox = [self.dataSource managerGetTox];

    return [tox setUserIsTyping:isTyping forFriendNumber:friend.friendNumber error:error];
}

- (void)setSendsSeenReceipts:(BOOL)sends
{
    _sendsSeenReceipts = sends;
    if (sends) {
        return;
    }

    // KHANDAQ (ideas 1): a receipt kept for a friend who was offline would still leave when they connect
    // (friendConnectionStatusChangeNotification:, tickDeliveryWatchdog): it is dropped with the switch.
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSMutableArray<OCTFriend *> *waiting = [NSMutableArray new];
    for (OCTFriend *friend in [OCTFriend allObjectsInRealm:realmManager.realm]) {
        if (friend.seenPendingPacket.length > 0) {
            [waiting addObject:friend];
        }
    }
    for (OCTFriend *friend in waiting) {
        [realmManager updateObject:friend withBlock:^(OCTFriend *theFriend) {
            theFriend.seenPendingPacket = nil;
        }];
    }
}

- (void)reportSeenInChat:(OCTChat *)chat
{
    if (! self.sendsSeenReceipts) {
        return;
    }

    if (chat == nil || chat.isInvalidated || chat.isGroup || chat.isSavedMessages) {
        return;
    }

    OCTFriend *friend = [chat.friends firstObject];
    if (friend == nil || friend.isInvalidated || friend.publicKey.length == 0) {
        return;
    }

    NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    NSTimeInterval reported = friend.seenReportedDateInterval;
    if (reported > now + kOCTSeenReportedMaxLeadSec) {
        reported = 0;
    }

    // The newest message or file from the friend that has an id, by when it came to this device: the
    // newest the person has had in front of them. The chat sorts by the sender's clock, and a file, which
    // carries no time, by when it came; the newest in that order can be older than a text that came after
    // it, and a receipt for it would leave that text unseen at the sender.
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == %@ AND dateInterval > %@",
                              chat.uniqueIdentifier, friend.uniqueIdentifier, @(reported)];
    RLMResults *results = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]
                           sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];

    for (OCTMessageAbstract *message in results) {
        // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push is no text that came:
        // the receipt names the newest text that did.
        if (message.messageText.pushRow != OCTPushRowStateNone) {
            continue;
        }
        NSData *packet = nil;
        if (message.messageText.msgv3HashHex.length > 0) {
            packet = [OCTSeenReceipt packetWithAnchorType:OCTSeenAnchorTypeText
                                                anchorHex:message.messageText.msgv3HashHex
                                                 seenTime:(uint32_t)MAX(now, 0.0)];
        }
        else if (message.messageFile.fileIdHex.length > 0) {
            packet = [OCTSeenReceipt packetWithAnchorType:OCTSeenAnchorTypeFile
                                                anchorHex:message.messageFile.fileIdHex
                                                 seenTime:(uint32_t)MAX(now, 0.0)];
        }
        if (packet == nil) {
            // No id to name it by (a call, a text from a client without msgV3): the one before it.
            continue;
        }

        NSTimeInterval arrived = message.dateInterval;
        [realmManager updateObject:friend withBlock:^(OCTFriend *theFriend) {
            theFriend.seenReportedDateInterval = arrived;
            theFriend.seenPendingPacket = packet;
        }];
        [self sendPendingSeenToFriend:friend];
        return;
    }
}

#pragma mark -  NSNotification

- (void)friendConnectionStatusChangeNotification:(NSNotification *)notification
{
    OCTFriend *friend = notification.object;

    if (! friend) {
        OCTLogWarn(@"no friend received in notification %@, exiting", notification);
        return;
    }

    // KHANDAQ (task 31): the ends that waited for their messages are forgotten; once they are online our timer goes to them
    // first, before any text that waited (docs/AUTO-DELETE.md 5.1 rule 6).
    OCTChat *autoDeleteChat = [[self.dataSource managerGetRealmManager] getOrCreateChatWithFriend:friend];
    [self.autoDeleteBook connectionOfChat:autoDeleteChat changedOnline:friend.isConnected];
    // KHANDAQ (NOT-03, W2, W6): online, their schedule ends; offline with a text that waits, it begins.
    [self.wakeService poke];

    if (friend.isConnected) {
        [self resendUndeliveredMessagesToFriend:friend];
        // KHANDAQ (#179): deliver delete-for-both retractions that were queued while this friend
        // was offline (mirrors Android's flushPendingDeletesForFriend on reconnect).
        [self flushPendingDeletesForFriend:friend];
        // KHANDAQ (#192): deliver reaction changes made while this friend was offline
        [self flushPendingReactionsForFriend:friend];
        // KHANDAQ (#208): deliver edits made while this friend was offline
        [self flushPendingEditsForFriend:friend];
        // KHANDAQ (0.2.57): the read receipt that waited for this friend
        [self sendPendingSeenToFriend:friend];
    }
}

- (void)tickDeliveryWatchdog
{
    [self tickDeliveryWatchdogMsgV3Only:NO];
}

- (void)tickDeliveryWatchdogForMsgV3Friends
{
    [self tickDeliveryWatchdogMsgV3Only:YES];
}

/**
 * KHANDAQ (task 10, power P3): tickDeliveryWatchdog, and with `msgV3Only` the watchdog's retry
 * (tickDeliveryWatchdogForMsgV3Friends): a connected friend without msgV3 is passed over, and the files of a friend
 * with it are retried for that friend alone, not for every online friend.
 */
- (void)tickDeliveryWatchdogMsgV3Only:(BOOL)msgV3Only
{
    if (! [self.dataSource managerIsToxConnected]) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    RLMResults *friends = [OCTFriend allObjectsInRealm:realmManager.realm];

    for (OCTFriend *friend in friends) {
        if (friend.isConnected && (! msgV3Only || friend.msgv3Capability)) {
            [self resendUndeliveredMessagesToFriend:friend filesToEveryOnlineFriend:! msgV3Only];
            // KHANDAQ (#179): retry queued deletions too — covers half-dead links where the
            // initial send "succeeded" into a dying connection.
            [self flushPendingDeletesForFriend:friend];
            // KHANDAQ (#192): retry pending reaction deliveries too
            [self flushPendingReactionsForFriend:friend];
            // KHANDAQ (#208): retry pending edit deliveries too
            [self flushPendingEditsForFriend:friend];
            // KHANDAQ (0.2.57): and a read receipt that still waits (after a start, once they are connected)
            [self sendPendingSeenToFriend:friend];
        }
    }
}

#pragma mark -  Private

/**
 * KHANDAQ (0.2.57): sends the read receipt that waits for the friend, unless one left for them less than a
 * second ago: then it leaves when that second is over, as the newest one waiting then. It keeps waiting
 * while the friend is offline or the send fails, and is let go once it has left.
 */
- (void)sendPendingSeenToFriend:(OCTFriend *)friend
{
    if (! self.sendsSeenReceipts) {
        return;
    }

    if (friend.isInvalidated || friend.seenPendingPacket.length == 0 || friend.publicKey.length == 0) {
        return;
    }

    NSString *publicKey = friend.publicKey;
    NSTimeInterval now = CACurrentMediaTime();
    NSNumber *lastSend = self.seenLastSendTimes[publicKey];
    if (lastSend != nil && now - lastSend.doubleValue < kOCTSeenMinSendInterval) {
        [self scheduleSeenSendToFriendWithPublicKey:publicKey after:kOCTSeenMinSendInterval - (now - lastSend.doubleValue)];
        return;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxFriendNumber friendNumber = [tox friendNumberWithPublicKey:publicKey error:nil];
    if (friendNumber == kOCTToxFriendNumberFailure) {
        return;
    }

    NSData *packet = friend.seenPendingPacket;
    NSError *error = nil;
    if (! [tox sendLosslessPacketWithFriendNumber:friendNumber bytes:packet error:&error]) {
        OCTLogDebug(@"seen: the receipt for %@ waits, the send failed: %@", publicKey, error);
        return;
    }

    self.seenLastSendTimes[publicKey] = @(now);
    [[self.dataSource managerGetRealmManager] updateObject:friend withBlock:^(OCTFriend *theFriend) {
        if ([theFriend.seenPendingPacket isEqualToData:packet]) {
            theFriend.seenPendingPacket = nil;
        }
    }];
}

- (void)scheduleSeenSendToFriendWithPublicKey:(NSString *)publicKey after:(NSTimeInterval)delay
{
    if ([self.seenSendsScheduled containsObject:publicKey]) {
        return;
    }
    [self.seenSendsScheduled addObject:publicKey];

    __weak OCTSubmanagerChatsImpl *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(MAX(delay, 0.01) * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        __strong OCTSubmanagerChatsImpl *strongSelf = weakSelf;
        if (! strongSelf) {
            return;
        }
        [strongSelf.seenSendsScheduled removeObject:publicKey];

        OCTFriend *friend = [[strongSelf.dataSource managerGetRealmManager] friendWithPublicKey:publicKey];
        if (friend) {
            [strongSelf sendPendingSeenToFriend:friend];
        }
    });
}

- (void)changeQueuedText:(OCTMessageAbstract *)message
                  toText:(NSString *)text
              completion:(void (^)(BOOL changed))completion
{
    NSString *messageIdentifier = message.uniqueIdentifier;
    __weak OCTSubmanagerChatsImpl *weakSelf = self;

    // A barrier on the serial send queue: every send queued before it has handed its words to toxcore, and its success,
    // which sets the message id, went to the main queue before this block's turn there. While the block runs on the
    // main queue, nothing behind it on the send queue starts.
    NSBlockOperation *barrier = [NSBlockOperation blockOperationWithBlock:^{
        __block BOOL changed = NO;

        dispatch_sync(dispatch_get_main_queue(), ^{
            __strong OCTSubmanagerChatsImpl *strongSelf = weakSelf;
            if (! strongSelf) {
                return;
            }
            OCTRealmManager *realmManager = [strongSelf.dataSource managerGetRealmManager];
            OCTMessageAbstract *current = [realmManager objectWithUniqueIdentifier:messageIdentifier
                                                                             class:[OCTMessageAbstract class]];
            if (! current || current.isInvalidated || ! current.messageText || current.messageText.isDelivered
                || current.messageText.messageId != -1) {
                return;
            }
            // A send of it queued behind the barrier holds the old words: it goes no more, and the next resend
            // (the watchdog's, or the person's link coming up) takes the new ones. KHANDAQ (task 50): it holds the hash
            // the row has now, which only this block changes.
            NSString *hash = current.messageText.msgv3HashHex;
            for (NSOperation *operation in strongSelf.sendMessageQueue.operations) {
                if ([operation isKindOfClass:[OCTSendMessageOperation class]] && ! operation.isExecuting
                    && ! operation.isFinished && hash.length > 0
                    && [((OCTSendMessageOperation *)operation).msgv3HashHex isEqualToString:hash]) {
                    [operation cancel];
                }
            }
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.3): words longer than one Tox message may have gone in part, the
            // chunks of a send of them that failed, and the friend's client holds those by this hash for up to 120 s.
            // The new words go under a new hash, never put together with them. A shorter text went whole or not at all,
            // and keeps its hash; so does the caption of an album, whose tag pairs it with the album.
            NSString *newHash = (OCTTextGoesWhole(current.messageText.text) && ! OCTIsAlbumTag(hash))
                ? OCTNewMsgv3HashHex() : nil;
            [realmManager updateObject:current withBlock:^(OCTMessageAbstract *theMessage) {
                theMessage.messageText.text = text;
                if (newHash.length > 0) {
                    theMessage.messageText.msgv3HashHex = newHash;
                }
            }];
            changed = YES;
        });

        dispatch_async(dispatch_get_main_queue(), ^{
            if (completion) {
                completion(changed);
            }
        });
    }];
    [self.sendMessageQueue addOperation:barrier];
}

- (void)resendUndeliveredMessagesToFriend:(OCTFriend *)friend
{
    [self resendUndeliveredMessagesToFriend:friend filesToEveryOnlineFriend:YES];
}

- (void)resendUndeliveredMessagesToFriend:(OCTFriend *)friend filesToEveryOnlineFriend:(BOOL)filesToEveryOnlineFriend
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    // KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the caption of a file of ours still to be offered, with
    // the parts it goes on in, waits for the offer, which sends it (sendCaptionOfOfferedFile:); read before the files go.
    NSSet<NSString *> *waitingForTheirFiles = [self captionsWaitingForTheirFilesInChat:chat];

    // KHANDAQ: flush queued files/voice BEFORE queued texts. The receiver pins a file bubble's
    // position (dateInterval) at file_recv REQUEST arrival — not at accept/complete — and toxcore
    // delivers lossless packets in-order, so issuing queued file_send requests first preserves the
    // original send order (tester report: offline voice arrived AFTER later texts). tox_file_send
    // returns immediately; texts are delayed by microseconds, not by the transfer itself.
    // KHANDAQ (task 10, power P3): the watchdog's retry, which goes to the friends with msgV3 alone, sends this
    // friend's files alone.
    id<OCTSubmanagerFiles> files = [self.dataSource managerGetFiles];
    if (filesToEveryOnlineFriend) {
        [files resendPendingOutgoingFilesToAllOnlineFriends];
    }
    else {
        [files resendPendingOutgoingFilesToFriend:friend];
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@"
                              @" AND senderUniqueIdentifier == nil"
                              @" AND messageText.isDelivered == NO",
                              chat.uniqueIdentifier];

    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];

    // KHANDAQ: preserve intra-batch order — RLMResults is unsorted by default
    results = [results sortedResultsUsingKeyPath:@"dateInterval" ascending:YES];

    // KHANDAQ (task 50): read whole before any goes, as a text cut into parts here adds rows to the chat.
    NSMutableArray<OCTMessageAbstract *> *messages = [NSMutableArray new];
    for (OCTMessageAbstract *message in results) {
        [messages addObject:message];
    }
    [self resendMessages:messages toFriend:friend passingOver:waitingForTheirFiles];
}

/**
 * `messages`, texts of ours to `friend` that wait, in their order, each sent again with the msgV3 stamp of its row,
 * but for the ids in `passedOver`. KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): a whole text that waits for the friend's
 * keepalive holds every text after it that never left, as it held them when they were written.
 */
- (void)resendMessages:(NSArray<OCTMessageAbstract *> *)messages
              toFriend:(OCTFriend *)friend
           passingOver:(NSSet<NSString *> *)passedOver
{
    const int64_t autoDeleteNow = [self.autoDeleteBook nowMs];
    BOOL held = NO;
    for (OCTMessageAbstract *message in messages) {
        if (message.isInvalidated) {
            continue;
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 7.8): a text that ended while it waited never goes; the sweep takes it.
        if ([OCTAutoDeleteBook isMessage:message hiddenAtMs:autoDeleteNow]) {
            continue;
        }
        if ([passedOver containsObject:message.uniqueIdentifier]) {
            continue;
        }
        if (held && message.messageText.messageId == -1) {
            continue;
        }
        OCTLogInfo(@"Resending message to friend %@", friend);

        if ([self resendMessage:message toFriend:friend msgv3tssec:message.tssent] == OCTResendOutcomeHeld) {
            held = YES;
        }
    }
}

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): the texts of ours to `friend` that waited for their keepalive go as it says
 * now: those that never left, in their order, whole in chunks or cut into parts, and a whole one that left in chunks
 * again in chunks. Told when a keepalive of a friend remembered as putting chunks together said something new, when
 * their link has been up for 10 s with none, and when a text that waited is stored after one came. Nothing while our
 * node or their link is down; no file, and no text that left as one Tox message, goes again here.
 */
- (void)sendTextsThatWaitedForFriend:(OCTFriend *)friend
{
    if (! [self friendIsOnline:friend]) {
        return;
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@"
                              @" AND senderUniqueIdentifier == nil"
                              @" AND messageText.isDelivered == NO",
                              chat.uniqueIdentifier];
    RLMResults *results = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]
                           sortedResultsUsingKeyPath:@"dateInterval" ascending:YES];
    NSMutableArray<OCTMessageAbstract *> *waited = [NSMutableArray new];
    for (OCTMessageAbstract *message in results) {
        if (message.messageText.messageId == -1 || OCTTextGoesWhole(message.messageText.text)) {
            [waited addObject:message];
        }
    }
    [self resendMessages:waited toFriend:friend passingOver:[self captionsWaitingForTheirFilesInChat:chat]];
}

/**
 * A text of ours that waits, sent again with the msgV3 stamp `msgv3tssec`: the resend passes its row's, the caption that
 * waited for the offer of its file the second it goes in (KHANDAQ 23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4). The
 * row keeps its own.
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): as the friend takes it now. One longer than one Tox message goes whole in
 * chunks to a friend whose keepalive says they put chunks together, unless a send of it in chunks is on its way already.
 * One that never left waits whole for that keepalive while it is due (OCTResendOutcomeHeld), and is cut into the parts
 * it goes as for a friend who does not put chunks together (cutWaitingText:). One that left whole in chunks goes again
 * in chunks alone.
 */
- (OCTResendOutcome)resendMessage:(OCTMessageAbstract *)message toFriend:(OCTFriend *)friend msgv3tssec:(UInt32)msgv3tssec
{
    const BOOL left = message.messageText.messageId != -1;
    switch ([self goesOfText:message.messageText.text toFriend:friend]) {
        case OCTLongTextGoesOne:
            [self queueResendOfMessage:message toFriend:friend msgv3tssec:msgv3tssec inChunks:NO];
            return OCTResendOutcomeSent;
        case OCTLongTextGoesChunks:
            if (! [self chunksOfMessageAreOnTheirWay:message]) {
                [self queueResendOfMessage:message toFriend:friend msgv3tssec:msgv3tssec inChunks:YES];
            }
            return OCTResendOutcomeSent;
        case OCTLongTextGoesWaits:
            return left ? OCTResendOutcomeSkipped : OCTResendOutcomeHeld;
        case OCTLongTextGoesParts:
            if (left) {
                return OCTResendOutcomeSkipped;
            }
            [self cutWaitingText:message toFriend:friend msgv3tssec:msgv3tssec];
            return OCTResendOutcomeSent;
    }
    return OCTResendOutcomeSkipped;
}

- (void)queueResendOfMessage:(OCTMessageAbstract *)message
                    toFriend:(OCTFriend *)friend
                  msgv3tssec:(UInt32)msgv3tssec
                    inChunks:(BOOL)inChunks
{
    __weak OCTSubmanagerChatsImpl *weakSelf = self;
    OCTSendMessageOperationSuccessBlock successBlock = ^(OCTToxMessageId messageId) {
        __strong OCTSubmanagerChatsImpl *strongSelf = weakSelf;

        // KHANDAQ (task 50): chunks that did not all go leave the row as it was; one that left stays so.
        if (messageId == -1) {
            return;
        }

        OCTRealmManager *realmManager = [strongSelf.dataSource managerGetRealmManager];

        [realmManager updateObject:message withBlock:^(OCTMessageAbstract *theMessage) {
            theMessage.messageText.messageId = messageId;
        }];
    };

    OCTSendMessageOperationFailureBlock failureBlock = ^(NSError *error) {
        OCTLogWarn(@"Cannot resend message to friend %@, error %@", friend, error);
    };

    Class operationClass = inChunks ? [OCTSendChunksOperation class] : [OCTSendMessageOperation class];
    OCTSendMessageOperation *operation = [[operationClass alloc] initWithTox:[self.dataSource managerGetTox]
                                                                friendNumber:friend.friendNumber
                                                                 messageType:message.messageText.type
                                                                     message:message.messageText.text
                                                                msgv3HashHex:message.messageText.msgv3HashHex
                                                                  msgv3tssec:msgv3tssec
                                                                successBlock:successBlock
                                                                failureBlock:failureBlock];
    // KHANDAQ (task 31): its end again, right before it (docs/AUTO-DELETE.md 6.2).
    operation.precedingPacket = [self.autoDeleteBook endPacketOfOurMessage:message];
    [self.sendMessageQueue addOperation:operation];
}

/// KHANDAQ (task 50): whether a send of `message` in chunks waits on the send queue or runs: it is not queued again.
- (BOOL)chunksOfMessageAreOnTheirWay:(OCTMessageAbstract *)message
{
    NSString *hash = message.messageText.msgv3HashHex;
    if (hash.length == 0) {
        return NO;
    }
    for (NSOperation *operation in self.sendMessageQueue.operations) {
        if ([operation isKindOfClass:[OCTSendChunksOperation class]] && ! operation.isCancelled && ! operation.isFinished
            && [((OCTSendChunksOperation *)operation).msgv3HashHex isEqualToString:hash]) {
            return YES;
        }
    }
    return NO;
}

/// KHANDAQ (task 50): the msgV3 stamp of the last text to `chat` is at least `stamp`: a text sent next is stamped after it.
- (void)keepTextStamp:(UInt32)stamp forChat:(OCTChat *)chat
{
    NSString *key = chat.uniqueIdentifier ?: @"";

    @synchronized(self.lastTextStamps) {
        if (self.lastTextStamps[key].unsignedIntValue < stamp) {
            self.lastTextStamps[key] = @(stamp);
        }
    }
}

#pragma mark -  The caption of a file still to be offered

/// KHANDAQ (23.12.2026): part n of a text of ours stands in the chat at the moment its first was sent and n
/// milliseconds (sendMessagePartsToChat:, kOCTMessageDateGap). One stored before 25.12.2026 may stand at the moment it
/// was stored, when that came sooner: OCTRealmManager sorted a text of ours at the sooner of the two until then
/// (docs/LONG-TEXTS.md 4.5).
static const NSTimeInterval kOCTTextPartGap = 0.001;

/// KHANDAQ (23.12.2026): whether `idHex` is the tag of an album (DESIGN-media-albums.md 2.1: "KQA", version 1), the
/// id an album's caption goes with; the friend's device pairs that caption with its album by the tag alone.
static BOOL OCTIsAlbumTag(NSString *idHex)
{
    return idHex.length == TOX_MSGV3_MSGID_LENGTH * 2 && [idHex.uppercaseString hasPrefix:@"4B514101"];
}

/**
 * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the texts of ours right after `file`, a file of ours, in the
 * chat's order, that go right after its offer: its caption (isCaption, not an album's, which its tag pairs) and the parts
 * it goes on in (part n no later than n milliseconds after the first), as long as none of them has gone (message id -1,
 * not delivered). Empty for any other message.
 */
- (NSArray<OCTMessageAbstract *> *)captionRowsAfterFile:(OCTMessageAbstract *)file
{
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray new];
    if (file.isInvalidated || ! file.messageFile || file.senderUniqueIdentifier != nil) {
        return rows;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    // The bounds go as NSNumbers: NSPredicate keeps a %f as a float, whose steps are 128 s at today's times, and a
    // bound that far off makes the file itself, or nothing, the first row after the file.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil"
                              @" AND (sortTimestamp > %@ OR (sortTimestamp == %@ AND dateInterval > %@))",
                              file.chatUniqueIdentifier, @(file.sortTimestamp), @(file.sortTimestamp),
                              @(file.dateInterval)];
    RLMResults *after = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]
                         sortedResultsUsingDescriptors:[OCTMessageAbstract chatOrderSortDescriptorsAscending:YES]];

    NSTimeInterval first = 0;
    for (OCTMessageAbstract *row in after) {
        OCTMessageText *text = row.messageText;
        const BOOL waits = text != nil && ! text.isDelivered && text.messageId == -1 && ! OCTIsAlbumTag(text.msgv3HashHex);
        const NSTimeInterval part = first + rows.count * kOCTTextPartGap;
        const BOOL follows = waits && (rows.count == 0 ? row.isCaption : row.sortTimestamp <= part + kOCTTextPartGap / 10);
        if (! follows) {
            break;
        }
        if (rows.count == 0) {
            first = row.sortTimestamp;
        }
        [rows addObject:row];
    }
    return rows;
}

/**
 * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the unique ids of the texts of `chat` that wait for the offer
 * of their file, a file of ours still to be offered (captionRowsAfterFile:).
 */
- (NSSet<NSString *> *)captionsWaitingForTheirFilesInChat:(OCTChat *)chat
{
    NSMutableSet<NSString *> *ids = [NSMutableSet new];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    // The files still to be offered, as resendPendingOutgoingFilesToFriend: of the files submanager reads them.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil"
                              @" AND messageFile.fileType == %d AND messageFile.internalFileNumber == %d",
                              chat.uniqueIdentifier, OCTMessageFileTypeWaitingConfirmation, (int)kOCTToxFileNumberFailure];
    for (OCTMessageAbstract *file in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]) {
        for (OCTMessageAbstract *row in [self captionRowsAfterFile:file]) {
            [ids addObject:row.uniqueIdentifier];
        }
    }
    return ids;
}

- (void)sendCaptionOfOfferedFile:(OCTMessageAbstract *)file
{
    NSArray<OCTMessageAbstract *> *caption = [self captionRowsAfterFile:file];
    if (caption.count == 0) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager objectWithUniqueIdentifier:file.chatUniqueIdentifier class:[OCTChat class]];
    OCTFriend *friend = [chat.friends firstObject];
    if (! friend) {
        return;
    }

    // In the second they go in, a second apart, as the parts of a new text (sendMessagePartsToChat:).
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    const int64_t autoDeleteNow = [self.autoDeleteBook nowMs];
    [caption enumerateObjectsUsingBlock:^(OCTMessageAbstract *row, NSUInteger index, BOOL *stop) {
        if ([OCTAutoDeleteBook isMessage:row hiddenAtMs:autoDeleteNow]) {
            return;
        }
        OCTLogInfo(@"Sending the caption of an offered file to friend %@", friend);
        const UInt32 stamp = [self nextTextStampForChat:chat now:now + index * 0.001];
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): a whole caption that waits for the friend's keepalive holds the parts
        // after it; they go with it (sendTextsThatWaitedForFriend:).
        if ([self resendMessage:row toFriend:friend msgv3tssec:stamp] == OCTResendOutcomeHeld) {
            *stop = YES;
        }
    }];
}

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1, rule 3): `message`, a text of ours to `friend` that never left and that one
 * Tox message cannot carry, now that it goes to them in parts: it becomes the parts it goes as, each a row of its own, in
 * its order, and they go, the first with the stamp `msgv3tssec` and each next one a second later. Its time is kept: the
 * rows of the parts after the first stand right after it, kOCTCutPartGap apart, say a second apart after its own, and
 * keep its push and its period under the chat's timer. They are written before its text is cut to the first part, so
 * that no part is lost (TrifaToxService.split_waiting_texts_that_cannot_go_whole); a text written next is stamped after
 * the last. A message of the chat newer than the text stays its last, and so does one of ours that stands after it.
 */
- (void)cutWaitingText:(OCTMessageAbstract *)message toFriend:(OCTFriend *)friend msgv3tssec:(UInt32)msgv3tssec
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager objectWithUniqueIdentifier:message.chatUniqueIdentifier class:[OCTChat class]];
    NSArray<NSString *> *parts = [self toxPartsOfText:message.messageText.text];
    if (! chat || parts.count == 0) {
        return;
    }

    OCTMessageAbstract *lastBefore = chat.lastMessage;
    const NSTimeInterval lastActivityBefore = chat.lastActivityDateInterval;
    const UInt32 tssent = (UInt32)message.tssent;
    const BOOL ends = message.autoDeleteSource == OCTAutoDeleteSourceAuthor && message.autoDeletePeriod > 0;
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray arrayWithObject:message];
    for (NSUInteger i = 1; i < parts.count; i++) {
        OCTMessageAbstract *row = [realmManager addMessageWithText:parts[i]
                                                              type:message.messageText.type
                                                              chat:chat
                                                            sender:nil
                                                         messageId:-1
                                                      msgv3HashHex:OCTNewMsgv3HashHex()
                                                          sentPush:message.messageText.sentPush
                                                            tssent:tssent + (UInt32)i
                                                            tsrcvd:0
                                                  sentDateInterval:message.sortTimestamp + i * kOCTCutPartGap];
        const NSTimeInterval dateInterval = message.dateInterval + i * kOCTCutPartGap;
        [realmManager updateObject:row withBlock:^(OCTMessageAbstract *theRow) {
            theRow.dateInterval = dateInterval;
        }];
        if (ends) {
            [self.autoDeleteBook markOurs:row sentSeconds:(int64_t)tssent + (int64_t)i period:message.autoDeletePeriod];
        }
        [rows addObject:row];
    }
    NSString *firstPart = parts[0];
    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *theMessage) {
        theMessage.messageText.text = firstPart;
    }];
    OCTMessageAbstract *lastPart = rows.lastObject;
    // A message of the chat newer than the text. KHANDAQ (30.12.2026, docs/CHATLIST-LINE.md rule 8): or one of ours
    // that stands after the parts, as a file sent right after the text does, whose row is written before the text's
    // (docs/LONG-TEXTS.md 4.5): the adds of the parts left it the last (OCTRealmManager).
    const BOOL newerBefore = lastBefore != nil && ! lastBefore.isInvalidated
        && (lastBefore.dateInterval > lastPart.dateInterval
            || (lastBefore.senderUniqueIdentifier == nil && lastBefore.sortTimestamp > lastPart.sortTimestamp));
    OCTMessageAbstract *last = newerBefore ? lastBefore : lastPart;
    const NSTimeInterval lastActivity = MAX(lastActivityBefore, lastPart.dateInterval);
    [realmManager updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.lastMessage = last;
        theChat.lastActivityDateInterval = lastActivity;
    }];
    [self keepTextStamp:msgv3tssec + (UInt32)(parts.count - 1) forChat:chat];

    [rows enumerateObjectsUsingBlock:^(OCTMessageAbstract *row, NSUInteger i, BOOL *stop) {
        [self queueResendOfMessage:row toFriend:friend msgv3tssec:msgv3tssec + (UInt32)i inChunks:NO];
    }];
}

#pragma mark -  KHANDAQ (task 57) a text's preview in its chat

- (NSString *)putPushRowFromFriendWithPublicKey:(NSString *)friendPublicKey
                                            pid:(NSString *)pid
                                       eventKey:(NSString *)eventKey
                                           body:(NSString *)body
                                             ts:(int64_t)ts
                                 plaintextBytes:(NSUInteger)plaintextBytes
                                         cameMs:(int64_t)cameMs
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    if (realmManager == nil || friendPublicKey.length == 0) {
        return kOCTPushRowPutNobody;
    }
    // The key as the push carried it, in either case.
    NSPredicate *theirs = [NSPredicate predicateWithFormat:@"publicKey ==[c] %@", friendPublicKey];
    OCTFriend *friend = [[realmManager objectsWithClass:[OCTFriend class] predicate:theirs] firstObject];
    if (friend == nil || friend.isInvalidated) {
        return kOCTPushRowPutNobody;
    }
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];
    if (chat == nil || chat.isInvalidated) {
        return kOCTPushRowPutNobody;
    }
    NSString *hash = [OCTPushRows hashOfEventKey:eventKey];
    BOOL holds = NO;
    if (hash) {
        NSPredicate *holding = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageText.msgv3HashHex ==[c] %@",
                                chat.uniqueIdentifier, hash];
        holds = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:holding].count > 0;
    }
    OCTRealmPushRowMarks *marks = [[OCTRealmPushRowMarks alloc] initWithRealmManager:realmManager];
    NSString *outcome = [OCTPushRows putOutcomeWithPid:pid
                                               hashHex:hash
                                                  body:body
                                                    ts:ts
                                                cameMs:cameMs
                                             senderKey:friend.publicKey
                                         chatHoldsHash:holds
                                                 marks:marks];
    const int64_t timeMs = [OCTPushRows rowTimeMsOfTs:ts cameMs:cameMs];
    // A row past the end the chat's timer gives it does not go in (docs/AUTO-DELETE.md 6.4); no end of a text is taken.
    if ([outcome isEqualToString:kOCTPushRowPutRow]
        && [self.autoDeleteBook refusesTheirMessageInChat:chat anchorHex:nil timeMs:timeMs]) {
        outcome = kOCTPushRowPutEnded;
    }
    if (! [outcome isEqualToString:kOCTPushRowPutRow]) {
        [realmManager applyNgcValues:marks.written removingKeys:marks.forgotten.allObjects];
        OCTLogInfo(@"push row: %@", outcome);
        return outcome;
    }
    const NSInteger state = [OCTPushRows isCutBody:body plaintextBytes:plaintextBytes] ? OCTPushRowStateCut
                                                                                      : OCTPushRowStateWhole;
    OCTMessageAbstract *row = [realmManager addPushRowText:body
                                                      chat:chat
                                                    sender:friend
                                              msgv3HashHex:hash
                                                     state:state
                                                    timeMs:timeMs
                                                     marks:marks.written
                                             removingMarks:marks.forgotten.allObjects];
    // Its end by the chat's timer (the end that waits for its text is the text's).
    [self.autoDeleteBook judgeNewMessage:row inChat:chat];
    OCTLogInfo(@"push row: put in");
    return outcome;
}

- (void)sweepPushRows
{
    [self sweepPushRowsAtMs:OCTPushRowsNowMs()];
}

- (void)sweepPushRowsAtMs:(int64_t)nowMs
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    if (realmManager == nil) {
        return;
    }
    NSPredicate *waiting = [NSPredicate predicateWithFormat:@"messageText != nil AND messageText.pushRow > 0"];
    NSMutableArray<OCTMessageAbstract *> *gone = [NSMutableArray array];
    for (OCTMessageAbstract *row in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:waiting]) {
        if (row.isInvalidated || row.senderUniqueIdentifier.length == 0) {
            continue;
        }
        const int64_t rowTimeMs = (int64_t)llround(row.tssent * 1000.0);
        // The texts of its person in its chat written after it that came over Tox.
        NSPredicate *later = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == %@ AND messageText != nil "
                              @"AND messageText.pushRow == 0 AND tssent > %@",
                              row.chatUniqueIdentifier, row.senderUniqueIdentifier, @((double)rowTimeMs / 1000.0)];
        for (OCTMessageAbstract *text in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:later]) {
            // When it came over Tox: a text that took a row keeps when the row came here, and its key says when it came.
            int64_t arrivalMs = (int64_t)llround(text.dateInterval * 1000.0);
            NSString *hash = text.messageText.msgv3HashHex;
            if (hash.length > 0) {
                NSString *mark = [realmManager ngcValueForKey:[kOCTPushRowMarkKeyPrefix
                                                               stringByAppendingString:[OCTPushRows keyOfHash:hash]]];
                arrivalMs = MAX(arrivalMs, (int64_t)mark.longLongValue);
            }
            if ([OCTPushRows isOrphanRowTimeMs:rowTimeMs
                                    textTimeMs:(int64_t)llround(text.tssent * 1000.0)
                                 textArrivalMs:arrivalMs
                                         nowMs:nowMs]) {
                [gone addObject:row];
                break;
            }
        }
    }
    if (gone.count > 0) {
        OCTLogInfo(@"push row: %lu whose text will not come", (unsigned long)gone.count);
        [self removeMessages:gone];
    }
    // The keys taken kOCTPushRowMarkMs ago are forgotten.
    NSDictionary<NSString *, NSString *> *marks = [realmManager ngcValuesWithKeyPrefix:kOCTPushRowMarkKeyPrefix];
    NSMutableArray<NSString *> *old = [NSMutableArray array];
    [marks enumerateKeysAndObjectsUsingBlock:^(NSString *key, NSString *value, BOOL *stop) {
        if (! [OCTPushRows keepsMarkTakenAtMs:value.longLongValue nowMs:nowMs]) {
            [old addObject:key];
        }
    }];
    if (old.count > 0) {
        [realmManager applyNgcValues:@{} removingKeys:old];
    }
}

/// A sweep once a row that waits may go: kOCTPushRowOrphanMs after a text, on the main thread, where the realm is.
- (void)planPushRowSweep
{
    __weak OCTSubmanagerChatsImpl *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)((kOCTPushRowOrphanMs + 1000) * (int64_t)NSEC_PER_MSEC)),
                   dispatch_get_main_queue(), ^{
        [weakSelf sweepPushRows];
    });
}

#pragma mark -  OCTToxDelegate

/*
 * send mesgV3 high level ACK message.
 */
- (void)tox:(OCTTox *)tox sendFriendHighlevelACK:(NSString *)message
                                    friendNumber:(OCTToxFriendNumber)friendNumber
                                    msgv3HashHex:(NSString *)msgv3HashHex
                                   sendTimestamp:(uint32_t)sendTimestamp
{
    // KHANDAQ (msgV3 receipt shown as "_"): without a whole hash OCTTox sends the receipt as a bare
    // "_" that names no message, and a peer that does not read receipts (the desktop) shows it as a
    // message. Never send one, as Android's send_msgv3_high_level_ack does not.
    if (msgv3HashHex.length < (TOX_MSGV3_MSGID_LENGTH * 2)) {
        return;
    }

    OCTSendMessageOperation *operation = [[OCTSendMessageOperation alloc] initWithTox:[self.dataSource managerGetTox]
                                                                         friendNumber:friendNumber
                                                                          messageType:OCTToxMessageTypeHighlevelack
                                                                              message:message
                                                                         msgv3HashHex:msgv3HashHex
                                                                           msgv3tssec:sendTimestamp
                                                                         successBlock:nil
                                                                         failureBlock:nil];
    [self.sendMessageQueue addOperation:operation];
}

/*
 * Process incoming text message from friend.
 */
- (void)tox:(OCTTox *)tox friendMessage:(NSString *)message
                                   type:(OCTToxMessageType)type
                           friendNumber:(OCTToxFriendNumber)friendNumber
                           msgv3HashHex:(NSString *)msgv3HashHex
                           sendTimestamp:(uint32_t)sendTimestamp
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    id<OCTSubmanagerFriends> friendsSubmanager = [self.dataSource managerGetFriends];
    OCTFriend *friend = [friendsSubmanager ensureFriendForFriendNumber:friendNumber];

    if (! friend) {
        OCTLogWarn(@"friendMessage ignoring message from unresolved friendNumber %d", friendNumber);
        return;
    }

    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    if (msgv3HashHex != nil)
    {
        // KHANDAQ (dup fix): dedup by hash across BOTH directions — a copy matching one of OUR OWN
        // outgoing hashes (echo/relay) must be ignored too (Android-parity, HelperGeneric).
        // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push is no copy: the
        // text takes it below.
        NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageText.msgv3HashHex == %@ AND messageText.pushRow == 0",
                                  chat.uniqueIdentifier, msgv3HashHex];
        RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
        OCTMessageAbstract *message_found = [results firstObject];

        if (message_found) {
            OCTLogInfo(@"friendMessage ignoring double message i %@", chat.uniqueIdentifier);
            OCTLogInfo(@"friendMessage ignoring double message f %@", friend);
            return;
        }
    }

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.4): one that came after its end is acknowledged (OCTTox did) and never kept;
    // the notification its push preview showed goes (the audit of MSG-34, 2j).
    if ([self.autoDeleteBook refusesTheirMessageInChat:chat anchorHex:msgv3HashHex timeMs:(int64_t)sendTimestamp * 1000]) {
        [OCTAutoDeleteBook postRefusedEvent:msgv3HashHex.length == 64 ? [@"t:" stringByAppendingString:msgv3HashHex.uppercaseString] : nil
                                     center:[self.dataSource managerGetNotificationCenter]];
        // KHANDAQ (task 57): and the row its push put in goes with it.
        if (msgv3HashHex.length > 0) {
            NSPredicate *itsRow = [NSPredicate predicateWithFormat:
                                   @"chatUniqueIdentifier == %@ AND messageText.pushRow > 0 AND messageText.msgv3HashHex ==[c] %@",
                                   chat.uniqueIdentifier, msgv3HashHex];
            NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray array];
            for (OCTMessageAbstract *row in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:itsRow]) {
                [rows addObject:row];
            }
            if (rows.count > 0) {
                [self removeMessages:rows];
            }
        }
        return;
    }

    // KHANDAQ (MSG-47, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3, version 11): where it stands, by how long the link to the
    // person had stood as it came (the keepalive of Tox keeps when it came up) and, for a text that would come late
    // otherwise, where the message it quotes stands. A stand-in for Tox without a keepalive (a test) gives a link of
    // 0 ms, one without our key a quote of ours found by its words and time alone.
    OCTTox *managerTox = [self.dataSource managerGetTox];
    OCTFriendKeepalive *keepalive = [managerTox respondsToSelector:@selector(keepalive)] ? managerTox.keepalive : nil;
    const int64_t linkStoodMs = [keepalive linkedMsOfFriendNumber:(uint32_t)friendNumber atMs:[OCTFriendKeepalive nowMs]];
    NSString *personPublicKey = friend.publicKey;
    NSTimeInterval (^quotedPlace)(void) = ^NSTimeInterval {
        NSString *ownPublicKey = [managerTox respondsToSelector:@selector(publicKey)] ? managerTox.publicKey : nil;
        return [realmManager placeOfMessageQuotedByText:message
                                                 inChat:chat
                                        personPublicKey:personPublicKey
                                           ownPublicKey:ownPublicKey];
    };
    // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the row its push put in, found by its
    // hash, else by its words, the oldest first, is taken in place: one row, unread once, no second alert.
    NSString *shown = [OCTPushPreview previewTextFromMessageText:message];
    NSPredicate *waiting = [NSPredicate predicateWithFormat:
                            @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == %@ AND messageText != nil AND messageText.pushRow > 0",
                            chat.uniqueIdentifier, friend.uniqueIdentifier];
    NSMutableArray<OCTPushRowCandidate *> *candidates = [NSMutableArray array];
    NSMutableDictionary<NSString *, OCTMessageAbstract *> *rowOfId = [NSMutableDictionary dictionary];
    for (OCTMessageAbstract *row in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:waiting]) {
        if (row.isInvalidated || row.messageText == nil || row.uniqueIdentifier.length == 0) {
            continue;
        }
        [candidates addObject:[[OCTPushRowCandidate alloc] initWithIdentifier:row.uniqueIdentifier
                                                                          text:row.messageText.text ?: @""
                                                                       hashHex:row.messageText.msgv3HashHex
                                                                           cut:row.messageText.pushRow == OCTPushRowStateCut
                                                                        timeMs:(int64_t)llround(row.tssent * 1000.0)
                                                                     arrivalMs:(int64_t)llround(row.dateInterval * 1000.0)]];
        rowOfId[row.uniqueIdentifier] = row;
    }
    OCTPushRowTake *take = candidates.count > 0
        ? [OCTPushRows takeByTextWithHash:msgv3HashHex text:message shown:shown among:candidates] : nil;
    OCTMessageAbstract *stored = take ? rowOfId[take.row.identifier] : nil;
    if (stored == nil) {
        take = nil;
    }
    // KHANDAQ (task 57): the keys it takes, so that a preview of it that comes later puts nothing, go in with it, in
    // the write that stores it (task 48: a text of a person is one write).
    NSMutableDictionary<NSString *, NSString *> *marks = [NSMutableDictionary dictionary];
    NSString *at = [NSString stringWithFormat:@"%lld", (long long)OCTPushRowsNowMs()];
    for (NSString *key in [OCTPushRows keysOfTextWithHash:msgv3HashHex text:message shown:shown senderKey:friend.publicKey]) {
        marks[[kOCTPushRowMarkKeyPrefix stringByAppendingString:key]] = at;
    }
    if (stored != nil) {
        [realmManager takePushRow:stored
                           inChat:chat
                         withText:message
                             type:type
                           sender:friend
                     msgv3HashHex:msgv3HashHex
                           tssent:sendTimestamp
                      linkStoodMs:linkStoodMs
                      quotedPlace:quotedPlace
                            marks:marks];
        OCTLogInfo(@"push row: taken by its %@", take.how);
    }
    else {
        stored = [realmManager addPersonText:message
                                        type:type
                                        chat:chat
                                      sender:friend
                                msgv3HashHex:msgv3HashHex
                                      tssent:sendTimestamp
                                 linkStoodMs:linkStoodMs
                                 quotedPlace:quotedPlace
                                       marks:marks];
    }
    // KHANDAQ (task 31): its end, the one that came before it or the timer this device holds (6.3, 6.6). A row taken
    // keeps the end its author sent for it while it waited.
    if (take == nil || stored.autoDeleteSource != OCTAutoDeleteSourceAuthor) {
        [self.autoDeleteBook judgeNewMessage:stored inChat:chat];
    }
    if (stored != nil && take != nil) {
        [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTPushRowTakenNotification
                                                                      object:nil
                                                                    userInfo:@{
            kOCTPushRowTakenChatKey : chat.uniqueIdentifier ?: @"",
            kOCTPushRowTakenSenderKey : friend.uniqueIdentifier ?: @"",
        }];
    }
    // The rows that still wait may go once this text stood for kOCTPushRowOrphanMs.
    if (candidates.count > (take != nil ? 1 : 0)) {
        [self planPushRowSweep];
    }
}

// KHANDAQ (#179): the friend retracted one of their own messages (KQ delete packet, id 187).
- (void)tox:(OCTTox *)tox friendMessageDeleteWithMsgv3Hash:(NSString *)msgv3HashHex
                                              friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    if (! friend || msgv3HashHex.length != 64) {
        return;
    }
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): its key counts as taken, whether its row
    // is here or not: a delete that came before the push of its text leaves that push nothing to put (D9).
    [realmManager setNgcValue:[NSString stringWithFormat:@"%lld", (long long)OCTPushRowsNowMs()]
                       forKey:[kOCTPushRowMarkKeyPrefix stringByAppendingString:[OCTPushRows keyOfHash:msgv3HashHex]]];

    // anti-spoofing: only a message this friend SENT us can be retracted by them
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageText.msgv3HashHex == %@ AND senderUniqueIdentifier == %@",
                              chat.uniqueIdentifier, msgv3HashHex, friend.uniqueIdentifier];
    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    OCTMessageAbstract *found = [results firstObject];
    if (! found) {
        return;
    }

    OCTLogInfo(@"friendMessageDelete: removing retracted message %@", msgv3HashHex);
    [self removeMessages:@[found]];
}

// KHANDAQ (#193): the friend retracted one of their own 1:1 FILE/media/voice messages (packet 187,
// anchor_type 2). Anchored by the symmetric tox file_id; anti-spoofed to a file this friend SENT us.
- (void)tox:(OCTTox *)tox friendMessageDeleteWithFileIdHex:(NSString *)fileIdHex
                                             friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    if (! friend || fileIdHex.length != 64) {
        return;
    }
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageFile.fileIdHex ==[c] %@ AND senderUniqueIdentifier == %@",
                              chat.uniqueIdentifier, fileIdHex, friend.uniqueIdentifier];
    OCTMessageAbstract *found = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate] firstObject];
    if (! found) {
        return;
    }

    OCTLogInfo(@"friendMessageDelete: removing retracted file message %@", fileIdHex);
    [self removeMessages:@[found]];
}

- (NSDate *)seenDateOfMessage:(OCTMessageAbstract *)message
{
    if (message.isInvalidated || message.senderUniqueIdentifier != nil || message.chatUniqueIdentifier.length == 0) {
        return nil;
    }
    return KQSeenMoment(message.chatUniqueIdentifier, [message outgoingSentDateInterval]);
}

- (NSDate *)deliveredDateOfMessage:(OCTMessageAbstract *)message
{
    if (message.isInvalidated || message.senderUniqueIdentifier != nil || message.uniqueIdentifier.length == 0) {
        return nil;
    }
    NSDictionary *moments = [OCTProfileDefaults dictionaryForKey:kKQDeliveredMomentsKey][message.chatUniqueIdentifier];
    NSNumber *at = [moments isKindOfClass:[NSDictionary class]] ? moments[message.uniqueIdentifier] : nil;
    return [at isKindOfClass:[NSNumber class]] ? [NSDate dateWithTimeIntervalSince1970:at.doubleValue] : nil;
}

// KHANDAQ (#179): retract an OWN 1:1 text message on the peer too, then delete it locally.
// The retraction is NOT fire-and-forget anymore: if the peer's tox link is down (the common
// real-phone case — testers saw "deleted locally, peer keeps it"), the delete is stashed per
// friend and re-sent when the friend reconnects — mirroring Android's HelperMessageDelete queue.
static NSString *const kKQPendingDeletesKey = @"KQPendingFriendDeletes";

- (NSData *)kqDeletePacketWithHashHex:(NSString *)hashHex
{
    if (hashHex.length != 64) {
        return nil;
    }
    NSMutableData *pkt = [NSMutableData dataWithCapacity:40];
    const uint8_t header[4] = { 187, 'K', 'Q', 1 };
    [pkt appendBytes:header length:4];
    for (int i = 0; i < 64; i += 2) {
        unsigned int b = 0;
        [[NSScanner scannerWithString:[hashHex substringWithRange:NSMakeRange(i, 2)]] scanHexInt:&b];
        uint8_t byte = (uint8_t)b;
        [pkt appendBytes:&byte length:1];
    }
    uint32_t ts = (uint32_t)[[NSDate date] timeIntervalSince1970];
    const uint8_t tsbe[4] = {
        (uint8_t)((ts >> 24) & 0xFF), (uint8_t)((ts >> 16) & 0xFF),
        (uint8_t)((ts >> 8) & 0xFF), (uint8_t)(ts & 0xFF)
    };
    [pkt appendBytes:tsbe length:4];
    return pkt;
}

// KHANDAQ (#193): file/media/voice delete — 41 bytes: [0]=187 [1..2]='K','Q' [3]=ver(1)
// [4]=anchor_type(2=tox file_id) [5..36]=file_id 32B [37..40]=ts u32 BE. Text delete stays 40
// bytes (implicit anchor_type 1, hash at [4..35]) so it's byte-compatible with older clients.
- (NSData *)kqDeletePacketWithFileIdHex:(NSString *)fileIdHex
{
    if (fileIdHex.length != 64) {
        return nil;
    }
    NSMutableData *pkt = [NSMutableData dataWithCapacity:41];
    const uint8_t header[5] = { 187, 'K', 'Q', 1, 2 };
    [pkt appendBytes:header length:5];
    for (int i = 0; i < 64; i += 2) {
        unsigned int b = 0;
        [[NSScanner scannerWithString:[fileIdHex substringWithRange:NSMakeRange(i, 2)]] scanHexInt:&b];
        uint8_t byte = (uint8_t)b;
        [pkt appendBytes:&byte length:1];
    }
    uint32_t ts = (uint32_t)[[NSDate date] timeIntervalSince1970];
    const uint8_t tsbe[4] = {
        (uint8_t)((ts >> 24) & 0xFF), (uint8_t)((ts >> 16) & 0xFF),
        (uint8_t)((ts >> 8) & 0xFF), (uint8_t)(ts & 0xFF)
    };
    [pkt appendBytes:tsbe length:4];
    return pkt;
}

// KHANDAQ (#193): `hashHex` is a plain 64-char msgV3 hash (text) OR "F:"+fileIdHex (file/media).
- (void)stashPendingDeleteForFriendPK:(NSString *)publicKey hashHex:(NSString *)hashHex
{
    const BOOL isFileEntry = [hashHex hasPrefix:@"F:"];
    const NSUInteger anchorLen = isFileEntry ? (hashHex.length - 2) : hashHex.length;
    if (publicKey.length == 0 || anchorLen != 64) {
        return;
    }
    NSMutableDictionary *all = [[OCTProfileDefaults dictionaryForKey:kKQPendingDeletesKey] mutableCopy] ?: [NSMutableDictionary new];
    NSMutableArray *list = [all[publicKey] mutableCopy] ?: [NSMutableArray new];
    if (! [list containsObject:hashHex]) {
        if (list.count > 100) {
            [list removeAllObjects]; // cap like Android
        }
        [list addObject:hashHex];
    }
    all[publicKey] = list;
    [OCTProfileDefaults setObject:all forKey:kKQPendingDeletesKey];
    OCTLogInfo(@"deleteMessageForBoth: stashed pending delete for %@ (%lu queued)",
               publicKey, (unsigned long)list.count);
}

- (void)flushPendingDeletesForFriend:(OCTFriend *)friend
{
    if (friend.publicKey.length == 0) {
        return;
    }
    NSMutableDictionary *all = [[OCTProfileDefaults dictionaryForKey:kKQPendingDeletesKey] mutableCopy];
    NSArray *list = all[friend.publicKey];
    if (list.count == 0) {
        return;
    }
    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxFriendNumber friendNumber = [tox friendNumberWithPublicKey:friend.publicKey error:nil];
    if (friendNumber == kOCTToxFriendNumberFailure) {
        return;
    }
    NSMutableArray *remaining = [NSMutableArray new];
    for (NSString *hashHex in list) {
        NSData *pkt = [hashHex hasPrefix:@"F:"]
            ? [self kqDeletePacketWithFileIdHex:[hashHex substringFromIndex:2]]
            : [self kqDeletePacketWithHashHex:hashHex]; // fresh ts, like Android's flush
        if (pkt == nil) {
            continue;
        }
        if (! [tox sendLosslessPacketWithFriendNumber:friendNumber bytes:pkt error:nil]) {
            [remaining addObject:hashHex];
        }
    }
    OCTLogInfo(@"deleteMessageForBoth: flushed %lu pending deletes to %@ (%lu remain)",
               (unsigned long)(list.count - remaining.count), friend.publicKey,
               (unsigned long)remaining.count);
    if (remaining.count == 0) {
        [all removeObjectForKey:friend.publicKey];
    }
    else {
        all[friend.publicKey] = remaining;
    }
    [OCTProfileDefaults setObject:all forKey:kKQPendingDeletesKey];
}

// KHANDAQ (#192): Telegram-style message reactions ("KQ" lossless packet id 188, wire-compatible
// with Android's HelperMessageReaction). ONE reaction per actor per message; an add replaces the
// actor's previous emoji, a remove clears it (the remove packet's emoji is the "*" placeholder).
// Storage: OCTMessageAbstract.reactionsJSON = [{"e":"<emoji>","p":["-OWN-","<PUBKEY>",...]},...];
// own reactions use the "-OWN-" marker. Offline delivery: reactionsPending + reconnect flush
// rebuilt from the CURRENT own state, so repeated toggles collapse (like message edits).
static NSString *const kKQOwnReactionMarker = @"-OWN-";

static NSString *kqReactionsActorEmoji(NSString *reactionsJSON, NSString *actor)
{
    if (reactionsJSON.length == 0) {
        return nil;
    }
    NSArray *arr = [NSJSONSerialization JSONObjectWithData:[reactionsJSON dataUsingEncoding:NSUTF8StringEncoding]
                                                   options:0 error:nil];
    if (! [arr isKindOfClass:[NSArray class]]) {
        return nil;
    }
    for (NSDictionary *entry in arr) {
        if ([entry[@"p"] isKindOfClass:[NSArray class]] && [entry[@"p"] containsObject:actor]) {
            return entry[@"e"];
        }
    }
    return nil;
}

static NSString *kqReactionsApplyActor(NSString *reactionsJSON, NSString *actor, NSString *emoji, BOOL add)
{
    NSArray *arr = nil;
    if (reactionsJSON.length > 0) {
        arr = [NSJSONSerialization JSONObjectWithData:[reactionsJSON dataUsingEncoding:NSUTF8StringEncoding]
                                              options:0 error:nil];
    }
    if (! [arr isKindOfClass:[NSArray class]]) {
        arr = @[];
    }
    NSMutableArray *out = [NSMutableArray new];
    NSMutableDictionary *target = nil;
    for (NSDictionary *entry in arr) {
        if (! [entry isKindOfClass:[NSDictionary class]] || ! [entry[@"p"] isKindOfClass:[NSArray class]]) {
            continue;
        }
        NSMutableArray *kept = [NSMutableArray new];
        for (NSString *a in entry[@"p"]) {
            if (! [actor isEqualToString:a]) {
                [kept addObject:a];
            }
        }
        if (kept.count > 0) {
            NSMutableDictionary *ne = [@{ @"e" : entry[@"e"] ?: @"", @"p" : kept } mutableCopy];
            [out addObject:ne];
            if (add && [emoji isEqualToString:entry[@"e"]]) {
                target = ne;
            }
        }
    }
    if (add) {
        if (target == nil) {
            if (out.count >= 12) { // cap distinct emoji like Android
                goto serialize;
            }
            target = [@{ @"e" : emoji, @"p" : [NSMutableArray new] } mutableCopy];
            [out addObject:target];
        }
        NSMutableArray *actors = target[@"p"];
        if (actors.count < 128) {
            [actors addObject:actor];
        }
    }
serialize:
    if (out.count == 0) {
        return nil;
    }
    NSData *data = [NSJSONSerialization dataWithJSONObject:out options:0 error:nil];
    return data ? [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding] : nil;
}

- (NSData *)kqReactionPacketWithHashHex:(NSString *)hashHex emoji:(NSString *)emoji add:(BOOL)add
{
    NSData *em = [emoji dataUsingEncoding:NSUTF8StringEncoding];
    if (hashHex.length != 64 || em.length < 1 || em.length > 16) {
        return nil;
    }
    NSMutableData *pkt = [NSMutableData dataWithCapacity:43 + em.length];
    const uint8_t header[5] = { 188, 'K', 'Q', 1, 1 }; // ver 1, anchor_type 1 = msgv3 hash
    [pkt appendBytes:header length:5];
    for (int i = 0; i < 64; i += 2) {
        unsigned int b = 0;
        [[NSScanner scannerWithString:[hashHex substringWithRange:NSMakeRange(i, 2)]] scanHexInt:&b];
        uint8_t byte = (uint8_t)b;
        [pkt appendBytes:&byte length:1];
    }
    uint32_t ts = (uint32_t)[[NSDate date] timeIntervalSince1970];
    const uint8_t tail[4] = {
        (uint8_t)((ts >> 24) & 0xFF), (uint8_t)((ts >> 16) & 0xFF),
        (uint8_t)((ts >> 8) & 0xFF), (uint8_t)(ts & 0xFF)
    };
    [pkt appendBytes:tail length:4];
    const uint8_t action = add ? 1 : 0;
    [pkt appendBytes:&action length:1];
    const uint8_t emLen = (uint8_t)em.length;
    [pkt appendBytes:&emLen length:1];
    [pkt appendData:em];
    return pkt;
}

// KHANDAQ (#192): file/media/voice reaction packet — identical to the hash variant except
// anchor_type is 2 and bytes[5..36] carry the 32-byte symmetric tox file_id.
- (NSData *)kqReactionPacketWithFileIdHex:(NSString *)fileIdHex emoji:(NSString *)emoji add:(BOOL)add
{
    NSData *em = [emoji dataUsingEncoding:NSUTF8StringEncoding];
    if (fileIdHex.length != 64 || em.length < 1 || em.length > 16) {
        return nil;
    }
    NSMutableData *pkt = [NSMutableData dataWithCapacity:43 + em.length];
    const uint8_t header[5] = { 188, 'K', 'Q', 1, 2 }; // ver 1, anchor_type 2 = tox file_id
    [pkt appendBytes:header length:5];
    for (int i = 0; i < 64; i += 2) {
        unsigned int b = 0;
        [[NSScanner scannerWithString:[fileIdHex substringWithRange:NSMakeRange(i, 2)]] scanHexInt:&b];
        uint8_t byte = (uint8_t)b;
        [pkt appendBytes:&byte length:1];
    }
    uint32_t ts = (uint32_t)[[NSDate date] timeIntervalSince1970];
    const uint8_t tail[4] = {
        (uint8_t)((ts >> 24) & 0xFF), (uint8_t)((ts >> 16) & 0xFF),
        (uint8_t)((ts >> 8) & 0xFF), (uint8_t)(ts & 0xFF)
    };
    [pkt appendBytes:tail length:4];
    const uint8_t action = add ? 1 : 0;
    [pkt appendBytes:&action length:1];
    const uint8_t emLen = (uint8_t)em.length;
    [pkt appendBytes:&emLen length:1];
    [pkt appendData:em];
    return pkt;
}

- (void)toggleReactionOnMessage:(OCTMessageAbstract *)message emoji:(NSString *)emoji
{
    if (! message || emoji.length == 0
        || [emoji lengthOfBytesUsingEncoding:NSUTF8StringEncoding] > 16) {
        return;
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *cur = kqReactionsActorEmoji(message.reactionsJSON, kKQOwnReactionMarker);
    BOOL add = ! [emoji isEqualToString:cur];
    NSString *newJson = kqReactionsApplyActor(message.reactionsJSON, kKQOwnReactionMarker, emoji, add);

    OCTChat *chat = [realmManager objectWithUniqueIdentifier:message.chatUniqueIdentifier
                                                       class:[OCTChat class]];
    OCTFriend *friend = [chat.friends firstObject];
    // Anchor: text messages use the msgV3 hash; files/media/voice use the symmetric tox file_id.
    NSString *anchorHex = message.messageFile ? message.messageFile.fileIdHex : message.messageText.msgv3HashHex;
    BOOL deliverable = (friend != nil) && (anchorHex.length == 64);

    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *msg) {
        msg.reactionsJSON = newJson;
        msg.reactionsPending = deliverable;
    }];

    if (deliverable) {
        [self deliverReactionForMessage:message friend:friend];
    }

    // KHANDAQ (0.2.64): a reaction to the friend's own message while they are away wakes them once, saying
    // what it is (docs/PUSH_PREVIEWS.md). Taking a reaction back never wakes anybody.
    if (deliverable && add && ! [message isOutgoing] && ! friend.isConnected) {
        NSMutableDictionary<NSString *, id> *fields = [self pushPreviewFieldsWithKind:kOCTPushPreviewKindReaction];
        fields[@"e"] = emoji;
        if (message.messageFile != nil) {
            fields[@"rk"] = [OCTPushPreview kindForFileName:message.messageFile.fileName];
        }
        else {
            fields[@"rk"] = kOCTPushPreviewKindText;
            NSString *previewText = [OCTPushPreview previewTextFromMessageText:message.messageText.text];
            if (previewText.length > 0) {
                fields[@"b"] = previewText;
            }
        }
        fields[@"h"] = [NSString stringWithFormat:@"r:%@:%@", anchorHex.uppercaseString, emoji];
        [self sendPreviewWakeToFriend:friend fields:fields];
    }
}

- (void)deliverReactionForMessage:(OCTMessageAbstract *)message friend:(OCTFriend *)friend
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *own = kqReactionsActorEmoji(message.reactionsJSON, kKQOwnReactionMarker);
    NSData *pkt = message.messageFile
        ? [self kqReactionPacketWithFileIdHex:message.messageFile.fileIdHex
                                        emoji:(own ?: @"*")
                                          add:(own != nil)]
        : [self kqReactionPacketWithHashHex:message.messageText.msgv3HashHex
                                      emoji:(own ?: @"*")
                                        add:(own != nil)];
    if (pkt == nil) {
        [realmManager updateObject:message withBlock:^(OCTMessageAbstract *msg) {
            msg.reactionsPending = NO;
        }];
        return;
    }
    OCTToxFriendNumber friendNumber = [[self.dataSource managerGetTox]
                                       friendNumberWithPublicKey:friend.publicKey error:nil];
    if (friendNumber == kOCTToxFriendNumberFailure) {
        return; // stays pending for the reconnect flush
    }
    if ([[self.dataSource managerGetTox] sendLosslessPacketWithFriendNumber:friendNumber
                                                                      bytes:pkt
                                                                      error:nil]) {
        [realmManager updateObject:message withBlock:^(OCTMessageAbstract *msg) {
            msg.reactionsPending = NO;
        }];
    }
}

- (void)flushPendingReactionsForFriend:(OCTFriend *)friend
{
    if (friend.publicKey.length == 0) {
        return;
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND reactionsPending == YES",
                              chat.uniqueIdentifier];
    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    // snapshot: delivery mutates reactionsPending which live-updates the RLMResults
    NSMutableArray *pending = [NSMutableArray new];
    for (OCTMessageAbstract *msg in results) {
        [pending addObject:msg];
    }
    for (OCTMessageAbstract *msg in pending) {
        NSString *anchorHex = msg.messageFile ? msg.messageFile.fileIdHex : msg.messageText.msgv3HashHex;
        if (anchorHex.length == 64) {
            [self deliverReactionForMessage:msg friend:friend];
        }
    }
}

// KHANDAQ (#192): the friend added/removed a reaction on a message in our shared 1:1 chat.
- (void)tox:(OCTTox *)tox friendMessageReactionWithMsgv3Hash:(NSString *)msgv3HashHex
                                                       emoji:(NSString *)emoji
                                                         add:(BOOL)add
                                                friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    if (! friend || msgv3HashHex.length != 64) {
        return;
    }
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    // the friend may react to messages of EITHER direction in our shared chat — no sender filter
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageText.msgv3HashHex == %@",
                              chat.uniqueIdentifier, msgv3HashHex];
    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    OCTMessageAbstract *found = [results firstObject];
    if (! found) {
        return; // reactions never create state for unknown originals
    }

    NSString *actor = [publicKey uppercaseString];
    // KHANDAQ (0.2.64): the same reaction coming again (a resend after a reconnect) is not news.
    BOOL isNewReaction = add && ! [emoji isEqualToString:kqReactionsActorEmoji(found.reactionsJSON, actor)];
    NSString *newJson = kqReactionsApplyActor(found.reactionsJSON, actor, emoji, add);
    [realmManager updateObject:found withBlock:^(OCTMessageAbstract *msg) {
        msg.reactionsJSON = newJson;
    }];
    // KHANDAQ (task 19 B): the mark of the chat list (docs/DESIGN-chatlist-badges.md §2.1): their new reaction to ours
    // makes one, one taken back takes it; the same again (a resend) changes nothing.
    if (isNewReaction || ! add) {
        BOOL counts = [OCTChatBadgeRules reactionCountsOnOurs:[found isOutgoing]
                                                       fromUs:NO
                                                      blocked:[OCTChatBadgeRules isBlockedKey:actor]];
        [realmManager setChatBadgeReactionOnMessage:found actor:actor emoji:(isNewReaction && counts) ? emoji : nil];
    }

    if (isNewReaction && [found isOutgoing]) {
        [self postReactionOnOwnMessage:found
                                 emoji:emoji
                           reactorName:nil
                              eventKey:[NSString stringWithFormat:@"r:%@:%@", msgv3HashHex.uppercaseString, emoji]];
    }
}

// KHANDAQ (#192): the friend added/removed a reaction on a FILE/media/voice message in our 1:1 chat.
// Anchored by the symmetric tox file_id (uppercase hex), matched case-insensitively against fileIdHex.
- (void)tox:(OCTTox *)tox friendFileReactionWithFileIdHex:(NSString *)fileIdHex
                                                    emoji:(NSString *)emoji
                                                      add:(BOOL)add
                                             friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    if (! friend || fileIdHex.length != 64) {
        return;
    }
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageFile.fileIdHex ==[c] %@",
                              chat.uniqueIdentifier, fileIdHex];
    OCTMessageAbstract *found = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate] firstObject];
    if (! found) {
        return; // reactions never create state for unknown originals
    }

    NSString *actor = [publicKey uppercaseString];
    // KHANDAQ (0.2.64): the same reaction coming again (a resend after a reconnect) is not news.
    BOOL isNewReaction = add && ! [emoji isEqualToString:kqReactionsActorEmoji(found.reactionsJSON, actor)];
    NSString *newJson = kqReactionsApplyActor(found.reactionsJSON, actor, emoji, add);
    [realmManager updateObject:found withBlock:^(OCTMessageAbstract *msg) {
        msg.reactionsJSON = newJson;
    }];
    // KHANDAQ (task 19 B): the mark of the chat list (docs/DESIGN-chatlist-badges.md §2.1): their new reaction to ours
    // makes one, one taken back takes it; the same again (a resend) changes nothing.
    if (isNewReaction || ! add) {
        BOOL counts = [OCTChatBadgeRules reactionCountsOnOurs:[found isOutgoing]
                                                       fromUs:NO
                                                      blocked:[OCTChatBadgeRules isBlockedKey:actor]];
        [realmManager setChatBadgeReactionOnMessage:found actor:actor emoji:(isNewReaction && counts) ? emoji : nil];
    }

    if (isNewReaction && [found isOutgoing]) {
        [self postReactionOnOwnMessage:found
                                 emoji:emoji
                           reactorName:nil
                              eventKey:[NSString stringWithFormat:@"r:%@:%@", fileIdHex.uppercaseString, emoji]];
    }
}

- (void)deleteMessageForBoth:(OCTMessageAbstract *)message
{
    do {
        // own outgoing only; text anchors on the msgV3 hash, files/media/voice on the tox file_id.
        if (! message || message.senderUniqueIdentifier != nil) {
            break;
        }
        const BOOL isFile = (message.messageFile != nil);
        NSString *anchorHex = isFile ? message.messageFile.fileIdHex : message.messageText.msgv3HashHex;
        if (anchorHex.length != 64) {
            break;
        }

        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        OCTChat *chat = [realmManager objectWithUniqueIdentifier:message.chatUniqueIdentifier
                                                           class:[OCTChat class]];
        OCTFriend *friend = [chat.friends firstObject];
        if (! friend) {
            break;
        }

        NSData *pkt = isFile ? [self kqDeletePacketWithFileIdHex:anchorHex]
                             : [self kqDeletePacketWithHashHex:anchorHex];

        BOOL sent = NO;
        OCTToxFriendNumber friendNumber = [[self.dataSource managerGetTox]
                                           friendNumberWithPublicKey:friend.publicKey error:nil];
        if (pkt != nil && friendNumber != kOCTToxFriendNumberFailure) {
            sent = [[self.dataSource managerGetTox] sendLosslessPacketWithFriendNumber:friendNumber
                                                                                 bytes:pkt
                                                                                 error:nil];
        }
        if (! sent) {
            // peer offline / link down — queue the retraction, re-sent on reconnect. File entries
            // are tagged with an "F:" prefix so the flush rebuilds the right packet.
            [self stashPendingDeleteForFriendPK:friend.publicKey
                                        hashHex:(isFile ? [@"F:" stringByAppendingString:anchorHex] : anchorHex)];
        }
    }
    while (0);

    // local deletion always happens — even when the retraction could not be delivered yet
    [self removeMessages:@[message]];
}

#pragma mark - KHANDAQ (#208) message edit ("KQ" lossless packet id 186, byte-parity with Android)

// KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1 and 6.2): an edit of up to 1300 bytes is one packet of version 1, the 40-byte
// header {186,'K','Q',1} + msgv3 hash 32B + edit-ts u32 BE + the new text, UTF-8; a longer one the packets of version 2,
// its slices of 1331 bytes after a header of 42 (OCTEditSlices). nil for one longer than they carry.
- (NSArray<NSData *> *)editPacketsWithHashHex:(NSString *)hashHex newText:(NSString *)newText ts:(uint32_t)ts
{
    if (hashHex.length != 64) {
        return nil;
    }
    NSData *hash = [OCTAutoDelete anchorFromHex:hashHex];
    return hash ? [OCTEditSlices packetsWithHash:hash editTime:ts text:newText] : nil;
}

/// KHANDAQ (task 50): the packets of an edit, at once and in order; whether every one went.
- (BOOL)sendEditPackets:(NSArray<NSData *> *)packets toFriendNumber:(OCTToxFriendNumber)friendNumber tox:(OCTTox *)tox
{
    if (packets.count == 0) {
        return NO;
    }
    for (NSData *packet in packets) {
        if (! [tox sendLosslessPacketWithFriendNumber:friendNumber bytes:packet error:nil]) {
            return NO;
        }
    }
    return YES;
}

- (void)editMessage:(OCTMessageAbstract *)message newText:(NSString *)newText
{
    // own outgoing TEXT only. KHANDAQ (28.11.2026): `newText` is the whole raw text, a reply's header in front of
    // the new body as the app puts them together (MessageReplyHelper.editableParts), so a reply stays a reply.
    if (! message || message.senderUniqueIdentifier != nil || message.messageText == nil) {
        return;
    }
    NSString *trimmed = [newText stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    if (trimmed.length == 0) {
        return;
    }
    uint32_t ts = (uint32_t)[[NSDate date] timeIntervalSince1970];

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager objectWithUniqueIdentifier:message.chatUniqueIdentifier class:[OCTChat class]];
    OCTFriend *friend = [chat.friends firstObject];
    const BOOL isSaved = (friend == nil); // Saved Messages self-chat has no friend → local edit only

    // KHANDAQ (ideas 1): a text longer than the packet can carry is refused before the row changes; it
    // used to change here, stay pending and fail again on every reconnect. KHANDAQ (28.11.2026): a note of Saved
    // Messages goes nowhere and takes any length, as a new note does (Android isDirectEditTooLong).
    // KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1, rule 2): the packets of version 2 carry up to kOCTFriendEditTextBytesMax.
    if (! chat.isSavedMessages && [trimmed lengthOfBytesUsingEncoding:NSUTF8StringEncoding] > kOCTFriendEditTextBytesMax) {
        return;
    }

    // KHANDAQ (beta 8253): the edit packet names the message by its msgV3 hash, which a note of the Saved
    // chat never has (addSavedTextMessage: there is no peer to name it for). This check ran first, so an
    // edit there returned before the row changed and the Edit action did nothing. A note is edited in
    // place only and needs no hash; a message to a friend still does.
    NSString *anchorHex = message.messageText.msgv3HashHex;
    if (anchorHex.length != 64 && ! chat.isSavedMessages) {
        return;
    }

    // update the local row first so the UI reflects the edit immediately (Realm notification → reload)
    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *m) {
        [m applyEditWithText:trimmed editedAt:(NSTimeInterval)ts];
        m.editPending = ! isSaved; // pending until delivered; nothing to deliver in Saved Messages
    }];

    if (isSaved) {
        return;
    }

    NSArray<NSData *> *packets = [self editPacketsWithHashHex:anchorHex newText:trimmed ts:ts];
    OCTToxFriendNumber friendNumber = [[self.dataSource managerGetTox] friendNumberWithPublicKey:friend.publicKey error:nil];
    BOOL sent = NO;
    if (packets.count > 0 && friendNumber != kOCTToxFriendNumberFailure) {
        sent = [self sendEditPackets:packets toFriendNumber:friendNumber tox:[self.dataSource managerGetTox]];
    }
    if (sent) {
        [realmManager updateObject:message withBlock:^(OCTMessageAbstract *m) {
            m.editPending = NO;
        }];
    }
    // else: editPending stays YES → flushed from the CURRENT text on reconnect
}

- (void)flushPendingEditsForFriend:(OCTFriend *)friend
{
    if (friend.publicKey.length == 0) {
        return;
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND editPending == YES AND senderUniqueIdentifier == nil",
                              chat.uniqueIdentifier];
    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    NSMutableArray *pending = [NSMutableArray new];
    for (OCTMessageAbstract *msg in results) {
        [pending addObject:msg];
    }
    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxFriendNumber friendNumber = [tox friendNumberWithPublicKey:friend.publicKey error:nil];
    if (friendNumber == kOCTToxFriendNumberFailure) {
        return;
    }
    for (OCTMessageAbstract *msg in pending) {
        NSString *anchorHex = msg.messageText.msgv3HashHex;
        if (anchorHex.length != 64 || msg.messageText.text == nil) {
            continue;
        }
        uint32_t ts = (uint32_t)[[NSDate date] timeIntervalSince1970]; // fresh ts, like the delete/reaction flush
        NSArray<NSData *> *packets = [self editPacketsWithHashHex:anchorHex newText:msg.messageText.text ts:ts];
        if ([self sendEditPackets:packets toFriendNumber:friendNumber tox:tox]) {
            [realmManager updateObject:msg withBlock:^(OCTMessageAbstract *m) {
                m.editPending = NO;
            }];
        }
    }
}

// the friend edited one of their OWN text messages → in our shared chat that's an INCOMING message.
- (void)tox:(OCTTox *)tox friendMessageEditWithMsgv3Hash:(NSString *)msgv3HashHex
                                                 newText:(NSString *)newText
                                                  editTs:(uint32_t)editTs
                                            friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    if (! friend || msgv3HashHex.length != 64) {
        return;
    }
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];
    // KHANDAQ (audit): bind the edit to the message's AUTHOR, exactly like the 187 delete gate above.
    // The msgv3 hash travels inside the original message, so the peer knows the id of the messages WE
    // sent too; without this clause a friend could rewrite the text of our own outgoing messages in our
    // history. Incoming rows are the only ones that carry senderUniqueIdentifier (outgoing is nil, see
    // OCTMessageAbstract), so this is an exact test with no legacy/author-less case to fall back to.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageText.msgv3HashHex == %@ AND senderUniqueIdentifier == %@",
                              chat.uniqueIdentifier, msgv3HashHex, friend.uniqueIdentifier];
    OCTMessageAbstract *found = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate] firstObject];
    if (! found || found.messageText == nil) {
        return; // like reactions/deletes, an edit never creates state for an unknown original
    }
    // last-write-wins: ignore an edit not newer than what we already applied
    if (found.edited && found.editedTimestamp >= (NSTimeInterval)editTs) {
        return;
    }
    [realmManager updateObject:found withBlock:^(OCTMessageAbstract *m) {
        [m applyEditWithText:newText editedAt:(NSTimeInterval)editTs];
    }];
}

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.2): what a friend's keepalive says is remembered with the profile by their key,
 * across their links and our starts: a text longer than one Tox message waits whole for one that is remembered as
 * putting chunks together while they are away. Every keepalive that says something new writes it; silence never does.
 * When they were remembered so, a whole text to them may have waited for it: the texts that waited go now, whole in
 * chunks or in parts (DirectTextRoute.keepaliveAnswered).
 */
- (void)tox:(OCTTox *)tox friendKeepaliveSaysReassembles:(BOOL)reassembles friendNumber:(OCTToxFriendNumber)friendNumber
{
    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    if (publicKey.length == 0) {
        return;
    }
    NSNumber *before = [OCTFriendKeepalive remember:reassembles ofPublicKey:publicKey];
    if (before.boolValue) {
        [self sendTextsThatWaitedForFriend:[[self.dataSource managerGetRealmManager] friendWithPublicKey:publicKey]];
    }
}

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): the friend's link has been up for 10 s with no keepalive. A whole text to
 * them that waited for one, as they are remembered as putting chunks together, goes in parts now
 * (DirectTextRoute.keepaliveGraceOver).
 */
- (void)tox:(OCTTox *)tox friendKeepaliveGraceOverWithFriendNumber:(OCTToxFriendNumber)friendNumber
{
    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    if (publicKey.length == 0 || ! [OCTFriendKeepalive rememberedOfPublicKey:publicKey].boolValue) {
        return;
    }
    [self sendTextsThatWaitedForFriend:[[self.dataSource managerGetRealmManager] friendWithPublicKey:publicKey]];
}

// KHANDAQ (0.2.57): the friend has seen everything we sent them up to the anchored message or file (read
// receipt, packet 189). The watermark moves to when we sent that one, never back, and only for an id of our
// OWN in the 1:1 chat with them: a receipt for anything else is dropped.
- (void)tox:(OCTTox *)tox friendSeenWithAnchorType:(uint8_t)anchorType
                                         anchorHex:(NSString *)anchorHex
                                          seenTime:(uint32_t)seenTime
                                      friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = (publicKey.length > 0) ? [realmManager friendWithPublicKey:publicKey] : nil;
    if (! friend || anchorHex.length != 64) {
        OCTLogDebug(@"seen: dropping a receipt from friend number %u, not a friend here", friendNumber);
        return;
    }

    // The chat as it is: a receipt never makes one.
    OCTChat *chat = [[realmManager objectsWithClass:[OCTChat class]
                                          predicate:[NSPredicate predicateWithFormat:@"ANY friends == %@", friend]] firstObject];
    if (! chat || chat.isGroup) {
        OCTLogDebug(@"seen: dropping a receipt from %@, there is no chat with them", publicKey);
        return;
    }

    NSPredicate *predicate = nil;
    if (anchorType == OCTSeenAnchorTypeText) {
        predicate = [NSPredicate predicateWithFormat:
                     @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil AND messageText.msgv3HashHex == %@",
                     chat.uniqueIdentifier, anchorHex];
    }
    else if (anchorType == OCTSeenAnchorTypeFile) {
        predicate = [NSPredicate predicateWithFormat:
                     @"chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil AND messageFile.fileIdHex ==[c] %@",
                     chat.uniqueIdentifier, anchorHex];
    }
    else {
        return;
    }

    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    if (results.count == 0) {
        OCTLogDebug(@"seen: dropping a receipt from %@, none of our messages has the id %@", publicKey, anchorHex);
        return;
    }

    // A resend can leave two rows with one id (see friendHighLevelACK): the later one counts.
    NSTimeInterval sentTime = 0;
    for (OCTMessageAbstract *message in results) {
        sentTime = MAX(sentTime, [message outgoingSentDateInterval]);
    }
    if (sentTime <= friend.seenWatermark) {
        return;
    }

    // KHANDAQ (wave 1, 30.11.2026): everything sent after the old watermark up to this one was seen now.
    KQRecordSeenRange(chat.uniqueIdentifier, friend.seenWatermark, sentTime, [[NSDate date] timeIntervalSince1970]);
    [realmManager updateObject:friend withBlock:^(OCTFriend *theFriend) {
        theFriend.seenWatermark = sentTime;
    }];
}

- (void)tox:(OCTTox *)tox friendHighLevelACK:(NSString *)message
                                friendNumber:(OCTToxFriendNumber)friendNumber
                                msgv3HashHex:(NSString *)msgv3HashHex
                               sendTimestamp:(uint32_t)sendTimestamp
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    // HINT: only select outgoing messages
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageText.msgv3HashHex == %@ AND senderUniqueIdentifier == nil",
                              chat.uniqueIdentifier, msgv3HashHex];

    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    results = [results sortedResultsUsingKeyPath:@"dateInterval" ascending:YES];

    if (results.count == 0) {
        return;
    }

    OCTLogInfo(@"friendHighLevelACK recevied from friend %@", friend);

    // KHANDAQ (dup fix): mark ALL rows carrying this hash as delivered — with a same-hash pair
    // (e.g. after a resend) marking only the first left a permanent ✓/✓✓ split and made the
    // delivery watchdog resend the "undelivered" twin every few seconds.
    NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    for (OCTMessageAbstract *message_found in results) {
        // KHANDAQ (task 48): a message delivered before is left as it is. A receipt for it (the same receipt again, or
        // one for another row of its hash) wrote the same YES all the same, in a write transaction of its own.
        if (message_found.messageText.isDelivered) {
            continue;
        }
        KQRecordDelivery(chat.uniqueIdentifier, message_found.uniqueIdentifier, now);
        [realmManager updateObject:message_found withBlock:^(OCTMessageAbstract *theMessage) {
            theMessage.messageText.isDelivered = YES;
        }];
    }
}


- (void)tox:(OCTTox *)tox messageDelivered:(OCTToxMessageId)messageId friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];

    if (friend.msgv3Capability == YES)
    {
        // HINT: if friend has msgV3 capability, we ignore the low level ACK and keep waiting for the high level ACK
        OCTLogInfo(@"messageDelivered ignoring low level ACK %@", friend);
        return;
    }

    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageText.messageId == %d",
                              chat.uniqueIdentifier, messageId];

    // messageId is reset on every launch, so we want to update delivered status on latest message.
    RLMResults *results = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];
    results = [results sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];

    OCTMessageAbstract *message = [results firstObject];

    if (! message) {
        return;
    }

    // KHANDAQ (task 48): as for a receipt of msgV3, a message delivered before is left as it is.
    if (message.messageText.isDelivered) {
        return;
    }
    KQRecordDelivery(chat.uniqueIdentifier, message.uniqueIdentifier, [[NSDate date] timeIntervalSince1970]);
    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *theMessage) {
        theMessage.messageText.isDelivered = YES;
    }];
}

@end
