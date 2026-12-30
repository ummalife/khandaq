package com.zoffcc.applications.trifa;

import android.content.Context;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8, docs/DESIGN-group-topics.md 12.15 decision 6): Forward and
 * Share into a group with topics. A tap on such a group in the picker asks for its place, General first, then its
 * topics as its list shows them; a topic closed to us takes nothing. The place chosen goes with the group to Send,
 * which writes the block of that topic into each text, the comment and the line of a file, and the topic into the id
 * of each file (12.2 rule 2, 12.4), so that each stands there (rules 33 and 34); the one chat chosen opens on it, and a
 * text shared to it opens there. General writes no block: what a forward takes from a topic of another group stands in
 * General and gives the group it goes to no topics. Before, a forward went into General, the group opened on its list,
 * and a text shared to it opened General.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForwardIntoTopicTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String VECTORS = "../../../tools/topics/topic_vectors.json";
    private static final String LESSONS_ID = "a7c1e2d3a7c1e2d3a7c1e2d3a7c1e2d3a7c1e2d3a7c1e2d3a7c1e2d3a7c1e2d3";
    private static final String STUDY_ID = "b8d2f3e4b8d2f3e4b8d2f3e4b8d2f3e4b8d2f3e4b8d2f3e4b8d2f3e4b8d2f3e4";
    private static final String FAMILY_ID = "c9e3a4f5c9e3a4f5c9e3a4f5c9e3a4f5c9e3a4f5c9e3a4f5c9e3a4f5c9e3a4f5";
    private static final String LESSONS = AirRepository.GROUP_PREFIX + LESSONS_ID;
    private static final String STUDY = AirRepository.GROUP_PREFIX + STUDY_ID;
    private static final String FAMILY = AirRepository.GROUP_PREFIX + FAMILY_ID;
    private static final String AMINA = AirRepository.FRIEND_PREFIX
                                        + "A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4";
    private static final String FIQH = "91afa260d5159acd";
    private static final String NEWS = "0a1b2c3d4e5f6071";
    private static final String CLOSED = "The topic is closed";
    private static final String HEADER = "\u21AA " + NameRules.isolate("Amina");

    private InMemoryOrma db;
    private Context context;

    @Before
    public void setUp()
    {
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        ForumTopicPlaces.everythingGone();
        ForumTopicPlaces.useForTest(ForumTopicPlaces.NONE);
    }

    @After
    public void tearDown()
    {
        ForumTopicPlaces.useForTest(null);
        ForumTopicPlaces.everythingGone();
        TrifaToxService.orma = null;
    }

    // ---- the picker (section 8) ----

    @Test
    public void a_tap_on_a_group_with_topics_asks_for_its_place_which_goes_with_its_mark()
    {
        final AirForwardTargets.Chat lessons = group(LESSONS, "Lessons", "");
        final AirForwardTargets.Chat study = group(STUDY, "Study", "");
        final AirForwardTargets.Chat family = group(FAMILY, "Family", "");
        final AirForwardTargets.Chat amina = person();
        final AirForwardPicker.Choice choice = withTopics(lessons, study, family, amina);

        // A group with topics asks for its place, and nothing is marked until one is chosen.
        assertEquals(AirForwardTargets.Tap.PLACE, choice.tap(lessons));
        assertTrue(choice.chosen.isEmpty());
        // A group without topics and a person are marked at once, as before.
        assertEquals(AirForwardTargets.Tap.MARKED, choice.tap(family));
        assertEquals(AirForwardTargets.Tap.MARKED, choice.tap(amina));
        assertEquals(AirForwardTargets.Tap.MARKED, choice.markIn(lessons, ForumTopicPlace.ofTopic(FIQH), "Fiqh"));
        assertEquals(AirForwardTargets.Tap.MARKED, choice.markIn(study, ForumTopicPlace.GENERAL, "General"));

        final List<AirForwardTargets.Chat> marked = choice.marked();
        assertEquals(Arrays.asList(FAMILY, AMINA, LESSONS, STUDY), ids(marked));
        assertNull(marked.get(0).place);
        assertNull(marked.get(0).topic());
        assertNull(marked.get(1).place);
        assertEquals(ForumTopicPlace.ofTopic(FIQH), marked.get(2).place);
        assertEquals(FIQH, marked.get(2).topic());
        assertEquals("Fiqh", marked.get(2).placeTitle);
        assertEquals(ForumTopicPlace.GENERAL, marked.get(3).place);
        assertNull(marked.get(3).topic());
        // The row of a group marked says its place under its title.
        assertEquals("Fiqh", choice.placeTitleOf(LESSONS));
        assertEquals("General", choice.placeTitleOf(STUDY));
        assertNull(choice.placeTitleOf(FAMILY));

        // A tap on it takes its mark away, and its place with it; chosen again, it asks again.
        assertEquals(AirForwardTargets.Tap.UNMARKED, choice.tap(lessons));
        assertNull(choice.placeTitleOf(LESSONS));
        assertEquals(Arrays.asList(FAMILY, AMINA, STUDY), ids(choice.marked()));
        assertEquals(AirForwardTargets.Tap.PLACE, choice.tap(lessons));
        assertEquals(AirForwardTargets.Tap.MARKED, choice.markIn(lessons, ForumTopicPlace.ofTopic(NEWS), "News"));
        assertEquals(NEWS, choice.marked().get(3).topic());
        // A place chosen again for a group marked changes its place, not its turn.
        assertEquals(AirForwardTargets.Tap.MARKED, choice.markIn(study, ForumTopicPlace.ofTopic(FIQH), "Fiqh"));
        assertEquals(Arrays.asList(FAMILY, AMINA, STUDY, LESSONS), ids(choice.marked()));
        assertEquals(FIQH, choice.marked().get(2).topic());

        // The chats taken again keep the places of the marks they keep; a group gone takes its place with it.
        choice.fill(Arrays.asList(study, family, amina));
        assertEquals(Arrays.asList(FAMILY, AMINA, STUDY), ids(choice.marked()));
        assertEquals(FIQH, choice.marked().get(2).topic());
        assertNull(choice.placeTitleOf(LESSONS));
        choice.fill(Arrays.asList(lessons, study, family, amina));
        assertEquals(AirForwardTargets.Tap.PLACE, choice.tap(lessons));
    }

    @Test
    public void a_group_with_topics_that_takes_nothing_now_or_past_twenty_asks_for_no_place()
    {
        final AirForwardTargets.Chat lessons = group(LESSONS, "Lessons", "Read only");
        final AirForwardTargets.Chat study = group(STUDY, "Study", "");
        final List<AirForwardTargets.Chat> chats = new ArrayList<>(Arrays.asList(lessons, study));
        for (int i = 0; i < AirForwardTargets.MAX_CHATS; i++)
        {
            chats.add(group(AirRepository.GROUP_PREFIX + String.format(Locale.ROOT, "%064x", i + 1), "G" + i, ""));
        }
        final AirForwardPicker.Choice choice = withTopics(chats.toArray(new AirForwardTargets.Chat[0]));
        // Dimmed: it says why, as before, and asks for nothing.
        assertEquals(AirForwardTargets.Tap.DIMMED, choice.tap(lessons));
        assertEquals(AirForwardTargets.Tap.DIMMED, choice.markIn(lessons, ForumTopicPlace.GENERAL, "General"));
        assertTrue(choice.chosen.isEmpty());
        // Twenty marked: the twenty-first asks for nothing either.
        for (int i = 2; i < chats.size(); i++)
        {
            assertEquals(AirForwardTargets.Tap.MARKED, choice.markIn(chats.get(i), ForumTopicPlace.GENERAL, "General"));
        }
        assertEquals(AirForwardTargets.Tap.FULL, choice.tap(study));
        assertEquals(AirForwardTargets.Tap.FULL, choice.markIn(study, ForumTopicPlace.ofTopic(FIQH), "Fiqh"));
        assertEquals(AirForwardTargets.MAX_CHATS, choice.chosen.size());

        // The picker of another verb (task 31) chooses chats, not places: the group is marked at once.
        final AirForwardPicker.Choice other = new AirForwardPicker.Choice(null);
        other.fill(Collections.singletonList(study));
        assertEquals(AirForwardTargets.Tap.MARKED, other.tap(study));
        assertNull(other.marked().get(0).place);
    }

    @Test
    public void send_hands_each_group_the_place_chosen_for_it()
    {
        final AirForwardTargets.Chat lessons = group(LESSONS, "Lessons", "");
        final AirForwardTargets.Chat study = group(STUDY, "Study", "");
        final AirForwardTargets.Chat family = group(FAMILY, "Family", "");
        final AirForwardPicker.Choice choice = withTopics(lessons, study, family);
        choice.markIn(lessons, ForumTopicPlace.ofTopic(FIQH), "Fiqh");
        choice.markIn(study, ForumTopicPlace.GENERAL, "General");
        choice.tap(family);
        final List<AirForwardTargets.Chat> chosen = choice.marked();
        final List<AirForwardSend.Ready> ready = Collections.singletonList(
                AirForwardSend.Ready.text(AirForwardTargets.Fact.Kind.TEXT, "kept", "for people"));
        final Map<String, AirForwardTargets.Chat> byId = new HashMap<>();
        final List<AirForwardTargets.Fact> facts = new ArrayList<>();
        for (final AirForwardTargets.Chat chat : chosen)
        {
            byId.put(chat.id, chat);
        }
        facts.add(ready.get(0).fact());
        final List<String> calls = new ArrayList<>();
        AirForwardSend.each(AirForwardTargets.plan(chosen, facts, "Look"), byId, ready, "Failed", (chat, pieces) -> {
            calls.add(chat.id.substring(0, 8) + " " + ((chat.place == null) ? "-" : chat.place.extra()) + " "
                      + chat.topic() + " " + pieces);
            return new AirForwardTargets.Outcome(chat.id, chat.title, true, "");
        });
        assertEquals(Arrays.asList(LESSONS.substring(0, 8) + " " + FIQH + " " + FIQH + " [TEXT Look, TEXT for people]",
                                   STUDY.substring(0, 8) + " general null [TEXT Look, TEXT for people]",
                                   FAMILY.substring(0, 8) + " - null [TEXT Look, TEXT for people]"), calls);
    }

    @Test
    public void the_places_of_a_group_keep_the_order_of_its_list_and_a_topic_closed_to_us_is_dimmed()
    {
        final String general = ForumTopicScreens.entryId(LESSONS_ID, ForumTopicRules.GENERAL);
        final String fiqh = ForumTopicScreens.entryId(LESSONS_ID, FIQH);
        final String news = ForumTopicScreens.entryId(LESSONS_ID, NEWS);
        final List<AirModel.Entry> list = Arrays.asList(entry(general, "General"), entry(fiqh, "Fiqh"),
                                                        entry(news, "News"), entry(LESSONS, "Not a place"));
        final List<AirForwardTargets.Chat> places = AirForwardPicker.placesOf(list, NEWS::equals, CLOSED);
        // As the list of topics shows them (rule 35): General first; a row that is no place is left out.
        assertEquals(Arrays.asList(general, fiqh, news), ids(places));
        assertEquals(Arrays.asList("General", "Fiqh", "News"),
                     Arrays.asList(places.get(0).title, places.get(1).title, places.get(2).title));
        assertFalse(places.get(0).dimmed());
        assertFalse(places.get(1).dimmed());
        assertTrue(places.get(2).dimmed());
        assertEquals(CLOSED, places.get(2).refusal);
        assertEquals(ForumTopicPlace.GENERAL, ForumTopicScreens.placeOfEntry(places.get(0).id));
        assertEquals(ForumTopicPlace.ofTopic(FIQH), ForumTopicScreens.placeOfEntry(places.get(1).id));
        // Each keeps the row it stands for, its tile.
        assertEquals("Fiqh", places.get(1).entry.title);
        // General is never closed.
        assertFalse(AirForwardPicker.placesOf(list, topic -> true, CLOSED).get(0).dimmed());
    }

    // ---- what goes, and where it stands (12.2, 12.4, rules 33 and 34) ----

    /**
     * Each file of a forward takes its id from its plan (AirForwardSend.going) and, in the row of the group, the topic
     * of its send in it (ForumTopicRules.fileIdIn, as GroupMessageListActivity.add_outgoing_file writes it); its line
     * and every text open with the block of that topic. Into a topic all of it stands there; into General none of it
     * stands in a topic, and the group it goes to gets no topics.
     */
    @Test
    public void what_a_forward_writes_into_a_topic_stands_there_and_into_general_in_general()
    {
        for (final String topic : new String[]{null, FIQH})
        {
            final List<String> ids = new ArrayList<>();
            for (final AirForwardSend.Piece piece : Arrays.asList(file(HEADER), album(HEADER + "\nOur trip"),
                                                                  circle(HEADER), file(null)))
            {
                final AirForwardSend.Going going = AirForwardSend.going(piece, true);
                final List<String> items = (going.plan == null) ? Collections.singletonList(randomId())
                                                                : going.plan.itemIds;
                for (final String item : items)
                {
                    final String id = ForumTopicRules.fileIdIn(item, topic);
                    ids.add(id);
                    final GroupMessage row = fileRow(LESSONS_ID, id);
                    ForumTopicPlaces.beforeInsert(row);
                    assertEquals(piece + " " + id, topic, row.forum_topic);
                }
                if (going.text != null)
                {
                    final GroupMessage line = textRow(LESSONS_ID, ForumTopicRules.blockFor(topic) + going.text);
                    ForumTopicPlaces.beforeInsert(line);
                    assertEquals(going.text, topic, line.forum_topic);
                }
            }
            for (final String words : new String[]{"Look", HEADER + "\nSalam"})
            {
                final GroupMessage text = textRow(LESSONS_ID, ForumTopicRules.blockFor(topic) + words);
                ForumTopicPlaces.beforeInsert(text);
                assertEquals(words, topic, text.forum_topic);
            }
            if (topic == null)
            {
                assertFalse(ForumTopicPlaces.knowsTopicsOf(LESSONS_ID));
            }
            else
            {
                for (final String id : ids)
                {
                    assertEquals(id, FIQH, ForumTopicRules.fileTopic(id, true));
                }
            }
        }
    }

    /**
     * The coordinator's question of 26.12.2026: an album, a circle and a file forwarded keep no topic of the message
     * they came from. Their ids are made anew for each chat (MediaAlbum.plan, VideoMessages.newTagHex,
     * ForwardLine.tag), in the form of the vectors "album-item-forwarded-general", "circle-forwarded-general" and
     * "forwarded-file-general": the flags of a forward, no bit of a topic, General.
     */
    @Test
    public void an_album_a_circle_and_a_file_forwarded_into_general_carry_no_topic_as_the_vectors_say() throws Exception
    {
        final Map<String, JsonObject> vectors = fileVectors();
        final AirForwardSend.Going album = AirForwardSend.going(album(HEADER + "\nOur trip"), true);
        final AirForwardSend.Going circle = AirForwardSend.going(circle(HEADER), true);
        final AirForwardSend.Going file = AirForwardSend.going(file(HEADER), true);
        assertNotNull(album.plan);
        assertNotNull(circle.plan);
        assertNotNull(file.plan);

        final JsonObject albumVector = vectors.get("album-item-forwarded-general");
        for (final String item : album.plan.itemIds)
        {
            assertSameForm(albumVector, item, 15);
        }
        assertSameForm(vectors.get("circle-forwarded-general"), circle.plan.itemIds.get(0), 10);
        assertSameForm(vectors.get("forwarded-file-general"), file.plan.itemIds.get(0), 13);
    }

    /**
     * a56d9's case (26.12.2026): a text of a topic of one group forwarded into another group takes no block of its own
     * topic (FavoritesChatHelper.forwardText reads it as MessageReplyHelper.parse does), and stands in General there,
     * which gives that group no topics.
     */
    @Test
    public void a_text_forwarded_from_a_topic_into_another_group_stands_in_general_and_gives_it_no_topics()
    {
        ForumTopicPlaces.groupHasTopics(STUDY_ID);
        final GroupMessage source = textRow(STUDY_ID, ForumTopicRules.writeBlock(FIQH, "Salam"));
        source.direction = 0;
        source.tox_group_peer_pubkey = "B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4B1B2C3D4";
        source.tox_group_peername = "Bilal";
        ForumTopicPlaces.beforeInsert(source);
        assertEquals(FIQH, source.forum_topic);
        final long id = db.insertIntoGroupMessage(source);

        final AirForwardSend.Source picked = AirForwardSend.sourceOf(context, true, Collections.singletonList(id));
        final AirForwardSend.Ready ready = AirForwardSend.readyOf(context, picked.picks.get(0), true);
        assertFalse(ready.gone);
        assertTrue(ready.toPeople, ready.toPeople.endsWith("Salam"));
        assertNull(ready.toPeople, ForumTopicRules.readBlock(ready.toPeople).topic);

        final GroupMessage came = textRow(LESSONS_ID, ready.toPeople);
        ForumTopicPlaces.beforeInsert(came);
        assertNull(came.forum_topic);
        assertFalse(ForumTopicPlaces.knowsTopicsOf(LESSONS_ID));
    }

    // ---- the app (wiring) ----

    @Test
    public void send_writes_into_the_place_chosen_and_a_topic_closed_since_takes_nothing()
    {
        final String send = read(JAVA + "AirForwardSend.java");
        assertInOrder(bare(body(send, "private AirForwardTargets.Outcome toGroup(")),
                      "finalStringrefusal=AirForwardPicker.groupRefusal(app,groupId);",
                      "finalStringtopic=chat.topic();",
                      "if(closed.contains(chat.id)){returnnewAirForwardTargets.Outcome(chat.id,"
                      + "chat.title,false,app.getString(R.string.forum_topic_closed));}",
                      "toGroupInOrder(sends,newAppGroupWire(app,groupId,topic),main::post);");
        // Rule 60: the topics chosen are read off the main thread once the messages are read, before the send is
        // posted to it, and the send decides by that read (TopicClosedSinceTest): the main thread holds nothing of a
        // group whose topics changed while its screen was closed.
        assertInOrder(bare(body(send, "static void send(final Context context, final Source source,")),
                      "ready.add(readyOf(app,pick,source.group));", "finalSet<String>closed=closedPlaces(chosen);",
                      "main.post(()->sendReady(context,ready,chosen,comment,closed,null));", "\"khandaq-forward\"");
        assertInOrder(bare(body(send, "static String sendReady(final Context context, final List<Ready> ready,")),
                      "newAppSink(context.getApplicationContext(),closed)",
                      "returnAirForwardPicker.told(context,AirForwardTargets.result(outcomes,plan.deleted),byId,"
                      + "done);");
        final String wire = bare(body(send, "private static final class AppGroupWire implements GroupWire"));
        assertInOrder(wire, "this.topic=topic;",
                      "MediaSendPreviewHelper.sendGroupCaption(app,groupId,text,0L,topic)",
                      "MediaSendPreviewHelper.sendForwardedMedia(app,uris,going.text,"
                      + "MediaSendPreviewHelper.TARGET_GROUP,-1,groupId,going.plan,null,released,topic)");
        final String media = bare(body(read(JAVA + "MediaSendPreviewHelper.java"),
                                       "@Nullable final Runnable released, @Nullable final String topic)"));
        assertInOrder(media, "OutgoingAttachmentQueue.enqueueGroupUris(context,uris,groupId,false,caption,album,"
                             + "released,topic);");
        final String queue = bare(body(read(JAVA + "OutgoingAttachmentQueue.java"),
                                       "@Nullable final Runnable whenCaptionWent, @Nullable final String topic)"));
        assertInOrder(queue, "activityPeer?HelperFileReply.forGroupFile(groupId):newHelperFileReply.SendReply(null,"
                             + "topic);");
    }

    @Test
    public void the_picker_asks_a_group_with_topics_for_its_place_and_the_one_chat_chosen_opens_on_it()
    {
        final String picker = read(JAVA + "AirForwardPicker.java");
        // A group full once its place is chosen says so through the gate: the place comes after the read of the list
        // and the sheet that closed, not as the answer to a tap on the screen in front (ToastGateSitesTest).
        assertInOrder(bare(body(picker, "private static void pick(final Context context, final CharSequence title,")),
                      "finalChoicechoice=newChoice(privateOf,((kind==null)&&(verb==null))?AirForwardPicker::asksPlace"
                      + ":null);",
                      "rows.placeOf=choice::placeTitleOf;",
                      "casePLACE:choosePlace(context,chat,(place,placeTitle)->{",
                      "if(choice.markIn(chat,place,placeTitle)==AirForwardTargets.Tap.FULL){ToastGate.show("
                      + "themed.getApplicationContext(),themed.getText(R.string.air_forward_full),Toast.LENGTH_SHORT,"
                      + "ToastGate.Keep.UNTIL_UNLOCK);}");
        assertInOrder(bare(body(picker, "static boolean asksPlace(final AirForwardTargets.Chat chat)")),
                      "chat.kind==AirForwardTargets.Kind.GROUP",
                      "ForumTopicPlaces.knowsTopicsOf(chat.id.substring(AirRepository.GROUP_PREFIX.length()))");
        assertInOrder(bare(body(picker, "static void choosePlace(final Context context,")),
                      "ForumTopicScreens.READS.execute(",
                      "ForumTopicScreens.readList(app,groupId,group.title)",
                      "placesOf(read.entries,topic->ForumTopicScreens.closedToUs(groupId,topic),closed)",
                      "showPlaces(context,group,places,read.tiles,then)");
        assertInOrder(bare(body(picker, "private static void openChat(")),
                      "if(chat.place!=null){ForumTopicScreens.openPlace(context,"
                      + "chat.id.substring(AirRepository.GROUP_PREFIX.length()),chat.place,chat.placeTitle);",
                      "GroupMessageListActivity.show_messagelist_for_id(");
    }

    @Test
    public void a_share_into_a_place_goes_there_and_a_text_opens_there()
    {
        final String share = read(JAVA + "ShareActivity.java");
        // To one group with topics as to one chat, files too: none of it goes as to several chats (section 7).
        assertInOrder(bare(body(share, "private void shareTo(")),
                      "if((chats.size()==1)&&((comment==null)||comment.trim().isEmpty())&&",
                      "caseGROUP:sharePlace=chat.place;deliverTo(2,");
        assertFalse(bare(share).contains("intoPlace"));
        assertInOrder(bare(body(share, "void handleSendTextToGroup(")),
                      "GroupMessageListActivity.show_messagelist_for_id(this,group_id,sharedText,sharePlace);");
        assertInOrder(bare(body(share, "void handleSendMultipleTextToGroup(")),
                      "GroupMessageListActivity.show_messagelist_for_id(this,group_id,sharedText,sharePlace);");
        assertInOrder(bare(body(share, "private void handleShare(")), "sharePlace=null;");
        final String open = bare(body(read(JAVA + "GroupMessageListActivity.java"),
                                      "static void show_messagelist_for_id(Context c, String id, String fill_out_text,"
                                      + " @Nullable ForumTopicPlace place)"));
        assertInOrder(open, "if((place==null)&&ForumTopicScreens.opensOnList(c,id,fill_out_text))",
                      "intent.putExtra(ForumTopicPlace.EXTRA,ForumTopicScreens.sharedPlace(id,fill_out_text,place));");
    }

    /**
     * Section 7: files shared to one group with topics go as to one chat, into the place chosen for it: a file after
     * the question of a send of more than 15 minutes, photos and videos through the preview of one chat, its caption
     * and Group with them, and the place opens, as with a text. The place is the one this share chose, whatever share
     * comes while its files are opened or its preview is open. Before, they went at once, as to several chats.
     */
    @Test
    public void files_shared_into_a_place_go_through_the_preview_of_one_chat_and_open_it()
    {
        final String share = bare(read(JAVA + "ShareActivity.java"));
        final String opens = "GroupMessageListActivity.show_messagelist_for_id(this,id,null,place);";
        final String one = body(share, "voidhandleSendImage(Intentintent,Stringid,inttype)");
        assertTrue(one, one.startsWith("{finalForumTopicPlaceplace=sharePlace;"));
        assertInOrder(one, "if(held.uris.isEmpty()){openChosen(id,type,place);this.finish();return;}",
                      "add_attachment_ngc(this,intent_fixup,intent,id,false,topicOf(place));"
                      + "KhandaqSounds.messageSent();" + opens);
        final String many = body(share, "voidhandleSendMultipleImages(Intentintent,Stringid,inttype)");
        assertTrue(many, many.startsWith("{finalForumTopicPlaceplace=sharePlace;"));
        assertInOrder(many, "if(openPreview(imageUris,id,type,place)){return;}",
                      "holdThen(imageUris,id,place,held->sendShared(held,id,type,place));");
        assertInOrder(body(share, "privatebooleanopenPreview("),
                      "previewChatId=id;previewChatType=type;previewPlace=place;",
                      "previewChatId=null;previewPlace=null;returnfalse;");
        assertInOrder(body(share, "privatevoidonPreviewResult("),
                      "finalForumTopicPlaceplace=previewPlace;previewPlace=null;previewChatId=null;",
                      "holdThen(uris,id,place,held->sendPreviewed(id,type,place,data,held));");
        assertInOrder(body(share, "privatevoidsendPreviewed("),
                      "if(held.uris.isEmpty()){openChosen(id,type,place);finishUnlessNewerShare();return;}",
                      "MediaSendPreviewHelper.handlePreviewResult(this,data,MediaSendPreviewHelper.TARGET_GROUP,-1,id,"
                      + "false,topicOf(place),()->GroupMessageListActivity.show_messagelist_for_id(this,id,null,"
                      + "place),held::release,this::finishUnlessNewerShare);");
        assertInOrder(body(share, "privatevoidsendShared("),
                      "MediaSendPreviewHelper.dispatchAttachments(this,shared,MediaSendPreviewHelper.TARGET_GROUP,-1,"
                      + "id,false,null,topicOf(place));" + opens);
        assertInOrder(body(share, "privatevoidopenChosen("), opens);
        // Every group a share of files opens is on the place chosen for it.
        assertEquals(0, occurrences(share, "show_messagelist_for_id(this,id,null);"));
        assertEquals("{return(place==null)?null:place.topic;}", body(share, "staticStringtopicOf("));
    }

    /**
     * Section 7 and 12.4: the topic of the place a share chose goes with its files, the id of each carrying it, and
     * with their caption, the caption of files all refused too. A send of the screen of the group goes into the place
     * on screen, as before, and one the question of a long send sends to a person instead carries no topic.
     */
    @Test
    public void the_topic_of_a_share_goes_with_its_files_and_their_caption()
    {
        final String media = bare(read(JAVA + "MediaSendPreviewHelper.java"));
        assertInOrder(body(media, "staticvoidhandlePreviewResult(finalActivityactivity,finalIntentdata,"
                                  + "finalStringtarget,finallongfriendnum,finalStringgroupId,"
                                  + "finalbooleanactivityPeer,@NullablefinalStringtopic,"),
                      "if(!TARGET_GROUP.equals(target)){OutgoingMedia.sendingAsFiles(asFiles,()->{sendConfirmedMedia("
                      + "activity,uris,caption,target,friendnum,groupId,activityPeer,grouped,null);});",
                      "publicvoidtoGroup(){went=true;OutgoingMedia.sendingAsFiles(asFiles,()->{sendConfirmedMedia("
                      + "activity,uris,caption,target,friendnum,groupId,activityPeer,grouped,topic);});",
                      "sendConfirmedMedia(activity,uris,caption,TARGET_FRIEND,friendNumber,null,false,grouped,"
                      + "null);");
        assertTrue(media.contains("{handlePreviewResult(activity,data,target,friendnum,groupId,activityPeer,null,"
                                  + "null,null,null);}"));
        assertInOrder(body(media, "staticvoidsendConfirmedMedia("),
                      "elseif(captionText!=null){sendGroupCaption(context,groupId,captionText,0L,"
                      + "activityPeer?HelperFileReply.topicForGroupSend(groupId):topic);return;}",
                      "OutgoingAttachmentQueue.enqueueGroupUris(context,groupUris,groupId,activityPeer,captionText,"
                      + "MediaAlbumSend.planFor(context,groupUris,captionText,grouped),null,topic);return;}",
                      "dispatchAttachments(context,sendable,target,friendnum,groupId,activityPeer,album,null);");
        assertInOrder(body(media, "publicstaticvoiddispatchAttachments(finalContextcontext,finalList<Uri>uris,"
                                  + "finalStringtarget,finallongfriendnum,finalStringgroupId,"
                                  + "finalbooleanactivityPeer,finalMediaAlbum.Planalbum,@NullablefinalStringtopic)"),
                      "if(TARGET_GROUP.equals(target)){OutgoingAttachmentQueue.enqueueGroupUris(context,sendable,"
                      + "groupId,activityPeer,null,null,null,topic);return;}");
        assertTrue(media.contains("{dispatchAttachments(context,uris,target,friendnum,groupId,activityPeer,null,"
                                  + "null);}"));

        final String group = bare(read(JAVA + "GroupMessageListActivity.java"));
        assertInOrder(body(group, "staticvoidadd_attachment_ngc(Contextc,Intentdata,Intentorig_intent,"
                                  + "Stringgroupid_local,booleanactivity_group_num,@NullablefinalStringtopic)"),
                      "finalHelperFileReply.SendReplyreply=HelperFileReply.forGroupFile(groupid_local);",
                      "finalHelperFileReply.SendReplyinto_topic=newHelperFileReply.SendReply(null,topic);"
                      + "finalThreadt2=newThread()",
                      "add_outgoing_file(c,groupid_local,data.getData().toString(),fileName_,data.getData(),0,false,"
                      + "activity_group_num,false,true,into_topic);");
        assertTrue(group.contains("staticvoidadd_attachment_ngc(Contextc,Intentdata,Intentorig_intent,"
                                  + "Stringgroupid_local,booleanactivity_group_num){add_attachment_ngc(c,data,"
                                  + "orig_intent,groupid_local,activity_group_num,null);}"));
    }

    /**
     * Rule 60 and section 8: files shared into a topic closed to us since it was chosen take nothing, as a forward into
     * it: before the question of a long send, the files held for them are closed, and the place opens with "The topic
     * is closed" under its field. Whether it is closed is read off the main thread as the files are opened (holdThen,
     * TopicClosedSinceTest): the main thread holds nothing of a group whose topics changed while its screen was
     * closed. General and a group without topics are never closed.
     */
    @Test
    public void files_shared_into_a_topic_closed_since_take_nothing_and_its_place_says_so()
    {
        final String share = bare(read(JAVA + "ShareActivity.java"));
        final String closed = "if(closedSince(id,place,held)){";
        assertInOrder(body(share, "voidhandleSendImage(Intentintent,Stringid,inttype)"),
                      "holdThen(one,id,place,held->{", closed + "this.finish();return;}",
                      "GroupLongSend.sendOrAsk(this,id,one,");
        assertInOrder(body(share, "privatevoidsendShared("), closed + "this.finish();return;}",
                      "GroupLongSend.sendOrAsk(this,id,shared,");
        assertInOrder(body(share, "privatevoidsendPreviewed("), closed + "finishUnlessNewerShare();return;}",
                      "MediaSendPreviewHelper.handlePreviewResult(this,data,MediaSendPreviewHelper.TARGET_GROUP,");
        assertEquals(3, occurrences(share, "closedSince(id,place,held)"));
        assertEquals("{if(!held.placeClosed){returnfalse;}held.release();"
                     + "AirComposerNotice.sayOnReturn(getString(R.string.forum_topic_closed),false);"
                     + "GroupMessageListActivity.show_messagelist_for_id(this,id,null,place);returntrue;}",
                     body(share, "privatebooleanclosedSince("));
        ForumTopicPlaces.groupHasTopics(LESSONS_ID);
        assertFalse(ForumTopicScreens.closedToUs(LESSONS_ID, null));
        assertFalse(ForumTopicScreens.closedToUs(FAMILY_ID, null));
    }

    /** Rule 42: a text shared to a group with topics opens the place chosen for it, General when none was. */
    @Test
    public void a_text_shared_to_a_group_with_topics_opens_the_place_chosen_and_general_without_one()
    {
        ForumTopicPlaces.groupHasTopics(LESSONS_ID);
        assertFalse(ForumTopicScreens.opensOnList(context, LESSONS_ID, "a text"));
        assertEquals(ForumTopicRules.GENERAL, ForumTopicScreens.sharedPlace(LESSONS_ID, "a text", null));
        assertEquals(ForumTopicRules.GENERAL,
                     ForumTopicScreens.sharedPlace(LESSONS_ID, "a text", ForumTopicPlace.GENERAL));
        assertEquals(FIQH, ForumTopicScreens.sharedPlace(LESSONS_ID, "a text", ForumTopicPlace.ofTopic(FIQH)));
        assertEquals(FIQH, ForumTopicScreens.sharedPlace(LESSONS_ID, null, ForumTopicPlace.ofTopic(FIQH)));
        assertNull(ForumTopicScreens.sharedPlace(LESSONS_ID, null, null));
        // A group without topics opens as before, whatever was chosen.
        assertNull(ForumTopicScreens.sharedPlace(FAMILY_ID, "a text", ForumTopicPlace.ofTopic(FIQH)));
        assertNull(ForumTopicScreens.sharedPlace(FAMILY_ID, "a text", null));
    }

    // ---- parts ----

    /** How many times {@code part} stands in {@code text}. */
    private static int occurrences(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }

    private static AirForwardPicker.Choice withTopics(final AirForwardTargets.Chat... chats)
    {
        final AirForwardPicker.Choice choice = new AirForwardPicker.Choice(
                null, chat -> chat.id.equals(LESSONS) || chat.id.equals(STUDY)
                              || (chat.id.startsWith(AirRepository.GROUP_PREFIX + "000")));
        choice.fill(Arrays.asList(chats));
        return choice;
    }

    private static AirForwardTargets.Chat group(final String id, final String title, final String refusal)
    {
        return new AirForwardTargets.Chat(id, AirForwardTargets.Kind.GROUP, title, false, -1, 2L, refusal,
                                          AirForwardTargets.Gone.NONE, null);
    }

    private static AirForwardTargets.Chat person()
    {
        return new AirForwardTargets.Chat(AMINA, AirForwardTargets.Kind.PERSON, "Amina", false, -1, 3L, "",
                                          AirForwardTargets.Gone.NONE, null);
    }

    private static AirModel.Entry entry(final String id, final String title)
    {
        return new AirModel.Entry(id, AirModel.EntryKind.GROUP, title, AirModel.Reach.OWN_NODE, "",
                                  AirModel.PreviewStyle.MESSAGE, null, "", 0L, 0, 0, false, null,
                                  AirModel.Tone.index(id));
    }

    private static List<String> ids(final List<AirForwardTargets.Chat> chats)
    {
        final List<String> ids = new ArrayList<>();
        for (final AirForwardTargets.Chat chat : chats)
        {
            ids.add(chat.id);
        }
        return ids;
    }

    private static AirForwardSend.Piece file(final String line)
    {
        final AirForwardSend.Piece piece = new AirForwardSend.Piece(
                AirForwardSend.Piece.Kind.FILE, "", Collections.singletonList(new File("notes.pdf")),
                Collections.singletonList("notes.pdf"), Collections.singletonList(false));
        piece.line = line;
        return piece;
    }

    private static AirForwardSend.Piece album(final String line)
    {
        final AirForwardSend.Piece piece = new AirForwardSend.Piece(
                AirForwardSend.Piece.Kind.ALBUM, "Our trip", Arrays.asList(new File("1.jpg"), new File("2.mp4")),
                Arrays.asList("1.jpg", "2.mp4"), Arrays.asList(false, true));
        piece.line = line;
        return piece;
    }

    private static AirForwardSend.Piece circle(final String line)
    {
        final AirForwardSend.Piece piece = new AirForwardSend.Piece(
                AirForwardSend.Piece.Kind.FILE, "", Collections.singletonList(new File("circle.mp4")),
                Collections.singletonList("circle.mp4"), Collections.singletonList(true));
        piece.circle = new VideoMessages.Tag(12000, 640);
        piece.line = line;
        return piece;
    }

    /** The id a file of its own takes in a group: 32 random bytes (tox_messagev3_get_new_message_id). */
    private static String randomId()
    {
        final byte[] id = new byte[32];
        new java.security.SecureRandom().nextBytes(id);
        return ForwardLine.hex(id);
    }

    private static GroupMessage fileRow(final String groupId, final String id)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = groupId;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = id;
        m.text = "notes.pdf";
        return m;
    }

    private static GroupMessage textRow(final String groupId, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = groupId;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        m.sent_timestamp = 1766700000000L;
        m.rcvd_timestamp = m.sent_timestamp;
        return m;
    }

    private static Map<String, JsonObject> fileVectors() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonObject all = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                                                                 StandardCharsets.UTF_8)).getAsJsonObject();
        final Map<String, JsonObject> byId = new HashMap<>();
        for (final JsonElement one : all.getAsJsonArray("fileIds"))
        {
            byId.put(one.getAsJsonObject().get("id").getAsString(), one.getAsJsonObject());
        }
        return byId;
    }

    /**
     * {@code ours} has the form of the vector: its tag (bytes 0 to 3), its flags at {@code flagsAt}, the topic it
     * stands in (none), and what a client of today reads in it, but for what is made anew.
     */
    private static void assertSameForm(final JsonObject vector, final String ours, final int flagsAt)
    {
        final String id = vector.get("id").getAsString();
        final byte[] theirs = ForwardLine.bytes(vector.get("hex").getAsString());
        final byte[] mine = ForwardLine.bytes(ours);
        assertNotNull(id, theirs);
        assertNotNull(id, mine);
        assertEquals(id, 32, mine.length);
        assertEquals(id + ": the tag", ForwardLine.hex(Arrays.copyOfRange(theirs, 0, 4)),
                     ForwardLine.hex(Arrays.copyOfRange(mine, 0, 4)));
        assertEquals(id + ": the flags", theirs[flagsAt], mine[flagsAt]);
        assertTrue(id + ": no topic in the vector", vector.getAsJsonObject("expect").get("topic").isJsonNull());
        assertNull(id + ": no topic in ours", ForumTopicRules.fileTopic(ours, true));
        assertNull(id + ": none in General either", ForumTopicRules.fileTopic(ForumTopicRules.fileIdIn(ours, null),
                                                                              true));
        final JsonObject today = vector.getAsJsonObject("expect").getAsJsonObject("today");
        final ForwardLine.Tag read = ForwardLine.read(ours);
        assertEquals(id + ": read today as", today.get("kind").getAsString(), read.kind);
        if (today.has("forwarded"))
        {
            assertEquals(id + ": forwarded", today.get("forwarded").getAsBoolean(), read.forwarded);
        }
        if ("forward".equals(read.kind))
        {
            assertEquals(id + ": the index", today.get("index").getAsInt(), read.index);
        }
    }
}
