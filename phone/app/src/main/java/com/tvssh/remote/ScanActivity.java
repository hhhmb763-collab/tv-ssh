package com.tvssh.remote;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.os.Bundle;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 扫码配对：扫描电视上「手机扫码」显示的二维码。
 * ZXing 解码相机预览帧，无需 Google 服务。
 */
@SuppressWarnings("deprecation")
public class ScanActivity extends Activity implements SurfaceHolder.Callback {

    static final String EXTRA_QR_CONTENT = "qr_content";

    private Camera camera;
    private SurfaceView preview;
    private final ExecutorService decodePool = Executors.newSingleThreadExecutor();
    private volatile boolean decoding = false;
    private volatile boolean finished = false;
    private int previewWidth;
    private int previewHeight;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        preview = new SurfaceView(this);
        preview.getHolder().addCallback(this);
        root.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 取景框
        android.view.View frame = new android.view.View(this);
        GradientDrawable border = new GradientDrawable();
        border.setColor(Color.TRANSPARENT);
        border.setStroke(Ui.dp(this, 3), Ui.PRIMARY);
        border.setCornerRadius(Ui.dp(this, 16));
        frame.setBackground(border);
        int size = Ui.dp(this, 260);
        FrameLayout.LayoutParams frameLp = new FrameLayout.LayoutParams(size, size);
        frameLp.gravity = Gravity.CENTER;
        root.addView(frame, frameLp);

        TextView hint = Ui.text(this,
                "对准电视上的二维码\n电视端点「手机扫码」显示二维码",
                17, Color.WHITE, true);
        hint.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM;
        hintLp.bottomMargin = Ui.dp(this, 64);
        root.addView(hint, hintLp);

        setContentView(root);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        try {
            camera = Camera.open();
            Camera.Parameters params = camera.getParameters();
            List<String> focusModes = params.getSupportedFocusModes();
            if (focusModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            }
            Camera.Size best = null;
            for (Camera.Size s : params.getSupportedPreviewSizes()) {
                if (best == null
                        || Math.abs(s.width - 1280) + Math.abs(s.height - 720)
                        < Math.abs(best.width - 1280) + Math.abs(best.height - 720)) {
                    best = s;
                }
            }
            if (best != null) {
                params.setPreviewSize(best.width, best.height);
                previewWidth = best.width;
                previewHeight = best.height;
            }
            camera.setParameters(params);
            camera.setDisplayOrientation(90);
            camera.setPreviewDisplay(holder);
            camera.setPreviewCallback(new Camera.PreviewCallback() {
                @Override public void onPreviewFrame(byte[] data, Camera cam) {
                    if (decoding || finished || data == null) return;
                    decoding = true;
                    final byte[] frameData = data.clone();
                    decodePool.execute(new Runnable() {
                        @Override public void run() { decode(frameData); }
                    });
                }
            });
            camera.startPreview();
        } catch (Exception e) {
            Toast.makeText(this, "打不开相机：" + e.getMessage()
                    + "，请检查相机权限", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void decode(byte[] data) {
        try {
            // 预览帧是横向的，竖屏需旋转 90 度再解码
            int w = previewWidth, h = previewHeight;
            byte[] rotated = new byte[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    rotated[x * h + (h - 1 - y)] = data[y * w + x];
                }
            }
            PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(
                    rotated, h, w, 0, 0, h, w, false);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
            Result result = new MultiFormatReader().decodeWithState(bitmap);
            if (result != null && result.getText() != null && !finished) {
                finished = true;
                final String content = result.getText();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Intent intent = new Intent();
                        intent.putExtra(EXTRA_QR_CONTENT, content);
                        setResult(RESULT_OK, intent);
                        finish();
                    }
                });
                return;
            }
        } catch (Exception ignored) {
            // 这一帧没解出来，继续下一帧
        }
        decoding = false;
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int f, int w, int h) {}

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        releaseCamera();
    }

    @Override
    protected void onPause() {
        super.onPause();
        releaseCamera();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        releaseCamera();
        decodePool.shutdownNow();
    }

    private void releaseCamera() {
        if (camera != null) {
            try {
                camera.setPreviewCallback(null);
                camera.stopPreview();
            } catch (Exception ignored) {}
            camera.release();
            camera = null;
        }
    }
}
