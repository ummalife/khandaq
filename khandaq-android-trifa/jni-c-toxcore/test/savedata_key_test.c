/*
 * KHANDAQ (task 48, PWR-03): savedata_key.h, the key of the Tox profile's save derived once a session, with
 * stand-ins for toxencryptsave and libsodium that count the derivations and keep every key they made, so that a key
 * used after its free is seen rather than undefined. It checks that a load and the saves after it derive once, with
 * the salt of the save; that a new passphrase derives once more, with a new salt, and the old passphrase does not open
 * what it saved; that the key and the copy of its passphrase are zero after a failed derivation, a load that does not
 * open, a new passphrase, a stop, a new session and exit(); that a passphrase is compared with sodium_memcmp at equal
 * length alone; that a stop waits for a save under way; and that a buffer that held the plaintext of a save is wiped,
 * all that was allocated for it, before its free.
 * Standard C and pthreads; run_savedata_key_test.sh builds and runs it, design/check.sh runs that. The file itself is
 * checked against the real toxencryptsave by savedata_key_compat_test.c.
 */
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* Stand-ins for <tox/toxencryptsave.h>, its sizes: a save is magic, salt, nonce, plaintext XOR key, then a MAC. */
#define TOX_PASS_SALT_LENGTH 32
#define TOX_PASS_KEY_LENGTH 32
#define TOX_PASS_ENCRYPTION_EXTRA_LENGTH 80
#define STAND_IN_MAGIC "toxEsave"
#define STAND_IN_MAGIC_LENGTH 8
#define STAND_IN_NONCE_LENGTH 24
#define STAND_IN_MAC_LENGTH 16
#define STAND_IN_BODY (STAND_IN_MAGIC_LENGTH + TOX_PASS_SALT_LENGTH + STAND_IN_NONCE_LENGTH)

typedef struct Tox_Pass_Key
{
    uint8_t salt[TOX_PASS_SALT_LENGTH];
    uint8_t key[TOX_PASS_KEY_LENGTH];
    volatile int live;
    volatile int in_use;
} Tox_Pass_Key;

#define KEYS 8192
static Tox_Pass_Key keys[KEYS];
static int made;
static int derived_new_salt;
static int derived_with_salt;
static int freed;
static int compared;
static int fail_next_derivation;
static volatile int freed_while_in_use;
static volatile int used_after_free;
static volatile unsigned encryption_spin;
static uint8_t salt_counter;

/* Stand-ins for libsodium's. sodium_memzero also says what it wiped last. */
static int wipes;
static uintptr_t last_wiped;
static size_t last_wiped_length;

static void sodium_memzero(void *const pnt, const size_t len)
{
    volatile uint8_t *p = (volatile uint8_t *)pnt;
    for (size_t i = 0; i < len; i++)
    {
        p[i] = 0;
    }
    wipes++;
    last_wiped = (uintptr_t)pnt;
    last_wiped_length = len;
}

static int sodium_memcmp(const void *const b1, const void *const b2, size_t len)
{
    compared++;
    return (memcmp(b1, b2, len) == 0) ? 0 : -1;
}

static Tox_Pass_Key *make_key(const uint8_t *passphrase, size_t passphrase_len, const uint8_t *salt)
{
    if (fail_next_derivation)
    {
        fail_next_derivation = 0;
        return NULL;
    }
    if (made == KEYS)
    {
        fprintf(stderr, "FAIL: more than %d keys made\n", KEYS);
        exit(1);
    }
    Tox_Pass_Key *const k = &keys[made++];
    uint32_t h = 2166136261u;
    for (size_t i = 0; i < passphrase_len; i++)
    {
        h = (h ^ passphrase[i]) * 16777619u;
    }
    memcpy(k->salt, salt, TOX_PASS_SALT_LENGTH);
    for (int i = 0; i < TOX_PASS_KEY_LENGTH; i++)
    {
        h = (h ^ salt[i]) * 16777619u;
        k->key[i] = (uint8_t)((h >> 24) | 1u);
    }
    k->in_use = 0;
    k->live = 1;
    return k;
}

static Tox_Pass_Key *tox_pass_key_derive(const uint8_t *passphrase, size_t passphrase_len, void *error)
{
    uint8_t salt[TOX_PASS_SALT_LENGTH];
    (void)error;
    salt_counter++;
    memset(salt, salt_counter, sizeof(salt));
    derived_new_salt++;
    return make_key(passphrase, passphrase_len, salt);
}

static Tox_Pass_Key *tox_pass_key_derive_with_salt(const uint8_t *passphrase, size_t passphrase_len,
                                                   const uint8_t *salt, void *error)
{
    (void)error;
    derived_with_salt++;
    return make_key(passphrase, passphrase_len, salt);
}

static void tox_pass_key_free(Tox_Pass_Key *key)
{
    if (key == NULL)
    {
        return;
    }
    if (key->in_use)
    {
        freed_while_in_use = 1;
    }
    sodium_memzero(key->salt, sizeof(key->salt));
    sodium_memzero(key->key, sizeof(key->key));
    key->live = 0;
    freed++;
}

static bool tox_get_salt(const uint8_t *ciphertext, uint8_t *salt, void *error)
{
    (void)error;
    if (memcmp(ciphertext, STAND_IN_MAGIC, STAND_IN_MAGIC_LENGTH) != 0)
    {
        return false;
    }
    memcpy(salt, ciphertext + STAND_IN_MAGIC_LENGTH, TOX_PASS_SALT_LENGTH);
    return true;
}

static bool tox_pass_key_encrypt(const Tox_Pass_Key *key, const uint8_t *plaintext, size_t plaintext_len,
                                 uint8_t *ciphertext, void *error)
{
    Tox_Pass_Key *const k = (Tox_Pass_Key *)key;
    (void)error;
    if (!k->live)
    {
        used_after_free = 1;
        return false;
    }
    k->in_use = 1;
    memcpy(ciphertext, STAND_IN_MAGIC, STAND_IN_MAGIC_LENGTH);
    memcpy(ciphertext + STAND_IN_MAGIC_LENGTH, k->salt, TOX_PASS_SALT_LENGTH);
    memset(ciphertext + STAND_IN_MAGIC_LENGTH + TOX_PASS_SALT_LENGTH, 0x5a, STAND_IN_NONCE_LENGTH);
    for (size_t i = 0; i < plaintext_len; i++)
    {
        ciphertext[STAND_IN_BODY + i] = (uint8_t)(plaintext[i] ^ k->key[i % TOX_PASS_KEY_LENGTH]);
    }
    for (volatile unsigned spin = 0; spin < encryption_spin; spin++)
    {
    }
    memcpy(ciphertext + STAND_IN_BODY + plaintext_len, k->key, STAND_IN_MAC_LENGTH);
    if (!k->live)
    {
        used_after_free = 1;
    }
    k->in_use = 0;
    return true;
}

static bool tox_pass_key_decrypt(const Tox_Pass_Key *key, const uint8_t *ciphertext, size_t ciphertext_len,
                                 uint8_t *plaintext, void *error)
{
    (void)error;
    if (!key->live)
    {
        used_after_free = 1;
        return false;
    }
    if ((ciphertext_len <= TOX_PASS_ENCRYPTION_EXTRA_LENGTH)
            || (memcmp(ciphertext, STAND_IN_MAGIC, STAND_IN_MAGIC_LENGTH) != 0))
    {
        return false;
    }
    const size_t length = ciphertext_len - TOX_PASS_ENCRYPTION_EXTRA_LENGTH;
    if (memcmp(ciphertext + STAND_IN_BODY + length, key->key, STAND_IN_MAC_LENGTH) != 0)
    {
        return false;
    }
    for (size_t i = 0; i < length; i++)
    {
        plaintext[i] = (uint8_t)(ciphertext[STAND_IN_BODY + i] ^ key->key[i % TOX_PASS_KEY_LENGTH]);
    }
    return true;
}

/* A stand-in for atexit, before the header: the handler it registers, run by the test as exit() would. */
static void (*at_exit_handler)(void);
static int at_exit_registered;

static int stand_in_atexit(void (*handler)(void))
{
    at_exit_handler = handler;
    at_exit_registered++;
    return 0;
}

/* A stand-in for free, before the header too: whether the first free_checked bytes of a block are zero when it goes. */
static size_t free_checked;
static int blocks_freed;
static int blocks_freed_zero;

static void stand_in_free(void *block)
{
    if (block != NULL)
    {
        const volatile uint8_t *b = (const volatile uint8_t *)block;
        size_t i = 0;
        while ((i < free_checked) && (b[i] == 0))
        {
            i++;
        }
        blocks_freed++;
        blocks_freed_zero += (i == free_checked) ? 1 : 0;
    }
    free(block);
}

#define atexit stand_in_atexit
#define free stand_in_free
#include "../savedata_key.h"
#undef free
#undef atexit

#define PLAIN 100
#define SAVE (PLAIN + TOX_PASS_ENCRYPTION_EXTRA_LENGTH)
#define PASSPHRASE_LENGTH 64

static const uint8_t P[] = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
static const uint8_t Q[] = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
static const uint8_t R[] = "a shorter one";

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

static bool zero(const volatile uint8_t *p, size_t n)
{
    for (size_t i = 0; i < n; i++)
    {
        if (p[i] != 0)
        {
            return false;
        }
    }
    return true;
}

/* The key and the copy of its passphrase: none, and the copy zero. */
static bool nothing_kept(void)
{
    return (savedata_key == NULL) && (savedata_key_passphrase_len == 0)
           && zero(savedata_key_passphrase, sizeof(savedata_key_passphrase));
}

static bool wiped(const Tox_Pass_Key *k)
{
    return !k->live && zero(k->key, sizeof(k->key)) && zero(k->salt, sizeof(k->salt));
}

static void start(void)
{
    savedata_key_forget();
    derived_new_salt = 0;
    derived_with_salt = 0;
    freed = 0;
    compared = 0;
    fail_next_derivation = 0;
    freed_while_in_use = 0;
    used_after_free = 0;
    encryption_spin = 0;
}

static uint8_t plain[PLAIN];

/* A save as an older build wrote it: tox_pass_encrypt, a key of its own with the salt A5..A5, freed after. */
static void older_save(const uint8_t *passphrase, size_t passphrase_len, uint8_t *save)
{
    uint8_t salt[TOX_PASS_SALT_LENGTH];
    memset(salt, 0xA5, sizeof(salt));
    Tox_Pass_Key *const k = make_key(passphrase, passphrase_len, salt);
    tox_pass_key_encrypt(k, plain, PLAIN, save, NULL);
    tox_pass_key_free(k);
}

static void a_load_and_the_saves_after_it_derive_once_with_the_salt_of_the_save(void)
{
    uint8_t file[SAVE];
    uint8_t opened[PLAIN];
    uint8_t save[SAVE];
    older_save(P, PASSPHRASE_LENGTH, file);
    start();
    CHECK(savedata_key_decrypt(P, PASSPHRASE_LENGTH, file, SAVE, opened), "the load opens the save");
    CHECK(memcmp(opened, plain, PLAIN) == 0, "the load gives the profile");
    for (int i = 0; i < 10; i++)
    {
        CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, PLAIN, save), "save %d", i);
        CHECK(memcmp(save + STAND_IN_MAGIC_LENGTH, file + STAND_IN_MAGIC_LENGTH, TOX_PASS_SALT_LENGTH) == 0,
              "save %d keeps the salt of the save it loaded", i);
    }
    CHECK((derived_with_salt == 1) && (derived_new_salt == 0), "one derivation for the load and 10 saves, not %d + %d",
          derived_with_salt, derived_new_salt);
    CHECK(compared == 10, "each save compares the passphrase once: %d", compared);
    /* The next start opens what this session saved, with the same passphrase. */
    savedata_key_forget();
    CHECK(savedata_key_decrypt(P, PASSPHRASE_LENGTH, save, SAVE, opened) && (memcmp(opened, plain, PLAIN) == 0),
          "a new session opens the last save");
}

static void a_new_passphrase_derives_once_more_with_a_new_salt_and_wipes_the_old_key(void)
{
    uint8_t file[SAVE];
    uint8_t opened[PLAIN];
    uint8_t save[SAVE];
    older_save(P, PASSPHRASE_LENGTH, file);
    start();
    CHECK(savedata_key_decrypt(P, PASSPHRASE_LENGTH, file, SAVE, opened), "the load opens the save");
    Tox_Pass_Key *const loaded = savedata_key;
    /* A new password, or the heal of init_tox_with_heal: loaded with an older key, saved with the current one. */
    CHECK(savedata_key_encrypt(Q, PASSPHRASE_LENGTH, plain, PLAIN, save), "the save with the new passphrase");
    CHECK(wiped(loaded), "the key of the old passphrase is wiped");
    CHECK(derived_new_salt == 1, "one derivation with a new salt: %d", derived_new_salt);
    CHECK(memcmp(save + STAND_IN_MAGIC_LENGTH, file + STAND_IN_MAGIC_LENGTH, TOX_PASS_SALT_LENGTH) != 0,
          "the new key has a new salt");
    CHECK((savedata_key_passphrase_len == PASSPHRASE_LENGTH)
          && (memcmp(savedata_key_passphrase, Q, PASSPHRASE_LENGTH) == 0)
          && zero(savedata_key_passphrase + PASSPHRASE_LENGTH,
                  sizeof(savedata_key_passphrase) - PASSPHRASE_LENGTH),
          "the copy holds the new passphrase alone");
    for (int i = 0; i < 5; i++)
    {
        CHECK(savedata_key_encrypt(Q, PASSPHRASE_LENGTH, plain, PLAIN, save), "save %d", i);
    }
    CHECK(derived_new_salt == 1, "the saves after it derive nothing: %d", derived_new_salt);
    Tox_Pass_Key *const second = savedata_key;
    uint8_t saved_with_q[SAVE];
    memcpy(saved_with_q, save, SAVE);
    /* A passphrase of another length: the old copy wiped to its last byte. */
    CHECK(savedata_key_encrypt(R, sizeof(R) - 1, plain, PLAIN, save), "the save with a shorter passphrase");
    CHECK(wiped(second), "the key before it is wiped");
    CHECK((savedata_key_passphrase_len == sizeof(R) - 1) && (memcmp(savedata_key_passphrase, R, sizeof(R) - 1) == 0)
          && zero(savedata_key_passphrase + (sizeof(R) - 1), sizeof(savedata_key_passphrase) - (sizeof(R) - 1)),
          "nothing of the longer passphrase is left in the copy");
    /* No key of an old passphrase encrypted the saves of a new one: the old passphrase opens none of them. */
    CHECK(!savedata_key_decrypt(P, PASSPHRASE_LENGTH, saved_with_q, SAVE, opened), "the first passphrase opens no save "
          "of the second");
    CHECK(!savedata_key_decrypt(Q, PASSPHRASE_LENGTH, save, SAVE, opened), "the second opens no save of the third");
    CHECK(savedata_key_decrypt(Q, PASSPHRASE_LENGTH, saved_with_q, SAVE, opened) && (memcmp(opened, plain, PLAIN) == 0),
          "each passphrase opens its own");
}

/* tox_kill, a start that fails, and create_tox before anything: a profile made after another in the same process,
   with the same passphrase, is not saved with the key of the one before. */
static void a_stop_or_a_new_session_wipes_the_key_and_the_next_save_derives_its_own(void)
{
    uint8_t file[SAVE];
    uint8_t opened[PLAIN];
    uint8_t save[SAVE];
    older_save(P, PASSPHRASE_LENGTH, file);
    start();
    CHECK(savedata_key_decrypt(P, PASSPHRASE_LENGTH, file, SAVE, opened), "the load opens the save");
    Tox_Pass_Key *const loaded = savedata_key;
    savedata_key_forget();
    CHECK(nothing_kept(), "a stop keeps no key and no copy");
    CHECK(wiped(loaded), "a stop wipes the key");
    CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, PLAIN, save), "a save after the stop");
    CHECK(derived_new_salt == 1, "a save after a stop derives its key again: %d", derived_new_salt);
    CHECK(memcmp(save + STAND_IN_MAGIC_LENGTH, file + STAND_IN_MAGIC_LENGTH, TOX_PASS_SALT_LENGTH) != 0,
          "with a salt of its own, not the key of the session before");
    savedata_key_forget();
    CHECK(nothing_kept(), "and the next stop wipes that one");
}

/* Delete profile and a new password end the process with System.exit, before the tox thread reaches tox_kill. */
static void a_key_kept_is_wiped_at_exit_too(void)
{
    uint8_t file[SAVE];
    uint8_t opened[PLAIN];
    uint8_t save[SAVE];
    older_save(P, PASSPHRASE_LENGTH, file);
    start();
    CHECK(savedata_key_decrypt(P, PASSPHRASE_LENGTH, file, SAVE, opened), "the load opens the save");
    CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, PLAIN, save), "a save");
    CHECK(at_exit_registered == 1, "one handler at exit for every load and save of the process: %d",
          at_exit_registered);
    Tox_Pass_Key *const loaded = savedata_key;
    CHECK(at_exit_handler != NULL, "a handler at exit");
    if (at_exit_handler != NULL)
    {
        at_exit_handler();
    }
    CHECK(nothing_kept() && wiped(loaded), "exit() wipes the key and the copy of its passphrase");
}

static void a_failed_derivation_keeps_nothing(void)
{
    uint8_t file[SAVE];
    uint8_t opened[PLAIN];
    uint8_t save[SAVE];
    older_save(P, PASSPHRASE_LENGTH, file);
    start();
    CHECK(savedata_key_decrypt(P, PASSPHRASE_LENGTH, file, SAVE, opened), "the load opens the save");
    Tox_Pass_Key *const loaded = savedata_key;
    fail_next_derivation = 1;
    CHECK(!savedata_key_encrypt(Q, PASSPHRASE_LENGTH, plain, PLAIN, save), "no key, no save");
    CHECK(nothing_kept(), "a failed derivation on a save keeps no key and no copy");
    CHECK(wiped(loaded), "and the key before it is wiped");
    fail_next_derivation = 1;
    CHECK(!savedata_key_decrypt(P, PASSPHRASE_LENGTH, file, SAVE, opened), "no key, no load");
    CHECK(nothing_kept(), "a failed derivation on a load keeps no key and no copy");
}

static void a_load_that_does_not_open_keeps_nothing(void)
{
    uint8_t file[SAVE];
    uint8_t opened[PLAIN];
    older_save(P, PASSPHRASE_LENGTH, file);
    start();
    CHECK(savedata_key_decrypt(P, PASSPHRASE_LENGTH, file, SAVE, opened), "the load opens the save");
    Tox_Pass_Key *const loaded = savedata_key;
    CHECK(!savedata_key_decrypt(Q, PASSPHRASE_LENGTH, file, SAVE, opened), "another passphrase does not open it");
    CHECK(nothing_kept(), "a load that does not open keeps no key and no copy");
    CHECK(wiped(loaded), "the key of the load before is wiped");
    CHECK(wiped(&keys[made - 1]), "the key that did not open it is wiped");
    uint8_t plain_file[SAVE];
    memset(plain_file, 0x11, sizeof(plain_file));
    const int derived = derived_with_salt;
    CHECK(!savedata_key_decrypt(P, PASSPHRASE_LENGTH, plain_file, SAVE, opened), "a save with no salt does not open");
    CHECK(derived_with_salt == derived, "and derives nothing");
    CHECK(nothing_kept(), "and keeps nothing");
    CHECK(savedata_key_decrypt(P, PASSPHRASE_LENGTH, file, SAVE, opened), "the load opens the save again");
    Tox_Pass_Key *const again = savedata_key;
    CHECK(!savedata_key_decrypt(P, PASSPHRASE_LENGTH, file, TOX_PASS_ENCRYPTION_EXTRA_LENGTH, opened),
          "a save of %d bytes holds nothing to open", TOX_PASS_ENCRYPTION_EXTRA_LENGTH);
    CHECK(derived_with_salt == derived + 1, "and derives nothing: %d", derived_with_salt - derived - 1);
    CHECK(nothing_kept() && wiped(again), "and keeps nothing, the key before it wiped");
}

static void a_passphrase_is_compared_with_sodium_memcmp_at_equal_length_alone(void)
{
    uint8_t save[SAVE];
    start();
    CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, PLAIN, save), "the first save");
    CHECK(compared == 0, "no key yet, nothing to compare: %d", compared);
    CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, PLAIN, save), "the second save");
    CHECK(compared == 1, "the same length is compared: %d", compared);
    CHECK(savedata_key_encrypt(R, sizeof(R) - 1, plain, PLAIN, save), "a shorter passphrase");
    CHECK(compared == 1, "another length is another passphrase at once: %d", compared);
    CHECK(savedata_key_encrypt(Q, PASSPHRASE_LENGTH, plain, PLAIN, save), "a longer one");
    CHECK(compared == 1, "another length is another passphrase at once: %d", compared);
    CHECK(savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, PLAIN, save), "the same length, other bytes");
    CHECK((compared == 2) && (derived_new_salt == 4), "compared, and another passphrase: %d, %d", compared,
          derived_new_salt);
}

static void a_passphrase_too_long_to_keep_derives_at_each_save(void)
{
    uint8_t save[SAVE];
    uint8_t long_one[KHANDAQ_SAVEDATA_KEY_PASSPHRASE_MAX + 1];
    memset(long_one, 'x', sizeof(long_one));
    start();
    for (int i = 0; i < 3; i++)
    {
        CHECK(savedata_key_encrypt(long_one, sizeof(long_one), plain, PLAIN, save), "save %d", i);
        CHECK(nothing_kept(), "nothing kept after save %d", i);
        CHECK(wiped(&keys[made - 1]), "its key is wiped after save %d", i);
    }
    CHECK(derived_new_salt == 3, "each save derives: %d", derived_new_salt);
}

static volatile int saving;

static void *saves(void *unused)
{
    uint8_t save[SAVE];
    (void)unused;
    for (int i = 0; i < 300; i++)
    {
        if (!savedata_key_encrypt(P, PASSPHRASE_LENGTH, plain, PLAIN, save))
        {
            failures++;
            fprintf(stderr, "FAIL: %s: save %d did not encrypt\n", __func__, i);
        }
    }
    saving = 0;
    return NULL;
}

static void a_stop_waits_for_a_save_under_way(void)
{
    pthread_t saver;
    start();
    encryption_spin = 20000;
    saving = 1;
    if (pthread_create(&saver, NULL, saves, NULL) != 0)
    {
        CHECK(0, "no thread");
        return;
    }
    long stops = 0;
    while (saving)
    {
        savedata_key_forget();
        stops++;
    }
    pthread_join(saver, NULL);
    savedata_key_forget();
    CHECK(!freed_while_in_use, "a stop wiped a key while a save used it (%ld stops)", stops);
    CHECK(!used_after_free, "a save used a key after a stop wiped it (%ld stops)", stops);
    CHECK(nothing_kept(), "the last stop keeps nothing");
    encryption_spin = 0;
}

/*
 * The plaintext of a save holds the Tox secret key: a buffer that held it is wiped with sodium_memzero, all that was
 * allocated for it, before its free, and NULL, a buffer never allocated, is let through.
 */
static void a_plaintext_of_the_save_is_wiped_whole_before_its_free(void)
{
    const size_t allocated = 333;
    uint8_t *const plaintext = malloc(allocated);
    CHECK(plaintext != NULL, "a buffer");
    if (plaintext == NULL)
    {
        return;
    }
    memset(plaintext, 0xA5, allocated);
    const uintptr_t address = (uintptr_t)plaintext;
    const int wipes_before = wipes;
    const int freed_before = blocks_freed;
    const int zero_before = blocks_freed_zero;
    free_checked = allocated;
    savedata_plaintext_free(plaintext, allocated);
    CHECK(blocks_freed == freed_before + 1, "freed once: %d", blocks_freed - freed_before);
    CHECK(blocks_freed_zero == zero_before + 1, "all %lu bytes zero when it was freed", (unsigned long)allocated);
    CHECK((wipes == wipes_before + 1) && (last_wiped == address)
          && (last_wiped_length == allocated),
          "wiped by one sodium_memzero of all that was allocated: %d wipes, %lu bytes", wipes - wipes_before,
          (unsigned long)last_wiped_length);
    savedata_plaintext_free(NULL, allocated);
    CHECK((blocks_freed == freed_before + 1) && (wipes == wipes_before + 1), "NULL: nothing wiped, nothing freed");
    free_checked = 0;
}

int main(void)
{
    for (int i = 0; i < PLAIN; i++)
    {
        plain[i] = (uint8_t)(i * 7 + 3);
    }
    a_load_and_the_saves_after_it_derive_once_with_the_salt_of_the_save();
    a_new_passphrase_derives_once_more_with_a_new_salt_and_wipes_the_old_key();
    a_stop_or_a_new_session_wipes_the_key_and_the_next_save_derives_its_own();
    a_key_kept_is_wiped_at_exit_too();
    a_failed_derivation_keeps_nothing();
    a_load_that_does_not_open_keeps_nothing();
    a_passphrase_is_compared_with_sodium_memcmp_at_equal_length_alone();
    a_passphrase_too_long_to_keep_derives_at_each_save();
    a_stop_waits_for_a_save_under_way();
    a_plaintext_of_the_save_is_wiped_whole_before_its_free();
    if (failures > 0)
    {
        fprintf(stderr, "savedata key: %d checks fail\n", failures);
        return 1;
    }
    printf("savedata key: 10 cases as savedata_key.h should\n");
    return 0;
}
