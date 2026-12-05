package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.graphics.Typeface;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): message text takes the message size, Heavier and the
 * line spacing of the open profile: its size and line (AirTranscript), its face (KqType.messageFace) and its emoji.
 * Unit tests have no app resources, so the sizes are those of the tokens and the fonts are read from res/font.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MessageTextSettingsTest
{
    /** kq_text_body and kq_line_body, 16 and 22, at a density of 2. */
    private static final float BODY = 32f;
    private static final float LINE = 44f;
    private static final float DENSITY = 2f;

    @Before
    public void setUp()
    {
        KqType.fontFolder = fonts();
        KqType.forget();
        ProfileAppearance.close();
        ProfileAppearance.open(new ProfileAppearanceTest.Row(null), null, false);
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
        KqType.forget();
        KqType.fontFolder = null;
    }

    @Test
    public void message_text_is_at_the_profiles_size_and_line_spacing()
    {
        assertEquals(1f, AirTranscript.textFactor(), 0f);
        float[] shown = AirTranscript.textMetrics(BODY, LINE, DENSITY, AirTranscript.textFactor(),
                                                  ProfileAppearance.spacing());
        assertEquals("M is the body as it was", BODY, shown[0], 0.01f);
        assertEquals(LINE, shown[1], 0.01f);

        ProfileAppearance.chooseMessageSize(1.25f);
        ProfileAppearance.chooseSpacing(KqTypeScale.Spacing.RELAXED);
        assertEquals(1.25f, AirTranscript.textFactor(), 0f);
        shown = AirTranscript.textMetrics(BODY, LINE, DENSITY, AirTranscript.textFactor(),
                                          ProfileAppearance.spacing());
        assertEquals("16 at XL is 20", 40f, shown[0], 0.01f);
        // The line of the vectors: 22 at 20 px, Relaxed, is 30.
        assertEquals(2f * KqTypeScale.linePx(22f, 16f, 20f, KqTypeScale.Spacing.RELAXED), shown[1], 0.01f);

        ProfileAppearance.chooseSpacing(KqTypeScale.Spacing.COMPACT);
        ProfileAppearance.chooseMessageSize(2f);
        // At the largest size and the system's largest scale (2 on Android) the body is 64 dp asked, 48 shown, and its
        // line shrinks with it.
        shown = AirTranscript.textMetrics(BODY * 2f, LINE * 2f, DENSITY, AirTranscript.textFactor(),
                                          ProfileAppearance.spacing());
        assertEquals(48f * DENSITY, shown[0], 0.01f);
        assertEquals(2f * KqTypeScale.linePx(22f, 16f, 48f, KqTypeScale.Spacing.COMPACT), shown[1], 0.01f);
    }

    @Test
    public void heavier_draws_message_text_one_step_heavier()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final Typeface regular = KqType.messageFace(context, KqType.REGULAR);
        assertNotNull(regular);
        assertEquals(400, regular.getWeight());
        ProfileAppearance.chooseHeavier(true);
        final Typeface heavier = KqType.messageFace(context, KqType.REGULAR);
        assertNotNull(heavier);
        assertEquals(500, heavier.getWeight());
        assertEquals("a mention at 600 stays", 600, KqType.messageFace(context, KqType.SEMIBOLD).getWeight());
        assertEquals("names and quotes keep their weight", 400, KqType.face(context, KqType.REGULAR).getWeight());
    }

    @Test
    public void the_uses_of_the_message_size_take_its_size_and_heavier()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        // The time at XL: 12.5 is 15.625, its line 16 is 20; a use keeps Normal whatever the spacing.
        ProfileAppearance.chooseMessageSize(1.25f);
        ProfileAppearance.chooseSpacing(KqTypeScale.Spacing.RELAXED);
        final float[] time = AirTranscript.textMetrics(25f, 32f, DENSITY, AirTranscript.textFactor(),
                                                       KqTypeScale.Spacing.NORMAL);
        assertEquals(31.25f, time[0], 0.01f);
        assertEquals(40f, time[1], 0.01f);
        assertEquals(400, AirTranscript.useWeight(KqType.REGULAR));
        ProfileAppearance.chooseHeavier(true);
        assertEquals(500, AirTranscript.useWeight(KqType.REGULAR));
        assertEquals("the forward line", 600, AirTranscript.useWeight(KqType.MEDIUM));
        assertEquals("names and the quote's name", 600, AirTranscript.useWeight(KqType.SEMIBOLD));
        assertEquals(500, KqType.face(context, AirTranscript.useWeight(KqType.REGULAR)).getWeight());
    }

    @Test
    public void the_old_steps_are_the_table_global_font_size_counted_in()
    {
        assertEquals(TRIFAGlobals.MESSAGE_TEXT_SIZE.length, KqTypeScale.ANDROID_STEPS_SP.length);
        for (int i = 0; i < KqTypeScale.ANDROID_STEPS_SP.length; i++)
        {
            assertEquals(TRIFAGlobals.MESSAGE_TEXT_SIZE[i], KqTypeScale.ANDROID_STEPS_SP[i]);
        }
    }

    @Test
    public void the_emoji_of_message_text_grow_with_its_size()
    {
        assertEquals("as at the old default", TRIFAGlobals.MESSAGE_EMOJI_SIZE[2],
                     ChatBubbleUiHelper.emojiSizeDp(false, 1f));
        assertEquals(TRIFAGlobals.MESSAGE_EMOJI_ONLY_EMOJI_SIZE[2], ChatBubbleUiHelper.emojiSizeDp(true, 1f));
        assertEquals(Math.round(TRIFAGlobals.MESSAGE_EMOJI_SIZE[2] * 1.25f), ChatBubbleUiHelper.emojiSizeDp(false, 1.25f));
        assertEquals(TRIFAGlobals.MESSAGE_EMOJI_ONLY_EMOJI_SIZE[2] * 2, ChatBubbleUiHelper.emojiSizeDp(true, 2f));
    }

    private static File fonts()
    {
        final File here = new File("src/main/res/font");
        return here.isDirectory() ? here : new File("app/src/main/res/font");
    }
}
