package com.manyeeter.weatherapp;

import java.util.Locale;

/** Unified unit conversions and formatting across home, cities cards, map overlay, and legends. */
public final class Units {

    public static final double KMH_TO_MPH = 0.62137119;
    public static final double KMH_TO_MS = 1.0 / 3.6;
    public static final double HPA_TO_INHG = 0.02952998;
    public static final double HPA_TO_MMHG = 0.75006168;
    public static final double MM_TO_IN = 1.0 / 25.4;
    public static final double CM_TO_IN = 1.0 / 2.54;
    public static final double KM_TO_MI = 1.0 / 1.609344;

    private Units() {}

    public static String shortCityName(String full) {
        if (full == null) return "";
        int comma = full.indexOf(',');
        return comma > 0 ? full.substring(0, comma).trim() : full;
    }

    public static double toDisplayTemp(double celsiusVal, boolean celsius) {
        return celsius ? celsiusVal : (celsiusVal * 9.0 / 5.0 + 32.0);
    }

    public static String deg(double celsiusVal, boolean celsius) {
        return Math.round(toDisplayTemp(celsiusVal, celsius)) + "°";
    }

    public static boolean useMiles(Prefs prefs) {
        String d = prefs.distanceUnit();
        if ("mi".equals(d)) return true;
        if ("km".equals(d)) return false;
        return !prefs.isCelsius();
    }

    public static String windValue(double kmh, String unit) {
        if ("mph".equals(unit)) return String.valueOf(Math.round(kmh * KMH_TO_MPH));
        if ("ms".equals(unit)) return String.format(Locale.getDefault(), "%.1f", kmh * KMH_TO_MS);
        return String.valueOf(Math.round(kmh));
    }

    public static String windLabel(String unit) {
        if ("mph".equals(unit)) return "mph";
        if ("ms".equals(unit)) return "m/s";
        return "km/h";
    }

    public static String wind(double kmh, Prefs prefs) {
        String u = prefs.windUnit();
        return windValue(kmh, u) + " " + windLabel(u);
    }

    public static String pressureValue(double hpa, String unit) {
        if ("inhg".equals(unit)) return String.format(Locale.getDefault(), "%.2f", hpa * HPA_TO_INHG);
        if ("mmhg".equals(unit)) return String.valueOf(Math.round(hpa * HPA_TO_MMHG));
        return String.valueOf(Math.round(hpa));
    }

    public static String pressureLabel(String unit) {
        if ("inhg".equals(unit)) return "inHg";
        if ("mmhg".equals(unit)) return "mmHg";
        return "hPa";
    }

    public static String precipValue(double mm, String unit) {
        if ("in".equals(unit)) return String.format(Locale.getDefault(), "%.2f", mm * MM_TO_IN);
        return String.format(Locale.getDefault(), "%.1f", mm);
    }

    public static String visValue(double meters, Prefs prefs) {
        double km = meters / 1000.0;
        return String.format(Locale.getDefault(), "%.1f", useMiles(prefs) ? km * KM_TO_MI : km);
    }

    public static String visLabel(Prefs prefs) {
        return useMiles(prefs) ? "mi" : "km";
    }

    public static String overlayUnitLabel(WeatherOverlay.Layer layer, Prefs prefs) {
        if (layer == null) return "";
        switch (layer.id) {
            case WeatherOverlay.TEMP:
            case WeatherOverlay.FEELS:
            case WeatherOverlay.DEW:
                return prefs.isCelsius() ? "°C" : "°F";
            case WeatherOverlay.RAIN:
                return "in".equals(prefs.precipUnit()) ? "in" : "mm";
            case WeatherOverlay.SNOW:
                return "in".equals(prefs.precipUnit()) ? "in" : "cm";
            case WeatherOverlay.WIND:
            case WeatherOverlay.GUSTS:
                return windLabel(prefs.windUnit());
            case WeatherOverlay.PRESSURE:
                return pressureLabel(prefs.pressureUnit());
            case WeatherOverlay.VISIBILITY:
                return visLabel(prefs);
            case WeatherOverlay.CLOUD:
            case WeatherOverlay.HUMIDITY:
                return "%";
            case WeatherOverlay.AIR:
                return "EU AQI";
            case WeatherOverlay.EARTHQUAKE:
                return "M · km";
            case WeatherOverlay.VOLCANO:
            case WeatherOverlay.WILDFIRE:
            case WeatherOverlay.FLOOD:
            case WeatherOverlay.CYCLONE:
                return "alert";
            default:
                return "";
        }
    }

    public static String overlayFormatTick(WeatherOverlay.Layer layer, double value, Prefs prefs) {
        if (layer == null || Double.isNaN(value)) return "";
        switch (layer.id) {
            case WeatherOverlay.TEMP:
            case WeatherOverlay.FEELS:
            case WeatherOverlay.DEW:
                return Math.round(toDisplayTemp(value, prefs.isCelsius())) + "°";
            case WeatherOverlay.RAIN:
                return "in".equals(prefs.precipUnit())
                        ? fmt1(value * MM_TO_IN) : fmt1(value);
            case WeatherOverlay.SNOW:
                return "in".equals(prefs.precipUnit())
                        ? fmt1(value * CM_TO_IN) : fmt1(value);
            case WeatherOverlay.WIND:
            case WeatherOverlay.GUSTS: {
                String u = prefs.windUnit();
                if ("mph".equals(u)) return String.valueOf(Math.round(value * KMH_TO_MPH));
                if ("ms".equals(u)) return fmt1(value * KMH_TO_MS);
                return String.valueOf(Math.round(value));
            }
            case WeatherOverlay.PRESSURE: {
                String u = prefs.pressureUnit();
                if ("inhg".equals(u)) return String.format(Locale.US, "%.1f", value * HPA_TO_INHG);
                if ("mmhg".equals(u)) return String.valueOf(Math.round(value * HPA_TO_MMHG));
                return String.valueOf(Math.round(value));
            }
            case WeatherOverlay.VISIBILITY:
                return fmt1(useMiles(prefs) ? value * KM_TO_MI : value);
            case WeatherOverlay.UV:
                return value >= 10 ? String.valueOf(Math.round(value)) : fmt1(value);
            case WeatherOverlay.EARTHQUAKE:
                return fmt1(value);
            case WeatherOverlay.VOLCANO:
            case WeatherOverlay.WILDFIRE:
            case WeatherOverlay.FLOOD:
            case WeatherOverlay.CYCLONE:
                return value < 1.5 ? "Green" : (value < 2.5 ? "Orange" : "Red");
            default:
                return String.valueOf(Math.round(value));
        }
    }

    /** Fast 1-decimal formatter without Formatter regex overhead (hot on map zoom >= 8.5). */
    public static String fmt1(double v) {
        long scaled = Math.round(v * 10.0);
        if (scaled == 0) return "0.0";
        StringBuilder sb = new StringBuilder(8);
        if (scaled < 0) {
            sb.append('-');
            scaled = -scaled;
        }
        sb.append(scaled / 10).append('.').append(scaled % 10);
        return sb.toString();
    }
}
