package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 5 and 12.8 rules 33 and 34), over the app's sources: every
 * row of a group is stored with its place (ForumTopicPlaces.beforeInsert right before each insert of GroupMessage, with
 * nothing that decides the place set between them), and no statement moves a row to another topic after; the search
 * of the chats finds a text by its words and never by its block alone; the run of an author reads a large emoji after
 * the block, as the bubble draws it; and a profile reads the groups with topics as it opens, before a row of it is
 * stored (task 48).
 */
public class ForumTopicWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PLACE = "ForumTopicPlaces.beforeInsert(m);";
    /** What decides where a row stands (ForumTopicPlaces.placeOf). */
    private static final Pattern DECIDES = Pattern.compile(
            "\\bm\\.(text|msg_id_hash|TRIFA_MESSAGE_TYPE|private_message|group_identifier|tox_group_peer_pubkey"
            + "|sent_timestamp|rcvd_timestamp|TRIFA_SYNC_TYPE|direction|begin_caption)\\s*=[^=]");
    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): the loop of the search of the chats over the rows of groups as each
     * whole stands among them, that query alone in GroupWholeShown.found; a line may break where a call begins.
     */
    private static final String WHOLES_FOUND = "for \\(final GroupMessage message : GroupWholeShown\\.found\\("
            + "TrifaToxService\\.orma\\.selectFromGroupMessage\\(\\)\\s*\\.textLike\\(pattern\\)\\s*"
            + "\\.orderBySent_timestampDesc\\(\\)\\s*\\.limit\\(MESSAGE_HITS_MAX\\)\\s*\\.toList\\(\\),"
            + "\\s*pattern\\)\\)";

    private static List<File> mainSources()
    {
        final List<File> files = new ArrayList<>();
        javaFiles(new File("src/main/java"), files);
        assertTrue(files.size() > 300);
        return files;
    }

    private static void javaFiles(final File dir, final List<File> out)
    {
        final File[] children = dir.listFiles();
        if (children == null)
        {
            return;
        }
        for (final File child : children)
        {
            if (child.isDirectory())
            {
                javaFiles(child, out);
            }
            else if (child.getName().endsWith(".java"))
            {
                out.add(child);
            }
        }
    }

    private static int lineAt(final String text, final int at)
    {
        return text.substring(0, at).split("\n", -1).length;
    }

    @Test
    public void every_row_of_a_group_is_stored_with_its_place_and_nothing_that_decides_it_changes_after()
    {
        final List<String> sites = new ArrayList<>();
        for (final File file : mainSources())
        {
            if (file.getParentFile().getName().equals("sorm"))
            {
                continue;
            }
            final String text = BubbleTokens.read(file.getPath());
            final Matcher insert = Pattern.compile("\\.insertIntoGroupMessage\\(").matcher(text);
            while (insert.find())
            {
                final String where = file.getName() + ":" + lineAt(text, insert.start());
                sites.add(where);
                assertTrue(where + " stores m", text.startsWith(".insertIntoGroupMessage(m)", insert.start()));
                final int placed = text.lastIndexOf(PLACE, insert.start());
                assertTrue(where + " puts the place first", placed >= 0);
                final String between = text.substring(placed + PLACE.length(), insert.start());
                // KHANDAQ (GRP-16, 12.15): with the read of a row of the place on screen between them, which sets no
                // more than whether it is new (ForumTopicScreenWiringTest).
                assertTrue(where + ": " + between, lineAt(text, insert.start()) - lineAt(text, placed) <= 12);
                assertFalse(where + ": " + between, between.contains("insertIntoGroupMessage("));
                final Matcher decides = DECIDES.matcher(between);
                assertFalse(where + " sets what decides the place after it: " + (decides.find() ? decides.group()
                                                                                                : ""),
                            DECIDES.matcher(between).find());
            }
        }
        // HelperGroup.insert_into_group_message_db, whichever way a row comes, and the two of AndroidBackupImport.
        assertEquals(sites.toString(), 3, sites.size());
        assertEquals(sites.toString(), 2, sites.stream().filter(s -> s.startsWith("AndroidBackupImport.java:"))
                .count());
        assertEquals(sites.toString(), 1, sites.stream().filter(s -> s.startsWith("HelperGroup.java:")).count());
        final String helper = ChatPinsTest.body(BubbleTokens.read(TRIFA + "HelperGroup.java"),
                                                "static long insert_into_group_message_db(final GroupMessage m,");
        ChatPinsTest.assertInOrder(helper, "GroupLiveSignature.beforeInsert(", PLACE, "GroupHiddenMembers.hides(m)",
                                   "orma.insertIntoGroupMessage(m)");
    }

    /** Rule 34: a row's place is put once; no statement of the app sets it again. */
    @Test
    public void nothing_moves_a_row_to_another_topic()
    {
        final Pattern sets = Pattern.compile("\\.forum_topic\\s*\\(|\\.forum_topic\\s*=[^=]|forum_topic\\s*=\\s*\\?");
        final List<String> found = new ArrayList<>();
        for (final File file : mainSources())
        {
            if (file.getParentFile().getName().equals("sorm"))
            {
                continue;
            }
            final String text = BubbleTokens.read(file.getPath());
            final Matcher one = sets.matcher(text);
            while (one.find())
            {
                found.add(file.getName() + ":" + lineAt(text, one.start()) + " " + one.group());
            }
        }
        assertEquals(found.toString(), 2, found.size());
        for (final String one : found)
        {
            assertTrue(one, one.startsWith("ForumTopicPlaces.java:"));
        }
    }

    @Test
    public void the_search_of_the_chats_finds_no_text_by_its_block_alone()
    {
        final String find = ChatPinsTest.body(BubbleTokens.read(TRIFA + "AirRepository.java"),
                                              "private static List<AirModel.MessageHit> findMessages(final String needle)");
        final Matcher loops = Pattern.compile("for \\(final (Message|GroupMessage) message : TrifaToxService\\.orma"
                                              + "\\.selectFrom(Message|GroupMessage)\\(\\)\\.textLike\\(pattern\\)|"
                                              + WHOLES_FOUND)
                .matcher(find);
        final List<Integer> starts = new ArrayList<>();
        while (loops.find())
        {
            starts.add(loops.start());
        }
        assertEquals(2, starts.size());
        for (int i = 0; i < starts.size(); i++)
        {
            final String loop = find.substring(starts.get(i), (i + 1 < starts.size()) ? starts.get(i + 1)
                                                                                         : find.length());
            // A hit found by the block alone is left out before it is kept.
            final Matcher skip = Pattern.compile("if \\(!ForumTopicRules\\.findsOutsideBlock\\(message\\.text, "
                                                 + "needle\\)\\)\\s*\\{\\s*continue;\\s*\\}").matcher(loop);
            assertTrue(loop, skip.find());
            final int kept = loop.indexOf("found.add(");
            assertTrue(loop, (kept > 0) && (skip.end() < kept));
        }
    }

    /**
     * Rule 10 (docs/CHAT-SEARCH.md section 2, rule 2, for both searches): the search of the chats finds no event of a
     * topic taken, a line of the service, and one not taken by the sentence it shows alone, never by its head.
     */
    @Test
    public void the_search_of_the_chats_finds_no_event_taken_and_one_not_taken_by_its_sentence()
    {
        final String find = ChatPinsTest.body(BubbleTokens.read(TRIFA + "AirRepository.java"),
                                              "private static List<AirModel.MessageHit> findMessages(");
        final Matcher groups = Pattern.compile("for \\(final GroupMessage message : TrifaToxService\\.orma|"
                                               + WHOLES_FOUND).matcher(find);
        assertTrue(find, groups.find() && (groups.start() > 0));
        final String loop = find.substring(groups.start());
        final Matcher skip = Pattern.compile("if \\(message\\.forum_topic_taken\\s*\\|\\|\\s*!ForumTopicRules"
                                             + "\\.findsEventBySentence\\(message\\.text, needle\\)\\)\\s*\\{\\s*"
                                             + "continue;\\s*\\}").matcher(loop);
        assertTrue(loop, skip.find());
        final int kept = loop.indexOf("found.add(");
        assertTrue(loop, (kept > 0) && (skip.end() < kept));
    }

    @Test
    public void the_run_of_an_author_reads_a_large_emoji_after_the_block()
    {
        final String run = ChatPinsTest.body(BubbleTokens.read(TRIFA + "AirTranscript.java"),
                                             "static AirConversationModel.RunKey groupRunKey(final GroupMessage m)");
        assertTrue(run, Pattern.compile("isLargeEmoji\\(\\s*KhandaqEmojiShown\\.drawn\\(ForumTopicRules\\.withoutBlock"
                                        + "\\(m\\.text\\)\\)\\)").matcher(run).find());
    }

    /**
     * Task 48: the groups with topics are read as a profile opens, right after its database (ProfileStore.open, an
     * import of a backup too), and so before toxcore or an import stores a row of it.
     */
    @Test
    public void a_profile_reads_its_groups_with_topics_as_it_opens()
    {
        final String open = ChatPinsTest.body(BubbleTokens.read(TRIFA + "MainActivity.java"),
                                              "static void open_profile_database(final String dbs_path,");
        ChatPinsTest.assertInOrder(open, "orma = OrmaDatabase_wrapper(", "ForumTopicPlaces.readGroupsWithTopics();");
        final List<String> reads = new ArrayList<>();
        for (final File file : mainSources())
        {
            final String text = BubbleTokens.read(file.getPath());
            final Matcher one = Pattern.compile("ForumTopicPlaces\\.readGroupsWithTopics\\(\\)").matcher(text);
            while (one.find())
            {
                reads.add(file.getName() + ":" + lineAt(text, one.start()));
            }
        }
        assertEquals(reads.toString(), 1, reads.size());
        assertTrue(BubbleTokens.read(TRIFA + "ProfileStore.java")
                           .contains("opener = MainActivity::open_profile_database;"));
    }
}
