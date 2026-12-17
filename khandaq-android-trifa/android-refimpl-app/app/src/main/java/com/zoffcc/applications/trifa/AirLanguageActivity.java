package com.zoffcc.applications.trifa;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Locale;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, C11): Settings > Language as the kit's page of its own, in place of the dialog. A search field,
 * then the kit's check rows: Match system first, then each language the app offers in its own name, in the order of
 * AppLocaleHelper.CHOICE_CODES, the one in force strong in the action colour with its check; each name keeps its own
 * direction at the start of the row. A tap on another language rebuilds the app in it and comes back on Settings
 * (AppLocaleHelper.applyLocaleAndRestart), never during a call, as the dialog did; the language row of Settings opens
 * this page (design/DESIGN.md, "Settings on the phone").
 */
public final class AirLanguageActivity extends AirScreenActivity
{
    @Override
    protected int screenTitle()
    {
        return R.string.settings_language_title;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        final String[] names = AppLocaleHelper.choiceNames(getString(R.string.air_settings_language_system));
        final int current = AppLocaleHelper.choiceIndex(AppLocaleHelper.followsSystem(),
                                                        AppLocaleHelper.currentLangCode());

        final AirQueryField query = AirQueryField.inflate(this, R.string.chat_list_search_hint);
        AirScreenKit.addSection(column, null, null, query.root);

        final AirSettingRow[] rows = new AirSettingRow[names.length];
        for (int i = 0; i < names.length; i++)
        {
            rows[i] = new AirSettingRow(this, names[i], false).asChoice().titleInItsOwnDirection();
            rows[i].setChosen(i == current);
            final int which = i;
            rows[i].setOnClickListener(v -> choose(which, current));
        }
        final TextView nothing = AirScreenKit.note(this, getString(R.string.global_search_no_results));
        nothing.setVisibility(View.GONE);
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, rows), nothing);

        query.input.addTextChangedListener(new TextWatcher()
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
                boolean any = false;
                for (int i = 0; i < rows.length; i++)
                {
                    final boolean shown = matches(names[i], AppLocaleHelper.CHOICE_CODES[i], s.toString());
                    rows[i].setVisibility(shown ? View.VISIBLE : View.GONE);
                    any |= shown;
                }
                nothing.setVisibility(any ? View.GONE : View.VISIBLE);
            }
        });
    }

    /** Another language: the app is rebuilt in it and comes back on Settings; nothing during a call. */
    private void choose(final int which, final int current)
    {
        if (Callstate.state != 0 || which == current)
        {
            return; // never restart the UI mid-call
        }
        AppLocaleHelper.applyLocaleAndRestart(this, AppLocaleHelper.CHOICE_CODES[which], true);
    }

    /** Whether a language is found by the words: in its own name, or by its code, letter case aside; all for none. */
    static boolean matches(final String name, final String code, final String words)
    {
        final String wanted = words.trim().toLowerCase(Locale.ROOT);
        return wanted.isEmpty() || name.toLowerCase(Locale.ROOT).contains(wanted)
               || code.toLowerCase(Locale.ROOT).equals(wanted);
    }
}
