package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 3.1, 3.3, 5.4, 13.3, F11, F14): the second space's life on this phone:
 * made from the main space (its folder, key.bin and first settings, then its slots), opened by a restart of the process
 * (the handoff), closed by another (its lock), deleted from inside it.
 * <p>
 * Its profile secret (the key of its database, IOCipher container and Tox save) is 32 random bytes written as 64 hex
 * characters, kept only in its key.bin under its SK (5.1). Nothing here logs an id, a path or a secret, and what it
 * logs, only debug builds do (9.11).
 */
final class SpaceKeeper
{
    private static final String TAG = "trifa.SpaceKeeper";
    /** Under files/spaces: a delete under way, finished by the next start of the main space. */
    static final String ERASE_MARKER = "erase";
    /** The secret of a space, as bytes before they are written as hex. */
    static final int SECRET_SIZE = 32;
    /** An imported profile file, sealed under the space's SK until the space first opens (3.1). */
    static final String IMPORT_FILE = "import.bin";
    static final byte[] IMPORT_MAGIC = "KHQSIMP1".getBytes(StandardCharsets.US_ASCII);
    /** The largest profile file taken (as the first start's import). */
    static final long MAX_IMPORT_BYTES = 16L * 1024 * 1024;
    /** Where a picked profile file waits, in the main space's cache, until the space is made or the making ends. */
    static final String IMPORT_STAGING = "space_import.tox";

    /** Where a space's settings are kept, given its database file and its secret (SpaceSettingsDb on the phone). */
    interface Stores
    {
        @NonNull
        SpacePreferences.Store at(@NonNull File database, @NonNull String secret);
    }

    static final Stores DATABASES = SpaceSettingsDb::new;

    private SpaceKeeper()
    {
    }

    // ---- the folders ----

    /** The ids of the second spaces whose folders are under files/spaces (at most one), sorted. */
    @NonNull
    static List<String> ids(@NonNull final File filesDir)
    {
        final String[] names = SpaceRoots.spacesDir(filesDir).list();
        final List<String> out = new ArrayList<>();
        if (names != null)
        {
            for (final String name : names)
            {
                if (Spaces.isId(name) && new File(SpaceRoots.spacesDir(filesDir), name).isDirectory())
                {
                    out.add(name);
                }
            }
        }
        Collections.sort(out);
        return out;
    }

    /** The second space's folders as the lock knows them: whether one is there, and their erasing. */
    @NonNull
    static LockSession.SecondSpace folders(@NonNull final Context context)
    {
        final Context device = Spaces.unwrapped(context);
        return new LockSession.SecondSpace()
        {
            @Override
            public boolean exists()
            {
                return !ids(device.getFilesDir()).isEmpty();
            }

            @Override
            public void erase()
            {
                eraseAll(device);
            }
        };
    }

    /**
     * Every second space's folders erased: files/spaces (its database, IOCipher container, Tox save, key.bin and
     * settings), its caches and temporary copies, its wallpaper photos; biometrics off when they opened it (13.3: not
     * moved to the main space).
     */
    static void eraseAll(@NonNull final Context context)
    {
        final Context device = Spaces.unwrapped(context);
        if (!Spaces.secondLive())
        {
            LockBiometric.forgetOtherTarget(context);
        }
        for (final String id : ids(device.getFilesDir()))
        {
            AppLockHelper.deleteTree(device, SpaceRoots.photosDir(device.getNoBackupFilesDir(), id));
        }
        AppLockHelper.deleteTree(device, SpaceRoots.spacesDir(device.getFilesDir()));
        emptyTemporary(device);
        SpaceNotifications.removeAll(device);
    }

    /** The second space's caches and temporary copies (5.7, 9.9): what no closed space needs. */
    static void emptyTemporary(@NonNull final Context context)
    {
        final Context device = Spaces.unwrapped(context);
        AppLockHelper.deleteTree(device, new File(device.getCacheDir(), Spaces.FOLDER));
        final File external = device.getExternalFilesDir(null);
        if (external != null)
        {
            AppLockHelper.deleteTree(device, new File(external, Spaces.FOLDER));
        }
    }

    // ---- making one (13.3) ----

    /** The settings a new second space starts with (9.2, 9.7, F9, F17): notifications off, Block screenshots on. */
    @NonNull
    static Map<String, Object> firstSettings()
    {
        final Map<String, Object> out = new HashMap<>();
        out.put(NotificationPreference.KEY_LEVEL, NotifyLevel.OFF);
        out.put(ScreenshotGuard.PREF_KEY, true);
        // Its profile needs no first launch: it has no password and its Tox ID is made at its first start.
        out.put("PW_SET_SCREEN_DONE", true);
        out.put(AppLockHelper.PREF_TIMEOUT, AppLockHelper.DEFAULT_TIMEOUT_SEC);
        out.put(AppLockHelper.PREF_TIMEOUT_USER_SET, true);
        return out;
    }

    /**
     * A second space made from the main space (13.3, F11): every older one erased first; then a new id, SK and
     * profile secret, its folder with key.bin and its first settings, and only then its slots in the vault (typed
     * refused by 7.2 leaves no folder). The slot that opens it, or null when anything refused.
     */
    @Nullable
    static LockVault.Slot create(@NonNull final Context context, @NonNull final LockSession session,
                                 @NonNull final LockVault.Primitives primitives, @NonNull final Stores stores,
                                 @NonNull final String typed, @NonNull final byte[] recoveryKey)
    {
        return create(context, session, primitives, stores, typed, recoveryKey, null);
    }

    /**
     * create, with the plain Tox save of an imported profile file (3.1, PRF-01) when imported is given: it goes into
     * the space sealed under its SK (import.bin), never as a plain file, and becomes its savedata.tox at its first
     * opening (openImport); the staged copy goes either way.
     */
    @Nullable
    static LockVault.Slot create(@NonNull final Context context, @NonNull final LockSession session,
                                 @NonNull final LockVault.Primitives primitives, @NonNull final Stores stores,
                                 @NonNull final String typed, @NonNull final byte[] recoveryKey,
                                 @Nullable final File imported)
    {
        try
        {
            return made(context, session, primitives, stores, typed, recoveryKey, imported);
        }
        finally
        {
            if (imported != null)
            {
                // noinspection ResultOfMethodCallIgnored
                imported.delete();
            }
        }
    }

    @Nullable
    private static LockVault.Slot made(@NonNull final Context context, @NonNull final LockSession session,
                                       @NonNull final LockVault.Primitives primitives, @NonNull final Stores stores,
                                       @NonNull final String typed, @NonNull final byte[] recoveryKey,
                                       @Nullable final File imported)
    {
        final Context device = Spaces.unwrapped(context);
        if (session.changeRefusal(typed, 1) != null)
        {
            return null;
        }
        session.second().erase();
        final byte[] id = session.random(Spaces.ID_SIZE);
        final byte[] sk = session.random(LockVault.KEY_SIZE);
        final byte[] secretBytes = session.random(SECRET_SIZE);
        final String secret = hex(secretBytes);
        Arrays.fill(secretBytes, (byte) 0);
        final File dir = SpaceRoots.spaceDir(device.getFilesDir(), Spaces.idText(id));
        try
        {
            final byte[] secretUtf8 = secret.getBytes(StandardCharsets.UTF_8);
            final byte[] keyBin = LockVault.sealProfileSecret(primitives, sk, id,
                                                              primitives.random(LockVault.NONCE_SIZE), secretUtf8);
            Arrays.fill(secretUtf8, (byte) 0);
            if (keyBin == null || !dir.mkdirs() || !writeFile(SpaceRoots.keyFile(dir), keyBin))
            {
                AppLockHelper.deleteTree(device, dir);
                return null;
            }
            if (imported != null && !sealImport(primitives, dir, id, sk, imported))
            {
                AppLockHelper.deleteTree(device, dir);
                return null;
            }
            final SpacePreferences.Store settings = stores.at(SpaceRoots.settingsDb(dir), secret);
            settings.write(defaultPreferences(device), false, firstSettings());
            if (settings instanceof SpaceSettingsDb)
            {
                ((SpaceSettingsDb) settings).close();
            }
            final LockVault.Slot made = session.makeSecond(id, sk, typed, recoveryKey);
            if (made == null)
            {
                AppLockHelper.deleteTree(device, dir);
            }
            return made;
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "create: not made (" + e.getClass().getSimpleName() + ")");
            AppLockHelper.deleteTree(device, dir);
            return null;
        }
        finally
        {
            Arrays.fill(sk, (byte) 0);
        }
    }

    // ---- a profile file imported (3.1, PRF-01) ----

    /** Where a picked profile file waits, in the main space's cache. */
    @NonNull
    static File importStaging(@NonNull final Context context)
    {
        return new File(Spaces.unwrapped(context).getCacheDir(), IMPORT_STAGING);
    }

    /**
     * Whether a profile file's Tox ID is the main space's (3.1: refused, a second space is another account). The main
     * space's key as its start keeps it (the identity anchor), else the one it runs with.
     */
    static boolean sameAsMain(@NonNull final Context context, @Nullable final String toxId)
    {
        if (toxId == null || toxId.length() < 64)
        {
            return false;
        }
        String own = Spaces.devicePreferences(context).getString("kq_own_tox_pubkey", "");
        if (own == null || own.length() < 64)
        {
            own = TRIFAGlobals.global_my_toxid;
        }
        return own != null && own.length() >= 64 && own.substring(0, 64).equalsIgnoreCase(toxId.substring(0, 64));
    }

    private static byte[] importAssociated(@NonNull final byte[] id)
    {
        final byte[] out = Arrays.copyOf(IMPORT_MAGIC, IMPORT_MAGIC.length + id.length);
        System.arraycopy(id, 0, out, IMPORT_MAGIC.length, id.length);
        return out;
    }

    /** The plain save sealed under SK into the space's import.bin: the magic, a nonce, the sealed bytes. */
    private static boolean sealImport(@NonNull final LockVault.Primitives primitives, @NonNull final File dir,
                                      @NonNull final byte[] id, @NonNull final byte[] sk, @NonNull final File imported)
    {
        byte[] plain = null;
        try
        {
            if (!imported.isFile() || imported.length() > MAX_IMPORT_BYTES)
            {
                return false;
            }
            plain = Files.readAllBytes(imported.toPath());
            final byte[] nonce = primitives.random(LockVault.NONCE_SIZE);
            final byte[] sealed = primitives.seal(sk, nonce, plain, importAssociated(id));
            if (sealed == null)
            {
                return false;
            }
            final byte[] out = new byte[IMPORT_MAGIC.length + nonce.length + sealed.length];
            System.arraycopy(IMPORT_MAGIC, 0, out, 0, IMPORT_MAGIC.length);
            System.arraycopy(nonce, 0, out, IMPORT_MAGIC.length, nonce.length);
            System.arraycopy(sealed, 0, out, IMPORT_MAGIC.length + nonce.length, sealed.length);
            return writeFile(new File(dir, IMPORT_FILE), out);
        }
        catch (Exception e)
        {
            return false;
        }
        finally
        {
            if (plain != null)
            {
                Arrays.fill(plain, (byte) 0);
            }
        }
    }

    /**
     * At the second space's first opening, before its Tox save is read: an imported profile file sealed in import.bin
     * becomes its savedata.tox, which the profile then writes again under its own secret, and import.bin goes. True
     * when there was none or it was opened; false when one does not open (it stays, for another try).
     */
    static boolean openImport(@NonNull final File filesDir, @NonNull final LockVault.Primitives primitives,
                              @NonNull final LockVault.Slot slot)
    {
        final File dir = SpaceRoots.spaceDir(filesDir, Spaces.idText(slot.spaceId));
        final File sealedFile = new File(dir, IMPORT_FILE);
        if (!sealedFile.isFile())
        {
            return true;
        }
        byte[] plain = null;
        try
        {
            final byte[] data = Files.readAllBytes(sealedFile.toPath());
            final int head = IMPORT_MAGIC.length + LockVault.NONCE_SIZE;
            if (data.length <= head || !Arrays.equals(Arrays.copyOf(data, IMPORT_MAGIC.length), IMPORT_MAGIC))
            {
                return false;
            }
            plain = primitives.open(slot.sk, Arrays.copyOfRange(data, IMPORT_MAGIC.length, head),
                                    Arrays.copyOfRange(data, head, data.length), importAssociated(slot.spaceId));
            if (plain == null || !writeFile(new File(dir, "savedata.tox"), plain))
            {
                return false;
            }
            // noinspection ResultOfMethodCallIgnored
            sealedFile.delete();
            return true;
        }
        catch (Exception e)
        {
            return false;
        }
        finally
        {
            if (plain != null)
            {
                Arrays.fill(plain, (byte) 0);
            }
        }
    }

    /** The name of the default preferences, the file a space's own settings are kept under. */
    @NonNull
    static String defaultPreferences(@NonNull final Context context)
    {
        return context.getPackageName() + "_preferences";
    }

    // ---- opening one (3.3, F14) ----

    /**
     * The profile secret of the second space whose slot opened (its id and SK), from its key.bin; null when its folder
     * or key.bin is gone or does not open.
     */
    @Nullable
    static String secretOf(@NonNull final File filesDir, @NonNull final LockVault.Primitives primitives,
                           @NonNull final LockVault.Slot slot)
    {
        if (slot.index != 1 || slot.kind != LockVault.KIND_SECOND)
        {
            return null;
        }
        try
        {
            final File keyFile = SpaceRoots.keyFile(SpaceRoots.spaceDir(filesDir, Spaces.idText(slot.spaceId)));
            if (!keyFile.isFile())
            {
                return null;
            }
            final byte[] secret = LockVault.openProfileSecret(primitives, slot.sk, slot.spaceId,
                                                              Files.readAllBytes(keyFile.toPath()));
            if (secret == null)
            {
                return null;
            }
            final String out = new String(secret, StandardCharsets.UTF_8);
            Arrays.fill(secret, (byte) 0);
            return out;
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * The id of the second space whose key.bin opens under sk: the biometric copy holds the slot index and SK only
     * (5.1), and the folder of a space is named by its id; null when none opens.
     */
    @Nullable
    static byte[] idOf(@NonNull final File filesDir, @NonNull final LockVault.Primitives primitives,
                       @NonNull final byte[] sk)
    {
        for (final String id : ids(filesDir))
        {
            final byte[] bytes = Spaces.idBytes(id);
            final LockVault.Slot probe = new LockVault.Slot(1, LockVault.KIND_SECOND, 2, bytes, sk);
            if (secretOf(filesDir, primitives, probe) != null)
            {
                return bytes;
            }
        }
        return null;
    }

    /**
     * At this process's start, before anything of a profile is read (MainApplication.onCreate): the slot a switch left
     * opens the second space, which this process then runs; without one, the main space runs, and what a closed second
     * space left behind goes (its temporary files, a delete cut short, its notifications).
     */
    static void atStart(@NonNull final Context app)
    {
        if (!Spaces.spacesOn)
        {
            return;
        }
        final File lockDir = AppLockHelper.vaultFile(app).getParentFile();
        final LockVault.Slot slot = SpaceHandoff.take(SpaceHandoff.file(lockDir), SpaceHandoff.KEYSTORE,
                                                      LockStateStore.bootId(app), SystemClock.elapsedRealtime());
        if (slot != null)
        {
            final String secret = secretOf(app.getFilesDir(), LockVault.NATIVE, slot);
            final String id = Spaces.idText(slot.spaceId);
            if (secret != null && !openImport(app.getFilesDir(), LockVault.NATIVE, slot))
            {
                HelperGeneric.logI(TAG, "start: the imported profile did not open");
            }
            slot.wipe();
            if (secret != null)
            {
                final File database = SpaceRoots.settingsDb(SpaceRoots.spaceDir(app.getFilesDir(), id));
                Spaces.run(new Spaces.Live(id, secret, DATABASES.at(database, secret)));
                // Its PIN was typed a moment ago in the process before: this one opens unlocked (3.3).
                AppLockHelper.markProcessUnlocked();
                HelperGeneric.logI(TAG, "start: the second space");
                return;
            }
            HelperGeneric.logI(TAG, "start: the handed over space did not open; the main space runs");
        }
        Spaces.runMain();
        if (new File(SpaceRoots.spacesDir(app.getFilesDir()), ERASE_MARKER).exists())
        {
            eraseAll(app);
        }
        emptyTemporary(app);
        // What a second space cut short left on screen (9.2).
        SpaceNotifications.removeAll(app);
    }

    /**
     * The second space opened at the lock (3.3, F14): its slot left in the handoff, then this process ends and a new
     * one starts into it, behind the lock's ground. False, and nothing left, when the handoff could not be written.
     */
    static boolean switchTo(@NonNull final Activity activity, @NonNull final LockVault.Slot slot)
    {
        final Context app = activity.getApplicationContext();
        final boolean left = SpaceHandoff.leave(SpaceHandoff.file(AppLockHelper.vaultFile(app).getParentFile()),
                                                SpaceHandoff.KEYSTORE, LockStateStore.bootId(app),
                                                SystemClock.elapsedRealtime(), slot);
        slot.wipe();
        if (!left)
        {
            return false;
        }
        restart(activity);
        return true;
    }

    /**
     * The second space closes (its lock: by hand, its interval, the screen turning off; 3.3): its settings written,
     * its temporary files and notifications gone, and the process ends; the main space starts again, locked, at once
     * when Khandaq is on screen, else the next time it is opened or a push wakes it.
     */
    static void close(@NonNull final Context context, final boolean inFront)
    {
        if (!Spaces.secondLive())
        {
            return;
        }
        HelperGeneric.logI(TAG, "close: the second space");
        SpacePreferences.flush();
        // Its delivered notifications go with it (9.2); the main space's wakes shown meanwhile stay.
        SpaceNotifications.removeAll(context);
        emptyTemporary(context);
        if (inFront)
        {
            restart(context);
            return;
        }
        // Away from the screen no screen may be started (Android 10 and later): the recent apps lose the space's task,
        // so nothing of it comes back with the next start, and the process ends.
        removeTasks(context);
        stopServices(context);
        System.exit(0);
    }

    /**
     * The app's service stopped before the process ends: a service the process takes with it the system starts again
     * by itself, in a new process with no screen, which then counts Tox as started and never starts it (seen on the
     * emulator, 08.12). Stopped, it is started by the next process's first screen, as at any start.
     */
    static void stopServices(@NonNull final Context context)
    {
        try
        {
            context.getApplicationContext().stopService(new Intent(context.getApplicationContext(),
                                                                    TrifaToxService.class));
        }
        catch (Exception ignored)
        {
        }
    }

    /** The app's tasks taken out of the recent apps. */
    static void removeTasks(@NonNull final Context context)
    {
        try
        {
            final android.app.ActivityManager manager =
                    (android.app.ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager != null)
            {
                for (final android.app.ActivityManager.AppTask task : manager.getAppTasks())
                {
                    task.finishAndRemoveTask();
                }
            }
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * Delete this space (13.3), from inside it, its PIN typed once more: its slots drawn anew (its PIN and recovery
     * key open nothing from then), biometrics off when they opened it, a marker for a delete cut short, then its
     * folders, and the main space starts again, locked. False, and nothing touched, when the vault could not be written.
     */
    static boolean delete(@NonNull final Activity activity, @NonNull final LockSession session)
    {
        if (!Spaces.secondLive() || !session.dropSecond())
        {
            return false;
        }
        final Context app = activity.getApplicationContext();
        if (LockBiometric.opensThisSpace(app))
        {
            LockBiometric.turnOff(app);
        }
        final Context device = Spaces.unwrapped(app);
        try
        {
            final File marker = new File(SpaceRoots.spacesDir(device.getFilesDir()), ERASE_MARKER);
            // noinspection ResultOfMethodCallIgnored
            marker.createNewFile();
        }
        catch (IOException ignored)
        {
        }
        eraseAll(device);
        restart(activity);
        return true;
    }

    /** The process ends and the app starts again from its first screen; what space it runs, its start decides. */
    static void restart(@NonNull final Context context)
    {
        stopServices(context);
        try
        {
            final Intent again = new Intent(context.getApplicationContext(), StartMainActivityWrapper.class);
            again.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            context.startActivity(again);
            if (context instanceof Activity)
            {
                ((Activity) context).overridePendingTransition(0, 0);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "restart: no screen (" + e.getClass().getSimpleName() + ")");
        }
        System.exit(0);
    }

    // ---- helpers ----

    @NonNull
    static String hex(@NonNull final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes)
        {
            out.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
        }
        return out.toString();
    }

    private static boolean writeFile(@NonNull final File target, @NonNull final byte[] bytes)
    {
        final File next = new File(target.getPath() + ".new");
        try (FileOutputStream out = new FileOutputStream(next))
        {
            out.write(bytes);
            out.getFD().sync();
        }
        catch (IOException e)
        {
            return false;
        }
        return next.renameTo(target);
    }
}
