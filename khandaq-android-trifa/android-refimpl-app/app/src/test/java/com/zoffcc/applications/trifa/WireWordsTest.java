package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0; decision 5): a writer in a language other than en, ru, ar and zh puts the English words
 * on the wire, the shared cases say which (tools/replies "labelsOnTheWire", tools/forwards "writes" with a language),
 * and the Android writers take their words of the wire through WireWords: the quote and the name of ours in a reply's
 * head, the line of a forward for nobody and a forwarded service line. Robolectric, for the contexts of a language.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class WireWordsTest
{
    private static JsonObject vectors(final String path) throws Exception
    {
        return JsonParser.parseString(new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    @Test
    public void the_shared_cases_say_whose_words_go_on_the_wire() throws Exception
    {
        final JsonObject replies = vectors("../../../tools/replies/reply_vectors.json").getAsJsonObject("heads");
        final JsonObject forwards = vectors("../../../tools/forwards/forward_vectors.json");
        for (final JsonObject owner : new JsonObject[]{replies, forwards})
        {
            final List<String> four = new ArrayList<>();
            for (final JsonElement code : owner.getAsJsonArray("wireLanguages"))
            {
                four.add(code.getAsString());
            }
            assertEquals(WireWords.LANGUAGES, four);
        }
        final List<JsonObject> cases = new ArrayList<>();
        for (final JsonElement c : replies.getAsJsonArray("labelsOnTheWire"))
        {
            cases.add(c.getAsJsonObject());
        }
        for (final JsonElement c : forwards.getAsJsonArray("writes"))
        {
            if (c.getAsJsonObject().has("language"))
            {
                cases.add(c.getAsJsonObject());
            }
        }
        assertTrue(cases.size() >= 20);
        for (final JsonObject c : cases)
        {
            final String language = c.get("language").getAsString();
            final String wordsIn = c.get("wordsIn").getAsString();
            assertEquals(language, wordsIn.equals(language), WireWords.ownWords(Locale.forLanguageTag(language)));
            assertTrue(language, WireWords.ownWords(Locale.forLanguageTag(wordsIn)));
        }
    }

    @Test
    public void a_writer_in_another_language_takes_the_english_words()
    {
        assertEquals(Locale.ENGLISH, AirUi.locale(WireWords.context(in("de"))));
        assertEquals(Locale.ENGLISH, AirUi.locale(WireWords.context(in("fa"))));
        for (final String own : new String[]{"en", "ru", "ar", "zh"})
        {
            final Context context = in(own);
            assertSame(own, context, WireWords.context(context));
        }
    }

    @Test
    public void the_writers_take_their_words_of_the_wire_through_it()
    {
        final String reply = java("ChatReplyPreviewController.java");
        for (final String head : new String[]{"static void startReplyToMessage(final Context context, final Message message)",
                                              "static void startReplyToGroupMessage(final Context context, final GroupMessage message)"})
        {
            final String start = body(reply, head);
            assertTrue(head, start.contains("final Context wire = WireWords.context(context);"));
            assertTrue(head, start.contains("wire.getString(R.string.chat_reply_self_name)"));
            assertTrue(head, start.contains("previewTextFor") && start.contains("(wire, message);"));
        }
        final String forward = java("FavoritesChatHelper.java");
        assertTrue(body(forward, "static ForwardText forwardText(final Context context, final long id, final boolean direct)")
                           .contains("final String nobody = wire.getString(R.string.chat_forwarded_noname);"));
        assertTrue(body(forward, "static ForwardText forwardText(final Context context, final long id, final boolean direct)")
                           .contains("groupRow(wire, "));
        assertTrue(body(forward, "private static void forwardFromIds(final Context context, final List<Long> ids, final boolean direct)")
                           .contains("final String nobody = WireWords.context(context).getString(R.string.chat_forwarded_noname);"));
    }

    private static Context in(final String tag)
    {
        final Context app = RuntimeEnvironment.getApplication();
        final Configuration configuration = new Configuration(app.getResources().getConfiguration());
        configuration.setLocale(Locale.forLanguageTag(tag));
        return app.createConfigurationContext(configuration);
    }
}
