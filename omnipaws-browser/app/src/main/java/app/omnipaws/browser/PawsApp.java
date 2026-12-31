package app.omnipaws.browser;

import android.app.Application;
import android.webkit.WebView;
import java.io.IOException;

/** Called in every process before any Activity or WebView provider access. */
public final class PawsApp extends Application {
    private Spaces.Entry configured;
    private Spaces spaces;

    @Override public void onCreate() {
        super.onCreate();
        spaces = new Spaces(getNoBackupFilesDir());
        int slot = Spaces.processSlot(getPackageName(), getProcessName());
        if (slot != 0) {
            try {
                java.util.List<Spaces.Entry> entries = spaces.list();
                if (slot <= entries.size()) {
                    Spaces.Entry entry = entries.get(slot - 1);
                    WebView.setDataDirectorySuffix(entry.suffix());
                    configured = entry;
                    return;
                }
            } catch (IOException | RuntimeException rejected) {
                // Never continue in a shared or default directory.
            }
        }
        WebView.disableWebView();
    }

    Spaces registry() { return spaces; }

    Spaces.Lease accept(int slot, String ticket) throws IOException {
        if (configured == null || configured.slot != slot) return null;
        Spaces.Lease lease = spaces.active(slot);
        return lease != null && configured.same(lease.entry) && lease.ticket.equals(ticket) ? lease : null;
    }
}
