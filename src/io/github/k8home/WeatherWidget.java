package io.github.k8home;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

public final class WeatherWidget extends SplitWidget {
    private StockWeather weather;
    private ClimateController climate;
    private ClimateController.Listener climateListener;
    private String lastSig;

    @Override String page() { return "weather"; }
    @Override boolean useJpeg() { return true; }
    @Override boolean drawOnlyWhenChanged() { return true; }
    @Override boolean allowInstantCache() { return true; }

    @Override void startData() {
        Runnable refresh = new Runnable() {
            @Override public void run() { ui.post(new Runnable() {
                @Override public void run() { update(); }
            }); }
        };
        weather = new StockWeather(this, refresh);
        climate = ClimateController.get(this);
        climateListener = new ClimateController.Listener() {
            @Override public void onClimateState(ClimateState state) { update(); }
        };
        weather.start();
        climate.subscribe(ClimateController.SCOPE_WEATHER, climateListener);
        update();
    }

    private void update() {
        if (weather != null && climate != null) {
            String w = weather.snapshot().toString();
            String c = climate.latest().toClimateJson().toString();
            String sig = w + "\0" + c;
            if (sig.equals(lastSig)) return;
            lastSig = sig;
            js("weather(" + quote(w) + "," + quote(c) + ")");
        }
    }

    @Override void stopData() {
        if (weather != null) weather.stop();
        if (climate != null && climateListener != null) climate.unsubscribe(climateListener);
        weather = null;
        climate = null;
        climateListener = null;
        lastSig = null;
    }

    @Override void configure(RemoteViews views, int imageId) {
        Intent intent = new Intent(this, Open.class);
        views.setOnClickPendingIntent(imageId, PendingIntent.getBroadcast(this, 0, intent, 0));
    }

    public static final class Open extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            StockApps.openWeather(context);
        }
    }
}
