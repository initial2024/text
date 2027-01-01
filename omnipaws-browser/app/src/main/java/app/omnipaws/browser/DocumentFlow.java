package app.omnipaws.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Process;
import android.provider.DocumentsContract;
import android.view.WindowManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient.FileChooserParams;
import java.io.*;
import java.net.CookieHandler;
import java.net.URL;
import java.text.DateFormat;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

/** One user-confirmed action per space and page. No storage permission or persisted URI grants. */
final class DocumentFlow {
    private final BrowserActivity activity;
    private final Ui ui;
    private final PageGate gate;
    private final DownloadStore store;
    private final int slot;
    private Prompt pending;
    private volatile Export running;
    private AlertDialog confirmation;

    DocumentFlow(BrowserActivity activity, Ui ui, PageGate gate, Spaces registry, Spaces.Lease lease) {
        this.activity = activity;
        this.ui = ui;
        this.gate = gate;
        store = new DownloadStore(activity.getNoBackupFilesDir(), activity::getCacheDir, registry, lease);
        slot = lease.entry.slot;
    }

    private static final class Prompt {
        final String page, download;
        final long stamp;
        final int code;
        final ValueCallback<Uri[]> upload;
        final ExportOutcome outcome;
        final DownloadStore.Item file;
        final boolean multiple;
        boolean launched;
        Uri[] picked;
        Prompt(String page, long stamp, int code, ValueCallback<Uri[]> upload, String download,
               DownloadStore.Item file, boolean multiple) {
            this.page = page;
            this.stamp = stamp;
            this.code = code;
            this.upload = upload;
            this.download = download;
            this.file = file;
            this.multiple = multiple;
            this.outcome = upload == null ? new ExportOutcome() : null;
        }
    }

    boolean busy() { return pending != null || running != null || confirmation != null; }

    void pause() {
        // Only the OS picker itself may pause a pending action. Never keep returned URIs over another pause.
        if (pending == null || !pending.launched || pending.picked != null) cancel();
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
        if (task != null) {
            synchronized (gate) { notice(task.p.outcome.cancel()); }
        }
    }

    private void notice(String feedback) {
        if (feedback != null) ui.notice(feedback);
    }

    private void reject(Prompt p) {
        if (pending != p) return;
        pending = null;
        p.picked = null;
        if (p.file == null) gate.take(p.code, p.stamp, p.page);
        if (p.upload != null) {
            try { p.upload.onReceiveValue(null); } catch (RuntimeException gone) { /* page closed */ }
        }
    }

    void upload(ValueCallback<Uri[]> callback, FileChooserParams params) {
        if (params == null || params.isCaptureEnabled() ||
                (params.getMode() != FileChooserParams.MODE_OPEN &&
                        params.getMode() != FileChooserParams.MODE_OPEN_MULTIPLE)) {
            callback.onReceiveValue(null);
            ui.notice("请从系统选择器选择已有文件，不支持直接拍摄或选择目录");
            return;
        }
        ask(callback, null, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE,
                UploadPolicy.types(params.getAcceptTypes()));
    }

    void download(String url, long size) {
        if (size > WebPolicy.MAX_BYTES || !WebPolicy.sameOrigin(activity.page(), url)) {
            ui.notice("仅支持当前站点的 HTTPS 文件，最大 32 MiB");
            return;
        }
        ask(null, url, false, null);
    }

    private void ask(ValueCallback<Uri[]> callback, String download, boolean multiple, String[] types) {
        String page = activity.page();
        long stamp = gate.stamp();
        int code = activity.toolsAvailable() ? gate.reserve(stamp, page) : 0;
        if (code == 0) {
            if (callback != null) callback.onReceiveValue(null);
            ui.notice("请等页面稳定或上次操作结束");
            return;
        }
        Prompt p = new Prompt(page, stamp, code, callback, download, null, multiple);
        pending = p;
        String site = WebPolicy.origin(page);
        boolean upload = callback != null;
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(upload ? "允许选择文件或照片？" : "保存公开文件？")
                .setMessage(upload ? "当前顶层网页 " + site +
                        " 可能包含第三方框架。选中的文件会交给请求方，请确认信任该页面。" +
                        (multiple ? "最多选择 10 个文件。" : "只选一个文件。")
                        : "从 " + site + " 单独请求文件，不携带登录信息，不跟随重定向。最大 32 MiB。" +
                          "存入账号 " + slot + " 的下载空间后，可从工具中手动导出。")
                .setNegativeButton("取消", (d, i) -> reject(p))
                .setOnCancelListener(d -> reject(p))
                .setPositiveButton(upload ? "选择" : "另存为…", (d, i) -> launch(p, types));
        if (!upload) builder.setNeutralButton("存入下载空间", (d, i) -> {
            if (!live(p) || !activity.interactive() || !gate.take(code, stamp, page)) { reject(p); return; }
            pending = null;
            start(p, null);
        });
        show(builder);
    }

    private void show(AlertDialog.Builder builder) {
        AlertDialog dialog = builder.create();
        confirmation = dialog;
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d -> { if (confirmation == d) confirmation = null; });
        dialog.show();
    }

    void library() {
        if (running != null) {
            Export current = running;
            show(new AlertDialog.Builder(activity).setTitle("文件传输中")
                    .setNegativeButton("继续传输", null).setPositiveButton("取消传输", (d, i) -> {
                        if (running == current) cancel();
                    }));
            return;
        }
        if (busy() || !activity.noteAllowed()) { ui.notice("请先结束当前操作"); return; }
        List<DownloadStore.Item> rows;
        long stamp = gate.stamp();
        try { rows = store.list(); }
        catch (IOException | RuntimeException failure) { ui.notice("下载空间不可用"); return; }
        if (!activity.owner() || stamp != gate.stamp()) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle("账号 " + slot + " · 下载空间").setNegativeButton("关闭", null);
        if (rows.isEmpty()) {
            builder.setMessage("尚无私有下载。网页下载时请选「存入下载空间」。另存到系统的文件不在这里。");
        } else {
            String[] names = new String[rows.size()];
            DateFormat clock = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM);
            for (int i = 0; i < names.length; i++) {
                DownloadStore.Item f = rows.get(i);
                names[i] = f.title() + " · 导出…\n" + clock.format(new Date(f.time)) + " · " + f.size + " B";
            }
            builder.setItems(names, (d, i) -> {
                if (d != confirmation || !activity.locallyForeground() || !activity.owner()) return;
                int code = gate.localCode(stamp);
                if (code == 0 || pending != null || running != null) { ui.notice("操作已失效"); return; }
                Prompt p = new Prompt(null, stamp, code, null, null, rows.get(i), false);
                pending = p;
                launch(p, null);
            });
        }
        show(builder);
    }

    private void launch(Prompt p, String[] types) {
        if (!live(p) || !activity.locallyForeground() || p.launched ||
                (p.file == null && !gate.launch(p.code, p.stamp, p.page))) { reject(p); return; }
        Intent choose = new Intent(p.upload != null ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE);
        if (p.upload != null) {
            choose.setType(types.length == 1 ? types[0] : "*/*");
            if (types.length > 1) choose.putExtra(Intent.EXTRA_MIME_TYPES, types);
            if (p.multiple) choose.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        } else {
            choose.setType("application/octet-stream")
                    .putExtra(Intent.EXTRA_TITLE, p.file == null ? "OmniPaws-download" : p.file.title());
        }
        try {
            p.launched = true;
            activity.startActivityForResult(choose, p.code);
            if (p.outcome != null) p.outcome.pickerLaunched();
        } catch (RuntimeException unavailable) { reject(p); ui.notice("系统文件选择器不可用"); }
    }

    private boolean live(Prompt p) {
        if (pending != p || activity.isFinishing()) return false;
        return p.file == null ? gate.owns(p.stamp, activity.page()) && activity.canTransfer()
                : gate.stamp() == p.stamp && activity.owner();
    }

    private boolean granted(Uri uri, int mode) {
        return "content".equals(uri.getScheme()) && uri.getUserInfo() == null && uri.getFragment() == null &&
                DocumentsContract.isDocumentUri(activity, uri) && !DocumentsContract.isTreeUri(uri) &&
                activity.checkUriPermission(uri, Process.myPid(), Process.myUid(), mode) == PackageManager.PERMISSION_GRANTED;
    }

    private Uri[] selection(Prompt p, Intent data) {
        int mode = p.upload != null ? Intent.FLAG_GRANT_READ_URI_PERMISSION : Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if (data == null || (data.getFlags() & mode) == 0) return null;
        List<Uri> uris = new ArrayList<>();
        Uri single = data.getData();
        ClipData clip = data.getClipData();
        if (clip == null) uris.add(single);
        else {
            if (!p.multiple || single != null || clip.getItemCount() > UploadPolicy.LIMIT) return null;
            for (int i = 0; i < clip.getItemCount(); i++) {
                ClipData.Item item = clip.getItemAt(i);
                if (item.getIntent() != null) return null;
                uris.add(item.getUri());
            }
        }
        return UploadPolicy.selected(uris, p.multiple, uri -> granted(uri, mode)) ? uris.toArray(new Uri[0]) : null;
    }

    void result(int code, int result, Intent data) {
        Prompt p = pending;
        if (p == null || !p.launched || p.picked != null || p.code != code) return;
        try {
            if (result == Activity.RESULT_OK && live(p) && (p.file != null || gate.launched(code)))
                p.picked = selection(p, data);
        } catch (RuntimeException unavailable) { /* malformed or revoked grant */ }
        if (p.picked == null) {
            reject(p);
            if (result == Activity.RESULT_OK) {
                if (p.outcome != null) notice(p.outcome.cancel());
                else ui.notice("文件选择无效或授权已失效");
            }
            return;
        }
        resume();
    }

    // Android normally calls onActivityResult before onResume. Recheck everything at delivery.
    void resume() {
        Prompt p = pending;
        if (p == null || p.picked == null || !activity.locallyForeground()) return;
        Uri[] picked = p.picked;
        p.picked = null;
        boolean valid = false;
        try {
            int grant = p.upload == null ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : Intent.FLAG_GRANT_READ_URI_PERMISSION;
            valid = UploadPolicy.selected(Arrays.asList(picked), p.multiple, u -> granted(u, grant))
                    && live(p) && (p.file != null || gate.returned(p.code, p.stamp, p.page));
        } catch (RuntimeException unavailable) { /* deny stale grants */ }
        if (!valid) { cancel(); return; }
        pending = null;
        if (p.upload != null) {
            try { p.upload.onReceiveValue(activity.owner() ? picked : null); }
            catch (RuntimeException gone) { ui.notice("未能确认选中的文件已交付"); }
        } else start(p, picked[0]);
    }

    private void start(Prompt p, Uri destination) {
        Export task = new Export(p, destination);
        running = task;
        try { new Thread(task, "paws-user-export").start(); }
        catch (RuntimeException unavailable) {
            running = null;
            notice(destination == null ? "无法保存私有文件" : p.outcome.finish(false));
        }
    }

    private final class Export implements Runnable {
        final Prompt p;
        final Uri destination;
        Export(Prompt prompt, Uri destination) { this.p = prompt; this.destination = destination; }

        boolean local() {
            return !p.outcome.cancelled() && running == this &&
                    (p.file == null ? gate.owns(p.stamp, p.page) : gate.stamp() == p.stamp);
        }

        boolean valid() { return local() && activity.owner(); }

        private OutputStream open() throws IOException {
            if (!valid() || !granted(destination, Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                throw new IOException("expired destination");
            OutputStream out = activity.getContentResolver().openOutputStream(destination, "w");
            if (out == null) throw new IOException("unavailable");
            return out;
        }

        @Override public void run() {
            HttpsURLConnection connection = null;
            boolean success = false;
            try {
                if (p.file != null) {
                    try (OutputStream out = open()) { store.export(p.file, out, this::local); }
                    success = valid();
                    return;
                }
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
                    if (destination == null) store.save(in, expected, this::local, gate);
                    else try (OutputStream out = open()) { WebPolicy.copy(in, out, expected, this::valid); }
                }
                success = valid();
            } catch (IOException | RuntimeException failed) {
                // The user owns any destination document. Never delete or retry it.
            } finally {
                try { if (connection != null) connection.disconnect(); }
                catch (RuntimeException cleanup) { success = false; }
                final boolean done = success;
                activity.runOnUiThread(() -> {
                    if (running != this) return;
                    running = null;
                    if (destination == null) {
                        if (activity.owner()) notice(done ? "已存入当前下载空间" : "保存已中断，请核对下载空间");
                    } else if (!done || activity.owner()) notice(p.outcome.finish(done));
                });
            }
        }
    }
}
