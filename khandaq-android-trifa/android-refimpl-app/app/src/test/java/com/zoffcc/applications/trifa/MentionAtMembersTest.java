package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.text.Editable;
import android.text.TextWatcher;

import com.vanniktech.emoji.EmojiEditText;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (task 48): the members "@" offers in a group were read again at each letter typed after it, on the main
 * thread: toxcore's list of the group, and a query of the database for each member. They are read once for an "@"
 * now and kept while its query is typed, also while no member matches it; a new "@", or the same one after its screen
 * went (dismiss, as onPause calls it), reads them again, and a member who came in between is offered. Through the
 * controller of a group's field (GroupMentionInputController) on a field typed letter by letter, with toxcore the
 * stand-in of GroupJoinExitCostTest, which counts the reads of its list of the group. The controller has its field,
 * group and list as bind gives them, without the list's layout, which the unit tests cannot inflate.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupJoinExitCostTest.Tox.class})
public class MentionAtMembersTest
{
    private static final String AMINA = GroupPresenceCostTest.key(1);
    private static final String BILAL = GroupPresenceCostTest.key(2);
    private static final String YUSUF = GroupPresenceCostTest.key(3);
    private static final String ZAYD = GroupPresenceCostTest.key(4);

    private final boolean startedBefore = TrifaToxService.is_tox_started;
    private final OrmaDatabase ormaBefore = TrifaToxService.orma;
    private GroupMentionInputController mentions;
    private EmojiEditText field;

    @Before
    public void field()
    {
        TrifaToxService.orma = new GroupJoinExitCostTest.Counted();
        TrifaToxService.is_tox_started = true;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x4B);
        GroupJoinExitCostTest.Tox.reset(800L, chatId);
        GroupJoinExitCostTest.Tox.member(1L, AMINA, "Amina");
        GroupJoinExitCostTest.Tox.member(2L, BILAL, "Bilal");
        GroupJoinExitCostTest.Tox.member(3L, YUSUF, "Yusuf");
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(GroupJoinExitCostTest.Tox.group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Mentions";
        TrifaToxService.orma.insertIntoGroupDB(g);

        EmojiManager.install(new GoogleEmojiProvider());
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        field = new EmojiEditText(screen);
        field.setSelection(0);
        mentions = new GroupMentionInputController();
        // The unit tests run without the app's resources (AirOwnNodeHintTest), and bind inflates the list's layout:
        // the controller is given here what bind gives it, the field, its group and the list's adapter, and the
        // field calls its query at each change, as bind's watcher does. With no popup the list is never put on the
        // screen (showPopup); what it offers is read from its adapter.
        give("inputField", field);
        give("groupIdProvider", (GroupMentionInputController.GroupIdProvider) () -> group);
        give("adapter", new GroupMentionInputController.MentionAdapter(member -> { }));
        final Method query;
        try
        {
            query = GroupMentionInputController.class.getDeclaredMethod("updateMentionQuery", Editable.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError(e);
        }
        query.setAccessible(true);
        field.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable s)
            {
                try
                {
                    query.invoke(mentions, s);
                }
                catch (InvocationTargetException e)
                {
                    if (e.getCause() instanceof RuntimeException)
                    {
                        throw (RuntimeException) e.getCause();
                    }
                    throw new AssertionError(e.getCause());
                }
                catch (IllegalAccessException e)
                {
                    throw new AssertionError(e);
                }
            }
        });
        GroupJoinExitCostTest.Tox.COUNTED = Thread.currentThread();
    }

    /** A field of the controller, as bind sets it. */
    private void give(final String name, final Object value)
    {
        try
        {
            final Field declared = GroupMentionInputController.class.getDeclaredField(name);
            declared.setAccessible(true);
            declared.set(mentions, value);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(name, e);
        }
    }

    @After
    public void tearDown()
    {
        GroupJoinExitCostTest.Tox.COUNTED = null;
        GroupJoinExitCostTest.Tox.reset(-1L, new byte[32]);
        TrifaToxService.is_tox_started = startedBefore;
        TrifaToxService.orma = ormaBefore;
    }

    @Test
    public void one_at_reads_the_members_once_while_its_query_is_typed() throws Exception
    {
        type("@");
        assertEquals(Arrays.asList(AMINA, BILAL, YUSUF), offered());
        type("b");
        assertEquals(Collections.singletonList(BILAL), offered());
        type("i");
        assertEquals(Collections.singletonList(BILAL), offered());
        assertEquals(1L, reads());
    }

    @Test
    public void a_query_no_member_matches_keeps_the_members_of_its_at() throws Exception
    {
        type("@");
        type("q");
        type("q");
        takeBack();
        takeBack();
        type("y");
        assertEquals(Collections.singletonList(YUSUF), offered());
        assertEquals(1L, reads());
    }

    @Test
    public void a_new_at_reads_the_members_again_and_offers_who_came_in_between() throws Exception
    {
        type("@");
        type("b");
        assertEquals(Collections.singletonList(BILAL), offered());
        type(" ");
        GroupJoinExitCostTest.Tox.member(4L, ZAYD, "Zayd");
        type("@");
        type("z");
        assertEquals(Collections.singletonList(ZAYD), offered());
        assertEquals(2L, reads());
    }

    @Test
    public void the_at_of_a_screen_that_went_reads_the_members_again() throws Exception
    {
        type("@");
        // The screen goes (onPause), the "@" stays in the field.
        mentions.dismiss();
        GroupJoinExitCostTest.Tox.member(4L, ZAYD, "Zayd");
        type("z");
        assertEquals(Collections.singletonList(ZAYD), offered());
        assertEquals(2L, reads());
    }

    /** Letters typed at the cursor, as the keyboard puts them in: the cursor after them. */
    private void type(final String letters)
    {
        final int at = field.getSelectionStart();
        field.getText().insert(at, letters);
        assertEquals(at + letters.length(), field.getSelectionStart());
    }

    /** The letter before the cursor taken back. */
    private void takeBack()
    {
        final int at = field.getSelectionStart();
        field.getText().delete(at - 1, at);
        assertEquals(at - 1, field.getSelectionStart());
    }

    /** The reads of the group's members: toxcore's list of the group, asked once for each. */
    private static long reads()
    {
        final AtomicLong n = GroupJoinExitCostTest.Tox.BY_NAME.get("tox_group_get_peerlist");
        return n == null ? 0L : n.get();
    }

    /** The keys of the members the list of "@" holds, in its order. */
    private List<String> offered() throws ReflectiveOperationException
    {
        final Field adapter = GroupMentionInputController.class.getDeclaredField("adapter");
        adapter.setAccessible(true);
        final Field members = GroupMentionInputController.MentionAdapter.class.getDeclaredField("members");
        members.setAccessible(true);
        final List<String> keys = new ArrayList<>();
        for (final Object member : (List<?>) members.get(adapter.get(mentions)))
        {
            keys.add(((HelperGroup.GroupMemberDisplay) member).pubkey.trim().toUpperCase(Locale.ROOT));
        }
        return keys;
    }
}
