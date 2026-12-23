package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.widget.SwitchCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 53, 54 and 58): Settings > Network > Bootstrap nodes. The note
 * over the list; Only my nodes with its line, shown while the list holds a node; the nodes, each with its state under
 * it, and Add a node under them, which says the limit while the list holds 8. A node opens its page
 * (AirOwnNodeActivity). The states follow the passes while the screen is open.
 */
public final class AirOwnNodesActivity extends AirScreenActivity
{
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable()
    {
        @Override
        public void run()
        {
            // toxcore's relay report read again on the tox thread; the states come from it on the next turn.
            TrifaToxService.own_nodes_look();
            showStates();
            handler.postDelayed(this, AirNetworkActivity.POLL_MS);
        }
    };

    private SharedPreferences settings;
    private View onlyMineSection;
    private SwitchCompat onlyMineSwitch;
    /** The switch is being set from the stored value: its listener stores nothing. */
    private boolean settingSwitch;
    private LinearLayout nodesPlate;
    private AirSettingRow addRow;
    private TextView fullLine;
    private final List<AirSettingRow> nodeRows = new ArrayList<>();
    /** The nodes the rows show; null until the first showing. */
    @Nullable
    private List<OwnBootstrapNodes.Node> shown;

    static void open(final Context context)
    {
        context.startActivity(new Intent(context, AirOwnNodesActivity.class));
    }

    @Override
    protected int screenTitle()
    {
        return R.string.air_own_nodes_title;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        settings = PreferenceManager.getDefaultSharedPreferences(this);

        AirScreenKit.addSection(column, null, null, AirScreenKit.body(this, getString(R.string.air_own_nodes_note)));

        final AirSettingRow onlyMine = new AirSettingRow(this, getString(R.string.air_own_nodes_only_mine), false);
        onlyMineSwitch = onlyMine.withSwitch(false, (button, checked) -> {
            if (!settingSwitch)
            {
                OwnBootstrapNodesStore.setOnlyMine(settings, checked);
                showStates();
            }
        });
        onlyMineSection = AirScreenKit.addSection(column, null, getString(R.string.air_own_nodes_only_mine_line),
                                                  AirScreenKit.plateOf(this, onlyMine));

        nodesPlate = AirScreenKit.plate(this);
        addRow = new AirSettingRow(this, getString(R.string.air_own_nodes_add), true).icon(R.drawable.kq_ic_plus);
        addRow.setOnClickListener(v -> {
            if (shown != null && shown.size() < OwnBootstrapNodes.MAX_NODES)
            {
                startActivity(AirOwnNodeActivity.toAdd(this));
            }
        });
        fullLine = AirScreenKit.note(this, getString(R.string.air_own_nodes_full));
        AirScreenKit.addSection(column, null, null, nodesPlate, fullLine);
        showList();
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        // Back from a node's page: the list as it is now.
        showList();
        handler.removeCallbacks(poll);
        handler.post(poll);
    }

    @Override
    protected void onPause()
    {
        handler.removeCallbacks(poll);
        super.onPause();
    }

    /** The list, the switch and Add a node as stored; the rows of the nodes made again only when the list changed. */
    private void showList()
    {
        final List<OwnBootstrapNodes.Node> nodes = OwnBootstrapNodesStore.nodes(settings);
        if (!nodes.equals(shown))
        {
            shown = nodes;
            nodesPlate.removeAllViews();
            nodeRows.clear();
            for (int i = 0; i < nodes.size(); i++)
            {
                final int index = i;
                final OwnBootstrapNodes.Node n = nodes.get(i);
                final AirSettingRow row = new AirSettingRow(this, title(n), true);
                row.setOnClickListener(v -> startActivity(AirOwnNodeActivity.toEdit(this, index, n)));
                nodeRows.add(row);
                nodesPlate.addView(row, AirScreenKit.matchWidth());
            }
            nodesPlate.addView(addRow, AirScreenKit.matchWidth());
        }
        // Rule 54: shown only while the list holds a node.
        onlyMineSection.setVisibility(nodes.isEmpty() ? View.GONE : View.VISIBLE);
        settingSwitch = true;
        onlyMineSwitch.setChecked(OwnBootstrapNodesStore.onlyMine(settings));
        settingSwitch = false;
        // A full list: Add a node in the quiet ink, taking no taps, and why under it (rule 53).
        final boolean full = nodes.size() >= OwnBootstrapNodes.MAX_NODES;
        SettingsActivity.GeneralPreferenceFragment.showEnabled(addRow, !full);
        fullLine.setVisibility(full ? View.VISIBLE : View.GONE);
        showStates();
    }

    /** A node as its row and its page name it: its address and port, left to right in every language. */
    static String title(final OwnBootstrapNodes.Node node)
    {
        return NameRules.LRI + BootstrapPlanner.address(node.address, node.port) + NameRules.PDI;
    }

    /** Rule 58: under each node its state, as the passes saw it. */
    private void showStates()
    {
        if (shown == null || shown.isEmpty())
        {
            return;
        }
        final List<OwnBootstrapNodes.State> states = TrifaToxService.own_node_states(shown);
        for (int i = 0; i < nodeRows.size() && i < states.size(); i++)
        {
            nodeRows.get(i).detail(getString(stateWords(states.get(i))));
        }
    }

    /** The words of a node's state (tools/settings/settings_words.json, network.own_nodes.state.*). */
    @StringRes
    static int stateWords(final OwnBootstrapNodes.State state)
    {
        switch (state)
        {
            case CONNECTED:
                return R.string.air_own_nodes_state_connected;
            case NO_ANSWER:
                return R.string.air_own_nodes_state_no_answer;
            case NAME_NOT_FOUND:
                return R.string.air_own_nodes_state_name_not_found;
            case USED_FOR_UDP:
                return R.string.air_own_nodes_state_udp;
            case IPV6_OFF:
                return R.string.air_own_nodes_state_ipv6_off;
            case NAME_THROUGH_PROXY:
                return R.string.air_own_nodes_state_name_proxy;
            case TRYING:
            default:
                return R.string.air_own_nodes_state_trying;
        }
    }

    /** The value of the row Bootstrap nodes (network.own_nodes.value.*). */
    @StringRes
    static int rowWords(final OwnBootstrapNodes.Row row)
    {
        switch (row)
        {
            case YOURS_FIRST:
                return R.string.air_own_nodes_value_yours_first;
            case YOURS_ONLY:
                return R.string.air_own_nodes_value_yours_only;
            case BUILT_IN:
            default:
                return R.string.air_own_nodes_value_built_in;
        }
    }

    /**
     * The value of the row Bootstrap nodes and the line under it, for Settings > Network and the network screen: the
     * line of none answering while it is due (rule 58), else null.
     */
    static CharSequence[] rowNow(final Context context)
    {
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
        final List<OwnBootstrapNodes.Node> nodes = OwnBootstrapNodesStore.nodes(settings);
        final boolean onlyMine = OwnBootstrapNodesStore.onlyMine(settings);
        final CharSequence value = context.getString(rowWords(OwnBootstrapNodes.rowOf(nodes.size(), onlyMine)));
        final CharSequence line = TrifaToxService.own_nodes_none_answer(onlyMine,
                                                                         TrifaToxService.own_node_states(nodes))
                                  ? context.getString(R.string.air_own_nodes_none_answers) : null;
        return new CharSequence[]{value, line};
    }
}
