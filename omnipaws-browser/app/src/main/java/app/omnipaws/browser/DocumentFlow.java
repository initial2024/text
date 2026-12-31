package app.omnipaws.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient.FileChooserParams;
import java.io.*;
import java.net.CookieHandler;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;

/** One user-confirmed action per page. No storage permission or persisted URI grants. */
final class DocumentFlow {
    private final BrowserActivity activity;
    private final Ui ui;
    private final PageGate gate;
    private Prompt pending;
    private volatile Export running;
    private AlertDialog confirmation;

    DocumentFlow(BrowserActivity activity, Ui ui, PageGate gate) {
        this.activity = activity;
        this.ui = ui;
        this.gate = gate;
    }

    private static final class Prompt {
        final String page, download;
        final long stamp;
        final int code;
        final ValueCallback<Uri[]> upload;
        final ExportOutcome outcome;
        Prompt(String page, long stamp, int code, ValueCallback<Uri[]> upload, String download) {
            this.page = page;
            this.stamp = stamp;
            this.code = code;
            this.upload = upload;
            this.download = download;
            this.outcome = download == null ? null : new ExportOutcome();
        }
    }

    boolean busy() { return pending != null || running != null; }

    void pause() {
        // The system picker pauses us. Only an explicitly launched request may survive that pause.
        if (pending != null && !gate.launched(pending.code)) cancel();
    }

    void cancel() {
        AlertDialog dialog = confirmation;
        confirmation = null;
        if (dialog != null) dialog.dismiss();
        Prompt p = pending;
        if (p != null) {
            reject(p);
            if (p.outcome != null) notice(p.outcome.cancel());
        }
        Export task = running;
        if (task != null) notice(task.p.outcome.cancel());
    }

    private void notice(String feedback) {
        // No names, URLs or path details in a notification that can survive a space switch.
        if (feedback != null) ui.notice(feedback);
    }

    private void reject(Prompt p) {
        if (pending != p) return;
        pending = null;
        gate.take(p.code, p.stamp, p.page);
        if (p.upload != null) {
            try { p.upload.onReceiveValue(null); } catch (RuntimeException gone) { /* The page may be destroyed. */ }
        }
    }

    void upload(ValueCallback<Uri[]> callback, FileChooserParams params) {
        if (params == null || params.isCaptureEnabled() || params.getMode() != FileChooserParams.MODE_OPEN) {
            callback.onReceiveValue(null);
            ui.notice("仅支持通过系统文件选择器选择单个文件");
            return;
        }
        ask(callback, null);
    }

    void download(String url, long size) {
        if (size > WebPolicy.MAX_BYTES || !WebPolicy.sameOrigin(activity.page(), url)) {
            ui.notice("仅支持当前站点的 HTTPS 文件，最大 32 MiB");
            return;
        }
        ask(null, url);
    }

    private void ask(ValueCallback<Uri[]> callback, String download) {
        String page = activity.page();
        long stamp = gate.stamp();
        int code = activity.toolsAvailable()
                ? gate.reserve(stamp, page) : 0;
        if (code == 0) {
            if (callback != null) callback.onReceiveValue(null);
            ui.notice("请等页面稳定或上次操作结束");
            return;
        }
        Prompt p = new Prompt(page, stamp, code, callback, download);
        pending = p;
        String site = WebPolicy.origin(page);
        boolean upload = callback != null;
        confirmation = new AlertDialog.Builder(activity)
                .setTitle(upload ? "允许选择文件？" : "保存公开文件？")
                .setMessage(upload ? "当前顶层网页 " + site +
                        " 可能包含第三方框架。选中的文件会交给请求方，请确认信任该页面。"
                        : "从 " + site + " 单独请求文件，不携带登录信息，不跟随重定向。最大 32 MiB。")
                .setNegativeButton("取消", (d, i) -> reject(p))
                .setOnCancelListener(d -> reject(p))
                .setPositiveButton("继续", (d, i) -> {
                    if (!live(p) || !activity.interactive()) { reject(p); return; }
                    if (!gate.launch(code, stamp, page)) return;
                    Intent choose = new Intent(upload ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType(upload ? "*/*" : "application/octet-stream");
                    if (!upload) choose.putExtra(Intent.EXTRA_TITLE, "OmniPaws-download");
                    try {
                        activity.startActivityForResult(choose, code);
                        if (p.outcome != null) p.outcome.pickerLaunched();
                    }
                    catch (RuntimeException unavailable) { reject(p); ui.notice("系统文件选择器不可用"); }
                }).show();
        confirmation.setOnDismissListener(d -> { if (confirmation == d) confirmation = null; });
    }

    private boolean live(Prompt p) {
        return pending == p && gate.owns(p.stamp, activity.page()) && activity.canTransfer();
    }

    void result(int code, int result, Intent data) {
        Prompt p = pending;
        if (p == null || !gate.launched(code) || p.code != code) return;
        Uri uri = data == null ? null : data.getData();
        boolean valid = false;
        try {
            int permission = p.upload != null ? Intent.FLAG_GRANT_READ_URI_PERMISSION : Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            valid = result == Activity.RESULT_OK && uri != null && "content".equals(uri.getScheme()) &&
                    uri.getUserInfo() == null && data.getClipData() == null && (data.getFlags() & permission) != 0 &&
                    DocumentsContract.isDocumentUri(activity, uri) && live(p) && gate.returned(code, p.stamp, p.page);
        } catch (RuntimeException unavailable) { /* Reject unsolicited or malformed provider results. */ }
        if (!valid) {
            reject(p);
            // RESULT_OK may already have created a target document even though ownership expired.
            if (result == Activity.RESULT_OK && p.outcome != null) notice(p.outcome.cancel());
            return;
        }
        pending = null;
        if (p.upload != null) {
            try { p.upload.onReceiveValue(new Uri[]{uri}); }
            catch (RuntimeException gone) { ui.notice("页面已关闭，未能确认选中的文件已交付"); }
            return;
        }
        Export task = new Export(p, uri);
        running = task;
        try { new Thread(task, "paws-user-export").start(); }
        catch (RuntimeException unavailable) {
            running = null;
            notice(p.outcome.finish(false));
        }
    }

    private final class Export implements Runnable {
        final Prompt p;
        final Uri destination;
        Export(Prompt prompt, Uri destination) { this.p = prompt; this.destination = destination; }

        boolean valid() {
            return !p.outcome.cancelled() && running == this && gate.owns(p.stamp, p.page) && activity.owner();
        }

        @Override public void run() {
            HttpsURLConnection connection = null;
            boolean success = false;
            try {
                if (!valid() || !WebPolicy.sameOrigin(p.page, p.download) || CookieHandler.getDefault() != null) return;
                connection = (HttpsURLConnection)new URL(p.download).openConnection();
                connection.setConnectTimeout(12000);
                connection.setReadTimeout(15000);
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (!valid() || connection.getResponseCode() != 200 || !valid()) return;
                long expected = connection.getContentLengthLong();
                if (expected > WebPolicy.MAX_BYTES) return;
                try (InputStream in = connection.getInputStream()) {
                    if (!valid()) return;
                    try (OutputStream out = activity.getContentResolver().openOutputStream(destination, "w")) {
                        if (out == null) return;
                        WebPolicy.copy(in, out, expected, this::valid);
                    }
                }
                success = valid();
            } catch (IOException | RuntimeException failed) {
                // The user owns the destination. Never delete it or automatically retry.
            } finally {
                try { if (connection != null) connection.disconnect(); }
                catch (RuntimeException cleanup) { success = false; }
                final boolean done = success;
                activity.runOnUiThread(() -> {
                    if (running != this) return;
                    running = null;
                    String feedback = p.outcome.finish(done);
                    // A failure leaves a user-owned document behind; the generic warning
                    // must not be lost when the old page is no longer active.
                    if (!done || activity.owner()) notice(feedback);
                });
            }
        }
    }
}
