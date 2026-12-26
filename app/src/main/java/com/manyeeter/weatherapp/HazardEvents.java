package com.manyeeter.weatherapp;

import android.text.Html;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.StringReader;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Natural hazard alerts (earthquakes, volcanoes, wildfires, floods, cyclones) with
 * FastJson streaming GeoJSON parsing, multi-provider cycling, and 30-minute memory caching.
 */
public final class HazardEvents {

    public static final String TYPE_EARTHQUAKE = "earthquake";
    public static final String TYPE_VOLCANO = "volcano";
    public static final String TYPE_WILDFIRE = "wildfire";
    public static final String TYPE_FLOOD = "flood";
    public static final String TYPE_CYCLONE = "cyclone";

    public static final int DEFAULT_WINDOW_DAYS = 7;
    public static final int WINDOW_1_MONTH_DAYS = 30;
    public static final int WINDOW_3_MONTHS_DAYS = 90;
    public static final int WINDOW_1_YEAR_DAYS = 365;

    public static int normalizeWindowDays(int days) {
        return (days == WINDOW_1_MONTH_DAYS || days == WINDOW_3_MONTHS_DAYS
                || days == WINDOW_1_YEAR_DAYS) ? days : DEFAULT_WINDOW_DAYS;
    }

    private static final String USGS_EQ_URL =
            "https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/2.5_month.geojson";
    private static final String USGS_EQ_WEEK_URL =
            "https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/2.5_week.geojson";
    private static final String USGS_EQ_PAST_URL =
            "https://earthquake.usgs.gov/fdsnws/event/1/query?format=geojson&orderby=time&minmagnitude=2.5&limit=300&starttime=";
    private static final String EMSC_EQ_URL =
            "https://www.seismicportal.eu/fdsnws/event/1/query?format=json&limit=120&minmag=2.5";
    private static final String EMSC_EQ_PAST_URL =
            "https://www.seismicportal.eu/fdsnws/event/1/query?format=json&limit=300&minmag=2.5&starttime=";
    private static final String GDACS_SEARCH_BASE =
            "https://www.gdacs.org/gdacsapi/api/events/geteventlist/SEARCH?eventlist=";
    private static final String SMITHSONIAN_VO_RSS =
            "https://volcano.si.edu/news/WeeklyVolcanoRSS.xml";
    private static final String EONET_CATEGORY_BASE =
            "https://eonet.gsfc.nasa.gov/api/v3/events?category=";

    private static final long CACHE_TTL_MS = 30 * 60_000L;
    private static final long DAY_MS = 24 * 60 * 60_000L;

    public static final class Event {
        public final String id, type, title, subtitle, severityLabel, alertLevel, details, source;
        public final double lat, lon, depthKm, magnitude, safetyRadiusKm;
        public final long timeMs;
        public final boolean tsunami;

        public Event(String id, String type, String title, String subtitle,
                     double lat, double lon, double depthKm, double magnitude,
                     String severityLabel, double safetyRadiusKm, String alertLevel,
                     long timeMs, boolean tsunami, String details, String source) {
            this.id = id;
            this.type = type;
            this.title = title;
            this.subtitle = subtitle;
            this.lat = lat;
            this.lon = lon;
            this.depthKm = depthKm;
            this.magnitude = magnitude;
            this.severityLabel = severityLabel;
            this.safetyRadiusKm = safetyRadiusKm;
            this.alertLevel = alertLevel;
            this.timeMs = timeMs;
            this.tsunami = tsunami;
            this.details = details;
            this.source = source;
        }
    }

    private static final class CachedFeed {
        final List<Event> events;
        final long fetchedAt;
        CachedFeed(List<Event> events, long fetchedAt) {
            this.events = events;
            this.fetchedAt = fetchedAt;
        }
    }

    private static final class ProviderState {
        final int[] active = {0};
        final long[] cooldowns;
        ProviderState(int count) { cooldowns = new long[count]; }
    }

    private static final ConcurrentHashMap<String, CachedFeed> feedCache = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ProviderState> states = new ConcurrentHashMap<>();

    private HazardEvents() {}

    public static void clearMemoryCache() { feedCache.clear(); }

    private static String cacheKey(String type, int windowDays) {
        return type + "|" + windowDays;
    }

    public static List<Event> getCached(String type) {
        return getCached(type, DEFAULT_WINDOW_DAYS);
    }

    public static List<Event> getCached(String type, int windowDays) {
        int days = normalizeWindowDays(windowDays);
        CachedFeed c = type != null ? feedCache.get(cacheKey(type, days)) : null;
        return (c != null && System.currentTimeMillis() - c.fetchedAt < CACHE_TTL_MS) ? c.events : null;
    }

    public static boolean isHazardLayer(String id) {
        return TYPE_EARTHQUAKE.equals(id) || TYPE_VOLCANO.equals(id)
                || TYPE_WILDFIRE.equals(id) || TYPE_FLOOD.equals(id) || TYPE_CYCLONE.equals(id);
    }

    public static List<Event> fetch(String type) throws Exception {
        return fetch(type, DEFAULT_WINDOW_DAYS);
    }

    public static List<Event> fetch(String type, int windowDays) throws Exception {
        int days = normalizeWindowDays(windowDays);
        String key = cacheKey(type, days);
        CachedFeed cached = feedCache.get(key);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.fetchedAt < CACHE_TTL_MS) {
            return cached.events;
        }
        int count = TYPE_EARTHQUAKE.equals(type) || TYPE_VOLCANO.equals(type) ? 3 : 2;
        ProviderState st = states.computeIfAbsent(type, k -> new ProviderState(count));
        try {
            List<Event> fresh = AppCore.runWithCooldowns(count, st.active, st.cooldowns,
                    p -> fetchFromProvider(type, p, days));
            fresh = filterByWindow(fresh, days);
            feedCache.put(key, new CachedFeed(fresh, System.currentTimeMillis()));
            return fresh;
        } catch (Exception e) {
            if (cached != null) return cached.events;
            throw e;
        }
    }

    /** Keeps only events inside the selected window (last week by default). */
    static List<Event> filterByWindow(List<Event> events, int windowDays) {
        int days = normalizeWindowDays(windowDays);
        long cutoff = System.currentTimeMillis() - days * DAY_MS;
        List<Event> out = new ArrayList<>(events.size());
        for (Event e : events) {
            if (e.timeMs <= 0 || e.timeMs >= cutoff) out.add(e);
        }
        return out;
    }

    private static String usgsFeedUrl(int windowDays) {
        return windowDays <= DEFAULT_WINDOW_DAYS ? USGS_EQ_WEEK_URL : USGS_EQ_URL;
    }

    private static String usgsPastUrl(int windowDays) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        return USGS_EQ_PAST_URL + today.minusDays(windowDays)
                + "&endtime=" + today.minusDays(WINDOW_1_MONTH_DAYS);
    }

    private static String emscPastUrl(int windowDays) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        return EMSC_EQ_PAST_URL + today.minusDays(windowDays)
                + "&endtime=" + today.minusDays(WINDOW_1_MONTH_DAYS);
    }

    private interface EventSource {
        List<Event> fetch() throws Exception;
    }

    /** Adds older events when requested; keeps recent events if the older query fails. */
    private static void addOlder(List<Event> out, EventSource source) {
        try {
            out.addAll(source.fetch());
        } catch (Exception ignored) {}
    }

    private static String eonetUrl(String category, int windowDays) {
        if (windowDays <= DEFAULT_WINDOW_DAYS) return EONET_CATEGORY_BASE + category
                + "&status=open&limit=60&days=" + windowDays;
        return EONET_CATEGORY_BASE + category
                + "&status=all&limit=200&days=" + windowDays;
    }

    private static List<Event> fetchFromProvider(String type, int p, int windowDays) throws Exception {
        switch (type) {
            case TYPE_EARTHQUAKE:
                if (p == 0) {
                    List<Event> all = new ArrayList<>(fetchUsgsEarthquakes(usgsFeedUrl(windowDays)));
                    if (windowDays > WINDOW_1_MONTH_DAYS) {
                        addOlder(all, () -> fetchUsgsEarthquakes(usgsPastUrl(windowDays)));
                    }
                    return all;
                }
                if (p == 1) {
                    List<Event> all = new ArrayList<>(fetchEmscEarthquakes(EMSC_EQ_URL));
                    if (windowDays > WINDOW_1_MONTH_DAYS) {
                        addOlder(all, () -> fetchEmscEarthquakes(emscPastUrl(windowDays)));
                    }
                    return all;
                }
                return fetchGdacs(type, "EQ");
            case TYPE_VOLCANO:
                return p == 0 ? fetchGdacs(type, "VO")
                        : (p == 1 ? fetchSmithsonianVolcanoes() : fetchEonet(type, "volcanoes", windowDays));
            case TYPE_WILDFIRE:
                return p == 0 ? fetchGdacs(type, "WF") : fetchEonet(type, "wildfires", windowDays);
            case TYPE_FLOOD:
                return p == 0 ? fetchGdacs(type, "FL") : fetchEonet(type, "floods", windowDays);
            case TYPE_CYCLONE:
                return p == 0 ? fetchGdacs(type, "TC") : fetchEonet(type, "severeStorms", windowDays);
            default:
                return Collections.emptyList();
        }
    }

    // ---------------------------------------------------------------- GeoJSON earthquakes

    private static List<Event> fetchUsgsEarthquakes(String url) throws Exception {
        String body = AppCore.httpGet(url, AppCore.USER_AGENT);
        FastJson f = new FastJson(body);
        List<Event> list = new ArrayList<>(128);
        if (!f.beginObject()) return list;
        int idx = 0;
        while (f.hasNextObjectEntry()) {
            if (!"features".equals(f.nextKey()) || !f.beginArray()) { f.skip(); continue; }
            while (f.hasNextArrayElement()) {
                if (!f.beginObject()) { f.skip(); continue; }
                String id = "usgs_" + (idx++), place = "Earthquake", pagerAlert = "";
                double lon = Double.NaN, lat = Double.NaN, depth = Double.NaN;
                double mag = Double.NaN, mmi = Double.NaN;
                long time = 0;
                int tsunami = 0, felt = 0;
                while (f.hasNextObjectEntry()) {
                    switch (f.nextKey()) {
                        case "id": id = f.nextString(id); break;
                        case "geometry":
                            if (f.beginObject()) {
                                while (f.hasNextObjectEntry()) {
                                    if ("coordinates".equals(f.nextKey()) && f.beginArray()) {
                                        if (f.hasNextArrayElement()) lon = f.nextDouble(Double.NaN);
                                        if (f.hasNextArrayElement()) lat = f.nextDouble(Double.NaN);
                                        if (f.hasNextArrayElement()) depth = f.nextDouble(Double.NaN);
                                        while (f.hasNextArrayElement()) f.skip();
                                    } else f.skip();
                                }
                            } else f.skip();
                            break;
                        case "properties":
                            if (f.beginObject()) {
                                while (f.hasNextObjectEntry()) {
                                    switch (f.nextKey()) {
                                        case "mag": mag = f.nextDouble(Double.NaN); break;
                                        case "place": place = f.nextString("Earthquake"); break;
                                        case "time": time = f.nextLong(0); break;
                                        case "alert": pagerAlert = f.nextString(""); break;
                                        case "tsunami": tsunami = f.nextInt(0); break;
                                        case "felt": felt = f.nextInt(0); break;
                                        case "mmi": mmi = f.nextDouble(Double.NaN); break;
                                        default: f.skip();
                                    }
                                }
                            } else f.skip();
                            break;
                        default: f.skip();
                    }
                }
                if (Double.isNaN(lat) || Double.isNaN(lon) || Double.isNaN(mag)) continue;
                String alert = maxAlert(alertFromMagnitude(mag), pagerAlert);
                double safetyKm = eqRadius(mag);
                StringBuilder det = new StringBuilder(140);
                det.append(String.format(Locale.US, "Magnitude %.1f earthquake", mag));
                if (!Double.isNaN(depth)) det.append(String.format(Locale.US, " at %.1f km depth.", depth));
                else det.append('.');
                if (!Double.isNaN(mmi)) det.append(String.format(Locale.US, " Max shaking intensity (MMI): %.1f.", mmi));
                if (felt > 0) det.append(" Felt reports: ").append(felt).append('.');
                if (tsunami == 1) det.append(" Tsunami information/warning issued.");
                det.append(String.format(Locale.US, " Recommended caution zone: %.0f km around epicenter.", safetyKm));

                list.add(new Event(id, TYPE_EARTHQUAKE,
                        String.format(Locale.US, "M %.1f Earthquake", mag), place,
                        lat, lon, depth, mag, String.format(Locale.US, "M %.1f", mag),
                        safetyKm, alert, time, tsunami == 1, det.toString(), "USGS"));
            }
        }
        return list;
    }

    private static List<Event> fetchEmscEarthquakes(String url) throws Exception {
        String body = AppCore.httpGet(url, AppCore.USER_AGENT);
        FastJson f = new FastJson(body);
        List<Event> list = new ArrayList<>(120);
        if (!f.beginObject()) return list;
        int idx = 0;
        while (f.hasNextObjectEntry()) {
            if (!"features".equals(f.nextKey()) || !f.beginArray()) { f.skip(); continue; }
            while (f.hasNextArrayElement()) {
                if (!f.beginObject()) { f.skip(); continue; }
                String id = "emsc_" + (idx++), region = "Earthquake", timeStr = "";
                double lat = Double.NaN, lon = Double.NaN, depth = Double.NaN, mag = Double.NaN;
                while (f.hasNextObjectEntry()) {
                    switch (f.nextKey()) {
                        case "id": id = f.nextString(id); break;
                        case "properties":
                            if (f.beginObject()) {
                                while (f.hasNextObjectEntry()) {
                                    switch (f.nextKey()) {
                                        case "lat": lat = f.nextDouble(Double.NaN); break;
                                        case "lon": lon = f.nextDouble(Double.NaN); break;
                                        case "depth": depth = f.nextDouble(Double.NaN); break;
                                        case "mag": mag = f.nextDouble(Double.NaN); break;
                                        case "flynn_region": region = f.nextString("Earthquake"); break;
                                        case "time": timeStr = f.nextString(""); break;
                                        default: f.skip();
                                    }
                                }
                            } else f.skip();
                            break;
                        default: f.skip();
                    }
                }
                if (Double.isNaN(lat) || Double.isNaN(lon) || Double.isNaN(mag)) continue;
                double safetyKm = eqRadius(mag);
                list.add(new Event(id, TYPE_EARTHQUAKE,
                        String.format(Locale.US, "M %.1f Earthquake", mag), region,
                        lat, lon, depth, mag, String.format(Locale.US, "M %.1f", mag),
                        safetyKm, alertFromMagnitude(mag), parseIsoTime(timeStr), false,
                        String.format(Locale.US, "Magnitude %.1f earthquake at %.1f km depth. Recommended caution zone: %.0f km around epicenter.",
                                mag, Double.isNaN(depth) ? 0.0 : depth, safetyKm),
                        "EMSC"));
            }
        }
        return list;
    }

    // ---------------------------------------------------------------- GDACS & NASA EONET

    private static List<Event> fetchGdacs(String type, String gdacsCode) throws Exception {
        String body = AppCore.httpGet(GDACS_SEARCH_BASE + gdacsCode, AppCore.USER_AGENT);
        FastJson f = new FastJson(body);
        List<Event> list = new ArrayList<>();
        if (!f.beginObject()) return list;
        int idx = 0;
        while (f.hasNextObjectEntry()) {
            if (!"features".equals(f.nextKey()) || !f.beginArray()) { f.skip(); continue; }
            while (f.hasNextArrayElement()) {
                if (!f.beginObject()) { f.skip(); continue; }
                double lon = Double.NaN, lat = Double.NaN, alertScore = 1.0, sevVal = 0.0;
                long eventId = idx++, time = 0;
                String eventName = "", rawName = "", country = "", alert = "green";
                String sevText = "", sevUnit = "", source = "GDACS", htmlDesc = "";
                while (f.hasNextObjectEntry()) {
                    switch (f.nextKey()) {
                        case "geometry":
                            if (f.beginObject()) {
                                while (f.hasNextObjectEntry()) {
                                    if ("coordinates".equals(f.nextKey()) && f.beginArray()) {
                                        if (f.hasNextArrayElement()) lon = f.nextDouble(Double.NaN);
                                        if (f.hasNextArrayElement()) lat = f.nextDouble(Double.NaN);
                                        while (f.hasNextArrayElement()) f.skip();
                                    } else f.skip();
                                }
                            } else f.skip();
                            break;
                        case "properties":
                            if (f.beginObject()) {
                                while (f.hasNextObjectEntry()) {
                                    switch (f.nextKey()) {
                                        case "eventid": eventId = f.nextLong(eventId); break;
                                        case "eventname": eventName = f.nextString("").trim(); break;
                                        case "name": rawName = f.nextString("").trim(); break;
                                        case "country": country = f.nextString("").trim(); break;
                                        case "alertlevel": alert = f.nextString("Green").toLowerCase(Locale.US); break;
                                        case "alertscore": alertScore = f.nextDouble(1.0); break;
                                        case "source": source = f.nextString("GDACS").trim(); break;
                                        case "fromdate": time = parseGdacsTime(f.nextString("")); break;
                                        case "htmldescription": htmlDesc = stripHtml(f.nextString("")); break;
                                        case "severitydata":
                                            if (f.beginObject()) {
                                                while (f.hasNextObjectEntry()) {
                                                    switch (f.nextKey()) {
                                                        case "severity": sevVal = f.nextDouble(0.0); break;
                                                        case "severitytext": sevText = f.nextString("").trim(); break;
                                                        case "severityunit": sevUnit = f.nextString("").trim(); break;
                                                        default: f.skip();
                                                    }
                                                }
                                            } else f.skip();
                                            break;
                                        default: f.skip();
                                    }
                                }
                            } else f.skip();
                            break;
                        default: f.skip();
                    }
                }
                if (Double.isNaN(lat) || Double.isNaN(lon)) continue;
                String id = "gdacs_" + gdacsCode + "_" + eventId;
                if (TYPE_EARTHQUAKE.equals(type)) {
                    if (sevVal <= 0) continue;
                    double safetyKm = eqRadius(sevVal);
                    list.add(new Event(id, type, String.format(Locale.US, "M %.1f Earthquake", sevVal),
                            country.isEmpty() ? rawName : country, lat, lon, Double.NaN, sevVal,
                            String.format(Locale.US, "M %.1f", sevVal), safetyKm,
                            maxAlert(alertFromMagnitude(sevVal), alert), time, false,
                            htmlDesc + String.format(Locale.US, "\nRecommended caution zone: %.0f km around epicenter.", safetyKm),
                            "GDACS"));
                    continue;
                }
                String title = !eventName.isEmpty() ? eventName : (!rawName.isEmpty() ? rawName : defaultTitle(type));
                String loc = !country.isEmpty() ? country : defaultSubtitle(type);
                String alertTitle = capitalize(alert);
                double safetyKm = safetyRadius(type, alert, sevVal, sevUnit);
                StringBuilder det = new StringBuilder();
                if (!htmlDesc.isEmpty()) det.append(htmlDesc).append('\n');
                if (!sevText.isEmpty() && !htmlDesc.contains(sevText)) det.append(sevText).append('\n');
                det.append("Alert level: ").append(alertTitle)
                        .append(String.format(Locale.US, "\nRecommended safety radius: %.0f km.", safetyKm));
                if (!source.isEmpty() && !"GDACS".equalsIgnoreCase(source)) {
                    det.append("\nAdvisory center: ").append(source);
                }
                list.add(new Event(id, type, title, loc, lat, lon, Double.NaN,
                        sevVal > 0 ? sevVal : alertScore,
                        formatSeverity(type, alertTitle, alertScore, sevVal, sevUnit),
                        safetyKm, alert, time, false, det.toString(), "GDACS"));
            }
        }
        return list;
    }

    private static List<Event> fetchSmithsonianVolcanoes() throws Exception {
        String xml = AppCore.httpGet(SMITHSONIAN_VO_RSS, AppCore.USER_AGENT);
        XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
        factory.setNamespaceAware(true);
        XmlPullParser parser = factory.newPullParser();
        parser.setInput(new StringReader(xml));
        List<Event> list = new ArrayList<>();
        boolean inItem = false;
        String title = "", desc = "", pubDate = "", point = "";
        int idx = 0;
        for (int et = parser.getEventType(); et != XmlPullParser.END_DOCUMENT; et = parser.next()) {
            String tag = parser.getName();
            if (et == XmlPullParser.START_TAG) {
                if ("item".equalsIgnoreCase(tag)) { inItem = true; title = desc = pubDate = point = ""; }
                else if (inItem && "title".equalsIgnoreCase(tag)) title = safeText(parser);
                else if (inItem && "description".equalsIgnoreCase(tag)) desc = safeText(parser);
                else if (inItem && "pubDate".equalsIgnoreCase(tag)) pubDate = safeText(parser);
                else if (inItem && "point".equalsIgnoreCase(tag)) point = safeText(parser);
            } else if (et == XmlPullParser.END_TAG && "item".equalsIgnoreCase(tag) && inItem) {
                inItem = false;
                String[] parts = point.trim().split("\\s+");
                if (parts.length < 2) continue;
                try {
                    double lat = Double.parseDouble(parts[0]), lon = Double.parseDouble(parts[1]);
                    String cleanTitle = title.split(" - ")[0].trim(), name = cleanTitle, country = "Volcanic activity";
                    int pO = cleanTitle.indexOf('('), pC = cleanTitle.indexOf(')');
                    if (pO > 0 && pC > pO) {
                        name = cleanTitle.substring(0, pO).trim();
                        country = cleanTitle.substring(pO + 1, pC).trim();
                    }
                    String cleanDesc = stripHtml(desc), low = cleanDesc.toLowerCase(Locale.US);
                    String alert = low.contains("red") ? "red"
                            : ((low.contains("orange") || low.contains("explos") || low.contains("pyroclastic")) ? "orange" : "green");
                    double score = "red".equals(alert) ? 3.0 : ("orange".equals(alert) ? 2.0 : 1.0);
                    double safetyKm = safetyRadius(TYPE_VOLCANO, alert, 0, "");
                    list.add(new Event("gvp_" + (idx++), TYPE_VOLCANO, name, country, lat, lon,
                            Double.NaN, score, String.format(Locale.US, "Level %.0f (%s)", score, capitalize(alert)),
                            safetyKm, alert, parseRssDate(pubDate), false,
                            cleanDesc + String.format(Locale.US, "\n\nRecommended safety radius: %.0f km around crater.", safetyKm),
                            "Smithsonian GVP"));
                } catch (Exception ignored) {}
            }
        }
        return list;
    }

    private static List<Event> fetchEonet(String type, String category, int windowDays) throws Exception {
        String body = AppCore.httpGet(eonetUrl(category, windowDays), AppCore.USER_AGENT);
        FastJson f = new FastJson(body);
        List<Event> list = new ArrayList<>();
        if (!f.beginObject()) return list;
        int idx = 0;
        while (f.hasNextObjectEntry()) {
            if (!"events".equals(f.nextKey()) || !f.beginArray()) { f.skip(); continue; }
            while (f.hasNextArrayElement()) {
                if (!f.beginObject()) { f.skip(); continue; }
                String id = "eonet_" + (idx++), title = defaultTitle(type), desc = "", srcName = "NASA EONET";
                double lat = Double.NaN, lon = Double.NaN, magVal = 0;
                String magUnit = "", dateStr = "";
                while (f.hasNextObjectEntry()) {
                    switch (f.nextKey()) {
                        case "id": id = f.nextString(id); break;
                        case "title": title = f.nextString(title); break;
                        case "description": desc = f.nextString(""); break;
                        case "sources":
                            if (f.beginArray()) {
                                if (f.hasNextArrayElement() && f.beginObject()) {
                                    while (f.hasNextObjectEntry()) {
                                        if ("id".equals(f.nextKey())) srcName = f.nextString("NASA EONET");
                                        else f.skip();
                                    }
                                }
                                while (f.hasNextArrayElement()) f.skip();
                            } else f.skip();
                            break;
                        case "geometry":
                            if (f.beginArray()) {
                                while (f.hasNextArrayElement()) {
                                    if (!f.beginObject()) { f.skip(); continue; }
                                    String gType = "", gUnit = "", gDate = "";
                                    double gLat = Double.NaN, gLon = Double.NaN, gMag = 0;
                                    while (f.hasNextObjectEntry()) {
                                        switch (f.nextKey()) {
                                            case "type": gType = f.nextString(""); break;
                                            case "magnitudeValue": gMag = f.nextDouble(0); break;
                                            case "magnitudeUnit": gUnit = f.nextString(""); break;
                                            case "date": gDate = f.nextString(""); break;
                                            case "coordinates":
                                                if (f.beginArray()) {
                                                    if (f.hasNextArrayElement()) gLon = f.nextDouble(Double.NaN);
                                                    if (f.hasNextArrayElement()) gLat = f.nextDouble(Double.NaN);
                                                    while (f.hasNextArrayElement()) f.skip();
                                                } else f.skip();
                                                break;
                                            default: f.skip();
                                        }
                                    }
                                    if ("Point".equalsIgnoreCase(gType) && !Double.isNaN(gLat) && !Double.isNaN(gLon)) {
                                        lat = gLat; lon = gLon; magVal = gMag; magUnit = gUnit; dateStr = gDate;
                                    }
                                }
                            } else f.skip();
                            break;
                        default: f.skip();
                    }
                }
                if (Double.isNaN(lat) || Double.isNaN(lon)) continue;
                double normVal = magVal;
                String normUnit = magUnit;
                if ("kts".equalsIgnoreCase(magUnit)) { normVal = magVal * 1.852; normUnit = "km/h"; }
                else if ("acres".equalsIgnoreCase(magUnit)) { normVal = magVal * 0.404686; normUnit = "ha"; }

                String alert = TYPE_CYCLONE.equals(type) && "km/h".equalsIgnoreCase(normUnit)
                        ? (normVal >= 178 ? "red" : (normVal >= 119 ? "orange" : "green"))
                        : (TYPE_WILDFIRE.equals(type) && "ha".equalsIgnoreCase(normUnit)
                                ? (normVal >= 20000 ? "red" : (normVal >= 2500 ? "orange" : "green")) : "green");
                double safetyKm = safetyRadius(type, alert, normVal, normUnit);
                String details = (!desc.isEmpty() ? desc + "\n" : "") + "Alert level: " + capitalize(alert)
                        + String.format(Locale.US, "\nRecommended safety radius: %.0f km.", safetyKm)
                        + "\nTracking agency: " + srcName;
                list.add(new Event(id, type, title, defaultSubtitle(type), lat, lon, Double.NaN,
                        normVal > 0 ? normVal : alertRank(alert),
                        formatSeverity(type, capitalize(alert), alertRank(alert), normVal, normUnit),
                        safetyKm, alert, parseIsoTime(dateStr), false, details, "NASA EONET"));
            }
        }
        return list;
    }

    // ---------------------------------------------------------------- severity & date helpers

    static double eqRadius(double mag) {
        return Math.max(5.0, Math.min(500.0, Math.round(Math.pow(10.0, 0.42 * mag - 0.35))));
    }

    static double safetyRadius(String type, String alert, double sevVal, String sevUnit) {
        switch (type) {
            case TYPE_VOLCANO: return "red".equalsIgnoreCase(alert) ? 30 : ("orange".equalsIgnoreCase(alert) ? 15 : 8);
            case TYPE_WILDFIRE:
                if (sevVal > 0 && "ha".equalsIgnoreCase(sevUnit))
                    return Math.max(10, Math.min(80, Math.round(Math.sqrt(sevVal / 100.0) * 1.5 + 8.0)));
                return "red".equalsIgnoreCase(alert) ? 40 : ("orange".equalsIgnoreCase(alert) ? 25 : 10);
            case TYPE_FLOOD: return "red".equalsIgnoreCase(alert) ? 60 : ("orange".equalsIgnoreCase(alert) ? 35 : 15);
            case TYPE_CYCLONE:
                if (sevVal > 0 && "km/h".equalsIgnoreCase(sevUnit))
                    return Math.max(70, Math.min(300, Math.round(sevVal * 1.2)));
                return "red".equalsIgnoreCase(alert) ? 250 : ("orange".equalsIgnoreCase(alert) ? 150 : 80);
            default: return 25;
        }
    }

    private static String formatSeverity(String type, String alertTitle, double score, double val, String unit) {
        if (TYPE_VOLCANO.equals(type))
            return val > 0 ? String.format(Locale.US, "VEI %.0f · %s", val, alertTitle)
                    : String.format(Locale.US, "Level %.0f (%s)", score, alertTitle);
        if (TYPE_CYCLONE.equals(type) && val > 0 && "km/h".equalsIgnoreCase(unit))
            return String.format(Locale.US, "%.0f km/h · %s", val, alertTitle);
        if (TYPE_WILDFIRE.equals(type) && val > 0 && "ha".equalsIgnoreCase(unit))
            return String.format(Locale.US, "%.0f ha · %s", val, alertTitle);
        return String.format(Locale.US, "Level %.0f (%s)", score, alertTitle);
    }

    private static String defaultTitle(String t) {
        switch (t) {
            case TYPE_VOLCANO: return "Volcano";
            case TYPE_WILDFIRE: return "Wildfire";
            case TYPE_FLOOD: return "Flood";
            case TYPE_CYCLONE: return "Tropical Cyclone";
            default: return "Alert";
        }
    }

    private static String defaultSubtitle(String t) {
        switch (t) {
            case TYPE_VOLCANO: return "Volcanic activity";
            case TYPE_WILDFIRE: return "Active wildfire";
            case TYPE_FLOOD: return "Flood alert";
            case TYPE_CYCLONE: return "Cyclone / severe storm";
            default: return "Active alert";
        }
    }

    private static String alertFromMagnitude(double m) {
        return m >= 6.0 ? "red" : (m >= 5.0 ? "orange" : (m >= 4.0 ? "yellow" : "green"));
    }

    private static String maxAlert(String a, String b) {
        return alertRank(b) > alertRank(a) ? b.toLowerCase(Locale.US) : a;
    }

    private static int alertRank(String a) {
        if ("red".equalsIgnoreCase(a)) return 4;
        if ("orange".equalsIgnoreCase(a)) return 3;
        if ("yellow".equalsIgnoreCase(a)) return 2;
        if ("green".equalsIgnoreCase(a)) return 1;
        return 0;
    }

    private static String safeText(XmlPullParser p) {
        try { return p.nextText(); } catch (Exception e) { return ""; }
    }

    private static String stripHtml(String s) {
        if (s == null || s.isEmpty()) return "";
        return Html.fromHtml(s, Html.FROM_HTML_MODE_COMPACT).toString().trim().replaceAll("\n{3,}", "\n\n");
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return "";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.US);
    }

    private static long parseIsoTime(String iso) {
        try { return iso.isEmpty() ? 0 : Instant.parse(iso).toEpochMilli(); } catch (Exception e) { return 0; }
    }

    private static long parseGdacsTime(String iso) {
        try {
            if (iso.isEmpty()) return 0;
            return iso.endsWith("Z") ? Instant.parse(iso).toEpochMilli()
                    : LocalDateTime.parse(iso, DateTimeFormatter.ISO_LOCAL_DATE_TIME).toInstant(ZoneOffset.UTC).toEpochMilli();
        } catch (Exception e) { return 0; }
    }

    private static long parseRssDate(String d) {
        try { return d.isEmpty() ? 0 : ZonedDateTime.parse(d.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli(); }
        catch (Exception e) { return 0; }
    }
}
