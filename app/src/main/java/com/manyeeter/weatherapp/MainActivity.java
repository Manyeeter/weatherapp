package com.manyeeter.weatherapp;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Main weather activity: programmatic zero-reflection card/page builder, lazy/pooled views,
 * zero-allocation ISO date formatting, off-UI-thread binary cache + API loading,
 * drag-reorder cards/tiles, and GPS lookup.
 */
public class MainActivity extends Activity {

    private static final int LOCATION_PERMISSION_REQUEST = 42;
    private static final int CITIES_REQUEST = 43;

    private static final int[] AQI_COLORS = {
            0xFF52B788, 0xFF95D5B2, 0xFFF4D35E, 0xFFEE964B, 0xFFE63946, 0xFF9B2226
    };
    private static final int[] UV_COLORS = {
            0xFF52B788, 0xFFF4D35E, 0xFFEE964B, 0xFFE63946, 0xFF9D4EDD
    };
    private static final int[] AQI_DESC_RES = {
            R.string.aqi_desc_good, R.string.aqi_desc_fair, R.string.aqi_desc_moderate,
            R.string.aqi_desc_poor, R.string.aqi_desc_very_poor, R.string.aqi_desc_extremely_poor
    };

    private static final String[] MAIN_IDS = {
            "weather", "hourly", "daily", "aqi", "uv", "sun", "moon", "details"
    };
    private static final int[] MAIN_LABELS = {
            R.string.main_weather_label, R.string.hourly_forecast, R.string.daily_forecast,
            R.string.aqi_label, R.string.uv_label, R.string.main_sun_label,
            R.string.moon_phase_title, R.string.details
    };
    private static final int[] MAIN_ICONS = {
            R.drawable.ic_weather_partly, R.drawable.ic_hourly, R.drawable.ic_daily,
            R.drawable.ic_detail_aqi, R.drawable.ic_detail_uv, R.drawable.ic_detail_sunrise,
            R.drawable.ic_moon, R.drawable.ic_details
    };

    private static final String[] DETAIL_IDS = {
            "feels", "humidity", "wind", "gusts", "pressure",
            "visibility", "dew", "precip", "rain", "cloud"
    };
    private static final int[] DETAIL_LABELS = {
            R.string.feels_like_label, R.string.humidity_label, R.string.wind_label,
            R.string.gusts_label, R.string.pressure_label, R.string.visibility_label,
            R.string.dew_point_label, R.string.precipitation_label, R.string.rain_chance_label,
            R.string.cloud_cover_label
    };
    private static final int[] DETAIL_ICONS = {
            R.drawable.ic_detail_temp, R.drawable.ic_detail_humidity, R.drawable.ic_detail_wind,
            R.drawable.ic_detail_gusts, R.drawable.ic_detail_pressure, R.drawable.ic_detail_visibility,
            R.drawable.ic_detail_dew, R.drawable.ic_weather_drizzle, R.drawable.ic_detail_umbrella,
            R.drawable.ic_weather_cloudy
    };

    private static final int[] SAK_T = {0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4};
    private static final String[] DAYS_SHORT = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
    private static final String[] MONTHS_SHORT = {
            "", "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    };

    private Prefs prefs;
    private ThemeManager.Colors themeColors;
    private String appliedThemeKey;
    private int dp4, dp6, dp8, dp12, dp16, dp18;

    private FrameLayout rootLayout;
    private SkyBackdropView skyBackdrop;
    private View normalHeader, previewHeader;
    private TextView textHeaderCity, textPreviewCity, btnPreviewCancel, btnPreviewAdd, btnHeaderClose;
    private ProgressBar progress;
    private LinearLayout dotStrip;
    private SwipePager pager;
    private TextView emptyState;

    private final List<Page> pages = new ArrayList<>();
    private int activeIndex = -1;
    private boolean ignorePagerCallback;
    private WeatherData.Place tempPlace;
    private String previewPlaceKey;

    private GradientDrawable bgDrawable;
    private int appliedBgTop, appliedBgBottom;
    private boolean hasAppliedBg;
    private Boolean lastLightFlag;

    private LocationListener activeLocationListener;
    private Runnable locationTimeout;

    private static final class HourHolder {
        final View root;
        final TextView time, precip, temp;
        final ImageView icon;
        HourHolder(View root, TextView time, ImageView icon, TextView precip, TextView temp) {
            this.root = root; this.time = time; this.icon = icon; this.precip = precip; this.temp = temp;
        }
    }

    private static final class DayHolder {
        final View root;
        final TextView name, precip, range;
        final ImageView icon;
        DayHolder(View root, TextView name, ImageView icon, TextView precip, TextView range) {
            this.root = root; this.name = name; this.icon = icon; this.precip = precip; this.range = range;
        }
    }

    private static final class TileHolder {
        final FrameLayout tile;
        final ImageView icon;
        final TextView label, value, badge;
        TileHolder(FrameLayout tile, ImageView icon, TextView label, TextView value, TextView badge) {
            this.tile = tile; this.icon = icon; this.label = label; this.value = value; this.badge = badge;
        }
    }

    private static final class DetailTile {
        final String id, label, value, unit;
        final int iconRes;
        DetailTile(String id, int iconRes, String label, String value, String unit) {
            this.id = id; this.iconRes = iconRes; this.label = label; this.value = value; this.unit = unit;
        }
    }

    private static final class Page {
        final WeatherData.Place place;
        final FrameLayout slot;
        boolean built;
        PullRefreshLayout root;
        LinearLayout weatherCard, hourlyCard, detailsCard, dailyCard, aqiCard, uvCard, sunCard, moonCard;
        TextView status, temp, condition, updated, btnDailyLine, btnDailyList;
        TextView textAqiValue, textAqiDesc, textUvValue, textSunrise, textSunset;
        TextView textMoonPhase, textMoonLit, textMoonrise, textMoonset;
        Button btnAddDetail, btnAddMain;
        ScaleBarView aqiScale, uvScale;
        SunProgressView sunProgress;
        MoonPhaseView moonView;
        LinearLayout hourlyContainer, detailsContainer, dailyContainer, dailyLineTop, dailyLineBottom;
        HorizontalScrollView dailyScroll;
        DayChartView dailyChart;
        LinearLayout mainCardsContainer;

        final List<HourHolder> hourPool = new ArrayList<>();
        final List<DayHolder> dayRowPool = new ArrayList<>();
        final Map<String, TileHolder> tileHolders = new HashMap<>();
        final List<TextView> detailBadges = new ArrayList<>();
        final Map<String, View> mainCards = new HashMap<>();
        final Map<String, TextView> mainBadges = new HashMap<>();

        WeatherData data;
        boolean fromCache, loading, everShown, needsRender = true, editingTiles, editingMain;
        int seq;
        String dragTileId, dragMainId;
        long lastRefreshAt;

        Page(WeatherData.Place place, FrameLayout slot) {
            this.place = place;
            this.slot = slot;
        }
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new Prefs(this);
        appliedThemeKey = ThemeManager.styleKey(this, prefs);
        setTheme(ThemeManager.styleRes(this, prefs));
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        themeColors = ThemeManager.colors(this);

        dp4 = Ui.dp(this, 4);
        dp6 = Ui.dp(this, 6);
        dp8 = Ui.dp(this, 8);
        dp12 = Ui.dp(this, 12);
        dp16 = Ui.dp(this, 16);
        dp18 = Ui.dp(this, 18);

        rootLayout = findViewById(R.id.rootLayout);
        skyBackdrop = findViewById(R.id.skyBackdrop);
        normalHeader = findViewById(R.id.normalHeader);
        previewHeader = findViewById(R.id.previewHeader);
        textHeaderCity = findViewById(R.id.textHeaderCity);
        textPreviewCity = findViewById(R.id.textPreviewCity);
        btnPreviewCancel = findViewById(R.id.btnPreviewCancel);
        btnPreviewAdd = findViewById(R.id.btnPreviewAdd);
        btnHeaderClose = findViewById(R.id.btnHeaderClose);
        progress = findViewById(R.id.progress);
        dotStrip = findViewById(R.id.dotStrip);
        pager = findViewById(R.id.pager);
        emptyState = findViewById(R.id.emptyState);

        textHeaderCity.setOnClickListener(v -> showCitiesMenu());
        findViewById(R.id.btnCities).setOnClickListener(v -> showCitiesMenu());
        emptyState.setOnClickListener(v -> showCitiesMenu());
        btnHeaderClose.setOnClickListener(v -> removePageAt(activeIndex));
        btnPreviewCancel.setOnClickListener(v -> cancelCityPreview());
        btnPreviewAdd.setOnClickListener(v -> confirmAddCityPreview());
        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.btnMap).setOnClickListener(v -> openMap());

        pager.setOnPageChangedListener(index -> {
            if (ignorePagerCallback) return;
            if (index >= 0 && index < pages.size()) {
                activeIndex = index;
                Page p = pages.get(index);
                if (previewPlaceKey != null && !previewPlaceKey.equals(p.place.key())) previewPlaceKey = null;
                onActivePageChanged();
            }
        });

        applyBackground(null);
        loadInitial();
        refreshCurrentLocationIfShown();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!appliedThemeKey.equals(ThemeManager.styleKey(this, prefs))) { recreate(); return; }
        themeColors = ThemeManager.colors(this);
        for (Page p : pages) if (p.data != null) p.needsRender = true;
        Page active = activePage();
        if (active != null && active.data != null) renderPage(active);
        applyBackground(active != null ? active.data : null);

        if (active != null && prefs.refreshOnResume()) {
            int mins = prefs.autoRefreshMinutes();
            long last = active.data != null ? Math.max(active.lastRefreshAt, active.data.updatedAt) : active.lastRefreshAt;
            if (mins > 0 && System.currentTimeMillis() - last > mins * 60_000L) loadPage(active, true);
        }

        UpdateChecker.resumePendingUpdate(this);
        UpdateChecker.checkOnOpen(this, prefs, themeColors);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            Page p = activePage();
            if (p != null && p.editingTiles) {
                List<View> tiles = new ArrayList<>(p.tileHolders.size() + 1);
                for (TileHolder th : p.tileHolders.values()) tiles.add(th.tile);
                tiles.add(p.btnAddDetail);
                if (!Ui.isInsideAny(tiles, ev)) setTileEditMode(p, false);
            }
            if (p != null && p.editingMain) {
                List<View> cards = new ArrayList<>(p.mainCards.values());
                cards.add(p.btnAddMain);
                if (!Ui.isInsideAny(cards, ev)) setMainEditMode(p, false);
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onBackPressed() {
        Page p = activePage();
        if (p != null && p.editingTiles) { setTileEditMode(p, false); return; }
        if (p != null && p.editingMain) { setMainEditMode(p, false); return; }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cleanupLocationListener();
    }

    private void openMap() {
        Intent i = new Intent(this, MapActivity.class);
        Page p = activePage();
        if (p != null) {
            i.putExtra("lat", p.place.lat);
            i.putExtra("lon", p.place.lon);
            i.putExtra("name", p.place.name);
        }
        startActivity(i);
    }

    // ---------------------------------------------------------------- pages & lazy programmatic construction

    private void loadInitial() {
        List<WeatherData.Place> saved = prefs.savedPlaces();
        WeatherData.Place last = prefs.lastPlace();
        tempPlace = null;
        WeatherData.Place select = null;
        if (last != null) {
            if (containsKey(saved, last.key())) select = last;
            else { tempPlace = last; select = last; }
        }
        if (select == null && !saved.isEmpty()) select = saved.get(0);
        rebuildPages(select);
    }

    private void rebuildPages(WeatherData.Place select) {
        List<WeatherData.Place> wanted = prefs.savedPlaces();
        if (tempPlace != null && !containsKey(wanted, tempPlace.key())) wanted.add(tempPlace);

        Map<String, Page> old = new HashMap<>(pages.size());
        for (Page p : pages) old.put(p.place.key(), p);
        pages.clear();
        for (WeatherData.Place pl : wanted) {
            Page p = old.remove(pl.key());
            pages.add(p != null ? p : new Page(pl, new FrameLayout(this)));
        }
        pager.clearPages();
        for (Page p : pages) pager.addView(p.slot);

        int idx = select != null ? indexOfKey(select.key()) : -1;
        if (idx < 0 && !pages.isEmpty()) idx = 0;
        activeIndex = idx;

        boolean hasPages = !pages.isEmpty();
        dotStrip.setVisibility(hasPages ? View.VISIBLE : View.GONE);
        pager.setVisibility(hasPages ? View.VISIBLE : View.GONE);
        emptyState.setVisibility(hasPages ? View.GONE : View.VISIBLE);

        if (hasPages) {
            ignorePagerCallback = true;
            pager.setCurrentItem(idx, false);
            ignorePagerCallback = false;
            onActivePageChanged();
        } else {
            progress.setVisibility(View.GONE);
            updateHeader();
            applyBackground(null);
            rebuildDots();
        }
    }

    /** Builds a page hierarchy directly in Java without XML inflation or post-wrapping overhead. */
    private void ensureViews(Page page) {
        if (page.built) return;
        page.built = true;

        PullRefreshLayout pr = new PullRefreshLayout(this);
        page.root = pr;

        TextView indicator = Ui.label(this, getString(R.string.pull_to_refresh), themeColors.textSoft, 13, true);
        indicator.setGravity(Gravity.CENTER);
        indicator.setVisibility(View.INVISIBLE);
        pr.addView(indicator, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 0, 0, Ui.dp(this, 24));
        scroll.addView(body, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        pr.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        pr.bindViews(scroll, indicator, themeColors);

        page.status = Ui.label(this, "", themeColors.textSoft, 14, false);
        page.status.setGravity(Gravity.CENTER);
        page.status.setVisibility(View.GONE);
        body.addView(page.status, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp16, 0));

        page.mainCardsContainer = new LinearLayout(this);
        page.mainCardsContainer.setOrientation(LinearLayout.VERTICAL);
        page.mainCardsContainer.setOnDragListener((v, ev) -> {
            if (ev.getAction() == DragEvent.ACTION_DRAG_ENDED) page.dragMainId = null;
            return true;
        });
        body.addView(page.mainCardsContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        buildMainCards(page);

        page.btnAddMain = Ui.softBtn(this, themeColors, R.string.details_add,
                R.string.main_add_desc, v -> showAddMenu(page, true));
        LinearLayout.LayoutParams amlp = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, 0, 0);
        amlp.bottomMargin = dp8;
        body.addView(page.btnAddMain, amlp);

        page.slot.addView(pr, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        applyMainTiles(page, false);

        pr.setOnRefreshListener(() -> {
            if (page.loading) page.root.finishRefresh();
            else loadPage(page, true);
        });
    }

    private LinearLayout newCard(boolean padded) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        if (padded) card.setPadding(dp18, dp18, dp18, dp18);
        card.setVisibility(View.GONE);
        return card;
    }

    private void wrapMainCard(Page page, String id, LinearLayout card, int bottomMarginPx) {
        FrameLayout wrap = new FrameLayout(this);
        wrap.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        TextView badge = Ui.badge(this, themeColors, 22, dp4,
                getString(R.string.detail_remove_desc) + " " + lookupLabel(MAIN_IDS, MAIN_LABELS, id),
                v -> removeMainTile(page, id));
        badge.setVisibility(View.GONE);
        wrap.addView(badge);
        wrap.setTag(id);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wlp.bottomMargin = bottomMarginPx;
        wrap.setLayoutParams(wlp);

        wrap.setOnLongClickListener(v -> {
            if (!page.editingMain) setMainEditMode(page, true);
            page.dragMainId = id;
            v.startDragAndDrop(ClipData.newPlainText("main_tile", id),
                    new View.DragShadowBuilder(v), null, 0);
            return true;
        });
        wrap.setOnDragListener((v, ev) -> {
            if (ev.getAction() == DragEvent.ACTION_DROP && page.dragMainId != null
                    && v.getTag() instanceof String && !page.dragMainId.equals(v.getTag())) {
                moveMainTile(page, page.dragMainId, (String) v.getTag());
            }
            return true;
        });
        page.mainCards.put(id, wrap);
        page.mainBadges.put(id, badge);
    }

    private void buildMainCards(Page page) {
        // 1. Hero weather card
        LinearLayout wc = page.weatherCard = newCard(false);
        wc.setPadding(0, dp4, 0, dp8);
        LinearLayout pubRow = new LinearLayout(this);
        pubRow.setOrientation(LinearLayout.HORIZONTAL);
        pubRow.setGravity(Gravity.CENTER_VERTICAL);
        pubRow.addView(Ui.icon(this, R.drawable.ic_cloud_published, themeColors.textSoft),
                Ui.lp(dp16, dp16, 0, 0, dp6));
        page.updated = Ui.label(this, "", themeColors.textSoft, 13, false);
        page.updated.setShadowLayer(4f, 0f, 1f, 0x40000000);
        pubRow.addView(page.updated, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f, 0, 0));
        wc.addView(pubRow);

        page.temp = Ui.label(this, "", themeColors.text, 80, false);
        page.temp.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        page.temp.setIncludeFontPadding(false);
        page.temp.setShadowLayer(10f, 0f, 2f, 0x44000000);
        LinearLayout.LayoutParams tlp = Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, Ui.dp(this, 14), 0);
        tlp.gravity = Gravity.CENTER_HORIZONTAL;
        wc.addView(page.temp, tlp);

        page.condition = Ui.label(this, "", themeColors.text, 15.5f, false);
        page.condition.setGravity(Gravity.CENTER);
        page.condition.setShadowLayer(6f, 0f, 1f, 0x40000000);
        LinearLayout.LayoutParams clp = Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp6, 0);
        clp.bottomMargin = Ui.dp(this, 10);
        clp.gravity = Gravity.CENTER_HORIZONTAL;
        wc.addView(page.condition, clp);
        wrapMainCard(page, "weather", wc, dp12);

        // 2. AQI card
        LinearLayout ac = page.aqiCard = newCard(true);
        ac.addView(Ui.label(this, getString(R.string.aqi_label), themeColors.text, 16, true));
        page.textAqiValue = Ui.label(this, "", themeColors.text, 22, true);
        ac.addView(page.textAqiValue, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp4, 0));
        page.textAqiDesc = Ui.label(this, "", themeColors.textSoft, 14, false);
        ac.addView(page.textAqiDesc, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp4, 0));
        page.aqiScale = new ScaleBarView(this);
        ac.addView(page.aqiScale, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 20), 0, dp16, 0));
        wrapMainCard(page, "aqi", ac, dp12);

        // 3. Hourly card
        LinearLayout hc = page.hourlyCard = newCard(false);
        int dp14 = Ui.dp(this, 14);
        hc.setPadding(dp18, dp14, dp18, dp14);
        HorizontalScrollView hScroll = new HorizontalScrollView(this);
        hScroll.setHorizontalScrollBarEnabled(false);
        page.hourlyContainer = new LinearLayout(this);
        page.hourlyContainer.setOrientation(LinearLayout.HORIZONTAL);
        hScroll.addView(page.hourlyContainer);
        hc.addView(hScroll);
        wrapMainCard(page, "hourly", hc, dp12);

        // 4. UV card
        LinearLayout uc = page.uvCard = newCard(true);
        LinearLayout uvHead = new LinearLayout(this);
        uvHead.setOrientation(LinearLayout.HORIZONTAL);
        uvHead.setGravity(Gravity.CENTER_VERTICAL);
        uvHead.addView(Ui.icon(this, R.drawable.ic_detail_uv, themeColors.text),
                Ui.lp(Ui.dp(this, 20), Ui.dp(this, 20), 0, 0, dp8));
        uvHead.addView(Ui.label(this, getString(R.string.uv_label), themeColors.text, 16, true));
        uc.addView(uvHead);
        page.textUvValue = Ui.label(this, "", themeColors.text, 22, true);
        uc.addView(page.textUvValue, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp8, 0));
        page.uvScale = new ScaleBarView(this);
        uc.addView(page.uvScale, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 20), 0, dp16, 0));
        wrapMainCard(page, "uv", uc, dp12);

        // 5. Sun card
        LinearLayout sc = page.sunCard = newCard(true);
        LinearLayout sunCols = new LinearLayout(this);
        sunCols.setOrientation(LinearLayout.HORIZONTAL);
        int ic22 = Ui.dp(this, 22);
        LinearLayout riseCol = new LinearLayout(this);
        riseCol.setOrientation(LinearLayout.VERTICAL);
        riseCol.addView(Ui.icon(this, R.drawable.ic_detail_sunrise, themeColors.text),
                new LinearLayout.LayoutParams(ic22, ic22));
        riseCol.addView(Ui.label(this, getString(R.string.sunrise_label), themeColors.textSoft, 12, false),
                Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp8, 0));
        page.textSunrise = Ui.label(this, "", themeColors.text, 18, true);
        riseCol.addView(page.textSunrise, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, Ui.dp(this, 2), 0));
        sunCols.addView(riseCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout setCol = new LinearLayout(this);
        setCol.setOrientation(LinearLayout.VERTICAL);
        setCol.setGravity(Gravity.END);
        setCol.addView(Ui.icon(this, R.drawable.ic_detail_sunset, themeColors.text),
                new LinearLayout.LayoutParams(ic22, ic22));
        setCol.addView(Ui.label(this, getString(R.string.sunset_label), themeColors.textSoft, 12, false),
                Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp8, 0));
        page.textSunset = Ui.label(this, "", themeColors.text, 18, true);
        setCol.addView(page.textSunset, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, Ui.dp(this, 2), 0));
        sunCols.addView(setCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        sc.addView(sunCols);
        page.sunProgress = new SunProgressView(this);
        sc.addView(page.sunProgress, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 140), 0, dp16, 0));
        wrapMainCard(page, "sun", sc, dp12);

        // 6. Moon card
        LinearLayout mc = page.moonCard = newCard(true);
        mc.addView(Ui.label(this, getString(R.string.moon_phase_title), themeColors.text, 16, true));
        LinearLayout moonRow = new LinearLayout(this);
        moonRow.setOrientation(LinearLayout.HORIZONTAL);
        moonRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout moonInfo = new LinearLayout(this);
        moonInfo.setOrientation(LinearLayout.VERTICAL);
        page.textMoonPhase = Ui.label(this, "", themeColors.text, 15, true);
        moonInfo.addView(page.textMoonPhase);
        page.textMoonLit = Ui.label(this, "", themeColors.muted, 12, false);
        moonInfo.addView(page.textMoonLit, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, Ui.dp(this, 2), 0));

        LinearLayout setRow = new LinearLayout(this);
        setRow.setOrientation(LinearLayout.HORIZONTAL);
        setRow.addView(Ui.label(this, getString(R.string.moonset_label), themeColors.textSoft, 14, false),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        page.textMoonset = Ui.label(this, "", themeColors.text, 15, true);
        setRow.addView(page.textMoonset);
        moonInfo.addView(setRow, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp16, 0));

        LinearLayout riseRow = new LinearLayout(this);
        riseRow.setOrientation(LinearLayout.HORIZONTAL);
        riseRow.addView(Ui.label(this, getString(R.string.moonrise_label), themeColors.textSoft, 14, false),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        page.textMoonrise = Ui.label(this, "", themeColors.text, 15, true);
        riseRow.addView(page.textMoonrise);
        moonInfo.addView(riseRow, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp8, 0));

        moonRow.addView(moonInfo, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        page.moonView = new MoonPhaseView(this);
        int moonSz = Ui.dp(this, 84);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(moonSz, moonSz);
        mlp.setMarginStart(dp16);
        moonRow.addView(page.moonView, mlp);
        mc.addView(moonRow, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp8, 0));
        wrapMainCard(page, "moon", mc, dp12);

        // 7. Details grid card
        LinearLayout dc = page.detailsCard = newCard(true);
        dc.addView(Ui.label(this, getString(R.string.details), themeColors.text, 16, true));
        page.detailsContainer = new LinearLayout(this);
        page.detailsContainer.setOrientation(LinearLayout.VERTICAL);
        page.detailsContainer.setOnDragListener((v, ev) -> {
            if (ev.getAction() == DragEvent.ACTION_DRAG_ENDED) page.dragTileId = null;
            return true;
        });
        dc.addView(page.detailsContainer, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp8, 0));
        page.btnAddDetail = Ui.softBtn(this, themeColors, R.string.details_add,
                R.string.details_add_desc, v -> showAddMenu(page, false));
        dc.addView(page.btnAddDetail, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp16, 0));
        wrapMainCard(page, "details", dc, dp12);

        // 8. Daily forecast card
        LinearLayout dy = page.dailyCard = newCard(true);
        LinearLayout dyHead = new LinearLayout(this);
        dyHead.setOrientation(LinearLayout.HORIZONTAL);
        dyHead.setGravity(Gravity.CENTER_VERTICAL);
        dyHead.addView(Ui.label(this, getString(R.string.daily_forecast), themeColors.textSoft, 14, false),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(dp4, dp4, dp4, dp4);
        int dp36 = Ui.dp(this, 36);
        page.btnDailyLine = Ui.label(this, getString(R.string.daily_view_line), themeColors.text, 13, false);
        page.btnDailyLine.setGravity(Gravity.CENTER);
        page.btnDailyLine.setPadding(dp16, 0, dp16, 0);
        page.btnDailyLine.setOnClickListener(v -> setDailyView("line"));
        seg.addView(page.btnDailyLine, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp36));

        page.btnDailyList = Ui.label(this, getString(R.string.daily_view_list), themeColors.muted, 13, false);
        page.btnDailyList.setGravity(Gravity.CENTER);
        page.btnDailyList.setPadding(dp16, 0, dp16, 0);
        page.btnDailyList.setOnClickListener(v -> setDailyView("list"));
        seg.addView(page.btnDailyList, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp36));
        dyHead.addView(seg);
        dy.addView(dyHead);

        page.dailyContainer = new LinearLayout(this);
        page.dailyContainer.setOrientation(LinearLayout.VERTICAL);
        dy.addView(page.dailyContainer, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp8, 0));

        page.dailyScroll = new HorizontalScrollView(this);
        page.dailyScroll.setHorizontalScrollBarEnabled(false);
        page.dailyScroll.setVisibility(View.GONE);
        LinearLayout lineWrap = new LinearLayout(this);
        lineWrap.setOrientation(LinearLayout.VERTICAL);
        page.dailyLineTop = new LinearLayout(this);
        page.dailyLineTop.setOrientation(LinearLayout.HORIZONTAL);
        lineWrap.addView(page.dailyLineTop);
        page.dailyChart = new DayChartView(this);
        lineWrap.addView(page.dailyChart, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 64)));
        page.dailyLineBottom = new LinearLayout(this);
        page.dailyLineBottom.setOrientation(LinearLayout.HORIZONTAL);
        lineWrap.addView(page.dailyLineBottom);
        page.dailyScroll.addView(lineWrap);
        dy.addView(page.dailyScroll, Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp8, 0));
        wrapMainCard(page, "daily", dy, dp12);
    }

    private Page activePage() {
        return (activeIndex >= 0 && activeIndex < pages.size()) ? pages.get(activeIndex) : null;
    }

    private int indexOfKey(String key) {
        for (int i = 0; i < pages.size(); i++) if (pages.get(i).place.key().equals(key)) return i;
        return -1;
    }

    private static boolean containsKey(List<WeatherData.Place> list, String key) {
        for (WeatherData.Place p : list) if (p.key().equals(key)) return true;
        return false;
    }

    private boolean isSaved(WeatherData.Place place) {
        return place != null && containsKey(prefs.savedPlaces(), place.key());
    }

    private void onActivePageChanged() {
        Page page = activePage();
        updateHeader();
        rebuildDots();
        if (page == null) { progress.setVisibility(View.GONE); applyBackground(null); return; }
        ensureViews(page);
        prefs.setLastPlace(page.place);
        applyBackground(page.data);

        if (!page.everShown) {
            page.everShown = true;
            loadPage(page, false);
        } else {
            if (page.needsRender) renderPage(page);
            progress.setVisibility(page.loading ? View.VISIBLE : View.GONE);
        }
        android.os.Looper.myQueue().addIdleHandler(() -> {
            if (isFinishing() || isDestroyed()) return false;
            int idx = activeIndex;
            if (idx - 1 >= 0 && !pages.get(idx - 1).built) ensureViews(pages.get(idx - 1));
            if (idx + 1 < pages.size() && !pages.get(idx + 1).built) ensureViews(pages.get(idx + 1));
            return false;
        });
    }

    private void updateHeader() {
        Page active = activePage();
        boolean previewing = active != null && previewPlaceKey != null && previewPlaceKey.equals(active.place.key());
        normalHeader.setVisibility(previewing ? View.GONE : View.VISIBLE);
        previewHeader.setVisibility(previewing ? View.VISIBLE : View.GONE);
        if (previewing) {
            textPreviewCity.setText(Units.shortCityName(active.place.name));
            GradientDrawable pill = Ui.roundedRect(Ui.withAlpha(Color.WHITE, themeColors.light ? 0.35f : 0.16f), dp18, 0, 0);
            btnPreviewCancel.setBackground(pill);
            btnPreviewAdd.setBackground(pill.getConstantState().newDrawable());
            int txt = themeColors.light ? themeColors.text : Color.WHITE;
            btnPreviewCancel.setTextColor(txt);
            btnPreviewAdd.setTextColor(txt);
            textPreviewCity.setTextColor(txt);
            return;
        }
        if (active == null) {
            textHeaderCity.setText(R.string.weather_title);
            btnHeaderClose.setVisibility(View.GONE);
            return;
        }
        textHeaderCity.setText(Units.shortCityName(active.place.name));
        btnHeaderClose.setVisibility(isSaved(active.place) ? View.GONE : View.VISIBLE);
    }

    private void cancelCityPreview() {
        previewPlaceKey = null;
        if (tempPlace != null) { tempPlace = null; rebuildPages(null); }
        else updateHeader();
        showCitiesMenu();
    }

    private void confirmAddCityPreview() {
        Page active = activePage();
        if (active == null) return;
        previewPlaceKey = null;
        if (!isSaved(active.place)) {
            List<WeatherData.Place> saved = prefs.savedPlaces();
            if (saved.size() >= 10) {
                Toast.makeText(this, R.string.saved_full, Toast.LENGTH_SHORT).show();
                updateHeader();
                return;
            }
            saved.add(active.place);
            prefs.setSavedPlaces(saved);
            if (tempPlace != null && tempPlace.key().equals(active.place.key())) tempPlace = null;
            Toast.makeText(this, R.string.saved_added, Toast.LENGTH_SHORT).show();
        }
        rebuildPages(active.place);
        updateHeader();
    }

    private void rebuildDots() {
        dotStrip.removeAllViews();
        if (pages.isEmpty()) return;

        ImageView pin = Ui.icon(this, R.drawable.ic_location, themeColors.textSoft);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(this, 11), Ui.dp(this, 11));
        plp.gravity = Gravity.CENTER_VERTICAL;
        plp.setMarginEnd(dp4);
        dotStrip.addView(pin, plp);

        int dp3 = Ui.dp(this, 3);
        for (int i = 0; i < pages.size(); i++) {
            final int idx = i;
            boolean sel = i == activeIndex;
            View dot = new View(this);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(sel ? themeColors.text : Ui.withAlpha(themeColors.text, 0.35f));
            dot.setBackground(gd);
            int sz = sel ? dp6 : Ui.dp(this, 5);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
            lp.gravity = Gravity.CENTER_VERTICAL;
            lp.setMarginEnd(dp4);
            dot.setOnClickListener(v -> selectTab(idx, true));
            dotStrip.addView(dot, lp);
        }
    }

    private void selectTab(int index, boolean animate) {
        if (index < 0 || index >= pages.size()) return;
        activeIndex = index;
        pager.setCurrentItem(index, animate);
        onActivePageChanged();
    }

    private void removePageAt(int index) {
        if (index < 0 || index >= pages.size()) return;
        Page p = pages.get(index);
        if (tempPlace != null && tempPlace.key().equals(p.place.key())) tempPlace = null;
        else {
            List<WeatherData.Place> saved = prefs.savedPlaces();
            for (int i = 0; i < saved.size(); i++) {
                if (saved.get(i).key().equals(p.place.key())) { saved.remove(i); break; }
            }
            prefs.setSavedPlaces(saved);
        }
        if (previewPlaceKey != null && previewPlaceKey.equals(p.place.key())) previewPlaceKey = null;
        rebuildPages(null);
    }

    private void openPlace(WeatherData.Place place) {
        int existing = indexOfKey(place.key());
        if (existing >= 0) { tempPlace = null; selectTab(existing, false); }
        else { tempPlace = place; rebuildPages(place); }
    }

    // ---------------------------------------------------------------- async loading

    private void loadPage(Page page, boolean force) {
        if (page.loading && !force) return;

        if (page.data == null) {
            WeatherApi.CachedWeather mem = WeatherApi.getCachedWeather(page.place.key());
            if (mem != null) {
                page.data = mem.data;
                page.fromCache = false;
                page.lastRefreshAt = mem.data.updatedAt;
                renderPage(page);
            }
        }
        if (!force && page.data != null && !isStale(page.data.updatedAt)) {
            if (page == activePage()) progress.setVisibility(View.GONE);
            return;
        }

        final int seq = ++page.seq;
        page.loading = true;
        page.lastRefreshAt = System.currentTimeMillis();
        if (page.data == null) {
            page.status.setVisibility(View.VISIBLE);
            page.status.setText(R.string.loading);
        }
        if (page == activePage()) progress.setVisibility(View.VISIBLE);

        final WeatherData.Place place = page.place;
        AppCore.IO.execute(() -> {
            if (!force && page.data == null) {
                WeatherData disk = prefs.readCache(place);
                if (disk != null) {
                    WeatherApi.putCachedWeather(place.key(), disk);
                    AppCore.MAIN.post(() -> {
                        if (isFinishing() || isDestroyed() || page.seq != seq || !pages.contains(page)) return;
                        page.data = disk;
                        page.fromCache = false;
                        page.lastRefreshAt = disk.updatedAt;
                        renderPage(page);
                        if (!isStale(disk.updatedAt)) {
                            page.loading = false;
                            if (page.root != null) page.root.finishRefresh();
                            if (page == activePage()) progress.setVisibility(View.GONE);
                        }
                    });
                    if (!isStale(disk.updatedAt)) return;
                }
            }
            try {
                WeatherData data = WeatherApi.fetchWeather(place);
                prefs.saveCache(place, data);
                AppCore.MAIN.post(() -> {
                    if (isFinishing() || isDestroyed() || page.seq != seq || !pages.contains(page)) return;
                    if (page.root != null) page.root.finishRefresh();
                    page.loading = false;
                    page.data = data;
                    page.fromCache = false;
                    renderPage(page);
                    if (page == activePage()) {
                        progress.setVisibility(View.GONE);
                        applyBackground(data);
                    }
                });
            } catch (Exception e) {
                AppCore.MAIN.post(() -> {
                    if (isFinishing() || isDestroyed() || page.seq != seq || !pages.contains(page)) return;
                    if (page.root != null) page.root.finishRefresh();
                    page.loading = false;
                    if (page.data != null) page.fromCache = true;
                    renderPage(page);
                    if (page == activePage()) {
                        progress.setVisibility(View.GONE);
                        Toast.makeText(MainActivity.this,
                                page.data != null ? R.string.error_offline_cached : R.string.error_generic,
                                Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private boolean isStale(long updatedAt) {
        int mins = prefs.autoRefreshMinutes();
        return mins > 0 && System.currentTimeMillis() - updatedAt >= mins * 60_000L;
    }

    // ---------------------------------------------------------------- rendering

    private void renderPage(Page page) {
        if (!page.built) { page.needsRender = true; return; }
        page.needsRender = false;
        if (page.data == null) {
            for (View w : page.mainCards.values()) {
                if (w instanceof FrameLayout && ((FrameLayout) w).getChildCount() > 0) {
                    ((FrameLayout) w).getChildAt(0).setVisibility(View.GONE);
                }
            }
            page.status.setVisibility(View.VISIBLE);
            page.status.setText(page.loading ? R.string.loading : R.string.error_generic);
            refreshMainBadges(page);
            return;
        }
        WeatherData data = page.data;
        WeatherData.Current c = data.current;
        boolean celsius = prefs.isCelsius();
        page.status.setVisibility(View.GONE);
        page.weatherCard.setVisibility(View.VISIBLE);
        page.detailsCard.setVisibility(View.VISIBLE);
        page.dailyCard.setVisibility(View.VISIBLE);

        page.temp.setText(Units.deg(c.temp, celsius));
        StringBuilder sum = new StringBuilder(WeatherCodes.description(c.weatherCode))
                .append("  ").append(Units.deg(c.low, celsius))
                .append(" / ").append(Units.deg(c.high, celsius));
        if (c.aqi >= 0) {
            sum.append("  Air quality: ").append(Math.round(c.aqi))
                    .append(" – ").append(WeatherCodes.aqiCategory(c.aqi));
        }
        page.condition.setText(sum.toString());

        applyCardGlass(page);
        renderInfoCards(page, c);
        renderDetails(page, c, celsius);
        renderHourly(page, data.hours, celsius);
        renderDaily(page);

        page.updated.setText(formatUpdated(data.updatedAt, page.fromCache));
        if (page == activePage()) {
            updateHeader();
            applyBackground(data);
        }
        refreshMainBadges(page);
    }

    private void renderHourly(Page page, List<WeatherData.Hour> hours, boolean celsius) {
        if (hours.isEmpty()) { page.hourlyCard.setVisibility(View.GONE); return; }
        page.hourlyCard.setVisibility(View.VISIBLE);

        int count = Math.min(hours.size(), 24);
        int hourW = Math.max(Ui.dp(this, 50),
                (getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 68)) / 6);
        ColorStateList tint = ColorStateList.valueOf(themeColors.text);
        boolean anyPrecip = false;
        for (int i = 0; i < count; i++) if (hours.get(i).precipProb > 0) { anyPrecip = true; break; }

        int dp2 = Ui.dp(this, 2), dp10 = Ui.dp(this, 10), dp24 = Ui.dp(this, 24);
        while (page.hourPool.size() < count) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setPadding(dp2, dp4, dp2, dp4);
            TextView t = Ui.singleLabel(this, "", themeColors.textSoft, 13, false, Gravity.CENTER);
            ImageView ic = Ui.icon(this, 0, themeColors.text);
            TextView p = Ui.label(this, "", themeColors.textSoft, 11, false);
            p.setVisibility(View.GONE);
            TextView tmp = Ui.label(this, "", themeColors.text, 16, true);
            col.addView(t);
            col.addView(ic, Ui.lp(dp24, dp24, 0, dp10, 0));
            col.addView(p, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp4, 0));
            col.addView(tmp, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp6, 0));
            page.hourPool.add(new HourHolder(col, t, ic, p, tmp));
            page.hourlyContainer.addView(col, new LinearLayout.LayoutParams(
                    hourW, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        for (int i = 0; i < page.hourPool.size(); i++) {
            HourHolder hh = page.hourPool.get(i);
            if (i >= count) { hh.root.setVisibility(View.GONE); continue; }
            hh.root.setVisibility(View.VISIBLE);
            if (hh.root.getLayoutParams().width != hourW) {
                hh.root.getLayoutParams().width = hourW;
                hh.root.requestLayout();
            }
            WeatherData.Hour h = hours.get(i);
            hh.time.setText(i == 0 ? getString(R.string.now) : fmtClock(h.time, false));
            hh.icon.setImageResource(WeatherCodes.icon(h.code));
            hh.icon.setImageTintList(tint);
            hh.temp.setText(Units.deg(h.temp, celsius));
            if (h.precipProb > 0) {
                hh.precip.setText(h.precipProb + "%");
                hh.precip.setVisibility(View.VISIBLE);
            } else {
                hh.precip.setVisibility(anyPrecip ? View.INVISIBLE : View.GONE);
            }
        }
    }

    private void applyCardGlass(Page page) {
        int baseGlass = themeColors.light ? themeColors.card
                : ThemeManager.mix(themeColors.bg, Color.WHITE, 0.14f);
        int fill = Ui.withAlpha(baseGlass, themeColors.light ? 0.78f : 0.50f);
        int stroke = Ui.withAlpha(themeColors.text, themeColors.light ? 0.10f : 0.07f);
        GradientDrawable base = Ui.roundedRect(fill, dp18, stroke, Ui.dp(this, 1));
        GradientDrawable.ConstantState cs = base.getConstantState();
        View[] cards = {page.aqiCard, page.hourlyCard, page.uvCard, page.sunCard,
                page.moonCard, page.detailsCard, page.dailyCard};
        for (int i = 0; i < cards.length; i++) {
            cards[i].setBackground(i == 0 || cs == null ? base : cs.newDrawable());
        }
    }

    // ---------------------------------------------------------------- main card reorder & edit

    private void applyMainTiles(Page page, boolean animate) {
        List<String> order = prefs.mainTiles();
        Map<View, int[]> prev = animate ? Ui.capturePositions(page.mainCardsContainer) : null;
        page.mainCardsContainer.removeAllViews();
        for (String id : order) {
            View wrap = page.mainCards.get(id);
            if (wrap != null) page.mainCardsContainer.addView(wrap);
        }
        refreshMainBadges(page);
        if (animate && prev != null) Ui.animateFlip(page.mainCardsContainer, prev);
    }

    private void setMainEditMode(Page page, boolean editing) {
        if (editing && page.editingTiles) setTileEditMode(page, false);
        page.editingMain = editing;
        refreshMainBadges(page);
    }

    private void refreshMainBadges(Page page) {
        boolean dataReady = page.data != null;
        for (TextView b : page.mainBadges.values()) {
            b.setVisibility(page.editingMain && dataReady ? View.VISIBLE : View.GONE);
        }
        page.btnAddMain.setVisibility(dataReady && prefs.mainTiles().size() < MAIN_IDS.length
                ? View.VISIBLE : View.GONE);
    }

    private void removeMainTile(Page page, String id) {
        List<String> order = prefs.mainTiles();
        if (!order.remove(id)) return;
        prefs.setMainTiles(order);
        for (Page p : pages) if (p.built) applyMainTiles(p, false);
    }

    private void moveMainTile(Page page, String draggedId, String targetId) {
        List<String> order = prefs.mainTiles();
        int from = order.indexOf(draggedId), to = order.indexOf(targetId);
        if (from < 0 || to < 0 || from == to) return;
        order.remove(from);
        order.add(to, draggedId);
        prefs.setMainTiles(order);
        for (Page p : pages) if (p.built) applyMainTiles(p, p == page);
    }

    private static String lookupLabel(String[] ids, int[] labels, String id) {
        for (int i = 0; i < ids.length; i++) if (ids[i].equals(id)) return null; // replaced below
        return "";
    }

    private String lookupLabelStr(String[] ids, int[] labels, String id) {
        for (int i = 0; i < ids.length; i++) if (ids[i].equals(id)) return getString(labels[i]);
        return getString(labels[labels.length - 1]);
    }

    private static int lookupIcon(String[] ids, int[] icons, String id) {
        for (int i = 0; i < ids.length; i++) if (ids[i].equals(id)) return icons[i];
        return icons[icons.length - 1];
    }

    // ---------------------------------------------------------------- info cards (AQI, UV, Sun, Moon)

    private void renderInfoCards(Page page, WeatherData.Current c) {
        if (c.aqi >= 0) {
            page.aqiCard.setVisibility(View.VISIBLE);
            page.textAqiValue.setText(WeatherCodes.aqiCategory(c.aqi) + " " + Math.round(c.aqi));
            int aqiIdx = c.aqi <= 20 ? 0 : c.aqi <= 40 ? 1 : c.aqi <= 60 ? 2 : c.aqi <= 80 ? 3 : c.aqi <= 100 ? 4 : 5;
            page.textAqiDesc.setText(AQI_DESC_RES[aqiIdx]);
            page.aqiScale.setScale((float) (c.aqi / 100.0), AQI_COLORS, themeColors.card, themeColors.accent);
        } else {
            page.aqiCard.setVisibility(View.GONE);
        }

        page.uvCard.setVisibility(View.VISIBLE);
        page.textUvValue.setText(Math.round(c.uvIndex) + " " + WeatherCodes.uvCategory(c.uvIndex));
        page.uvScale.setScale((float) (c.uvIndex / 11.0), UV_COLORS, themeColors.card, themeColors.accent);

        if (c.sunrise.length() >= 16 && c.sunset.length() >= 16) {
            page.sunCard.setVisibility(View.VISIBLE);
            String riseText = fmtClock(c.sunrise, true);
            String setText = fmtClock(c.sunset, true);
            page.textSunrise.setText(riseText);
            page.textSunset.setText(setText);
            page.sunProgress.setSunPath(dayFraction(c.sunrise), dayFraction(c.sunset),
                    dayFraction(c.time), riseText, setText,
                    themeColors.accent, themeColors.border, themeColors.card,
                    themeColors.textSoft, themeColors.muted);
        } else {
            page.sunCard.setVisibility(View.GONE);
        }

        if (c.moonPhase >= 0) {
            page.moonCard.setVisibility(View.VISIBLE);
            page.textMoonPhase.setText(WeatherCodes.moonPhaseName(c.moonPhase));
            page.textMoonLit.setText(getString(R.string.moon_lit,
                    (int) Math.round(WeatherCodes.moonIllumination(c.moonPhase) * 100)));
            page.textMoonset.setText(fmtClock(c.moonset, true));
            page.textMoonrise.setText(fmtClock(c.moonrise, true));
            page.moonView.setPhase((float) WeatherCodes.moonCycle(c.moonPhase),
                    themeColors.accent, Ui.withAlpha(themeColors.muted, 0.35f));
        } else {
            page.moonCard.setVisibility(View.GONE);
        }
    }

    /** Local time of day as a fraction of the full 24-hour day (0..1). */
    private static float dayFraction(String iso) {
        if (iso == null || iso.length() < 16) return 0f;
        int mins = parseInt2(iso, 11) * 60 + parseInt2(iso, 14);
        return Math.max(0f, Math.min(1f, mins / 1440f));
    }

    // ---------------------------------------------------------------- details grid (pooled & unit-cycled)

    private Map<String, DetailTile> buildDetailMap(WeatherData.Current c, boolean celsius) {
        Map<String, DetailTile> all = new HashMap<>(10);
        String wu = prefs.windUnit(), wLabel = Units.windLabel(wu);
        String pu = prefs.pressureUnit(), pLabel = Units.pressureLabel(pu);
        String pru = prefs.precipUnit();
        all.put("feels", new DetailTile("feels", R.drawable.ic_detail_temp,
                getString(R.string.feels_like_label), Units.deg(c.feelsLike, celsius), ""));
        all.put("humidity", new DetailTile("humidity", R.drawable.ic_detail_humidity,
                getString(R.string.humidity_label), String.valueOf(c.humidity), "%"));
        all.put("wind", new DetailTile("wind", R.drawable.ic_detail_wind,
                getString(R.string.wind_tile_label, WeatherCodes.compass(c.windDirection)),
                Units.windValue(c.windSpeed, wu), wLabel));
        all.put("gusts", new DetailTile("gusts", R.drawable.ic_detail_gusts,
                getString(R.string.gusts_label), Units.windValue(c.windGusts, wu), wLabel));
        all.put("pressure", new DetailTile("pressure", R.drawable.ic_detail_pressure,
                getString(R.string.pressure_label), Units.pressureValue(c.pressure, pu), pLabel));
        all.put("visibility", new DetailTile("visibility", R.drawable.ic_detail_visibility,
                getString(R.string.visibility_label),
                c.visibility > 0 ? Units.visValue(c.visibility, prefs) : "—",
                c.visibility > 0 ? Units.visLabel(prefs) : ""));
        all.put("dew", new DetailTile("dew", R.drawable.ic_detail_dew,
                getString(R.string.dew_point_label), Units.deg(c.dewPoint, celsius), ""));
        all.put("precip", new DetailTile("precip", R.drawable.ic_weather_drizzle,
                getString(R.string.precipitation_label), Units.precipValue(c.precipitation, pru), pru));
        all.put("rain", new DetailTile("rain", R.drawable.ic_detail_umbrella,
                getString(R.string.rain_chance_label), String.valueOf(c.precipProbToday), "%"));
        all.put("cloud", new DetailTile("cloud", R.drawable.ic_weather_cloudy,
                getString(R.string.cloud_cover_label), String.valueOf(c.cloudCover), "%"));
        return all;
    }

    private void renderDetails(Page page, WeatherData.Current c, boolean celsius) {
        Map<String, DetailTile> all = buildDetailMap(c, celsius);
        List<String> order = prefs.detailTiles();

        if (page.tileHolders.size() == order.size() && page.tileHolders.keySet().containsAll(order)) {
            for (String id : order) {
                DetailTile t = all.get(id);
                TileHolder h = page.tileHolders.get(id);
                if (t != null && h != null) bindDetailTile(h, t);
            }
            page.btnAddDetail.setVisibility(order.size() < DETAIL_IDS.length ? View.VISIBLE : View.GONE);
            return;
        }

        page.tileHolders.clear();
        page.detailBadges.clear();
        page.detailsContainer.removeAllViews();
        for (int i = 0; i < order.size(); i += 3) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutParams(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 0, i > 0 ? dp8 : 0, 0));
            for (int j = 0; j < 3; j++) {
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (j > 0) clp.setMarginStart(dp8);
                if (i + j < order.size()) {
                    DetailTile t = all.get(order.get(i + j));
                    if (t != null) row.addView(createDetailTile(page, t), clp);
                } else {
                    row.addView(new View(this), clp);
                }
            }
            page.detailsContainer.addView(row);
        }
        page.btnAddDetail.setVisibility(order.size() < DETAIL_IDS.length ? View.VISIBLE : View.GONE);
    }

    private View createDetailTile(Page page, DetailTile t) {
        FrameLayout tile = new FrameLayout(this);
        tile.setBackgroundResource(R.drawable.tile_bg);
        tile.setMinimumHeight(Ui.dp(this, 100));
        tile.setTag(t.id);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp12, dp12, dp12, dp12);
        tile.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        ImageView icon = Ui.icon(this, 0, themeColors.accent);
        content.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));

        TextView label = Ui.singleLabel(this, "", themeColors.textSoft, 12, false, Gravity.START);
        content.addView(label, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp8, 0));

        TextView value = Ui.singleLabel(this, "", themeColors.text, 18, true, Gravity.START);
        content.addView(value, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp4, 0));

        TextView badge = Ui.badge(this, themeColors, 20, dp4, null, v -> removeDetailTile(page, t.id));
        badge.setVisibility(page.editingTiles ? View.VISIBLE : View.GONE);
        tile.addView(badge);

        TileHolder h = new TileHolder(tile, icon, label, value, badge);
        bindDetailTile(h, t);
        page.tileHolders.put(t.id, h);
        page.detailBadges.add(badge);

        tile.setOnClickListener(v -> cycleDetailUnit(page, t.id));
        tile.setOnLongClickListener(v -> {
            if (!page.editingTiles) setTileEditMode(page, true);
            page.dragTileId = t.id;
            v.startDragAndDrop(ClipData.newPlainText("detail_tile", t.id),
                    new View.DragShadowBuilder(v), null, 0);
            return true;
        });
        tile.setOnDragListener((v, ev) -> {
            if (ev.getAction() == DragEvent.ACTION_DRAG_ENTERED && page.dragTileId != null
                    && v.getTag() instanceof String && !page.dragTileId.equals(v.getTag())) {
                moveDetailTile(page, page.dragTileId, (String) v.getTag());
            }
            return true;
        });
        return tile;
    }

    private void bindDetailTile(TileHolder h, DetailTile t) {
        h.icon.setImageResource(t.iconRes);
        h.label.setText(t.label);
        if (!t.unit.isEmpty()) {
            SpannableStringBuilder sb = new SpannableStringBuilder(t.value + " " + t.unit);
            int uStart = t.value.length() + 1;
            sb.setSpan(new RelativeSizeSpan(0.72f), uStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(themeColors.textSoft), uStart, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            h.value.setText(sb);
        } else {
            h.value.setText(t.value);
        }
    }

    private void cycleDetailUnit(Page page, String id) {
        if (page.editingTiles) return;
        switch (id) {
            case "feels": case "dew": prefs.setCelsius(!prefs.isCelsius()); break;
            case "wind": case "gusts":
                String w = prefs.windUnit();
                prefs.setWindUnit("kmh".equals(w) ? "mph" : ("mph".equals(w) ? "ms" : "kmh"));
                break;
            case "pressure":
                String pr = prefs.pressureUnit();
                prefs.setPressureUnit("hpa".equals(pr) ? "mmhg" : ("mmhg".equals(pr) ? "inhg" : "hpa"));
                break;
            case "precip":
                prefs.setPrecipUnit("mm".equals(prefs.precipUnit()) ? "in" : "mm");
                break;
            case "visibility":
                prefs.setDistanceUnit(Units.useMiles(prefs) ? "km" : "mi");
                break;
            default: return;
        }
        for (Page p : pages) p.needsRender = true;
        if (page.data != null) renderPage(page);
    }

    private void setTileEditMode(Page page, boolean editing) {
        if (editing && page.editingMain) setMainEditMode(page, false);
        page.editingTiles = editing;
        for (TextView b : page.detailBadges) b.setVisibility(editing ? View.VISIBLE : View.GONE);
    }

    private void removeDetailTile(Page page, String id) {
        List<String> order = prefs.detailTiles();
        if (!order.remove(id)) return;
        prefs.setDetailTiles(order);
        if (page.data != null) renderDetails(page, page.data.current, prefs.isCelsius());
    }

    private void moveDetailTile(Page page, String draggedId, String targetId) {
        List<String> order = prefs.detailTiles();
        int from = order.indexOf(draggedId), to = order.indexOf(targetId);
        if (from < 0 || to < 0 || from == to) return;
        order.remove(from);
        order.add(to, draggedId);
        prefs.setDetailTiles(order);

        List<View> tileViews = new ArrayList<>(page.tileHolders.size());
        for (TileHolder th : page.tileHolders.values()) tileViews.add(th.tile);
        Map<View, int[]> prev = Ui.capturePositions(tileViews);
        page.detailsContainer.removeAllViews();
        for (int i = 0; i < order.size(); i += 3) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutParams(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 0, i > 0 ? dp8 : 0, 0));
            for (int j = 0; j < 3; j++) {
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (j > 0) clp.setMarginStart(dp8);
                TileHolder th = (i + j < order.size()) ? page.tileHolders.get(order.get(i + j)) : null;
                if (th != null) {
                    if (th.tile.getParent() instanceof LinearLayout) ((LinearLayout) th.tile.getParent()).removeView(th.tile);
                    row.addView(th.tile, clp);
                } else {
                    row.addView(new View(this), clp);
                }
            }
            page.detailsContainer.addView(row);
        }
        Ui.animateFlip(page.detailsContainer, prev);
    }

    private void showAddMenu(Page page, boolean main) {
        Ui.showAddSheet(this, themeColors,
                main ? R.string.main_add_title : R.string.details_add_title,
                main ? R.string.main_add_hint : R.string.details_add_hint,
                main ? R.string.main_all_shown : R.string.details_all_shown,
                () -> {
                    List<String> visible = main ? prefs.mainTiles() : prefs.detailTiles();
                    String[] allIds = main ? MAIN_IDS : DETAIL_IDS;
                    int[] labels = main ? MAIN_LABELS : DETAIL_LABELS;
                    int[] icons = main ? MAIN_ICONS : DETAIL_ICONS;
                    List<Ui.SheetItem> out = new ArrayList<>();
                    for (int i = 0; i < allIds.length; i++) {
                        if (!visible.contains(allIds[i])) {
                            out.add(new Ui.SheetItem(allIds[i], getString(labels[i]), icons[i]));
                        }
                    }
                    return out;
                },
                item -> {
                    if (main) {
                        List<String> order = prefs.mainTiles();
                        if (!order.contains(item.id)) order.add(item.id);
                        prefs.setMainTiles(order);
                        for (Page p : pages) if (p.built) applyMainTiles(p, false);
                    } else {
                        List<String> order = prefs.detailTiles();
                        if (!order.contains(item.id)) order.add(item.id);
                        prefs.setDetailTiles(order);
                        if (page.data != null) renderDetails(page, page.data.current, prefs.isCelsius());
                    }
                });
    }

    // ---------------------------------------------------------------- multi-day forecast

    private void setDailyView(String view) {
        if (view.equals(prefs.dailyView())) return;
        prefs.setDailyView(view);
        for (Page p : pages) if (p.built && p.data != null) renderDaily(p);
    }

    private void renderDaily(Page page) {
        WeatherData data = page.data;
        if (data == null) return;
        boolean celsius = prefs.isCelsius();
        boolean line = !"list".equals(prefs.dailyView());

        if (page.btnDailyLine.getParent() instanceof View) {
            ((View) page.btnDailyLine.getParent()).setBackground(Ui.roundedRect(
                    Ui.withAlpha(themeColors.text, themeColors.light ? 0.08f : 0.06f), dp18, 0, 0));
        }
        GradientDrawable activePill = Ui.roundedRect(
                Ui.withAlpha(themeColors.text, themeColors.light ? 0.18f : 0.16f), Ui.dp(this, 14), 0, 0);
        page.btnDailyLine.setBackground(line ? activePill : null);
        page.btnDailyList.setBackground(line ? null : activePill);
        page.btnDailyLine.setTextColor(line ? themeColors.text : themeColors.muted);
        page.btnDailyList.setTextColor(line ? themeColors.muted : themeColors.text);
        page.dailyContainer.setVisibility(line ? View.GONE : View.VISIBLE);
        page.dailyScroll.setVisibility(line ? View.VISIBLE : View.GONE);

        if (line) buildDailyLine(page, data, celsius);
        else buildDailyList(page, data, celsius);
    }

    private void buildDailyList(Page page, WeatherData data, boolean celsius) {
        int count = Math.min(data.days.size(), 7);
        int dp20 = Ui.dp(this, 20), dp46 = Ui.dp(this, 46), dp88 = Ui.dp(this, 88), dp7 = Ui.dp(this, 7);
        ColorStateList tint = ColorStateList.valueOf(themeColors.text);
        while (page.dayRowPool.size() < count) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp6, 0, dp6);
            TextView name = Ui.label(this, "", themeColors.text, 15, false);
            ImageView icon = Ui.icon(this, 0, themeColors.text);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp20, dp20);
            ilp.setMarginStart(dp7);
            ilp.setMarginEnd(dp7);
            TextView precip = Ui.label(this, "", themeColors.textSoft, 12, false);
            precip.setGravity(Gravity.END);
            TextView range = Ui.label(this, "", themeColors.text, 14, false);
            range.setGravity(Gravity.END);
            row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(icon, ilp);
            row.addView(precip, new LinearLayout.LayoutParams(dp46, LinearLayout.LayoutParams.WRAP_CONTENT));
            row.addView(range, new LinearLayout.LayoutParams(dp88, LinearLayout.LayoutParams.WRAP_CONTENT));
            page.dayRowPool.add(new DayHolder(row, name, icon, precip, range));
            page.dailyContainer.addView(row);
        }
        for (int i = 0; i < page.dayRowPool.size(); i++) {
            DayHolder dh = page.dayRowPool.get(i);
            if (i >= count) { dh.root.setVisibility(View.GONE); continue; }
            dh.root.setVisibility(View.VISIBLE);
            WeatherData.Day d = data.days.get(i);
            dh.name.setText(i == 0 ? getString(R.string.today) : fmtDayShort(d.date));
            dh.icon.setImageResource(WeatherCodes.icon(d.code));
            dh.icon.setImageTintList(tint);
            dh.precip.setText(d.precipProb > 0 ? d.precipProb + "%" : "");
            dh.range.setText(Units.deg(d.max, celsius) + " / " + Units.deg(d.min, celsius));
        }
    }

    private void buildDailyLine(Page page, WeatherData data, boolean celsius) {
        int count = Math.min(data.days.size(), 7);
        page.dailyLineTop.removeAllViews();
        page.dailyLineBottom.removeAllViews();
        if (count == 0) { page.dailyScroll.setVisibility(View.GONE); return; }

        int colW = Math.max(Ui.dp(this, 74),
                (getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 64)) / 4);
        ColorStateList iconTint = ColorStateList.valueOf(themeColors.text);
        float[] highs = new float[count], lows = new float[count];
        int icSz = Ui.dp(this, 22);

        for (int i = 0; i < count; i++) {
            WeatherData.Day d = data.days.get(i);
            String dayName = i == 0 ? getString(R.string.today)
                    : (i == 1 ? getString(R.string.tomorrow) : fmtDayShort(d.date));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(colW, LinearLayout.LayoutParams.WRAP_CONTENT));
            col.addView(Ui.singleLabel(this, dayName, themeColors.text, 15, false, Gravity.CENTER));
            col.addView(Ui.singleLabel(this, fmtDateShort(d.date), themeColors.muted, 12, false, Gravity.CENTER));
            col.addView(Ui.singleLabel(this, WeatherCodes.description(d.code), themeColors.textSoft, 12, false, Gravity.CENTER),
                    Ui.lp(colW - dp6, LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp8, 0));

            ImageView icon = Ui.icon(this, WeatherCodes.icon(d.code), themeColors.text);
            icon.setImageTintList(iconTint);
            col.addView(icon, Ui.lp(icSz, icSz, 0, dp6, 0));
            col.addView(Ui.singleLabel(this, d.precipProb > 0 ? d.precipProb + "%" : "",
                    themeColors.textSoft, 12, false, Gravity.CENTER),
                    Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp4, 0));
            col.addView(Ui.singleLabel(this, Units.deg(d.max, celsius), themeColors.text, 15, true, Gravity.CENTER),
                    Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp4, 0));
            page.dailyLineTop.addView(col);

            LinearLayout lowCol = new LinearLayout(this);
            lowCol.setOrientation(LinearLayout.VERTICAL);
            lowCol.setGravity(Gravity.CENTER_HORIZONTAL);
            lowCol.setLayoutParams(new LinearLayout.LayoutParams(colW, LinearLayout.LayoutParams.WRAP_CONTENT));
            lowCol.addView(Ui.singleLabel(this, Units.deg(d.min, celsius), themeColors.text, 15, false, Gravity.CENTER));
            page.dailyLineBottom.addView(lowCol);

            highs[i] = (float) Units.toDisplayTemp(d.max, celsius);
            lows[i] = (float) Units.toDisplayTemp(d.min, celsius);
        }
        page.dailyChart.setLayoutParams(new LinearLayout.LayoutParams(colW * count, Ui.dp(this, 64)));
        page.dailyChart.setData(highs, lows,
                Ui.withAlpha(themeColors.text, 0.85f), Ui.withAlpha(themeColors.textSoft, 0.55f));
    }

    // ---------------------------------------------------------------- zero-alloc ISO date/time formatting

    private static int parseInt2(String s, int off) {
        return (s.charAt(off) - '0') * 10 + (s.charAt(off + 1) - '0');
    }

    private static int parseInt4(String s, int off) {
        return parseInt2(s, off) * 100 + parseInt2(s, off + 2);
    }

    private static String fmtDayShort(String isoDate) {
        if (isoDate == null || isoDate.length() < 10) return isoDate != null ? isoDate : "";
        int y = parseInt4(isoDate, 0), m = parseInt2(isoDate, 5), d = parseInt2(isoDate, 8);
        if (m < 1 || m > 12) return isoDate;
        int yy = m < 3 ? y - 1 : y;
        int dow = ((yy + yy / 4 - yy / 100 + yy / 400 + SAK_T[m - 1] + d) % 7 + 7) % 7;
        return DAYS_SHORT[dow];
    }

    private static String fmtDateShort(String isoDate) {
        if (isoDate == null || isoDate.length() < 10) return isoDate != null ? isoDate : "";
        int m = parseInt2(isoDate, 5), d = parseInt2(isoDate, 8);
        return (m >= 1 && m <= 12) ? (d + " " + MONTHS_SHORT[m]) : isoDate;
    }

    private String fmtClock(String iso, boolean withMinutesIn12h) {
        if (iso == null || iso.length() < 16) return "—";
        if (prefs.clock24()) return iso.substring(11, 16);
        int h = parseInt2(iso, 11), m = parseInt2(iso, 14);
        int h12 = h % 12;
        if (h12 == 0) h12 = 12;
        String ap = h < 12 ? " AM" : " PM";
        if (!withMinutesIn12h) return h12 + ap;
        return h12 + ":" + (m < 10 ? "0" + m : m) + ap;
    }

    private String formatUpdated(long updatedAt, boolean fromCache) {
        long mins = Math.max(0L, (System.currentTimeMillis() - updatedAt) / 60_000L);
        String base;
        if (mins == 0) base = getString(R.string.just_updated);
        else if (mins == 1) base = getString(R.string.published_minute_ago);
        else if (mins < 60) base = getString(R.string.published_minutes_ago, (int) mins);
        else base = getString(R.string.updated, new SimpleDateFormat(
                prefs.clock24() ? "HH:mm" : "h:mm a", Locale.US).format(new Date(updatedAt)));
        return fromCache ? getString(R.string.offline_suffix, base) : base;
    }

    private void applyBackground(WeatherData data) {
        ThemeManager.Colors c = themeColors;
        int top = c.bg, bottom = c.bgDeep;
        int code = data != null ? data.current.weatherCode : 3;
        boolean isDay = data == null || data.current.isDay == 1;
        if (prefs.weatherTint()) {
            int skyBase = c.light ? 0xFFC5D5E8 : 0xFF14223B;
            String type = WeatherCodes.backgroundType(code, isDay);
            int hue = "clear_day".equals(type) ? ThemeManager.OMARCHY_YELLOW
                    : ("partly_day".equals(type) || "rain".equals(type)) ? ThemeManager.OMARCHY_BLUE
                    : "clear_night".equals(type) ? ThemeManager.OMARCHY_CYAN
                    : "snow".equals(type) ? ThemeManager.OMARCHY_FOREGROUND
                    : "storm".equals(type) ? ThemeManager.OMARCHY_MAGENTA : ThemeManager.OMARCHY_MUTED;
            float amt = ("rain".equals(type) || "storm".equals(type)) ? 0.20f
                    : ("clear_day".equals(type) || "clear_night".equals(type)) ? 0.14f
                    : "snow".equals(type) ? 0.10f : 0.12f;
            top = ThemeManager.mix(c.bg, ThemeManager.mix(skyBase, hue, 0.35f), amt + 0.35f);
            bottom = ThemeManager.mix(c.bgDeep, skyBase, 0.28f);
        }
        skyBackdrop.setStyle(top, bottom, code, isDay, c.light);
        int statusColor = skyBackdrop.getTopColor();
        if (!hasAppliedBg || top != appliedBgTop || bottom != appliedBgBottom) {
            hasAppliedBg = true;
            appliedBgTop = top;
            appliedBgBottom = bottom;
            if (bgDrawable == null) {
                bgDrawable = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
                rootLayout.setBackground(bgDrawable);
            } else {
                bgDrawable.setColors(new int[]{top, bottom});
            }
            getWindow().setNavigationBarColor(bottom);
        }
        getWindow().setStatusBarColor(statusColor);
        if (lastLightFlag == null || lastLightFlag != c.light) {
            lastLightFlag = c.light;
            getWindow().getDecorView().setSystemUiVisibility(c.light
                    ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);
        }
    }

    // ---------------------------------------------------------------- Manage Cities & GPS

    private void showCitiesMenu() {
        startActivityForResult(new Intent(this, CitiesActivity.class), CITIES_REQUEST);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != CITIES_REQUEST || resultCode != RESULT_OK || data == null) return;
        boolean changed = data.getBooleanExtra(CitiesActivity.EXTRA_CHANGED, false);
        if (data.getBooleanExtra(CitiesActivity.EXTRA_USE_GPS, false)) {
            previewPlaceKey = null;
            if (changed) rebuildPages(null);
            requestLocation();
            return;
        }
        String previewJson = data.getStringExtra(CitiesActivity.EXTRA_PREVIEW_PLACE_JSON);
        if (previewJson != null) {
            try {
                WeatherData.Place place = WeatherData.Place.fromJson(new JSONObject(previewJson));
                previewPlaceKey = place.key();
                tempPlace = place;
                rebuildPages(place);
                updateHeader();
                return;
            } catch (Exception ignored) {}
        }
        String selectKey = data.getStringExtra(CitiesActivity.EXTRA_SELECT_KEY);
        previewPlaceKey = null;
        if (selectKey != null) {
            WeatherData.Place target = null;
            for (WeatherData.Place p : prefs.savedPlaces()) {
                if (p.key().equals(selectKey)) { target = p; break; }
            }
            if (target == null && prefs.lastPlace() != null && prefs.lastPlace().key().equals(selectKey)) {
                target = prefs.lastPlace();
            }
            if (target != null) {
                if (changed) rebuildPages(target);
                else selectTab(indexOfKey(selectKey), false);
                return;
            }
        }
        if (changed) {
            Page active = activePage();
            rebuildPages(active != null ? active.place : null);
        }
    }

    /** Refreshes the GPS coordinates when the app opens on the current-location page. */
    private void refreshCurrentLocationIfShown() {
        String pinned = prefs.gpsPinnedKey();
        Page active = activePage();
        if (pinned == null || active == null || !pinned.equals(active.place.key())) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) return;
        getLocationAndLoad(true);
    }

    private void requestLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},
                    LOCATION_PERMISSION_REQUEST);
            return;
        }
        getLocationAndLoad(false);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == LOCATION_PERMISSION_REQUEST) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) getLocationAndLoad(false);
            else Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show();
        }
    }

    private void getLocationAndLoad(boolean silent) {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            if (!silent) showError(getString(R.string.error_location));
            return;
        }
        Location best = null;
        boolean hasNet = false, hasGps = false;
        for (String p : Arrays.asList(LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            try {
                if (!lm.isProviderEnabled(p)) continue;
                if (LocationManager.NETWORK_PROVIDER.equals(p)) hasNet = true;
                if (LocationManager.GPS_PROVIDER.equals(p)) hasGps = true;
                Location loc = lm.getLastKnownLocation(p);
                if (loc != null && (best == null || loc.getTime() > best.getTime())) best = loc;
            } catch (SecurityException ignored) {}
        }
        long freshMs = silent ? 120_000L : 600_000L;
        if (best != null && System.currentTimeMillis() - best.getTime() < freshMs) {
            updateLocationPlace(best.getLatitude(), best.getLongitude(), silent);
            return;
        }
        if (!hasNet && !hasGps) {
            if (!silent) showError(getString(R.string.error_location));
            return;
        }

        if (!silent) progress.setVisibility(View.VISIBLE);
        cleanupLocationListener();
        final boolean[] done = {false};
        activeLocationListener = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                if (done[0]) return;
                done[0] = true;
                cleanupLocationListener();
                updateLocationPlace(l.getLatitude(), l.getLongitude(), silent);
            }
            @Override public void onStatusChanged(String p, int s, Bundle e) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };
        try {
            if (hasNet) lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 0, 0, activeLocationListener, AppCore.MAIN.getLooper());
            if (hasGps) lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0, 0, activeLocationListener, AppCore.MAIN.getLooper());
        } catch (SecurityException e) {
            if (!silent) showError(getString(R.string.permission_denied));
            return;
        }
        locationTimeout = () -> {
            if (done[0]) return;
            done[0] = true;
            cleanupLocationListener();
            if (!silent) showError(getString(R.string.error_location));
        };
        AppCore.MAIN.postDelayed(locationTimeout, 12000);
    }

    private void updateLocationPlace(double lat, double lon, boolean silent) {
        if (!silent) progress.setVisibility(View.VISIBLE);
        final String previousPinned = silent ? prefs.gpsPinnedKey() : null;
        AppCore.IO.execute(() -> {
            String name = reverseGeocodeName(lat, lon);
            AppCore.MAIN.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!silent) progress.setVisibility(View.GONE);
                WeatherData.Place gps = new WeatherData.Place(name, lat, lon);
                if (silent) {
                    Page active = activePage();
                    if (active == null || previousPinned == null
                            || !previousPinned.equals(active.place.key())) return;
                    List<WeatherData.Place> saved = prefs.savedPlaces();
                    boolean replaced = false;
                    for (int i = 0; i < saved.size(); i++) {
                        if (saved.get(i).key().equals(previousPinned)) {
                            saved.set(i, gps);
                            replaced = true;
                            break;
                        }
                    }
                    if (!replaced) saved.add(0, gps);
                    prefs.setSavedPlaces(saved);
                    prefs.setGpsPinnedKey(gps.key());
                    rebuildPages(gps);
                    return;
                }
                prefs.setGpsPinnedKey(gps.key());
                if (!isSaved(gps)) {
                    List<WeatherData.Place> saved = prefs.savedPlaces();
                    saved.add(0, gps);
                    prefs.setSavedPlaces(saved);
                }
                openPlace(gps);
            });
        });
    }

    private String reverseGeocodeName(double lat, double lon) {
        try {
            if (Geocoder.isPresent()) {
                List<Address> list = new Geocoder(this, Locale.getDefault()).getFromLocation(lat, lon, 1);
                if (list != null && !list.isEmpty()) {
                    Address a = list.get(0);
                    String city = firstNonEmpty(a.getLocality(), a.getSubAdminArea(),
                            a.getSubLocality(), a.getAdminArea(), a.getFeatureName());
                    if (city != null) {
                        StringBuilder sb = new StringBuilder(city);
                        String reg = a.getAdminArea(), ctr = a.getCountryName();
                        if (reg != null && !reg.equalsIgnoreCase(city)) sb.append(", ").append(reg);
                        if (ctr != null && !ctr.equalsIgnoreCase(reg) && !ctr.equalsIgnoreCase(city)) sb.append(", ").append(ctr);
                        return sb.toString();
                    }
                }
            }
        } catch (Exception ignored) {}
        return getString(R.string.my_location);
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) if (v != null && !v.trim().isEmpty()) return v.trim();
        return null;
    }

    private void cleanupLocationListener() {
        if (locationTimeout != null) {
            AppCore.MAIN.removeCallbacks(locationTimeout);
            locationTimeout = null;
        }
        if (activeLocationListener != null) {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) try { lm.removeUpdates(activeLocationListener); } catch (Exception ignored) {}
            activeLocationListener = null;
        }
    }

    private void showError(String msg) {
        AppCore.MAIN.post(() -> {
            if (!isFinishing() && !isDestroyed()) {
                progress.setVisibility(View.GONE);
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            }
        });
    }
}
