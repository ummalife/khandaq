/*
 * KHANDAQ (task 48, PWR-03): the key of the Tox profile's save is derived once a session, as iOS (OCTToxEncryptSave)
 * and the desktop (toxencrypt.cpp) do. tox_pass_encrypt derived it again at every save, with a new salt: scrypt with
 * 16 MiB, 64 of the 65 ms of a save on a computer, where the key kept saves 16 KiB in 0.05 ms (savedata_key_compat_test
 * --bench), on the tox thread between two of its tox_iterate calls. The load now derives the key with the salt of the
 * save (tox_get_salt) and keeps it, and the saves of the session encrypt with it (tox_pass_key_encrypt). A passphrase
 * that is not the key's, a new password or a save healed from an older key, derives a new key with a new salt, and
 * the old one is wiped. The file is as before, magic, salt, nonce and MAC: tox_pass_decrypt opens it, and its nonce
 * is new at every save (test/savedata_key_compat_test.c).
 *
 * The key and the copy of its passphrase live here alone, under one mutex with every use of the key, so that a stop
 * waits for a save under way. Both are wiped when the passphrase changes, when a derivation or a load fails, when a
 * session starts (create_tox), when tox stops or does not start, and at exit(): Delete profile and a new password end
 * the process with System.exit right after the log out, before the tox thread reaches tox_kill. The copy is wiped with
 * sodium_memzero, the key by tox_pass_key_free, whose crypto_memzero is sodium_memzero. A passphrase is compared with
 * sodium_memcmp, and only at equal length. Nothing of them goes to the log, not even a length
 * (test/savedata_key_test.c, ToxProfileKeyOnceTest).
 *
 * The plaintext of the save holds the Tox secret key: savedata_plaintext_free wipes a buffer that held it, all that was
 * allocated for it, with sodium_memzero before its free (create_tox after tox_new, update_savedata_file after the
 * encryption, export_savedata_file_unsecure after the write).
 *
 * The includer includes <tox/toxencryptsave.h> and <sodium.h> first: jni-c-toxcore.c, and the tests.
 */
#ifndef KHANDAQ_SAVEDATA_KEY_H
#define KHANDAQ_SAVEDATA_KEY_H

#include <pthread.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

/* The passphrase is the 64 hex digits of a SHA-256. A longer one is not kept: each of its saves derives a key. */
#define KHANDAQ_SAVEDATA_KEY_PASSPHRASE_MAX 256

static pthread_mutex_t savedata_key_mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_once_t savedata_key_exit_once = PTHREAD_ONCE_INIT;
static Tox_Pass_Key *savedata_key = NULL;
static uint8_t savedata_key_passphrase[KHANDAQ_SAVEDATA_KEY_PASSPHRASE_MAX];
static size_t savedata_key_passphrase_len = 0;

/* Under the mutex: the key and the copy of its passphrase wiped. */
static void savedata_key_drop_locked(void)
{
    if (savedata_key != NULL)
    {
        tox_pass_key_free(savedata_key);
        savedata_key = NULL;
    }
    sodium_memzero(savedata_key_passphrase, sizeof(savedata_key_passphrase));
    savedata_key_passphrase_len = 0;
}

/* Under the mutex: whether the key is passphrase's. A length that differs is another passphrase at once. */
static bool savedata_key_is_for_locked(const uint8_t *passphrase, size_t passphrase_len)
{
    if ((savedata_key == NULL) || (passphrase_len == 0) || (passphrase_len != savedata_key_passphrase_len))
    {
        return false;
    }
    return sodium_memcmp(savedata_key_passphrase, passphrase, passphrase_len) == 0;
}

/* Under the mutex: key becomes the session's, for passphrase; one too long to keep is wiped instead. */
static void savedata_key_keep_locked(Tox_Pass_Key *key, const uint8_t *passphrase, size_t passphrase_len)
{
    savedata_key_drop_locked();
    if ((passphrase_len == 0) || (passphrase_len > sizeof(savedata_key_passphrase)))
    {
        tox_pass_key_free(key);
        return;
    }
    memcpy(savedata_key_passphrase, passphrase, passphrase_len);
    savedata_key_passphrase_len = passphrase_len;
    savedata_key = key;
}

/*
 * When a session starts, when tox stops or does not start, and at exit(): the key of the session and the copy of its
 * passphrase wiped, after a save under way.
 */
static void savedata_key_forget(void)
{
    pthread_mutex_lock(&savedata_key_mutex);
    savedata_key_drop_locked();
    pthread_mutex_unlock(&savedata_key_mutex);
}

/* Once a process, before its first key: savedata_key_forget at exit() as well. */
static void savedata_key_forget_at_exit(void)
{
    (void)atexit(savedata_key_forget);
}

/*
 * Opens the save ciphertext[0, ciphertext_len) into plaintext, ciphertext_len - TOX_PASS_ENCRYPTION_EXTRA_LENGTH
 * bytes, with a key derived from passphrase and the salt of the save, and keeps that key for the saves of the
 * session. False, with no key kept, when the save is too short to hold anything, has no salt, no key could be derived
 * or the save does not open.
 */
static bool savedata_key_decrypt(const uint8_t *passphrase, size_t passphrase_len, const uint8_t *ciphertext,
                                 size_t ciphertext_len, uint8_t *plaintext)
{
    bool opened = false;
    uint8_t salt[TOX_PASS_SALT_LENGTH];
    pthread_once(&savedata_key_exit_once, savedata_key_forget_at_exit);
    pthread_mutex_lock(&savedata_key_mutex);
    savedata_key_drop_locked();
    if ((ciphertext_len > TOX_PASS_ENCRYPTION_EXTRA_LENGTH) && tox_get_salt(ciphertext, salt, NULL))
    {
        Tox_Pass_Key *const key = tox_pass_key_derive_with_salt(passphrase, passphrase_len, salt, NULL);
        if (key != NULL)
        {
            opened = tox_pass_key_decrypt(key, ciphertext, ciphertext_len, plaintext, NULL);
            if (opened)
            {
                savedata_key_keep_locked(key, passphrase, passphrase_len);
            }
            else
            {
                tox_pass_key_free(key);
            }
        }
    }
    sodium_memzero(salt, sizeof(salt));
    pthread_mutex_unlock(&savedata_key_mutex);
    return opened;
}

/*
 * Encrypts the save plaintext[0, plaintext_len) into ciphertext, plaintext_len + TOX_PASS_ENCRYPTION_EXTRA_LENGTH
 * bytes, with the key of the session when it is passphrase's, else with a key derived with a new salt, which becomes
 * the session's. False when no key could be derived or the encryption failed.
 */
static bool savedata_key_encrypt(const uint8_t *passphrase, size_t passphrase_len, const uint8_t *plaintext,
                                 size_t plaintext_len, uint8_t *ciphertext)
{
    bool encrypted = false;
    pthread_once(&savedata_key_exit_once, savedata_key_forget_at_exit);
    pthread_mutex_lock(&savedata_key_mutex);
    if (savedata_key_is_for_locked(passphrase, passphrase_len))
    {
        encrypted = tox_pass_key_encrypt(savedata_key, plaintext, plaintext_len, ciphertext, NULL);
    }
    else
    {
        savedata_key_drop_locked();
        Tox_Pass_Key *const key = tox_pass_key_derive(passphrase, passphrase_len, NULL);
        if (key != NULL)
        {
            encrypted = tox_pass_key_encrypt(key, plaintext, plaintext_len, ciphertext, NULL);
            savedata_key_keep_locked(key, passphrase, passphrase_len);
        }
    }
    pthread_mutex_unlock(&savedata_key_mutex);
    return encrypted;
}

/*
 * Frees a buffer that held the plaintext of the save, wiped first with sodium_memzero: allocated is what was allocated
 * for it, not what is left of the save in it, which Only my nodes cuts in place and leaves the rest behind its end.
 * NULL, a buffer that was never allocated, is let through.
 */
static void savedata_plaintext_free(void *plaintext, size_t allocated)
{
    if (plaintext != NULL)
    {
        sodium_memzero(plaintext, allocated);
        free(plaintext);
    }
}

#endif
