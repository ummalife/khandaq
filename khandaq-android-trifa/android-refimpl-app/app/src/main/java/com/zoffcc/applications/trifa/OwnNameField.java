package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * KHANDAQ (docs/NAMES.md §3.1-§3.3): a field where the person types an own name (the profile's, a group's own, a
 * contact's alias). Every change is checked with validate_own_name: the action that keeps it (Save, Next) is enabled
 * only while the name is valid, and the error stands under the field, as plain text, a short pause after the last
 * key. What is typed is never rewritten; what is kept is the verdict's normalized name (the edges trimmed).
 */
final class OwnNameField implements TextWatcher
{
    /** The pause after the last key before an error shows; a valid name clears it at once. */
    static final long ERROR_DELAY_MS = 400L;

    interface Listener
    {
        /** At once, on every change: whether the name may be kept now. */
        void onValid(boolean valid);

        /** The error to show under the field, or null to show none. */
        void onError(@Nullable CharSequence error);
    }

    private final TextView field;
    private final Listener listener;
    /** A contact's alias may be empty (the contact's own name comes back); an own name may not. */
    private final boolean emptyAllowed;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable showLater = this::showError;

    private OwnNameField(final TextView field, final boolean emptyAllowed, final Listener listener)
    {
        this.field = field;
        this.emptyAllowed = emptyAllowed;
        this.listener = listener;
    }

    /**
     * Watches the field from now on. The text it has now decides the action at once; its error shows only once the
     * person types, or on {@link #showError()}.
     */
    static OwnNameField watch(final TextView field, final Listener listener)
    {
        return watch(field, false, listener);
    }

    /** {@link #watch(TextView, Listener)} for a contact's alias, which may be left empty. */
    static OwnNameField watchAlias(final TextView field, final Listener listener)
    {
        return watch(field, true, listener);
    }

    private static OwnNameField watch(final TextView field, final boolean emptyAllowed, final Listener listener)
    {
        final OwnNameField check = new OwnNameField(field, emptyAllowed, listener);
        field.addTextChangedListener(check);
        listener.onValid(check.valid());
        return check;
    }

    /** The verdict on what the field holds now. */
    NameRules.Verdict verdict()
    {
        return NameRules.validateOwnName(String.valueOf(field.getText()), NameRules.Kind.DISPLAY);
    }

    boolean valid()
    {
        return verdictAllows(verdict(), emptyAllowed);
    }

    /** The name to keep: the normalized name of a valid verdict ("" for an empty alias), else null. */
    @Nullable
    String validName()
    {
        return nameToKeep(String.valueOf(field.getText()), emptyAllowed);
    }

    /** The error of what the field holds now, at once: a legacy name opened to be fixed, a refused Save. */
    void showError()
    {
        handler.removeCallbacks(showLater);
        listener.onError(errorText(field.getContext(), verdict(), emptyAllowed));
    }

    /** Stops watching: a field that goes away takes no late error with it. */
    void stop()
    {
        handler.removeCallbacks(showLater);
        field.removeTextChangedListener(this);
    }

    @Override
    public void beforeTextChanged(final CharSequence text, final int start, final int count, final int after)
    {
    }

    @Override
    public void onTextChanged(final CharSequence text, final int start, final int before, final int count)
    {
    }

    @Override
    public void afterTextChanged(final Editable text)
    {
        final boolean valid = valid();
        listener.onValid(valid);
        handler.removeCallbacks(showLater);
        if (valid)
        {
            listener.onError(null);
        }
        else
        {
            handler.postDelayed(showLater, ERROR_DELAY_MS);
        }
    }

    // ---- pure, for the callers that keep a name without a field and for the tests ----

    static boolean verdictAllows(@NonNull final NameRules.Verdict verdict, final boolean emptyAllowed)
    {
        return verdict.valid || (emptyAllowed && NameRules.CODE_EMPTY.equals(verdict.code));
    }

    /** What a typed name is kept as: the normalized name when it is valid ("" for an empty alias), else null. */
    @Nullable
    static String nameToKeep(@Nullable final String typed, final boolean emptyAllowed)
    {
        final NameRules.Verdict verdict = NameRules.validateOwnName(typed, NameRules.Kind.DISPLAY);
        if (verdict.valid)
        {
            return verdict.normalized;
        }
        return (emptyAllowed && NameRules.CODE_EMPTY.equals(verdict.code)) ? "" : null;
    }

    /** The words under the field for a verdict, or null when it is allowed. */
    @Nullable
    static CharSequence errorText(@NonNull final Context context, @NonNull final NameRules.Verdict verdict,
                                  final boolean emptyAllowed)
    {
        return verdictAllows(verdict, emptyAllowed) ? null : NameRulesText.message(context, verdict);
    }
}
