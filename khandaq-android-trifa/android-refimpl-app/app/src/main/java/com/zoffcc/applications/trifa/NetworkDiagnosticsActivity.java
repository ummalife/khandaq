package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class NetworkDiagnosticsActivity extends KqActivity
{
    /** KHANDAQ (Google Play's reports, 21.12.2026): reads the log and the node, and writes the file to share. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "network-diagnostics"));
    private TextView textView;
    /** The file to share is being written: a second tap meanwhile does nothing. Main thread only. */
    private boolean sharing = false;

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_network_diagnostics);
        ViewUtil.fitRootToSystemBars(this); // KHANDAQ (inbox #3, 27.11): Android 16 draws this screen edge to edge.

        final Toolbar toolbar = findViewById(R.id.network_diag_toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null)
        {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(R.string.network_diag_title);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        textView = findViewById(R.id.network_diag_text);
        final Button refresh = findViewById(R.id.network_diag_refresh);
        final Button share = findViewById(R.id.network_diag_share);

        refresh.setOnClickListener(v -> refreshContent());
        // KHANDAQ (power, task 10, P1): the owner's hidden switch of the tox loop's economy mode, to compare on his
        // phone; the snapshot shows it ("economy_loop=").
        refresh.setOnLongClickListener(v -> {
            PowerSignals.toggle_economy_loop(this);
            refreshContent();
            return true;
        });
        share.setOnClickListener(v -> {
            if (sharing)
            {
                return;
            }
            sharing = true;
            final Context app = getApplicationContext();
            worker.execute(() -> {
                final Intent intent = NetworkDiagnosticsLog.createShareIntent(app);
                runOnUiThread(() -> {
                    sharing = false;
                    if (!isDestroyed())
                    {
                        shareOrSay(share, intent);
                    }
                });
            });
        });

        refreshContent();
    }

    @Override
    protected void onDestroy()
    {
        worker.shutdown();
        super.onDestroy();
    }

    private void shareOrSay(final Button share, @Nullable final Intent intent)
    {
        if (intent != null)
        {
            AirUi.endUnder(share);
            startActivity(Intent.createChooser(intent, getString(R.string.network_diag_export)));
        }
        else
        {
            // KHANDAQ (internal audit 2026-08-22): say something. This button did nothing at all
            // for the whole life of the feature (wrong FileProvider authority) and produced no
            // chooser, no toast and no visible error: a support request would have gone
            // "nothing happens", which is the least actionable report there is.
            // E21: said under the buttons, where it was asked for, instead of in a toast.
            final String words = getString(R.string.air_network_log_not_shared);
            if (!AirUi.sayUnder(share, words, true))
            {
                HelperGeneric.display_toast(words, true, 0);
            }
        }
    }

    private void refreshContent()
    {
        final Context app = getApplicationContext();
        worker.execute(() -> {
            final String content = NetworkDiagnosticsLog.onScreen(app);
            runOnUiThread(() -> {
                if (!isDestroyed())
                {
                    textView.setText(content);
                }
            });
        });
    }
}
