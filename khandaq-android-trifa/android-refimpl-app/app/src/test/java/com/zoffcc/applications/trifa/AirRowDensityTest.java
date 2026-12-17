package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.widget.TextViewCompat;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Chat list"): a row of the list drawn in each density. At the usual
 * text size the compact row is 56dp and the regular one 77dp (68dp before the redesign v2); at the system's largest text both grow with their two
 * lines (KqTypeScale.rowPx) and clip none of them. Unit tests run without the app's resources, so the row is
 * air_row.xml's two lines built here at the sizes the layout names (the_row_of_the_layout_is_the_one_drawn_here);
 * AirAdapter.showDensity is the app's own. KHANDAQ_SHOTS, when set, is the folder the pictures go to.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w360dp-h740dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirRowDensityTest
{
    private static final int WIDTH_DP = 360;

    @After
    public void tearDown()
    {
        RuntimeEnvironment.setFontScale(1f);
    }

    @Test
    public void the_row_of_the_layout_is_the_one_drawn_here()
    {
        final String layout = BubbleTokens.read("src/main/res/layout/air_row.xml");
        assertTrue(layout.contains("android:minHeight=\"@dimen/kq_size_row_phone\""));
        final String lines = layout.substring(layout.indexOf("android:id=\"@+id/air_row_lines\""),
                                              layout.indexOf("android:id=\"@+id/air_row_name\""));
        assertTrue(lines, lines.contains("android:paddingTop=\"@dimen/kq_space_10\"")
                          && lines.contains("android:paddingBottom=\"@dimen/kq_space_10\""));
        assertTrue(layout.contains("android:textAppearance=\"@style/TextAppearance.KQ.Air.BodyStrong\""));
        assertTrue(layout.contains("android:textAppearance=\"@style/TextAppearance.KQ.Air.LabelRegular\""));
        // The two lines of KqTypeScale.ROW_LINES are those of the body and the label.
        assertEquals("16sp", BubbleTokens.values("values/kq_dimens.xml").get("kq_text_body"));
        assertEquals("21.6sp", BubbleTokens.values("values/kq_dimens.xml").get("kq_line_body"));
        assertEquals("15sp", BubbleTokens.values("values/kq_dimens.xml").get("kq_text_label"));
        assertEquals("20.4sp", BubbleTokens.values("values/kq_dimens.xml").get("kq_line_label"));
        assertEquals("56dp", BubbleTokens.values("values/kq_dimens.xml").get("kq_size_row_phone_compact"));
    }

    @Test
    public void at_the_usual_text_size_a_compact_row_is_56_and_a_regular_one_77() throws Exception
    {
        final float density = density();
        final Bitmap compact = drawn(AppearanceDocument.DENSITY_COMPACT, "compact-100");
        final Bitmap regular = drawn(AppearanceDocument.DENSITY_REGULAR, "regular-100");
        assertEquals(Math.round(56f * density), compact.getHeight());
        assertEquals(Math.round(77f * density), regular.getHeight());
        assertInkInside(compact);
        assertInkInside(regular);
    }

    @Test
    public void at_the_largest_text_size_the_rows_grow_with_their_lines_and_clip_none() throws Exception
    {
        RuntimeEnvironment.setFontScale(2f);
        final float density = density();
        for (final String each : new String[]{AppearanceDocument.DENSITY_COMPACT, AppearanceDocument.DENSITY_REGULAR})
        {
            final boolean compact = AppearanceDocument.DENSITY_COMPACT.equals(each);
            final Context context = context();
            final View row = row(context, each);
            final float least = AirAdapter.rowDp(context.getResources(), compact);
            assertTrue(each + " grows: " + least, least > (compact ? 56f : 77f) + 16f);
            assertEquals(each, Math.round(least * density), row.getHeight());
            final View lines = row.findViewById(R.id.air_row_lines);
            assertTrue(each + ": its lines fit", lines.getTop() >= 0 && lines.getBottom() <= row.getHeight());
            assertInkInside(drawn(each, each + "-200"));
        }
    }

    @Test
    public void the_least_height_is_the_rule_of_the_tokens_at_the_scale_of_the_body_text()
    {
        RuntimeEnvironment.setFontScale(1.3f);
        final Resources res = context().getResources();
        final float scale = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, res.getDisplayMetrics())
                            / (16f * density());
        assertTrue("scaled: " + scale, scale > 1.1f);
        assertEquals(KqTypeScale.rowPx(56f, KqTypeScale.ROW_LINES, 1f, scale, KqTypeScale.Spacing.NORMAL),
                     AirAdapter.rowDp(res, true), 0.01f);
        assertEquals(KqTypeScale.rowPx(77f, KqTypeScale.ROW_LINES, 1f, scale, KqTypeScale.Spacing.NORMAL),
                     AirAdapter.rowDp(res, false), 0.01f);
    }

    private static float density()
    {
        return ApplicationProvider.getApplicationContext().getResources().getDisplayMetrics().density;
    }

    /** The app's context with the dimensions of kq_dimens.xml, which the unit tests do not have as resources. */
    private static Context context()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources real = base.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public float getDimension(final int id)
            {
                final String name = BubbleTokens.name(R.dimen.class, id);
                if (name == null)
                {
                    return super.getDimension(id);
                }
                final String value = BubbleTokens.values("values/kq_dimens.xml").get(name);
                final float number = Float.parseFloat(value.replaceAll("[a-z]+$", ""));
                return TypedValue.applyDimension(value.endsWith("sp") ? TypedValue.COMPLEX_UNIT_SP
                                                                      : TypedValue.COMPLEX_UNIT_DIP,
                                                  number, getDisplayMetrics());
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return BubbleTokens.name(R.dimen.class, id) == null ? super.getDimensionPixelSize(id)
                                                                    : Math.round(getDimension(id));
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    /** A line of the row: its size and line in sp, as the layout's text appearance gives them. */
    private static TextView line(final Context context, final float sp, final float lineSp, final String words)
    {
        final TextView text = new TextView(context);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        TextViewCompat.setLineHeight(text, Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, lineSp, context.getResources().getDisplayMetrics())));
        text.setIncludeFontPadding(true);
        text.setSingleLine(true);
        text.setTextColor(Color.BLACK);
        text.setText(words);
        return text;
    }

    /** The row's two lines in its frame, in a density, laid out at the phone's width. */
    private static View row(final Context context, final String density)
    {
        final FrameLayout row = new FrameLayout(context);
        final LinearLayout lines = new LinearLayout(context);
        lines.setId(R.id.air_row_lines);
        lines.setOrientation(LinearLayout.VERTICAL);
        final int ten = context.getResources().getDimensionPixelSize(R.dimen.kq_space_10);
        lines.setPaddingRelative(0, ten, 0, ten);
        lines.addView(line(context, KqTypeScale.ROW_LINES[0][0], KqTypeScale.ROW_LINES[0][1], "Aisha Rahman"));
        lines.addView(line(context, KqTypeScale.ROW_LINES[1][0], KqTypeScale.ROW_LINES[1][1],
                           "See you after the prayer, in sha Allah, at the usual place by the river"));
        final FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL);
        // air_text_start (76dp) and kq_space_16, as the layout has them.
        params.setMarginStart(Math.round(76 * context.getResources().getDisplayMetrics().density));
        params.setMarginEnd(Math.round(16 * context.getResources().getDisplayMetrics().density));
        row.addView(lines, params);
        AirAdapter.showDensity(row, density);
        final int width = Math.round(WIDTH_DP * density());
        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, row.getMeasuredWidth(), row.getMeasuredHeight());
        return row;
    }

    private static Bitmap drawn(final String density, final String name) throws Exception
    {
        final View row = row(context(), density);
        final Bitmap bitmap = Bitmap.createBitmap(row.getWidth(), row.getHeight(), Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        row.draw(canvas);
        final String folder = System.getenv("KHANDAQ_SHOTS");
        if (folder != null && !folder.isEmpty())
        {
            final File file = new File(folder, "air-row-" + name + ".png");
            assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
            try (FileOutputStream out = new FileOutputStream(file))
            {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
        }
        return bitmap;
    }

    /** Ink on the row, and none of it on its top or bottom edge: nothing is cut there. */
    private static void assertInkInside(final Bitmap picture)
    {
        int top = -1;
        int bottom = -1;
        for (int y = 0; y < picture.getHeight(); y++)
        {
            for (int x = 0; x < picture.getWidth(); x++)
            {
                final int pixel = picture.getPixel(x, y);
                if (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel) < 3 * 200)
                {
                    top = top < 0 ? y : top;
                    bottom = y;
                    break;
                }
            }
        }
        assertTrue("ink", top >= 0);
        assertTrue("ink from " + top + " to " + bottom + " of " + picture.getHeight(),
                   top > 0 && bottom < picture.getHeight() - 1);
    }
}
