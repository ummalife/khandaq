/*
 * KHANDAQ (task 48): stand-ins for the headers of the libraries other than toxcore that jni-c-toxcore.c includes
 * (libsodium, libvpx, libopus, x264 and FFmpeg's libavcodec and libavutil), for the C test that builds all of it
 * (tox_use_test.c): what jni-c-toxcore.c and its headers use of them, as those headers declare it. run_tox_use_test.sh
 * points each of the headers' names at this file. The test defines the functions: a call it does not expect stops it.
 */
#ifndef KHANDAQ_THIRD_PARTY_STAND_IN_H
#define KHANDAQ_THIRD_PARTY_STAND_IN_H

#include <stddef.h>

/* libsodium */
#define crypto_aead_xchacha20poly1305_ietf_KEYBYTES 32U
#define crypto_aead_xchacha20poly1305_ietf_NPUBBYTES 24U
#define crypto_aead_xchacha20poly1305_ietf_ABYTES 16U
#define crypto_pwhash_argon2id_ALG_ARGON2ID13 2
#define crypto_pwhash_ALG_ARGON2ID13 crypto_pwhash_argon2id_ALG_ARGON2ID13
#define crypto_pwhash_argon2id_SALTBYTES 16U
#define crypto_sign_ed25519_BYTES 64U
#define crypto_sign_ed25519_PUBLICKEYBYTES 32U
#define crypto_sign_ed25519_SECRETKEYBYTES (32U + 32U)
#define crypto_sign_BYTES crypto_sign_ed25519_BYTES
#define crypto_sign_PUBLICKEYBYTES crypto_sign_ed25519_PUBLICKEYBYTES
#define crypto_sign_SECRETKEYBYTES crypto_sign_ed25519_SECRETKEYBYTES

int sodium_init(void);
const char *sodium_version_string(void);
void *sodium_malloc(const size_t size);
void sodium_free(void *ptr);
void sodium_memzero(void *const pnt, const size_t len);
int sodium_memcmp(const void *const b1_, const void *const b2_, size_t len);
char *sodium_bin2hex(char *const hex, const size_t hex_maxlen, const unsigned char *const bin, const size_t bin_len);
int sodium_hex2bin(unsigned char *const bin, const size_t bin_maxlen, const char *const hex, const size_t hex_len,
                   const char *const ignore, size_t *const bin_len, const char **const hex_end);
int crypto_aead_xchacha20poly1305_ietf_encrypt(unsigned char *c, unsigned long long *clen_p, const unsigned char *m,
                                               unsigned long long mlen, const unsigned char *ad,
                                               unsigned long long adlen, const unsigned char *nsec,
                                               const unsigned char *npub, const unsigned char *k);
int crypto_aead_xchacha20poly1305_ietf_decrypt(unsigned char *m, unsigned long long *mlen_p, unsigned char *nsec,
                                               const unsigned char *c, unsigned long long clen,
                                               const unsigned char *ad, unsigned long long adlen,
                                               const unsigned char *npub, const unsigned char *k);
int crypto_pwhash(unsigned char *const out, unsigned long long outlen, const char *const passwd,
                  unsigned long long passwdlen, const unsigned char *const salt, unsigned long long opslimit,
                  size_t memlimit, int alg);
int crypto_sign_detached(unsigned char *sig, unsigned long long *siglen_p, const unsigned char *m,
                         unsigned long long mlen, const unsigned char *sk);
int crypto_sign_keypair(unsigned char *pk, unsigned char *sk);
int crypto_sign_verify_detached(const unsigned char *sig, const unsigned char *m, unsigned long long mlen,
                                const unsigned char *pk);

/* libvpx, libopus, x264 */
const char *vpx_codec_version_str(void);
const char *opus_get_version_string(void);
#define X264_VERSION " stand-in"

/* libavcodec/jni.h, libavutil/avutil.h */
int av_jni_set_java_vm(void *vm, void *log_ctx);
#define LIBAVUTIL_VERSION_MAJOR 0
#define LIBAVUTIL_VERSION_MINOR 0
#define LIBAVUTIL_VERSION_MICRO 0

#endif
