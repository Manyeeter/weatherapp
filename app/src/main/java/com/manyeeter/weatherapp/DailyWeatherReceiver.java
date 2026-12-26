package com.manyeeter.weatherapp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Daily alarm receiver: loads today's forecast for the active place and posts the notification.
 * Also reschedules the alarm after a reboot or an app update.
 */
public class DailyWeatherReceiver extends BroadcastReceiver {

    private static final long FETCH_WAIT_MS = 6000L;

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent != null ? intent.getAction() : null;
        final Prefs prefs = new Prefs(context);
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            if (prefs.dailyNotification()) DailyWeatherNotifier.schedule(context);
            return;
        }
        if (!prefs.dailyNotification()) return;

        final PendingResult pending = goAsync();
        final Context app = context.getApplicationContext();
        AppCore.IO.execute(() -> {
            try {
                notifyDaily(app, prefs);
            } finally {
                pending.finish();
            }
        });
    }

    private static void notifyDaily(Context ctx, Prefs prefs) {
        WeatherData.Place place = targetPlace(prefs);
        if (place == null) return;

        WeatherData data = loadWeather(place, prefs);
        if (data == null) return;

        WeatherData.Day today = null;
        String todayStr = LocalDate.now().toString();
        for (WeatherData.Day d : data.days) {
            if (todayStr.equals(d.date)) { today = d; break; }
        }
        int code = today != null ? today.code : data.current.weatherCode;
        double high = today != null ? today.max : data.current.high;
        double low = today != null ? today.min : data.current.low;
        int rain = today != null ? today.precipProb : data.current.precipProbToday;

        boolean celsius = prefs.isCelsius();
        String desc = WeatherCodes.description(code);
        String hi = Units.deg(high, celsius);
        String lo = Units.deg(low, celsius);
        String text = rain > 0
                ? ctx.getString(R.string.notification_text_rain, desc, hi, lo, rain)
                : ctx.getString(R.string.notification_text, desc, hi, lo);
        DailyWeatherNotifier.show(ctx, Units.shortCityName(place.name), code, text);
    }

    /** Uses the last shown place, or the first saved place when there is no last place. */
    private static WeatherData.Place targetPlace(Prefs prefs) {
        WeatherData.Place place = prefs.lastPlace();
        if (place != null) return place;
        List<WeatherData.Place> saved = prefs.savedPlaces();
        return saved.isEmpty() ? null : saved.get(0);
    }

    /** Tries a fresh forecast first, then falls back to the memory or disk cache. */
    private static WeatherData loadWeather(WeatherData.Place place, Prefs prefs) {
        WeatherData data = null;
        Future<WeatherData> future = null;
        try {
            future = AppCore.IO.submit(() -> WeatherApi.fetchWeather(place));
            data = future.get(FETCH_WAIT_MS, TimeUnit.MILLISECONDS);
            prefs.saveCache(place, data);
        } catch (Exception e) {
            if (future != null) future.cancel(true);
        }
        if (data != null) return data;
        WeatherApi.CachedWeather mem = WeatherApi.getCachedWeather(place.key());
        if (mem != null) return mem.data;
        return prefs.readCache(place);
    }
}
