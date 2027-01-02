package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.khandaq.messenger.BuildConfig;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): a profile that does not open is set aside, never deleted. The
 * sign-in page of a profile whose files do not open, and Forgot the password?, used to delete it with its keys
 * (DbSecretKeyStorage.wipeUserProfile) before a new profile took its place. Now its files move, whole, into a folder
 * of their own under app_kept, named by the shared rule of kept copies (tools/keep-history: profile.kept-UTC time, a
 * number after it when the name is taken), with the preferences that were the profile's own in profile.json beside
 * them: every copy of its key, the salt of its password, its identity anchor and its name. Nothing of it is deleted
 * and no key of the Android Keystore goes, so a later version of the app, or the password remembered, can still open
 * it. A row of the first launch and of the You screen lists every profile set aside with Open and Delete: Open sets
 * aside the profile in use the same way and moves the kept one back; Delete, asked first, is the only way one goes,
 * besides Erase everything. None goes by itself, however old.
 * <p>
 * Both set aside and Open run in two steps, as a wipe does: the screen notes the work (PREF_PENDING) and ends its
 * process; the next start does it, before anything of the profile opens (StartMainActivityWrapper). Every step can be
 * done again: a start cut short in the middle finishes it at the next start, and the note goes last. A move is a
 * rename on one file system, so nothing is copied and no room is needed. The database moves last when set aside and
 * first when brought back: until it is aside the start does not reach the first launch, and a profile found in the
 * places after it moved (made there after a step that failed) is never moved, cleared or written over.
 * <p>
 * The lock: at level 2 its key.bin holds the profile's only key, so the lock's folder goes with the profile. At level
 * 1 the profile opens with the copies of its key, and the lock goes as with a delete (a PIN of a profile set aside
 * would stand over the new one); the keys of the Keystore stay either way.
 * <p>
 * KHANDAQ (docs/KEEP-HISTORY.md, H1): its pins go with it, in profile.json beside its preferences, and come back with
 * it: they name its chats and the rows of its database, none of the next profile's.
 */
final class KeptProfiles
{
    private static final String TAG = "trifa.KeptProfiles";

    /** The folder of the profiles set aside, beside the profile's own (Context.getDir: app_kept). */
    static final String FOLDER = "kept";
    /** The base and the kind of their names, by the shared rule (tools/keep-history/build_keep_vectors.py). */
    static final String BASE = "profile";
    static final String KIND = "kept";
    /** In a profile set aside: what it is, and the preferences that were its own. */
    static final String INFO = "profile.json";
    static final String FORMAT = "khandaq-kept-profile";
    static final int FORMAT_VERSION = 1;
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1): in profile.json beside "prefs", the pins of the profile: of its chats
     * (ChatPins, under "chats") and of their messages (MessagePins, under "messages"), typed as "prefs" is. Never
     * among "prefs": an earlier version puts "prefs" back into the preferences of the app and reads no other member,
     * so it brings the profile back whole, without its pins.
     */
    static final String PINS = "pins";
    static final String PINS_CHATS = "chats";
    static final String PINS_MESSAGES = "messages";
    /** The keys of ChatPins that are the profile's: its pinned chats, and Saved Messages unpinned. */
    private static final List<String> CHAT_PINS = Arrays.asList(ChatPins.PINNED, ChatPins.SAVED_UNPINNED);
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1b): in profile.json beside "pins", the state of the profile's chats that the app
     * keeps outside its database, by the file that holds it (STATE_FILES), typed as "prefs" is, a set of strings as
     * "stringSet". Never among "prefs", for the reason of the pins.
     */
    static final String CHAT_STATE = "chatState";
    /**
     * The files of the state of the chats, each with the keys of it that are that state as its store writes them
     * (stateKey): the stars of the chats; the places the chats were left and the topics of a group shown as messages;
     * the circles played; what the groups show a new member; their hidden lists; their moderation. The pins beside them
     * in the first two files go with PINS.
     */
    private static final String[] STATE_FILES = {ChatPins.PREFS_NAME, MessagePins.PREFS_NAME, CircleRows.SEEN,
                                                 NewMemberHistoryStore.PREFS_NAME, GroupHiddenList.PREFS_NAME,
                                                 GroupModeration.PREFS_NAME};

    /**
     * The work the next start does: "aside:REASON" then "aside:REASON:FOLDER" once its folder is named; "open:FOLDER",
     * then "open:FOLDER:FOLDER2" while the profile in use goes into FOLDER2, then "open:FOLDER:-" as the kept one
     * comes back.
     */
    static final String PREF_PENDING = "kq_kept_pending";
    /**
     * What PW_SET_SCREEN_DONE was as set aside was noted: askSetAside turns it off, so that the start goes on to the
     * first launch, and the profile keeps the one it had (profile.json). It goes with the note.
     */
    private static final String PREF_PENDING_DONE = "kq_kept_pending_done";
    private static final String ASIDE = "aside";
    private static final String OPEN = "open";
    private static final String BACK = "-";

    /** Why a profile was set aside (profile.json "reason"). */
    static final String REASON_NOT_OPENED = "not-opened";
    static final String REASON_FORGOT = "forgot-password";
    static final String REASON_ANOTHER = "another-opened";

    /** The parts of a profile in its kept folder. */
    static final String DBS = "dbs";
    static final String VFS = "vfs";
    static final String RESTORE = "restore";
    static final String FILES = "files";
    static final String WALLPAPERS = "wallpapers";
    static final String LOCK = "lock";
    static final String LOCK_COPY = "lock-state-copy";

    /** The Tox save and the copies of it the app parks and stages, all named from it (as the wipe takes them). */
    private static final String SAVE_PREFIX = "savedata.tox";

    private static final Pattern STAMP_PART = Pattern.compile("\\d{8}T\\d{6}Z");

    /** Moves a file or a folder; a stand-in in the tests, to end the process in the middle. */
    @VisibleForTesting
    interface Mover
    {
        boolean move(File from, File to);
    }

    @VisibleForTesting
    static Mover mover = File::renameTo;

    /** The clock of the names and of profile.json, in UTC seconds; a stand-in in the tests. */
    @VisibleForTesting
    static Clock clock = () -> System.currentTimeMillis() / 1000L;

    @VisibleForTesting
    interface Clock
    {
        long utcSeconds();
    }

    private KeptProfiles()
    {
    }

    /** One profile set aside, as its folder and profile.json say. */
    static final class Kept
    {
        /** The name of its folder under app_kept. */
        final String folder;
        /** The profile's name as it was set aside, empty when it had none. */
        final String name;
        /** When it was set aside, UTC seconds; from the folder's name when profile.json does not say. */
        final long setAsideAt;
        final String reason;

        Kept(final String folder, final String name, final long setAsideAt, final String reason)
        {
            this.folder = folder;
            this.name = name;
            this.setAsideAt = setAsideAt;
            this.reason = reason;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Names, by the shared rule
    // ---------------------------------------------------------------------------------------------

    /** The UTC time to the second, as the names of kept copies have it: 20270101T102030Z. */
    static String stamp(final long utcSeconds)
    {
        final SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(utcSeconds * 1000L));
    }

    /** The name a copy of {@code kind} takes: never one an entry of the folder has, whatever its case. */
    static String keptName(final String base, final String kind, final long utcSeconds,
                           final Collection<String> existing)
    {
        final Set<String> taken = new HashSet<>();
        for (final String name : existing)
        {
            taken.add(name.toLowerCase(Locale.ROOT));
        }
        final String first = base + "." + kind + "-" + stamp(utcSeconds);
        String name = first;
        int number = 2;
        while (taken.contains(name.toLowerCase(Locale.ROOT)))
        {
            name = first + "-" + number;
            number++;
        }
        return name;
    }

    /** Whether {@code name} is one a kept copy of {@code base} takes. */
    static boolean isKeptName(final String base, @Nullable final String name)
    {
        return name != null && Pattern.matches(Pattern.quote(base) + "\\.kept-\\d{8}T\\d{6}Z(-\\d+)?", name);
    }

    // ---------------------------------------------------------------------------------------------
    // The profiles set aside
    // ---------------------------------------------------------------------------------------------

    static File folder(final Context context)
    {
        return context.getApplicationContext().getDir(FOLDER, Context.MODE_PRIVATE);
    }

    /** Every profile set aside, the newest first. */
    @NonNull
    static List<Kept> list(@Nullable final Context context)
    {
        final List<Kept> kept = new ArrayList<>();
        if (context == null || Spaces.secondLive())
        {
            return kept;
        }
        final File[] entries = folder(context).listFiles();
        if (entries == null)
        {
            return kept;
        }
        for (final File entry : entries)
        {
            if (!entry.isDirectory() || !isKeptName(BASE, entry.getName()) || !new File(entry, INFO).isFile())
            {
                continue;
            }
            String name = "";
            String reason = "";
            long at = stampSeconds(entry.getName());
            try
            {
                final JSONObject info = new JSONObject(readText(new File(entry, INFO)));
                name = info.optString("name", "");
                reason = info.optString("reason", "");
                at = info.optLong("setAsideAt", at);
            }
            catch (IOException | JSONException e)
            {
                // Listed all the same, so that it can be opened or deleted.
                Log.w(TAG, "list: profile.json does not read: " + e.getClass().getSimpleName());
            }
            kept.add(new Kept(entry.getName(), name, at, reason));
        }
        Collections.sort(kept, (a, b) -> {
            if (a.setAsideAt != b.setAsideAt)
            {
                return a.setAsideAt > b.setAsideAt ? -1 : 1;
            }
            return b.folder.compareTo(a.folder);
        });
        return kept;
    }

    /** The UTC seconds of a kept folder's name, 0 when it has none. */
    private static long stampSeconds(final String folderName)
    {
        final java.util.regex.Matcher m = STAMP_PART.matcher(folderName);
        if (!m.find())
        {
            return 0;
        }
        try
        {
            final SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            final Date date = format.parse(m.group());
            return date == null ? 0 : date.getTime() / 1000L;
        }
        catch (java.text.ParseException e)
        {
            return 0;
        }
    }

    /** Whether any profile is set aside: then no key of the Keystore goes with a delete (wipeUserProfile). */
    static boolean any(@Nullable final Context context)
    {
        return !list(context).isEmpty();
    }

    // ---------------------------------------------------------------------------------------------
    // The first step: noted by the screen, done by the next start
    // ---------------------------------------------------------------------------------------------

    /** Whether set aside or Open waits for the next start. */
    static boolean pending(@Nullable final Context context)
    {
        return context != null && !TextUtils.isEmpty(prefs(context).getString(PREF_PENDING, null));
    }

    /**
     * Notes that the next start sets the profile in use aside, for {@code reason}; a note that waits already stays as
     * it is (what it began is finished first). False when the note could not be written.
     */
    static boolean askSetAside(@NonNull final Context context, @NonNull final String reason)
    {
        if (Spaces.secondLive())
        {
            return false;
        }
        final SharedPreferences prefs = prefs(context);
        if (!TextUtils.isEmpty(prefs.getString(PREF_PENDING, null)))
        {
            return true;
        }
        return prefs.edit().putString(PREF_PENDING, ASIDE + ":" + reason)
                    .putBoolean(PREF_PENDING_DONE, prefs.getBoolean("PW_SET_SCREEN_DONE", false))
                    .putBoolean("PW_SET_SCREEN_DONE", false).commit();
    }

    /**
     * Notes that the next start opens the profile set aside in {@code folder}, the profile in use set aside the same
     * way. False, and nothing noted, when that folder holds no profile set aside or other work waits.
     */
    static boolean askOpen(@NonNull final Context context, @NonNull final String folder)
    {
        if (Spaces.secondLive() || !isKeptName(BASE, folder)
            || !new File(new File(folder(context), folder), INFO).isFile())
        {
            return false;
        }
        final SharedPreferences prefs = prefs(context);
        if (!TextUtils.isEmpty(prefs.getString(PREF_PENDING, null)))
        {
            return false;
        }
        return prefs.edit().putString(PREF_PENDING, OPEN + ":" + folder).commit();
    }

    /**
     * The second step, in the fresh process the first one starts, before anything of the profile opens
     * (StartMainActivityWrapper): the work noted, then the note, last. A step that fails leaves the note, and the next
     * start does what is left.
     */
    static void finishPending(@NonNull final Context context)
    {
        if (Spaces.secondLive())
        {
            return;
        }
        final SharedPreferences prefs = prefs(context);
        final String note = prefs.getString(PREF_PENDING, null);
        if (TextUtils.isEmpty(note))
        {
            return;
        }
        final String[] parts = note.split(":", 3);
        try
        {
            if (ASIDE.equals(parts[0]) && parts.length >= 2)
            {
                String into = parts.length == 3 ? parts[2] : null;
                if (into != null && !isKeptName(BASE, into))
                {
                    Log.w(TAG, "finishPending: a folder this version does not name, left as it is");
                    return;
                }
                if (into == null)
                {
                    into = nameFree(context);
                    if (!prefs.edit().putString(PREF_PENDING, ASIDE + ":" + parts[1] + ":" + into).commit())
                    {
                        throw new IOException("the note of the folder");
                    }
                }
                setAside(context, parts[1], into,
                         prefs.contains(PREF_PENDING_DONE) ? prefs.getBoolean(PREF_PENDING_DONE, false) : null);
            }
            else if (OPEN.equals(parts[0]) && parts.length >= 2)
            {
                final String kept = parts[1];
                String into = parts.length == 3 ? parts[2] : null;
                if (!isKeptName(BASE, kept) || (into != null && !BACK.equals(into) && !isKeptName(BASE, into)))
                {
                    Log.w(TAG, "finishPending: a folder this version does not name, left as it is");
                    return;
                }
                if (into == null)
                {
                    if (!new File(new File(folder(context), kept), INFO).isFile())
                    {
                        // Nothing to open, so nothing in use is set aside either.
                        Log.w(TAG, "open: nothing kept under that name, nothing moved");
                        prefs.edit().remove(PREF_PENDING).remove(PREF_PENDING_DONE).commit();
                        return;
                    }
                    if (liveProfile(context))
                    {
                        into = nameFree(context);
                    }
                    else
                    {
                        // Opened from the first launch: a photo picked there was for a new profile, not for this one,
                        // as when a profile is moved in (AirFirstLaunchActivity.moveProfileIn).
                        AirFirstPhoto.forget(context);
                        into = BACK;
                    }
                    if (!prefs.edit().putString(PREF_PENDING, OPEN + ":" + kept + ":" + into).commit())
                    {
                        throw new IOException("the note of the folder");
                    }
                }
                if (!BACK.equals(into))
                {
                    setAside(context, REASON_ANOTHER, into, null);
                    if (!prefs.edit().putString(PREF_PENDING, OPEN + ":" + kept + ":" + BACK).commit())
                    {
                        throw new IOException("the note of the way back");
                    }
                }
                bringBack(context, kept);
            }
            else
            {
                Log.w(TAG, "finishPending: a note this version does not read, left as it is");
                return;
            }
            prefs.edit().remove(PREF_PENDING).remove(PREF_PENDING_DONE).commit();
            Log.i(TAG, "finishPending: done");
        }
        catch (IOException | JSONException | RuntimeException e)
        {
            // What failed, never a name or a key; the note stays for the next start.
            Log.w(TAG, "finishPending:EE:" + e.getClass().getSimpleName() + ":" + e.getMessage());
        }
    }

    /** A free name for a folder set aside now. */
    private static String nameFree(final Context context)
    {
        final String[] names = folder(context).list();
        return keptName(BASE, KIND, clock.utcSeconds(),
                        names == null ? Collections.<String>emptyList() : Arrays.asList(names));
    }

    /** Whether anything of a profile is in its places: a file of its database or file store, a save, an anchor. */
    static boolean liveProfile(final Context context)
    {
        final Context app = context.getApplicationContext();
        return holdsAny(app.getDir("dbs", Context.MODE_PRIVATE)) || holdsAny(app.getDir("vfs", Context.MODE_PRIVATE))
               || !saves(app.getFilesDir()).isEmpty()
               || !TextUtils.isEmpty(prefs(app).getString("kq_own_tox_pubkey", ""));
    }

    // ---------------------------------------------------------------------------------------------
    // Set aside
    // ---------------------------------------------------------------------------------------------

    /**
     * The profile in use into the folder {@code into}: profile.json first, once, then the preferences of the profile
     * cleared, as a delete clears them, then each part by a rename, its database last, so that the start goes on to
     * the first launch. Done again, it moves what is left and writes profile.json no second time. {@code done} is
     * PW_SET_SCREEN_DONE as it was before askSetAside turned it off, null when nothing turned it off.
     */
    private static void setAside(final Context context, final String reason, final String into,
                                 @Nullable final Boolean done) throws IOException, JSONException
    {
        final Context app = context.getApplicationContext();
        final SharedPreferences prefs = prefs(app);
        final File kept = new File(folder(app), into);
        mkdirs(kept);
        final boolean levelTwo = DbSecretKeyStorage.deviceCopiesForbidden(app);
        final File info = new File(kept, INFO);
        if (!info.isFile())
        {
            final JSONObject saved = snapshot(prefs, carried(levelTwo));
            if (done != null)
            {
                saved.put("PW_SET_SCREEN_DONE", new JSONObject().put("boolean", done.booleanValue()));
            }
            final JSONObject json = new JSONObject();
            json.put("format", FORMAT);
            json.put("version", FORMAT_VERSION);
            json.put("setAsideAt", clock.utcSeconds());
            json.put("reason", reason);
            json.put("name", DbSecretKeyStorage.loadProfileName(app));
            json.put("versionCode", BuildConfig.VERSION_CODE);
            json.put("levelTwo", levelTwo);
            json.put("prefs", saved);
            json.put(PINS, pins(app));
            json.put(CHAT_STATE, chatState(app));
            writeAtomically(info, json.toString().getBytes(StandardCharsets.UTF_8));
        }
        // What profile.json says decides, in a start that finishes one cut short too.
        final JSONObject written = new JSONObject(readText(info));
        final boolean keptLevelTwo = written.optBoolean("levelTwo", levelTwo);
        if (madeSince(app, kept))
        {
            Log.w(TAG, "setAside: a profile made since stays in its places");
            return;
        }

        // The preferences before the files, profile.json holding them now: a profile cut short does not open half
        // moved, and the next one starts with none of them (this anchor would refuse its identity, this salt would
        // ask it for a password it does not have).
        final SharedPreferences.Editor editor = prefs.edit();
        for (final String key : carried(true))
        {
            editor.remove(key);
        }
        editor.remove(DbSecretKeyStorage.PREFS_SESSION_LOGGED_IN)
              .remove("kq_identity_block_count")
              .remove(CheckPasswordActivity.PREF_PROFILE_NOT_OPENED)
              .putBoolean("PW_SET_SCREEN_DONE", false);
        // KHANDAQ (docs/KEEP-HISTORY.md, H1d): and the mark of its opening: until the next profile opens, no crash file
        // or report takes a line of the log (ReportLog).
        ReportLog.forget(editor);
        if (!editor.commit())
        {
            throw new IOException("the preferences of the profile");
        }
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "";
        // KHANDAQ (docs/KEEP-HISTORY.md, H1): its pins with them, when profile.json holds them: they name its chats
        // and the rows of its database, none of the next profile's. profile.json an earlier version wrote holds none,
        // and the pins stay as that version left them.
        if (written.optJSONObject(PINS) != null)
        {
            putPins(app, null);
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, H1b): the state of its chats with them, when profile.json holds it: the stars,
        // the places, the circles played and the rest name its chats and the rows of its database. profile.json an
        // earlier version wrote holds none, and the state stays as that version left it.
        if (written.optJSONObject(CHAT_STATE) != null)
        {
            putChatState(app, null);
        }

        // The database last: until every other part is aside it stays in its place, and the start does not go on to
        // the first launch (StartMainActivityWrapper.route) with a part of this profile in the places of the next.
        moveInto(app.getDir("vfs", Context.MODE_PRIVATE), kept, VFS);
        moveInto(app.getDir("restore", Context.MODE_PRIVATE), kept, RESTORE);
        final File files = new File(kept, FILES);
        for (final File save : saves(app.getFilesDir()))
        {
            mkdirs(files);
            moveInto(save, files, save.getName());
        }
        final File photo = AirFirstPhoto.file(app);
        if (photo.exists())
        {
            mkdirs(files);
            moveInto(photo, files, photo.getName());
        }
        moveInto(new File(app.getNoBackupFilesDir(), KqPhotoFolder.WALLPAPERS), kept, WALLPAPERS);
        final File lock = AppLockHelper.vaultFile(app).getParentFile();
        final File lockCopy = new File(app.getNoBackupFilesDir(), LOCK_COPY);
        if (keptLevelTwo)
        {
            moveInto(lock, kept, LOCK);
            moveInto(lockCopy, kept, LOCK_COPY);
        }
        else
        {
            // Level 1: the copies of the key open the profile; the lock goes as with a delete, its keys stay.
            DeleteGuard.deleteTree(app, lock);
            DeleteGuard.deleteTree(app, lockCopy);
        }
        moveInto(app.getDir("dbs", Context.MODE_PRIVATE), kept, DBS);

        // As a delete: the plain copies of files opened from the store, and the push previews, whose keys its
        // contacts hold, never go on to the next profile.
        DeleteGuard.emptyFolder(app, app.getCacheDir(), null);
        PushPreviewStore.wipeAll(app);
        // KHANDAQ (docs/KEEP-HISTORY.md, H1c): nor the temporary plain copies of its files (shared, forwarded, copied,
        // recorded), which only the start of a profile took (HelperGeneric.cleanup_temp_dirs), nor the notifications of
        // the main space, which name its chats and show the words of their messages.
        final File external = app.getExternalFilesDir(null);
        if (external != null)
        {
            DeleteGuard.emptyFolder(app, new File(external, "tmpdir"), null);
        }
        SpaceNotifications.removeMainSpace(app);
        // KHANDAQ (docs/KEEP-HISTORY.md, H1d): and the crash files, as a delete takes them: the log in them can name
        // the profile set aside.
        for (final File crashes : CrashReportFiles.dirs(app))
        {
            DeleteGuard.deleteTree(app, crashes);
        }
        Log.i(TAG, "setAside: done, " + reason);
    }

    /**
     * Whether a profile is in the places again while the work on the one in {@code kept} waits: its database is aside
     * (set aside it moves last, brought back first), and a database or a staged restore is in its place. Only a step
     * that failed after it lets the start go on to the first launch; what was made there is left as it is.
     */
    private static boolean madeSince(final Context app, final File kept)
    {
        return new File(kept, DBS).isDirectory()
               && (DbSecretKeyStorage.hasExistingUserDatabase(app) || PasswordBackupHelper.restorePending(app));
    }

    /** The preferences that go with a profile set aside and come back with it; the lock's at level 2 only. */
    static List<String> carried(final boolean levelTwo)
    {
        final List<String> keys = new ArrayList<>(Arrays.asList(DbSecretKeyStorage.profilePrefs()));
        keys.addAll(Arrays.asList("kq_own_tox_pubkey", MainActivity.PREF_IDENTITY_REANCHOR_ONCE, "PW_SET_SCREEN_DONE",
                                  CreateProfileActivity.PREF_ONBOARDING_DISPLAY_NAME, AirFirstPhoto.PREF_PENDING));
        // KHANDAQ (docs/KEEP-HISTORY.md, H1b): the mark of an import whose chats no start loaded yet (ImportHold), the
        // profile's: it goes and comes back with it, and the next profile starts without it.
        keys.add(ImportHold.PREF);
        // KHANDAQ (docs/KEEP-HISTORY.md, H1c): and what stands beside it, for the rule of the own key
        // (ImportLeftovers).
        keys.add(ImportHold.KEY_BEFORE);
        keys.add(ImportHold.SWEPT);
        // KHANDAQ (docs/KEEP-HISTORY.md, W8b): and the state of its swap (ImportSwap), beside the copy of the save from
        // before it, a savedata.tox file that goes with the profile (saves).
        keys.add(ImportSwap.PREF);
        if (levelTwo)
        {
            // Level 1: the lock goes as with a delete, its record and the names of its keys with it (setAside).
            keys.addAll(Arrays.asList(AppLockHelper.PREF_ENABLED, AppLockHelper.PREF_PIN_HASH,
                                      AppLockHelper.PREF_PIN_SALT, AppLockHelper.PREF_ERASE_AFTER_TEN,
                                      LockKeystoreBinding.PREF_ALIAS, LockKeystoreBinding.PREF_UNLOCKED_ONLY,
                                      LockKeystoreBinding.PREF_STAGED_UNLOCKED_ONLY));
        }
        return keys;
    }

    // ---------------------------------------------------------------------------------------------
    // Open: back into place
    // ---------------------------------------------------------------------------------------------

    /**
     * The profile kept in {@code folder} back into its places, its database first, then its preferences, then
     * profile.json and the empty folder. A part whose place is taken stays where it is, and the folder with it,
     * listed: nothing is written over. A profile made since (madeSince) stops it before anything moves.
     */
    private static void bringBack(final Context context, final String folder) throws IOException, JSONException
    {
        final Context app = context.getApplicationContext();
        final File kept = new File(folder(app), folder);
        final File info = new File(kept, INFO);
        if (!info.isFile())
        {
            // Brought back whole by a start cut short after it: nothing is left to do.
            return;
        }
        final JSONObject json = new JSONObject(readText(info));
        if (madeSince(app, kept))
        {
            // Nothing moves and no preference changes: that profile stays in use, this one stays set aside, listed.
            Log.w(TAG, "bringBack: a profile made since stays in its places");
            return;
        }

        moveBack(new File(kept, DBS), app.getDir("dbs", Context.MODE_PRIVATE));
        moveBack(new File(kept, VFS), app.getDir("vfs", Context.MODE_PRIVATE));
        moveBack(new File(kept, RESTORE), app.getDir("restore", Context.MODE_PRIVATE));
        final File[] files = new File(kept, FILES).listFiles();
        if (files != null)
        {
            for (final File file : files)
            {
                moveBack(file, new File(app.getFilesDir(), file.getName()));
            }
        }
        deleteIfEmpty(new File(kept, FILES));
        moveBack(new File(kept, WALLPAPERS), new File(app.getNoBackupFilesDir(), KqPhotoFolder.WALLPAPERS));
        moveBack(new File(kept, LOCK), AppLockHelper.vaultFile(app).getParentFile());
        moveBack(new File(kept, LOCK_COPY), new File(app.getNoBackupFilesDir(), LOCK_COPY));

        final SharedPreferences.Editor editor = prefs(app).edit();
        for (final String key : carried(true))
        {
            editor.remove(key);
        }
        editor.remove(DbSecretKeyStorage.PREFS_SESSION_LOGGED_IN)
              .remove("kq_identity_block_count")
              .remove(CheckPasswordActivity.PREF_PROFILE_NOT_OPENED);
        restore(editor, json.optJSONObject("prefs"));
        if (!editor.commit())
        {
            throw new IOException("the preferences of the profile");
        }
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "";
        // KHANDAQ (docs/KEEP-HISTORY.md, H1): its pins as they were, in place of any there, before profile.json goes.
        // profile.json an earlier version wrote holds none, and the pins stay as they are.
        final JSONObject pins = json.optJSONObject(PINS);
        if (pins != null)
        {
            putPins(app, pins);
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, H1b): the state of its chats as it was, in place of any there, only the keys
        // of that state, each into its own file; none from profile.json an earlier version wrote.
        final JSONObject state = json.optJSONObject(CHAT_STATE);
        if (state != null)
        {
            putChatState(app, state);
        }

        final String[] left = kept.list();
        if (left != null && left.length == 1 && INFO.equals(left[0]))
        {
            DeleteGuard.deleteTree(app, kept);
        }
        else
        {
            Log.w(TAG, "bringBack: parts whose places were taken stay set aside");
        }
        Log.i(TAG, "bringBack: done");
    }

    // ---------------------------------------------------------------------------------------------
    // Delete
    // ---------------------------------------------------------------------------------------------

    /** Deletes the profile set aside in {@code folder}, asked on the screen first; false when it could not. */
    static boolean delete(@NonNull final Context context, @NonNull final String folder)
    {
        if (Spaces.secondLive() || !isKeptName(BASE, folder))
        {
            return false;
        }
        final File kept = new File(folder(context), folder);
        return kept.isDirectory() && DeleteGuard.deleteTree(context, kept) && !kept.exists();
    }

    /** Erase everything: every profile set aside, whatever it holds. */
    static void deleteAll(@NonNull final Context context)
    {
        final File[] entries = folder(context).listFiles();
        if (entries == null)
        {
            return;
        }
        for (final File entry : entries)
        {
            DeleteGuard.deleteTree(context, entry);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Files
    // ---------------------------------------------------------------------------------------------

    private static SharedPreferences prefs(final Context context)
    {
        return PreferenceManager.getDefaultSharedPreferences(context);
    }

    /** The Tox save of {@code filesDir} and every copy named from it. */
    private static List<File> saves(@Nullable final File filesDir)
    {
        final List<File> saves = new ArrayList<>();
        final File[] files = filesDir == null ? null : filesDir.listFiles();
        if (files != null)
        {
            for (final File file : files)
            {
                if (file.getName().startsWith(SAVE_PREFIX))
                {
                    saves.add(file);
                }
            }
        }
        return saves;
    }

    private static boolean holdsAny(@Nullable final File folder)
    {
        final String[] names = folder == null ? null : folder.list();
        return names != null && names.length > 0;
    }

    /**
     * {@code from} into {@code kept} under {@code name}. An empty folder holds nothing to keep (Context.getDir makes
     * one again in place of one moved): it stays. A name taken already takes a number after it: nothing is written
     * over.
     */
    private static void moveInto(final File from, final File kept, final String name) throws IOException
    {
        if (!from.exists() || (from.isDirectory() && !holdsAny(from)))
        {
            return;
        }
        File to = new File(kept, name);
        int number = 2;
        while (to.exists())
        {
            to = new File(kept, name + "-" + number);
            number++;
        }
        if (!mover.move(from, to))
        {
            throw new IOException("a part did not move aside: " + name);
        }
    }

    /**
     * {@code from} back to {@code place}. The empty folder Context.getDir made in its place goes first; a place that
     * holds anything stays as it is, and so does {@code from}.
     */
    private static void moveBack(final File from, final File place) throws IOException
    {
        if (!from.exists())
        {
            return;
        }
        if (place.isDirectory() && !holdsAny(place))
        {
            //noinspection ResultOfMethodCallIgnored
            place.delete();
        }
        if (place.exists())
        {
            Log.w(TAG, "moveBack: the place of " + from.getName() + " is taken, it stays set aside");
            return;
        }
        final File parent = place.getParentFile();
        if (parent != null)
        {
            mkdirs(parent);
        }
        if (!mover.move(from, place))
        {
            throw new IOException("a part did not move back: " + from.getName());
        }
    }

    private static void deleteIfEmpty(final File folder)
    {
        if (folder.isDirectory() && !holdsAny(folder))
        {
            //noinspection ResultOfMethodCallIgnored
            folder.delete();
        }
    }

    private static void mkdirs(final File folder) throws IOException
    {
        if (!folder.isDirectory() && !folder.mkdirs())
        {
            throw new IOException("a folder could not be made");
        }
    }

    /** The preferences of {@code keys} that have a value, each with its type. */
    private static JSONObject snapshot(final SharedPreferences prefs, final Collection<String> keys)
            throws JSONException
    {
        final JSONObject out = new JSONObject();
        final Map<String, ?> all = prefs.getAll();
        for (final String key : keys)
        {
            final Object value = all.get(key);
            final JSONObject typed = new JSONObject();
            if (value instanceof String)
            {
                typed.put("string", value);
            }
            else if (value instanceof Boolean)
            {
                typed.put("boolean", value);
            }
            else if (value instanceof Integer)
            {
                typed.put("int", value);
            }
            else if (value instanceof Long)
            {
                typed.put("long", value);
            }
            else if (value instanceof Float)
            {
                typed.put("float", ((Float) value).doubleValue());
            }
            else if (value instanceof Set)
            {
                // KHANDAQ (docs/KEEP-HISTORY.md, H1b): the stars of the chats.
                final List<String> items = new ArrayList<>();
                for (final Object item : (Set<?>) value)
                {
                    if (item instanceof String)
                    {
                        items.add((String) item);
                    }
                }
                Collections.sort(items);
                typed.put("stringSet", new JSONArray(items));
            }
            else
            {
                continue;
            }
            out.put(key, typed);
        }
        return out;
    }

    private static void restore(final SharedPreferences.Editor editor, @Nullable final JSONObject saved)
            throws JSONException
    {
        restore(editor, saved, key -> true);
    }

    /** As {@link #restore(SharedPreferences.Editor, JSONObject)}, of the keys {@code taken} says only. */
    private static void restore(final SharedPreferences.Editor editor, @Nullable final JSONObject saved,
                                final Predicate<String> taken) throws JSONException
    {
        if (saved == null)
        {
            return;
        }
        for (final Iterator<String> keys = saved.keys(); keys.hasNext(); )
        {
            final String key = keys.next();
            if (!taken.test(key))
            {
                continue;
            }
            final JSONObject typed = saved.getJSONObject(key);
            if (typed.has("string"))
            {
                editor.putString(key, typed.getString("string"));
            }
            else if (typed.has("boolean"))
            {
                editor.putBoolean(key, typed.getBoolean("boolean"));
            }
            else if (typed.has("int"))
            {
                editor.putInt(key, typed.getInt("int"));
            }
            else if (typed.has("long"))
            {
                editor.putLong(key, typed.getLong("long"));
            }
            else if (typed.has("float"))
            {
                editor.putFloat(key, (float) typed.getDouble("float"));
            }
            else if (typed.has("stringSet"))
            {
                final JSONArray items = typed.getJSONArray("stringSet");
                final Set<String> set = new HashSet<>();
                for (int i = 0; i < items.length(); i++)
                {
                    set.add(items.getString(i));
                }
                editor.putStringSet(key, set);
            }
        }
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, H1): the pins of the profile in use, typed as the preferences of profile.json. */
    private static JSONObject pins(final Context app) throws JSONException
    {
        final SharedPreferences messages = MessagePins.prefs(app);
        return new JSONObject().put(PINS_CHATS, snapshot(ChatPins.prefs(app), CHAT_PINS))
                               .put(PINS_MESSAGES, snapshot(messages, messagePinKeys(messages)));
    }

    private static List<String> messagePinKeys(final SharedPreferences messages)
    {
        final List<String> keys = new ArrayList<>();
        for (final String key : messages.getAll().keySet())
        {
            if (MessagePins.isPinKey(key))
            {
                keys.add(key);
            }
        }
        return keys;
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1): the pins in the stores of the app made those of {@code pins} (the member of
     * profile.json), exactly; none for null. The other keys of those stores, the stars of the chats and the places
     * they were left, stay as they are.
     */
    private static void putPins(final Context app, @Nullable final JSONObject pins) throws IOException, JSONException
    {
        final SharedPreferences.Editor chats = ChatPins.prefs(app).edit();
        for (final String key : CHAT_PINS)
        {
            chats.remove(key);
        }
        restore(chats, pins == null ? null : pins.optJSONObject(PINS_CHATS), CHAT_PINS::contains);
        if (!chats.commit())
        {
            throw new IOException("the pins of the chats");
        }
        final SharedPreferences messages = MessagePins.prefs(app);
        final SharedPreferences.Editor editor = messages.edit();
        for (final String key : messagePinKeys(messages))
        {
            editor.remove(key);
        }
        restore(editor, pins == null ? null : pins.optJSONObject(PINS_MESSAGES), MessagePins::isPinKey);
        if (!editor.commit())
        {
            throw new IOException("the pins of the messages");
        }
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, H1b): whether {@code key} of {@code file} is of the state of the chats. */
    private static boolean stateKey(final String file, final String key)
    {
        switch (file)
        {
            case ChatPins.PREFS_NAME:
                return ChatFavoritesHelper.PREFS_KEY.equals(key);
            case MessagePins.PREFS_NAME:
                return key.startsWith(ChatResumeStore.PREFIX) || key.startsWith(ForumTopicScreens.FEED_KEY_PREFIX);
            case CircleRows.SEEN:
                return CircleRows.isSeenKey(key);
            case NewMemberHistoryStore.PREFS_NAME:
                return NewMemberHistoryStore.isStoreKey(key);
            case GroupHiddenList.PREFS_NAME:
                return GroupHiddenList.isStoreKey(key);
            case GroupModeration.PREFS_NAME:
                return GroupModeration.isStoreKey(key);
            default:
                return false;
        }
    }

    /** The keys of the state of the chats in {@code file}, whose store is {@code store}. */
    private static List<String> stateKeys(final String file, final SharedPreferences store)
    {
        final List<String> keys = new ArrayList<>();
        for (final String key : store.getAll().keySet())
        {
            if (stateKey(file, key))
            {
                keys.add(key);
            }
        }
        return keys;
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, H1b): the state of the chats of the profile in use, file by file, typed. */
    private static JSONObject chatState(final Context app) throws JSONException
    {
        final JSONObject state = new JSONObject();
        for (final String file : STATE_FILES)
        {
            final SharedPreferences store = app.getSharedPreferences(file, Context.MODE_PRIVATE);
            state.put(file, snapshot(store, stateKeys(file, store)));
        }
        return state;
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1b): the state of the chats in the stores of the app made that of {@code state}
     * (the member of profile.json), exactly, file by file; none for null. Only the keys of that state go into each
     * file (stateKey), and no file or key profile.json names beyond them is put: the other keys of those files, the
     * pins among them, stay as they are.
     */
    private static void putChatState(final Context app, @Nullable final JSONObject state)
            throws IOException, JSONException
    {
        for (final String file : STATE_FILES)
        {
            final SharedPreferences store = app.getSharedPreferences(file, Context.MODE_PRIVATE);
            final SharedPreferences.Editor editor = store.edit();
            for (final String key : stateKeys(file, store))
            {
                editor.remove(key);
            }
            restore(editor, state == null ? null : state.optJSONObject(file), key -> stateKey(file, key));
            if (!editor.commit())
            {
                throw new IOException("the state of the chats");
            }
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1b): Delete profile and Erase everything (DbSecretKeyStorage.wipeUserProfile):
     * the pins and the state of the chats of the profile in use go, all of what a set aside takes with it. Those of a
     * profile set aside are in its profile.json and stay there.
     */
    static void forgetChats(@NonNull final Context context) throws IOException, JSONException
    {
        final Context app = context.getApplicationContext();
        putPins(app, null);
        putChatState(app, null);
    }

    /** The bytes into a file beside {@code file}, synced, then renamed over it: whole or not there at all. */
    private static void writeAtomically(final File file, final byte[] bytes) throws IOException
    {
        final File next = new File(file.getPath() + ".new");
        try (FileOutputStream out = new FileOutputStream(next))
        {
            out.write(bytes);
            out.getFD().sync();
        }
        if (!next.renameTo(file))
        {
            //noinspection ResultOfMethodCallIgnored
            next.delete();
            throw new IOException("profile.json");
        }
    }

    private static String readText(final File file) throws IOException
    {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] buf = new byte[8192];
        try (InputStream in = new FileInputStream(file))
        {
            int n;
            while ((n = in.read(buf)) > 0)
            {
                bytes.write(buf, 0, n);
            }
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }
}
