package org.khandaq.messenger.oldandroid;

import org.junit.Test;

/** KHANDAQ (21.12.2026): a new install, in the language of the phone. */
public class ChatsInPhoneLanguageTest extends OnOldAndroid
{
    @Test
    public void the_chats_open()
    {
        start(null, "en-US");
        theChatsOpen();
    }
}
