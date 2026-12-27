/**
 * QR scanner for Add Friend — CameraX + ML Kit.
 * KHANDAQ (redesign v2, C08): the kit's scanQR: an Air screen with the bar (the way back, "Scan QR"), the camera in a
 * rounded square window with the focus corners over it, and the hint under it. It answers with every code of the
 * first picture it reads codes in (parity CNT-03), or with why it closed without one.
 */
package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.annotation.StringRes;
import androidx.appcompat.widget.Toolbar;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ExperimentalGetImage;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

public class QrScanActivity extends AirScreenActivity
{
    private static final String TAG = "trifa.QrScanActivity";
    /**
     * KHANDAQ (parity CNT-03): the raw text of every code of the picture, in the order ML Kit gave them, which it does
     * not define; QrCodes reads them as docs/LINKS.md section 7 says (codesOf).
     */
    public static final String EXTRA_RESULTS = "qr_results";
    /**
     * E21: why the scanner closed without a code, for the screen that opened it to say under its Scan
     * row (this screen is gone by then, so a toast here would float over the next one).
     */
    public static final String EXTRA_ERROR = "qr_error";
    static final String ERROR_PERMISSION = "permission";
    static final String ERROR_CAMERA = "camera";

    private PreviewView previewView;
    private boolean scanned = false;
    private ProcessCameraProvider cameraProvider;
    private ExecutorService analysisExecutor;
    private BarcodeScanner barcodeScanner;

    private final ActivityResultLauncher<String> requestCameraPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted ->
            {
                if (granted)
                {
                    previewView.post(this::startCamera);
                }
                else
                {
                    finishWithError(ERROR_PERMISSION);
                }
            });

    @StringRes
    @Override
    protected int screenTitle()
    {
        return R.string.air_nc_scan;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // The way back closes the scanner, as its close button did, and says so to TalkBack.
        final Toolbar toolbar = findViewById(R.id.air_screen_toolbar);
        toolbar.setNavigationContentDescription(R.string.qr_scan_close);

        final View frame = LayoutInflater.from(this).inflate(R.layout.air_qr_scan_window, column, false);
        column.addView(frame);
        frame.findViewById(R.id.qr_scan_window).setClipToOutline(true);
        final TextView hint = AirScreenKit.pageBody(this, getString(R.string.qr_scan_hint));
        final LinearLayout.LayoutParams hintParams = AirScreenKit.matchWidth();
        hintParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_16);
        column.addView(hint, hintParams);

        previewView = findViewById(R.id.preview_view);
        previewView.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        previewView.setScaleType(PreviewView.ScaleType.FILL_CENTER);

        analysisExecutor = Executors.newSingleThreadExecutor();
        final BarcodeScannerOptions options = new BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build();
        barcodeScanner = BarcodeScanning.getClient(options);

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        {
            previewView.post(this::startCamera);
        }
        else
        {
            requestCameraPermission.launch(Manifest.permission.CAMERA);
        }
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        if ((cameraProvider != null) &&
            (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED))
        {
            previewView.post(this::bindCamera);
        }
    }

    @Override
    protected void onDestroy()
    {
        if (barcodeScanner != null)
        {
            barcodeScanner.close();
        }
        if (analysisExecutor != null)
        {
            analysisExecutor.shutdown();
        }
        super.onDestroy();
    }

    private void startCamera()
    {
        final ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() ->
        {
            try
            {
                cameraProvider = future.get();
                bindCamera();
            }
            catch (Exception e)
            {
                Log.e(TAG, "startCamera failed", e);
                showCameraError();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bindCamera()
    {
        if ((cameraProvider == null) || scanned)
        {
            return;
        }

        final Preview preview = new Preview.Builder().build();
        preview.setSurfaceProvider(previewView.getSurfaceProvider());

        final ImageAnalysis analysis = new ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build();

        analysis.setAnalyzer(analysisExecutor, imageProxy -> analyzeFrame(imageProxy));

        cameraProvider.unbindAll();

        if (tryBind(cameraProvider, preview, analysis, CameraSelector.DEFAULT_BACK_CAMERA))
        {
            return;
        }

        if (tryBind(cameraProvider, preview, analysis, CameraSelector.DEFAULT_FRONT_CAMERA))
        {
            return;
        }

        Log.e(TAG, "bindCamera: no usable camera");
        showCameraError();
    }

    private boolean tryBind(@NonNull ProcessCameraProvider provider,
                            @NonNull Preview preview,
                            @NonNull ImageAnalysis analysis,
                            @NonNull CameraSelector selector)
    {
        try
        {
            provider.bindToLifecycle(this, selector, preview, analysis);
            return true;
        }
        catch (Exception e)
        {
            Log.w(TAG, "tryBind failed for " + selector, e);
            provider.unbindAll();
            return false;
        }
    }

    @OptIn(markerClass = ExperimentalGetImage.class)
    private void analyzeFrame(@NonNull ImageProxy imageProxy)
    {
        if (scanned)
        {
            imageProxy.close();
            return;
        }

        if (imageProxy.getImage() == null)
        {
            imageProxy.close();
            return;
        }

        final InputImage image = InputImage.fromMediaImage(
                imageProxy.getImage(),
                imageProxy.getImageInfo().getRotationDegrees());

        barcodeScanner.process(image)
                .addOnSuccessListener(barcodes ->
                {
                    if (scanned || (barcodes == null) || barcodes.isEmpty())
                    {
                        return;
                    }
                    final ArrayList<String> texts = QrImageDecoder.textsOf(barcodes);
                    scanned = true;
                    runOnUiThread(() ->
                    {
                        final Intent result = new Intent();
                        result.putStringArrayListExtra(EXTRA_RESULTS, texts);
                        setResult(RESULT_OK, result);
                        finish();
                    });
                })
                .addOnFailureListener(e -> Log.w(TAG, "barcode scan failed", e))
                .addOnCompleteListener(task -> imageProxy.close());
    }

    /** The codes a scan answered with (EXTRA_RESULTS); none when it gave no list. */
    static List<String> codesOf(@Nullable final Intent data)
    {
        final ArrayList<String> texts = data == null ? null : data.getStringArrayListExtra(EXTRA_RESULTS);
        return texts == null ? Collections.<String>emptyList() : texts;
    }

    private void showCameraError()
    {
        runOnUiThread(() -> finishWithError(ERROR_CAMERA));
    }

    private void finishWithError(final String error)
    {
        if (isFinishing())
        {
            return;
        }
        final Intent result = new Intent();
        result.putExtra(EXTRA_ERROR, error);
        setResult(RESULT_CANCELED, result);
        finish();
    }
}
