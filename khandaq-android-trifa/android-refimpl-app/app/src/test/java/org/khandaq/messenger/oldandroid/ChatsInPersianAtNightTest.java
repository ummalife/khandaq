package org.khandaq.messenger.oldandroid;

import org.junit.Test;
import org.robolectric.RuntimeEnvironment;

/** KHANDAQ (21.12.2026): Persian chosen in Khandaq, on a phone that speaks Russian, at night. */
public class ChatsInPersianAtNightTest extends OnOldAndroid
{
    @Test
    public void the_chats_open()
    {
        RuntimeEnvironment.setQualifiers("+night");
        start("fa", "ru-RU");
        theChatsOpen();
    }
}
