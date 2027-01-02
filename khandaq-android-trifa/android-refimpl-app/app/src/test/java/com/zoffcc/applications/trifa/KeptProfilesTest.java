package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): a profile that does not open, and one whose password is
 * forgotten, is set aside, never deleted. Its files move whole into a folder of app_kept named by the shared rule of
 * kept copies (tools/keep-history), every copy of its key, the salt of its password, its anchor and its name in
 * profile.json beside them; the start goes on to the first launch. Open brings one back as it was and sets the profile
 * in use aside the same way. Delete takes one, Erase everything takes all, a delete of the profile in use takes none.
 * A start cut short in the middle finishes the work at the next start, and nothing starts Tox by itself meanwhile.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class KeptProfilesTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** 2027-01-01 10:20:30 UTC, the moment of the shared vectors. */
    private static final long MOMENT = 1_798_798_830L;
    private static final String STAMP = "20270101T102030Z";
    private static final String FIRST = "profile.kept-" + STAMP;
    private static final String PHOTO = "0123456789abcdef0123456789abcdef.jpg";

    private Context context;
    private SharedPreferences prefs;
    private KeptProfiles.Mover moverBefore;
    private KeptProfiles.Clock clockBefore;
    private String userHashBefore;

    /** The process ends here, in the middle of the work: nothing after it runs, no catch of an exception either. */
    private static final class ProcessEnds extends Error
    {
    }

    /** A profile in its places, with bytes of its own in each file. */
    private final class Profile
    {
        final String tag;
        final File database;
        final File journal;
        final File store;
        final File save;
        final File parked;
        final File firstPhoto;
        final File wallpaper;
        final File restore;

        Profile(final String tag) throws IOException
        {
            this.tag = tag;
            database = touch(new File(context.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME),
                             bytes(tag + " database", 2048));
            journal = touch(new File(database.getPath() + "-wal"), bytes(tag + " journal", 64));
            store = touch(new File(context.getDir("vfs", Context.MODE_PRIVATE), MainActivity.MAIN_VFS_NAME),
                          bytes(tag + " store", 4096));
            save = touch(new File(context.getFilesDir(), "savedata.tox"), bytes(tag + " save", 96));
            parked = touch(new File(context.getFilesDir(), "savedata.tox.broken.1767225600000"),
                           bytes(tag + " parked", 96));
            firstPhoto = touch(AirFirstPhoto.file(context), bytes(tag + " first photo", 32));
            wallpaper = touch(new File(new File(new File(context.getNoBackupFilesDir(), KqPhotoFolder.WALLPAPERS),
                                                KqPhotoFolder.MAIN), PHOTO), bytes(tag + " wallpaper", 128));
            restore = touch(new File(context.getDir("restore", Context.MODE_PRIVATE), "state"),
                            bytes(tag + " restore", 8));
            prefs.edit()
                 .putString("DB_secrect_key_enc", "enc-" + tag).putString("DB_secrect_key_iv", "iv-" + tag)
                 .putString("DB_secrect_key_devbk_enc", "devbk-" + tag).putString("DB_secrect_key_devbk_iv", "dviv-" + tag)
                 .putString("DB_last_working_key_enc", "last-" + tag).putString("DB_last_working_key_iv", "liv-" + tag)
                 .putBoolean("DB_secrect_key_keystore_migrated", true)
                 .putString("DB_secret_salt", "salt-" + tag)
                 .putString(DbSecretKeyStorage.PREFS_PROFILE_NAME, "Name " + tag)
                 .putString("kq_own_tox_pubkey", anchor(tag))
                 .putBoolean("PW_SET_SCREEN_DONE", true)
                 .putBoolean(DbSecretKeyStorage.PREFS_SESSION_LOGGED_IN, true)
                 .putBoolean(CheckPasswordActivity.PREF_PROFILE_NOT_OPENED, true)
                 .putInt("kq_identity_block_count", 3)
                 .commit();
        }

        /** Each file of this profile, by its place in a kept folder, with its bytes. */
        void keptWhole(final File folder) throws IOException
        {
            same(bytes(tag + " database", 2048), new File(folder, "dbs/" + MainActivity.MAIN_DB_NAME));
            same(bytes(tag + " journal", 64), new File(folder, "dbs/" + MainActivity.MAIN_DB_NAME + "-wal"));
            same(bytes(tag + " store", 4096), new File(folder, "vfs/" + MainActivity.MAIN_VFS_NAME));
            same(bytes(tag + " save", 96), new File(folder, "files/savedata.tox"));
            same(bytes(tag + " parked", 96), new File(folder, "files/" + parked.getName()));
            same(bytes(tag + " first photo", 32), new File(folder, "files/" + firstPhoto.getName()));
            same(bytes(tag + " wallpaper", 128), new File(folder, "wallpapers/" + KqPhotoFolder.MAIN + "/" + PHOTO));
            same(bytes(tag + " restore", 8), new File(folder, "restore/state"));
        }

        /** Each file of this profile in its place, with its bytes. */
        void inPlace() throws IOException
        {
            same(bytes(tag + " database", 2048), database);
            same(bytes(tag + " journal", 64), journal);
            same(bytes(tag + " store", 4096), store);
            same(bytes(tag + " save", 96), save);
            same(bytes(tag + " parked", 96), parked);
            same(bytes(tag + " first photo", 32), firstPhoto);
            same(bytes(tag + " wallpaper", 128), wallpaper);
            same(bytes(tag + " restore", 8), restore);
        }

        /** None of its files in the places of a profile. */
        void gone()
        {
            for (final File file : new File[]{database, journal, store, save, parked, firstPhoto, wallpaper, restore})
            {
                assertFalse(file.getName() + " left in its place", file.exists());
            }
        }

        /** The preferences of its key and of what opens it, as they are on the phone. */
        void prefsInPlace()
        {
            assertEquals("enc-" + tag, prefs.getString("DB_secrect_key_enc", ""));
            assertEquals("iv-" + tag, prefs.getString("DB_secrect_key_iv", ""));
            assertEquals("devbk-" + tag, prefs.getString("DB_secrect_key_devbk_enc", ""));
            assertEquals("last-" + tag, prefs.getString("DB_last_working_key_enc", ""));
            assertTrue(prefs.getBoolean("DB_secrect_key_keystore_migrated", false));
            assertEquals("salt-" + tag, prefs.getString("DB_secret_salt", ""));
            assertEquals("Name " + tag, DbSecretKeyStorage.loadProfileName(context));
            assertEquals(anchor(tag), prefs.getString("kq_own_tox_pubkey", ""));
            assertTrue(prefs.getBoolean("PW_SET_SCREEN_DONE", false));
        }
    }

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().clear().commit();
        clearStores();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
        moverBefore = KeptProfiles.mover;
        clockBefore = KeptProfiles.clock;
        KeptProfiles.clock = () -> MOMENT;
        userHashBefore = TRIFAGlobals.PREF__DB_secrect_key__user_hash;
    }

    @After
    public void tearDown()
    {
        KeptProfiles.mover = moverBefore;
        KeptProfiles.clock = clockBefore;
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = userHashBefore;
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
        prefs.edit().clear().commit();
        clearStores();
    }

    /** The stores of the pins and of the state of the chats emptied (ChatPins and MessagePins among them). */
    private void clearStores()
    {
        for (final String file : STATE_FILES)
        {
            store(file).edit().clear().commit();
        }
    }

    private static String anchor(final String tag)
    {
        final StringBuilder key = new StringBuilder();
        while (key.length() < 64)
        {
            key.append(tag.toUpperCase(java.util.Locale.ROOT)).append('1');
        }
        return key.substring(0, 64);
    }

    private static byte[] bytes(final String text, final int length)
    {
        final byte[] out = new byte[length];
        final byte[] words = text.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < length; i++)
        {
            out[i] = words[i % words.length];
        }
        return out;
    }

    private static File touch(final File file, final byte[] content) throws IOException
    {
        assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
        Files.write(file.toPath(), content);
        return file;
    }

    private static void same(final byte[] expected, final File file) throws IOException
    {
        assertTrue(file.getPath() + " is there", file.isFile());
        assertArrayEquals(file.getPath(), expected, Files.readAllBytes(file.toPath()));
    }

    private File kept(final String folder)
    {
        return new File(KeptProfiles.folder(context), folder);
    }

    private static JSONObject keptPrefs(final File folder) throws Exception
    {
        final String text = new String(Files.readAllBytes(new File(folder, KeptProfiles.INFO).toPath()),
                                       StandardCharsets.UTF_8);
        return new JSONObject(text).getJSONObject("prefs");
    }

    private static JSONObject keptInfo(final File folder) throws Exception
    {
        return new JSONObject(new String(Files.readAllBytes(new File(folder, KeptProfiles.INFO).toPath()),
                                         StandardCharsets.UTF_8));
    }

    // ---- KHANDAQ (docs/KEEP-HISTORY.md, H1): the pins of a profile, by its tag ----

    private static String person(final String tag)
    {
        return ChatFavoritesHelper.friendKey(anchor(tag));
    }

    /** The id of a group of the profile. */
    private static String circleId(final String tag)
    {
        return anchor(tag + "d").toLowerCase(Locale.ROOT);
    }

    private static String circle(final String tag)
    {
        return ChatFavoritesHelper.groupKey(circleId(tag));
    }

    /**
     * The pins the person of the profile made: a person's chat, then a group's, so the group stands first; Saved
     * Messages unpinned in profile "a"; two messages of the person's chat and one of the group's. Pinned already, they
     * stay as they are.
     */
    private void pin(final String tag)
    {
        final SharedPreferences chats = ChatPins.prefs(context);
        if (!ChatPins.isPinned(chats, person(tag)))
        {
            assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(chats, person(tag)));
        }
        if (!ChatPins.isPinned(chats, circle(tag)))
        {
            assertEquals(ChatPins.Toggle.PINNED, ChatPins.toggle(chats, circle(tag)));
        }
        ChatPins.setSavedPinned(chats, !"a".equals(tag));
        final SharedPreferences messages = MessagePins.prefs(context);
        MessagePins.pin(messages, MessagePins.directKey(anchor(tag)), 41L);
        MessagePins.pin(messages, MessagePins.directKey(anchor(tag)), 57L);
        MessagePins.pin(messages, MessagePins.groupKey(circleId(tag)), 7L);
    }

    /** The pins of the profile, and none other, in the stores of the app. */
    private void pinsInPlace(final String tag)
    {
        final SharedPreferences chats = ChatPins.prefs(context);
        assertEquals(Arrays.asList(circle(tag), person(tag)), ChatPins.pinned(chats));
        assertEquals("Saved Messages", !"a".equals(tag), ChatPins.savedPinned(chats));
        final SharedPreferences messages = MessagePins.prefs(context);
        assertEquals(Arrays.asList(41L, 57L), MessagePins.pinnedIds(messages, MessagePins.directKey(anchor(tag))));
        assertEquals("the slot an earlier version reads", 57L,
                     messages.getLong(MessagePins.directKey(anchor(tag)), MessagePins.NONE));
        assertEquals(Collections.singletonList(7L),
                     MessagePins.pinnedIds(messages, MessagePins.groupKey(circleId(tag))));
        assertEquals("the pins of its messages, no other", 4, pinKeys(messages).size());
    }

    /** No pin of any profile in the stores of the app. */
    private void noPins()
    {
        final SharedPreferences chats = ChatPins.prefs(context);
        assertEquals("no chat pinned", Collections.emptyList(), ChatPins.pinned(chats));
        assertTrue("Saved Messages pinned, as in a new profile", ChatPins.savedPinned(chats));
        assertEquals("no message pinned", Collections.emptyList(), pinKeys(MessagePins.prefs(context)));
    }

    private static List<String> pinKeys(final SharedPreferences messages)
    {
        final List<String> keys = new ArrayList<>();
        for (final String key : messages.getAll().keySet())
        {
            if (key.startsWith("f:") || key.startsWith("g:") || key.startsWith("list:"))
            {
                keys.add(key);
            }
        }
        Collections.sort(keys);
        return keys;
    }

    /** No pin was let in among the preferences of the app, nor among those of profile.json. */
    private static void noPinAmong(final Iterator<String> keys)
    {
        while (keys.hasNext())
        {
            final String key = keys.next();
            assertFalse("a pin among the preferences: " + key,
                        "pins".equals(key) || ChatPins.PINNED.equals(key) || ChatPins.SAVED_UNPINNED.equals(key)
                        || key.startsWith("f:") || key.startsWith("g:") || key.startsWith("list:"));
        }
    }

    /** The pins of the profile in the stores of the app cleared, as a set aside of this version leaves them. */
    private void clearPins()
    {
        ChatPins.prefs(context).edit().remove(ChatPins.PINNED).remove(ChatPins.SAVED_UNPINNED).commit();
        final SharedPreferences messages = MessagePins.prefs(context);
        final SharedPreferences.Editor editor = messages.edit();
        for (final String key : pinKeys(messages))
        {
            editor.remove(key);
        }
        editor.commit();
    }

    /** profile.json in {@code folder}, with its member "pins" as this version writes it, or without it. */
    private static void rewriteInfo(final File folder, final String tag, final boolean withPins) throws Exception
    {
        final JSONObject info = keptInfo(folder);
        if (!withPins)
        {
            info.remove("pins");
        }
        else if (!info.has("pins"))
        {
            final String chat = MessagePins.directKey(anchor(tag));
            final String group = MessagePins.groupKey(circleId(tag));
            info.put("pins", new JSONObject()
                    .put("chats", new JSONObject()
                            .put(ChatPins.PINNED, new JSONObject().put("string", circle(tag) + "\n" + person(tag)))
                            .put(ChatPins.SAVED_UNPINNED, new JSONObject().put("boolean", true)))
                    .put("messages", new JSONObject()
                            .put(chat, new JSONObject().put("long", 57L))
                            .put(MessagePins.listKey(chat), new JSONObject().put("string", "41,57"))
                            .put(group, new JSONObject().put("long", 7L))
                            .put(MessagePins.listKey(group), new JSONObject().put("string", "7"))));
        }
        Files.write(new File(folder, KeptProfiles.INFO).toPath(), info.toString().getBytes(StandardCharsets.UTF_8));
    }

    // ---- KHANDAQ (docs/KEEP-HISTORY.md, H1b): the state of the chats of a profile, by its tag ----

    /** The files of the pins and of the state of the chats, as their stores name them. */
    private static final String[] STATE_FILES = {ChatPins.PREFS_NAME, MessagePins.PREFS_NAME, "khandaq_circles_seen",
                                                 NewMemberHistoryStore.PREFS_NAME, GroupHiddenList.PREFS_NAME,
                                                 GroupModeration.PREFS_NAME};

    private SharedPreferences store(final String file)
    {
        return context.getSharedPreferences(file, Context.MODE_PRIVATE);
    }

    /** Whether a key of a file is of the state of the chats, as their stores write it; the pins are not. */
    private static boolean stateKey(final String file, final String key)
    {
        switch (file)
        {
            case ChatPins.PREFS_NAME:
                return "favorite_keys".equals(key);
            case MessagePins.PREFS_NAME:
                return key.startsWith("resume:") || key.startsWith("forum_feed:");
            case "khandaq_circles_seen":
                return key.matches("[pg][0-9]+");
            case NewMemberHistoryStore.PREFS_NAME:
                return "serves".equals(key) || key.matches("(held|own|joined|attempt|served|preview):.+");
            case GroupHiddenList.PREFS_NAME:
                return key.startsWith("at:") || key.startsWith("hidden:");
            case GroupModeration.PREFS_NAME:
                return key.startsWith("entries:") || key.startsWith("line:");
            default:
                throw new AssertionError(file);
        }
    }

    /** A time of the profile, its own. */
    private static long at(final String tag)
    {
        return 1_765_500_000_000L + 1000L * tag.charAt(0);
    }

    /** A row of a circle of the profile, its own. */
    private static long row(final String tag)
    {
        return 40L + tag.charAt(0);
    }

    /**
     * What the person of the profile left of its chats outside the database, in each store of that state: both chats
     * starred, the places they were left, the topics of its group shown as messages, a circle of each played, what its
     * group shows a new member, the group's hidden list and its moderation. Left already (its star), it stays as it is.
     */
    private void chatState(final String tag)
    {
        if (ChatFavoritesHelper.isFavorite(context, person(tag)))
        {
            return;
        }
        assertTrue(ChatFavoritesHelper.toggleFavoriteKey(context, person(tag)));
        assertTrue(ChatFavoritesHelper.toggleFavoriteKey(context, circle(tag)));
        final String group = circleId(tag);
        MessagePins.prefs(context).edit()
                   .putString(ChatResumeStore.placeKey(MessagePins.directKey(anchor(tag))), "41," + at(tag) + ",12")
                   .putString(ChatResumeStore.placeKey(MessagePins.groupKey(group)), "7," + at(tag) + ",0")
                   .commit();
        ForumTopicScreens.setShowsAsMessages(context, group, true);
        CircleRows.markPlayed(context, false, row(tag));
        CircleRows.markPlayed(context, true, row(tag) + 1);
        final SharedPreferences history = NewMemberHistoryStore.prefs(context);
        NewMemberHistoryStore.choose(history, group, true);
        NewMemberHistoryStore.joined(history, group, at(tag), true);
        NewMemberHistoryStore.served(history, group, anchor(tag + "m"), at(tag));
        NewMemberHistoryStore.markPreview(history, group, "5e1f" + tag, true);
        store(GroupHiddenList.PREFS_NAME).edit().putLong("at:" + group, at(tag)).putBoolean("hidden:" + group, true)
                                         .commit();
        store(GroupModeration.PREFS_NAME).edit().putString("entries:" + group, "AAEC" + tag)
                                         .putString("line:" + group, "line of " + tag).commit();
    }

    /** The state of the chats in the stores of the app, file by file, each key with its value. */
    private Map<String, Map<String, Object>> stateInPlace()
    {
        final Map<String, Map<String, Object>> all = new TreeMap<>();
        for (final String file : STATE_FILES)
        {
            final Map<String, Object> keys = new TreeMap<>();
            for (final Map.Entry<String, ?> entry : store(file).getAll().entrySet())
            {
                if (stateKey(file, entry.getKey()))
                {
                    keys.put(entry.getKey(), entry.getValue());
                }
            }
            all.put(file, keys);
        }
        return all;
    }

    /** No state of any chat in the stores of the app. */
    private static Map<String, Map<String, Object>> noState()
    {
        final Map<String, Map<String, Object>> none = new TreeMap<>();
        for (final String file : STATE_FILES)
        {
            none.put(file, new TreeMap<>());
        }
        return none;
    }

    /** The state of the chats taken out of the stores of the app, as a set aside of this version leaves them. */
    private void clearState()
    {
        for (final String file : STATE_FILES)
        {
            final SharedPreferences.Editor editor = store(file).edit();
            for (final String key : store(file).getAll().keySet())
            {
                if (stateKey(file, key))
                {
                    editor.remove(key);
                }
            }
            editor.commit();
        }
    }

    /** The member chatState of profile.json read back into values of the preferences, file by file. */
    private static Map<String, Map<String, Object>> stateOf(final JSONObject chatState) throws Exception
    {
        final Map<String, Map<String, Object>> all = new TreeMap<>();
        for (final Iterator<String> files = chatState.keys(); files.hasNext(); )
        {
            final String file = files.next();
            final JSONObject saved = chatState.getJSONObject(file);
            final Map<String, Object> keys = new TreeMap<>();
            for (final Iterator<String> names = saved.keys(); names.hasNext(); )
            {
                final String key = names.next();
                final JSONObject typed = saved.getJSONObject(key);
                assertEquals(key + ": one value, with its type", 1, typed.length());
                if (typed.has("string"))
                {
                    keys.put(key, typed.getString("string"));
                }
                else if (typed.has("boolean"))
                {
                    keys.put(key, typed.getBoolean("boolean"));
                }
                else if (typed.has("int"))
                {
                    keys.put(key, typed.getInt("int"));
                }
                else if (typed.has("long"))
                {
                    keys.put(key, typed.getLong("long"));
                }
                else if (typed.has("stringSet"))
                {
                    final JSONArray items = typed.getJSONArray("stringSet");
                    final Set<String> set = new HashSet<>();
                    for (int i = 0; i < items.length(); i++)
                    {
                        set.add(items.getString(i));
                    }
                    keys.put(key, set);
                }
                else
                {
                    fail(key + ": a type these stores do not write: " + typed);
                }
            }
            all.put(file, keys);
        }
        return all;
    }

    /** The state of the chats as profile.json holds it: file by file, each value with its type. */
    private static JSONObject typed(final Map<String, Map<String, Object>> state) throws Exception
    {
        final JSONObject out = new JSONObject();
        for (final Map.Entry<String, Map<String, Object>> file : state.entrySet())
        {
            final JSONObject keys = new JSONObject();
            for (final Map.Entry<String, Object> key : file.getValue().entrySet())
            {
                final Object value = key.getValue();
                if (value instanceof Set)
                {
                    keys.put(key.getKey(), new JSONObject().put("stringSet", new JSONArray((Set<?>) value)));
                    continue;
                }
                final String type = (value instanceof String) ? "string" : (value instanceof Boolean) ? "boolean"
                                    : (value instanceof Integer) ? "int" : "long";
                keys.put(key.getKey(), new JSONObject().put(type, value));
            }
            out.put(file.getKey(), keys);
        }
        return out;
    }

    /** No key of the state of the chats among {@code keys}. */
    private static void noStateAmong(final Iterator<String> keys)
    {
        while (keys.hasNext())
        {
            final String key = keys.next();
            assertFalse("the state of the chats there: " + key, "chatState".equals(key));
            for (final String file : STATE_FILES)
            {
                assertFalse(file + " " + key, stateKey(file, key));
            }
        }
    }

    /** profile.json in {@code folder} with {@code chatState} as its member, without it for null. */
    private static void rewriteState(final File folder, final JSONObject chatState) throws Exception
    {
        final JSONObject info = keptInfo(folder);
        info.remove("chatState");
        if (chatState != null)
        {
            info.put("chatState", chatState);
        }
        Files.write(new File(folder, KeptProfiles.INFO).toPath(), info.toString().getBytes(StandardCharsets.UTF_8));
    }

    private StartGate.Row gate()
    {
        return StartGate.row(StartGate.read(context, ToxStart.Why.RESTART));
    }

    private List<String> folders()
    {
        final List<String> names = new ArrayList<>();
        for (final KeptProfiles.Kept one : KeptProfiles.list(context))
        {
            names.add(one.folder);
        }
        return names;
    }

    private void setAside(final String reason)
    {
        assertTrue(KeptProfiles.askSetAside(context, reason));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
    }

    private File[] lockFiles(final boolean levelTwo) throws IOException
    {
        final File lock = AppLockHelper.vaultFile(context).getParentFile();
        final List<File> files = new ArrayList<>(Arrays.asList(touch(new File(lock, "vault.bin"), bytes("vault", 64)),
                                                               touch(new File(lock, "bio.bin"), bytes("bio", 16)),
                                                               touch(new File(lock, "state"), bytes("state", 16)),
                                                               touch(new File(context.getNoBackupFilesDir(),
                                                                              "lock-state-copy"), bytes("copy", 16))));
        if (levelTwo)
        {
            files.add(touch(new File(lock, "key.bin"), bytes("key", 48)));
        }
        prefs.edit().putBoolean(AppLockHelper.PREF_ENABLED, true).putString(AppLockHelper.PREF_PIN_HASH, "hash")
             .putString(AppLockHelper.PREF_PIN_SALT, "pin-salt").putBoolean(AppLockHelper.PREF_ERASE_AFTER_TEN, true)
             .putString(LockKeystoreBinding.PREF_ALIAS, LockKeystoreBinding.ALIAS_B).commit();
        return files.toArray(new File[0]);
    }

    @Test
    public void the_names_are_those_of_the_shared_rule()
    {
        final List<String> none = Collections.emptyList();
        assertEquals(FIRST, KeptProfiles.keptName("profile", "kept", MOMENT, none));
        assertEquals("database.kept-" + STAMP, KeptProfiles.keptName("database", "kept", MOMENT, none));
        assertEquals("database.restored-" + STAMP, KeptProfiles.keptName("database", "restored", MOMENT, none));
        assertEquals("database.kept-" + STAMP + "-2", KeptProfiles.keptName(
                "database", "kept", MOMENT, Arrays.asList("database", "database.kept-" + STAMP)));
        assertEquals("database.kept-" + STAMP + "-3", KeptProfiles.keptName(
                "database", "kept", MOMENT, Arrays.asList("database.kept-" + STAMP, "database.kept-" + STAMP + "-2")));
        assertEquals("a name taken in another case is taken", "database.kept-" + STAMP + "-2",
                     KeptProfiles.keptName("database", "kept", MOMENT, Collections.singletonList(
                             "DATABASE.KEPT-" + STAMP)));
        assertEquals("the last second of a year", "database.kept-20261231T235959Z",
                     KeptProfiles.keptName("database", "kept", MOMENT - 37_230 - 1, none));

        final List<String> entries = Arrays.asList("database", "database.lock", "database.corrupt",
                                                   "database.kept-" + STAMP, "database.kept-" + STAMP + "-2",
                                                   "database.kept-" + STAMP + ".attempts",
                                                   "database.restored-" + STAMP, "database.kept-2027",
                                                   "database.kept-" + STAMP + "X", "other.kept-" + STAMP);
        final List<String> said = new ArrayList<>();
        for (final String entry : entries)
        {
            if (KeptProfiles.isKeptName("database", entry))
            {
                said.add(entry);
            }
        }
        assertEquals(Arrays.asList("database.kept-" + STAMP, "database.kept-" + STAMP + "-2"), said);
    }

    @Test
    public void a_profile_set_aside_keeps_all_it_had_and_the_start_goes_on_to_the_first_launch() throws Exception
    {
        final Profile a = new Profile("a");
        assertTrue(KeptProfiles.askSetAside(context, KeptProfiles.REASON_NOT_OPENED));
        assertTrue(KeptProfiles.pending(context));
        assertEquals("nothing starts Tox by itself meanwhile", StartGate.Row.ERASING, gate());
        a.inPlace();

        KeptProfiles.finishPending(context);
        assertFalse("the note goes last", KeptProfiles.pending(context));
        final List<KeptProfiles.Kept> list = KeptProfiles.list(context);
        assertEquals(1, list.size());
        assertEquals(FIRST, list.get(0).folder);
        assertEquals("Name a", list.get(0).name);
        assertEquals(MOMENT, list.get(0).setAsideAt);
        assertEquals(KeptProfiles.REASON_NOT_OPENED, list.get(0).reason);
        a.keptWhole(kept(FIRST));
        a.gone();

        // Every copy of its key, the salt of its password, its anchor and its name went with it, none stays.
        final JSONObject saved = keptPrefs(kept(FIRST));
        assertEquals("enc-a", saved.getJSONObject("DB_secrect_key_enc").getString("string"));
        assertEquals("devbk-a", saved.getJSONObject("DB_secrect_key_devbk_enc").getString("string"));
        assertEquals("last-a", saved.getJSONObject("DB_last_working_key_enc").getString("string"));
        assertTrue(saved.getJSONObject("DB_secrect_key_keystore_migrated").getBoolean("boolean"));
        assertEquals("salt-a", saved.getJSONObject("DB_secret_salt").getString("string"));
        assertEquals(anchor("a"), saved.getJSONObject("kq_own_tox_pubkey").getString("string"));
        assertEquals("Name a", saved.getJSONObject(DbSecretKeyStorage.PREFS_PROFILE_NAME).getString("string"));
        assertTrue(saved.getJSONObject("PW_SET_SCREEN_DONE").getBoolean("boolean"));
        assertFalse("a session logged in is not kept", saved.has(DbSecretKeyStorage.PREFS_SESSION_LOGGED_IN));
        for (final String key : new String[]{"DB_secrect_key_enc", "DB_secrect_key_iv", "DB_secrect_key_devbk_enc",
                                             "DB_last_working_key_enc", "DB_secrect_key_keystore_migrated",
                                             "DB_secret_salt", DbSecretKeyStorage.PREFS_PROFILE_NAME,
                                             "kq_own_tox_pubkey", DbSecretKeyStorage.PREFS_SESSION_LOGGED_IN,
                                             CheckPasswordActivity.PREF_PROFILE_NOT_OPENED, "kq_identity_block_count"})
        {
            assertFalse(key + " stays for the next profile", prefs.contains(key));
        }

        // The start goes on to the first launch (StartMainActivityWrapper.route), and Tox may start by itself again.
        assertFalse(prefs.getBoolean("PW_SET_SCREEN_DONE", true));
        assertFalse(DbSecretKeyStorage.hasExistingUserDatabase(context));
        assertNotEquals(StartGate.Row.ERASING, gate());
    }

    @Test
    public void a_set_aside_cut_short_is_finished_by_the_next_start() throws Exception
    {
        final Profile a = new Profile("a");
        assertTrue(KeptProfiles.askSetAside(context, KeptProfiles.REASON_FORGOT));
        KeptProfiles.mover = (from, to) -> {
            if (from.getName().equals(KqPhotoFolder.WALLPAPERS))
            {
                throw new ProcessEnds();
            }
            return from.renameTo(to);
        };
        try
        {
            KeptProfiles.finishPending(context);
            fail("the process ends in the middle of the work");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            KeptProfiles.mover = moverBefore;
        }
        assertTrue("the store is aside", new File(kept(FIRST), "vfs/" + MainActivity.MAIN_VFS_NAME).isFile());
        assertTrue("and the save", new File(kept(FIRST), "files/savedata.tox").isFile());
        assertTrue("the database waits in its place: it moves last", a.database.isFile());
        assertTrue("so the start does not reach the first launch", DbSecretKeyStorage.hasExistingUserDatabase(context));
        assertTrue("with the note", KeptProfiles.pending(context));
        assertFalse("the keys left the preferences before the files moved", prefs.contains("DB_secrect_key_enc"));
        assertEquals("into profile.json", "enc-a",
                     keptPrefs(kept(FIRST)).getJSONObject("DB_secrect_key_enc").getString("string"));

        // The next start comes a minute later: it names no second folder and writes profile.json no second time.
        KeptProfiles.clock = () -> MOMENT + 60;
        KeptProfiles.finishPending(context);
        assertEquals(Collections.singletonList(FIRST), folders());
        a.keptWhole(kept(FIRST));
        a.gone();
        assertEquals("enc-a", keptPrefs(kept(FIRST)).getJSONObject("DB_secrect_key_enc").getString("string"));
        assertEquals(MOMENT, KeptProfiles.list(context).get(0).setAsideAt);
        assertFalse(prefs.contains("DB_secrect_key_enc"));
        assertFalse(KeptProfiles.pending(context));
    }

    @Test
    public void a_profile_made_while_a_set_aside_waits_stays_in_its_places_with_its_keys() throws Exception
    {
        final Profile a = new Profile("a");
        assertTrue(KeptProfiles.askSetAside(context, KeptProfiles.REASON_NOT_OPENED));
        // The work stops just after the database, the last part, moved: the note waits, the places are free.
        KeptProfiles.mover = (from, to) -> {
            final boolean moved = from.renameTo(to);
            if (from.getName().equals("app_dbs"))
            {
                throw new ProcessEnds();
            }
            return moved;
        };
        try
        {
            KeptProfiles.finishPending(context);
            fail("the process ends in the middle of the work");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            KeptProfiles.mover = moverBefore;
        }
        a.keptWhole(kept(FIRST));
        assertTrue(KeptProfiles.pending(context));

        // However a profile came to be made in those places meanwhile, the work moves nothing of it and clears none
        // of its preferences, and puts nothing of it in the folder of the other.
        final Profile b = new Profile("b");
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        b.inPlace();
        b.prefsInPlace();
        assertEquals(Collections.singletonList(FIRST), folders());
        assertFalse(new File(kept(FIRST), "dbs-2").exists());
        a.keptWhole(kept(FIRST));
        assertEquals("enc-a", keptPrefs(kept(FIRST)).getJSONObject("DB_secrect_key_enc").getString("string"));
    }

    @Test
    public void an_open_never_puts_a_profile_over_one_made_while_it_waits() throws Exception
    {
        final Profile a = new Profile("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        // The database of the one opened does not come back (its move is the first), and a profile is made meanwhile.
        KeptProfiles.mover = (from, to) -> !from.getParentFile().getName().equals(FIRST) && from.renameTo(to);
        KeptProfiles.finishPending(context);
        KeptProfiles.mover = moverBefore;
        assertTrue(KeptProfiles.pending(context));
        assertFalse(DbSecretKeyStorage.hasExistingUserDatabase(context));
        final Profile b = new Profile("b");

        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        b.inPlace();
        b.prefsInPlace();
        a.keptWhole(kept(FIRST));
        assertEquals("the one set aside stays listed", Collections.singletonList(FIRST), folders());
    }

    @Test
    public void a_restore_staged_while_a_set_aside_waits_is_left_for_its_start() throws Exception
    {
        final Profile a = new Profile("a");
        assertTrue(KeptProfiles.askSetAside(context, KeptProfiles.REASON_FORGOT));
        KeptProfiles.mover = (from, to) -> {
            final boolean moved = from.renameTo(to);
            if (from.getName().equals("app_dbs"))
            {
                throw new ProcessEnds();
            }
            return moved;
        };
        try
        {
            KeptProfiles.finishPending(context);
            fail("the process ends in the middle of the work");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            KeptProfiles.mover = moverBefore;
        }
        // A backup read and staged meanwhile (PasswordBackupHelper), to be put in place at its start.
        final File staged = touch(new File(context.getDir("restore", Context.MODE_PRIVATE), ProfileRestore.STATE),
                                  bytes("staged", 8));
        assertTrue(PasswordBackupHelper.restorePending(context));

        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        same(bytes("staged", 8), staged);
        assertFalse(new File(kept(FIRST), "restore-2").exists());
        a.keptWhole(kept(FIRST));
    }

    @Test
    public void on_the_way_back_a_place_that_holds_anything_is_not_written_over() throws Exception
    {
        final Profile a = new Profile("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        // A file in the place of its wallpapers, and no profile in the places.
        final File other = touch(new File(new File(new File(context.getNoBackupFilesDir(), KqPhotoFolder.WALLPAPERS),
                                                   KqPhotoFolder.MAIN), "other.jpg"), bytes("other", 16));
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));

        same(bytes("a database", 2048), a.database);
        a.prefsInPlace();
        same(bytes("other", 16), other);
        assertFalse("its wallpaper does not go over that place", a.wallpaper.exists());
        same(bytes("a wallpaper", 128), new File(kept(FIRST), "wallpapers/" + KqPhotoFolder.MAIN + "/" + PHOTO));
        assertEquals("that part stays set aside, listed", Collections.singletonList(FIRST), folders());
    }

    @Test
    public void an_open_from_the_first_launch_forgets_the_photo_picked_there_for_a_new_profile() throws Exception
    {
        final Profile a = new Profile("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        // The first launch: a photo picked for a new profile, then the profile set aside opened instead.
        touch(AirFirstPhoto.file(context), bytes("picked", 40));
        prefs.edit().putBoolean(AirFirstPhoto.PREF_PENDING, true).commit();
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));

        a.inPlace();
        a.prefsInPlace();
        assertFalse("nothing waits to become its photo", prefs.getBoolean(AirFirstPhoto.PREF_PENDING, false));
        assertTrue("nothing of it stays set aside", KeptProfiles.list(context).isEmpty());
    }

    @Test
    public void open_brings_a_profile_back_as_it_was_and_sets_the_one_in_use_aside() throws Exception
    {
        final Profile a = new Profile("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        // The first launch made a new profile an hour later.
        KeptProfiles.clock = () -> MOMENT + 3600;
        final Profile b = new Profile("b");

        assertTrue(KeptProfiles.askOpen(context, FIRST));
        assertEquals("nothing starts Tox by itself meanwhile", StartGate.Row.ERASING, gate());
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));

        a.inPlace();
        a.prefsInPlace();
        assertFalse("the sign-in page asks", prefs.getBoolean(DbSecretKeyStorage.PREFS_SESSION_LOGGED_IN, false));
        assertFalse(prefs.contains(CheckPasswordActivity.PREF_PROFILE_NOT_OPENED));
        assertTrue(DbSecretKeyStorage.hasExistingUserDatabase(context));

        final String second = "profile.kept-20270101T112030Z";
        final List<KeptProfiles.Kept> list = KeptProfiles.list(context);
        assertEquals(Collections.singletonList(second), folders());
        assertEquals("Name b", list.get(0).name);
        assertEquals(KeptProfiles.REASON_ANOTHER, list.get(0).reason);
        b.keptWhole(kept(second));
        assertEquals("enc-b", keptPrefs(kept(second)).getJSONObject("DB_secrect_key_enc").getString("string"));
        assertFalse("the folder of the one opened goes, empty", kept(FIRST).exists());
    }

    @Test
    public void an_open_cut_short_is_finished_by_the_next_start() throws Exception
    {
        final Profile a = new Profile("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        KeptProfiles.clock = () -> MOMENT + 3600;
        final Profile b = new Profile("b");
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.mover = (from, to) -> {
            if (from.getName().equals("vfs") && from.getParentFile().getName().equals(FIRST))
            {
                throw new ProcessEnds();
            }
            return from.renameTo(to);
        };
        try
        {
            KeptProfiles.finishPending(context);
            fail("the process ends in the middle of the work");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            KeptProfiles.mover = moverBefore;
        }
        final String second = "profile.kept-20270101T112030Z";
        b.keptWhole(kept(second));
        assertTrue("the database of the one opened is back", a.database.isFile());
        assertTrue("its store waits", new File(kept(FIRST), "vfs/" + MainActivity.MAIN_VFS_NAME).isFile());
        assertTrue(KeptProfiles.pending(context));

        KeptProfiles.finishPending(context);
        a.inPlace();
        a.prefsInPlace();
        b.keptWhole(kept(second));
        assertEquals(Collections.singletonList(second), folders());
        assertFalse(KeptProfiles.pending(context));
    }

    @Test
    public void an_open_of_nothing_kept_touches_nothing() throws Exception
    {
        final Profile a = new Profile("a");
        assertFalse("nothing kept under that name", KeptProfiles.askOpen(context, FIRST));
        assertFalse("never the name of another folder", KeptProfiles.askOpen(context, "../app_dbs"));
        assertFalse(KeptProfiles.pending(context));

        // The note of a start before, for a folder deleted since.
        prefs.edit().putString(KeptProfiles.PREF_PENDING, "open:" + FIRST).commit();
        KeptProfiles.finishPending(context);
        a.inPlace();
        a.prefsInPlace();
        assertTrue(KeptProfiles.list(context).isEmpty());
        assertFalse(KeptProfiles.pending(context));
    }

    @Test
    public void delete_takes_that_profile_only() throws Exception
    {
        final Profile a = new Profile("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        KeptProfiles.clock = () -> MOMENT + 60;
        final Profile b = new Profile("b");
        setAside(KeptProfiles.REASON_FORGOT);
        final Profile c = new Profile("c");
        final String second = "profile.kept-20270101T102130Z";
        assertEquals("the newest first", Arrays.asList(second, FIRST), folders());

        assertTrue(KeptProfiles.delete(context, FIRST));
        assertFalse(kept(FIRST).exists());
        assertEquals(Collections.singletonList(second), folders());
        b.keptWhole(kept(second));
        c.inPlace();
        c.prefsInPlace();
        assertFalse("never the name of another folder", KeptProfiles.delete(context, "../app_dbs"));
        c.inPlace();
    }

    @Test
    public void a_delete_of_the_profile_in_use_keeps_the_kept_ones_and_erase_everything_takes_them() throws Exception
    {
        final Profile a = new Profile("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        final Profile b = new Profile("b");

        DbSecretKeyStorage.wipeUserProfile(context);
        b.gone();
        assertEquals(Collections.singletonList(FIRST), folders());
        a.keptWhole(kept(FIRST));
        // Their copies of the key are wrapped by the keys of the Keystore: none goes while one is kept.
        final String storage = new String(Files.readAllBytes(Paths.get(JAVA + "DbSecretKeyStorage.java")),
                                          StandardCharsets.UTF_8);
        final int guard = storage.indexOf("if (!KeptProfiles.any(context))");
        assertTrue("the keys of the Keystore wait for the last profile kept", guard > 0);
        assertTrue(guard < storage.indexOf("ks.deleteEntry(KEYSTORE_ALIAS);"));

        assertTrue(AppLockHelper.beginErase(context));
        AppLockHelper.finishErase(context);
        assertTrue("Erase everything takes them", KeptProfiles.list(context).isEmpty());
        assertFalse(kept(FIRST).exists());
    }

    @Test
    public void a_delete_of_the_profile_takes_every_preference_a_set_aside_carries()
    {
        // KHANDAQ (level F, 02.01.2027): what a set aside takes with a profile is the profile's own, so a delete takes
        // all of it too, and nothing of the deleted profile is read for the next one.
        final SharedPreferences.Editor editor = prefs.edit();
        for (final String key : KeptProfiles.carried(true))
        {
            editor.putString(key, "of the deleted profile");
        }
        editor.putBoolean("PW_SET_SCREEN_DONE", true).commit();

        DbSecretKeyStorage.wipeUserProfile(context);
        final List<String> left = new ArrayList<>();
        for (final String key : KeptProfiles.carried(true))
        {
            if ("PW_SET_SCREEN_DONE".equals(key) ? prefs.getBoolean(key, true) : prefs.contains(key))
            {
                left.add(key);
            }
        }
        assertEquals("left for the next profile", Collections.emptyList(), left);
    }

    @Test
    public void the_move_to_level_two_takes_no_key_of_the_keystore_while_a_profile_is_set_aside() throws Exception
    {
        // The Keystore of Android is not there in these tests: the order is held by the source.
        final String storage = new String(Files.readAllBytes(Paths.get(JAVA + "DbSecretKeyStorage.java")),
                                          StandardCharsets.UTF_8);
        final int start = storage.indexOf("static void dropDeviceCopies(");
        assertTrue(start > 0);
        final String drop = storage.substring(start, storage.indexOf("\n    }\n", start));
        final int guard = drop.indexOf("if (KeptProfiles.any(context))");
        assertTrue("the keys of the Keystore wait for the last profile kept", guard > 0);
        assertTrue(guard < drop.indexOf("store.deleteEntry(alias);"));
        assertTrue("the copies of the profile in use go either way",
                   drop.indexOf("clearAutoGeneratedKey(context);") < guard);
    }

    @Test
    public void at_level_two_the_lock_goes_and_comes_back_with_its_profile() throws Exception
    {
        final Profile a = new Profile("a");
        final File[] lock = lockFiles(true);
        assertTrue(DbSecretKeyStorage.deviceCopiesForbidden(context));
        setAside(KeptProfiles.REASON_FORGOT);

        final File folder = kept(FIRST);
        same(bytes("key", 48), new File(folder, "lock/key.bin"));
        same(bytes("vault", 64), new File(folder, "lock/vault.bin"));
        same(bytes("copy", 16), new File(folder, "lock-state-copy"));
        for (final File file : lock)
        {
            assertFalse(file.getName() + " left in its place", file.exists());
        }
        assertFalse("the next profile is at no level 2", DbSecretKeyStorage.deviceCopiesForbidden(context));
        assertFalse(prefs.contains(AppLockHelper.PREF_ENABLED));
        assertFalse(prefs.contains(AppLockHelper.PREF_PIN_HASH));
        final JSONObject saved = keptPrefs(folder);
        assertTrue(saved.getJSONObject(AppLockHelper.PREF_ENABLED).getBoolean("boolean"));
        assertEquals("hash", saved.getJSONObject(AppLockHelper.PREF_PIN_HASH).getString("string"));
        assertEquals(LockKeystoreBinding.ALIAS_B, saved.getJSONObject(LockKeystoreBinding.PREF_ALIAS).getString("string"));

        KeptProfiles.clock = () -> MOMENT + 60;
        new Profile("b");
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        a.inPlace();
        same(bytes("key", 48), lock[lock.length - 1]);
        same(bytes("vault", 64), lock[0]);
        same(bytes("copy", 16), lock[3]);
        assertTrue(DbSecretKeyStorage.deviceCopiesForbidden(context));
        assertTrue(prefs.getBoolean(AppLockHelper.PREF_ENABLED, false));
        assertEquals("hash", prefs.getString(AppLockHelper.PREF_PIN_HASH, ""));
        assertEquals(LockKeystoreBinding.ALIAS_B, prefs.getString(LockKeystoreBinding.PREF_ALIAS, ""));
    }

    @Test
    public void at_level_one_the_lock_goes_as_with_a_delete() throws Exception
    {
        final Profile a = new Profile("a");
        final File[] lock = lockFiles(false);
        assertFalse(DbSecretKeyStorage.deviceCopiesForbidden(context));
        setAside(KeptProfiles.REASON_NOT_OPENED);

        // The copies of the key open it; a PIN of a profile set aside would stand over the next one.
        a.keptWhole(kept(FIRST));
        for (final File file : lock)
        {
            assertFalse(file.getName() + " left in its place", file.exists());
        }
        assertFalse(new File(kept(FIRST), "lock").exists());
        assertFalse(prefs.contains(AppLockHelper.PREF_ENABLED));
        assertFalse(prefs.contains(AppLockHelper.PREF_PIN_HASH));
        assertFalse(prefs.contains(AppLockHelper.PREF_ERASE_AFTER_TEN));
        assertFalse(keptPrefs(kept(FIRST)).has(AppLockHelper.PREF_ENABLED));
        assertEquals("enc-a", keptPrefs(kept(FIRST)).getJSONObject("DB_secrect_key_enc").getString("string"));
    }

    // ---- KHANDAQ (docs/KEEP-HISTORY.md, H1): the pins go with the profile and come back with it ----

    @Test
    public void the_pins_of_a_profile_set_aside_go_with_it_and_come_back_with_it() throws Exception
    {
        final Profile a = new Profile("a");
        pin("a");
        // A star and a place a chat was left: no pins. They go with the state of its chats (H1b), never among the pins.
        final String star = ChatFavoritesHelper.friendKey(anchor("s"));
        assertTrue(ChatFavoritesHelper.toggleFavoriteKey(context, star));
        final SharedPreferences messages = MessagePins.prefs(context);
        final String place = ChatResumeStore.placeKey(MessagePins.directKey(anchor("a")));
        messages.edit().putString(place, "41,1765500000000,12").commit();
        setAside(KeptProfiles.REASON_NOT_OPENED);

        // In profile.json beside its preferences, never among them: an earlier version puts "prefs" back into the
        // preferences of the app and reads no other member.
        final JSONObject info = keptInfo(kept(FIRST));
        assertEquals(KeptProfiles.FORMAT_VERSION, info.getInt("version"));
        assertEquals(1, KeptProfiles.FORMAT_VERSION);
        final JSONObject chats = info.getJSONObject("pins").getJSONObject("chats");
        assertEquals(circle("a") + "\n" + person("a"), chats.getJSONObject(ChatPins.PINNED).getString("string"));
        assertTrue(chats.getJSONObject(ChatPins.SAVED_UNPINNED).getBoolean("boolean"));
        assertEquals(2, chats.length());
        final JSONObject pinned = info.getJSONObject("pins").getJSONObject("messages");
        final String chat = MessagePins.directKey(anchor("a"));
        final String group = MessagePins.groupKey(circleId("a"));
        assertEquals("41,57", pinned.getJSONObject(MessagePins.listKey(chat)).getString("string"));
        assertEquals(57L, pinned.getJSONObject(chat).getLong("long"));
        assertEquals("7", pinned.getJSONObject(MessagePins.listKey(group)).getString("string"));
        assertEquals(7L, pinned.getJSONObject(group).getLong("long"));
        assertEquals("the pins of its messages, no place and no star", 4, pinned.length());
        noPinAmong(info.getJSONObject("prefs").keys());
        // None stays for the next profile, nor its star and its place.
        noPins();
        assertFalse(ChatFavoritesHelper.isFavorite(context, star));
        assertFalse(messages.contains(place));

        // The next profile pins its own; Open sets it aside with them and brings the first back with its own.
        KeptProfiles.clock = () -> MOMENT + 3600;
        new Profile("b");
        pin("b");
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        a.prefsInPlace();
        pinsInPlace("a");
        noPinAmong(prefs.getAll().keySet().iterator());
        assertTrue(ChatFavoritesHelper.isFavorite(context, star));
        assertEquals("41,1765500000000,12", messages.getString(place, ""));
        final String second = "profile.kept-20270101T112030Z";
        final JSONObject other = keptInfo(kept(second)).getJSONObject("pins");
        assertEquals(circle("b") + "\n" + person("b"),
                     other.getJSONObject("chats").getJSONObject(ChatPins.PINNED).getString("string"));
        assertFalse("Saved Messages pinned there", other.getJSONObject("chats").has(ChatPins.SAVED_UNPINNED));
        assertEquals("41,57", other.getJSONObject("messages")
                                   .getJSONObject(MessagePins.listKey(MessagePins.directKey(anchor("b"))))
                                   .getString("string"));
        assertFalse("the folder of the one opened goes, empty", kept(FIRST).exists());
    }

    @Test
    public void a_set_aside_cut_short_keeps_the_pins_in_profile_json_for_the_next_start() throws Exception
    {
        final Profile a = new Profile("a");
        pin("a");
        assertTrue(KeptProfiles.askSetAside(context, KeptProfiles.REASON_FORGOT));
        KeptProfiles.mover = (from, to) -> {
            if (from.getName().equals(KqPhotoFolder.WALLPAPERS))
            {
                throw new ProcessEnds();
            }
            return from.renameTo(to);
        };
        try
        {
            KeptProfiles.finishPending(context);
            fail("the process ends in the middle of the work");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            KeptProfiles.mover = moverBefore;
        }
        // The pins went with the preferences, before the files, into profile.json.
        noPins();
        assertEquals(circle("a") + "\n" + person("a"), keptInfo(kept(FIRST)).getJSONObject("pins")
                                                                        .getJSONObject("chats")
                                                                        .getJSONObject(ChatPins.PINNED)
                                                                        .getString("string"));

        // The next start finishes the set aside and writes profile.json no second time: the pins stay in it.
        KeptProfiles.clock = () -> MOMENT + 60;
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.keptWhole(kept(FIRST));
        noPins();

        // Opened from the first launch, the profile comes back with them.
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        pinsInPlace("a");
    }

    @Test
    public void a_profile_json_of_an_earlier_version_leaves_the_pins_as_they_are() throws Exception
    {
        // KHANDAQ (H1, the one way): an earlier version began the set aside; profile.json holds no pins, and that
        // version left the pins in the stores of the app. This one finishes it and opens it: the profile comes back
        // whole, and the pins stay as that version left them.
        final Profile a = new Profile("a");
        pin("a");
        assertTrue(KeptProfiles.askSetAside(context, KeptProfiles.REASON_FORGOT));
        KeptProfiles.mover = (from, to) -> {
            throw new ProcessEnds();
        };
        try
        {
            KeptProfiles.finishPending(context);
            fail("the process ends in the middle of the work");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            KeptProfiles.mover = moverBefore;
        }
        rewriteInfo(kept(FIRST), "a", false);
        pin("a");
        assertTrue(KeptProfiles.pending(context));

        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.keptWhole(kept(FIRST));
        a.gone();
        pinsInPlace("a");

        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        a.prefsInPlace();
        pinsInPlace("a");
        assertTrue("nothing of it stays set aside", KeptProfiles.list(context).isEmpty());
    }

    @Test
    public void a_profile_json_with_pins_is_read_whole_by_a_version_that_does_not_know_them() throws Exception
    {
        // KHANDAQ (H1, the other way): profile.json as this version writes it, with its pins (by hand where the
        // version under test writes none), read by a version that reads no pins: listed, and brought back whole.
        final Profile a = new Profile("a");
        pin("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        rewriteInfo(kept(FIRST), "a", true);
        clearPins();
        final List<KeptProfiles.Kept> list = KeptProfiles.list(context);
        assertEquals(1, list.size());
        assertEquals("Name a", list.get(0).name);
        assertEquals(KeptProfiles.REASON_NOT_OPENED, list.get(0).reason);
        assertEquals(MOMENT, list.get(0).setAsideAt);

        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        a.prefsInPlace();
        noPinAmong(prefs.getAll().keySet().iterator());
        assertTrue("nothing of it stays set aside", KeptProfiles.list(context).isEmpty());
    }

    @Test
    public void a_profile_made_while_a_set_aside_waits_keeps_its_pins() throws Exception
    {
        final Profile a = new Profile("a");
        pin("a");
        assertTrue(KeptProfiles.askSetAside(context, KeptProfiles.REASON_NOT_OPENED));
        // The work stops just after the database, the last part, moved: the note waits, the places are free.
        KeptProfiles.mover = (from, to) -> {
            final boolean moved = from.renameTo(to);
            if (from.getName().equals("app_dbs"))
            {
                throw new ProcessEnds();
            }
            return moved;
        };
        try
        {
            KeptProfiles.finishPending(context);
            fail("the process ends in the middle of the work");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            KeptProfiles.mover = moverBefore;
        }
        a.keptWhole(kept(FIRST));

        // A profile made in those places meanwhile pins its own: the rest of the work takes none of them.
        final Profile b = new Profile("b");
        clearPins();
        pin("b");
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        b.inPlace();
        pinsInPlace("b");
    }

    @Test
    public void an_open_never_puts_pins_over_those_of_a_profile_made_while_it_waits() throws Exception
    {
        final Profile a = new Profile("a");
        pin("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        clearPins();
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        // The database of the one opened does not come back (its move is the first), and a profile is made meanwhile.
        KeptProfiles.mover = (from, to) -> !from.getParentFile().getName().equals(FIRST) && from.renameTo(to);
        KeptProfiles.finishPending(context);
        KeptProfiles.mover = moverBefore;
        assertTrue(KeptProfiles.pending(context));
        final Profile b = new Profile("b");
        pin("b");

        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        b.inPlace();
        pinsInPlace("b");
        a.keptWhole(kept(FIRST));
        assertEquals("the one set aside stays listed", Collections.singletonList(FIRST), folders());
    }

    // ---- KHANDAQ (docs/KEEP-HISTORY.md, H1b): the state of the chats goes with its profile ----

    @Test
    public void the_state_of_the_chats_of_a_profile_set_aside_goes_with_it_and_comes_back_with_it() throws Exception
    {
        final Profile a = new Profile("a");
        pin("a");
        chatState("a");
        final Map<String, Map<String, Object>> own = stateInPlace();
        for (final String file : STATE_FILES)
        {
            assertFalse(file + " holds some of it", own.get(file).isEmpty());
        }
        setAside(KeptProfiles.REASON_NOT_OPENED);

        // In profile.json in a member of its own, file by file, typed as its preferences are: never among them, which
        // an earlier version puts back into those of the app, nor among the pins.
        final JSONObject info = keptInfo(kept(FIRST));
        assertEquals(1, info.getInt("version"));
        assertTrue("the member chatState", info.has("chatState"));
        assertEquals(own, stateOf(info.getJSONObject("chatState")));
        noStateAmong(info.getJSONObject("prefs").keys());
        noStateAmong(info.getJSONObject("pins").getJSONObject("chats").keys());
        noStateAmong(info.getJSONObject("pins").getJSONObject("messages").keys());
        // None of it stays for the next profile.
        assertEquals(noState(), stateInPlace());
        noPins();

        // The next profile leaves its own; Open sets it aside with it and brings the first back with its own, exactly.
        KeptProfiles.clock = () -> MOMENT + 3600;
        new Profile("b");
        pin("b");
        chatState("b");
        final Map<String, Map<String, Object>> other = stateInPlace();
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        a.prefsInPlace();
        pinsInPlace("a");
        assertEquals(own, stateInPlace());
        noStateAmong(prefs.getAll().keySet().iterator());
        final String second = "profile.kept-20270101T112030Z";
        assertEquals(other, stateOf(keptInfo(kept(second)).getJSONObject("chatState")));
        assertFalse("the folder of the one opened goes, empty", kept(FIRST).exists());
    }

    @Test
    public void a_set_aside_cut_short_keeps_the_state_of_the_chats_in_profile_json_for_the_next_start() throws Exception
    {
        final Profile a = new Profile("a");
        chatState("a");
        final Map<String, Map<String, Object>> own = stateInPlace();
        assertTrue(KeptProfiles.askSetAside(context, KeptProfiles.REASON_FORGOT));
        KeptProfiles.mover = (from, to) -> {
            if (from.getName().equals(KqPhotoFolder.WALLPAPERS))
            {
                throw new ProcessEnds();
            }
            return from.renameTo(to);
        };
        try
        {
            KeptProfiles.finishPending(context);
            fail("the process ends in the middle of the work");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            KeptProfiles.mover = moverBefore;
        }
        // It went with the preferences, before the files, into profile.json.
        assertEquals(noState(), stateInPlace());
        assertEquals(own, stateOf(keptInfo(kept(FIRST)).getJSONObject("chatState")));

        // The next start finishes the set aside and writes profile.json no second time: the state stays in it.
        KeptProfiles.clock = () -> MOMENT + 60;
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.keptWhole(kept(FIRST));
        assertEquals(noState(), stateInPlace());

        // Opened from the first launch, the profile comes back with it.
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        assertEquals(own, stateInPlace());
    }

    @Test
    public void a_profile_json_of_an_earlier_version_leaves_the_state_of_the_chats_as_it_is() throws Exception
    {
        // KHANDAQ (H1b, the one way): an earlier version began the set aside; profile.json holds no state of the chats,
        // and that version left it in the stores of the app. This one finishes it and opens it: the profile comes back
        // whole, and the state stays as that version left it.
        final Profile a = new Profile("a");
        chatState("a");
        final Map<String, Map<String, Object>> own = stateInPlace();
        assertTrue(KeptProfiles.askSetAside(context, KeptProfiles.REASON_FORGOT));
        KeptProfiles.mover = (from, to) -> {
            throw new ProcessEnds();
        };
        try
        {
            KeptProfiles.finishPending(context);
            fail("the process ends in the middle of the work");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            KeptProfiles.mover = moverBefore;
        }
        rewriteState(kept(FIRST), null);
        chatState("a");
        assertEquals(own, stateInPlace());
        assertTrue(KeptProfiles.pending(context));

        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.keptWhole(kept(FIRST));
        a.gone();
        assertEquals(own, stateInPlace());

        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        a.prefsInPlace();
        assertEquals(own, stateInPlace());
        assertTrue("nothing of it stays set aside", KeptProfiles.list(context).isEmpty());
    }

    @Test
    public void a_profile_json_with_the_state_of_the_chats_is_read_whole_by_a_version_that_does_not_know_it()
            throws Exception
    {
        // KHANDAQ (H1b, the other way): profile.json as this version writes it, with the state of the chats (by hand
        // where the version under test writes none), read by a version that reads no such member: listed, and brought
        // back whole, none of that state among the preferences of the app.
        final Profile a = new Profile("a");
        chatState("a");
        final JSONObject state = typed(stateInPlace());
        setAside(KeptProfiles.REASON_NOT_OPENED);
        rewriteState(kept(FIRST), state);
        clearState();
        final List<KeptProfiles.Kept> list = KeptProfiles.list(context);
        assertEquals(1, list.size());
        assertEquals("Name a", list.get(0).name);
        assertEquals(KeptProfiles.REASON_NOT_OPENED, list.get(0).reason);
        assertEquals(MOMENT, list.get(0).setAsideAt);

        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        a.prefsInPlace();
        noStateAmong(prefs.getAll().keySet().iterator());
        assertTrue("nothing of it stays set aside", KeptProfiles.list(context).isEmpty());
    }

    @Test
    public void a_profile_made_while_a_set_aside_waits_keeps_the_state_of_its_chats() throws Exception
    {
        final Profile a = new Profile("a");
        chatState("a");
        assertTrue(KeptProfiles.askSetAside(context, KeptProfiles.REASON_NOT_OPENED));
        // The work stops just after the database, the last part, moved: the note waits, the places are free.
        KeptProfiles.mover = (from, to) -> {
            final boolean moved = from.renameTo(to);
            if (from.getName().equals("app_dbs"))
            {
                throw new ProcessEnds();
            }
            return moved;
        };
        try
        {
            KeptProfiles.finishPending(context);
            fail("the process ends in the middle of the work");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            KeptProfiles.mover = moverBefore;
        }
        a.keptWhole(kept(FIRST));

        // A profile made in those places meanwhile leaves its own: the rest of the work takes none of it.
        final Profile b = new Profile("b");
        clearState();
        chatState("b");
        final Map<String, Map<String, Object>> own = stateInPlace();
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        b.inPlace();
        assertEquals(own, stateInPlace());
    }

    @Test
    public void an_open_never_puts_the_state_of_the_chats_over_that_of_a_profile_made_while_it_waits() throws Exception
    {
        final Profile a = new Profile("a");
        chatState("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        clearState();
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        // The database of the one opened does not come back (its move is the first), and a profile is made meanwhile.
        KeptProfiles.mover = (from, to) -> !from.getParentFile().getName().equals(FIRST) && from.renameTo(to);
        KeptProfiles.finishPending(context);
        KeptProfiles.mover = moverBefore;
        assertTrue(KeptProfiles.pending(context));
        final Profile b = new Profile("b");
        chatState("b");
        final Map<String, Map<String, Object>> own = stateInPlace();

        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        b.inPlace();
        assertEquals(own, stateInPlace());
        a.keptWhole(kept(FIRST));
        assertEquals("the one set aside stays listed", Collections.singletonList(FIRST), folders());
    }

    @Test
    public void an_open_puts_back_only_the_keys_of_the_state_of_the_chats_each_in_its_own_file() throws Exception
    {
        // KHANDAQ (H1b): profile.json names the files and the keys; the app puts back only the keys a store of that
        // state writes, each into its own file. A pin, a key of another store, a value of a type the preferences do not
        // have, a file of no such store (the default preferences, a file of the device): none of them is put.
        final Profile a = new Profile("a");
        chatState("a");
        final Map<String, Map<String, Object>> own = stateInPlace();
        setAside(KeptProfiles.REASON_NOT_OPENED);
        final String group = circleId("a");
        final JSONObject state = typed(own);
        state.getJSONObject(ChatPins.PREFS_NAME)
             .put(ChatPins.PINNED, new JSONObject().put("string", person("x")))
             .put("resume:" + person("x"), new JSONObject().put("string", "1,2,3"));
        state.getJSONObject(MessagePins.PREFS_NAME)
             .put(MessagePins.directKey(anchor("x")), new JSONObject().put("long", 57L))
             .put(MessagePins.listKey(MessagePins.directKey(anchor("x"))), new JSONObject().put("string", "57"))
             .put("favorite_keys", new JSONObject().put("stringSet", new JSONArray().put(person("x"))));
        state.getJSONObject("khandaq_circles_seen")
             .put("x41", new JSONObject().put("boolean", true))
             .put("p41x", new JSONObject().put("boolean", true));
        state.getJSONObject(NewMemberHistoryStore.PREFS_NAME)
             .put("line:" + group, new JSONObject().put("string", "line of x"))
             .put("kept", new JSONObject().put("string", "x"));
        state.getJSONObject(GroupHiddenList.PREFS_NAME)
             .put("entries:" + group, new JSONObject().put("string", "AAEx"))
             .put("held:" + group, new JSONObject().put("int", 2));
        state.getJSONObject(GroupModeration.PREFS_NAME)
             .put("hidden:" + group, new JSONObject().put("boolean", true))
             .put("line:" + circleId("x"), new JSONObject().put("bytes", "AAE="));
        state.put(context.getPackageName() + "_preferences", new JSONObject()
                .put("DB_secret_salt", new JSONObject().put("string", "salt-x"))
                .put(ImportHold.PREF, new JSONObject().put("boolean", true)));
        state.put("lingver_preference", new JSONObject().put("kept", new JSONObject().put("string", "x")));
        rewriteState(kept(FIRST), state);
        clearState();

        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        a.prefsInPlace();
        assertEquals(own, stateInPlace());
        for (final String file : STATE_FILES)
        {
            assertEquals(file + ": its own keys, no other", own.get(file).keySet(), store(file).getAll().keySet());
        }
        assertFalse(ImportHold.holds(context));
        assertFalse(store("lingver_preference").contains("kept"));
    }

    @Test
    public void a_delete_of_the_profile_in_use_takes_the_state_of_its_chats_and_leaves_that_of_one_set_aside()
            throws Exception
    {
        final Profile a = new Profile("a");
        pin("a");
        chatState("a");
        final Map<String, Map<String, Object>> first = stateInPlace();
        setAside(KeptProfiles.REASON_NOT_OPENED);
        KeptProfiles.clock = () -> MOMENT + 3600;
        new Profile("b");
        clearPins();
        clearState();
        pin("b");
        chatState("b");

        DbSecretKeyStorage.wipeUserProfile(context);
        noPins();
        assertEquals("nothing of its chats is left for the next profile", noState(), stateInPlace());
        assertEquals("the one set aside keeps its own", first,
                     stateOf(keptInfo(kept(FIRST)).getJSONObject("chatState")));

        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        pinsInPlace("a");
        assertEquals(first, stateInPlace());
    }

    @Test
    public void a_set_aside_leaves_the_channels_of_its_chats() throws Exception
    {
        // KHANDAQ (H1b): the profile may come back, and a channel keeps what the person set on it in the settings of
        // the phone. Its name, the chat's, stays there meanwhile (docs/KEEP-HISTORY.md, Not handled).
        new Profile("a");
        final NotificationManager nm = context.getSystemService(NotificationManager.class);
        final String id = SoundChannels.chatId(SoundChannels.chatPart(anchor("a")), SoundSet.WOOD,
                                               SoundPolicy.Variant.VIBRATE, 7L);
        nm.createNotificationChannel(new NotificationChannel(id, "Name a", NotificationManager.IMPORTANCE_HIGH));
        setAside(KeptProfiles.REASON_NOT_OPENED);
        assertNotNull(nm.getNotificationChannel(id));
    }

    @Test
    public void the_mark_of_an_import_goes_aside_with_its_profile_and_comes_back_with_it() throws Exception
    {
        // KHANDAQ (H1b): an import over profile "a" wiped the tables of its chats, and no start loaded them yet
        // (ImportHold). The mark is the profile's: it goes with its preferences and comes back with them, and the next
        // profile starts without it.
        final Profile a = new Profile("a");
        assertTrue(ImportHold.begin(context));
        setAside(KeptProfiles.REASON_NOT_OPENED);
        final JSONObject saved = keptPrefs(kept(FIRST));
        assertTrue("with the preferences of the profile", saved.has(ImportHold.PREF));
        assertTrue(saved.getJSONObject(ImportHold.PREF).getBoolean("boolean"));
        assertFalse("the next profile starts without it", ImportHold.holds(context));

        KeptProfiles.clock = () -> MOMENT + 3600;
        new Profile("b");
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        assertTrue("back with its profile, whose chats no start loaded yet", ImportHold.holds(context));
        assertFalse("the other had none", keptPrefs(kept("profile.kept-20270101T112030Z")).has(ImportHold.PREF));
    }

    @Test
    public void the_copies_of_an_import_and_its_state_go_aside_with_their_profile_and_come_back_with_it()
            throws Exception
    {
        // KHANDAQ (W8b): the new save of an import over profile "a" is in place and its tables wait (ImportSwap), with
        // the copy of the save from before it and a copy parked. They are the profile's: they go and come back with it,
        // and the next profile starts without them.
        final Profile a = new Profile("a");
        final File files = context.getFilesDir();
        final String parked = ImportSwap.BEFORE + ".1767225600000";
        touch(new File(files, ImportSwap.BEFORE), bytes("a before", 96));
        touch(new File(files, parked), bytes("a parked", 96));
        prefs.edit().putString(ImportSwap.PREF, ImportSwap.SWAPPED).commit();
        setAside(KeptProfiles.REASON_NOT_OPENED);
        same(bytes("a before", 96), new File(kept(FIRST), "files/" + ImportSwap.BEFORE));
        same(bytes("a parked", 96), new File(kept(FIRST), "files/" + parked));
        assertEquals(ImportSwap.SWAPPED, keptPrefs(kept(FIRST)).getJSONObject(ImportSwap.PREF).getString("string"));
        assertFalse(new File(files, ImportSwap.BEFORE).exists());
        assertFalse(new File(files, parked).exists());
        assertFalse("the next profile starts without it", prefs.contains(ImportSwap.PREF));

        KeptProfiles.clock = () -> MOMENT + 3600;
        new Profile("b");
        assertTrue(KeptProfiles.askOpen(context, FIRST));
        KeptProfiles.finishPending(context);
        assertFalse(KeptProfiles.pending(context));
        a.inPlace();
        same(bytes("a before", 96), new File(files, ImportSwap.BEFORE));
        same(bytes("a parked", 96), new File(files, parked));
        assertEquals("back with its profile", ImportSwap.SWAPPED, prefs.getString(ImportSwap.PREF, null));
        assertFalse("the other had none", keptPrefs(kept("profile.kept-20270101T112030Z")).has(ImportSwap.PREF));
    }

    /** A copy of a file sent, in a folder of its own under outgoing (HelperFiletransfer.claim_outgoing_copy). */
    private File outgoing(final String folder, final String name)
    {
        return new File(new File(new File(context.getExternalFilesDir(null), "outgoing"), folder), name);
    }

    private Notification note(final String title, final String text)
    {
        return new Notification.Builder(context, "khandaq_chat_x").setSmallIcon(R.drawable.ic_stat_khandaq)
                .setContentTitle(title).setContentText(text).build();
    }

    @Test
    public void a_set_aside_takes_the_notifications_of_the_main_space_and_the_temporary_copies() throws Exception
    {
        // KHANDAQ (H1c): the notifications name its chats and show the words of their messages, the temporary copies
        // are plain copies of its files (shared, forwarded, copied, recorded), which only a start of the next profile
        // took. The notifications of the second space stay.
        final Profile a = new Profile("a");
        final NotificationManager nm = context.getSystemService(NotificationManager.class);
        nm.notify(null, 7001, note("Night Shift", "See you at five"));
        nm.notify("khandaq_wake_waiting", 1, note("Khandaq", "New message"));
        nm.notify(SpaceNotifications.TAG_PREFIX + "khandaq_msg:AB", 20100, note("Khandaq", "New message"));
        final File temporary = new File(context.getExternalFilesDir(null), "tmpdir");
        final File photo = touch(new File(new File(temporary, AirPhotoCopy.CLIPBOARD_DIR), "photo.jpg"),
                                 bytes("a photo", 16));
        final File voice = touch(new File(temporary, "voice.m4a"), bytes("a voice", 16));

        setAside(KeptProfiles.REASON_NOT_OPENED);
        a.keptWhole(kept(FIRST));
        assertFalse(photo.exists());
        assertFalse(voice.exists());
        assertEquals(1, nm.getActiveNotifications().length);
        assertEquals(SpaceNotifications.TAG_PREFIX + "khandaq_msg:AB", nm.getActiveNotifications()[0].getTag());
    }

    @Test
    public void a_set_aside_takes_the_crash_files_and_the_mark_of_the_opening() throws Exception
    {
        // KHANDAQ (H1d): the crash files hold the log of the app's process, and go as with a delete; with the mark of
        // the opening gone, no crash file or report takes a line of the log until the next profile opens (ReportLog).
        final Profile a = new Profile("a");
        prefs.edit().putLong(ReportLog.SINCE, MOMENT * 1000L).commit();
        final List<File> crashes = new ArrayList<>();
        for (final File folder : CrashReportFiles.dirs(context))
        {
            crashes.add(touch(new File(folder, "crash_2027-01-01_10_20_30.txt"), bytes("a log", 16)));
        }
        assertEquals("the external folder and the internal one", 2, crashes.size());

        setAside(KeptProfiles.REASON_NOT_OPENED);
        a.keptWhole(kept(FIRST));
        for (final File crash : crashes)
        {
            assertFalse(crash.getPath(), crash.exists());
        }
        assertFalse(Spaces.devicePreferences(context).contains(ReportLog.SINCE));
    }

    @Test
    public void a_delete_of_the_profile_in_use_leaves_the_copies_of_the_files_sent_while_one_is_set_aside()
            throws Exception
    {
        // KHANDAQ (H1c): the messages of the profile set aside may point to them, in the same folder as the copies of
        // the one deleted (docs/KEEP-HISTORY.md, Not handled). The crash files go all the same.
        new Profile("a");
        final File sentByA = touch(outgoing("kqf_1", "photo.jpg"), bytes("a photo", 16));
        setAside(KeptProfiles.REASON_NOT_OPENED);
        final Profile b = new Profile("b");
        final File sentByB = touch(outgoing("kqf_2", "notes.pdf"), bytes("b notes", 16));
        final File crash = touch(new File(CrashReportFiles.dir(context), "crash_2027-01-02_10_20_30.txt"),
                                 bytes("a log", 16));

        DbSecretKeyStorage.wipeUserProfile(context);
        b.gone();
        assertEquals(Collections.singletonList(FIRST), folders());
        assertTrue(sentByA.isFile());
        assertTrue(sentByB.isFile());
        assertFalse(crash.exists());
    }

    @Test
    public void erase_everything_takes_the_copies_of_the_files_sent_even_when_a_profile_set_aside_stays()
            throws Exception
    {
        // KHANDAQ (H1c): plain copies go with Erase everything whatever its delete of the profiles set aside left.
        new Profile("a");
        setAside(KeptProfiles.REASON_NOT_OPENED);
        new Profile("b");
        final File sent = touch(outgoing("kqf_1", "photo.jpg"), bytes("a photo", 16));
        // The delete of the profile set aside fails on its profile.json: it stays, listed.
        DeleteGuard.remover = entry -> {
            if (KeptProfiles.INFO.equals(String.valueOf(entry.getFileName())))
            {
                throw new IOException("held");
            }
            own.removeInside(entry);
        };

        assertTrue(AppLockHelper.beginErase(context));
        AppLockHelper.finishErase(context);
        assertEquals("the profile set aside stayed", Collections.singletonList(FIRST), folders());
        assertFalse(sent.exists());
    }
}
