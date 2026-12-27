package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 46): a group's link of today (docs/LINKS.md, kind g, its web and app forms) reads as the group's key
 * wherever a key is read from text: Join a group's field, its Paste and its scanner, the command line and its Paste
 * (ShareActivity.parseKhandaqGroupId ends with KhandaqLink.groupKeyIn). The legacy forms keep the readers they always
 * had. The card of a group's link joins through Join a group, which asks the password first, as iOS's card does.
 */
public class GroupLinkReadTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** build-g-name and build-g of tools/links/link_vectors.json. */
    private static final String GROUP = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604";
    private static final String WEB = "https://khandaq.org/g#1." + GROUP + ".0KHQtdC80YzRjw.D9A2F0";
    private static final String SCHEME = "khandaq://g/1." + GROUP + ".0KHQtdC80YzRjw.D9A2F0";
    private static final String WEB_NO_NAME = "https://khandaq.org/g#1." + GROUP + ".6ABFC3";

    @Test
    public void a_group_s_link_of_today_gives_its_key_in_any_text()
    {
        assertEquals(GROUP, KhandaqLink.groupKeyIn(WEB));
        assertEquals(GROUP, KhandaqLink.groupKeyIn(WEB_NO_NAME));
        assertEquals(GROUP, KhandaqLink.groupKeyIn(SCHEME));
        assertEquals(GROUP, KhandaqLink.groupKeyIn("  Join «Семья» on Khandaq: " + WEB + "\n"));
        assertEquals(GROUP, KhandaqLink.groupKeyIn("(" + WEB + ")."));
    }

    @Test
    public void nothing_else_gives_a_key()
    {
        assertNull(KhandaqLink.groupKeyIn(null));
        assertNull(KhandaqLink.groupKeyIn(""));
        assertNull(KhandaqLink.groupKeyIn(GROUP));
        // Damaged: the check of another body.
        assertNull(KhandaqLink.groupKeyIn("https://khandaq.org/g#1." + GROUP + ".6ABFC4"));
        assertNull(KhandaqLink.groupKeyIn("https://example.org/g#1." + GROUP + ".6ABFC3"));
        assertNull(KhandaqLink.groupKeyIn("https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5A"
                                          + "A60E6A3035293080BADF00DB16A.AE7226"));
        // The legacy forms are read where they always were (ShareActivity, AirGroupKeyVerdict.clean).
        assertNull(KhandaqLink.groupKeyIn("khandaq:group:" + GROUP));
        assertNull(KhandaqLink.groupKeyIn("khandaq://group/" + GROUP));
        assertNull(KhandaqLink.groupKeyIn("tox:" + GROUP));
    }

    @Test
    public void the_parser_of_group_links_ends_with_the_links_of_today()
    {
        // ChatPinsTest.bare takes "//" for the start of a comment: the legacy forms are named by the one without it.
        final String parser = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "ShareActivity.java"),
                                                                  "static String parseKhandaqGroupId("));
        ChatPinsTest.assertInOrder(parser, "elseif(lower.startsWith(\"khandaq:group:\"))",
                                   "if(sanitized.length()==(TOX_GROUP_CHAT_ID_SIZE*2)){returnsanitized.toUpperCase();}",
                                   "returnKhandaqLink.groupKeyIn(url);");
        // Its readers: Join a group's Paste and scanner, the command line as typed and its Paste; the line's scanner
        // reads the codes of a picture (QrCodesWiringTest).
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirJoinGroupActivity.java"))
                               .contains("finalStringlinked=ShareActivity.parseKhandaqGroupId(raw.trim());"));
        final String line = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirFragment.java"));
        assertTrue(line.contains("finalStringlinkedKey=ShareActivity.parseKhandaqGroupId(raw.trim());"));
        assertEquals(1, count(line, "AirNewContactModel.pastedCommand(text,ShareActivity::parseKhandaqGroupId);"));
    }

    @Test
    public void the_card_of_a_group_s_link_joins_through_join_a_group()
    {
        final String join = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "LinkCardActivity.java"),
                                                                "public void joinGroup("));
        ChatPinsTest.assertInOrder(join, "done.done(false,null);",
                                   "AirJoinGroupActivity.open(LinkCardActivity.this,groupKey);", "finish();");
        assertFalse(join.contains("join_public_group_by_id"));
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }
}
