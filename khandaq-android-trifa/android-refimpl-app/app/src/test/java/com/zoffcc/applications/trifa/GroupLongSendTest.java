package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a send to a group with a file over 500 MB asks first, once, with
 * the time it takes (GroupLongSend); the files over the group's cap are refused by the send and do not count; the
 * personal chat is offered when every file fits one; every way a file goes to a group asks it (the source, comments
 * left out). The time itself is LargeFileRulesTest's, against the vectors; its words, TransferProgressWordsTest's.
 */
public class GroupLongSendTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long MIB = 1024L * 1024L;
    private static final long GROUP_CAP = 2048L * MIB;
    private static final long PERSON_CAP = 2048L * MIB;

    @Test
    public void a_send_asks_for_a_file_over_500_mb_and_counts_all_that_go()
    {
        final GroupLongSend.Plan one = GroupLongSend.plan(new long[]{500_000_001L}, GROUP_CAP, PERSON_CAP);
        assertTrue(one.asks());
        assertEquals(500_000_001L, one.bytes);
        assertTrue(one.fitsPerson);

        assertFalse(GroupLongSend.plan(new long[]{500_000_000L}, GROUP_CAP, PERSON_CAP).asks());
        // Three of 300 MB: long, but no file over 500 MB (section 3).
        assertFalse(GroupLongSend.plan(new long[]{300_000_000L, 300_000_000L, 300_000_000L}, GROUP_CAP, PERSON_CAP)
                                 .asks());

        final GroupLongSend.Plan several = GroupLongSend.plan(new long[]{600_000_000L, 700_000_000L, 0L, -1L},
                                                              GROUP_CAP, PERSON_CAP);
        assertTrue(several.asks());
        assertEquals(1_300_000_000L, several.bytes);
        assertEquals(700_000_000L, several.largest);
    }

    @Test
    public void a_file_the_group_refuses_neither_asks_nor_counts()
    {
        // With v2 sending off a group takes 200 MiB: a file of 600 MB is refused with the words of MED-14 instead.
        final GroupLongSend.Plan v1 = GroupLongSend.plan(new long[]{600_000_000L, 1_000_000L}, 200L * MIB, PERSON_CAP);
        assertFalse(v1.asks());
        assertEquals(1_000_000L, v1.bytes);
        final GroupLongSend.Plan over = GroupLongSend.plan(new long[]{GROUP_CAP + 1L, 600_000_000L}, GROUP_CAP,
                                                           PERSON_CAP);
        assertTrue(over.asks());
        assertEquals(600_000_000L, over.bytes);
    }

    @Test
    public void the_personal_chat_is_offered_only_when_every_file_fits_one()
    {
        assertTrue(GroupLongSend.plan(new long[]{PERSON_CAP, 600_000_000L}, GROUP_CAP, PERSON_CAP).fitsPerson);
        assertFalse(GroupLongSend.plan(new long[]{1_000_000_000L, 600_000_000L}, GROUP_CAP, 800_000_000L).fitsPerson);
    }

    @Test
    public void the_time_is_an_estimate_and_past_a_day_says_so()
    {
        assertEquals("About 9 h 6 min.",
                     GroupLongSend.timeLine(32_768L, "About %1$s.", "More than a day.", "9 h 6 min"));
        assertEquals("More than a day.", GroupLongSend.timeLine(122_880L, "About %1$s.", "More than a day.",
                                                                "more than a day"));
    }

    @Test
    public void the_sheet_offers_send_a_personal_chat_and_cancel() throws Exception
    {
        final String sheet = flat(body(code("GroupLongSend.java"), "static boolean asked("));
        assertTrue(sheet.contains("if (!plan.asks()) { return false; }"));
        assertTrue(sheet.contains("HelperGroup.pickChunkedFileUnicastPeerIds(groupNum);"));
        assertTrue(sheet.contains("NgcGroupFileTransfer.overRelay(groupNum, members);"));
        assertTrue(sheet.contains("LargeFileRules.longSendSeconds(plan.bytes, members.length, relayed);"));
        assertTrue(sheet.contains("if (plan.fitsPerson) { sheet.otherVerb("));
        assertTrue(sheet.contains("if (!plan.fitsPerson) { words.append('\\n').append(activity.getString("
                                  + "R.string.air_file_long_send_personal_limit_format,"));
        assertTrue(sheet.contains("sheet.cancel(sends::done);"));
        assertTrue(sheet.contains("sheet.dialog.setOnDismissListener(d -> sends.done());"));
        final String person = flat(body(code("GroupLongSend.java"), "private static void choosePerson("));
        assertTrue(person.contains("AirForwardPicker::isPerson"));
        assertTrue(person.contains("if (AirBlockList.contains(entries, publicKey)) {"));
        assertTrue(person.indexOf("AirBlockList.contains(") < person.indexOf("sends.toPerson("));
    }

    @Test
    public void every_way_a_file_goes_to_a_group_asks() throws Exception
    {
        final String group = flat(code("GroupMessageListActivity.java"));
        assertEquals(2, count(group, "GroupLongSend.sendOrAsk(this, group_id, "));
        assertTrue(group.contains("AirFileSendQuestion.ask(this, data.getData(), group_id, () -> {"));
        assertTrue(flat(body(code("AirFileSendQuestion.java"), "static void ask(final Activity activity, final Uri uri,"
                                                                + " @Nullable final String groupId,"))
                           .contains("if (group && GroupLongSend.asked(activity, groupId,"));
        final String preview = flat(body(code("MediaSendPreviewHelper.java"),
                                         "static void handlePreviewResult(final Activity activity, final Intent data,"
                                         + " final String target, final long friendnum, final String groupId, final"
                                         + " boolean activityPeer, @Nullable"));
        assertTrue(preview.contains("GroupLongSend.sendOrAsk(activity, groupId, uris, new GroupLongSend.Sends()"));
        assertTrue(preview.contains("sendConfirmedMedia(activity, uris, caption, TARGET_FRIEND, friendNumber, null,"
                                    + " false, grouped);"));
        final String share = flat(code("ShareActivity.java"));
        assertEquals(2, count(share, "GroupLongSend.sendOrAsk(this, id, "));
        assertTrue(share.contains("this::finishUnlessNewerShare);"));
        // The group sends that do not come from a person's choice in a chat or a share stay as they were.
        assertEquals(2, count(group, "add_attachment_ngc(this, data, data, group_id, true);"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ").replace("( ", "(").replace(" )", ")");
    }

    private static String code(final String file) throws Exception
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + JAVA + file);
            if (f.isFile())
            {
                return AntispamOnRequestTest.code(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            }
        }
        throw new AssertionError(file + " not found from " + new File("").getAbsolutePath());
    }

    private static String body(final String text, final String head)
    {
        final String flatText = text.replaceAll("\\s+", " ");
        final int at = flatText.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = flatText.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < flatText.length(); i++)
        {
            if (flatText.charAt(i) == '{')
            {
                depth++;
            }
            else if (flatText.charAt(i) == '}' && --depth == 0)
            {
                return flatText.substring(at, i + 1);
            }
        }
        throw new AssertionError(head + " has no end");
    }
}
