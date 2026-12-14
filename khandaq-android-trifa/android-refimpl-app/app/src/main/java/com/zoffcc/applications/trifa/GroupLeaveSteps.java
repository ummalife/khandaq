package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import androidx.annotation.StringRes;

/**
 * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8): what this device holds of a group as it is left, deleted and
 * joined again, step by step, as the {@code leave} cases of tools/groups/group_settings_v2_vectors.json say and the
 * desktop's Air::groupLeaveStep has it: whether we are a member, whether its row stays in the chat list, how many of its
 * messages stay here; the question each step asks; what stands in place of the field and at the end of the dossier.
 * GroupListHolder.ask_leave and the dossier's Delete act by it, the dossier and the chat show by it.
 */
final class GroupLeaveSteps
{
    /** What happens to the group: Leave the group, Delete (rule 5), or a join again (rule 4). */
    enum Event
    {
        LEAVE,
        DELETE,
        JOIN_AGAIN
    }

    /** The answer to the question an event asks: Leave and keep the history, ... and delete it (or Delete), Cancel. */
    enum Choice
    {
        KEEP,
        DELETE,
        CANCEL
    }

    /** The question an event asks: "Leave %1?" (rule 1), "Delete %1?" (rule 5), or none (a join again). */
    enum Ask
    {
        NONE,
        LEAVE,
        DELETE
    }

    /** In place of the field: the field while we are a member, "You left this group." while the row stays. */
    enum Field
    {
        WRITE,
        LEFT_BAR,
        NONE
    }

    /** The last action of the group's dossier: Leave the group while we are a member, Delete once we left. */
    enum DossierEnd
    {
        LEAVE,
        DELETE,
        NONE
    }

    /** What this device holds of the group. */
    static final class State
    {
        final boolean member;
        final boolean row;
        final int history;

        State(final boolean member, final boolean row, final int history)
        {
            this.member = member;
            this.row = row;
            this.history = history;
        }

        /** A group as the chat list holds it: a member of it, or one we left with its history. */
        static State listed(final boolean left)
        {
            return new State(!left, true, 0);
        }
    }

    /** One step of section 8: the question asked, what the client does, and what stays. */
    static final class Step
    {
        final Ask ask;
        /** The client leaves the group in toxcore now: the leave notice, then tox_group_leave. */
        final boolean leaves;
        /** The chat, its history and its files go from this device, as Delete takes them (rules 3 and 5). */
        final boolean deletes;
        final State after;

        Step(final Ask ask, final boolean leaves, final boolean deletes, final State after)
        {
            this.ask = ask;
            this.leaves = leaves;
            this.deletes = deletes;
            this.after = after;
        }
    }

    private GroupLeaveSteps()
    {
    }

    /**
     * The step {@code event} takes the group through, with {@code choice} the answer to its question (none is read for
     * a join again). Leave is asked only of a group we are in; Delete of a group we are in leaves it first; a group
     * joined again is the same chat while its row stayed, a new one with no history otherwise.
     */
    static Step step(final State before, final Event event, final Choice choice)
    {
        switch (event)
        {
            case JOIN_AGAIN:
                // Rule 4: the same chat while its row stayed; a group whose history went comes back as a new chat.
                return new Step(Ask.NONE, false, false, new State(true, true, before.history));
            case LEAVE:
                if (!before.member)
                {
                    // A group we left offers no Leave the group (rule 2).
                    return new Step(Ask.NONE, false, false, before);
                }
                if (choice == Choice.CANCEL)
                {
                    return new Step(Ask.LEAVE, false, false, before);
                }
                if (choice == Choice.DELETE)
                {
                    // Rule 3: as 2, then the group goes as Delete takes it.
                    return new Step(Ask.LEAVE, true, true, new State(false, false, 0));
                }
                // Rule 2: the group stays in the list, read only, with its history.
                return new Step(Ask.LEAVE, true, false, new State(false, true, before.history));
            case DELETE:
            default:
                if (!before.row)
                {
                    return new Step(Ask.NONE, false, false, before);
                }
                if (choice != Choice.DELETE)
                {
                    return new Step(Ask.DELETE, false, false, before);
                }
                // Rule 5: left first while we are a member.
                return new Step(Ask.DELETE, before.member, true, new State(false, false, 0));
        }
    }

    static Field field(final State state)
    {
        if (!state.row)
        {
            return Field.NONE;
        }
        return state.member ? Field.WRITE : Field.LEFT_BAR;
    }

    static DossierEnd dossierEnd(final State state)
    {
        if (!state.row)
        {
            return DossierEnd.NONE;
        }
        return state.member ? DossierEnd.LEAVE : DossierEnd.DELETE;
    }

    /** The title of the question: "Leave %1?" or "Delete %1?", %1 the group's name isolated (docs/NAMES.md). */
    @StringRes
    static int title(final Ask ask)
    {
        return ask == Ask.DELETE ? R.string.air_group_delete_title_format : R.string.air_group_leave_title_format;
    }

    /** The sentence of the question; for Leave, the one of a group by invitation only when it is one (rule 1). */
    @StringRes
    static int message(final Ask ask, final boolean inviteOnly)
    {
        if (ask == Ask.DELETE)
        {
            return R.string.air_group_delete_message;
        }
        return inviteOnly ? R.string.air_group_leave_message_invite_only : R.string.air_group_leave_message;
    }

    /** The answers of the question in their order, Cancel last; the ones before it in the danger colour. */
    static Choice[] answers(final Ask ask)
    {
        if (ask == Ask.DELETE)
        {
            return new Choice[]{Choice.DELETE, Choice.CANCEL};
        }
        if (ask == Ask.LEAVE)
        {
            return new Choice[]{Choice.KEEP, Choice.DELETE, Choice.CANCEL};
        }
        return new Choice[0];
    }

    /** The words of an answer to {@code ask}. */
    @StringRes
    static int answer(final Ask ask, final Choice choice)
    {
        switch (choice)
        {
            case KEEP:
                return R.string.air_group_leave_keep;
            case DELETE:
                return ask == Ask.DELETE ? R.string.layout___delete : R.string.air_group_leave_delete;
            case CANCEL:
            default:
                return R.string.cancel;
        }
    }
}
