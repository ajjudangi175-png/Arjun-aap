package com.arjun;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.media.AudioManager;
import android.net.Uri;
import android.os.*;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.telecom.TelecomManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;

public class ArjunService extends Service implements RecognitionListener {
    static final StringBuilder LOG = new StringBuilder();
    private static final String URL_API =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final JSONArray history = new JSONArray();
    private final Runnable listenTask = this::listen;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean running, busy;
    private long awakeUntil, confirmUntil;
    private String pendingNumber;
    private Runnable afterSpeech;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("arjun", "Arjun", NotificationManager.IMPORTANCE_LOW));
        }
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(1, note("अर्जुन सुन रहा है"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(1, note("अर्जुन सुन रहा है"));
        }
        running = true;
        tts = new TextToSpeech(this, s -> {
            if (s == TextToSpeech.SUCCESS) tts.setLanguage(new Locale("hi", "IN"));
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            public void onStart(String id) {}
            public void onDone(String id) { done(); }
            public void onError(String id) { done(); }
        });
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(this);
        log("बोलिए: अर्जुन");
        listenLater(1000);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) { return START_NOT_STICKY; }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (recognizer != null) recognizer.destroy();
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }

    private Notification note(String text) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, "arjun") : new Notification.Builder(this);
        PendingIntent open = PendingIntent.getActivity(this, 0,
            new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return b.setContentTitle("Arjun").setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open).setOngoing(true).build();
    }

    private void log(String s) { LOG.append(s).append("\n\n"); }

    private void listenLater(long ms) {
        handler.removeCallbacks(listenTask);
        handler.postDelayed(listenTask, ms);
    }

    private void listen() {
        if (!running || busy) return;
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am.getMode() != AudioManager.MODE_NORMAL) { listenLater(3000); return; }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN");
        recognizer.cancel();
        recognizer.startListening(i);
    }

    @Override
    public void onResults(Bundle results) {
        ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (list == null || list.isEmpty()) { listenLater(500); return; }
        String text = list.get(0).toLowerCase(Locale.ROOT).trim();
        long now = System.currentTimeMillis();
        boolean named = text.contains("arjun") || text.contains("अर्जुन");
        if (!named && now > awakeUntil && now > confirmUntil) { listenLater(500); return; }
        String q = text.replace("arjun", "").replace("अर्जुन", "").trim();
        busy = true;
        if (q.isEmpty()) { speak("जी, बोलिए"); return; }
        log("आप: " + q);
        try {
            command(q);
        } catch (Exception e) {
            speak("यह काम नहीं हो पाया");
            log("Error: " + e);
        }
    }

    private void command(String q) {
        if (pendingNumber != null) {
            String number = pendingNumber;
            pendingNumber = null;
            boolean yes = q.matches("(हाँ|हां|हा|haan|han|yes)( .*)?");
            if (yes && System.currentTimeMillis() <= confirmUntil) {
                confirmUntil = 0;
                afterSpeech = () -> call(number);
                speak("कॉल लगा रहा हूँ");
                return;
            }
            confirmUntil = 0;
            speak("ठीक है, कॉल नहीं किया");
            return;
        }
                if (q.contains("चार्ट") || q.contains("chart")) {
            String key = getSharedPreferences("arjun", MODE_PRIVATE).getString("key", "");
            GrowwReader.analyze(key, reply -> { if (running) speak(reply); });
            return;
                }
        if (q.matches(".*(कॉल|काल|फोन करो|फ़ोन करो|फोन लगाओ|फ़ोन लगाओ|call).*")) {
            String who = q.replaceAll("कॉल|काल|फोन|फ़ोन|call|करो|कर दो|करें|लगाओ|लगा दो", " ")
                .replaceAll("(^| )(को|पर|एक)(?= |$)", " ").replaceAll("\\s+", " ").trim();
            prepareCall(who);
        } else if (q.matches(".*(खोलो|खोल दो|खोलें|ओपन|open).*")) {
            String app = q.replaceAll("खोलो|खोल दो|खोलें|ओपन करो|ओपन|open|ऐप|एप", " ")
                .replaceAll("\\s+", " ").trim();
            openApp(app);
        } else {
            ask(q);
        }
    }

    private String latin(String s) {
        if (Build.VERSION.SDK_INT >= 29) {
            s = android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII").transliterate(s);
        }
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private String skeleton(String s) {
        return latin(s).replace("ph", "f").replace('w', 'v')
            .replaceAll("[aeiouyh]", "").replaceAll("(.)\\1+", "$1");
    }

    private void prepareCall(String who) {
        String digits = who.replaceAll("[^0-9]", "");
        if (digits.length() >= 3) { confirm(digits, digits); return; }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            speak("कॉन्टैक्ट की अनुमति दीजिए"); return;
        }
        String want = skeleton(who);
        if (want.isEmpty()) { speak("किसे कॉल करना है, नाम के साथ बोलिए"); return; }
        LinkedHashMap<String, String> exact = new LinkedHashMap<>();
        LinkedHashMap<String, String> close = new LinkedHashMap<>();
        try (Cursor c = getContentResolver().query(Phone.CONTENT_URI,
                new String[]{Phone.DISPLAY_NAME, Phone.NUMBER}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String name = c.getString(0), number = c.getString(1);
                if (name == null || number == null) continue;
                if (latin(name).equals(latin(who))) exact.put(name, number);
                else if (skeleton(name).equals(want)) close.put(name, number);
            }
        }
        LinkedHashMap<String, String> found = exact.isEmpty() ? close : exact;
        if (found.isEmpty()) { speak(who + " नाम का कॉन्टैक्ट नहीं मिला"); return; }
        if (found.size() > 1) {
            speak("कई नाम मिले: " + String.join(", ", found.keySet()) + "। पूरा नाम बोलकर दोबारा कहिए");
            return;
        }
        String name = found.keySet().iterator().next();
        confirm(name, found.get(name));
    }

    private void confirm(String name, String number) {
        pendingNumber = number;
        confirmUntil = Long.MAX_VALUE;
        afterSpeech = () -> confirmUntil = System.currentTimeMillis() + 10000;
        speak(name + " को कॉल करूँ? हाँ या ना बोलिए");
    }

    private void call(String number) {
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            speak("फ़ोन की अनुमति दीजिए"); return;
        }
        getSystemService(TelecomManager.class).placeCall(Uri.fromParts("tel", number, null), new Bundle());
    }

    private void openApp(String spoken) {
        String[][] alias = {{"व्हाट्सएप", "whatsapp"}, {"व्हाट्सऐप", "whatsapp"}, {"वॉट्सऐप", "whatsapp"},
            {"यूट्यूब", "youtube"}, {"कैमरा", "camera"}, {"क्रोम", "chrome"}, {"फेसबुक", "facebook"},
            {"इंस्टाग्राम", "instagram"}, {"मैप", "maps"}, {"फोनपे", "phonepe"}, {"फोन पे", "phonepe"},
            {"पेटीएम", "paytm"}, {"सेटिंग", "settings"}, {"गूगल", "google"}};
        for (String[] a : alias) if (spoken.startsWith(a[0])) { spoken = a[1]; break; }
        if (!Settings.canDrawOverlays(this)) {
            speak("पहले दूसरे ऐप के ऊपर दिखने की अनुमति दीजिए"); return;
        }
        String want = latin(spoken), bones = skeleton(spoken);
        if (want.isEmpty()) { speak("ऐप का नाम बोलिए"); return; }
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        ResolveInfo best = null;
        int score = 0;
        for (ResolveInfo r : pm.queryIntentActivities(main, 0)) {
            String label = r.loadLabel(pm).toString();
            int s = latin(label).equals(want) ? 3
                : latin(label).startsWith(want) ? 2
                : (!bones.isEmpty() && skeleton(label).equals(bones)) ? 1 : 0;
            if (s > score) { score = s; best = r; }
        }
        if (best == null) { speak(spoken + " ऐप नहीं मिला"); return; }
        Intent go = pm.getLaunchIntentForPackage(best.activityInfo.packageName);
        if (go == null) { speak("यह ऐप नहीं खुल सकता"); return; }
        startActivity(go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        speak(best.loadLabel(pm) + " खोल रहा हूँ");
    }

    private void ask(String question) {
        String key = getSharedPreferences("arjun", MODE_PRIVATE).getString("key", "");
        if (key.isEmpty()) { speak("पहले A P I key डालिए"); return; }
        new Thread(() -> {
            String reply;
            try {
                JSONObject user = message("user", question);
                JSONArray contents = new JSONArray();
                synchronized (history) {
                    for (int n = 0; n < history.length(); n++) contents.put(history.get(n));
                }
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
                String raw;
                try (Scanner s = new Scanner(code == 200 ? c.getInputStream() : c.getErrorStream(), "UTF-8")) {
                    raw = s.useDelimiter("\\A").next();
                }
                if (code != 200) {
                    log("Error " + code + ": " + raw.replace(key, "***"));
                    reply = "सर्वर से गड़बड़ी आई, कोड " + code;
                } else {
                    reply = new JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                    synchronized (history) {
                        history.put(user);
                        history.put(message("model", reply));
                        while (history.length() > 10) history.remove(0);
                    }
                }
            } catch (Exception e) {
                log("Error: " + String.valueOf(e).replace(key, "***"));
                reply = "इंटरनेट या जवाब में दिक्कत है";
            }
            String out = reply;
            handler.post(() -> { if (running) speak(out); });
        }).start();
    }

    private JSONObject message(String role, String text) throws org.json.JSONException {
        return new JSONObject().put("role", role)
            .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private void speak(String text) {
        log("अर्जुन: " + text);
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "r") != TextToSpeech.SUCCESS) done();
    }

    private void done() {
        handler.post(() -> {
            busy = false;
            awakeUntil = System.currentTimeMillis() + 8000;
            Runnable next = afterSpeech;
            afterSpeech = null;
            if (next != null) {
                try { next.run(); } catch (Exception e) { log("Error: " + e); }
            }
            listenLater(500);
        });
    }

    @Override public void onError(int error) {
        getSystemService(NotificationManager.class).notify(1, note("सुन रहा है (पिछला कोड " + error + ")"));
        listenLater(1500);
    }
    @Override public void onReadyForSpeech(Bundle p) {}
    @Override public void onBeginningOfSpeech() {}
    @Override public void onRmsChanged(float v) {}
    @Override public void onBufferReceived(byte[] bytes) {}
    @Override public void onEndOfSpeech() {}
    @Override public void onPartialResults(Bundle p) {}
    @Override public void onEvent(int type, Bundle p) {}
              }
      
