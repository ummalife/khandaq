package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Base64;
import android.view.View;
import android.widget.Toast;

import androidx.preference.PreferenceManager;

import org.khandaq.messenger.R;

import java.io.File;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import static com.zoffcc.applications.trifa.TRIFAGlobals.PREF__DB_secrect_key__user_hash;

/**
 * KHANDAQ (Profile → Детали): optional app lock. When enabled, the app asks to unlock again after
 * it has been in the background longer than the configured timeout, and on every screen of a fresh
 * process until the user has authenticated (audit #8 — process death is "left the app").
 * Enforcement is additive — it reuses the existing, tested unlock screens (PinActivity, and the
 * legacy CheckPasswordActivity on the warm path of PIN-less profiles) and never touches the
 * keystore / DB-key flow, so it cannot lock the user out beyond the normal password gate.
 */
public class AppLockHelper
{
    // KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 13.1): whether the lock is on, erasing after ten, the PIN record of
    // the builds before and an erase under way belong to the device (Spaces.devicePreferences); the interval to each
    // space, in its own preferences.
    static final String PREF_ENABLED = "PREF__app_lock_enabled";
    static final String PREF_TIMEOUT = "PREF__app_lock_timeout_sec";
    // KHANDAQ PIN: a LOCAL UI gate only. This SHA-256(salt+pin) hash never touches DB encryption /
    // DbSecretKeyStorage — the DB still opens with its own key; the PIN merely covers the UI.
    // KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 14): the record of the builds before the lock vault. With the vault
    // on (LOCK_VAULT) no PIN is written here: the first right entry of this PIN makes the vault (LockSession) and
    // removes the record. With it off, as until now, this record is the lock.
    static final String PREF_PIN_HASH = "PREF__app_lock_pin_hash";
    static final String PREF_PIN_SALT = "PREF__app_lock_pin_salt";

    /**
     * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 14, 17): whether this build uses the lock vault: new locks, the
     * move of the old PIN into a vault, and Change the PIN. It was off until the way back came: a binding key the
     * Keystore loses (a screen lock removed or changed on some phones, a restore, a bug of the phone) would have left
     * the person nothing but clearing the app's data. A11 brings the recovery key and Forgot PIN, and turns it on.
     * With it off (the JVM tests only), the PIN record above is the lock, as before, and its tries wait as section 6
     * says. A constant of the build, not a setting.
     */
    static final boolean LOCK_VAULT = true;
    /** LOCK_VAULT, which only the device tests change, for their own process. */
    static volatile boolean vaultOn = LOCK_VAULT;

    /**
     * KHANDAQ (task 18, A11; docs/DESIGN-spaces.md 6, 13.1): erase after ten wrong tries in a row, a setting of the
     * device, off by default (F13: no erasing without the person's own setting).
     */
    static final String PREF_ERASE_AFTER_TEN = "PREF__lock_erase_after_ten";
    /**
     * Erase everything is under way (DESIGN-spaces.md 11, 13.3): written with the default preferences cleared in one
     * commit, before the lock goes; the next start finishes the erase before anything of the profile is read, and
     * this goes last.
     */
    static final String PREF_ERASE_PENDING = "PREF__erase_everything_pending";

    private static int started_count = 0;
    private static long backgrounded_at_ms = 0L;
    // KHANDAQ (security, 05.12.2026): when the app left by the clock that counts deep sleep and cannot be set
    // (SystemClock.elapsedRealtime). The wall clock alone was read: set back an hour while the app was away, it said the
    // timeout had not passed, and the app opened without the PIN (awayPastTimeout).
    private static long backgrounded_at_elapsed_ms = 0L;
    private static boolean was_backgrounded = false;
    // KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 9.4): the app left, and no screen of it has started since but a
    // call's or the crash screen (isCallOrCrash). Such a screen comes by itself and is no return of the person: it
    // neither consumes the absence nor, as it goes, starts a new one, so the next screen of the app counts the absence
    // from the first leave. Main thread only.
    private static boolean away = false;
    // KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): the app's returns from an absence past its interval,
    // counted as the person is back (the end of away), on whatever screen. A page of the lock keeps the count it last
    // saw: a step it took after the lock's check before such an absence is no longer answered for
    // (PinActivity.AwayWatch). Main thread only.
    private static int long_leaves = 0;
    // KHANDAQ (audit #8): the lock was armed only on a foreground TRANSITION, so a COLD process start
    // (reboot, force-stop, OEM low-memory kill, or a process that so far existed only for the service /
    // push-wake) walked straight into content — a notification tap can land on MessageListActivity and
    // CheckPasswordActivity auto-unlocks a still logged-in session. A static is exactly the right
    // storage: it resets with the process, i.e. "this process has never been unlocked".
    // NOT a one-shot: a startup burst starts more than one activity (notification chat, share target,
    // deep link), and the second one must not sail through behind the first. Cleared only by a real
    // authentication — see markProcessUnlocked().
    private static volatile boolean process_unlocked = false;
    // KHANDAQ (audit #8, round 3): "an unlock screen is currently up / owed". process_unlocked alone
    // answers "has this process EVER been unlocked", which is the wrong question on a WARM process —
    // the service keeps us alive, so the app is normally unlocked-but-backgrounded, and after the
    // background gate fires the flag is still true while the PIN screen is waiting. Anything that
    // reveals content (further activity starts, the deferred notification chat-open) must key off
    // this instead. Cleared only by a real authentication — see markProcessUnlocked().
    private static volatile boolean gate_raised = false;
    // KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md §4): the screens the gate raised the PIN over, whose content
    // stays hidden until the PIN is in (hideUnderLock). Main thread only; a screen that ends goes from it by itself.
    private static final Set<Activity> hidden_under_lock = Collections.newSetFromMap(new WeakHashMap<>());
    // KHANDAQ (#12): set right before the app launches its OWN picker (file/camera/gallery/audio).
    // The system picker sends us to the background, and coming back would otherwise trip the lock.
    // This suppresses exactly one lock check — the return from that picker. Real backgrounding
    // (no pending internal picker) still locks normally.
    private static volatile boolean suppress_next_lock = false;
    // KHANDAQ (audit #25): scope the suppression in time. KHANDAQ (security, 05.12.2026): by elapsedRealtime: a wall clock
    // set back kept a picker's suppression good, and the next real backgrounding was let through.
    private static volatile long suppress_next_lock_ts = 0L;
    private static final long SUPPRESS_LOCK_WINDOW_MS = 60_000L;

    /** Call just before startActivityForResult() for an in-app picker so the return doesn't re-lock. */
    static void suppressNextLock()
    {
        suppress_next_lock = true;
        suppress_next_lock_ts = SystemClock.elapsedRealtime();
    }

    /**
     * KHANDAQ (security, 05.12.2026): whether the app was away for timeoutMs or more, by either clock: the one that counts
     * deep sleep and cannot be set (elapsedRealtime) or the wall clock. Neither a wall clock set back nor a phone that
     * slept opens the app before its timeout, as on iOS and the desktop.
     */
    static boolean awayPastTimeout(final long elapsedNow, final long elapsedThen, final long wallNow, final long wallThen,
                                   final long timeoutMs)
    {
        return (elapsedNow - elapsedThen >= timeoutMs) || (wallNow - wallThen >= timeoutMs);
    }

    /** KHANDAQ (audit #25): whether the return from our own picker came within its window, by elapsedRealtime. */
    static boolean withinPickerWindow(final long elapsedNow, final long pickedAt)
    {
        final long since = elapsedNow - pickedAt;
        return since >= 0 && since < SUPPRESS_LOCK_WINDOW_MS;
    }

    static boolean isEnabled(final Context c)
    {
        try
        {
            return Spaces.devicePreferences(c).getBoolean(PREF_ENABLED, false);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    // KHANDAQ: default grace period. With 0 ("немедленно") every app switch — a notification,
    // a share sheet, a quick look at another app — demanded the password again ("постоянно
    // просит пароль"). Users who explicitly picked "Сразу" in the picker keep their 0.
    static final int DEFAULT_TIMEOUT_SEC = 60;
    // Set when the user picks a timeout in the picker themselves. Older builds (≤0.2.11) stored an
    // implicit 0 without any user choice — a stored 0 WITHOUT this marker is migrated to the default.
    static final String PREF_TIMEOUT_USER_SET = "PREF__app_lock_timeout_user_set";

    /**
     * KHANDAQ (task 18, A4; docs/DESIGN-spaces.md 13.1): the lock on, its PIN set. A lock turned on for the first time
     * locks after 1 minute; an interval the person chose stays.
     */
    static void turnedOn(final android.content.SharedPreferences prefs)
    {
        final android.content.SharedPreferences.Editor edit = prefs.edit().putBoolean(PREF_ENABLED, true);
        if (!prefs.getBoolean(PREF_TIMEOUT_USER_SET, false))
        {
            edit.putInt(PREF_TIMEOUT, DEFAULT_TIMEOUT_SEC);
        }
        edit.apply();
    }

    static int timeoutSec(final Context c)
    {
        try
        {
            final android.content.SharedPreferences p = PreferenceManager.getDefaultSharedPreferences(c);
            final int v = p.getInt(PREF_TIMEOUT, DEFAULT_TIMEOUT_SEC);
            if (v == 0 && !p.getBoolean(PREF_TIMEOUT_USER_SET, false))
            {
                // Legacy implicit 0 ("PIN на каждый чих") — one-time migration to the sane default.
                p.edit().putInt(PREF_TIMEOUT, DEFAULT_TIMEOUT_SEC).apply();
                return DEFAULT_TIMEOUT_SEC;
            }
            return v;
        }
        catch (Exception e)
        {
            return DEFAULT_TIMEOUT_SEC;
        }
    }

    /** A lock only makes sense when a manual password actually exists. */
    static boolean hasPassword()
    {
        return !TextUtils.isEmpty(PREF__DB_secrect_key__user_hash);
    }

    /**
     * True once a lock is set (the preferred unlock method): with the vault on, the lock vault, or the PIN record of
     * the builds before it until its first right entry moves it into one (a vault this version cannot read is no
     * lock); with it off, the PIN record (LockSession reads no vault then).
     */
    static boolean hasPin(final Context c)
    {
        return lockSession(c).hasLock();
    }

    /**
     * KHANDAQ (Password and PIN, 26.12.2026; docs/DESIGN-spaces.md 13.1): the format of the lock the profile opens
     * behind after Log out (loggedOut), LockVault.FORMAT_PASSWORD, FORMAT_FOUR or FORMAT_SIX, or -1 without a lock that
     * is on with its PIN or password. What My profile says Log out means follows it (AirYouScreen.logoutMeaning).
     */
    static int lockFormat(final Context c)
    {
        return isEnabled(c) ? lockSession(c).format() : -1;
    }

    /** Erase after ten wrong tries in a row: on only where the person turned it on (13.1). */
    static boolean eraseAfterTen(final Context c)
    {
        try
        {
            return Spaces.devicePreferences(c).getBoolean(PREF_ERASE_AFTER_TEN, false);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** The PIN record of the builds before the vault (14). */
    static boolean hasOldPin(final Context c)
    {
        try
        {
            final String h = Spaces.devicePreferences(c).getString(PREF_PIN_HASH, "");
            return !TextUtils.isEmpty(h);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** The vault of the lock (docs/DESIGN-spaces.md 5.4). */
    static File vaultFile(final Context c)
    {
        return new File(new File(c.getApplicationContext().getFilesDir(), "lock"), "vault.bin");
    }

    /**
     * The lock of this phone: the vault, the wrong tries (erasing after ten when the person turned it on, A11), the
     * binding's keys, the device's clocks and the old PIN record; without the vault (vaultOn), the record and its wrong
     * tries. Its work runs off the main thread, except the reading of the vault's header.
     */
    static LockSession lockSession(final Context c)
    {
        final Context app = c.getApplicationContext();
        return new LockSession(vaultFile(app), LockStateStore.of(app, eraseAfterTen(app)), LockVault.NATIVE,
                               new LockKeystoreBinding.Keys(app), new LockSession.Clock()
        {
            @Override
            public String boot()
            {
                return LockStateStore.bootId(app);
            }

            @Override
            public long monotonic()
            {
                return LockStateStore.monotonicSeconds();
            }

            @Override
            public long wall()
            {
                return System.currentTimeMillis() / 1000L;
            }
        }, new LockSession.OldPin()
        {
            @Override
            public boolean has()
            {
                return hasOldPin(app);
            }

            @Override
            public boolean verify(final String typed)
            {
                return verifyPin(app, typed);
            }

            @Override
            public void clear()
            {
                clearOldPin(app);
            }
        }, LockVault.DEFAULT_PASSES, LockVault.DEFAULT_MEMORY_KIB, vaultOn, Spaces.spacesOn, SpaceKeeper.folders(app));
    }

    /**
     * The PIN record, the lock while the vault is off: a freshly chosen PIN as SHA-256(salt + pin). Does NOT enable the
     * lock: the caller decides.
     */
    static void savePin(final Context c, final String pin)
    {
        try
        {
            final byte[] saltBytes = new byte[16];
            new SecureRandom().nextBytes(saltBytes);
            final String salt = Base64.encodeToString(saltBytes, Base64.NO_WRAP);
            Spaces.devicePreferences(c).edit()
                    .putString(PREF_PIN_SALT, salt)
                    .putString(PREF_PIN_HASH, hashPin(salt, pin))
                    .apply();
        }
        catch (Exception ignored)
        {
        }
    }

    /** The PIN record: recompute SHA-256(salt + pin) and compare to the stored hash. */
    static boolean verifyPin(final Context c, final String pin)
    {
        try
        {
            final android.content.SharedPreferences p = Spaces.devicePreferences(c);
            final String salt = p.getString(PREF_PIN_SALT, "");
            final String stored = p.getString(PREF_PIN_HASH, "");
            if (TextUtils.isEmpty(stored))
            {
                return false;
            }
            return MessageDigest.isEqual(stored.getBytes("UTF-8"), hashPin(salt, pin).getBytes("UTF-8"));
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /**
     * Forget the lock (used when the lock is turned off): the wrong tries and the PIN record, and with the vault on the
     * vault and the binding's keys. Never touches DB encryption.
     */
    static void clearPin(final Context c)
    {
        if (lockSession(c).levelTwo())
        {
            // KHANDAQ (task 18, A7): at level 2 key.bin holds the only copy of the profile's key, and it goes with the
            // lock; the lock goes only after the way back to level 1 (toLevelOne), which Settings asks for first.
            return;
        }
        lockSession(c).remove();
        // The biometric copy of the slot and its key go with the lock (task 18, A5).
        LockBiometric.turnOff(c);
    }

    /**
     * KHANDAQ (task 18, A11): everything of the lock on this phone taken away, whatever level it is at: the lock
     * folder (the vault, key.bin, lock/bio.bin, lock/state), the copy of the tries, the keys of the binding, of the
     * tries' record and of biometrics. Part of Erase everything and of deleting the profile (wipeUserProfile), never of
     * turning the lock off, which keeps level 2's key.bin until level 1 (clearPin).
     */
    static void eraseLock(final Context c)
    {
        final Context app = c.getApplicationContext();
        LockBiometric.turnOff(app);
        new LockKeystoreBinding.Keys(app).deleteKeys();
        LockStateStore.of(app, false).delete();
        LockStateStore.deleteKey();
        deleteTree(app, vaultFile(app).getParentFile());
    }

    /** The file or folder with all it holds, through no link, inside the app's folders only (DeleteGuard). */
    static void deleteTree(final Context context, final File file)
    {
        DeleteGuard.deleteTree(context, file);
    }

    /**
     * KHANDAQ (task 18, A11; docs/DESIGN-spaces.md 6, 11, 13.3): Erase everything, the first step, at once: the default
     * preferences cleared with the marker of an erase under way in one commit (the keys of the database go with them,
     * so nothing opens the profile from then), then the lock. False, and nothing touched, when the marker could not be
     * written.
     */
    static boolean beginErase(final Context c)
    {
        final boolean marked;
        try
        {
            // KHANDAQ (docs/KEEP-HISTORY.md, H1c): with the marker, the mark that the push token goes before any is
            // given out again (PushOff).
            marked = PushOff.markDeleteFirst(Spaces.devicePreferences(c).edit().clear()
                                                     .putBoolean(PREF_ERASE_PENDING, true)).commit();
        }
        catch (Exception e)
        {
            return false;
        }
        if (!marked)
        {
            return false;
        }
        eraseLock(c);
        return true;
    }

    /** An erase was begun and is not finished yet. */
    static boolean erasePending(final Context c)
    {
        try
        {
            return Spaces.devicePreferences(c).getBoolean(PREF_ERASE_PENDING, false);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /**
     * The second step, in a fresh process before anything of the profile is read (StartMainActivityWrapper): the
     * profiles set aside (KeptProfiles, docs/KEEP-HISTORY.md), then the profile with its files, keys and chat wallpaper
     * photos (wipeUserProfile, which takes the lock again in case the first step was cut short, and the keys of the
     * Keystore once none is set aside), then the plain copies of the files sent and the link that waits, then the
     * default preferences cleared once more, the marker with them, last, all but the mark that the push token goes
     * first while it stands (PushOff). A start that finds the marker runs it again, whatever stopped the last one.
     */
    static void finishErase(final Context c)
    {
        KeptProfiles.deleteAll(c);
        DbSecretKeyStorage.wipeUserProfile(c);
        // KHANDAQ (docs/KEEP-HISTORY.md, H1c): the copies whatever the delete of the profiles set aside left (the wipe
        // keeps them while one is listed), and the link that waits: it came for the profile erased. The mark that Play
        // was asked for the link of the install stays, so that link does not come a second time.
        DbSecretKeyStorage.deleteOutgoingCopies(c);
        try
        {
            PendingLinkStore.drop(c);
        }
        catch (Exception ignored)
        {
        }
        try
        {
            // KHANDAQ (docs/KEEP-HISTORY.md, H1c): the deletion of the token this start asked for may not have come
            // back yet, or may not have gone: its mark stays until it went (PushOff).
            final SharedPreferences device = Spaces.devicePreferences(c);
            final SharedPreferences.Editor cleared = device.edit().clear();
            (PushOff.deleteFirstMarked(device) ? PushOff.markDeleteFirst(cleared) : cleared).commit();
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * Erase everything from the lock screen or Settings: the first step, then the process ends and the app starts
     * again, where the second step runs before the first start's screens. False when the erase could not begin.
     * KHANDAQ (docs/WAKE.md 10): the route id of the profile in use is revoked before the start and the end, for 3 s
     * at most (PushRoutes.Leaving); its route capability and the way to the relay are read before the erase begins.
     */
    static boolean eraseEverything(final Activity a)
    {
        final PushRoutes.Leaving leaving = PushRoutes.leaving();
        if (!beginErase(a))
        {
            return false;
        }
        try
        {
            MainActivity.manually_log_out();
        }
        catch (Exception ignored)
        {
        }
        Toast.makeText(a, R.string.air_lock_erase_everything, Toast.LENGTH_SHORT).show();
        leaving.thenEnd(() -> restartAndEnd(a));
        return true;
    }

    /** The first screen asked for, then the end of the process: on the main thread, once the revoke is done. */
    private static void restartAndEnd(final Activity a)
    {
        try
        {
            final Intent restart = new Intent(a.getApplicationContext(), StartMainActivityWrapper.class);
            restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            a.startActivity(restart);
        }
        catch (Exception e)
        {
            try
            {
                a.finishAffinity();
            }
            catch (Exception ignored)
            {
            }
        }
        System.exit(0);
    }

    /** The old PIN record removed, written at once: the vault that replaces it is already on disk. */
    static void clearOldPin(final Context c)
    {
        try
        {
            Spaces.devicePreferences(c).edit()
                    .remove(PREF_PIN_HASH)
                    .remove(PREF_PIN_SALT)
                    .commit();
        }
        catch (Exception ignored)
        {
        }
    }

    private static String hashPin(final String salt, final String pin) throws Exception
    {
        final MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update((salt == null ? "" : salt).getBytes("UTF-8"));
        final byte[] digest = md.digest((pin == null ? "" : pin).getBytes("UTF-8"));
        return Base64.encodeToString(digest, Base64.NO_WRAP);
    }

    /**
     * KHANDAQ (task 18, A7; docs/DESIGN-spaces.md 5.1, 5.6): the main space to level 2, open with its slot and its PIN
     * typed again: key.bin first (the database key under the space's SK), then the slot sealed again with level 2,
     * then the device copies of the key go. A move cut short leaves key.bin beside the copies, and key.bin is what says
     * level 2: the next start finishes it (finishLevelTwo). False, and nothing moved, when key.bin or the slot could
     * not be written.
     */
    static boolean toLevelTwo(final Context c, final LockVault.Slot main, final String typed, final String dbKey)
    {
        if (!vaultOn || TextUtils.isEmpty(dbKey) || !DbSecretKeyStorage.opensDatabase(c, dbKey))
        {
            // Only a key that opens this profile's database goes into key.bin.
            return false;
        }
        final LockSession session = lockSession(c);
        final byte[] secret = dbKey.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        final boolean written = session.writeProfileSecret(main, secret);
        java.util.Arrays.fill(secret, (byte) 0);
        if (!written)
        {
            return false;
        }
        if (!session.setLevel(main, typed, 2))
        {
            session.removeProfileSecret();
            return false;
        }
        DbSecretKeyStorage.dropDeviceCopies(c);
        return true;
    }

    /**
     * Back to level 1: the device copies of the key written again while key.bin still holds it, then key.bin goes,
     * then the slot says level 1. A way back cut short leaves both, which is level 2 again (finishLevelTwo); one whose
     * copy does not read back leaves key.bin and returns false.
     */
    static boolean toLevelOne(final Context c, final LockVault.Slot main, final String typed)
    {
        if (!vaultOn)
        {
            return false;
        }
        final LockSession session = lockSession(c);
        final byte[] secret = session.profileSecret(main);
        if (secret == null)
        {
            return false;
        }
        final boolean restored =
                DbSecretKeyStorage.restoreDeviceCopies(c, new String(secret, java.nio.charset.StandardCharsets.UTF_8));
        java.util.Arrays.fill(secret, (byte) 0);
        if (!restored)
        {
            // No copy opens the profile without key.bin: it stays, and so does level 2.
            return false;
        }
        session.removeProfileSecret();
        // The level in the slot follows; key.bin gone is level 1 already, so its failure moves nothing back.
        session.setLevel(main, typed, 1);
        return true;
    }

    /** A start of the profile at level 2 with device copies still there, from a move cut short: they go. */
    static void finishLevelTwo(final Context c)
    {
        if (DbSecretKeyStorage.deviceCopiesForbidden(c))
        {
            DbSecretKeyStorage.dropDeviceCopies(c);
        }
    }

    /**
     * KHANDAQ (task 18, A4; docs/DESIGN-spaces.md 13.1): Lock, by hand: the lock screen at once, as after the timeout,
     * and every further screen held behind it until the PIN. Nothing happens without a PIN lock.
     */
    static void lockNow(final Activity a)
    {
        if (Spaces.secondLive())
        {
            // KHANDAQ (task 18, A9; 3.3): the second space's lock ends its process; the main space starts locked.
            SpaceKeeper.close(a, true);
            return;
        }
        if (!isEnabled(a) || !hasPin(a))
        {
            return;
        }
        try
        {
            final Intent i = new Intent(a, PinActivity.class);
            i.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_UNLOCK);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            a.startActivity(i);
            gate_raised = true;
        }
        catch (Exception ignored)
        {
        }
    }

    /** Never re-lock while on the auth / onboarding screens themselves. */
    private static boolean isAuthScreen(final Activity a)
    {
        return (a instanceof CheckPasswordActivity) || (a instanceof SetPasswordActivity)
                || (a instanceof PinActivity)
                || (a instanceof StartMainActivityWrapper) || (a instanceof OnboardingActivity)
                || (a instanceof CreateProfileActivity) || (a instanceof AirFirstLaunchActivity);
    }

    /**
     * Screens that must not trigger the cold-start lock. The auth / onboarding screens ARE the gate —
     * mirroring isAuthScreen() here is what keeps PinActivity from re-launching itself in a loop — and
     * the full-screen call UI or the crash screen can be the first activity of a push-woken process and
     * has to stay usable. They show no chat content, and the process stays locked behind them, so the
     * next content screen still gets the PIN.
     */
    private static boolean isColdStartLockExempt(final Activity a)
    {
        return isAuthScreen(a) || isCallOrCrash(a);
    }

    /**
     * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 9.4): the full-screen call UI and the crash screen. They come by
     * themselves, over the lock too, and are no return of the person to the app: the absence goes on under them.
     */
    private static boolean isCallOrCrash(final Activity a)
    {
        return (a instanceof CallingActivity) || (a instanceof CallingWaitingActivity) || (a instanceof CrashActivity);
    }

    /**
     * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): how many times the app has come back from an absence past
     * its interval in this process; a page of the lock compares it with the count it last saw (PinActivity.AwayWatch).
     */
    static int longLeaves()
    {
        return long_leaves;
    }

    /**
     * The user authenticated in this process: PIN verified, or the manual profile password typed in.
     * Until this is called, every non-exempt activity start re-raises the gate.
     */
    static void markProcessUnlocked()
    {
        process_unlocked = true;
        gate_raised = false;
        // The background episode is settled by this authentication too — otherwise a profile that
        // unlocks through CheckPasswordActivity would be asked for the PIN right on top of the
        // password it just typed (the flag is no longer consumed by the auth screens themselves).
        was_backgrounded = false;
    }

    /**
     * KHANDAQ (Password and PIN, 26.12.2026; docs/DESIGN-spaces.md 13.1, 13.2): Log out on You, the one way out of a
     * profile after which this process goes on (every other one ends it). The lock counts the process as ended: the
     * sign-in page comes as before, and the profile opened from it asks for the PIN first, whatever the interval; its
     * password typed there stands for the PIN (markProcessUnlocked), as at a start of the app. Without a lock with its
     * PIN the next screen settles it, as in a new process. Before, the profile opened at Log in without the PIN.
     */
    static void loggedOut()
    {
        process_unlocked = false;
    }

    /**
     * True while an unlock gate is up or still owed — callers must not reveal chat content yet.
     * Two cases: we raised the PIN screen and it has not been satisfied, or this process has never
     * been unlocked at all. The never-unlocked case deliberately re-checks the prefs so a profile
     * without an armed PIN can never be held back by it (e.g. if the lifecycle callbacks never ran
     * in this process).
     */
    static boolean isGateUp(final Context c)
    {
        if (gate_raised)
        {
            return true;
        }
        return !process_unlocked && isEnabled(c) && hasPin(c);
    }

    /**
     * KHANDAQ (links, task 11): isGateUp, or the PIN the next screen start will ask for because the app was away past
     * the timeout. A link that comes now waits for that PIN (LinkRouter) instead of opening a card under it.
     */
    static boolean isLockDue(final Context c)
    {
        if (isGateUp(c))
        {
            return true;
        }
        return was_backgrounded && isEnabled(c) && hasPin(c)
               && awayPastTimeout(SystemClock.elapsedRealtime(), backgrounded_at_elapsed_ms, System.currentTimeMillis(),
                                  backgrounded_at_ms, (long) timeoutSec(c) * 1000L);
    }

    /**
     * KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md §4): the first screen put the PIN in front of the screen it
     * opens. The gate is up until the PIN is in, as when the gate raises the PIN over a screen, so nothing shows over
     * the PIN meanwhile (the chat of a notification waits for it).
     */
    static void markGateRaised()
    {
        gate_raised = true;
    }

    /**
     * KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md §4): the gate raised the PIN over a screen as it started,
     * and the screen draws before the PIN comes: a chat the system brings back from the recent apps, the main screen
     * it makes again after the process died, a screen back after the interval. What the screen shows is hidden until
     * the PIN is in; its window shows only its background. Never the screens a person must reach under the lock, the
     * calls and the crash screen (isColdStartLockExempt).
     */
    private static void hideUnderLock(final Activity a)
    {
        if (isColdStartLockExempt(a) || a.getWindow() == null)
        {
            return;
        }
        final View content = a.getWindow().getDecorView().findViewById(android.R.id.content);
        if (content != null && content.getVisibility() == View.VISIBLE)
        {
            content.setVisibility(View.INVISIBLE);
            hidden_under_lock.add(a);
        }
    }

    /** What hideUnderLock hid shows again as the screen comes back once the PIN is in. */
    private static void showOnceUnlocked(final Activity a)
    {
        if (gate_raised || !process_unlocked || !hidden_under_lock.remove(a))
        {
            return;
        }
        final View content = a.getWindow().getDecorView().findViewById(android.R.id.content);
        if (content != null)
        {
            content.setVisibility(View.VISIBLE);
        }
    }

    /** Whether a screen of ours is open, the lock's own included; main thread only. */
    static boolean screenOpen()
    {
        return started_count > 0;
    }

    /**
     * KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md, section 6, commit 8): whether the person is in, in this
     * process: the PIN or the password typed, or nothing to gate with (markProcessUnlocked). A start by itself that
     * brought no Tox ends the process only before that (ToxStart.screensGone).
     */
    static boolean processUnlocked()
    {
        return process_unlocked;
    }

    static void register(final Application app)
    {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks()
        {
            @Override
            public void onActivityStarted(final Activity a)
            {
                started_count++;
                if (away && !isCallOrCrash(a))
                {
                    // KHANDAQ (lock, 23.12.2026; 9.4): a screen of the app other than a call's or the crash screen:
                    // the person is back.
                    away = false;
                    // KHANDAQ (lock, 23.12.2026; 11): counted for the pages of the lock, after its interval.
                    if (awayPastTimeout(SystemClock.elapsedRealtime(), backgrounded_at_elapsed_ms,
                                        System.currentTimeMillis(), backgrounded_at_ms, (long) timeoutSec(a) * 1000L))
                    {
                        long_leaves++;
                    }
                }
                StartNotice.opened(a);
                // KHANDAQ (task 18, A9): back before the second space's interval passed: it stays open.
                SpaceAutoLock.back();
                // KHANDAQ (audit #8): nothing has been unlocked in this process yet — gate this screen,
                // and keep gating every further one until the user actually authenticates. No timeout
                // check: the process died, which is a stronger "left the app" than any background timer,
                // and backgrounded_at_ms died with it. The #12/#25 picker suppression is deliberately not
                // consulted here — it is a warm-return concept and its flag is false in a fresh process
                // anyway, so it cannot swallow this check.
                // KHANDAQ (audit #8, round 3): also gate while a raised PIN screen is still unsatisfied,
                // not only while the process has never been unlocked. On a warm process the background
                // gate can be up with process_unlocked == true, and a notification tap / deep link that
                // starts a content activity would otherwise be brought to the front ON TOP of it.
                if ((gate_raised || !process_unlocked) && !isColdStartLockExempt(a))
                {
                    // PIN only: the legacy password fallback auto-unlocks a still logged-in session on
                    // purpose and re-launches MainActivity from its success path (see
                    // CheckPasswordActivity), so launching it here would flash, dismiss and loop instead
                    // of gating. Those profiles keep exactly the reach they had before this audit.
                    if (isEnabled(a) && hasPin(a))
                    {
                        try
                        {
                            final Intent i = new Intent(a, PinActivity.class);
                            i.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_UNLOCK);
                            // REORDER_TO_FRONT: a startup burst gates more than one screen — reuse the one
                            // PIN screen instead of stacking a copy per screen (user would enter it twice).
                            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                            a.startActivity(i);
                            gate_raised = true;
                            hideUnderLock(a);
                        }
                        catch (Exception ignored)
                        {
                        }
                    }
                    else
                    {
                        // Nothing to gate with. Settle it now, so we neither re-check the prefs on every
                        // start nor demand a PIN the user only sets up later in this same session.
                        process_unlocked = true;
                        // Defensive: never leave a gate "owed" that can no longer be raised, or the
                        // deferred notification chat-open would stay stuck forever.
                        gate_raised = false;
                    }
                }
                if (was_backgrounded)
                {
                    // KHANDAQ (audit #8, round 3): do NOT consume the flag on the exempt screens. The
                    // message-notification PendingIntent lands on StartMainActivityWrapper, which is
                    // exempt: it swallowed "we were backgrounded" and the content screen it launches
                    // right after started ungated — the bypass on a WARM process, which is the common
                    // case here because TrifaToxService keeps the process alive. Hold the flag until a
                    // real screen shows up. started_count is no longer tested for the same reason: the
                    // wrapper is still started when MainActivity starts, so the content screen would
                    // see started_count == 2 and skip the check.
                    // KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 9.4): nor on a call's screen or the crash
                    // screen. A call that rang while the app was away took the flag, and as its screen went the
                    // absence started again; past the interval the PIN came over the call. Now the call's screen comes
                    // without the PIN, and the next screen of the app asks it past the interval from the first leave.
                    if (isColdStartLockExempt(a))
                    {
                        return;
                    }
                    was_backgrounded = false;
                    // KHANDAQ (#12): we just came back from our own picker (file/camera/gallery/audio) —
                    // that's not a real "left the app", so don't demand the PIN/password.
                    // KHANDAQ (audit #25): only honor the suppression if we came back within a short window
                    // of the picker launch. Otherwise a picker that aborted before actually backgrounding
                    // leaves the flag set and the NEXT genuine backgrounding consumes it -> a one-time
                    // app-lock bypass. Clear the flag either way.
                    if (suppress_next_lock)
                    {
                        suppress_next_lock = false;
                        if (withinPickerWindow(SystemClock.elapsedRealtime(), suppress_next_lock_ts))
                        {
                            return;
                        }
                    }
                    try
                    {
                        if (!isEnabled(a))
                        {
                            return;
                        }
                        final boolean pin = hasPin(a);
                        // Nothing to enforce with — no PIN and no manual password.
                        if (!pin && !hasPassword())
                        {
                            return;
                        }
                        if (awayPastTimeout(SystemClock.elapsedRealtime(), backgrounded_at_elapsed_ms,
                                            System.currentTimeMillis(), backgrounded_at_ms, (long) timeoutSec(a) * 1000L))
                        {
                            if (Spaces.secondLive())
                            {
                                // KHANDAQ (task 18, A9; 3.3): the second space locks by ending; main starts locked.
                                SpaceKeeper.close(a, true);
                                return;
                            }
                            final Intent i;
                            if (pin)
                            {
                                // Preferred local gate: the PIN unlock screen.
                                i = new Intent(a, PinActivity.class);
                                i.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_UNLOCK);
                            }
                            else
                            {
                                // Legacy fallback: lock was enabled before PIN existed.
                                i = new Intent(a, CheckPasswordActivity.class);
                            }
                            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                            a.startActivity(i);
                            if (pin)
                            {
                                // KHANDAQ (audit #8, round 3): a gate is now up — every further start is
                                // gated too and the notification chat-open defers instead of drawing over
                                // the PIN screen. Only for the PIN: the password fallback auto-unlocks a
                                // still logged-in session, so it is not a gate we can hold anything on.
                                gate_raised = true;
                                hideUnderLock(a);
                            }
                        }
                    }
                    catch (Exception ignored)
                    {
                    }
                }
            }

            @Override
            public void onActivityStopped(final Activity a)
            {
                started_count--;
                if (started_count <= 0)
                {
                    started_count = 0;
                    // KHANDAQ: an activity recreate (theme switch, rotation, split-screen) briefly
                    // drops started_count to 0 but is NOT "leaving the app" — don't arm the lock.
                    if (a.isChangingConfigurations())
                    {
                        return;
                    }
                    // KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 9.4): a call's screen or the crash screen that
                    // came while the app was away goes: the absence goes on from the first leave, not from now.
                    if (!(away && was_backgrounded))
                    {
                        was_backgrounded = true;
                        backgrounded_at_ms = System.currentTimeMillis();
                        backgrounded_at_elapsed_ms = SystemClock.elapsedRealtime();
                    }
                    away = true;
                    // KHANDAQ (task 18, A9; 3.3, 13.1): the second space closes once its interval passed away from
                    // the screen, whether or not the person comes back; at once with "immediately". The return from
                    // our own picker waits as long as it may.
                    final boolean picker = suppress_next_lock
                                           && withinPickerWindow(SystemClock.elapsedRealtime(), suppress_next_lock_ts);
                    SpaceAutoLock.left(a.getApplicationContext(), (long) timeoutSec(a) * 1000L
                                                                  + (picker ? SUPPRESS_LOCK_WINDOW_MS : 0L));
                    // KHANDAQ (SYS-03, section 6, commit 8): the person left the PIN page of a start by itself that
                    // brought no Tox: the process ends in the background.
                    ToxStart.screensGone(a);
                }
            }

            @Override
            public void onActivityCreated(final Activity a, final Bundle b) { }

            @Override
            public void onActivityResumed(final Activity a)
            {
                showOnceUnlocked(a);
            }

            @Override
            public void onActivityPaused(final Activity a) { }

            @Override
            public void onActivitySaveInstanceState(final Activity a, final Bundle b) { }

            @Override
            public void onActivityDestroyed(final Activity a) { }
        });
    }
}
