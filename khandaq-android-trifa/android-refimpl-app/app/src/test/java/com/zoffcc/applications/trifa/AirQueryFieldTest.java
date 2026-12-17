package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, shared): the kit's search field (.query) as a component of its own: the pill, its glyph, its
 * words and its X from the layout (read as XML, as the other audit tests read theirs), and the X shown while there are
 * words, emptying them and giving the focus back to them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirQueryFieldTest
{
    private static final String RES = "src/main/res/";

    @Test
    public void the_field_is_the_kits_query_pill()
    {
        final String ground = PresenceInTitleTest.read(RES + "drawable/air_bg_query.xml");
        assertTrue(ground.contains("?attr/kqFieldFill"));
        assertTrue(ground.contains("@dimen/kq_radius_query_android"));
        assertEquals(25f, BubbleTokens.dimension("kq_radius_query_android"), 0f);

        final Element pill = PresenceInTitleTest.xml(RES + "layout/air_query_field.xml").getDocumentElement();
        assertEquals("@+id/air_query", pill.getAttribute("android:id"));
        assertEquals("@drawable/air_bg_query", pill.getAttribute("android:background"));
        assertEquals("@dimen/kq_size_target_android", pill.getAttribute("android:minHeight"));
        assertEquals("wrap_content", pill.getAttribute("android:layout_height"));
        assertEquals("@dimen/kq_space_12", pill.getAttribute("android:paddingStart"));

        final Element glyph = PresenceInTitleTest.byId(pill, "air_query_glyph");
        assertEquals("@drawable/kq_ic_search", glyph.getAttribute("android:src"));
        assertEquals("?attr/kqInk2", glyph.getAttribute("app:tint"));
        assertEquals("@dimen/kq_space_8", glyph.getAttribute("android:layout_marginEnd"));
        assertEquals("no", glyph.getAttribute("android:importantForAccessibility"));

        final Element words = PresenceInTitleTest.byId(pill, "air_query_input");
        assertEquals("@style/TextAppearance.KQ.Body", words.getAttribute("android:textAppearance"));
        assertEquals("?attr/kqInk", words.getAttribute("android:textColor"));
        assertEquals("?attr/kqInk2", words.getAttribute("android:textColorHint"));
        assertEquals("@null", words.getAttribute("android:background"));
        assertEquals("@dimen/kq_size_target_android", words.getAttribute("android:minHeight"));
        assertEquals("viewStart", words.getAttribute("android:textAlignment"));
        assertEquals("actionSearch|flagNoPersonalizedLearning", words.getAttribute("android:imeOptions"));

        final Element clear = PresenceInTitleTest.byId(pill, "air_query_clear");
        assertEquals("@dimen/kq_size_target_android", clear.getAttribute("android:layout_width"));
        assertEquals("@dimen/kq_size_target_android", clear.getAttribute("android:layout_height"));
        assertEquals("@drawable/kq_ic_x", clear.getAttribute("android:src"));
        assertEquals("@string/air_clear", clear.getAttribute("android:contentDescription"));
        assertEquals("invisible", clear.getAttribute("android:visibility"));
        // The glyph of the X is the small icon, 16, in its 48: (48 - 16) / 2 round it.
        assertEquals("@dimen/kq_space_16", clear.getAttribute("android:padding"));
        assertEquals(16f, BubbleTokens.dimension("kq_size_icon_small"), 0f);
    }

    @Test
    public void a_glyph_of_the_screens_stands_while_there_are_no_words_and_the_x_takes_its_place()
    {
        // KHANDAQ (redesign v2, C02): the chat list's Scan QR at the end of the field.
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        final LinearLayout pill = new LinearLayout(screen);
        final EditText words = new EditText(screen);
        words.setId(R.id.air_query_input);
        pill.addView(words);
        final ImageButton x = new ImageButton(screen);
        x.setId(R.id.air_query_clear);
        pill.addView(x);
        final ImageButton glyph = new ImageButton(screen);
        glyph.setId(R.id.air_query_action);
        glyph.setVisibility(View.GONE);
        pill.addView(glyph);
        screen.setContentView(pill);

        final AirQueryField field = AirQueryField.bind(pill);
        // Without a glyph set, the field is as before: the X keeps its room, the glyph stays away.
        assertEquals(View.INVISIBLE, field.clear.getVisibility());
        assertEquals(View.GONE, glyph.getVisibility());
        final int[] taps = {0};
        field.action(android.R.drawable.ic_menu_camera, android.R.string.ok, () -> taps[0]++);
        assertEquals(View.VISIBLE, glyph.getVisibility());
        assertEquals(View.GONE, field.clear.getVisibility());
        assertEquals(screen.getString(android.R.string.ok), glyph.getContentDescription().toString());
        glyph.performClick();
        assertEquals(1, taps[0]);

        words.setText("72A");
        assertEquals(View.GONE, glyph.getVisibility());
        assertEquals(View.VISIBLE, field.clear.getVisibility());
        field.clear.performClick();
        assertEquals(View.VISIBLE, glyph.getVisibility());
        assertEquals(View.GONE, field.clear.getVisibility());
    }

    @Test
    public void the_x_shows_with_words_and_empties_them()
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        final LinearLayout pill = new LinearLayout(screen);
        final EditText words = new EditText(screen);
        words.setId(R.id.air_query_input);
        pill.addView(words);
        final ImageButton x = new ImageButton(screen);
        x.setId(R.id.air_query_clear);
        pill.addView(x);
        screen.setContentView(pill);

        final AirQueryField field = AirQueryField.bind(pill);
        assertEquals(pill, field.root);
        assertEquals(View.INVISIBLE, field.clear.getVisibility());

        final StringBuilder seen = new StringBuilder();
        words.addTextChangedListener(new android.text.TextWatcher()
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
            public void afterTextChanged(final android.text.Editable s)
            {
                seen.append('[').append(s).append(']');
            }
        });
        words.setText("Ami");
        assertEquals(View.VISIBLE, field.clear.getVisibility());

        field.clear.performClick();
        assertEquals("", words.getText().toString());
        assertEquals(View.INVISIBLE, field.clear.getVisibility());
        assertTrue(words.hasFocus());
        // The screen's own listener hears the words go, so its search shows the whole list again.
        assertEquals("[Ami][]", seen.toString());
    }
}
