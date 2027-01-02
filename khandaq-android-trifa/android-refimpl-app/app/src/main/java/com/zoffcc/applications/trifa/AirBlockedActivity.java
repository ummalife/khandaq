package com.zoffcc.applications.trifa;

import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import java.util.List;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, block): Settings > Privacy > Blocked, as AirBlockedKeysController on iOS. Every
 * blocked key in groups of four, oldest first, each with Unblock. Unblocking only lets requests from the
 * key show again; the contact itself comes back with a new request (design/DESIGN.md, "Block, on every
 * client").
 */
public final class AirBlockedActivity extends AirScreenActivity
        implements AirBlockList.Listener, AirBlockList.SnapshotCallback
{
    private boolean destroyed = false;
    /** KHANDAQ (CNT-04): the list the screen shows; null until it shows one. */
    private List<AirBlockList.Entry> shown = null;

    @Override
    protected int screenTitle()
    {
        return R.string.air_blocked_title;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        AirBlockList.addListener(this);
        // KHANDAQ (CNT-04): the list kept, when it is of the open profile, is on the first draw; the answer of the read
        // on the writer thread comes after that draw.
        final List<AirBlockList.Entry> cached = AirBlockList.cached();
        if (cached != null)
        {
            onAirBlockListSnapshot(cached);
        }
        AirBlockList.snapshotAsync(this);
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        AirBlockList.removeListener(this);
        super.onDestroy();
    }

    @Override
    public void onAirBlockListChanged()
    {
        AirBlockList.snapshotAsync(this);
    }

    @Override
    public void onAirBlockListSnapshot(final List<AirBlockList.Entry> entries)
    {
        // KHANDAQ (CNT-04): a read of the keys shown, in their order, leaves the screen as it is.
        if (destroyed || AirBlockList.sameKeys(entries, shown))
        {
            return;
        }
        shown = entries;
        column.removeAllViews();
        if (entries.isEmpty())
        {
            // KHANDAQ (redesign v2, C11; as iOS): the kit's empty state, the ban sign on its hero tile over the words.
            final int side = getResources().getDimensionPixelSize(R.dimen.kq_size_hero_tile);
            final android.view.View tile = AirScreenKit.centred(
                    AirScreenKit.heroTile(this, R.drawable.kq_ic_ban, R.color.kq_sunken, R.color.kq_accent), side, side);
            AirScreenKit.addSection(column, null, null, tile,
                                    AirScreenKit.pageBody(this, getString(R.string.air_blocked_empty)));
            return;
        }
        // KHANDAQ (redesign v2, C11): the kit's cards, then what blocking does as the note under them.
        final android.view.View[] cards = new android.view.View[entries.size()];
        for (int i = 0; i < entries.size(); i++)
        {
            cards[i] = card(entries.get(i).publicKey);
        }
        AirScreenKit.addSection(column, null, getString(R.string.air_blocked_note), cards);
    }

    /**
     * One key as the kit's card: the Key title over the key in mono groups of four, left to right in every language
     * and wrapping at the card's width (AirScreenKit.idCard), then Unblock in the middle in the action colour.
     */
    private LinearLayout card(final String publicKey)
    {
        final LinearLayout card = AirScreenKit.idCard(this, getString(R.string.air_dossier_key_title), publicKey);
        final AirGlyphButton unblock = AirScreenKit.linkButton(this, getString(R.string.air_blocked_unblock),
                                                               R.drawable.kq_ic_lock_open);
        unblock.setOnClickListener(v -> {
            // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): a list that does not read, read again now, is said so.
            final AirBlockList.Unblocked done = AirBlockList.unblockByThePerson(publicKey);
            if (done == AirBlockList.Unblocked.TAKEN_OFF)
            {
                toast(R.string.air_blocked_unblocked);
            }
            else if (done == AirBlockList.Unblocked.NOT_READ)
            {
                toast(R.string.add_friend_failed_not_ready);
            }
        });
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        card.addView(unblock, params);
        return card;
    }
}
