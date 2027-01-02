package com.zoffcc.applications.trifa;

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.KhandaqSupport;
import org.khandaq.messenger.R;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import java.util.ArrayList;
import java.util.List;

import com.zoffcc.applications.trifa.ToxProfileImportHelper.ImportMode;

/**
 * KHANDAQ Settings (redesign, E18): sections by task. KHANDAQ (task 19C, G-28): the twelve sections of every client,
 * in their order (SettingsSection, design/DESIGN.md "Settings on the phone"), each opening a screen of its own, as on
 * iOS and the desktop; Advanced is gone, its rows stand in their sections. Rows are AirSettingRow on plates
 * (AirScreenKit), built in code; every switch and picker reads and writes the same prefs as before.
 */
public class SettingsTabFragment extends Fragment
        implements AirBlockList.Listener, AirBlockList.SnapshotCallback, AirTabPage
{
    private static final String TAG = "trifa.SettingsTab";

    /** The choices of ProfileAppearance in the order of the theme segment: match system, light, dark. */
    private static final String[] THEME_VALUES = {"0", "2", "1"};
    /** The densities of the chat list in the order of its segment: Regular, Compact. */
    private static final String[] CHAT_LIST_VALUES = {AppearanceDocument.DENSITY_REGULAR,
                                                      AppearanceDocument.DENSITY_COMPACT};
    /** The faces per script in the order of their segments. */
    private static final String[] LATIN_FACES = {AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_SYSTEM};
    private static final String[] ARABIC_FACES = {AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_NASKH,
                                                  AppearanceDocument.FACE_SYSTEM};

    /** KHANDAQ (task 19C, G-28): where the open section is kept while the activity is rebuilt. */
    private static final String STATE_SECTION = "kq_settings_section";
    /**
     * KHANDAQ (accessibility A-22, 22.12.2026): the keys of the controls of Appearance (AirFocusKeep) whose choice
     * makes the activity again, or which stand for the theme in force: the focus comes back to them.
     */
    static final String KEY_MODE = "mode";
    static final String KEY_BLACK = "black";
    static final String KEY_COLOURS = "colours";
    static final String KEY_WALLPAPER = "wallpaper";
    static final String KEY_RESTORE = "appearance:restore";

    /** The fragment's whole screen, where the bar of a theme's preview stands at the bottom. */
    @Nullable
    private FrameLayout screenRoot;
    /** KHANDAQ (task 16, stage 2b, part 2): Apply and Cancel of a theme previewed on Appearance; null without one. */
    @Nullable
    private View previewBar;
    /** KHANDAQ (accessibility A-21): the text settings of Appearance while it is open: a size may wait to be chosen. */
    @Nullable
    private AirTextSettings textSettings;
    /** The list of sections. */
    private View settingsContent;
    /** A section's screen: its rows above its preferences (SettingsActivity), its rows below them. */
    private android.widget.ScrollView sectionScreen;
    private LinearLayout sectionTop;
    private View sectionPrefs;
    private LinearLayout sectionBottom;
    /** The section on screen, null over the list of sections. */
    @Nullable
    private SettingsSection shownSection;
    /** Appearance, which shows the theme in use. */
    @Nullable
    private AirSettingRow appearanceRow;
    @Nullable
    private AirSettingRow blockedRow;
    /** KHANDAQ (redesign, E18): the network state in words, opening the Network screen. */
    private AirSettingRow connectionRow;
    /** The state the Connection row and the block over it show now, so the poll writes them only when it moves. */
    @Nullable
    private AirModel.NetworkState shownConnectionState;
    /** KHANDAQ (redesign v2, C11 Network): the state in the kit's block at the top of Network ("Online"). */
    @Nullable
    private TextView networkState;
    /** KHANDAQ (redesign v2, E4): your tile, name and node at the top of the list of sections. */
    @Nullable
    private AirProfileCard profileCard;
    private boolean viewGone = true;

    // KHANDAQ (#2): profile export/import run their own SAF pickers from Settings directly, so the
    // maintenance screen no longer flashes in between. Launchers must be registered before the
    // fragment reaches STARTED, so they are registered in onCreate().
    private ActivityResultLauncher<String[]> importProfileLauncher;
    private ActivityResultLauncher<String> exportProfileLauncher;
    // KHANDAQ (re-audit 2026-08-21, R-06): this row was the one place a normal user met "export", and
    // it went straight to the raw private key. It now offers the encrypted backup first, so the
    // encrypted container is what the ordinary migration/backup workflow actually produces.
    private ActivityResultLauncher<String> backupCreateLauncher;
    private char[] pendingBackupPassphrase;
    private PlaintextExportGate exportGate;
    /** E21: the plate of Export and Import; what came of a move stands under it. */
    @Nullable
    private View transferPlate;
    /** E21: the plate of the notification rows; a system page that does not open is said under it. */
    @Nullable
    private View notificationsPlate;
    /** KHANDAQ (sounds v2, 30.11): Sound set, whose value follows a choice made on its screen. */
    @Nullable
    private AirSettingRow soundSetRow;
    /** KHANDAQ (task 16, stage 3): Chat wallpaper of Appearance, its value the wallpaper of every chat. */
    @Nullable
    private AirSettingRow wallpaperRow;
    /**
     * KHANDAQ (10.12.2026): Allow notifications of Settings > Notifications, shown while Android does not show
     * Khandaq's notifications (NotificationPermission); null while that section is closed.
     */
    @Nullable
    private AirSettingRow allowNotificationsRow;
    /**
     * KHANDAQ (parity GRP-08): Only when someone mentions you, disabled while notifications are off; null while
     * Notifications is closed.
     */
    @Nullable
    private AirSettingRow mentionsOnlyRow;
    /** A row that cannot be used now, as a disabled control of the system. */
    private static final float DISABLED_ROW_ALPHA = 0.38f;
    /** KHANDAQ (parity GRP-09): Hidden in groups of Privacy, its value how many; null while Privacy is closed. */
    @Nullable
    private AirSettingRow hiddenMembersRow;
    /** KHANDAQ (task 16, stage 5): Export appearance; what came of a file written stands under it. */
    @Nullable
    private AirSettingRow exportAppearanceRow;
    /** KHANDAQ (task 16, stage 5): Import appearance; why the scanner closed without a code stands under it. */
    @Nullable
    private AirSettingRow importAppearanceRow;
    /** KHANDAQ (MSG-45): Double-tap reaction of Chats, which Hide emoji of living beings changes; null while closed. */
    @Nullable
    private AirSettingRow quickReactionSettingRow;
    private ActivityResultLauncher<String> appearanceSaveLauncher;
    private ActivityResultLauncher<String[]> appearanceOpenLauncher;
    private ActivityResultLauncher<Intent> appearanceScanLauncher;
    /** Whether Include my photo was on when Save as a file was tapped. */
    private boolean appearanceIncludePhoto;
    /** KHANDAQ (task 16, stage 5): the ways out of the sheets of Export and Import appearance. */
    private final AirAppearanceExchange.Host appearanceHost = new AirAppearanceExchange.Host()
    {
        @Override
        public void saveAs(@NonNull final String name, final boolean includePhoto)
        {
            appearanceIncludePhoto = includePhoto;
            launch(() -> appearanceSaveLauncher.launch(name));
        }

        @Override
        public void chooseFile()
        {
            launch(() -> appearanceOpenLauncher.launch(new String[]{"*/*"}));
        }

        @Override
        public void scan()
        {
            final Context context = getContext();
            if (context != null)
            {
                launch(() -> appearanceScanLauncher.launch(new Intent(context, QrScanActivity.class)));
            }
        }

        private void launch(final Runnable start)
        {
            try
            {
                start.run();
            }
            catch (RuntimeException e)
            {
                // No app takes the system's open or save (a phone without DocumentsUI).
                Log.i(TAG, "appearance: no picker");
            }
        }
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);

        importProfileLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri ->
        {
            final AppCompatActivity a = (AppCompatActivity) getActivity();
            if (a != null && uri != null)
            {
                ToxProfileImportHelper.handlePickedUri(a, uri, ImportMode.REPLACE_EXISTING, null, transferPlate);
            }
        });

        exportProfileLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument("application/octet-stream"), uri ->
                {
                    final AppCompatActivity a = (AppCompatActivity) getActivity();
                    if (a != null && uri != null)
                    {
                        ToxProfileImportHelper.handleExportDestination(a, uri, transferPlate);
                    }
                });

        // KHANDAQ (re-audit 2026-08-21, R-06): destination picker for the encrypted .kbk backup, the
        // new default of this row.
        backupCreateLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument(PasswordBackupHelper.MIME_TYPE), uri ->
                {
                    final char[] pp = pendingBackupPassphrase;
                    pendingBackupPassphrase = null;
                    final Activity a = getActivity();
                    if (uri != null && pp != null && a != null)
                    {
                        PasswordBackupHelper.performBackup(a, uri, pp, transferPlate);
                    }
                    else if (pp != null)
                    {
                        java.util.Arrays.fill(pp, '\0');   // picker cancelled - never leave it in memory
                    }
                });

        exportGate = new PlaintextExportGate(this, () -> getActivity());

        // KHANDAQ (task 16, stage 5): Save as a file, Choose a file and Scan a code of Export and Import appearance.
        appearanceSaveLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument(KqExchange.MIME), uri -> {
                    final Activity a = getActivity();
                    if (a != null && uri != null)
                    {
                        AirAppearanceExchange.write(a, uri, appearanceIncludePhoto, exportAppearanceRow);
                    }
                });
        appearanceOpenLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            final Activity a = getActivity();
            if (a != null && uri != null)
            {
                startActivity(AirAppearanceImportActivity.forFile(a, uri));
            }
        });
        appearanceScanLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                                                           result -> {
            final Activity a = getActivity();
            if (a == null)
            {
                return;
            }
            if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null)
            {
                // The link of ours the codes hold, as if pasted (docs/LINKS.md section 7): the router opens a look's
                // preview, a person's or a group's card, or says why it does not open. An ID, a key or a code not
                // ours is no link of Khandaq, and what a code not ours says is never kept.
                final QrCodes.Outcome outcome = QrCodes.read(QrScanActivity.codesOf(result.getData()));
                if (outcome.text != null)
                {
                    LinkRouter.open(a, outcome.text);
                }
                else
                {
                    AirSheet.sayUnderOrTell(importAppearanceRow, a, getString(R.string.air_appearance_import),
                                            getString(R.string.link_error_not_khandaq), false);
                }
                return;
            }
            final String error = result.getData() == null
                                 ? null : result.getData().getStringExtra(QrScanActivity.EXTRA_ERROR);
            if (QrScanActivity.ERROR_PERMISSION.equals(error) || QrScanActivity.ERROR_CAMERA.equals(error))
            {
                AirSheet.sayUnderOrTell(importAppearanceRow, a, getString(R.string.air_appearance_import),
                                        getString(QrScanActivity.ERROR_PERMISSION.equals(error)
                                                  ? R.string.air_nc_scan_needs_camera
                                                  : R.string.air_nc_scan_camera_failed), true);
            }
        });
    }

    @Nullable
    @Override
    public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState)
    {
        return inflater.inflate(R.layout.fragment_settings_tab, container, false);
    }

    @Override
    public void onViewCreated(View view, @Nullable Bundle savedInstanceState)
    {
        super.onViewCreated(view, savedInstanceState);

        screenRoot = view instanceof FrameLayout ? (FrameLayout) view : null;
        settingsContent = view.findViewById(R.id.settings_tab_content);
        sectionScreen = view.findViewById(R.id.settings_tab_section);
        sectionTop = view.findViewById(R.id.settings_tab_section_top);
        sectionPrefs = view.findViewById(R.id.settings_tab_section_prefs);
        sectionBottom = view.findViewById(R.id.settings_tab_section_bottom);
        final LinearLayout column = view.findViewById(R.id.settings_tab_column);
        final Context context = view.getContext();

        // KHANDAQ (task 19C, G-28): the sections, in the order of every client, each opening a screen of its own
        // (design/DESIGN.md, "Settings on the phone"); Help and About on a plate of their own, as on iOS, and
        // Debugging only in a debug build. The language is a row of this list, after Appearance, as on every
        // client, and stands in no section.
        // KHANDAQ (redesign v2, the kit's Settings): the profile card first, where your name and the state of your
        // node stand since the top bar of Chats took their place (E4).
        profileCard = AirProfileCard.inflate(LayoutInflater.from(context), column, new AirProfileCard.Actions()
        {
            @Override
            public void openProfile()
            {
                final Activity activity = getActivity();
                if (activity instanceof MainActivity)
                {
                    ((MainActivity) activity).open_profile_activity();
                }
            }

            @Override
            public void openNetwork()
            {
                AirNetworkActivity.open(requireContext());
            }

            @Override
            public void showQr()
            {
                // The code full screen, as My profile shows it (task 20, D2): with our ID, the copies and Share (W1).
                final Activity activity = getActivity();
                final String id = ProfileContentFragment.myIdNow();
                if (activity != null && id != null)
                {
                    final String own = TRIFAGlobals.global_my_name;
                    AirQrFullScreen.showOwn(activity, OwnLink.of(id, own), own, id);
                }
            }
        });
        showProfileCard(false);
        // KHANDAQ (QA 18.12.2026, the kit's Settings): the card on the ground, the page under it the surface.
        final LinearLayout cardPlate = AirScreenKit.plateOf(context, profileCard.view());
        cardPlate.setBackgroundResource(R.drawable.air_bg_plate_ground);
        AirScreenKit.addSection(column, null, null, cardPlate);

        // KHANDAQ (redesign v2, C11): the kit's groups, set apart by a gap smaller than between sections of a screen,
        // so that the list reads as one; every row with its glyph. Since the shots of W1 the rows lie flat on the
        // page, as the kit's, with no card under them (a row is still sunken while pressed).
        final int groupGap = getResources().getDimensionPixelSize(R.dimen.kq_space_12);
        for (final List<SettingsSection> group : SettingsSection.groups(BuildConfig.DEBUG))
        {
            final List<View> rows = new ArrayList<>();
            for (final SettingsSection section : group)
            {
                final AirSettingRow row = sectionRow(context, section);
                rows.add(row);
                if (section == SettingsSection.APPEARANCE)
                {
                    appearanceRow = row;
                    rows.add(languageRow(context));
                }
            }
            final View plate = AirScreenKit.addSection(column, null, null, flatRows(context, rows));
            ((ViewGroup.MarginLayoutParams) plate.getLayoutParams()).topMargin = groupGap;
        }
        showAppearanceValue();

        viewGone = false;
        AirBlockList.addListener(this);

        // A section's preferences the activity brought back from before it was rebuilt stand in no screen.
        showSectionPreferences(null);
        // Back on the section that was open: after a new theme, Appearance. A new language starts the app anew with
        // Settings asked for, and Settings opens on this list, where its row is (design/DESIGN.md).
        SettingsSection reopen = null;
        if (savedInstanceState != null)
        {
            reopen = SettingsSection.named(savedInstanceState.getString(STATE_SECTION));
        }
        // KHANDAQ (accessibility A-22): the control a remake was asked from gets the focus back on the section made
        // again; a key no section takes goes too.
        final String focusKey = AirFocusKeep.takeKept();
        if (reopen != null)
        {
            openSection(reopen);
            AirFocusKeep.restore(sectionScreen, focusKey);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        if (shownSection != null)
        {
            outState.putString(STATE_SECTION, shownSection.name());
        }
    }

    /** The rows of a group of the list, flat on the page as the kit's, with no card under them. */
    private static View flatRows(final Context context, final List<View> rows)
    {
        final LinearLayout group = new LinearLayout(context);
        group.setOrientation(LinearLayout.VERTICAL);
        for (final View row : rows)
        {
            group.addView(row, AirScreenKit.matchWidth());
        }
        return group;
    }

    /** A row of the list of Settings: it opens its section, About its own screen. */
    private AirSettingRow sectionRow(final Context context, final SettingsSection section)
    {
        if (section == SettingsSection.ABOUT)
        {
            return navigationRow(context, section.title, this::openAbout).icon(section.icon);
        }
        final AirSettingRow row = new AirSettingRow(context, getString(section.title), true).icon(section.icon);
        row.setOnClickListener(v -> openSection(section));
        return row;
    }

    /**
     * About is a screen of its own, and this is the one place that starts it, as on iOS (G-21): its row of the
     * list, and a section that asks for About.
     */
    private void openAbout()
    {
        final Activity activity = getActivity();
        if (activity != null)
        {
            activity.startActivity(new Intent(activity, Aboutpage.class));
        }
    }

    /** The title over Settings: the section on screen, or Settings over the list of sections. */
    @StringRes
    int titleRes()
    {
        return shownSection != null ? shownSection.title : R.string.tab_settings;
    }

    /** The section on screen, null over the list of sections. */
    @Nullable
    SettingsSection shownSection()
    {
        return shownSection;
    }

    /**
     * Opens a section's screen: the rows built here, the section's preferences (SettingsActivity), then the rows
     * that close it. Only the open section has rows, so a row's field is null while its section is closed.
     */
    void openSection(final SettingsSection section)
    {
        if (!isAdded() || sectionScreen == null)
        {
            return;
        }
        if (section == SettingsSection.ABOUT)
        {
            openAbout();
            return;
        }
        final Context context = requireContext();
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        dropSectionRows();
        switch (section)
        {
            case APPEARANCE:
                // KHANDAQ (task 16, stage 2b, part 2): Mode, then the theme cards with Black under them, the text
                // settings, the chat list, and Restore at the bottom (design/DESIGN.md "Themes on the clients").
                // KHANDAQ (redesign v2, C11): the kit's Appearance: the Mode segment under its heading with no card;
                // the theme cards under theirs in the kit's grid, no card either; Black background, Your colours and
                // Chat wallpaper on a card after them.
                AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_mode), null,
                                        modeSegment(context));
                AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_theme), null,
                                        themeCards(context),
                                        AirScreenKit.plateOf(context, blackRow(context), coloursRow(context),
                                                             wallpaperRow(context)));
                // KHANDAQ (task 16, stage 4): the text settings in the order of iOS (design/DESIGN.md "Font settings").
                final AirTextSettings text = new AirTextSettings(context, this::showAppearanceAgain,
                                                                 this::remakeInInterfaceSize);
                textSettings = text;
                // KHANDAQ (redesign v2, C11): each size's presets under its heading with no card, as the kit; the
                // preview between the presets of the message size and its card.
                AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_message_size), null,
                                        text.messagePresets(), text.preview(), text.messagePlate());
                AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_interface_size), null,
                                        text.interfacePresets(), text.interfacePlate());
                AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_font_per_script), null,
                                        AirScreenKit.plateOf(context, latinFaceRow(context), arabicFaceRow(context)));
                AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_line_spacing), null,
                                        text.spacingSegment(), text.spacingPlate());
                AirScreenKit.addSection(sectionTop, null, null, AirScreenKit.plateOf(context, chatListRow(context)));
                // KHANDAQ (task 16, stage 5): Export and Import appearance, above Restore default appearance.
                AirScreenKit.addSection(sectionBottom, null, null,
                                        AirScreenKit.plateOf(context, exportAppearanceRow(context),
                                                             importAppearanceRow(context)));
                AirScreenKit.addSection(sectionBottom, null, null, AirScreenKit.plateOf(context, restoreRow(context)));
                showPreviewBar(context);
                break;
            case NOTIFICATIONS:
                addNotificationRows(context, prefs);
                break;
            case SOUNDS:
                addSoundRows(context, prefs);
                break;
            case PRIVACY:
                addPrivacyRows(context, prefs);
                break;
            case CHATS:
                // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1): Text formatting after Hide emoji of living beings,
                // with no line under either, as on the desktop. KHANDAQ (redesign v2, C11 Chats; main, 17.12.2026):
                // the kit's group of Hide emoji and Colored names on one card, Text formatting between them in the
                // contract's order, and the line of Hide emoji as the group's one footnote under it.
                AirScreenKit.addSection(sectionBottom, null, getString(R.string.settings_hide_living_emoji_hint),
                                        AirScreenKit.plateOf(context, livingBeingEmojiRow(context, prefs),
                                                             textFormattingRow(context, prefs),
                                                             coloredNamesRow(context, prefs)));
                // KHANDAQ (task 43, SET-16; docs/VIDEO-MESSAGES.md section 2): Mirror video messages on a card of its
                // own after them, its line as the footnote, as iOS; the desktop has none yet (phones first).
                AirScreenKit.addSection(sectionBottom, null, getString(R.string.circle_mirror_setting_note),
                                        AirScreenKit.plateOf(context, mirrorVideoMessagesRow(context, prefs)));
                // KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 4.1): Double-tap reaction on a card of its own after
                // it, its line as the footnote, as on iOS.
                AirScreenKit.addSection(sectionBottom, null, getString(R.string.quick_reaction_setting_note),
                                        AirScreenKit.plateOf(context, quickReactionRow(context, prefs)));
                break;
            case DATA_AND_STORAGE:
                // KHANDAQ (redesign v2, C11): under its heading, its line under the choices as the kit's footnote.
                AirScreenKit.addSection(sectionTop, getString(R.string.settings_attachment_download),
                                        getString(R.string.air_settings_attachments_note),
                                        attachmentDownloadChoices(context, prefs));
                break;
            case PROFILE_TRANSFER:
                addTransferRows(context);
                break;
            case NETWORK:
                addNetworkRows(context);
                break;
            case HELP:
                addHelpRows(context);
                break;
            default:
                // Calls, Startup and Debugging: their preferences alone.
                break;
        }
        final boolean preferences = SettingsActivity.GeneralPreferenceFragment.platesIn(section) > 0
                                    || section == SettingsSection.DEBUGGING;
        final int gap = getResources().getDimensionPixelSize(R.dimen.kq_space_24);
        sectionPrefs.setPaddingRelative(0, preferences && sectionTop.getChildCount() > 0 ? gap : 0, 0, 0);
        final ViewGroup.MarginLayoutParams bottom = (ViewGroup.MarginLayoutParams) sectionBottom.getLayoutParams();
        bottom.topMargin = sectionBottom.getChildCount() > 0 && (preferences || sectionTop.getChildCount() > 0) ? gap
                                                                                                               : 0;
        sectionBottom.setLayoutParams(bottom);
        showSectionPreferences(preferences ? SettingsActivity.GeneralPreferenceFragment.forSection(section) : null);

        shownSection = section;
        settingsContent.setVisibility(View.GONE);
        sectionScreen.scrollTo(0, 0);
        sectionScreen.setVisibility(View.VISIBLE);
        showTitle();
        followConnection(isResumed() && !isHidden());
        if (blockedRow != null)
        {
            AirBlockList.snapshotAsync(this);
        }
    }

    /**
     * KHANDAQ (task 16, stage 4): Appearance drawn again where it stood, after Default put back the text settings and
     * the faces of their rows. KHANDAQ (accessibility A-22): the focus stays on the control that holds it, or comes to
     * the one with {@code focusKey}.
     */
    private void showAppearanceAgain(@NonNull final String focusKey)
    {
        if (sectionScreen == null || shownSection != SettingsSection.APPEARANCE)
        {
            return;
        }
        final int scrolled = sectionScreen.getScrollY();
        final String held = AirFocusKeep.keyNow(sectionScreen, focusKey);
        openSection(SettingsSection.APPEARANCE);
        final android.widget.ScrollView screen = sectionScreen;
        screen.post(() -> screen.scrollTo(0, scrolled));
        AirFocusKeep.restore(screen, held);
    }

    /**
     * KHANDAQ (task 16, stage 4): a new interface size is drawn by an activity made in it (KqInterfaceSize), with the
     * cross-fade of a new theme; the activity comes back on Appearance. KHANDAQ (accessibility A-21, A-22): the focus
     * with it, on the control that holds it when it is made again (a step of the slider waits for a pause, meanwhile
     * the focus may have gone on), or on the one with {@code focusKey}. A remake already under way (a theme chosen
     * while a step waited) makes it in the new size: no second one.
     */
    private void remakeInInterfaceSize(@NonNull final String focusKey)
    {
        remakeInInterfaceSize(getActivity(), sectionScreen, focusKey);
    }

    /**
     * The same for {@code activity} showing {@code screen}. KHANDAQ (accessibility A-21): never for an activity that
     * finishes, as one closed by Back while a step waits for its pause, which is chosen as the screen pauses: the size
     * stays in the profile, and an activity made again as it finishes may open again after the exit.
     */
    static void remakeInInterfaceSize(@Nullable final Activity activity, @Nullable final View screen,
                                      @NonNull final String focusKey)
    {
        if (activity != null && !activity.isChangingConfigurations() && !activity.isFinishing())
        {
            ThemeTransitionHelper.recreateWithCrossfade(
                    activity, screen != null ? AirFocusKeep.keyNow(screen, focusKey) : focusKey);
        }
    }

    /** Back to the list of sections. */
    private void closeSection()
    {
        // KHANDAQ (accessibility A-21): a size that waits for its pause is chosen as the section is left, and the
        // remake it asks for puts the theme in force back too.
        final boolean resized = textSettings != null && textSettings.chooseWaiting();
        // Back, or leaving Appearance for another tab, cancels a theme's preview: the screen is made again in the
        // theme in force.
        final Activity activity = getActivity();
        if (ProfileAppearance.cancelPreview() && activity != null && !resized)
        {
            ThemeTransitionHelper.recreateWithCrossfade(activity);
        }
        shownSection = null;
        followConnection(false);
        showSectionPreferences(null);
        dropSectionRows();
        if (sectionScreen != null)
        {
            sectionScreen.setVisibility(View.GONE);
        }
        if (settingsContent != null)
        {
            settingsContent.setVisibility(View.VISIBLE);
        }
        showAppearanceValue();
        showTitle();
    }

    /** Empties the section's screen; the fields of its rows go with them. */
    private void dropSectionRows()
    {
        if (textSettings != null)
        {
            // KHANDAQ (accessibility A-21): a size that waits for its pause is kept as its rows go.
            textSettings.chooseWaiting();
            textSettings = null;
        }
        if (sectionTop != null)
        {
            sectionTop.removeAllViews();
        }
        if (sectionBottom != null)
        {
            sectionBottom.removeAllViews();
        }
        dropPreviewBar();
        blockedRow = null;
        connectionRow = null;
        shownConnectionState = null;
        networkState = null;
        transferPlate = null;
        notificationsPlate = null;
        soundSetRow = null;
        wallpaperRow = null;
        allowNotificationsRow = null;
        mentionsOnlyRow = null;
        hiddenMembersRow = null;
        exportAppearanceRow = null;
        importAppearanceRow = null;
        quickReactionSettingRow = null;
    }

    /** The preferences of the open section in their place on its screen; null takes them away. */
    private void showSectionPreferences(@Nullable final android.app.Fragment fragment)
    {
        final Activity activity = getActivity();
        if (activity == null)
        {
            return;
        }
        try
        {
            final android.app.FragmentManager fragments = activity.getFragmentManager();
            if (fragment != null)
            {
                fragments.beginTransaction().replace(R.id.settings_tab_section_prefs, fragment)
                         .commitAllowingStateLoss();
                return;
            }
            final android.app.Fragment shown = fragments.findFragmentById(R.id.settings_tab_section_prefs);
            if (shown != null)
            {
                fragments.beginTransaction().remove(shown).commitAllowingStateLoss();
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "showSectionPreferences:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (redesign v2, C11): the action the header shows as a glyph for the open section (AirScreenKit.BarAction),
     * null for none: on Appearance the kit's reset, which asks first as its row did.
     */
    @Nullable
    AirScreenKit.BarAction barAction()
    {
        if (shownSection == SettingsSection.APPEARANCE)
        {
            return new AirScreenKit.BarAction(R.drawable.kq_ic_rotate_ccw, R.string.air_settings_restore_appearance,
                                              () -> {
                                                  final Context context = getContext();
                                                  if (isAdded() && context != null)
                                                  {
                                                      askRestoreAppearance(context);
                                                  }
                                              });
        }
        return null;
    }

    /** The header names the open section, while Settings is on screen. */
    private void showTitle()
    {
        if (!isHidden() && getActivity() instanceof AppCompatActivity)
        {
            MainHeaderBrandingHelper.setTitle((AppCompatActivity) getActivity(), titleRes());
        }
        // KHANDAQ (redesign v2): a section is a screen of its own, with the up arrow and without the tabs.
        if (getActivity() instanceof MainActivity)
        {
            ((MainActivity) getActivity()).onSettingsSectionChanged();
        }
    }

    /**
     * The Appearance row shows the name of the theme in use (design/DESIGN.md, "Themes on the clients"); while the
     * person's colours are the theme, "Your colours", never the name of their base, whose colours are not in force.
     */
    private void showAppearanceValue()
    {
        final Context context = getContext();
        if (appearanceRow == null || context == null)
        {
            return;
        }
        appearanceRow.setValue(appearanceValue(context));
    }

    /** The value of the Appearance row (showAppearanceValue). */
    @NonNull
    static String appearanceValue(@NonNull final Context context)
    {
        if (ProfileAppearance.preview() == null
            && AppearanceDocument.THEME_CUSTOM.equals(ProfileAppearance.theme()))
        {
            return context.getString(R.string.air_colours_title);
        }
        return AirThemeCards.name(context, ProfileAppearance.paletteTheme());
    }

    /** The words of a dark_mode_pref value, as the theme segment says them. */
    @StringRes
    static int themeWord(final String darkModePref)
    {
        if (THEME_VALUES[1].equals(darkModePref))
        {
            return R.string.air_theme_light;
        }
        if (THEME_VALUES[2].equals(darkModePref))
        {
            return R.string.air_theme_dark;
        }
        return R.string.air_theme_system;
    }

    private void addNotificationRows(final Context context, final SharedPreferences prefs)
    {
        // KHANDAQ (task 19C, NOT-05): Notify about new messages and Sound, read since the first versions and without a
        // row since the redesign, so a phone that had turned them off had no way to turn them on; the desktop's order.
        // KHANDAQ (10.12.2026): the way back after a refusal of the permission, or notifications turned off in the
        // phone's settings: the system's dialog while Android still offers it, else the phone's page of them.
        final AirSettingRow allow = navigationRow(context, R.string.air_settings_allow_notifications,
                                                  this::allowNotifications);
        allow.detail(getString(R.string.air_settings_allow_notifications_note));
        allowNotificationsRow = allow;
        showAllowNotifications();
        final AirSettingRow notify = new AirSettingRow(context, getString(R.string.air_settings_notify), false);
        notify.withSwitch(MainActivity.PREF__notification,
                          (button, checked) -> {
                              NotificationPreference.set(prefs, NotificationPreference.KEY_NOTIFY, checked);
                              showMentionsOnlyEnabled();
                          });
        // KHANDAQ (task 18, A6; DESIGN-spaces.md 9.2): Notification content, the four levels, in place of Show message
        // text and in the desktop's words; its note says that the words themselves can tell who wrote them.
        // KHANDAQ (redesign v2, C11): inline, the kit's check rows under their heading, the note under them.
        final View preview = notificationLevelChoices(context, prefs);
        final AirSettingRow sound = new AirSettingRow(context, getString(R.string.air_settings_notification_sound),
                                                      false);
        sound.withSwitch(MainActivity.PREF__notification_sound,
                         (button, checked) -> NotificationPreference.set(prefs, NotificationPreference.KEY_SOUND,
                                                                         checked));
        // KHANDAQ (task 19C, NOT-09): Sound while Busy, as on the desktop: Busy is picked on My profile.
        final AirSettingRow busySound = new AirSettingRow(context, getString(R.string.air_settings_busy_sound), false);
        busySound.detail(getString(R.string.air_settings_busy_sound_note));
        busySound.withSwitch(OwnStatus.busySound(context),
                             (button, checked) -> OwnStatus.setBusySound(prefs, checked));
        // KHANDAQ (testers' ideas, 0.2.67): the notification the background service has to show can be hidden in the
        // phone's settings of its channel, and Khandaq keeps receiving messages without it. Before Android 8 there
        // are no channels and no such page, so there is no row either.
        AirSettingRow background = null;
        if (HelperToxNotification.hasChannelSettings(Build.VERSION.SDK_INT))
        {
            background = navigationRow(context, R.string.air_settings_background_notification,
                                       this::openBackgroundNotificationSettings);
            background.detail(getString(R.string.air_settings_background_notification_note));
        }
        notificationsPlate = AirScreenKit.plateOf(context, allow, notify);
        AirScreenKit.addSection(sectionTop, null, null, notificationsPlate);
        AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_notify_level),
                                getString(R.string.air_settings_notify_level_note), preview);
        AirScreenKit.addSection(sectionTop, null, null, AirScreenKit.plateOf(context, sound, busySound));
        // KHANDAQ (parity GRP-08, docs/DESIGN-group-mentions-hidden.md section 2): Groups, with the desktop's switch.
        final AirSettingRow mentionsOnly = new AirSettingRow(context, getString(R.string.air_settings_mentions_only),
                                                             false);
        mentionsOnly.detail(getString(R.string.air_settings_mentions_only_note));
        mentionsOnly.withSwitch(GroupAttention.mentionsOnly,
                                (button, checked) -> NotificationPreference.set(prefs,
                                                                                GroupAttention.PREF_MENTIONS_ONLY,
                                                                                checked));
        mentionsOnlyRow = mentionsOnly;
        showMentionsOnlyEnabled();
        AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_groups_title), null,
                                AirScreenKit.plateOf(context, mentionsOnly));
        // KHANDAQ (parity X-2, X-7; docs/PARITY-settings.md, Notifications): Background notification last, after
        // Groups, with no heading of its own.
        if (background != null)
        {
            AirScreenKit.addSection(sectionTop, null, null, AirScreenKit.plateOf(context, background));
        }
    }

    /** Only when someone mentions you can be turned only while notifications are on; off, it keeps its value. */
    private void showMentionsOnlyEnabled()
    {
        if (mentionsOnlyRow != null)
        {
            final boolean on = NotificationPreference.notificationsOn();
            mentionsOnlyRow.setEnabled(on);
            mentionsOnlyRow.setAlpha(on ? 1f : DISABLED_ROW_ALPHA);
        }
    }

    private void addSoundRows(final Context context, final SharedPreferences prefs)
    {
        // KHANDAQ (sounds, 29.11): message_in and message_out in the chat on screen (docs/SOUNDS.md, rule 7), on by
        // default. KHANDAQ (sounds v2, 30.11): it stands in Sounds, under Sound set (rule 9), with its stored key.
        final AirSettingRow chatSounds = new AirSettingRow(context, getString(R.string.air_settings_chat_sounds), false);
        chatSounds.withSwitch(ChatSoundPreference.on, (button, checked) -> ChatSoundPreference.set(prefs, checked));
        // KHANDAQ (sounds v2, 30.11): Sounds (docs/SOUNDS.md, rules 9 and 12): the set this device plays, the
        // vibration, then Sounds in chat.
        soundSetRow = navigationRow(context, R.string.air_sound_set,
                                    () -> startActivity(new Intent(context, AirSoundSetActivity.class)));
        soundSetRow.setValue(AirSoundSetActivity.summary(context));
        // KHANDAQ (redesign v2, C11): the kit's cards: Sounds in chat on its own, its note under it as a footnote.
        AirScreenKit.addSection(sectionTop, null, null,
                                AirScreenKit.plateOf(context, soundSetRow, vibrationRow(context, prefs)));
        AirScreenKit.addSection(sectionTop, null, getString(R.string.air_settings_chat_sounds_note),
                                AirScreenKit.plateOf(context, chatSounds));
    }

    private void addPrivacyRows(final Context context, final SharedPreferences prefs)
    {
        // Privacy: what this phone tells others (PrivacyPreference), the keyboard and the screen (the section's
        // preferences), then the keys blocked on this device (design/DESIGN.md, "Block, on every client"), whose note
        // closes the section under their plate.
        final AirSettingRow readReceipts = new AirSettingRow(context, getString(R.string.air_privacy_read_receipts), false);
        readReceipts.withSwitch(PrivacyPreference.sendsSeenReceipts,
                                (button, checked) -> PrivacyPreference.setSeenReceipts(prefs, checked));
        final AirSettingRow typing = new AirSettingRow(context, getString(R.string.air_privacy_typing), false);
        typing.withSwitch(PrivacyPreference.sendsTyping, (button, checked) -> PrivacyPreference.setTyping(prefs, checked));
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 10): the default timer of new chats, after Show that I'm
        // typing.
        // KHANDAQ (redesign v2, C11): a client row with the timer, as iOS has it (the kit has no such row).
        final AirSettingRow autoDelete = new AirSettingRow(context, getString(R.string.air_autodelete_title), true)
                .icon(R.drawable.kq_ic_timer);
        autoDelete.detail(getString(R.string.air_autodelete_default_note));
        autoDelete.setValue(AutoDeleteWords.name(context, AutoDeleteFriend.defaultPeriod()));
        // Under the choices, always, the note of older apps (section 11, rule 3; the audit of MSG-34, 2e). KHANDAQ
        // (docs/KEEP-HISTORY.md, SYS-08): the choices open on the default read again now, never on one that did not
        // read, and a pick does not go over one; the row shows what was read.
        autoDelete.setOnClickListener(v -> {
            final long held;
            try
            {
                held = AutoDeleteFriend.defaultPeriodOrFail();
            }
            catch (AutoDeleteBook.NotRead e)
            {
                AutoDeleteWords.notReady(context);
                return;
            }
            autoDelete.setValue(AutoDeleteWords.name(context, held));
            AutoDeleteWords.choose(
                    context, getString(R.string.air_autodelete_title),
                    getString(R.string.air_autodelete_default_note) + "\n"
                    + getString(R.string.air_autodelete_note_old),
                    held, period -> {
                        try
                        {
                            AutoDeleteFriend.setDefaultPeriod(period);
                        }
                        catch (AutoDeleteBook.NotRead e)
                        {
                            AutoDeleteWords.notReady(context);
                            return;
                        }
                        autoDelete.setValue(AutoDeleteWords.name(context, period));
                    });
        });
        // KHANDAQ (task 31, section 10 rule 3): Apply to chats, under it: the default made the timer of the chats chosen.
        final AirSettingRow applyToChats = new AirSettingRow(context, getString(R.string.air_autodelete_apply), true);
        applyToChats.setId(R.id.air_autodelete_apply_row);
        applyToChats.setOnClickListener(v -> AutoDeleteWords.applyToChats(context));
        // KHANDAQ (redesign v2, C11): the kit's card of the two switches with the note of the receipts under it, as a
        // footnote; the default timer and Apply to chats, client rows, on a card of their own after it.
        AirScreenKit.addSection(sectionTop, null, getString(R.string.air_privacy_read_receipts_note),
                                AirScreenKit.plateOf(context, readReceipts, typing));
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 6): after Show that I'm typing, on a card of its own for
        // its note: what the setting cannot hide, whatever is chosen, and that it is mutual.
        AirScreenKit.addSection(sectionTop, null, getString(R.string.air_privacy_online_seen_note),
                                AirScreenKit.plateOf(context, onlineSeenByRow(context)));
        AirScreenKit.addSection(sectionTop, null, null, AirScreenKit.plateOf(context, autoDelete, applyToChats));
        // KHANDAQ (task 18, A4; docs/DESIGN-spaces.md 13.2): Lock, on every client in Privacy. KHANDAQ (parity X-2):
        // after Incognito keyboard and Block screenshots, the section's preferences, and before Blocked.
        final Intent lockScreen = new Intent(context, AirLockSettingsActivity.class);
        // KHANDAQ (redesign v2, C11): the kit's glyphs of Password and PIN and of Blocked; Hidden in groups, a client
        // row, the eye, as iOS has it (main, 17.12.2026: one glyph on both phones).
        final AirSettingRow lock = navigationRow(context, R.string.air_lock_title, () -> startActivity(lockScreen))
                .icon(R.drawable.kq_ic_key_round);
        AirScreenKit.addSection(sectionBottom, null, null, AirScreenKit.plateOf(context, lock));
        blockedRow = new AirSettingRow(context, getString(R.string.air_blocked_title), true).icon(R.drawable.kq_ic_ban);
        blockedRow.setOnClickListener(v -> startActivity(new Intent(context, AirBlockedActivity.class)));
        AirScreenKit.addSection(sectionBottom, null, getString(R.string.air_blocked_section_note),
                                AirScreenKit.plateOf(context, blockedRow));
        // KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.2): Hidden in groups, after Blocked.
        hiddenMembersRow = new AirSettingRow(context, getString(R.string.air_hidden_title), true)
                .icon(R.drawable.kq_ic_eye);
        hiddenMembersRow.setOnClickListener(v -> startActivity(new Intent(context, AirHiddenMembersActivity.class)));
        showHiddenMembersCount();
        AirScreenKit.addSection(sectionBottom, null, getString(R.string.air_hidden_section_note),
                                AirScreenKit.plateOf(context, hiddenMembersRow));
    }

    /**
     * KHANDAQ (PRS-02): Who sees that I'm online: Everyone, My contacts or Nobody (OnlineSeenBy), of the profile.
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): a tap reads it again now; while it does not read the choice is refused
     * with the words of a profile not ready, and nothing changes.
     */
    private AirSettingRow onlineSeenByRow(final Context context)
    {
        final String[] choices = {getString(R.string.air_privacy_online_seen_everyone),
                                  getString(R.string.air_privacy_online_seen_contacts),
                                  getString(R.string.air_privacy_online_seen_nobody)};
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.air_privacy_online_seen), true)
                .icon(R.drawable.kq_ic_circle_dot);
        row.setValue(choices[OnlineAsks.setting().ordinal()]);
        row.setOnClickListener(v -> {
            if (!OnlineAsks.readsNow())
            {
                HelperGeneric.display_toast_with_context(context, getString(R.string.add_friend_failed_not_ready),
                                                         false, 0);
                return;
            }
            row.setValue(choices[OnlineAsks.setting().ordinal()]);
            AirOptionChoice.show(context, R.string.air_privacy_online_seen, choices, OnlineAsks.setting().ordinal(),
                                 which -> {
                if (!OnlineAsks.choose(OnlineSeenBy.values()[which]))
                {
                    HelperGeneric.display_toast_with_context(context, getString(R.string.add_friend_failed_not_ready),
                                                             false, 0);
                    return;
                }
                row.setValue(choices[which]);
            });
        });
        return row;
    }

    /** How many members are hidden here, or None. */
    private void showHiddenMembersCount()
    {
        if (hiddenMembersRow != null)
        {
            final int count = GroupHiddenMembers.snapshot().size();
            hiddenMembersRow.setValue(count == 0 ? getString(R.string.air_blocked_none)
                                                 : AirUi.countText(requireContext(), count));
        }
    }

    private void addTransferRows(final Context context)
    {
        // KHANDAQ (redesign v2, C11, no mockup; as iOS): Export and Import with the upload and download glyphs, as
        // the export and import of an appearance have them.
        transferPlate = AirScreenKit.plateOf(context,
                                             navigationRow(context, R.string.settings_export_profile,
                                                           this::startProfileExport).icon(R.drawable.kq_ic_upload),
                                             navigationRow(context, R.string.settings_import_profile,
                                                           this::startProfileImport).icon(R.drawable.kq_ic_download));
        AirScreenKit.addSection(sectionTop, null, getString(R.string.settings_import_subtitle), transferPlate);
    }

    /**
     * KHANDAQ (redesign v2, C11 Network; DIFFS.md W1, main's decisions 17.12.2026): the kit's block on top, the network
     * glyph on its disc over the state of our node ("Online" as the card of Settings says it), then Connection with
     * the kit's glyph and the link as its value; the switches, the proxies and the log stand under them
     * (SettingsActivity), Restore at the bottom.
     */
    private void addNetworkRows(final Context context)
    {
        shownConnectionState = null;
        networkState = AirScreenKit.pageTitle(context, networkHeading(context, AirNetworkActivity.stateNow()));
        AirScreenKit.addSection(sectionTop, null, null, AirScreenKit.heroDisc(context, R.drawable.kq_ic_network),
                                networkState);
        connectionRow = navigationRow(context, R.string.air_settings_connection, () -> {
            final Activity activity = getActivity();
            if (activity != null)
            {
                AirNetworkActivity.open(activity);
            }
        }).icon(R.drawable.kq_ic_network);
        AirScreenKit.addSection(sectionTop, null, null, AirScreenKit.plateOf(context, connectionRow));
        // KHANDAQ (task 19C, NET-06): Restore default network settings, under the switches, as on iOS and the desktop.
        final AirSettingRow restore = new AirSettingRow(context, getString(R.string.air_settings_restore_network), false)
                .danger();
        restore.setOnClickListener(v -> askRestoreNetwork(context));
        AirScreenKit.addSection(sectionBottom, null, null, AirScreenKit.plateOf(context, restore));
    }

    /** Asks first: the network settings go back to a new profile's, applied at the next start. */
    private void askRestoreNetwork(final Context context)
    {
        AirQuestion.ask(context, getString(R.string.air_settings_restore_network_question),
                        getString(R.string.air_settings_restore_network_note),
                        getString(R.string.air_settings_restore_network_verb), true, () -> {
                            if (!isAdded())
                            {
                                return;
                            }
                            NetworkDefaults.restore(PreferenceManager.getDefaultSharedPreferences(context).edit())
                                           .apply();
                            // The switches of the section are drawn again with the values they have now.
                            openSection(SettingsSection.NETWORK);
                            HelperGeneric.display_toast_with_context(
                                    context, getString(R.string.air_settings_network_restored), false, 0);
                        });
    }

    @Override
    public void onResume()
    {
        super.onResume();
        followConnection(!isHidden());
        final Context context = getContext();
        if ((soundSetRow != null) && (context != null))
        {
            soundSetRow.setValue(AirSoundSetActivity.summary(context));
        }
        if ((wallpaperRow != null) && (context != null))
        {
            wallpaperRow.setValue(AirWallpapers.value(context, ProfileAppearance.background()));
        }
        // Back from the system's dialog or the phone's settings: Allow notifications goes once they are on.
        showAllowNotifications();
        // KHANDAQ (parity GRP-09): back from Hidden in groups or a group's dossier.
        showHiddenMembersCount();
    }

    /** Allow notifications stands while Android does not show Khandaq's notifications, and goes once it does. */
    private void showAllowNotifications()
    {
        final Context context = getContext();
        if (allowNotificationsRow != null && context != null)
        {
            allowNotificationsRow.setVisibility(NotificationPermission.rowShown(NotificationPermission.enabled(context))
                                                ? View.VISIBLE : View.GONE);
        }
    }

    /** A tap on Allow notifications; when the phone opens neither, where its page is is said under the plate. */
    private void allowNotifications()
    {
        final Activity activity = getActivity();
        if (activity == null || NotificationPermission.allow(activity))
        {
            return;
        }
        AirSheet.sayUnderOrTell(notificationsPlate, activity, getString(R.string.air_settings_allow_notifications),
                                getString(R.string.air_settings_background_notification_failed), true);
    }

    @Override
    public void onPause()
    {
        // KHANDAQ (accessibility A-21): a size that waits for its pause is chosen as the screen pauses.
        if (textSettings != null)
        {
            textSettings.chooseWaiting();
        }
        followConnection(false);
        super.onPause();
    }

    /**
     * KHANDAQ (task 16, stage 2b, part 2): the app going to the background puts the theme in force back; the activity
     * is made again in it when it comes in front (KqActivity). Not while the activity is made again on purpose.
     */
    @Override
    public void onStop()
    {
        final Activity activity = getActivity();
        if (activity != null && !activity.isChangingConfigurations())
        {
            ProfileAppearance.cancelPreview();
        }
        super.onStop();
    }

    /** The tabs are shown and hidden, not resumed, as the bottom bar switches between them. */
    @Override
    public void onHiddenChanged(final boolean hidden)
    {
        super.onHiddenChanged(hidden);
        if (hidden && shownSection != null && isResumed())
        {
            // Left for another screen, Settings opens again on the list of its sections, as it does on iOS. Not
            // while the tabs are set up (hidden at first, then shown), which may reopen a section on purpose.
            closeSection();
        }
        followConnection(!hidden && isResumed());
    }

    /**
     * The Connection row follows the node while Settings is on screen, at the pace of the Network
     * screen: right after a start it says "connecting" and turns to "online" without a reopen.
     */
    private void followConnection(final boolean follow)
    {
        connectionHandler.removeCallbacks(connectionPoll);
        if (follow)
        {
            connectionPoll.run();
        }
    }

    private final android.os.Handler connectionHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    /**
     * KHANDAQ (redesign v2, C11 Network): the value of Connection under the block that says the state, as the kit's:
     * the link while online ("Direct", "Via a relay"), else the state itself ("Connecting", "No network").
     */
    static String connectionValue(final Context context, final AirModel.NetworkState state)
    {
        return state == AirModel.NetworkState.DIRECT || state == AirModel.NetworkState.RELAY
               ? context.getString(AirNetworkActivity.linkOf(state)) : AirProfileCard.stateWords(context, state);
    }

    /**
     * KHANDAQ (QA 20.12.2026): the heading of Network under the network's disc. Online, the word of the card of
     * Settings ("Online"); else the Network screen's title of the state ("Connecting", "No network"), as iOS heads
     * it. The card's line is lower case, and as the heading it read "no connection through this internet".
     */
    static String networkHeading(final Context context, final AirModel.NetworkState state)
    {
        return state == AirModel.NetworkState.DIRECT || state == AirModel.NetworkState.RELAY
               ? context.getString(R.string.air_you_presence_online)
               : context.getString(AirNetworkActivity.titleOf(state));
    }

    private final Runnable connectionPoll = new Runnable()
    {
        @Override
        public void run()
        {
            if (!isAdded())
            {
                return;
            }
            showProfileCard(true);
            if (connectionRow != null)
            {
                final AirModel.NetworkState state = AirNetworkActivity.stateNow();
                if (state != shownConnectionState)
                {
                    shownConnectionState = state;
                    final Context context = requireContext();
                    connectionRow.setValue(connectionValue(context, state));
                    if (networkState != null)
                    {
                        networkState.setText(networkHeading(context, state));
                    }
                }
            }
            connectionHandler.postDelayed(this, AirNetworkActivity.POLL_MS);
        }
    };

    /**
     * The profile card from what the list of chats holds in memory (your name cleaned and your photo, worked out off
     * the main thread by AirRepository) and the state of the node as the Network screen reads it: no database read.
     */
    private void showProfileCard(final boolean animated)
    {
        final AirProfileCard card = profileCard;
        if (card == null)
        {
            return;
        }
        final AirRepository.Data data = AirRepository.snapshot();
        final String name = data.loaded ? data.selfName : NameRules.sanitizeIncomingName(TRIFAGlobals.global_my_name);
        card.bind(name, data.loaded ? data.selfPhoto : null, AirNetworkActivity.stateNow(),
                  ProfileContentFragment.myIdNow() != null, animated);
    }

    @Override
    public void onDestroyView()
    {
        followConnection(false);
        viewGone = true;
        AirBlockList.removeListener(this);
        dropSectionRows();
        appearanceRow = null;
        profileCard = null;
        settingsContent = null;
        sectionScreen = null;
        sectionTop = null;
        sectionPrefs = null;
        sectionBottom = null;
        super.onDestroyView();
    }

    @Override
    public void onAirBlockListChanged()
    {
        AirBlockList.snapshotAsync(this);
    }

    @Override
    public void onAirBlockListSnapshot(final List<AirBlockList.Entry> entries)
    {
        if (viewGone || blockedRow == null || !isAdded())
        {
            return;
        }
        blockedRow.setValue(entries.isEmpty() ? getString(R.string.air_blocked_none)
                                              : AirUi.countText(requireContext(), entries.size()));
    }

    /** A row that opens something; nothing opens during a call, as before. */
    private AirSettingRow navigationRow(final Context context, @StringRes final int title, final Runnable action)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(title), true);
        row.setOnClickListener(v -> {
            if (Callstate.state == 0)
            {
                action.run();
            }
        });
        return row;
    }

    /**
     * The mode: as in system, light or dark, as in system unless chosen otherwise (E18). The window
     * cross-fades into the new mode without a restart. KHANDAQ (task 16, stage 2b, part 2): named Mode, as Theme names
     * the cards; it keeps a preview that is open.
     */
    private View modeSegment(final Context context)
    {
        final String current = ProfileAppearance.choice();
        int selected = 0;
        for (int i = 0; i < THEME_VALUES.length; i++)
        {
            if (THEME_VALUES[i].equals(current))
            {
                selected = i;
            }
        }
        final CharSequence[] labels = {getString(R.string.air_theme_system), getString(R.string.air_theme_light),
                                       getString(R.string.air_theme_dark)};
        // The heading over it names it; the segment says its name to TalkBack itself, as in a titled row.
        return AirScreenKit.segment(context, getString(R.string.air_settings_mode), labels, labels, selected, index -> {
            final Activity activity = getActivity();
            if (activity != null && Callstate.state == 0)
            {
                ThemeTransitionHelper.applyThemeChoice(activity, THEME_VALUES[index],
                                                       AirFocusKeep.key(KEY_MODE, index));
            }
        }, KEY_MODE);
    }

    // ---- the themes (task 16, stage 2b, part 2; design/DESIGN.md "Themes on the clients") ----

    /** Whether this screen is drawn by night. */
    private boolean screenIsNight(final Context context)
    {
        return KqPalette.isNight(context.getResources().getConfiguration());
    }

    /** The six cards on the side in force, the theme previewed (or the one in force) ringed. */
    private View themeCards(final Context context)
    {
        final String preview = ProfileAppearance.preview();
        return AirThemeCards.grid(context, preview != null ? preview : ProfileAppearance.theme(),
                                 AirThemeCards.sideOf(screenIsNight(context), ProfileAppearance.black()),
                                 this::themeTapped);
    }

    /** A card: the screen is made again in its theme (or, for the theme in force, back in it), nothing written. */
    private void themeTapped(@NonNull final String theme)
    {
        final Activity activity = getActivity();
        if (activity == null || Callstate.state != 0)
        {
            return; // the interface is not made again during a call, as a mode is not
        }
        if (ProfileAppearance.previewTheme(theme))
        {
            ThemeTransitionHelper.recreateWithCrossfade(activity, AirThemeCards.focusKey(theme));
        }
    }

    /**
     * KHANDAQ (accessibility A-22): the control of the theme in force, where the focus goes once the preview's bar went
     * with Apply or Cancel: its card, or Your colours while the person's colours are the theme.
     */
    @NonNull
    private static String themeInForceKey()
    {
        final String theme = ProfileAppearance.theme();
        return AirThemeCards.indexOf(theme) >= 0 ? AirThemeCards.focusKey(theme) : KEY_COLOURS;
    }

    /**
     * Black background in the dark theme: written at once; a screen drawn by night is made again in it, after a call
     * when one is on (KqActivity makes it again when it comes back).
     */
    private View blackRow(final Context context)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.air_settings_black), false);
        row.withSwitch(ProfileAppearance.black(), (button, checked) -> {
            final Activity activity = getActivity();
            if (ProfileAppearance.chooseBlack(checked) && activity != null && screenIsNight(activity)
                && Callstate.state == 0)
            {
                ThemeTransitionHelper.recreateWithCrossfade(activity, KEY_BLACK);
            }
        });
        AirFocusKeep.mark(row, KEY_BLACK);
        return row;
    }

    /**
     * KHANDAQ (task 16, stage 2b, part 3): Your colours, under the black switch, "On" while the person's colours are
     * the theme; it opens their screen (AirColoursActivity) on the theme in force, a preview put back first.
     */
    private View coloursRow(final Context context)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.air_colours_title), true)
                .icon(R.drawable.kq_ic_palette);
        AirFocusKeep.mark(row, KEY_COLOURS);
        if (AppearanceDocument.THEME_CUSTOM.equals(ProfileAppearance.theme()))
        {
            row.setValue(getString(R.string.air_colours_on));
        }
        row.setOnClickListener(v -> {
            final Activity activity = getActivity();
            if (activity == null)
            {
                return;
            }
            ProfileAppearance.cancelPreview();
            activity.startActivity(new Intent(activity, AirColoursActivity.class));
        });
        return row;
    }

    /**
     * KHANDAQ (task 16, stage 3, part 1): Chat wallpaper, under Your colours, its value the wallpaper of every chat
     * (design/DESIGN.md "Chat backgrounds"); it opens its screen (AirWallpaperActivity), a preview of a theme put back
     * first.
     */
    private View wallpaperRow(final Context context)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.air_wallpaper_title), true)
                .icon(R.drawable.kq_ic_image);
        AirFocusKeep.mark(row, KEY_WALLPAPER);
        row.setValue(AirWallpapers.value(context, ProfileAppearance.background()));
        row.setOnClickListener(v -> {
            final Activity activity = getActivity();
            if (activity == null)
            {
                return;
            }
            ProfileAppearance.cancelPreview();
            activity.startActivity(new Intent(activity, AirWallpaperActivity.class));
        });
        wallpaperRow = row;
        return row;
    }

    /**
     * The bar of a preview at the bottom of the screen: Cancel (plain) at the start, Apply (ink) at the end, on the
     * raised ground; the scroll keeps its height under the last row, so it covers nothing.
     */
    private void showPreviewBar(final Context context)
    {
        dropPreviewBar();
        if (screenRoot == null || ProfileAppearance.preview() == null)
        {
            return;
        }
        final Resources res = context.getResources();
        final TextView cancel = AirScreenKit.button(context, getString(R.string.cancel), false);
        // KHANDAQ (accessibility A-22): the bar goes with either; the focus comes to the theme in force.
        cancel.setOnClickListener(v -> {
            final Activity activity = getActivity();
            if (ProfileAppearance.cancelPreview() && activity != null)
            {
                ThemeTransitionHelper.recreateWithCrossfade(activity, themeInForceKey());
            }
        });
        final TextView apply = AirScreenKit.button(context, getString(R.string.air_theme_apply), true);
        apply.setOnClickListener(v -> {
            final Activity activity = getActivity();
            if (ProfileAppearance.applyPreview() && activity != null)
            {
                ThemeTransitionHelper.recreateWithCrossfade(activity, themeInForceKey());
            }
        });
        final LinearLayout bar = AirScreenKit.buttonRow(context, cancel, apply);
        bar.setBackgroundColor(AirUi.color(context, R.color.kq_raised));
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        final int top = res.getDimensionPixelSize(R.dimen.kq_space_12);
        bar.setPadding(side, top, side, top);
        bar.setClickable(true);
        screenRoot.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        previewBar = bar;
        bar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (sectionScreen != null && sectionScreen.getPaddingBottom() != b - t)
            {
                sectionScreen.setClipToPadding(false);
                sectionScreen.setPadding(0, 0, 0, b - t);
            }
        });
    }

    private void dropPreviewBar()
    {
        if (previewBar != null && screenRoot != null)
        {
            screenRoot.removeView(previewBar);
        }
        previewBar = null;
        if (sectionScreen != null)
        {
            sectionScreen.setPadding(0, 0, 0, 0);
        }
    }

    /** KHANDAQ (task 16, stage 5): Export appearance, which opens its sheet. */
    private View exportAppearanceRow(final Context context)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.air_appearance_export), true)
                .icon(R.drawable.kq_ic_upload);
        row.setOnClickListener(v -> AirAppearanceExchange.showExport(context, appearanceHost, row));
        exportAppearanceRow = row;
        return row;
    }

    /** KHANDAQ (task 16, stage 5): Import appearance, which opens its sheet. */
    private View importAppearanceRow(final Context context)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.air_appearance_import), true)
                .icon(R.drawable.kq_ic_download);
        row.setOnClickListener(v -> AirAppearanceExchange.showImport(context, appearanceHost));
        importAppearanceRow = row;
        return row;
    }

    /** Restore default appearance, in the danger style, as Restore default network settings. */
    private View restoreRow(final Context context)
    {
        final AirSettingRow restore = new AirSettingRow(context, getString(R.string.air_settings_restore_appearance),
                                                        false).danger();
        AirFocusKeep.mark(restore, KEY_RESTORE);
        restore.setOnClickListener(v -> askRestoreAppearance(context));
        return restore;
    }

    /**
     * Asks first; Restore writes what a new profile starts with (the keys a newer version wrote stay) and makes the
     * app again under the cross-fade, back on Appearance.
     */
    private void askRestoreAppearance(final Context context)
    {
        AirQuestion.ask(context, getString(R.string.air_settings_restore_appearance_question),
                        getString(R.string.air_settings_restore_appearance_note),
                        getString(R.string.air_settings_restore_appearance_verb), true, () -> {
                            final Activity activity = getActivity();
                            if (!isAdded() || activity == null || Callstate.state != 0)
                            {
                                return;
                            }
                            // KHANDAQ (accessibility A-21): a size that waits for its pause goes with the rest.
                            if (textSettings != null)
                            {
                                textSettings.dropWaiting();
                            }
                            ThemeTransitionHelper.remakeInChoice(activity, ProfileAppearance.restoreDefaults(),
                                                                 KEY_RESTORE);
                        });
    }

    /**
     * KHANDAQ (task 16, stage 4): the chat list, Regular or Compact (design/DESIGN.md "Chat list"); the list shows
     * it when it comes back.
     */
    static View chatListRow(final Context context)
    {
        final CharSequence[] labels = {context.getString(R.string.air_chat_list_regular),
                                       context.getString(R.string.air_chat_list_compact)};
        return segmentRow(context, context.getString(R.string.air_settings_chat_list), labels, chatListIndex(),
                          SettingsTabFragment::pickChatList);
    }

    /**
     * KHANDAQ (task 16, stage 4): the face of Latin and Cyrillic in message text, Plex or the system's
     * (design/DESIGN.md "Font settings"); TalkBack names each in full.
     */
    static View latinFaceRow(final Context context)
    {
        final CharSequence[] labels = {context.getString(R.string.air_font_plex),
                                       context.getString(R.string.air_font_system)};
        final CharSequence[] spoken = {context.getString(R.string.air_font_plex_spoken),
                                       context.getString(R.string.air_font_system_spoken)};
        return segmentRow(context, context.getString(R.string.air_font_latin), labels, spoken, latinIndex(),
                          SettingsTabFragment::pickLatin);
    }

    /** The face of Arabic in message text: Plex, Naskh (the app's Noto Naskh Arabic) or the system's. */
    static View arabicFaceRow(final Context context)
    {
        final CharSequence[] labels = {context.getString(R.string.air_font_plex),
                                       context.getString(R.string.air_font_naskh),
                                       context.getString(R.string.air_font_system)};
        final CharSequence[] spoken = {context.getString(R.string.air_font_plex_spoken),
                                       context.getString(R.string.air_font_naskh_spoken),
                                       context.getString(R.string.air_font_system_spoken)};
        return segmentRow(context, context.getString(R.string.air_font_arabic), labels, spoken, arabicIndex(),
                          SettingsTabFragment::pickArabic);
    }

    /** The segment of the open profile's face for Latin: 0 Plex, 1 System. */
    static int latinIndex()
    {
        return indexOf(LATIN_FACES, ProfileAppearance.latin());
    }

    /** The segment of the open profile's face for Arabic: 0 Plex, 1 Naskh, 2 System. */
    static int arabicIndex()
    {
        return indexOf(ARABIC_FACES, ProfileAppearance.arabic());
    }

    static void pickLatin(final int index)
    {
        ProfileAppearance.chooseFaces(LATIN_FACES[index], ProfileAppearance.arabic());
    }

    static void pickArabic(final int index)
    {
        ProfileAppearance.chooseFaces(ProfileAppearance.latin(), ARABIC_FACES[index]);
    }

    private static int indexOf(final String[] values, final String value)
    {
        for (int i = 0; i < values.length; i++)
        {
            if (values[i].equals(value))
            {
                return i;
            }
        }
        return 0;
    }

    /** The segment of the open profile's chat list: 0 Regular, 1 Compact. */
    static int chatListIndex()
    {
        return CHAT_LIST_VALUES[1].equals(ProfileAppearance.density()) ? 1 : 0;
    }

    static void pickChatList(final int index)
    {
        ProfileAppearance.chooseDensity(CHAT_LIST_VALUES[index]);
    }

    /**
     * A choice of Appearance: its title over a segment. TalkBack says "Theme: Light", not a bare "Light"; the
     * segment is radio rows when it does not fit.
     */
    static View segmentRow(final Context context, final CharSequence name, final CharSequence[] labels,
                           final int selected, final AirScreenKit.SegmentListener listener)
    {
        return segmentRow(context, name, labels, labels, selected, listener);
    }

    /** A choice of Appearance whose answers TalkBack says in other words than it shows. */
    static View segmentRow(final Context context, final CharSequence name, final CharSequence[] labels,
                           final CharSequence[] spoken, final int selected,
                           final AirScreenKit.SegmentListener listener)
    {
        final LinearLayout segment = AirScreenKit.segment(context, name, labels, spoken, selected, index -> {
            if (Callstate.state == 0)
            {
                listener.onSegmentPicked(index);
            }
        });
        return titledRow(context, name, segment);
    }

    /**
     * A row of Appearance: its title over a control that says its name to TalkBack itself (a segment, a slider), so
     * the title is not read twice.
     */
    static LinearLayout titledRow(final Context context, final CharSequence name, final View control)
    {
        final Resources res = context.getResources();
        final LinearLayout row = controlRow(context, null);
        final TextView title = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        title.setText(name);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(title, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_4);
        row.addView(control, params);
        return row;
    }

    /**
     * A row of Appearance that holds only its control, for a control the heading of its section already names (the
     * presets of a size, the line spacing); the control says its name to TalkBack itself.
     */
    static LinearLayout controlRow(final Context context, @Nullable final View control)
    {
        final Resources res = context.getResources();
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        row.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_12), side,
                               res.getDimensionPixelSize(R.dimen.kq_space_4));
        if (control != null)
        {
            row.addView(control, AirScreenKit.matchWidth());
        }
        return row;
    }

    // KHANDAQ (#248): the language picker is the first place anyone looks, on the list of Settings since task 19C.
    // It used to live on the maintenance screen behind several taps, listing 16 half-translated languages.
    /**
     * KHANDAQ (task 19C, SET-07; task 25): Match system, then each language offered in its own words (the generated
     * AppLanguageList, in the order of AppLocaleHelper.CHOICE_CODES).
     */
    private String[] languageChoices()
    {
        return AppLocaleHelper.choiceNames(getString(R.string.air_settings_language_system));
    }

    private static int currentLanguageChoice()
    {
        return AppLocaleHelper.choiceIndex(AppLocaleHelper.followsSystem(), AppLocaleHelper.currentLangCode());
    }

    private AirSettingRow languageRow(final Context context)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.settings_language), true)
                .icon(R.drawable.kq_ic_languages);
        final String[] choices = languageChoices();
        row.setValue(choices[currentLanguageChoice()]);

        // KHANDAQ (redesign v2, C11): the kit's page of its own with the languages as check rows (AirLanguageActivity),
        // in place of the dialog; nothing opens during a call, as the dialog did not.
        row.setOnClickListener(v ->
        {
            if (Callstate.state != 0)
            {
                return; // never restart the UI mid-call
            }
            startActivity(new Intent(context, AirLanguageActivity.class));
        });
        return row;
    }

    // KHANDAQ (Figma "Attachment download"): picker Never / Wi-Fi only / Always, bound to the global
    // attachment_download_mode pref (also applied live to MainActivity.PREF__attachment_download_mode).
    /** The words of the vibration settings, in the order of KhandaqVibration.ALL. */
    @StringRes
    static int vibrationWord(final String setting)
    {
        switch (KhandaqVibration.of(setting))
        {
            case KhandaqVibration.SILENT:
                return R.string.air_vibration_silent;
            case KhandaqVibration.NEVER:
                return R.string.air_vibration_never;
            default:
                return R.string.air_vibration_always;
        }
    }

    /** KHANDAQ (task 18, A6): the words of a level of {@link NotifyLevel}. */
    private static int notificationLevelWord(final int level)
    {
        switch (NotifyLevel.of(level))
        {
            case NotifyLevel.OFF:
                return R.string.air_notify_level_off;
            case NotifyLevel.NO_TEXT:
                return R.string.air_notify_level_no_text;
            case NotifyLevel.NO_SENDER:
                return R.string.air_notify_level_no_sender;
            default:
                return R.string.air_notify_level_normal;
        }
    }

    /**
     * KHANDAQ (task 18, A6; docs/DESIGN-spaces.md 9.2): Notification content: Off, No text, No sender name or Normal,
     * kept at once and counted for the next notification (NotificationPreference.setLevel).
     */
    /**
     * KHANDAQ (redesign v2, C11): Notification content as the kit's check rows, the four levels in the contract's order
     * (Off, No text, No sender name, Normal), the one in force strong in the action colour with its check. A tap writes
     * the level as the list of the dialog before it did (NotificationPreference.setLevel) and the switch of Groups
     * follows it.
     */
    private View notificationLevelChoices(final Context context, final SharedPreferences prefs)
    {
        final int[] levels = {NotifyLevel.OFF, NotifyLevel.NO_TEXT, NotifyLevel.NO_SENDER, NotifyLevel.NORMAL};
        final AirSettingRow[] rows = new AirSettingRow[levels.length];
        for (int i = 0; i < levels.length; i++)
        {
            rows[i] = new AirSettingRow(context, getString(notificationLevelWord(levels[i])), false).asChoice();
            rows[i].setChosen(levels[i] == MainActivity.PREF__notification_level);
            final int level = levels[i];
            rows[i].setOnClickListener(v -> {
                NotificationPreference.setLevel(prefs, level);
                for (int j = 0; j < levels.length; j++)
                {
                    rows[j].setChosen(levels[j] == level);
                }
                showMentionsOnlyEnabled();
            });
        }
        return AirScreenKit.plateOf(context, rows);
    }

    /**
     * KHANDAQ (sounds v2, 30.11): Vibration (docs/SOUNDS.md, rule 12): Always, Only in silent mode or Never. The
     * message and request channels follow at once (rule 13): a vibration change keeps their sound.
     */
    private AirSettingRow vibrationRow(final Context context, final SharedPreferences prefs)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.air_vibration), true);
        row.setValue(getString(vibrationWord(KhandaqVibration.setting)));
        row.setOnClickListener(v -> {
            final CharSequence[] items = new CharSequence[KhandaqVibration.ALL.size()];
            for (int i = 0; i < items.length; i++)
            {
                items[i] = getString(vibrationWord(KhandaqVibration.ALL.get(i)));
            }
            final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(requireContext())
                    .setTitle(R.string.air_vibration)
                    .setSingleChoiceItems(items, KhandaqVibration.ALL.indexOf(KhandaqVibration.setting), (d, which) -> {
                        d.dismiss();
                        final String chosen = KhandaqVibration.ALL.get(which);
                        if (chosen.equals(KhandaqVibration.setting))
                        {
                            return;
                        }
                        final java.util.EnumSet<SoundPolicy.Variant> before =
                                KhandaqVibration.variants(KhandaqVibration.setting);
                        KhandaqVibration.choose(prefs, chosen);
                        row.setValue(getString(vibrationWord(chosen)));
                        final android.app.NotificationManager nm = (android.app.NotificationManager)
                                context.getSystemService(Context.NOTIFICATION_SERVICE);
                        if (nm != null)
                        {
                            SoundChannels.vibrationChanged(context, nm, SoundSet.chosen,
                                                           KhandaqVibration.variants(chosen), before);
                        }
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .create();
            AirUi.showDialog(requireContext(), dialog, false);
        });
        return row;
    }

    /**
     * Download attachments (parity X-2; docs/LARGE-FILES.md section 2). KHANDAQ (redesign v2, C11): inline, the kit's
     * check rows Never, Wi-Fi only and Always over the same stored values (0, 1, 2, Always by default); a tap writes
     * what the list of the dialog wrote, and does nothing during a call, as the dialog did not open then.
     */
    private View attachmentDownloadChoices(final Context context, final SharedPreferences prefs)
    {
        final int[] modeLabels = {R.string.settings_dl_never, R.string.settings_dl_wifi, R.string.settings_dl_always};
        final int current = clampDownloadMode(prefs.getInt("attachment_download_mode", 2));
        final AirSettingRow[] rows = new AirSettingRow[modeLabels.length];
        for (int i = 0; i < modeLabels.length; i++)
        {
            rows[i] = new AirSettingRow(context, getString(modeLabels[i]), false).asChoice();
            rows[i].setChosen(i == current);
            final int which = i;
            rows[i].setOnClickListener(v -> {
                if (Callstate.state != 0)
                {
                    return;
                }
                prefs.edit().putInt("attachment_download_mode", which).apply();
                MainActivity.PREF__attachment_download_mode = which;
                for (int j = 0; j < rows.length; j++)
                {
                    rows[j].setChosen(j == which);
                }
            });
        }
        return AirScreenKit.plateOf(context, rows);
    }

    /**
     * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1, MSG-32): Text formatting, a segment of Off, Keep the marks and
     * Hide the marks, Keep the marks by default. A new choice is drawn on every message when a conversation comes back
     * (ChatWordsLook.generation).
     */
    private View textFormattingRow(final Context context, final SharedPreferences prefs)
    {
        final CharSequence[] labels = {getString(R.string.air_text_formatting_off),
                                       getString(R.string.air_text_formatting_keep),
                                       getString(R.string.air_text_formatting_hide)};
        return segmentRow(context, getString(R.string.air_text_formatting), labels, ChatWordsLook.textFormatting(),
                          index -> ChatWordsLook.setTextFormatting(prefs, index));
    }

    /** KHANDAQ (X-6, section 7): Colored names in groups, a switch, on by default. */
    private AirSettingRow coloredNamesRow(final Context context, final SharedPreferences prefs)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.air_colored_names_in_groups), false);
        row.withSwitch(ChatWordsLook.coloredNamesInGroups(),
                       (buttonView, isChecked) -> ChatWordsLook.setColoredNamesInGroups(prefs, isChecked));
        return row;
    }

    /** KHANDAQ (task 43, SET-16): off by default; a circle reads it as it starts recording (CircleRecorder). */
    private AirSettingRow mirrorVideoMessagesRow(final Context context, final SharedPreferences prefs)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.circle_mirror_setting), false);
        row.withSwitch(CircleMirror.isOn(prefs), (buttonView, isChecked) -> CircleMirror.set(prefs, isChecked));
        return row;
    }

    /**
     * KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 4): the reaction a double tap on a message puts, or Off, at the
     * row's end; a tap opens the bar of the menu over the row, the full list behind its last button and Off under it
     * (AirQuickReaction.choose). Kept for the space that is open (QuickReaction.PREF).
     */
    private AirSettingRow quickReactionRow(final Context context, final SharedPreferences prefs)
    {
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.quick_reaction_setting), true);
        row.setValue(AirQuickReaction.shown(context, QuickReaction.now(prefs)));
        row.setOnClickListener(v -> AirQuickReaction.choose(row, QuickReaction.now(prefs), picked -> {
            QuickReaction.keep(prefs, picked);
            row.setValue(AirQuickReaction.shown(context, QuickReaction.now(prefs)));
        }));
        quickReactionSettingRow = row;
        return row;
    }

    private int clampDownloadMode(final int m)
    {
        return (m < 0 || m > 2) ? 2 : m;
    }

    /**
     * KHANDAQ (user request 17.08): the "hide emoji of living beings" switch.
     *
     * Separate from bindPrefSwitch because the flag alone changes nothing: EmojiManager is a
     * singleton that holds the category array handed to install(), so the picker would keep offering
     * the old set until the process restarted. Reinstalling the provider rebuilds it from the current
     * flag. Any picker already on screen keeps its old grid; it is rebuilt next time it opens, which
     * is why the row carries no "restart the app" wording: it does not need one.
     */
    private AirSettingRow livingBeingEmojiRow(final Context context, final SharedPreferences prefs)
    {
        // Its line stands under the card of its group (openSection, CHATS).
        final AirSettingRow row = new AirSettingRow(context, getString(R.string.settings_hide_living_emoji), false);
        row.withSwitch(prefs.getBoolean("hide_living_being_emoji", false), (buttonView, isChecked) ->
        {
            prefs.edit().putBoolean("hide_living_being_emoji", isChecked).apply();
            MainActivity.PREF__hide_living_being_emoji = isChecked;
            // KHANDAQ (task 27): what draws reads it there (docs/DESIGN-emoji.md).
            KhandaqEmojiShown.setHidesLivingBeings(MainActivity.PREF__hide_living_being_emoji);
            try
            {
                com.vanniktech.emoji.EmojiManager.install(new KhandaqGoogleEmojiProvider());
            }
            catch (Exception e)
            {
                Log.w(TAG, "hide_living_being_emoji:reinstall:EE:" + e.getMessage());
            }
            // KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 4.2): a double tap puts a thumbs up in place of an emoji
            // the setting hides now, and the row of Double-tap reaction says so at once.
            if (quickReactionSettingRow != null)
            {
                quickReactionSettingRow.setValue(AirQuickReaction.shown(context, QuickReaction.now(prefs)));
            }
        });
        return row;
    }

    // KHANDAQ (#2): export runs from Settings directly, with no maintenance screen in
    // between. (R-06 put a format choice in front of the picker; the picker is still launched here.)
    /**
     * KHANDAQ (re-audit 2026-08-21, R-06): the choice, with the encrypted container as the default
     * action. The raw .tox file is still reachable - other Tox clients read nothing else - but it is
     * now the labelled alternative and it costs a warning plus the device credential.
     */
    private void startProfileExport()
    {
        final AppCompatActivity activity = (AppCompatActivity) getActivity();
        if (activity == null || Callstate.state != 0 || exportProfileLauncher == null
            || backupCreateLauncher == null || exportGate == null)
        {
            return;
        }

        // E21: a new try takes the words of the last one away, and the choice comes from below: the
        // encrypted backup is the verb, the plain file the other way on under it.
        AirUi.endUnder(transferPlate);
        final AirSheet sheet = AirSheet.create(activity, getString(R.string.settings_export_choose_title),
                                               getString(R.string.settings_export_choose_message));
        if (sheet == null)
        {
            return;
        }
        sheet.verbThen(getString(R.string.air_transfer_backup_verb), false, () -> startEncryptedBackup(activity));
        sheet.otherVerb(getString(R.string.air_transfer_plain_verb),
                        () -> ToxProfileImportHelper.promptExportSavedata(exportGate,
                                () -> exportProfileLauncher.launch(ToxProfileImportHelper.EXPORT_SUGGESTED_FILENAME)));
        sheet.cancel(null);
        sheet.show();
    }

    /** KHANDAQ (re-audit 2026-08-21, R-06): passphrase, then destination, then the .kbk container. */
    private void startEncryptedBackup(final AppCompatActivity activity)
    {
        PasswordBackupHelper.promptForBackupPassphrase(activity, passphrase ->
        {
            pendingBackupPassphrase = passphrase;
            backupCreateLauncher.launch(PasswordBackupHelper.SUGGESTED_FILENAME);
        });
    }

    // KHANDAQ (#2): import runs the replace-confirm dialog then the SAF OpenDocument picker directly.
    private void startProfileImport()
    {
        final AppCompatActivity activity = (AppCompatActivity) getActivity();
        if (activity == null || Callstate.state != 0 || importProfileLauncher == null)
        {
            return;
        }
        AirUi.endUnder(transferPlate);
        ToxProfileImportHelper.showReplaceImportConfirmation(activity,
                () -> importProfileLauncher.launch(ToxProfileImportHelper.TOX_IMPORT_MIME_TYPES));
    }

    /** The phone's settings of the background channel; when the phone opens none, that is said under the plate. */
    private void openBackgroundNotificationSettings()
    {
        final Activity activity = getActivity();
        if (activity == null)
        {
            return;
        }
        if (HelperToxNotification.openChannelSettings(activity))
        {
            AirUi.endUnder(notificationsPlate);
            return;
        }
        AirSheet.sayUnderOrTell(notificationsPlate, activity, getString(R.string.air_settings_background_notification),
                                getString(R.string.air_settings_background_notification_failed), true);
    }

    /**
     * Help: the questions of the site, then the support rows that stood in About until task 19C (G-20), each named by
     * what it does, as on every client. Report a problem is a mail to support with the versions, which Send feedback
     * was without them; the address stands under it. The report and the logs hand over to another app and carry the
     * chevron, copying stays here and has none.
     */
    /**
     * KHANDAQ (redesign v2, C11 Help; DIFFS.md W1): the kit's two cards of glyph rows, questions and a report, then
     * what support reads; each row by its title alone, as the kit's (the address is in the mail, and in what is copied
     * without a mail app). What the logs and the diagnostics hold is said in the kit's footnote under their card, a
     * line for each in the order of the rows (main, 17.12.2026).
     */
    private void addHelpRows(final Context context)
    {
        final AirSettingRow faq = navigationRow(context, R.string.settings_faq, this::openFaq)
                .icon(R.drawable.kq_ic_circle_help);
        final AirSettingRow report = new AirSettingRow(context, getString(R.string.air_settings_report_problem), true)
                .icon(R.drawable.kq_ic_message_square);
        report.setOnClickListener(v -> {
            final Activity activity = getActivity();
            if (activity != null)
            {
                SupportActions.reportProblem(activity);
            }
        });
        final AirSettingRow crash = new AirSettingRow(context, getString(R.string.Aboutpage_2), true)
                .icon(R.drawable.kq_ic_notebook_text);
        crash.setOnClickListener(v -> {
            final Activity activity = getActivity();
            if (activity != null)
            {
                SupportActions.sendCrashReport(activity, crash);
            }
        });
        final AirSettingRow diagnostics = new AirSettingRow(context, getString(R.string.about_copy_diagnostics), false)
                .icon(R.drawable.kq_ic_copy);
        diagnostics.setOnClickListener(v -> SupportActions.copyDiagnostics(v.getContext()));
        final String sent = getString(R.string.about_crash_report_subtitle) + "\n"
                            + getString(R.string.about_copy_diagnostics_subtitle);
        AirScreenKit.addSection(sectionTop, null, sent, AirScreenKit.plateOf(context, faq, report),
                                AirScreenKit.plateOf(context, crash, diagnostics));
    }

    private void openFaq()
    {
        try
        {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(KhandaqSupport.FAQ_URL)));
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * KHANDAQ (redesign v2): the page of the Settings tab. Left for another tab it opens on its list again
     * (onHiddenChanged); nothing else waits on it being shown.
     */
    @Override
    public void onTabShown()
    {
    }

    @Override
    public void onTabHidden()
    {
    }

    /** Settings tapped while it shows: from a section back to the list of sections. */
    @Override
    public void onTabReselected()
    {
        handleBackPress();
    }

    /** Back while Settings shows: from a section to the list; on the list the host goes to Chats. */
    @Override
    public boolean onTabBack()
    {
        return handleBackPress();
    }

    /** Back from a section's screen goes to the list of sections. */
    public boolean handleBackPress()
    {
        if (shownSection == null)
        {
            return false;
        }
        closeSection();
        return true;
    }
}
