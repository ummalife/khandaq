/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import android.content.Context;
import org.khandaq.messenger.R;

import android.app.ListActivity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;

public class SelectLanguageActivity extends ListActivity
{
    /** KHANDAQ (task 16, stage 4): made in the interface size of the open profile (KqInterfaceSize). */
    @Override
    protected void attachBaseContext(final Context newBase)
    {
        super.attachBaseContext(Spaces.wrap(KqInterfaceSize.attach(newBase)));
    }

    private static final String TAG = "trifa.SelectLngActy";

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        // KHANDAQ (task 16, stage 2b): the palette in force, before the first view (KqPalette).
        KqPalette.apply(this);
        super.onCreate(savedInstanceState);

        Log.i(TAG, "onCreate:001");

        try
        {
            // KHANDAQ (task 25, batch 0): the choices of Settings, Language, and no others: Match system, then the
            // languages offered in their own words. It listed 15 languages of TRIfA, 11 of which the APK does not
            // carry, so a pick of them showed English.
            final String[] choices = AppLocaleHelper.choiceNames(getString(R.string.air_settings_language_system));
            this.setListAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, choices));
            ViewUtil.fitRootToSystemBars(this); // KHANDAQ (inbox #3, 27.11): Android 16 draws this screen edge to edge.
            ListView lv = getListView();

            Log.i(TAG, "onCreate:008");

            lv.setOnItemClickListener(new AdapterView.OnItemClickListener()
            {
                public void onItemClick(AdapterView<?> parent, View view, int position, long id)
                {
                    if (position < 0 || position >= AppLocaleHelper.CHOICE_CODES.length)
                    {
                        return;
                    }
                    final String code = AppLocaleHelper.CHOICE_CODES[position];
                    Log.i(TAG, "onItemClick:" + code);
                    final Intent data = new Intent();
                    data.setData(Uri.parse(code));
                    setResult(RESULT_OK, data);
                    finish();
                }
            });

            Log.i(TAG, "onCreate:009");

        }
        catch (Exception e)
        {
            e.printStackTrace();
            this.finish();
        }

        Log.i(TAG, "onCreate:010");
    }
}
