package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

/** The days of a conversation: over the first message of one, and the one that floats over the log as it scrolls. */
final class ChatDateSeparatorHelper
{
    interface DateHeaderSource
    {
        boolean shouldShowDateHeader(int position);

        String getDateHeaderText(int position);
    }

    private ChatDateSeparatorHelper()
    {
    }

    /**
     * KHANDAQ (01.12.2026, #102): the plate of the words of the conversation itself, in the second ink. Since the
     * redesign v2 only the day that floats over the log as it scrolls stands on it, as bubbles pass under it.
     */
    static void applyTheme(final TextView label)
    {
        if (label == null)
        {
            return;
        }
        label.setTextColor(AirUi.color(label.getContext(), R.color.kq_ink_2));
        label.setBackgroundResource(R.drawable.air_bg_service_plate);
    }

    /** KHANDAQ (redesign v2, C03 chat): the day over the first message of it, the kit's words in the second ink. */
    static void applyDayTheme(final TextView label)
    {
        if (label == null)
        {
            return;
        }
        label.setTextColor(AirUi.color(label.getContext(), R.color.kq_ink_2));
        label.setBackground(null);
    }

    static void bindInlineDateHeader(final View itemView, final int position, final DateHeaderSource source)
    {
        if (itemView == null)
        {
            return;
        }

        final ViewGroup dateRow = itemView.findViewById(R.id.message_text_date);
        final TextView dateLabel = itemView.findViewById(R.id.message_text_date_string);
        if (dateRow == null || dateLabel == null)
        {
            return;
        }

        dateRow.setVisibility(View.GONE);
        if (position == RecyclerView.NO_POSITION || source == null)
        {
            return;
        }

        if (source.shouldShowDateHeader(position))
        {
            dateLabel.setText(source.getDateHeaderText(position));
            applyDayTheme(dateLabel);
            dateRow.setVisibility(View.VISIBLE);
        }
    }
}
