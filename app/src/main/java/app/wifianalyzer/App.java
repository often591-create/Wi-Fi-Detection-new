package app.wifianalyzer;

import android.app.Application;
import app.wifianalyzer.core.Downloader;
import app.wifianalyzer.data.Db;
import app.wifianalyzer.data.LegacyImport;
import app.wifianalyzer.service.Notify;

public class App extends Application {
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(app.wifianalyzer.data.Lang.wrap(base));
    }

    @Override public void onCreate() {
        super.onCreate();
        app.wifianalyzer.data.CrashLog.install(this);
        Notify.channels(this);
        Downloader.agent = "WiFiAnalyzer/" + BuildConfig.VERSION_NAME;
        new Thread(() -> {
            Db.get(this).getWritableDatabase();
            LegacyImport.run(this);
        }, "startup").start();
    }
}
