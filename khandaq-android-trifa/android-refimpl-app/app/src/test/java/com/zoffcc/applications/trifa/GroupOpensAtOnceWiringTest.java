package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #5, 27.11): a group opens at once, pinned on the sources with their comments left out. Its screen
 * stood still for half a second to a second each time it opened, in a big group, while the main thread read the
 * members of the side panel, and the name and the picture of the header filled in a moment after the screen. These
 * are the lines a merge resolved the easy way would drop without any other test failing. KHANDAQ (task 19A, APP-09):
 * the side panel is no longer filled at all (ChatControlsAnswerTest); the header test stays.
 */
public class GroupOpensAtOnceWiringTest
{
    @Test
    public void the_header_shows_the_group_before_its_first_read_comes_back() throws Exception
    {
        assertTrue(bare(code("GroupMessageListActivity.java")).contains("airPanel.start();airPanel.showFirst(group_id);"));

        final String panel = code("AirGroupPanel.java");
        final String first = bare(body(panel, "void showFirst(final String groupId)"));
        final int remembered = first.indexOf(
                "finalSnapshotlast=LAST_SHOWN.get(groupId.toLowerCase(Locale.ROOT));if(last!=null){show(last);return;}");
        assertTrue(remembered >= 0);
        assertTrue(first.indexOf("setText(name,title);bindTile(groupId,title,null);", remembered) > remembered);
        assertTrue(bare(body(panel, "void show(final Snapshot s)")).contains(
                "shown=s;LAST_SHOWN.put(s.groupId.toLowerCase(Locale.ROOT),s);"));
    }

    private static String code(final String name) throws java.io.IOException
    {
        return AntispamOnRequestTest.code(source(name));
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        assertTrue("no opening brace", open >= 0);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces");
    }

    private static String source(final String name) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final java.io.File file = new java.io.File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(java.nio.file.Files.readAllBytes(file.toPath()),
                                  java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new java.io.File("").getAbsolutePath());
    }
}
