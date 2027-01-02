package com.zoffcc.applications.trifa;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.snackbar.Snackbar;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * KHANDAQ (redesign, design/redesign/02-plan.md, screens 1 and 2): the phone's one main screen.
 * You and your node at the top, the command line, the filter pills, then one list of requests,
 * people, groups and saved messages split by who can be reached right now.
 */
public class AirFragment extends Fragment
        implements AirRepository.Listener, AirRequestStore.Listener, AirInviteStore.Listener, AirAdapter.Listener,
                   AirAdapter.EmptyListener, AirAdapter.CommandIdListener, AirTabPage
{
    private static final String STATE_FILTER = "air_filter";
    private static final long TICK_MS = 60_000L;
    private static final long SEARCH_DEBOUNCE_MS = 150L;
    private static final int UNDO_MS = 5000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    /** KHANDAQ (docs/NAMES.md §3.5): the editor of the profile name, opened by the band's Fix. */
    private static final int NAME_FIX_REQUEST = 8106;
    /** The check of the own names reads the database: off the main thread, one at a time. */
    private static final java.util.concurrent.ExecutorService NAME_CHECK =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                final Thread thread = new Thread(runnable, "own-name-check");
                thread.setDaemon(true);
                return thread;
            });
    @Nullable
    private View nameBand;
    @Nullable
    private OwnNameLegacy.Target nameTarget;
    /** The profile name as stored when the band last asked; the header shows it cleaned, which may not change. */
    @Nullable
    private String checkedOwnName;
    private final Runnable ownNameSaved = this::checkOwnName;
    private final Map<AirModel.Filter, Pill> pills = new EnumMap<>(AirModel.Filter.class);

    private View topRow;
    private View you;
    private AirTileView youTile;
    private EditText command;
    private ImageButton commandClear;
    /**
     * KHANDAQ (redesign stage 4, E19): set by "Add the first person" on the "Your ID is ready" page, so
     * Air comes back with the command line in focus and the keyboard up.
     */
    static volatile boolean focusCommandOnResume = false;
    private TextView cancel;
    private RecyclerView list;
    /** KHANDAQ (redesign v2, C02): the kit's still rows while the list opens (air_list_skeleton). */
    @Nullable
    private View skeleton;
    private AirAdapter adapter;
    /** ProfileAppearance.generation() the rows were bound in. */
    private int appearanceShown = ProfileAppearance.generation();
    private AirAdapter.EmptyFooter footer;
    private AirAdapter.CommandIdRow commandIdRow;
    /** The kit's scan glyph at the end of the field, while it is empty. */
    @Nullable
    private ImageButton commandScan;
    private final ActivityResultLauncher<Intent> scanner =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), this::scanned);
    /** KHANDAQ (redesign, E3): "Join the group with this key" for a group key or a group link on the line. */
    private GroupKeyRow groupKeyRow;
    /** KHANDAQ (26.11.2026): the member of one of our groups whose key there is on the command line. */
    private GroupKeyRow memberKeyRow;
    @Nullable
    private AirNewContactModel.GroupMember memberOnLine;
    /** The group key on the command line now, or null; linked when it came as a group link, never a person's key. */
    @Nullable
    private String groupKey;
    private boolean groupKeyLinked;
    /** The key being joined now (its row says so, and a second tap starts nothing), and the one whose join failed. */
    @Nullable
    private String joiningKey;
    @Nullable
    private String failedKey;
    /** "Paste ID" in the empty, focused command line while the clipboard holds text; it reads it only on a tap. */
    private TextView commandPaste;
    /** Why Paste ID put nothing on the line, under it until the line changes. */
    private TextView commandRefusal;
    @Nullable
    private ClipboardManager clipboard;
    private final ClipboardManager.OnPrimaryClipChangedListener clipChanged = this::updatePasteButton;
    /** Back from another app where an ID was copied: the clipboard may hold text now. */
    private final ViewTreeObserver.OnWindowFocusChangeListener windowFocus = hasFocus -> {
        if (hasFocus)
        {
            updatePasteButton();
        }
    };
    private DefaultItemAnimator itemAnimator;
    private Interpolator easeOut;

    private AirRepository.Data data = AirRepository.Data.EMPTY;
    private List<AirModel.MessageHit> hits = Collections.emptyList();
    private String hitsQuery = "";
    private AirModel.Filter filter = AirModel.Filter.ALL;
    private String query = "";
    private boolean searching;
    private boolean revealed;
    /** Rows are still arriving one after another; the list's own animations wait until they are in. */
    private boolean revealSettling;
    private ValueAnimator foldAnimator;
    private ProfileTabAvatarHelper.OwnPhoto boundPhoto;
    private String boundName;
    private AirModel.NetworkState boundNetwork;
    private AirModel.NetworkState boundDescriptionNetwork;
    private Snackbar undoBar;
    /** KHANDAQ (CNT-07, 12.12.2026): the chats chosen in the list, and the head over the rows that counts them. */
    private final AirChatChoice choice = new AirChatChoice();
    private View choiceBar;
    private View choiceLine;
    private TextView choiceCount;
    /** KHANDAQ (G-36): the header over the list, quiet while chats are chosen, and the controls it turned off. */
    private View headerArea;
    private final List<View> quietedHeader = new ArrayList<>();
    /** Cards declined while their toast still offers Undo: hidden, not yet removed (E12). */
    private final Set<String> declining = new HashSet<>();
    /** KHANDAQ (accessibility A-19): a card answered by Accept, until the list shows it gone; null for none. */
    @Nullable
    private Accepted accepted = null;
    /** KHANDAQ (accessibility A-61): a card declined whose toast has not come yet; null for none. */
    @Nullable
    private Declined declined = null;
    /** KHANDAQ (accessibility A-61): the row of a card Undo brought back from TalkBack's focus; null for none. */
    @Nullable
    private String undone = null;

    private final Runnable tick = new Runnable()
    {
        @Override
        public void run()
        {
            // Times and "3 min ago" age by themselves; nothing else tells the list to change.
            AirRepository.requestRefreshNow();
            handler.postDelayed(this, TICK_MS);
        }
    };

    private final Runnable search = () -> AirRepository.searchMessages(query);

    private static final class Pill
    {
        final View root;
        final TextView title;
        final AirRollingLabel count;

        Pill(final View root)
        {
            this.root = root;
            this.title = root.findViewById(R.id.air_pill_title);
            this.count = root.findViewById(R.id.air_pill_count);
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater, @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState)
    {
        final View root = inflater.inflate(R.layout.fragment_air, container, false);
        final Context context = root.getContext();
        easeOut = AnimationUtils.loadInterpolator(context, R.interpolator.kq_ease_out);
        if (savedInstanceState != null)
        {
            filter = AirModel.Filter.fromName(savedInstanceState.getString(STATE_FILTER, ""));
        }

        topRow = root.findViewById(R.id.air_top_row);
        you = root.findViewById(R.id.air_you);
        youTile = root.findViewById(R.id.air_you_tile);
        // KHANDAQ (redesign v2, C02): the kit's search field, the shared one (AirQueryField), with its X and the scan
        // glyph while it is empty. The line takes IDs and commands as before: no suggestions, the keyboard's own
        // full-screen field off, nothing it learns.
        final View box = root.findViewById(R.id.air_command_box);
        final EditText words = box.findViewById(R.id.air_query_input);
        words.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        words.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                            | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        words.setHint(R.string.air_command_placeholder);
        final AirQueryField field = AirQueryField.bind(box);
        command = field.input;
        // KHANDAQ (QA on the emulator 18.12.2026): no hint fitted to one line with an ellipsis any more: it cut the hint
        // the bind keeps whole on two lines with the largest text (AirQueryField.wholeHint, W3).
        commandClear = field.clear;
        // KHANDAQ (redesign v2, C02, W1): the kit's scan glyph opens the QR scanner (scanned).
        field.action(R.drawable.kq_ic_scan_qr_code, R.string.air_nc_scan,
                     () -> scanner.launch(new Intent(requireContext(), QrScanActivity.class)));
        commandScan = field.action;
        cancel = root.findViewById(R.id.air_cancel);
        list = root.findViewById(R.id.air_list);
        skeleton = root.findViewById(R.id.air_list_skeleton);
        // Shown from the start while nothing is read yet; render takes it away once the database answered.
        skeleton.setVisibility(data.loaded ? View.GONE : View.VISIBLE);
        choiceBar = root.findViewById(R.id.air_choice_bar);
        choiceLine = root.findViewById(R.id.air_choice_line);
        choiceCount = root.findViewById(R.id.air_choice_count);
        headerArea = root.findViewById(R.id.air_header);
        // A live region of its layout: it tells nothing under a lock (SEC-01, docs/DESIGN-spaces.md 7.1).
        SpokenOnce.quietUnderLock(choiceCount);
        final View choiceCancel = root.findViewById(R.id.air_choice_cancel);
        final View choiceDelete = root.findViewById(R.id.air_choice_delete);
        AirUi.markAsButton(choiceCancel);
        AirUi.markAsButton(choiceDelete);
        choiceCancel.setOnClickListener(v -> endChoice());
        choiceDelete.setOnClickListener(v -> askDeleteChosen());

        AirUi.markAsButton(you);
        AirUi.markAsButton(cancel);
        ViewCompat.replaceAccessibilityAction(you, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                                              getString(R.string.air_you_hint), null);
        you.setOnClickListener(v -> {
            final MainActivity activity = mainActivity();
            if (activity != null)
            {
                activity.open_profile_activity();
            }
        });
        // KHANDAQ (redesign, E4): the state of our node in words. Since the top bar of redesign v2 its line stands on
        // the profile card of Settings; here TalkBack keeps it as an action of your photo, and the band at the top
        // opens it while the node is not online.
        ViewCompat.addAccessibilityAction(you, getString(R.string.air_settings_network), (view, arguments) -> {
            AirNetworkActivity.open(requireContext());
            return true;
        });
        root.findViewById(R.id.air_create).setOnClickListener(v -> showCreateSheet());
        // KHANDAQ (task 18, A4; docs/DESIGN-spaces.md 13.1): Lock, by hand, beside your photo.
        root.findViewById(R.id.air_lock).setOnClickListener(v -> {
            final Activity activity = getActivity();
            if (activity != null)
            {
                AppLockHelper.lockNow(activity);
            }
        });

        setUpCommandLine();
        setUpPills(inflater, root.findViewById(R.id.air_pills));
        setUpList(context);
        setUpNameBand(root);
        paintBars(root, context);
        bindYou();
        return root;
    }

    /**
     * KHANDAQ (task 56, PARITY APP-15, Android level 4, design/DESIGN.md "Colours of the whole app"): on a person's
     * bars the top row is the bar of Chats: its ground from the top of the screen down to the row's bottom
     * (AirBars.TopBand, so a search folds it away with the row, and the header dimmed while chats are chosen keeps
     * it), the word, the mark and the buttons in their roles of the bar, your tile without a photo in the bar's accent
     * (level 5: the accent can be the bar's colour); the search and the filters under it stay on the screens. The head
     * of a choice is a bar too, with its hairline. Nothing without bars.
     */
    private void paintBars(final View root, final Context context)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (bars == null)
        {
            return;
        }
        root.setBackground(new AirBars.TopBand(topRow, root, bars[KqDerive.barIndex(AirBars.BAR)],
                                               AirUi.color(context, R.color.kq_surface)));
        headerArea.setBackground(null);
        AirBars.glyph(root.findViewById(R.id.air_brand_mark), context, AirBars.ACCENT);
        AirBars.text(root.findViewById(R.id.air_brand_word), context, AirBars.INK);
        AirBars.iconButton(root.findViewById(R.id.air_lock), context, AirBars.INK_2);
        AirBars.plate(you, context);
        AirBars.you(youTile, context);
        AirBars.iconButton(root.findViewById(R.id.air_create), context, AirBars.ACCENT);
        AirBars.ground(choiceBar, context, AirBars.BAR);
        AirBars.textButton(root.findViewById(R.id.air_choice_cancel), context, AirBars.INK);
        AirBars.text(choiceCount, context, AirBars.INK);
        AirBars.textButton(root.findViewById(R.id.air_choice_delete), context, AirBars.DANGER);
        AirBars.ground(choiceLine, context, AirBars.LINE);
    }

    @Override
    public void onSaveInstanceState(@NonNull final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_FILTER, filter.accessibilityName);
    }

    @Override
    public void onStart()
    {
        super.onStart();
        configureItemAnimator();
        AirRequestStore.addListener(this);
        AirInviteStore.addListener(this);
        AirRepository.start(requireContext(), this);
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, TICK_MS);
        if (clipboard != null)
        {
            clipboard.addPrimaryClipChangedListener(clipChanged);
        }
        updatePasteButton();
        checkOwnName();
    }

    @Override
    public void onResume()
    {
        super.onResume();
        showAppearanceChosen();
        bindLock();
        if (focusCommandOnResume && command != null && !isHidden())
        {
            focusCommandOnResume = false;
            // The window gets the focus back only after "Your ID is ready" has gone; the keyboard waits for it.
            AirStepKit.showKeyboard(command);
        }
    }

    /** Lock stands in the header while a PIN lock is on (task 18, A4). */
    private void bindLock()
    {
        final View root = getView();
        final Context context = getContext();
        if (root == null || context == null)
        {
            return;
        }
        final View lock = root.findViewById(R.id.air_lock);
        final boolean pinLock = AppLockHelper.isEnabled(context) && AppLockHelper.hasPin(context);
        lock.setVisibility(pinLock ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onStop()
    {
        super.onStop();
        AirRepository.stop(this);
        AirRequestStore.removeListener(this);
        AirInviteStore.removeListener(this);
        handler.removeCallbacks(tick);
        handler.removeCallbacks(search);
        if (clipboard != null)
        {
            clipboard.removePrimaryClipChangedListener(clipChanged);
        }
        // A card accepted just before the screen was left says nothing when it comes back (A-19), and a card Undo
        // brought back then takes no focus (A-61).
        accepted = null;
        undone = null;
    }

    @Override
    public void onDestroyView()
    {
        super.onDestroyView();
        OwnNameLegacy.stopListening(ownNameSaved);
        nameBand = null;
        nameTarget = null;
        checkedOwnName = null;
        if (foldAnimator != null)
        {
            foldAnimator.cancel();
            foldAnimator = null;
        }
        // A card declined whose toast has not come yet goes as one whose toast went (A-61).
        endWaiting();
        if (undoBar != null)
        {
            undoBar.dismiss();
            undoBar = null;
        }
        choice.end();
        choiceBar = null;
        choiceLine = null;
        choiceCount = null;
        quietedHeader.clear();
        headerArea = null;
        list = null;
        skeleton = null;
        adapter = null;
        footer = null;
        commandIdRow = null;
        commandScan = null;
        groupKeyRow = null;
        memberKeyRow = null;
        revealSettling = false;
        pills.clear();
        // New views start blank: the next data must bind everything again, even if it is the same.
        data = AirRepository.Data.EMPTY;
        boundName = null;
        boundPhoto = null;
        boundNetwork = null;
        boundDescriptionNetwork = null;
    }

    @Override
    public void onHiddenChanged(final boolean hidden)
    {
        super.onHiddenChanged(hidden);
        if (!hidden)
        {
            showAppearanceChosen();
            AirRepository.requestRefreshNow();
        }
        else if (command != null && command.hasFocus())
        {
            command.clearFocus();
            hideKeyboard();
        }
        if (hidden)
        {
            // KHANDAQ (CNT-07): another tab of the screen ends a choice of chats, as leaving iOS's list does.
            endChoice();
        }
    }

    /**
     * KHANDAQ (task 16): the chat list chosen in Settings while this screen was under them or beside them, a tab of
     * the same screen; its rows are bound again in the profile's density.
     */
    private void showAppearanceChosen()
    {
        final int appearance = ProfileAppearance.generation();
        if (adapter != null && appearance != appearanceShown)
        {
            appearanceShown = appearance;
            adapter.notifyDataSetChanged();
        }
    }

    /**
     * KHANDAQ (redesign v2): the page of the Chats tab. What Air does when it shows and when another tab takes its
     * place (the appearance chosen, a refresh; the end of a choice, the keyboard put away) is in onHiddenChanged.
     */
    @Override
    public void onTabShown()
    {
    }

    @Override
    public void onTabHidden()
    {
    }

    /** Chats tapped while the list shows: back to its top, at once with reduced motion. */
    @Override
    public void onTabReselected()
    {
        if (list == null)
        {
            return;
        }
        if (AirUi.reducedMotion())
        {
            list.scrollToPosition(0);
        }
        else
        {
            list.smoothScrollToPosition(0);
        }
    }

    /** Back on Air: an active search or filter goes first, the way iOS's Cancel does. */
    boolean handleBackPress()
    {
        // KHANDAQ (CNT-07): a choice of chats ends first, as its Cancel does.
        if (choice.isActive())
        {
            endChoice();
            return true;
        }
        if (searching)
        {
            cancelSearch();
            return true;
        }
        if (filter != AirModel.Filter.ALL)
        {
            applyFilter(AirModel.Filter.ALL);
            return true;
        }
        return false;
    }

    /** Whether handleBackPress has something to end: the main screen takes Back only then. */
    boolean hasBackToHandle()
    {
        return choice.isActive() || searching || filter != AirModel.Filter.ALL;
    }

    private void updateBackCallback()
    {
        final MainActivity activity = mainActivity();
        if (activity != null)
        {
            activity.updateMainBackCallback();
        }
    }

    /** New contact's "Open Requests": the Requests filter, a search ended first. */
    void showRequests()
    {
        if (searching && command != null)
        {
            cancelSearch();
        }
        applyFilter(AirModel.Filter.REQUESTS);
    }

    @Nullable
    private MainActivity mainActivity()
    {
        return getActivity() instanceof MainActivity ? (MainActivity) getActivity() : null;
    }

    // ---- header ----

    /**
     * The "you" block. Data arrives often (every message, every file tick), so only what changed is
     * touched: setting the same text again would still tell TalkBack the screen changed.
     */
    // ---- KHANDAQ (docs/NAMES.md §3.5): the band of an own name that breaks the rules ----

    private void setUpNameBand(final View root)
    {
        nameBand = root.findViewById(R.id.air_name_legacy_band);
        OwnNameLegacy.listen(ownNameSaved);
        root.findViewById(R.id.air_name_legacy_fix).setOnClickListener(v -> fixOwnName());
        root.findViewById(R.id.air_name_legacy_close).setOnClickListener(v -> {
            OwnNameLegacy.closeForSession();
            showNameBand(null);
        });
    }

    /** Asks again whether an own name breaks the rules; the band shows the answer. */
    private void checkOwnName()
    {
        if (nameBand == null || OwnNameLegacy.isClosedForSession())
        {
            showNameBand(null);
            return;
        }
        NAME_CHECK.execute(() -> {
            final OwnNameLegacy.Target found = OwnNameLegacy.findNow();
            handler.post(() -> showNameBand(found));
        });
    }

    private void showNameBand(@Nullable final OwnNameLegacy.Target target)
    {
        final View band = nameBand;
        if (band == null || !isAdded())
        {
            return;
        }
        nameTarget = OwnNameLegacy.isClosedForSession() ? null : target;
        band.setVisibility(nameTarget == null ? View.GONE : View.VISIBLE);
    }

    /**
     * Fix: the editor of the name with the name cleaned in it and the old one's error under it. Nothing is kept until
     * the person saves; the profile name then goes as the profile screen saves it.
     */
    private void fixOwnName()
    {
        final OwnNameLegacy.Target target = nameTarget;
        if (target == null || !isAdded())
        {
            return;
        }
        if (target.groupId == null)
        {
            final Intent edit = new Intent(requireContext(), ProfileFieldEditActivity.class);
            edit.putExtra(ProfileFieldEditActivity.EXTRA_IS_NAME, true);
            edit.putExtra(ProfileFieldEditActivity.EXTRA_VALUE, target.suggestion());
            edit.putExtra(ProfileFieldEditActivity.EXTRA_LEGACY_NAME, target.oldName);
            startActivityForResult(edit, NAME_FIX_REQUEST);
        }
        else
        {
            final Intent settings = new Intent(requireContext(), GroupInfoActivity.class);
            settings.putExtra(GroupInfoActivity.EXTRA_GROUP_ID, target.groupId);
            settings.putExtra(GroupInfoActivity.EXTRA_FIX_SELF_NAME, target.oldName);
            startActivity(settings);
        }
    }

    @Override
    public void onActivityResult(final int requestCode, final int resultCode, @Nullable final Intent data)
    {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != NAME_FIX_REQUEST)
        {
            return;
        }
        if (resultCode == android.app.Activity.RESULT_OK && data != null && isAdded()
            && ProfileContentFragment.set_own_profile_name(requireContext(),
                                                           data.getStringExtra(ProfileFieldEditActivity.RESULT_VALUE)))
        {
            HelperGeneric.update_savedata_file_wrapper_async();
            MainActivity.update_main_profile_bar();
        }
        checkOwnName();
    }

    private void bindYou()
    {
        if (you == null || !isAdded())
        {
            return;
        }
        final Context context = requireContext();
        final AirRepository.Data current = data;
        final String name = current.selfName.isEmpty() ? getString(R.string.air_you) : current.selfName;
        final boolean nameChanged = !name.equals(boundName);
        final boolean photoChanged = !Objects.equals(current.selfPhoto, boundPhoto);
        if (nameChanged || photoChanged)
        {
            youTile.bind(AirTileView.Kind.ME, name, 0);
            if (current.selfPhoto != null)
            {
                youTile.showPhoto(true);
                if (photoChanged)
                {
                    ProfileTabAvatarHelper.loadOwnPhotoInto(youTile.photoView(), context, current.selfPhoto);
                }
            }
            else if (boundPhoto != null)
            {
                ProfileTabAvatarHelper.loadOwnPhotoInto(youTile.photoView(), context, null);
            }
            boundName = name;
            boundPhoto = current.selfPhoto;
        }
        final String ownName = TRIFAGlobals.global_my_name;
        if (!Objects.equals(ownName, checkedOwnName))
        {
            // The profile name loaded or changed: whether it breaks the rules is asked again.
            checkedOwnName = ownName;
            checkOwnName();
        }

        final AirModel.NetworkState network = current.network;
        if (network != boundNetwork)
        {
            // KHANDAQ (redesign v2, the kit's top bar): the dot on your photo while your node is online. Task 56 (level
            // 4): on a person's bars its ring the bar and the dot the bar's online.
            final int[] bars = KqPalette.barsOf(context);
            if (bars == null)
            {
                youTile.setPresence(network.isOnline(), AirUi.color(context, R.color.kq_surface), boundNetwork != null);
            }
            else
            {
                youTile.setPresence(network.isOnline(), bars[KqDerive.barIndex(AirBars.BAR)],
                                    bars[KqDerive.barIndex(AirBars.LIVE)], boundNetwork != null);
            }
            boundNetwork = network;
        }
        if (nameChanged || network != boundDescriptionNetwork)
        {
            final String comma = SpokenJoin.of(context).parts;
            you.setContentDescription(getString(R.string.air_you) + comma + name + comma
                                      + AirUi.networkText(context, network));
            boundDescriptionNetwork = network;
        }
    }

    // ---- command line ----

    private void setUpCommandLine()
    {
        // KHANDAQ (W3, main 17.12.2026): the hint whole on two lines with the largest text, never cut in a word
        // (AirQueryField.bind keeps it so).
        command.addTextChangedListener(new TextWatcher()
        {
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
                onCommandChanged(text.toString());
            }
        });
        command.setOnEditorActionListener((view, actionId, event) -> {
            final boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                                  && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter)
            {
                // "Find" closes the keyboard and keeps the results.
                command.clearFocus();
                hideKeyboard();
                return true;
            }
            return false;
        });
        command.setOnFocusChangeListener((view, hasFocus) -> {
            updateSearching(true);
            updatePasteButton();
            if (!hasFocus)
            {
                hideCommandRefusal();
            }
        });
        // The X empties the line and keeps the focus there; the scan glyph is set with the field (findViews).
        cancel.setOnClickListener(v -> cancelSearch());
        setUpPaste();
    }

    /**
     * KHANDAQ (redesign, E3): "Paste ID" in the command line, as Paste under the field of New contact.
     * Android tells whether the clipboard holds text without handing the text over, so the button stands
     * only then, and the text is read on the tap, never before it. When it holds no ID, the line says so
     * under itself.
     */
    private void setUpPaste()
    {
        final Context context = command.getContext();
        final Resources res = context.getResources();
        final ViewGroup box = (ViewGroup) commandClear.getParent();
        commandPaste = AirScreenKit.text(context, R.style.TextAppearance_KQ_Label, R.color.kq_ink);
        commandPaste.setText(R.string.air_cmd_paste_id);
        commandPaste.setBackgroundResource(R.drawable.air_bg_icon_button);
        commandPaste.setGravity(Gravity.CENTER);
        commandPaste.setSingleLine(true);
        commandPaste.setMinHeight(res.getDimensionPixelSize(R.dimen.kq_size_target_android));
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_8);
        commandPaste.setPaddingRelative(side, 0, side, 0);
        commandPaste.setClickable(true);
        commandPaste.setFocusable(true);
        commandPaste.setVisibility(View.GONE);
        AirUi.markAsButton(commandPaste);
        commandPaste.setOnClickListener(v -> pasteId());
        box.addView(commandPaste, box.indexOfChild(commandClear),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                  ViewGroup.LayoutParams.WRAP_CONTENT));

        // The refusal stands under the line it is about, above the pills.
        final View row = (View) box.getParent();
        final ViewGroup header = (ViewGroup) row.getParent();
        commandRefusal = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_danger);
        final int gutter = res.getDimensionPixelSize(R.dimen.kq_space_16);
        commandRefusal.setPaddingRelative(gutter, res.getDimensionPixelSize(R.dimen.kq_space_4), gutter, 0);
        commandRefusal.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        SpokenOnce.quietUnderLock(commandRefusal);
        commandRefusal.setVisibility(View.GONE);
        header.addView(commandRefusal, header.indexOfChild(row) + 1, AirScreenKit.matchWidth());

        clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        // The window's observer, not the view's: it is the one that outlives this view, so it is left again.
        command.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener()
        {
            @Override
            public void onViewAttachedToWindow(final View view)
            {
                view.getViewTreeObserver().addOnWindowFocusChangeListener(windowFocus);
            }

            @Override
            public void onViewDetachedFromWindow(final View view)
            {
                view.getViewTreeObserver().removeOnWindowFocusChangeListener(windowFocus);
            }
        });
    }

    /** Paste ID stands in the empty, focused line while the clipboard holds text. */
    private void updatePasteButton()
    {
        if (commandPaste == null || command == null)
        {
            return;
        }
        final boolean show = command.hasFocus() && command.length() == 0 && clipboardHasText();
        commandPaste.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /** Whether the clipboard holds text, from its description alone: the text itself is not read here. */
    private boolean clipboardHasText()
    {
        if (clipboard == null)
        {
            return false;
        }
        try
        {
            if (!clipboard.hasPrimaryClip())
            {
                return false;
            }
            final ClipDescription description = clipboard.getPrimaryClipDescription();
            return description != null && description.hasMimeType("text/*");
        }
        catch (RuntimeException e)
        {
            // Without the input focus the clipboard is not ours to look at: nothing to paste then.
            return false;
        }
    }

    /** The tap on Paste ID: the clipboard is read now, and an ID, a group key or a group link goes on the line. */
    private void pasteId()
    {
        final Context context = getContext();
        if (context == null || command == null)
        {
            return;
        }
        CharSequence text = null;
        try
        {
            if (clipboard != null && clipboard.hasPrimaryClip())
            {
                final ClipData clip = clipboard.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0)
                {
                    text = clip.getItemAt(0).coerceToText(context);
                }
            }
        }
        catch (RuntimeException e)
        {
            text = null;
        }
        final String line = AirNewContactModel.pastedCommand(text, ShareActivity::parseKhandaqGroupId);
        if (line == null)
        {
            showCommandRefusal(R.string.air_cmd_paste_none);
            return;
        }
        command.setText(line);
        command.setSelection(command.length());
    }

    /**
     * KHANDAQ (redesign v2, C02, W1): what the scanner read from the glyph of the field, the codes of a picture read as
     * docs/LINKS.md section 7 says (QrCodes, parity CNT-03). A link of ours, or a look's, opens what it tells of, as
     * from Settings' scanner (LinkRouter), whose screen says why one does not open; a bare ID or key goes on the line,
     * as "Paste ID" puts it there; anything else is said under the line, and an ID in other words is not taken out of
     * them. Without the camera the line says why.
     */
    private void scanned(final ActivityResult result)
    {
        final Activity activity = getActivity();
        if (activity == null || command == null)
        {
            return;
        }
        if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null)
        {
            final QrCodes.Outcome outcome = QrCodes.read(QrScanActivity.codesOf(result.getData()));
            if (outcome.text != null)
            {
                LinkRouter.open(activity, outcome.text);
            }
            else if (outcome.value != null)
            {
                command.setText(outcome.value);
                command.setSelection(command.length());
            }
            else
            {
                showCommandRefusal(R.string.link_error_not_khandaq);
            }
            return;
        }
        final String error = result.getData() == null ? null
                                                      : result.getData().getStringExtra(QrScanActivity.EXTRA_ERROR);
        if (QrScanActivity.ERROR_PERMISSION.equals(error))
        {
            showCommandRefusal(R.string.air_nc_scan_needs_camera);
        }
        else if (QrScanActivity.ERROR_CAMERA.equals(error))
        {
            showCommandRefusal(R.string.air_nc_scan_camera_failed);
        }
    }

    private void showCommandRefusal(final int words)
    {
        if (commandRefusal == null)
        {
            return;
        }
        commandRefusal.setText(words);
        commandRefusal.setVisibility(View.VISIBLE);
    }

    private void hideCommandRefusal()
    {
        if (commandRefusal != null && commandRefusal.getVisibility() != View.GONE)
        {
            commandRefusal.setVisibility(View.GONE);
        }
    }

    private void onCommandChanged(final String raw)
    {
        // The X and the scan glyph follow the words in the field itself (AirQueryField.action).
        hideCommandRefusal();
        updatePasteButton();
        // KHANDAQ (redesign, E3): a group link ("khandaq:group:" and the key, the QR of a group dossier) is a
        // group and nothing else: the line offers to join it, not a contact with that ID, and searches nothing.
        final String linkedKey = ShareActivity.parseKhandaqGroupId(raw.trim());
        if (linkedKey != null)
        {
            showMemberRow(null);
            showCommandIdRow(null);
            showGroupKeyRow(linkedKey, true);
            setQuery("");
            return;
        }
        final AirModel.Command parsed = AirModel.Command.parse(raw);
        if (parsed.type == AirModel.Command.Type.CONTACT_ADDRESS)
        {
            showMemberRow(null);
            showGroupKeyRow(null, false);
            // A whole ID: it is a new contact, not a search. Leave the line clean behind us.
            final String address = parsed.value;
            handler.post(() -> {
                if (command == null)
                {
                    return;
                }
                command.setText("");
                command.clearFocus();
                hideKeyboard();
                final MainActivity activity = mainActivity();
                if (activity != null)
                {
                    activity.open_add_friend(address);
                }
            });
            return;
        }
        final String hex = parsed.type == AirModel.Command.Type.PARTIAL_ADDRESS ? parsed.value : null;
        // KHANDAQ (26.11.2026): the key of a member in one of our groups is that member, never 12 characters short
        // of an ID: the line offers the request through the group instead, and no join by that key.
        final AirNewContactModel.GroupMember member =
                hex != null && hex.length() == AirNewContactModel.KEY_LENGTH ? GroupContactExchange.findMember(hex) : null;
        showMemberRow(member);
        showCommandIdRow(member == null ? hex : null);
        // 64 characters are the length of a group key too: the line offers that group as well.
        showGroupKeyRow(member == null && hex != null && hex.length() == AirNewContactModel.KEY_LENGTH ? hex : null,
                        false);
        setQuery(parsed.type == AirModel.Command.Type.QUERY || parsed.type == AirModel.Command.Type.PARTIAL_ADDRESS
                 ? parsed.value : "");
    }

    /** The row "New contact with this ID" for the start of an ID, with what is missing or wrong so far. */
    private void showCommandIdRow(@Nullable final String hex)
    {
        if (commandIdRow == null)
        {
            return;
        }
        if (hex == null)
        {
            commandIdRow.show(null, null);
            return;
        }
        final String own = TRIFAGlobals.global_my_toxid == null ? "" : TRIFAGlobals.global_my_toxid;
        final AirNewContactModel.CommandNote kind =
                AirNewContactModel.commandNote(hex, own, key -> HelperFriend.lookup_friendlist_by_pubkey(key) != null);
        final String note;
        if (kind == AirNewContactModel.CommandNote.LEFT)
        {
            final int left = Math.max(0, AirNewContactModel.LENGTH - hex.length());
            note = getResources().getQuantityString(R.plurals.air_cmd_id_left, left, left);
        }
        else
        {
            note = getString(commandNoteWords(kind));
        }
        commandIdRow.show(hex, AirUi.localDigits(requireContext(), note));
    }

    /** The words of each note of the row but LEFT, a count (R.plurals.air_cmd_id_left). */
    static int commandNoteWords(final AirNewContactModel.CommandNote note)
    {
        switch (note)
        {
            case BAD:
                return R.string.air_cmd_id_bad;
            case NOT_VALID:
                return R.string.air_cmd_id_not_valid;
            case OWN:
                return R.string.air_cmd_id_own;
            case CONTACT:
                return R.string.air_cmd_id_contact;
            default:
                return R.string.air_cmd_id_ok;
        }
    }

    @Override
    public void onCommandIdRow(final String hex)
    {
        cancelSearch();
        final MainActivity activity = mainActivity();
        if (activity != null)
        {
            activity.open_add_friend(hex);
        }
    }

    /**
     * KHANDAQ (redesign, E3): "Join the group with this key" for a group key or link on the command line, or
     * no row for null. A bare 64-character key that is ours or a contact's is a person's, not a group's.
     */
    private void showGroupKeyRow(@Nullable final String key, final boolean linked)
    {
        if (key == null || !key.equals(failedKey))
        {
            failedKey = null;
        }
        groupKey = key;
        groupKeyLinked = linked;
        refreshGroupKeyRow();
    }

    /** The row's words follow the key: our membership, a join under way or failed, the contacts online now. */
    private void refreshGroupKeyRow()
    {
        if (groupKeyRow == null || !isAdded())
        {
            return;
        }
        final String key = groupKey;
        if (key == null || (!groupKeyLinked && isPersonKey(key)))
        {
            groupKeyRow.show(null, "", "", false, false);
            return;
        }
        final String title;
        final String note;
        boolean failed = false;
        final boolean member = HelperGroup.is_member(key);
        // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): a group we are in has the tile of its row in the list.
        final AirModel.Entry group = member ? groupEntry(key) : null;
        if (member)
        {
            final String name = (group == null || group.title == null) ? "" : group.title;
            title = name.isEmpty() ? getString(R.string.air_cmd_group_open) : name;
            note = getString(R.string.air_cmd_group_member);
        }
        else
        {
            title = getString(R.string.air_cmd_join_group);
            if (key.equals(joiningKey))
            {
                note = getString(R.string.air_cmd_group_joining);
            }
            else if (key.equals(failedKey))
            {
                note = getString(R.string.air_cmd_group_failed);
                failed = true;
            }
            else
            {
                // Joining by key asks the contacts online for an invitation (HelperGroup, packet 184). With
                // nobody online it waits for one, and the row says so before the tap.
                final int online = contactsOnline(data.entries);
                note = online == NOT_COUNTED ? getString(R.string.air_join_how)
                       : online > 0
                         ? getResources().getQuantityString(R.plurals.air_cmd_group_note_online, online, online)
                         : getString(R.string.air_cmd_group_note_nobody);
            }
        }
        groupKeyRow.show(key, title, AirUi.localDigits(requireContext(), note), failed, member, group, data.photos);
    }

    /** The row "Hamza in the group G: send a contact request", or none for null. */
    private void showMemberRow(@Nullable final AirNewContactModel.GroupMember member)
    {
        memberOnLine = member;
        if (memberKeyRow == null)
        {
            return;
        }
        if (member == null)
        {
            memberKeyRow.show(null, "", "", false, false);
            return;
        }
        final String title = member.groupName.isEmpty()
                             ? member.name
                             : getString(R.string.air_cmd_member_format, NameRules.isolate(member.name), NameRules.isolate(member.groupName));
        // KHANDAQ (29.11.2026): while an offer of ours waits for them, the row says when it goes
        // (DESIGN-contact-ids.md §3).
        final String note = member.waiting
                            ? getString(R.string.air_group_contact_waiting_format, NameRules.isolate(member.name),
                                        NameRules.isolate(GroupContactExchange.groupLabel(member.groupId, member.groupName)))
                            : getString(R.string.air_nc_send_member_request);
        memberKeyRow.showPerson(member.memberKey, member.name, title, note);
    }

    /** The tap on the member row: the offer goes to them over the group, and the toast says how it went. */
    private void onMemberRow(final String key)
    {
        final Context context = getContext();
        final View root = getView();
        final AirNewContactModel.GroupMember member = memberOnLine;
        if (context == null || root == null || member == null || !member.memberKey.equalsIgnoreCase(key))
        {
            return;
        }
        final GroupContactExchange.Offered offered =
                GroupContactExchange.offer(context, member.groupId, member.memberKey, member.name,
                                           (text, failed) -> AirToast.show(root, text));
        // Sent, or waiting for them in the group (DESIGN-contact-ids.md §3): the line is done either way.
        if (offered != GroupContactExchange.Offered.FAILED && command != null)
        {
            command.setText("");
            command.clearFocus();
            hideKeyboard();
        }
    }

    /** Our own public key or a contact's: the start of an ID, never a group to join. */
    private static boolean isPersonKey(final String key)
    {
        final String own = TRIFAGlobals.global_my_toxid;
        if (own != null && own.length() >= AirNewContactModel.KEY_LENGTH
            && own.substring(0, AirNewContactModel.KEY_LENGTH).equalsIgnoreCase(key))
        {
            return true;
        }
        return HelperFriend.lookup_friendlist_by_pubkey(key) != null;
    }

    /** {@link #contactsOnline} when no number would be true to what the rows show. */
    static final int NOT_COUNTED = -1;

    /**
     * The contacts shown online now: a join by key asks them to let us in. KHANDAQ (PRS-02,
     * docs/DESIGN-online-badge.md 12.6, rule 8): a contact whose presence shows approximately is not counted, though
     * they
     * are asked as well; when that leaves nobody, "no contact is online" would tell that they are not:
     * {@link #NOT_COUNTED}, and the row says how a group is found, without a number.
     */
    static int contactsOnline(final List<AirModel.Entry> entries)
    {
        int online = 0;
        boolean approximate = false;
        for (final AirModel.Entry entry : entries)
        {
            if (AirContactsPage.isPerson(entry) && entry.reach != null)
            {
                online += entry.reach.showsOnline() ? 1 : 0;
                approximate |= entry.reach.approximate;
            }
        }
        return online == 0 && approximate ? NOT_COUNTED : online;
    }

    /** The group's row in the list (its name, tone and photo), or null while the list does not have the group. */
    @Nullable
    private AirModel.Entry groupEntry(final String key)
    {
        for (final AirModel.Entry entry : data.entries)
        {
            final AirRepository.Source source = data.sources.get(entry.id);
            if (source != null && source.group != null && key.equalsIgnoreCase(source.group.group_identifier))
            {
                return entry;
            }
        }
        return null;
    }

    /** The tap on the group row: a group we are in opens; any other is joined by its key, off the main thread. */
    private void onGroupKeyRow(final String key)
    {
        final Context context = getContext();
        if (context == null)
        {
            return;
        }
        if (HelperGroup.is_member(key))
        {
            cancelSearch();
            GroupListHolder.open_group_chat(context, key.toLowerCase(Locale.ROOT));
            return;
        }
        if (key.equals(joiningKey))
        {
            return;
        }
        joiningKey = key;
        failedKey = null;
        refreshGroupKeyRow();
        // Android's join by ID (HelperGroup.join_public_group_by_id): a cold join, then the contacts online
        // are asked for an invitation and the first one back is taken ("KHANDAQ (join by ID)" in
        // MainActivity and GroupInviteAcceptPolicy). It waits for the node, so it runs off the main thread.
        new Thread(() -> {
            final boolean joined = HelperGroup.join_public_group_by_id(key, null, false);
            handler.post(() -> onGroupJoined(key, joined));
        }, "air-join-group").start();
    }

    private void onGroupJoined(final String key, final boolean joined)
    {
        if (key.equals(joiningKey))
        {
            joiningKey = null;
        }
        if (!joined)
        {
            failedKey = key;
            refreshGroupKeyRow();
            return;
        }
        final Context context = getContext();
        if (context == null || !isResumed() || isHidden())
        {
            // Joined while Air is not in front: the group waits in the list, nothing opens over another screen.
            refreshGroupKeyRow();
            return;
        }
        if (key.equals(groupKey))
        {
            cancelSearch();
        }
        GroupListHolder.open_group_chat(context, key.toLowerCase(Locale.ROOT));
    }

    private void setQuery(final String next)
    {
        if (next.equals(query))
        {
            return;
        }
        query = next;
        handler.removeCallbacks(search);
        if (query.isEmpty())
        {
            hits = Collections.emptyList();
            hitsQuery = "";
            AirRepository.searchMessages("");
        }
        else
        {
            handler.postDelayed(search, SEARCH_DEBOUNCE_MS);
        }
        updateSearching(true);
        render();
        if (list != null)
        {
            list.scrollToPosition(0);
        }
    }

    private void cancelSearch()
    {
        command.setText("");
        command.clearFocus();
        hideKeyboard();
        setQuery("");
        updateSearching(true);
    }

    private void hideKeyboard()
    {
        final Context context = getContext();
        if (context == null || command == null)
        {
            return;
        }
        final InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null)
        {
            imm.hideSoftInputFromWindow(command.getWindowToken(), 0);
        }
    }

    /** Searching is a focused line or a query on it: the "you" row folds away and Cancel comes in. */
    private void updateSearching(final boolean animated)
    {
        final boolean next = command.hasFocus() || !query.isEmpty();
        if (next == searching)
        {
            return;
        }
        searching = next;
        cancel.setVisibility(searching ? View.VISIBLE : View.GONE);
        foldTopRow(searching, animated);
        updateBackCallback();
    }

    private void foldTopRow(final boolean fold, final boolean animated)
    {
        if (foldAnimator != null)
        {
            foldAnimator.cancel();
            foldAnimator = null;
        }
        final ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) topRow.getLayoutParams();
        final int margin = getResources().getDimensionPixelSize(R.dimen.kq_space_4);
        final int width = ((View) topRow.getParent()).getWidth();
        final int from = topRow.getHeight();
        final int to;
        if (fold)
        {
            to = 0;
        }
        else
        {
            topRow.measure(View.MeasureSpec.makeMeasureSpec(Math.max(0, width), View.MeasureSpec.EXACTLY),
                           View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            to = topRow.getMeasuredHeight();
        }

        if (!animated || !topRow.isLaidOut() || width == 0)
        {
            applyFold(params, fold, fold ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT, fold ? 0 : margin, fold ? 0f : 1f);
            return;
        }
        if (AirUi.reducedMotion())
        {
            // No sliding: the row is replaced at once and only fades, briefly.
            applyFold(params, fold, fold ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT, fold ? 0 : margin, 0f);
            if (!fold)
            {
                topRow.animate().alpha(1f).setDuration(AirUi.duration(requireContext(), R.integer.kq_dur_state)).start();
            }
            return;
        }

        topRow.setVisibility(View.VISIBLE);
        final float alphaFrom = topRow.getAlpha();
        final float alphaTo = fold ? 0f : 1f;
        final int marginFrom = params.topMargin;
        final int marginTo = fold ? 0 : margin;
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(AirUi.duration(requireContext(), R.integer.kq_dur_layout));
        animator.setInterpolator(easeOut);
        animator.addUpdateListener(animation -> {
            final float t = (float) animation.getAnimatedValue();
            params.height = Math.round(from + (to - from) * t);
            params.topMargin = Math.round(marginFrom + (marginTo - marginFrom) * t);
            topRow.setLayoutParams(params);
            topRow.setAlpha(alphaFrom + (alphaTo - alphaFrom) * t);
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter()
        {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(final android.animation.Animator animation)
            {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(final android.animation.Animator animation)
            {
                if (!cancelled)
                {
                    applyFold(params, fold, fold ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT, marginTo, alphaTo);
                }
            }
        });
        foldAnimator = animator;
        animator.start();
    }

    private void applyFold(final ViewGroup.MarginLayoutParams params, final boolean fold, final int height,
                           final int margin, final float alpha)
    {
        params.height = height;
        params.topMargin = margin;
        topRow.setLayoutParams(params);
        topRow.setAlpha(alpha);
        // Folded, the row leaves the accessibility tree and focus order too.
        topRow.setVisibility(fold ? View.INVISIBLE : View.VISIBLE);
    }

    // ---- pills ----

    /**
     * KHANDAQ (redesign v2, the kit's Android tabs): the filters stand across the width, the first at the page's edge
     * and the last at the other, the room between them shared (a gap of at least 8 when they fit, the scroll when they
     * do not, as at the largest text).
     */
    private void setUpPills(final LayoutInflater inflater, final ViewGroup container)
    {
        container.removeAllViews();
        final Context context = container.getContext();
        // KHANDAQ (W3): AirPillFlow sets them apart and wraps them; no spaces between them any more.
        for (final AirModel.Filter pillFilter : AirModel.Filter.PILLS)
        {
            final View view = inflater.inflate(R.layout.air_pill, container, false);
            final Pill pill = new Pill(view);
            pill.title.setText(pillTitle(pillFilter));
            pill.count.configure(R.style.TextAppearance_KQ_Air_CaptionMedium, AirUi.color(context, R.color.kq_ink_2));
            AirUi.markAsToggle(view);
            view.setOnClickListener(v -> applyFilter(AirModel.afterTap(filter, pillFilter)));
            view.setTag(pillFilter.accessibilityName);
            container.addView(view);
            pills.put(pillFilter, pill);
        }
        bindPills(new AirModel.Counts(0, 0), false);
    }

    private static int pillTitle(final AirModel.Filter pillFilter)
    {
        switch (pillFilter)
        {
            case ALL:
                return R.string.air_filter_all;
            case ONLINE:
                return R.string.air_filter_online;
            case REQUESTS:
                return R.string.air_filter_requests;
            case TRANSIT:
                return R.string.air_filter_transit;
            case FAVORITES:
            default:
                // The key iOS uses for this pill; its words differ from the saved chat's name in every language.
                return R.string.chat_filter_favorites;
        }
    }

    private void bindPills(final AirModel.Counts counts, final boolean animated)
    {
        final Context context = getContext();
        if (context == null)
        {
            return;
        }
        for (final Map.Entry<AirModel.Filter, Pill> item : pills.entrySet())
        {
            final AirModel.Filter pillFilter = item.getKey();
            final Pill pill = item.getValue();
            final int count = pillFilter == AirModel.Filter.REQUESTS ? counts.requests
                              : pillFilter == AirModel.Filter.TRANSIT ? counts.transit : 0;
            final boolean selected = filter == pillFilter;
            pill.root.setSelected(selected);

            // The kit's counts: In transit in the colour of waiting on its soft ground; the others on the field's
            // fill, in the colour of their words (the accent on the filter shown).
            final int badge;
            final int badgeText;
            if (pillFilter == AirModel.Filter.TRANSIT)
            {
                badge = R.color.kq_transit_soft;
                badgeText = R.color.kq_transit;
            }
            else
            {
                badge = R.color.kq_field_fill;
                badgeText = selected ? R.color.kq_accent : R.color.kq_ink_2;
            }
            ViewCompat.setBackgroundTintList(pill.count, ColorStateList.valueOf(AirUi.color(context, badge)));
            pill.count.setTextColor(AirUi.color(context, badgeText));
            final String shown = AirUi.countText(context, count);
            if (count > 0)
            {
                final boolean wasVisible = pill.count.getVisibility() == View.VISIBLE;
                pill.count.setVisibility(View.VISIBLE);
                pill.count.setCount(count, shown, animated && wasVisible);
            }
            else
            {
                pill.count.setVisibility(View.GONE);
                pill.count.setCount(0, shown, false);
            }
            pill.root.setContentDescription(pill.title.getText() + (count > 0 ? SpokenJoin.of(context).parts + shown
                                                                               : ""));
        }
    }

    private void applyFilter(final AirModel.Filter next)
    {
        if (next == filter)
        {
            return;
        }
        filter = next;
        updateBackCallback();
        render();
        if (list != null)
        {
            list.scrollToPosition(0);
        }
        // Every pill is in sight (AirPillFlow wraps them), so none is scrolled to.
    }

    // ---- list ----

    private void setUpList(final Context context)
    {
        adapter = new AirAdapter(this);
        adapter.setChoice(choice);
        appearanceShown = ProfileAppearance.generation();
        footer = new AirAdapter.EmptyFooter(this);
        commandIdRow = new AirAdapter.CommandIdRow(this);
        groupKeyRow = new GroupKeyRow(this::onGroupKeyRow);
        memberKeyRow = new GroupKeyRow(this::onMemberRow);
        list.setLayoutManager(new LinearLayoutManager(context));
        list.setAdapter(new ConcatAdapter(memberKeyRow, commandIdRow, groupKeyRow, adapter, footer));
        itemAnimator = new DefaultItemAnimator();
        // A changed row rebinds in place: no cross-fade, so nothing blinks.
        itemAnimator.setSupportsChangeAnimations(false);
        configureItemAnimator();
        // Replaces RecyclerView's built-in animator, which cross-fades every changed row.
        list.setItemAnimator(itemAnimator);
        list.addOnItemTouchListener(new FilterSwipe(context));
    }

    private void configureItemAnimator()
    {
        if (itemAnimator == null || getContext() == null)
        {
            return;
        }
        final Context context = requireContext();
        final boolean reduced = AirUi.reducedMotion();
        // Reduced motion: rows jump to their new place; arrivals and departures only fade, briefly.
        itemAnimator.setMoveDuration(reduced ? 0L : AirUi.duration(context, R.integer.kq_dur_layout));
        itemAnimator.setAddDuration(AirUi.duration(context, R.integer.kq_dur_state));
        itemAnimator.setRemoveDuration(AirUi.duration(context, R.integer.kq_dur_state));
        itemAnimator.setChangeDuration(0L);
    }

    private void render()
    {
        if (adapter == null || !isAdded())
        {
            return;
        }
        bindYou();
        final AirRepository.Data current = data;
        // KHANDAQ (redesign v2, C02): the kit's still rows until the database has answered.
        if (skeleton != null)
        {
            skeleton.setVisibility(current.loaded ? View.GONE : View.VISIBLE);
        }
        if (!current.loaded)
        {
            // Nothing read yet: no "nobody here" before the database has answered.
            return;
        }
        final String needle = query.trim();
        final List<AirModel.MessageHit> visibleHits = !needle.isEmpty() && needle.equals(hitsQuery)
                                                      ? hits : Collections.<AirModel.MessageHit>emptyList();
        final List<AirModel.Request> requests = new ArrayList<>(current.requests.size());
        for (final AirModel.Request request : current.requests)
        {
            if (!declining.contains(request.id))
            {
                requests.add(request);
            }
        }
        // KHANDAQ (UX-1, NET-01): while our own node is not online the filter Online shows nobody. KHANDAQ (PRS-02):
        // nor while nobody's presence shows, for we ask not to be shown online to anybody. KHANDAQ (PRS-03): the rows
        // of every other filter stand in Chats whatever both.
        final AirModel.Snapshot snapshot = AirModel.ListBuilder.build(current.entries, requests, visibleHits,
                                                                      filter, needle, current.network,
                                                                      current.seenBy);
        final Map<String, AirModel.Entry> byId = new HashMap<>();
        for (final AirModel.Entry entry : current.entries)
        {
            byId.put(entry.id, entry);
        }
        adapter.setContext(current.photos, byId);
        // KHANDAQ (CNT-07): a chat chosen that the list no longer shows leaves the choice; none left ends it.
        if (choice.keep(choosableIds(snapshot.rows)))
        {
            showChoice();
        }

        final boolean firstLoad = !revealed && !snapshot.rows.isEmpty();
        if (firstLoad)
        {
            // The first load is staggered by hand; the item animator would fade the same rows in.
            list.setItemAnimator(null);
        }
        else if (list.getItemAnimator() == null && revealed && !revealSettling)
        {
            list.setItemAnimator(itemAnimator);
        }
        // A list at its top stays at its top when rows move: a chat with a new message moves above the rows
        // in view, and the layout would keep the old first row in place, leaving the new top and its
        // section heading above the edge.
        final boolean atTop = list != null && !list.canScrollVertically(-1);
        adapter.submitList(snapshot.rows, () -> {
            if (adapter == null)
            {
                return;
            }
            adapter.setQuery(needle);
            if (list != null && list.getLayoutManager() != null
                && AirListView.keepsTop(atTop, !list.canScrollVertically(-1)))
            {
                // KHANDAQ (0.2.57): through the layout manager. RecyclerView.scrollToPosition also wakes the
                // scrollbar, and this runs on every refresh at the top: the strip at the edge flashed with
                // nothing scrolled.
                list.getLayoutManager().scrollToPosition(0);
            }
            if (firstLoad && !revealed)
            {
                revealed = true;
                revealOnFirstDraw();
            }
            sayDeclined(snapshot.rows);
            sayUndone(snapshot.rows);
            sayAccepted(snapshot.rows);
        });
        // While "New contact with this ID", the group row or the member row stands over the list, "nothing found"
        // says nothing new; under the member row its "check that it is complete: 76 characters" would be wrong.
        final boolean idRow = (commandIdRow != null && commandIdRow.shown())
                              || (groupKeyRow != null && groupKeyRow.shown())
                              || (memberKeyRow != null && memberKeyRow.shown());
        footer.setState(idRow && snapshot.emptyState == AirModel.EmptyState.NO_MATCH ? null : snapshot.emptyState,
                        current.network);
        bindPills(snapshot.counts, true);
    }

    /** Rows come in one after another, once, on the first load only. */
    private void revealOnFirstDraw()
    {
        final RecyclerView target = list;
        if (target == null)
        {
            return;
        }
        revealSettling = true;
        target.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener()
        {
            @Override
            public boolean onPreDraw()
            {
                target.getViewTreeObserver().removeOnPreDrawListener(this);
                long settled = 0L;
                if (!AirUi.reducedMotion())
                {
                    final Context context = target.getContext();
                    final float rise = context.getResources().getDimension(R.dimen.air_reveal_rise);
                    final long duration = AirUi.duration(context, R.integer.kq_dur_state);
                    final long step = context.getResources().getInteger(R.integer.kq_dur_stagger);
                    for (int i = 0; i < target.getChildCount(); i++)
                    {
                        final View child = target.getChildAt(i);
                        final long delay = Math.min(i, 5) * step;
                        settled = Math.max(settled, delay + duration);
                        child.setAlpha(0f);
                        child.setTranslationY(rise);
                        child.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(duration)
                                .setInterpolator(easeOut).setListener(new RevealEnd(child)).start();
                    }
                }
                // The list's own animations come back once every row has arrived; until then an update
                // simply rebinds in place instead of cutting a row's arrival short.
                target.postDelayed(() -> {
                    if (list == target)
                    {
                        revealSettling = false;
                        target.setItemAnimator(itemAnimator);
                    }
                }, settled);
                return true;
            }
        });
    }

    /**
     * Whatever ends a row's arrival, the row is left fully in place, and the view's animator forgets the
     * arrival's delay and listener (both stick to a ViewPropertyAnimator and would leak into the list's
     * own moves and fades).
     */
    private static final class RevealEnd extends android.animation.AnimatorListenerAdapter
    {
        private final View row;

        RevealEnd(final View row)
        {
            this.row = row;
        }

        @Override
        public void onAnimationCancel(final android.animation.Animator animation)
        {
            settle();
        }

        @Override
        public void onAnimationEnd(final android.animation.Animator animation)
        {
            settle();
        }

        private void settle()
        {
            row.setAlpha(1f);
            row.setTranslationY(0f);
            row.animate().setStartDelay(0L).setListener(null);
        }
    }

    /**
     * A sideways swipe on the list moves to the neighbouring filter, as on iOS. Never while
     * searching or choosing chats, never past either end, and only when the gesture is clearly horizontal.
     * KHANDAQ (0.2.56, QA 15.11): it also opened the chat it started on. The listener only watched, so the row under
     * the finger had the whole gesture, and a row as wide as the list keeps its tap through a sideways move. Once a
     * move is clearly sideways the listener now takes the gesture: the row gets a cancel (no tap, no long press) and
     * the rest of the gesture comes to onTouchEvent. Taps, long presses and vertical scrolling never get that far.
     */
    private final class FilterSwipe implements RecyclerView.OnItemTouchListener
    {
        private final float minDistance;
        private final float minVelocity;
        private final int touchSlop;
        private VelocityTracker tracker;
        private float downX;
        private float downY;
        // KHANDAQ (0.2.56, QA 15.11): this gesture is a filter swipe, taken from the list and its row
        private boolean claimed;

        FilterSwipe(final Context context)
        {
            minDistance = context.getResources().getDimension(R.dimen.air_swipe_distance);
            minVelocity = context.getResources().getDimension(R.dimen.air_swipe_velocity);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        @Override
        public boolean onInterceptTouchEvent(@NonNull final RecyclerView view, @NonNull final MotionEvent event)
        {
            track(view, event);
            // Taps, long presses and scrolling stay with the list; a sideways swipe is taken from it.
            return claimed;
        }

        private void track(final RecyclerView view, final MotionEvent event)
        {
            switch (event.getActionMasked())
            {
                case MotionEvent.ACTION_DOWN:
                    claimed = false;
                    downX = event.getX();
                    downY = event.getY();
                    if (tracker != null)
                    {
                        tracker.recycle();
                    }
                    tracker = VelocityTracker.obtain();
                    tracker.addMovement(event);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (tracker != null)
                    {
                        tracker.addMovement(event);
                    }
                    // a list already scrolling keeps the gesture
                    if (!claimed && swipesFilters() && view.getScrollState() != RecyclerView.SCROLL_STATE_DRAGGING
                        && AirModel.isSidewaysSwipe(event.getX() - downX, event.getY() - downY, touchSlop))
                    {
                        claimed = true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    // a gesture the list kept may have been a tap on a row: never a filter change as well
                    if (tracker != null && claimed)
                    {
                        tracker.addMovement(event);
                        tracker.computeCurrentVelocity(1000);
                        finish(event.getX() - downX, event.getY() - downY, tracker.getXVelocity());
                    }
                    release();
                    break;
                case MotionEvent.ACTION_CANCEL:
                    release();
                    break;
                default:
                    break;
            }
        }

        /**
         * KHANDAQ (G-36): not while searching, and not while chats are chosen, as iOS's list in its editing mode: a
         * chat a swipe took out of the list left the choice (docs/MESSAGE-MENU.md 5.1), so a stray swipe dropped the
         * chats chosen. The rows keep the whole gesture then, a sideways move as well.
         */
        private boolean swipesFilters()
        {
            return !searching && !choice.isActive();
        }

        private void finish(final float dx, final float dy, final float vx)
        {
            if (!swipesFilters() || !AirModel.isSidewaysSwipe(dx, dy, touchSlop))
            {
                return;
            }
            final boolean far = Math.abs(dx) >= minDistance || Math.abs(vx) >= minVelocity;
            if (!far)
            {
                return;
            }
            final boolean rtl = list != null && list.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            final boolean swipingLeft = dx < 0;
            final AirModel.Filter next = AirModel.neighbourFilter(filter, swipingLeft != rtl ? 1 : -1);
            if (next != null)
            {
                applyFilter(next);
            }
        }

        private void release()
        {
            if (tracker != null)
            {
                tracker.recycle();
                tracker = null;
            }
        }

        @Override
        public void onTouchEvent(@NonNull final RecyclerView view, @NonNull final MotionEvent event)
        {
            // the rest of a gesture taken in onInterceptTouchEvent
            track(view, event);
        }

        @Override
        public void onRequestDisallowInterceptTouchEvent(final boolean disallowIntercept)
        {
        }
    }

    // ---- data ----

    @Override
    public void onAirData(final AirRepository.Data next)
    {
        final boolean changed = !next.sameScreen(data);
        // Kept even when nothing on screen changes: its sources are what a tap opens.
        data = next;
        if (changed)
        {
            render();
        }
        if (groupKey != null)
        {
            // Who is online moves the group row's words; so does a join that has just gone through.
            refreshGroupKeyRow();
        }
    }

    @Override
    public void onAirMessageHits(final String forQuery, final List<AirModel.MessageHit> found)
    {
        if (!forQuery.equals(query.trim()))
        {
            return;
        }
        hits = found;
        hitsQuery = forQuery;
        render();
    }

    @Override
    public void onAirRequestsChanged()
    {
        AirRepository.requestRefresh();
    }

    @Override
    public void onAirInvitesChanged()
    {
        AirRepository.requestRefresh();
    }

    // ---- rows ----

    @Override
    public void onOpen(final AirModel.Entry entry)
    {
        // KHANDAQ (CNT-07): while chats are chosen a tap takes a chat in or out; the last one taken away ends it.
        if (choice.isActive())
        {
            if (AirChatChoice.isChoosable(entry))
            {
                choice.toggle(entry.id);
                showChoice();
            }
            return;
        }
        openChat(entry.id);
    }

    @Override
    public void onOpenMessage(final AirModel.MessageHit hit)
    {
        if (choice.isActive())
        {
            return;
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): a message of a group with topics opens the place it
        // stands in, the list of the topics under it.
        if (ForumTopicScreens.openMessageHit(getContext(), hit))
        {
            return;
        }
        openChat(hit.chatId);
    }

    private void openChat(final String id)
    {
        final Context context = getContext();
        if (context == null)
        {
            return;
        }
        if (AirRepository.SAVED_ID.equals(id))
        {
            FavoritesChatHelper.openChat(context);
            return;
        }
        final AirRepository.Source source = data.sources.get(id);
        if (source == null)
        {
            return;
        }
        if (source.friend != null)
        {
            FriendListHolder.show_messagelist_acticvity_for_friend(context, source.friend.tox_public_key_string);
        }
        else if (source.group != null)
        {
            GroupListHolder.open_group_chat(context, source.group.group_identifier);
        }
        else if (source.conference != null)
        {
            ConferenceListHolder.open_conference(context, source.conference);
        }
    }

    @Override
    public boolean onMenu(final View anchor, final AirModel.Entry entry)
    {
        // KHANDAQ (CNT-07): while chats are chosen the rows have no menu, as on iOS and the desktop.
        if (choice.isActive())
        {
            return true;
        }
        if (entry.kind == AirModel.EntryKind.SAVED)
        {
            return showSavedMenu(anchor, entry);
        }
        final AirRepository.Source source = data.sources.get(entry.id);
        if (source == null)
        {
            return false;
        }
        // KHANDAQ (X-1, 12.12.2026): Select starts choosing chats with this one (MESSAGE-MENU.md 5.1).
        final Runnable select = AirChatChoice.isChoosable(entry) ? () -> startChoice(entry.id) : null;
        if (source.friend != null)
        {
            return FriendListHolder.show_row_menu(anchor, source.friend, entry.kind != AirModel.EntryKind.CONTACT,
                                                  select);
        }
        if (source.group != null)
        {
            return GroupListHolder.show_row_menu(anchor, source.group, select);
        }
        if (source.conference != null)
        {
            return ConferenceListHolder.show_row_menu(anchor, source.conference);
        }
        return false;
    }

    /**
     * KHANDAQ (wave 1, 30.11.2026): Saved Messages stands first among the pinned until the person unpins it; then it
     * goes back to its place at the end of the list, and Pin in the same menu brings it up again.
     */
    private boolean showSavedMenu(final View anchor, final AirModel.Entry entry)
    {
        final PopupMenu menu = new PopupMenu(anchor.getContext(), anchor);
        menu.inflate(R.menu.menu_saved_item);
        final MenuItem pin = menu.getMenu().findItem(R.id.item_toggle_pin);
        pin.setTitle(entry.pinned ? R.string.air_chat_unpin : R.string.air_chat_pin);
        // KHANDAQ (X-1, 12.12.2026): then Select and Delete, every note going (MESSAGE-MENU.md 5.1).
        AirRowActions.show(anchor.getContext(), menu.getMenu(),
                           AirRowActions.items(AirRowMenu.Facts.saved(entry.pinned), true));
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.item_toggle_pin)
            {
                ChatPins.toggleSavedFromMenu(anchor);
                return true;
            }
            if (item.getItemId() == R.id.item_select)
            {
                startChoice(entry.id);
                return true;
            }
            if (item.getItemId() == R.id.item_delete)
            {
                AirRowActions.askDeleteSaved(anchor.getContext());
                return true;
            }
            return false;
        });
        menu.show();
        return true;
    }

    // ---- KHANDAQ (CNT-07, 12.12.2026): chats chosen in the list and deleted with one question ----

    /** The rows of {@code rows} that can be chosen, by id, in the list's order. */
    private static List<String> choosableIds(final List<AirModel.Row> rows)
    {
        final List<String> ids = new ArrayList<>();
        for (final AirModel.Row row : rows)
        {
            if (row.type == AirModel.Row.Type.ENTRY && row.item != null && row.item.entry != null
                && AirChatChoice.isChoosable(row.item.entry))
            {
                ids.add(row.item.entry.id);
            }
        }
        return ids;
    }

    /** Select in the menu of a row: the choice starts with it, the keyboard of a search goes down. */
    private void startChoice(final String entryId)
    {
        if (command != null && command.hasFocus())
        {
            command.clearFocus();
            hideKeyboard();
        }
        choice.start(entryId);
        showChoice();
    }

    private void endChoice()
    {
        if (!choice.isActive())
        {
            return;
        }
        choice.end();
        showChoice();
    }

    /**
     * The head over the rows says how many are chosen, the rows their marks, and the header over the list takes nothing
     * meanwhile (G-36); Back ends a choice going on.
     */
    private void showChoice()
    {
        final boolean active = choice.isActive();
        if (choiceBar != null)
        {
            choiceBar.setVisibility(active ? View.VISIBLE : View.GONE);
            choiceLine.setVisibility(active ? View.VISIBLE : View.GONE);
            choiceCount.setText(active ? getString(R.string.air_chats_selected_format, choice.count()) : "");
        }
        quietHeader(headerArea, active, quietedHeader);
        if (adapter != null)
        {
            adapter.choiceChanged();
        }
        updateBackCallback();
    }

    /**
     * KHANDAQ (G-36): while chats are chosen the header over the list takes nothing, as iOS's in its editing mode
     * (ChatListController.setEditing): dimmed to its 0.4, and every control in it off (the command line and what stands
     * in it, Cancel of a search, the pills, the profile, the lock, New), so neither a touch nor TalkBack reaches one. A
     * search or another filter took chats chosen out of the list, and so out of the choice (docs/MESSAGE-MENU.md 5.1).
     * At once, as the head of the choice comes. Afterwards only the controls this turned off, which {@code quieted}
     * keeps meanwhile, come back: one that was off already stays off.
     */
    static void quietHeader(@Nullable final View header, final boolean quiet, final List<View> quieted)
    {
        if (header == null)
        {
            return;
        }
        header.setAlpha(quiet ? 0.4f : 1f);
        if (!quiet)
        {
            for (final View control : quieted)
            {
                control.setEnabled(true);
            }
            quieted.clear();
        }
        else if (quieted.isEmpty())
        {
            turnOff(header, quieted);
        }
    }

    /** The controls under {@code view} that are on, turned off and kept in {@code quieted}. */
    private static void turnOff(final View view, final List<View> quieted)
    {
        if (!(view instanceof ViewGroup))
        {
            return;
        }
        final ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++)
        {
            final View child = group.getChildAt(i);
            if (child.isEnabled() && (child.isClickable() || child.isLongClickable() || child instanceof EditText))
            {
                child.setEnabled(false);
                quieted.add(child);
            }
            turnOff(child, quieted);
        }
    }

    /** Delete over the list: iOS's question with the count; Cancel of it keeps the choice. */
    private void askDeleteChosen()
    {
        final Context context = getContext();
        if (context == null || !choice.isActive())
        {
            return;
        }
        final int count = choice.count();
        AirQuestion.ask(context, getString(R.string.air_chats_delete_title_format, count),
                        getString(R.string.air_chats_delete_message), getString(R.string.layout___delete), true,
                        this::deleteChosen);
    }

    /**
     * As MESSAGE-MENU.md 5.1 says Delete: a conversation with a person goes, the contact staying as a row with no
     * conversation (AirRowActions.deleteConversation); a group is left and its history goes, as its Delete does
     * (GroupListHolder.delete_group_now); every note of Saved Messages goes. A chat gone while the question was open is
     * simply not found. The choice ends.
     */
    private void deleteChosen()
    {
        final Context context = getContext();
        if (context == null || adapter == null || !choice.isActive())
        {
            return;
        }
        final List<String> order = new ArrayList<>();
        for (final AirModel.Row row : adapter.getCurrentList())
        {
            if (row.type == AirModel.Row.Type.ENTRY && row.item != null && row.item.entry != null)
            {
                order.add(row.item.entry.id);
            }
        }
        final List<String> chosen = choice.inOrder(order);
        final Context app = context.getApplicationContext();
        for (final String id : chosen)
        {
            if (AirRepository.SAVED_ID.equals(id))
            {
                AirRowActions.deleteSavedNotes(app);
                continue;
            }
            final AirRepository.Source source = data.sources.get(id);
            if (source == null)
            {
                continue;
            }
            if (source.friend != null)
            {
                AirRowActions.deleteConversation(app, source.friend.tox_public_key_string);
            }
            else if (source.group != null)
            {
                GroupListHolder.delete_group_now(source.group);
            }
        }
        endChoice();
        AirRepository.requestRefresh();
    }

    @Override
    public void onAccept(final View control, final AirModel.Request request)
    {
        if (request.kind == AirModel.Request.Kind.GROUP_INVITE)
        {
            joinInvite(request);
            return;
        }
        // KHANDAQ (accessibility A-19): TalkBack's focus in the card, where it stands, before the card goes.
        final int place = list != null ? AirFocusKeep.spokenRow(list, control) : RecyclerView.NO_POSITION;
        if (request.kind == AirModel.Request.Kind.GROUP_CONTACT)
        {
            acceptGroupContact(request, place);
            return;
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): requests or marks that do not read, read again now, are said so;
        // the card stays.
        if (!acceptContactRequest(request.publicKey))
        {
            sayOnCard(getString(R.string.add_friend_failed_not_ready));
            return;
        }
        accepted = new Accepted(request, place, true);
    }

    /**
     * KHANDAQ (accessibility A-19): a card answered by Accept, which goes with a next drawing of the list: its row, the
     * place in the list TalkBack's focus stood on in it (AirFocusKeep.spokenRow), and whether "Request accepted" is
     * said, not after words the card said as it was accepted.
     */
    private static final class Accepted
    {
        final String row;
        final int place;
        final boolean says;

        Accepted(final AirModel.Request request, final int place, final boolean says)
        {
            this.row = AirModel.Item.of(request).id();
            this.place = place;
            this.says = says;
        }
    }

    /**
     * KHANDAQ (accessibility A-19, 23.12.2026; docs/SPOKEN.md sections 4 and 5): a card answered by Accept, once the
     * list shows it gone: TalkBack's focus, where it stood in the card, on the row in its place, then "Request
     * accepted" as a toast, which a screen reader says after that row. The card went with nothing said before, and
     * TalkBack's focus went with it.
     */
    private void sayAccepted(final List<AirModel.Row> rows)
    {
        final Accepted answer = accepted;
        final RecyclerView target = list;
        final View root = getView();
        if (answer == null || target == null || root == null)
        {
            return;
        }
        for (final AirModel.Row shown : rows)
        {
            if (answer.row.equals(shown.id()))
            {
                return;
            }
        }
        accepted = null;
        AirFocusKeep.giveRow(target, answer.place, () -> {
            if (answer.says && root.isAttachedToWindow())
            {
                AirToast.show(root, root.getContext().getString(R.string.air_nc_accepted_title));
            }
        });
    }

    /**
     * Accept on a contact request: here and on the card of a link from that person (LinkCardActivity). KHANDAQ
     * (docs/KEEP-HISTORY.md, SYS-08): false, with nothing added, while the requests or the marks of the requests we
     * accepted do not read, read again now.
     */
    static boolean acceptContactRequest(final String publicKey)
    {
        // KHANDAQ (QA live, F2): marked first, so the new contact never reads as our own pending request.
        if (!AirRequestStore.markAcceptedByThePerson(publicKey))
        {
            return false;
        }
        HelperFriend.add_friend_to_system(publicKey, false, null);
        AirRequestStore.remove(publicKey);
        AirRepository.requestRefresh();
        return true;
    }

    /**
     * KHANDAQ (26.11.2026): Accept on an offer from a member of a group sends our contact request to the ID
     * in the offer, marked with its nonce, so the member adds us without asking again
     * (GroupContactExchange). What stops it is said as a toast; the card stays then.
     */
    private void acceptGroupContact(final AirModel.Request request, final int place)
    {
        final Context context = getContext();
        final AirRequestStore.Pending pending = AirRequestStore.find(request.publicKey);
        if (context == null || pending == null || pending.group == null)
        {
            return;
        }
        final boolean[] said = {false};
        final boolean asked = GroupContactExchange.accept(context, pending, (text, failed) -> {
            said[0] = true;
            return sayOnCard(text);
        });
        if (asked)
        {
            AirRequestStore.remove(request.publicKey);
            AirRepository.requestRefresh();
            // Accepted with words said (one already a contact): those words are the answer.
            accepted = new Accepted(request, place, !said[0]);
        }
    }

    /** What stopped Accept on a card, as a toast over the list; the card stays. */
    private boolean sayOnCard(final CharSequence text)
    {
        final View root = getView();
        if (root == null)
        {
            return false;
        }
        AirToast.show(root, text.toString());
        return true;
    }

    /**
     * Join goes through the contact who invites (toxcore's rule): while they are offline the card says so
     * and stays. Joined, the card goes and the group opens, as on iOS.
     */
    private void joinInvite(final AirModel.Request request)
    {
        final View root = getView();
        if (root == null)
        {
            return;
        }
        if (!request.inviterOnline)
        {
            AirToast.show(root, getString(R.string.air_invite_wait_format, NameRules.isolate(request.inviterName)));
            return;
        }
        final String id = request.id;
        new Thread(() -> {
            // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): invitations that do not read, read again now, are said so.
            if (!AirInviteStore.readsNow())
            {
                handler.post(() -> {
                    final View current = getView();
                    if (current != null)
                    {
                        AirToast.show(current, getString(R.string.add_friend_failed_not_ready));
                    }
                });
                return;
            }
            final AirInviteStore.Invite invite = AirInviteStore.find(id);
            final String joined = invite == null ? null : MainActivity.join_invite(invite);
            handler.post(() -> {
                if (joined != null)
                {
                    AirInviteStore.remove(id);
                    final android.app.Activity activity = getActivity();
                    if (activity != null && invite.kind == AirInviteStore.Kind.GROUP)
                    {
                        GroupListHolder.open_group_chat(activity, joined);
                    }
                    return;
                }
                final View current = getView();
                if (current != null)
                {
                    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): or the line of a ban that refused it.
                    AirToast.show(current, getString(
                            GroupModeration.joinFailedWords(invite, R.string.air_invite_join_failed)));
                }
            });
        }, "air-invite-join").start();
    }

    /**
     * No question first (E12): the card leaves at once and a toast offers Undo for five seconds. The
     * request or invitation is removed only when the toast goes without Undo, also when another toast
     * takes its place; if the app is closed in those seconds, the card is back next time. Nothing is sent
     * to the other side. KHANDAQ (accessibility A-61): the toast comes once the list shows the card gone
     * (sayDeclined).
     */
    @Override
    public void onDecline(final View control, final AirModel.Request request)
    {
        if (getView() == null || declining.contains(request.id))
        {
            return;
        }
        // KHANDAQ (accessibility A-61): TalkBack's focus in the card, where it stands, before the card goes.
        final int place = list != null ? AirFocusKeep.spokenRow(list, control) : RecyclerView.NO_POSITION;
        endWaiting();
        if (undoBar != null)
        {
            undoBar.dismiss();
        }
        declined = new Declined(request, place);
        declining.add(request.id);
        render();
    }

    /**
     * KHANDAQ (accessibility A-61): a card declined, until its toast goes: its request or invitation, its row, the
     * place in the list TalkBack's focus stood on in it (AirFocusKeep.spokenRow), whether the list showed it gone, and
     * whether TalkBack's focus stood on Undo as it was taken.
     */
    private static final class Declined
    {
        final String id;
        final String row;
        final boolean invite;
        final String publicKey;
        final int place;
        boolean gone;
        boolean spokenUndo;

        Declined(final AirModel.Request request, final int place)
        {
            this.id = request.id;
            this.row = AirModel.Item.of(request).id();
            this.invite = request.kind == AirModel.Request.Kind.GROUP_INVITE;
            this.publicKey = request.publicKey;
            this.place = place;
        }
    }

    /**
     * KHANDAQ (accessibility A-61, 23.12.2026; docs/SPOKEN.md sections 4 and 5): a card declined, once the list shows
     * it gone: TalkBack's focus, where it stood in the card, on the row in its place (AirFocusKeep.giveRow), then the
     * toast with Undo, which a screen reader says after that row. The toast came as the card went, and TalkBack's
     * focus went with the card.
     */
    private void sayDeclined(final List<AirModel.Row> rows)
    {
        final Declined card = declined;
        final RecyclerView target = list;
        if (card == null || card.gone || target == null)
        {
            return;
        }
        for (final AirModel.Row shown : rows)
        {
            if (card.row.equals(shown.id()))
            {
                return;
            }
        }
        card.gone = true;
        AirFocusKeep.giveRow(target, card.place, () -> {
            if (declined == card)
            {
                declined = null;
                offerUndo(card);
            }
        });
    }

    /** The toast of a card declined (E12): Undo for five seconds; its end ends the card's decline. */
    private void offerUndo(final Declined card)
    {
        final View root = getView();
        if (root == null)
        {
            endDecline(card, false);
            return;
        }
        undoBar = AirToast.make(root, getString(card.invite ? R.string.air_invite_declined
                                                            : R.string.air_request_declined), UNDO_MS)
                .setAction(R.string.air_undo, v -> card.spokenUndo = AirFocusKeep.spokenOn(v))
                .addCallback(new Snackbar.Callback()
                {
                    @Override
                    public void onDismissed(final Snackbar bar, final int event)
                    {
                        final boolean undo = event == DISMISS_EVENT_ACTION;
                        endDecline(card, undo);
                        if (undoBar == bar)
                        {
                            undoBar = null;
                        }
                        // KHANDAQ (accessibility A-61): TalkBack's focus, which went with Undo, to the card back.
                        if (undo && card.spokenUndo)
                        {
                            undone = card.row;
                        }
                        render();
                    }
                });
        undoBar.show();
    }

    /** A card declined ends: Undo brings it back; else its request or invitation is removed (E12). */
    private void endDecline(final Declined card, final boolean undo)
    {
        declining.remove(card.id);
        if (undo)
        {
            return;
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): what does not read, read again now, is said so, and the card comes
        // back.
        final boolean notRead;
        if (card.invite)
        {
            notRead = AirInviteStore.removeByThePerson(card.id) == AirInviteStore.Taken.NOT_READ;
        }
        else
        {
            // KHANDAQ (01.12.2026): an offer of a member of a group is kept as answered, so that a copy of it toxcore
            // hands over again asks nothing.
            notRead = AirRequestStore.declineByThePerson(card.publicKey) == AirRequestStore.Declined.NOT_READ;
        }
        if (notRead && getView() != null)
        {
            sayOnCard(getString(R.string.add_friend_failed_not_ready));
            render();
        }
    }

    /**
     * KHANDAQ (accessibility A-61): a card declined whose toast has not come yet, as another card is declined or the
     * screen goes, ends as one whose toast went: removed.
     */
    private void endWaiting()
    {
        final Declined card = declined;
        declined = null;
        if (card != null)
        {
            endDecline(card, false);
        }
    }

    /**
     * KHANDAQ (accessibility A-61): a card Undo brought back, taken with TalkBack's focus, which went with the toast:
     * once the list shows the card again, the focus on it, read as one (AirFocusKeep.giveRowShown). Once only.
     */
    private void sayUndone(final List<AirModel.Row> rows)
    {
        final String row = undone;
        final RecyclerView target = list;
        if (row == null || target == null)
        {
            return;
        }
        undone = null;
        for (int at = 0; at < rows.size(); at++)
        {
            if (row.equals(rows.get(at).id()))
            {
                AirFocusKeep.giveRowShown(target, at);
                return;
            }
        }
    }

    @Override
    public void onEmptyAction(final AirModel.EmptyState state)
    {
        switch (state)
        {
            case NOTHING_YET:
            {
                final MainActivity activity = mainActivity();
                if (activity != null)
                {
                    activity.open_add_friend(null);
                }
                break;
            }
            case NO_MATCH:
                cancelSearch();
                break;
            case PRESENCE_HIDDEN:
            {
                final MainActivity activity = mainActivity();
                if (activity != null)
                {
                    activity.openPrivacySettings();
                }
                break;
            }
            default:
                applyFilter(AirModel.Filter.ALL);
                break;
        }
    }

    // ---- create sheet ----

    /**
     * KHANDAQ (redesign v2, C02): the create sheet is the kit's sheet (AirSheet: its grip, its title, its card of rows):
     * New contact and New group as rows with their glyph and the chevron, where they were outlined buttons. The sheet
     * goes first, then the next screen comes in over Air. Since 17.12.2026 (main, as iOS's sheet) Join a group is the
     * third row, with the scan glyph iOS gives it: its screen takes the key typed, pasted or scanned
     * (AirJoinGroupActivity).
     */
    private void showCreateSheet()
    {
        final Context context = getContext();
        final MainActivity activity = mainActivity();
        if (context == null || activity == null)
        {
            return;
        }
        final AirSheet sheet = AirSheet.create(context, getString(R.string.air_create), null);
        if (sheet == null)
        {
            return;
        }
        final AirSettingRow contact = new AirSettingRow(sheet.context, getString(R.string.air_new_contact), true)
                .icon(R.drawable.kq_ic_user_plus);
        contact.setId(R.id.air_create_contact);
        contact.setOnClickListener(v -> sheet.dismissThen(() -> activity.open_add_friend(null)));
        // One "New group" (E15): who can join is chosen on its screen. KHANDAQ (0.2.56): a new group opens as one anyone
        // with its key can join; invitation only is a choice.
        final AirSettingRow group = new AirSettingRow(sheet.context, getString(R.string.air_new_group_title), true)
                .icon(R.drawable.kq_ic_users);
        group.setId(R.id.air_create_group);
        group.setOnClickListener(v -> sheet.dismissThen(() -> activity.open_create_public_group()));
        final AirSettingRow join = new AirSettingRow(sheet.context, getString(R.string.air_join_title), true)
                .icon(R.drawable.kq_ic_scan);
        join.setId(R.id.air_create_join);
        join.setOnClickListener(v -> sheet.dismissThen(() -> AirJoinGroupActivity.open(activity, null)));
        sheet.add(AirScreenKit.plateOf(sheet.context, contact, group, join), R.dimen.kq_space_12);
        // Whole on a tablet in landscape too (inbox #7, 27.11; AirSheet.show opens it whole).
        sheet.show();
    }

    // ---- the group key row (E3) ----

    /**
     * KHANDAQ (redesign, E3): the row over the list for a group key or a group link on the command line,
     * under "New contact with this ID" when both apply: the group's tile, "Join the group with this key"
     * (or the group's name when we are in it) and what the join will do. The row of AirAdapter.CommandIdRow
     * with its own words.
     */
    static final class GroupKeyRow extends RecyclerView.Adapter<GroupKeyRow.Holder>
    {
        interface Listener
        {
            void onGroupKeyRow(String key);
        }

        private final Listener listener;
        @Nullable
        private String key;
        private String title = "";
        private String note = "";
        private boolean failed;
        private boolean member;
        /** KHANDAQ (26.11.2026): the row stands for a person, a member of one of our groups, with their tile. */
        private boolean person;
        /** The person's name, for the initials of their tile. */
        private String personName = "";
        /** KHANDAQ (GRP-25): the row in the list of the group we are in, null while the list does not have it. */
        @Nullable
        private AirModel.Entry group;
        /** The list's photos, by the key of a row's photo (AirRepository.Data.photos). */
        private Map<String, ChatBubbleUiHelper.AvatarMeta> photos = Collections.emptyMap();

        GroupKeyRow(final Listener listener)
        {
            this.listener = listener;
        }

        /** Shows the row for this key with its words, or hides it for null. */
        void show(@Nullable final String nextKey, final String nextTitle, final String nextNote, final boolean nextFailed,
                  final boolean nextMember)
        {
            show(nextKey, nextTitle, nextNote, nextFailed, nextMember, null, Collections.emptyMap());
        }

        /** The same, for a group we are in with its row in the list ({@code nextGroup}) and the list's photos. */
        void show(@Nullable final String nextKey, final String nextTitle, final String nextNote,
                  final boolean nextFailed, final boolean nextMember, @Nullable final AirModel.Entry nextGroup,
                  final Map<String, ChatBubbleUiHelper.AvatarMeta> nextPhotos)
        {
            show(nextKey, nextTitle, nextNote, nextFailed, nextMember, false, nextGroup, nextPhotos);
        }

        /** The row of a member of one of our groups: their tile, who they are and where, and what a tap does. */
        void showPerson(final String nextKey, final String name, final String nextTitle, final String nextNote)
        {
            personName = name == null ? "" : name;
            show(nextKey, nextTitle, nextNote, false, false, true, null, Collections.emptyMap());
        }

        private void show(@Nullable final String nextKey, final String nextTitle, final String nextNote,
                          final boolean nextFailed, final boolean nextMember, final boolean nextPerson,
                          @Nullable final AirModel.Entry nextGroup,
                          final Map<String, ChatBubbleUiHelper.AvatarMeta> nextPhotos)
        {
            final boolean was = key != null;
            if (was && nextKey != null && nextKey.equals(key) && nextTitle.equals(title) && nextNote.equals(note)
                && nextFailed == failed && nextMember == member && nextPerson == person
                && tileOf(nextGroup).equals(tileOf(group)))
            {
                return;
            }
            key = nextKey;
            title = nextTitle;
            note = nextNote;
            failed = nextFailed;
            member = nextMember;
            person = nextPerson;
            group = nextGroup;
            photos = nextPhotos == null ? Collections.emptyMap() : nextPhotos;
            if (was && nextKey == null)
            {
                notifyItemRemoved(0);
            }
            else if (!was && nextKey != null)
            {
                notifyItemInserted(0);
            }
            else if (nextKey != null)
            {
                notifyItemChanged(0);
            }
        }

        boolean shown()
        {
            return key != null;
        }

        @Override
        public int getItemCount()
        {
            return key == null ? 0 : 1;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.air_command_id_row, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull final Holder holder, final int position)
        {
            final Context context = holder.itemView.getContext();
            if (holder.title != null)
            {
                holder.title.setText(title);
            }
            holder.note.setText(note);
            holder.note.setTextColor(AirUi.color(context, failed ? R.color.kq_danger : R.color.kq_ink_3));
            bindTile(holder.tile);
            holder.itemView.setContentDescription(title + SpokenJoin.of(context).parts + note);
        }

        /** What the tile of a group we are in shows of its row in the list: "" for none. */
        private static String tileOf(@Nullable final AirModel.Entry row)
        {
            return row == null ? "" : row.id + "\n" + row.title + "\n" + row.tone + "\n" + row.photoKey;
        }

        /**
         * The row's tile. A group we are in has its own tile, as in the list; one to join is dashed with the group
         * glyph. A member of a group has a person's tile, in the tone of their key.
         */
        void bindTile(final AirTileView tile)
        {
            if (member && !person && key != null && group != null)
            {
                // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the tile of its row in the list, its photo over its
                // initials or Khandaq Community's logo.
                AirAdapter.bindTile(tile, group, photos);
                return;
            }
            // No photo of a group this tile showed for another key loads into it now (rule 39 for one to join).
            ChatBubbleUiHelper.show_member_photo(tile, null);
            if (person && key != null)
            {
                tile.bind(AirTileView.Kind.PERSON, personName.isEmpty() ? title : personName, AirModel.Tone.index(key));
            }
            else if (member && key != null)
            {
                tile.bind(AirTileView.Kind.GROUP, title, AirModel.Tone.index(key));
                if (KhandaqCommunity.isCommunity(key))
                {
                    tile.showCommunityLogo(); // KHANDAQ (0.2.60)
                }
            }
            else
            {
                tile.bind(AirTileView.Kind.PENDING_GROUP, "", 0);
            }
        }

        final class Holder extends RecyclerView.ViewHolder
        {
            @Nullable
            final TextView title;
            final TextView note;
            final AirTileView tile;

            Holder(final View view)
            {
                super(view);
                note = view.findViewById(R.id.air_command_id_note);
                // What the join will do may take three lines in a long language.
                note.setMaxLines(3);
                title = titleNextTo(note);
                tile = view.findViewById(R.id.air_command_id_tile);
                AirUi.markAsButton(view);
                view.setOnClickListener(v -> {
                    if (key != null)
                    {
                        listener.onGroupKeyRow(key);
                    }
                });
            }
        }

        /** The title of air_command_id_row: the other text beside its note. */
        @Nullable
        private static TextView titleNextTo(final TextView note)
        {
            final ViewGroup texts = (ViewGroup) note.getParent();
            for (int i = 0; i < texts.getChildCount(); i++)
            {
                final View child = texts.getChildAt(i);
                if (child != note && child instanceof TextView)
                {
                    return (TextView) child;
                }
            }
            return null;
        }
    }
}
