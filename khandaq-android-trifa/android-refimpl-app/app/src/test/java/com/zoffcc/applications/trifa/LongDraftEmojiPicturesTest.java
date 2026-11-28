package com.zoffcc.applications.trifa;

import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.DynamicDrawableSpan;
import android.text.style.UpdateLayout;
import android.view.ContextThemeWrapper;

import com.vanniktech.emoji.EmojiEditText;
import com.vanniktech.emoji.EmojiManager;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import androidx.test.core.app.ApplicationProvider;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (inbox #31, 28.11): a picture of the emoji set is a span that changes the layout, and the input field's
 * layout lays out the paragraph of every such span again whenever an edit moves it. One char typed before 1500
 * pictures in a draft of 9000 chars kept the main thread for 155 s. A long text of the field holds none of them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LongDraftEmojiPicturesTest
{
    /** The span of a picture of the set, known by its name as KhandaqGoogleEmojiProvider knows it. */
    private static final String SET_PICTURE = "com.vanniktech.emoji.EmojiSpan";

    /** "ok", a thumbs up and a space, six chars, a picture each. */
    private static final String PIECE = "ok \uD83D\uDC4D ";

    @BeforeClass
    public static void installTheSet()
    {
        EmojiManager.install(new KhandaqGoogleEmojiProvider());
    }

    private static EmojiEditText field()
    {
        return new EmojiEditText(new ContextThemeWrapper(ApplicationProvider.getApplicationContext(),
                                                         androidx.appcompat.R.style.Theme_AppCompat));
    }

    private static String pieces(final int count)
    {
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++)
        {
            text.append(PIECE);
        }
        return text.toString();
    }

    private static String plain(final int length)
    {
        final char[] chars = new char[length];
        Arrays.fill(chars, 'a');
        return new String(chars);
    }

    private static int pictures(final Spanned text)
    {
        int count = 0;
        for (final DynamicDrawableSpan span : text.getSpans(0, text.length(), DynamicDrawableSpan.class))
        {
            if (SET_PICTURE.equals(span.getClass().getName()))
            {
                count++;
            }
        }
        return count;
    }

    @Test
    public void withoutTheHelperALongTextGetsAPicturePerEmoji()
    {
        final EmojiEditText field = field();
        field.setText(pieces(300));
        assertEquals(300, pictures(field.getText()));
    }

    @Test
    public void aLongDraftOfTheFieldGetsNoneAndAnEditMovesNoSpanOfTheLayout()
    {
        final EmojiEditText field = field();
        ChatInputBarHelper.keepEmojiCompatToShortTexts(field);
        field.setText(pieces(300));
        final Editable text = field.getText();
        assertEquals(0, pictures(text));
        text.insert(0, "x");
        assertEquals(0, pictures(text));
        assertEquals(0, text.getSpans(0, text.length(), UpdateLayout.class).length);
    }

    @Test
    public void aShortTextHasThemAndGetsThemBackOnceItIsShortAgain()
    {
        final EmojiEditText field = field();
        ChatInputBarHelper.keepEmojiCompatToShortTexts(field);
        field.setText(pieces(10));
        final Editable text = field.getText();
        assertEquals(10, pictures(text));

        text.append(plain(ChatInputBarHelper.EMOJI_COMPAT_UP_TO));
        assertEquals(0, pictures(text));

        text.delete(pieces(10).length(), text.length());
        assertEquals(10, pictures(text));
    }

    @Test
    public void theLineIsTheOneOfEmojiCompat()
    {
        final EmojiEditText field = field();
        ChatInputBarHelper.keepEmojiCompatToShortTexts(field);
        final String atTheLine = PIECE + plain(ChatInputBarHelper.EMOJI_COMPAT_UP_TO - PIECE.length());
        field.setText(atTheLine);
        assertEquals(1, pictures(field.getText()));
        field.getText().append('b');
        assertEquals(0, pictures(field.getText()));
    }

    @Test
    public void aFieldThatHoldsALongTextAlreadyGetsNone()
    {
        final EmojiEditText field = field();
        field.setText(pieces(300));
        ChatInputBarHelper.keepEmojiCompatToShortTexts(field);
        assertEquals(0, pictures(field.getText()));
    }

    @Test
    public void aMessageShowsItsPicturesHoweverLongItIs()
    {
        // The mark is the field's: a long text elsewhere keeps the set's pictures.
        final SpannableStringBuilder message = new SpannableStringBuilder(pieces(300));
        EmojiManager.getInstance().replaceWithImages(ApplicationProvider.getApplicationContext(), message, 40f);
        assertEquals(300, pictures(message));
    }
}
