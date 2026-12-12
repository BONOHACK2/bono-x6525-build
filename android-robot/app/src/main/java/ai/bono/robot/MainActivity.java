package ai.bono.robot;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.ImageFormat;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.PermissionRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.ScrollView;
import android.widget.Toast;

import org.json.JSONArray;
import ai.bono.robot.agent.AgentCore;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * BONO AI ROBOT — MVP.
 * Single-APK interactive robot: local agent core (SQLite memory, provider
 * abstraction, tool/scene directives), voice (SpeechRecognizer + TTS),
 * camera vision capture, generative WebView graphics, parent-gated admin.
 * Development mode: no Device Owner enforcement, no lock-task without DO.
 * API keys live only in private SharedPreferences on-device; never logged,
 * never passed to JavaScript/graphics.
 */
public class MainActivity extends Activity implements SensorEventListener {

    // ---------- persistent memory (framework SQLite, no dependencies) ----------
    static class MemoryDb extends SQLiteOpenHelper {
        MemoryDb(Context c) { super(c, "bono_memory.db", null, 1); }
        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT, text TEXT, ts INTEGER)");
        }
        @Override public void onUpgrade(SQLiteDatabase db, int o, int n) {}
        void add(String role, String text) {
            ContentValues v = new ContentValues();
            v.put("role", role); v.put("text", text); v.put("ts", System.currentTimeMillis());
            getWritableDatabase().insert("messages", null, v);
        }
        List<String[]> recent(int limit) {
            List<String[]> out = new ArrayList<>();
            Cursor c = getReadableDatabase().query("messages",
                    new String[]{"role", "text"}, null, null, null, null, "id DESC", String.valueOf(limit));
            while (c.moveToNext()) out.add(0, new String[]{c.getString(0), c.getString(1)});
            c.close();
            return out;
        }
        void wipe() { getWritableDatabase().delete("messages", null, null); }
    }

    private WebView web;
    private TextToSpeech tts;
    private SpeechRecognizer recognizer;
    private MemoryDb memory;
    private AgentCore agent;
    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean speaking = false;
    private volatile String pendingImageB64 = null;
    private volatile java.util.function.Consumer<String> imageCallbackB64 = null;
    private ImageReader stillReader;
    private long lastTiltMs = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("bono_config", Context.MODE_PRIVATE);
        memory = new MemoryDb(this);
        try { agent = new AgentCore(this); android.util.Log.i("BONOAGENT", "core ready workspace=" + agent.workspaceDir()); }
        catch (Exception e) { android.util.Log.e("BONOAGENT", "core init failed", e); }
        if (agent != null) agent.setWorldHost(op -> {
            final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            final String[] out = {"{\"ok\":false,\"error\":\"no result\"}"};
            ui.post(() -> {
                if (web == null) { latch.countDown(); return; }
                web.evaluateJavascript("window.BONO_WORLD_EXEC&&BONO_WORLD_EXEC(" + JSONObject.quote(op.toString()) + ")",
                        value -> {
                            try {
                                Object parsed = new org.json.JSONTokener(value == null ? "" : value).nextValue();
                                out[0] = String.valueOf(parsed);
                            } catch (Exception e) { out[0] = "{\"ok\":false,\"error\":\"world parse\"}"; }
                            latch.countDown();
                        });
            });
            if (!latch.await(8, java.util.concurrent.TimeUnit.SECONDS)) return "{\"ok\":false,\"error\":\"world timeout\"}";
            return out[0];
        });
        if (agent != null) android.util.Log.i("BONOAGENT", "world host ready");
        if (!prefs.contains("pin_hash")) {
            prefs.edit().putString("pin_hash", sha256("bono:" + "1234")).apply();
        }
        initTts();
        initRecognizer();

        FrameLayout root = new FrameLayout(this);
        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setDomStorageEnabled(false);
        ws.setAllowFileAccess(true);
        web.addJavascriptInterface(new Bridge(), "AndroidBridge");
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) {
                try {
                    request.grant(request.getResources());
                    android.util.Log.i("BONO", "webview permission granted: " + String.join(",", request.getResources()));
                } catch (Exception e) {
                    request.deny();
                }
            }
        });
        web.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                js("window.BONO_STATE&&BONO_STATE('idle')");
            }
        });
        startAssetServer();
        web.loadUrl("http://127.0.0.1:8765/world.html");
        root.addView(web);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(0xCC0D1117);
        final EditText input = new EditText(this);
        input.setHint("Talk or type…");
        input.setTextColor(0xFFFFFFFF);
        input.setHintTextColor(0xFF94A3B8);
        input.setSingleLine(true);
        bar.addView(input, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        addBarBtn(bar, "🎤", v -> startListening());
        addBarBtn(bar, "📷", v -> capturePhoto());
        addBarBtn(bar, "➤", v -> {
            String t = input.getText().toString().trim();
            if (!t.isEmpty()) { input.setText(""); sendChat(t); }
        });
        addBarBtn(bar, "⚙", v -> parentGate());
        View parentCorner = new View(this);
        parentCorner.setBackgroundColor(0x00000000);
        parentCorner.setOnClickListener(v -> parentGate());
        FrameLayout.LayoutParams cornerLp = new FrameLayout.LayoutParams(260, 200);
        cornerLp.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
        root.addView(parentCorner, cornerLp);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = android.view.Gravity.BOTTOM;
        bar.setVisibility(View.GONE); // immersive default: dev controls live in parent panel
        root.addView(bar, lp);
        setContentView(root);
        hideSystemUi();
        requestPerms();

        SensorManager sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        Sensor acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (acc != null) sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME);
        Sensor rot = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (rot != null) sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME);
    }

    private void addBarBtn(LinearLayout bar, String label, View.OnClickListener cb) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(17);
        b.setOnClickListener(cb);
        bar.addView(b);
    }


    private void addBtn(LinearLayout parent, String label, View.OnClickListener cb) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(cb);
        parent.addView(b, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }


    // Localhost-only asset server: Three-Live sandbox requires http(s)/blob
    // engine URLs (file:// rejected). Binds 127.0.0.1 exclusively.
    private java.net.ServerSocket assetServer;
    private volatile boolean assetServerRunning = false;

    private void startAssetServer() {
        if (assetServerRunning) return;
        new Thread(() -> {
            try {
                assetServer = new java.net.ServerSocket(8765, 8, java.net.InetAddress.getByName("127.0.0.1"));
                assetServerRunning = true;
                android.util.Log.i("BONO", "local asset server on 127.0.0.1:8765");
                while (assetServerRunning) {
                    final java.net.Socket sock;
                    try { sock = assetServer.accept(); } catch (Exception e) { break; }
                    new Thread(() -> serveAsset(sock)).start();
                }
            } catch (Exception e) {
                android.util.Log.e("BONO", "asset server failed", e);
            }
        }).start();
    }

    private void serveAsset(java.net.Socket sock) {
        try {
            java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(sock.getInputStream(), "UTF-8"));
            String reqLine = br.readLine();
            String path = "/";
            if (reqLine != null && reqLine.contains(" ")) {
                String[] parts = reqLine.split(" ");
                if (parts.length > 1) path = parts[1];
            }
            while (br.readLine() != null && br.ready()) { /* drain headers */ }
            String asset = path.equals("/") ? "world.html" : path.substring(1);
            if (asset.contains("..")) asset = "world.html";
            String type = asset.endsWith(".js") ? "application/javascript"
                    : asset.endsWith(".html") ? "text/html; charset=utf-8"
                    : asset.endsWith(".txt") ? "text/plain; charset=utf-8"
                    : "application/octet-stream";
            java.io.InputStream in = getAssets().open(asset);
            OutputStream out = sock.getOutputStream();
            byte[] data = readAll(in);
            in.close();
            String head = "HTTP/1.1 200 OK\r\nContent-Type: " + type
                    + "\r\nContent-Length: " + data.length
                    + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
            out.write(head.getBytes("UTF-8"));
            out.write(data);
            out.flush();
            sock.close();
        } catch (Exception e) {
            try { sock.close(); } catch (Exception ignored) {}
        }
    }

    private byte[] readAll(java.io.InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private void requestPerms() {
        List<String> want = new ArrayList<>();
        String[] all = {
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.MODIFY_AUDIO_SETTINGS
        };
        for (String p : all) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) want.add(p);
        }
        if (!want.isEmpty()) requestPermissions(want.toArray(new String[0]), 11);
    }

    // ---------- JS bridge (minimal, no credentials/device access) ----------
    class Bridge {
        @JavascriptInterface public void userTap() {
            ui.post(() -> { if (speaking) { stopSpeech(); currentState = "idle"; setState("idle"); js("window.BONO_LEVEL&&BONO_LEVEL(0)"); } });
        }

        /** Mint a short-lived Realtime ephemeral token natively (key stays native). */
        @JavascriptInterface public void mintRealtimeToken() {
            try {
                android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.setMode(android.media.AudioManager.MODE_IN_COMMUNICATION);
            } catch (Exception ignored) {}
            new Thread(() -> {
                String result;
                try {
                    String endpoint = prefs.getString("endpoint", "").trim();
                    String apiKey = prefs.getString("api_key", "").trim();
                    String model = prefs.getString("realtime_model", "gpt-realtime-mini").trim();
                    String voice = prefs.getString("voice", "alloy").trim();
                    String base = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
                    String urlStr = base.endsWith("/v1") ? base + "/realtime/client_secrets" : base + "/v1/realtime/client_secrets";
                    if (urlStr.contains("/chat/completions")) urlStr = urlStr.replace("/chat/completions", "/realtime/client_secrets");
                    JSONObject session = new JSONObject()
                            .put("type", "realtime")
                            .put("model", model)
                            .put("audio", new JSONObject().put("output", new JSONObject().put("voice", voice.isEmpty() ? "alloy" : voice)));
                    JSONObject body = new JSONObject().put("session", session);
                    HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json");
                    conn.setRequestProperty("Authorization", "Bearer " + apiKey);
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.setDoOutput(true);
                    try (OutputStream os = conn.getOutputStream()) { os.write(body.toString().getBytes("UTF-8")); }
                    int code = conn.getResponseCode();
                    java.io.InputStream stream = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
                    StringBuilder sb = new StringBuilder();
                    if (stream != null) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
                        String line; while ((line = br.readLine()) != null) sb.append(line);
                        br.close();
                    }
                    if (code < 200 || code >= 300) throw new Exception("HTTP " + code + ": " + sb.toString().substring(0, Math.min(160, sb.length())));
                    JSONObject resp = new JSONObject(sb.toString());
                    // Current API shape: {value, expires_at, session:{...}};
                    // older shape: {client_secret:{value,...}}. Accept both.
                    String token = resp.optString("value", "");
                    if (token.isEmpty()) {
                        JSONObject secret = resp.optJSONObject("client_secret");
                        token = secret != null ? secret.optString("value") : "";
                    }
                    result = token.isEmpty() ? "{\"error\":\"no token in response\"}" : ("{\"token\":" + JSONObject.quote(token) + "}");
                } catch (Exception e) {
                    result = "{\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}";
                }
                final String r2 = result;
                ui.post(() -> js("window.BONO_TOKEN&&BONO_TOKEN(" + JSONObject.quote(r2) + ")"));
            }).start();
        }

        /** Execute a Realtime function call through AgentCore, return result to JS. */
        @JavascriptInterface public void realtimeToolCall(String callId, String name, String argsJson) {
            new Thread(() -> {
                String out;
                try {
                    JSONObject args = new JSONObject(argsJson == null || argsJson.isEmpty() ? "{}" : argsJson);
                    JSONObject res = agent == null ? new JSONObject().put("ok", false).put("error", "agent unavailable")
                            : agent.executeTool(name, args, new java.util.concurrent.atomic.AtomicBoolean(false));
                    out = res.toString();
                } catch (Exception e) {
                    out = "{\"ok\":false,\"error\":\"tool exception\"}";
                }
                final String o2 = out;
                ui.post(() -> js("window.BONO_TOOL_RESULT&&BONO_TOOL_RESULT(" + JSONObject.quote(callId) + "," + JSONObject.quote(o2) + ")"));
            }).start();
        }

        /** Capture a still photo and hand it to the Realtime session as vision input. */
        @JavascriptInterface public void requestRealtimeImage() {
            imageCallbackB64 = b64 -> js("window.BONO_RT_IMAGE&&BONO_RT_IMAGE(" + JSONObject.quote(b64) + ")");
            ui.post(() -> capturePhoto());
        }

        @JavascriptInterface public void onGameEvent(String json) {
            ui.post(() -> {
                try {
                    JSONObject o = new JSONObject(json);
                    if ("count".equals(o.optString("type"))
                            && o.optInt("found") >= o.optInt("target") && o.optInt("target") > 0) {
                        speakAndCaption("🎉 Bravo! You counted to " + o.optInt("target") + "!");
                        memory.add("system", "child completed count game to " + o.optInt("target"));
                    }
                } catch (Exception ignored) {}
            });
        }
    }

    private void js(String code) {
        ui.post(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    private void setState(String s) {
        speaking = "speaking".equals(s);
        js("window.BONO_STATE&&BONO_STATE('" + s + "')");
        if ("listening".equals(s)) pulseLevel();
    }

    private void pulseLevel() {
        // Lightweight speaking/listening visualisation while recognizer runs.
        final long[] start = {System.currentTimeMillis()};
        Runnable r = new Runnable() {
            @Override public void run() {
                if (!"listening".equals(currentState) && System.currentTimeMillis() - start[0] > 9000) return;
                double v = 0.35 + 0.3 * Math.sin(System.currentTimeMillis() / 180.0);
                js("window.BONO_LEVEL&&BONO_LEVEL(" + Math.max(0, Math.min(1, v)) + ")");
                ui.postDelayed(this, 120);
            }
        };
        ui.post(r);
    }
    private volatile String currentState = "idle";

    private void setScene(JSONObject scene) {
        if (scene == null) return;
        js("window.BONO_SCENE&&BONO_SCENE(" + JSONObject.quote(scene.toString()) + ")");
    }

    private void setCaption(String t) {
        js("window.BONO_CAPTION&&BONO_CAPTION(" + JSONObject.quote(t == null ? "" : t) + ")");
    }

    // ---------- TTS ----------
    private void initTts() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                try { tts.setLanguage(Locale.forLanguageTag("ar")); } catch (Exception ignored) {}
            }
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { currentState = "speaking"; setState("speaking"); }
            @Override public void onDone(String id) { currentState = "idle"; setState("idle"); js("window.BONO_LEVEL&&BONO_LEVEL(0)"); }
            @Override public void onError(String id) { currentState = "idle"; setState("idle"); }
        });
    }

    private android.media.MediaPlayer mediaPlayer;

    private void speakAndCaption(String text) {
        // NOTE: reply text is NOT auto-displayed. On-screen text is decided
        // by the agent via an explicit caption scene directive (see onFinal).
        String endpoint = prefs.getString("endpoint", "").trim();
        String apiKey = prefs.getString("api_key", "").trim();
        if (!endpoint.isEmpty() && !apiKey.isEmpty()) {
            speakCloud(text, endpoint, apiKey);
        } else {
            speakLocal(text);
        }
    }

    private void speakLocal(String text) {
        if (tts == null) { animateSpeakingLevel(text.length()); return; }
        boolean arabic = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x0600 && c <= 0x06FF) { arabic = true; break; }
        }
        try { tts.setLanguage(arabic ? Locale.forLanguageTag("ar") : Locale.US); } catch (Exception ignored) {}
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "bono-utt-" + System.currentTimeMillis());
        animateSpeakingLevel(text.length());
    }

    /** Natural cloud voice via OpenAI audio/speech (same provider key).
     *  Voice selectable in Parent settings (pref "voice", default alloy).
     *  Falls back to local TTS only if the cloud call fails. */
    private void speakCloud(String text, String endpoint, String apiKey) {
        currentState = "speaking"; setState("speaking");
        animateSpeakingLevel(text.length());
        final String voice = prefs.getString("voice", "alloy").trim();
        new Thread(() -> {
            try {
                String base = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
                String urlStr = base.endsWith("/v1") ? base + "/audio/speech" : base + "/v1/audio/speech";
                if (urlStr.contains("/chat/completions")) {
                    urlStr = urlStr.replace("/chat/completions", "/audio/speech");
                }
                JSONObject body = new JSONObject();
                body.put("model", "gpt-4o-mini-tts");
                body.put("voice", voice.isEmpty() ? "alloy" : voice);
                body.put("input", text.length() > 900 ? text.substring(0, 900) : text);
                body.put("response_format", "mp3");
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new URL(urlStr).openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setDoOutput(true);
                try (OutputStream os = conn.getOutputStream()) { os.write(body.toString().getBytes("UTF-8")); }
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
                java.io.File f = new java.io.File(getCacheDir(), "tts-" + System.currentTimeMillis() + ".mp3");
                try (java.io.InputStream in = conn.getInputStream();
                     java.io.FileOutputStream fos = new java.io.FileOutputStream(f)) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                }
                ui.post(() -> playCloudAudio(f));
            } catch (Exception e) {
                android.util.Log.e("BONO", "cloud TTS failed, local fallback", e);
                ui.post(() -> speakLocal(text));
            }
        }).start();
    }

    private void playCloudAudio(java.io.File f) {
        try {
            stopSpeech();
            mediaPlayer = new android.media.MediaPlayer();
            mediaPlayer.setDataSource(f.getAbsolutePath());
            mediaPlayer.prepare();
            mediaPlayer.setOnCompletionListener(mp -> {
                try { f.delete(); } catch (Exception ignored) {}
                currentState = "idle"; setState("idle");
                js("window.BONO_LEVEL&&BONO_LEVEL(0)");
                try { mp.release(); } catch (Exception ignored) {}
                if (mediaPlayer == mp) mediaPlayer = null;
            });
            mediaPlayer.start();
        } catch (Exception e) {
            android.util.Log.e("BONO", "cloud audio play failed", e);
            currentState = "idle"; setState("idle");
        }
    }

    private void stopSpeech() {
        try { if (mediaPlayer != null) { mediaPlayer.stop(); mediaPlayer.release(); mediaPlayer = null; } } catch (Exception ignored) {}
        try { if (tts != null) tts.stop(); } catch (Exception ignored) {}
    }

    private void animateSpeakingLevel(int chars) {
        final long end = System.currentTimeMillis() + Math.max(1200, chars * 55L);
        Runnable r = new Runnable() {
            @Override public void run() {
                if (System.currentTimeMillis() > end) { js("window.BONO_LEVEL&&BONO_LEVEL(0)"); return; }
                double v = 0.3 + 0.45 * Math.abs(Math.sin(System.currentTimeMillis() / 140.0));
                js("window.BONO_LEVEL&&BONO_LEVEL(" + v + ")");
                ui.postDelayed(this, 110);
            }
        };
        ui.post(r);
    }

    // ---------- Speech recognition ----------
    private void initRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return;
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle b) { currentState = "listening"; setState("listening"); }
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float r) {
                js("window.BONO_LEVEL&&BONO_LEVEL(" + Math.max(0, Math.min(1, r / 8f)) + ")");
            }
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() { currentState = "thinking"; setState("thinking"); }
            @Override public void onError(int e) {
                currentState = "idle"; setState("idle");
                ui.post(() -> Toast.makeText(MainActivity.this,
                        "Speech error code=" + e + " (engine may be missing on this Go build)", Toast.LENGTH_LONG).show());
            }
            @Override public void onResults(Bundle r) {
                ArrayList<String> m = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                currentState = "thinking"; setState("thinking");
                if (m != null && !m.isEmpty()) sendChat(m.get(0));
                else setState("idle");
            }
            @Override public void onPartialResults(Bundle p) {}
            @Override public void onEvent(int t, Bundle b) {}
        });
    }

    private void startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPerms();
            Toast.makeText(this, "Microphone permission needed", Toast.LENGTH_SHORT).show();
            return;
        }
        stopSpeech();
        if (recognizer == null || !SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "⚠ Voice recognition engine missing on this device (Android Go). Typing works; voices will use cloud STT once an AI provider is configured.", Toast.LENGTH_LONG).show();
            captionMicFallback();
            return;
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        try {
            recognizer.startListening(i);
        } catch (Exception e) {
            Toast.makeText(this, "Recognizer busy — type instead", Toast.LENGTH_SHORT).show();
        }
    }

    private void captionMicFallback() {
        // Guidance is shown via Toast in startListening(); no auto caption.
    }

    // ---------- Camera still capture (vision into conversation) ----------
    private void capturePhoto() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPerms();
            Toast.makeText(this, "Camera permission needed", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "📷 Looking…", Toast.LENGTH_SHORT).show();
        android.os.HandlerThread camThread = new android.os.HandlerThread("bono-cam");
        camThread.start();
        final android.os.Handler camHandler = new android.os.Handler(camThread.getLooper());
        new Thread(() -> {
            try {
                CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                String camId = null;
                for (String id : cm.getCameraIdList()) {
                    Integer f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                    if (f != null && f == CameraCharacteristics.LENS_FACING_BACK) { camId = id; break; }
                    if (camId == null) camId = id;
                }
                if (camId == null) { ui.post(() -> Toast.makeText(this, "No camera", Toast.LENGTH_SHORT).show()); return; }
                final String useId = camId;
                stillReader = ImageReader.newInstance(1280, 720, ImageFormat.JPEG, 1);
                stillReader.setOnImageAvailableListener(reader -> {
                    Image img = reader.acquireLatestImage();
                    if (img != null) {
                        ByteBuffer buf = img.getPlanes()[0].getBuffer();
                        byte[] bytes = new byte[buf.remaining()];
                        buf.get(bytes);
                        pendingImageB64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
                        if (imageCallbackB64 != null) {
                            try { imageCallbackB64.accept(pendingImageB64); } catch (Exception ignored) {}
                            imageCallbackB64 = null;
                        }
                        img.close();
                        ui.post(() -> {
                            Toast.makeText(this, "👀 I see it! Ask me about it", Toast.LENGTH_SHORT).show();
                            // agent decides any on-screen text; camera keeps toast only
                        });
                    }
                    try { reader.close(); } catch (Exception ignored) {}
                }, camHandler);
                cm.openCamera(useId, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice device) {
                        try {
                            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                            b.addTarget(stillReader.getSurface());
                            device.createCaptureSession(
                                    java.util.Collections.singletonList(stillReader.getSurface()),
                                    new CameraCaptureSession.StateCallback() {
                                        @Override public void onConfigured(CameraCaptureSession s) {
                                            try { s.capture(b.build(), null, null); } catch (Exception ignored) {}
                                        }
                                        @Override public void onConfigureFailed(CameraCaptureSession s) {}
                                    }, camHandler);
                            camHandler.postDelayed(() -> {
                                try { device.close(); } catch (Exception ignored) {}
                                try { camThread.quitSafely(); } catch (Exception ignored2) {}
                            }, 2500);
                        } catch (Exception ignored) {}
                    }
                    @Override public void onDisconnected(CameraDevice d) { d.close(); }
                    @Override public void onError(CameraDevice d, int e) { d.close(); }
                }, camHandler);
            } catch (Exception e) {
                android.util.Log.e("BONO", "camera capture failed", e);
                ui.post(() -> Toast.makeText(this, "Camera error: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    // ---------- AI provider (OpenAI-compatible; key never leaves native) ----------
    private void sendChat(String userText) {
        memory.add("user", userText);
        currentState = "thinking"; setState("thinking");
        final String img = pendingImageB64;
        pendingImageB64 = null;
        new Thread(() -> {
            if (agent == null) {
                JSONObject local = AgentCore.LocalBrain.reply(userText);
                ui.post(() -> { speakAndCaption(local.optString("text")); setScene(local.optJSONObject("scene")); });
                return;
            }
            String endpoint = prefs.getString("endpoint", "").trim();
            String apiKey = prefs.getString("api_key", "").trim();
            String model = prefs.getString("model", "gpt-4o-mini").trim();
            AgentCore.ModelProvider provider = (!endpoint.isEmpty() && !apiKey.isEmpty())
                    ? new AgentCore.OpenAiProvider(endpoint, apiKey, model)
                    : new AgentCore.MockProvider();
            java.util.List<String[]> hist = new java.util.ArrayList<>();
            for (String[] m : memory.recent(8)) hist.add(new String[]{m[0], m[1]});
            final boolean visionWanted = img != null;
            agent.orchestrate(userText, img, hist, provider, new AgentCore.OrchestrateCallback() {
                @Override public void onFinal(String text, JSONObject scene) {
                    memory.add("assistant", text);
                    ui.post(() -> {
                        // Agent-controlled on-screen text: only an explicit
                        // caption directive in the scene shows text.
                        setCaption("");
                        if (scene != null) {
                            String cap = scene.optString("caption", "");
                            if ("caption".equals(scene.optString("type"))) {
                                cap = scene.optString("text", cap);
                            }
                            if (!cap.isEmpty()) setCaption(cap);
                            if (!"caption".equals(scene.optString("type"))) setScene(scene);
                        }
                        js("window.BONO_SCENE&&BONO_SCENE(" + JSONObject.quote("{\"type\":\"emotion\",\"name\":\"excited\"}") + ")");
                        String say = text;
                        if (visionWanted && provider instanceof AgentCore.MockProvider
                                && !say.contains("Parent")) {
                            say += " (📷 زيد مفتاح AI فـ ⚙ Parent باش نحلل الصورة.)";
                        }
                        speakAndCaption(say);
                    });
                }
                @Override public void onState(String s) { currentState = s; setState(s); }
            });
        }).start();
    }

    private String expandEndpoint(String e) {
        if (e.endsWith("/chat/completions")) return e;
        if (e.endsWith("/")) return e + "chat/completions";
        if (e.endsWith("/v1")) return e + "/chat/completions";
        return e + "/v1/chat/completions";
    }

    private JSONObject buildAiRequest(String userText, String imageB64, String model) throws Exception {
        JSONObject req = new JSONObject();
        req.put("model", model);
        req.put("stream", false);
        JSONArray msgs = new JSONArray();
        JSONObject sys = new JSONObject()
                .put("role", "system")
                .put("content", "You are BONO, a friendly robot for a young child. Answer short, warm, simple. "
                        + "You may add ONE scene directive at the end in a fenced block ```scene {json} ``` "
                        + "with type shapes|countGame|face|emotion following the robot graphics schema. "
                        + "Never ask for personal data. Keep child-safe content.");
        msgs.put(sys);
        for (String[] m : memory.recent(10)) {
            JSONObject mm = new JSONObject();
            mm.put("role", "user".equals(m[0]) ? "user" : ("assistant".equals(m[0]) ? "assistant" : "system"));
            if (imageB64 != null && "user".equals(m[0]) && m[1].equals(userText)) {
                JSONArray parts = new JSONArray();
                parts.put(new JSONObject().put("type", "text").put("text", userText + " What do you see in this photo?"));
                parts.put(new JSONObject().put("type", "image_url")
                        .put("image_url", new JSONObject().put("url", "data:image/jpeg;base64," + imageB64)));
                mm.put("content", parts);
            } else {
                mm.put("content", m[1]);
            }
            msgs.put(mm);
        }
        req.put("messages", msgs);
        return req;
    }

    private JSONObject postJson(String urlStr, JSONObject body, String apiKey) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setDoOutput(true);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes("UTF-8"));
        }
        int code = conn.getResponseCode();
        BufferedReader br = new BufferedReader(new InputStreamReader(
                code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        if (code < 200 || code >= 300) return null;
        return new JSONObject(sb.toString());
    }

    private JSONObject splitScene(String content) {
        JSONObject out = new JSONObject();
        String text = content == null ? "" : content.trim();
        int s = text.indexOf("```scene");
        if (s >= 0) {
            int e = text.indexOf("```", s + 8);
            if (e > s) {
                String json = text.substring(s + 8, e).trim();
                try { out.put("scene", new JSONObject(json)); } catch (Exception ignored) {}
                text = (text.substring(0, s) + text.substring(e + 3)).trim();
            }
        }
        try { out.put("text", text.isEmpty() ? "…" : text); } catch (Exception ignored) {}
        return out;
    }

    // ---------- Local fallback brain (works fully offline, no key) ----------
    private JSONObject localBrain(String text, boolean hasPhoto) {
        JSONObject out = new JSONObject();
        String t = text.toLowerCase(Locale.ROOT);
        try {
            // counting game: "count 5" / "عد 5" / "count to five"
            String numWord = null;
            String[] words = {"one","two","three","four","five","six","seven","eight","nine"};
            for (int i = 0; i < words.length; i++) if (t.contains(words[i])) numWord = words[i];
            java.util.regex.Matcher dm = java.util.regex.Pattern.compile("(\\d+)").matcher(t);
            Integer n = null;
            if (dm.find()) n = Integer.parseInt(dm.group(1));
            else if (numWord != null) n = ArraysIndex.of(words, numWord) + 1;
            if ((t.contains("count") || t.contains("عد") || t.contains("عاود")) && n != null && n >= 1 && n <= 9) {
                out.put("text", "يلا نلعبو! Count with me — tap the stars until we reach " + n + "! ⭐");
                out.put("scene", new JSONObject().put("type", "countGame").put("target", n));
                return out;
            }
            // simple math a+b / a-b
            java.util.regex.Matcher mm = java.util.regex.Pattern.compile("(\\d+)\\s*([+\\-x*])\\s*(\\d+)").matcher(t);
            if (mm.find()) {
                int a = Integer.parseInt(mm.group(1)); int b = Integer.parseInt(mm.group(3));
                char op = mm.group(2).charAt(0);
                int r = op == '+' ? a + b : op == '-' ? a - b : a * b;
                JSONArray items = new JSONArray();
                for (int i = 0; i < Math.min(r, 12); i++) {
                    items.put(new JSONObject()
                            .put("shape", i % 3 == 0 ? "rect" : (i % 3 == 1 ? "tri" : "circle"))
                            .put("x", 0.15 + 0.7 * ((i * 0.37) % 1))
                            .put("y", 0.3 + 0.4 * ((i * 0.61) % 1))
                            .put("label", String.valueOf(i + 1)));
                }
                out.put("text", a + " " + op + " " + b + " = " + r + "! Count the shapes with me!");
                out.put("scene", new JSONObject().put("type", "shapes").put("items", items));
                return out;
            }
            if (t.contains("color") || t.contains("colour") || t.contains("shape")
                    || t.contains("لون") || t.contains("شكل")) {
                JSONArray items = new JSONArray();
                String[] labels = {"red", "blue", "green", "yellow", "star"};
                for (int i = 0; i < 5; i++) {
                    items.put(new JSONObject()
                            .put("shape", i % 2 == 0 ? "circle" : "tri")
                            .put("x", 0.15 + i * 0.18).put("y", 0.45).put("label", labels[i]));
                }
                out.put("text", "Look! Circles and triangles in many colours. Which colour do you like most?");
                out.put("scene", new JSONObject().put("type", "shapes").put("items", items));
                return out;
            }
            if (hasPhoto) {
                out.put("text", "I took a photo! Add an AI provider key in Parent settings (⚙) and I can tell you what I see.");
                out.put("scene", new JSONObject().put("type", "emotion").put("name", "excited"));
                return out;
            }
            if (t.contains("hello") || t.contains("hi") || t.contains("سلام") || t.contains("مرحبا")) {
                out.put("text", "أهلا وسهلا! أنا BONO، صديقك الروبوت. شنو بغيتي نلعبو اليوم؟");
                out.put("scene", new JSONObject().put("type", "emotion").put("name", "excited"));
                return out;
            }
            out.put("text", "سمعتك مزيان! قولي: نلعبو لعبة العدّ (قول \"count 5\")، ولا ندير عملية حساب ليك (مثلاً 3 + 4)؟");
            out.put("scene", new JSONObject().put("type", "face"));
        } catch (Exception e) {
            try { out.put("text", "أنا هنا! جرب تقول count 5."); } catch (Exception ignored) {}
        }
        return out;
    }

    static class ArraysIndex {
        static int of(String[] a, String v) {
            for (int i = 0; i < a.length; i++) if (a[i].equals(v)) return i;
            return -1;
        }
    }

    // ---------- Parent administration (PIN gated; never exposed to JS) ----------
    private void parentGate() {
        final EditText pin = new EditText(this);
        pin.setHint("Parent PIN");
        pin.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle("🔒 Parent area")
                .setView(pin)
                .setPositiveButton("Unlock", (d, w) -> {
                    String entered = sha256("bono:" + pin.getText().toString().trim());
                    if (entered.equals(prefs.getString("pin_hash", ""))) showParentPanel();
                    else Toast.makeText(this, "Wrong PIN", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showParentPanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        EditText ep = field("AI endpoint (e.g. https://api.openai.com/v1)", prefs.getString("endpoint", ""));
        EditText key = field("API key (stored only on this device)", "");
        EditText model = field("Model (e.g. gpt-4o-mini)", prefs.getString("model", "gpt-4o-mini"));
        EditText voiceF = field("Voice (alloy/shimmer/nova/echo/fable/onyx)", prefs.getString("voice", "alloy"));
        EditText newPin = field("New PIN (leave empty to keep)", "");
        col.addView(ep); col.addView(key); col.addView(model); col.addView(voiceF); col.addView(newPin);
        ScrollView panelScroll = new ScrollView(this);
        panelScroll.addView(col);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("⚙ Parent settings")
                .setView(panelScroll)
                .setPositiveButton("Save", (d, w) -> {
                    SharedPreferences.Editor ed = prefs.edit();
                    ed.putString("endpoint", ep.getText().toString().trim());
                    String k = key.getText().toString().trim();
                    if (!k.isEmpty()) ed.putString("api_key", k);
                    ed.putString("model", model.getText().toString().trim());
                    String vf = voiceF.getText().toString().trim();
                    if (!vf.isEmpty()) ed.putString("voice", vf);
                    String np = newPin.getText().toString().trim();
                    if (!np.isEmpty()) ed.putString("pin_hash", sha256("bono:" + np));
                    ed.apply();
                    Toast.makeText(this, "Saved on device", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .create();
        dlg.setButton(AlertDialog.BUTTON_NEUTRAL, "More…", (d, w) -> showParentMore());
        dlg.show();
    }

    private volatile boolean realtimeOn = false;

    private void showParentMore() {
        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        boolean isDo = false;
        try { isDo = dpm.isDeviceOwnerApp(getPackageName()); } catch (Exception ignored) {}
        final boolean isDoFinal = isDo;

        TextView info = new TextView(this);
        info.setText("Device Owner active: " + isDoFinal + "\n"
                + "Realtime: " + (realtimeOn ? "ON" : "off") + "\n"
                + "(Provisioning / Lock Task requires explicit owner approval — never auto-applied.)");
        info.setPadding(24, 16, 24, 8);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(16, 8, 16, 8);
        col.addView(info);
        addBtn(col, realtimeOn ? "⏹ Stop Realtime session" : "▶ Start Realtime session (mic + voice)", v -> {
            realtimeOn = !realtimeOn;
            if (realtimeOn) {
                String model = prefs.getString("realtime_model", "gpt-realtime-mini").trim();
                String voice = prefs.getString("voice", "alloy").trim();
                js("window.BONO_RT_START&&BONO_RT_START(" + JSONObject.quote(model) + "," + JSONObject.quote(voice) + ")");
                Toast.makeText(this, "Realtime starting… speak after 'live'", Toast.LENGTH_SHORT).show();
            } else {
                js("window.BONO_RT_STOP&&BONO_RT_STOP()");
                Toast.makeText(this, "Realtime stopped", Toast.LENGTH_SHORT).show();
            }
        });
        addBtn(col, "📷 Send camera view to Realtime", v -> {
            js("window.AndroidBridge&&AndroidBridge.requestRealtimeImage()");
        });
        addBtn(col, "🧪 Agent tests + Net/BT", v -> runAgentTestsAndNet());
        addBtn(col, "🔒 Start Lock Task (needs DO)", v -> {
            if (!isDoFinal) {
                Toast.makeText(this, "Lock Task needs Device Owner first (approval gated)", Toast.LENGTH_LONG).show();
                return;
            }
            try { startLockTask(); } catch (Exception e) {
                Toast.makeText(this, "Lock Task failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
        final EditText devMsgField = field("Dev message to agent (transcript stays in parent area)", "");
        col.addView(devMsgField);
        addBtn(col, "➤ Send dev message", v -> {
            String m = devMsgField.getText().toString().trim();
            if (!m.isEmpty()) { devMsgField.setText(""); sendChat(m); }
        });
        addBtn(col, "🧹 Clear conversation memory", v -> {
            memory.wipe();
            Toast.makeText(this, "Conversation memory cleared", Toast.LENGTH_SHORT).show();
        });
        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        new AlertDialog.Builder(this)
                .setTitle("Device protection")
                .setView(sv)
                .setNegativeButton("Close", null)
                .show();
    }

    private void runAgentTestsAndNet() {
        if (agent == null) {
            Toast.makeText(this, "Agent core unavailable", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "Running agent acceptance tests…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            java.util.List<String> res = agent.runAcceptanceTests();
            StringBuilder sb = new StringBuilder();
            int pass = 0;
            for (String r : res) { sb.append(r).append("\n"); if (r.startsWith("PASS")) pass++; }
            final String title = "Agent tests: " + pass + "/" + res.size() + " PASS";
            final String body = sb.toString();
            ui.post(() -> new AlertDialog.Builder(this).setTitle(title)
                    .setMessage(body)
                    .setPositiveButton("OK", null).show());
        }).start();
    }

    private void parentNetTest() {
        StringBuilder sb = new StringBuilder();
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.NetworkCapabilities cap = cm.getNetworkCapabilities(cm.getActiveNetwork());
            sb.append("network=").append(cap == null ? "none" :
                    ("wifi=" + cap.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                     + " validated=" + cap.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)));
        } catch (Exception e) { sb.append("net err ").append(e.getMessage()); }
        try {
            android.bluetooth.BluetoothAdapter ba = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (ba == null) sb.append("\nbluetooth: none");
            else if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                sb.append("\nbluetooth: state=").append(ba.getState()).append(" name=").append(ba.getName());
            } else sb.append("\nbluetooth: BLUETOOTH_CONNECT not granted yet");
        } catch (Exception e) { sb.append("\nbt err ").append(e.getMessage()); }
        new AlertDialog.Builder(this).setTitle("Connectivity")
                .setMessage(sb.toString()).setPositiveButton("OK", null).show();
    }

    private EditText field(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        if (value != null && !value.isEmpty()) e.setText(value);
        return e;
    }

    private String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    // ---------- motion sensors -> graphics tilt ----------
    @Override public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_GAME_ROTATION_VECTOR) {
            long now = System.currentTimeMillis();
            if (now - lastTiltMs < 90) return;
            float x = e.values[0], y = e.values[1], z = e.values[2];
            float w = e.values.length > 3 ? e.values[3] : (float) Math.sqrt(Math.max(0, 1 - x*x - y*y - z*z));
            js("window.BONO_ORIENT&&BONO_ORIENT([" + w + "," + x + "," + y + "," + z + "])");
            return;
        }
        if (e.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        long now = System.currentTimeMillis();
        if (now - lastTiltMs < 120) return;
        lastTiltMs = now;
        float x = e.values[0] / 9.81f, y = e.values[1] / 9.81f;
        if (agent != null) agent.onOrientation(e.values[0], e.values[1], e.values[2]);
        js("window.BONO_TILT&&BONO_TILT(" + x + "," + y + ")");
    }
    @Override public void onAccuracyChanged(Sensor s, int a) {}

    @Override protected void onDestroy() {
        try { if (recognizer != null) recognizer.destroy(); } catch (Exception ignored) {}
        try { if (tts != null) tts.shutdown(); } catch (Exception ignored) {}
        try {
            SensorManager sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
            sm.unregisterListener(this);
        } catch (Exception ignored) {}
        super.onDestroy();
    }
}
