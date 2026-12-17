package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.preference.PreferenceManager;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (redesign stage 4, E19): "Your ID is ready", the third step of first launch, as
 * AirIdReadyController on iOS. It stands over Air while Tox comes up with the new profile: the QR code,
 * the ID in its three parts whose groups come in one after another (at once with reduced motion or
 * TalkBack), Share, and Add the first person, which opens Air with the command line in focus.
 * <p>
 * KHANDAQ (links, task 11): the QR code and Share carry our link (docs/LINKS.md §5), and "Have an invitation link?"
 * takes one from the clipboard, read only on that tap (§9.2): the person's card opens over Air once this page closes.
 * While the page is up or due, a waiting link does not open over it ({@link #holdsLinks}).
 */
public class AirIdReadyActivity extends AirScreenActivity implements AirBand.NoBand
{
    private static final String TAG = "trifa.AirIdReady";
    private static final long POLL_MS = 250;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<View> groups = new ArrayList<>();
    private ImageView qr;
    private TextView name;
    private FrameLayout idHolder;
    private TextView waiting;
    private View share;
    private View copy;
    private TextView paste;
    @Nullable
    private String shownId;
    private boolean destroyed;
    /** The page is on screen (or about to be): a waiting link is not opened over it. */
    private static volatile boolean showing;

    private final Runnable poll = new Runnable()
    {
        @Override
        public void run()
        {
            if (destroyed)
            {
                return;
            }
            final String id = idNow();
            if (id != null && id.length() >= ToxSaveSummary.ID_HEX_LENGTH)
            {
                bind(id, true);
            }
            else
            {
                main.postDelayed(this, POLL_MS);
            }
        }
    };

    /** How long the page asks for the name at most each time it is shown: 40 times 250 ms, 10 seconds. */
    private static final int NAME_POLLS = 40;
    /** The times the page may still ask for the name; while stopped it does not ask. */
    private int namePollsLeft = 0;

    /**
     * The name comes to Tox with the new profile, at times a moment after its ID: until then the page asks again,
     * for 10 seconds at most while it is shown, and the code takes the name once it is there, as the You screen's
     * does (W1: the name under the code was missing). Without a name the page stays as it was: the code and the ID.
     */
    private final Runnable namePoll = new Runnable()
    {
        @Override
        public void run()
        {
            if (destroyed)
            {
                return;
            }
            if (hasName())
            {
                showName();
                if (shownId != null)
                {
                    drawQr(shownId);
                }
            }
            else if (--namePollsLeft > 0)
            {
                main.postDelayed(this, POLL_MS);
            }
        }
    };

    /** Asks for the name again, from a full allowance, when the ID is shown and the name is not. */
    private void askForName()
    {
        main.removeCallbacks(namePoll);
        if (shownId != null && !hasName())
        {
            namePollsLeft = NAME_POLLS;
            main.postDelayed(namePoll, POLL_MS);
        }
    }

    /**
     * Opens the page once after a new profile was made on first launch (AirFirstLaunchActivity). True when
     * it opens now, so nothing else (the battery question) comes up over it.
     */
    static boolean openIfPending(final Activity activity)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        if (!prefs.getBoolean(AirFirstLaunchActivity.PREF_ID_PENDING, false))
        {
            return false;
        }
        showing = true;
        prefs.edit().remove(AirFirstLaunchActivity.PREF_ID_PENDING).apply();
        activity.startActivity(new Intent(activity, AirIdReadyActivity.class));
        return true;
    }

    /** KHANDAQ (links, task 11): the page is up or due, so a waiting link waits until it closes (LinkRouter). */
    static boolean holdsLinks(final Context context)
    {
        return showing || PreferenceManager.getDefaultSharedPreferences(context)
                                           .getBoolean(AirFirstLaunchActivity.PREF_ID_PENDING, false);
    }

    /**
     * "Paste an invitation link": the first link in the pasted text (find_link) waits as pending for the main screen,
     * which opens its card once this page closes. Returns the result: ok when kept, else why not.
     */
    static KhandaqLink.Result keepInvitation(final Context context, @Nullable final CharSequence pasted,
                                             final long nowSeconds)
    {
        final KhandaqLink.Result found = KhandaqLink.findLink(pasted == null ? null : pasted.toString());
        if (found.ok)
        {
            PendingLinkStore.store(context, found.canonical, nowSeconds);
        }
        return found;
    }

    @Override
    protected int screenTitle()
    {
        return R.string.air_first_id_title;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        showing = true;
        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null)
        {
            // As on iOS there is no way back to the password page: the profile is made. Redesign v2: the bar says
            // the page's title, and Done at its end leaves the page as Back does.
            actionBar.setDisplayHomeAsUpEnabled(false);
            actionBar.setTitle(R.string.air_first_id_title);
        }
        barLink(R.string.air_nc_done, () -> getOnBackPressedDispatcher().onBackPressed());
        final Resources res = getResources();

        // The QR code: dark modules on white in both themes, the kit's size at most, as on iOS.
        qr = new ImageView(this);
        qr.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qr.setContentDescription(getString(R.string.air_you_qr) + ". " + getString(R.string.air_you_qr_hint));
        final QrSquare card = new QrSquare(this, res.getDimensionPixelSize(R.dimen.kq_size_qr_page));
        final GradientDrawable plate = new GradientDrawable();
        plate.setColor(AirUi.color(this, R.color.kq_fixed_white));
        plate.setCornerRadius(res.getDimension(R.dimen.kq_radius_card));
        card.setBackground(plate);
        final int cardPad = res.getDimensionPixelSize(R.dimen.kq_space_8);
        card.setPadding(cardPad, cardPad, cardPad, cardPad);
        card.addView(qr, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                      ViewGroup.LayoutParams.MATCH_PARENT));
        final LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                   ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.gravity = Gravity.CENTER_HORIZONTAL;
        cardParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_8);
        column.addView(card, cardParams);

        // Whose ID it is, under the code, and what to do with it.
        name = AirScreenKit.pageTitle(this, "");
        name.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        column.addView(name, spaced(R.dimen.kq_space_16));
        showName();
        column.addView(AirScreenKit.pageBody(this, getString(R.string.air_first_id_body)), spaced(R.dimen.kq_space_8));

        // The ID; until Tox is up with the new profile there is none, and the page says so.
        idHolder = new FrameLayout(this);
        waiting = AirScreenKit.note(this, getString(R.string.myid_not_ready));
        waiting.setGravity(Gravity.CENTER_HORIZONTAL);
        idHolder.addView(waiting, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                               ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(idHolder, spaced(R.dimen.kq_space_24));

        share = AirScreenKit.softButton(this, getString(R.string.air_first_share), R.drawable.kq_ic_share, false);
        share.setOnClickListener(v -> share());
        share.setEnabled(false);
        copy = AirScreenKit.softButton(this, getString(R.string.air_you_copy), R.drawable.kq_ic_copy, false);
        copy.setOnClickListener(v -> copyId());
        copy.setEnabled(false);
        column.addView(AirScreenKit.buttonRow(this, share, copy), spaced(R.dimen.kq_space_12));

        // KHANDAQ (links, task 11): an invitation link the page or a message gave; nothing is read before the tap.
        column.addView(AirScreenKit.pageBody(this, getString(R.string.link_paste_question)),
                       spaced(R.dimen.kq_space_24));
        paste = AirScreenKit.linkButton(this, getString(R.string.link_paste_button), R.drawable.kq_ic_link);
        paste.setOnClickListener(v -> pasteInvitation());
        column.addView(paste, spaced(R.dimen.kq_space_4));

        new AirStepKit.MainBar(this, getString(R.string.air_first_add_person), R.drawable.kq_ic_user_round_plus,
                               this::addFirstPerson);

        final String id = idNow();
        if (id != null && id.length() >= ToxSaveSummary.ID_HEX_LENGTH)
        {
            bind(id, savedInstanceState == null);
        }
        else
        {
            main.postDelayed(poll, POLL_MS);
        }
    }

    @Override
    protected void onStart()
    {
        super.onStart();
        askForName();
    }

    @Override
    protected void onStop()
    {
        main.removeCallbacks(namePoll);
        super.onStop();
    }

    @Override
    protected void onPause()
    {
        super.onPause();
        if (isFinishing())
        {
            // Before Air resumes under the page: the link it waits with opens then.
            showing = false;
        }
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        if (!isChangingConfigurations())
        {
            showing = false;
        }
        super.onDestroy();
    }

    @Nullable
    private static String idNow()
    {
        if (!TrifaToxService.is_tox_started || TrifaToxService.manually_logged_out)
        {
            return null;
        }
        return MainActivity.get_my_toxid();
    }

    private void bind(final String toxId, final boolean animate)
    {
        final String id = toxId.substring(0, ToxSaveSummary.ID_HEX_LENGTH).toUpperCase(java.util.Locale.ROOT);
        if (id.equals(shownId))
        {
            return;
        }
        shownId = id;
        drawQr(id);
        groups.clear();
        idHolder.removeAllViews();
        // Redesign v2 (W1): the card's title is the kit's "ID".
        idHolder.addView(AirStepKit.idCard(this, getString(R.string.air_id_card_title), id, groups),
                         new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                      ViewGroup.LayoutParams.WRAP_CONTENT));
        share.setEnabled(true);
        copy.setEnabled(true);
        showName();
        askForName();
        AirStepKit.assemble(groups, animate);
    }

    /** The code of our link, with the name it holds now. */
    private void drawQr(final String id)
    {
        Bitmap bitmap = null;
        try
        {
            // The same content as the You screen: our link, in which every older scanner still finds the ID.
            bitmap = ProfileContentFragment.encodeAsBitmap(OwnLink.of(id, TRIFAGlobals.global_my_name));
        }
        catch (Exception e)
        {
            Log.i(TAG, "qr:EE:" + e.getMessage());
        }
        if (bitmap != null)
        {
            final BitmapDrawable drawable = new BitmapDrawable(getResources(), bitmap);
            drawable.setFilterBitmap(false);
            drawable.setAntiAlias(false);
            qr.setImageDrawable(drawable);
        }
    }

    private static boolean hasName()
    {
        final String own = TRIFAGlobals.global_my_name;
        return own != null && !own.trim().isEmpty();
    }

    /** The profile's name over the ID, once Tox holds it; none until then. */
    private void showName()
    {
        final String own = TRIFAGlobals.global_my_name;
        name.setText(own);
        name.setVisibility(own == null || own.trim().isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** Copy ID: the ID as Copy ID of You copies it, once Tox holds it. */
    private void copyId()
    {
        final String id = shownId == null ? null : idNow();
        if (id == null)
        {
            return;
        }
        try
        {
            final ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null)
            {
                return;
            }
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.profile_label_myid), id));
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "copy:EE:" + e.getClass().getSimpleName());
            return;
        }
        // Android 13 and later show their own note of a copy; before, the page says it.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        {
            AirToast.show(findViewById(R.id.air_screen_root), getString(R.string.air_you_copied));
        }
        else
        {
            copy.announceForAccessibility(getString(R.string.air_you_copied));
        }
    }

    private LinearLayout.LayoutParams spaced(final int topDimen)
    {
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = getResources().getDimensionPixelSize(topDimen);
        return params;
    }

    private void share()
    {
        final String id = shownId;
        if (id == null)
        {
            return;
        }
        final String link = OwnLink.of(id, TRIFAGlobals.global_my_name);
        if (link == null)
        {
            return;
        }
        final Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, OwnLink.shareText(this, link));
        try
        {
            startActivity(Intent.createChooser(send, getString(R.string.air_first_share)));
        }
        catch (android.content.ActivityNotFoundException e)
        {
            Log.i(TAG, "share:EE:" + e.getMessage());
        }
    }

    /** The tap on Paste: the clipboard is read now, and only now. */
    private void pasteInvitation()
    {
        CharSequence text = null;
        try
        {
            final ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            final ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0)
            {
                text = clip.getItemAt(0).coerceToText(this);
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "paste:EE:" + e.getClass().getSimpleName());
        }
        final KhandaqLink.Result found = keepInvitation(this, text, System.currentTimeMillis() / 1000L);
        if (found.ok)
        {
            finish();
            return;
        }
        AirUi.sayUnder(paste, getString(LinkCardActivity.errorText(found.message())), true);
    }

    private void addFirstPerson()
    {
        AirFragment.focusCommandOnResume = true;
        finish();
    }

    /** The QR card: a square as wide as its place, and no wider than the kit's (kq_size_qr_page). */
    @SuppressLint("ViewConstructor")
    private static final class QrSquare extends FrameLayout
    {
        private final int maxSide;

        QrSquare(final Context context, final int maxSide)
        {
            super(context);
            this.maxSide = maxSide;
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int available = MeasureSpec.getSize(widthMeasureSpec);
            final boolean free = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED;
            final int side = free ? maxSide : Math.min(available, maxSide);
            final int exact = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY);
            super.onMeasure(exact, exact);
        }
    }
}
