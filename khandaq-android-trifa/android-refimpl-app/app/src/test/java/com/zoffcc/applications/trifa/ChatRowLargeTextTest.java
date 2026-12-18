package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (QA on the emulator 18.12.2026; the kit's list at 200 %): with the largest text a chat's row stacks its
 * parts: the name, the time on a line of its own under it, the delivery and the last message on two lines, then the
 * flags, the pin and what is in transit at the start, the reaction, the mention and the unread count at the end.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatRowLargeTextTest
{
    @Test
    public void at_the_largest_text_a_row_stacks_its_parts_as_the_kit_s()
    {
        final Context context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 2f);
        final FrameLayout row = new FrameLayout(context);
        final LinearLayout lines = new LinearLayout(context);
        lines.setId(R.id.air_row_lines);
        lines.setOrientation(LinearLayout.VERTICAL);
        row.addView(lines);
        final LinearLayout first = new LinearLayout(context);
        final TextView name = new TextView(context);
        final TextView time = new TextView(context);
        first.addView(name);
        first.addView(time);
        final LinearLayout second = new LinearLayout(context);
        final ImageView delivery = new ImageView(context);
        final TextView preview = new TextView(context);
        final View transit = new LinearLayout(context);
        final TextView reaction = new TextView(context);
        final TextView mention = new TextView(context);
        final TextView unread = new TextView(context);
        final ImageView pin = new ImageView(context);
        for (final View part : new View[]{delivery, preview, transit, reaction, mention, unread, pin})
        {
            second.addView(part, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                               ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        lines.addView(first);
        lines.addView(second);

        AirAdapter.stackForLargeText(row, name, time, preview, new View[]{pin, transit},
                                     new View[]{reaction, mention, unread});

        assertEquals(4, lines.getChildCount());
        assertSame(first, lines.getChildAt(0));
        assertSame("the time under the name", time, lines.getChildAt(1));
        assertSame(second, lines.getChildAt(2));
        assertEquals(2, name.getMaxLines());
        assertEquals(2, preview.getMaxLines());
        assertSame(delivery, second.getChildAt(0));
        assertSame(preview, second.getChildAt(1));
        final LinearLayout flags = (LinearLayout) lines.getChildAt(3);
        assertSame(pin, flags.getChildAt(0));
        assertSame(transit, flags.getChildAt(1));
        assertEquals(1f, ((LinearLayout.LayoutParams) flags.getChildAt(2).getLayoutParams()).weight, 0f);
        assertSame(reaction, flags.getChildAt(3));
        assertSame(mention, flags.getChildAt(4));
        assertSame(unread, flags.getChildAt(5));
        // From Android's large accessibility sizes, as the other stacks of the app.
        assertEquals(1.3f, AirAdapter.LARGE_ROW_FONT_SCALE, 0f);
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirAdapter.java"))
                               .contains("if(view.getResources().getConfiguration().fontScale>=LARGE_ROW_FONT_SCALE)"));
    }
}
