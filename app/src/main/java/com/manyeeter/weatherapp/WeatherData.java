package com.manyeeter.weatherapp;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Weather domain model, FastJson Open-Meteo streaming parser, and ~800B binary disk codec. */
public final class WeatherData {
    private static final int BIN_MAGIC = 0x57444132;

    public static final class Place {
        public final String name;
        public final double lat, lon;
        public Place(String name, double lat, double lon) { this.name = name; this.lat = lat; this.lon = lon; }
        public String key() { return String.format(Locale.US, "%.4f_%.4f", lat, lon); }
        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try { o.put("name", name).put("lat", lat).put("lon", lon); } catch (JSONException ignored) {}
            return o;
        }
        public static Place fromJson(JSONObject o) throws JSONException {
            return new Place(o.getString("name"), o.getDouble("lat"), o.getDouble("lon"));
        }
    }

    public static final class Current {
        public double temp, feelsLike, precipitation, pressure, windSpeed, windGusts, visibility, uvIndex;
        public double dewPoint = Double.NaN, high, low, aqi = -1, moonPhase = -1;
        public int humidity, weatherCode, cloudCover, windDirection, isDay = 1, precipProbToday;
        public String sunrise = "", sunset = "", moonrise = "", moonset = "", time = "";
    }

    public static final class Hour {
        public String time = "";
        public double temp;
        public int code, precipProb, isDay;
    }

    public static final class Day {
        public String date = "", sunrise = "", sunset = "", moonrise = "", moonset = "";
        public int code, precipProb;
        public double max, min, uvMax, precipSum, moonPhase = -1;
    }

    public final Place place;
    public final Current current;
    public final List<Hour> hours;
    public final List<Day> days;
    public final long updatedAt;

    public WeatherData(Place place, Current current, List<Hour> hours, List<Day> days, long updatedAt) {
        this.place = place; this.current = current; this.hours = hours; this.days = days; this.updatedAt = updatedAt;
    }

    public byte[] toBytes() {
        ByteBuffer b = ByteBuffer.allocate(2048).putInt(BIN_MAGIC);
        Current c = current;
        b.putDouble(c.temp).putDouble(c.feelsLike).putDouble(c.precipitation).putDouble(c.pressure)
                .putDouble(c.windSpeed).putDouble(c.windGusts).putDouble(c.visibility).putDouble(c.uvIndex)
                .putDouble(c.dewPoint).putDouble(c.high).putDouble(c.low).putDouble(c.aqi).putDouble(c.moonPhase)
                .putInt(c.humidity).putInt(c.weatherCode).putInt(c.cloudCover)
                .putInt(c.windDirection).putInt(c.isDay).putInt(c.precipProbToday);
        putStr(b, c.sunrise); putStr(b, c.sunset); putStr(b, c.moonrise); putStr(b, c.moonset); putStr(b, c.time);
        int hc = Math.min(hours.size(), 48);
        b.putInt(hc);
        for (int i = 0; i < hc; i++) {
            Hour h = hours.get(i);
            putStr(b, h.time); b.putDouble(h.temp).putInt(h.code).putInt(h.precipProb).putInt(h.isDay);
        }
        int dc = Math.min(days.size(), 14);
        b.putInt(dc);
        for (int i = 0; i < dc; i++) {
            Day d = days.get(i);
            putStr(b, d.date);
            b.putInt(d.code).putInt(d.precipProb).putDouble(d.max).putDouble(d.min)
                    .putDouble(d.uvMax).putDouble(d.precipSum).putDouble(d.moonPhase);
            putStr(b, d.sunrise); putStr(b, d.sunset); putStr(b, d.moonrise); putStr(b, d.moonset);
        }
        byte[] out = new byte[b.position()];
        b.flip(); b.get(out);
        return out;
    }

    public static WeatherData fromBytes(Place place, byte[] raw, long updatedAt) {
        if (raw == null || raw.length < 32) return null;
        try {
            ByteBuffer b = ByteBuffer.wrap(raw);
            if (b.getInt() != BIN_MAGIC) return null;
            Current c = new Current();
            c.temp = b.getDouble(); c.feelsLike = b.getDouble(); c.precipitation = b.getDouble();
            c.pressure = b.getDouble(); c.windSpeed = b.getDouble(); c.windGusts = b.getDouble();
            c.visibility = b.getDouble(); c.uvIndex = b.getDouble(); c.dewPoint = b.getDouble();
            c.high = b.getDouble(); c.low = b.getDouble(); c.aqi = b.getDouble(); c.moonPhase = b.getDouble();
            c.humidity = b.getInt(); c.weatherCode = b.getInt(); c.cloudCover = b.getInt();
            c.windDirection = b.getInt(); c.isDay = b.getInt(); c.precipProbToday = b.getInt();
            c.sunrise = getStr(b); c.sunset = getStr(b); c.moonrise = getStr(b); c.moonset = getStr(b); c.time = getStr(b);
            int hc = Math.max(0, Math.min(48, b.getInt()));
            List<Hour> hours = new ArrayList<>(hc);
            for (int i = 0; i < hc; i++) {
                Hour h = new Hour();
                h.time = getStr(b); h.temp = b.getDouble(); h.code = b.getInt(); h.precipProb = b.getInt(); h.isDay = b.getInt();
                hours.add(h);
            }
            int dc = Math.max(0, Math.min(14, b.getInt()));
            List<Day> days = new ArrayList<>(dc);
            for (int i = 0; i < dc; i++) {
                Day d = new Day();
                d.date = getStr(b); d.code = b.getInt(); d.precipProb = b.getInt();
                d.max = b.getDouble(); d.min = b.getDouble(); d.uvMax = b.getDouble();
                d.precipSum = b.getDouble(); d.moonPhase = b.getDouble();
                d.sunrise = getStr(b); d.sunset = getStr(b); d.moonrise = getStr(b); d.moonset = getStr(b);
                days.add(d);
            }
            return new WeatherData(place, c, hours, days, updatedAt);
        } catch (Exception e) { return null; }
    }

    private static void putStr(ByteBuffer b, String s) {
        if (s == null || s.isEmpty()) { b.putShort((short) 0); return; }
        byte[] u = s.getBytes(StandardCharsets.UTF_8);
        int n = Math.min(u.length, 512);
        b.putShort((short) n).put(u, 0, n);
    }

    private static String getStr(ByteBuffer b) {
        int n = b.getShort() & 0xFFFF;
        if (n == 0) return "";
        byte[] u = new byte[n]; b.get(u);
        return new String(u, StandardCharsets.UTF_8);
    }

    public static WeatherData parse(Place place, String forecastJson, String aqJson, long updatedAt) throws Exception {
        Current c = new Current();
        List<String> hT = new ArrayList<>(48), dDt = new ArrayList<>(8), dSr = new ArrayList<>(8),
                dSs = new ArrayList<>(8), dMr = new ArrayList<>(8), dMs = new ArrayList<>(8);
        List<Double> hTp = new ArrayList<>(48), hVs = new ArrayList<>(48), hUv = new ArrayList<>(48),
                dMx = new ArrayList<>(8), dMn = new ArrayList<>(8), dUv = new ArrayList<>(8),
                dPr = new ArrayList<>(8), dMp = new ArrayList<>(8);
        List<Integer> hCd = new ArrayList<>(48), hPb = new ArrayList<>(48), hDy = new ArrayList<>(48),
                dCd = new ArrayList<>(8), dPb = new ArrayList<>(8);

        FastJson f = new FastJson(forecastJson);
        if (!f.beginObject()) throw new IllegalArgumentException("Invalid forecast JSON");
        while (f.hasNextObjectEntry()) {
            String sec = f.nextKey();
            if ("current".equals(sec) && f.beginObject()) {
                while (f.hasNextObjectEntry()) {
                    switch (f.nextKey()) {
                        case "time": c.time = f.nextString(""); break;
                        case "temperature_2m": c.temp = f.nextDouble(0); break;
                        case "relative_humidity_2m": c.humidity = f.nextInt(0); break;
                        case "apparent_temperature": c.feelsLike = f.nextDouble(0); break;
                        case "is_day": c.isDay = f.nextInt(1); break;
                        case "precipitation": c.precipitation = f.nextDouble(0); break;
                        case "weather_code": c.weatherCode = f.nextInt(0); break;
                        case "cloud_cover": c.cloudCover = f.nextInt(0); break;
                        case "pressure_msl": c.pressure = f.nextDouble(0); break;
                        case "wind_speed_10m": c.windSpeed = f.nextDouble(0); break;
                        case "wind_direction_10m": c.windDirection = f.nextInt(0); break;
                        case "wind_gusts_10m": c.windGusts = f.nextDouble(0); break;
                        case "dew_point_2m": c.dewPoint = f.nextDouble(Double.NaN); break;
                        default: f.skip();
                    }
                }
            } else if ("hourly".equals(sec) && f.beginObject()) {
                while (f.hasNextObjectEntry()) {
                    switch (f.nextKey()) {
                        case "time": readStr(f, hT); break;
                        case "temperature_2m": readDbl(f, hTp, 0); break;
                        case "weather_code": readInt(f, hCd, 0); break;
                        case "precipitation_probability": readInt(f, hPb, 0); break;
                        case "is_day": readInt(f, hDy, 1); break;
                        case "visibility": readDbl(f, hVs, 10000); break;
                        case "uv_index": readDbl(f, hUv, 0); break;
                        default: f.skip();
                    }
                }
            } else if ("daily".equals(sec) && f.beginObject()) {
                while (f.hasNextObjectEntry()) {
                    switch (f.nextKey()) {
                        case "time": readStr(f, dDt); break;
                        case "weather_code": readInt(f, dCd, 0); break;
                        case "temperature_2m_max": readDbl(f, dMx, 0); break;
                        case "temperature_2m_min": readDbl(f, dMn, 0); break;
                        case "precipitation_probability_max": readInt(f, dPb, 0); break;
                        case "sunrise": readStr(f, dSr); break;
                        case "sunset": readStr(f, dSs); break;
                        case "uv_index_max": readDbl(f, dUv, 0); break;
                        case "precipitation_sum": readDbl(f, dPr, 0); break;
                        case "moonrise": readStr(f, dMr); break;
                        case "moonset": readStr(f, dMs); break;
                        case "moon_phase": readDbl(f, dMp, -1); break;
                        default: f.skip();
                    }
                }
            } else f.skip();
        }

        if (Double.isNaN(c.dewPoint)) {
            double g = Math.log(Math.max(1, c.humidity) / 100.0) + (17.625 * c.temp) / (243.04 + c.temp);
            c.dewPoint = (243.04 * g) / (17.625 - g);
        }
        String pfx = c.time.length() >= 13 ? c.time.substring(0, 13) : "";
        int start = 0;
        for (int i = 0; i < hT.size(); i++) {
            String t = hT.get(i);
            if ((!pfx.isEmpty() && t.startsWith(pfx)) || (!c.time.isEmpty() && t.compareTo(c.time) >= 0)) { start = i; break; }
        }
        if (start < hUv.size()) c.uvIndex = hUv.get(start);
        if (start < hVs.size()) c.visibility = hVs.get(start);

        List<Hour> hours = new ArrayList<>(24);
        for (int i = start, end = Math.min(hT.size(), start + 24); i < end; i++) {
            Hour h = new Hour();
            h.time = hT.get(i); h.temp = i < hTp.size() ? hTp.get(i) : 0;
            h.code = i < hCd.size() ? hCd.get(i) : 0; h.precipProb = i < hPb.size() ? hPb.get(i) : 0;
            h.isDay = i < hDy.size() ? hDy.get(i) : 1;
            hours.add(h);
        }
        List<Day> days = new ArrayList<>(dDt.size());
        for (int i = 0; i < dDt.size(); i++) {
            Day d = new Day();
            d.date = dDt.get(i); d.code = i < dCd.size() ? dCd.get(i) : 0;
            d.max = i < dMx.size() ? dMx.get(i) : 0; d.min = i < dMn.size() ? dMn.get(i) : 0;
            d.precipProb = i < dPb.size() ? dPb.get(i) : 0;
            d.sunrise = i < dSr.size() ? dSr.get(i) : ""; d.sunset = i < dSs.size() ? dSs.get(i) : "";
            d.uvMax = i < dUv.size() ? dUv.get(i) : 0; d.precipSum = i < dPr.size() ? dPr.get(i) : 0;
            d.moonrise = i < dMr.size() ? dMr.get(i) : ""; d.moonset = i < dMs.size() ? dMs.get(i) : "";
            d.moonPhase = i < dMp.size() ? dMp.get(i) : -1;
            days.add(d);
        }
        if (!days.isEmpty()) {
            Day t = days.get(0);
            c.high = t.max; c.low = t.min; c.precipProbToday = t.precipProb;
            c.sunrise = t.sunrise; c.sunset = t.sunset; c.moonrise = t.moonrise; c.moonset = t.moonset; c.moonPhase = t.moonPhase;
        }
        if (aqJson != null && !aqJson.isEmpty()) c.aqi = parseAq(aqJson);
        return new WeatherData(place, c, hours, days, updatedAt);
    }

    public static double parseAq(String aqJson) {
        if (aqJson == null || aqJson.isEmpty()) return -1;
        FastJson f = new FastJson(aqJson);
        if (!f.beginObject()) return -1;
        while (f.hasNextObjectEntry()) {
            if ("current".equals(f.nextKey()) && f.beginObject()) {
                while (f.hasNextObjectEntry()) {
                    if ("european_aqi".equals(f.nextKey())) return f.nextDouble(-1);
                    else f.skip();
                }
            } else f.skip();
        }
        return -1;
    }

    private static void readStr(FastJson f, List<String> o) {
        if (!f.beginArray()) { f.skip(); return; }
        while (f.hasNextArrayElement()) o.add(f.nextString(""));
    }
    private static void readDbl(FastJson f, List<Double> o, double def) {
        if (!f.beginArray()) { f.skip(); return; }
        while (f.hasNextArrayElement()) o.add(f.nextDouble(def));
    }
    private static void readInt(FastJson f, List<Integer> o, int def) {
        if (!f.beginArray()) { f.skip(); return; }
        while (f.hasNextArrayElement()) o.add(f.nextInt(def));
    }
}
