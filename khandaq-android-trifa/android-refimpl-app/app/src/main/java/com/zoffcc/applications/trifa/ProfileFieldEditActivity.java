package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

/**
 * KHANDAQ: the editor of one's own name or status on a page of its own; it returns the new value with RESULT_OK, and
 * the caller writes it (ProfileContentFragment.saveProfileChanges, AirFragment for the fix of a legacy name).
 * <p>
 * KHANDAQ (redesign v2, registry C10, 19.12.2026): no mockup, so the kit's page parts (AirScreenActivity): the bar with
 * the way back and the title, the field's label, the page's field with the pencil of a name, the error under it, and
 * Save as the accent button on the bar above the keyboard. It was a page of its own drawing (the onboarding's field and
 * an ink button on the surface).
 */
public class ProfileFieldEditActivity extends AirScreenActivity
{
    public static final String EXTRA_IS_NAME = "khandaq.profile_edit.is_name";
    public static final String EXTRA_VALUE = "khandaq.profile_edit.value";
    public static final String RESULT_VALUE = "khandaq.profile_edit.result_value";
    /**
     * KHANDAQ (docs/NAMES.md §3.5): the legacy name being fixed; the field starts with it cleaned (EXTRA_VALUE) and
     * the error of the old one stands under it until the person types.
     */
    public static final String EXTRA_LEGACY_NAME = "khandaq.profile_edit.legacy_name";

    private TextView errorLine;
    /** The check of a name while it is typed; none for a status. */
    @Nullable
    private OwnNameField nameCheck;

    private boolean isName()
    {
        return getIntent().getBooleanExtra(EXTRA_IS_NAME, true);
    }

    @Override
    protected int screenTitle()
    {
        return isName() ? R.string.profile_label_name : R.string.profile_label_status;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        final boolean isName = isName();
        final String value = getIntent().getStringExtra(EXTRA_VALUE);
        final String hint = getString(isName ? R.string.profile_edit_name_hint : R.string.profile_edit_status_hint);

        final AirStepKit.LineField line = new AirStepKit.LineField(this, hint, false).pageLook(R.drawable.kq_ic_pencil);
        final EditText field = line.edit;
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        // The label is for the eye: the field says its name to TalkBack itself.
        final TextView label = AirScreenKit.fieldLabel(this, hint, field);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        field.setContentDescription(hint);
        column.addView(label, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams fieldParams = AirScreenKit.matchWidth();
        fieldParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        column.addView(line, fieldParams);
        // KHANDAQ (docs/NAMES.md §3.3): the error of a name, under its field, as plain text.
        errorLine = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_ink);
        errorLine.setVisibility(View.GONE);
        final LinearLayout.LayoutParams errorParams = AirScreenKit.matchWidth();
        errorParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_6);
        column.addView(errorLine, errorParams);
        if (value != null)
        {
            field.setText(value);
            field.setSelection(value.length());
        }

        final AirStepKit.MainBar bar = new AirStepKit.MainBar(this, getString(R.string.profile_edit_save), 0, () -> {
            final String result;
            if (nameCheck != null)
            {
                result = nameCheck.validName();
                if (result == null)
                {
                    nameCheck.showError();
                    return;
                }
            }
            else
            {
                result = field.getText().toString();
            }
            final Intent data = new Intent();
            data.putExtra(RESULT_VALUE, result);
            setResult(Activity.RESULT_OK, data);
            finish();
        });
        final TextView save = bar.button;

        // KHANDAQ (docs/NAMES.md §3.3): a name is saved only while valid, its error under the field as it is typed.
        nameCheck = isName ? watchName(field, save) : null;
        final String legacy = isName ? getIntent().getStringExtra(EXTRA_LEGACY_NAME) : null;
        if (legacy != null && nameCheck != null)
        {
            final NameRules.Verdict old = NameRules.validateOwnName(
                    String.valueOf(field.getText()).trim().isEmpty() ? "" : legacy, NameRules.Kind.DISPLAY);
            showError(OwnNameField.errorText(this, old, false));
        }
        AirStepKit.showKeyboard(field);
    }

    private OwnNameField watchName(final EditText field, final TextView save)
    {
        return OwnNameField.watch(field, new OwnNameField.Listener()
        {
            @Override
            public void onValid(final boolean valid)
            {
                // The accent button has its own look while it waits (sunken, the quiet ink).
                save.setEnabled(valid);
            }

            @Override
            public void onError(@Nullable final CharSequence error)
            {
                showError(error);
            }
        });
    }

    private void showError(@Nullable final CharSequence error)
    {
        errorLine.setText(error);
        errorLine.setVisibility(error == null ? View.GONE : View.VISIBLE);
    }
}
