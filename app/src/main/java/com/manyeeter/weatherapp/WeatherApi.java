package com.manyeeter.weatherapp;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Multi-provider weather, AQI, and geocoding client with FastJson streaming and 3-provider cycling. */
public final class WeatherApi {

    private static final String GEOCODE_OPEN_METEO = "https://geocoding-api.open-meteo.com/v1/search";
    private static final String GEOCODE_NOMINATIM = "https://nominatim.openstreetmap.org/search";
    private static final String FORECAST_BASE = "https://api.open-meteo.com/v1/forecast"
            + "?current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,precipitation,"
            + "weather_code,cloud_cover,pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m,dew_point_2m"
            + "&hourly=temperature_2m,weather_code,precipitation_probability,is_day,visibility,uv_index"
            + "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max,"
            + "precipitation_sum,precipitation_probability_max,moonrise,moonset,moon_phase"
            + "&timezone=auto&forecast_days=7&forecast_hours=25";
    private static final String MET_NO_BASE = "https://api.met.no/weatherapi/locationforecast/2.0/complete";
    private static final String AQ_BASE = "https://air-quality-api.open-meteo.com/v1/air-quality?current=european_aqi&timezone=auto";

    static final int PROVIDER_COUNT = 3;
    private static final int[] activeProvider = {0};
    private static final long[] cooldowns = new long[PROVIDER_COUNT];
    private static long aqCooldown, geoCooldown;
    private static final long GEO_TTL = 24 * 60 * 60_000L;
    private static final DateTimeFormatter ISO_MIN = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm", Locale.US);
    private static final DateTimeFormatter TIME_12 = DateTimeFormatter.ofPattern("h:mm a", Locale.US);

    private WeatherApi() {}

    public static final class CachedWeather {
        public final WeatherData data;
        CachedWeather(WeatherData data) { this.data = data; }
    }
    private static final class CachedPlaces {
        final List<WeatherData.Place> places;
        final long savedAt;
        CachedPlaces(List<WeatherData.Place> p, long t) { places = p; savedAt = t; }
    }
    static final class PointSample {
        double temp = Double.NaN, feels = Double.NaN, precip = Double.NaN, wind = Double.NaN,
                windDir = Double.NaN, gusts = Double.NaN, cloud = Double.NaN, pressure = Double.NaN,
                humidity = Double.NaN, dew = Double.NaN, uv = Double.NaN, visibility = Double.NaN;
    }

    private static final ConcurrentHashMap<String, CachedWeather> weatherCache = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, CachedPlaces> geoCache = new ConcurrentHashMap<>();

    public static CachedWeather getCachedWeather(String key) { return key != null ? weatherCache.get(key) : null; }
    public static void putCachedWeather(String key, WeatherData d) { if (key != null && d != null) weatherCache.put(key, new CachedWeather(d)); }
    public static void clearMemoryCache() { weatherCache.clear(); geoCache.clear(); }
    static <T> T runWithProviderCycling(AppCore.ProviderOp<T> op) throws Exception {
        return AppCore.runWithCooldowns(PROVIDER_COUNT, activeProvider, cooldowns, op);
    }

    // ---------------------------------------------------------------- geocoding

    public static List<WeatherData.Place> geocode(String query) throws Exception {
        String norm = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty()) return Collections.emptyList();
        CachedPlaces cached = geoCache.get(norm);
        if (cached != null && System.currentTimeMillis() - cached.savedAt < GEO_TTL) return new ArrayList<>(cached.places);
        Exception err = null;
        if (System.currentTimeMillis() >= geoCooldown) {
            try {
                List<WeatherData.Place> out = geocodeOpenMeteo(query);
                geoCache.put(norm, new CachedPlaces(out, System.currentTimeMillis()));
                return new ArrayList<>(out);
            } catch (AppCore.RateLimitException e) {
                geoCooldown = System.currentTimeMillis() + AppCore.RATE_LIMIT_COOLDOWN_MS; err = e;
            } catch (Exception e) { err = e; }
        }
        try {
            List<WeatherData.Place> out = geocodeNominatim(query);
            geoCache.put(norm, new CachedPlaces(out, System.currentTimeMillis()));
            return new ArrayList<>(out);
        } catch (Exception e) {
            if (cached != null) return new ArrayList<>(cached.places);
            throw err != null ? err : e;
        }
    }

    private static List<WeatherData.Place> geocodeOpenMeteo(String query) throws Exception {
        String q = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name());
        FastJson f = new FastJson(AppCore.httpGet(GEOCODE_OPEN_METEO + "?name=" + q + "&count=5&language=en", AppCore.USER_AGENT));
        List<WeatherData.Place> out = new ArrayList<>(5);
        if (!f.beginObject()) return out;
        while (f.hasNextObjectEntry()) {
            if (!"results".equals(f.nextKey()) || !f.beginArray()) { f.skip(); continue; }
            while (f.hasNextArrayElement()) {
                if (!f.beginObject()) { f.skip(); continue; }
                String n = "", a = "", c = ""; double lat = Double.NaN, lon = Double.NaN;
                while (f.hasNextObjectEntry()) {
                    switch (f.nextKey()) {
                        case "name": n = f.nextString(""); break;
                        case "admin1": a = f.nextString(""); break;
                        case "country": c = f.nextString(""); break;
                        case "latitude": lat = f.nextDouble(Double.NaN); break;
                        case "longitude": lon = f.nextDouble(Double.NaN); break;
                        default: f.skip();
                    }
                }
                if (!n.isEmpty() && lat == lat && lon == lon) out.add(new WeatherData.Place(fmtPlace(n, a, c), lat, lon));
            }
        }
        return out;
    }

    private static List<WeatherData.Place> geocodeNominatim(String query) throws Exception {
        String q = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name());
        FastJson f = new FastJson(AppCore.httpGet(GEOCODE_NOMINATIM + "?q=" + q + "&format=jsonv2&limit=5&addressdetails=1", AppCore.USER_AGENT));
        List<WeatherData.Place> out = new ArrayList<>(5);
        if (!f.beginArray()) return out;
        while (f.hasNextArrayElement()) {
            if (!f.beginObject()) { f.skip(); continue; }
            String disp = "", city = "", state = "", ctry = ""; double lat = Double.NaN, lon = Double.NaN;
            while (f.hasNextObjectEntry()) {
                switch (f.nextKey()) {
                    case "display_name": disp = f.nextString(""); break;
                    case "lat": lat = f.nextDouble(Double.NaN); break;
                    case "lon": lon = f.nextDouble(Double.NaN); break;
                    case "address":
                        if (f.beginObject()) {
                            while (f.hasNextObjectEntry()) {
                                switch (f.nextKey()) {
                                    case "city": case "town": case "village": case "municipality":
                                        if (city.isEmpty()) city = f.nextString(""); else f.skip(); break;
                                    case "state": state = f.nextString(""); break;
                                    case "country": ctry = f.nextString(""); break;
                                    default: f.skip();
                                }
                            }
                        } else f.skip();
                        break;
                    default: f.skip();
                }
            }
            String lbl = !city.isEmpty() ? fmtPlace(city, state, ctry) : disp;
            if (!lbl.isEmpty() && lat == lat && lon == lon) out.add(new WeatherData.Place(lbl, lat, lon));
        }
        return out;
    }

    private static String fmtPlace(String a, String b, String c) {
        StringBuilder sb = new StringBuilder(a);
        if (!b.isEmpty() && !b.equals(a)) sb.append(", ").append(b);
        if (!c.isEmpty() && !c.equals(b) && !c.equals(a)) sb.append(", ").append(c);
        return sb.toString();
    }

    // ---------------------------------------------------------------- unified forecast & AQI

    public static WeatherData fetchWeather(WeatherData.Place place) throws Exception {
        Future<Double> aqF = AppCore.IO.submit(() -> {
            try { return WeatherData.parseAq(fetchAqRaw(place.lat, place.lon)); } catch (Exception e) { return -1.0; }
        });
        WeatherData data = runWithProviderCycling(p -> p == 1 ? fetchMetNoWeather(place)
                : (p == 2 ? fetchWttrWeather(place) : fetchOpenMeteoWeather(place)));
        try {
            double aq = aqF.get(4, TimeUnit.SECONDS);
            if (aq >= 0) data.current.aqi = aq;
        } catch (Exception ignored) {}
        putCachedWeather(place.key(), data);
        return data;
    }

    public static String fetchAqRaw(double lat, double lon) throws Exception {
        if (System.currentTimeMillis() < aqCooldown) throw new AppCore.RateLimitException("AQ cooldown");
        try {
            return AppCore.httpGet(String.format(Locale.US, "%s&latitude=%.4f&longitude=%.4f", AQ_BASE, lat, lon), AppCore.USER_AGENT);
        } catch (AppCore.RateLimitException e) {
            aqCooldown = System.currentTimeMillis() + AppCore.RATE_LIMIT_COOLDOWN_MS; throw e;
        }
    }

    private static WeatherData fetchOpenMeteoWeather(WeatherData.Place place) throws Exception {
        String url = String.format(Locale.US, "%s&latitude=%.4f&longitude=%.4f", FORECAST_BASE, place.lat, place.lon);
        return WeatherData.parse(place, AppCore.httpGet(url, AppCore.USER_AGENT), null, System.currentTimeMillis());
    }

    // ---------------------------------------------------------------- MET Norway

    private static WeatherData fetchMetNoWeather(WeatherData.Place p) throws Exception {
        return parseMetNoWeather(p, AppCore.httpGet(String.format(Locale.US, "%s?lat=%.4f&lon=%.4f", MET_NO_BASE, p.lat, p.lon), AppCore.USER_AGENT));
    }

    static PointSample fetchMetNoPoint(double lat, double lon) throws Exception {
        FastJson f = new FastJson(AppCore.httpGet(String.format(Locale.US, "%s?lat=%.4f&lon=%.4f", MET_NO_BASE, lat, lon), AppCore.USER_AGENT));
        PointSample ps = new PointSample();
        if (f.beginObject()) while (f.hasNextObjectEntry()) {
            if ("properties".equals(f.nextKey()) && f.beginObject()) while (f.hasNextObjectEntry()) {
                if ("timeseries".equals(f.nextKey()) && f.beginArray()) {
                    if (f.hasNextArrayElement() && f.beginObject()) readMetNoEntry(f, ps, null, new StringBuilder(), new StringBuilder(), new double[3]);
                    while (f.hasNextArrayElement()) f.skip();
                } else f.skip();
            } else f.skip();
        }
        return ps;
    }

    private static WeatherData parseMetNoWeather(WeatherData.Place place, String json) throws Exception {
        ZoneOffset off = ZoneOffset.ofTotalSeconds((int) (Math.round(place.lon / 15.0) * 3600));
        WeatherData.Current c = new WeatherData.Current();
        List<WeatherData.Hour> hours = new ArrayList<>(24);
        Map<String, double[]> dayAgg = new LinkedHashMap<>();
        FastJson f = new FastJson(json);
        if (!f.beginObject()) throw new IllegalArgumentException("Invalid MET Norway response");

        int idx = 0;
        StringBuilder s1 = new StringBuilder(), s6 = new StringBuilder(), tBuf = new StringBuilder();
        double[] pTmp = new double[3];
        while (f.hasNextObjectEntry()) {
            if ("properties".equals(f.nextKey()) && f.beginObject()) while (f.hasNextObjectEntry()) {
                if ("timeseries".equals(f.nextKey()) && f.beginArray()) while (f.hasNextArrayElement()) {
                    if (!f.beginObject()) { f.skip(); continue; }
                    PointSample ps = new PointSample();
                    tBuf.setLength(0); s1.setLength(0); s6.setLength(0); pTmp[0] = pTmp[1] = pTmp[2] = 0;
                    readMetNoEntry(f, ps, tBuf, s1, s6, pTmp);
                    if (tBuf.length() == 0) continue;
                    String local = ISO_MIN.format(Instant.parse(tBuf.toString()).atOffset(off));
                    String sym = s1.length() > 0 ? s1.toString() : s6.toString();
                    int wmo = mapMetNoSymbol(sym), isDay = sym.contains("_night") ? 0 : 1;
                    if (idx == 0) {
                        c.time = local; c.temp = ps.temp; c.feelsLike = ps.temp;
                        c.humidity = (int) Math.round(ps.humidity); c.precipitation = pTmp[0]; c.weatherCode = wmo;
                        c.cloudCover = (int) Math.round(ps.cloud); c.pressure = ps.pressure; c.windSpeed = ps.wind;
                        c.windDirection = (int) Math.round(ps.windDir); c.windGusts = ps.gusts; c.isDay = isDay;
                        c.uvIndex = ps.uv; c.visibility = ps.visibility;
                        c.dewPoint = Double.isNaN(ps.dew) ? ps.temp - ((100.0 - ps.humidity) / 5.0) : ps.dew;
                    }
                    if (idx < 24) {
                        WeatherData.Hour h = new WeatherData.Hour();
                        h.time = local; h.temp = ps.temp; h.code = wmo; h.precipProb = (int) Math.round(pTmp[1]); h.isDay = isDay;
                        hours.add(h);
                    }
                    String date = local.substring(0, 10);
                    double[] agg = dayAgg.get(date);
                    if (agg == null && dayAgg.size() < 7) { agg = new double[]{ps.temp, ps.temp, 0, 0, 0, wmo}; dayAgg.put(date, agg); }
                    if (agg != null) {
                        if (ps.temp < agg[0]) agg[0] = ps.temp;
                        if (ps.temp > agg[1]) agg[1] = ps.temp;
                        agg[2] += Math.max(0, pTmp[0]);
                        if (pTmp[1] > agg[3]) agg[3] = pTmp[1];
                        if (ps.uv > agg[4]) agg[4] = ps.uv;
                        String hr = local.substring(11, 13);
                        if ("12".equals(hr) || "13".equals(hr) || "14".equals(hr)) agg[5] = wmo;
                    }
                    idx++;
                } else f.skip();
            } else f.skip();
        }
        List<WeatherData.Day> days = new ArrayList<>(dayAgg.size());
        long now = System.currentTimeMillis(); int di = 0;
        for (Map.Entry<String, double[]> e : dayAgg.entrySet()) {
            double[] a = e.getValue();
            WeatherData.Day d = new WeatherData.Day();
            d.date = e.getKey(); d.min = a[0]; d.max = a[1]; d.precipSum = a[2];
            d.precipProb = (int) Math.round(a[3]); d.uvMax = a[4]; d.code = (int) a[5];
            d.moonPhase = approxMoonPhase(now + di * 86_400_000L);
            days.add(d); di++;
        }
        if (!days.isEmpty()) {
            WeatherData.Day t = days.get(0);
            c.low = t.min; c.high = t.max; c.precipProbToday = t.precipProb; c.moonPhase = t.moonPhase;
        }
        return new WeatherData(place, c, hours, days, now);
    }

    private static void readMetNoEntry(FastJson f, PointSample ps, StringBuilder timeOut,
                                       StringBuilder s1, StringBuilder s6, double[] pOut) {
        while (f.hasNextObjectEntry()) {
            String k = f.nextKey();
            if ("time".equals(k)) { String t = f.nextString(""); if (timeOut != null) timeOut.append(t); }
            else if ("data".equals(k) && f.beginObject()) {
                while (f.hasNextObjectEntry()) {
                    String dk = f.nextKey();
                    if ("instant".equals(dk) && f.beginObject()) {
                        while (f.hasNextObjectEntry()) {
                            if ("details".equals(f.nextKey()) && f.beginObject()) while (f.hasNextObjectEntry()) {
                                switch (f.nextKey()) {
                                    case "air_temperature": ps.temp = ps.feels = f.nextDouble(0); break;
                                    case "relative_humidity": ps.humidity = f.nextDouble(0); break;
                                    case "cloud_area_fraction": ps.cloud = f.nextDouble(0); break;
                                    case "air_pressure_at_sea_level": ps.pressure = f.nextDouble(1013); break;
                                    case "wind_speed": ps.wind = f.nextDouble(0) * 3.6; break;
                                    case "wind_from_direction": ps.windDir = f.nextDouble(0); break;
                                    case "wind_speed_of_gust": ps.gusts = f.nextDouble(Double.NaN) * 3.6; break;
                                    case "dew_point_temperature": ps.dew = f.nextDouble(Double.NaN); break;
                                    case "ultraviolet_index_clear_sky": ps.uv = f.nextDouble(0); break;
                                    case "fog_area_fraction": ps.visibility = f.nextDouble(0) > 50 ? 500 : 10000; break;
                                    default: f.skip();
                                }
                            } else f.skip();
                        }
                    } else if (("next_1_hours".equals(dk) || "next_6_hours".equals(dk)) && f.beginObject()) {
                        boolean one = "next_1_hours".equals(dk);
                        StringBuilder sb = one ? s1 : s6;
                        while (f.hasNextObjectEntry()) {
                            String pk = f.nextKey();
                            if ("summary".equals(pk) && f.beginObject()) while (f.hasNextObjectEntry()) {
                                if ("symbol_code".equals(f.nextKey())) sb.append(f.nextString("")); else f.skip();
                            } else if ("details".equals(pk) && f.beginObject()) while (f.hasNextObjectEntry()) {
                                String ddk = f.nextKey();
                                if ("precipitation_amount".equals(ddk)) pOut[one ? 0 : 2] = f.nextDouble(0);
                                else if ("probability_of_precipitation".equals(ddk)) {
                                    double pr = f.nextDouble(0); if (one || pOut[1] == 0) pOut[1] = pr;
                                } else f.skip();
                            } else f.skip();
                        }
                    } else f.skip();
                }
            } else f.skip();
        }
        if (ps.wind == ps.wind && Double.isNaN(ps.gusts)) ps.gusts = ps.wind * 1.3;
        if (Double.isNaN(ps.visibility)) ps.visibility = 10000;
        if (Double.isNaN(ps.precip)) ps.precip = pOut[0];
    }

    // ---------------------------------------------------------------- wttr.in

    private static WeatherData fetchWttrWeather(WeatherData.Place p) throws Exception {
        return parseWttrWeather(p, AppCore.httpGet(String.format(Locale.US, "https://wttr.in/%.3f,%.3f?format=j1", p.lat, p.lon), AppCore.USER_AGENT));
    }

    static PointSample fetchWttrPoint(double lat, double lon) throws Exception {
        FastJson f = new FastJson(AppCore.httpGet(String.format(Locale.US, "https://wttr.in/%.3f,%.3f?format=j1", lat, lon), AppCore.USER_AGENT));
        PointSample ps = new PointSample();
        if (f.beginObject()) while (f.hasNextObjectEntry()) {
            if ("current_condition".equals(f.nextKey()) && f.beginArray()) {
                if (f.hasNextArrayElement() && f.beginObject()) readWttrCond(f, ps);
                while (f.hasNextArrayElement()) f.skip();
            } else f.skip();
        }
        return ps;
    }

    private static WeatherData parseWttrWeather(WeatherData.Place place, String json) throws Exception {
        WeatherData.Current c = new WeatherData.Current();
        List<WeatherData.Hour> hours = new ArrayList<>(24);
        List<WeatherData.Day> days = new ArrayList<>(7);
        int hrNow = LocalTime.now().getHour();
        c.time = ISO_MIN.format(LocalTime.now().atDate(LocalDate.now()));
        c.isDay = (hrNow >= 6 && hrNow < 20) ? 1 : 0;

        FastJson f = new FastJson(json);
        if (!f.beginObject()) throw new IllegalArgumentException("Invalid wttr.in response");
        while (f.hasNextObjectEntry()) {
            String k = f.nextKey();
            if ("current_condition".equals(k) && f.beginArray()) {
                if (f.hasNextArrayElement() && f.beginObject()) {
                    PointSample ps = new PointSample();
                    int wmo = readWttrCond(f, ps);
                    c.temp = ps.temp; c.feelsLike = ps.feels; c.humidity = (int) Math.round(ps.humidity);
                    c.precipitation = ps.precip; c.weatherCode = wmo; c.cloudCover = (int) Math.round(ps.cloud);
                    c.pressure = ps.pressure; c.windSpeed = ps.wind; c.windDirection = (int) Math.round(ps.windDir);
                    c.windGusts = ps.wind * 1.3; c.uvIndex = ps.uv; c.visibility = ps.visibility;
                    c.dewPoint = ps.temp - ((100.0 - ps.humidity) / 5.0);
                }
                while (f.hasNextArrayElement()) f.skip();
            } else if ("weather".equals(k) && f.beginArray()) {
                int di = 0;
                while (f.hasNextArrayElement()) {
                    if (!f.beginObject()) { f.skip(); continue; }
                    WeatherData.Day day = new WeatherData.Day();
                    String rise = "", set = "", mr = "", ms = "", mp = "";
                    double totP = 0, g0 = -1; int maxP = 0, repC = c.weatherCode;
                    while (f.hasNextObjectEntry()) {
                        switch (f.nextKey()) {
                            case "date": day.date = f.nextString(""); break;
                            case "maxtempC": day.max = f.nextDouble(0); break;
                            case "mintempC": day.min = f.nextDouble(0); break;
                            case "uvIndex": day.uvMax = f.nextDouble(0); break;
                            case "astronomy":
                                if (f.beginArray()) {
                                    if (f.hasNextArrayElement() && f.beginObject()) while (f.hasNextObjectEntry()) {
                                        switch (f.nextKey()) {
                                            case "sunrise": rise = f.nextString(""); break;
                                            case "sunset": set = f.nextString(""); break;
                                            case "moonrise": mr = f.nextString(""); break;
                                            case "moonset": ms = f.nextString(""); break;
                                            case "moon_phase": mp = f.nextString(""); break;
                                            default: f.skip();
                                        }
                                    }
                                    while (f.hasNextArrayElement()) f.skip();
                                } else f.skip();
                                break;
                            case "hourly":
                                if (f.beginArray()) while (f.hasNextArrayElement()) {
                                    if (!f.beginObject()) { f.skip(); continue; }
                                    int tv = 0, wwo = 119, pb = 0; double tc = 0, pm = 0, gst = -1;
                                    while (f.hasNextObjectEntry()) {
                                        switch (f.nextKey()) {
                                            case "time": tv = f.nextInt(0); break;
                                            case "tempC": tc = f.nextDouble(0); break;
                                            case "weatherCode": wwo = f.nextInt(119); break;
                                            case "chanceofrain": pb = f.nextInt(0); break;
                                            case "precipMM": pm = f.nextDouble(0); break;
                                            case "WindGustKmph": gst = f.nextDouble(-1); break;
                                            default: f.skip();
                                        }
                                    }
                                    if (g0 < 0 && gst >= 0) g0 = gst;
                                    int hr = tv / 100, wmo = mapWwoCode(wwo);
                                    if (hr == 12) repC = wmo;
                                    totP += pm; if (pb > maxP) maxP = pb;
                                    if (hours.size() < 24 && !day.date.isEmpty()) {
                                        WeatherData.Hour h = new WeatherData.Hour();
                                        h.time = day.date + "T" + String.format(Locale.US, "%02d:00", hr);
                                        h.temp = tc; h.code = wmo; h.precipProb = pb; h.isDay = (hr >= 6 && hr < 20) ? 1 : 0;
                                        hours.add(h);
                                    }
                                } else f.skip();
                                break;
                            default: f.skip();
                        }
                    }
                    day.code = repC; day.precipProb = maxP; day.precipSum = totP;
                    day.sunrise = wttrAstro(day.date, rise); day.sunset = wttrAstro(day.date, set);
                    day.moonrise = wttrAstro(day.date, mr); day.moonset = wttrAstro(day.date, ms);
                    day.moonPhase = wttrMoon(mp);
                    if (di == 0 && g0 >= 0) c.windGusts = g0;
                    days.add(day); di++;
                }
            } else f.skip();
        }
        if (!days.isEmpty()) {
            WeatherData.Day t = days.get(0);
            c.low = t.min; c.high = t.max; c.precipProbToday = t.precipProb;
            c.sunrise = t.sunrise; c.sunset = t.sunset; c.moonrise = t.moonrise; c.moonset = t.moonset; c.moonPhase = t.moonPhase;
        }
        return new WeatherData(place, c, hours, days, System.currentTimeMillis());
    }

    private static int readWttrCond(FastJson f, PointSample ps) {
        int wwo = 119;
        while (f.hasNextObjectEntry()) {
            switch (f.nextKey()) {
                case "temp_C": ps.temp = f.nextDouble(0); break;
                case "FeelsLikeC": ps.feels = f.nextDouble(ps.temp); break;
                case "humidity": ps.humidity = f.nextDouble(0); break;
                case "precipMM": ps.precip = f.nextDouble(0); break;
                case "weatherCode": wwo = f.nextInt(119); break;
                case "cloudcover": ps.cloud = f.nextDouble(0); break;
                case "pressure": ps.pressure = f.nextDouble(1013); break;
                case "windspeedKmph": ps.wind = f.nextDouble(0); break;
                case "winddirDegree": ps.windDir = f.nextDouble(0); break;
                case "uvIndex": ps.uv = f.nextDouble(0); break;
                case "visibility": ps.visibility = f.nextDouble(10) * 1000.0; break;
                default: f.skip();
            }
        }
        if (ps.wind == ps.wind) ps.gusts = ps.wind * 1.3;
        if (ps.temp == ps.temp && ps.humidity == ps.humidity) ps.dew = ps.temp - ((100.0 - ps.humidity) / 5.0);
        return mapWwoCode(wwo);
    }

    static int mapMetNoSymbol(String sym) {
        if (sym == null || sym.isEmpty()) return 2;
        int us = sym.indexOf('_'); String b = us > 0 ? sym.substring(0, us) : sym;
        if (b.contains("thunder")) return 95;
        if (b.equals("clearsky")) return 0; if (b.equals("fair")) return 1; if (b.equals("partlycloudy")) return 2;
        if (b.equals("cloudy")) return 3; if (b.equals("fog")) return 45;
        if (b.equals("lightrainshowers")) return 80; if (b.equals("rainshowers")) return 81; if (b.equals("heavyrainshowers")) return 82;
        if (b.equals("lightrain")) return 61; if (b.equals("rain")) return 63; if (b.equals("heavyrain")) return 65;
        if (b.contains("sleet")) return 66;
        if (b.startsWith("lightsnow")) return b.contains("showers") ? 85 : 71;
        if (b.startsWith("heavysnow")) return b.contains("showers") ? 86 : 75;
        if (b.contains("snow")) return b.contains("showers") ? 85 : 73;
        return 3;
    }

    static int mapWwoCode(int wwo) {
        switch (wwo) {
            case 113: return 0; case 116: return 2; case 119: case 122: return 3;
            case 143: case 248: case 260: return 45;
            case 176: case 263: case 266: case 281: case 284: return 51;
            case 293: case 296: case 353: return 61; case 299: case 302: case 356: return 63; case 305: case 308: case 359: return 65;
            case 182: case 185: case 311: case 314: case 317: case 320: case 362: case 365: return 66;
            case 179: case 227: case 323: case 326: case 368: return 71; case 329: case 332: case 371: return 73; case 230: case 335: case 338: return 75;
            case 350: case 374: case 377: return 77; case 200: case 386: case 389: return 95; case 392: case 395: return 96;
            default: return 3;
        }
    }

    private static String wttrAstro(String d, String t) {
        if (t == null || t.isEmpty()) return "";
        try {
            LocalTime lt = LocalTime.parse(t.trim().toUpperCase(Locale.US), TIME_12);
            return d + "T" + String.format(Locale.US, "%02d:%02d", lt.getHour(), lt.getMinute());
        } catch (Exception e) { return ""; }
    }

    private static double wttrMoon(String name) {
        if (name == null) return -1; String s = name.toLowerCase(Locale.US);
        if (s.contains("new")) return 0; if (s.contains("waxing crescent")) return 0.125; if (s.contains("first quarter")) return 0.25;
        if (s.contains("waxing gibbous")) return 0.375; if (s.contains("full")) return 0.5; if (s.contains("waning gibbous")) return 0.625;
        if (s.contains("last quarter") || s.contains("third quarter")) return 0.75; if (s.contains("waning crescent")) return 0.875;
        return -1;
    }

    private static double approxMoonPhase(long ms) {
        double p = (((ms - 947182440000L) / 86_400_000.0) / 29.53058867) % 1.0;
        return p < 0 ? p + 1.0 : p;
    }
}
