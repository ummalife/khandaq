package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.net.Uri;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_by_groupid__wrapper;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a send to a group that takes more than 15 minutes at the pace of
 * this device (LargeFileRules.longSendSeconds, its members and relays) asks first, once for the send, with that time
 * (task 24, D2: by the time, no longer by a file over 500 MB): a video of 155 MB takes some 15 hours to 186 members,
 * and the person sees that before the phone is tied up. "Send to the group?" offers Send, Send in a personal chat
 * (people only, AirForwardPicker.isPerson) and Cancel; the personal chat is offered only when every file fits one, and
 * a person blocked on this device is not sent to. Any other send goes at once, as before.
 */
final class GroupLongSend
{
    private GroupLongSend()
    {
    }

    /** How a send goes on once it is decided. Main thread. */
    interface Sends
    {
        /** The send as it was asked for, to the group. */
        void toGroup();

        /** The same files to this person instead, as a person's files; {@code friendNumber} as toxcore knows them. */
        void toPerson(String publicKey, long friendNumber);

        /** After the send went either way, or was left: a screen that waited for the answer may go. */
        default void done()
        {
        }
    }

    /** What a send to a group is, by the sizes of its files: those over the group's cap are refused, not counted. */
    static final class Plan
    {
        /** The bytes of the files that go. */
        final long bytes;
        /** The largest of them. */
        final long largest;
        /** Whether every one of them fits a personal chat. */
        final boolean fitsPerson;

        Plan(final long bytes, final long largest, final boolean fitsPerson)
        {
            this.bytes = bytes;
            this.largest = largest;
            this.fitsPerson = fitsPerson;
        }

        /**
         * KHANDAQ (task 24, D2): whether the send asks first, to {@code members} (at least 1), over a relay to one of
         * them or not; a send of nothing never asks.
         */
        boolean asks(final int members, final boolean relayed)
        {
            return (bytes > 0L) && LargeFileRules.longSendAsks(seconds(members, relayed));
        }

        /** The seconds it takes at the pace of the sender (LargeFileRules.longSendSeconds). */
        long seconds(final int members, final boolean relayed)
        {
            return LargeFileRules.longSendSeconds(bytes, members, relayed);
        }
    }

    /**
     * The plan of a send of files of these {@code sizes} (0 or less: not known): a file over {@code groupCap} is
     * refused by the send itself (OutgoingFileLimit), so it neither asks nor counts.
     */
    static Plan plan(final long[] sizes, final long groupCap, final long personCap)
    {
        long bytes = 0L;
        long largest = 0L;
        boolean fitsPerson = true;
        for (final long size : sizes)
        {
            if ((size <= 0L) || (size > groupCap))
            {
                continue;
            }
            bytes += size;
            largest = Math.max(largest, size);
            fitsPerson &= (size <= personCap);
        }
        return new Plan(bytes, largest, fitsPerson);
    }

    /**
     * "About 15 h 17 min to reach everyone." in {@code aboutFormat}, the time in {@code timeWords}
     * (AirFileEntry.etaText); past a day {@code moreThanDay}: an estimate, said as one.
     */
    static String timeLine(final long seconds, final String aboutFormat, final String moreThanDay,
                           final String timeWords)
    {
        if (LargeFileRules.etaWords(seconds).kind == LargeFileRules.EtaWords.Kind.MORE_THAN_DAY)
        {
            return moreThanDay;
        }
        return String.format(Locale.ROOT, aboutFormat, timeWords);
    }

    /** Sends at once, or asks first when the send is a long one (section 3). Main thread. */
    static void sendOrAsk(final Activity activity, final String groupId, final List<Uri> uris, final Sends sends)
    {
        if (!asked(activity, groupId, uris, sends))
        {
            sends.toGroup();
            sends.done();
        }
    }

    /**
     * Whether the send was taken over by the question: false for a send that does not ask, which the caller sends
     * itself. True also when the question could not be shown (its activity going): then nothing is sent, as with
     * the question of a document (AirFileSendQuestion), and {@link Sends#done} runs.
     */
    static boolean asked(final Activity activity, final String groupId, final List<Uri> uris, final Sends sends)
    {
        if ((activity == null) || (groupId == null) || (uris == null) || uris.isEmpty())
        {
            return false;
        }
        final long[] sizes = new long[uris.size()];
        for (int i = 0; i < sizes.length; i++)
        {
            sizes[i] = HelperFiletransfer.resolve_uri_file_size(activity, uris.get(i));
        }
        final Plan plan = plan(sizes, OutgoingFileLimit.capBytes(true), OutgoingFileLimit.capBytes(false));
        if (plan.bytes <= 0L)
        {
            return false;
        }

        // KHANDAQ (task 24, D2): it asks by the time it takes, so the members it goes to now and whether one is reached
        // over a relay (the pace of NgcGroupFileTransfer) are read for every send.
        final int members;
        final boolean relayed;
        final AirLiveOverride.Source standIn = AirLiveOverride.group(groupId);
        if (standIn != null)
        {
            // A group of the debug world lives in the database only: its members online, you aside, and no relay.
            members = (int) Math.max(0L, standIn.groupCounts(groupId)[0] - 1L);
            relayed = false;
        }
        else
        {
            final long groupNum = tox_group_by_groupid__wrapper(groupId);
            final long[] peers = HelperGroup.pickChunkedFileUnicastPeerIds(groupNum);
            members = peers.length;
            relayed = (peers.length > 0) && NgcGroupFileTransfer.overRelay(groupNum, peers);
        }
        if (!plan.asks(members, relayed))
        {
            return false;
        }
        final long seconds = plan.seconds(members, relayed);

        final StringBuilder words = new StringBuilder();
        if (uris.size() == 1)
        {
            words.append(AirFileSendQuestion.what(activity.getString(R.string.air_file_send_what_format),
                                                  HelperFiletransfer.resolve_attachment_display_name(activity,
                                                                                                     uris.get(0), null),
                                                  AirByteSize.text(activity, plan.bytes))).append('\n');
        }
        words.append(timeLine(seconds, activity.getString(R.string.air_file_long_send_time_format),
                              activity.getString(R.string.air_file_long_send_more_than_day),
                              AirFileEntry.etaText(activity, seconds)));
        if (!plan.fitsPerson)
        {
            words.append('\n').append(activity.getString(
                    R.string.air_file_long_send_personal_limit_format,
                    AirByteSize.text(activity, OutgoingFileLimit.shownBytes(OutgoingFileLimit.capBytes(false)))));
        }

        final AirSheet sheet = AirSheet.create(activity, activity.getString(R.string.air_file_long_send_title),
                                               words);
        if (sheet == null)
        {
            sends.done();
            return true;
        }
        sheet.verbThen(activity.getString(R.string.air_compose_send), false, () -> {
            sends.toGroup();
            sends.done();
        });
        if (plan.fitsPerson)
        {
            sheet.otherVerb(activity.getString(R.string.air_file_long_send_personal),
                            () -> choosePerson(activity, sends));
        }
        sheet.cancel(sends::done);
        // Back and a tap outside leave it too; a verb or Cancel puts its own listener in place first.
        sheet.dialog.setOnDismissListener(d -> sends.done());
        if (!sheet.show())
        {
            sends.done();
        }
        return true;
    }

    /**
     * The send to a plain list of files: {@code toGroup} as the caller sent it, a person's files otherwise
     * (dispatchAttachments, which plays the sound of a send), and that person's chat opens; then {@code done}.
     */
    static Sends files(final Activity activity, final List<Uri> uris, final Runnable toGroup,
                       @Nullable final Runnable done)
    {
        return new Sends()
        {
            @Override
            public void toGroup()
            {
                toGroup.run();
            }

            @Override
            public void toPerson(final String publicKey, final long friendNumber)
            {
                MediaSendPreviewHelper.dispatchAttachments(activity, uris, MediaSendPreviewHelper.TARGET_FRIEND,
                                                           friendNumber, null, false);
                MessageListActivity.show_messagelist_for_friend(activity, publicKey, null);
            }

            @Override
            public void done()
            {
                if (done != null)
                {
                    done.run();
                }
            }
        };
    }

    /** People only; the one chosen gets the files unless this device blocked them. */
    private static void choosePerson(final Activity activity, final Sends sends)
    {
        AirForwardPicker.choose(activity, activity.getString(R.string.air_file_long_send_personal),
                                AirForwardPicker::isPerson, chosen -> {
                    final String publicKey = chosen.id.substring(AirRepository.FRIEND_PREFIX.length());
                    // The block list is read off the main thread: its first read opens the database.
                    AirBlockList.snapshotAsync(entries -> {
                        if (AirBlockList.contains(entries, publicKey))
                        {
                            tellThen(activity, activity.getString(R.string.air_file_long_send_blocked_format,
                                                                  NameRules.isolate(chosen.title)), sends::done);
                            return;
                        }
                        sends.toPerson(publicKey, tox_friend_by_public_key__wrapper(publicKey));
                        sends.done();
                    });
                }, sends::done);
    }

    /** "The file wasn't sent" and why, from below; {@code after} once it is closed, or at once when it cannot show. */
    private static void tellThen(final Activity activity, final String words, final Runnable after)
    {
        final AirSheet sheet = AirSheet.create(activity, activity.getString(R.string.air_file_not_sent_title), words);
        if (sheet == null)
        {
            after.run();
            return;
        }
        sheet.verbThen(activity.getString(R.string.error_ok_button), false, after);
        sheet.dialog.setOnDismissListener(d -> after.run());
        if (!sheet.show())
        {
            after.run();
        }
    }
}
