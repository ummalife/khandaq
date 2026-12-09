package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.Calendar;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): a short conversation in the person's text settings,
 * drawn by the entries of a conversation themselves (air_entry_text, AirTranscript), as AirTypePreview on iOS: Arabic
 * with its marks and English from the other side, a reply in Russian with a quote, our mark, and English with Russian.
 * It draws itself again when a choice of the text settings or the faces comes in (ProfileAppearance.generation),
 * checked before a frame, so it does no work at rest. TalkBack hears it as one element, "Preview".
 */
@SuppressLint("ViewConstructor")
final class AirTextPreview extends LinearLayout
{
    /** The person of the preview; never a key of anyone the app knows (all zeros). */
    static final String PERSON = "0000000000000000000000000000000000000000000000000000000000000000";

    /** One message of the preview: ours or theirs, its words, its time (hour, minute), and whether it quotes. */
    static final class Line
    {
        final boolean ours;
        final String words;
        final int hour;
        final int minute;
        final boolean quotes;

        Line(final boolean ours, final String words, final int hour, final int minute, final boolean quotes)
        {
            this.ours = ours;
            this.words = words;
            this.hour = hour;
            this.minute = minute;
            this.quotes = quotes;
        }
    }

    /** The words of iOS's preview; the Arabic comma keeps the Latin after it on its side (a period would not). */
    static final Line[] LINES = {
            new Line(false, "السَّلَامُ عَلَيْكُمْ وَرَحْمَةُ اللهِ، peace be upon you", 10, 2, false),
            new Line(true, "Ва алейкум ас-салям! Как дела?", 10, 3, true),
            new Line(false, "Alhamdulillah, all is well. Увидимся в пятницу?", 10, 4, false)};
    /** The name over the quote. */
    static final String QUOTED = "Amina";

    private final View[] entries = new View[LINES.length];
    private int shown = Integer.MIN_VALUE;
    /**
     * KHANDAQ (task 16, stage 5): the document whose text settings the preview draws (an imported look, as Apply would
     * write it), or null for the open profile's.
     */
    @Nullable
    private final AppearanceDocument look;

    AirTextPreview(@NonNull final Context context)
    {
        this(context, null);
    }

    /** The preview in the text settings of {@code look} (ProfileAppearance.drawIn), or the profile's for null. */
    AirTextPreview(@NonNull final Context context, @Nullable final AppearanceDocument look)
    {
        super(context);
        this.look = look;
        setOrientation(VERTICAL);
        setContentDescription(context.getString(R.string.air_settings_text_preview));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setFocusable(true);
        final LayoutInflater inflater = LayoutInflater.from(context);
        for (int i = 0; i < LINES.length; i++)
        {
            final View entry = inflater.inflate(R.layout.air_entry_text, this, false);
            entry.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            final EmojiTextViewLinks text = entry.findViewById(R.id.m_text);
            AirTranscript.prepare(entry, text);
            entries[i] = entry;
            addView(entry, AirScreenKit.matchWidth());
        }
        getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener()
        {
            @Override
            public boolean onPreDraw()
            {
                if (shown == ProfileAppearance.generation())
                {
                    return true;
                }
                fill();
                return false; // drawn again with the new words
            }
        });
        fill();
    }

    /** The entries in the settings in force (or the look's), as a conversation binds them. */
    void fill()
    {
        shown = ProfileAppearance.generation();
        if (look != null)
        {
            ProfileAppearance.drawIn(look, this::bind);
            return;
        }
        bind();
    }

    private void bind()
    {
        for (int i = 0; i < LINES.length; i++)
        {
            final View entry = entries[i];
            final EmojiTextViewLinks text = entry.findViewById(R.id.m_text);
            if (text == null)
            {
                continue;
            }
            final Message m = message(i, LINES[i]);
            final MessageReplyHelper.ParsedMessage parsed = parsed(LINES[i]);
            AirTranscript.beforeText(text, m, parsed);
            text.setAutoLinkText(parsed.bodyText);
            AirTranscript.bindText(entry, m, parsed, false);
            AirBubbles.placeAlone(entry);
            entry.setClickable(false);
            entry.setLongClickable(false);
        }
    }

    /** A message of the preview: never stored, with an id no message has, delivered when it is ours. */
    @NonNull
    static Message message(final int index, @NonNull final Line line)
    {
        final Message m = new Message();
        m.id = -1000L - index;
        m.message_id = -1L;
        m.tox_friendpubkey = PERSON;
        m.direction = line.ours ? 1 : 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.text = line.words;
        m.read = line.ours;
        final Calendar at = Calendar.getInstance();
        at.set(Calendar.HOUR_OF_DAY, line.hour);
        at.set(Calendar.MINUTE, line.minute);
        at.set(Calendar.SECOND, 0);
        at.set(Calendar.MILLISECOND, 0);
        m.sent_timestamp = at.getTimeInMillis();
        m.rcvd_timestamp = at.getTimeInMillis();
        return m;
    }

    /** Its words, and the quote of the first message over the one that answers it. */
    @NonNull
    static MessageReplyHelper.ParsedMessage parsed(@NonNull final Line line)
    {
        final MessageReplyHelper.ParsedMessage parsed = new MessageReplyHelper.ParsedMessage();
        parsed.bodyText = line.words;
        if (line.quotes)
        {
            final MessageReplyHelper.ReplyMeta quote = new MessageReplyHelper.ReplyMeta();
            quote.senderName = QUOTED;
            quote.shownName = QUOTED;
            quote.previewText = LINES[0].words;
            quote.localMessageId = -1000L;
            parsed.reply = quote;
        }
        return parsed;
    }
}
