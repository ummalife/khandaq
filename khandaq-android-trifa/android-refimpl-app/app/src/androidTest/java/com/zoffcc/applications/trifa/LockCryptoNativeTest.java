package com.zoffcc.applications.trifa;

import android.os.SystemClock;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 18, A1; docs/DESIGN-spaces.md 5.2, 15): the two primitives of the lock vault, from the native library,
 * held to the vectors every client shares (tools/spaces/spaces_vectors.json, packed into this test's assets).
 *
 * What is proven here, on an emulator or a device:
 *   - the three bridges resolve from Java (their JNI names and signatures);
 *   - Argon2id gives the vectors' X for every case, the vault's own parameters (64 MiB, 3 passes) among them, so this
 *     platform derives the same keys as the desktop and the reference;
 *   - XChaCha20-Poly1305 seals to the vectors' bytes and opens them back; a changed byte of the text, the tag, the
 *     associated data, the nonce or the key opens nothing, and leaves no plain text behind;
 *   - every bridge fails closed on a malformed argument.
 * It also says in the log how long Argon2id takes at the vault's parameters, the measure A1 asks for.
 */
@RunWith(AndroidJUnit4.class)
public class LockCryptoNativeTest
{
    private static final String TAG = "LockCryptoNativeTest";
    private static JSONObject vectors;

    @BeforeClass
    public static void loadNativeLibraryAndVectors() throws Exception
    {
        System.loadLibrary("jni-c-toxcore");
        final InputStream in =
                InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("spaces_vectors.json");
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; )
        {
            bytes.write(buffer, 0, n);
        }
        in.close();
        vectors = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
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

    @Test
    public void argon2idGivesTheSharedVectors() throws Exception
    {
        final JSONArray cases = vectors.getJSONArray("kdf");
        assertTrue(cases.length() > 0);
        for (int i = 0; i < cases.length(); i++)
        {
            final JSONObject c = cases.getJSONObject(i);
            assertEquals(1, c.getInt("p"));
            assertEquals(32, c.getInt("length"));
            final long started = SystemClock.elapsedRealtime();
            final byte[] x = LockCrypto.argon2id(unhex(c.getString("password")), unhex(c.getString("salt")),
                                                 c.getInt("t"), c.getInt("m"));
            final long took = SystemClock.elapsedRealtime() - started;
            assertNotNull("case " + i, x);
            assertArrayEquals("case " + i, unhex(c.getString("x")), x);
            if (c.getInt("m") == LockCrypto.DEFAULT_MEMORY_KIB && c.getInt("t") == LockCrypto.DEFAULT_PASSES)
            {
                Log.i(TAG, "Argon2id at 64 MiB and 3 passes took " + took + " ms on this device");
            }
        }
    }

    @Test
    public void xchachaSealsAndOpensTheSharedVectors() throws Exception
    {
        final JSONArray cases = vectors.getJSONArray("aead");
        assertTrue(cases.length() > 0);
        for (int i = 0; i < cases.length(); i++)
        {
            final JSONObject c = cases.getJSONObject(i);
            final byte[] key = unhex(c.getString("key"));
            final byte[] nonce = unhex(c.getString("nonce"));
            final byte[] plain = unhex(c.getString("plain"));
            final byte[] associated = unhex(c.getString("associated"));
            final byte[] sealed = unhex(c.getString("sealed"));
            assertArrayEquals("seal " + i, sealed, LockCrypto.seal(key, nonce, plain, associated));
            assertArrayEquals("open " + i, plain, LockCrypto.open(key, nonce, sealed, associated));
        }
    }

    @Test
    public void aChangedByteOpensNothing() throws Exception
    {
        final JSONObject c = vectors.getJSONArray("aead").getJSONObject(1);
        final byte[] key = unhex(c.getString("key"));
        final byte[] nonce = unhex(c.getString("nonce"));
        final byte[] associated = unhex(c.getString("associated"));
        final byte[] sealed = unhex(c.getString("sealed"));
        for (final int at : new int[]{0, sealed.length / 2, sealed.length - 1})
        {
            final byte[] changed = Arrays.copyOf(sealed, sealed.length);
            changed[at] ^= 1;
            assertNull("sealed byte " + at, LockCrypto.open(key, nonce, changed, associated));
        }
        final byte[] otherAssociated = Arrays.copyOf(associated, associated.length + 1);
        assertNull(LockCrypto.open(key, nonce, sealed, otherAssociated));
        final byte[] otherNonce = Arrays.copyOf(nonce, nonce.length);
        otherNonce[0] ^= 1;
        assertNull(LockCrypto.open(key, otherNonce, sealed, associated));
        final byte[] otherKey = Arrays.copyOf(key, key.length);
        otherKey[31] ^= 1;
        assertNull(LockCrypto.open(otherKey, nonce, sealed, associated));
    }

    @Test
    public void theBridgesFailClosed()
    {
        final byte[] salt = new byte[LockCrypto.SALT_BYTES];
        final byte[] out = new byte[32];
        Arrays.fill(out, (byte) 7);
        // A salt of the wrong length, a password longer than its array, passes or memory out of range.
        assertEquals(-1, MainActivity.khandaq_argon2id(new byte[]{1}, 1, new byte[15], 1, 8, out));
        assertEquals(-1, MainActivity.khandaq_argon2id(new byte[]{1}, 2, salt, 1, 8, out));
        assertEquals(-1, MainActivity.khandaq_argon2id(new byte[]{1}, 1, salt, 0, 8, out));
        assertEquals(-1, MainActivity.khandaq_argon2id(new byte[]{1}, 1, salt, 1, 7, out));
        assertEquals(-1, MainActivity.khandaq_argon2id(new byte[]{1}, 1, salt, 1, 8, new byte[8]));
        assertEquals(-1, MainActivity.khandaq_argon2id(null, 0, salt, 1, 8, out));

        final byte[] key = new byte[LockCrypto.KEY_BYTES];
        final byte[] nonce = new byte[LockCrypto.NONCE_BYTES];
        final byte[] plain = new byte[4];
        // A sealed buffer that is not plain + 16, a short key, a plain length beyond its array.
        assertEquals(-1, MainActivity.khandaq_xchacha_seal(key, nonce, plain, 4, new byte[0], 0, new byte[19]));
        assertEquals(-1, MainActivity.khandaq_xchacha_seal(new byte[31], nonce, plain, 4, new byte[0], 0,
                                                           new byte[20]));
        assertEquals(-1, MainActivity.khandaq_xchacha_seal(key, nonce, plain, 5, new byte[0], 0, new byte[21]));
        // Opening: too short to hold a tag, a plain buffer of the wrong length, a tag that does not hold.
        assertEquals(-1, MainActivity.khandaq_xchacha_open(key, nonce, new byte[15], 15, new byte[0], 0,
                                                           new byte[0]));
        assertEquals(-1, MainActivity.khandaq_xchacha_open(key, nonce, new byte[20], 20, new byte[0], 0,
                                                           new byte[5]));
        final byte[] opened = new byte[4];
        Arrays.fill(opened, (byte) 7);
        assertEquals(-1, MainActivity.khandaq_xchacha_open(key, nonce, new byte[20], 20, new byte[0], 0, opened));
        assertArrayEquals(new byte[4], opened);
        try
        {
            LockCrypto.seal(key, new byte[12], plain, new byte[0]);
            fail("a nonce of 12 bytes was taken");
        }
        catch (final IllegalArgumentException expected)
        {
            // refused before the native code
        }
    }
}
