// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTLockCrypto.h"

// The specific public headers of the libsodium pod, as OCTNgcHistSig imports them: <sodium.h> is not public there.
#import <libsodium/core.h>
#import <libsodium/crypto_aead_xchacha20poly1305.h>
#import <libsodium/crypto_pwhash.h>
#import <libsodium/utils.h>

const NSUInteger kOCTLockCryptoKeySize = 32;
const NSUInteger kOCTLockCryptoSaltSize = 16;
const NSUInteger kOCTLockCryptoNonceSize = 24;
const NSUInteger kOCTLockCryptoTagSize = 16;
const uint32_t kOCTLockCryptoPasses = 3;
const uint32_t kOCTLockCryptoMemoryKiB = 64 * 1024;

/** The largest memory a caller may ask for: 1 GiB. */
static const uint32_t kOCTLockCryptoMaxMemoryKiB = 1024 * 1024;

@implementation OCTLockCrypto

+ (BOOL)ready
{
    static int initialized;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        initialized = sodium_init();
    });
    // 0: initialized now, 1: it already was.
    return initialized >= 0;
}

+ (nullable NSData *)argon2idWithPassword:(NSData *)password
                                     salt:(NSData *)salt
                                   passes:(uint32_t)passes
                                memoryKiB:(uint32_t)memoryKiB
{
    if (! [self ready] || (salt.length != crypto_pwhash_argon2id_SALTBYTES) || (passes < 1) || (memoryKiB < 8)
        || (memoryKiB > kOCTLockCryptoMaxMemoryKiB)) {
        return nil;
    }
    // One byte more than the password, so that an empty password still gets a buffer of its own.
    unsigned char *typed = sodium_malloc(password.length + 1);
    if (typed == NULL) {
        return nil;
    }
    if (password.length > 0) {
        memcpy(typed, password.bytes, password.length);
    }
    NSMutableData *out = [NSMutableData dataWithLength:kOCTLockCryptoKeySize];
    const int result = crypto_pwhash(out.mutableBytes, out.length, (const char *)typed, password.length, salt.bytes,
                                     passes, (size_t)memoryKiB * 1024u, crypto_pwhash_ALG_ARGON2ID13);
    // sodium_free wipes the copy of the password before it gives the memory back.
    sodium_free(typed);
    if (result != 0) {
        sodium_memzero(out.mutableBytes, out.length);
        return nil;
    }
    return out;
}

+ (BOOL)keyFits:(NSData *)key nonce:(NSData *)nonce
{
    return (key.length == crypto_aead_xchacha20poly1305_ietf_KEYBYTES)
           && (nonce.length == crypto_aead_xchacha20poly1305_ietf_NPUBBYTES);
}

+ (nullable NSData *)sealPlain:(NSData *)plain
                    associated:(NSData *)associated
                         nonce:(NSData *)nonce
                           key:(NSData *)key
{
    if (! [self ready] || ! [self keyFits:key nonce:nonce]) {
        return nil;
    }
    NSMutableData *sealed = [NSMutableData dataWithLength:plain.length + crypto_aead_xchacha20poly1305_ietf_ABYTES];
    unsigned long long produced = 0;
    const int result = crypto_aead_xchacha20poly1305_ietf_encrypt(
        sealed.mutableBytes, &produced, plain.bytes, plain.length, associated.bytes, associated.length, NULL,
        nonce.bytes, key.bytes);
    if ((result != 0) || (produced != sealed.length)) {
        sodium_memzero(sealed.mutableBytes, sealed.length);
        return nil;
    }
    return sealed;
}

+ (nullable NSData *)openSealed:(NSData *)sealed
                     associated:(NSData *)associated
                          nonce:(NSData *)nonce
                            key:(NSData *)key
{
    if (! [self ready] || ! [self keyFits:key nonce:nonce] || (sealed.length < crypto_aead_xchacha20poly1305_ietf_ABYTES)) {
        return nil;
    }
    NSMutableData *plain = [NSMutableData dataWithLength:sealed.length - crypto_aead_xchacha20poly1305_ietf_ABYTES];
    unsigned long long opened = 0;
    const int result = crypto_aead_xchacha20poly1305_ietf_decrypt(
        plain.mutableBytes, &opened, NULL, sealed.bytes, sealed.length, associated.bytes, associated.length,
        nonce.bytes, key.bytes);
    if ((result != 0) || (opened != plain.length)) {
        sodium_memzero(plain.mutableBytes, plain.length);
        return nil;
    }
    return plain;
}

@end
