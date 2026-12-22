package com.manyeeter.weatherapp;

/** Maps WMO weather codes and derived values to display text. */
public final class WeatherCodes {
    private WeatherCodes() {}

    /** Minimal monochrome icon for a WMO weather code. */
    public static int icon(int code) {
        if (code == 0) return R.drawable.ic_weather_clear;
        if (code == 1 || code == 2) return R.drawable.ic_weather_partly;
        if (code == 3) return R.drawable.ic_weather_cloudy;
        if (code == 45 || code == 48) return R.drawable.ic_weather_fog;
        if (code >= 51 && code <= 57) return R.drawable.ic_weather_drizzle;
        if (code >= 61 && code <= 67) return R.drawable.ic_weather_rain;
        if (code >= 71 && code <= 77) return R.drawable.ic_weather_snow;
        if (code >= 80 && code <= 82) return R.drawable.ic_weather_rain;
        if (code >= 85 && code <= 86) return R.drawable.ic_weather_snow;
        if (code >= 95) return R.drawable.ic_weather_storm;
        return R.drawable.ic_weather_unknown;
    }

    public static String description(int code) {
        switch (code) {
            case 0: return "Clear sky";
            case 1: return "Mainly clear";
            case 2: return "Partly cloudy";
            case 3: return "Overcast";
            case 45: return "Fog";
            case 48: return "Rime fog";
            case 51: return "Light drizzle";
            case 53: return "Drizzle";
            case 55: return "Dense drizzle";
            case 56: case 57: return "Freezing drizzle";
            case 61: return "Light rain";
            case 63: return "Rain";
            case 65: return "Heavy rain";
            case 66: case 67: return "Freezing rain";
            case 71: return "Light snow";
            case 73: return "Snow";
            case 75: return "Heavy snow";
            case 77: return "Snow grains";
            case 80: return "Light rain showers";
            case 81: return "Rain showers";
            case 82: return "Violent rain showers";
            case 85: return "Light snow showers";
            case 86: return "Heavy snow showers";
            case 95: return "Thunderstorm";
            case 96: case 99: return "Thunderstorm with hail";
            default: return "Unknown";
        }
    }

    /** Background theme key for a code and day/night flag. */
    public static String backgroundType(int code, boolean isDay) {
        if (code == 0) return isDay ? "clear_day" : "clear_night";
        if (code == 1 || code == 2) return isDay ? "partly_day" : "clear_night";
        if (code == 3) return "cloudy";
        if (code == 45 || code == 48) return "fog";
        if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82)) return "rain";
        if ((code >= 71 && code <= 77) || (code >= 85 && code <= 86)) return "snow";
        if (code >= 95) return "storm";
        return "cloudy";
    }

    private static final String[] COMPASS_DIRS = {
            "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
            "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"
    };

    public static String compass(int degrees) {
        return COMPASS_DIRS[(int) Math.round(((degrees % 360 + 360) % 360) / 22.5) % 16];
    }

    public static String uvCategory(double uv) {
        if (uv < 3) return "Low";
        if (uv < 6) return "Moderate";
        if (uv < 8) return "High";
        if (uv < 11) return "Very high";
        return "Extreme";
    }

    /** Category for the European AQI (0-100+ scale). */
    public static String aqiCategory(double aqi) {
        if (aqi <= 20) return "Good";
        if (aqi <= 40) return "Fair";
        if (aqi <= 60) return "Moderate";
        if (aqi <= 80) return "Poor";
        if (aqi <= 100) return "Very poor";
        return "Extremely poor";
    }

    /** Moon phase fraction from Open-Meteo: 0 = new moon, 0.5 = full moon. */
    public static double moonCycle(double phase) {
        double p = phase - Math.floor(phase);
        return p < 0 ? p + 1 : p;
    }

    public static String moonPhaseName(double phase) {
        double p = moonCycle(phase);
        if (p < 0.03 || p >= 0.97) return "New moon";
        if (p < 0.22) return "Waxing crescent";
        if (p < 0.28) return "First quarter";
        if (p < 0.47) return "Waxing gibbous";
        if (p < 0.53) return "Full moon";
        if (p < 0.72) return "Waning gibbous";
        if (p < 0.78) return "Last quarter";
        return "Waning crescent";
    }

    /** Illuminated part of the moon disk, 0..1. */
    public static double moonIllumination(double phase) {
        return (1 - Math.cos(2 * Math.PI * moonCycle(phase))) / 2;
    }
}
