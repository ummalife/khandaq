package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C12): every notification of the app carries its mark, ic_stat_khandaq, a silhouette the
 * system tints; the message notification, from the app and from a push, had the orange disc circle_orange, which the
 * status bar drew as a white blot. The messages take the accent as their colour.
 */
public class NotificationMarkTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void no_notification_takes_a_picture_for_its_small_icon()
    {
        final List<String> wrong = new ArrayList<>();
        final File[] sources = new File(JAVA).listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(sources != null && sources.length > 100);
        for (final File source : sources)
        {
            final String code = bare(read(JAVA + source.getName()));
            int at = code.indexOf("setSmallIcon(");
            while (at >= 0)
            {
                final String call = code.substring(at, Math.min(code.length(), at + 60));
                if (call.startsWith("setSmallIcon(R.drawable.") && !call.startsWith(
                        "setSmallIcon(R.drawable.ic_stat_khandaq)"))
                {
                    wrong.add(source.getName() + ": " + call);
                }
                at = code.indexOf("setSmallIcon(", at + 1);
            }
        }
        assertEquals(new ArrayList<String>(), wrong);
    }

    @Test
    public void the_messages_are_in_the_accent()
    {
        assertTrue(bare(read(JAVA + "HelperMsgNotification.java")).contains(
                "b.setSmallIcon(R.drawable.ic_stat_khandaq);b.setColor(AirUi.color(context_s,R.color.kq_accent));"));
        assertTrue(bare(read(JAVA + "PushPreviewReceiver.java")).contains(
                "b.setSmallIcon(R.drawable.ic_stat_khandaq);b.setColor(AirUi.color(context,R.color.kq_accent));"));
    }
}
