package org.khandaq.messenger.oldandroid;

import org.junit.Test;

/** KHANDAQ (21.12.2026): Russian chosen in Khandaq, on a phone that speaks it. */
public class ChatsInRussianTest extends OnOldAndroid
{
    @Test
    public void the_chats_open()
    {
        start("ru", "ru-RU,en-US");
        theChatsOpen();
    }
}
