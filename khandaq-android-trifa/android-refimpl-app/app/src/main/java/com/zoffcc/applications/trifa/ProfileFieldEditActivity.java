package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import org.khandaq.messenger.R;

// KHANDAQ: full-screen editor for profile Имя / Статус (Figma) — replaces the old inline dialog.
// Returns the new value via RESULT_OK; ProfileContentFragment writes it through saveProfileChanges().
public class ProfileFieldEditActivity extends AppCompatActivity
{
    public static final String EXTRA_IS_NAME = "khandaq.profile_edit.is_name";
    public static final String EXTRA_VALUE = "khandaq.profile_edit.value";
    public static final String RESULT_VALUE = "khandaq.profile_edit.result_value";
    /**
     * KHANDAQ (docs/NAMES.md §3.5): the legacy name being fixed; the field starts with it cleaned (EXTRA_VALUE) and
     * the error of the old one stands under it until the person types.
     */
    public static final String EXTRA_LEGACY_NAME = "khandaq.profile_edit.legacy_name";

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_profile_field_edit);
        ViewUtil.fitRootToSystemBars(this); // KHANDAQ (inbox #3, 27.11): Android 16 draws this screen edge to edge.

        final boolean isName = getIntent().getBooleanExtra(EXTRA_IS_NAME, true);
        final String value = getIntent().getStringExtra(EXTRA_VALUE);

        final TextView title = findViewById(R.id.edit_title);
        final TextView label = findViewById(R.id.edit_label);
        final EditText field = findViewById(R.id.edit_field);
        final ImageView back = findViewById(R.id.edit_back_button);
        final Button save = findViewById(R.id.edit_save_button);

        title.setText(isName ? R.string.profile_label_name : R.string.profile_label_status);
        label.setText(isName ? R.string.profile_edit_name_hint : R.string.profile_edit_status_hint);
        field.setHint(isName ? R.string.profile_edit_name_hint : R.string.profile_edit_status_hint);
        if (value != null)
        {
            field.setText(value);
            field.setSelection(value.length());
        }
        field.requestFocus();

        // KHANDAQ (docs/NAMES.md §3.3): a name is saved only while valid, its error under the field as it is typed.
        final OwnNameField nameCheck = isName ? watchName(field, save) : null;
        final String legacy = isName ? getIntent().getStringExtra(EXTRA_LEGACY_NAME) : null;
        if (legacy != null && nameCheck != null)
        {
            final NameRules.Verdict old = NameRules.validateOwnName(
                    String.valueOf(field.getText()).trim().isEmpty() ? "" : legacy, NameRules.Kind.DISPLAY);
            showError(OwnNameField.errorText(this, old, false));
        }

        back.setOnClickListener(v -> finish());
        save.setOnClickListener(v ->
        {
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
    }

    private OwnNameField watchName(final EditText field, final Button save)
    {
        return OwnNameField.watch(field, new OwnNameField.Listener()
        {
            @Override
            public void onValid(final boolean valid)
            {
                save.setEnabled(valid);
                save.setAlpha(valid ? 1f : 0.38f);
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
        final TextView line = findViewById(R.id.edit_error);
        line.setText(error);
        line.setVisibility(error == null ? View.GONE : View.VISIBLE);
    }
}
