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
 * theme, any other remake of its screen) shows what it held, the reply begun too, in the same opening (rule 58). A
 * screen of the feed keeps its field here as GroupMessageListActivity does (its wiring is read in its source,
 * ForumTopicFeedDraftWiringTest), made again by Robolectric; that screen itself needs the app's resources, which the
 * unit tests do not load.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ForumTopicFeedRemakeTest
{
    private static final String GROUP = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a10016";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String GENERAL = GROUP;
    private static final String OF_LESSONS = GROUP + ForumTopicPlace.SEPARATOR + LESSONS;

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
            field = ChatDraftHelper.load_group_draft(GENERAL);
            bar = ChatDraftHelper.load_group_reply(GENERAL);
            draft = new ForumTopicFeedDraft(GROUP, field);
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
