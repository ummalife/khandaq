package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 47): the field of the feed made again while the app runs (another
 * theme, any other remake of its screen) shows what it held, the reply begun too, in the same opening (rule 58); once
 * the system has ended the app, the feed opens anew. A screen of the feed keeps its field here as
 * GroupMessageListActivity does (its wiring is read in its source, ForumTopicFeedDraftWiringTest), made again by
 * Robolectric; that screen itself needs the app's resources, which the unit tests do not load.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ForumTopicFeedRemakeTest
{
    private static final String GROUP = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a10016";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String GENERAL = GROUP;
    private static final String OF_LESSONS = GROUP + ForumTopicPlace.SEPARATOR + LESSONS;
    private static final String OTHER = "b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b20017";

    /** The screen of the feed as GroupMessageListActivity keeps its field: the text in it and the reply over it. */
    public static class Feed extends Activity
    {
        ForumTopicFeedDraft draft;
        String field;
        MessageReplyHelper.ReplyMeta bar;

        @Override
        protected void onCreate(final Bundle saved)
        {
            super.onCreate(saved);
            final ForumTopicFeedDraft goesOn = ForumTopicFeedDraft.goesOn(GROUP, saved);
            final String holds = (goesOn != null) ? goesOn.holds() : GENERAL;
            field = ChatDraftHelper.load_group_draft(holds);
            bar = ChatDraftHelper.load_group_reply(holds);
            draft = (goesOn != null) ? goesOn : new ForumTopicFeedDraft(GROUP, field);
        }

        @Override
        protected void onSaveInstanceState(final Bundle out)
        {
            super.onSaveInstanceState(out);
            draft.keep(out);
        }

        @Override
        protected void onPause()
        {
            super.onPause();
            draft.save((field == null) ? "" : field, bar);
        }
    }

    private OrmaDatabase before;

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        TrifaToxService.orma = new InMemoryOrma();
    }

    @After
    public void close() throws Exception
    {
        final CountDownLatch done = new CountDownLatch(1);
        ChatDraftHelper.WRITER.execute(done::countDown);
        assertTrue(done.await(20, TimeUnit.SECONDS));
        TrifaToxService.orma = before;
    }

    /**
     * Rule 47: a reply on the feed to a message of a topic, made again with its screen, is in the field with its reply
     * as it was; its text stands in the topic's draft alone (rule 57), and what is typed on goes on into it.
     */
    @Test
    public void the_field_of_the_feed_made_again_while_the_app_runs_shows_what_it_held()
    {
        final ActivityController<Feed> screen = Robolectric.buildActivity(Feed.class).setup();
        screen.get().field = "See you at five";
        screen.get().bar = reply(7L, LESSONS);
        screen.recreate();
        assertEquals("See you at five", screen.get().field);
        assertNotNull(screen.get().bar);
        assertEquals(LESSONS, screen.get().bar.forumTopic);
        assertEquals("See you at five", ChatDraftHelper.load_group_draft(OF_LESSONS));
        assertNull(ChatDraftHelper.load_group_draft(GENERAL));
        screen.get().field = "See you at six";
        screen.pause().resume();
        assertEquals("See you at six", ChatDraftHelper.load_group_draft(OF_LESSONS));
        assertNull(ChatDraftHelper.load_group_draft(GENERAL));
        screen.pause().stop().destroy();
    }

    /**
     * Rule 47: the saved state as a later run of the app reads it, after the system ended the app: the feed opens anew
     * from General's draft; the text stays in the topic's draft, the topic's own now (rule 58).
     */
    @Test
    public void the_feed_made_again_after_the_system_ended_the_app_opens_anew()
    {
        final ActivityController<Feed> screen = Robolectric.buildActivity(Feed.class).setup();
        screen.get().field = "See you at five";
        screen.get().bar = reply(7L, LESSONS);
        final Bundle state = new Bundle();
        screen.pause().saveInstanceState(state).stop().destroy();
        state.putLong(ForumTopicFeedDraft.STATE_RUN, ForumTopicFeedDraft.RUN + 1);
        final ActivityController<Feed> again = Robolectric.buildActivity(Feed.class).setup(state);
        assertNull(again.get().field);
        assertNull(again.get().bar);
        assertEquals("See you at five", ChatDraftHelper.load_group_draft(OF_LESSONS));
        again.get().field = "Later";
        again.get().bar = reply(7L, LESSONS);
        again.pause();
        assertEquals("See you at five", ChatDraftHelper.load_group_draft(OF_LESSONS));
        assertEquals("Later", ChatDraftHelper.load_group_draft(GENERAL));
        again.stop().destroy();
    }

    /**
     * Rule 47: an opening goes on only from the state of the same run of the app, for its group, while the draft that
     * its field saved into last still holds what it saved: a text typed in the topic since is the topic's own.
     */
    @Test
    public void an_opening_goes_on_only_for_its_group_while_its_draft_holds_what_it_saved()
    {
        final ForumTopicFeedDraft feed = new ForumTopicFeedDraft(GROUP, null);
        feed.save("Mine", reply(7L, LESSONS));
        final Bundle state = new Bundle();
        feed.keep(state);
        final ForumTopicFeedDraft same = ForumTopicFeedDraft.goesOn(GROUP, state);
        assertNotNull(same);
        assertEquals(OF_LESSONS, same.holds());
        assertEquals(OF_LESSONS, same.into(reply(7L, LESSONS)));
        assertNull(ForumTopicFeedDraft.goesOn(OTHER, state));
        assertNull(ForumTopicFeedDraft.goesOn(GROUP, null));
        assertNull(ForumTopicFeedDraft.goesOn(GROUP, new Bundle()));
        ChatDraftHelper.save_group_draft(OF_LESSONS, "Theirs");
        assertNull(ForumTopicFeedDraft.goesOn(GROUP, state));
        // An opening whose field holds General's draft goes on with it, nothing in it as much as a text.
        final ForumTopicFeedDraft empty = new ForumTopicFeedDraft(GROUP, null);
        final Bundle none = new Bundle();
        empty.keep(none);
        assertEquals(GENERAL, ForumTopicFeedDraft.goesOn(GROUP, none).holds());
    }

    private static MessageReplyHelper.ReplyMeta reply(final long rowId, final String topic)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = rowId;
        meta.forumTopic = topic;
        meta.senderPubkeyTail = "ABCDEF12";
        meta.sortTimestampMs = 1_731_370_000_000L;
        meta.senderName = "Amina";
        meta.previewText = "the time of the meeting";
        return meta;
    }
}
