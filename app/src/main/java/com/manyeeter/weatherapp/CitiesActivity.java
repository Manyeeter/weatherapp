package com.manyeeter.weatherapp;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Full-screen Manage Cities experience:
 * - Off-thread binary disk reads + per-card ViewHolder updates (no full-list rebuild churn)
 * - Debounced automatic live search results + quick-pick chips
 * - Drag-and-drop reordering and multi-select delete
 */
public class CitiesActivity extends Activity {

    static final String EXTRA_SELECT_KEY = "select_key";
    static final String EXTRA_PREVIEW_PLACE_JSON = "preview_place_json";
    static final String EXTRA_USE_GPS = "use_gps";
    static final String EXTRA_CHANGED = "changed";

    private static final class PresetCity {
        final String label, fullName;
        final double lat, lon;
        PresetCity(String label, String fullName, double lat, double lon) {
            this.label = label; this.fullName = fullName; this.lat = lat; this.lon = lon;
        }
        WeatherData.Place toPlace() { return new WeatherData.Place(fullName, lat, lon); }
    }

    private static final PresetCity[] TOP_LOCAL = {
            new PresetCity("Amsterdam", "Amsterdam, North Holland, The Netherlands", 52.3676, 4.9041),
            new PresetCity("Rotterdam", "Rotterdam, South Holland, The Netherlands", 51.9244, 4.4777),
            new PresetCity("Den Haag", "The Hague, South Holland, The Netherlands", 52.0705, 4.3007),
            new PresetCity("Utrecht", "Utrecht, Utrecht, The Netherlands", 52.0907, 5.1214),
            new PresetCity("Eindhoven", "Eindhoven, North Brabant, The Netherlands", 51.4416, 5.4697),
    };

    private static final PresetCity[] TOP_WORLD = {
            new PresetCity("New York", "New York, New York, United States", 40.7128, -74.0060),
            new PresetCity("Paris", "Paris, Île-de-France, France", 48.8566, 2.3522),
            new PresetCity("London", "London, England, United Kingdom", 51.5074, -0.1278),
            new PresetCity("Tokyo", "Tokyo, Tokyo, Japan", 35.6762, 139.6503),
            new PresetCity("Rome", "Rome, Lazio, Italy", 41.9028, 12.4964),
            new PresetCity("Dubai", "Dubai, Dubai, United Arab Emirates", 25.2048, 55.2708),
            new PresetCity("Moscow", "Moscow, Moscow, Russia", 55.7558, 37.6173),
            new PresetCity("Sydney", "Sydney, New South Wales, Australia", -33.8688, 151.2093),
            new PresetCity("Singapore", "Singapore, Singapore", 1.3521, 103.8198),
            new PresetCity("Beijing", "Beijing, Beijing, China", 39.9042, 116.4074),
            new PresetCity("Athens", "Athens, Attica, Greece", 37.9838, 23.7275),
    };

    private static final class CardHolder {
        final LinearLayout card;
        final TextView aqi, temp, cond;
        final ImageView handle, checkbox;
        final boolean selectable;

        CardHolder(LinearLayout card, TextView aqi, TextView temp, TextView cond,
                   ImageView handle, ImageView checkbox, boolean selectable) {
            this.card = card; this.aqi = aqi; this.temp = temp; this.cond = cond;
            this.handle = handle; this.checkbox = checkbox; this.selectable = selectable;
        }
    }

    private Prefs prefs;
    private ThemeManager.Colors themeColors;
    private String appliedThemeKey;
    private LayoutInflater inflater;

    private final Map<String, WeatherData> weatherByKey = new HashMap<>();
    private final Map<String, CardHolder> holders = new HashMap<>();
    private final Set<String> loadingKeys = new HashSet<>();

    private View managePane, normalHeader, editHeader, deleteBar, searchTrigger;
    private ImageButton btnEditMode, btnAddFab;
    private TextView textSelectedCount, btnSelectAll, textDeleteLabel;
    private View btnDeleteSelected;
    private ImageView imgDeleteTrash;
    private LinearLayout citiesList;

    private View searchPane, btnClearQuery;
    private EditText editCitySearch;
    private ScrollView searchResultsScroll, quickPicksScroll;
    private LinearLayout searchResultsList, quickPicksContainer;

    private List<WeatherData.Place> places = new ArrayList<>();
    private boolean editMode, listChanged;
    private String dragKey;
    private final Set<String> selectedKeys = new HashSet<>();
    private int searchToken;
    private Runnable pendingSearch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new Prefs(this);
        appliedThemeKey = ThemeManager.styleKey(this, prefs);
        setTheme(ThemeManager.styleRes(this, prefs));
        themeColors = ThemeManager.colors(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_cities);
        inflater = LayoutInflater.from(this);
        Ui.applyWindowColors(this, themeColors.bg, themeColors.bgDeep, themeColors.light);

        managePane = findViewById(R.id.managePane);
        normalHeader = findViewById(R.id.normalHeader);
        editHeader = findViewById(R.id.editHeader);
        deleteBar = findViewById(R.id.deleteBar);
        searchTrigger = findViewById(R.id.searchTrigger);
        btnEditMode = findViewById(R.id.btnEditMode);
        btnAddFab = findViewById(R.id.btnAddFab);
        textSelectedCount = findViewById(R.id.textSelectedCount);
        btnSelectAll = findViewById(R.id.btnSelectAll);
        btnDeleteSelected = findViewById(R.id.btnDeleteSelected);
        imgDeleteTrash = findViewById(R.id.imgDeleteTrash);
        textDeleteLabel = findViewById(R.id.textDeleteLabel);
        citiesList = findViewById(R.id.citiesList);

        searchPane = findViewById(R.id.searchPane);
        editCitySearch = findViewById(R.id.editCitySearch);
        btnClearQuery = findViewById(R.id.btnClearQuery);
        searchResultsScroll = findViewById(R.id.searchResultsScroll);
        searchResultsList = findViewById(R.id.searchResultsList);
        quickPicksScroll = findViewById(R.id.quickPicksScroll);
        quickPicksContainer = findViewById(R.id.quickPicksContainer);

        styleChrome();
        findViewById(R.id.btnBack).setOnClickListener(v -> finishWithResult(null));
        btnEditMode.setOnClickListener(v -> enterEditMode(null));
        findViewById(R.id.btnEditCancel).setOnClickListener(v -> exitEditMode());
        btnSelectAll.setOnClickListener(v -> toggleSelectAll());
        btnDeleteSelected.setOnClickListener(v -> deleteSelectedCities());

        searchTrigger.setOnClickListener(v -> openSearchPane());
        btnAddFab.setOnClickListener(v -> openSearchPane());
        findViewById(R.id.btnSearchCancel).setOnClickListener(v -> closeSearchPane());
        btnClearQuery.setOnClickListener(v -> editCitySearch.setText(""));

        setupSearchInput();
        reloadPlaces();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!appliedThemeKey.equals(ThemeManager.styleKey(this, prefs))) { recreate(); return; }
        reloadPlaces();
    }

    @Override
    public void onBackPressed() {
        if (searchPane.getVisibility() == View.VISIBLE) { closeSearchPane(); return; }
        if (editMode) { exitEditMode(); return; }
        finishWithResult(null);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (pendingSearch != null) AppCore.MAIN.removeCallbacks(pendingSearch);
    }

    private void styleChrome() {
        int pillFill = themeColors.light ? Ui.withAlpha(themeColors.card, 0.90f)
                : ThemeManager.mix(themeColors.card, Color.WHITE, 0.08f);
        int pillStroke = Ui.withAlpha(themeColors.border, 0.65f);
        int r22 = Ui.dp(this, 22), s1 = Ui.dp(this, 1);
        searchTrigger.setBackground(Ui.roundedRect(pillFill, r22, pillStroke, s1));
        findViewById(R.id.searchInputWrap).setBackground(Ui.roundedRect(pillFill, r22, pillStroke, s1));

        GradientDrawable fabBg = new GradientDrawable();
        fabBg.setShape(GradientDrawable.OVAL);
        fabBg.setColor(themeColors.accent);
        btnAddFab.setBackground(fabBg);
        btnAddFab.setImageTintList(ColorStateList.valueOf(themeColors.onAccent));
    }

    // ---------------------------------------------------------------- places & async card load

    private void reloadPlaces() {
        places = prefs.savedPlaces();
        WeatherData.Place last = prefs.lastPlace();
        if (places.isEmpty() && last != null) places.add(last);
        String pinned = prefs.gpsPinnedKey();
        if (pinned != null) {
            for (int i = 0; i < places.size(); i++) {
                if (places.get(i).key().equals(pinned) && i != 0) {
                    places.add(0, places.remove(i));
                    break;
                }
            }
        }
        renderCitiesList();
        for (WeatherData.Place p : places) loadCardWeather(p);
        if (searchPane.getVisibility() == View.VISIBLE
                && editCitySearch.getText().toString().trim().length() < 2) {
            renderQuickPicks();
        }
    }

    /** Memory check on main; binary disk read + optional network fetch strictly off UI thread. */
    private void loadCardWeather(WeatherData.Place p) {
        String key = p.key();
        if (weatherByKey.containsKey(key)) return;
        WeatherApi.CachedWeather mem = WeatherApi.getCachedWeather(key);
        if (mem != null) {
            weatherByKey.put(key, mem.data);
            updateCardHolder(key);
            return;
        }
        if (!loadingKeys.add(key)) return;
        AppCore.IO.execute(() -> {
            WeatherData d = prefs.readCache(p);
            if (d != null) {
                WeatherApi.putCachedWeather(key, d);
                AppCore.MAIN.post(() -> {
                    loadingKeys.remove(key);
                    if (isFinishing() || isDestroyed()) return;
                    weatherByKey.put(key, d);
                    updateCardHolder(key);
                });
                return;
            }
            try {
                WeatherData fresh = WeatherApi.fetchWeather(p);
                prefs.saveCache(p, fresh);
                AppCore.MAIN.post(() -> {
                    loadingKeys.remove(key);
                    if (isFinishing() || isDestroyed()) return;
                    weatherByKey.put(key, fresh);
                    updateCardHolder(key);
                });
            } catch (Exception e) {
                AppCore.MAIN.post(() -> loadingKeys.remove(key));
            }
        });
    }

    private boolean isPinnedGps(WeatherData.Place p) {
        String pinned = prefs.gpsPinnedKey();
        return pinned != null && pinned.equals(p.key());
    }

    private List<WeatherData.Place> selectablePlaces() {
        List<WeatherData.Place> out = new ArrayList<>();
        for (WeatherData.Place p : places) if (!isPinnedGps(p)) out.add(p);
        return out;
    }

    private void renderCitiesList() {
        citiesList.removeAllViews();
        holders.clear();
        boolean hasSel = !selectablePlaces().isEmpty();
        btnEditMode.setVisibility((places.isEmpty() || editMode || !hasSel) ? View.GONE : View.VISIBLE);

        if (places.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.no_saved_cities);
            empty.setTextColor(themeColors.textSoft);
            empty.setTextSize(15);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(Ui.dp(this, 16), Ui.dp(this, 48), Ui.dp(this, 16), Ui.dp(this, 16));
            citiesList.addView(empty);
            return;
        }

        int pH = Ui.dp(this, 18), pV = Ui.dp(this, 16), topGap = Ui.dp(this, 12);
        for (int i = 0; i < places.size(); i++) {
            WeatherData.Place place = places.get(i);
            String key = place.key();
            boolean selectable = !isPinnedGps(place);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(pH, pV, pH, pV);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.topMargin = topGap;
            card.setLayoutParams(clp);

            ImageView handle = new ImageView(this);
            handle.setImageResource(R.drawable.ic_drag_handle);
            handle.setImageTintList(ColorStateList.valueOf(Ui.withAlpha(Color.WHITE, 0.85f)));
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
            hlp.setMarginEnd(Ui.dp(this, 14));
            handle.setLayoutParams(hlp);
            handle.setOnLongClickListener(v -> startCardDrag(card, key));
            card.addView(handle);

            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout nameRow = new LinearLayout(this);
            nameRow.setOrientation(LinearLayout.HORIZONTAL);
            nameRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView tvName = new TextView(this);
            tvName.setText(Units.shortCityName(place.name));
            tvName.setTextColor(Color.WHITE);
            tvName.setTextSize(20);
            tvName.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tvName.setSingleLine(true);
            tvName.setEllipsize(TextUtils.TruncateAt.END);
            nameRow.addView(tvName);

            if (!selectable) {
                ImageView pin = new ImageView(this);
                pin.setImageResource(R.drawable.ic_pin_small);
                pin.setImageTintList(ColorStateList.valueOf(Color.WHITE));
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(this, 15), Ui.dp(this, 15));
                plp.setMarginStart(Ui.dp(this, 6));
                pin.setLayoutParams(plp);
                nameRow.addView(pin);
            }
            infoCol.addView(nameRow);

            TextView tvAqi = new TextView(this);
            tvAqi.setTextColor(Ui.withAlpha(Color.WHITE, 0.85f));
            tvAqi.setTextSize(13);
            tvAqi.setSingleLine(true);
            tvAqi.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            alp.topMargin = Ui.dp(this, 18);
            tvAqi.setLayoutParams(alp);
            infoCol.addView(tvAqi);
            card.addView(infoCol);

            LinearLayout rightCol = new LinearLayout(this);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.setGravity(Gravity.END);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.setMarginStart(Ui.dp(this, 12));
            rightCol.setLayoutParams(rlp);

            TextView tvTemp = new TextView(this);
            tvTemp.setGravity(Gravity.END);
            rightCol.addView(tvTemp);

            ImageView cb = new ImageView(this);
            LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
            cblp.gravity = Gravity.END;
            cblp.topMargin = Ui.dp(this, 4);
            cb.setLayoutParams(cblp);
            rightCol.addView(cb);

            TextView tvCond = new TextView(this);
            tvCond.setTextSize(13);
            tvCond.setSingleLine(true);
            tvCond.setGravity(Gravity.END);
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tvCond.setLayoutParams(colLp);
            rightCol.addView(tvCond);
            card.addView(rightCol);

            CardHolder holder = new CardHolder(card, tvAqi, tvTemp, tvCond, handle, cb, selectable);
            holders.put(key, holder);
            bindHolderState(key, holder);

            card.setOnClickListener(v -> {
                if (editMode) {
                    if (!selectable) return;
                    if (selectedKeys.contains(key)) selectedKeys.remove(key);
                    else selectedKeys.add(key);
                    updateEditHeader();
                    bindHolderState(key, holder);
                } else {
                    finishWithResult(key);
                }
            });
            card.setOnLongClickListener(v -> {
                if (!editMode) { enterEditMode(selectable ? key : null); return true; }
                return selectable && startCardDrag(card, key);
            });
            card.setOnDragListener((v, ev) -> {
                if (ev.getAction() == DragEvent.ACTION_DRAG_ENTERED && dragKey != null
                        && !dragKey.equals(key) && selectable) {
                    movePlace(dragKey, key);
                }
                return true;
            });
            citiesList.addView(card);
        }
    }

    private void updateCardHolder(String key) {
        CardHolder h = holders.get(key);
        if (h != null) bindHolderState(key, h);
    }

    private void bindHolderState(String key, CardHolder h) {
        WeatherData data = weatherByKey.get(key);
        h.card.setBackground(buildCardBg(data));

        if (data != null && data.current.aqi >= 0) {
            h.aqi.setText(getString(R.string.city_air_quality,
                    Math.round(data.current.aqi), WeatherCodes.aqiCategory(data.current.aqi)));
        } else {
            h.aqi.setText(data != null ? "" : getString(R.string.loading));
        }
        h.temp.setText(data != null ? Units.deg(data.current.temp, prefs.isCelsius()) : "--");
        h.cond.setText(data != null ? WeatherCodes.description(data.current.weatherCode) : "");

        boolean showEdit = editMode && h.selectable;
        h.handle.setVisibility(showEdit ? View.VISIBLE : View.GONE);
        h.checkbox.setVisibility(showEdit ? View.VISIBLE : View.GONE);
        if (showEdit) {
            h.checkbox.setImageResource(selectedKeys.contains(key)
                    ? R.drawable.ic_checkbox_checked : R.drawable.ic_checkbox_empty);
            h.temp.setTextSize(26);
            h.temp.setTextColor(Ui.withAlpha(Color.WHITE, 0.55f));
            h.cond.setTextColor(Ui.withAlpha(Color.WHITE, 0.65f));
            ((LinearLayout.LayoutParams) h.cond.getLayoutParams()).topMargin = Ui.dp(this, 2);
        } else {
            h.temp.setTextSize(30);
            h.temp.setTextColor(Color.WHITE);
            h.cond.setTextColor(Ui.withAlpha(Color.WHITE, 0.85f));
            ((LinearLayout.LayoutParams) h.cond.getLayoutParams()).topMargin = Ui.dp(this, 12);
        }
    }

    private GradientDrawable buildCardBg(WeatherData data) {
        int top, bot;
        if (data == null) {
            top = ThemeManager.mix(themeColors.card, 0xFF1F3457, 0.65f);
            bot = ThemeManager.mix(themeColors.bgDeep, 0xFF111C30, 0.70f);
        } else {
            boolean day = data.current.isDay == 1;
            switch (WeatherCodes.backgroundType(data.current.weatherCode, day)) {
                case "clear_day": top = 0xFF2366CA; bot = 0xFF70A9EA; break;
                case "clear_night": top = 0xFF12213D; bot = 0xFF0A1224; break;
                case "fog": top = 0xFFB0BAC7; bot = 0xFF6B7787; break;
                case "snow": top = 0xFF4B6688; bot = 0xFF273952; break;
                case "rain": case "storm": top = 0xFF263854; bot = 0xFF141E30; break;
                default:
                    top = day ? 0xFF426A99 : 0xFF1A2942;
                    bot = day ? 0xFF8AA4C2 : 0xFF0E1728;
                    break;
            }
        }
        return Ui.gradientRect(top, bot, Ui.dp(this, 18), Ui.withAlpha(Color.WHITE, 0.12f), Ui.dp(this, 1));
    }

    // ---------------------------------------------------------------- edit, select, reorder

    private void enterEditMode(String initialKey) {
        if (selectablePlaces().isEmpty()) return;
        editMode = true;
        selectedKeys.clear();
        if (initialKey != null) selectedKeys.add(initialKey);
        normalHeader.setVisibility(View.GONE);
        searchTrigger.setVisibility(View.GONE);
        btnAddFab.setVisibility(View.GONE);
        editHeader.setVisibility(View.VISIBLE);
        deleteBar.setVisibility(View.VISIBLE);
        updateEditHeader();
        for (Map.Entry<String, CardHolder> e : holders.entrySet()) bindHolderState(e.getKey(), e.getValue());
    }

    private void exitEditMode() {
        editMode = false;
        selectedKeys.clear();
        editHeader.setVisibility(View.GONE);
        deleteBar.setVisibility(View.GONE);
        normalHeader.setVisibility(View.VISIBLE);
        searchTrigger.setVisibility(View.VISIBLE);
        btnAddFab.setVisibility(View.VISIBLE);
        btnEditMode.setVisibility((places.isEmpty() || selectablePlaces().isEmpty()) ? View.GONE : View.VISIBLE);
        for (Map.Entry<String, CardHolder> e : holders.entrySet()) bindHolderState(e.getKey(), e.getValue());
    }

    private void updateEditHeader() {
        List<WeatherData.Place> sel = selectablePlaces();
        int count = selectedKeys.size();
        boolean all = !sel.isEmpty() && count == sel.size();
        textSelectedCount.setText(all ? getString(R.string.all_selected)
                : getString(R.string.selected_count, count));
        btnSelectAll.setText(all ? R.string.deselect_all : R.string.select_all);
        boolean on = count > 0;
        btnDeleteSelected.setEnabled(on);
        btnDeleteSelected.setAlpha(on ? 1f : 0.35f);
        imgDeleteTrash.setImageTintList(ColorStateList.valueOf(on ? themeColors.danger : themeColors.textSoft));
        textDeleteLabel.setTextColor(on ? themeColors.text : themeColors.textSoft);
    }

    private void toggleSelectAll() {
        List<WeatherData.Place> sel = selectablePlaces();
        if (sel.isEmpty()) return;
        if (selectedKeys.size() == sel.size()) selectedKeys.clear();
        else for (WeatherData.Place p : sel) selectedKeys.add(p.key());
        updateEditHeader();
        for (Map.Entry<String, CardHolder> e : holders.entrySet()) bindHolderState(e.getKey(), e.getValue());
    }

    private void deleteSelectedCities() {
        if (selectedKeys.isEmpty()) return;
        List<WeatherData.Place> kept = new ArrayList<>();
        for (WeatherData.Place p : prefs.savedPlaces()) {
            if (!selectedKeys.contains(p.key())) kept.add(p);
        }
        prefs.setSavedPlaces(kept);
        WeatherData.Place last = prefs.lastPlace();
        if (last != null && selectedKeys.contains(last.key())) {
            prefs.setLastPlace(kept.isEmpty() ? null : kept.get(0));
        }
        listChanged = true;
        editMode = false;
        selectedKeys.clear();
        editHeader.setVisibility(View.GONE);
        deleteBar.setVisibility(View.GONE);
        normalHeader.setVisibility(View.VISIBLE);
        searchTrigger.setVisibility(View.VISIBLE);
        btnAddFab.setVisibility(View.VISIBLE);
        reloadPlaces();
    }

    private boolean startCardDrag(View card, String key) {
        dragKey = key;
        card.startDragAndDrop(ClipData.newPlainText("city_order", key),
                new View.DragShadowBuilder(card), null, 0);
        return true;
    }

    private void movePlace(String fromKey, String toKey) {
        int from = -1, to = -1;
        for (int i = 0; i < places.size(); i++) {
            String k = places.get(i).key();
            if (k.equals(fromKey)) from = i;
            if (k.equals(toKey)) to = i;
        }
        if (from < 0 || to < 0 || from == to) return;
        WeatherData.Place moving = places.remove(from);
        places.add(to, moving);
        prefs.setSavedPlaces(places);
        listChanged = true;

        Map<View, int[]> prev = Ui.capturePositions(citiesList);
        citiesList.removeAllViews();
        int topGap = Ui.dp(this, 12);
        for (int i = 0; i < places.size(); i++) {
            CardHolder h = holders.get(places.get(i).key());
            if (h == null) continue;
            ((LinearLayout.LayoutParams) h.card.getLayoutParams()).topMargin = i > 0 ? topGap : 0;
            citiesList.addView(h.card);
        }
        Ui.animateFlip(citiesList, prev);
    }

    // ---------------------------------------------------------------- search & quick picks

    private void openSearchPane() {
        managePane.setVisibility(View.GONE);
        searchPane.setVisibility(View.VISIBLE);
        editCitySearch.setText("");
        searchResultsList.removeAllViews();
        searchResultsScroll.setVisibility(View.GONE);
        quickPicksScroll.setVisibility(View.VISIBLE);
        renderQuickPicks();
        editCitySearch.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(editCitySearch, InputMethodManager.SHOW_IMPLICIT);
    }

    private void closeSearchPane() {
        if (pendingSearch != null) AppCore.MAIN.removeCallbacks(pendingSearch);
        searchToken++;
        Ui.hideKeyboard(editCitySearch);
        searchPane.setVisibility(View.GONE);
        managePane.setVisibility(View.VISIBLE);
    }

    private void setupSearchInput() {
        editCitySearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (pendingSearch != null) AppCore.MAIN.removeCallbacks(pendingSearch);
                searchToken++;
                String q = s.toString().trim();
                btnClearQuery.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                if (q.length() < 2) {
                    searchResultsList.removeAllViews();
                    searchResultsScroll.setVisibility(View.GONE);
                    quickPicksScroll.setVisibility(View.VISIBLE);
                    return;
                }
                pendingSearch = () -> performSearch(q, false);
                AppCore.MAIN.postDelayed(pendingSearch, 280L);
            }
        });
        editCitySearch.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_SEARCH) {
                if (pendingSearch != null) AppCore.MAIN.removeCallbacks(pendingSearch);
                String q = editCitySearch.getText().toString().trim();
                if (!q.isEmpty()) performSearch(q, true);
                return true;
            }
            return false;
        });
    }

    private void performSearch(String query, boolean explicit) {
        if (explicit) Ui.hideKeyboard(editCitySearch);
        int token = ++searchToken;
        AppCore.IO.execute(() -> {
            try {
                List<WeatherData.Place> matches = WeatherApi.geocode(query);
                AppCore.MAIN.post(() -> {
                    if (isFinishing() || isDestroyed() || searchPane.getVisibility() != View.VISIBLE
                            || token != searchToken) return;
                    if (matches.isEmpty()) {
                        searchResultsList.removeAllViews();
                        searchResultsScroll.setVisibility(View.GONE);
                        quickPicksScroll.setVisibility(View.VISIBLE);
                        if (explicit) Toast.makeText(this, R.string.error_city, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (explicit && matches.size() == 1) { pickPlace(matches.get(0)); return; }
                    quickPicksScroll.setVisibility(View.GONE);
                    searchResultsScroll.setVisibility(View.VISIBLE);
                    searchResultsList.removeAllViews();
                    for (WeatherData.Place p : matches) {
                        TextView tv = (TextView) inflater.inflate(R.layout.item_search_result, searchResultsList, false);
                        tv.setText(p.name);
                        tv.setOnClickListener(v -> pickPlace(p));
                        searchResultsList.addView(tv);
                    }
                });
            } catch (Exception e) {
                AppCore.MAIN.post(() -> {
                    if (explicit && token == searchToken) {
                        Toast.makeText(this, R.string.error_generic, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void renderQuickPicks() {
        quickPicksContainer.removeAllViews();
        Set<String> existing = new HashSet<>();
        for (WeatherData.Place p : places) existing.add(Units.shortCityName(p.name).toLowerCase(Locale.ROOT));

        addSectionTitle(getString(R.string.current_city_label));
        LinearLayout curRow = createFlowRow();
        WeatherData.Place gps = findPinnedOrLast();
        String gpsLabel = gps != null ? Units.shortCityName(gps.name) : getString(R.string.use_location);
        curRow.addView(buildCityChip(gpsLabel, true, true, v -> {
            Ui.hideKeyboard(editCitySearch);
            Intent out = new Intent();
            out.putExtra(EXTRA_USE_GPS, true);
            out.putExtra(EXTRA_CHANGED, listChanged);
            setResult(RESULT_OK, out);
            finish();
        }));
        quickPicksContainer.addView(curRow);

        addSectionTitle(getString(R.string.top_cities_label));
        addPresetGrid(TOP_LOCAL, existing);
        addSectionTitle(getString(R.string.top_cities_world_label));
        addPresetGrid(TOP_WORLD, existing);
    }

    private WeatherData.Place findPinnedOrLast() {
        String pinned = prefs.gpsPinnedKey();
        if (pinned != null) for (WeatherData.Place p : places) if (p.key().equals(pinned)) return p;
        return prefs.lastPlace();
    }

    private void addSectionTitle(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(themeColors.muted);
        tv.setTextSize(13);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = quickPicksContainer.getChildCount() == 0 ? 0 : Ui.dp(this, 20);
        lp.bottomMargin = Ui.dp(this, 10);
        tv.setLayoutParams(lp);
        quickPicksContainer.addView(tv);
    }

    private void addPresetGrid(PresetCity[] presets, Set<String> existing) {
        int maxW = getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 32);
        LinearLayout row = createFlowRow();
        int used = 0, gap = Ui.dp(this, 8);
        for (PresetCity pc : presets) {
            boolean saved = existing.contains(pc.label.toLowerCase(Locale.ROOT));
            View chip = buildCityChip(pc.label, saved, false, v -> pickPlace(pc.toPlace()));
            chip.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            int w = chip.getMeasuredWidth() + gap;
            if (used > 0 && used + w > maxW) {
                quickPicksContainer.addView(row);
                row = createFlowRow();
                ((LinearLayout.LayoutParams) row.getLayoutParams()).topMargin = gap;
                used = 0;
            }
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.setMarginEnd(gap);
            chip.setLayoutParams(clp);
            row.addView(chip);
            used += w;
        }
        if (row.getChildCount() > 0) quickPicksContainer.addView(row);
    }

    private LinearLayout createFlowRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return r;
    }

    private View buildCityChip(String label, boolean accent, boolean pinIcon, View.OnClickListener click) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(Ui.dp(this, 16), Ui.dp(this, 9), Ui.dp(this, 16), Ui.dp(this, 9));
        int fill = accent ? themeColors.accent : (themeColors.light ? Ui.withAlpha(themeColors.card, 0.90f)
                : ThemeManager.mix(themeColors.card, Color.WHITE, 0.08f));
        chip.setBackground(Ui.roundedRect(fill, Ui.dp(this, 20), 0, 0));

        if (pinIcon) {
            ImageView pin = new ImageView(this);
            pin.setImageResource(R.drawable.ic_pin_small);
            pin.setImageTintList(ColorStateList.valueOf(accent ? themeColors.onAccent : themeColors.text));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(this, 14), Ui.dp(this, 14));
            plp.setMarginEnd(Ui.dp(this, 5));
            pin.setLayoutParams(plp);
            chip.addView(pin);
        }
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(accent ? themeColors.onAccent : themeColors.text);
        tv.setTextSize(14);
        tv.setSingleLine(true);
        chip.addView(tv);
        chip.setOnClickListener(click);
        return chip;
    }

    private void pickPlace(WeatherData.Place place) {
        Ui.hideKeyboard(editCitySearch);
        for (WeatherData.Place p : places) {
            if (p.key().equals(place.key())
                    || Units.shortCityName(p.name).equalsIgnoreCase(Units.shortCityName(place.name))) {
                finishWithResult(p.key());
                return;
            }
        }
        Intent out = new Intent();
        out.putExtra(EXTRA_PREVIEW_PLACE_JSON, place.toJson().toString());
        out.putExtra(EXTRA_CHANGED, listChanged);
        setResult(RESULT_OK, out);
        finish();
    }

    private void finishWithResult(String selectKey) {
        Intent out = new Intent();
        if (selectKey != null) out.putExtra(EXTRA_SELECT_KEY, selectKey);
        out.putExtra(EXTRA_CHANGED, listChanged);
        setResult(RESULT_OK, out);
        finish();
    }
}
