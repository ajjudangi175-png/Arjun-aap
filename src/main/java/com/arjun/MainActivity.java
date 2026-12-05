package com.arjun;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.widget.*;

public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView log;
    private final Runnable refresh = new Runnable() {
        public void run() {
            log.setText(ArjunService.LOG.toString());
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences prefs = getSharedPreferences("arjun", MODE_PRIVATE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 60, 40, 40);

        EditText key = new EditText(this);
        key.setHint("Gemini API key");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setText(prefs.getString("key", ""));
        root.addView(key);

        button(root, "1. Key save karein", () -> {
            prefs.edit().putString("key", key.getText().toString().trim()).apply();
            Toast.makeText(this, "Save ho gayi", Toast.LENGTH_SHORT).show();
        });
        button(root, "2. Permissions dein", () -> {
            String[] p = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE,
                    Manifest.permission.READ_CONTACTS, Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE,
                    Manifest.permission.READ_CONTACTS};
            requestPermissions(p, 1);
        });
        button(root, "3. Dusre app ke upar dikhne dein", () -> startActivity(new Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        button(root, "4. Arjun CHALU karein", () -> {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Pehle mic permission dein", Toast.LENGTH_LONG).show();
                return;
            }
            Intent s = new Intent(this, ArjunService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(s); else startService(s);
        });
        button(root, "Arjun BAND karein", () -> stopService(new Intent(this, ArjunService.class)));

        log = new TextView(this);
        log.setTextSize(16);
        log.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(log);
        root.addView(scroll);
        setContentView(root);
    }

    private void button(LinearLayout root, String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(v -> action.run());
        root.addView(b);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresh);
    }
}
