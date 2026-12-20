package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.ContextWrapper;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextPaint;
import android.text.TextWatcher;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03 Select; design/DESIGN.md Select): the bar of the messages picked in the place of the field
 * (chat_select_bar, AirSelectBar), as iOS's ChatSelectBar: Forward and Copy, the count in the words of the list's
 * Select, a blank as wide as Copy, Delete in danger. For TalkBack each button says what it does and the count is said
 * politely as it changes; each button is a 48dp target, start and end follow the reading direction, and the count wraps
 * rather than being cut: on a phone 360 wide with the font at 1.3 its words stand whole.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirSelectBarTest
{
    private static final String RES = "src/main/res/";
    private static final String LAYOUT = RES + "layout/chat_select_bar.xml";
    private static final int PHONE_DP = 360;
    private static final float FONT_SCALE = 1.3f;

    @Test
    public void the_count_is_said_once_per_change_and_forward_copy_and_delete_wait_for_one()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final AirSelectBar bar = AirFieldHoldTest.bar(activity, picked -> "Selected: " + picked, itemId -> {
        });
        final int[] changes = {0};
        bar.count.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
            {
                changes[0]++;
            }

            @Override
            public void afterTextChanged(final Editable s)
            {
            }
        });
        bar.count(2);
        bar.count(2);
        assertEquals("Selected: 2", String.valueOf(bar.count.getText()));
        assertEquals("the same count is not said twice", 1, changes[0]);
        for (final android.view.View button : new android.view.View[]{bar.forward, bar.copy, bar.delete})
        {
            assertTrue(button.isEnabled());
        }
        bar.count(0);
        for (final android.view.View button : new android.view.View[]{bar.forward, bar.copy, bar.delete})
        {
            assertFalse(button.isEnabled());
        }
        bar.forget();
        bar.count(0);
        assertEquals("forgotten, the same count is said again", 4, changes[0]);
    }

    @Test
    public void its_buttons_are_forward_copy_and_delete_of_the_selection_bar()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final List<Integer> acted = new ArrayList<>();
        final AirSelectBar bar = AirFieldHoldTest.bar(activity, picked -> "", acted::add);
        bar.count(1);
        assertTrue(bar.forward.performClick());
        assertTrue(bar.copy.performClick());
        assertTrue(bar.delete.performClick());
        assertEquals(Arrays.asList(R.id.action_forward, R.id.action_copy, R.id.action_delete), acted);
    }

    @Test
    public void the_chat_is_found_through_the_wrappers_of_its_context_and_a_conference_is_none()
    {
        final SelectChat chat = Robolectric.buildActivity(SelectChat.class).setup().get();
        assertSame(chat, AirSelectBar.hostOf(chat));
        assertSame(chat, AirSelectBar.hostOf(new ContextWrapper(chat)));
        assertNull(AirSelectBar.hostOf(Robolectric.buildActivity(Activity.class).setup().get()));
        assertNull(AirSelectBar.hostOf(null));
        assertFalse("a conference keeps its items at the top", AirSelectBar.Host.class.isAssignableFrom(
                ConferenceMessageListActivity.class));
        assertTrue(AirSelectBar.Host.class.isAssignableFrom(MessageListActivity.class));
        assertTrue(AirSelectBar.Host.class.isAssignableFrom(GroupMessageListActivity.class));
    }

    /** DESIGN.md Select: in the order and the inks of iOS's bar, each with its words for TalkBack. */
    @Test
    public void the_bar_is_the_kits_with_words_for_talkback_48dp_targets_and_start_and_end()
    {
        final Element root = PresenceInTitleTest.xml(LAYOUT).getDocumentElement();
        assertEquals("@+id/chat_select_bar", root.getAttribute("android:id"));
        assertEquals("horizontal", root.getAttribute("android:orientation"));
        assertEquals("gone", root.getAttribute("android:visibility"));
        assertEquals("the composer's ground, no rule over it", "@drawable/air_bg_composer",
                     root.getAttribute("android:background"));
        assertEquals("@dimen/kq_size_target_android", root.getAttribute("android:minHeight"));
        assertEquals(48f, BubbleTokens.dimension("kq_size_target_android"), 0f);

        final List<String> order = new ArrayList<>();
        for (final Element child : children(root))
        {
            order.add(child.getAttribute("android:id").replace("@+id/", ""));
        }
        assertEquals(Arrays.asList("chat_select_forward", "chat_select_copy", "chat_select_count",
                                   "chat_select_balance", "chat_select_delete"), order);

        final String[][] buttons = {{"chat_select_forward", "@drawable/ic_msg_action_forward", "?attr/kqInk",
                "@string/air_msg_forward"}, {"chat_select_copy", "@drawable/ic_msg_action_copy", "?attr/kqInk",
                "@string/layout___copy"}, {"chat_select_delete", "@drawable/ic_msg_action_delete", "?attr/kqDanger",
                "@string/layout___delete"}};
        for (final String[] button : buttons)
        {
            final Element view = PresenceInTitleTest.byId(root, button[0]);
            assertEquals(button[0], "ImageButton", view.getTagName());
            assertEquals(button[0], button[1], view.getAttribute("android:src"));
            assertEquals(button[0], button[2], view.getAttribute("app:tint"));
            assertEquals(button[0] + " says what it does", button[3], view.getAttribute("android:contentDescription"));
            assertEquals(button[0], "@dimen/kq_size_target_android", view.getAttribute("android:layout_width"));
            assertEquals(button[0], "@dimen/kq_size_target_android", view.getAttribute("android:layout_height"));
            assertEquals(button[0], "@drawable/air_bg_composer_button", view.getAttribute("android:background"));
        }
        // The glyphs and words of the menu's items the buttons stand for.
        final String menu = read(RES + "menu/toolbar_message_activity.xml");
        assertTrue(menu.contains("android:icon=\"@drawable/ic_msg_action_forward\"\n"
                                 + "        android:title=\"@string/air_msg_forward\""));
        assertTrue(menu.contains("android:icon=\"@drawable/ic_msg_action_copy\"\n"
                                 + "        android:title=\"@string/layout___copy\""));
        assertTrue(menu.contains("android:icon=\"@drawable/ic_msg_action_delete\"\n"
                                 + "        android:title=\"@string/layout___delete\""));
        // Forward's arrow turns with the reading direction.
        assertTrue(read(RES + "drawable/ic_msg_action_forward.xml").contains("android:autoMirrored=\"true\""));

        final Element count = PresenceInTitleTest.byId(root, "chat_select_count");
        assertEquals("said as it changes, after what is said", "polite",
                     count.getAttribute("android:accessibilityLiveRegion"));
        assertEquals("@style/TextAppearance.KQ.Air.LabelStrong", count.getAttribute("android:textAppearance"));
        assertEquals("?attr/kqInk", count.getAttribute("android:textColor"));
        assertEquals("0dp", count.getAttribute("android:layout_width"));
        assertEquals("1", count.getAttribute("android:layout_weight"));
        assertEquals("wrap_content", count.getAttribute("android:layout_height"));
        for (final String cut : new String[]{"android:maxLines", "android:lines", "android:singleLine",
                "android:ellipsize", "android:maxWidth"})
        {
            assertFalse("the count wraps rather than being cut: " + cut, count.hasAttribute(cut));
        }
        final Element balance = PresenceInTitleTest.byId(root, "chat_select_balance");
        assertEquals("a blank twin of Copy keeps the count in the middle", "@dimen/kq_size_target_android",
                     balance.getAttribute("android:layout_width"));
        assertEquals("no", balance.getAttribute("android:importantForAccessibility"));

        // Start and end, never left and right: the bar turns over with the reading direction.
        final String layout = read(LAYOUT);
        for (final String sided : new String[]{"Left", "Right", "\"left", "\"right", "|left", "|right"})
        {
            assertFalse(sided, layout.contains(sided));
        }
        assertTrue(read("src/main/AndroidManifest.xml").contains("android:supportsRtl=\"true\""));

        // In the place of the field of both chats, after the steps of a search it stands over.
        for (final String chat : new String[]{"activity_message_list.xml", "activity_group_message_list.xml"})
        {
            final String screen = read(RES + "layout/" + chat);
            final int steps = screen.indexOf("<include layout=\"@layout/chat_search_steps\" />");
            final int select = screen.indexOf("<include layout=\"@layout/chat_select_bar\" />");
            assertTrue(chat, (steps > 0) && (select > steps));
        }
    }

    /**
     * Main's word of 20.12.2026: on a phone 360 wide with the font at 1.3 nothing is cut. Four 48 targets and the
     * bar's sides leave the count 160; in every language the app speaks, even with three figures, its words stand
     * whole (Swahili's "Vilivyochaguliwa:" is 156), on two lines at most, Russian and English on one. The count has no
     * limit of lines: a larger font wraps it further, and the bar grows with it.
     */
    @Test
    public void the_count_stands_whole_on_a_phone_360_wide_with_the_font_at_1_3()
    {
        final Element root = PresenceInTitleTest.xml(LAYOUT).getDocumentElement();
        final float target = BubbleTokens.dimension("kq_size_target_android");
        final float side = BubbleTokens.dimension(dimen(root.getAttribute("android:paddingStart")));
        final float end = BubbleTokens.dimension(dimen(root.getAttribute("android:paddingEnd")));
        // The count has no sides of its own: the buttons' glyphs stand 12 in from theirs.
        final Element countView = PresenceInTitleTest.byId(root, "chat_select_count");
        for (final String sides : new String[]{"android:padding", "android:paddingStart", "android:paddingEnd",
                "android:paddingHorizontal", "android:layout_marginStart", "android:layout_marginEnd"})
        {
            assertFalse(sides, countView.hasAttribute(sides));
        }
        final int width = (int) (PHONE_DP - side - end - 4 * target);
        assertEquals(160, width);

        final float size = BubbleTokens.dimension("kq_text_label") * FONT_SCALE;
        final Map<String, String> counts = counts();
        assertTrue(counts.size() > 30);
        // The label's face, Plex Sans SemiBold, and the system's faces after it for the letters it has not.
        final File fonts = new File(new File(RES).isDirectory() ? RES + "font" : "app/" + RES + "font");
        final TextPaint paint = paint(new File(fonts, "ibm_plex_sans_semibold.ttf"), size);
        for (final Map.Entry<String, String> entry : counts.entrySet())
        {
            final String said = entry.getValue().replace("%1$d", "999");
            assertTrue(entry.getKey() + " has letters no face here draws", draws(paint, said));
            assertTrue(entry.getKey() + " \"" + said + "\" in " + width + ": " + paint.measureText(said),
                       AirYouScreen.labelFits(said, paint, width, 2));
        }
        for (final String one : new String[]{"values", "values-ru"})
        {
            final String said = counts.get(one).replace("%1$d", "999");
            assertTrue(one + " on one line: " + paint.measureText(said), AirYouScreen.labelFits(said, paint, width, 1));
        }
    }

    private static String dimen(final String reference)
    {
        assertTrue(reference, reference.startsWith("@dimen/"));
        return reference.substring("@dimen/".length());
    }

    private static TextPaint paint(final File font, final float size)
    {
        assertTrue(font.getPath(), font.isFile());
        final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Typeface.createFromFile(font));
        paint.setTextSize(size);
        return paint;
    }

    /** Whether the font of {@code paint} has every letter of {@code text}. */
    private static boolean draws(final Paint paint, final String text)
    {
        for (int at = 0; at < text.length(); at = text.offsetByCodePoints(at, 1))
        {
            final int letter = text.codePointAt(at);
            // A joiner of Persian draws nothing of its own.
            if (!Character.isWhitespace(letter) && (Character.getType(letter) != Character.FORMAT)
                && !paint.hasGlyph(new String(Character.toChars(letter))))
            {
                return false;
            }
        }
        return true;
    }

    /** The words of the count in every language the app speaks, by the folder of its values. */
    private static Map<String, String> counts()
    {
        final Map<String, String> counts = new TreeMap<>();
        final File res = new File(new File(RES).isDirectory() ? RES : "app/" + RES);
        final Pattern pattern = Pattern.compile("<string name=\"air_chats_selected_format\"[^>]*>([^<]*)</string>");
        final File[] folders = res.listFiles((dir, name) -> name.startsWith("values"));
        assertTrue(folders != null);
        for (final File folder : folders)
        {
            final File[] files = folder.listFiles((dir, name) -> name.endsWith(".xml"));
            if (files == null)
            {
                continue;
            }
            for (final File file : files)
            {
                final Matcher found = pattern.matcher(read(RES + folder.getName() + "/" + file.getName()));
                if (found.find())
                {
                    counts.put(folder.getName(), found.group(1).replace("\\'", "'"));
                }
            }
        }
        return counts;
    }

    private static List<Element> children(final Element parent)
    {
        final List<Element> children = new ArrayList<>();
        final NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++)
        {
            if (nodes.item(i).getNodeType() == Node.ELEMENT_NODE)
            {
                children.add((Element) nodes.item(i));
            }
        }
        return children;
    }

    /** A chat screen with the bar of the messages picked, as the two chats are (SelectTakesTheFieldTest builds one). */
    public static class SelectChat extends Activity implements AirSelectBar.Host
    {
        @Override
        public void selectTakesComposer(final boolean takes)
        {
        }

        @Override
        public void selectionChanged()
        {
        }
    }
}
