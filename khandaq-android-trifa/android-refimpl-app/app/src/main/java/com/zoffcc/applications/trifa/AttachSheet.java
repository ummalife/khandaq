package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.PackageManager;
import android.view.View;
import android.widget.FrameLayout;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (tester 23.11): the attach sheet of a chat or a group opens whole. As a plain BottomSheetDialog it opened at
 * its peek height, and on a short phone or with large text the foot of the sheet stayed below the screen until the
 * sheet was dragged up. Dragging it down still closes it.
 */
final class AttachSheet
{
    private AttachSheet()
    {
    }

    /**
     * KHANDAQ (tester 26.11): the attach sheet takes the theme of the create sheet, whose sheet container is
     * transparent. On the default bottom sheet theme the container under bottomsheet_attach is square and filled,
     * and in the dark theme it showed white behind the sheet's rounded top corners.
     */
    static BottomSheetDialog create(final Context context)
    {
        final BottomSheetDialog sheet = new BottomSheetDialog(context, R.style.ThemeOverlay_KQ_Air_Sheet);
        // KHANDAQ (task 18, A12b): Block screenshots covers the sheet as the screen under it.
        ScreenshotGuard.mark(sheet);
        return sheet;
    }

    /**
     * KHANDAQ (X-1, docs/MESSAGE-MENU.md section 4): the items of the sheet are Gallery, Camera, Video, File and
     * Location, in this order (bottomsheet_attach.xml); Camera and Video only where the device has a camera, as the
     * system's camera takes one kind at a time (ACTION_IMAGE_CAPTURE, ACTION_VIDEO_CAPTURE).
     */
    static void showCameraWhereThereIsOne(final Context context, final View content)
    {
        final int shown = hasCamera(context) ? View.VISIBLE : View.GONE;
        content.findViewById(R.id.attach_chip_camera).setVisibility(shown);
        content.findViewById(R.id.attach_chip_video).setVisibility(shown);
    }

    static boolean hasCamera(final Context context)
    {
        try
        {
            return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY);
        }
        catch (RuntimeException e)
        {
            // A package manager that cannot answer: the chips stay, as before.
            return true;
        }
    }

    static void showWhole(final BottomSheetDialog sheet)
    {
        final BottomSheetBehavior<FrameLayout> behavior = sheet.getBehavior();
        // Without the collapsed state a drag down goes from whole straight to closed.
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        sheet.show();
    }
}
