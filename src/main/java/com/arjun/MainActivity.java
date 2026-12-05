package com.arjun;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Scanner;

public class MainActivity extends Activity implements RecognitionListener {
    private static final String URL_API =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final JSONArray history = new JSONArray();
    private final Runnable listenTask = this::listen;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private SharedPreferences prefs;
    private EditText keyBox;
    private TextView log;
    private boolean visible, busy;
    private long awakeUntil;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("arjun", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 60, 40, 40);
        keyBox = new EditText(this);
        keyBox.setHint("Gemini API key yahan paste karein");
        keyBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyBox.setText(prefs.getString("key", ""));
        Button save = new Button(this);
        save.setText("Save karein");
        save.setOnClickListener(v -> {
            prefs.edit().putString("key", keyBox.getText().toString().trim()).apply();
            show("Key save ho gayi. Ab bolein: Arjun");
        });
        log = new TextView(this);
        log.setTextSize(18);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(log);
        root.addView(keyBox);
        root.addView(save);
        root.addView(scroll);
        setContentView(root);

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) tts.setLanguage(new Locale("hi", "IN"));
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            public void onStart(String id) {}
            public void onDone(String id) { finishSpeaking(); }
            public void onError(String id) { finishSpeaking(); }
        });

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            show("Is phone me speech recognition nahi mila. Google app install/update karein.");
            return;
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(this);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        }
        show("Bolein: Arjun");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        listenLater(500);
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        listenLater(500);
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        handler.removeCallbacks(listenTask);
        if (recognizer != null) recognizer.cancel();
    }

    @Override
    protected void onDestroy() {
        if (recognizer != null) recognizer.destroy();
        tts.shutdown();
        super.onDestroy();
    }

    private void listenLater(long ms) {
        handler.removeCallbacks(listenTask);
        handler.postDelayed(listenTask, ms);
    }

    private void listen() {
        if (!visible || busy || recognizer == null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN");
        recognizer.startListening(i);
    }

    @Override
    public void onResults(Bundle results) {
        ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (list == null || list.isEmpty()) { listenLater(500); return; }
        String text = list.get(0);
        String lower = text.toLowerCase(Locale.ROOT);
        boolean named = lower.contains("arjun") || text.contains("अर्जुन");
        if (!named && System.currentTimeMillis() > awakeUntil) { listenLater(500); return; }
        String question = text.replaceAll("(?i)arjun", "").replace("अर्जुन", "").trim();
        busy = true;
        if (question.isEmpty()) { speak("जी, बोलिए"); return; }
        show("Aap: " + question);
        ask(question);
    }

    private void ask(String question) {
        String key = prefs.getString("key", "");
        if (key.isEmpty()) { speak("पहले A P I key डालिए"); return; }
        new Thread(() -> {
            String reply;
            try {
                JSONObject user = message("user", question);
                JSONArray contents = new JSONArray();
                for (int n = 0; n < history.length(); n++) contents.put(history.get(n));
                contents.put(user);
                JSONObject system = new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text",
                    "Tumhara naam Arjun hai. Hindi me Devanagari lipi me, 2-3 chhote vakyon me, bina markdown ke jawab do.")));
                JSONObject body = new JSONObject().put("system_instruction", system).put("contents", contents);

                HttpURLConnection c = (HttpURLConnection) new URL(URL_API).openConnection();
                c.setRequestMethod("POST");
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("x-goog-api-key", key);
                c.setDoOutput(true);
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body.toString().getBytes("UTF-8"));
                }
                int code = c.getResponseCode();
                if (code != 200) {
                    reply = code == 429 ? "आज या इस मिनट की फ्री लिमिट पूरी हो गई है"
                                        : "सर्वर से गड़बड़ी आई, कोड " + code;
                } else {
                    String raw;
                    try (Scanner s = new Scanner(c.getInputStream(), "UTF-8")) {
                        raw = s.useDelimiter("\\A").next();
                    }
                    reply = new JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                    synchronized (history) {
                        history.put(user);
                        history.put(message("model", reply));
                        while (history.length() > 10) history.remove(0);
                    }
                }
            } catch (Exception e) {
                reply = "इंटरनेट या जवाब में दिक्कत है";
            }
            String out = reply;
            runOnUiThread(() -> speak(out));
        }).start();
    }

    private JSONObject message(String role, String text) throws org.json.JSONException {
        return new JSONObject().put("role", role)
            .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private void speak(String text) {
        show("Arjun: " + text);
        if (!visible || tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "r") != TextToSpeech.SUCCESS) {
            finishSpeaking();
        }
    }

    private void finishSpeaking() {
        runOnUiThread(() -> {
            busy = false;
            awakeUntil = System.currentTimeMillis() + 10000;
            listenLater(400);
        });
    }

    private void show(String s) { log.append(s + "\n\n"); }

    @Override public void onError(int error) { listenLater(1000); }
    @Override public void onReadyForSpeech(Bundle p) {}
    @Override public void onBeginningOfSpeech() {}
    @Override public void onRmsChanged(float v) {}
    @Override public void onBufferReceived(byte[] bytes) {}
    @Override public void onEndOfSpeech() {}
    @Override public void onPartialResults(Bundle p) {}
    @Override public void onEvent(int type, Bundle p) {}
  }
