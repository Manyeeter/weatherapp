package com.manyeeter.weatherapp;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;

/** Appearance menu: Omarchy themes, dark/light override, and weather tinting. */
public class AppearanceActivity extends Activity {

    private Prefs prefs;
    private String appliedThemeKey;
    private LinearLayout themeList;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new Prefs(this);
        appliedThemeKey = ThemeManager.styleKey(this, prefs);
        setTheme(ThemeManager.styleRes(this, prefs));
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_appearance);
        ThemeManager.Colors cur = ThemeManager.colors(this);
        Ui.applyWindowColors(this, cur.bg, cur.bgDeep, cur.light);

        themeList = findViewById(R.id.themeList);
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        RadioGroup rgMode = findViewById(R.id.rgThemeMode);
        String mode = prefs.themeMode();
        rgMode.check("dark".equals(mode) ? R.id.rbModeDark
                : ("light".equals(mode) ? R.id.rbModeLight : R.id.rbModeSystem));
        rgMode.setOnCheckedChangeListener((g, id) -> {
            String nm = id == R.id.rbModeDark ? ThemeManager.MODE_DARK
                    : (id == R.id.rbModeLight ? ThemeManager.MODE_LIGHT : ThemeManager.MODE_SYSTEM);
            if (!nm.equals(prefs.themeMode())) {
                prefs.setThemeMode(nm);
                if (!appliedThemeKey.equals(ThemeManager.styleKey(this, prefs))) recreate();
            }
        });

        Switch swTint = findViewById(R.id.swTint);
        swTint.setChecked(prefs.weatherTint());
        swTint.setOnCheckedChangeListener((b, chk) -> prefs.setWeatherTint(chk));

        buildThemeRows(cur);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!appliedThemeKey.equals(ThemeManager.styleKey(this, prefs))) recreate();
    }

    private void buildThemeRows(ThemeManager.Colors current) {
        boolean light = ThemeManager.isLight(this, prefs);
        int radius = getResources().getDimensionPixelSize(R.dimen.radius);
        int pad = getResources().getDimensionPixelSize(R.dimen.card_padding);
        int gap = getResources().getDimensionPixelSize(R.dimen.card_gap);
        int stroke = Ui.dp(this, 1);

        themeList.removeAllViews();
        for (String id : ThemeManager.THEME_IDS) {
            ThemeManager.Colors c = ThemeManager.colorsFor(this, id, light);
            boolean selected = id.equals(prefs.themeId());

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 12));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = gap;
            row.setLayoutParams(rlp);
            row.setBackground(Ui.roundedRect(current.card, radius, selected ? current.accent : current.border, stroke));
            row.setContentDescription("Theme " + ThemeManager.label(id));

            FrameLayout swatch = new FrameLayout(this);
            swatch.setBackground(Ui.roundedRect(c.bg, radius, c.border, stroke));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 46));
            slp.setMarginEnd(Ui.dp(this, 16));
            swatch.setLayoutParams(slp);

            addBar(swatch, c.text, 38, 4, 10, 11, Gravity.TOP | Gravity.START);
            addBar(swatch, c.textSoft, 24, 3, 10, 20, Gravity.TOP | Gravity.START);
            addBar(swatch, c.accent, 30, 6, 10, 10, Gravity.BOTTOM | Gravity.START);
            row.addView(swatch);

            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView name = new TextView(this);
            name.setText(ThemeManager.label(id));
            name.setTextColor(current.text);
            name.setTextSize(15);
            labels.addView(name);
            TextView sub = new TextView(this);
            sub.setText(ThemeManager.subtitle(id));
            sub.setTextColor(current.muted);
            sub.setTextSize(12);
            labels.addView(sub);
            row.addView(labels);

            TextView check = new TextView(this);
            check.setText(selected ? "✓" : "");
            check.setTextColor(current.accent);
            check.setTextSize(18);
            check.setPadding(Ui.dp(this, 8), 0, 0, 0);
            row.addView(check);

            row.setOnClickListener(v -> {
                if (!id.equals(prefs.themeId())) { prefs.setThemeId(id); recreate(); }
            });
            themeList.addView(row);
        }
    }

    private void addBar(FrameLayout parent, int color, int wDp, int hDp, int startDp, int vDp, int gravity) {
        View bar = new View(this);
        bar.setBackground(Ui.roundedRect(color, Ui.dp(this, 2), 0, 0));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, wDp), Ui.dp(this, hDp), gravity);
        int s = Ui.dp(this, startDp), v = Ui.dp(this, vDp);
        lp.setMargins(s, (gravity & Gravity.TOP) != 0 ? v : 0, 0, (gravity & Gravity.BOTTOM) != 0 ? v : 0);
        parent.addView(bar, lp);
    }
}
