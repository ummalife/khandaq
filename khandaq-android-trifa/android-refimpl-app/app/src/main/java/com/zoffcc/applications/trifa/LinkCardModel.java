package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (links, task 11): what the card of a link shows and does, without its views (LinkCardActivity draws it).
 * The state is KhandaqLink.route's for the relation the app knows now, asked again on every refresh: a request
 * accepted, a block lifted or a group joined meanwhile shows at once. The only way anything is sent is {@link #tap}:
 * one action of the decision, once at a time (the button is off from the tap until the result), and an Add that went
 * turns the card into request_sent at once, so a second tap cannot send again (docs/LINKS.md §7).
 */
final class LinkCardModel
{
    /** The work behind the card's buttons; the app's in LinkCardActivity, a recording one in the tests. */
    interface Actions
    {
        /** The request New contact sends (HelperFriend.send_friend_request): null when it went, else why not. */
        @Nullable
        String addContact(String toxId);

        void unblock(String publicKey);

        void acceptRequest(String publicKey);

        void openChat(String publicKey);

        void openGroup(String groupKey);

        /** Joins by the key off the main thread; {@code done} is called once, on the main thread. */
        void joinGroup(String groupKey, JoinDone done);
    }

    interface JoinDone
    {
        /** {@code failure}: the words of why not, null when joined. */
        void done(boolean joined, @Nullable String failure);
    }

    interface SelfKey
    {
        @Nullable
        String get();
    }

    private final String text;
    private final KhandaqLink.Result link;
    private final KhandaqLink.Relations relations;
    private final SelfKey self;
    private final Actions actions;
    @Nullable
    private KhandaqLink.Decision decision;
    /** The key a request went to from this card: request_sent from now on, whatever the database says yet. */
    @Nullable
    private String sentKey;
    private boolean busy;
    @Nullable
    private String failure;

    LinkCardModel(final String text, final KhandaqLink.Relations relations, final SelfKey self, final Actions actions)
    {
        this.text = KhandaqLink.trimAscii(text == null ? "" : text);
        this.link = KhandaqLink.parseLink(this.text);
        this.relations = relations;
        this.self = self;
        this.actions = actions;
        refresh();
    }

    String text()
    {
        return text;
    }

    KhandaqLink.Result link()
    {
        return link;
    }

    /** The decision as of the last refresh: SHOW_CARD with its state, or SHOW_ERROR with its message. */
    KhandaqLink.Decision decision()
    {
        return decision;
    }

    boolean busy()
    {
        return busy;
    }

    /** Why the last action did not go through, under the button; null when nothing is to be said. */
    @Nullable
    String failure()
    {
        return failure;
    }

    /** Asks the relation again: on open, on return to the card, and after each action. Never acts. */
    void refresh()
    {
        decision = KhandaqLink.route(text, KhandaqLink.AppState.READY, self.get(), target -> {
            final String relation = relations.relationOf(target);
            if (sentKey != null && sentKey.equals(target.key())
                && (relation == null || KhandaqLink.RELATION_NONE.equals(relation)))
            {
                return KhandaqLink.RELATION_REQUEST_SENT;
            }
            return relation;
        });
    }

    /** Whether this card is for the same target as another link text: a second link to it reuses the card. */
    boolean sameTarget(@Nullable final String otherText)
    {
        final KhandaqLink.Result other = KhandaqLink.parseLink(otherText);
        if (!link.ok || !other.ok)
        {
            return !link.ok && !other.ok && text.equals(otherText == null ? "" : KhandaqLink.trimAscii(otherText));
        }
        return link.kind.equals(other.kind) && link.key().equals(other.key());
    }

    /** A tap on the card's button. True when the action ran; false while one is running or it is not offered. */
    boolean tap(final String action)
    {
        if (busy || decision == null || decision.action != KhandaqLink.Do.SHOW_CARD
            || !decision.actions.contains(action))
        {
            return false;
        }
        failure = null;
        final String key = link.key();
        switch (action)
        {
            case KhandaqLink.ACTION_ADD_CONTACT:
                busy = true;
                final String why;
                try
                {
                    why = actions.addContact(link.toxId);
                }
                finally
                {
                    busy = false;
                }
                if (why == null)
                {
                    sentKey = key;
                }
                failure = why;
                break;
            case KhandaqLink.ACTION_UNBLOCK:
                actions.unblock(key);
                break;
            case KhandaqLink.ACTION_ACCEPT_REQUEST:
                actions.acceptRequest(key);
                break;
            case KhandaqLink.ACTION_OPEN_CHAT:
                actions.openChat(key);
                break;
            case KhandaqLink.ACTION_OPEN_GROUP:
                actions.openGroup(key);
                break;
            case KhandaqLink.ACTION_JOIN_GROUP:
                busy = true;
                actions.joinGroup(key, (joined, words) -> {
                    busy = false;
                    failure = joined ? null : words;
                    refresh();
                });
                return true;
            default:
                return false;
        }
        refresh();
        return true;
    }
}
