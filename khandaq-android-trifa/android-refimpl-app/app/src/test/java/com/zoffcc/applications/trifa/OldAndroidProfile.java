package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.view.ViewCompat;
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
    /** The custom of the look of a link: a person's colours over Sand, by day. */
    private static final String LINKED = "{\"base\":\"sand\",\"light\":{\"accent\":\"#8a4b2a\"}}";
    /** The first of the app's attributes a context does not resolve, named after their number. */
    private static final int NAMED = 5;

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
        // Task 56 (APP-15 level 5): from Android 11 on the table of a person's colours goes into a file in memory
        // (KqCustomColours.inMemory), into which Robolectric writes nothing (its Os.write gives 0, and the copy never
        // ends): here it goes into a file of the app's cache, as the unit tests put it into one of theirs.
        KqCustomColours.tableFile = OldAndroidProfile::tableIn;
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

    private static ParcelFileDescriptor tableIn(@NonNull final byte[] table) throws IOException
    {
        final File file = File.createTempFile("kq_custom_colours", ".table",
                                              RuntimeEnvironment.getApplication().getCacheDir());
        Files.write(file.toPath(), table);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    /** What an earlier start of a profile leaves on the disk: its database, which nothing opens here, and its key. */
    public static void leave(final Context app) throws IOException
    {
        Files.write(new File(app.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME).toPath(),
                    new byte[1024]);
        PreferenceManager.getDefaultSharedPreferences(app).edit().putString("kq_own_tox_pubkey", CONTACT).commit();
    }

    /** And the save of Tox, that holds the profile (StartGate, row 10). */
    public static void leaveSave(final Context app) throws IOException
    {
        Files.write(new File(Spaces.savedataDir(app), "savedata.tox").toPath(), new byte[64]);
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

    // ---- what the core tells a start by itself (SYS-03, commit 8) ----

    /** Who asks to be a contact. */
    private static final String NEWCOMER = "22B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F92";
    /** An invitation to a group: the group's ID, then the rest toxcore sends. */
    private static final int GROUP_INVITE_BYTES = 64;
    /** The cookie of an invitation to an old conference: its type and number, then its ID. */
    private static final int CONFERENCE_COOKIE_BYTES = 35;

    /**
     * What the start by itself made before Tox ran, with no screen (ToxStart.alone and ToxStart.start): the start
     * taken, the metrics, the context and the handler of the application, the folders, the audio manager and the
     * channels, and the instance of the native methods, which nothing shows. Returns that instance.
     */
    public static Activity startedByItself(final Context app)
    {
        ToxStart.claim();
        ToxStart.takeMetrics(app);
        ToxStart.takeApplicationContextIfNone(app);
        ToxStart.takeHandlerIfNone();
        ToxStart.makeFoldersAudioAndChannels(app);
        return ToxStart.natives();
    }

    /** The context the callbacks use, and the main screen, which none made. */
    public static Context callbacksContext()
    {
        return MainActivity.context_s;
    }

    public static boolean noMainScreen()
    {
        return MainActivity.main_activity_s == null;
    }

    /** The contact, friend 0 of the core, writes {@code text}, as toxcore hands a text on. */
    public static void contactWrites(final String text)
    {
        MainActivity.android_tox_callback_friend_message_cb_method(0L, 0, text, text.length(), null, 0L);
    }

    /** Whether the text the contact wrote is kept, theirs. */
    public static boolean kept(final String text)
    {
        for (final Message m : ((InMemoryOrma) TrifaToxService.orma).messages.all())
        {
            if (m.direction == 0 && CONTACT.equals(m.tox_friendpubkey) && text.equals(m.text))
            {
                return true;
            }
        }
        return false;
    }

    /** Someone who is no contact asks to be one, with {@code message}. */
    public static void someoneAsks(final String message)
    {
        MainActivity.android_tox_callback_friend_request_cb_method(NEWCOMER, message, message.length());
    }

    /** Whether the request waits as a card in Requests. */
    public static boolean requestWaits()
    {
        for (final AirRequestStore.Pending waiting : AirRequestStore.snapshot())
        {
            if (NEWCOMER.equals(waiting.publicKey))
            {
                return true;
            }
        }
        return false;
    }

    /** The contact offers the file {@code name} of {@code size} bytes. */
    public static void contactOffers(final String name, final long size)
    {
        MainActivity.android_tox_callback_file_recv_cb_method(0L, 1L, ToxVars.TOX_FILE_KIND.TOX_FILE_KIND_DATA.value,
                                                              size, name, name.length());
    }

    /** Whether the file waits in the chat: its entry, and the transfer the entry names. */
    public static boolean offered(final String name)
    {
        final InMemoryOrma orma = (InMemoryOrma) TrifaToxService.orma;
        for (final Message m : orma.messages.all())
        {
            if (m.direction == 0 && CONTACT.equals(m.tox_friendpubkey) && m.text != null
                && m.text.startsWith(name + "\n"))
            {
                for (final Filetransfer f : orma.transfers.all())
                {
                    if (f.id == m.filetransfer_id && CONTACT.equals(f.tox_public_key_string))
                    {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** The words of a notification for the file {@code name}. */
    public static String fileWords(final Context app, final String name)
    {
        return HelperMsgNotification.media_label_for_filename(app, name);
    }

    /**
     * How the contact is shown, so its notifications name it: its stored name "Contact" is a placeholder, so the
     * label of its key (docs/NAMES.md 5.2, HelperFriend).
     */
    public static String contactShown()
    {
        return HelperFriend.get_friend_name_from_pubkey(CONTACT);
    }

    /** The contact invites us to the group {@code name}, then to an old conference. */
    public static void contactInvites(final String name)
    {
        final byte[] group = new byte[GROUP_INVITE_BYTES];
        Arrays.fill(group, (byte) 0x44);
        MainActivity.android_tox_callback_group_invite_cb_method(0L, group, group.length, name);
        final byte[] cookie = new byte[CONFERENCE_COOKIE_BYTES];
        Arrays.fill(cookie, (byte) 0x55);
        MainActivity.android_tox_callback_conference_invite_cb_method(
                0L, ToxVars.TOX_CONFERENCE_TYPE.TOX_CONFERENCE_TYPE_TEXT.value, cookie, cookie.length);
    }

    /** The invitations that wait as cards in Requests, by kind: GROUP, CONFERENCE. */
    public static String invitations()
    {
        final List<String> kinds = new ArrayList<>();
        for (final AirInviteStore.Invite invite : AirInviteStore.snapshot())
        {
            kinds.add(invite.kind.name());
        }
        Collections.sort(kinds);
        return kinds.toString();
    }

    /** The contact calls, with sound only. */
    public static void contactCalls()
    {
        MainActivity.android_toxav_callback_call_cb_method(0L, 1, 0);
    }

    /** Whether a call of the contact comes in. */
    public static boolean ringing()
    {
        return Callstate.state == 1 && CONTACT.equals(Callstate.friend_pubkey);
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

    // ---- the previews of colours (task 56, APP-15 level 5) ----

    /** The screen of an import as a link of a person's colours opens it. */
    public static Intent importOfColours(final Context from)
    {
        return importOf(from, LINKED);
    }

    /** The screen of an import as a link of a person's colours by day opens it, the look's custom {@code custom}. */
    public static Intent importOf(final Context from, final String custom)
    {
        final String look = "{\"format\":\"khandaq-appearance\",\"version\":1,\"mode\":\"light\","
                            + "\"theme\":\"custom\",\"custom\":" + custom + "}";
        final KqExchange.Read read = KqExchange.readFile(look.getBytes(StandardCharsets.UTF_8));
        if (!read.ok || read.look == null)
        {
            throw new AssertionError("the look of the link is not read: " + look);
        }
        return AirAppearanceImportActivity.forLink(from, KqExchange.linkOf(read.look));
    }

    /** Whether the screen of an import shows its preview: the card, read as one, and after it the rows of the list. */
    public static boolean previewShown(@NonNull final Activity screen)
    {
        final View card = described(screen.getWindow().getDecorView(),
                                    screen.getString(R.string.air_settings_text_preview));
        if (card == null || !(card.getParent() instanceof ViewGroup))
        {
            return false;
        }
        final ViewGroup section = (ViewGroup) card.getParent();
        final View rows = section.getChildAt(section.indexOfChild(card) + 1);
        return rows != null && rows.findViewById(R.id.air_row_name) != null;
    }

    /**
     * What a context drawn on a side of its own (KqPalette.Themed) does not resolve of the attributes {@code screen}
     * resolves, the platform's by name and the app's by their number: the preview of a person's colours by day and by
     * night (Your colours, an import), that of an authored theme, a dialog over a media screen (AirUi.appThemed) and
     * the tile of a call (AirCallStageController.darkContext). Empty when each of them resolves all.
     */
    public static List<String> unresolvedOnItsSide(@NonNull final Activity screen)
    {
        final List<String> out = new ArrayList<>();
        final String base = KqPaletteTokens.THEMES[0];
        for (final String variant : new String[]{AppearanceDocument.VARIANT_LIGHT, AppearanceDocument.VARIANT_DARK})
        {
            final int[] palette = KqDerive.themePalette(base, variant).colors;
            unresolved(out, "a person's colours, " + variant, screen,
                       new KqPalette.Themed(screen, KqPalette.overlay(base, variant),
                                            AppearanceDocument.VARIANT_DARK.equals(variant), palette)
                               .bars(null).lay(new KqCustomColours.Preview()).everyRole());
        }
        unresolved(out, "an authored theme", screen,
                   new KqPalette.Themed(screen, KqPalette.overlay("ink", AppearanceDocument.VARIANT_LIGHT), false, null)
                           .bars(null).lay(new KqCustomColours.Preview()).everyRole());
        unresolved(out, "a dialog over a media screen", screen, AirUi.appThemed(screen));
        unresolved(out, "the tile of a call", screen, AirCallStageController.darkContext(screen));
        return out;
    }

    private static void unresolved(@NonNull final List<String> out, @NonNull final String what,
                                   @NonNull final Context screen, @NonNull final Context shown)
    {
        final List<String> platform = new ArrayList<>();
        final List<String> app = new ArrayList<>();
        for (final Class<?> attributes : new Class<?>[]{android.R.attr.class, R.attr.class})
        {
            for (final Field field : attributes.getFields())
            {
                if (!Modifier.isStatic(field.getModifiers()) || field.getType() != int.class)
                {
                    continue;
                }
                final int id;
                try
                {
                    id = field.getInt(null);
                }
                catch (IllegalAccessException e)
                {
                    throw new AssertionError(e);
                }
                if (resolves(screen.getTheme(), id) && !resolves(shown.getTheme(), id))
                {
                    (attributes == R.attr.class ? app : platform).add(field.getName());
                }
            }
        }
        if (!platform.isEmpty() || !app.isEmpty())
        {
            final String first = String.join(" ", app.subList(0, Math.min(NAMED, app.size())));
            out.add(what + ": the platform's " + platform + ", the app's " + app.size()
                    + (app.isEmpty() ? "" : " (" + first + " ...)"));
        }
    }

    private static boolean resolves(@NonNull final Resources.Theme theme, final int id)
    {
        final TypedValue value = new TypedValue();
        return theme.resolveAttribute(id, value, true) && value.type != TypedValue.TYPE_ATTRIBUTE;
    }

    /** The view {@code words} describe, in {@code view} or under it, that is shown; null for none. */
    private static View described(@NonNull final View view, @NonNull final String words)
    {
        if (view.isShown() && view.getContentDescription() != null && words.contentEquals(view.getContentDescription()))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = described(group.getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    // ---- the focus on the screen of an import and on Your colours (task 56, APP-15 level 5) ----

    /** Your colours as Settings opens it. */
    public static Intent yourColours(final Context from)
    {
        return new Intent(from, AirColoursActivity.class);
    }

    /**
     * What Your colours keeps of itself as it is made again (a turn of the phone), the colours of the light side
     * {@code light} (a JSON object of seeds) and none of the dark one, the light side edited: it opens on them.
     */
    public static Bundle yourColoursKept(final String light)
    {
        final Bundle kept = new Bundle();
        kept.putString(ReflectionHelpers.getStaticField(AirColoursActivity.class, "STATE_LIGHT"), light);
        kept.putString(ReflectionHelpers.getStaticField(AirColoursActivity.class, "STATE_DARK"), "{}");
        kept.putBoolean(ReflectionHelpers.getStaticField(AirColoursActivity.class, "STATE_SIDE"), false);
        return kept;
    }

    /**
     * Whether the screen of an import or Your colours knows the fixes of the warnings it shows (AirColours.fixesKnown).
     */
    public static boolean fixesKnown(@NonNull final Activity screen)
    {
        final AirColours colours = ReflectionHelpers.getField(screen, screen instanceof AirColoursActivity ? "model"
                                                                                                           : "colours");
        return colours != null && colours.fixesKnown();
    }

    /**
     * The fixes the screen of an import or Your colours works out next held until the Runnable given back runs: its
     * worker first waits for it. So the screen draws itself after a Fix before they come.
     */
    public static Runnable holdFixes(@NonNull final Activity screen)
    {
        final ExecutorService fixes = ReflectionHelpers.getField(screen, "fixes");
        final CountDownLatch held = new CountDownLatch(1);
        fixes.execute(() -> {
            try
            {
                held.await();
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        });
        return held::countDown;
    }

    /** The words of each warning the screen of an import or Your colours shows, in their order. */
    public static List<String> warningWords(@NonNull final Activity screen)
    {
        final List<String> words = new ArrayList<>();
        for (final ViewGroup row : warningRows(screen))
        {
            words.add(String.valueOf(((TextView) row.getChildAt(0)).getText()));
        }
        return words;
    }

    /**
     * The Fix ({@code fix}) or the Keep of the warning the screen of an import or Your colours shows in {@code place},
     * or null.
     */
    @Nullable
    public static View warningButton(@NonNull final Activity screen, final int place, final boolean fix)
    {
        final List<ViewGroup> rows = warningRows(screen);
        return place < rows.size()
               ? labelled(rows.get(place), screen.getString(fix ? R.string.air_colours_fix : R.string.air_colours_keep))
               : null;
    }

    /** The card of the preview of the screen of an import or Your colours, read as one, "Preview"; null for none. */
    @Nullable
    public static View preview(@NonNull final Activity screen)
    {
        return described(screen.getWindow().getDecorView(), screen.getString(R.string.air_settings_text_preview));
    }

    /** Where a keyboard's focus stands on the screen of an import or Your colours, as {@link #whatIs} says it. */
    public static String keyboardFocus(@NonNull final Activity screen)
    {
        return whatIs(screen, screen.getWindow().getDecorView().findFocus());
    }

    /**
     * KHANDAQ (APP-15 level 5g): the view TalkBack's focus stands on in the window of {@code screen}, as its node says
     * it; null for none.
     */
    @Nullable
    public static View spokenFocus(@NonNull final Activity screen)
    {
        return spokenIn(screen.getWindow().getDecorView());
    }

    @Nullable
    private static View spokenIn(@NonNull final View view)
    {
        if (view.createAccessibilityNodeInfo().isAccessibilityFocused())
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            {
                final View found = spokenIn(((ViewGroup) view).getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * What {@code view} is on the screen of an import or Your colours: "the words of N", "the Fix of N" or "the Keep of
     * N" of the warning shown in place N, "the preview", "the side" (Light or Dark of Your colours, the side edited),
     * else the name of its id or its class; "nowhere" for none.
     */
    public static String whatIs(@NonNull final Activity screen, @Nullable final View view)
    {
        if (view == null)
        {
            return "nowhere";
        }
        if (view == preview(screen))
        {
            return "the preview";
        }
        final String side = ReflectionHelpers.getStaticField(AirColoursActivity.class, "KEY_SIDE") + ":";
        for (View at = view; at != null; at = at.getParent() instanceof View ? (View) at.getParent() : null)
        {
            final String key = AirFocusKeep.keyOf(at);
            if (key != null && key.startsWith(side))
            {
                return "the side";
            }
        }
        final List<ViewGroup> rows = warningRows(screen);
        for (int place = 0; place < rows.size(); place++)
        {
            if (view == rows.get(place).getChildAt(0))
            {
                return "the words of " + place;
            }
            for (final boolean fix : new boolean[]{true, false})
            {
                if (view == warningButton(screen, place, fix))
                {
                    return (fix ? "the Fix of " : "the Keep of ") + place;
                }
            }
        }
        if (view.getId() != View.NO_ID)
        {
            try
            {
                return screen.getResources().getResourceEntryName(view.getId());
            }
            catch (Resources.NotFoundException e)
            {
                // An id made in code: the view's class tells it.
            }
        }
        return view.getClass().getSimpleName();
    }

    /**
     * What a view TalkBack's focus came to is on the screen of an import or Your colours, by the first text and the
     * description of the event it told: "the preview" (its description), "the words of N" of the warning shown in
     * place N (their text), else those words themselves.
     */
    public static String whatSays(@NonNull final Activity screen, @Nullable final CharSequence text,
                                  @Nullable final CharSequence description)
    {
        if (description != null && screen.getString(R.string.air_settings_text_preview).contentEquals(description))
        {
            return "the preview";
        }
        final int place = text == null ? -1 : warningWords(screen).indexOf(text.toString());
        if (place >= 0)
        {
            return "the words of " + place;
        }
        return "'" + (description != null && description.length() > 0 ? description : text) + "'";
    }

    /**
     * The rows of the warnings of the screen of an import or Your colours, in their order: the last part of the section
     * of its preview holds them, each with its words first.
     */
    private static List<ViewGroup> warningRows(@NonNull final Activity screen)
    {
        final List<ViewGroup> rows = new ArrayList<>();
        final View card = described(screen.getWindow().getDecorView(),
                                    screen.getString(R.string.air_settings_text_preview));
        if (card != null && card.getParent() instanceof ViewGroup)
        {
            final ViewGroup section = (ViewGroup) card.getParent();
            final View warnings = section.getChildAt(section.getChildCount() - 1);
            if (warnings != card && warnings instanceof ViewGroup)
            {
                for (int i = 0; i < ((ViewGroup) warnings).getChildCount(); i++)
                {
                    rows.add((ViewGroup) ((ViewGroup) warnings).getChildAt(i));
                }
            }
        }
        return rows;
    }

    /** The view under {@code view} that shows the words {@code label}, or null. */
    @Nullable
    private static View labelled(@NonNull final View view, @NonNull final String label)
    {
        if (view instanceof TextView && label.contentEquals(((TextView) view).getText()))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            {
                final View found = labelled(((ViewGroup) view).getChildAt(i), label);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    // ---- the focus on Chat wallpaper (APP-15 level 5h) ----

    /** The width of a column of the rows here, in pixels: a phone's. */
    private static final int ROWS_WIDE = 720;
    private static final String WALLPAPER = "wallpaper:";

    /** Chat wallpaper of the chat with the contact, as its dossier opens it: Solid colour among its tiles. */
    public static Intent chatWallpaper(final Context from)
    {
        return AirWallpaperActivity.forChat(from, AirWallpapers.personChat(CONTACT), null);
    }

    /** The place of a tile of the chat's Chat wallpaper: a pattern's (KqBackgroundTokens.ORDER), or "solid". */
    public static int wallpaperTile(@NonNull final String name)
    {
        return "solid".equals(name) ? AirWallpapers.TILE_SOLID
                                    : AirWallpapers.TILE_FIRST_PATTERN + Arrays.asList(KqBackgroundTokens.ORDER)
                                            .indexOf(name);
    }

    /**
     * The control of Chat wallpaper by its key (AirFocusKeep) without its screen's part, "tile:N" a tile by its place,
     * "photo" Your photo, "swatch:N" a colour of Solid colour, "setting:S" a slider; null when none is shown.
     */
    @Nullable
    public static View wallpaperControl(@NonNull final Activity screen, @NonNull final String what)
    {
        return keyedIn(screen.getWindow().getDecorView(), WALLPAPER + what);
    }

    @Nullable
    private static View keyedIn(@NonNull final View view, @NonNull final String key)
    {
        if (key.equals(AirFocusKeep.keyOf(view)))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            {
                final View found = keyedIn(((ViewGroup) view).getChildAt(i), key);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * What {@code view} is on Chat wallpaper, by its key: "the tile Honeycomb" (a pattern by its name in English,
     * "Solid colour"), "Your photo", "the swatch N", "the slider S"; else its class; "nowhere" for none.
     */
    public static String wallpaperIs(@NonNull final Activity screen, @Nullable final View view)
    {
        if (view == null)
        {
            return "nowhere";
        }
        final String key = AirFocusKeep.keyOf(view);
        if (key == null || !key.startsWith(WALLPAPER))
        {
            return view.getClass().getSimpleName();
        }
        final String what = key.substring(WALLPAPER.length());
        if (what.startsWith("tile:"))
        {
            final int place = Integer.parseInt(what.substring("tile:".length()));
            if (place == AirWallpapers.TILE_SOLID)
            {
                return "the tile Solid colour";
            }
            final String pattern = KqBackgroundTokens.ORDER[place - AirWallpapers.TILE_FIRST_PATTERN];
            return "the tile " + Character.toUpperCase(pattern.charAt(0)) + pattern.substring(1);
        }
        if ("photo".equals(what))
        {
            return "Your photo";
        }
        if (what.startsWith("swatch:"))
        {
            return "the swatch " + what.substring("swatch:".length());
        }
        return what.startsWith("setting:") ? "the slider " + what.substring("setting:".length()) : what;
    }

    /**
     * What a view TalkBack's focus came to is on Chat wallpaper, by the first text and the description of the event it
     * told: the control shown that says those words (wallpaperIs), else the words themselves.
     */
    public static String wallpaperSays(@NonNull final Activity screen, @Nullable final CharSequence text,
                                       @Nullable final CharSequence description)
    {
        final CharSequence said = description != null && description.length() > 0 ? description : text;
        final View found = said == null ? null : saying(screen.getWindow().getDecorView(), said.toString());
        return found != null ? wallpaperIs(screen, found) : "'" + said + "'";
    }

    /** The control of Chat wallpaper under {@code view} described by {@code words}, or titled so (Your photo). */
    @Nullable
    private static View saying(@NonNull final View view, @NonNull final String words)
    {
        final String key = AirFocusKeep.keyOf(view);
        if (key != null && key.startsWith(WALLPAPER))
        {
            final CharSequence described = view.getContentDescription();
            if (described != null ? words.contentEquals(described) : labelled(view, words) != null)
            {
                return view;
            }
        }
        if (view instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            {
                final View found = saying(((ViewGroup) view).getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * A photo's work under way on Chat wallpaper: the count of its steps as the worker keeps it (KqPhotoWork.busy),
     * and the screen drawn as after a step given to it (a blur), its ring on Your photo.
     */
    public static void photoWorkGoesOn(@NonNull final Activity screen)
    {
        ReflectionHelpers.setField(ReflectionHelpers.getField(screen, "work"), "busy", 1);
        ReflectionHelpers.callInstanceMethod(screen, "showChoice");
    }

    /** The photo's work done: its count at none, and the screen told as the worker tells it then (KqPhotoWork.done). */
    public static void photoWorkEnds(@NonNull final Activity screen)
    {
        ReflectionHelpers.setField(ReflectionHelpers.getField(screen, "work"), "busy", 0);
        ((KqPhotoWork.Listener) screen).shown();
    }

    /** Whether Your photo shown on Chat wallpaper holds the ring of the work. */
    public static boolean photoRing(@NonNull final Activity screen)
    {
        final View row = wallpaperControl(screen, "photo");
        if (row instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) row).getChildCount(); i++)
            {
                if (((ViewGroup) row).getChildAt(i) instanceof ProgressBar)
                {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the value the row of a slider of Chat wallpaper shows is the one the slider says (its state description,
     * as the screen isolates it); else both.
     */
    public static String sliderShows(@NonNull final Activity screen, @NonNull final String setting)
    {
        final SeekBar slider = (SeekBar) wallpaperControl(screen, "setting:" + setting);
        // The row of a slider: its line (the name, the value), then its track (minus, the slider, plus).
        final ViewGroup row = (ViewGroup) ((View) slider.getParent()).getParent();
        final TextView value = (TextView) ((ViewGroup) row.getChildAt(0)).getChildAt(1);
        final CharSequence says = ViewCompat.getStateDescription(slider);
        final String shown = String.valueOf(value.getText());
        return shown.equals(AirUi.isolatedValue(screen, String.valueOf(says)))
               ? "its value shown is the one it says" : "its value shown is " + shown + ", it says " + says;
    }

    /**
     * A row of the settings ("Row", AirSettingRow) shown with {@code over} drawn over it, and drawn again in place
     * (AirFocusKeep.redraw, as Chat wallpaper draws Your photo) with {@code overNew} over its new drawing: "it stays"
     * or "drawn anew".
     */
    public static String rowDrawnAgainWith(@NonNull final Context context, @Nullable final Drawable over,
                                           @Nullable final Drawable overNew)
    {
        final AirSettingRow row = new AirSettingRow(context, "Row", true);
        row.setForeground(over);
        final LinearLayout shown = rows(context, row);
        final AirSettingRow next = new AirSettingRow(context, "Row", true);
        next.setForeground(overNew);
        AirFocusKeep.redraw(shown, rows(context, next));
        return shown.getChildAt(0) == row ? "it stays" : "drawn anew";
    }

    /**
     * A row of the settings with the value {@code was}, shown in a column {@code wide} pixels wide, drawn again in
     * place with the value {@code now}: whether it stays, and where its value shows, and which.
     */
    public static String rowWithAValueDrawnAgain(@NonNull final Context context, @NonNull final String was,
                                                 @NonNull final String now, final int wide)
    {
        final AirSettingRow row = new AirSettingRow(context, "Title", true);
        row.setValue(was);
        final LinearLayout shown = rows(context, row);
        lay(shown, wide);
        final AirSettingRow next = new AirSettingRow(context, "Title", true);
        next.setValue(now);
        AirFocusKeep.redraw(shown, rows(context, next));
        lay(shown, wide);
        final ViewGroup standing = (ViewGroup) shown.getChildAt(0);
        return (standing == row ? "it stays" : "drawn anew") + "; its value " + valueOf(standing, was, now);
    }

    /**
     * A row of the settings that opens something, shown on a screen from right to left and drawn again in place:
     * whether it stays, and where its chevron points.
     */
    public static String rowFromRightToLeftDrawnAgain(@NonNull final Context context)
    {
        final AirSettingRow row = new AirSettingRow(context, "Title", true);
        final LinearLayout shown = rows(context, row);
        shown.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        lay(shown, ROWS_WIDE);
        AirFocusKeep.redraw(shown, rows(context, new AirSettingRow(context, "Title", true)));
        lay(shown, ROWS_WIDE);
        final ViewGroup standing = (ViewGroup) shown.getChildAt(0);
        ImageView chevron = null;
        for (int i = 0; i < standing.getChildCount(); i++)
        {
            final View part = standing.getChildAt(i);
            if (part instanceof ImageView && part.getVisibility() == View.VISIBLE)
            {
                chevron = (ImageView) part;
            }
        }
        final float turn = chevron == null ? Float.NaN : chevron.getRotation();
        return (standing == row ? "it stays" : "drawn anew") + "; its chevron "
               + (turn == 90f ? "to the left" : turn == -90f ? "to the right" : turn == 0f ? "down" : "nowhere");
    }

    /**
     * A row of the settings with a switch, on, drawn again in place: whether it stays, and whether a tap on the row
     * shown turns the switch shown.
     */
    public static String rowWithASwitchDrawnAgain(@NonNull final Context context)
    {
        final AirSettingRow row = new AirSettingRow(context, "Title", false);
        row.withSwitch(true, (button, checked) -> {
        });
        final LinearLayout shown = rows(context, row);
        final AirSettingRow next = new AirSettingRow(context, "Title", false);
        next.withSwitch(true, (button, checked) -> {
        });
        AirFocusKeep.redraw(shown, rows(context, next));
        final ViewGroup standing = (ViewGroup) shown.getChildAt(0);
        SwitchCompat toggle = null;
        for (int i = 0; i < standing.getChildCount(); i++)
        {
            if (standing.getChildAt(i) instanceof SwitchCompat)
            {
                toggle = (SwitchCompat) standing.getChildAt(i);
            }
        }
        final boolean before = toggle != null && toggle.isChecked();
        standing.performClick();
        final boolean after = toggle != null && toggle.isChecked();
        return (standing == row ? "it stays" : "drawn anew") + "; a tap "
               + (before != after ? "turns the switch shown" : "leaves the switch shown as it was");
    }

    /** A column of the rows {@code each}, as wide as it is laid out. */
    private static LinearLayout rows(@NonNull final Context context, @NonNull final View... each)
    {
        final LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        for (final View row : each)
        {
            column.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return column;
    }

    /** {@code view} measured {@code wide} pixels wide and laid out so. */
    private static void lay(@NonNull final View view, final int wide)
    {
        view.measure(View.MeasureSpec.makeMeasureSpec(wide, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, wide, view.getMeasuredHeight());
    }

    /**
     * Where the value of a row of the settings shows: "beside the title", on a line of its own "under the title", or
     * "nowhere"; and which, "the old value" ({@code was}), "the new value" ({@code now}) or its words.
     */
    private static String valueOf(@NonNull final ViewGroup row, @NonNull final String was, @NonNull final String now)
    {
        String beside = null;
        String under = null;
        for (int i = 0; i < row.getChildCount(); i++)
        {
            final View part = row.getChildAt(i);
            if (part instanceof TextView && part.getVisibility() == View.VISIBLE)
            {
                beside = String.valueOf(((TextView) part).getText());
            }
            else if (part instanceof LinearLayout)
            {
                // The words of the row: the title first, then the value under it and the line under the title.
                for (int j = 1; j < ((ViewGroup) part).getChildCount(); j++)
                {
                    final View line = ((ViewGroup) part).getChildAt(j);
                    if (line instanceof TextView && line.getVisibility() == View.VISIBLE)
                    {
                        under = String.valueOf(((TextView) line).getText());
                    }
                }
            }
        }
        final String words = beside != null ? beside : under;
        final String which = now.equals(words) ? "the new value" : was.equals(words) ? "the old value" : words;
        return beside != null ? "beside the title, " + which : under != null ? "under the title, " + which : "nowhere";
    }

    // ---- the focus on the column of Your colours (APP-15 level 6) ----

    private static final String COLOURS = "colours:";

    /**
     * The control of Your colours shown with its key (AirFocusKeep) without its screen's part: "SEED:themes", "SEED:N"
     * (a swatch by its place) or "SEED:other", a chip of the group of the seed SEED; "side:0" Light and "side:1" Dark,
     * in the form the segment of the side shows (it keys both); "reset" Reset colours; "warning:N:fix" the Fix of the
     * warning in place N. Null when none is shown.
     */
    @Nullable
    public static View coloursControl(@NonNull final Activity screen, @NonNull final String what)
    {
        return shownKeyed(screen.getWindow().getDecorView(), COLOURS + what);
    }

    @Nullable
    private static View shownKeyed(@NonNull final View view, @NonNull final String key)
    {
        if (key.equals(AirFocusKeep.keyOf(view)) && view.isShown())
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            {
                final View found = shownKeyed(((ViewGroup) view).getChildAt(i), key);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** Cancel of the bar of Your colours, shown or not; null for none. */
    @Nullable
    public static View coloursCancel(@NonNull final Activity screen)
    {
        final View bar = screen.findViewById(R.id.air_screen_bottom);
        return bar != null ? labelled(bar, screen.getString(R.string.cancel)) : null;
    }

    /** Whether the bar of Cancel and Apply of Your colours is shown. */
    public static boolean coloursBarShown(@NonNull final Activity screen)
    {
        final View bar = screen.findViewById(R.id.air_screen_bottom);
        return bar != null && bar.isShown();
    }

    /**
     * What {@code view} is on Your colours: by its key "Theme's of Accent", "the swatch N of Accent" or "Other colour
     * of Accent", a chip of a group by the group's name in English; "Light" or "Dark", an answer of the side; "Reset
     * colours"; "Cancel" of the bar; else as whatIs says it (a warning's words, its Fix or Keep, the preview, the
     * class of a view with no key, "nowhere" for none).
     */
    public static String coloursIs(@NonNull final Activity screen, @Nullable final View view)
    {
        if (view != null && view == coloursCancel(screen))
        {
            return "Cancel";
        }
        final String key = view != null ? AirFocusKeep.keyOf(view) : null;
        final String what = key != null && key.startsWith(COLOURS) ? key.substring(COLOURS.length()) : "";
        if (what.startsWith("side:"))
        {
            return what.endsWith(":0") ? "Light" : "Dark";
        }
        if ("reset".equals(what))
        {
            return "Reset colours";
        }
        final int last = what.lastIndexOf(':');
        final String seed = last > 0 ? what.substring(0, last) : "";
        if (Arrays.asList(AirColours.SEEDS).contains(seed))
        {
            final String which = what.substring(last + 1);
            final String group = " of " + screen.getString(AirColours.groupName(seed));
            return "themes".equals(which) ? "Theme's" + group
                                          : "other".equals(which) ? "Other colour" + group
                                                                  : "the swatch " + which + group;
        }
        return whatIs(screen, view);
    }

    /**
     * What a view TalkBack's focus came to is on Your colours, by the first text and the description of the event it
     * told: the control {@code first} (coloursControl) when it says those words, as the chips of every group say
     * "Theme's", else the first control of the screen shown that says them (coloursIs), else the words themselves.
     */
    public static String coloursSays(@NonNull final Activity screen, @Nullable final CharSequence text,
                                     @Nullable final CharSequence description, @NonNull final String first)
    {
        final CharSequence said = description != null && description.length() > 0 ? description : text;
        if (said == null)
        {
            return "'null'";
        }
        final View preferred = first.isEmpty() ? null : coloursControl(screen, first);
        if (preferred != null && says(preferred, said.toString()))
        {
            return coloursIs(screen, preferred);
        }
        final View found = sayingColours(screen.getWindow().getDecorView(), said.toString());
        return found != null ? coloursIs(screen, found) : "'" + said + "'";
    }

    /** Whether {@code view} says {@code words}: its description, or with none the words of a text under it. */
    private static boolean says(@NonNull final View view, @NonNull final String words)
    {
        final CharSequence described = view.getContentDescription();
        return described != null ? words.contentEquals(described) : labelled(view, words) != null;
    }

    /** The control of Your colours shown under {@code view} that says {@code words}, or null. */
    @Nullable
    private static View sayingColours(@NonNull final View view, @NonNull final String words)
    {
        final String key = AirFocusKeep.keyOf(view);
        if (key != null && key.startsWith(COLOURS) && view.isShown() && says(view, words))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            {
                final View found = sayingColours(((ViewGroup) view).getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * The views of the column of Your colours that read and look the same at a choice of another colour: the name of
     * each group, the line under it where there is one (Screen background on Android 8 to 10), and Reset colours while
     * it stays on. The card of the preview is left out: it is drawn anew at each choice and is one element for
     * TalkBack, and the words of a day in its conversation are headings too, which name no group.
     */
    public static List<View> coloursStill(@NonNull final Activity screen)
    {
        final List<View> still = new ArrayList<>();
        namesAndLines(screen.findViewById(R.id.air_screen_column), preview(screen),
                      screen.getString(R.string.air_colours_screens_not_drawn), still);
        still.add(coloursControl(screen, "reset"));
        return still;
    }

    private static void namesAndLines(@Nullable final View view, @Nullable final View preview,
                                      @NonNull final String line, @NonNull final List<View> into)
    {
        if (view == null || view == preview)
        {
            return;
        }
        if (view instanceof TextView && (ViewCompat.isAccessibilityHeading(view)
                                         || line.contentEquals(((TextView) view).getText())))
        {
            into.add(view);
        }
        else if (view instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            {
                namesAndLines(((ViewGroup) view).getChildAt(i), preview, line, into);
            }
        }
    }

    /**
     * A chip of Your colours with a pill (AirColoursActivity.pill: Other colour holding no colour, its plus before its
     * words), shown in a column from right to left and drawn again in place: whether the chip stays, and whether the
     * pill in it does. The pill's padding is set by its start and its end, which differ.
     */
    public static String pillFromRightToLeftDrawnAgain(@NonNull final Context context)
    {
        final String other = context.getString(R.string.air_colours_other_colour);
        final View chip = AirColoursActivity.pill(context, other, null, false, () -> {
        });
        final LinearLayout shown = rows(context, chip);
        shown.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        lay(shown, ROWS_WIDE);
        final View pill = pillIn(chip);
        AirFocusKeep.redraw(shown, rows(context, AirColoursActivity.pill(context, other, null, false, () -> {
        })));
        lay(shown, ROWS_WIDE);
        final View standing = shown.getChildAt(0);
        return (standing == chip ? "it stays" : "drawn anew") + "; its pill "
               + (pillIn(standing) == pill ? "stays" : "drawn anew");
    }

    /** The pill of a chip: the content of the frame of its ring (AirColoursActivity.chip). */
    @NonNull
    private static View pillIn(@NonNull final View chip)
    {
        return ((ViewGroup) ((ViewGroup) chip).getChildAt(0)).getChildAt(0);
    }

    // ---- the focus on the card of a link (APP-15 level 6) ----

    /** The ID of the person whose link the card shows, and of another person; neither is in the contacts. */
    private static final String CARD_ID =
            "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A";
    private static final String ANOTHER_ID =
            "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5";
    /** Our own ID, known as once Tox has started: the card does not ask for it again (LinkCardActivity.selfPoll). */
    private static final String OWN_ID =
            "D2515B47468A8476C53B8D22682A2DFA5CD0CFAB37F7FC6972D88D421C3C12B21A2B3C4DC9B4";

    /** The card of the link of a person, or of {@code another} person; our own ID known from now on. */
    public static Intent linkCard(final Context from, final boolean another)
    {
        TRIFAGlobals.global_my_toxid = OWN_ID;
        return new Intent(from, LinkCardActivity.class).putExtra(
                LinkCardActivity.EXTRA_TEXT,
                KhandaqLink.buildLink(KhandaqLink.KIND_PERSON, another ? ANOTHER_ID : CARD_ID, null));
    }

    /**
     * The card {@code card} acts with actions of the test's own from now on, through a model of the link it shows: Add
     * to contacts answers {@code answers} in turn (the words of why the request did not go, null when it went), and
     * fails the test once they are used up; every other action fails it. Nothing is drawn: the card reads as before.
     */
    public static void linkCardAnswers(@NonNull final Activity card, @Nullable final String... answers)
    {
        final List<String> left = new ArrayList<>(Arrays.asList(answers));
        final LinkCardModel.Actions answering = new LinkCardModel.Actions()
        {
            @Nullable
            @Override
            public String addContact(final String toxId)
            {
                if (left.isEmpty())
                {
                    throw new AssertionError("Add to contacts pressed once more than the test answers");
                }
                return left.remove(0);
            }

            @Override
            public void unblock(final String publicKey)
            {
                throw new AssertionError("Unblock");
            }

            @Override
            public void acceptRequest(final String publicKey)
            {
                throw new AssertionError("Accept request");
            }

            @Override
            public void openChat(final String publicKey)
            {
                throw new AssertionError("Open chat");
            }

            @Override
            public void openGroup(final String groupKey)
            {
                throw new AssertionError("Open the group");
            }

            @Override
            public void joinGroup(final String groupKey, final LinkCardModel.JoinDone done)
            {
                throw new AssertionError("Join the group");
            }
        };
        final LinkCardModel shown = ReflectionHelpers.getField(card, "model");
        ReflectionHelpers.setField(card, "model", new LinkCardModel(shown.text(), LinkRouter::relationOf,
                                                                    LinkRouter::ownPublicKey, answering));
    }

    /** The button of the card shown (Add to contacts, Open chat), or null. */
    @Nullable
    public static View linkCardButton(@NonNull final Activity card)
    {
        return shownKeyed(card.getWindow().getDecorView(), LinkCardActivity.ACTION_KEY);
    }

    /** Show the whole ID or Hide the ID of the card shown, or null. */
    @Nullable
    public static View linkCardToggle(@NonNull final Activity card)
    {
        return shownKeyed(card.getWindow().getDecorView(), LinkCardActivity.ID_KEY);
    }

    /**
     * The line under the button of the card, shown, where AirUi.sayUnder puts one: right after the button in the
     * nearest column around it, made for words under it. Null for none.
     */
    @Nullable
    public static View linkCardLine(@NonNull final Activity card)
    {
        View child = linkCardButton(card);
        while (child != null && child.getParent() instanceof ViewGroup)
        {
            final ViewGroup parent = (ViewGroup) child.getParent();
            if (parent instanceof LinearLayout && ((LinearLayout) parent).getOrientation() == LinearLayout.VERTICAL)
            {
                final View next = parent.getChildAt(parent.indexOfChild(child) + 1);
                final boolean line = next != null && Boolean.TRUE.equals(next.getTag(R.id.air_note_under));
                return line && next.isShown() ? next : null;
            }
            child = parent;
        }
        return null;
    }

    /**
     * What the card tells a screen reader by the views of its column from now on, as the column passes it on: the
     * description of each change that tells one (SpokenOnce: a line says its words so), in turn. The list grows as
     * they are told.
     */
    public static List<String> linkCardTells(@NonNull final Activity card)
    {
        final List<String> told = new ArrayList<>();
        card.findViewById(R.id.air_screen_column).setAccessibilityDelegate(new View.AccessibilityDelegate()
        {
            @Override
            public boolean onRequestSendAccessibilityEvent(@NonNull final ViewGroup host, @NonNull final View child,
                                                           @NonNull final AccessibilityEvent event)
            {
                if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                    && (event.getContentChangeTypes() & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0
                    && event.getContentDescription() != null)
                {
                    told.add(event.getContentDescription().toString());
                }
                return super.onRequestSendAccessibilityEvent(host, child, event);
            }
        });
        return told;
    }

    /** What {@code view} of the card shows: its words for a text, else the name of its class; "nowhere" for none. */
    public static String linkCardIs(@Nullable final View view)
    {
        if (view == null)
        {
            return "nowhere";
        }
        return view instanceof TextView ? String.valueOf(((TextView) view).getText())
                                        : view.getClass().getSimpleName();
    }
}
