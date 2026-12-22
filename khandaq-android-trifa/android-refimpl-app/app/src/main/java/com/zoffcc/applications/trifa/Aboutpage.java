/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 */

package com.zoffcc.applications.trifa;

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.KhandaqSupport;
import org.khandaq.messenger.R;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.text.BidiFormatter;
import androidx.core.text.TextDirectionHeuristicsCompat;
import androidx.core.view.ViewCompat;

import static com.zoffcc.applications.trifa.HelperGeneric.get_trifa_build_str;

/**
 * Settings > About (E18). Since redesign stage 5 it is drawn as the other sections of Settings, in the
 * order of SettingsAboutController on iOS: the version and the build, the site and the owner, then
 * toxcore's version, then the licences; in a debug build the build details after them. The support rows
 * went to Settings > Help in task 19C (SupportActions). Rows that only say a value are read as text, not
 * as buttons. KHANDAQ (redesign v2, C11 About; DIFFS.md W1): the kit's block of the app, its icon and its
 * name, on top, then the kit's card of glyph rows with the links the app has (What is Tox, Check for
 * updates); the kit's Source code has no address in the app and is not drawn.
 */
public class Aboutpage extends AirScreenActivity
{
    private static final String TAG = "trifa.Aboutpage";

    /** KHANDAQ (task 15): Check for updates, with what the last check found under it. */
    @Nullable
    private AirSettingRow updateRow;
    private final UpdateCheck.Listener updateListener = manualConcluded -> showUpdateStatus();

    @Override
    protected int screenTitle()
    {
        return R.string.settings_about_app;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        addAppBlock();
        addLinkSection();
        addVersionSections();
        addLegalSection();
        // KHANDAQ (redesign, E18): the build details belong to debug builds only; seven taps on the
        // version no longer open them in a release (design/DESIGN.md, "Settings on the phone").
        if (BuildConfig.DEBUG)
        {
            addDebugSection();
        }
    }

    /** The kit's block of the app: its icon, as Khandaq Community's tile shows it, and its name in Latin. */
    private void addAppBlock()
    {
        final int side = getResources().getDimensionPixelSize(R.dimen.kq_size_hero_tile);
        final AirTileView logo = new AirTileView(this);
        logo.bind(AirTileView.Kind.PERSON, getString(R.string.app_name), 0);
        logo.showCommunityLogo();
        // A picture only: the name under it says it.
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        final TextView name = AirScreenKit.pageTitle(this, getString(R.string.app_name));
        name.setTextDirection(View.TEXT_DIRECTION_LTR);
        AirScreenKit.addSection(column, null, null, AirScreenKit.centred(logo, side, side), name);
    }

    /**
     * The kit's card of the links of the app, each with its glyph: what Tox is, then Check for updates with the
     * switch of the automatic checks where this copy checks (addUpdateRows).
     */
    private void addLinkSection()
    {
        final AirSettingRow tox = new AirSettingRow(this, getString(R.string.Aboutpage_6), true)
                .icon(R.drawable.kq_ic_network);
        tox.setOnClickListener(v -> openUrl(KhandaqSupport.TOX_INFO_URL));
        final LinearLayout plate = AirScreenKit.plateOf(this, tox);
        addUpdateRows(plate);
        AirScreenKit.addSection(column, null, null, plate);
    }

    /** The version, the build, the site and the owner; then toxcore's version, as on iOS. */
    private void addVersionSections()
    {
        final String build = get_trifa_build_str();
        final AirSettingRow version = valueRow(R.string.air_about_version, BuildConfig.VERSION_NAME,
                                               BuildConfig.VERSION_NAME);
        final AirSettingRow buildRow = valueRow(R.string.air_about_build, AirAboutText.breakableAtSeparators(build),
                                                build);

        final AirSettingRow website = new AirSettingRow(this, getString(R.string.Aboutpage_website), true)
                .icon(R.drawable.kq_ic_globe);
        website.setValue(ltr("khandaq.org"));
        website.setOnClickListener(v -> openUrl(KhandaqSupport.WEBSITE_URL));

        // KHANDAQ (18.08): credit the owner/developer on the same openUrl() path as the website and
        // licenses rows, so the link opens in the system browser and a missing browser stays swallowed.
        final AirSettingRow credit = new AirSettingRow(this, getString(R.string.about_credit_owner), true)
                .icon(R.drawable.kq_ic_user_round);
        credit.setValue(ltr("1sa.me"));
        credit.setOnClickListener(v -> openUrl(KhandaqSupport.DEVELOPER_URL));

        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, version, buildRow, website, credit));

        final String toxcore = SupportActions.toxcoreVersion();
        if (toxcore != null)
        {
            AirScreenKit.addSection(column, null, null,
                                    AirScreenKit.plateOf(this, valueRow(R.string.air_about_toxcore_version, toxcore,
                                                                        toxcore)));
        }
    }

    /**
     * KHANDAQ (task 15): Check for updates, which checks at once with the switch off too and opens the window of a
     * version on offer, and the switch of the automatic checks (docs/UPDATES.md section 6). A debug build has no
     * channel and never checks, so it has neither; nor has a copy signed with a key the APK on khandaq.org would not
     * install over (section 12.6). In the kit's card of links, under its glyph.
     */
    private void addUpdateRows(final LinearLayout plate)
    {
        final UpdateCheck check = UpdateFlow.check(this);
        if (!check.supported())
        {
            return;
        }
        updateRow = new AirSettingRow(this, getString(R.string.air_update_check), false)
                .icon(R.drawable.kq_ic_refresh_cw);
        updateRow.setOnClickListener(v -> UpdateFlow.checkByHand(this));
        final AirSettingRow auto = new AirSettingRow(this, getString(R.string.air_update_auto), false);
        auto.withSwitch(check.auto(), (button, on) -> check.setAuto(on));
        plate.addView(updateRow, AirScreenKit.matchWidth());
        plate.addView(auto, AirScreenKit.matchWidth());
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        if (updateRow != null)
        {
            final UpdateCheck check = UpdateFlow.check(this);
            check.addListener(updateListener);
            // The kept manifest is read once the app is in front; About may be the first screen to ask.
            check.restore();
            showUpdateStatus();
        }
    }

    @Override
    protected void onPause()
    {
        if (updateRow != null)
        {
            UpdateFlow.check(this).removeListener(updateListener);
        }
        super.onPause();
    }

    /** What the last check found: checking, the latest version, a failure, or the version on offer. */
    private void showUpdateStatus()
    {
        if (updateRow == null)
        {
            return;
        }
        final UpdateCheck check = UpdateFlow.check(this);
        final UpdatePolicy.Entry entry = check.entry();
        final CharSequence detail;
        switch (check.status())
        {
            case CHECKING:
                detail = getString(R.string.air_update_checking);
                break;
            case FAILED:
                detail = getString(R.string.air_update_failed);
                break;
            case OFFLINE:
                detail = getString(R.string.air_update_offline);
                break;
            case LATEST:
                detail = getString(R.string.air_update_latest);
                break;
            default:
                detail = entry != null && check.hasOffer() ? getString(R.string.air_update_available, ltr(entry.version))
                                                           : null;
                break;
        }
        updateRow.detail(detail);
        updateRow.setEnabled(!check.checking());
    }

    /** The licences, with the licence of Khandaq itself under them; what Tox is stands in the card of links. */
    private void addLegalSection()
    {
        final AirSettingRow licences = new AirSettingRow(this, getString(R.string.Aboutpage_opensource), true)
                .icon(R.drawable.kq_ic_file_text);
        // KHANDAQ (task 19C, SET-14): the licences are read in the app, offline, as on iOS; no page of the site.
        licences.setOnClickListener(v -> AirLongTextActivity.openLicenses(this));
        AirScreenKit.addSection(column, getString(R.string.about_section_legal), getString(R.string.Aboutpage_license),
                                AirScreenKit.plateOf(this, licences));
    }

    /** Debug builds only: what the diagnostics say with the commits, and a row for each commit. */
    private void addDebugSection()
    {
        // Each line takes its own direction, so a translated line reads right to left and the Latin ones
        // keep their order; the words stay selectable for support, as before.
        final TextView details = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
        details.setTextIsSelectable(true);
        details.setText(SupportActions.diagnosticsText(this, true));

        final String gitHash = BuildConfig.GitHash;
        final String jniHash = MainActivity.getNativeLibGITHASH();
        final String toxcoreHash = MainActivity.getNativeLibTOXGITHASH();
        AirScreenKit.addSection(column, getString(R.string.about_section_debug), null, details,
                                AirScreenKit.plateOf(this,
                                                     commitRow(R.string.about_upstream_commit, gitHash,
                                                               "https://github.com/zoff99/ToxAndroidRefImpl/commit/"
                                                               + gitHash),
                                                     commitRow(R.string.about_jni_commit, jniHash,
                                                               "https://github.com/zoff99/ToxAndroidRefImpl/commit/"
                                                               + jniHash),
                                                     commitRow(R.string.about_toxcore_commit, toxcoreHash,
                                                               "https://github.com/zoff99/c-toxcore/commit/"
                                                               + toxcoreHash)));
    }

    private AirSettingRow commitRow(@StringRes final int title, final String hash, final String url)
    {
        final AirSettingRow row = new AirSettingRow(this, getString(title), true).detail(ltr(hash));
        row.setOnClickListener(v -> openUrl(url));
        return row;
    }

    /**
     * A row that only says a value, as valueRow on iOS: no chevron, not a button to TalkBack, its title
     * and value read as one; {@code spoken} is the value without the line breaks of {@code shown}.
     */
    private AirSettingRow valueRow(@StringRes final int title, final String shown, final String spoken)
    {
        final AirSettingRow row = new AirSettingRow(this, getString(title), false);
        row.setValue(ltr(shown));
        row.setClickable(false);
        row.setFocusable(false);
        ViewCompat.setAccessibilityDelegate(row, null);
        ViewCompat.setScreenReaderFocusable(row, true);
        row.setContentDescription(getString(title) + SpokenJoin.of(this).sentences + spoken);
        return row;
    }

    /** A Latin value (a version, a host, an address) keeps its order inside a right-to-left line. */
    private static String ltr(final String value)
    {
        return BidiFormatter.getInstance().unicodeWrap(value == null ? "" : value, TextDirectionHeuristicsCompat.LTR);
    }

    private void openUrl(String url)
    {
        try
        {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        }
        catch (Exception e)
        {
            Log.i(TAG, "openUrl:EE1:" + e.getMessage());
        }
    }
}
