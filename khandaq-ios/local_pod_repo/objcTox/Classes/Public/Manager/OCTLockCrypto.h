// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/** The sizes of the lock vault's primitives, as libsodium has them. */
extern const NSUInteger kOCTLockCryptoKeySize;
extern const NSUInteger kOCTLockCryptoSaltSize;
extern const NSUInteger kOCTLockCryptoNonceSize;
extern const NSUInteger kOCTLockCryptoTagSize;
/** The vault's Argon2id parameters (docs/DESIGN-spaces.md 5.2): 3 passes, 64 MiB. */
extern const uint32_t kOCTLockCryptoPasses;
extern const uint32_t kOCTLockCryptoMemoryKiB;

/**
 * KHANDAQ (task 18, I1; docs/DESIGN-spaces.md 5.2, 5.4, F4): the two primitives of the lock vault, Argon2id v1.3 and
 * XChaCha20-Poly1305 (IETF), from libsodium 1.0.18, the commit Android builds. Nothing more: no vault, no key
 * handling, no storage. The vault is built on these and held to tools/spaces/spaces_vectors.json, as the desktop's
 * and Android's are.
 *
 * Every method fails closed: a malformed argument or a failure gives nil, never part of a result.
 */
@interface OCTLockCrypto : NSObject

/**
 * X = Argon2id v1.3 (password, salt, passes, memoryKiB KiB, p = 1), 32 bytes. It takes as long as the parameters say
 * (about half a second at the vault's): never on the main thread. The password is copied into memory of libsodium's
 * own, wiped and freed once used; the caller wipes its own copy.
 *
 * @return nil for a salt that is not 16 bytes, passes below 1, memory below 8 KiB or above 1 GiB, or when libsodium
 *         cannot have the memory.
 */
+ (nullable NSData *)argon2idWithPassword:(NSData *)password
                                     salt:(NSData *)salt
                                   passes:(uint32_t)passes
                                memoryKiB:(uint32_t)memoryKiB;

/** plain sealed under a 32-byte key and a 24-byte nonce, with associated bound to it: the ciphertext and its tag. */
+ (nullable NSData *)sealPlain:(NSData *)plain
                    associated:(NSData *)associated
                         nonce:(NSData *)nonce
                           key:(NSData *)key;

/** The plain text of sealed, or nil when its tag does not hold under key, nonce and associated. */
+ (nullable NSData *)openSealed:(NSData *)sealed
                     associated:(NSData *)associated
                          nonce:(NSData *)nonce
                            key:(NSData *)key;

@end

NS_ASSUME_NONNULL_END
