// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTToxOptions+Private.h"
#import <toxcore/tox.h>

@interface OCTToxOptions ()

@property (nonatomic, assign, readonly) struct Tox_Options *options;

// Used to retain proxy_host option.
@property (nonatomic, copy) NSString *proxyHostStorage;
// KHANDAQ (NET-02): the bytes Tox_Options points at for proxy_host, NUL-terminated, kept as long as these options live.
@property (nonatomic, strong) NSData *proxyHostBytes;

@property (nonatomic, strong) id<OCTToxDeviceClock> deviceClock;

@end

@implementation OCTToxOptions

#pragma mark - Lifecycle

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _options = tox_options_new(NULL);

    return self;
}

- (void)dealloc
{
    tox_options_free(_options);
}

#pragma mark - Description

/// KHANDAQ (14.12.2026): what a log may say of the options (OCTTox logs them as toxcore loads): the switches and the type
/// of a proxy, never its address or port, which may be the person's own server; as the desktop's log names the kind of
/// its proxy alone.
- (NSString *)description
{
    return [NSString stringWithFormat:@"OCTToxOptions:\n"
            @"ipv6Enabled %d\n"
            @"udpEnabled %d\n"
            @"localDiscoveryEnabled %d\n"
            @"proxyType %lu\n"
            @"startPort %d\n"
            @"endPort %d\n"
            @"tcpPort %d\n"
            @"holePunchingEnabled %d\n",
            self.ipv6Enabled,
            self.udpEnabled,
            self.localDiscoveryEnabled,
            self.proxyType,
            self.startPort,
            self.endPort,
            self.tcpPort,
            self.holePunchingEnabled];
}

#pragma mark - Properties

- (BOOL)ipv6Enabled
{
    return tox_options_get_ipv6_enabled(self.options);
}

- (void)setIpv6Enabled:(BOOL)enabled
{
    tox_options_set_ipv6_enabled(self.options, enabled);
}

- (BOOL)udpEnabled
{
    return tox_options_get_udp_enabled(self.options);
}

- (void)setUdpEnabled:(BOOL)enabled
{
    tox_options_set_udp_enabled(self.options, enabled);
}

- (BOOL)localDiscoveryEnabled
{
    return tox_options_get_local_discovery_enabled(self.options);
}

- (void)setLocalDiscoveryEnabled:(BOOL)enabled
{
    tox_options_set_local_discovery_enabled(self.options, enabled);
}

- (OCTToxProxyType)proxyType
{
    switch (tox_options_get_proxy_type(self.options)) {
        case TOX_PROXY_TYPE_NONE:
            return OCTToxProxyTypeNone;
        case TOX_PROXY_TYPE_HTTP:
            return OCTToxProxyTypeHTTP;
        case TOX_PROXY_TYPE_SOCKS5:
            return OCTToxProxyTypeSocks5;
    }
}

- (void)setProxyType:(OCTToxProxyType)type
{
    switch (type) {
        case OCTToxProxyTypeNone:
            tox_options_set_proxy_type(self.options, TOX_PROXY_TYPE_NONE);
            break;
        case OCTToxProxyTypeHTTP:
            tox_options_set_proxy_type(self.options, TOX_PROXY_TYPE_HTTP);
            break;
        case OCTToxProxyTypeSocks5:
            tox_options_set_proxy_type(self.options, TOX_PROXY_TYPE_SOCKS5);
            break;
    }
}

- (NSString *)proxyHost
{
    const char *cHost = tox_options_get_proxy_host(self.options);

    if (cHost) {
        return [NSString stringWithCString:cHost encoding:NSUTF8StringEncoding];
    }

    return nil;
}

- (void)setProxyHost:(NSString *)host
{
    self.proxyHostStorage = host;
    // KHANDAQ (NET-02): Tox_Options keeps only this pointer, and the buffer of UTF8String of a short string (a tagged
    // one, as "127.0.0.1" is once a copy of the options made it again) went with the autorelease pool that made it: read
    // back later, the host named whatever had reused that memory, and the wakes through the proxy looked that name up.
    const char *utf8 = host.UTF8String;
    self.proxyHostBytes = (utf8 != NULL) ? [NSData dataWithBytes:utf8 length:strlen(utf8) + 1] : nil;
    tox_options_set_proxy_host(self.options, self.proxyHostBytes.bytes);
}

- (uint16_t)proxyPort
{
    return tox_options_get_proxy_port(self.options);
}

- (void)setProxyPort:(uint16_t)port
{
    tox_options_set_proxy_port(self.options, port);
}

- (uint16_t)startPort
{
    return tox_options_get_start_port(self.options);
}

- (void)setStartPort:(uint16_t)port
{
    tox_options_set_start_port(self.options, port);
}

- (uint16_t)endPort
{
    return tox_options_get_end_port(self.options);
}

- (void)setEndPort:(uint16_t)port
{
    tox_options_set_end_port(self.options, port);
}

- (uint16_t)tcpPort
{
    return tox_options_get_tcp_port(self.options);
}

- (void)setTcpPort:(uint16_t)port
{
    tox_options_set_tcp_port(self.options, port);
}

- (BOOL)holePunchingEnabled
{
    return tox_options_get_hole_punching_enabled(self.options);
}

- (void)setHolePunchingEnabled:(BOOL)enabled
{
    tox_options_set_hole_punching_enabled(self.options, enabled);
}

#pragma mark - NSCopying

- (id)copyWithZone:(NSZone *)zone
{
    OCTToxOptions *options = [[[self class] allocWithZone:zone] init];

    options.ipv6Enabled = self.ipv6Enabled;
    options.udpEnabled = self.udpEnabled;
    options.localDiscoveryEnabled = self.localDiscoveryEnabled;
    options.proxyType = self.proxyType;
    options.proxyHost = self.proxyHost;
    options.proxyPort = self.proxyPort;
    options.startPort = self.startPort;
    options.endPort = self.endPort;
    options.tcpPort = self.tcpPort;
    options.holePunchingEnabled = self.holePunchingEnabled;
    options.deviceClock = self.deviceClock;

    return options;
}

@end
