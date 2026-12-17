package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03/C06): the plate of the pinned message as the kit's pinned line (.km-pin): the pin glyph
 * and the title in the action colour, the title at 500, the words after it in the second ink on the same line, the
 * cross kept; the words under the title at the large text sizes. What the plate does (which pin, the tap, the cross)
 * is tested where it was (MessagePinsTest, AirMessageMenuWiringTest).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PinnedLineLookTest
{
    private static final String PLATE = "src/main/res/layout/air_pinned_message_bar.xml";

    @Test
    public void the_plate_is_the_kits_pinned_line()
    {
        final Element bar = PresenceInTitleTest.xml(PLATE).getDocumentElement();
        assertEquals("@dimen/kq_size_target_android", bar.getAttribute("android:minHeight"));
        assertEquals("@dimen/kq_space_12", bar.getAttribute("android:paddingStart"));

        final Element glyph = PresenceInTitleTest.byId(bar, "air_pinned_glyph");
        assertEquals("@drawable/kq_ic_pin", glyph.getAttribute("android:src"));
        assertEquals("?attr/kqAccent", glyph.getAttribute("app:tint"));
        assertEquals("@dimen/kq_size_icon_small", glyph.getAttribute("android:layout_width"));
        assertEquals("no", glyph.getAttribute("android:importantForAccessibility"));

        final Element words = PresenceInTitleTest.byId(bar, "air_pinned_words");
        assertEquals("horizontal", words.getAttribute("android:orientation"));
        final Element title = PresenceInTitleTest.byId(words, "air_pinned_title");
        assertEquals("@style/TextAppearance.KQ.Air.CaptionMedium", title.getAttribute("android:textAppearance"));
        assertEquals("?attr/kqAccent", title.getAttribute("android:textColor"));
        assertEquals("wrap_content", title.getAttribute("android:layout_width"));
        final Element text = PresenceInTitleTest.byId(words, "air_pinned_text");
        assertEquals("@style/TextAppearance.KQ.Caption", text.getAttribute("android:textAppearance"));
        assertEquals("?attr/kqInk2", text.getAttribute("android:textColor"));
        assertEquals("1", text.getAttribute("android:layout_weight"));
        assertEquals("1", text.getAttribute("android:maxLines"));

        assertEquals("@string/air_chat_unpin",
                     PresenceInTitleTest.byId(bar, "air_pinned_close").getAttribute("android:contentDescription"));
    }

    @Test
    public void at_the_large_text_sizes_the_words_stand_under_the_title()
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        final LinearLayout words = new LinearLayout(screen);
        words.setOrientation(LinearLayout.HORIZONTAL);
        final TextView text = new TextView(screen);
        words.addView(new TextView(screen));
        words.addView(text, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        AirPinnedMessageBar.arrange(words, text, true);
        assertEquals(LinearLayout.VERTICAL, words.getOrientation());
        final LinearLayout.LayoutParams under = (LinearLayout.LayoutParams) text.getLayoutParams();
        assertEquals(LinearLayout.LayoutParams.MATCH_PARENT, under.width);
        assertEquals(0f, under.weight, 0f);

        AirPinnedMessageBar.arrange(words, text, false);
        assertEquals(LinearLayout.HORIZONTAL, words.getOrientation());
        final LinearLayout.LayoutParams beside = (LinearLayout.LayoutParams) text.getLayoutParams();
        assertEquals(0, beside.width);
        assertEquals(1f, beside.weight, 0f);

        final String bind = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/AirPinnedMessageBar.java"), "static void bind("));
        assertTrue(bind.contains("arrange(bar.findViewById(R.id.air_pinned_words),text,KqInterfaceSize.systemScale("
                                 + "context.getResources())>=AirTranscript.TILE_COLUMN_FONT_SCALE);"));
    }
}
