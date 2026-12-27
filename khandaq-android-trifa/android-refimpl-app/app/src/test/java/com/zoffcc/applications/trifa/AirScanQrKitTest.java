package com.zoffcc.applications.trifa;

import android.app.Application;
import android.graphics.RectF;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C08): Scan QR as the kit's scanQR: an Air screen with the bar, the camera in a square window
 * with the focus corners, the hint under it. It answers with every code of the first picture it reads codes in
 * (parity CNT-03, QrCodesWiringTest), or with why it closed without one. Pinned on the source where unit tests have no
 * app resources to build the screen with.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirScanQrKitTest
{
    private static final String ACTIVITY = "src/main/java/com/zoffcc/applications/trifa/QrScanActivity.java";
    private static final String WINDOW = "src/main/res/layout/air_qr_scan_window.xml";
    private static final String MANIFEST = "src/main/AndroidManifest.xml";

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    public void the_focus_square_stands_nine_percent_in_and_centred()
    {
        final RectF square = new RectF();
        AirScanFocusView.squareIn(320f, 320f, 0f, square);
        assertEquals(28.8f, square.left, 0.01f);
        assertEquals(28.8f, square.top, 0.01f);
        assertEquals(291.2f, square.right, 0.01f);
        assertEquals(291.2f, square.bottom, 0.01f);
        // A window that is not square (a frame between two layouts) keeps the square centred on its shorter side;
        // the stroke stays inside it.
        AirScanFocusView.squareIn(400f, 300f, 4f, square);
        assertEquals(square.width(), square.height(), 0.01f);
        assertEquals(200f, square.centerX(), 0.01f);
        assertEquals(150f, square.centerY(), 0.01f);
        assertEquals(300f * AirScanFocusView.INSET + 2f, square.top, 0.01f);
        assertEquals(0.22f, AirScanFocusView.CORNER, 0f);
    }

    @Test
    public void the_scanner_is_an_air_screen_and_answers_with_the_codes_it_read() throws IOException
    {
        final String source = read(ACTIVITY);
        assertTrue(source.contains("public class QrScanActivity extends AirScreenActivity"));
        assertTrue(source.contains("return R.string.air_nc_scan;"));
        assertTrue(source.contains("toolbar.setNavigationContentDescription(R.string.qr_scan_close);"));
        assertTrue(source.contains("getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);"));
        assertTrue(source.contains("inflate(R.layout.air_qr_scan_window, column, false);"));
        assertTrue(source.contains("frame.findViewById(R.id.qr_scan_window).setClipToOutline(true);"));
        assertTrue(source.contains("AirScreenKit.pageBody(this, getString(R.string.qr_scan_hint));"));
        // Its answers: every code of the picture it read codes in, or why it closed without one.
        assertTrue(source.contains("result.putStringArrayListExtra(EXTRA_RESULTS, texts);"));
        assertTrue(source.contains("setResult(RESULT_OK, result);"));
        assertTrue(source.contains("result.putExtra(EXTRA_ERROR, error);"));
        assertTrue(source.contains("finishWithError(ERROR_PERMISSION);"));
        assertTrue(source.contains("previewView.setScaleType(PreviewView.ScaleType.FILL_CENTER);"));
        assertFalse(source.contains("activity_qr_scan"));
        assertFalse(new File("src/main/res/layout/activity_qr_scan.xml").exists());

        final String window = read(WINDOW);
        assertTrue(window.contains("android:id=\"@+id/preview_view\""));
        assertTrue(window.contains("app:layout_constraintDimensionRatio=\"1:1\""));
        assertTrue(window.contains("app:layout_constraintWidth_max=\"@dimen/air_scan_window\""));
        assertTrue(window.contains("<com.zoffcc.applications.trifa.AirScanFocusView"));

        // The page's theme, as the other Air screens; the black full-screen theme is gone.
        final String manifest = read(MANIFEST);
        final int at = manifest.indexOf("android:name=\"com.zoffcc.applications.trifa.QrScanActivity\"");
        assertTrue(at > 0);
        final String entry = manifest.substring(at, manifest.indexOf("</activity>", at));
        assertTrue(entry.contains("android:theme=\"@style/AppTheme\""));
        assertTrue(entry.contains("android:screenOrientation=\"portrait\""));
        assertFalse(read("src/main/res/values/styles.xml").contains("QrScanTheme"));
    }
}
