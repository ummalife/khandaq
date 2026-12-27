package com.zoffcc.applications.trifa;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (parity CNT-03): what the codes of one picture give (docs/LINKS.md section 7), as read_codes of
 * tools/links/qr_vectors_check.py, whose vectors QrCodesTest reads, and as the desktop's Air::readCodes. The first code
 * that says something wins: a link of ours (KhandaqLink.findLink), or a text of nothing but a whole Tox ID whose
 * checksum holds, or of nothing but a 64-hex key; else why the first link of ours was refused; else that no code is
 * ours, or that there is none. An ID or a key is never taken out of other words, another site's address or a link
 * that was refused. Reading codes sends nothing: what they give is shown, and the person presses.
 */
final class QrCodes
{
    static final int CONTRACT_VERSION = 1;
    /** A picture of more pixels is refused before it is decoded; a longer side is scaled down to {@link #MAX_SIDE}. */
    static final long MAX_PIXELS = 40_000_000L;
    static final int MAX_SIDE = 2560;

    private static final Pattern HEX = Pattern.compile("[0-9A-Fa-f]+");

    /** What the codes of a picture give, by the names of the vectors. */
    enum Kind
    {
        /** A link of ours: a person's or a group's. */
        LINK,
        /** Nothing but a whole Tox ID. */
        ID,
        /** Nothing but a key: whose, the form that is open says. */
        KEY,
        /** A link of ours, cut or changed on its way, or of a kind or version this app does not know. */
        REFUSED,
        NOT_KHANDAQ,
        NO_CODE
    }

    /** What the codes gave; a field that does not belong to the kind is null. */
    static final class Outcome
    {
        final Kind kind;
        /** LINK: the link. */
        @Nullable
        final KhandaqLink.Result link;
        /** ID: the 76 hex digits; KEY: the 64; upper case. */
        @Nullable
        final String value;
        /** REFUSED: damaged or update, the words of docs/LINKS.md section 4.1. */
        @Nullable
        final String message;
        /**
         * LINK and REFUSED: the link of ours as the code holds it, the word findLink took, for the router, which reads
         * links itself (a look's link, at which the parser stops, opens its preview there). What a code not ours says
         * is never kept.
         */
        @Nullable
        final String text;

        private Outcome(final Kind kind, @Nullable final KhandaqLink.Result link, @Nullable final String value,
                        @Nullable final String message, @Nullable final String text)
        {
            this.kind = kind;
            this.link = link;
            this.value = value;
            this.message = message;
            this.text = text;
        }

        /** What the field of a form takes: a person's ID, a group's key, or the bare ID or key; null otherwise. */
        @Nullable
        String hex()
        {
            if (kind == Kind.LINK)
            {
                return link.isPerson() ? link.toxId : link.groupKey;
            }
            return value;
        }
    }

    private QrCodes()
    {
    }

    /** What the raw texts of the codes of one picture give, in the order they were found. */
    static Outcome read(@Nullable final List<String> texts)
    {
        final List<String> codes = texts == null ? Collections.<String>emptyList() : texts;
        Outcome refused = null;
        for (final String code : codes)
        {
            final String text = code == null ? "" : code;
            final StringBuilder word = new StringBuilder();
            final KhandaqLink.Result found = KhandaqLink.findLink(text, word);
            if (found.ok)
            {
                return new Outcome(Kind.LINK, found, null, null, word.toString());
            }
            if (!KhandaqLink.CODE_NO_LINK.equals(found.code))
            {
                // The first one says why; an ID inside a link that does not check out is not used.
                if (refused == null)
                {
                    refused = new Outcome(Kind.REFUSED, null, null, found.message(), word.toString());
                }
                continue;
            }
            final String bare = bareHex(text);
            if (bare.length() == KhandaqLink.TOX_ID_HEX && KhandaqLink.toxChecksumOk(bare))
            {
                return new Outcome(Kind.ID, null, bare, null, null);
            }
            if (bare.length() == KhandaqLink.KEY_HEX)
            {
                return new Outcome(Kind.KEY, null, bare, null, null);
            }
        }
        if (refused != null)
        {
            return refused;
        }
        return new Outcome(codes.isEmpty() ? Kind.NO_CODE : Kind.NOT_KHANDAQ, null, null, null, null);
    }

    /** The hex digits, upper case, of a text with nothing else but ASCII white space; "" otherwise. */
    static String bareHex(final String text)
    {
        final StringBuilder compact = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (KhandaqLink.ASCII_WHITESPACE.indexOf(c) < 0)
            {
                compact.append(c);
            }
        }
        return HEX.matcher(compact).matches() ? compact.toString().toUpperCase(Locale.ROOT) : "";
    }

    /** Whether a picture of this size is refused before it is decoded. */
    static boolean tooManyPixels(final long width, final long height)
    {
        return width * height > MAX_PIXELS;
    }

    /**
     * The size a picture is read at: its own, or its longer side brought down to {@link #MAX_SIDE} and the shorter in
     * proportion, cut to whole pixels and never under one, as the desktop scales it (Qt::KeepAspectRatio).
     */
    static int[] withinMaxSide(final int width, final int height)
    {
        if (Math.max(width, height) <= MAX_SIDE)
        {
            return new int[]{width, height};
        }
        if (width >= height)
        {
            return new int[]{MAX_SIDE, (int) Math.max(1L, (long) height * MAX_SIDE / width)};
        }
        return new int[]{(int) Math.max(1L, (long) width * MAX_SIDE / height), MAX_SIDE};
    }

    /**
     * The power of two a picture is decoded at (BitmapFactory's inSampleSize): the largest that keeps its longer side
     * at {@link #MAX_SIDE} or more, so a large picture is never decoded whole and is scaled down from at most twice
     * that.
     */
    static int sampleSize(final int width, final int height)
    {
        final long longer = Math.max(width, height);
        int sample = 1;
        while (longer / (sample * 2L) >= MAX_SIDE)
        {
            sample *= 2;
        }
        return sample;
    }
}
