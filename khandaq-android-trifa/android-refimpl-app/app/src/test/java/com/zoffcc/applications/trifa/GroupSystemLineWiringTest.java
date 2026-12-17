package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 30.11.2026): how the members a service line names reach the menu of a member. The holder's tap on a
 * name is the author's tap (GroupMessageListActivity.open_group_peer_info_activity, with the same guard), with the key
 * the line was written with; the lines are written with the keys toxcore gives; a line is copied and forwarded as it
 * is shown. The views are Android's, so the wiring is read from the sources (comments left out), as
 * GroupAuthorTapTest does.
 */
public class GroupSystemLineWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String[] LANGUAGES = {"values", "values-ru", "values-ar", "values-zh-rCN"};
    private static final Pattern FORBIDDEN = Pattern.compile(
            "[\\u2012\\u2013\\u2014\\u2015\\u2026\\u00D7\\u00B7\\u2022\\u2023\\u2043\\u2190-\\u21FF"
            + "\\u2500-\\u259F\\u25A0-\\u25FF\\u2610-\\u2612\\u2713-\\u2718\\u27F0-\\u27FF\\u2B00-\\u2BFF]");

    @Test
    public void a_tap_on_a_name_is_the_tap_on_an_author_with_the_lines_key()
    {
        final String entry = bare(body(code("GroupMessageListHolder_text_incoming_not_read.java"),
                                       "private void bindEntry("));
        // The author's tap and the name's: one function, one guard.
        assertTrue(entry.contains(bare("if (!is_selected) { GroupMessageListActivity.open_group_peer_info_activity("
                                       + "v.getContext(), authorKey, m.group_identifier); }")));
        assertTrue(entry.contains(bare("final AirSystemLine.MemberTap openMember = (from, key) -> { if (!is_selected) {"
                                       + " GroupMessageListActivity.open_group_peer_info_activity(from.getContext(), key,"
                                       + " m.group_identifier); } };")));
        // The key is the one the row was written with; a row stored before is its words. KHANDAQ (MSG-13): a line of
        // the service is never found by a search, and shows no place of its query.
        assertTrue(entry.contains(bare("AirSystemLine.bind(textView, systemLine, selfKeyOf(m.group_identifier),"
                                       + " AirSystemLine.style(context), openMember, null);")));
        // Every other text takes the names' taps and buttons off, and its mentions and links as before.
        assertTrue(entry.contains(bare("} else { AirSystemLine.clear(textView); textView.setCustomRegex(TOXURL_PATTERN);"
                                       + " if (!locationBound) { GroupMessageBubbleTextHelper.bind(textView, parsedGroup,"
                                       + " m.group_identifier, context, group_search_messages_text); } }")));
        // Our own key, as the mentions find it.
        final String holder = bare(code("GroupMessageListHolder_text_incoming_not_read.java"));
        assertTrue(holder.contains(bare("final String selfKey = selfKeyOf(m.group_identifier);")));
    }

    @Test
    public void a_service_line_is_never_read_as_a_message()
    {
        // Audit A-1 (NAMES.md 6): no mention, quote, link or place is looked for in a service line.
        final String entry = bare(body(code("GroupMessageListHolder_text_incoming_not_read.java"),
                                       "private void bindEntry("));
        assertTrue(entry.contains(bare("final GroupSystemLine.Rendered systemLine = is_system_message ?"
                                       + " GroupMessageLayoutHelper.systemLineForDisplay(context, m) : null;")));
        assertTrue(entry.contains(bare("final String displayText = systemLine != null ? systemLine.text :"
                                       + " GroupMessageLayoutHelper.displayTextForMessage(context, m);")));
        assertTrue(entry.contains(bare("final GroupMentionHelper.ParsedGroupText parsedGroup = systemLine != null ?"
                                       + " wordsOnly(displayText) : GroupMentionHelper.parse(displayText);")));
        assertTrue(entry.contains(bare("final boolean locationBound = systemLine == null &&"
                                       + " HelperLocationMessage.bind(itemView, textView, parsedGroup.bodyText, true);")));
        // The line's own branch: the map a recycled row had goes, and only the line's words are put in the text.
        final String line = between(entry, bare("if (systemLine != null) {"), bare("} else { AirSystemLine.clear(textView);"));
        assertTrue(line.startsWith(bare("HelperLocationMessage.hide(itemView);")));
        for (final String parser : new String[]{"GroupMentionHelper", "HelperLocationMessage.bind", "MessageReplyHelper",
                                                "GroupMessageBubbleTextHelper", "setCustomRegex", "setAutoLinkText",
                                                "Linkify", "MovementMethod", "Html."})
        {
            assertFalse(parser, line.contains(parser));
        }
        // Words only: nothing else a message carries.
        final String words = bare(body(code("GroupMessageListHolder_text_incoming_not_read.java"),
                                       "private static GroupMentionHelper.ParsedGroupText wordsOnly("));
        assertEquals(bare("final GroupMentionHelper.ParsedGroupText words = new GroupMentionHelper.ParsedGroupText();"
                          + " words.bodyText = text == null ? \"\" : text; return words;"), words);
        final String hide = bare(body(code("HelperLocationMessage.java"), "public static void hide("));
        assertEquals(bare("hideMap(itemView, findBubbleContainer(itemView));"), hide);

        // The text of the line: no link, no movement method but none, no parser, no markup.
        final String system = code("AirSystemLine.java");
        for (final String forbidden : new String[]{"LinkMovementMethod", "ClickableSpan", "Linkify", "setAutoLink",
                                                   "setCustomRegex", "Html.", "GroupMentionHelper", "URLSpan"})
        {
            assertFalse(forbidden, system.contains(forbidden));
        }
        assertTrue(bare(body(system, "static void bind(")).contains(bare("text.setMovementMethod(null);")));
        // A row stored before: in display-safe words, through no parser.
        final String display = bare(body(code("GroupMessageLayoutHelper.java"),
                                         "static GroupSystemLine.Rendered systemLineForDisplay("));
        assertTrue(display.contains(bare("GroupSystemLine.Rendered.plain( GroupSystemLine.displaySafe("
                                         + "HelperGroup.formatSystemMessageForDisplay(context, message.text)));")));
        assertFalse(display.contains("GroupMentionHelper"));
        // TalkBack still reaches the names' buttons on a text without links.
        assertTrue(bare(body(code("AirTranscript.java"), "private static void bindGroupState(")).contains(
                bare("|| AirSystemLine.buttonsOf(views.text) != null;")));
    }

    @Test
    public void the_lines_are_written_with_the_members_keys()
    {
        final String helper = bare(code("HelperGroup.java"));
        assertTrue(helper.contains(bare("return group_member_line(GroupSystemLine.Kind.JOINED,"
                                        + " resolveGroupPeerKey(group_number, peer_id),"
                                        + " resolveGroupPeerLabel(group_number, peer_id), 0);")));
        assertTrue(helper.contains(bare("return group_member_line(GroupSystemLine.Kind.RENAMED,"
                                        + " resolveGroupPeerKey(group_number, peer_id),"
                                        + " resolveGroupPeerLabel(group_number, peer_id), 0);")));
        // A member who left is named only by the key toxcore gave with the exit, never by a peer number gone stale.
        assertTrue(helper.contains(bare("return group_member_line(GroupSystemLine.Kind.LEFT,"
                                        + " GroupSystemLine.memberKey(exit_peer_pubkey), label, exit_type);")));
        final String left = bare(body(code("HelperGroup.java"), "private static String formatGroupPeerLeftMessage("));
        assertFalse(left.contains("resolveGroupPeerKey"));
        // A member's new role.
        assertTrue(helper.contains(bare("final GroupSystemLine.Kind kind = GroupSystemLine.Kind.ofWords(words);")));
        assertTrue(helper.contains(bare(": group_member_line(kind, resolveGroupPeerKey(group_number, peer_id), label, 0);")));
        assertTrue(helper.contains(bare("return GroupSystemLine.memberKey(tox_group_peer_get_public_key__wrapper(group_number,"
                                        + " peer_id));")));
        // The way out in the app's words, as the line had it.
        assertTrue(helper.contains(bare("return humanizeExitReason(context, ToxVars.Tox_Group_Exit_Type.value_str(exit_type));")));
    }

    @Test
    public void a_service_line_is_one_this_device_wrote()
    {
        // What GroupSystemLine.isLocalSystemRow reads (K-01): a service line is written so, and a member's text never.
        final String helper = code("HelperGroup.java");
        final String write = bare(body(helper, "static void add_system_message_to_group_chat(final String group_identifier,"
                                               + " final String system_message,\n"));
        for (final String field : new String[]{"m.tox_group_peer_pubkey = TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;",
                                               "m.direction = 0;", "m.private_message = 0;",
                                               "m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;",
                                               "m.message_id_tox = \"\";", "m.was_synced = false;",
                                               "m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;"})
        {
            assertTrue(field, write.contains(bare(field)));
        }
        // A member's text to the group always has toxcore's message id, whatever key toxcore gave for them.
        final String receive = bare(body(helper, "static void android_tox_callback_group_message_cb_method_wrapper("));
        assertTrue(receive.contains(bare("if (!is_private_message) { message_id_ = fourbytes_of_long_to_hex(message_id);")));
        assertTrue(receive.contains(bare("m.message_id_tox = message_id_;")));
        assertTrue(receive.contains(bare("if (is_private_message) { m.private_message = 1; }")));
    }

    @Test
    public void a_line_is_shown_copied_and_forwarded_in_its_words()
    {
        final String display = bare(body(code("GroupMessageLayoutHelper.java"), "static String displayTextForMessage("));
        assertTrue(display.contains(bare("return systemLineForDisplay(context, message).text;")));
        final String line = bare(body(code("GroupMessageLayoutHelper.java"),
                                      "static GroupSystemLine.Rendered systemLineForDisplay("));
        assertTrue(line.contains(bare("GroupSystemLine.renderRow(context == null ? null : GroupSystemLine.words(context),"
                                      + " message);")));
        // Connection noise stays hidden.
        assertTrue(line.contains(bare("if (HelperGroup.isReconnectNoiseSystemMessage(message.text)) {"
                                      + " return GroupSystemLine.Rendered.plain(\"\"); }")));

        // Copied, forwarded, quoted and previewed in its words, through no parser of a message (NAMES.md 6.1).
        final String plain = bare(body(code("GroupMessageLayoutHelper.java"), "static String plainTextForMessage("));
        assertTrue(plain.contains(bare("if (message != null && TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals("
                                       + "message.tox_group_peer_pubkey)) { return systemLineForDisplay(context,"
                                       + " message).text; }")));
        assertTrue(plain.endsWith(bare("return GroupMentionHelper.cleanForClipboard("
                                       + "displayTextForMessage(context, message));")));
        final String copy = bare(body(code("HelperConference.java"), "static void copy_selected_group_messages("));
        assertEquals(2, count(copy, bare("GroupMessageLayoutHelper.plainTextForMessage(c,")));
        assertFalse(copy.contains("cleanForClipboard"));
        assertFalse(copy.contains(".get(0).text"));
        final String forward = bare(body(code("FavoritesChatHelper.java"), "private static void forwardFromIds("));
        assertTrue(forward.contains(bare("final ForwardRow row = groupRow(context, groupMessage);")));
        final String row = bare(body(code("FavoritesChatHelper.java"), "private static ForwardRow groupRow("));
        assertTrue(row.contains(bare("GroupMessageLayoutHelper.plainTextForMessage(context, m)")));
        assertFalse(forward.contains("cleanForClipboard") || row.contains("cleanForClipboard"));
        final String quote = bare(body(code("ChatReplyPreviewController.java"),
                                       "private static String previewTextForGroupMessage("));
        assertTrue(quote.contains(bare("final String body = GroupMessageLayoutHelper.plainTextForMessage(context,"
                                       + " message);")));
        assertFalse(quote.contains("GroupMentionHelper.parse"));
        final String preview = bare(body(code("ChatListUiHelper.java"), "private static Preview group_message_preview("
                                         + "final Context context, final GroupMessage message)"));
        // A media album says "Album: 5 photos" first (owner task 4); a service line is never one.
        assertTrue(preview.contains(bare("final String album = serviceLine ? null : MediaAlbumUi.listPreview(context,"
                                         + " message);")));
        assertTrue(preview.contains(bare("final Preview body = (album != null) ? new Preview(\"\", truncate_preview(album),"
                                         + " AirModel.PreviewMedia.NONE) : serviceLine && !displayText.isEmpty() ?"
                                         + " new Preview(\"\", truncate_preview(displayText), AirModel.PreviewMedia.NONE)"
                                         + " : message_preview(context, displayText, message.filename_fullpath);")));
    }

    @Test
    public void the_lines_templates_are_the_apps()
    {
        assertEquals(R.string.group_sys_peer_joined, GroupSystemLine.Kind.JOINED.words);
        assertEquals(R.string.group_sys_peer_left, GroupSystemLine.Kind.LEFT.words);
        assertEquals(R.string.group_sys_peer_renamed, GroupSystemLine.Kind.RENAMED.words);
        assertEquals(R.string.group_sys_peer_now_moderator, GroupSystemLine.Kind.NOW_MODERATOR.words);
        assertEquals(R.string.group_sys_peer_now_member, GroupSystemLine.Kind.NOW_MEMBER.words);
        assertEquals(R.string.group_sys_peer_now_observer, GroupSystemLine.Kind.NOW_OBSERVER.words);
        assertEquals(GroupSystemLine.Kind.NOW_MODERATOR, GroupSystemLine.Kind.ofWords(R.string.group_sys_peer_now_moderator));
        assertEquals(null, GroupSystemLine.Kind.ofWords(R.string.group_sys_peer_number));
    }

    @Test
    public void the_button_of_a_name_is_said_in_every_shipped_language()
    {
        for (final String folder : LANGUAGES)
        {
            final String label = stringOf(folder, "group_sys_open_member_menu");
            assertEquals(folder, 1, count(label, "%1$s"));
            assertEquals(folder, 1, count(label, "%"));
            assertFalse(folder, label.contains("<"));
            assertFalse(folder + " has a forbidden glyph", FORBIDDEN.matcher(label).find());
        }
        assertEquals("Open menu for %1$s", stringOf("values", "group_sys_open_member_menu"));
        assertEquals("\u041E\u0442\u043A\u0440\u044B\u0442\u044C \u043C\u0435\u043D\u044E: %1$s",
                     stringOf("values-ru", "group_sys_open_member_menu"));
    }

    // ---- sources ----

    private static String between(final String text, final String from, final String to)
    {
        final int start = text.indexOf(from);
        assertTrue(from, start >= 0);
        final int end = text.indexOf(to, start + from.length());
        assertTrue(to, end >= 0);
        return text.substring(start + from.length(), end);
    }

    private static int count(final String text, final String part)
    {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            found++;
        }
        return found;
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(read(JAVA + name));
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
        throw new AssertionError(head + " has no end");
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    private static String stringOf(final String folder, final String name)
    {
        final String strings = read("src/main/res/" + folder + "/strings.xml");
        final String open = "<string name=\"" + name + "\">";
        final int start = strings.indexOf(open);
        assertTrue(folder + " " + name, start >= 0);
        return strings.substring(start + open.length(), strings.indexOf("</string>", start));
    }

    private static String read(final String name)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
