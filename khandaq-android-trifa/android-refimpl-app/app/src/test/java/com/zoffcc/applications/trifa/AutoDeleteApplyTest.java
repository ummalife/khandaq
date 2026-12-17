package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10 rule 3): Apply to chats. The picker of forwards lists the chats with
 * a person and the groups but Khandaq Community, never Saved Messages or a conference; Apply makes the default the
 * timer of each chat with a person chosen (a change of ours, not marked default, sent to the person) and our own timer
 * in each group chosen. Settings > Privacy has the row under the default, and the picker takes no comment then.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AutoDeleteApplyTest
{
    private static final String THEM = "5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A";
    private static final String GROUP = "7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a";
    private static final String COMMUNITY = KhandaqCommunity.CHAT_ID.toLowerCase(Locale.ROOT);

    private AutoDeleteGroupTest.Book book;
    private final List<byte[]> toPerson = new ArrayList<>();
    private final List<String> lines = new ArrayList<>();

    @Before
    public void setUp()
    {
        book = new AutoDeleteGroupTest.Book();
        AutoDeleteFriend.useStoreForTest(book);
        AutoDeleteFriend.useSenderForTest((pubkey, packet) -> {
            assertEquals(THEM, pubkey);
            toPerson.add(packet);
            return true;
        });
        AutoDeleteGroup.useForTest(new AutoDeleteGroupTest.Rows(), null, (groupId, key, period) -> lines.add(key),
                                   m -> {
                                   });
    }

    @After
    public void tearDown()
    {
        AutoDeleteGroup.useForTest(null, null, null, null);
        AutoDeleteFriend.useSenderForTest(null);
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());
    }

    private static AirModel.Entry row(final String id, final AirModel.EntryKind kind)
    {
        return new AirModel.Entry(id, kind, "x", AirModel.Reach.LOCAL, "", AirModel.PreviewStyle.MESSAGE, null, "", 0L,
                                  0, 0, false, null, 0, false);
    }

    @Test
    public void the_picker_lists_people_and_groups_but_khandaq_community()
    {
        assertTrue(AutoDeleteWords.takesTimer(row("f:" + THEM, AirModel.EntryKind.DIRECT)));
        assertTrue(AutoDeleteWords.takesTimer(row("g:" + GROUP, AirModel.EntryKind.GROUP)));
        assertFalse(AutoDeleteWords.takesTimer(row("g:" + COMMUNITY, AirModel.EntryKind.GROUP)));
        assertFalse(AutoDeleteWords.takesTimer(row(AirRepository.SAVED_ID, AirModel.EntryKind.SAVED)));
        assertFalse(AutoDeleteWords.takesTimer(row("c:" + GROUP, AirModel.EntryKind.GROUP)));
    }

    @Test
    public void apply_makes_the_default_the_timer_of_each_chat_chosen()
    {
        AutoDeleteWords.apply(Arrays.asList("f:" + THEM, "g:" + GROUP, AirRepository.SAVED_ID,
                                            "g:" + COMMUNITY), AutoDelete.WEEK);
        final AutoDelete.Timer held = AutoDeleteFriend.held(THEM).timer;
        assertEquals(AutoDelete.WEEK, held.period);
        assertEquals(AutoDelete.Timer.ME, held.changer);
        assertFalse("a change made in its row, not by the default", held.byDefault);
        assertEquals("sent to the person", 1, toPerson.size());
        assertEquals(AutoDelete.WEEK, AutoDeleteGroup.ownPeriod(GROUP));
        assertEquals(0L, AutoDeleteGroup.ownPeriod(COMMUNITY));
        assertEquals(Arrays.asList(AutoDelete.OWN_SET), lines);
    }

    @Test
    public void settings_has_the_row_under_the_default_and_the_picker_takes_no_comment_then() throws Exception
    {
        final String settings = read("SettingsTabFragment.java");
        assertTrue(settings.contains("AirScreenKit.plateOf(context, readReceipts, typing));"));
        assertTrue(settings.contains("AirScreenKit.plateOf(context, autoDelete, applyToChats)"));
        assertTrue(settings.contains("applyToChats.setOnClickListener(v -> AutoDeleteWords.applyToChats(context));"));
        final String picker = read("AirForwardPicker.java");
        assertTrue(picker.contains("if (verb == null)\n        {\n            bar.addView(comment, commentParams);"));
        assertTrue(picker.contains("pick(context, title, privateOf, null, null, null, then, left);"));
    }

    private static String read(final String name) throws Exception
    {
        for (final String root : new String[]{"src/main/java/", "app/src/main/java/"})
        {
            final File f = new File(root + "com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name);
    }
}
