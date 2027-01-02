package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C08): Block, asked from a contact's dossier, is the kit's block card: their tile over the
 * question, the verb with the ban glyph in the danger colour, Cancel under it. The words and what Block does are
 * unchanged: the key goes on the list first, its request goes, then the contact the way Remove takes it; a list
 * that does not read (docs/KEEP-HISTORY.md, SYS-08) blocks no one and takes nothing.
 */
public class AirBlockCardTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String bare(final String name)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read(JAVA + name)).replaceAll("\\s+", " ").trim();
    }

    private static String body(final String text, final String head)
    {
        final int start = text.indexOf(head);
        assertTrue(head, start >= 0);
        int depth = 0;
        for (int i = text.indexOf('{', start); i < text.length(); i++)
        {
            if (text.charAt(i) == '{')
            {
                depth++;
            }
            else if (text.charAt(i) == '}' && --depth == 0)
            {
                return text.substring(start, i + 1);
            }
        }
        throw new AssertionError(head);
    }

    @Test
    public void block_is_the_kit_s_card_with_the_same_words_and_answer()
    {
        // The tile of the person, shared by Block, Remove and Rename since registry C08 (19.12.2026).
        final String hero = body(bare("AirChatPanel.java"),
                                 "private static View personHero(final Activity activity, final String key,");
        assertTrue(hero.contains("hero.bind(AirTileView.Kind.PERSON, s.name, AirModel.Tone.index(key));"));
        assertTrue(hero.contains("if (s.photo != null && s.photo.loadable) { hero.showPhoto(true); "
                                 + "ChatBubbleUiHelper.load_peer_photo(activity, s.photo, hero.photoView()); }"));
        assertTrue(hero.contains("hero.setImportantForAccessibility("
                                 + "View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);"));
        assertTrue(hero.contains("return AirScreenKit.centred(hero, side, side);"));
        final String block = body(bare("AirChatPanel.java"), "public void onDossierBlock()");
        assertTrue(block.contains("AirQuestion.confirm(activity, personHero(activity, key, s), "
                                  + "activity.getString(R.string.air_dossier_block_title_format, "
                                  + "NameRules.isolate(s.name)), "
                                  + "activity.getString(R.string.air_dossier_block_message), "
                                  + "activity.getString(R.string.air_dossier_block), "
                                  + "R.drawable.kq_ic_ban, true, () -> {"));
        // KHANDAQ (SYS-08): all or nothing: a list that does not read blocks no one, and nothing goes.
        final int list = block.indexOf("if (!AirBlockList.block(key, System.currentTimeMillis())) "
                                       + "{ toast(R.string.add_friend_failed_not_ready); return; }");
        final int request = block.indexOf("AirRequestStore.remove(key);");
        final int remove = block.indexOf("removeContact(key);");
        assertTrue(list > 0 && request > list && remove > request);
        assertEquals(-1, block.indexOf("AirQuestion.ask("));
    }
}
