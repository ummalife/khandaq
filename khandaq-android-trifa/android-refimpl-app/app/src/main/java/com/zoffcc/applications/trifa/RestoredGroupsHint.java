package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Dialog;
import android.text.TextUtils;
import android.util.Log;
import android.widget.LinearLayout;

import com.zoffcc.applications.sorm.GroupDB;

import org.khandaq.messenger.R;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (PRF-02, 14.12.2026; the owner's choice): a restore of a backup of version 2 on 0.2.109 or 0.2.110 wrote
 * every group inactive, and the first start of the restored profile left each group its save held. The first start of
 * this version finds such a profile (AndroidBackupImport.groupsLeftByRestore, before the repair of its texts) and keeps
 * the groups it left; the main screen says so once, from below, with the name of each group: a tap opens its chat,
 * whose details hold its key for an open group. A group a backup made on Android had left before looks the same, so
 * the person decides with the names in sight.
 */
final class RestoredGroupsHint
{
    private static final String TAG = "trifa.RestoredGroups";
    /** g_opts: the ids of the groups, comma separated; emptied once said. */
    static final String KEY = "kq_restored_groups_left";

    private static WeakReference<Dialog> shown = new WeakReference<>(null);

    private RestoredGroupsHint()
    {
    }

    /** The hint is on the screen now. Main thread. */
    static boolean showing()
    {
        final Dialog sheet = shown.get();
        return sheet != null && sheet.isShowing();
    }

    /** The ids kept, in their order; none for an empty or missing value. */
    static List<String> ids(final String kept)
    {
        final List<String> out = new ArrayList<>();
        if (TextUtils.isEmpty(kept))
        {
            return out;
        }
        for (final String one : kept.split(","))
        {
            final String id = one.trim();
            if (!id.isEmpty() && !out.contains(id))
            {
                out.add(id);
            }
        }
        return out;
    }

    /**
     * Says the groups once, unless something else is in front ({@code busy}: the first launch's pages, a link's card,
     * the system's dialog of notifications, the battery question). Main thread; the value is emptied before the
     * sheet opens, so it is never said twice.
     */
    static void showOnceIfDue(final Activity activity, final boolean busy)
    {
        if (busy || orma == null || activity.isFinishing() || activity.isDestroyed())
        {
            return;
        }
        try
        {
            final List<String> ids = ids(HelperGeneric.get_g_opts(KEY));
            if (ids.isEmpty())
            {
                return;
            }
            HelperGeneric.set_g_opts(KEY, "");
            final AirSheet sheet = AirSheet.create(activity,
                                                   activity.getString(R.string.air_restored_groups_left_title),
                                                   activity.getString(R.string.air_restored_groups_left_message));
            if (sheet == null)
            {
                return;
            }
            final LinearLayout plate = AirScreenKit.plate(sheet.context);
            for (final String id : ids)
            {
                final AirSettingRow row = new AirSettingRow(sheet.context, titleOf(id), true);
                row.setOnClickListener(v -> sheet.dismissThen(() -> GroupListHolder.open_group_chat(activity, id)));
                plate.addView(row, AirScreenKit.matchWidth());
            }
            sheet.add(plate, R.dimen.kq_space_16);
            sheet.verbThen(activity.getString(R.string.error_ok_button), false, () -> {
            });
            shown = new WeakReference<>(sheet.dialog);
            sheet.show();
        }
        catch (Exception e)
        {
            Log.w(TAG, "showOnceIfDue: " + e.getClass().getSimpleName());
        }
    }

    /** The group's name as its row in the list says it. */
    private static String titleOf(final String id)
    {
        try
        {
            final List<GroupDB> rows = orma.selectFromGroupDB()
                                           .group_identifierEq(id.toLowerCase(java.util.Locale.ROOT)).toList();
            if (rows != null && !rows.isEmpty())
            {
                return GroupListHolder.group_title_for_dialog(rows.get(0));
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "titleOf: " + e.getClass().getSimpleName());
        }
        return id.substring(0, Math.min(8, id.length()));
    }
}
