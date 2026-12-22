package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;

import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;
import org.robolectric.RuntimeEnvironment;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

/**
 * KHANDAQ (21.12.2026): what the tests of the versions of Android (org.khandaq.messenger.oldandroid, Gradle's
 * testOldAndroid) open the app with: a profile in memory with one contact, one group and a message of each kind there
 * is, and the few things of the app only its own package sees. The tests themselves cannot stand in this package:
 * Robolectric gives the native methods of its classes an empty body, and changes a test in it beyond what JUnit takes.
 */
public final class OldAndroidProfile
{
    private static final String CONTACT = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String STRANGER = "11B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F91";
    private static final String GROUP = "0011223344556677889900112233445566778899001122334455667788990011";
    private static final long HOUR_MS = 3_600_000L;
    private static final int DIRECTIONS = 2;
    private static final int FILE_STATES = 3;

    /** Words, links, addresses, markup, places, emoji, both directions of writing, the scripts with their own font. */
    private static final String[] TEXTS = {
            "Peace", "A line with a link https://example.org/a?b=c, a mail a@b.org and the time 12:45",
            "*bold* _italic_ ~gone~ `code` ||hidden||", "```\nblock of code\nline 2\n```",
            "one\ntwo\n\nthree\n> quote\n- list\n1. list", "@Bob see this #tag", "1234567890 +7 999 123-45-67",
            "\u0645\u0631\u062d\u0628\u0627 \u0628\u0643 12 \u0643\u062a\u0627\u0628 https://example.org",
            "\u041f\u0440\u0438\u0432\u0435\u0442, \u043a\u0430\u043a \u0434\u0435\u043b\u0430? \u0647\u0644\u0627",
            "\u0628\u0650\u0633\u0652\u0645\u0650 \u0671\u0644\u0644\u0651\u064e\u0647\u0650",
            "\u0a2a\u0a70\u0a1c\u0a3e\u0a2c\u0a40 \u4f60\u597d \u0985\u09a8\u09c1\u09ac\u09be\u09a6",
            "\uD83D\uDE00", "\uD83D\uDE00\uD83D\uDC4D\uD83C\uDFFD\u2764\uFE0F", "geo:55.7558,37.6173",
            "geo:0,0?q=55.7,37.6", "tox:" + CONTACT + "001122334455", "https://khandaq.org/g#" + GROUP};
    private static final String[] FILES = {
            "photo.jpg", "clip.mp4", "voice_note_2026.ogg", "voice.m4a", "book.pdf", "song.mp3", "circle_1.mp4",
            "sticker.webp", "anim.gif", "archive.zip", "photo.heic", "notes.txt", "app.apk", "photo.avif",
            "no known type.khq"};

    /** The messages of the chat with the contact: each text and each file, theirs and ours, a file in each state. */
    public static final int CONTACT_MESSAGES = (TEXTS.length + FILES.length * FILE_STATES) * DIRECTIONS;

    private OldAndroidProfile()
    {
    }

    /**
     * The profile is open, as after the sign-in: its database and its file store are there, its key is handed to the
     * main screen. The store is IOCipher's with its native methods empty, as the main screen opened it before SYS-03.
     */
    public static void open()
    {
        final InMemoryOrma orma = new InMemoryOrma();
        TrifaToxService.orma = orma;
        ProfileStore.openFiles(RuntimeEnvironment.getApplication(), "a key", true);
        ProfileStore.handOver("a key");
        MainActivity.native_lib_loaded = true;
        // The contact is number 0 of the core and online, and so are we: a file under way is under way.
        MainActivity.cache_fnum_pubkey.put(0L, CONTACT);
        TRIFAGlobals.global_self_connection_status = 2;
        orma.insertIntoFriendList(contact());
        orma.insertIntoGroupDB(group());
        orma.insertIntoGroupPeerDB(member(CONTACT));
        orma.insertIntoGroupPeerDB(member(STRANGER));
        int number = 0;
        for (final String text : TEXTS)
        {
            for (int direction = 0; direction < DIRECTIONS; direction++)
            {
                number++;
                orma.insertIntoMessage(message(number, direction, text));
                orma.insertIntoGroupMessage(groupMessage(number, direction, text));
            }
        }
        for (final String name : FILES)
        {
            for (int direction = 0; direction < DIRECTIONS; direction++)
            {
                for (int state = 0; state < FILE_STATES; state++)
                {
                    number++;
                    final long transfer = orma.insertIntoFiletransfer(transfer(number, direction, state, name));
                    orma.insertIntoMessage(file(number, direction, state, name, transfer));
                }
                orma.insertIntoGroupMessage(groupFile(number, direction, name));
            }
        }
    }

    /** What an earlier start of a profile leaves on the disk: its database, which nothing opens here, and its key. */
    public static void leave(final Context app) throws IOException
    {
        Files.write(new File(app.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME).toPath(),
                    new byte[1024]);
        PreferenceManager.getDefaultSharedPreferences(app).edit().putString("kq_own_tox_pubkey", CONTACT).commit();
    }

    private static FriendList contact()
    {
        final FriendList contact = new FriendList();
        contact.tox_public_key_string = CONTACT;
        contact.name = "Contact";
        contact.status_message = "status";
        contact.TOX_CONNECTION = 2;
        contact.TOX_CONNECTION_real = 2;
        contact.TOX_CONNECTION_on_off = 1;
        contact.TOX_CONNECTION_on_off_real = 1;
        contact.added_timestamp = 1L;
        contact.last_online_timestamp = System.currentTimeMillis() - HOUR_MS;
        contact.last_online_timestamp_real = contact.last_online_timestamp;
        return contact;
    }

    private static GroupDB group()
    {
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.name = "Group";
        group.topic = "About";
        group.privacy_state = 1;
        group.group_active = true;
        group.peer_count = 2;
        return group;
    }

    private static GroupPeerDB member(final String key)
    {
        final GroupPeerDB member = new GroupPeerDB();
        member.group_identifier = GROUP;
        member.tox_group_peer_pubkey = key;
        member.peer_name = "Member " + key.substring(0, 2);
        member.last_update_timestamp = System.currentTimeMillis() - 2 * HOUR_MS;
        member.first_join_timestamp = 1L;
        member.Tox_Group_Role = 2;
        return member;
    }

    /** Message {@code number}, some of them edited, answered with a reaction, a reply or not read yet. */
    private static Message message(final int number, final int direction, final String text)
    {
        final Message message = new Message();
        message.tox_friendpubkey = CONTACT;
        message.direction = direction;
        message.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        message.text = text;
        message.sent_timestamp = time(number);
        message.rcvd_timestamp = message.sent_timestamp;
        message.read = number % 3 != 0;
        message.is_new = direction == 0 && number > TEXTS.length;
        message.msg_version = 1;
        message.msg_id_hash = hash(number);
        message.msg_idv3_hash = hash(number + 1000);
        message.edited = number % 4 == 0;
        message.edited_timestamp = message.sent_timestamp + 1000L;
        message.reactions = number % 5 == 0
                            ? "{\"\uD83D\uDC4D\":[\"" + CONTACT + "\"],\"\u2764\uFE0F\":[\"" + STRANGER + "\"]}" : null;
        message.reply_header = number % 7 == 0 ? "Contact\nwhat was said" : null;
        return message;
    }

    private static GroupMessage groupMessage(final int number, final int direction, final String text)
    {
        final Message same = message(number, direction, text);
        final GroupMessage message = new GroupMessage();
        message.group_identifier = GROUP;
        message.tox_group_peer_pubkey = direction == 1 ? null : number % 4 == 1 ? CONTACT : STRANGER;
        message.tox_group_peername = "Member";
        message.direction = direction;
        message.TRIFA_MESSAGE_TYPE = same.TRIFA_MESSAGE_TYPE;
        message.text = text;
        message.sent_timestamp = same.sent_timestamp;
        message.rcvd_timestamp = same.rcvd_timestamp;
        message.read = same.read;
        message.is_new = same.is_new;
        message.message_id_tox = String.format(Locale.ROOT, "%08x", number);
        message.msg_id_hash = same.msg_id_hash;
        message.edited = same.edited;
        message.edited_timestamp = same.edited_timestamp;
        message.reactions = same.reactions;
        message.reply_header = same.reply_header;
        message.private_message = number % 9 == 0 ? 1 : 0;
        message.was_synced = number % 6 == 0;
        return message;
    }

    private static final long FILE_SIZE = 5_000_000L;

    /** The transfer of file {@code number}: under way (state 0), paused or not accepted yet (1), cancelled (2). */
    private static Filetransfer transfer(final int number, final int direction, final int state, final String name)
    {
        final Filetransfer transfer = new Filetransfer();
        transfer.tox_public_key_string = CONTACT;
        transfer.direction = direction;
        transfer.file_number = number;
        transfer.kind = 0;
        transfer.state = state;
        transfer.ft_accepted = state == 0;
        transfer.ft_outgoing_started = state == 0;
        transfer.path_name = "/data/x";
        transfer.file_name = name;
        transfer.filesize = FILE_SIZE;
        transfer.current_position = state == 0 ? FILE_SIZE / 4 : 0L;
        transfer.transfer_start_ts = System.currentTimeMillis() - 4000L;
        transfer.tox_file_id_hex = hash(number);
        transfer.message_id = number;
        return transfer;
    }

    private static Message file(final int number, final int direction, final int state, final String name,
                                final long transfer)
    {
        final Message file = new Message();
        file.tox_friendpubkey = CONTACT;
        file.direction = direction;
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        file.state = state;
        file.ft_accepted = state == 0;
        file.ft_outgoing_started = state == 0;
        file.filetransfer_id = state == 2 ? -1 : transfer;
        file.filedb_id = -1;
        file.sent_timestamp = time(number);
        file.rcvd_timestamp = file.sent_timestamp;
        file.text = name + "\n" + FILE_SIZE + " bytes";
        file.filename_fullpath = direction == 1 || state == 2 ? "/data/x/" + name : null;
        file.read = true;
        file.msg_id_hash = hash(number);
        return file;
    }

    private static GroupMessage groupFile(final int number, final int direction, final String name)
    {
        final GroupMessage file = new GroupMessage();
        file.group_identifier = GROUP;
        file.tox_group_peer_pubkey = direction == 0 ? CONTACT : null;
        file.tox_group_peername = "Member";
        file.direction = direction;
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        file.text = name + "\n" + FILE_SIZE + " bytes";
        file.file_name = name;
        file.path_name = "/data/x";
        file.filename_fullpath = "/data/x/" + name;
        file.filesize = FILE_SIZE;
        file.sent_timestamp = time(number);
        file.rcvd_timestamp = file.sent_timestamp;
        file.read = true;
        file.message_id_tox = String.format(Locale.ROOT, "%08x", number);
        file.msg_id_hash = hash(number);
        return file;
    }

    /** Three days of messages, half an hour apart. */
    private static long time(final int number)
    {
        return System.currentTimeMillis() - 72 * HOUR_MS + number * HOUR_MS / 2;
    }

    private static String hash(final int number)
    {
        return String.format(Locale.ROOT, "%064x", number);
    }

    // ---- the lock ----

    /**
     * A PIN guards the profile and asks again as soon as the app was away: the PIN record of the builds before the lock
     * vault, which is the lock until its first right entry moves it into one. The profile's key stays where the sign-in
     * leaves it (CheckPasswordActivity), so the first screen finds the profile open.
     */
    public static void lockWithPin(final Context app)
    {
        PreferenceManager.getDefaultSharedPreferences(app).edit().putBoolean(AppLockHelper.PREF_ENABLED, true)
                         .putString(AppLockHelper.PREF_PIN_HASH, "the PIN").putInt(AppLockHelper.PREF_TIMEOUT, 0)
                         .putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true).commit();
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "a key";
    }

    /**
     * Tox runs, started without a screen (ToxStart): the one start of the process is taken, so a screen made now starts
     * nothing, and the metrics the rows of a chat take their sizes from are made from the app, not from a screen.
     */
    public static void startedWithoutScreen(final Context app)
    {
        ToxStart.claim();
        ToxStart.takeMetrics(app);
    }

    /** The PIN typed right: what PinActivity does then. */
    public static void pinIn()
    {
        AppLockHelper.markProcessUnlocked();
    }

    /** Whether the gate is up: what shows over the PIN, the chat of a message notification, waits for it. */
    public static boolean gateUp(final Context app)
    {
        return AppLockHelper.isGateUp(app);
    }

    // ---- the screens ----

    public static Intent main(final Context from)
    {
        return new Intent(from, MainActivity.class).setAction(Intent.ACTION_MAIN);
    }

    public static Intent chatWithContact(final Context from)
    {
        return new Intent(from, MessageListActivity.class).putExtra("friend_pubkey", CONTACT).putExtra("friendnum", 0L);
    }

    public static Intent chatOfGroup(final Context from)
    {
        return new Intent(from, GroupMessageListActivity.class).putExtra("group_id", GROUP);
    }

    public static Intent networkLog(final Context from)
    {
        return new Intent(from, NetworkDiagnosticsActivity.class);
    }

    /** The log for support with {@code lines} of {@code length} characters each, "line 1" and so on in them. */
    public static void fillNetworkLog(final int lines, final int length)
    {
        final char[] words = new char[length];
        Arrays.fill(words, 'w');
        for (int line = 1; line <= lines; line++)
        {
            NetworkDiagnosticsLog.log("test", new String(words) + " line " + line);
        }
    }

    /** What the reader of the node holds while it reads (NetworkDiagnosticsCollector.collect). */
    public static Object nodeReader()
    {
        return NetworkDiagnosticsCollector.class;
    }

    /** The tabs of the main screen, one tap after another, {@code shown} after each. */
    public static void eachTab(@NonNull final Activity main, @NonNull final Runnable shown)
    {
        final ViewGroup bar = main.findViewById(R.id.air_tab_bar);
        for (int i = 0; i < bar.getChildCount(); i++)
        {
            bar.getChildAt(i).performClick();
            shown.run();
        }
    }

    /** Whether the row shows a file under way, drawn again each second (EntryRefresh). */
    public static boolean isUnderWay(@NonNull final View row)
    {
        return row.getTag(R.id.air_file_refresh) != null;
    }
}
