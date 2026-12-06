package com.zoffcc.applications.trifa;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * KHANDAQ (task 18, A2; docs/DESIGN-spaces.md 5.2 to 5.5, 7.2, 11): the lock vault, as the desktop's LockVault and
 * tools/spaces/spaces_reference.py have it, held to the same vectors (tools/spaces/spaces_vectors.json).
 *
 * A file of 456 bytes: a header of 40, then two unlock slots (the main space, the second) and two recovery slots,
 * of 104 bytes each. A PIN or a password opens an unlock slot through Argon2id, the binding of the device and HKDF;
 * a recovery key opens a recovery slot through HKDF alone. An empty slot is 104 random bytes, drawn again whenever
 * another slot is written, so the file looks the same whatever it holds.
 *
 * Pure but for its two seams, {@link Primitives} (libsodium through JNI in the app, another implementation in the
 * JVM tests) and {@link Binder} (the Android Keystore in the app, {@link #NO_BINDING} in the vectors). Every secret
 * it makes in between is wiped once used.
 */
final class LockVault
{
    static final int HEADER_SIZE = 40;
    static final int SLOT_SIZE = 104;
    static final int SLOT_PLAIN = 64;
    static final int VAULT_SIZE = HEADER_SIZE + 4 * SLOT_SIZE;
    static final int SALT_SIZE = 16;
    static final int KEY_SIZE = 32;
    static final int NONCE_SIZE = 24;
    static final int SPACE_ID_SIZE = 16;
    static final byte[] MAGIC = "KHQLOCK1".getBytes(StandardCharsets.US_ASCII);
    static final byte[] KEY_MAGIC = "KHQSKEY1".getBytes(StandardCharsets.US_ASCII);
    static final int VERSION = 1;
    static final int KDF_ARGON2ID = 1;

    /** The binding of a vault (5.3), as byte 34 keeps it. */
    static final int BINDING_NONE = 0;
    static final int BINDING_ANDROID = 1;
    static final int BINDING_APPLE = 2;
    static final int BINDING_WINDOWS = 3;

    /** The input of a vault, as byte 35 keeps it: a PIN of 4 or 6 digits, or a password. */
    static final int FORMAT_PASSWORD = 0;
    static final int FORMAT_FOUR = 4;
    static final int FORMAT_SIX = 6;

    /** The kinds of slot, as their associated data names them. */
    static final byte UNLOCK = 'u';
    static final byte RECOVERY = 'r';
    static final int KIND_MAIN = 1;
    static final int KIND_SECOND = 2;

    /** The KDF's parameters (5.2): 3 passes of 64 MiB; never below 2 and 19 MiB. */
    static final int DEFAULT_PASSES = 3;
    static final int DEFAULT_MEMORY_KIB = 64 * 1024;
    static final int FLOOR_PASSES = 2;
    static final int FLOOR_MEMORY_KIB = 19 * 1024;

    static final int PASSWORD_MIN_LENGTH = 8;
    static final int RECOVERY_KEY_SIZE = 16;
    static final int RECOVERY_TEXT_CHARS = 28;

    private static final byte[] UNLOCK_INFO = "khandaq lock unlock v1".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] RECOVERY_INFO = "khandaq lock recovery v1".getBytes(StandardCharsets.US_ASCII);
    private static final String CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final int[] DIGIT_BLOCKS = {0x0660, 0x06F0, 0xFF10};
    /** Frequent choices the rules of {@link #weakReason} do not catch (7.2). */
    private static final Set<String> COMMON_PINS = new HashSet<>(Arrays.asList(
            "1004", "2000", "2001", "1122", "2580", "0852", "1313",
            "159753", "147258", "258369", "147852", "123321", "112233"));

    /** Argon2id and XChaCha20-Poly1305 (LockCrypto in the app), and random bytes. */
    interface Primitives
    {
        /** 32 bytes of Argon2id v1.3 with p = 1; null when it could not run. */
        byte[] argon2id(byte[] password, byte[] salt, int passes, int memoryKib);

        /** The ciphertext and its 16-byte tag; null when it could not run. */
        byte[] seal(byte[] key, byte[] nonce, byte[] plain, byte[] associated);

        /** The plain text, or null when the tag does not hold. */
        byte[] open(byte[] key, byte[] nonce, byte[] sealed, byte[] associated);

        byte[] random(int size);
    }

    /** Y from X by a binding (5.3). */
    interface Binder
    {
        /** The binding this binder gives, as byte 34 of a vault keeps it. */
        int binding();

        /** Y, 32 bytes; null when the key store refuses, which counts as no answer, never as a wrong PIN. */
        byte[] bind(byte[] x);
    }

    /** No binding: Y = X (5.3, and the vectors). */
    static final Binder NO_BINDING = new Binder()
    {
        @Override
        public int binding()
        {
            return BINDING_NONE;
        }

        @Override
        public byte[] bind(final byte[] x)
        {
            return Arrays.copyOf(x, x.length);
        }
    };

    /** libsodium through the native library, and the platform's SecureRandom. */
    static final Primitives NATIVE = new Primitives()
    {
        private final SecureRandom random = new SecureRandom();

        @Override
        public byte[] argon2id(final byte[] password, final byte[] salt, final int passes, final int memoryKib)
        {
            return LockCrypto.argon2id(password, salt, passes, memoryKib);
        }

        @Override
        public byte[] seal(final byte[] key, final byte[] nonce, final byte[] plain, final byte[] associated)
        {
            return LockCrypto.seal(key, nonce, plain, associated);
        }

        @Override
        public byte[] open(final byte[] key, final byte[] nonce, final byte[] sealed, final byte[] associated)
        {
            return LockCrypto.open(key, nonce, sealed, associated);
        }

        @Override
        public byte[] random(final int size)
        {
            final byte[] out = new byte[size];
            random.nextBytes(out);
            return out;
        }
    };

    private LockVault()
    {
    }

    // ---- what is typed (5.2) ----

    /** The ASCII digit a character stands for in a PIN (ASCII, Arabic-Indic, Extended Arabic-Indic, fullwidth), or 0. */
    static char digitOf(final int code)
    {
        if (code >= '0' && code <= '9')
        {
            return (char) code;
        }
        for (final int zero : DIGIT_BLOCKS)
        {
            if (code >= zero && code <= zero + 9)
            {
                return (char) ('0' + code - zero);
            }
        }
        return 0;
    }

    /** A PIN as the vault reads it: exactly length ASCII digits; null for anything else. length is 4 or 6. */
    static String normalizePin(final CharSequence typed, final int length)
    {
        if (length != FORMAT_FOUR && length != FORMAT_SIX)
        {
            throw new IllegalArgumentException("a PIN has 4 or 6 digits");
        }
        final StringBuilder digits = new StringBuilder(length);
        for (int i = 0; i < typed.length(); )
        {
            final int code = Character.codePointAt(typed, i);
            i += Character.charCount(code);
            final char digit = digitOf(code);
            if (digit == 0)
            {
                return null;
            }
            digits.append(digit);
        }
        return digits.length() == length ? digits.toString() : null;
    }

    /** A password as the KDF reads it: NFC, then UTF-8; nothing trimmed. */
    static byte[] normalizePassword(final String typed)
    {
        return Normalizer.normalize(typed, Normalizer.Form.NFC).getBytes(StandardCharsets.UTF_8);
    }

    /** What the KDF reads for what was typed, in a vault's format; null for a PIN that is not one. */
    static byte[] normalizeInput(final String typed, final int format)
    {
        if (format == FORMAT_PASSWORD)
        {
            return normalizePassword(typed);
        }
        final String pin = normalizePin(typed, format);
        return pin == null ? null : pin.getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * What a person counts as characters, by the reference's rule (spaces_reference.visible_length): marks, a
     * zero-width joiner with what it joins, variation selectors and skin tones are not counted, and two regional
     * indicators make one flag.
     */
    static int visibleLength(final String text)
    {
        int count = 0;
        boolean joined = false;
        boolean flagHalf = false;
        for (int i = 0; i < text.length(); )
        {
            final int code = text.codePointAt(i);
            i += Character.charCount(code);
            if (joined)
            {
                joined = false;
                continue;
            }
            if (code == 0x200D)
            {
                joined = true;
                continue;
            }
            final int type = Character.getType(code);
            if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                || type == Character.COMBINING_SPACING_MARK || (code >= 0xFE00 && code <= 0xFE0F)
                || (code >= 0x1F3FB && code <= 0x1F3FF))
            {
                continue;
            }
            if (code >= 0x1F1E6 && code <= 0x1F1FF)
            {
                flagHalf = !flagHalf;
                if (!flagHalf)
                {
                    continue;
                }
            }
            count++;
        }
        return count;
    }

    /** Why a new password is refused: "empty", "short" or "weak" (no letter or no digit); null when it is accepted. */
    static String passwordProblem(final String text)
    {
        if (text.isEmpty())
        {
            return "empty";
        }
        if (visibleLength(text) < PASSWORD_MIN_LENGTH)
        {
            return "short";
        }
        boolean letter = false;
        boolean digit = false;
        for (int i = 0; i < text.length(); )
        {
            final int code = text.codePointAt(i);
            i += Character.charCount(code);
            letter |= Character.isLetter(code);
            digit |= Character.getType(code) == Character.DECIMAL_DIGIT_NUMBER;
        }
        return letter && digit ? null : "weak";
    }

    /** Why a PIN is refused when it is set (7.2): "repeated", "run", "alternating", "repeated_half", "common", or null. */
    static String weakReason(final String pin)
    {
        if ((pin.length() != FORMAT_FOUR && pin.length() != FORMAT_SIX) || !pin.matches("[0-9]+"))
        {
            throw new IllegalArgumentException("a normalized PIN");
        }
        if (pin.chars().distinct().count() == 1)
        {
            return "repeated";
        }
        final Set<Integer> steps = new HashSet<>();
        for (int i = 1; i < pin.length(); i++)
        {
            steps.add(pin.charAt(i) - pin.charAt(i - 1));
        }
        if (steps.size() == 1 && (steps.contains(1) || steps.contains(-1)))
        {
            return "run";
        }
        boolean alternating = true;
        for (int i = 2; i < pin.length(); i++)
        {
            alternating &= pin.charAt(i) == pin.charAt(i - 2);
        }
        if (alternating)
        {
            return "alternating";
        }
        if (pin.length() == FORMAT_SIX && pin.substring(0, 3).equals(pin.substring(3)))
        {
            return "repeated_half";
        }
        return COMMON_PINS.contains(pin) ? "common" : null;
    }

    // ---- keys (5.5) ----

    /** RFC 5869 with SHA-256, an empty salt (32 zero bytes as the HMAC key) and length bytes out. */
    static byte[] hkdfSha256(final byte[] ikm, final byte[] info, final int length)
    {
        try
        {
            final Mac extract = Mac.getInstance("HmacSHA256");
            extract.init(new SecretKeySpec(new byte[KEY_SIZE], "HmacSHA256"));
            final byte[] prk = extract.doFinal(ikm);
            final Mac expand = Mac.getInstance("HmacSHA256");
            expand.init(new SecretKeySpec(prk, "HmacSHA256"));
            Arrays.fill(prk, (byte) 0);
            final byte[] out = new byte[length];
            byte[] block = new byte[0];
            int written = 0;
            for (int counter = 1; written < length; counter++)
            {
                expand.update(block);
                expand.update(info);
                expand.update((byte) counter);
                final byte[] next = expand.doFinal();
                Arrays.fill(block, (byte) 0);
                block = next;
                final int take = Math.min(block.length, length - written);
                System.arraycopy(block, 0, out, written, take);
                written += take;
            }
            Arrays.fill(block, (byte) 0);
            return out;
        }
        catch (GeneralSecurityException e)
        {
            throw new IllegalStateException("HMAC-SHA256 is part of every Android", e);
        }
    }

    static byte[] unlockKey(final byte[] y, final int index)
    {
        return hkdfSha256(y, withIndex(UNLOCK_INFO, index), KEY_SIZE);
    }

    static byte[] recoverySlotKey(final byte[] recoveryKey, final int index)
    {
        return hkdfSha256(recoveryKey, withIndex(RECOVERY_INFO, index), KEY_SIZE);
    }

    private static byte[] withIndex(final byte[] info, final int index)
    {
        final byte[] out = Arrays.copyOf(info, info.length + 1);
        out[info.length] = (byte) index;
        return out;
    }

    // ---- the header (5.4) ----

    static final class Header
    {
        final int passes;
        final int memoryKib;
        final byte[] salt;
        final int binding;
        final int format;

        Header(final int passes, final int memoryKib, final byte[] salt, final int binding, final int format)
        {
            this.passes = passes;
            this.memoryKib = memoryKib;
            this.salt = salt;
            this.binding = binding;
            this.format = format;
        }
    }

    static byte[] headerBytes(final Header header)
    {
        if (header.salt.length != SALT_SIZE
            || (header.format != FORMAT_PASSWORD && header.format != FORMAT_FOUR && header.format != FORMAT_SIX))
        {
            throw new IllegalArgumentException("vault header");
        }
        final byte[] out = new byte[HEADER_SIZE];
        System.arraycopy(MAGIC, 0, out, 0, MAGIC.length);
        out[8] = VERSION;
        out[9] = KDF_ARGON2ID;
        putInt(out, 10, header.passes);
        putInt(out, 14, header.memoryKib);
        System.arraycopy(header.salt, 0, out, 18, SALT_SIZE);
        out[34] = (byte) header.binding;
        out[35] = (byte) header.format;
        return out;
    }

    /** The header of a vault this version reads; null for any other file. */
    static Header readHeader(final byte[] vault)
    {
        if (vault == null || vault.length != VAULT_SIZE || !startsWith(vault, MAGIC) || vault[8] != VERSION
            || vault[9] != KDF_ARGON2ID)
        {
            return null;
        }
        final long passes = getInt(vault, 10);
        final long memoryKib = getInt(vault, 14);
        final int format = vault[35] & 0xFF;
        if ((format != FORMAT_PASSWORD && format != FORMAT_FOUR && format != FORMAT_SIX) || vault[36] != 0
            || vault[37] != 0 || vault[38] != 0 || vault[39] != 0 || passes < 1 || memoryKib < 8
            || passes > Integer.MAX_VALUE || memoryKib > Integer.MAX_VALUE)
        {
            return null;
        }
        return new Header((int) passes, (int) memoryKib, Arrays.copyOfRange(vault, 18, 34), vault[34] & 0xFF,
                          format);
    }

    // ---- slots (5.4) ----

    /** What a slot holds, and which slot it is. */
    static final class Slot
    {
        final int index;
        final int kind;
        final int level;
        final byte[] spaceId;
        final byte[] sk;

        Slot(final int index, final int kind, final int level, final byte[] spaceId, final byte[] sk)
        {
            this.index = index;
            this.kind = kind;
            this.level = level;
            this.spaceId = spaceId;
            this.sk = sk;
        }

        /** The space's key overwritten, once it has been handed on. */
        void wipe()
        {
            Arrays.fill(sk, (byte) 0);
        }
    }

    static int slotOffset(final byte kind, final int index)
    {
        return HEADER_SIZE + SLOT_SIZE * ((kind == UNLOCK ? 0 : 2) + index);
    }

    static byte[] slotAssociated(final byte[] header, final byte kind, final int index)
    {
        final byte[] out = Arrays.copyOf(header, HEADER_SIZE + 2);
        out[HEADER_SIZE] = kind;
        out[HEADER_SIZE + 1] = (byte) index;
        return out;
    }

    static byte[] slotPlain(final int kind, final int level, final byte[] spaceId, final byte[] sk)
    {
        if ((kind != KIND_MAIN && kind != KIND_SECOND) || (level != 1 && level != 2) || spaceId.length != SPACE_ID_SIZE
            || sk.length != KEY_SIZE)
        {
            throw new IllegalArgumentException("slot contents");
        }
        final byte[] out = new byte[SLOT_PLAIN];
        out[0] = (byte) kind;
        out[1] = (byte) level;
        System.arraycopy(spaceId, 0, out, 4, SPACE_ID_SIZE);
        System.arraycopy(sk, 0, out, 20, KEY_SIZE);
        return out;
    }

    /** A sealed slot of 104 bytes: the nonce, then the slot's contents under key. */
    static byte[] sealSlot(final Primitives primitives, final byte[] header, final byte kind, final int index,
                           final byte[] key, final byte[] nonce, final byte[] plain)
    {
        final byte[] sealed = primitives.seal(key, nonce, plain, slotAssociated(header, kind, index));
        if (sealed == null || NONCE_SIZE + sealed.length != SLOT_SIZE)
        {
            return null;
        }
        final byte[] out = Arrays.copyOf(nonce, SLOT_SIZE);
        System.arraycopy(sealed, 0, out, NONCE_SIZE, sealed.length);
        return out;
    }

    /** The slot as it opens under key; null when it does not, or holds what its index may not. */
    static Slot openSlot(final Primitives primitives, final byte[] vault, final byte kind, final int index,
                         final byte[] key)
    {
        final int at = slotOffset(kind, index);
        final byte[] plain = primitives.open(key, Arrays.copyOfRange(vault, at, at + NONCE_SIZE),
                                             Arrays.copyOfRange(vault, at + NONCE_SIZE, at + SLOT_SIZE),
                                             slotAssociated(vault, kind, index));
        if (plain == null)
        {
            return null;
        }
        try
        {
            if (plain.length != SLOT_PLAIN || (plain[0] != KIND_MAIN && plain[0] != KIND_SECOND)
                || (plain[1] != 1 && plain[1] != 2) || plain[2] != 0 || plain[3] != 0)
            {
                return null;
            }
            for (int i = 52; i < SLOT_PLAIN; i++)
            {
                if (plain[i] != 0)
                {
                    return null;
                }
            }
            // The slot of the main space holds the main space, and the other the second.
            if (plain[0] != (index == 0 ? KIND_MAIN : KIND_SECOND))
            {
                return null;
            }
            return new Slot(index, plain[0], plain[1], Arrays.copyOfRange(plain, 4, 20),
                            Arrays.copyOfRange(plain, 20, 52));
        }
        finally
        {
            Arrays.fill(plain, (byte) 0);
        }
    }

    // ---- unlocking (5.5) ----

    /** Both unlock slots tried with Y, in their order, whatever the first gives. */
    static Slot unlockWithY(final Primitives primitives, final byte[] vault, final byte[] y)
    {
        final byte[] k0 = unlockKey(y, 0);
        final byte[] k1 = unlockKey(y, 1);
        try
        {
            final Slot a = openSlot(primitives, vault, UNLOCK, 0, k0);
            final Slot b = openSlot(primitives, vault, UNLOCK, 1, k1);
            if (a != null)
            {
                if (b != null)
                {
                    b.wipe();
                }
                return a;
            }
            return b;
        }
        finally
        {
            Arrays.fill(k0, (byte) 0);
            Arrays.fill(k1, (byte) 0);
        }
    }

    /**
     * An attempt with what was typed: normalized by the vault's format, Argon2id, the binding, then both unlock
     * slots. Null for a wrong input, a vault this version does not read, or a binding this binder does not give. The
     * work up to the answer is the same for every input of the format.
     */
    static Slot unlock(final Primitives primitives, final Binder binder, final byte[] vault, final String typed)
    {
        final Header header = readHeader(vault);
        if (header == null || header.binding != binder.binding())
        {
            return null;
        }
        final byte[] input = normalizeInput(typed, header.format);
        if (input == null)
        {
            return null;
        }
        final byte[] x = primitives.argon2id(input, header.salt, header.passes, header.memoryKib);
        Arrays.fill(input, (byte) 0);
        if (x == null)
        {
            return null;
        }
        final byte[] y = binder.bind(x);
        Arrays.fill(x, (byte) 0);
        if (y == null)
        {
            return null;
        }
        try
        {
            return unlockWithY(primitives, vault, y);
        }
        finally
        {
            Arrays.fill(y, (byte) 0);
        }
    }

    /** Both recovery slots tried with a recovery key, without Argon2id and without binding. */
    static Slot unlockWithRecovery(final Primitives primitives, final byte[] vault, final byte[] recoveryKey)
    {
        if (readHeader(vault) == null || recoveryKey.length != RECOVERY_KEY_SIZE)
        {
            return null;
        }
        final byte[] r0 = recoverySlotKey(recoveryKey, 0);
        final byte[] r1 = recoverySlotKey(recoveryKey, 1);
        try
        {
            final Slot a = openSlot(primitives, vault, RECOVERY, 0, r0);
            final Slot b = openSlot(primitives, vault, RECOVERY, 1, r1);
            if (a != null)
            {
                if (b != null)
                {
                    b.wipe();
                }
                return a;
            }
            return b;
        }
        finally
        {
            Arrays.fill(r0, (byte) 0);
            Arrays.fill(r1, (byte) 0);
        }
    }

    /**
     * Whether typed may become the PIN of slotIndex: "weak" (7.2) when it is a weak PIN, "opens_other" when it opens
     * the other slot, null when it may. The person sees the same words for both.
     */
    static String setRefusal(final Primitives primitives, final Binder binder, final byte[] vault, final String typed,
                             final int slotIndex)
    {
        final Header header = readHeader(vault);
        if (header == null)
        {
            return null;
        }
        if (header.format != FORMAT_PASSWORD)
        {
            final String pin = normalizePin(typed, header.format);
            if (pin != null && weakReason(pin) != null)
            {
                return "weak";
            }
        }
        final Slot opened = unlock(primitives, binder, vault, typed);
        if (opened == null)
        {
            return null;
        }
        final int index = opened.index;
        opened.wipe();
        return index != slotIndex ? "opens_other" : null;
    }

    /**
     * A whole vault from its header and its four slots, in the order unlock 0, unlock 1, recovery 0, recovery 1; a
     * slot given as null is 104 new random bytes.
     */
    static byte[] buildVault(final Primitives primitives, final byte[] header, final byte[][] slots)
    {
        if (header.length != HEADER_SIZE || slots.length != 4)
        {
            throw new IllegalArgumentException("a header and four slots");
        }
        final byte[] out = Arrays.copyOf(header, VAULT_SIZE);
        for (int i = 0; i < 4; i++)
        {
            final byte[] slot = slots[i] != null ? slots[i] : primitives.random(SLOT_SIZE);
            if (slot.length != SLOT_SIZE)
            {
                throw new IllegalArgumentException("a slot is 104 bytes");
            }
            System.arraycopy(slot, 0, out, HEADER_SIZE + i * SLOT_SIZE, SLOT_SIZE);
        }
        return out;
    }

    // ---- key.bin (5.4) ----

    /** KHQSKEY1, a 24-byte nonce, then the profile secret under SK with KHQSKEY1 and the space id bound to it. */
    static byte[] sealProfileSecret(final Primitives primitives, final byte[] sk, final byte[] spaceId,
                                    final byte[] nonce, final byte[] secret)
    {
        final byte[] sealed = primitives.seal(sk, nonce, secret, keyAssociated(spaceId));
        if (sealed == null)
        {
            return null;
        }
        final byte[] out = new byte[KEY_MAGIC.length + NONCE_SIZE + sealed.length];
        System.arraycopy(KEY_MAGIC, 0, out, 0, KEY_MAGIC.length);
        System.arraycopy(nonce, 0, out, KEY_MAGIC.length, NONCE_SIZE);
        System.arraycopy(sealed, 0, out, KEY_MAGIC.length + NONCE_SIZE, sealed.length);
        return out;
    }

    /** The profile secret of key.bin, or null when it is not one or does not open under SK. */
    static byte[] openProfileSecret(final Primitives primitives, final byte[] sk, final byte[] spaceId,
                                    final byte[] data)
    {
        if (data == null || data.length < KEY_MAGIC.length + NONCE_SIZE + 16 || !startsWith(data, KEY_MAGIC))
        {
            return null;
        }
        return primitives.open(sk, Arrays.copyOfRange(data, KEY_MAGIC.length, KEY_MAGIC.length + NONCE_SIZE),
                               Arrays.copyOfRange(data, KEY_MAGIC.length + NONCE_SIZE, data.length),
                               keyAssociated(spaceId));
    }

    private static byte[] keyAssociated(final byte[] spaceId)
    {
        final byte[] out = Arrays.copyOf(KEY_MAGIC, KEY_MAGIC.length + spaceId.length);
        System.arraycopy(spaceId, 0, out, KEY_MAGIC.length, spaceId.length);
        return out;
    }

    // ---- the recovery key as text (11) ----

    private static int recoveryCheck(final byte[] key)
    {
        try
        {
            return MessageDigest.getInstance("SHA-256").digest(key)[0] & 0xFF;
        }
        catch (GeneralSecurityException e)
        {
            throw new IllegalStateException("SHA-256 is part of every Android", e);
        }
    }

    /**
     * 16 bytes and their check byte as 28 characters of Crockford base32 (the last 4 bits zero), in seven groups of
     * four joined by "-".
     */
    static String recoveryText(final byte[] key)
    {
        if (key.length != RECOVERY_KEY_SIZE)
        {
            throw new IllegalArgumentException("a recovery key is 16 bytes");
        }
        // 17 bytes and 4 zero bits: 140 bits, read 5 at a time from the left.
        final byte[] bits = Arrays.copyOf(key, RECOVERY_KEY_SIZE + 2);
        bits[RECOVERY_KEY_SIZE] = (byte) recoveryCheck(key);
        final StringBuilder text = new StringBuilder(RECOVERY_TEXT_CHARS + 6);
        for (int i = 0; i < RECOVERY_TEXT_CHARS; i++)
        {
            if (i > 0 && i % 4 == 0)
            {
                text.append('-');
            }
            text.append(CROCKFORD.charAt(fiveBits(bits, 5 * i)));
        }
        return text.toString();
    }

    private static int fiveBits(final byte[] bytes, final int bitOffset)
    {
        int value = 0;
        for (int b = 0; b < 5; b++)
        {
            final int bit = bitOffset + b;
            value = (value << 1) | ((bytes[bit / 8] >> (7 - bit % 8)) & 1);
        }
        return value;
    }

    /** Why a typed recovery key does not read, or null when it does (see {@link #readRecovery}). */
    static String recoveryProblem(final String typed)
    {
        return readRecoveryOrWhy(typed, null);
    }

    /**
     * A recovery key read from what was typed: case, white space and "-" ignored, O read as 0, I and L as 1, and the
     * digits of 5.2 as ASCII digits; null when it does not read (a wrong length, character or check).
     */
    static byte[] readRecovery(final String typed)
    {
        final byte[][] key = new byte[1][];
        return readRecoveryOrWhy(typed, key) == null ? key[0] : null;
    }

    private static String readRecoveryOrWhy(final String typed, final byte[][] key)
    {
        final StringBuilder chars = new StringBuilder(RECOVERY_TEXT_CHARS);
        for (int i = 0; i < typed.length(); )
        {
            final int code = typed.codePointAt(i);
            i += Character.charCount(code);
            if (code == '-' || Character.isWhitespace(code))
            {
                continue;
            }
            final char digit = digitOf(code);
            if (digit != 0)
            {
                chars.append(digit);
                continue;
            }
            int upper = Character.toUpperCase(code);
            if (upper > 0x7F)
            {
                return "character";
            }
            if (upper == 'O')
            {
                upper = '0';
            }
            else if (upper == 'I' || upper == 'L')
            {
                upper = '1';
            }
            if (CROCKFORD.indexOf(upper) < 0)
            {
                return "character";
            }
            chars.append((char) upper);
        }
        if (chars.length() != RECOVERY_TEXT_CHARS)
        {
            return "length";
        }
        final byte[] bits = new byte[RECOVERY_KEY_SIZE + 2];
        for (int i = 0; i < RECOVERY_TEXT_CHARS; i++)
        {
            final int value = CROCKFORD.indexOf(chars.charAt(i));
            for (int b = 0; b < 5; b++)
            {
                if (((value >> (4 - b)) & 1) != 0)
                {
                    final int bit = 5 * i + b;
                    bits[bit / 8] |= (byte) (1 << (7 - bit % 8));
                }
            }
        }
        if ((bits[RECOVERY_KEY_SIZE + 1] & 0xF0) != 0)
        {
            return "check";
        }
        final byte[] read = Arrays.copyOf(bits, RECOVERY_KEY_SIZE);
        if (recoveryCheck(read) != (bits[RECOVERY_KEY_SIZE] & 0xFF))
        {
            return "check";
        }
        if (key != null)
        {
            key[0] = read;
        }
        return null;
    }

    // ---- bytes ----

    private static boolean startsWith(final byte[] data, final byte[] prefix)
    {
        if (data.length < prefix.length)
        {
            return false;
        }
        for (int i = 0; i < prefix.length; i++)
        {
            if (data[i] != prefix[i])
            {
                return false;
            }
        }
        return true;
    }

    private static void putInt(final byte[] out, final int at, final int value)
    {
        out[at] = (byte) (value >>> 24);
        out[at + 1] = (byte) (value >>> 16);
        out[at + 2] = (byte) (value >>> 8);
        out[at + 3] = (byte) value;
    }

    private static long getInt(final byte[] in, final int at)
    {
        return ((long) (in[at] & 0xFF) << 24) | ((in[at + 1] & 0xFF) << 16) | ((in[at + 2] & 0xFF) << 8)
               | (in[at + 3] & 0xFF);
    }
}
