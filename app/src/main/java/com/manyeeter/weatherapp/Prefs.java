package com.manyeeter.weatherapp;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * In-memory cached preferences and fast flat binary per-place weather disk cache.
 * Eliminates repeated SharedPreferences JSON/CSV splitting and org.json DOM disk parses.
 */
final class Prefs {
    private static final String PREFS_NAME = "weather_prefs";
    private static final String KEY_CELSIUS = "celsius";
    private static final String KEY_LAST = "last_place";
    private static final String KEY_GPS_PINNED_KEY = "gps_pinned_key";
    private static final String KEY_SAVED = "saved_places";
    private static final String KEY_THEME = "theme";
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String KEY_WIND = "wind_unit";
    private static final String KEY_PRESSURE = "pressure_unit";
    private static final String KEY_PRECIP = "precip_unit";
    private static final String KEY_DISTANCE = "distance_unit";
    private static final String KEY_CLOCK24 = "clock_24";
    private static final String KEY_REFRESH_MIN = "refresh_minutes";
    private static final String KEY_REFRESH_RESUME = "refresh_on_resume";
    private static final String KEY_WEATHER_TINT = "weather_tint";
    private static final String KEY_DAILY_VIEW = "daily_view";
    private static final String KEY_DETAIL_TILES = "detail_tiles";
    private static final String KEY_MAIN_TILES = "main_tiles";
    private static final String KEY_FRONT_PAGE_V2 = "front_page_v2_migrated";
    private static final String KEY_MAP_LAYERS = "map_layers";
    private static final String KEY_EXTRA_LAYERS_ADDED = "extra_layers_v2_added";
    private static final String KEY_SHOW_PAST_EVENTS = "show_past_hazard_events";
    private static final String KEY_HAZARD_WINDOW_DAYS = "hazard_window_days";
    private static final String KEY_UPDATE_CHECK_MIN = "update_check_minutes";
    private static final String KEY_UPDATE_LAST_CHECK = "update_last_check";
    private static final String KEY_UPDATE_LAST_PROMPTED = "update_last_prompted";
    private static final String KEY_PENDING_UPDATE_URL = "pending_update_url";
    private static final String KEY_DAILY_NOTIFICATION = "daily_notification";

    private static final String DEFAULT_MAIN_TILES = "weather,hourly,daily,aqi,uv,sun,moon,details";
    private static final String DEFAULT_DETAIL_TILES =
            "feels,humidity,wind,gusts,pressure,visibility,dew,precip,rain,cloud";
    private static final String DEFAULT_MAP_LAYERS =
            "temp,feels,rain,snow,wind,gusts,cloud,pressure,humidity,dew,uv,visibility,airquality,earthquake,volcano,wildfire,flood,cyclone";
    private static final String[] REMOVED_DETAIL_TILES = {"uv", "sunrise", "sunset", "aqi"};

    private static final class SharedState {
        final File filesDir;
        final SharedPreferences sp;
        boolean celsius;
        String windUnit, pressureUnit, precipUnit, distanceUnit;
        boolean clock24, refreshOnResume, weatherTint, dailyNotification;
        int autoRefreshMin, updateCheckMinutes, hazardWindowDays;
        long updateLastCheck;
        String updateLastPrompted, pendingUpdateUrl;
        String themeId, themeMode, dailyView, gpsPinnedKey;
        WeatherData.Place lastPlace;
        List<WeatherData.Place> savedPlaces;
        List<String> detailTiles, mainTiles, mapLayers;

        SharedState(Context appCtx) {
            filesDir = appCtx.getFilesDir();
            sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            migrateFrontPageV2();
            reload();
        }

        private void migrateFrontPageV2() {
            if (sp.getBoolean(KEY_FRONT_PAGE_V2, false)) return;
            SharedPreferences.Editor ed = sp.edit()
                    .putBoolean(KEY_FRONT_PAGE_V2, true)
                    .putString(KEY_DAILY_VIEW, "line");
            if (sp.contains(KEY_MAIN_TILES)) {
                List<String> cur = parseCsv(sp.getString(KEY_MAIN_TILES, DEFAULT_MAIN_TILES), null);
                List<String> ordered = new ArrayList<>(cur.size());
                for (String id : DEFAULT_MAIN_TILES.split(",")) {
                    if (cur.contains(id) && !ordered.contains(id)) ordered.add(id);
                }
                for (String id : cur) if (!ordered.contains(id)) ordered.add(id);
                ed.putString(KEY_MAIN_TILES, TextUtils.join(",", ordered));
            }
            ed.apply();
        }

        synchronized void reload() {
            celsius = sp.getBoolean(KEY_CELSIUS, true);
            String w = sp.getString(KEY_WIND, "kmh");
            windUnit = ("mph".equals(w) || "ms".equals(w)) ? w : "kmh";
            String p = sp.getString(KEY_PRESSURE, "hpa");
            pressureUnit = ("inhg".equals(p) || "mmhg".equals(p)) ? p : "hpa";
            precipUnit = "in".equals(sp.getString(KEY_PRECIP, "mm")) ? "in" : "mm";
            String d = sp.getString(KEY_DISTANCE, "auto");
            distanceUnit = ("km".equals(d) || "mi".equals(d)) ? d : "auto";
            clock24 = sp.getBoolean(KEY_CLOCK24, true);
            themeId = ThemeManager.normalize(sp.getString(KEY_THEME, ThemeManager.DEFAULT_THEME));
            themeMode = ThemeManager.normalizeMode(sp.getString(KEY_THEME_MODE, ThemeManager.MODE_SYSTEM));
            dailyView = "list".equals(sp.getString(KEY_DAILY_VIEW, "line")) ? "list" : "line";
            weatherTint = sp.getBoolean(KEY_WEATHER_TINT, true);
            int rm = sp.getInt(KEY_REFRESH_MIN, 60);
            autoRefreshMin = (rm == 0 || rm == 5 || rm == 15 || rm == 30 || rm == 60) ? rm : 60;
            refreshOnResume = sp.getBoolean(KEY_REFRESH_RESUME, false);
            int hw = sp.getInt(KEY_HAZARD_WINDOW_DAYS,
                    sp.getBoolean(KEY_SHOW_PAST_EVENTS, false)
                            ? HazardEvents.WINDOW_1_YEAR_DAYS : HazardEvents.DEFAULT_WINDOW_DAYS);
            hazardWindowDays = HazardEvents.normalizeWindowDays(hw);
            dailyNotification = sp.getBoolean(KEY_DAILY_NOTIFICATION, false);
            int uc = sp.getInt(KEY_UPDATE_CHECK_MIN, 1440);
            updateCheckMinutes = (uc == 0 || uc == 1440 || uc == 10080 || uc == 43200) ? uc : 1440;
            updateLastCheck = sp.getLong(KEY_UPDATE_LAST_CHECK, 0L);
            updateLastPrompted = sp.getString(KEY_UPDATE_LAST_PROMPTED, "");
            pendingUpdateUrl = sp.getString(KEY_PENDING_UPDATE_URL, null);
            gpsPinnedKey = sp.getString(KEY_GPS_PINNED_KEY, null);
            lastPlace = parsePlace(sp.getString(KEY_LAST, null));
            savedPlaces = parsePlaces(sp.getString(KEY_SAVED, null));
            detailTiles = parseCsv(sp.getString(KEY_DETAIL_TILES, DEFAULT_DETAIL_TILES), REMOVED_DETAIL_TILES);
            mainTiles = parseCsv(sp.getString(KEY_MAIN_TILES, DEFAULT_MAIN_TILES), null);
            mapLayers = loadMapLayers();
        }

        private List<String> loadMapLayers() {
            List<String> raw = parseCsv(sp.getString(KEY_MAP_LAYERS, DEFAULT_MAP_LAYERS), null);
            List<String> out = new ArrayList<>(raw.size());
            for (String id : raw) {
                for (WeatherOverlay.Layer l : WeatherOverlay.LAYERS) {
                    if (l.id.equals(id)) { out.add(id); break; }
                }
            }
            if (!sp.getBoolean(KEY_EXTRA_LAYERS_ADDED, false)) {
                boolean changed = false;
                for (WeatherOverlay.Layer l : WeatherOverlay.LAYERS) {
                    if (!out.contains(l.id)) { out.add(l.id); changed = true; }
                }
                sp.edit().putBoolean(KEY_EXTRA_LAYERS_ADDED, true).apply();
                if (changed && sp.contains(KEY_MAP_LAYERS)) {
                    sp.edit().putString(KEY_MAP_LAYERS, TextUtils.join(",", out)).apply();
                }
            }
            return out;
        }
    }

    private static volatile SharedState cachedState;
    private final SharedState st;

    Prefs(Context context) {
        SharedState s = cachedState;
        if (s == null) {
            synchronized (Prefs.class) {
                s = cachedState;
                if (s == null) {
                    s = new SharedState(context.getApplicationContext());
                    cachedState = s;
                }
            }
        }
        st = s;
    }

    // ---------------------------------------------------------------- units

    boolean isCelsius() { return st.celsius; }
    void setCelsius(boolean v) { st.celsius = v; st.sp.edit().putBoolean(KEY_CELSIUS, v).apply(); }

    String windUnit() { return st.windUnit; }
    void setWindUnit(String u) {
        st.windUnit = ("mph".equals(u) || "ms".equals(u)) ? u : "kmh";
        st.sp.edit().putString(KEY_WIND, st.windUnit).apply();
    }

    String pressureUnit() { return st.pressureUnit; }
    void setPressureUnit(String u) {
        st.pressureUnit = ("inhg".equals(u) || "mmhg".equals(u)) ? u : "hpa";
        st.sp.edit().putString(KEY_PRESSURE, st.pressureUnit).apply();
    }

    String precipUnit() { return st.precipUnit; }
    void setPrecipUnit(String u) {
        st.precipUnit = "in".equals(u) ? "in" : "mm";
        st.sp.edit().putString(KEY_PRECIP, st.precipUnit).apply();
    }

    String distanceUnit() { return st.distanceUnit; }
    void setDistanceUnit(String u) {
        st.distanceUnit = ("km".equals(u) || "mi".equals(u)) ? u : "auto";
        st.sp.edit().putString(KEY_DISTANCE, st.distanceUnit).apply();
    }

    boolean clock24() { return st.clock24; }
    void setClock24(boolean v) { st.clock24 = v; st.sp.edit().putBoolean(KEY_CLOCK24, v).apply(); }

    // ---------------------------------------------------------------- appearance & layout

    String themeId() { return st.themeId; }
    void setThemeId(String id) {
        st.themeId = ThemeManager.normalize(id);
        st.sp.edit().putString(KEY_THEME, st.themeId).apply();
    }

    String themeMode() { return st.themeMode; }
    void setThemeMode(String m) {
        st.themeMode = ThemeManager.normalizeMode(m);
        st.sp.edit().putString(KEY_THEME_MODE, st.themeMode).apply();
    }

    String dailyView() { return st.dailyView; }
    void setDailyView(String v) {
        st.dailyView = "list".equals(v) ? "list" : "line";
        st.sp.edit().putString(KEY_DAILY_VIEW, st.dailyView).apply();
    }

    boolean weatherTint() { return st.weatherTint; }
    void setWeatherTint(boolean v) {
        st.weatherTint = v;
        st.sp.edit().putBoolean(KEY_WEATHER_TINT, v).apply();
    }

    List<String> detailTiles() { return new ArrayList<>(st.detailTiles); }
    void setDetailTiles(List<String> ids) {
        st.detailTiles = new ArrayList<>(ids);
        st.sp.edit().putString(KEY_DETAIL_TILES, TextUtils.join(",", ids)).apply();
    }

    List<String> mainTiles() { return new ArrayList<>(st.mainTiles); }
    void setMainTiles(List<String> ids) {
        st.mainTiles = new ArrayList<>(ids);
        st.sp.edit().putString(KEY_MAIN_TILES, TextUtils.join(",", ids)).apply();
    }

    int updateCheckMinutes() { return st.updateCheckMinutes; }
    void setUpdateCheckMinutes(int m) {
        st.updateCheckMinutes = (m == 0 || m == 1440 || m == 10080 || m == 43200) ? m : 1440;
        st.sp.edit().putInt(KEY_UPDATE_CHECK_MIN, st.updateCheckMinutes).apply();
    }

    long updateLastCheckMs() { return st.updateLastCheck; }
    void setUpdateLastCheckMs(long ms) {
        st.updateLastCheck = ms;
        st.sp.edit().putLong(KEY_UPDATE_LAST_CHECK, ms).apply();
    }

    String updateLastPrompted() { return st.updateLastPrompted != null ? st.updateLastPrompted : ""; }
    void setUpdateLastPrompted(String version) {
        st.updateLastPrompted = version != null ? version : "";
        st.sp.edit().putString(KEY_UPDATE_LAST_PROMPTED, st.updateLastPrompted).apply();
    }

    String pendingUpdateUrl() { return st.pendingUpdateUrl; }
    void setPendingUpdateUrl(String url) {
        st.pendingUpdateUrl = url;
        if (url == null) st.sp.edit().remove(KEY_PENDING_UPDATE_URL).apply();
        else st.sp.edit().putString(KEY_PENDING_UPDATE_URL, url).apply();
    }

    boolean dailyNotification() { return st.dailyNotification; }
    void setDailyNotification(boolean v) {
        st.dailyNotification = v;
        st.sp.edit().putBoolean(KEY_DAILY_NOTIFICATION, v).apply();
    }

    int hazardWindowDays() { return st.hazardWindowDays; }
    void setHazardWindowDays(int days) {
        st.hazardWindowDays = HazardEvents.normalizeWindowDays(days);
        st.sp.edit().putInt(KEY_HAZARD_WINDOW_DAYS, st.hazardWindowDays).apply();
    }

    List<String> mapLayers() { return new ArrayList<>(st.mapLayers); }
    void setMapLayers(List<String> ids) {
        st.mapLayers = new ArrayList<>(ids);
        st.sp.edit().putString(KEY_MAP_LAYERS, TextUtils.join(",", ids)).apply();
    }

    // ---------------------------------------------------------------- updates & places

    int autoRefreshMinutes() { return st.autoRefreshMin; }
    void setAutoRefreshMinutes(int m) {
        st.autoRefreshMin = (m == 0 || m == 5 || m == 15 || m == 30 || m == 60) ? m : 60;
        st.sp.edit().putInt(KEY_REFRESH_MIN, st.autoRefreshMin).apply();
    }

    boolean refreshOnResume() { return st.refreshOnResume; }
    void setRefreshOnResume(boolean v) {
        st.refreshOnResume = v;
        st.sp.edit().putBoolean(KEY_REFRESH_RESUME, v).apply();
    }

    WeatherData.Place lastPlace() { return st.lastPlace; }
    void setLastPlace(WeatherData.Place p) {
        st.lastPlace = p;
        if (p == null) st.sp.edit().remove(KEY_LAST).apply();
        else st.sp.edit().putString(KEY_LAST, p.toJson().toString()).apply();
    }

    String gpsPinnedKey() { return st.gpsPinnedKey; }
    void setGpsPinnedKey(String key) {
        st.gpsPinnedKey = key;
        if (key == null) st.sp.edit().remove(KEY_GPS_PINNED_KEY).apply();
        else st.sp.edit().putString(KEY_GPS_PINNED_KEY, key).apply();
    }

    List<WeatherData.Place> savedPlaces() { return new ArrayList<>(st.savedPlaces); }
    void setSavedPlaces(List<WeatherData.Place> list) {
        st.savedPlaces = new ArrayList<>(list);
        JSONArray arr = new JSONArray();
        for (WeatherData.Place p : list) arr.put(p.toJson());
        st.sp.edit().putString(KEY_SAVED, arr.toString()).apply();
    }

    // ---------------------------------------------------------------- fast binary disk cache

    private File binFile(WeatherData.Place p) {
        return new File(st.filesDir, "cache_" + p.key() + ".bin");
    }

    private File legacyFile(WeatherData.Place p, String suffix) {
        return new File(st.filesDir, "cache_" + p.key() + "_" + suffix + ".json");
    }

    void saveCache(WeatherData.Place p, WeatherData data) {
        byte[] bytes = data.toBytes();
        File f = binFile(p);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(bytes);
        } catch (Exception ignored) {}
    }

    /** Reads binary cache (~0.7us/file) or falls back once to legacy JSON cache if present. */
    WeatherData readCache(WeatherData.Place p) {
        File bin = binFile(p);
        if (bin.exists()) {
            byte[] raw = readBytes(bin);
            WeatherData d = WeatherData.fromBytes(p, raw, bin.lastModified());
            if (d != null) return d;
        }
        File legW = legacyFile(p, "w");
        if (legW.exists()) {
            try {
                String w = new String(readBytes(legW), StandardCharsets.UTF_8);
                File legA = legacyFile(p, "a");
                String aq = legA.exists() ? new String(readBytes(legA), StandardCharsets.UTF_8) : null;
                if (!w.isEmpty()) {
                    WeatherData parsed = WeatherData.parse(p, w, aq, legW.lastModified());
                    saveCache(p, parsed);
                    legW.delete();
                    if (legA.exists()) legA.delete();
                    return parsed;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    /** Returns {cachedPlaceCount, totalBytes} in one directory pass (call off UI thread). */
    long[] cacheStats() {
        File[] files = st.filesDir.listFiles();
        if (files == null) return new long[]{0L, 0L};
        long count = 0, bytes = 0;
        for (File f : files) {
            String n = f.getName();
            if (n.startsWith("cache_")) {
                bytes += f.length();
                if (n.endsWith(".bin") || n.endsWith("_w.json")) count++;
            }
        }
        return new long[]{count, bytes};
    }

    void clearCache() {
        File[] files = st.filesDir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.getName().startsWith("cache_")) f.delete();
            }
        }
    }

    void resetSettings() {
        st.sp.edit()
                .remove(KEY_CELSIUS).remove(KEY_WIND).remove(KEY_PRESSURE)
                .remove(KEY_PRECIP).remove(KEY_DISTANCE).remove(KEY_CLOCK24)
                .remove(KEY_REFRESH_MIN).remove(KEY_REFRESH_RESUME)
                .remove(KEY_THEME).remove(KEY_THEME_MODE)
                .remove(KEY_WEATHER_TINT).remove(KEY_DAILY_VIEW)
                .remove(KEY_DETAIL_TILES).remove(KEY_MAIN_TILES)
                .remove(KEY_MAP_LAYERS).remove(KEY_EXTRA_LAYERS_ADDED)
                .remove(KEY_SHOW_PAST_EVENTS).remove(KEY_HAZARD_WINDOW_DAYS)
                .remove(KEY_DAILY_NOTIFICATION)
                .remove(KEY_UPDATE_CHECK_MIN).remove(KEY_UPDATE_LAST_CHECK)
                .remove(KEY_UPDATE_LAST_PROMPTED).remove(KEY_PENDING_UPDATE_URL)
                .putBoolean(KEY_FRONT_PAGE_V2, true)
                .apply();
        st.reload();
    }

    // ---------------------------------------------------------------- helpers

    private static List<String> parseCsv(String s, String[] drop) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        for (String id : s.split(",")) {
            if (id.isEmpty() || out.contains(id)) continue;
            if (drop != null) {
                boolean skip = false;
                for (String d : drop) if (d.equals(id)) { skip = true; break; }
                if (skip) continue;
            }
            out.add(id);
        }
        return out;
    }

    private static WeatherData.Place parsePlace(String s) {
        if (s == null) return null;
        try { return WeatherData.Place.fromJson(new JSONObject(s)); }
        catch (Exception e) { return null; }
    }

    private static List<WeatherData.Place> parsePlaces(String s) {
        if (s == null) return Collections.emptyList();
        try {
            JSONArray arr = new JSONArray(s);
            List<WeatherData.Place> list = new ArrayList<>(arr.length());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) list.add(WeatherData.Place.fromJson(o));
            }
            return list;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private static byte[] readBytes(File f) {
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, n;
            while (off < buf.length && (n = fis.read(buf, off, buf.length - off)) != -1) off += n;
            return off == buf.length ? buf : java.util.Arrays.copyOf(buf, off);
        } catch (Exception e) {
            return new byte[0];
        }
    }
}
