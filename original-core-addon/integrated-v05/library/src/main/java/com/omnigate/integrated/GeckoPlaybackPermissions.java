package com.omnigate.integrated;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.lang.reflect.Proxy;
import java.util.IdentityHashMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import static com.omnigate.integrated.SitePlaybackPolicy.Kind;
import static com.omnigate.integrated.SitePlaybackPolicy.Scope;

/** Native UI for the two site autoplay permissions, not Android or media capture. */
final class GeckoPlaybackPermissions {
    private static final String GV = "org.mozilla.geckoview.";
    private static final String PERMISSION = GV + "GeckoSession$PermissionDelegate";
    private static final String CONTENT = PERMISSION + "$ContentPermission";
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final Map<Object, Prompt> prompts = new IdentityHashMap<>();
    // UI-thread barrier from explicit confirmation through the read-back.
    private static final Map<Scope,Object> revoking=new LinkedHashMap<>();
    private GeckoPlaybackPermissions() {}

    static Kind kind(int type) {
        try {
            Class<?> c = Class.forName(PERMISSION);
            if (type == c.getField("PERMISSION_AUTOPLAY_AUDIBLE").getInt(null)) return Kind.AUDIBLE;
            if (type == c.getField("PERMISSION_AUTOPLAY_INAUDIBLE").getInt(null)) return Kind.MUTED;
        } catch (Exception unavailable) { /* fail closed */ }
        return null;
    }

    static String name(Kind kind) {
        return kind == Kind.AUDIBLE ? "有声媒体自动播放" : "静音媒体自动播放";
    }

    @SuppressWarnings("unchecked")
    private static final class Engine {
        final Class<?> content = Class.forName(CONTENT);
        final int allow = content.getField("VALUE_ALLOW").getInt(null);
        final int deny = content.getField("VALUE_DENY").getInt(null);
        final int ask = content.getField("VALUE_PROMPT").getInt(null);
        Engine() throws Exception {}
        Scope scope(Object p, boolean privateMode) throws Exception {
            if (p == null || !content.isInstance(p) ||
                    content.getField("privateMode").getBoolean(p) != privateMode) return null;
            return Scope.of((String) content.getField("contextId").get(p),
                    (String) content.getField("uri").get(p), kind(content.getField("permission").getInt(p)));
        }
        boolean sameRequestOrigin(Object p, Scope scope) throws Exception {
            return SitePlaybackPolicy.samePrincipal(scope,
                    (String) content.getField("thirdPartyOrigin").get(p));
        }
        int value(Object p) throws Exception { return content.getField("value").getInt(p); }
        Object storage() throws Exception {
            Class<?> runtime = Class.forName(GV + "GeckoRuntime");
            java.lang.reflect.Method existing = runtime.getDeclaredMethod("getInstance");
            existing.setAccessible(true);
            Object active = existing.invoke(null);
            if (active == null) throw new IllegalStateException("gecko_runtime_not_ready");
            return runtime.getMethod("getStorageController").invoke(active);
        }
        // StorageController's two-argument overload is (String, boolean) and
        // reads the default context. Never retry without the immutable owner.
        Object getPermissions(Object storage, Scope scope) throws Exception {
            return storage.getClass().getMethod("getPermissions",
                    String.class, String.class, boolean.class)
                    .invoke(storage, scope.origin, scope.profile, false);
        }
        void clear(Object storage, Object permission) throws Exception {
            storage.getClass().getMethod("setPermission", content, int.class)
                    .invoke(storage, permission, ask);
        }
        void read(Object result, Consumer<List<?>> success, Runnable error) throws Exception {
            Class<?> listener = Class.forName(GV + "GeckoResult$Consumer");
            Object ok = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener},
                    (proxy, method, args) -> {
                        if ("accept".equals(method.getName())) UI.post(() -> {
                            if (args != null && args.length == 1 && args[0] instanceof List &&
                                    ((List<?>) args[0]).size() <= 4096)
                                success.accept((List<?>) args[0]);
                            else error.run();
                        });
                        return null;
                    });
            Object fail = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener},
                    (proxy, method, args) -> {
                        if ("accept".equals(method.getName())) UI.post(error);
                        return null;
                    });
            result.getClass().getMethod("accept", listener, listener).invoke(result, ok, fail);
        }
    }

    private static final class Request {
        final Object value, permission;
        Request(Object value, Object permission) { this.value = value; this.permission = permission; }
    }

    static final class Prompt {
        private final Activity activity;
        private final Object session;
        private final String profile;
        private final boolean guest;
        private final BooleanSupplier owns;
        private final Engine engine;
        private final SitePlaybackPolicy.Requests<Request> requests = new SitePlaybackPolicy.Requests<>();
        private Scope visible;
        private Object ticket;
        private Runnable timeout;
        private AlertDialog dialog;
        private Object firstPermission;
        private String pageOrigin;
        private boolean closed;
        private long pageRevision;
        private final long[] revocations=new long[Kind.values().length];

        Prompt(Activity activity, Object session, String profile, boolean guest, BooleanSupplier owns)
                throws Exception {
            this.activity = activity; this.session = session; this.profile = profile;
            this.guest = guest; this.owns = owns; this.engine = new Engine();
        }

        private boolean live() {
            return !closed && !activity.isFinishing() && !activity.isDestroyed() && owns.getAsBoolean();
        }

        Object request(Object permission) throws Exception {
            Object result = Class.forName(GV + "GeckoResult").getConstructor().newInstance();
            Scope scope = engine.scope(permission, guest);
            if (scope == null || !profile.equals(scope.profile) ||
                    !engine.sameRequestOrigin(permission, scope)) {
                finish(result, engine.deny);
                return result;
            }
            // Gecko calls PermissionDelegate on the UI thread.
            if (Looper.myLooper() != Looper.getMainLooper() || !live() ||
                    !scope.origin.equals(pageOrigin)) {
                finish(result, engine.ask);
                return result;
            }
            if (revoking.containsKey(scope)||!requests.add(scope, new Request(result, permission)))
                finish(result, engine.ask);
            else advance();
            return result;
        }

        private void advance() {
            if (ticket != null || closed) return;
            Scope scope = requests.next();
            if (scope == null) return;
            if (!live()) { cancel(); return; }
            visible = scope;
            Object token = new Object(); ticket = token;
            if (guest) { show(token, scope, false); return; }
            // Consult Gecko's own exact, existing record on reopening. No parallel
            // SQLite/preferences database, no time promises Gecko cannot enforce.
            Runnable fallback = () -> show(token, scope, true);
            timeout = fallback;
            UI.postDelayed(fallback, 1200);
            try {
                Object storage = engine.storage();
                Object result = engine.getPermissions(storage, scope);
                engine.read(result, list -> {
                    if (ticket != token || dialog != null) return;
                    try {
                        int choice = engine.ask;
                        for (Object p : list) {
                            if (!scope.equals(engine.scope(p, false)) ||
                                    !engine.sameRequestOrigin(p, scope)) continue;
                            int v = engine.value(p);
                            if (v != engine.allow && v != engine.deny) continue;
                            if (choice != engine.ask && choice != v) { fallback.run(); return; }
                            choice = v;
                        }
                        if (choice == engine.ask) show(token, scope, false);
                        else complete(token, choice);
                    } catch (Exception unsupported) { fallback.run(); }
                }, fallback);
            } catch (Exception unsupported) { fallback.run(); }
        }

        private void show(Object token, Scope scope, boolean readFailed) {
            if (ticket != token || dialog != null) return;
            if (timeout != null) { UI.removeCallbacks(timeout); timeout = null; }
            if (!live()) { cancel(); return; }
            // Peek at a still-pending live request for Gecko's optional shown notification.
            Request first = requests.first(scope);
            firstPermission = first == null ? null : first.permission;
            SitePlaybackPolicy.Duration duration = guest
                    ? SitePlaybackPolicy.Duration.PRIVATE_SESSION
                    : SitePlaybackPolicy.Duration.UNTIL_REVOKED;
            dialog = new AlertDialog.Builder(activity).setTitle(
                    scope.kind == Kind.AUDIBLE ? "允许有声自动播放？" : "允许静音自动播放？")
                    .setMessage(scope.origin + "\n" + name(scope.kind) + "\n\n" +
                            (guest ? "访客选择仅在这个私密空间有效。"
                                   : (readFailed ? "暂时无法核对已保存的选择，可能会再次询问。"
                                           : "只记住此网站和此账号空间的选择。") +
                                     "有声和静音自动播放分别设置。") +
                            "\n不会开启相机、麦克风或 Android 系统权限。")
                    .setPositiveButton(guest ? "仅此访客允许" : "允许并记住",
                            (d,w) -> choose(token, duration, engine.allow))
                    .setNeutralButton(guest ? "本次访客拒绝" : "拒绝并记住",
                            (d,w) -> choose(token, duration, engine.deny))
                    .setNegativeButton("不记住", (d,w) -> complete(token, engine.ask))
                    .setOnCancelListener(d -> complete(token, engine.ask)).show();
            if (firstPermission != null) {
                try { firstPermission.getClass().getMethod("notifyShown").invoke(firstPermission); }
                catch (Exception older) { /* optional on original Gecko */ }
                firstPermission = null;
            }
        }

        private void choose(Object token, SitePlaybackPolicy.Duration duration, int value) {
            complete(token, SitePlaybackPolicy.mayRemember(guest, duration) ? value : engine.ask);
        }

        private void complete(Object token, int decision) {
            if (ticket != token) return;
            Scope scope=visible;
            long page=pageRevision;
            int kind=scope.kind.ordinal();
            long revision=revocations[kind];
            List<Request> waiting = requests.resolve(scope);
            dismiss();
            // Completing a GeckoResult can synchronously navigate, revoke or
            // replace this delegate before the next duplicate receives a reply.
            for (Request r : waiting) {
                boolean valid=live()&&page==pageRevision&&revision==revocations[kind]&&
                    scope.origin.equals(pageOrigin)&&!revoking.containsKey(scope);
                finish(r.value, valid ? decision : engine.ask);
            }
            UI.post(this::advance);
        }

        private void dismiss() {
            ticket = null; visible = null; firstPermission = null;
            if (timeout != null) { UI.removeCallbacks(timeout); timeout = null; }
            AlertDialog old = dialog; dialog = null;
            if (old != null && old.isShowing()) old.dismiss();
        }

        private void revokePending(Scope scope) {
            if(profile.equals(scope.profile)&&scope.origin.equals(pageOrigin))revocations[scope.kind.ordinal()]++;
            boolean wasVisible=scope.equals(visible);
            if(wasVisible)dismiss();
            for(Request r:requests.resolve(scope))finish(r.value,engine.ask);
            if(wasVisible)UI.post(this::advance);
        }

        private void cancel() {
            pageRevision++;
            dismiss();
            for (Request r : requests.cancelAll()) finish(r.value, engine.ask);
        }

        void rememberRegistration() {
            Prompt prior=prompts.put(session,this);
            if(prior!=null && prior!=this){prior.closed=true;prior.cancel();}
        }
    }

    static void pageChanged(Object session) { pageChanged(session, null); }

    static void pageChanged(Object session, String url) {
        Prompt p = prompts.get(session);
        if (p != null) {
            p.pageOrigin = SitePlaybackPolicy.origin(url);
            p.cancel();
        }
    }

    static void pageCommitted(Object session, String url) {
        Prompt p = prompts.get(session);
        if (p == null) return;
        String next = SitePlaybackPolicy.origin(url);
        if (!java.util.Objects.equals(p.pageOrigin,next)) {
            p.pageOrigin = next;
            p.cancel();
        }
    }

    static void close(Object session) {
        Prompt p = prompts.remove(session);
        if (p != null) { p.closed = true; p.cancel(); }
    }

    private static void finish(Object result, int value) {
        try { result.getClass().getMethod("complete", Object.class).invoke(result, value); }
        catch (Exception ignored) { /* old/closed Gecko request */ }
    }

    private static boolean owns(Activity a, String provider, int slot, String id) {
        try {
            return !a.isFinishing() && !a.isDestroyed() &&
                    id.equals(AccountBrowserStore.savedContextId(a, provider, slot));
        } catch (RuntimeException invalid) { return false; }
    }

    static void showSitePermissions(Activity a, String provider, int slot) {
        try {
            String id = AccountBrowserStore.savedContextId(a, provider, slot);
            if (id == null) { toast(a, "此账号空间尚未打开，没有保存的网站权限"); return; }
            Engine e = new Engine();
            Object storage = e.storage();
            Object result = storage.getClass().getMethod("getAllPermissions").invoke(storage);
            e.read(result, list -> {
                if (!owns(a, provider, slot, id)) return;
                try {
                    Map<Scope, Integer> rows = new LinkedHashMap<>();
                    for (Object p : list) {
                        Scope scope = e.scope(p, false);
                        if (scope == null || !id.equals(scope.profile) || !e.sameRequestOrigin(p, scope)) continue;
                        int value = e.value(p);
                        if (value == e.allow || value == e.deny) rows.put(scope, value);
                    }
                    List<Scope> scopes = new ArrayList<>(rows.keySet());
                    scopes.sort(java.util.Comparator.comparing((Scope s) -> s.origin).thenComparing(s -> s.kind));
                    if (scopes.isEmpty()) { toast(a, "此空间没有已记住的自动播放权限"); return; }
                    String[] labels = new String[scopes.size()];
                    for (int i = 0; i < labels.length; i++) {
                        Scope s = scopes.get(i);
                        labels[i] = s.origin + "\n" + name(s.kind) +
                                (rows.get(s) == e.allow ? " · 已允许" : " · 已拒绝");
                    }
                    new AlertDialog.Builder(a).setTitle("当前账号空间 · 网站自动播放权限")
                            .setItems(labels, (d,n) -> confirmRevoke(a, provider, slot, scopes.get(n)))
                            .setNegativeButton("关闭", null).show();
                } catch (Exception error) { toast(a, "无法读取此空间的网站权限"); }
            }, () -> toast(a, "无法读取此空间的网站权限"));
        } catch (Exception error) { toast(a, "无法读取此空间的网站权限；请先打开该账号空间"); }
    }

    private static void confirmRevoke(Activity a, String provider, int slot, Scope scope) {
        new AlertDialog.Builder(a).setTitle("撤销这一项网站权限？")
                .setMessage(scope.origin + "\n" + name(scope.kind) +
                        "\n仅恢复该网站该权限为默认；不清 Cookie、登录或其他空间。"+
                        "\n不打断当前播放，下次载入网页时生效。Android 权限不变。")
                .setNegativeButton("取消", null).setPositiveButton("撤销",
                        (d,n) -> revoke(a, provider, slot, scope)).show();
    }

    private static void revoke(Activity a, String provider, int slot, Scope scope) {
        if (!owns(a, provider, slot, scope.profile)||revoking.containsKey(scope)) return;
        Object ticket=new Object();
        revoking.put(scope,ticket);
        for(Prompt p:new ArrayList<>(prompts.values()))p.revokePending(scope);
        Runnable timeout=()->{
            if(revoking.remove(scope,ticket)&&owns(a,provider,slot,scope.profile))
                toast(a,"撤销尚未确认，请重新查看此项");
        };
        UI.postDelayed(timeout,15000);
        Runnable done=()->{revoking.remove(scope,ticket);UI.removeCallbacks(timeout);};
        try {
            Engine e = new Engine();
            Object storage = e.storage();
            Object result = e.getPermissions(storage, scope);
            e.read(result, list -> {
                if(revoking.get(scope)!=ticket)return;
                if(!owns(a,provider,slot,scope.profile)){done.run();return;}
                try {
                    int updated = 0;
                    for (Object p : list) {
                        if (!scope.equals(e.scope(p, false)) || !e.sameRequestOrigin(p, scope) ||
                                e.value(p) == e.ask) continue;
                        if(!owns(a,provider,slot,scope.profile)){done.run();return;}
                        e.clear(storage, p); updated++;
                    }
                    if (updated == 0) { done.run();toast(a, "此项已恢复为默认"); return; }
                    // setPermission is asynchronous; re-read before claiming success.
                    Runnable pending = () -> {
                        if(revoking.get(scope)!=ticket)return;
                        done.run();
                        if (owns(a, provider, slot, scope.profile))
                            toast(a, "已提交撤销，暂未确认；请重新查看此项");
                    };
                    e.read(e.getPermissions(storage, scope), after -> {
                        if(revoking.get(scope)!=ticket)return;
                        if (!owns(a, provider, slot, scope.profile)){done.run();return;}
                        try {
                            for (Object p : after) {
                                if (scope.equals(e.scope(p, false)) && e.sameRequestOrigin(p, scope) &&
                                        e.value(p) != e.ask) { pending.run(); return; }
                            }
                            done.run();
                            toast(a, "已撤销，本空间登录未清除");
                        } catch (Exception unsupported) { pending.run(); }
                    }, pending);
                } catch (Exception error) { done.run();toast(a, "撤销未完成；未清除任何登录数据"); }
            }, () -> {
                if(revoking.get(scope)!=ticket)return;
                done.run();toast(a, "读取权限失败，未进行撤销");
            });
        } catch (Exception error) { done.run();toast(a, "无法提交撤销；未清除任何登录数据"); }
    }

    private static void toast(Activity a, String text) {
        if (!a.isFinishing() && !a.isDestroyed()) Toast.makeText(a, text, Toast.LENGTH_LONG).show();
    }
}
