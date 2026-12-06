package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A2; docs/DESIGN-spaces.md 5.2 to 5.5, 7.2, 11, 15): the lock vault against the cases every client
 * reads, where the repository keeps them (tools/spaces/spaces_vectors.json), as the desktop's lockvault_test does.
 * The primitives are LockVaultTestPrimitives here (the native library does not load in the JVM); the vectors' kdf and
 * aead cases hold those to libsodium's answers first.
 */
public class LockVaultTest
{
    private static JsonObject vectors;
    private static final LockVault.Primitives PRIMITIVES = new LockVaultTestPrimitives();

    @BeforeClass
    public static void readVectors() throws Exception
    {
        vectors = JsonParser.parseString(new String(Files.readAllBytes(
                new File("../../../tools/spaces/spaces_vectors.json").toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    private static byte[] unhex(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static JsonArray cases(final String name)
    {
        return vectors.getAsJsonArray(name);
    }

    private static JsonObject vaultNamed(final String name)
    {
        return vectors.getAsJsonObject("vaults").getAsJsonObject(name);
    }

    private static byte[] vaultBytes(final String name)
    {
        return unhex(vaultNamed(name).get("bytes").getAsString());
    }

    private static String stringOrNull(final JsonElement element)
    {
        return element == null || element.isJsonNull() ? null : element.getAsString();
    }

    /** The slot the vectors expect to open is the slot that opened, with what the vault's spaces say it holds. */
    private static void assertOpened(final String name, final String vault, final JsonElement slot,
                                     final LockVault.Slot opened)
    {
        if (slot.isJsonNull())
        {
            assertNull(name, opened);
            return;
        }
        assertNotNull(name, opened);
        assertEquals(name, slot.getAsInt(), opened.index);
        final JsonObject space = vaultNamed(vault).getAsJsonObject("spaces").getAsJsonObject(slot.getAsString());
        assertEquals(name, space.get("kind").getAsInt(), opened.kind);
        assertEquals(name, space.get("level").getAsInt(), opened.level);
        assertArrayEquals(name, unhex(space.get("space").getAsString()), opened.spaceId);
        assertArrayEquals(name, unhex(space.get("sk").getAsString()), opened.sk);
    }

    @Test
    public void the_primitives_of_these_tests_give_libsodiums_answers()
    {
        for (final JsonElement element : cases("kdf"))
        {
            final JsonObject c = element.getAsJsonObject();
            if (c.get("m").getAsInt() > 8192)
            {
                continue; // the 64 MiB cases run on a device, in LockCryptoNativeTest
            }
            assertArrayEquals(unhex(c.get("x").getAsString()),
                              PRIMITIVES.argon2id(unhex(c.get("password").getAsString()),
                                                  unhex(c.get("salt").getAsString()), c.get("t").getAsInt(),
                                                  c.get("m").getAsInt()));
        }
        for (final JsonElement element : cases("aead"))
        {
            final JsonObject c = element.getAsJsonObject();
            final byte[] key = unhex(c.get("key").getAsString());
            final byte[] nonce = unhex(c.get("nonce").getAsString());
            final byte[] associated = unhex(c.get("associated").getAsString());
            final byte[] sealed = unhex(c.get("sealed").getAsString());
            assertArrayEquals(sealed, PRIMITIVES.seal(key, nonce, unhex(c.get("plain").getAsString()), associated));
            assertArrayEquals(unhex(c.get("plain").getAsString()), PRIMITIVES.open(key, nonce, sealed, associated));
        }
    }

    @Test
    public void a_pin_reads_as_ascii_digits_and_a_password_as_nfc_utf8()
    {
        for (final JsonElement element : cases("normalize"))
        {
            final JsonObject c = element.getAsJsonObject();
            assertEquals(c.get("typed").getAsString(), stringOrNull(c.get("pin")),
                         LockVault.normalizePin(c.get("typed").getAsString(), c.get("length").getAsInt()));
        }
        for (final JsonElement element : cases("passwords"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String typed = c.get("typed").getAsString();
            assertArrayEquals(typed, unhex(c.get("utf8").getAsString()), LockVault.normalizePassword(typed));
            assertEquals(typed, stringOrNull(c.get("problem")), LockVault.passwordProblem(typed));
        }
    }

    @Test
    public void weak_pins_are_refused_for_their_reason()
    {
        for (final JsonElement element : cases("weak"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String pin = c.get("pin").getAsString();
            final String reason = LockVault.weakReason(pin);
            assertEquals(pin, stringOrNull(c.get("reason")), reason);
            assertEquals(pin, c.get("refused").getAsBoolean(), reason != null);
        }
    }

    @Test
    public void hkdf_gives_the_keys_of_the_slots()
    {
        for (final JsonElement element : cases("hkdf"))
        {
            final JsonObject c = element.getAsJsonObject();
            final byte[] ikm = unhex(c.get("ikm").getAsString());
            final byte[] okm = unhex(c.get("okm").getAsString());
            // RFC 5869's case 3 too: an empty salt and info, 42 bytes.
            assertArrayEquals(okm, LockVault.hkdfSha256(ikm, unhex(c.get("info").getAsString()), okm.length));
            if ("unlock".equals(c.get("label").getAsString()))
            {
                assertArrayEquals(okm, LockVault.unlockKey(ikm, c.get("index").getAsInt()));
            }
            else if ("recovery".equals(c.get("label").getAsString()))
            {
                assertArrayEquals(okm, LockVault.recoverySlotKey(ikm, c.get("index").getAsInt()));
            }
        }
    }

    @Test
    public void every_vault_reads_as_its_header_says()
    {
        for (final String name : new String[]{"four", "six", "password"})
        {
            final JsonObject v = vaultNamed(name);
            final byte[] bytes = vaultBytes(name);
            assertEquals(name, LockVault.VAULT_SIZE, bytes.length);
            final LockVault.Header header = LockVault.readHeader(bytes);
            assertNotNull(name, header);
            assertEquals(name, v.get("t").getAsInt(), header.passes);
            assertEquals(name, v.get("m").getAsInt(), header.memoryKib);
            assertEquals(name, v.get("format").getAsInt(), header.format);
            assertEquals(name, LockVault.BINDING_NONE, header.binding);
            // The header writes back to the same 40 bytes.
            assertArrayEquals(name, Arrays.copyOf(bytes, LockVault.HEADER_SIZE), LockVault.headerBytes(header));
        }
    }

    @Test
    public void a_pin_or_a_password_opens_its_slot_and_nothing_else()
    {
        for (final JsonElement element : cases("unlock"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String vault = c.get("vault").getAsString();
            final String typed = c.get("typed").getAsString();
            assertOpened(vault + " " + typed, vault, c.get("slot"),
                         LockVault.unlock(PRIMITIVES, LockVault.NO_BINDING, vaultBytes(vault), typed));
        }
    }

    @Test
    public void a_recovery_key_opens_its_recovery_slot()
    {
        for (final JsonElement element : cases("recovery_unlock"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String vault = c.get("vault").getAsString();
            final String text = c.get("text").getAsString();
            final byte[] key = LockVault.readRecovery(text);
            final LockVault.Slot opened =
                    key == null ? null : LockVault.unlockWithRecovery(PRIMITIVES, vaultBytes(vault), key);
            assertOpened(vault + " " + text, vault, c.get("slot"), opened);
        }
    }

    @Test
    public void a_pin_that_is_weak_or_opens_the_other_slot_is_not_set()
    {
        for (final JsonElement element : cases("set_pin"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String vault = c.get("vault").getAsString();
            final String typed = c.get("typed").getAsString();
            final String refusal = LockVault.setRefusal(PRIMITIVES, LockVault.NO_BINDING, vaultBytes(vault), typed,
                                                        c.get("slot").getAsInt());
            assertEquals(vault + " " + typed, stringOrNull(c.get("reason")), refusal);
            assertEquals(vault + " " + typed, c.get("refused").getAsBoolean(), refusal != null);
        }
    }

    @Test
    public void a_changed_byte_of_the_vault_opens_nothing()
    {
        for (final JsonElement element : cases("tampered"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String vault = c.get("vault").getAsString();
            final byte[] bytes = vaultBytes(vault);
            bytes[c.get("offset").getAsInt()] = (byte) c.get("value").getAsInt();
            assertOpened(c.get("why").getAsString(), vault, c.get("slot"),
                         LockVault.unlock(PRIMITIVES, LockVault.NO_BINDING, bytes, c.get("typed").getAsString()));
        }
    }

    @Test
    public void the_profile_secret_seals_into_key_bin_and_opens_back()
    {
        for (final JsonElement element : cases("key_bin"))
        {
            final JsonObject c = element.getAsJsonObject();
            final byte[] sk = unhex(c.get("sk").getAsString());
            final byte[] space = unhex(c.get("space").getAsString());
            final byte[] secret = unhex(c.get("secret").getAsString());
            final byte[] file = unhex(c.get("file").getAsString());
            assertArrayEquals(file, LockVault.sealProfileSecret(PRIMITIVES, sk, space,
                                                                unhex(c.get("nonce").getAsString()), secret));
            assertArrayEquals(secret, LockVault.openProfileSecret(PRIMITIVES, sk, space, file));
            final byte[] otherSpace = Arrays.copyOf(space, space.length);
            otherSpace[0] ^= 1;
            assertNull(LockVault.openProfileSecret(PRIMITIVES, sk, otherSpace, file));
        }
    }

    @Test
    public void a_recovery_key_writes_and_reads_as_its_text()
    {
        for (final JsonElement element : cases("recovery_key"))
        {
            final JsonObject c = element.getAsJsonObject();
            final byte[] key = unhex(c.get("key").getAsString());
            assertEquals(c.get("text").getAsString(), LockVault.recoveryText(key));
            for (final JsonElement read : c.getAsJsonArray("reads"))
            {
                final JsonObject r = read.getAsJsonObject();
                final String typed = r.get("typed").getAsString();
                final String why = stringOrNull(r.get("why"));
                assertEquals(typed, why, LockVault.recoveryProblem(typed));
                if (why == null)
                {
                    assertArrayEquals(typed, unhex(r.get("key").getAsString()), LockVault.readRecovery(typed));
                }
                else
                {
                    assertNull(typed, LockVault.readRecovery(typed));
                }
            }
        }
    }

    /**
     * A header this version does not read is no vault, whatever its slots would say: each field out of range, the
     * reserved bytes too, which the slots' associated data would also catch.
     */
    @Test
    public void a_header_out_of_its_ranges_is_no_vault()
    {
        final byte[] six = vaultBytes("six");
        final int[][] changes = {{8, 2}, {9, 2}, {35, 5}, {36, 1}, {39, 1}, {10, 0}, {11, 0}, {12, 0}, {13, 0}};
        for (final int[] change : changes)
        {
            final byte[] changed = Arrays.copyOf(six, six.length);
            changed[change[0]] = (byte) change[1];
            if (change[0] >= 10 && change[0] <= 13)
            {
                Arrays.fill(changed, 10, 14, (byte) 0); // t = 0
            }
            assertNull("byte " + change[0], LockVault.readHeader(changed));
        }
        final byte[] smallMemory = Arrays.copyOf(six, six.length);
        Arrays.fill(smallMemory, 14, 18, (byte) 0);
        smallMemory[17] = 7;
        assertNull("m below 8 KiB", LockVault.readHeader(smallMemory));
        assertNull("another size", LockVault.readHeader(Arrays.copyOf(six, six.length - 1)));
        assertNotNull(LockVault.readHeader(six));
    }

    /** A slot opens only with the kind of its index: the second space's slot never gives the main space, nor back. */
    @Test
    public void a_slot_holding_the_other_kind_opens_nothing()
    {
        final byte[] salt = PRIMITIVES.random(LockVault.SALT_SIZE);
        final byte[] header = LockVault.headerBytes(
                new LockVault.Header(1, 64, salt, LockVault.BINDING_NONE, LockVault.FORMAT_SIX));
        final byte[] x = PRIMITIVES.argon2id("582039".getBytes(StandardCharsets.US_ASCII), salt, 1, 64);
        final byte[] sk = PRIMITIVES.random(LockVault.KEY_SIZE);
        final byte[] mainInSecond = LockVault.sealSlot(PRIMITIVES, header, LockVault.UNLOCK, 1,
                LockVault.unlockKey(x, 1), PRIMITIVES.random(LockVault.NONCE_SIZE),
                LockVault.slotPlain(LockVault.KIND_MAIN, 1, new byte[LockVault.SPACE_ID_SIZE], sk));
        final byte[] secondInMain = LockVault.sealSlot(PRIMITIVES, header, LockVault.UNLOCK, 0,
                LockVault.unlockKey(x, 0), PRIMITIVES.random(LockVault.NONCE_SIZE),
                LockVault.slotPlain(LockVault.KIND_SECOND, 2, PRIMITIVES.random(LockVault.SPACE_ID_SIZE), sk));
        assertNull(LockVault.unlock(PRIMITIVES, LockVault.NO_BINDING,
                                    LockVault.buildVault(PRIMITIVES, header, new byte[][]{null, mainInSecond, null, null}),
                                    "582039"));
        assertNull(LockVault.unlock(PRIMITIVES, LockVault.NO_BINDING,
                                    LockVault.buildVault(PRIMITIVES, header, new byte[][]{secondInMain, null, null, null}),
                                    "582039"));
    }

    /**
     * A vault bound to a key store opens only through that binding: slots sealed with Y = X under a header that says
     * "Android Keystore" do not open without the key store, though Y = X would open them.
     */
    @Test
    public void a_bound_vault_does_not_open_without_its_binding()
    {
        final byte[] salt = PRIMITIVES.random(LockVault.SALT_SIZE);
        final byte[] header = LockVault.headerBytes(
                new LockVault.Header(1, 64, salt, LockVault.BINDING_ANDROID, LockVault.FORMAT_SIX));
        final byte[] x = PRIMITIVES.argon2id("582039".getBytes(StandardCharsets.US_ASCII), salt, 1, 64);
        final byte[] unlock0 = LockVault.sealSlot(PRIMITIVES, header, LockVault.UNLOCK, 0, LockVault.unlockKey(x, 0),
                PRIMITIVES.random(LockVault.NONCE_SIZE),
                LockVault.slotPlain(LockVault.KIND_MAIN, 1, new byte[LockVault.SPACE_ID_SIZE],
                                    PRIMITIVES.random(LockVault.KEY_SIZE)));
        final byte[] vault = LockVault.buildVault(PRIMITIVES, header, new byte[][]{unlock0, null, null, null});
        assertNull(LockVault.unlock(PRIMITIVES, LockVault.NO_BINDING, vault, "582039"));
        // The same Y through a binder that says it is the key store's: then it opens, so the refusal above is the
        // binding's.
        final LockVault.Binder asIfTheKeyStore = new LockVault.Binder()
        {
            @Override
            public int binding()
            {
                return LockVault.BINDING_ANDROID;
            }

            @Override
            public byte[] bind(final byte[] input)
            {
                return Arrays.copyOf(input, input.length);
            }
        };
        assertNotNull(LockVault.unlock(PRIMITIVES, asIfTheKeyStore, vault, "582039"));
    }

    /** A vault built here opens with its PIN and its recovery key, and its empty slots are random every time. */
    @Test
    public void a_vault_made_here_opens_and_its_empty_slots_change_on_every_write()
    {
        final byte[] salt = PRIMITIVES.random(LockVault.SALT_SIZE);
        final byte[] header = LockVault.headerBytes(
                new LockVault.Header(1, 64, salt, LockVault.BINDING_NONE, LockVault.FORMAT_SIX));
        final byte[] sk = PRIMITIVES.random(LockVault.KEY_SIZE);
        final byte[] plain = LockVault.slotPlain(LockVault.KIND_MAIN, 1, new byte[LockVault.SPACE_ID_SIZE], sk);
        final byte[] x = PRIMITIVES.argon2id("582039".getBytes(StandardCharsets.US_ASCII), salt, 1, 64);
        final byte[] unlock0 = LockVault.sealSlot(PRIMITIVES, header, LockVault.UNLOCK, 0, LockVault.unlockKey(x, 0),
                                                  PRIMITIVES.random(LockVault.NONCE_SIZE), plain);
        final byte[] recovery = PRIMITIVES.random(LockVault.RECOVERY_KEY_SIZE);
        final byte[] recovery0 = LockVault.sealSlot(PRIMITIVES, header, LockVault.RECOVERY, 0,
                                                    LockVault.recoverySlotKey(recovery, 0),
                                                    PRIMITIVES.random(LockVault.NONCE_SIZE), plain);
        final byte[] first = LockVault.buildVault(PRIMITIVES, header, new byte[][]{unlock0, null, recovery0, null});
        final byte[] second = LockVault.buildVault(PRIMITIVES, header, new byte[][]{unlock0, null, recovery0, null});
        assertEquals(LockVault.VAULT_SIZE, first.length);
        final LockVault.Slot opened = LockVault.unlock(PRIMITIVES, LockVault.NO_BINDING, first, "582039");
        assertNotNull(opened);
        assertArrayEquals(sk, opened.sk);
        assertNull(LockVault.unlock(PRIMITIVES, LockVault.NO_BINDING, first, "582038"));
        final LockVault.Slot recovered = LockVault.unlockWithRecovery(
                PRIMITIVES, first, LockVault.readRecovery(LockVault.recoveryText(recovery)));
        assertNotNull(recovered);
        assertArrayEquals(sk, recovered.sk);
        // The second unlock slot is filler, drawn anew on each write.
        final int at = LockVault.slotOffset(LockVault.UNLOCK, 1);
        assertTrue(!Arrays.equals(Arrays.copyOfRange(first, at, at + LockVault.SLOT_SIZE),
                                  Arrays.copyOfRange(second, at, at + LockVault.SLOT_SIZE)));
        // A vault of another binding does not open with no binding: Y would come from the key store.
        final byte[] bound = Arrays.copyOf(first, first.length);
        bound[34] = (byte) LockVault.BINDING_ANDROID;
        assertNull(LockVault.unlock(PRIMITIVES, LockVault.NO_BINDING, bound, "582039"));
    }
}
