package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (task 28): when the field of a one-to-one conversation tells the person that we type. The gate of iOS
 * (AirTypingGate in AirConversationModel.swift) and of the desktop (ChatForm::onTextEditChanged): only with Settings >
 * Privacy > Show that I'm typing on, never from Saved Messages, never while a sent message is being edited (an edit is
 * not a new message on its way), and only while the field holds something to send, so an emptied field stops at once.
 * Text the app puts in by itself (a draft, a shared text) is not typing: the person types only into the field that has
 * the focus.
 */
final class AirTypingGate
{
    /**
     * How long the field may rest before "not typing" goes: iOS's inactivityTimeout, so a short pause does not make the
     * word blink for the person. An emptied field, a send and leaving the chat stop at once.
     */
    static final long IDLE_MS = 4_000L;

    private AirTypingGate()
    {
    }

    /** The switch and the conversation: iOS's mayAnnounce(typingOn:isSaved:). */
    static boolean mayAnnounce(final boolean typingOn, final boolean isSaved)
    {
        return typingOn && !isSaved;
    }

    /** Whether the field, after a change of its text, says that we type. */
    static boolean announces(final boolean typingOn, final boolean isSaved, final boolean editing, final boolean focused,
                             final CharSequence text)
    {
        return mayAnnounce(typingOn, isSaved) && !editing && focused && HelperGeneric.has_sendable_chat_text(text);
    }
}
