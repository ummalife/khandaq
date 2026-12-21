package org.khandaq.messenger.oldandroid;

import org.junit.Test;
import org.robolectric.RuntimeEnvironment;

/** KHANDAQ (21.12.2026): Arabic chosen in Khandaq, on a phone that speaks English, at night. */
public class ChatsInArabicAtNightTest extends OnOldAndroid
{
    @Test
    public void the_chats_open()
    {
        RuntimeEnvironment.setQualifiers("+night");
        start("ar", "en-US");
        theChatsOpen();
    }
}
