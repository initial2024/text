package app.omnipaws.browser;

import android.app.AlertDialog;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.storage.StorageManager;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;

/** One explicit native gesture; no polling, files, extra permission or retained Activity. */
final class ResourcePanel {
    private static final AtomicBoolean running = new AtomicBoolean();
    static boolean begin() { return running.compareAndSet(false, true); }
    static void end() { running.set(false); }

    static void measure(BrowserActivity host, AlertDialog panel) {
        Context app = host.getApplicationContext();
        WeakReference<BrowserActivity> owner = new WeakReference<>(host);
        WeakReference<AlertDialog> dialog = new WeakReference<>(panel);
        // Worker and posted callback capture only the app context, weak UI refs, and aggregate numbers.
        new Thread(() -> {
            try {
                int pss = -1;
                long appBytes = -1, dataBytes = -1, cacheBytes = -1;
                try {
                    Debug.MemoryInfo info = new Debug.MemoryInfo();
                    Debug.getMemoryInfo(info);
                    pss = info.getTotalPss();
                } catch (RuntimeException unavailable) { /* unknown */ }
                try {
                    StorageManager volumes = app.getSystemService(StorageManager.class);
                    StorageStatsManager stats = app.getSystemService(StorageStatsManager.class);
                    if (volumes != null && stats != null) {
                        StorageStats found = stats.queryStatsForUid(volumes.getUuidForPath(app.getDataDir()), Process.myUid());
                        if (found != null) {
                            appBytes = found.getAppBytes();
                            dataBytes = found.getDataBytes();
                            cacheBytes = found.getCacheBytes();
                        }
                    }
                } catch (IOException | RuntimeException unavailable) { /* unknown */ }
                String result = ResourceNumbers.describe(pss, appBytes, dataBytes, cacheBytes);
                new Handler(Looper.getMainLooper()).post(() -> {
                    BrowserActivity live = owner.get();
                    AlertDialog current = dialog.get();
                    if (live != null && current != null && live.resourcePanelCurrent(current)) current.setMessage(result);
                });
            } finally {
                end();
            }
        }, "paws-resource-read").start();
    }

    private ResourcePanel() {}
}
