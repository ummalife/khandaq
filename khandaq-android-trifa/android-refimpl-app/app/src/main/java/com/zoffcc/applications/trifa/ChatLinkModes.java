package com.zoffcc.applications.trifa;

import com.luseen.autolinklibrary.AutoLinkMode;

/**
 * KHANDAQ (docs/LINKS.md section 16, decision X-4 of 10.12.2026): what the words of a message link, one set for every
 * bubble, as the other clients link: a web address (section 16), an e-mail address and the app's own links (the custom
 * pattern, TOXURL_PATTERN). A #hashtag and an @word were links to twitter.com (the library's modes of hashtags and
 * mentions), which no other client makes and section 16 does not name; they stay words now. A group's words add a
 * member's @handle, a mention, which opens the member (DESIGN-group-contacts-private-mentions.md, "Showing").
 */
final class ChatLinkModes
{
    private ChatLinkModes()
    {
    }

    /** The words of a message, a caption and a long text. */
    static AutoLinkMode[] words()
    {
        return new AutoLinkMode[]{AutoLinkMode.MODE_URL, AutoLinkMode.MODE_EMAIL, AutoLinkMode.MODE_CUSTOM};
    }

    /** The words of a group's message: {@link #words()} and a member's @handle. */
    static AutoLinkMode[] groupWords()
    {
        return new AutoLinkMode[]{AutoLinkMode.MODE_URL, AutoLinkMode.MODE_EMAIL, AutoLinkMode.MODE_MENTION,
                                  AutoLinkMode.MODE_CUSTOM};
    }

    /** The name of a file in its entry of a chat: a web address and an e-mail address, as before. */
    static AutoLinkMode[] fileName()
    {
        return new AutoLinkMode[]{AutoLinkMode.MODE_URL, AutoLinkMode.MODE_EMAIL};
    }
}
