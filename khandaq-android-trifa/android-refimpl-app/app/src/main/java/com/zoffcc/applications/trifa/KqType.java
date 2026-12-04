package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.graphics.fonts.FontStyle;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.Log;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.content.res.ResourcesCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 16, design/DESIGN.md "Appearance", the font cascade): the faces of people's words, chosen by the
 * script of the text and not by the language of the interface (KqFontCascade). Arabic in a Russian or English
 * interface is Plex Sans Arabic, not the system's; Cyrillic and Turkish letters in an Arabic interface are Plex Sans.
 *
 * Android 10 and later: one Typeface.CustomFallbackBuilder typeface per weight and order, built once ({@link #face}).
 * Android 8 and 9 have no custom fallback: a view keeps the first face of the chain, and {@link #scripted} puts a
 * span with another of our faces on the runs that face draws. Message text is never above
 * {@link #MESSAGE_MAX_DP}, whatever the system's text size ({@link #messagePx}).
 */
public final class KqType
{
    private static final String TAG = "trifa.KqType";

    public static final int REGULAR = 400;
    public static final int MEDIUM = 500;
    public static final int SEMIBOLD = 600;

    /** tokens.json type-scale.message-max-px (KqTypeTest reads it there). */
    static final float MESSAGE_MAX_DP = 48f;

    private static final int[] WEIGHTS = {REGULAR, MEDIUM, SEMIBOLD};
    static final int[] TEXT_FONTS = {
            R.font.ibm_plex_sans_regular, R.font.ibm_plex_sans_medium, R.font.ibm_plex_sans_semibold};
    static final int[] ARABIC_FONTS = {
            R.font.ibm_plex_sans_arabic_regular, R.font.ibm_plex_sans_arabic_medium,
            R.font.ibm_plex_sans_arabic_semibold};

    private static final Object LOCK = new Object();
    /** [text first: 0..2, Arabic first: 3..5] by weight; built once each. */
    private static final Typeface[] CASCADES = new Typeface[6];
    private static boolean cascadeFailed = false;
    private static Object textFamily;
    private static Object arabicFamily;
    private static volatile Coverage coverage;
    private static boolean coverageFailed = false;

    private KqType()
    {
    }

    /**
     * The face of people's words at {@code weight} (400, 500 or 600; others take the nearest below). Null only when
     * the app's own fonts cannot be read, and then the view keeps the system's face.
     */
    @Nullable
    public static Typeface face(final Context context, final int weight)
    {
        final boolean arabicFirst = arabicFirst(context);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        {
            final Typeface cascade = cascade(context.getResources(), arabicFirst, weight);
            if (cascade != null)
            {
                return cascade;
            }
        }
        return font(context, (arabicFirst ? ARABIC_FONTS : TEXT_FONTS)[slot(weight)]);
    }

    /** Puts {@link #face} on a view that shows people's words; its other style (a synthetic bold) stays. */
    public static void apply(@Nullable final TextView view, final int weight)
    {
        if (view != null)
        {
            view.setTypeface(face(view.getContext(), weight));
        }
    }

    /**
     * {@code text} as a view with {@link #face} draws it: on Android 8 and 9 with a span of another of our faces on
     * each run that face draws (a copy; the spans of {@code text} stay), elsewhere {@code text} itself.
     */
    public static CharSequence scripted(final Context context, @Nullable final CharSequence text, final int weight)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || TextUtils.isEmpty(text))
        {
            return text;
        }
        final Coverage known = coverage(context.getResources());
        if (known == null)
        {
            return text;
        }
        final List<KqFontCascade.Run> runs = KqFontCascade.runs(text, chain(context), known);
        if (runs.isEmpty())
        {
            return text;
        }
        final SpannableString out = new SpannableString(text);
        for (final KqFontCascade.Run run : runs)
        {
            out.setSpan(new AirAdapter.FaceSpan(faceOf(context, run.face, weight)), run.start, run.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }

    /**
     * One face for a span over a name inside other words: {@link #face} on Android 10 and later; on 8 and 9 the face
     * that draws the name's first letter.
     */
    @Nullable
    static Typeface faceFor(final Context context, final int weight, @Nullable final CharSequence text)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || TextUtils.isEmpty(text))
        {
            return face(context, weight);
        }
        final Coverage known = coverage(context.getResources());
        final List<KqFontCascade.Face> chain = chain(context);
        KqFontCascade.Face drawn = chain.get(0);
        for (int i = 0; known != null && i < text.length(); )
        {
            final int point = Character.codePointAt(text, i);
            if (Character.isLetter(point))
            {
                final KqFontCascade.Face face = KqFontCascade.first(chain, known, point);
                if (face != KqFontCascade.Face.SYSTEM)
                {
                    drawn = face;
                }
                break;
            }
            i += Character.charCount(point);
        }
        return faceOf(context, drawn, weight);
    }

    /** The size of message text in pixels: {@code px}, never above {@link #MESSAGE_MAX_DP}. */
    static float messagePx(final Resources res, final float px)
    {
        return cappedMessagePx(px, res.getDisplayMetrics().density);
    }

    static float cappedMessagePx(final float px, final float density)
    {
        return Math.min(px, MESSAGE_MAX_DP * density);
    }

    static boolean arabicFirst(final Context context)
    {
        return KqFontCascade.arabicFirst(AirUi.locale(context).getLanguage());
    }

    /** The chain of people's words: Plex for Arabic until the person can choose (stage 4 of task 16). */
    static List<KqFontCascade.Face> chain(final Context context)
    {
        return KqFontCascade.chain(KqFontCascade.Arabic.PLEX, AirUi.locale(context).getLanguage());
    }

    static int slot(final int weight)
    {
        return weight >= SEMIBOLD ? 2 : weight >= MEDIUM ? 1 : 0;
    }

    @Nullable
    private static Typeface faceOf(final Context context, final KqFontCascade.Face face, final int weight)
    {
        final int[] fonts = face == KqFontCascade.Face.ARABIC ? ARABIC_FONTS : TEXT_FONTS;
        return font(context, fonts[slot(weight)]);
    }

    @Nullable
    private static Typeface font(final Context context, final int id)
    {
        try
        {
            return ResourcesCompat.getFont(context, id);
        }
        catch (Resources.NotFoundException e)
        {
            Log.w(TAG, "font: " + e);
            return null;
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    @Nullable
    private static Typeface cascade(final Resources res, final boolean arabicFirst, final int weight)
    {
        final int at = (arabicFirst ? 3 : 0) + slot(weight);
        synchronized (LOCK)
        {
            if (CASCADES[at] != null || cascadeFailed)
            {
                return CASCADES[at];
            }
            try
            {
                if (textFamily == null)
                {
                    textFamily = family(res, TEXT_FONTS);
                    arabicFamily = family(res, ARABIC_FONTS);
                }
                final FontFamily text = (FontFamily) textFamily;
                final FontFamily arabic = (FontFamily) arabicFamily;
                CASCADES[at] = new Typeface.CustomFallbackBuilder(arabicFirst ? arabic : text)
                        .addCustomFallback(arabicFirst ? text : arabic)
                        .setSystemFallback("sans-serif")
                        .setStyle(new FontStyle(WEIGHTS[slot(weight)], FontStyle.FONT_SLANT_UPRIGHT))
                        .build();
            }
            catch (IOException | RuntimeException e)
            {
                // The views keep the first face of the chain, with the system's fallback after it.
                Log.w(TAG, "cascade: " + e);
                cascadeFailed = true;
            }
            return CASCADES[at];
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static FontFamily family(final Resources res, final int[] fonts) throws IOException
    {
        FontFamily.Builder builder = null;
        for (final int id : fonts)
        {
            final Font font = new Font.Builder(res, id).build();
            if (builder == null)
            {
                builder = new FontFamily.Builder(font);
            }
            else
            {
                builder.addFont(font);
            }
        }
        return builder.build();
    }

    /** The code points of our faces, read once from the regular font of each (the weights share them). */
    @Nullable
    private static Coverage coverage(final Resources res)
    {
        Coverage known = coverage;
        if (known != null)
        {
            return known;
        }
        synchronized (LOCK)
        {
            if (coverage == null && !coverageFailed)
            {
                try
                {
                    coverage = new Coverage(cmap(res, TEXT_FONTS[0]), cmap(res, ARABIC_FONTS[0]));
                }
                catch (IOException | RuntimeException e)
                {
                    Log.w(TAG, "coverage: " + e);
                    coverageFailed = true;
                }
            }
            return coverage;
        }
    }

    private static KqCmap cmap(final Resources res, final int id) throws IOException
    {
        try (InputStream in = res.openRawResource(id))
        {
            return KqCmap.read(in);
        }
    }

    static final class Coverage implements KqFontCascade.Coverage
    {
        private final KqCmap text;
        private final KqCmap arabic;

        Coverage(final KqCmap text, final KqCmap arabic)
        {
            this.text = text;
            this.arabic = arabic;
        }

        @Override
        public boolean has(final KqFontCascade.Face face, final int codePoint)
        {
            switch (face)
            {
                case TEXT:
                    return text.has(codePoint);
                case ARABIC:
                    return arabic.has(codePoint);
                case UI:
                    return KqFontCascade.uiHas(codePoint);
                default:
                    return false;
            }
        }
    }
}
