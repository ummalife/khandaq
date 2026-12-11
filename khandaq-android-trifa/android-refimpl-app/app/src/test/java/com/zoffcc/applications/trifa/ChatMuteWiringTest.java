package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (sounds v2, 30.11): where muted_until is kept, read and set (docs/SOUNDS.md, rule 11). These paths need
 * toxcore, a database or a screen, so they are pinned in the source as the other wiring tests do: the column on the
 * three tables and its schema step, every decision reading it with the clock, every change going through
 * ChatMuteStore, the menus and the dossiers, and the words in four languages.
 */
public class ChatMuteWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/";

    @Test
    public void the_three_tables_have_the_column_from_schema_step_10249_with_the_old_switch_turned_into_forever()
    {
        final String main = code("trifa/MainActivity.java");
        final Matcher version = Pattern.compile("ORMA_CURRENT_DB_SCHEMA_VERSION\\s*=\\s*(\\d+)\\s*;").matcher(main);
        assertTrue(version.find());
        assertTrue(Integer.parseInt(version.group(1)) >= 10249);
        final String step = bare(body(body(main, "upgrade_db_schema_do("), "if (new_version == 10249)"));
        for (final String table : new String[]{"FriendList", "GroupDB", "ConferenceDB"})
        {
            assertTrue(table, step.contains("run_multi_sql(\"ALTERTABLE" + table
                                            + "ADDCOLUMNmuted_untilINTEGERNOTNULLDEFAULT0\");"));
            final int add = step.indexOf("ALTERTABLE" + table);
            final int convert = step.indexOf("run_multi_sql(\"UPDATE" + table
                                             + "SETmuted_until=2147483647WHEREnotification_silentIN(1,'true')\");");
            assertTrue(table, convert > add);

            final String sorm = code("sorm/" + table + ".java");
            final String insert = bare(body(sorm, "public long insert()"));
            final Matcher bind = Pattern.compile("insert_pstmt\\.setLong\\((\\d+),this\\.muted_until\\);").matcher(insert);
            assertTrue(table, bind.find());
            assertTrue(table, insert.contains("+\",muted_until\"") && insert.contains("+\",?" + bind.group(1) + "\""));
            final String all = bare(sorm);
            assertTrue(table, all.contains("out.muted_until=rs.getLong(\"muted_until\");"));
            assertTrue(table, bare(body(sorm, "static " + table + " deep_copy(" + table + " in)"))
                    .contains("out.muted_until=in.muted_until;"));
            assertTrue(table, all.contains("public" + table + "muted_until(longmuted_until)"));
            assertTrue(table, all.contains("public" + table + "muted_untilNotEq(longmuted_until)"));
        }
        assertEquals(2147483647L, ChatMute.FOREVER);
    }

    @Test
    public void every_decision_reads_muted_until_with_the_clock_of_the_moment()
    {
        final String[][] reads = {
                {"MainActivity.java", "ChatMute.isMutedNow(f2.muted_until)", "2"},
                {"MainActivity.java", "ChatMute.isMutedNow(conf_temp.muted_until)", "1"},
                {"HelperGeneric.java", "ChatMute.isMutedNow(f.muted_until)", "3"},
                {"HelperGeneric.java", "ChatMute.isMutedNow(conf_temp.muted_until)", "1"},
                {"HelperGroup.java", "ChatMute.isMutedNow(group_temp.muted_until)", "5"},
                {"HelperGroup.java", "ChatMute.isMutedNow(groupDb.muted_until)", "1"},
                {"HelperMessageReaction.java", "ChatMute.isMutedNow(f.muted_until)", "1"},
                {"HelperMessageReaction.java", "ChatMute.isMutedNow(group_temp.muted_until)", "1"},
                {"HelperMsgNotification.java", "ChatMute.isMutedNow(inviter.muted_until)", "1"},
        };
        for (final String[] read : reads)
        {
            assertEquals(read[0] + " " + read[1], Integer.parseInt(read[2]), count(code("trifa/" + read[0]), read[1]));
        }
        // The mention still asks Community, now with the mute of the moment.
        assertTrue(code("trifa/HelperGroup.java").contains(
                "KhandaqCommunity.mentionBreaksMute(group_id, ChatMute.isMutedNow(group_temp.muted_until))"));
        // No decision is left on the old switch of a chat's row.
        final Pattern old = Pattern.compile("\\b(f|f2|fl|conf_temp|group_temp|groupDb|inviter|friend)\\.notification_silent\\b");
        final TreeSet<String> left = new TreeSet<>();
        for (final File source : sources())
        {
            final Matcher m = old.matcher(code("trifa/" + source.getName()));
            while (m.find())
            {
                left.add(source.getName() + ": " + m.group());
            }
        }
        assertEquals(new TreeSet<String>(), left);
    }

    @Test
    public void every_change_of_a_mute_goes_through_the_store_which_writes_both_fields()
    {
        final TreeSet<String> writers = new TreeSet<>();
        for (final File source : sources())
        {
            if (Pattern.compile("\\.\\s*notification_silent\\(").matcher(code("trifa/" + source.getName())).find())
            {
                writers.add(source.getName());
            }
        }
        // HelperGroup's is a member's mute inside a group, which stays a switch.
        assertEquals(new TreeSet<>(Arrays.asList("ChatMuteStore.java", "CommunityAutoJoin.java", "HelperGroup.java")),
                     writers);
        assertTrue(body(code("trifa/HelperGroup.java"), "static void group_notification_silent_peer_set(")
                           .contains("updateGroupPeerDB()"));
        final String set = bare(body(code("trifa/ChatMuteStore.java"),
                                     "static void set(final Kind kind, final String key, final long mutedUntil)"));
        assertEquals(3, count(set, ".muted_until(until).notification_silent(forever).execute();"));
        assertTrue(set.contains("finalbooleanforever=ChatMute.isForever(until);"));
        assertTrue(set.endsWith("changed(kind);"));
        final String changed = body(code("trifa/ChatMuteStore.java"), "static void changed(final Kind kind)");
        assertTrue(changed.contains("PushPreviewPeers.refreshMutedChats();"));
        assertTrue(changed.contains("AirRepository.requestRefresh();"));
        // The copy the push handler reads keeps each chat's time; the wake sets leave out a chat muted for good only.
        final String peers = code("trifa/PushPreviewPeers.java");
        assertTrue(peers.contains("orma.selectFromFriendList().muted_untilNotEq(0L).toList();"));
        assertTrue(peers.contains("orma.selectFromGroupDB().muted_untilNotEq(0L).toList();"));
        assertTrue(peers.contains("PushPreviewStore.storeMutedUntil(context, muted);"));
        assertTrue(peers.contains("orma.selectFromGroupDB().notification_silentEq(true).toList();"));
        assertTrue(code("trifa/PushPreviewReceiver.java").contains(
                "if (PushPreviewStore.isMuted(context, chatKey))"));
    }

    @Test
    public void the_chat_menus_hold_mute_notifications_as_a_block_of_their_own()
    {
        // KHANDAQ (X-1, 12.12.2026): a person's and a group's rows build their menu once the facts are read
        // (show_row_menu_now), Mute notifications in the group of the items around it, only where the row has it.
        final String[][] rows = {{"FriendListHolder.java", "CONTACT, f2.tox_public_key_string",
                                  "private static void show_row_menu_now(final View v, ",
                                  ", null, R.id.row_menu_main); } menu.show();"},
                {"GroupListHolder.java", "GROUP, f2.group_identifier",
                 "private static void show_row_menu_now(final View v, ", ", null, R.id.row_menu_main); } menu.show();"},
                {"ConferenceListHolder.java", "CONFERENCE, f2.conference_identifier",
                 "static boolean show_row_menu(final View v, ", ", null); menu.show();"}};
        for (final String[] row : rows)
        {
            final String menu = flat(body(code("trifa/" + row[0]), row[2]));
            final String line = "ChatMuteMenu.add(v.getContext(), menu.getMenu(), new ChatMuteMenu.Chat("
                                + "ChatMuteStore.Kind." + row[1] + ", f2.muted_until, f2.chat_sound)" + row[3];
            assertTrue(row[0], menu.contains(line));
            assertEquals(row[0], 1, count(menu, "ChatMuteMenu.add("));
        }
        assertTrue(flat(body(code("trifa/MessageListActivity.java"), "public boolean onPrepareOptionsMenu(Menu menu)"))
                           .contains("ChatMuteMenu.refresh(this, menu, ChatMuteStore.Kind.CONTACT, get_friend_pubkey());"));
        assertTrue(flat(body(code("trifa/GroupMessageListActivity.java"),
                             "public boolean onPrepareOptionsMenu(android.view.Menu menu)"))
                           .contains("ChatMuteMenu.refresh(this, menu, ChatMuteStore.Kind.GROUP, group_id);"));
        // Built again each time it opens: the old items go first.
        final String refresh = flat(body(code("trifa/ChatMuteMenu.java"), "static void refresh("));
        assertTrue(refresh.indexOf("menu.removeGroup(GROUP);") < refresh.indexOf("ChatMuteStore.read(kind, key)"));
    }

    @Test
    public void the_dossiers_show_the_row_notifications_and_look_again_when_the_time_comes()
    {
        final String dossier = code("trifa/AirDossier.java");
        assertTrue(dossier.contains("void onDossierNotifications(View anchor);"));
        assertFalse(dossier.contains("onDossierMute"));
        assertTrue(flat(dossier).contains("muteRow.setOnClickListener(v -> listener.onDossierNotifications(muteRow));"));
        final String show = flat(body(dossier, "private void showMute()"));
        assertTrue(show.contains("ChatMuteMenu.stateText(mute.getContext(), shownMutedUntil, shownChatSound, now)"));
        assertTrue(show.contains("mute.postDelayed(muteTick, (next - now) * 1000L + 500L);"));
        assertTrue(show.startsWith(" mute.removeCallbacks(muteTick);"));
        assertTrue(flat(code("trifa/AirChatPanel.java")).contains(
                "ChatMuteMenu.show(activity, anchor, new ChatMuteMenu.Chat(ChatMuteStore.Kind.CONTACT, publicKey,"));

        final String group = code("trifa/AirGroupDossierActivity.java");
        final String groupShow = flat(body(group, "private void showMute()"));
        assertTrue(groupShow.contains(
                "muteRow.setValue(ChatMuteMenu.stateText(this, shownMutedUntil, shownChatSound, now));"));
        assertTrue(groupShow.contains("showMuteNote(ChatMute.isMuted(shownMutedUntil, now));"));
        assertTrue(groupShow.contains("muteRow.postDelayed(muteTick, (next - now) * 1000L + 500L);"));
        assertFalse(group.contains("setMuted("));
        final String layout = read("src/main/res/layout/air_dossier.xml");
        assertFalse(layout.contains("SwitchCompat\n                    android:id=\"@+id/air_dossier_mute\""));
        assertTrue(flat(layout).contains("android:id=\"@+id/air_dossier_mute_label\" android:layout_width=\"0dp\" "
                                         + "android:layout_height=\"wrap_content\" android:layout_weight=\"1\" "
                                         + "android:importantForAccessibility=\"no\" "
                                         + "android:text=\"@string/air_dossier_notifications_title\""));
    }

    @Test
    public void the_words_are_there_in_all_four_languages()
    {
        final String[] names = {"air_mute_menu", "air_mute_unmute", "air_mute_for_1h", "air_mute_for_8h",
                "air_mute_for_12h", "air_mute_for_1d", "air_mute_for_3d", "air_mute_until_date", "air_mute_forever",
                "air_mute_picker_title", "air_mute_picker_button", "air_mute_picker_error", "air_mute_state_on",
                "air_mute_state_until", "air_mute_state_muted"};
        final String[][] expected = {
                {"values", "Mute notifications", "Unmute", "For 1 hour", "For 8 hours", "For 12 hours", "For 1 day",
                        "For 3 days", "Until a date and time", "Forever", "Mute until", "Mute",
                        "Pick a time later than now", "On", "Muted until %1$s", "Muted"},
                {"values-ru", "Выключить уведомления", "Включить уведомления", "На 1 час", "На 8 часов", "На 12 часов",
                        "На 1 день", "На 3 дня", "До даты и времени", "Навсегда", "Выключить до", "Выключить",
                        "Выберите время позже текущего", "Включены", "Выключены до %1$s", "Выключены"},
                {"values-ar", "كتم الإشعارات", "إلغاء كتم الإشعارات", "لمدة ساعة واحدة", "لمدة 8 ساعات", "لمدة 12 ساعة",
                        "لمدة يوم واحد", "لمدة 3 أيام", "حتى تاريخ ووقت محددين", "إلى الأبد", "كتم حتى", "كتم",
                        "اختر وقتًا بعد الآن", "مفعّلة", "مكتومة حتى %1$s", "مكتومة"},
                {"values-zh-rCN", "关闭通知", "开启通知", "1 小时", "8 小时", "12 小时", "1 天", "3 天", "至指定日期和时间",
                        "永久", "静音至", "静音", "请选择晚于现在的时间", "已开启", "已静音至 %1$s", "已静音"},
        };
        for (final String[] language : expected)
        {
            final String strings = read("src/main/res/" + language[0] + "/strings_air.xml");
            for (int i = 0; i < names.length; i++)
            {
                assertEquals(language[0] + " " + names[i], language[i + 1], string(strings, names[i], language[0]));
            }
        }
    }

    // ---- helpers ----

    private static File[] sources()
    {
        final File[] all = file(JAVA + "trifa").listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(all != null && all.length > 100);
        return all;
    }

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

    private static String string(final String strings, final String name, final String language)
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>").matcher(strings);
        assertTrue(language + " has no " + name, found.find());
        return found.group(1);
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
