/*
 * KHANDAQ (task 48, PWR-03): the save savedata_key.h writes is the save toxencryptsave writes, against the real
 * library, so that an older build and a backup open it: what the key of a session encrypts, tox_pass_decrypt opens;
 * what tox_pass_encrypt wrote, the load of a session opens, and its saves keep that salt and open with
 * tox_pass_decrypt too; a new passphrase saves with a new salt, which the old passphrase no longer opens. With
 * --bench, the time of a save each way. run_savedata_key_test.sh builds it with toxencryptsave.c and crypto_core.c of
 * the repository's toxcore (khandaq-desktop/buildscripts/toxcore; its toxencryptsave.c is the file of the Android
 * build's pin) and the libsodium pkg-config finds.
 *
 *   savedata_key_compat_test [--bench <bytes of the profile> <saves>]
 */
#include <sodium.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "toxencryptsave.h"

#include "../savedata_key.h"

static const uint8_t P[] = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
static const uint8_t Q[] = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
static const uint8_t W[] = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdeX";
#define PASSPHRASE_LENGTH 64

static int failures;

#define CHECK(cond, ...)                                                    \
    do                                                                      \
    {                                                                       \
        if (!(cond))                                                        \
        {                                                                   \
            failures++;                                                     \
            fprintf(stderr, "FAIL: %s:%d: ", __func__, __LINE__);           \
            fprintf(stderr, __VA_ARGS__);                                   \
            fprintf(stderr, "\n");                                          \
        }                                                                   \
    } while (0)

static bool same_salt(const uint8_t *a, const uint8_t *b)
{
    uint8_t salt_a[TOX_PASS_SALT_LENGTH];
    uint8_t salt_b[TOX_PASS_SALT_LENGTH];
    return tox_get_salt(a, salt_a, NULL) && tox_get_salt(b, salt_b, NULL)
           && (memcmp(salt_a, salt_b, sizeof(salt_a)) == 0);
}

static int compat(size_t length)
{
    const size_t saved = length + TOX_PASS_ENCRYPTION_EXTRA_LENGTH;
    uint8_t *const plain = malloc(length);
    uint8_t *const back = malloc(length);
    uint8_t *const older = malloc(saved);
    uint8_t *const first = malloc(saved);
    uint8_t *const second = malloc(saved);
    if ((plain == NULL) || (back == NULL) || (older == NULL) || (first == NULL) || (second == NULL))
    {
        fprintf(stderr, "FAIL: no memory\n");
        return 1;
    }
    randombytes_buf(plain, length);

    /* What the key of a session encrypts, tox_pass_decrypt opens, and with that passphrase alone. */
    savedata_key_forget();
    CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, length, first), "the session saves");
    CHECK(tox_pass_decrypt(first, saved, P, PASSPHRASE_LENGTH, back, NULL) && (memcmp(back, plain, length) == 0),
          "tox_pass_decrypt opens the save of a session");
    CHECK(!tox_pass_decrypt(first, saved, W, PASSPHRASE_LENGTH, back, NULL), "another passphrase does not");

    /* What tox_pass_encrypt wrote, the load of a session opens; its saves keep that salt and open as they did. */
    CHECK(tox_pass_encrypt(plain, length, P, PASSPHRASE_LENGTH, older, NULL), "tox_pass_encrypt saves");
    savedata_key_forget();
    memset(back, 0, length);
    CHECK(savedata_key_decrypt(P, PASSPHRASE_LENGTH, older, saved, back) && (memcmp(back, plain, length) == 0),
          "the load of a session opens what tox_pass_encrypt wrote");
    CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, length, first), "the first save after the load");
    CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, length, second), "the second save after the load");
    CHECK(same_salt(older, first) && same_salt(older, second), "the saves keep the salt of the save loaded");
    CHECK(memcmp(first, second, saved) != 0, "a new nonce at each save");
    memset(back, 0, length);
    CHECK(tox_pass_decrypt(second, saved, P, PASSPHRASE_LENGTH, back, NULL) && (memcmp(back, plain, length) == 0),
          "tox_pass_decrypt opens them");

    /* A new passphrase: a new salt, which the old passphrase no longer opens. */
    CHECK(savedata_key_encrypt(Q, PASSPHRASE_LENGTH, plain, length, second), "the save with a new passphrase");
    CHECK(!same_salt(older, second), "a new salt");
    CHECK(tox_pass_decrypt(second, saved, Q, PASSPHRASE_LENGTH, back, NULL) && (memcmp(back, plain, length) == 0),
          "tox_pass_decrypt opens it with the new passphrase");
    CHECK(!tox_pass_decrypt(second, saved, P, PASSPHRASE_LENGTH, back, NULL), "and not with the old one");

    /* A load with another passphrase keeps no key. */
    CHECK(!savedata_key_decrypt(W, PASSPHRASE_LENGTH, older, saved, back), "another passphrase does not open it");
    CHECK((savedata_key == NULL) && (savedata_key_passphrase_len == 0), "and keeps no key");
    savedata_key_forget();

    savedata_plaintext_free(plain, length);
    savedata_plaintext_free(back, length);
    free(older);
    free(first);
    free(second);
    return 0;
}

static double now_ms(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (double)t.tv_sec * 1000.0 + (double)t.tv_nsec / 1e6;
}

static int bench(size_t length, int saves)
{
    const size_t saved = length + TOX_PASS_ENCRYPTION_EXTRA_LENGTH;
    uint8_t *const plain = malloc(length);
    uint8_t *const out = malloc(saved);
    if ((plain == NULL) || (out == NULL) || (saves < 1))
    {
        fprintf(stderr, "FAIL: no memory, or no saves\n");
        return 1;
    }
    randombytes_buf(plain, length);
    const double a = now_ms();
    for (int i = 0; i < saves; i++)
    {
        CHECK(tox_pass_encrypt(plain, length, P, PASSPHRASE_LENGTH, out, NULL), "tox_pass_encrypt %d", i);
    }
    const double b = now_ms();
    savedata_key_forget();
    CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, length, out), "the first save derives the key");
    const double c = now_ms();
    for (int i = 0; i < saves; i++)
    {
        CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, length, out), "the key of the session %d", i);
    }
    const double d = now_ms();
    savedata_key_forget();
    printf("a save of %zu bytes, %d saves each: tox_pass_encrypt %.2f ms a save, the key of the session %.3f ms a save"
           " (its derivation once, %.2f ms)\n", length, saves, (b - a) / saves, (d - c) / saves, c - b);
    savedata_plaintext_free(plain, length);
    free(out);
    return 0;
}

int main(int argc, char **argv)
{
    if (sodium_init() < 0)
    {
        fprintf(stderr, "FAIL: sodium_init\n");
        return 1;
    }
    if ((argc == 4) && (strcmp(argv[1], "--bench") == 0))
    {
        const int r = bench((size_t)strtoul(argv[2], NULL, 10), atoi(argv[3]));
        return (r != 0 || failures > 0) ? 1 : 0;
    }
    if (argc != 1)
    {
        fprintf(stderr, "usage: savedata_key_compat_test [--bench <bytes of the profile> <saves>]\n");
        return 2;
    }
    const size_t lengths[] = {1, 100, 65536, 400000};
    for (size_t i = 0; i < sizeof(lengths) / sizeof(lengths[0]); i++)
    {
        if (compat(lengths[i]) != 0)
        {
            return 1;
        }
    }
    if (failures > 0)
    {
        fprintf(stderr, "savedata key compat: %d checks fail\n", failures);
        return 1;
    }
    printf("savedata key compat: the save of a session and tox_pass_encrypt's open each other, 4 sizes\n");
    return 0;
}
