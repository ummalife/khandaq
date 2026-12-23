package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.ActionBar;
import androidx.core.widget.TextViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 53 and 54): the page of one of the person's own bootstrap nodes, a
 * new one or one of the list. Its four fields, the words of a refusal under each field at fault; Save on the bar above
 * the keyboard, with the words of a node already in the list or of a full list under it; for a node of the list,
 * Delete, which asks first, and asks its own question for the last node while Only my nodes is on.
 */
public final class AirOwnNodeActivity extends AirScreenActivity
{
    private static final String EXTRA_INDEX = "khandaq.own_node.index";
    /** The node as the list showed it: a list of one node, in the list's JSON. None for a new node. */
    private static final String EXTRA_NODE = "khandaq.own_node.node";

    private SharedPreferences settings;
    /** The node of the list this page changes; null for a new node. */
    @Nullable
    private OwnBootstrapNodes.Node editing;
    private int index = -1;
    private Field address;
    private Field port;
    private Field key;
    private Field tcpPort;
    private AirStepKit.MainBar bar;

    /** A field under its label, and under it the line of its refusal, gone until something is refused. */
    private static final class Field
    {
        final AirStepKit.LineField line;
        final TextView refusal;

        Field(final AirStepKit.LineField line, final TextView refusal)
        {
            this.line = line;
            this.refusal = refusal;
        }

        String text()
        {
            return line.text();
        }
    }

    static Intent toAdd(final Context context)
    {
        return new Intent(context, AirOwnNodeActivity.class);
    }

    static Intent toEdit(final Context context, final int index, final OwnBootstrapNodes.Node node)
    {
        return new Intent(context, AirOwnNodeActivity.class).putExtra(EXTRA_INDEX, index).putExtra(
                EXTRA_NODE, OwnBootstrapNodes.toJson(Collections.singletonList(node)));
    }

    @Override
    protected int screenTitle()
    {
        return R.string.air_own_nodes_add;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        settings = PreferenceManager.getDefaultSharedPreferences(this);
        final List<OwnBootstrapNodes.Node> given = OwnBootstrapNodes.fromJson(getIntent().getStringExtra(EXTRA_NODE));
        editing = given.isEmpty() ? null : given.get(0);
        index = editing == null ? -1 : getIntent().getIntExtra(EXTRA_INDEX, -1);
        final ActionBar actionBar = getSupportActionBar();
        if (editing != null && actionBar != null)
        {
            actionBar.setTitle(AirOwnNodesActivity.title(editing));
        }

        address = field(R.string.air_own_nodes_address, R.string.air_own_nodes_address_hint,
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        port = field(R.string.air_own_nodes_port, 0, InputType.TYPE_CLASS_NUMBER);
        // Visible-password text keeps the keyboard from suggesting words in a key, as Join a group's.
        key = field(R.string.air_own_nodes_key, R.string.air_own_nodes_key_hint,
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        final EditText keyEdit = key.line.edit;
        TextViewCompat.setTextAppearance(keyEdit, R.style.TextAppearance_KQ_MonoEntry);
        keyEdit.setTextColor(AirUi.color(this, R.color.kq_ink));
        // The whole key in sight, over as many lines as it takes; Enter still moves on.
        keyEdit.setHorizontallyScrolling(false);
        keyEdit.setMaxLines(4);
        tcpPort = field(R.string.air_own_nodes_tcp_port, R.string.air_own_nodes_tcp_port_hint,
                        InputType.TYPE_CLASS_NUMBER);

        bar = new AirStepKit.MainBar(this, getString(R.string.air_tray_save), 0, this::save);
        AirStepKit.chain(address.line.edit, port.line.edit, this::save);
        AirStepKit.chain(port.line.edit, keyEdit, this::save);
        AirStepKit.chain(keyEdit, tcpPort.line.edit, this::save);
        AirStepKit.chain(tcpPort.line.edit, null, this::save);

        if (editing != null)
        {
            address.line.edit.setText(editing.address);
            port.line.edit.setText(String.valueOf(editing.port));
            keyEdit.setText(editing.key);
            tcpPort.line.edit.setText(editing.tcpPort == 0 ? "" : String.valueOf(editing.tcpPort));
            final AirSettingRow delete = new AirSettingRow(this, getString(R.string.layout___delete), false)
                    .danger().icon(R.drawable.kq_ic_trash_2);
            delete.setOnClickListener(v -> askDelete());
            AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, delete));
        }
        // Typing takes away what was refused, under the field and under Save.
        for (final Field f : new Field[]{address, port, key, tcpPort})
        {
            f.line.edit.addTextChangedListener(new TextWatcher()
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
                    AirUi.endLine(f.refusal);
                    bar.setWaiting(null);
                }
            });
        }
        if (editing == null)
        {
            AirStepKit.showKeyboard(address.line.edit);
        }
    }

    /** A field of the page in a section of its own: its label, the field, the line of its refusal. */
    private Field field(@StringRes final int label, @StringRes final int hint, final int inputType)
    {
        final AirStepKit.LineField line = new AirStepKit.LineField(this, hint == 0 ? null : getString(hint), false)
                .pageLook(0);
        final EditText edit = line.edit;
        edit.setInputType(inputType);
        // An address, a port and a key are written left to right in every language, as a password.
        edit.setTextDirection(View.TEXT_DIRECTION_LTR);
        final TextView refusal = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_danger);
        refusal.setVisibility(View.GONE);
        AirScreenKit.addSection(column, null, null, AirScreenKit.fieldLabel(this, getString(label), edit), line,
                                refusal);
        return new Field(line, refusal);
    }

    /** Rule 53: the node as typed goes into the list, or the words of what was refused stand where it was. */
    private void save()
    {
        final OwnBootstrapNodes.Typed typed = OwnBootstrapNodes.nodeOf(
                address.text(), port.text(), key.text(), tcpPort.text(),
                settings.getBoolean(SocksProxy.PREF_OWN_ENABLED, false));
        if (typed.node == null)
        {
            Field first = null;
            for (final OwnBootstrapNodes.Refusal r : typed.refused)
            {
                final Field at = fieldOf(r);
                AirUi.sayOnLine(at.refusal, getString(wordsOf(r)), true);
                if (first == null)
                {
                    first = at;
                }
            }
            if (first != null)
            {
                first.line.edit.requestFocus();
            }
            return;
        }
        final List<OwnBootstrapNodes.Node> nodes = OwnBootstrapNodesStore.nodes(settings);
        final OwnBootstrapNodes.Put put = OwnBootstrapNodes.put(nodes, typed.node, where(nodes));
        if (put.list == null)
        {
            bar.sayFailure(getString(wordsOf(put.refused)));
            return;
        }
        OwnBootstrapNodesStore.save(settings, put.list, OwnBootstrapNodesStore.onlyMine(settings));
        finish();
    }

    /** Delete asks first; the list is read again when the verb is tapped. */
    private void askDelete()
    {
        final List<OwnBootstrapNodes.Node> nodes = OwnBootstrapNodesStore.nodes(settings);
        final int at = where(nodes);
        if (at < 0)
        {
            finish();
            return;
        }
        final OwnBootstrapNodes.Deleted asked = OwnBootstrapNodes.delete(
                nodes, OwnBootstrapNodesStore.onlyMine(settings), at);
        final int question = asked.asks == OwnBootstrapNodes.Question.DELETE_LAST
                             ? R.string.air_own_nodes_delete_last_question : R.string.air_own_nodes_delete_question;
        AirQuestion.ask(this, getString(question), null, getString(R.string.layout___delete), true, () -> {
            final List<OwnBootstrapNodes.Node> now = OwnBootstrapNodesStore.nodes(settings);
            final int still = where(now);
            if (still >= 0)
            {
                final OwnBootstrapNodes.Deleted deleted = OwnBootstrapNodes.delete(
                        now, OwnBootstrapNodesStore.onlyMine(settings), still);
                OwnBootstrapNodesStore.save(settings, deleted.list, deleted.onlyMine);
            }
            finish();
        });
    }

    /** Where the node of this page stands in the list now, or -1: a new node, or one no more in the list. */
    private int where(final List<OwnBootstrapNodes.Node> nodes)
    {
        if (editing == null)
        {
            return -1;
        }
        if (index >= 0 && index < nodes.size() && nodes.get(index).equals(editing))
        {
            return index;
        }
        return nodes.indexOf(editing);
    }

    private Field fieldOf(final OwnBootstrapNodes.Refusal refusal)
    {
        switch (refusal)
        {
            case PORT:
                return port;
            case KEY:
                return key;
            case TCP_PORT:
                return tcpPort;
            case ADDRESS:
            case ADDRESS_NAME:
            default:
                return address;
        }
    }

    /** The words of a refusal (tools/settings/settings_words.json, network.own_nodes.refusal.*). */
    @StringRes
    static int wordsOf(final OwnBootstrapNodes.Refusal refusal)
    {
        switch (refusal)
        {
            case ADDRESS_NAME:
                return R.string.air_own_nodes_address_name;
            case PORT:
            case TCP_PORT:
                return R.string.air_own_nodes_bad_port;
            case KEY:
                return R.string.air_own_nodes_bad_key;
            case SAME:
                return R.string.air_own_nodes_same;
            case FULL:
                return R.string.air_own_nodes_full;
            case ADDRESS:
            default:
                return R.string.air_own_nodes_bad_address;
        }
    }
}
