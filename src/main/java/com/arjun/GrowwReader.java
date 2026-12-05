package com.arjun;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.util.Base64;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Scanner;
import java.util.function.Consumer;

public class GrowwReader extends AccessibilityService {
    private static GrowwReader instance;

    @Override protected void onServiceConnected() { instance = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}
    @Override public void onDestroy() { instance = null; super.onDestroy(); }

    static void analyze(String key, Consumer<String> done) {
        GrowwReader s = instance;
        if (android.os.Build.VERSION.SDK_INT < 30 || s == null) {
            done.accept("पहले एक्सेसिबिलिटी में अर्जुन चालू कीजिए"); return;
        }
        AccessibilityNodeInfo root = s.getRootInActiveWindow();
        if (root == null || !"com.nextbillion.groww".contentEquals(String.valueOf(root.getPackageName()))) {
            done.accept("पहले ग्रो में चार्ट खोलिए"); return;
        }
        s.takeScreenshot(Display.DEFAULT_DISPLAY, s.getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult r) {
                Bitmap b = Bitmap.wrapHardwareBuffer(r.getHardwareBuffer(), r.getColorSpace())
                    .copy(Bitmap.Config.ARGB_8888, false);
                r.getHardwareBuffer().close();
                new Thread(() -> {
                    String reply = send(key, b);
                    s.getMainExecutor().execute(() -> done.accept(reply));
                }).start();
            }
            @Override public void onFailure(int code) {
                done.accept("स्क्रीनशॉट नहीं बन पाया, कोड " + code);
            }
        });
    }

    private static String send(String key, Bitmap b) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 85, bytes);
            String ask = "Is chart screenshot ka educational analysis Hindi (Devanagari) me, bina markdown, "
                + "5-6 chhote vakyon me do: timeframe, trend (up, down, sideways), anumanit support aur "
                + "resistance, dikh rahe candle ya indicator, aur kis level ke upar ya neeche trend badal "
                + "sakta hai. Buy, sell, target ya stoploss ki salah mat do. Jo saaf na dikhe, wo mat gadho.";
            JSONObject image = new JSONObject().put("mime_type", "image/jpeg")
                .put("data", Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP));
            JSONArray parts = new JSONArray().put(new JSONObject().put("text", ask))
                .put(new JSONObject().put("inline_data", image));
            JSONObject body = new JSONObject().put("contents",
                new JSONArray().put(new JSONObject().put("parts", parts)));
            HttpURLConnection c = (HttpURLConnection) new URL(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent")
                .openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("x-goog-api-key", key);
            c.setDoOutput(true);
            try (OutputStream o = c.getOutputStream()) {
                o.write(body.toString().getBytes("UTF-8"));
            }
            if (c.getResponseCode() != 200) return "सर्वर से गड़बड़ी आई, कोड " + c.getResponseCode();
            try (Scanner in = new Scanner(c.getInputStream(), "UTF-8")) {
                String raw = in.useDelimiter("\\A").next();
                return new JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
                    + " यह सिर्फ़ जानकारी है, ट्रेड की सलाह नहीं।";
            }
        } catch (Exception e) {
            return "चार्ट का विश्लेषण नहीं हो पाया";
        }
    }
              }
