package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.Context;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPausedAsyncTask;
import org.robolectric.shadows.ShadowToast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 2): the moderation sheet of a group's Delete
 * (GroupModerationSheet), with toxcore and the group's log played by GroupModerationTest.World. It opens in place of
 * today's question where rule 6 holds, with the boxes of rule 7 for the messages chosen; Continue makes the deletion
 * of each member's message with what goes with it, Delete all from and the ban, in that order, off the main thread,
 * then ours by 01 42, the removal of the ban once ours went, and the rest of rule 8 in its order, or nothing of it,
 * with the toast of why, when the entries could not be made. A moderation from a screen (the member menu, the ban
 * list) goes the same way, its removal right after the entries.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupModerationSheetTest
{
    private static final String GROUP = GroupModerationTest.GROUP;
    private static final String FOUNDER = GroupModerationTest.FOUNDER;
    private static final String MODERATOR = GroupModerationTest.MODERATOR;
    private static final String USER = GroupModerationTest.USER;
    private static final String USER2 = GroupModerationTest.USER2;
    private static final String NEWCOMER = GroupModerationTest.NEWCOMER;
    private static final String PHOTO = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String PHOTO2 = "0102030405060708090A0B0C0D0E0F100102030405060708090A0B0C0D0E0F10";
    private static final String ZEROS = "0000000000000000000000000000000000000000000000000000000000000000";

    private GroupModerationTest.World tox;
    private Context context;
    private Executor workBefore;
    private long nextId = 100L;

    @Before
    public void setUp()
    {
        tox = new GroupModerationTest.World();
        tox.prefs.edit().clear().commit();
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        tox.peer(2, USER, GroupPhotoRules.ROLE_USER);
        tox.peer(3, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(4, USER2, GroupPhotoRules.ROLE_USER);
        GroupModeration.use(new GroupModeration(tox));
        // The app's words, read from its sources: the resources of the app are not in the tests.
        context = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());
        workBefore = GroupModerationSheet.WORK;
    }

    @After
    public void tearDown()
    {
        GroupModeration.use(null);
        GroupModerationSheet.WORK = workBefore;
    }

    // ---- when it opens and what it shows (rules 6, 7 and 10) ----

    @Test
    public void a_members_message_chosen_by_a_manager_opens_the_sheet_with_its_four_boxes()
    {
        final GroupMessage text = text(USER, "0000000a");
        final GroupModerationSheet.Offer offer = offer(1, text);
        assertNotNull(offer);
        assertFalse(offer.sheet.several);
        assertEquals(Arrays.asList(GroupModerationRules.BOX_REPORT, GroupModerationRules.BOX_DELETE_ALL,
                                   GroupModerationRules.BOX_BAN, GroupModerationRules.BOX_MAKE_OBSERVER),
                     offer.sheet.boxes);
        assertEquals(USER, offer.author);
        assertEquals(GROUP, offer.groupId);
        assertEquals(Collections.singletonList(text), offer.members);
        assertTrue(offer.own.isEmpty());
        assertSame("Report sends the message chosen", text, offer.chosen);
        assertEquals("the name its row kept, for the words of the boxes", "Amina", offer.shownName);

        // Its author by a key in lower case, as some rows keep it.
        final GroupModerationSheet.Offer lower = offer(1, text(USER.toLowerCase(Locale.ROOT), "0000000b"));
        assertNotNull(lower);
        assertEquals(USER, lower.author);
    }

    /**
     * docs/NAMES.md §5, §6.1: the boxes and the toast of a ban name the author as the reader of a member's name gives
     * it. A mark that turns the line around and a character of no width that their row kept do not reach the words,
     * and a label of their key is no name: the words say the label of the key as the app writes it.
     */
    @Test
    public void the_boxes_name_the_author_as_the_reader_gives_the_name_their_row_kept()
    {
        final GroupMessage turned = text(USER, "0000000e");
        turned.tox_group_peername = "\u202eYu\u200bsuf Rahman";
        final GroupModerationSheet.Offer offer = offer(1, turned);
        assertNotNull(offer);
        assertEquals("Yusuf Rahman", offer.shownName);
        assertEquals("Yusuf Rahman", GroupModerationSheet.authorName(offer));

        final GroupMessage keyed = text(USER, "0000000f");
        keyed.tox_group_peername = HelperFriend.peer_pubkey_short_id(USER);
        final GroupModerationSheet.Offer label = offer(1, keyed);
        assertNotNull(label);
        assertNull("a label of the key is no name", label.shownName);
        assertEquals(HelperFriend.member_fallback_label(USER), GroupModerationSheet.authorName(label));
    }

    @Test
    public void a_photo_goes_with_its_caption_and_an_album_with_each_of_its_items()
    {
        final GroupMessage photo = file(USER, PHOTO);
        final GroupMessage caption = text(USER, "0000000c");
        final GroupModerationSheet.Offer withCaption = offer(1, photo, caption);
        assertNotNull(withCaption);
        assertEquals("the boxes of the one message chosen", 4, withCaption.sheet.boxes.size());
        assertEquals(Arrays.asList(photo, caption), withCaption.members);
        assertSame(photo, withCaption.chosen);

        final GroupMessage second = file(USER, PHOTO2);
        final GroupModerationSheet.Offer album = offer(1, photo, second, caption);
        assertNotNull(album);
        assertEquals(Arrays.asList(photo, second, caption), album.members);
        assertFalse(album.sheet.several);
    }

    @Test
    public void ours_among_them_go_by_01_42_and_several_have_no_report_nor_make_observer()
    {
        final GroupMessage ours = ours("0000000d");
        final GroupMessage theirs = text(USER, "0000000e");
        final GroupModerationSheet.Offer offer = offer(2, ours, theirs);
        assertNotNull(offer);
        assertTrue(offer.sheet.several);
        assertEquals(Arrays.asList(GroupModerationRules.BOX_DELETE_ALL, GroupModerationRules.BOX_BAN),
                     offer.sheet.boxes);
        assertEquals(Collections.singletonList(theirs), offer.members);
        assertEquals(Collections.singletonList(ours.id), offer.own);
        assertNull(offer.chosen);
        // Our own file goes by its 32-byte id.
        final GroupMessage ourPhoto = ours("");
        ourPhoto.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        ourPhoto.msg_id_hash = PHOTO2;
        final GroupModerationSheet.Offer withPhoto = offer(2, ourPhoto, theirs);
        assertNotNull(withPhoto);
        assertEquals(Collections.singletonList(ourPhoto.id), withPhoto.own);
    }

    @Test
    public void the_messages_of_several_members_have_no_box()
    {
        final GroupMessage one = text(USER, "00000010");
        final GroupMessage two = text(USER2, "00000011");
        final GroupModerationSheet.Offer offer = offer(2, one, two);
        assertNotNull(offer);
        assertTrue(offer.sheet.boxes.isEmpty());
        assertNull(offer.author);
        assertEquals(Arrays.asList(one, two), offer.members);
    }

    @Test
    public void make_observer_is_offered_for_a_member_that_toxcore_lists_as_a_member()
    {
        tox.peer(5, NEWCOMER, GroupPhotoRules.ROLE_OBSERVER);
        final GroupModerationSheet.Offer observer = offer(1, text(NEWCOMER, "00000012"));
        assertNotNull(observer);
        assertFalse(observer.sheet.boxes.contains(GroupModerationRules.BOX_MAKE_OBSERVER));
        assertTrue(observer.sheet.boxes.contains(GroupModerationRules.BOX_BAN));

        // Not listed now, and a member by rule 1: Ban without Make observer.
        tox.gone(5);
        final GroupModerationSheet.Offer away = offer(1, text(NEWCOMER, "00000013"));
        assertNotNull(away);
        assertEquals(Arrays.asList(GroupModerationRules.BOX_REPORT, GroupModerationRules.BOX_DELETE_ALL,
                                   GroupModerationRules.BOX_BAN), away.sheet.boxes);
    }

    @Test
    public void todays_question_where_rule_6_does_not_hold()
    {
        assertNull("only ours", offer(1, ours("00000014")));
        assertNull("a moderator's, seen by a moderator", offer(1, text(MODERATOR, "00000015")));
        assertNull("the founder's", offer(1, text(FOUNDER, "00000016")));
        final GroupMessage secret = text(USER, "00000017");
        secret.private_message = 1;
        assertNull("a private message of the group", offer(1, secret));
        assertNull("a text of id 0", offer(1, text(USER, "00000000")));
        assertNull("a text without an id", offer(1, text(USER, "")));
        assertNull("a text whose id is no hex", offer(1, text(USER, "0000001g")));
        assertNull("a file without its id", offer(1, file(USER, ZEROS)));
        assertNull("a file whose id is short", offer(1, file(USER, PHOTO.substring(2))));
        assertNull("ours without its id among them", offer(2, ours(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX),
                                                           text(USER, "00000018")));
        assertNull("an item of its album that cannot be named", offer(1, file(USER, PHOTO), file(USER, ZEROS)));
        assertNull("nothing chosen", offer(0));

        tox.connected = false;
        assertNull("the group not connected", offer(1, text(USER, "00000019")));
        tox.connected = true;
        tox.selfRole = GroupPhotoRules.ROLE_USER;
        assertNull("a member who is not a manager", offer(1, text(USER, "0000001a")));
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        assertNull("a group not held", GroupModerationSheet.offer(GroupModeration.here(NEWCOMER),
                                                                  rows(text(USER, "0000001b")), 1));
        assertNull(GroupModeration.here("not a group"));

        // The founder moderates a moderator.
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        assertNotNull(offer(1, text(MODERATOR, "0000001c")));
    }

    @Test
    public void make_observer_goes_off_and_grey_while_ban_is_on()
    {
        final GroupModerationSheet.Ticks ticks = new GroupModerationSheet.Ticks();
        ticks.observer = true;
        assertTrue(ticks.observerOffered());
        ticks.setBan(true);
        assertTrue(ticks.ban);
        assertFalse(ticks.observer);
        assertFalse(ticks.observerOffered());
        ticks.setBan(false);
        assertFalse(ticks.ban);
        assertTrue(ticks.observerOffered());
        assertFalse("off until it is turned on again", ticks.observer);
    }

    // ---- what Continue makes (rule 8, step 1) ----

    @Test
    public void continue_makes_the_deletion_of_each_message_with_what_goes_with_it_then_delete_all_from_then_the_ban()
    {
        final GroupModerationSheet.Offer offer = offer(1, file(USER, PHOTO), text(USER, "0000001d"));
        assertNotNull(offer);
        final GroupModerationSheet.Ticks ticks = new GroupModerationSheet.Ticks();
        ticks.deleteAll = true;
        ticks.ban = true;
        assertEquals(GroupModeration.Result.DONE,
                     GroupModeration.moderate(GROUP, GroupModerationSheet.action(offer, ticks)));

        // The entries alone: the removal of the ban comes after ours (rule 8, step 3).
        assertEquals(Collections.singletonList("group entries 4 change"), tox.events);
        final List<GroupModerationRules.Entry> sent = tox.sent.get(0).entries();
        assertEquals(GroupModerationRules.KIND_DELETION, sent.get(0).kind());
        assertEquals(GroupModerationRules.ANCHOR_FILE, sent.get(0).anchorKind());
        assertEquals(PHOTO, sent.get(0).anchorHex());
        assertEquals(GroupModerationRules.KIND_DELETION, sent.get(1).kind());
        assertEquals(0x1dL, sent.get(1).textId());
        assertEquals(GroupModerationRules.KIND_PURGE, sent.get(2).kind());
        assertEquals(GroupModerationRules.KIND_BAN, sent.get(3).kind());
        for (final GroupModerationRules.Entry e : sent)
        {
            assertEquals(USER, e.keyHex());
        }
        assertTrue(GroupModeration.banned(GROUP, USER));
    }

    @Test
    public void with_no_box_on_continue_makes_the_deletions_alone_and_several_authors_have_no_purge_nor_ban()
    {
        final GroupModerationSheet.Offer one = offer(1, text(USER, "0000001e"));
        assertNotNull(one);
        GroupModeration.moderate(GROUP, GroupModerationSheet.action(one, new GroupModerationSheet.Ticks()));
        assertEquals(Collections.singletonList("group entries 1 change"), tox.events);

        tox.events.clear();
        tox.sent.clear();
        final GroupModerationSheet.Offer several = offer(2, text(USER, "0000001f"), text(USER2, "00000020"));
        assertNotNull(several);
        final GroupModerationSheet.Ticks all = new GroupModerationSheet.Ticks();
        all.deleteAll = true;
        all.ban = true;
        all.report = true;
        all.observer = true;
        GroupModeration.moderate(GROUP, GroupModerationSheet.action(several, all));
        assertEquals(Collections.singletonList("group entries 2 change"), tox.events);
        assertEquals(USER, tox.sent.get(0).entries().get(0).keyHex());
        assertEquals(USER2, tox.sent.get(0).entries().get(1).keyHex());
        assertFalse(GroupModeration.banned(GROUP, USER));
    }

    // ---- the rest of rule 8, in its order, or nothing of it ----

    @Test
    public void the_rest_of_rule_8_comes_on_the_main_thread_in_its_order_once_the_entries_went()
    {
        GroupModerationSheet.WORK = GroupModerationSheetTest::elsewhere;
        final GroupModerationSheet.Offer one = offer(1, text(USER, "00000022"));
        assertNotNull(one);
        final GroupModerationSheet.Ticks ticks = new GroupModerationSheet.Ticks();
        ticks.report = true;
        ticks.observer = true;
        final Steps steps = new Steps();
        GroupModerationSheet.proceed(context, one, ticks, "Amina", steps);
        assertEquals("the entries went before anything else", Collections.singletonList("group entries 1 change"),
                     tox.events);
        assertTrue("on the main thread, after the entries", steps.done.isEmpty());
        idle();
        assertEquals(Arrays.asList("observer " + USER, "report", "done"), steps.done);
        assertTrue(steps.onMain);

        // With Ban on, no Make observer: the ban removes them. Report still opens, before the toast.
        final GroupModerationSheet.Ticks every = new GroupModerationSheet.Ticks();
        every.ban = true;
        every.observer = true;
        every.report = true;
        final Steps everySteps = new Steps();
        GroupModerationSheet.proceed(context, offer(1, text(USER2, "00000024")), every, "Yusuf", everySteps);
        idle();
        assertEquals(Arrays.asList("report", "say " + NameRules.isolate("Yusuf") + " is banned", "done"),
                     everySteps.done);

        // A box the sheet does not offer does nothing, and nothing else is said.
        final GroupModerationSheet.Offer several = offer(2, text(USER, "00000027"), text(USER2, "00000028"));
        final Steps plain = new Steps();
        GroupModerationSheet.proceed(context, several, every, "Amina", plain);
        idle();
        assertEquals(Collections.singletonList("done"), plain.done);
    }

    /**
     * Rule 8 in its order: the entries; once they went, ours by 01 42; once ours went, the author of the ban removed
     * off the main thread; then the rest on it. Ours end their step whether they went or not (the task below), and
     * the removal and the rest follow all the same: only entries that cannot be made stop rule 8.
     */
    @Test
    public void ours_go_by_01_42_once_the_entries_went_and_the_author_is_removed_once_ours_went()
    {
        GroupModerationSheet.WORK = GroupModerationSheetTest::elsewhere;
        final GroupMessage ours = ours("00000021");
        final GroupModerationSheet.Offer two = offer(2, ours, text(USER, "00000023"));
        assertNotNull(two);
        final GroupModerationSheet.Ticks ban = new GroupModerationSheet.Ticks();
        ban.ban = true;
        final Steps steps = new Steps();
        GroupModerationSheet.proceed(context, two, ban, "Amina", steps);
        idle();
        assertEquals("the entries went, the author not removed before ours",
                     Collections.singletonList("group entries 2 change"), tox.events);
        assertEquals(Collections.singletonList("own [" + ours.id + "]"), steps.done);

        steps.ownEnded();
        assertEquals("removed once ours went, off the main thread", Arrays.asList("group entries 2 change",
                                                                                 "removed 2"), tox.events);
        assertEquals("the rest on the main thread, after the removal", 1, steps.done.size());
        idle();
        assertEquals(Arrays.asList("own [" + ours.id + "]", "say " + NameRules.isolate("Amina") + " is banned", "done"),
                     steps.done);
        assertTrue(steps.onMain);

        // With none of ours, the removal comes right after the entries, then the rest.
        tox.events.clear();
        final Steps none = new Steps();
        GroupModerationSheet.proceed(context, offer(1, text(USER2, "0000002b")), ban, "Yusuf", none);
        idle();
        assertEquals(Arrays.asList("group entries 2 change", "removed 4"), tox.events);
        assertEquals(Arrays.asList("say " + NameRules.isolate("Yusuf") + " is banned", "done"), none.done);
    }

    /**
     * Rule 8, step 2 on the screen: today's task of Delete for everyone goes on with what follows, on the main thread,
     * once it ended, also when ours could not be read nor sent, and at once when it could not start.
     */
    @Test
    public void todays_task_of_ours_goes_on_with_what_follows_once_it_ended_whatever_went()
    {
        final List<Long> selected = new ArrayList<>(MainActivity.selected_group_messages);
        try
        {
            ShadowPausedAsyncTask.overrideExecutor(Runnable::run);
            MainActivity.selected_group_messages.clear();
            // A row that is not there: nothing of it deleted here nor sent.
            MainActivity.selected_group_messages.add(-24L);
            final List<Boolean> after = new ArrayList<>();
            HelperConference.delete_selected_group_messages(
                    context, false, "", true, () -> after.add(Looper.myLooper() == Looper.getMainLooper()));
            assertTrue("not before the task ended", after.isEmpty());
            idle();
            assertEquals(Collections.singletonList(true), after);
            assertTrue(MainActivity.selected_group_messages.isEmpty());

            ShadowPausedAsyncTask.overrideExecutor(task -> {
                throw new RejectedExecutionException("no thread");
            });
            HelperConference.delete_selected_group_messages(context, false, "", true, () -> after.add(true));
            assertEquals("a task that could not start goes on at once", Arrays.asList(true, true), after);
        }
        finally
        {
            ShadowPausedAsyncTask.reset();
            MainActivity.selected_group_messages.clear();
            MainActivity.selected_group_messages.addAll(selected);
        }
    }

    /**
     * Rule 8: after Continue nothing is said but the toast of a ban. Today's task of ours says that they were deleted,
     * as today's Delete does, only when nothing follows it; what follows says what was done. Its dialog is one that
     * the task need not open, as the tests cannot draw the platform's.
     */
    @Test
    public void todays_task_of_ours_says_they_were_deleted_only_when_nothing_follows_it()
    {
        final List<Long> selected = new ArrayList<>(MainActivity.selected_group_messages);
        try
        {
            ShadowPausedAsyncTask.overrideExecutor(Runnable::run);
            final Context screen = new GroupRelayedHistoryTest.AppStrings(
                    Robolectric.buildActivity(Activity.class).setup().get());
            MainActivity.selected_group_messages.clear();
            MainActivity.selected_group_messages.add(-25L);
            final int before = ShadowToast.shownToastCount();
            new MainActivity.delete_selected_group_messages_asynchtask(screen, new ProgressDialog(screen), false, "",
                                                                       true).execute();
            idle();
            assertEquals("today's Delete", before + 1, ShadowToast.shownToastCount());
            assertEquals("Messages deleted", ShadowToast.getTextOfLatestToast());

            MainActivity.selected_group_messages.add(-26L);
            final List<String> after = new ArrayList<>();
            new MainActivity.delete_selected_group_messages_asynchtask(screen, new ProgressDialog(screen), false, "",
                                                                       true, () -> after.add("went on")).execute();
            idle();
            assertEquals(Collections.singletonList("went on"), after);
            assertEquals("nothing said of ours", before + 1, ShadowToast.shownToastCount());
        }
        finally
        {
            ShadowPausedAsyncTask.reset();
            MainActivity.selected_group_messages.clear();
            MainActivity.selected_group_messages.addAll(selected);
        }
    }

    @Test
    public void nothing_of_rule_8_is_done_when_the_entries_cannot_be_made_and_a_toast_says_why()
    {
        GroupModerationSheet.WORK = GroupModerationSheetTest::elsewhere;
        final GroupModerationSheet.Ticks ticks = new GroupModerationSheet.Ticks();
        ticks.report = true;
        ticks.observer = true;
        ticks.ban = true;
        final GroupModerationSheet.Offer offer = offer(2, text(USER, "00000025"), ours("00000026"));
        assertNotNull(offer);

        tox.connected = false;
        final Steps offline = new Steps();
        GroupModerationSheet.proceed(context, offer, ticks, "Amina", offline);
        idle();
        assertEquals(Arrays.asList("say Group is not connected yet. Reconnecting: try again in a moment.",
                                   "not done"), offline.done);

        // Our role changed meanwhile.
        tox.connected = true;
        tox.selfRole = GroupPhotoRules.ROLE_USER;
        final Steps refused = new Steps();
        GroupModerationSheet.proceed(context, offer, ticks, "Amina", refused);
        idle();
        assertEquals(Arrays.asList("say Not done. Try again.", "not done"), refused.done);
        assertTrue(tox.events.isEmpty());
        assertFalse(GroupModeration.banned(GROUP, USER));

        // The words of each result.
        assertNull(GroupModerationSheet.notDoneWords(context, GroupModeration.Result.DONE));
        assertEquals("Group is not connected yet. Reconnecting: try again in a moment.",
                     GroupModerationSheet.notDoneWords(context, GroupModeration.Result.NOT_CONNECTED));
        assertEquals("Not done. Try again.",
                     GroupModerationSheet.notDoneWords(context, GroupModeration.Result.NOT_ALLOWED));
        assertEquals("Not done. Try again.", GroupModerationSheet.notDoneWords(context, GroupModeration.Result.FAILED));
    }

    @Test
    public void a_moderation_from_a_screen_is_made_off_the_main_thread_and_its_result_told_on_it()
    {
        final List<Runnable> queued = new ArrayList<>();
        GroupModerationSheet.WORK = queued::add;
        final List<GroupModeration.Result> told = new ArrayList<>();
        final List<Boolean> onMain = new ArrayList<>();
        GroupModerationSheet.moderateThen(GROUP, new GroupModeration.Action().ban(USER2), result -> {
            told.add(result);
            onMain.add(Looper.myLooper() == Looper.getMainLooper());
        });
        assertEquals("handed to the worker", 1, queued.size());
        assertFalse("nothing made on the main thread", GroupModeration.banned(GROUP, USER2));
        elsewhere(queued.get(0));
        assertTrue(GroupModeration.banned(GROUP, USER2));
        // These screens send none of ours: the removal comes right after the entries, on the worker (rule 8).
        assertEquals(Arrays.asList("group entries 1 change", "removed 4"), tox.events);
        assertTrue("not before the main thread takes it", told.isEmpty());
        idle();
        assertEquals(Collections.singletonList(GroupModeration.Result.DONE), told);
        assertEquals(Collections.singletonList(true), onMain);

        // The toasts of Ban and Unban, the name isolated (docs/NAMES.md 6.2), and of one that could not be made
        // (rules 43 and 44).
        assertEquals(NameRules.isolate("Yusuf") + " is banned",
                     GroupModerationSheet.banWords(context, GroupModeration.Result.DONE, true, "Yusuf"));
        assertEquals(NameRules.isolate("Yusuf") + " is no longer banned",
                     GroupModerationSheet.banWords(context, GroupModeration.Result.DONE, false, "Yusuf"));
        assertEquals("Not done. Try again.", GroupModerationSheet.banWords(
                context, GroupModeration.Result.NOT_ALLOWED, false, "Yusuf"));
        assertEquals("Group is not connected yet. Reconnecting: try again in a moment.",
                     GroupModerationSheet.banWords(context, GroupModeration.Result.NOT_CONNECTED, true, "Yusuf"));
    }

    // ---- the words of the ban list and of the founder's answers (rules 44 and 52) ----

    @Test
    public void the_ban_list_names_a_key_by_the_name_seen_last_else_by_its_first_8_characters()
    {
        assertEquals("Amina", AirGroupBansActivity.shownName("Amina", PHOTO));
        assertEquals("A1B2C3D4", AirGroupBansActivity.shownName("", PHOTO));
        assertEquals("A1B2C3D4", AirGroupBansActivity.shownName(null, PHOTO));
    }

    /** Done is today's toast of a change of role, as it words the name today. */
    @Test
    public void the_founders_answers_are_told_in_the_words_of_rule_52()
    {
        assertEquals("Yusuf is a moderator now", GroupMemberActions.founderWords(
                context, GroupFounderWord.Outcome.DONE, GroupPhotoRules.ROLE_MODERATOR, "Yusuf"));
        assertEquals("Yusuf is a member now", GroupMemberActions.founderWords(
                context, GroupFounderWord.Outcome.DONE, GroupPhotoRules.ROLE_USER, "Yusuf"));
        assertEquals(context.getString(R.string.air_group_member_not_here_format, NameRules.isolate("Yusuf")),
                     GroupMemberActions.founderWords(context, GroupFounderWord.Outcome.NOT_HERE,
                                                     GroupPhotoRules.ROLE_MODERATOR, "Yusuf"));
        assertEquals("Could not change member role.", GroupMemberActions.founderWords(
                context, GroupFounderWord.Outcome.FAILED, GroupPhotoRules.ROLE_MODERATOR, "Yusuf"));
        assertEquals("The founder did not answer", GroupMemberActions.founderWords(
                context, GroupFounderWord.Outcome.NO_ANSWER, GroupPhotoRules.ROLE_USER, "Yusuf"));
    }

    // ---- helpers ----

    /** Runs the task on a thread of its own and waits for it, as the moderation's worker would. */
    private static void elsewhere(final Runnable task)
    {
        final Thread thread = new Thread(task, "kq-moderation-test");
        thread.start();
        try
        {
            thread.join();
        }
        catch (InterruptedException e)
        {
            throw new AssertionError(e);
        }
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private GroupModerationSheet.Offer offer(final int chosen, final GroupMessage... rows)
    {
        return GroupModerationSheet.offer(GroupModeration.here(GROUP), rows(rows), chosen);
    }

    private static List<GroupMessage> rows(final GroupMessage... rows)
    {
        return new ArrayList<>(Arrays.asList(rows));
    }

    private GroupMessage text(final String author, final String id)
    {
        final GroupMessage m = new GroupMessage();
        m.id = nextId++;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = author;
        m.tox_group_peername = "Amina";
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.message_id_tox = id;
        m.text = "words";
        return m;
    }

    private GroupMessage file(final String author, final String hash)
    {
        final GroupMessage m = text(author, "");
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = hash;
        return m;
    }

    private GroupMessage ours(final String id)
    {
        final GroupMessage m = text(GroupModerationTest.SELF, id);
        m.direction = 1;
        return m;
    }

    /** The rest of rule 8 as the screen does it, in the order it came. */
    private static final class Steps implements GroupModerationSheet.Steps
    {
        final List<String> done = new ArrayList<>();
        boolean onMain = true;
        /** What goes on once ours ended, as the task of Delete for everyone runs it: when it ended. */
        private Runnable ownThen;

        private void did(final String step)
        {
            onMain = onMain && Looper.myLooper() == Looper.getMainLooper();
            done.add(step);
        }

        /** The task of ours ended, on the main thread, whether they went or not. */
        void ownEnded()
        {
            assertNotNull("ours were handed to the task", ownThen);
            ownThen.run();
        }

        @Override
        public void deleteOwn(final List<Long> ids, final Runnable then)
        {
            did("own " + ids);
            ownThen = then;
        }

        @Override
        public void makeObserver(final String groupId, final String key)
        {
            assertEquals(GROUP, groupId);
            did("observer " + key);
        }

        @Override
        public void report()
        {
            did("report");
        }

        @Override
        public void say(final CharSequence words)
        {
            did("say " + words);
        }

        @Override
        public void done()
        {
            did("done");
        }

        @Override
        public void notDone()
        {
            did("not done");
        }
    }
}
