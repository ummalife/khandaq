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

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.VisibleForTesting;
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
 *
 * Message text takes the faces the profile chose per script ({@link #messageFace}, {@link #messageScripted}; stage 4,
 * "Font per script"); names and quotes keep Plex, and so do our own words drawn here but in an interface language of
 * cascade.naskh-first, where they take Naskh ({@link #ownFace}, 09.12.2026); the type styles, which draw people's words
 * too, stay those of values/ there (NaskhFirstStylesTest). With the system's Latin the view takes
 * the system's interface face, which no custom fallback can put first, and the runs of Arabic script carry a span of
 * the face chosen for Arabic, on every version. Naskh is the app's own Noto Naskh Arabic: a maker's build has its
 * own Arabic face, so the system's is not Naskh everywhere.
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
    /** Noto Naskh Arabic has Regular and SemiBold; Medium takes the Regular, the nearest below. */
    static final int[] NASKH_FONTS = {
            R.font.noto_naskh_arabic_regular, R.font.noto_naskh_arabic_regular, R.font.noto_naskh_arabic_semibold};

    /**
     * Where the font files are read by their res/font names instead of the resources: the unit tests, which run
     * without the app's resources. Null in the app.
     */
    @VisibleForTesting
    static volatile File fontFolder = null;

    private static final Object LOCK = new Object();
    /** The cascade of a chain at a weight, built once each. */
    private static final Map<String, Typeface> CASCADES = new HashMap<>();
    /** FontFamily of a face up to a weight (held as Object: the class is not on Android 8 and 9). */
    private static final Map<String, Object> FAMILIES = new HashMap<>();
    /** The faces read from fontFolder, by font resource. */
    private static final Map<Integer, Typeface> FILE_FACES = new HashMap<>();
    private static boolean cascadeFailed = false;
    private static volatile Coverage coverage;
    private static boolean coverageFailed = false;

    private KqType()
    {
    }

    /** Forgets every face built and every failure, for a test that reads the fonts from {@link #fontFolder}. */
    @VisibleForTesting
    static void forget()
    {
        synchronized (LOCK)
        {
            CASCADES.clear();
            FAMILIES.clear();
            FILE_FACES.clear();
            cascadeFailed = false;
            coverage = null;
            coverageFailed = false;
        }
    }

    /**
     * The face of people's words at {@code weight} (400, 500 or 600; others take the nearest below), Plex for every
     * script: names, quotes, a preview's words. Our own words take {@link #ownFace}. Null only when the app's own
     * fonts cannot be read, and then the view keeps the system's face.
     */
    @Nullable
    public static Typeface face(final Context context, final int weight)
    {
        return face(context, chain(context), weight);
    }

    /**
     * The face of our own words at {@code weight} where a view of ours takes a face of the cascade (the time, the
     * edited mark and the forward line of an entry): {@link #face}, but Naskh first in a Sindhi interface
     * ({@link #ownChain}). Null only when the app's own fonts cannot be read.
     */
    @Nullable
    public static Typeface ownFace(final Context context, final int weight)
    {
        return face(context, ownChain(context), weight);
    }

    /**
     * The face of message text at {@code weight}: the faces the profile chose per script, one step heavier with
     * Heavier (KqTypeScale.heavier); null with the system's Latin, so the view takes the system's interface face.
     */
    @Nullable
    public static Typeface messageFace(final Context context, final int weight)
    {
        return face(context, messageChain(context), messageWeight(weight));
    }

    /** A weight of message text as the profile draws it: one step heavier with Heavier (task 16, stage 4). */
    static int messageWeight(final int weight)
    {
        return ProfileAppearance.heavier() ? KqTypeScale.heavier(weight) : weight;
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
     * Puts {@link #messageFace} on a view of message text. The typefaces are built once, so a view bound again in the
     * same choice is not laid out anew.
     */
    public static void applyMessage(@Nullable final TextView view, final int weight)
    {
        if (view != null)
        {
            view.setTypeface(messageFace(view.getContext(), weight));
        }
    }

    /**
     * {@code text} as a view with {@link #face} draws it: on Android 8 and 9 with a span of another of our faces on
     * each run that face draws (a copy; the spans of {@code text} stay), elsewhere {@code text} itself.
     */
    public static CharSequence scripted(final Context context, @Nullable final CharSequence text, final int weight)
    {
        return scripted(context, text, chain(context), weight);
    }

    /** {@code text} as a view with {@link #messageFace} draws it, as {@link #scripted} does for {@link #face}. */
    public static CharSequence messageScripted(final Context context, @Nullable final CharSequence text,
                                               final int weight)
    {
        return scripted(context, text, messageChain(context), messageWeight(weight));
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

    /**
     * The interface language as the set names it ("pnb" for pa-PK, AppLanguages), null for a language outside the
     * set; the cascade's lists (tokens.json) hold the set's codes.
     */
    @Nullable
    static String language(final Context context)
    {
        return AppLanguages.code(AirUi.locale(context));
    }

    static boolean arabicFirst(final Context context)
    {
        return KqFontCascade.arabicFirst(language(context));
    }

    /** The chain of names and quotes, people's words this client draws in Plex: Plex for every script. */
    static List<KqFontCascade.Face> chain(final Context context)
    {
        return KqFontCascade.chain(KqFontCascade.Arabic.PLEX, language(context));
    }

    /**
     * The chain of our own words drawn by {@link #ownFace}: Plex, or Naskh first in an interface language of
     * cascade.naskh-first (KqFontCascade.ownArabic: Sindhi, whose letters Plex Sans Arabic does not join).
     */
    static List<KqFontCascade.Face> ownChain(final Context context)
    {
        final String language = language(context);
        return KqFontCascade.chain(KqFontCascade.ownArabic(language), language);
    }

    /** The chain of message text: the profile's faces for Latin and for Arabic, Plex before a profile opens. */
    static List<KqFontCascade.Face> messageChain(final Context context)
    {
        final KqFontCascade.Latin latin = AppearanceDocument.FACE_SYSTEM.equals(ProfileAppearance.latin())
                                          ? KqFontCascade.Latin.SYSTEM : KqFontCascade.Latin.PLEX;
        final String chosen = ProfileAppearance.arabic();
        final KqFontCascade.Arabic arabic = AppearanceDocument.FACE_NASKH.equals(chosen) ? KqFontCascade.Arabic.NASKH
                                            : AppearanceDocument.FACE_SYSTEM.equals(chosen)
                                              ? KqFontCascade.Arabic.SYSTEM : KqFontCascade.Arabic.PLEX;
        return KqFontCascade.chain(latin, arabic, language(context));
    }

    static int slot(final int weight)
    {
        return weight >= SEMIBOLD ? 2 : weight >= MEDIUM ? 1 : 0;
    }

    @Nullable
    private static Typeface face(final Context context, final List<KqFontCascade.Face> chain, final int weight)
    {
        final KqFontCascade.Face first = chain.get(0);
        if (fontsOf(first) == null)
        {
            // The system's interface face, which a view takes for null (Roboto on AOSP, the maker's own elsewhere):
            // no custom fallback can put it first, so scripted() puts our faces on the runs it leaves.
            return null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        {
            final Typeface cascade = cascade(context.getResources(), chain, weight);
            if (cascade != null)
            {
                return cascade;
            }
        }
        return faceOf(context, first, weight);
    }

    private static CharSequence scripted(final Context context, @Nullable final CharSequence text,
                                         final List<KqFontCascade.Face> chain, final int weight)
    {
        final boolean systemFirst = chain.get(0) == KqFontCascade.Face.UI;
        if (TextUtils.isEmpty(text) || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !systemFirst))
        {
            return text;
        }
        final Coverage known = coverage(context.getResources());
        if (known == null)
        {
            return text;
        }
        final List<KqFontCascade.Run> runs = KqFontCascade.runs(text, chain, known);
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

    /** One of our faces at a weight; null, the system's face to a view, for the system's. */
    @Nullable
    private static Typeface faceOf(final Context context, final KqFontCascade.Face face, final int weight)
    {
        final int[] fonts = fontsOf(face);
        return fonts == null ? null : font(context, fonts[slot(weight)]);
    }

    /** The fonts of one of our faces by weight; null for the system's. */
    @Nullable
    private static int[] fontsOf(final KqFontCascade.Face face)
    {
        switch (face)
        {
            case TEXT:
                return TEXT_FONTS;
            case ARABIC:
                return ARABIC_FONTS;
            case NASKH:
                return NASKH_FONTS;
            default:
                return null;
        }
    }

    /**
     * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 5): a font of the app by its res/font id, read as the faces of the
     * cascade are (IBM Plex Mono for code before Android 10).
     */
    @Nullable
    static Typeface fontResource(final Context context, final int id)
    {
        return font(context, id);
    }

    @Nullable
    private static Typeface font(final Context context, final int id)
    {
        final File folder = fontFolder;
        if (folder != null)
        {
            synchronized (LOCK)
            {
                Typeface known = FILE_FACES.get(id);
                if (known == null)
                {
                    known = Typeface.createFromFile(fontFile(folder, id));
                    FILE_FACES.put(id, known);
                }
                return known;
            }
        }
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

    /** The file of a font resource in {@code folder}, by its res/font name. */
    private static File fontFile(final File folder, final int id)
    {
        for (final Field field : R.font.class.getFields())
        {
            try
            {
                if (field.getType() == int.class && field.getInt(null) == id)
                {
                    return new File(folder, field.getName() + ".ttf");
                }
            }
            catch (IllegalAccessException e)
            {
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalArgumentException("no font resource " + id);
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    @Nullable
    private static Typeface cascade(final Resources res, final List<KqFontCascade.Face> chain, final int weight)
    {
        final int slot = slot(weight);
        final String key = chain + "@" + slot;
        synchronized (LOCK)
        {
            final Typeface known = CASCADES.get(key);
            if (known != null || cascadeFailed)
            {
                return known;
            }
            try
            {
                Typeface.CustomFallbackBuilder builder = null;
                for (final KqFontCascade.Face face : chain)
                {
                    if (fontsOf(face) == null)
                    {
                        break; // the system's fallback, set below
                    }
                    final FontFamily family = family(res, face, slot);
                    if (builder == null)
                    {
                        builder = new Typeface.CustomFallbackBuilder(family);
                    }
                    else
                    {
                        builder.addCustomFallback(family);
                    }
                }
                if (builder == null)
                {
                    return null;
                }
                final Typeface built = builder.setSystemFallback("sans-serif")
                                              .setStyle(new FontStyle(WEIGHTS[slot], FontStyle.FONT_SLANT_UPRIGHT))
                                              .build();
                CASCADES.put(key, built);
                return built;
            }
            catch (IOException | RuntimeException e)
            {
                // The views keep the first face of the chain, with the system's fallback after it.
                Log.w(TAG, "cascade: " + e);
                cascadeFailed = true;
                return null;
            }
        }
    }

    /**
     * The family of one of our faces with its weights up to {@code slot}, so a weight it lacks takes the nearest
     * below (Naskh's Medium is its Regular). Called holding LOCK.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private static FontFamily family(final Resources res, final KqFontCascade.Face face, final int slot)
            throws IOException
    {
        final String key = face + "@" + slot;
        final Object known = FAMILIES.get(key);
        if (known != null)
        {
            return (FontFamily) known;
        }
        final int[] fonts = fontsOf(face);
        final File folder = fontFolder;
        FontFamily.Builder builder = null;
        for (int i = 0; i <= slot; i++)
        {
            if (i > 0 && fonts[i] == fonts[i - 1])
            {
                continue;
            }
            final Font font = folder != null ? new Font.Builder(fontFile(folder, fonts[i])).build()
                                             : new Font.Builder(res, fonts[i]).build();
            if (builder == null)
            {
                builder = new FontFamily.Builder(font);
            }
            else
            {
                builder.addFont(font);
            }
        }
        final FontFamily family = builder.build();
        FAMILIES.put(key, family);
        return family;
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
                    coverage = new Coverage(cmap(res, TEXT_FONTS[0]), cmap(res, ARABIC_FONTS[0]),
                                            cmap(res, NASKH_FONTS[0]));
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
        final File folder = fontFolder;
        try (InputStream in = folder != null ? new FileInputStream(fontFile(folder, id)) : res.openRawResource(id))
        {
            return KqCmap.read(in);
        }
    }

    static final class Coverage implements KqFontCascade.Coverage
    {
        private final KqCmap text;
        private final KqCmap arabic;
        private final KqCmap naskh;

        Coverage(final KqCmap text, final KqCmap arabic, final KqCmap naskh)
        {
            this.text = text;
            this.arabic = arabic;
            this.naskh = naskh;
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
                case NASKH:
                    return naskh.has(codePoint);
                case UI:
                    return KqFontCascade.uiHas(codePoint);
                default:
                    return false;
            }
        }
    }
}
