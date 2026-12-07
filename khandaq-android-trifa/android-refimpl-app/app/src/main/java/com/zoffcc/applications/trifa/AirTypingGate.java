package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (task 28): when the field of a one-to-one conversation tells the person that we type. The gate of iOS
 * (AirTypingGate in AirConversationModel.swift) and of the desktop (ChatForm::onTextEditChanged): only with Settings >
 * Privacy > Show that I'm typing on, never from Saved Messages, and only while the field holds something to send, so
 * an emptied field stops at once. Text the app puts in by itself (a draft, a shared text) is not typing: the person
 * types only into the field that has the focus.
 */
final class AirTypingGate
{
    private AirTypingGate()
    {
    }

    /** The switch and the conversation: iOS's mayAnnounce(typingOn:isSaved:). */
    static boolean mayAnnounce(final boolean typingOn, final boolean isSaved)
    {
        return typingOn && !isSaved;
    }

    /** Whether the field, after a change of its text, says that we type. */
    static boolean announces(final boolean typingOn, final boolean isSaved, final boolean focused,
                             final CharSequence text)
    {
        return mayAnnounce(typingOn, isSaved) && focused && HelperGeneric.has_sendable_chat_text(text);
    }
}
