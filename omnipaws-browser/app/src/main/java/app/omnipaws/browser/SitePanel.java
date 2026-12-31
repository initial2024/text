package app.omnipaws.browser;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;

/** All engine callbacks and lifecycle notifications are serialized on the UI thread. */
final class SitePanel {
    private final BrowserActivity activity;
    private final Ui ui;
    private final SiteRules rules;
    private final PageGate gate;
    private final Spaces registry;
    private final Spaces.Lease lease;
    private boolean foreground;
    private AlertDialog dialog;
    private Pending pending;
    private final EnumSet<SiteRules.Kind> inUse = EnumSet.noneOf(SiteRules.Kind.class);

    private static final class Pending {
        final Object reference;
        final SiteRules.Prompt prompt;
        final Consumer<Boolean> answer;
        Pending(Object reference, SiteRules.Prompt prompt, Consumer<Boolean> answer) {
            this.reference = reference;
            this.prompt = prompt;
            this.answer = answer;
        }
    }

    SitePanel(BrowserActivity activity, Ui ui, PageGate gate, Spaces registry, Spaces.Lease lease) {
        this.activity = activity;
        this.ui = ui;
        this.gate = gate;
        this.registry = registry;
        this.lease = lease;
        rules = new SiteRules(activity.getNoBackupFilesDir(), lease.entry.id);
    }

    void resume() { foreground = true; }
    void pause() {
        foreground = false;
        cancel();
    }
    boolean busy() { return pending != null || dialog != null && dialog.isShowing(); }
    boolean sensitive() { return !inUse.isEmpty(); }

    void cancel() {
        Pending p = pending;
        pending = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
        if (p != null) p.answer.accept(false);
    }

    void withdrawn(Object ref) {
        if (pending != null && pending.reference == ref) {
            pending = null; // WebView already withdrew this callback.
            cancel();
        }
    }

    void media(PermissionRequest request) {
        EnumSet<SiteRules.Kind> kinds = EnumSet.noneOf(SiteRules.Kind.class);
        String[] requested = request.getResources();
        for (String resource : requested) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) kinds.add(SiteRules.Kind.CAMERA);
            else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) kinds.add(SiteRules.Kind.MICROPHONE);
            else { request.deny(); return; }
        }
        ask(request.getOrigin().toString(), kinds, request, ok -> {
            if (ok) request.grant(requested); else request.deny();
        });
    }

    void location(String origin, GeolocationPermissions.Callback callback) {
        ask(origin, EnumSet.of(SiteRules.Kind.LOCATION), this, ok -> callback.invoke(origin, ok, false));
    }

    private static String permission(SiteRules.Kind kind) {
        switch (kind) {
            case CAMERA: return Manifest.permission.CAMERA;
            case MICROPHONE: return Manifest.permission.RECORD_AUDIO;
            case LOCATION: return Manifest.permission.ACCESS_COARSE_LOCATION;
            default: throw new IllegalArgumentException();
        }
    }

    private static String label(SiteRules.Kind kind) {
        switch (kind) {
            case CAMERA: return "相机";
            case MICROPHONE: return "麦克风";
            case LOCATION: return "大致位置";
            default: throw new IllegalArgumentException();
        }
    }

    private boolean granted(Set<SiteRules.Kind> kinds) {
        for (SiteRules.Kind kind : kinds)
            if (activity.checkSelfPermission(permission(kind)) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    // Safe to evaluate with the local registry lease lock held: no nested Spaces read.
    private boolean localLive(SiteRules.Prompt p) {
        return foreground && activity.locallyInteractive() && gate.owns(p.generation, activity.page()) &&
                p.page.equals(activity.page());
    }

    private boolean live(SiteRules.Prompt p) {
        return localLive(p) && activity.owner();
    }

    private void ask(String origin, Set<SiteRules.Kind> kinds, Object reference, Consumer<Boolean> answer) {
        SiteRules.Prompt p;
        try { p = rules.ask(activity.page(), origin, kinds, gate.stamp()); }
        catch (IOException | RuntimeException failure) { answer.accept(false); return; }
        if (p == null || !live(p) || !activity.mayPrompt()) {
            answer.accept(false);
            return;
        }
        Pending action = new Pending(reference, p, answer);
        pending = action;
        List<String> names = new ArrayList<>();
        for (SiteRules.Kind kind : kinds) names.add(label(kind));
        String[] menu = {
            p.remembered ? "确认本次使用" : "仅允许这一次",
            "允许并记住，下次仍确认", "仅拒绝这一次", "记住拒绝"
        };
        dialog = new AlertDialog.Builder(activity)
                .setTitle(p.origin + "\n申请" + String.join("、", names) + "\n敏感授权页离开前台或导航时会关闭")
                .setItems(menu, (d, index) -> {
                    if (pending != action) return;
                    pending = null;
                    SiteRules.Choice choice = new SiteRules.Choice[]{SiteRules.Choice.ONCE,
                            SiteRules.Choice.REMEMBER, SiteRules.Choice.DENY, SiteRules.Choice.BLOCK}[index];
                    if (index < 2 && live(p) && !granted(kinds)) {
                        // System UI can outlive this document. Never replay its request.
                        answer.accept(false);
                        List<String> missing = new ArrayList<>();
                        for (SiteRules.Kind kind : kinds)
                            if (!granted(Collections.singleton(kind))) missing.add(permission(kind));
                        ui.notice("系统授权后，请在网页重新发起并确认请求");
                        if (!missing.isEmpty() && live(p)) {
                            try { activity.requestPermissions(missing.toArray(new String[0]), 72); }
                            catch (RuntimeException unavailable) { ui.notice("系统未能打开权限提示"); }
                        }
                        return;
                    }
                    boolean approved = false;
                    try {
                        approved = rules.decide(p, choice, registry, lease,
                                () -> localLive(p), () -> granted(kinds));
                    } catch (IOException | RuntimeException failure) { ui.notice("网站记录不可用，已拒绝"); }
                    // A valid persistent choice may precede a later switch. Do not
                    // deliver the old WebView callback if ownership has since expired.
                    if (approved && (!live(p) || !granted(kinds))) approved = false;
                    if (approved) inUse.addAll(kinds);
                    answer.accept(approved);
                }).setOnCancelListener(d -> { if (pending == action) cancel(); }).show();
        trackDialog();
    }

    private void trackDialog() {
        dialog.setOnDismissListener(d -> { if (dialog == d) dialog = null; });
    }

    void manage() {
        cancel();
        final Map<String, String> rows;
        try { rows = rules.list(); }
        catch (IOException | RuntimeException problem) { ui.notice("权限记录不可用，已停止授权"); return; }
        List<String> ids = new ArrayList<>(rows.keySet());
        List<String> labels = new ArrayList<>();
        for (String key : ids) {
            int sep = key.indexOf(' ');
            String title = label(SiteRules.Kind.valueOf(key.substring(0, sep)));
            labels.add(key.substring(sep + 1) + "\n" + title + " · " +
                    ("BLOCK".equals(rows.get(key)) ? "已拒绝" : "已许可，每次确认"));
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle("本空间网站权限");
        if (ids.isEmpty()) builder.setMessage("尚无记录。默认逐次询问，跨来源申请一律拒绝。系统授权后需重新请求。");
        else builder.setItems(labels.toArray(new String[0]), (d, index) -> {
            dialog = new AlertDialog.Builder(activity).setTitle("撤销并恢复询问？")
                    .setMessage(labels.get(index)).setNegativeButton("取消", null)
                    .setPositiveButton("撤销", (x, n) -> {
                        if (dialog != x || !foreground || !activity.locallyForeground() || !activity.owner()) return;
                        try {
                            rules.revoke(ids.get(index), registry, lease,
                                    () -> dialog == x && foreground && activity.locallyForeground());
                            ui.notice("已撤销网站记录");
                        } catch (IOException | RuntimeException failure) {
                            ui.notice("未能确认撤销，请重新检查");
                        }
                        if (sensitive()) activity.finish();
                    }).show();
            trackDialog();
        });
        if (sensitive()) builder.setNeutralButton("结束本次使用", (d, i) -> activity.finish());
        dialog = builder.setPositiveButton("关闭", null).show();
        trackDialog();
    }
}
