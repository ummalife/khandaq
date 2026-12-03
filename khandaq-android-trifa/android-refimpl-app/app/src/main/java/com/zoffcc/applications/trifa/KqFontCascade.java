package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 16, design/DESIGN.md "Appearance", the font cascade): which face draws a character of people's words.
 * It is the first face of the chain that has the character, so the script of the text picks the face, not the
 * language of the interface. The chain comes from the person's choice for Arabic and from the interface language:
 * one written in Arabic script puts the Arabic face first. A combining mark stays in the face of its letter.
 *
 * The port of tools/appearance/script_runs_check.py; tokens.json "cascade" holds the chains, and KqFontCascadeTest
 * checks this class against tools/appearance/script_runs.json. Android 10 and later draw with the chain itself
 * (Typeface.CustomFallbackBuilder, KqType); Android 8 and 9 keep the first face on the view and put the others on
 * the {@link #runs} they draw.
 */
final class KqFontCascade
{
    /** text: IBM Plex Sans; arabic: IBM Plex Sans Arabic; naskh: Noto Naskh Arabic; system: the system's fallback. */
    enum Face
    {
        TEXT, ARABIC, NASKH, SYSTEM
    }

    /** The person's choice for Arabic (tokens.json cascade.chains): Plex, Naskh or the system's. */
    enum Arabic
    {
        PLEX, NASKH, SYSTEM
    }

    /** Which code points a face has; SYSTEM is never asked. */
    interface Coverage
    {
        boolean has(Face face, int codePoint);
    }

    /** A run of text that a span must put on {@code face}: [start, end) in UTF-16 units. */
    static final class Run
    {
        final int start;
        final int end;
        final Face face;

        Run(final int start, final int end, final Face face)
        {
            this.start = start;
            this.end = end;
            this.face = face;
        }

        @Override
        public String toString()
        {
            return face + "[" + start + "," + end + ")";
        }
    }

    /** tokens.json cascade.arabic-first: the interface languages written in Arabic script. */
    static final List<String> ARABIC_FIRST = Collections.unmodifiableList(Arrays.asList("ar", "fa", "ur"));

    private KqFontCascade()
    {
    }

    static boolean arabicFirst(@Nullable final String language)
    {
        return language != null && ARABIC_FIRST.contains(language.toLowerCase(Locale.ROOT));
    }

    static List<Face> chain(final Arabic arabic, @Nullable final String language)
    {
        final boolean first = arabicFirst(language);
        switch (arabic)
        {
            case NASKH:
                return first ? list(Face.NASKH, Face.ARABIC, Face.TEXT, Face.SYSTEM)
                             : list(Face.TEXT, Face.NASKH, Face.ARABIC, Face.SYSTEM);
            case SYSTEM:
                return list(Face.TEXT, Face.SYSTEM);
            case PLEX:
            default:
                return first ? list(Face.ARABIC, Face.TEXT, Face.SYSTEM) : list(Face.TEXT, Face.ARABIC, Face.SYSTEM);
        }
    }

    /** The face of every UTF-16 unit of {@code text}; both halves of a surrogate pair take the face of their character. */
    static Face[] faces(final CharSequence text, final List<Face> chain, final Coverage coverage)
    {
        final Face[] out = new Face[text.length()];
        Face previous = null;
        for (int i = 0; i < text.length(); )
        {
            final int point = Character.codePointAt(text, i);
            final int units = Character.charCount(point);
            final Face face;
            if (previous != null && previous != Face.SYSTEM && isMark(point) && coverage.has(previous, point))
            {
                face = previous;
            }
            else
            {
                face = first(chain, coverage, point);
            }
            Arrays.fill(out, i, i + units, face);
            previous = face;
            i += units;
        }
        return out;
    }

    /** The face of one character on its own, without a letter before it. */
    static Face first(final List<Face> chain, final Coverage coverage, final int point)
    {
        for (final Face face : chain)
        {
            if (face == Face.SYSTEM || coverage.has(face, point))
            {
                return face;
            }
        }
        return Face.SYSTEM;
    }

    /**
     * Where a view whose own face is the first of the chain must put another of our faces (Android 8 and 9, which
     * have no custom fallback). A character the system draws needs none: the view's face falls back to the system
     * by itself. A joiner or a variation selector stays in the run before it, as the text engine keeps it, so a
     * span never splits a join; spaces between two pieces of one face join them when that face has the spaces.
     */
    static List<Run> runs(final CharSequence text, final List<Face> chain, final Coverage coverage)
    {
        final Face[] faces = faces(text, chain, coverage);
        final Face own = chain.get(0);
        for (int i = 1; i < faces.length; i++)
        {
            if (isJoiner(text.charAt(i)))
            {
                faces[i] = faces[i - 1];
            }
        }
        for (int i = 1; i < faces.length; )
        {
            if (!Character.isWhitespace(text.charAt(i)))
            {
                i++;
                continue;
            }
            int end = i;
            while (end < faces.length && Character.isWhitespace(text.charAt(end)))
            {
                end++;
            }
            final Face around = faces[i - 1];
            if (end < faces.length && faces[end] == around && spanned(around, own) && hasAll(coverage, around, text, i, end))
            {
                Arrays.fill(faces, i, end, around);
            }
            i = end;
        }
        final List<Run> runs = new ArrayList<>();
        for (int i = 0; i < faces.length; )
        {
            if (!spanned(faces[i], own))
            {
                i++;
                continue;
            }
            int end = i + 1;
            while (end < faces.length && faces[end] == faces[i])
            {
                end++;
            }
            runs.add(new Run(i, end, faces[i]));
            i = end;
        }
        return runs;
    }

    private static boolean spanned(final Face face, final Face own)
    {
        return face != own && face != Face.SYSTEM;
    }

    private static boolean hasAll(final Coverage coverage, final Face face, final CharSequence text, final int start,
                                  final int end)
    {
        for (int i = start; i < end; i++)
        {
            if (!coverage.has(face, text.charAt(i)))
            {
                return false;
            }
        }
        return true;
    }

    static boolean isMark(final int point)
    {
        final int type = Character.getType(point);
        return type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }

    /** ZWNJ, ZWJ and the text and emoji variation selectors: they draw nothing of their own. */
    static boolean isJoiner(final int point)
    {
        return point == 0x200C || point == 0x200D || point == 0xFE0E || point == 0xFE0F;
    }

    private static List<Face> list(final Face... faces)
    {
        return Collections.unmodifiableList(Arrays.asList(faces));
    }
}
