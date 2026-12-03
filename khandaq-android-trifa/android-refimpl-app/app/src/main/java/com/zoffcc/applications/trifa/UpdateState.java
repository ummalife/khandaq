package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;

/**
 * KHANDAQ (task 15): what the update check keeps, apart from the profile (docs/UPDATES.md sections 5 and 10): a
 * SharedPreferences file of its own and the last verified manifest with its signature in files/update-manifest.
 * Clearing it never touches the profile, the history, the contacts, the settings or the keys, and the app's backup
 * is off, so the rollout seed never leaves the device. It is never logged.
 *
 * <p>Kept: the 32 random bytes of the rollout (seed), the highest serial verified (serial) and when it was last
 * fetched (fetchedAt), the last check that went through (lastCheck), the last one that failed since and how long the
 * next automatic one waits for it (failedAt, retryAfter: the process of a phone starts again often, and the wait of
 * a failure holds across its starts), per channel the highest build a verified manifest showed (seen.CHANNEL) and the
 * one Later was last pressed for with its end (later.CHANNEL, "build until"), and the switch of the automatic checks
 * (auto, on by default).
 */
final class UpdateState
{
    static final String PREFS = "khandaq_update";
    static final String CACHE_DIR = "update-manifest";
    static final String CACHE_NAME = "khandaq-update.json";
    static final String CACHE_SIGNATURE = CACHE_NAME + ".sig";
    static final int SEED_SIZE = 32;

    private static final String SEED = "seed";
    private static final String SERIAL = "serial";
    private static final String FETCHED_AT = "fetchedAt";
    private static final String LAST_CHECK = "lastCheck";
    private static final String FAILED_AT = "failedAt";
    private static final String RETRY_AFTER = "retryAfter";
    private static final String SEEN = "seen.";
    private static final String LATER = "later.";
    private static final String AUTO = "auto";

    private final SharedPreferences prefs;
    private final File cacheDir;

    UpdateState(final Context context)
    {
        this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), new File(context.getFilesDir(), CACHE_DIR));
    }

    UpdateState(final SharedPreferences prefs, final File cacheDir)
    {
        this.prefs = prefs;
        this.cacheDir = cacheDir;
    }

    /** The install's own random bytes for the rollout, made the first time they are asked for. */
    byte[] seed()
    {
        final byte[] kept = fromHex(prefs.getString(SEED, null));
        if (kept != null && kept.length == SEED_SIZE)
        {
            return kept;
        }
        final byte[] made = new byte[SEED_SIZE];
        new SecureRandom().nextBytes(made);
        prefs.edit().putString(SEED, toHex(made)).commit();
        return made;
    }

    /** The highest serial verified before; 0 for none. */
    long serial()
    {
        return prefs.getLong(SERIAL, 0L);
    }

    /** When the file of serial() was last fetched and verified; -1 for never. */
    long fetchedAt()
    {
        return prefs.getLong(FETCHED_AT, -1L);
    }

    /** When the last check went through; -1 for never. */
    long lastCheck()
    {
        return prefs.getLong(LAST_CHECK, -1L);
    }

    /** When a check last failed after the last one that went through; -1 for none. */
    long failedAt()
    {
        return prefs.getLong(FAILED_AT, -1L);
    }

    /** How long, in seconds, the next automatic check waits after failedAt(); 0 for no failure. */
    long retryAfter()
    {
        return prefs.getLong(RETRY_AFTER, 0L);
    }

    void failed(final long when, final long wait)
    {
        prefs.edit().putLong(FAILED_AT, when).putLong(RETRY_AFTER, wait).apply();
    }

    /** The highest build of this channel a verified manifest showed, as text; null for none. */
    String seen(final String channel)
    {
        return prefs.getString(SEEN + channel, null);
    }

    /** Later for the channel: "build until", or null. */
    String later(final String channel)
    {
        return prefs.getString(LATER + channel, null);
    }

    void setLater(final String channel, final String axis, final long until)
    {
        prefs.edit().putString(LATER + channel, axis + " " + until).apply();
    }

    boolean auto()
    {
        return prefs.getBoolean(AUTO, true);
    }

    void setAuto(final boolean on)
    {
        prefs.edit().putBoolean(AUTO, on).apply();
    }

    /** A check went through at when: the file of serial is the one held, and seen is the highest of the channel. */
    void kept(final long serial, final long when, final String channel, final String seen)
    {
        final SharedPreferences.Editor edit = prefs.edit().putLong(SERIAL, serial).putLong(FETCHED_AT, when)
                                                   .putLong(LAST_CHECK, when).remove(FAILED_AT)
                                                   .remove(RETRY_AFTER);
        if (channel != null && seen != null)
        {
            edit.putString(SEEN + channel, seen);
        }
        edit.apply();
    }

    /** The kept manifest and its signature, or null when either is missing or over its limit. */
    byte[][] readCache()
    {
        final byte[] manifest = readSmall(new File(cacheDir, CACHE_NAME), UpdatePolicy.MANIFEST_LIMIT);
        final byte[] signature = readSmall(new File(cacheDir, CACHE_SIGNATURE), UpdatePolicy.SIGNATURE_LIMIT);
        return manifest == null || signature == null ? null : new byte[][]{manifest, signature};
    }

    /** True when there is something in the cache, kept whole or not. */
    boolean hasCache()
    {
        return new File(cacheDir, CACHE_NAME).exists() || new File(cacheDir, CACHE_SIGNATURE).exists();
    }

    /** Keeps a verified manifest; the signature last, so a file without its own is dropped at the next start. */
    boolean writeCache(final byte[] manifest, final byte[] signature)
    {
        if (!cacheDir.isDirectory() && !cacheDir.mkdirs())
        {
            return false;
        }
        return writeSmall(new File(cacheDir, CACHE_NAME), manifest)
               && writeSmall(new File(cacheDir, CACHE_SIGNATURE), signature);
    }

    void dropCache()
    {
        // The signature first: a manifest left alone is never taken for a verified one.
        new File(cacheDir, CACHE_SIGNATURE).delete();
        new File(cacheDir, CACHE_NAME).delete();
    }

    private static byte[] readSmall(final File file, final int limit)
    {
        if (!file.isFile() || file.length() > limit)
        {
            return null;
        }
        try (InputStream in = new FileInputStream(file))
        {
            final ByteArrayOutputStream out = new ByteArrayOutputStream((int) file.length());
            final byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) > 0)
            {
                if (out.size() + read > limit)
                {
                    return null;
                }
                out.write(chunk, 0, read);
            }
            return out.toByteArray();
        }
        catch (IOException e)
        {
            return null;
        }
    }

    /** Through a file beside it and a rename, so a half-written file never stands under the name. */
    private static boolean writeSmall(final File file, final byte[] data)
    {
        final File part = new File(file.getParentFile(), file.getName() + ".part");
        try (FileOutputStream out = new FileOutputStream(part))
        {
            out.write(data);
            out.getFD().sync();
        }
        catch (IOException e)
        {
            part.delete();
            return false;
        }
        if (!part.renameTo(file))
        {
            part.delete();
            return false;
        }
        return true;
    }

    static String toHex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes)
        {
            out.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return out.toString();
    }

    static byte[] fromHex(final String hex)
    {
        if (hex == null || hex.length() % 2 != 0)
        {
            return null;
        }
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            final int high = Character.digit(hex.charAt(2 * i), 16);
            final int low = Character.digit(hex.charAt(2 * i + 1), 16);
            if (high < 0 || low < 0)
            {
                return null;
            }
            out[i] = (byte) ((high << 4) | low);
        }
        return out;
    }
}
