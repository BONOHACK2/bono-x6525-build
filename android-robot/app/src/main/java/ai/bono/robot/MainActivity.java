package ai.bono.robot;

import android.Manifest;
import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.OutputStream;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;

/**
 * BONO AI ROBOT — Android Native POC (diagnostic build).
 * Validates hardware/graphics/policy capabilities on the physical X6525.
 * No enforcement, no lock-task, no device-owner changes in this build.
 */
public class MainActivity extends Activity {

    private TextView log;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private CameraDevice cameraDevice;
    private TextureView preview;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF101418);

        TextView title = new TextView(this);
        title.setText("BONO AI ROBOT — POC DIAGNOSTICS");
        title.setTextColor(0xFF7DD3FC);
        title.setTextSize(18);
        root.addView(title);

        log = new TextView(this);
        log.setTextColor(0xFFCFE3FF);
        log.setTextSize(13);
        log.setPadding(12, 8, 12, 8);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(log);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(row, "RUN DIAGNOSTICS", v -> runDiagnostics());
        addBtn(row, "CAMERA PREVIEW", v -> toggleCamera());
        addBtn(row, "SPEAKER BEEP", v -> beep());
        addBtn(row, "MIC LEVEL", v -> micLevel());
        addBtn(row, "GRAPHICS POC", v -> showWebView());
        root.addView(row);

        preview = new TextureView(this);
        preview.setVisibility(View.GONE);
        root.addView(preview, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        append("POC started. Tap RUN DIAGNOSTICS, then touch buttons.");
        requestNeededPerms();
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private void addBtn(LinearLayout row, String label, View.OnClickListener cb) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(11);
        b.setOnClickListener(cb);
        row.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void append(final String s) {
        ui.post(() -> {
            log.append(s + "\n");
            ((ScrollView) log.getParent()).fullScroll(View.FOCUS_DOWN);
        });
    }

    private void requestNeededPerms() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO}, 7);
        }
    }

    private void runDiagnostics() {
        append("--- DEVICE ---");
        append("model=" + Build.MODEL + " device=" + Build.DEVICE + " product=" + Build.PRODUCT);
        append("android=" + Build.VERSION.RELEASE + " sdk=" + Build.VERSION.SDK_INT
                + " securityPatch=" + Build.VERSION.SECURITY_PATCH);
        append("board=" + Build.BOARD + " hardware=" + Build.HARDWARE + " brand=" + Build.BRAND);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        append("display=" + dm.widthPixels + "x" + dm.heightPixels + " densityDpi=" + dm.densityDpi);

        append("--- CAMERAS ---");
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            String[] ids = cm.getCameraIdList();
            append("count=" + ids.length);
            for (String id : ids) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                append(" cam " + id + " facing=" + facing + " flash=" + flash);
            }
        } catch (Exception e) {
            append("camera error: " + e);
        }

        append("--- SENSORS ---");
        try {
            SensorManager sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
            List<Sensor> sensors = sm.getSensorList(Sensor.TYPE_ALL);
            append("sensorCount=" + sensors.size());
            for (Sensor s : sensors) {
                append(" " + s.getStringType() + " | " + s.getName() + " | vendor=" + s.getVendor());
            }
        } catch (Exception e) {
            append("sensor error: " + e);
        }

        append("--- AUDIO ---");
        try {
            int rate = 16000;
            int minBuf = AudioRecord.getMinBufferSize(rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            append("mic16k minBuffer=" + minBuf + " (mic input path via AudioRecord)");
            append("audioManager mode=" + ((AudioManager) getSystemService(Context.AUDIO_SERVICE)).getMode());
        } catch (Exception e) {
            append("audio error: " + e);
        }

        append("--- NETWORK ---");
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities cap = cm.getNetworkCapabilities(cm.getActiveNetwork());
            append("activeNetwork caps=" + (cap == null ? "none" :
                    ("wifi=" + cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    + " cellular=" + cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    + " validated=" + cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))));
        } catch (Exception e) {
            append("net error: " + e);
        }
        new Thread(() -> {
            try (Socket s = new Socket("example.com", 443)) {
                append("tcp443 example.com: CONNECT OK");
            } catch (Exception e) {
                append("tcp443 example.com: FAIL " + e.getMessage());
            }
        }).start();

        append("--- BLUETOOTH ---");
        try {
            BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
            append(ba == null ? "no bluetooth adapter"
                    : ("state=" + ba.getState() + " name=" + ba.getName()
                    + " bonded=" + (ba.getBondedDevices() == null ? -1 : ba.getBondedDevices().size())));
        } catch (Exception e) {
            append("bt error: " + e);
        }

        append("--- TOUCH ---");
        append("multi-touch feature=" + getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND));
        log.setOnTouchListener((v, e) -> {
            append("touch action=" + e.getActionMasked() + " pointers=" + e.getPointerCount());
            return false;
        });

        append("--- DEVICE POLICY (detection only, no enforcement) ---");
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
            append("isDeviceOwnerApp(this)=" + dpm.isDeviceOwnerApp(getPackageName()));
            append("isProfileOwnerApp(this)=" + dpm.isProfileOwnerApp(getPackageName()));
            append("deviceAdminFeature=" + getPackageManager().hasSystemFeature("android.software.device_admin"));
            append("managedDevice feature=" + getPackageManager()
                    .hasSystemFeature(PackageManager.FEATURE_MANAGED_DEVICE));
        } catch (Exception e) {
            append("dpm error: " + e);
        }
        append("--- DONE ---");
    }

    private void beep() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 300);
            append("speaker beep sent");
            new Handler(Looper.getMainLooper()).postDelayed(tg::release, 600);
        } catch (Exception e) {
            append("beep error: " + e);
        }
    }

    private void micLevel() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            append("mic permission not granted");
            return;
        }
        new Thread(() -> {
            int rate = 16000;
            int minBuf = AudioRecord.getMinBufferSize(rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.MIC, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2);
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                append("mic init FAILED state=" + rec.getState());
                rec.release();
                return;
            }
            short[] buf = new short[minBuf / 2];
            rec.startRecording();
            long t0 = System.currentTimeMillis();
            double sum = 0; int n = 0; int peak = 0;
            while (System.currentTimeMillis() - t0 < 1500) {
                int r = rec.read(buf, 0, buf.length);
                if (r > 0) {
                    for (int i = 0; i < r; i++) {
                        sum += (double) buf[i] * buf[i];
                        peak = Math.max(peak, Math.abs(buf[i]));
                    }
                    n += r;
                }
            }
            rec.stop(); rec.release();
            double rms = n == 0 ? 0 : Math.sqrt(sum / n);
            final double rmsF = rms; final int peakF = peak; final int nF = n;
            append("mic 1.5s: samples=" + nF + " rms=" + Math.round(rmsF) + " peak=" + peakF);
        }).start();
    }

    private void toggleCamera() {
        if (preview.getVisibility() == View.VISIBLE) {
            preview.setVisibility(View.GONE);
            closeCamera();
            append("camera preview off");
            return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            append("camera permission not granted");
            return;
        }
        preview.setVisibility(View.VISIBLE);
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                openCamera(st, w, h);
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { closeCamera(); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
        if (preview.isAvailable()) {
            openCamera(preview.getSurfaceTexture(), preview.getWidth(), preview.getHeight());
        }
    }

    private void openCamera(SurfaceTexture st, int w, int h) {
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            String best = null;
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer f = cc.get(CameraCharacteristics.LENS_FACING);
                if (f != null && f == CameraCharacteristics.LENS_FACING_BACK) { best = id; break; }
                if (best == null) best = id;
            }
            if (best == null) { append("no camera"); return; }
            st.setDefaultBufferSize(1280, 720);
            final String camId = best;
            cm.openCamera(camId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice device) {
                    cameraDevice = device;
                    try {
                        Surface surface = new Surface(st);
                        CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        b.addTarget(surface);
                        device.createCaptureSession(Arrays.asList(surface),
                                new CameraCaptureSession.StateCallback() {
                                    @Override public void onConfigured(CameraCaptureSession s) {
                                        try {
                                            s.setRepeatingRequest(b.build(),
                                                    new CameraCaptureSession.CaptureCallback() {}, null);
                                            append("camera preview LIVE id=" + camId);
                                        } catch (Exception e) { append("preview req error " + e); }
                                    }
                                    @Override public void onConfigureFailed(CameraCaptureSession s) {
                                        append("camera configure FAILED");
                                    }
                                }, null);
                    } catch (Exception e) { append("camera session error " + e); }
                }
                @Override public void onDisconnected(CameraDevice device) { device.close(); }
                @Override public void onError(CameraDevice device, int error) {
                    append("camera error code=" + error); device.close();
                }
            }, null);
        } catch (CameraAccessException e) {
            append("camera access error " + e);
        }
    }

    private void closeCamera() {
        if (cameraDevice != null) {
            cameraDevice.close();
            cameraDevice = null;
        }
    }

    private void showWebView() {
        WebView wv = new WebView(this);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        wv.loadUrl("file:///android_asset/poc.html");
        setContentView(wv);
        hideSystemUi();
        append("graphics poc loaded (WebView). Press BACK is disabled in poc; use app restart to return.");
        wv.setOnTouchListener((v, e) -> false);
        // Write a dummy file to prove internal storage path works (no permission needed).
        new Thread(() -> {
            try (OutputStream os = openFileOutput("poc_write_test.txt", Context.MODE_PRIVATE)) {
                os.write("bono-poc-write-ok".getBytes());
                append("internal storage write OK");
            } catch (Exception e) {
                append("internal storage write FAIL " + e.getMessage());
            }
        }).start();
    }

    @Override protected void onDestroy() {
        closeCamera();
        super.onDestroy();
    }
}
