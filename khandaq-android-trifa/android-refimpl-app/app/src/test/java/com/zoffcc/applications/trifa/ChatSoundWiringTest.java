package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (sounds v2, 30.11): where a chat's own sound (docs/SOUNDS.md, rules 10, 12 and 13) is kept, read and set:
 * the column and its schema step, the posting paths of the app and of the push handler, the menus, the deletion of a
 * chat and the words in four languages. These paths need toxcore, a database or a screen, so they are pinned in the
 * source as the other wiring tests do.
 */
public class ChatSoundWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/";

    @Test
    public void the_three_tables_have_chat_sound_from_schema_step_10250()
    {
        final String main = code("trifa/MainActivity.java");
        final Matcher version = Pattern.compile("ORMA_CURRENT_DB_SCHEMA_VERSION\\s*=\\s*(\\d+)\\s*;").matcher(main);
        assertTrue(version.find());
        assertTrue(Integer.parseInt(version.group(1)) >= 10250);
        final String step = bare(body(body(main, "upgrade_db_schema_do("), "if (new_version == 10250)"));
        for (final String table : new String[]{"FriendList", "GroupDB", "ConferenceDB"})
        {
            assertTrue(table, step.contains("run_multi_sql(\"ALTERTABLE" + table
                                            + "ADDCOLUMNchat_soundTEXTNOTNULLDEFAULT''\");"));
            final String sorm = code("sorm/" + table + ".java");
            final String insert = bare(body(sorm, "public long insert()"));
            final Matcher bind = Pattern.compile("insert_pstmt\\.setString\\((\\d+),this\\.chat_sound\\);").matcher(
                    insert);
            assertTrue(table, bind.find());
            assertTrue(table, insert.contains("+\",chat_sound\"") && insert.contains("+\",?" + bind.group(1) + "\""));
            assertTrue(table, bare(sorm).contains("out.chat_sound=rs.getString(\"chat_sound\");"));
            assertTrue(table, bare(body(sorm, "static " + table + " deep_copy(" + table + " in)"))
                    .contains("out.chat_sound=in.chat_sound;"));
            assertTrue(table, bare(sorm).contains("public" + table + "chat_soundNotEq(Stringchat_sound)"));
        }
    }

    @Test
    public void a_notification_of_the_app_posts_plays_and_vibrates_by_the_chat_s_own_sound()
    {
        final String show = flat(body(flat(code("trifa/HelperMsgNotification.java")),
                                      "static void show_msg_notification(final String nf_title, final String nf_text, "
                                      + "final String nf_key, final long sent_at_ms, @Nullable final String "
                                      + "group_peer_key, @Nullable final PushPreviewSeen.Event event)"));
        final int read = show.indexOf("final String chat_sound = ChatMuteStore.readSound(chat_key);");
        assertTrue(read > 0);
        // Read before the work that goes to the main thread.
        assertTrue(read < show.indexOf("Runnable myRunnable = new Runnable()"));
        assertEquals(4, count(show, "KhandaqSounds.messageArrived(sent_at_ms, reaction, "));
        final Matcher asked = Pattern.compile("KhandaqSounds\\.messageArrived\\(sent_at_ms, reaction, [^)]*, chat_sound\\)")
                                     .matcher(show);
        int withSound = 0;
        while (asked.find())
        {
            withSound++;
        }
        assertEquals(4, withSound);
        assertEquals(3, count(show, "play_message_sound_only(chat_sound);"));
        assertEquals(0, count(show, "play_message_sound_only();"));
        assertTrue(show.contains("chat_key, nf_title, chat_sound));"));
        assertTrue(show.contains("if (ChatSound.VIBRATE.equals(chat_sound) || ("));
        // A conference on screen asks its own sound too.
        assertTrue(code("trifa/MainActivity.java").contains(
                "KhandaqSounds.messageArrived(0L, false, true, false, ChatMuteStore.readSound(m.conference_identifier));"));
    }

    @Test
    public void a_pushed_message_posts_by_the_copy_of_the_chat_s_own_sound()
    {
        final String post = flat(body(code("trifa/PushPreviewReceiver.java"), "private static void post("));
        final int read = post.indexOf("final String chatSound = PushPreviewStore.chatSound(context, chatKey);");
        assertTrue(read >= 0);
        assertTrue(post.indexOf("chatKey, shown.title, chatSound)") > read);
        assertTrue(post.contains("KhandaqSounds.messageArrived(0L, event.reaction, false, true, chatSound)"));
        final String peers = code("trifa/PushPreviewPeers.java");
        assertTrue(peers.contains("orma.selectFromFriendList().chat_soundNotEq(\"\").toList();"));
        assertTrue(peers.contains("orma.selectFromGroupDB().chat_soundNotEq(\"\").toList();"));
        assertTrue(peers.contains("PushPreviewStore.storeChatSounds(context, sounds);"));
    }

    @Test
    public void the_menus_hold_choose_sound_turn_off_sound_and_vibrate_only_and_the_store_keeps_them()
    {
        final String[][] rows = {{"FriendListHolder.java", "CONTACT, f2.tox_public_key_string",
                                  "private static void show_row_menu_now(final View v, ",
                                  ", null, R.id.row_menu_main); } menu.show();"},
                {"GroupListHolder.java", "GROUP, f2.group_identifier",
                 "private static void show_row_menu_now(final View v, ", ", null, R.id.row_menu_main); } menu.show();"},
                {"ConferenceListHolder.java", "CONFERENCE, f2.conference_identifier",
                 "static boolean show_row_menu(final View v, ", ", null); menu.show();"}};
        for (final String[] row : rows)
        {
            assertTrue(row[0], flat(body(code("trifa/" + row[0]), row[2]))
                    .contains("new ChatMuteMenu.Chat(ChatMuteStore.Kind." + row[1]
                              + ", f2.muted_until, f2.chat_sound)" + row[3]));
        }
        final String fill = flat(body(code("trifa/ChatMuteMenu.java"), "static void fill("));
        final int unmute = fill.indexOf("R.string.air_mute_unmute");
        final int choose = fill.indexOf("R.string.air_chat_sound_choose");
        final int off = fill.indexOf("R.string.air_chat_sound_on : R.string.air_chat_sound_off");
        final int vibrate = fill.indexOf("R.string.air_chat_sound_vibrate");
        final int hour = fill.indexOf("FOR_WORDS[i]");
        assertTrue(unmute > 0 && unmute < choose && choose < off && off < vibrate && vibrate < hour);
        final String store = flat(body(code("trifa/ChatMuteStore.java"),
                                       "static void setSound(final Kind kind, final String key, final String chatSound)"));
        assertEquals(3, count(store, "chat_sound(value).execute();"));
        assertTrue(store.indexOf("chatChannelsFollow(key, value);") > store.lastIndexOf(".chat_sound(value)"));
        assertTrue(store.contains("PushPreviewPeers.refreshMutedChats();"));
    }

    @Test
    public void a_deleted_chat_takes_its_own_channels_with_it()
    {
        final String[][] deletes = {
                {"HelperFriend.java", "tox_public_key_stringEq(friend_pubkey). execute();",
                        "ChatMuteStore.chatDeleted(friend_pubkey);"},
                {"HelperGroup.java", "orma.deleteFromGroupDB().group_identifierEq(group_identifier.toLowerCase()).execute();",
                        "ChatMuteStore.chatDeleted(group_identifier);"},
                {"HelperConference.java", "orma.deleteFromConferenceDB().conference_identifierEq(conference_id).execute();",
                        "ChatMuteStore.chatDeleted(conference_id);"}};
        for (final String[] d : deletes)
        {
            final String source = flat(code("trifa/" + d[0]));
            final int delete = source.indexOf(d[1]);
            assertTrue(d[0], delete > 0);
            final int follow = source.indexOf(d[2], delete);
            assertTrue(d[0], follow > delete && follow - delete < 400);
        }
    }

    @Test
    public void the_words_are_there_in_all_four_languages()
    {
        final String[] names = {"air_chat_sound_choose", "air_chat_sound_off", "air_chat_sound_on",
                "air_chat_sound_vibrate", "air_chat_sound_default", "air_chat_sound_none", "air_mute_state_sound_off"};
        final String[][] expected = {
                {"values", "Choose sound", "Turn off sound", "Turn on sound", "Vibrate only", "Default (%1$s)",
                        "No sound", "Sound off"},
                {"values-ru", "Выбрать звук", "Выключить звук", "Включить звук", "Только вибрация",
                        "По умолчанию (%1$s)", "Без звука", "Без звука"},
                {"values-ar", "اختيار الصوت", "إيقاف الصوت", "تشغيل الصوت", "الاهتزاز فقط", "الافتراضي (%1$s)",
                        "بلا صوت", "بلا صوت"},
                {"values-zh-rCN", "选择提示音", "关闭声音", "开启声音", "仅振动", "默认（%1$s）", "无声音", "无声音"},
        };
        for (final String[] language : expected)
        {
            final String strings = read("src/main/res/" + language[0] + "/strings_air.xml");
            for (int i = 0; i < names.length; i++)
            {
                final Matcher found = Pattern.compile("<string name=\"" + names[i] + "\">([^<]*)</string>").matcher(
                        strings);
                assertTrue(language[0] + " " + names[i], found.find());
                assertEquals(language[0] + " " + names[i], language[i + 1], found.group(1));
            }
        }
    }

    // ---- helpers ----

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(read(JAVA + name));
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ");
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces after " + head);
    }

    private static File file(final String name)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.exists())
            {
                return f;
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static String read(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(file(name).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        catch (IOException e)
        {
            throw new AssertionError(name + ": " + e.getMessage());
        }
    }
}
