package com.wubage.tvplayer;

import android.app.Application;

public class App extends Application {
    private static App instance;
    private static Settings settings;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        settings = new Settings(this);
    }

    public static App get() {
        return instance;
    }

    public static Settings settings() {
        return settings;
    }
}
