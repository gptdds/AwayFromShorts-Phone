package com.afs.guard;

import android.Manifest;
import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 内置拍照页：ColorOS 相机经常不把照片写进 EXTRA_OUTPUT（返回 0 字节），
 * 这里直接用 Camera2 取 JPEG，绕开系统相机的保存兼容问题。
 */
public final class LoveCameraActivity extends Activity {
    static final String EXTRA_OUT = "out";
    private static final int RC_CAMERA = 61;

    private TextureView preview;
    private Button shutter;
    private TextView status;
    private FrameLayout root;

    private HandlerThread thread;
    private Handler handler;
    private CameraManager manager;
    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader reader;
    private String cameraId;
    private int sensorOrientation;
    private Size previewSize;
    private boolean capturing;
    private boolean opening;
    private File output;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        String path = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_OUT);
        output = path == null ? null : new File(path);
        if (output == null) {
            finish();
            return;
        }
        buildUi();
        if (!hasCameraPermission()) {
            if (grantCameraPermission()) startCamera();
            else requestPermissions(new String[]{Manifest.permission.CAMERA}, RC_CAMERA);
            return;
        }
        startCamera();
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        preview = new TextureView(this);
        root.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(dp(16), dp(12), dp(16), dp(24));
        bottom.setBackgroundColor(0x66000000);

        status = new TextView(this);
        status.setText(T.s("把照片拍清楚，照片只保存在本机"));
        status.setTextColor(0xFFEDEDED);
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        bottom.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, 0);

        Button cancel = new Button(this);
        cancel.setText(T.s("取消"));
        cancel.setAllCaps(false);
        cancel.setTextColor(0xFFEDEDED);
        cancel.setBackgroundColor(Color.TRANSPARENT);
        cancel.setOnClickListener(v -> finish());
        row.addView(cancel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        shutter = new Button(this);
        shutter.setText(T.s("拍照"));
        shutter.setAllCaps(false);
        shutter.setTextColor(0xFF141414);
        shutter.setTextSize(18);
        shutter.setTypeface(shutter.getTypeface(), android.graphics.Typeface.BOLD);
        android.graphics.drawable.GradientDrawable circle =
                new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circle.setColor(0xFFFFD24A);
        shutter.setBackground(circle);
        shutter.setOnClickListener(v -> takePhoto());
        LinearLayout.LayoutParams shutterParams =
                new LinearLayout.LayoutParams(dp(96), dp(96));
        row.addView(shutter, shutterParams);

        View spacer = new View(this);
        row.addView(spacer, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bottom.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.BOTTOM;
        root.addView(bottom, params);
        setContentView(root);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean grantCameraPermission() {
        try {
            DevicePolicyManager dpm =
                    (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isDeviceOwnerApp(getPackageName())
                    && dpm.setPermissionGrantState(Guard.admin(this), getPackageName(),
                    Manifest.permission.CAMERA,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
                    && hasCameraPermission();
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(req, permissions, results);
        if (req != RC_CAMERA) return;
        if (hasCameraPermission()) startCamera();
        else {
            toast(T.s("没有相机权限，无法拍照"));
            finish();
        }
    }

    private void startCamera() {
        manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) {
            toast(T.s("相机不可用，请重试"));
            finish();
            return;
        }
        thread = new HandlerThread("love-camera");
        thread.start();
        handler = new Handler(thread.getLooper());
        try {
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics c = manager.getCameraCharacteristics(id);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id;
                    Integer orientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
                    sensorOrientation = orientation == null ? 90 : orientation;
                    break;
                }
            }
            if (cameraId == null && manager.getCameraIdList().length > 0) {
                cameraId = manager.getCameraIdList()[0];
                Integer orientation = manager.getCameraCharacteristics(cameraId)
                        .get(CameraCharacteristics.SENSOR_ORIENTATION);
                sensorOrientation = orientation == null ? 90 : orientation;
            }
        } catch (Throwable error) {
            cameraId = null;
        }
        if (cameraId == null) {
            toast(T.s("相机不可用，请重试"));
            finish();
            return;
        }
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                if (!opening && device == null) openCamera();
            }

            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
            }

            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                return true;
            }

            @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {
            }
        });
        if (preview.isAvailable() && !opening && device == null) openCamera();
    }

    private void openCamera() {
        opening = true;
        try {
            manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) {
                    opening = false;
                    device = camera;
                    android.util.Log.w(Guard.TAG, "love camera opened " + cameraId);
                    createSession();
                }

                @Override public void onDisconnected(CameraDevice camera) {
                    opening = false;
                    camera.close();
                    device = null;
                }

                @Override public void onError(CameraDevice camera, int error) {
                    opening = false;
                    camera.close();
                    device = null;
                    android.util.Log.w(Guard.TAG, "love camera error " + error);
                    toast(T.s("相机不可用，请重试"));
                    finish();
                }
            }, handler);
        } catch (Throwable error) {
            opening = false;
            android.util.Log.w(Guard.TAG, "love camera open failed: "
                    + error.getClass().getSimpleName());
            toast(T.s("相机不可用，请重试"));
            finish();
        }
    }

    private void createSession() {
        try {
            CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map =
                    characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size jpeg = pickSize(map == null ? null
                    : map.getOutputSizes(android.graphics.ImageFormat.JPEG));
            previewSize = pickSize(map == null ? null
                    : map.getOutputSizes(SurfaceTexture.class), 2_100_000L);
            reader = ImageReader.newInstance(jpeg.getWidth(), jpeg.getHeight(),
                    android.graphics.ImageFormat.JPEG, 2);
            reader.setOnImageAvailableListener(this::onImage, handler);
            SurfaceTexture texture = preview.getSurfaceTexture();
            if (texture == null) throw new IllegalStateException("no preview");
            // 预览单独用小尺寸：把 12MP 的 JPEG 尺寸塞给 TextureView，部分机型会黑屏甚至被系统杀掉。
            texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            android.util.Log.w(Guard.TAG, "love camera preview "
                    + previewSize.getWidth() + "x" + previewSize.getHeight()
                    + " jpeg " + jpeg.getWidth() + "x" + jpeg.getHeight());
            Surface surface = new Surface(texture);
            List<Surface> targets = new ArrayList<>();
            targets.add(surface);
            targets.add(reader.getSurface());
            device.createCaptureSession(targets, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession configured) {
                    if (device == null) return;
                    session = configured;
                    try {
                        CaptureRequest.Builder builder =
                                device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        builder.addTarget(surface);
                        builder.set(CaptureRequest.CONTROL_AF_MODE,
                                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                        session.setRepeatingRequest(builder.build(), null, handler);
                    } catch (Throwable ignored) {
                    }
                }

                @Override public void onConfigureFailed(CameraCaptureSession failed) {
                    toast(T.s("相机不可用，请重试"));
                    finish();
                }
            }, handler);
        } catch (Throwable error) {
            android.util.Log.w(Guard.TAG, "love camera session failed: "
                    + error.getClass().getSimpleName());
            toast(T.s("相机不可用，请重试"));
            finish();
        }
    }

    private Size pickSize(Size[] sizes) {
        return pickSize(sizes, 12_000_000L);
    }

    private Size pickSize(Size[] sizes, long maxPixels) {
        if (sizes == null || sizes.length == 0) return new Size(1280, 720);
        List<Size> sorted = new ArrayList<>();
        Collections.addAll(sorted, sizes);
        Collections.sort(sorted, (a, b) -> Long.compare(
                (long) b.getWidth() * b.getHeight(), (long) a.getWidth() * a.getHeight()));
        for (Size size : sorted) {
            long pixels = (long) size.getWidth() * size.getHeight();
            if (pixels <= maxPixels) return size;
        }
        return sorted.get(sorted.size() - 1);
    }

    private void takePhoto() {
        if (capturing || session == null) return;
        capturing = true;
        shutter.setEnabled(false);
        shutter.setText(T.s("保存中"));
        try {
            CaptureRequest.Builder builder =
                    device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            builder.addTarget(reader.getSurface());
            builder.set(CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            int deviceRotation = 0;
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            if (rotation == Surface.ROTATION_90) deviceRotation = 90;
            else if (rotation == Surface.ROTATION_180) deviceRotation = 180;
            else if (rotation == Surface.ROTATION_270) deviceRotation = 270;
            builder.set(CaptureRequest.JPEG_ORIENTATION,
                    (sensorOrientation + deviceRotation) % 360);
            session.capture(builder.build(), null, handler);
            status.setText(T.s("正在保存照片…"));
        } catch (Throwable error) {
            resetCapture();
            toast(T.s("拍照失败，请重试"));
        }
    }

    private void onImage(ImageReader source) {
        Image image = null;
        try {
            image = source.acquireNextImage();
            if (image == null) throw new IllegalStateException("empty");
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            File parent = output.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs())
                throw new IllegalStateException("no dir");
            try (FileOutputStream stream = new FileOutputStream(output, false)) {
                stream.write(bytes);
            }
            if (!LovePhotoProvider.decodable(output))
                throw new IllegalStateException("undecodable");
            Intent result = new Intent();
            result.putExtra("path", output.getAbsolutePath());
            runOnUiThread(() -> {
                setResult(RESULT_OK, result);
                finish();
            });
        } catch (Throwable error) {
            runOnUiThread(() -> {
                resetCapture();
                toast(T.s("拍照失败，请重试"));
            });
        } finally {
            if (image != null) image.close();
        }
    }

    private void resetCapture() {
        capturing = false;
        if (shutter != null) {
            shutter.setEnabled(true);
            shutter.setText(T.s("拍照"));
        }
        if (status != null) status.setText(T.s("把照片拍清楚，照片只保存在本机"));
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private void closeCamera() {
        try {
            if (session != null) session.close();
        } catch (Throwable ignored) {
        }
        session = null;
        try {
            if (device != null) device.close();
        } catch (Throwable ignored) {
        }
        device = null;
        try {
            if (reader != null) reader.close();
        } catch (Throwable ignored) {
        }
        reader = null;
    }

    @Override protected void onPause() {
        closeCamera();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (manager != null && device == null && preview != null && preview.isAvailable()
                && hasCameraPermission()) openCamera();
    }

    @Override protected void onDestroy() {
        closeCamera();
        if (thread != null) thread.quitSafely();
        thread = null;
        handler = null;
        super.onDestroy();
    }
}
