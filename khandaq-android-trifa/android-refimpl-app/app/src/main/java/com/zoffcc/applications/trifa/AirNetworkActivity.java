package com.zoffcc.applications.trifa;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.widget.ImageViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, E4): the state of our own node in words, as AirNetworkController on iOS, opened from
 * the quiet line under the name on the Air screen. What the state means for messages, whether the phone
 * has internet and how the link goes, and a way to connect again. No addresses and no probe codes; the
 * technical log is one row further, for support, and "Copy diagnostics" puts the state as text on the clipboard
 * (NetworkDiagnosticsReport, RU 2026-11 C10). While Tox talks through a proxy, a row says which and whether it
 * answers (SocksProxy, C7). The screen follows the state while it is open.
 */
public final class AirNetworkActivity extends AirScreenActivity
{
    private static final String TAG = "AirNetworkActivity";
    /** How often the open screen reads the node again: the state has no broadcast of its own. */
    static final long POLL_MS = 1500L;
    /** How often the open screen asks the proxy again (C7): each time is one connection to it. */
    static final long PROXY_PROBE_MS = 10000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable()
    {
        @Override
        public void run()
        {
            refresh(true);
            showOwnNodes();
            handler.postDelayed(this, POLL_MS);
        }
    };
    private final Runnable probe = new Runnable()
    {
        @Override
        public void run()
        {
            probeProxy();
            handler.postDelayed(this, PROXY_PROBE_MS);
        }
    };

    /** The network's glyph on the hero disc, in the colour of the state (redesign v2, C11). */
    private ImageView glyph;
    private TextView title;
    private TextView meaning;
    private AirSettingRow internetRow;
    private AirSettingRow linkRow;
    private AirSettingRow proxyRow;
    /** KHANDAQ (task 45, rule 58): Bootstrap nodes, shown while the person's list holds a node. */
    private AirSettingRow ownNodesRow;
    private View reconnectSection;
    @Nullable
    private AirModel.NetworkState shown;
    /** KHANDAQ (NET-02): the line shown under the state while the network is held, 0 while it runs. */
    private int shownHeldLine = 0;
    /** A copy of the diagnostics is being read: a second tap meanwhile does nothing. Main thread only. */
    private boolean copying = false;
    /** A probe of the proxy is out: the next one waits for it. Main thread only. */
    private boolean probing = false;

    static void open(final Context context)
    {
        context.startActivity(new Intent(context, AirNetworkActivity.class));
    }

    @Override
    protected int screenTitle()
    {
        return R.string.air_settings_network;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        // KHANDAQ (redesign v2, C11): the kit's hero, the block of Settings > Network: the network's glyph on its disc
        // in the colour of the state (live, quiet, red without a network) where the dot stood, over the state's title
        // and its meaning, centred.
        final View hero = AirScreenKit.heroDisc(this, R.drawable.kq_ic_network);
        glyph = glyphIn(hero);
        title = AirScreenKit.pageTitle(this, "");
        meaning = AirScreenKit.pageBody(this, "");
        AirScreenKit.addSection(column, null, null, hero, title, meaning);

        internetRow = new AirSettingRow(this, getString(R.string.air_network_internet), false);
        linkRow = new AirSettingRow(this, getString(R.string.air_network_link), false);
        proxyRow = new AirSettingRow(this, getString(R.string.air_network_proxy), false);
        internetRow.setClickable(false);
        linkRow.setClickable(false);
        proxyRow.setClickable(false);
        ownNodesRow = new AirSettingRow(this, getString(R.string.air_own_nodes_title), true);
        ownNodesRow.setOnClickListener(v -> AirOwnNodesActivity.open(this));
        AirScreenKit.addSection(column, null, null,
                                AirScreenKit.plateOf(this, internetRow, linkRow, proxyRow, ownNodesRow));
        showOwnNodes();
        if (NetworkHold.held())
        {
            showHeldProxy();
        }
        else
        {
            showProxy(SocksProxy.inUse(), null);
        }

        final TextView reconnect = AirScreenKit.button(this, getString(R.string.air_network_reconnect), false);
        reconnect.setOnClickListener(v -> {
            TrifaToxService.requestManualReconnect();
            toast(R.string.air_network_reconnect_toast);
        });
        // The whole section goes while the button does not help, so no gap is left in its place.
        reconnectSection = AirScreenKit.addSection(column, null, null, AirScreenKit.leading(reconnect));

        final AirSettingRow log = new AirSettingRow(this, getString(R.string.air_network_log), true);
        log.setOnClickListener(v -> startActivity(new Intent(this, NetworkDiagnosticsActivity.class)));
        final AirSettingRow copy = new AirSettingRow(this, getString(R.string.about_copy_diagnostics), false);
        copy.setOnClickListener(v -> copyDiagnostics(copy));
        AirScreenKit.addSection(column, null, getString(R.string.air_network_log_note),
                                AirScreenKit.plateOf(this, log, copy));
        refresh(false);
    }

    /** The glyph of a hero disc (AirScreenKit.heroDisc), the one image in it. */
    @Nullable
    private static ImageView glyphIn(final View view)
    {
        if (view instanceof ImageView)
        {
            return (ImageView) view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final ImageView found = glyphIn(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        // Back from Bootstrap nodes: the row as the list is now.
        showOwnNodes();
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, POLL_MS);
        handler.removeCallbacks(probe);
        handler.post(probe);
    }

    @Override
    protected void onPause()
    {
        handler.removeCallbacks(poll);
        handler.removeCallbacks(probe);
        super.onPause();
    }

    /** C7: asks the proxy Tox talks through whether it takes us, off the main thread, one probe at a time. */
    private void probeProxy()
    {
        // KHANDAQ (NET-02): held, there is no proxy to ask, and nothing is sent.
        if (NetworkHold.held())
        {
            showHeldProxy();
            return;
        }
        final SocksProxy proxy = SocksProxy.inUse();
        if (proxy == null)
        {
            showProxy(null, null);
            return;
        }
        if (probing)
        {
            return;
        }
        probing = true;
        new Thread(() -> {
            final SocksProxy.Answer answer = proxy.probe(SocksProxy.PROBE_TIMEOUT_MS);
            handler.post(() -> {
                probing = false;
                if (!isDestroyed())
                {
                    showProxy(proxy, answer);
                }
            });
        }, "network-proxy-probe").start();
    }

    /**
     * KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 58): Bootstrap nodes while the person's list holds a node, with
     * the value of its row in Settings and, while it is due, the line of none answering under it.
     */
    private void showOwnNodes()
    {
        final boolean any = !OwnBootstrapNodesStore.nodes(PreferenceManager.getDefaultSharedPreferences(this))
                                                   .isEmpty();
        ownNodesRow.setVisibility(any ? View.VISIBLE : View.GONE);
        if (any)
        {
            final CharSequence[] now = AirOwnNodesActivity.rowNow(this);
            ownNodesRow.setValue(now[0]);
            ownNodesRow.detail(now[1]);
        }
    }

    /** C7: the proxy row: none hides it; the answer is null until the first probe is back. */
    private void showProxy(@Nullable final SocksProxy proxy, @Nullable final SocksProxy.Answer answer)
    {
        proxyRow.setVisibility(proxy == null ? View.GONE : View.VISIBLE);
        if (proxy == null)
        {
            return;
        }
        proxyRow.detail(getString(proxy.own ? R.string.air_network_proxy_own : R.string.air_network_proxy_tor));
        proxyRow.setValue(getString(answerText(answer)));
    }

    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rule 50): the own proxy this run of Tox holds its network for: the row of a proxy,
     * as it shows one that is used, with its words for one that cannot be.
     */
    private void showHeldProxy()
    {
        proxyRow.setVisibility(View.VISIBLE);
        proxyRow.detail(getString(R.string.air_network_proxy_own));
        proxyRow.setValue(getString(R.string.air_network_proxy_unusable));
    }

    /** C7: the proxy's answer in a word or two, as the other rows put their values. */
    static int answerText(@Nullable final SocksProxy.Answer answer)
    {
        if (answer == null)
        {
            return R.string.air_network_proxy_checking;
        }
        switch (answer)
        {
            case OK:
                return R.string.air_network_proxy_ok;
            case NONE:
                return R.string.air_network_proxy_none;
            case UNUSABLE:
            default:
                return R.string.air_network_proxy_unusable;
        }
    }

    /**
     * C10: reads the node off the main thread (its natives may wait for the tox thread), then puts the text on the
     * clipboard. Nothing is sent anywhere: the person pastes it where support asked for it.
     */
    private void copyDiagnostics(final View anchor)
    {
        if (copying)
        {
            return;
        }
        copying = true;
        final Context app = getApplicationContext();
        new Thread(() -> {
            String text = null;
            try
            {
                text = NetworkDiagnosticsCollector.report(app);
            }
            catch (RuntimeException e)
            {
                Log.w(TAG, "copyDiagnostics:EE:" + e.getMessage());
            }
            final String report = text;
            handler.post(() -> {
                copying = false;
                if (report != null)
                {
                    putOnClipboard(anchor, report);
                }
            });
        }, "network-diagnostics").start();
    }

    private void putOnClipboard(final View anchor, final String report)
    {
        final ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null)
        {
            return;
        }
        try
        {
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.about_copy_diagnostics), report));
        }
        catch (RuntimeException e)
        {
            // The clipboard refused the text: it keeps what it had.
            Log.w(TAG, "putOnClipboard:EE:" + e.getMessage());
            return;
        }
        final String done = getString(R.string.about_copy_diagnostics_done);
        // From Android 13 the system shows its own "copied" confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && anchor.isAttachedToWindow())
        {
            AirToast.show(anchor, done);
        }
        else
        {
            anchor.announceForAccessibility(done);
        }
    }

    /**
     * The state now, as this screen and the Connection row of Settings read it, and with them every reader of our own
     * node, the sends that wait for it too (NET-01). KHANDAQ (Android NET-09, docs/NETWORK.md rule 69): connecting
     * while the check of a return of battery saving holds it (ReturnCheck).
     */
    static AirModel.NetworkState stateNow()
    {
        return ReturnCheck.SHARED.ownNode(AirModel.NetworkState.from(TRIFAGlobals.global_self_connection_status,
                                                                     TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY,
                                                                     NetworkConnectivityMonitor.defaultNetworkLost(),
                                                                     RestrictedNetworkMode.MODE.restricted()),
                                          SystemClock.elapsedRealtime());
    }

    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rule 50): while this run of Tox holds its network, the line under the state from
     * the own proxy's fields as they are stored now (SocksProxy.heldLine); 0 while the network runs.
     */
    private int heldLineNow()
    {
        if (!NetworkHold.held())
        {
            return 0;
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        return SocksProxy.heldLine(prefs.getBoolean(SocksProxy.PREF_OWN_ENABLED, false),
                                   prefs.getString(SocksProxy.PREF_OWN_HOST, ""),
                                   prefs.getString(SocksProxy.PREF_OWN_PORT, SocksProxy.DEFAULT_OWN_PORT));
    }

    /** The value of the Link row: "Direct", "Via a relay", or "Not yet" while the node is not linked. */
    static int linkOf(final AirModel.NetworkState state)
    {
        switch (state)
        {
            case DIRECT:
                return R.string.air_network_link_direct;
            case RELAY:
                return R.string.air_network_link_relay;
            case OFFLINE:
            case RESTRICTED:
            case CONNECTING:
            default:
                return R.string.air_network_link_none;
        }
    }

    /** The state in two or three words: "Online, direct", "Connecting", "No network". */
    static int titleOf(final AirModel.NetworkState state)
    {
        switch (state)
        {
            case DIRECT:
                return R.string.air_network_title_direct;
            case RELAY:
                return R.string.air_network_title_relay;
            case OFFLINE:
                return R.string.air_network_title_offline;
            case RESTRICTED:
                return R.string.air_network_title_restricted;
            case CONNECTING:
            default:
                return R.string.air_network_title_connecting;
        }
    }

    /** Shows the state now; a change cross-fades the words while the dot stays where it is. */
    private void refresh(final boolean animated)
    {
        final AirModel.NetworkState next = stateNow();
        final int heldLine = heldLineNow();
        if (next == shown && heldLine == shownHeldLine)
        {
            return;
        }
        shown = next;
        shownHeldLine = heldLine;
        final int titleRes = titleOf(next);
        final int linkRes = linkOf(next);
        final int meaningRes;
        switch (next)
        {
            case DIRECT:
                meaningRes = R.string.air_network_meaning_direct;
                break;
            case RELAY:
                meaningRes = R.string.air_network_meaning_relay;
                break;
            case OFFLINE:
                meaningRes = R.string.air_network_meaning_offline;
                break;
            case RESTRICTED:
                // C5: the one hint of the episode, for as long as it lasts.
                meaningRes = R.string.air_network_meaning_restricted;
                break;
            case CONNECTING:
            default:
                meaningRes = R.string.air_network_meaning_connecting;
                break;
        }
        final boolean alarm = next == AirModel.NetworkState.OFFLINE;
        final boolean live = next == AirModel.NetworkState.DIRECT || next == AirModel.NetworkState.RELAY;
        if (glyph != null)
        {
            ImageViewCompat.setImageTintList(glyph, ColorStateList.valueOf(
                    AirUi.color(this, alarm ? R.color.kq_danger : (live ? R.color.kq_live : R.color.kq_ink_3))));
        }
        final Runnable apply = () -> {
            title.setText(titleRes);
            title.setTextColor(AirUi.color(this, alarm ? R.color.kq_danger : R.color.kq_ink));
            // KHANDAQ (NET-02, docs/NETWORK.md rule 50): held, the line says what the proxy's fields lack, in their
            // words, as the desktop's does, not that the app is looking for the network.
            meaning.setText(heldLine != 0 ? heldLine : meaningRes);
            internetRow.setValue(getString(alarm ? R.string.air_network_internet_no : R.string.air_network_internet_yes));
            linkRow.setValue(getString(linkRes));
            // "Connect again" helps only while the phone has internet and the node has not found the network; on a
            // restricted one it also brings the passes back to full speed.
            // Held (NET-02), it would do nothing: no pass runs.
            reconnectSection.setVisibility(heldLine == 0 && (next == AirModel.NetworkState.CONNECTING
                                           || next == AirModel.NetworkState.RESTRICTED) ? View.VISIBLE : View.GONE);
        };
        if (!animated || AirUi.reducedMotion())
        {
            apply.run();
            return;
        }
        final long half = getResources().getInteger(android.R.integer.config_shortAnimTime) / 2;
        column.animate().cancel();
        column.animate().alpha(0.4f).setDuration(half).withEndAction(() -> {
            apply.run();
            column.animate().alpha(1f).setDuration(half).start();
        }).start();
    }
}
