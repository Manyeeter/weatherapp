package com.manyeeter.weatherapp;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Weather & natural hazard map screen using shared Ui, Units, and AppCore helpers. */
public class MapActivity extends Activity {

    private Prefs prefs;
    private ThemeManager.Colors themeColors;
    private LayoutInflater inflater;
    private String appliedThemeKey;

    private MapView mapView;
    private EditText editSearch;
    private LinearLayout searchResults;
    private LinearLayout layerStrip;
    private View mapProgress;
    private View legendCard;
    private LegendView legendView;
    private TextView legendTitle;
    private TextView legendAttribution;
    private Button btnPastEvents;

    private final Map<String, View> layerWraps = new HashMap<>();
    private final Map<String, TextView> layerChips = new HashMap<>();
    private final List<TextView> layerBadges = new ArrayList<>();
    private TextView btnAddLayer;
    private boolean editingLayers;
    private String dragLayerId;

    private String displayedLayer = WeatherOverlay.TEMP;
    private int overlaySeq = 0;
    private String selectedLayer;
    private boolean destroyed;
    private final Runnable showProgressRunnable = () -> {
        if (!destroyed) mapProgress.setVisibility(View.VISIBLE);
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new Prefs(this);
        appliedThemeKey = ThemeManager.styleKey(this, prefs);
        setTheme(ThemeManager.styleRes(this, prefs));
        super.onCreate(savedInstanceState);
        inflater = LayoutInflater.from(this);
        setContentView(R.layout.activity_map);
        themeColors = ThemeManager.colors(this);
        Ui.applyWindowColors(this, themeColors.bg, themeColors.bgDeep, themeColors.light);

        mapView = findViewById(R.id.mapView);
        editSearch = findViewById(R.id.editMapSearch);
        searchResults = findViewById(R.id.mapSearchResults);
        layerStrip = findViewById(R.id.layerStrip);
        mapProgress = findViewById(R.id.mapProgress);
        legendView = findViewById(R.id.legendView);
        legendTitle = findViewById(R.id.legendTitle);
        legendAttribution = findViewById(R.id.legendAttribution);
        legendCard = (View) legendView.getParent();
        btnPastEvents = findViewById(R.id.btnPastEvents);
        btnPastEvents.setOnClickListener(v -> showOlderEventsSheet());

        mapView.setBackgroundColor(themeColors.bgDeep);
        mapView.setPlaceholderColor(themeColors.card);
        mapView.setAccentColor(themeColors.accent);
        mapView.setPrefs(prefs);
        mapView.setListener(new MapView.Listener() {
            @Override public void onCameraIdle() { refreshOverlay(); }
            @Override public void onHazardEventClick(HazardEvents.Event ev) { showEventDetails(ev); }
        });

        Intent intent = getIntent();
        double lat = intent.getDoubleExtra("lat", Double.NaN);
        double lon = intent.getDoubleExtra("lon", Double.NaN);
        if (!Double.isNaN(lat) && !Double.isNaN(lon)) {
            mapView.setMarker(lat, lon);
            mapView.setCamera(lat, lon, 6.0);
        } else {
            mapView.setCamera(20.0, 0.0, 2.0);
        }

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnMapSearch).setOnClickListener(v -> searchPlace());
        findViewById(R.id.btnZoomIn).setOnClickListener(v -> mapView.zoomBy(1.0));
        findViewById(R.id.btnZoomOut).setOnClickListener(v -> mapView.zoomBy(-1.0));
        editSearch.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_SEARCH) { searchPlace(); return true; }
            return false;
        });
        layerStrip.setOnDragListener((v, ev) -> {
            if (ev.getAction() == DragEvent.ACTION_DRAG_ENDED) dragLayerId = null;
            return true;
        });

        List<String> visible = prefs.mapLayers();
        selectedLayer = visible.isEmpty() ? null : visible.get(0);
        buildLayerStrip();
        if (selectedLayer != null) selectLayer(selectedLayer);
        else updateLegend();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!appliedThemeKey.equals(ThemeManager.styleKey(this, prefs))) { recreate(); return; }
        mapView.setPrefs(prefs);
        updateLegend();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && editingLayers) {
            List<View> targets = new ArrayList<>(layerWraps.values());
            if (btnAddLayer != null) targets.add(btnAddLayer);
            if (!Ui.isInsideAny(targets, ev)) setLayerEditMode(false);
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onBackPressed() {
        if (editingLayers) { setLayerEditMode(false); return; }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        destroyed = true;
        AppCore.MAIN.removeCallbacks(showProgressRunnable);
        if (mapView != null) mapView.destroy();
    }

    // ---------------------------------------------------------------- layers strip

    private void buildLayerStrip() {
        layerStrip.removeAllViews();
        layerWraps.clear();
        layerChips.clear();
        layerBadges.clear();

        int dp4 = Ui.dp(this, 4), dp5 = Ui.dp(this, 5), dp8 = Ui.dp(this, 8);
        for (String id : prefs.mapLayers()) {
            WeatherOverlay.Layer l = WeatherOverlay.layer(id);
            if (!l.id.equals(id)) continue;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp4);
            layerStrip.addView(buildLayerTile(l, dp5), lp);
        }

        btnAddLayer = new TextView(this);
        btnAddLayer.setText(R.string.details_add);
        btnAddLayer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        btnAddLayer.setTextColor(themeColors.accent);
        btnAddLayer.setTypeface(null, Typeface.BOLD);
        btnAddLayer.setGravity(Gravity.CENTER);
        btnAddLayer.setMinHeight(Ui.dp(this, 40));
        btnAddLayer.setMinWidth(Ui.dp(this, 40));
        btnAddLayer.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        btnAddLayer.setBackgroundResource(R.drawable.tab_unselected_bg);
        btnAddLayer.setContentDescription(getString(R.string.map_layer_add_desc));
        btnAddLayer.setOnClickListener(v -> showAddLayerMenu());
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp5;
        alp.setMarginEnd(dp8);
        layerStrip.addView(btnAddLayer, alp);

        updateAddLayerButton();
        updateLayerChips();
    }

    private FrameLayout buildLayerTile(WeatherOverlay.Layer layer, int dp5) {
        FrameLayout wrap = new FrameLayout(this);
        wrap.setTag(layer.id);

        TextView chip = new TextView(this);
        chip.setText(layer.labelRes);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setMinHeight(Ui.dp(this, 40));
        chip.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        chip.setContentDescription(getString(R.string.map_layer_desc, getString(layer.labelRes)));
        chip.setOnClickListener(v -> { if (!editingLayers) selectLayer(layer.id); });
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp5;
        clp.setMarginEnd(dp5);
        wrap.addView(chip, clp);

        TextView badge = new TextView(this);
        badge.setText(R.string.tab_remove);
        badge.setTextColor(themeColors.onAccent);
        badge.setTextSize(10);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackgroundResource(R.drawable.badge_bg);
        badge.setContentDescription(getString(R.string.map_layer_remove_desc, getString(layer.labelRes)));
        int badgeSz = Ui.dp(this, 20);
        badge.setLayoutParams(new FrameLayout.LayoutParams(badgeSz, badgeSz, Gravity.TOP | Gravity.END));
        badge.setVisibility(editingLayers ? View.VISIBLE : View.GONE);
        badge.setOnClickListener(v -> removeLayer(layer.id));
        wrap.addView(badge);

        View.OnLongClickListener onLong = v -> {
            if (!editingLayers) setLayerEditMode(true);
            dragLayerId = layer.id;
            wrap.startDragAndDrop(ClipData.newPlainText("map_layer", layer.id),
                    new View.DragShadowBuilder(wrap), null, 0);
            return true;
        };
        wrap.setOnLongClickListener(onLong);
        chip.setOnLongClickListener(onLong);
        wrap.setOnDragListener((v, ev) -> {
            if (ev.getAction() == DragEvent.ACTION_DRAG_ENTERED && dragLayerId != null
                    && v.getTag() instanceof String && !dragLayerId.equals(v.getTag())) {
                moveLayer(dragLayerId, (String) v.getTag());
            }
            return true;
        });

        layerWraps.put(layer.id, wrap);
        layerChips.put(layer.id, chip);
        layerBadges.add(badge);
        return wrap;
    }

    private void updateLayerChips() {
        for (Map.Entry<String, TextView> e : layerChips.entrySet()) {
            boolean sel = e.getKey().equals(selectedLayer);
            TextView c = e.getValue();
            c.setBackgroundResource(sel ? R.drawable.tab_selected_bg : R.drawable.tab_unselected_bg);
            c.setTextColor(sel ? themeColors.accent : themeColors.text);
            c.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            c.setSelected(sel);
        }
    }

    private void updateAddLayerButton() {
        if (btnAddLayer == null) return;
        boolean hasHidden = prefs.mapLayers().size() < WeatherOverlay.LAYERS.length;
        btnAddLayer.setVisibility((editingLayers || hasHidden) ? View.VISIBLE : View.GONE);
    }

    private void setLayerEditMode(boolean editing) {
        editingLayers = editing;
        for (TextView b : layerBadges) b.setVisibility(editing ? View.VISIBLE : View.GONE);
        updateAddLayerButton();
    }

    private void removeLayer(String id) {
        List<String> order = prefs.mapLayers();
        if (!order.remove(id)) return;
        prefs.setMapLayers(order);
        if (id.equals(selectedLayer)) selectedLayer = order.isEmpty() ? null : order.get(0);
        buildLayerStrip();
        if (selectedLayer != null) {
            selectLayer(selectedLayer);
        } else {
            overlaySeq++;
            AppCore.MAIN.removeCallbacks(showProgressRunnable);
            mapProgress.setVisibility(View.GONE);
            mapView.setOverlay(null);
            mapView.setHazardEvents(null);
            mapView.setSelectedHazardId(null);
            updateLegend();
        }
    }

    private void moveLayer(String draggedId, String targetId) {
        List<String> order = prefs.mapLayers();
        int from = order.indexOf(draggedId), to = order.indexOf(targetId);
        if (from < 0 || to < 0 || from == to) return;
        order.remove(from);
        order.add(to, draggedId);
        prefs.setMapLayers(order);

        Map<View, int[]> prev = Ui.capturePositions(layerStrip);
        layerStrip.removeAllViews();
        int dp4 = Ui.dp(this, 4), dp5 = Ui.dp(this, 5), dp8 = Ui.dp(this, 8);
        for (String id : order) {
            View wrap = layerWraps.get(id);
            if (wrap == null) continue;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp4);
            layerStrip.addView(wrap, lp);
        }
        if (btnAddLayer != null) {
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            alp.topMargin = dp5;
            alp.setMarginEnd(dp8);
            layerStrip.addView(btnAddLayer, alp);
        }
        Ui.animateFlip(layerStrip, prev);
    }

    private void showAddLayerMenu() {
        Ui.showAddSheet(this, themeColors,
                R.string.map_layer_add_title, R.string.map_layer_add_hint, R.string.map_layer_all_shown,
                () -> {
                    List<String> visible = prefs.mapLayers();
                    List<Ui.SheetItem> out = new ArrayList<>();
                    for (WeatherOverlay.Layer l : WeatherOverlay.LAYERS) {
                        if (!visible.contains(l.id)) out.add(new Ui.SheetItem(l.id, getString(l.labelRes), l.iconRes));
                    }
                    return out;
                },
                item -> {
                    List<String> order = prefs.mapLayers();
                    if (!order.contains(item.id)) order.add(item.id);
                    prefs.setMapLayers(order);
                    if (selectedLayer == null) selectedLayer = item.id;
                    buildLayerStrip();
                    selectLayer(selectedLayer);
                });
    }

    // ---------------------------------------------------------------- overlay & hazard loading

    private void selectLayer(String layerId) {
        selectedLayer = WeatherOverlay.layer(layerId).id;
        updateLayerChips();
        updateLegend();
        refreshOverlay();
    }

    private void updateLegend() {
        if (btnPastEvents != null) {
            boolean hazard = selectedLayer != null && WeatherOverlay.isHazardLayer(selectedLayer);
            btnPastEvents.setVisibility(hazard ? View.VISIBLE : View.GONE);
            if (hazard) updatePastEventsButton();
        }
        if (legendView == null) return;
        if (selectedLayer == null) {
            if (legendCard != null) legendCard.setVisibility(View.GONE);
            return;
        }
        if (legendCard != null) legendCard.setVisibility(View.VISIBLE);
        WeatherOverlay.Layer layer = WeatherOverlay.layer(selectedLayer);
        String unit = Units.overlayUnitLabel(layer, prefs);
        String name = getString(layer.labelRes);
        legendTitle.setText(unit.isEmpty() ? name : name + " (" + unit + ")");
        legendView.setLayer(layer, prefs, themeColors.textSoft);
        if (legendAttribution != null) {
            if (WeatherOverlay.EARTHQUAKE.equals(layer.id)) {
                legendAttribution.setText("© Esri, OpenStreetMap · Data: USGS / EMSC");
            } else if (WeatherOverlay.VOLCANO.equals(layer.id)) {
                legendAttribution.setText("© Esri, OpenStreetMap · Data: GDACS / Smithsonian");
            } else if (WeatherOverlay.isHazardLayer(layer.id)) {
                legendAttribution.setText("© Esri, OpenStreetMap · Data: GDACS / NASA EONET");
            } else {
                legendAttribution.setText(R.string.map_attribution);
            }
        }
    }

    private void refreshOverlay() {
        if (destroyed || selectedLayer == null) return;
        String layerId = selectedLayer;
        if (WeatherOverlay.isHazardLayer(layerId)) {
            refreshHazardLayer(layerId);
            return;
        }
        mapView.setHazardEvents(null);
        mapView.setSelectedHazardId(null);

        float[] b = mapView.visibleBounds(0.45f);
        if (b == null) return;
        double zoom = mapView.getZoom();
        float[] needBounds = mapView.visibleBounds(-0.05f);
        float[] need = needBounds != null ? needBounds : b;

        WeatherOverlay.Overlay cached = WeatherOverlay.getCachedOverlay(layerId, zoom, need);
        if (cached != null) {
            overlaySeq++;
            AppCore.MAIN.removeCallbacks(showProgressRunnable);
            mapProgress.setVisibility(View.GONE);
            displayedLayer = layerId;
            mapView.setOverlay(cached);
            updateLegend();
            return;
        }

        int seq = ++overlaySeq;
        AppCore.MAIN.removeCallbacks(showProgressRunnable);
        AppCore.MAIN.postDelayed(showProgressRunnable, 250);
        AppCore.IO.execute(() -> {
            try {
                WeatherOverlay.Overlay o = WeatherOverlay.build(layerId, b[0], b[1], b[2], b[3], zoom, need);
                AppCore.MAIN.post(() -> {
                    if (destroyed || seq != overlaySeq) return;
                    AppCore.MAIN.removeCallbacks(showProgressRunnable);
                    mapProgress.setVisibility(View.GONE);
                    displayedLayer = layerId;
                    mapView.setOverlay(o);
                    updateLegend();
                });
            } catch (Exception e) {
                handleLayerError(seq, e);
            }
        });
    }

    private void updatePastEventsButton() {
        if (btnPastEvents == null) return;
        int days = prefs.hazardWindowDays();
        if (days == HazardEvents.DEFAULT_WINDOW_DAYS) {
            btnPastEvents.setText(R.string.map_show_past_events);
        } else {
            btnPastEvents.setText(getString(R.string.map_older_events_range, rangeLabel(days)));
        }
    }

    private String rangeLabel(int days) {
        if (days == HazardEvents.WINDOW_1_MONTH_DAYS) return getString(R.string.map_range_1_month);
        if (days == HazardEvents.WINDOW_3_MONTHS_DAYS) return getString(R.string.map_range_3_months);
        if (days == HazardEvents.WINDOW_1_YEAR_DAYS) return getString(R.string.map_range_1_year);
        return getString(R.string.map_range_last_week);
    }

    private void showOlderEventsSheet() {
        Ui.SheetViews sv = Ui.createSheetShell(this, themeColors,
                getString(R.string.map_older_events_title),
                getString(R.string.map_older_events_hint));
        int[] daysOptions = {HazardEvents.DEFAULT_WINDOW_DAYS, HazardEvents.WINDOW_1_MONTH_DAYS,
                HazardEvents.WINDOW_3_MONTHS_DAYS, HazardEvents.WINDOW_1_YEAR_DAYS};
        int[] labelRes = {R.string.map_range_last_week, R.string.map_range_1_month,
                R.string.map_range_3_months, R.string.map_range_1_year};
        int current = prefs.hazardWindowDays();
        int pad = Ui.dp(this, 12);
        for (int i = 0; i < daysOptions.length; i++) {
            final int picked = daysOptions[i];
            boolean selected = picked == current;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.tile_bg);
            row.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 12));
            row.setLayoutParams(Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 0, Ui.dp(this, 8), 0));
            row.addView(Ui.label(this, getString(labelRes[i]),
                    selected ? themeColors.accent : themeColors.text, 15, selected),
                    Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f, 0, 0));
            if (selected) {
                row.addView(Ui.label(this, "✓", themeColors.accent, 16, true));
            }
            row.setOnClickListener(v -> {
                sv.dialog.dismiss();
                if (prefs.hazardWindowDays() == picked) return;
                prefs.setHazardWindowDays(picked);
                updatePastEventsButton();
                if (selectedLayer != null && WeatherOverlay.isHazardLayer(selectedLayer)) refreshOverlay();
            });
            sv.list.addView(row);
        }
        sv.dialog.show();
    }

    private void refreshHazardLayer(String layerId) {
        mapView.setOverlay(null);
        int windowDays = prefs.hazardWindowDays();
        List<HazardEvents.Event> cached = HazardEvents.getCached(layerId, windowDays);
        if (cached != null) {
            overlaySeq++;
            AppCore.MAIN.removeCallbacks(showProgressRunnable);
            mapProgress.setVisibility(View.GONE);
            displayedLayer = layerId;
            mapView.setHazardEvents(cached);
            updateLegend();
            return;
        }

        int seq = ++overlaySeq;
        AppCore.MAIN.removeCallbacks(showProgressRunnable);
        AppCore.MAIN.postDelayed(showProgressRunnable, 200);
        AppCore.IO.execute(() -> {
            try {
                List<HazardEvents.Event> events = HazardEvents.fetch(layerId, windowDays);
                AppCore.MAIN.post(() -> {
                    if (destroyed || seq != overlaySeq) return;
                    AppCore.MAIN.removeCallbacks(showProgressRunnable);
                    mapProgress.setVisibility(View.GONE);
                    displayedLayer = layerId;
                    mapView.setSelectedHazardId(null);
                    mapView.setHazardEvents(events);
                    updateLegend();
                });
            } catch (Exception e) {
                handleLayerError(seq, e);
            }
        });
    }

    private void handleLayerError(int seq, Exception e) {
        AppCore.MAIN.post(() -> {
            if (destroyed || seq != overlaySeq) return;
            AppCore.MAIN.removeCallbacks(showProgressRunnable);
            mapProgress.setVisibility(View.GONE);
            int res = (e instanceof AppCore.RateLimitException || String.valueOf(e.getMessage()).contains("429"))
                    ? R.string.map_layer_limit : R.string.map_layer_error;
            Toast.makeText(this, res, Toast.LENGTH_SHORT).show();
            if (!displayedLayer.equals(selectedLayer) && layerChips.containsKey(displayedLayer)) {
                selectedLayer = displayedLayer;
                updateLayerChips();
                updateLegend();
            }
        });
    }

    private void showEventDetails(HazardEvents.Event ev) {
        if (destroyed || ev == null) return;
        View content = inflater.inflate(R.layout.dialog_add_detail, null, false);
        Dialog dialog = Ui.createBottomSheet(this, content);

        boolean isEq = HazardEvents.TYPE_EARTHQUAKE.equals(ev.type);
        boolean isVol = HazardEvents.TYPE_VOLCANO.equals(ev.type);
        ((TextView) content.findViewById(R.id.addMenuTitle)).setText(
                isEq ? ev.title : hazardPrefix(ev.type) + " · " + ev.title);
        ((TextView) content.findViewById(R.id.addMenuHint)).setText(
                ev.subtitle + " · " + String.format(Locale.US, "%.2f°, %.2f°", ev.lat, ev.lon));

        LinearLayout list = content.findViewById(R.id.addDetailList);
        ((ScrollView) content.findViewById(R.id.addDetailScroll)).getLayoutParams().height =
                LinearLayout.LayoutParams.WRAP_CONTENT;

        Ui.addDetailRow(list, themeColors, isEq ? "Magnitude" : "Alert / Severity", ev.severityLabel);
        Ui.addDetailRow(list, themeColors, "Safety radius", Math.round(ev.safetyRadiusKm) + " km");
        if (!Double.isNaN(ev.depthKm)) {
            Ui.addDetailRow(list, themeColors, "Depth", Units.fmt1(ev.depthKm) + " km");
        }
        if (ev.timeMs > 0) {
            String pat = prefs.clock24() ? "dd MMM yyyy, HH:mm" : "dd MMM yyyy, h:mm a";
            Ui.addDetailRow(list, themeColors, "Reported",
                    DateTimeFormatter.ofPattern(pat, Locale.getDefault())
                            .format(Instant.ofEpochMilli(ev.timeMs).atZone(ZoneId.systemDefault())));
        }
        if (ev.tsunami) Ui.addDetailRow(list, themeColors, "Tsunami", "Warning / information issued");

        if (ev.details != null && !ev.details.isEmpty()) {
            TextView det = new TextView(this);
            det.setText(ev.details);
            det.setTextColor(themeColors.textSoft);
            det.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            det.setLineSpacing(0f, 1.25f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = Ui.dp(this, 8);
            det.setLayoutParams(dlp);
            list.addView(det);
        }

        TextView src = new TextView(this);
        src.setText("Source: " + ev.source);
        src.setTextColor(themeColors.muted);
        src.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(this, 6);
        src.setLayoutParams(slp);
        list.addView(src);

        Button zoomBtn = new Button(this);
        zoomBtn.setText("Zoom to event");
        zoomBtn.setBackgroundResource(R.drawable.accent_button_bg);
        zoomBtn.setTextColor(themeColors.onAccent);
        zoomBtn.setTypeface(null, Typeface.BOLD);
        zoomBtn.setAllCaps(false);
        LinearLayout.LayoutParams zlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 44));
        zlp.topMargin = Ui.dp(this, 12);
        zoomBtn.setLayoutParams(zlp);
        zoomBtn.setOnClickListener(v -> {
            dialog.dismiss();
            double tz = isVol ? 10.5 : (HazardEvents.TYPE_CYCLONE.equals(ev.type) || ev.safetyRadiusKm >= 150 ? 6.8 : 8.5);
            mapView.animateTo(ev.lat, ev.lon, tz);
        });
        list.addView(zoomBtn);

        content.findViewById(R.id.btnAddClose).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private static String hazardPrefix(String type) {
        if (HazardEvents.TYPE_VOLCANO.equals(type)) return "Volcano";
        if (HazardEvents.TYPE_WILDFIRE.equals(type)) return "Wildfire";
        if (HazardEvents.TYPE_FLOOD.equals(type)) return "Flood";
        if (HazardEvents.TYPE_CYCLONE.equals(type)) return "Cyclone";
        return "Alert";
    }

    // ---------------------------------------------------------------- search

    private void searchPlace() {
        String query = editSearch.getText().toString().trim();
        if (TextUtils.isEmpty(query)) {
            editSearch.setError(getString(R.string.hint_city));
            return;
        }
        Ui.hideKeyboard(editSearch);
        editSearch.clearFocus();
        searchResults.removeAllViews();
        searchResults.setVisibility(View.GONE);
        AppCore.IO.execute(() -> {
            try {
                List<WeatherData.Place> places = WeatherApi.geocode(query);
                AppCore.MAIN.post(() -> {
                    if (destroyed) return;
                    if (places.isEmpty()) {
                        Toast.makeText(this, R.string.error_city, Toast.LENGTH_LONG).show();
                    } else if (places.size() == 1) {
                        editSearch.setText("");
                        zoomToPlace(places.get(0));
                    } else {
                        searchResults.removeAllViews();
                        for (WeatherData.Place p : places) {
                            TextView tv = (TextView) inflater.inflate(R.layout.item_search_result, searchResults, false);
                            tv.setText(p.name);
                            tv.setOnClickListener(v -> {
                                searchResults.removeAllViews();
                                searchResults.setVisibility(View.GONE);
                                editSearch.setText("");
                                Ui.hideKeyboard(editSearch);
                                zoomToPlace(p);
                            });
                            searchResults.addView(tv);
                        }
                        searchResults.setVisibility(View.VISIBLE);
                    }
                });
            } catch (Exception e) {
                AppCore.MAIN.post(() -> {
                    if (!destroyed) Toast.makeText(this, R.string.map_search_error, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void zoomToPlace(WeatherData.Place place) {
        mapView.setMarker(place.lat, place.lon);
        mapView.animateTo(place.lat, place.lon, 7.5);
    }
}
