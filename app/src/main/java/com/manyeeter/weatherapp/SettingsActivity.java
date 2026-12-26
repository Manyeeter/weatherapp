package com.manyeeter.weatherapp;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** Settings screen using table-driven unit radio groups and off-thread cache stats. */
public class SettingsActivity extends Activity {

    private interface StrPick { void pick(String val); }

    private static final int NOTIFICATION_PERMISSION_REQUEST = 44;

    private Prefs prefs;
    private Switch swDailyNotification;
    private ThemeManager.Colors colors;
    private String appliedThemeKey;
    private TextView textThemeName, textCacheInfo, textUpdateStatus;
    private Button btnCheckUpdates;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new Prefs(this);
        appliedThemeKey = ThemeManager.styleKey(this, prefs);
        setTheme(ThemeManager.styleRes(this, prefs));
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        colors = ThemeManager.colors(this);
        Ui.applyWindowColors(this, colors.bg, colors.bgDeep, colors.light);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        textThemeName = findViewById(R.id.textThemeName);
        textCacheInfo = findViewById(R.id.textCacheInfo);
        findViewById(R.id.rowAppearance).setOnClickListener(v ->
                startActivity(new Intent(this, AppearanceActivity.class)));

        LinearLayout units = findViewById(R.id.unitsCard);
        addOptionRow(units, R.string.temperature,
                new String[]{"c", "f"}, new int[]{R.string.unit_celsius, R.string.unit_fahrenheit},
                prefs.isCelsius() ? "c" : "f", v -> prefs.setCelsius("c".equals(v)));
        addOptionRow(units, R.string.wind_speed,
                new String[]{"kmh", "mph", "ms"}, new int[]{R.string.wind_kmh, R.string.wind_mph, R.string.wind_ms},
                prefs.windUnit(), v -> prefs.setWindUnit(v));
        addOptionRow(units, R.string.pressure,
                new String[]{"hpa", "inhg", "mmhg"}, new int[]{R.string.pressure_hpa, R.string.pressure_inhg, R.string.pressure_mmhg},
                prefs.pressureUnit(), v -> prefs.setPressureUnit(v));
        addOptionRow(units, R.string.precipitation,
                new String[]{"mm", "in"}, new int[]{R.string.precip_mm, R.string.precip_in},
                prefs.precipUnit(), v -> prefs.setPrecipUnit(v));
        addOptionRow(units, R.string.visibility,
                new String[]{"auto", "km", "mi"}, new int[]{R.string.distance_auto, R.string.distance_km, R.string.distance_mi},
                prefs.distanceUnit(), v -> prefs.setDistanceUnit(v));
        addOptionRow(units, R.string.clock_format,
                new String[]{"24", "12"}, new int[]{R.string.clock_24, R.string.clock_12},
                prefs.clock24() ? "24" : "12", v -> prefs.setClock24("24".equals(v)));

        LinearLayout refreshSlot = findViewById(R.id.refreshSlot);
        addOptionRow(refreshSlot, R.string.auto_refresh,
                new String[]{"0", "5", "15", "30", "60"},
                new int[]{R.string.refresh_off, R.string.refresh_5, R.string.refresh_15, R.string.refresh_30, R.string.refresh_60},
                String.valueOf(prefs.autoRefreshMinutes()),
                v -> prefs.setAutoRefreshMinutes(Integer.parseInt(v)));

        Switch swResume = findViewById(R.id.swRefreshResume);
        swResume.setChecked(prefs.refreshOnResume());
        swResume.setOnCheckedChangeListener((b, chk) -> prefs.setRefreshOnResume(chk));

        swDailyNotification = findViewById(R.id.swDailyNotification);
        swDailyNotification.setChecked(prefs.dailyNotification());
        swDailyNotification.setOnCheckedChangeListener((b, chk) -> setDailyNotification(chk));

        LinearLayout updateFreqSlot = findViewById(R.id.updateFreqSlot);
        addOptionRow(updateFreqSlot, R.string.update_check_frequency,
                new String[]{"0", "1440", "10080", "43200"},
                new int[]{R.string.update_freq_off, R.string.update_freq_daily,
                        R.string.update_freq_weekly, R.string.update_freq_monthly},
                String.valueOf(prefs.updateCheckMinutes()),
                v -> prefs.setUpdateCheckMinutes(Integer.parseInt(v)));

        textUpdateStatus = findViewById(R.id.textUpdateStatus);
        btnCheckUpdates = findViewById(R.id.btnCheckUpdates);
        textUpdateStatus.setText(getString(R.string.update_current_version,
                UpdateChecker.currentVersion(this)));
        btnCheckUpdates.setOnClickListener(v -> {
            btnCheckUpdates.setEnabled(false);
            textUpdateStatus.setText(R.string.update_checking);
            UpdateChecker.checkAsync(this, prefs, true, (release, error) -> {
                if (isFinishing() || isDestroyed()) return;
                btnCheckUpdates.setEnabled(true);
                if (error != null) {
                    textUpdateStatus.setText(R.string.update_check_failed);
                } else if (release == null) {
                    textUpdateStatus.setText(getString(R.string.update_status_latest,
                            UpdateChecker.currentVersion(this)));
                } else {
                    textUpdateStatus.setText(getString(R.string.update_status_available, release.version()));
                    UpdateChecker.showUpdateDialog(this, colors, release);
                }
            });
        });

        findViewById(R.id.btnClearCache).setOnClickListener(v -> {
            WeatherApi.clearMemoryCache();
            WeatherOverlay.clearMemoryCache();
            HazardEvents.clearMemoryCache();
            AppCore.IO.execute(() -> {
                prefs.clearCache();
                AppCore.MAIN.post(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        refreshCacheInfoAsync();
                        Toast.makeText(this, R.string.cache_cleared, Toast.LENGTH_SHORT).show();
                    }
                });
            });
        });

        findViewById(R.id.btnResetSettings).setOnClickListener(v -> {
            prefs.resetSettings();
            DailyWeatherNotifier.cancel(this);
            Toast.makeText(this, R.string.settings_reset, Toast.LENGTH_SHORT).show();
            finish();
            startActivity(new Intent(this, SettingsActivity.class));
        });

        updateThemeName();
        refreshCacheInfoAsync();
    }

    private void setDailyNotification(boolean enabled) {
        if (!enabled) {
            prefs.setDailyNotification(false);
            DailyWeatherNotifier.cancel(this);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    NOTIFICATION_PERMISSION_REQUEST);
            return;
        }
        enableDailyNotification();
    }

    private void enableDailyNotification() {
        prefs.setDailyNotification(true);
        DailyWeatherNotifier.schedule(this);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != NOTIFICATION_PERMISSION_REQUEST) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            enableDailyNotification();
        } else {
            prefs.setDailyNotification(false);
            if (swDailyNotification != null) swDailyNotification.setChecked(false);
            Toast.makeText(this, R.string.daily_notification_permission_denied,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void addOptionRow(LinearLayout parent, int labelRes, String[] keys, int[] titleRes,
                              String selectedKey, StrPick onPick) {
        TextView label = Ui.label(this, getString(labelRes), colors.textSoft, 13, false);
        LinearLayout.LayoutParams llp = Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, Ui.dp(this, 8), 0);
        parent.addView(label, llp);

        RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(LinearLayout.HORIZONTAL);
        ContextThemeWrapper styled = new ContextThemeWrapper(this, R.style.Widget_Radio);
        int gap = Ui.dp(this, 16), h = Ui.dp(this, 44);
        int checkedId = View.NO_ID;
        for (int i = 0; i < keys.length; i++) {
            RadioButton rb = new RadioButton(styled);
            int vid = View.generateViewId();
            rb.setId(vid);
            rb.setText(titleRes[i]);
            rb.setTextColor(colors.text);
            rb.setTextSize(14);
            rb.setButtonTintList(android.content.res.ColorStateList.valueOf(colors.accent));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, h);
            if (i > 0) rlp.setMarginStart(gap);
            rg.addView(rb, rlp);
            if (keys[i].equals(selectedKey)) checkedId = vid;
        }
        if (checkedId != View.NO_ID) rg.check(checkedId);
        rg.setOnCheckedChangeListener((group, id) -> {
            for (int i = 0; i < rg.getChildCount(); i++) {
                if (rg.getChildAt(i).getId() == id) { onPick.pick(keys[i]); break; }
            }
        });
        parent.addView(rg);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!appliedThemeKey.equals(ThemeManager.styleKey(this, prefs))) { recreate(); return; }
        UpdateChecker.resumePendingUpdate(this);
        updateThemeName();
        refreshCacheInfoAsync();
    }

    private void updateThemeName() {
        String var = ThemeManager.isLight(this, prefs) ? "light" : "dark";
        textThemeName.setText(ThemeManager.label(prefs.themeId()) + " · "
                + ThemeManager.modeLabel(prefs.themeMode()) + " (" + var + ")");
    }

    private void refreshCacheInfoAsync() {
        AppCore.IO.execute(() -> {
            long[] st = prefs.cacheStats();
            AppCore.MAIN.post(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    textCacheInfo.setText(getString(R.string.cache_info, (int) st[0], formatBytes(st[1])));
                }
            });
        });
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0);
        return String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
