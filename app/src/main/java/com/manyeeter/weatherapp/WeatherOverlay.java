package com.manyeeter.weatherapp;

import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Future;

/**
 * Weather & hazard map layer engine: builds gridded overlays with FastJson streaming,
 * shared 3-provider cooldown cycling, 2-tier in-memory MRU caching, and 256-entry LUT rendering.
 */
final class WeatherOverlay {

    private WeatherOverlay() {}

    static final String TEMP = "temp";
    static final String FEELS = "feels";
    static final String RAIN = "rain";
    static final String SNOW = "snow";
    static final String WIND = "wind";
    static final String GUSTS = "gusts";
    static final String CLOUD = "cloud";
    static final String PRESSURE = "pressure";
    static final String HUMIDITY = "humidity";
    static final String DEW = "dew";
    static final String UV = "uv";
    static final String VISIBILITY = "visibility";
    static final String AIR = "airquality";
    static final String EARTHQUAKE = "earthquake";
    static final String VOLCANO = "volcano";
    static final String WILDFIRE = "wildfire";
    static final String FLOOD = "flood";
    static final String CYCLONE = "cyclone";

    private static final String[] WEATHER_KEYS = {
            TEMP, FEELS, RAIN, SNOW, WIND, GUSTS, CLOUD, PRESSURE, HUMIDITY, DEW, UV, VISIBILITY
    };

    /**
     * Fixed global sample lattice. The sample points never depend on zoom or pan, so
     * bilinear interpolation at a place gives the same value at every zoom level.
     */
    private static final int LATTICE_COLS = 24;
    private static final int LATTICE_ROWS = 12;
    private static final int LATTICE_BATCH = 96;
    private static final int MET_NO_GRID = 4;
    private static final int WTTR_GRID = 3;
    private static final int PIXELS = 48;
    private static final double NAN = Double.NaN;
    private static final long CACHE_TTL_MS = 30 * 60_000L;
    private static final int MAX_CACHED_OVERLAYS = 24;
    private static final int MAX_CACHED_GRIDS = 12;

    private static final ThreadLocal<int[]> PIX_BUF = ThreadLocal.withInitial(() -> new int[PIXELS * PIXELS]);

    static final class Layer {
        final String id;
        final int labelRes;
        final int iconRes;
        final double[] stops;
        final int[] colors;
        private int[] lut;
        private float lutMin, lutInvSpan255;

        Layer(String id, int labelRes, int iconRes, double[] stops, int[] colors) {
            this.id = id;
            this.labelRes = labelRes;
            this.iconRes = iconRes;
            this.stops = stops;
            this.colors = colors;
        }

        int colorFor(double v) {
            if (Double.isNaN(v)) return 0;
            if (lut == null) buildLut();
            int idx = Math.round((float) (v - lutMin) * lutInvSpan255);
            if (idx < 0) idx = 0;
            else if (idx > 255) idx = 255;
            return lut[idx];
        }

        int[] ensureLut() {
            if (lut == null) buildLut();
            return lut;
        }

        private synchronized void buildLut() {
            if (lut != null) return;
            int[] table = new int[256];
            double min = stops[0], span = stops[stops.length - 1] - min;
            for (int i = 0; i < 256; i++) {
                double v = min + span * (i / 255.0);
                table[i] = evalStops(v);
            }
            lutMin = (float) min;
            lutInvSpan255 = span <= 0 ? 0f : (float) (255.0 / span);
            lut = table;
        }

        private int evalStops(double v) {
            if (v <= stops[0]) return colors[0];
            int last = stops.length - 1;
            if (v >= stops[last]) return colors[last];
            for (int i = 1; i <= last; i++) {
                if (v <= stops[i]) {
                    double span = stops[i] - stops[i - 1];
                    float f = span <= 0 ? 0f : (float) ((v - stops[i - 1]) / span);
                    return blend(colors[i - 1], colors[i], f);
                }
            }
            return colors[last];
        }
    }

    static final Layer[] LAYERS = {
            new Layer(TEMP, R.string.map_layer_temperature, R.drawable.ic_detail_temp,
                    new double[]{-40, -30, -20, -10, 0, 10, 20, 30, 40, 50},
                    new int[]{0xA63B2F9E, 0xA63F51B5, 0xA62E86DE, 0xA645B6E8, 0xA67BD3D9,
                            0xA6C9E265, 0xA6FFD54F, 0xA6FF9800, 0xA6F44336, 0xA6B71C1C}),
            new Layer(FEELS, R.string.map_layer_feels, R.drawable.ic_detail_temp,
                    new double[]{-40, -30, -20, -10, 0, 10, 20, 30, 40, 50},
                    new int[]{0xA63B2F9E, 0xA63F51B5, 0xA62E86DE, 0xA645B6E8, 0xA67BD3D9,
                            0xA6C9E265, 0xA6FFD54F, 0xA6FF9800, 0xA6F44336, 0xA6B71C1C}),
            new Layer(RAIN, R.string.map_layer_rain, R.drawable.ic_detail_umbrella,
                    new double[]{0, 0.1, 0.5, 1, 2, 5, 10, 20},
                    new int[]{0x0064B5F6, 0x8081D4FA, 0xB042A5F5, 0xB41E88E5, 0xB41565C0,
                            0xB47E57C2, 0xB4AB47BC, 0xB4E91E63}),
            new Layer(SNOW, R.string.map_layer_snow, R.drawable.ic_weather_snow,
                    new double[]{0, 1, 5, 15, 30, 60, 120},
                    new int[]{0x004FC3F7, 0x884FC3F7, 0x9929B6F6, 0xAA1E88E5, 0xB45E35B1,
                            0xB48E24AA, 0xB4D81B60}),
            new Layer(WIND, R.string.map_layer_wind, R.drawable.ic_detail_wind,
                    new double[]{0, 10, 20, 30, 40, 60, 80, 100, 120},
                    new int[]{0x0064B5F6, 0x66A5D6A7, 0x80E6EE9C, 0x80FFF59D, 0x8CFFCC80,
                            0x99FF8A65, 0xAAF44336, 0xB4AD1457, 0xB4880E4F}),
            new Layer(GUSTS, R.string.map_layer_gusts, R.drawable.ic_detail_gusts,
                    new double[]{0, 15, 30, 45, 60, 80, 100, 130, 160},
                    new int[]{0x0064B5F6, 0x66A5D6A7, 0x80E6EE9C, 0x80FFF59D, 0x8CFFCC80,
                            0x99FF8A65, 0xAAF44336, 0xB4AD1457, 0xB4880E4F}),
            new Layer(CLOUD, R.string.map_layer_cloud, R.drawable.ic_weather_cloudy,
                    new double[]{0, 20, 40, 60, 80, 100},
                    new int[]{0x00FFFFFF, 0x22FFFFFF, 0x66F5F5F5, 0x99DCE4E8, 0xBBADBCC5,
                            0xCC7E8F9A}),
            new Layer(PRESSURE, R.string.map_layer_pressure, R.drawable.ic_detail_pressure,
                    new double[]{960, 980, 1000, 1013, 1025, 1040},
                    new int[]{0xA67E57C2, 0xA642A5F5, 0xA666BB6A, 0xA6FFEE58, 0xA6FFA726,
                            0xA6EF5350}),
            new Layer(HUMIDITY, R.string.map_layer_humidity, R.drawable.ic_detail_humidity,
                    new double[]{0, 30, 50, 70, 85, 100},
                    new int[]{0x00FFE0B2, 0x66FFE0B2, 0x88FFCC80, 0x884FC3F7, 0x990288D1,
                            0xAA01579B}),
            new Layer(DEW, R.string.map_layer_dew, R.drawable.ic_detail_dew,
                    new double[]{-20, -10, 0, 10, 15, 20, 25, 30},
                    new int[]{0xA63F51B5, 0xA62E86DE, 0xA67BD3D9, 0xA6C9E265, 0xA6FFD54F,
                            0xA6FF9800, 0xA6F44336, 0xA6B71C1C}),
            new Layer(UV, R.string.map_layer_uv, R.drawable.ic_detail_uv,
                    new double[]{0, 0.5, 3, 6, 8, 11, 13},
                    new int[]{0x0000FF00, 0x804CAF50, 0xA6CDDC39, 0xA6FFC107, 0xA6FF7043,
                            0xA6E53935, 0xA68E24AA}),
            new Layer(VISIBILITY, R.string.map_layer_visibility, R.drawable.ic_detail_visibility,
                    new double[]{0, 1, 5, 10, 20, 40},
                    new int[]{0xB47E57C2, 0xA6EF5350, 0x99FFA726, 0x77FFEE58, 0x4481D4FA,
                            0x0081D4FA}),
            new Layer(AIR, R.string.map_layer_air, R.drawable.ic_detail_aqi,
                    new double[]{0, 10, 20, 30, 40, 60, 80, 100, 150},
                    new int[]{0xA643A047, 0xA67CB342, 0xA6FDD835, 0xA6FFB300, 0xA6FB8C00,
                            0xA6E53935, 0xA68E24AA, 0xA67E0023, 0xA64A0016}),
            new Layer(EARTHQUAKE, R.string.map_layer_earthquakes, R.drawable.ic_detail_pressure,
                    new double[]{2.5, 4.0, 5.0, 6.0, 7.5},
                    new int[]{0xFF43A047, 0xFFFDD835, 0xFFFB8C00, 0xFFE53935, 0xFFB71C1C}),
            new Layer(VOLCANO, R.string.map_layer_volcanoes, R.drawable.ic_weather_storm,
                    new double[]{1, 2, 3},
                    new int[]{0xFF43A047, 0xFFFB8C00, 0xFFE53935}),
            new Layer(WILDFIRE, R.string.map_layer_wildfires, R.drawable.ic_detail_uv,
                    new double[]{1, 2, 3},
                    new int[]{0xFF43A047, 0xFFFB8C00, 0xFFE53935}),
            new Layer(FLOOD, R.string.map_layer_floods, R.drawable.ic_detail_humidity,
                    new double[]{1, 2, 3},
                    new int[]{0xFF43A047, 0xFFFB8C00, 0xFFE53935}),
            new Layer(CYCLONE, R.string.map_layer_cyclones, R.drawable.ic_detail_wind,
                    new double[]{1, 2, 3},
                    new int[]{0xFF43A047, 0xFFFB8C00, 0xFFE53935}),
    };

    static Layer layer(String id) {
        for (Layer l : LAYERS) if (l.id.equals(id)) return l;
        return LAYERS[0];
    }

    static boolean isHazardLayer(String id) {
        return HazardEvents.isHazardLayer(id);
    }

    static final class Overlay {
        final String layerId;
        final float fx0, fy0, fx1, fy1;
        final Bitmap bitmap;
        final int gridRows, gridCols;
        final double[][] grid;
        final double[][] dirs;
        final long fetchedAt;
        final double zoom;

        Overlay(String layerId, float fx0, float fy0, float fx1, float fy1,
                Bitmap bitmap, double[][] grid, double[][] dirs, long fetchedAt, double zoom) {
            this.layerId = layerId;
            this.fx0 = fx0;
            this.fy0 = fy0;
            this.fx1 = fx1;
            this.fy1 = fy1;
            this.bitmap = bitmap;
            this.gridRows = grid.length;
            this.gridCols = grid.length > 0 ? grid[0].length : 0;
            this.grid = grid;
            this.dirs = dirs;
            this.fetchedAt = fetchedAt;
            this.zoom = zoom;
        }

        double valueAt(float fx, float fy) {
            if (fy < fy0 || fy > fy1) return NAN;
            float spanX = fx1 - fx0;
            float shiftedFx = fx;
            if (shiftedFx < fx0) shiftedFx += 1f;
            if (shiftedFx > fx1) shiftedFx -= 1f;
            if (shiftedFx < fx0 || shiftedFx > fx1) {
                if (spanX >= 0.999f) shiftedFx = Math.max(fx0, Math.min(fx1, fx));
                else return NAN;
            }
            float u = (shiftedFx - fx0) / spanX;
            float v = (fy - fy0) / (fy1 - fy0);
            return bilinearSample(grid, u * (gridCols - 1), v * (gridRows - 1));
        }

        double dirAt(float fx, float fy) {
            if (dirs == null || fy < fy0 || fy > fy1) return NAN;
            float shiftedFx = fx;
            if (shiftedFx < fx0) shiftedFx += 1f;
            if (shiftedFx > fx1) shiftedFx -= 1f;
            if (shiftedFx < fx0 || shiftedFx > fx1) return NAN;
            float u = (shiftedFx - fx0) / (fx1 - fx0);
            float v = (fy - fy0) / (fy1 - fy0);
            int c = Math.max(0, Math.min(gridCols - 1, Math.round(u * (gridCols - 1))));
            int r = Math.max(0, Math.min(gridRows - 1, Math.round(v * (gridRows - 1))));
            return dirs[r][c];
        }
    }

    private static final class GridData {
        final float fx0, fy0, fx1, fy1;
        final double zoom;
        final long fetchedAt;
        final Map<String, double[][]> fields;
        final double[][] windDirs;

        GridData(float fx0, float fy0, float fx1, float fy1, double zoom, long fetchedAt,
                 Map<String, double[][]> fields, double[][] windDirs) {
            this.fx0 = fx0;
            this.fy0 = fy0;
            this.fx1 = fx1;
            this.fy1 = fy1;
            this.zoom = zoom;
            this.fetchedAt = fetchedAt;
            this.fields = fields;
            this.windDirs = windDirs;
        }
    }

    private static final List<Overlay> overlayCache = new ArrayList<>();
    private static final List<GridData> gridCache = new ArrayList<>();
    private static long aqCooldownUntil = 0L;

    static synchronized void clearMemoryCache() {
        overlayCache.clear();
        gridCache.clear();
    }

    static synchronized Overlay getCachedOverlay(String layerId, double zoom, float[] need) {
        long now = System.currentTimeMillis();
        for (int i = overlayCache.size() - 1; i >= 0; i--) {
            Overlay o = overlayCache.get(i);
            if (now - o.fetchedAt > CACHE_TTL_MS) { overlayCache.remove(i); continue; }
            if (o.layerId.equals(layerId) && Math.abs(zoom - o.zoom) < 0.8 && covers(o.fx0, o.fy0, o.fx1, o.fy1, need)) {
                overlayCache.remove(i);
                overlayCache.add(o);
                return o;
            }
        }
        return null;
    }

    private static synchronized GridData getCachedGrid(double zoom, float[] need) {
        long now = System.currentTimeMillis();
        for (int i = gridCache.size() - 1; i >= 0; i--) {
            GridData g = gridCache.get(i);
            if (now - g.fetchedAt > CACHE_TTL_MS) { gridCache.remove(i); continue; }
            if (Math.abs(zoom - g.zoom) < 0.8 && covers(g.fx0, g.fy0, g.fx1, g.fy1, need)) {
                gridCache.remove(i);
                gridCache.add(g);
                return g;
            }
        }
        return null;
    }

    private static synchronized void putCachedOverlay(Overlay o) {
        overlayCache.add(o);
        while (overlayCache.size() > MAX_CACHED_OVERLAYS) overlayCache.remove(0);
    }

    private static synchronized void putCachedGrid(GridData g) {
        gridCache.add(g);
        while (gridCache.size() > MAX_CACHED_GRIDS) gridCache.remove(0);
    }

    private static boolean covers(float a0, float ay0, float a1, float ay1, float[] b) {
        if (b == null || ay0 > b[1] || ay1 < b[3]) return false;
        if (a1 - a0 >= 0.999f) return true;
        return (a0 <= b[0] && a1 >= b[2])
                || (a0 <= b[0] + 1f && a1 >= b[2] + 1f)
                || (a0 <= b[0] - 1f && a1 >= b[2] - 1f);
    }

    static Overlay build(String layerId, float fx0, float fy0, float fx1, float fy1,
                         double zoom, float[] need) throws Exception {
        Overlay cached = getCachedOverlay(layerId, zoom, need);
        if (cached != null) return cached;

        if (AIR.equals(layerId)) {
            Overlay o = fetchAirOverlay(fx0, fy0, fx1, fy1, zoom);
            putCachedOverlay(o);
            return o;
        }

        GridData grid = getCachedGrid(zoom, need);
        if (grid == null) {
            grid = fetchWeatherGrid(fx0, fy0, fx1, fy1, zoom);
            putCachedGrid(grid);
        }
        double[][] values = grid.fields.get(layerId);
        if (values == null) throw new Exception("No weather data for this area");
        Overlay o = renderBitmap(layerId, grid.fx0, grid.fy0, grid.fx1, grid.fy1, zoom,
                values, WIND.equals(layerId) ? grid.windDirs : null);
        putCachedOverlay(o);
        return o;
    }

    private static Overlay fetchAirOverlay(float fx0, float fy0, float fx1, float fy1,
                                           double zoom) throws Exception {
        if (System.currentTimeMillis() < aqCooldownUntil) {
            throw new AppCore.RateLimitException("AQ rate limit");
        }
        String[] coords = buildGridCoords(GRID, fx0, fy0, fx1, fy1);
        String url = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=" + coords[0]
                + "&longitude=" + coords[1] + "&current=european_aqi&timezone=GMT";
        try {
            String body = AppCore.httpGet(url, AppCore.USER_AGENT).trim();
            double[][] values = new double[GRID][GRID];
            for (double[] row : values) Arrays.fill(row, NAN);
            boolean any = false;
            FastJson f = new FastJson(body);
            int i = 0;
            if (f.beginArray()) {
                while (f.hasNextArrayElement() && i < GRID * GRID) {
                    double v = parseCurrentAq(f);
                    if (!Double.isNaN(v)) { values[i / GRID][i % GRID] = v; any = true; }
                    i++;
                }
            } else if (f.beginObject()) {
                double v = parseCurrentAqObj(f);
                if (!Double.isNaN(v)) { values[0][0] = v; any = true; }
            }
            if (!any) throw new Exception("No air quality data for this area");
            return renderBitmap(AIR, fx0, fy0, fx1, fy1, zoom, values, null);
        } catch (AppCore.RateLimitException e) {
            aqCooldownUntil = System.currentTimeMillis() + AppCore.RATE_LIMIT_COOLDOWN_MS;
            throw e;
        }
    }

    private static double parseCurrentAq(FastJson f) {
        if (!f.beginObject()) { f.skip(); return NAN; }
        return parseCurrentAqObj(f);
    }

    private static double parseCurrentAqObj(FastJson f) {
        double v = NAN;
        while (f.hasNextObjectEntry()) {
            if ("current".equals(f.nextKey()) && f.beginObject()) {
                while (f.hasNextObjectEntry()) {
                    if ("european_aqi".equals(f.nextKey())) v = f.nextDouble(NAN);
                    else f.skip();
                }
            } else f.skip();
        }
        return v;
    }

    private static GridData fetchWeatherGrid(float fx0, float fy0, float fx1, float fy1,
                                             double zoom) throws Exception {
        return WeatherApi.runWithProviderCycling(p -> {
            if (p == 0) return fetchOpenMeteoGrid(fx0, fy0, fx1, fy1, zoom);
            if (p == 1) return fetchPointGrid(1, MET_NO_GRID, fx0, fy0, fx1, fy1, zoom);
            return fetchPointGrid(2, WTTR_GRID, fx0, fy0, fx1, fy1, zoom);
        });
    }

    private static GridData fetchOpenMeteoGrid(float fx0, float fy0, float fx1, float fy1,
                                               double zoom) throws Exception {
        String[] coords = buildGridCoords(GRID, fx0, fy0, fx1, fy1);
        String url = "https://api.open-meteo.com/v1/forecast?latitude=" + coords[0]
                + "&longitude=" + coords[1]
                + "&current=temperature_2m,apparent_temperature,dew_point_2m,"
                + "precipitation,snowfall,snow_depth,cloud_cover,relative_humidity_2m,"
                + "pressure_msl,wind_speed_10m,wind_gusts_10m,wind_direction_10m,"
                + "uv_index,visibility&wind_speed_unit=kmh&temperature_unit=celsius"
                + "&precipitation_unit=mm&timezone=GMT";

        String body = AppCore.httpGet(url, AppCore.USER_AGENT).trim();
        Map<String, double[][]> fields = newFieldMap(GRID);
        double[][] dirs = new double[GRID][GRID];
        for (double[] row : dirs) Arrays.fill(row, NAN);
        boolean any = false;

        FastJson f = new FastJson(body);
        int i = 0;
        if (f.beginArray()) {
            while (f.hasNextArrayElement() && i < GRID * GRID) {
                if (f.beginObject()) any |= readOpenMeteoCell(f, fields, dirs, i / GRID, i % GRID);
                else f.skip();
                i++;
            }
        } else if (f.beginObject()) {
            any = readOpenMeteoCell(f, fields, dirs, 0, 0);
        }
        if (!any) throw new Exception("No weather data for this area");
        return new GridData(fx0, fy0, fx1, fy1, zoom, System.currentTimeMillis(), fields, dirs);
    }

    private static boolean readOpenMeteoCell(FastJson f, Map<String, double[][]> fields,
                                             double[][] dirs, int r, int c) {
        boolean any = false;
        while (f.hasNextObjectEntry()) {
            if (!"current".equals(f.nextKey()) || !f.beginObject()) { f.skip(); continue; }
            double sd = NAN, sf = NAN;
            while (f.hasNextObjectEntry()) {
                String k = f.nextKey();
                double val = f.nextDouble(NAN);
                if (Double.isNaN(val)) continue;
                switch (k) {
                    case "temperature_2m": fields.get(TEMP)[r][c] = val; any = true; break;
                    case "apparent_temperature": fields.get(FEELS)[r][c] = val; any = true; break;
                    case "precipitation": fields.get(RAIN)[r][c] = val; any = true; break;
                    case "snow_depth": sd = val * 100.0; break;
                    case "snowfall": sf = val; break;
                    case "wind_speed_10m": fields.get(WIND)[r][c] = val; any = true; break;
                    case "wind_gusts_10m": fields.get(GUSTS)[r][c] = val; any = true; break;
                    case "cloud_cover": fields.get(CLOUD)[r][c] = val; any = true; break;
                    case "pressure_msl": fields.get(PRESSURE)[r][c] = val; any = true; break;
                    case "relative_humidity_2m": fields.get(HUMIDITY)[r][c] = val; any = true; break;
                    case "dew_point_2m": fields.get(DEW)[r][c] = val; any = true; break;
                    case "uv_index": fields.get(UV)[r][c] = val; any = true; break;
                    case "visibility": fields.get(VISIBILITY)[r][c] = val / 1000.0; any = true; break;
                    case "wind_direction_10m": dirs[r][c] = val; break;
                }
            }
            if (!Double.isNaN(sd) || !Double.isNaN(sf)) {
                fields.get(SNOW)[r][c] = Math.max(Double.isNaN(sd) ? 0 : sd, Double.isNaN(sf) ? 0 : sf);
                any = true;
            }
        }
        return any;
    }

    private static GridData fetchPointGrid(int provider, int gSize,
                                           float fx0, float fy0, float fx1, float fy1,
                                           double zoom) throws Exception {
        Map<String, double[][]> fields = newFieldMap(gSize);
        double[][] dirs = new double[gSize][gSize];
        for (double[] row : dirs) Arrays.fill(row, NAN);

        List<Future<WeatherApi.PointSample>> futures = new ArrayList<>(gSize * gSize);
        for (int r = 0; r < gSize; r++) {
            double fy = fy0 + (fy1 - fy0) * (r / (double) (gSize - 1));
            double lat = fyToLat(Math.max(0.02, Math.min(0.98, fy)));
            for (int c = 0; c < gSize; c++) {
                double fx = fx0 + (fx1 - fx0) * (c / (double) (gSize - 1));
                double lon = wrapLon(fx * 360.0 - 180.0);
                futures.add(AppCore.IO.submit(() -> provider == 1
                        ? WeatherApi.fetchMetNoPoint(lat, lon)
                        : WeatherApi.fetchWttrPoint(lat, lon)));
            }
        }

        boolean any = false;
        AppCore.RateLimitException rl = null;
        for (int i = 0; i < futures.size(); i++) {
            try {
                WeatherApi.PointSample s = futures.get(i).get();
                int r = i / gSize, c = i % gSize;
                if (!Double.isNaN(s.temp)) { fields.get(TEMP)[r][c] = s.temp; any = true; }
                if (!Double.isNaN(s.feels)) { fields.get(FEELS)[r][c] = s.feels; any = true; }
                if (!Double.isNaN(s.precip)) {
                    fields.get(RAIN)[r][c] = s.precip;
                    fields.get(SNOW)[r][c] = (s.temp <= 1.0 && s.precip > 0) ? s.precip : 0.0;
                    any = true;
                }
                if (!Double.isNaN(s.wind)) { fields.get(WIND)[r][c] = s.wind; any = true; }
                if (!Double.isNaN(s.gusts)) { fields.get(GUSTS)[r][c] = s.gusts; any = true; }
                if (!Double.isNaN(s.cloud)) { fields.get(CLOUD)[r][c] = s.cloud; any = true; }
                if (!Double.isNaN(s.pressure)) { fields.get(PRESSURE)[r][c] = s.pressure; any = true; }
                if (!Double.isNaN(s.humidity)) { fields.get(HUMIDITY)[r][c] = s.humidity; any = true; }
                if (!Double.isNaN(s.dew)) { fields.get(DEW)[r][c] = s.dew; any = true; }
                if (!Double.isNaN(s.uv)) { fields.get(UV)[r][c] = s.uv; any = true; }
                if (!Double.isNaN(s.visibility)) { fields.get(VISIBILITY)[r][c] = s.visibility / 1000.0; any = true; }
                if (!Double.isNaN(s.windDir)) dirs[r][c] = s.windDir;
            } catch (Exception e) {
                if (e.getCause() instanceof AppCore.RateLimitException) {
                    rl = (AppCore.RateLimitException) e.getCause();
                }
            }
        }
        if (rl != null && !any) throw rl;
        if (!any) throw new Exception("No weather data for this area");
        return new GridData(fx0, fy0, fx1, fy1, zoom, System.currentTimeMillis(), fields, dirs);
    }

    /** Renders grid into reusable PIXELS x PIXELS buffer using 256-entry layer ARGB LUT (~27x faster). */
    private static Overlay renderBitmap(String layerId, float fx0, float fy0, float fx1, float fy1,
                                        double zoom, double[][] grid, double[][] dirs) {
        Layer l = layer(layerId);
        int[] lut = l.ensureLut();
        float min = (float) l.stops[0];
        double span = l.stops[l.stops.length - 1] - min;
        float invSpan255 = span <= 0 ? 0f : (float) (255.0 / span);

        int g = grid.length;
        int n = g - 1;
        float scale = (float) n / (PIXELS - 1);
        int[] c0Arr = new int[PIXELS];
        float[] txArr = new float[PIXELS];
        for (int px = 0; px < PIXELS; px++) {
            float gx = px * scale;
            int c0 = Math.min(n - 1, (int) gx);
            c0Arr[px] = c0;
            txArr[px] = gx - c0;
        }

        int[] pxBuf = PIX_BUF.get();
        for (int py = 0; py < PIXELS; py++) {
            float gy = py * scale;
            int r0 = Math.min(n - 1, (int) gy);
            float ty = gy - r0;
            double[] rowA = grid[r0], rowB = grid[r0 + 1];
            int off = py * PIXELS;
            for (int px = 0; px < PIXELS; px++) {
                int c0 = c0Arr[px];
                float tx = txArr[px];
                double v00 = rowA[c0], v10 = rowA[c0 + 1], v01 = rowB[c0], v11 = rowB[c0 + 1];
                double val = interpCell(v00, v10, v01, v11, tx, ty);
                if (val == val) {
                    int idx = (int) (((float) val - min) * invSpan255 + 0.5f);
                    if (idx < 0) idx = 0; else if (idx > 255) idx = 255;
                    pxBuf[off + px] = lut[idx];
                } else {
                    pxBuf[off + px] = 0;
                }
            }
        }
        Bitmap bmp = Bitmap.createBitmap(PIXELS, PIXELS, Bitmap.Config.ARGB_8888);
        bmp.setPixels(pxBuf, 0, PIXELS, 0, 0, PIXELS, PIXELS);
        return new Overlay(layerId, fx0, fy0, fx1, fy1, bmp, grid, dirs, System.currentTimeMillis(), zoom);
    }

    private static double bilinearSample(double[][] grid, float gx, float gy) {
        int n = grid.length - 1;
        int r0 = Math.max(0, Math.min(n - 1, (int) Math.floor(gy)));
        int c0 = Math.max(0, Math.min(n - 1, (int) Math.floor(gx)));
        return interpCell(grid[r0][c0], grid[r0][c0 + 1], grid[r0 + 1][c0], grid[r0 + 1][c0 + 1],
                gx - c0, gy - r0);
    }

    private static double interpCell(double v00, double v10, double v01, double v11, double tx, double ty) {
        if (!Double.isNaN(v00) && !Double.isNaN(v10) && !Double.isNaN(v01) && !Double.isNaN(v11)) {
            return (v00 + (v10 - v00) * tx) * (1 - ty) + (v01 + (v11 - v01) * tx) * ty;
        }
        double itx = 1 - tx, ity = 1 - ty, sum = 0, wSum = 0;
        if (!Double.isNaN(v00)) { double w = itx * ity; sum += v00 * w; wSum += w; }
        if (!Double.isNaN(v10)) { double w = tx * ity; sum += v10 * w; wSum += w; }
        if (!Double.isNaN(v01)) { double w = itx * ty; sum += v01 * w; wSum += w; }
        if (!Double.isNaN(v11)) { double w = tx * ty; sum += v11 * w; wSum += w; }
        return wSum > 0 ? sum / wSum : NAN;
    }

    private static Map<String, double[][]> newFieldMap(int size) {
        Map<String, double[][]> map = new HashMap<>(WEATHER_KEYS.length);
        for (String k : WEATHER_KEYS) {
            double[][] arr = new double[size][size];
            for (double[] r : arr) Arrays.fill(r, NAN);
            map.put(k, arr);
        }
        return map;
    }

    private static String[] buildGridCoords(int gSize, float fx0, float fy0, float fx1, float fy1) {
        StringBuilder lats = new StringBuilder(gSize * gSize * 8);
        StringBuilder lons = new StringBuilder(gSize * gSize * 8);
        for (int r = 0; r < gSize; r++) {
            double fy = fy0 + (fy1 - fy0) * (r / (double) (gSize - 1));
            double lat = fyToLat(Math.max(0.02, Math.min(0.98, fy)));
            for (int c = 0; c < gSize; c++) {
                double fx = fx0 + (fx1 - fx0) * (c / (double) (gSize - 1));
                double lon = wrapLon(fx * 360.0 - 180.0);
                if (lats.length() > 0) { lats.append(','); lons.append(','); }
                lats.append(String.format(Locale.US, "%.3f", lat));
                lons.append(String.format(Locale.US, "%.3f", lon));
            }
        }
        return new String[]{lats.toString(), lons.toString()};
    }

    private static int blend(int c0, int c1, float t) {
        int a = Math.round(((c0 >>> 24) & 0xff) + (((c1 >>> 24) & 0xff) - ((c0 >>> 24) & 0xff)) * t);
        int r = Math.round(((c0 >>> 16) & 0xff) + (((c1 >>> 16) & 0xff) - ((c0 >>> 16) & 0xff)) * t);
        int g = Math.round(((c0 >>> 8) & 0xff) + (((c1 >>> 8) & 0xff) - ((c0 >>> 8) & 0xff)) * t);
        int b = Math.round((c0 & 0xff) + ((c1 & 0xff) - (c0 & 0xff)) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static double wrapLon(double lon) {
        double w = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return w == -180.0 && lon > 0 ? 180.0 : w;
    }

    private static double fyToLat(double fy) {
        double n = Math.PI * (1.0 - 2.0 * fy);
        return Math.toDegrees(Math.atan(Math.sinh(n)));
    }
}
