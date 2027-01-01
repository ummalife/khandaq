package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.zoffcc.applications.sorm.FriendList;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import androidx.annotation.Nullable;
import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (inbox #172, 21.12.2026; design/DESIGN.md, "Who reacted"): in a group a chip given by three members at most
 * shows their faces after the emoji in place of the count, you first; four or more keep the count; a person's chat
 * keeps the emoji and the count and has no list of who reacted, and a long press on a chip there opens the menu of its
 * message (21.12.2026). At 1dp to 1px, the tokens read from their file.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirReactionFacesTest
{
    /** No group the tests know: its members are named by the label of their key and have no photo. */
    private static final String GROUP = "test-group";
    private static final String OWN = HelperMessageReaction.OWN_MARKER;
    private static final String A = key('A');
    private static final String B = key('B');
    private static final String C = key('C');
    private static final String D = key('D');
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private Context context;
    /** KHANDAQ (task 60): your photo as these tests give it; none unless a test says so. */
    private YourPhoto yourPhoto;

    @Before
    public void setUp()
    {
        context = appContext();
        yourPhoto = new YourPhoto();
    }

    @After
    public void tearDown()
    {
        yourPhoto.close();
    }

    /**
     * KHANDAQ (task 60): PeerPhotos as these tests want it: your photo is {@link #photo} (null: none), and there is no
     * friend and no file; a lookup runs at once on the test's thread, and its answer goes over its view at once; the
     * clock stands until {@link #later}. {@link #close} puts back what was there.
     */
    static final class YourPhoto implements PeerPhotos.Source
    {
        private final PeerPhotos.Source sourceBefore = PeerPhotos.SOURCE;
        private final Executor readerBefore = PeerPhotos.READER;
        private final Executor mainBefore = PeerPhotos.MAIN;
        private final LongSupplier clockBefore = PeerPhotos.CLOCK;
        @Nullable
        volatile ProfileTabAvatarHelper.OwnPhoto photo;
        /** How many times your photo was looked up. */
        volatile int asked;
        private volatile long now = 1_000_000L;

        YourPhoto()
        {
            PeerPhotos.SOURCE = this;
            PeerPhotos.READER = Runnable::run;
            PeerPhotos.MAIN = Runnable::run;
            PeerPhotos.CLOCK = () -> now;
            PeerPhotos.forgetAll();
        }

        /** A minute later: no answer of before is fresh any more (PeerPhotos.Kind.freshMs). */
        void later()
        {
            now += 60_000L;
        }

        /** A photo of yours in the store, signed as Air's own tile signs it. */
        static ProfileTabAvatarHelper.OwnPhoto at(final String path)
        {
            return ProfileTabAvatarHelper.OwnPhoto.of(path, 10L, 1234L, new byte[]{1, 2, 3});
        }

        @Override
        public String ownPhoto()
        {
            return null;
        }

        @Override
        public FriendList friend(final String key)
        {
            return null;
        }

        @Override
        public long size(final String path)
        {
            return 0L;
        }

        @Override
        public long modified(final String path)
        {
            return 0L;
        }

        @Override
        public ProfileTabAvatarHelper.OwnPhoto you()
        {
            asked++;
            return photo;
        }

        void close()
        {
            PeerPhotos.SOURCE = sourceBefore;
            PeerPhotos.READER = readerBefore;
            PeerPhotos.MAIN = mainBefore;
            PeerPhotos.CLOCK = clockBefore;
            PeerPhotos.forgetAll();
        }
    }

    /**
     * The app's words (GroupRelayedHistoryTest.AppStrings, a unit test has no resources of the app) with its sizes and
     * colours (BubbleTokens) and a plain ground for any of its drawables, right to left allowed.
     */
    static Context appContext()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        base.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        final Resources words = new GroupRelayedHistoryTest.AppStrings(base).getResources();
        final Context tokens = BubbleTokens.context(base, 1f, id -> new GradientDrawable());
        final Resources looks = tokens.getResources();
        final Resources both = new Resources(looks.getAssets(), looks.getDisplayMetrics(), looks.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return words.getString(id);
            }

            @Override
            public String getString(final int id, final Object... formatArgs)
            {
                return words.getString(id, formatArgs);
            }

            @Override
            public CharSequence getText(final int id)
            {
                return words.getText(id);
            }

            @Override
            public String getQuantityString(final int id, final int quantity, final Object... formatArgs)
            {
                return String.format(Locale.ROOT, englishPlural(id, quantity), formatArgs);
            }

            @Override
            public float getDimension(final int id)
            {
                return looks.getDimension(id);
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return looks.getDimensionPixelSize(id);
            }

            @Override
            public int getColor(final int id, final Theme theme)
            {
                return looks.getColor(id, theme);
            }

            @Override
            public int getInteger(final int id)
            {
                return looks.getInteger(id);
            }

            @Override
            public void getValue(final int id, final TypedValue outValue, final boolean resolveRefs)
            {
                looks.getValue(id, outValue, resolveRefs);
            }

            @Override
            public float getFloat(final int id)
            {
                return looks.getFloat(id);
            }

            @Override
            public Drawable getDrawable(final int id, final Theme theme)
            {
                return looks.getDrawable(id, theme);
            }

            @Override
            public Configuration getConfiguration()
            {
                return looks.getConfiguration();
            }
        };
        return new ContextWrapper(tokens)
        {
            @Override
            public Resources getResources()
            {
                return both;
            }
        };
    }

    /**
     * KHANDAQ (MSG-46): the app's counted words with this id in English, as res/values writes them: the form "one" for
     * 1, else "other".
     */
    static String englishPlural(final int id, final int quantity)
    {
        String name = null;
        try
        {
            for (final Field field : R.plurals.class.getFields())
            {
                if (field.getInt(null) == id)
                {
                    name = field.getName();
                }
            }
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
        assertNotNull("no plurals " + id, name);
        for (final String file : new String[]{"strings_air.xml", "strings.xml"})
        {
            final Matcher block = Pattern.compile("<plurals name=\"" + name + "\">(.*?)</plurals>", Pattern.DOTALL)
                                         .matcher(ChatPinsTest.read("src/main/res/values/" + file));
            if (block.find())
            {
                final Matcher item = Pattern.compile("<item quantity=\"" + (quantity == 1 ? "one" : "other")
                                                     + "\">([^<]*)</item>").matcher(block.group(1));
                assertTrue(name, item.find());
                return item.group(1);
            }
        }
        throw new AssertionError("no plurals " + name + " in res/values");
    }

    private static String key(final char letter)
    {
        final StringBuilder key = new StringBuilder();
        for (int i = 0; i < 64; i++)
        {
            key.append(i < 6 ? letter : '0');
        }
        return key.toString();
    }

    // ---- which chips, which faces ----

    @Test
    public void faces_show_in_a_group_on_a_chip_given_by_three_at_most()
    {
        assertFalse(AirReactionFaces.shows(null, 1));
        assertFalse(AirReactionFaces.shows("", 2));
        assertFalse(AirReactionFaces.shows(GROUP, 0));
        assertTrue(AirReactionFaces.shows(GROUP, 1));
        assertTrue(AirReactionFaces.shows(GROUP, 2));
        assertTrue(AirReactionFaces.shows(GROUP, 3));
        assertEquals(3, AirReactionFaces.MOST);
        assertFalse(AirReactionFaces.shows(GROUP, 4));
        assertFalse(AirReactionFaces.shows(GROUP, 40));
    }

    @Test
    public void you_come_first_then_the_others_in_the_order_they_reacted()
    {
        assertEquals(Arrays.asList(A, B), AirReactionFaces.facesOf(Arrays.asList(A, B)));
        assertEquals(Arrays.asList(OWN, A, B), AirReactionFaces.facesOf(Arrays.asList(A, B, OWN)));
        assertEquals(Arrays.asList(OWN, B), AirReactionFaces.facesOf(Arrays.asList(B, OWN)));
        // Three at most, a key once, no empty key.
        assertEquals(Arrays.asList(OWN, A, B), AirReactionFaces.facesOf(Arrays.asList(A, "", A, B, C, OWN)));
        assertEquals(Collections.emptyList(), AirReactionFaces.facesOf(Collections.<String>emptyList()));
    }

    @Test
    public void talkback_hears_the_emoji_and_who_gave_it()
    {
        // Each name isolated, as TalkBack hears an author (docs/NAMES.md 6.2).
        assertEquals("\uD83D\uDC4D, " + AirTranscript.spokenName("You") + ", " + AirTranscript.spokenName("Omen"),
                     AirReactionFaces.spoken("\uD83D\uDC4D", Arrays.asList("You", "Omen"), SpokenJoin.ENGLISH));
        assertEquals("\uD83D\uDC4D",
                     AirReactionFaces.spoken("\uD83D\uDC4D", Collections.<String>emptyList(), SpokenJoin.ENGLISH));
    }

    // ---- the faces ----

    private AirReactionFaces faces(final String... keys)
    {
        final AirReactionFaces faces = new AirReactionFaces(context);
        faces.show(GROUP, Arrays.asList(keys));
        return faces;
    }

    private static void layOut(final View view)
    {
        view.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }

    @Test
    public void faces_are_16_each_4_under_the_one_before_it()
    {
        final AirReactionFaces three = faces(OWN, A, B);
        layOut(three);
        assertEquals(16 + 12 + 12, three.getMeasuredWidth());
        assertEquals(16, three.getMeasuredHeight());
        for (int i = 0; i < 3; i++)
        {
            final View face = three.getChildAt(i);
            assertEquals("left of " + i, i * 12, face.getLeft());
            assertEquals(16, face.getWidth());
            assertEquals(16, face.getHeight());
        }
        // Yours as your own tile, theirs as a person's: the kit's faces.
        assertEquals(AirTileView.Kind.ME, ((AirTileView) three.getChildAt(0)).kind());
        assertEquals(AirTileView.Kind.PERSON, ((AirTileView) three.getChildAt(1)).kind());
        final AirReactionFaces one = faces(A);
        layOut(one);
        assertEquals(16, one.getMeasuredWidth());
        final AirReactionFaces none = faces();
        layOut(none);
        assertEquals(0, none.getMeasuredWidth());
    }

    /**
     * KHANDAQ (task 60; design/DESIGN.md, Tiles): your face on a chip is your photo where you set one, found off the
     * main thread (PeerPhotos) and over your tile at once the next time it is drawn; your initials once you have none.
     * A scroll binds the same chips again and again: your photo is looked up once in 3 s at most. The members, none
     * of them a contact of yours here, keep their initials.
     */
    @Test
    public void your_face_is_your_photo_where_you_set_one_and_your_initials_without()
    {
        yourPhoto.photo = YourPhoto.at("/own/me.png");
        final AirReactionFaces three = faces(OWN, A, B);
        final AirTileView yours = (AirTileView) three.getChildAt(0);
        assertEquals(AirTileView.Kind.ME, yours.kind());
        assertEquals("your face shows your initials while you have a photo", View.VISIBLE,
                     yours.photoView().getVisibility());
        for (int i = 1; i < 3; i++)
        {
            assertEquals("a member who is no contact of yours shows a photo", View.GONE,
                         ((AirTileView) three.getChildAt(i)).photoView().getVisibility());
        }
        assertEquals(View.VISIBLE, ((AirTileView) faces(OWN).getChildAt(0)).photoView().getVisibility());
        assertEquals("your photo was looked up again within 3 s", 1, yourPhoto.asked);

        yourPhoto.photo = null;
        yourPhoto.later();
        final AirTileView after = (AirTileView) faces(OWN).getChildAt(0);
        assertEquals("your face shows a photo you have removed", View.GONE, after.photoView().getVisibility());
        assertEquals(AirTileView.Kind.ME, after.kind());
        assertEquals(2, yourPhoto.asked);
    }

    @Test
    public void in_a_right_to_left_screen_the_first_face_stands_at_the_right()
    {
        final AirReactionFaces three = faces(OWN, A, B);
        three.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        layOut(three);
        assertEquals(24, three.getChildAt(0).getLeft());
        assertEquals(12, three.getChildAt(1).getLeft());
        assertEquals(0, three.getChildAt(2).getLeft());
    }

    @Test
    public void the_first_face_is_on_top_with_a_ring_of_the_ground_cut_around_it()
    {
        final AirReactionFaces two = faces(OWN, A);
        layOut(two);
        final Bitmap bitmap = Bitmap.createBitmap(two.getWidth(), two.getHeight(), Bitmap.Config.ARGB_8888);
        two.draw(new Canvas(bitmap));
        // Ours, on top, in the ground of your own tile (AirTileView.ground), whole up to its right edge.
        final int own = AirTileView.ground(context, AirTileView.Kind.ME, 0);
        assertEquals(own | 0xFF000000, bitmap.getPixel(14, 8) | 0xFF000000);
        assertEquals(255, Color.alpha(bitmap.getPixel(14, 8)));
        // The ring: what the second face had there is cut, the chip's ground shows through.
        assertEquals(0, Color.alpha(bitmap.getPixel(16, 8)));
        // Past the ring the second face is drawn whole.
        assertEquals(255, Color.alpha(bitmap.getPixel(19, 3)));
        assertEquals(255, Color.alpha(bitmap.getPixel(26, 8)));
    }

    // ---- the chips of a message ----

    private ViewGroup itemView()
    {
        final FrameLayout itemView = new FrameLayout(context);
        final AirReactionsLayout chips = new AirReactionsLayout(context);
        chips.setId(R.id.reactions_row);
        itemView.addView(chips);
        return itemView;
    }

    private static ViewGroup chipsOf(final View itemView)
    {
        return itemView.findViewById(R.id.reactions_row);
    }

    private static String reactions(final String... entries)
    {
        return "[" + String.join(",", entries) + "]";
    }

    private static String entry(final String emoji, final String... actors)
    {
        final List<String> quoted = new ArrayList<>();
        for (final String actor : actors)
        {
            quoted.add("\"" + actor + "\"");
        }
        return "{\"e\":\"" + emoji + "\",\"p\":[" + String.join(",", quoted) + "]}";
    }

    private static final String THUMB = "\uD83D\uDC4D";
    private static final String HEART = "\u2764\uFE0F";
    private static final String TIMES = "{\"e\":\"\",\"p\":[],\"t\":{\"-OWN-\":1766300000}}";

    @Test
    public void a_group_chip_given_by_three_at_most_shows_the_emoji_and_their_faces_not_the_count()
    {
        final View itemView = itemView();
        final List<String> tapped = new ArrayList<>();
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions(entry(THUMB, A, OWN), entry(HEART, A, B, C, D),
                                                                     TIMES), GROUP, tapped::add);
        final ViewGroup chips = chipsOf(itemView);
        assertEquals(View.VISIBLE, chips.getVisibility());
        assertEquals(2, chips.getChildCount());

        final LinearLayout withFaces = (LinearLayout) chips.getChildAt(0);
        final TextView words = (TextView) withFaces.getChildAt(0);
        assertEquals(THUMB, words.getText().toString());
        final AirReactionFaces faces = (AirReactionFaces) withFaces.getChildAt(1);
        assertEquals(2, faces.getChildCount());
        assertEquals(AirTileView.Kind.ME, ((AirTileView) faces.getChildAt(0)).kind());
        assertEquals(4, ((LinearLayout.LayoutParams) faces.getLayoutParams()).getMarginStart());
        // The chip is the whole: its ground, its padding and the mark of ours moved from the words to it.
        assertNull(words.getBackground());
        assertNotNull(withFaces.getBackground());
        assertEquals(Boolean.TRUE, withFaces.getTag(R.id.air_reaction_own));
        assertNull(words.getTag(R.id.air_reaction_own));
        assertEquals(10, withFaces.getPaddingStart());
        assertEquals(4, withFaces.getPaddingTop());
        assertEquals(0, words.getPaddingStart());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, words.getImportantForAccessibility());
        assertEquals("You", context.getString(R.string.air_you));
        assertEquals(THUMB + ", " + AirTranscript.spokenName("You") + ", "
                     + AirTranscript.spokenName(AirReactionWho.memberName(GROUP, A)),
                     withFaces.getContentDescription().toString());
        // As high as a chip of words alone.
        final TextView alone = new TextView(context);
        alone.setText(THUMB);
        AirTranscript.styleReactionChip(alone, true);
        layOut(alone);
        layOut(withFaces);
        assertEquals(alone.getMeasuredHeight(), withFaces.getMeasuredHeight());

        // Four or more: the count, no faces.
        final TextView counted = (TextView) chips.getChildAt(1);
        assertEquals(HEART + " 4", counted.getText().toString());
        assertEquals(Boolean.FALSE, counted.getTag(R.id.air_reaction_own));

        // A tap still toggles the reaction, a long press lists who reacted.
        withFaces.performClick();
        counted.performClick();
        assertEquals(Arrays.asList(THUMB, HEART), tapped);
        assertTrue(withFaces.isLongClickable());
        assertTrue(counted.isLongClickable());
        assertEquals("Who reacted", longPressLabel(withFaces));
        assertEquals("Who reacted", longPressLabel(counted));
    }

    @Test
    public void a_chip_of_one_member_shows_one_face_and_theirs_are_grounded_as_any_chip()
    {
        final View itemView = itemView();
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions(entry(THUMB, B)), GROUP, null);
        final LinearLayout chip = (LinearLayout) chipsOf(itemView).getChildAt(0);
        assertEquals(THUMB, ((TextView) chip.getChildAt(0)).getText().toString());
        assertEquals(1, ((AirReactionFaces) chip.getChildAt(1)).getChildCount());
        assertEquals(Boolean.FALSE, chip.getTag(R.id.air_reaction_own));
    }

    @Test
    public void a_persons_chat_keeps_the_emoji_and_the_count_and_no_list()
    {
        final View itemView = itemView();
        final List<String> tapped = new ArrayList<>();
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions(entry(THUMB, A, OWN), entry(HEART, A)),
                                                 tapped::add);
        final ViewGroup chips = chipsOf(itemView);
        assertEquals(2, chips.getChildCount());
        final TextView two = (TextView) chips.getChildAt(0);
        assertEquals(THUMB + " 2", two.getText().toString());
        assertEquals(HEART, ((TextView) chips.getChildAt(1)).getText().toString());
        // Its long press is the message's (below), so TalkBack names it as the bubble's, not "Who reacted".
        assertTrue(two.isLongClickable());
        assertNull(longPressLabel(two));
        two.performClick();
        assertEquals(Collections.singletonList(THUMB), tapped);
    }

    @Test
    public void in_a_persons_chat_a_long_press_on_a_chip_opens_the_menu_of_its_message_and_never_toggles()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final FrameLayout itemView = new FrameLayout(context);
        final LinearLayout bubble = new LinearLayout(context);
        bubble.setId(R.id.layout_message_container);
        final List<View> menus = new ArrayList<>();
        bubble.setOnLongClickListener(v -> {
            menus.add(v);
            return true;
        });
        final AirReactionsLayout chips = new AirReactionsLayout(context);
        chips.setId(R.id.reactions_row);
        bubble.addView(chips);
        itemView.addView(bubble);
        activity.setContentView(itemView);
        final List<String> tapped = new ArrayList<>();
        ChatReactionsUiHelper.bind_reactions_row(itemView, reactions(entry(THUMB, A, OWN)), tapped::add);
        shadowOf(Looper.getMainLooper()).idle();
        final View chip = chips.getChildAt(0);

        // Held past the time of a long press: the menu of the message, as a long press on its bubble, and the lift
        // after it is no tap (before, the chip took a long press as a tap and our reaction went away).
        touch(chip, MotionEvent.ACTION_DOWN);
        holdOn();
        touch(chip, MotionEvent.ACTION_UP);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(Collections.singletonList(bubble), menus);
        assertEquals(Collections.emptyList(), tapped);

        // A tap still toggles the reaction, and opens no menu.
        touch(chip, MotionEvent.ACTION_DOWN);
        touch(chip, MotionEvent.ACTION_UP);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(Collections.singletonList(THUMB), tapped);
        assertEquals(1, menus.size());
    }

    /** The finger kept where it went down past the time of a long press, the wait for a tap included. */
    private static void holdOn()
    {
        final ShadowLooper looper = shadowOf(Looper.getMainLooper());
        looper.idleFor(Duration.ofMillis(ViewConfiguration.getTapTimeout() + 10L));
        looper.idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout() + 100L));
    }

    private static void touch(final View view, final int action)
    {
        final long now = SystemClock.uptimeMillis();
        final MotionEvent event = MotionEvent.obtain(now, now, action, 1f, 1f, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    /** The words TalkBack says for a long press on {@code view}; null when it has none of its own. */
    private static String longPressLabel(final View view)
    {
        final AccessibilityNodeInfo info = view.createAccessibilityNodeInfo();
        for (final AccessibilityNodeInfo.AccessibilityAction action : info.getActionList())
        {
            if (action.getId() == AccessibilityNodeInfo.ACTION_LONG_CLICK && action.getLabel() != null)
            {
                return action.getLabel().toString();
            }
        }
        return null;
    }

    // ---- the wiring ----

    @Test
    public void every_group_message_and_album_passes_its_group_and_a_persons_chat_none()
    {
        for (final String holder : new String[]{"GroupMessageListHolder_text_incoming_not_read.java",
                                                "GroupMessageListHolder_text_outgoing_read.java",
                                                "GroupMessageListHolder_file_incoming_state_cancel.java",
                                                "GroupMessageListHolder_file_outgoing_state_cancel.java"})
        {
            assertTrue(holder, ChatPinsTest.bare(ChatPinsTest.read(JAVA + holder)).contains(
                    "bind_reactions_row(itemView,GroupHiddenMembers.shownReactions(m_react),m_react.group_identifier,"));
        }
        for (final String holder : new String[]{"MessageListHolder_text_incoming_not_read.java",
                                                "MessageListHolder_text_outgoing_read.java",
                                                "MessageListHolder_text_outgoing_not_read.java",
                                                "MessageListHolder_file_incoming_state_cancel.java",
                                                "MessageListHolder_file_outgoing_state_cancel.java"})
        {
            assertTrue(holder, ChatPinsTest.bare(ChatPinsTest.read(JAVA + holder)).contains(
                    "ChatReactionsUiHelper.bind_reactions_row(itemView,m_react.reactions,"
                    + "emoji->HelperMessageReaction.toggleOwnFriendReaction(m_react,emoji));"));
        }
        // An album: the group of its rows, and not the reactions of members hidden here. KHANDAQ (MSG-46): the line of
        // reactions of its menu reads the same reactions (MediaAlbumUi.reactionsOf).
        final String album = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "MediaAlbumUi.java"));
        assertTrue(album.contains("return((GroupMessage)row).group_identifier;"));
        assertTrue(album.contains("finalStringgroupId=groupOf(album);"));
        assertTrue(album.contains("ChatReactionsUiHelper.bind_reactions_row(itemView,reactionsOf(album),groupId,"));
        assertTrue(album.contains("reactions.add(reactionsOf(album.caption));"
                                  + "returnMediaAlbum.mergedReactions(reactions);"));
        assertTrue(album.contains("returnGroupHiddenMembers.shownReactions((GroupMessage)row);"));
        // The chips of a person's chat: those of a group without one.
        final String helper = ChatPinsTest.read(JAVA + "ChatReactionsUiHelper.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(helper, "static void bind_reactions_row(final View itemView, "
                                                               + "final String reactionsJson, final OnChipTap cb)"))
                              .contains("bind_reactions_row(itemView,reactionsJson,null,cb);"));
    }
}
