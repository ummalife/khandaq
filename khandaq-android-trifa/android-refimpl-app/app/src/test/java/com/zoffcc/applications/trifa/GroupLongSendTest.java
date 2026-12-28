package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a send to a group that takes more than 15 minutes asks first,
 * once, with that time (GroupLongSend; task 24, D2); the files over the group's cap are refused by the send and do not
 * count; the personal chat is offered when every file fits one; every way a file goes to a group asks it (the source,
 * comments left out). The time itself is LargeFileRulesTest's, against the vectors; its words,
 * TransferProgressWordsTest's.
 */
public class GroupLongSendTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long MIB = 1024L * 1024L;
    private static final long GROUP_CAP = 2048L * MIB;
    private static final long PERSON_CAP = 2048L * MIB;

    @Test
    public void a_send_asks_by_the_time_it_takes_and_counts_all_that_go()
    {
        // KHANDAQ (task 24, D2): 15 minutes to one member direct are 471,859,200 bytes; a byte more asks.
        final GroupLongSend.Plan one = GroupLongSend.plan(new long[]{471_859_201L}, GROUP_CAP, PERSON_CAP);
        assertTrue(one.asks(1, false));
        assertEquals(901L, one.seconds(1, false));
        assertEquals(471_859_201L, one.bytes);
        assertTrue(one.fitsPerson);
        assertFalse(GroupLongSend.plan(new long[]{471_859_200L}, GROUP_CAP, PERSON_CAP).asks(1, false));
        // Nobody online counts as one member.
        assertTrue(one.asks(0, false));

        // The owner's screenshot: a video of 155.1 MB, under the v1 cap, to 186 members, about 15 h 17 min; to 3 it
        // goes in under 15 minutes without a question, to 4 it asks, and to one over a relay too.
        final GroupLongSend.Plan video = GroupLongSend.plan(new long[]{155_100_000L}, 200L * MIB, PERSON_CAP);
        assertTrue(video.asks(186, false));
        assertEquals(55_025L, video.seconds(186, false));
        assertFalse(video.asks(3, false));
        assertTrue(video.asks(4, false));
        assertTrue(video.asks(1, true));

        // The files of a send count together: three of 60 MB to 3 members ask, one of them alone to 7 does not.
        assertTrue(GroupLongSend.plan(new long[]{60_000_000L, 60_000_000L, 60_000_000L}, 200L * MIB, PERSON_CAP)
                                .asks(3, false));
        assertFalse(GroupLongSend.plan(new long[]{60_000_000L}, 200L * MIB, PERSON_CAP).asks(7, false));

        final GroupLongSend.Plan several = GroupLongSend.plan(new long[]{600_000_000L, 700_000_000L, 0L, -1L},
                                                              GROUP_CAP, PERSON_CAP);
        assertTrue(several.asks(1, false));
        assertEquals(1_300_000_000L, several.bytes);
        assertEquals(700_000_000L, several.largest);
        // A send of nothing never asks.
        assertFalse(GroupLongSend.plan(new long[]{0L, -1L}, GROUP_CAP, PERSON_CAP).asks(1_000, true));
    }

    @Test
    public void a_file_the_group_refuses_neither_asks_nor_counts()
    {
        // With v2 sending off a group takes 200 MiB: a file of 600 MB is refused with the words of MED-14 instead.
        final GroupLongSend.Plan v1 = GroupLongSend.plan(new long[]{600_000_000L, 1_000_000L}, 200L * MIB, PERSON_CAP);
        assertFalse(v1.asks(10, false));
        assertEquals(1_000_000L, v1.bytes);
        final GroupLongSend.Plan over = GroupLongSend.plan(new long[]{GROUP_CAP + 1L, 600_000_000L}, GROUP_CAP,
                                                           PERSON_CAP);
        assertTrue(over.asks(1, false));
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
        assertEquals("About 15 h 17 min to reach everyone.",
                     GroupLongSend.timeLine(55_025L, "About %1$s to reach everyone.",
                                            "More than a day to reach everyone.", "15 h 17 min"));
        assertEquals("About 9 h 6 min.",
                     GroupLongSend.timeLine(32_768L, "About %1$s.", "More than a day.", "9 h 6 min"));
        assertEquals("More than a day.", GroupLongSend.timeLine(122_880L, "About %1$s.", "More than a day.",
                                                                "more than a day"));
    }

    @Test
    public void the_sheet_offers_send_a_personal_chat_and_cancel() throws Exception
    {
        final String sheet = flat(body(code("GroupLongSend.java"), "static boolean asked("));
        // KHANDAQ (task 24, D2): the members and the relay are read before the send is weighed, and it is weighed by
        // the time it takes to them.
        assertTrue(sheet.contains("if (plan.bytes <= 0L) { return false; }"));
        assertTrue(sheet.contains("final long[] peers = HelperGroup.pickChunkedFileUnicastPeerIds(groupNum);"));
        assertTrue(sheet.contains("relayed = (peers.length > 0) && NgcGroupFileTransfer.overRelay(groupNum, peers);"));
        assertTrue(sheet.contains("if (!plan.asks(members, relayed)) { return false; }"));
        assertTrue(sheet.indexOf("pickChunkedFileUnicastPeerIds(") < sheet.indexOf("plan.asks(members, relayed)"));
        assertTrue(sheet.contains("final long seconds = plan.seconds(members, relayed);"));
        // A group of the debug world (AirLiveOverride, never set in a release) by its members online, you aside.
        assertTrue(sheet.contains("final AirLiveOverride.Source standIn = AirLiveOverride.group(groupId);"));
        assertTrue(sheet.contains("members = (int) Math.max(0L, standIn.groupCounts(groupId)[0] - 1L);"));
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
        // KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): the question of a file asks in one place, for a document
        // picked with File (ask) and for an SVG pasted into the field (askThen).
        final String question = code("AirFileSendQuestion.java");
        assertTrue(flat(body(question, "static void ask(final Activity activity, final Uri uri,"
                                       + " @Nullable final String groupId,"))
                           .contains("asked(activity, uri, groupId, send, null);"));
        assertTrue(flat(body(question, "static void askThen(final Activity activity, final Uri uri,"
                                       + " @Nullable final String groupId,"))
                           .contains("if (!asked(activity, uri, groupId, () -> {"));
        assertTrue(flat(body(question, "private static boolean asked(final Activity activity, final Uri uri,"
                                       + " @Nullable final String groupId,"))
                           .contains("if (group && GroupLongSend.asked(activity, groupId,"));
        final String preview = flat(body(code("MediaSendPreviewHelper.java"),
                                         "static void handlePreviewResult(final Activity activity, final Intent data,"
                                         + " final String target, final long friendnum, final String groupId, final"
                                         + " boolean activityPeer, @Nullable"));
        assertTrue(preview.contains("GroupLongSend.sendOrAsk(activity, groupId, uris, new GroupLongSend.Sends()"));
        assertTrue(preview.contains("sendConfirmedMedia(activity, uris, caption, TARGET_FRIEND, friendNumber, null,"
                                    + " false, grouped, null);"));
        final String share = flat(code("ShareActivity.java"));
        assertEquals(2, count(share, "GroupLongSend.sendOrAsk(this, id, "));
        assertTrue(share.contains("this::finishUnlessNewerShare);"));
        // The group sends that do not come from a person's choice in a chat or a share stay as they were.
        // KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): the third is the Send of an SVG pasted into the field,
        // asked about as a document picked with File is (askThen, as above).
        assertEquals(3, count(group, "add_attachment_ngc(this, data, data, group_id, true);"));
        assertTrue(flat(body(code("GroupMessageListActivity.java"), "private void askPastedFile(final Uri file,"))
                           .contains("AirFileSendQuestion.askThen(this, file, group_id, () -> {"));
    }

    @Test
    public void a_large_group_file_has_no_note_after_it_the_question_says_the_time_before() throws Exception
    {
        // KHANDAQ (task 24, D2): the line under the field said "A file of 60 MB can take a long time to reach the
        // members." after any group file over 50 MiB, a size whatever the members; the question says the time first.
        assertFalse(code("GroupMessageListActivity.java").contains("air_group_file_slow_format"));
        for (final File folder : resources())
        {
            final File strings = new File(folder, "strings_air.xml");
            if (strings.isFile())
            {
                assertFalse(folder.getName(), new String(Files.readAllBytes(strings.toPath()), StandardCharsets.UTF_8)
                        .contains("air_group_file_slow_format"));
            }
        }
        assertTrue(flat(code("GroupMessageListActivity.java")).contains("GroupLongSend.sendOrAsk(this, group_id, "));
    }

    /** The res/values* folders of the app. */
    private static File[] resources()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File res = new File(root + "src/main/res");
            if (res.isDirectory())
            {
                final File[] folders = res.listFiles((dir, name) -> name.startsWith("values"));
                assertTrue(folders != null && folders.length >= 32);
                return folders;
            }
        }
        throw new AssertionError("src/main/res not found from " + new File("").getAbsolutePath());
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
