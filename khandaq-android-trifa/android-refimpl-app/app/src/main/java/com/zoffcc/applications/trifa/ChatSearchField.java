package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, C03): the search of a conversation in its header, the kit's search field (AirQueryField) in
 * place of the platform's SearchView, with the part of SearchView the conversations use and its behaviour (MSG-13,
 * docs/CHAT-SEARCH.md section 4): the words go to {@link QueryListener} as they change and on the keyboard's search key,
 * which then puts the keyboard away; the X empties the words while there are some, and on no words a close glyph
 * folds the search ({@link #setIconified}), which tells {@link CloseListener}, as SearchView's X did.
 */
final class ChatSearchField
{
    /** What the words do: as SearchView.OnQueryTextListener. */
    interface QueryListener
    {
        boolean onQueryTextSubmit(String query);

        boolean onQueryTextChange(String query);
    }

    /** The search folds: true when the listener took it, as SearchView.OnCloseListener. */
    interface CloseListener
    {
        boolean onClose();
    }

    final AirQueryField field;
    @Nullable
    private QueryListener queryListener;
    @Nullable
    private CloseListener closeListener;
    private ChatSearchField(final AirQueryField field)
    {
        this.field = field;
    }

    /** The field of a header's include of air_query_field ({@code root}), wired as a conversation's search. */
    static ChatSearchField bind(@NonNull final View root)
    {
        return bind(root, R.drawable.kq_ic_x, R.string.air_search_close);
    }

    /** {@link #bind(View)} with the close glyph and its name given (the unit tests give the platform's). */
    static ChatSearchField bind(@NonNull final View root, @DrawableRes final int closeGlyph,
                                @StringRes final int closeLabel)
    {
        final ChatSearchField search = new ChatSearchField(AirQueryField.bind(root));
        final AirQueryField field = search.field;
        field.action(closeGlyph, closeLabel, () -> search.setIconified(true));
        field.input.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable s)
            {
                final QueryListener listener = search.queryListener;
                if (listener != null)
                {
                    listener.onQueryTextChange(s.toString());
                }
            }
        });
        field.input.setOnEditorActionListener((view, actionId, event) -> {
            final boolean enter = (event != null) && (event.getKeyCode() == KeyEvent.KEYCODE_ENTER)
                                  && (event.getAction() == KeyEvent.ACTION_DOWN);
            if ((actionId == EditorInfo.IME_ACTION_SEARCH) || enter)
            {
                search.submit();
                return true;
            }
            return false;
        });
        return search;
    }

    void setQueryHint(@Nullable final CharSequence hint)
    {
        field.input.setHint(hint);
    }

    /** As SearchView's for the callers that set it: the search always folds on its X with no words. */
    void setIconifiedByDefault(final boolean iconified)
    {
    }

    void setOnQueryTextListener(@Nullable final QueryListener listener)
    {
        queryListener = listener;
    }

    void setOnCloseListener(@Nullable final CloseListener listener)
    {
        closeListener = listener;
    }

    /** The words, and with {@code submit} the search key's ask too. */
    void setQuery(@Nullable final CharSequence query, final boolean submit)
    {
        field.input.setText(query);
        if (query != null)
        {
            field.input.setSelection(query.length());
        }
        if (submit)
        {
            submit();
        }
    }

    CharSequence getQuery()
    {
        return field.input.getText();
    }

    /**
     * Unfolded (false): the field takes the focus and the keyboard. Folded (true), as SearchView's X: words there are
     * emptied first; with none the close listener hears it, and the field lets the focus and the keyboard go.
     */
    void setIconified(final boolean iconified)
    {
        if (!iconified)
        {
            field.input.requestFocus();
            showKeyboard(true);
            return;
        }
        if (!TextUtils.isEmpty(field.input.getText()))
        {
            field.input.setText("");
            field.input.requestFocus();
            return;
        }
        final CloseListener listener = closeListener;
        if ((listener == null) || !listener.onClose())
        {
            field.input.clearFocus();
            showKeyboard(false);
        }
    }

    void setVisibility(final int visibility)
    {
        field.root.setVisibility(visibility);
    }

    int getVisibility()
    {
        return field.root.getVisibility();
    }

    boolean requestFocus()
    {
        return field.input.requestFocus();
    }

    /** The search key: the listener asks, and unless it took the key the keyboard goes, as SearchView's. */
    private void submit()
    {
        final QueryListener listener = queryListener;
        if ((listener == null) || !listener.onQueryTextSubmit(field.input.getText().toString()))
        {
            showKeyboard(false);
        }
    }

    private void showKeyboard(final boolean show)
    {
        final Context context = field.input.getContext();
        final InputMethodManager keyboard = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard == null)
        {
            return;
        }
        if (show)
        {
            field.input.post(() -> keyboard.showSoftInput(field.input, InputMethodManager.SHOW_IMPLICIT));
        }
        else
        {
            keyboard.hideSoftInputFromWindow(field.input.getWindowToken(), 0);
        }
    }
}
