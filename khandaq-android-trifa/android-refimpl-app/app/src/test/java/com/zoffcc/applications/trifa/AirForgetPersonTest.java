package com.zoffcc.applications.trifa;

import android.app.Application;
import android.os.Looper;

import com.zoffcc.applications.sorm.FriendList;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (CNT-04): a person removed here leaves the list at once: by Remove or Block in their dossier, by Remove in
 * the menu of a row, or a contact a group's proof made (FriendListHolder.delete_friend_now, the way each goes). The
 * chat closes with the dossier still over it, so the chat never shows again for a moment; the list it comes back to
 * (Chats, Contacts) is the snapshot Air built last, which loses them on the UI thread as their row leaves the
 * database. A list whose read began before the removal, handed on or told after it, does not bring them back; one
 * read after it shows them again, as a contact added anew.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirForgetPersonTest
{
    private static final String STAYS = "B2".repeat(32);
    private static final String PANEL = "src/main/java/com/zoffcc/applications/trifa/AirChatPanel.java";
    private static final String HOLDER = "src/main/java/com/zoffcc/applications/trifa/FriendListHolder.java";

    private final List<AirRepository.Data> told = new ArrayList<>();
    private Field listener;

    @Before
    public void listen() throws Exception
    {
        listener = AirRepository.class.getDeclaredField("listener");
        listener.setAccessible(true);
        listener.set(null, new AirRepository.Listener()
        {
            @Override
            public void onAirData(final AirRepository.Data data)
            {
                told.add(data);
            }

            @Override
            public void onAirMessageHits(final String query, final List<AirModel.MessageHit> hits)
            {
            }
        });
    }

    @After
    public void stopListening() throws Exception
    {
        listener.set(null, null);
        idle();
    }

    @Test
    public void a_person_removed_here_leaves_the_list_at_once()
    {
        final String gone = "A1".repeat(32);
        AirRepository.publishBuilt(data(gone, STAYS), 1_000L);
        idle();
        assertNotNull(AirRepository.snapshot().entry(id(gone)));

        // The key as any caller has it, in either case.
        AirRepository.forgetPerson(gone.toLowerCase(Locale.ROOT), 2_000L);
        final AirRepository.Data now = AirRepository.snapshot();
        assertNull(now.entry(id(gone)));
        assertFalse(now.sources.containsKey(id(gone)));
        assertFalse(now.photos.containsKey(photo(gone)));
        // Everything else as it was.
        assertNotNull(now.entry(id(STAYS)));
        assertTrue(now.sources.containsKey(id(STAYS)));
        assertTrue(now.photos.containsKey(photo(STAYS)));
        assertTrue(now.loaded);
        assertEquals("Own label", now.selfName);
        assertEquals(1, now.requests.size());
    }

    @Test
    public void a_list_read_before_the_removal_does_not_bring_them_back()
    {
        final String gone = "C3".repeat(32);
        AirRepository.forgetPerson(gone, 2_000L);
        AirRepository.publishBuilt(data(gone, STAYS), 1_500L);
        idle();
        assertNull(AirRepository.snapshot().entry(id(gone)));
        assertNotNull(AirRepository.snapshot().entry(id(STAYS)));
        assertFalse(told.isEmpty());
        for (final AirRepository.Data data : told)
        {
            assertNull(data.entry(id(gone)));
            assertFalse(data.sources.containsKey(id(gone)));
        }
    }

    @Test
    public void a_list_told_after_the_removal_does_not_show_them()
    {
        final String gone = "D4".repeat(32);
        // Built and handed on before the removal; the UI thread hears of it only after.
        AirRepository.publishBuilt(data(gone, STAYS), 1_000L);
        AirRepository.forgetPerson(gone, 2_000L);
        idle();
        for (final AirRepository.Data data : told)
        {
            assertNull(data.entry(id(gone)));
        }
        assertNull(AirRepository.snapshot().entry(id(gone)));
    }

    @Test
    public void a_list_read_after_the_removal_shows_them_again()
    {
        final String back = "E5".repeat(32);
        AirRepository.forgetPerson(back, 2_000L);
        AirRepository.publishBuilt(data(back, STAYS), 2_500L);
        idle();
        assertNotNull(AirRepository.snapshot().entry(id(back)));
        assertNotNull(told.get(told.size() - 1).entry(id(back)));
    }

    @Test
    public void a_removal_asked_on_another_thread_is_done_on_the_ui_thread() throws InterruptedException
    {
        final String gone = "F6".repeat(32);
        AirRepository.publishBuilt(data(gone, STAYS), 1_000L);
        idle();
        final Thread other = new Thread(() -> AirRepository.forgetPerson(gone), "other");
        other.start();
        other.join();
        assertNotNull("not before the UI thread runs", AirRepository.snapshot().entry(id(gone)));
        idle();
        assertNull(AirRepository.snapshot().entry(id(gone)));
    }

    /**
     * The chat's part: Remove and Block close the chat once the contact has left the database, the dossier open over
     * it until it has gone, and a read that lands meanwhile draws nothing. The removal's part, the way every removal
     * goes: the person leaves the list's snapshot right after their row, before the list is asked to be built again.
     */
    @Test
    public void the_chat_closes_with_the_dossier_open_once_the_person_is_gone() throws Exception
    {
        final String panel = read(PANEL);
        final String remove = body(panel, "private void removeContact(final String key)");
        assertFalse(remove, remove.contains("closeDossier("));
        final int deleted = remove.indexOf("FriendListHolder.delete_friend_now(key);");
        final int finished = remove.indexOf("activity.finish();");
        assertTrue(remove, deleted >= 0 && finished > deleted);
        final String apply = body(panel, "private void apply(final Snapshot next)");
        assertTrue(apply, apply.contains("if (destroyed || next == null || activity.isFinishing())"));

        final String removal = body(read(HOLDER), "static void delete_friend_now(final String pubkey)");
        final int row = removal.indexOf("delete_friend(pubkey);");
        final int forgotten = removal.indexOf("AirRepository.forgetPerson(pubkey);");
        final int refresh = removal.indexOf("AirRepository.requestRefresh();");
        assertTrue(removal, row >= 0 && forgotten > row && refresh > forgotten);
    }

    // ---- helpers ----

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static String id(final String key)
    {
        return AirRepository.FRIEND_PREFIX + key;
    }

    private static String photo(final String key)
    {
        return key + "@7";
    }

    /** Two people with their rows, sources and photos, a request, our own name; loaded. */
    private static AirRepository.Data data(final String... keys)
    {
        final List<AirModel.Entry> entries = new ArrayList<>();
        final Map<String, AirRepository.Source> sources = new HashMap<>();
        final Map<String, ChatBubbleUiHelper.AvatarMeta> photos = new HashMap<>();
        for (final String key : keys)
        {
            entries.add(new AirModel.Entry(id(key), AirModel.EntryKind.DIRECT, "Label " + key.substring(0, 2),
                                           AirModel.Reach.away(600L), "", AirModel.PreviewStyle.MESSAGE, null, "", 0L,
                                           0, 0, false, photo(key), AirModel.Tone.index(key)));
            final FriendList friend = new FriendList();
            friend.tox_public_key_string = key;
            sources.put(id(key), new AirRepository.Source(friend, null, null));
            photos.put(photo(key), new ChatBubbleUiHelper.AvatarMeta(true, "/vfs/" + key, key + ".png", 7L));
        }
        return new AirRepository.Data(entries, Collections.singletonList(
                new AirModel.Request("ab12", "hello", "now", 1000L)), AirModel.NetworkState.DIRECT, "Own label", null,
                                      photos, sources, true, OnlineSeenBy.EVERYONE);
    }

    /** The text of a method of {@code source} from its signature to the brace that closes it, at four spaces. */
    private static String body(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final Matcher end = Pattern.compile("\n    }\n").matcher(source);
        assertTrue(signature, end.find(start));
        return source.substring(start, end.end());
    }
}
