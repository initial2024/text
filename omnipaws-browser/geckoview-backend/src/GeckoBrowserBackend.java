package app.omnipaws.browser;

import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import java.io.IOException;
import java.util.List;
import java.util.ArrayList;
import java.util.Objects;
import java.util.function.Consumer;
import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebRequestError;
import org.mozilla.geckoview.WebResponse;

/**
 * Optional ordinary HTTPS source backend for a future native browser host.
 * Not in an active manifest or Gradle app source set; an optional host remains unregistered.
 * Do not run this with the synthetic GeckoCompileProbe or the existing WebView app.
 * A future host must handle lifecycle/visible view, secure window and user controls.
 */
final class GeckoBrowserBackend {
    interface Host {
        boolean foreground();
        // Engine reports only. Do not log/export URLs or treat page-stop as validated commit.
        void onState(GeckoBrowserState.Snapshot state);

        // Ask using native application UI and show both origins. Default denies.
        // May return asynchronously; no action is authorized without an explicit user choice.
        default void confirmNavigation(GeckoBrowserState.Question question, Consumer<Boolean> answer) {
            answer.accept(false);
        }

        // Close exactly the matching host confirmation after answer, cancellation or timeout.
        default void onNavigationEnded(GeckoBrowserState.Question question) {}

        // Explicit notice of a rejected request, NOT a permission-grant or OS request UI.
        // No permission in this backend is implemented until real device gates pass.
        default void onPermissionDenied(GeckoBrowserState.PermissionNotice notice) {}
        default void onUnsupported(String capability) {}
        default void onStartupStage(GeckoEntryState.Startup stage) {}
        // Return true only when the host has taken exclusive ownership of the actual response stream.
        default boolean onDownload(GeckoBrowserBackend source, GeckoDownloadGate.Offer offer,
                                   java.io.InputStream stream) { return false; }
        default void onLoadError(String attemptedOrigin) {}
        default void onClosed(boolean clean) {}
    }

    private static GeckoRuntime runtime;
    private static GeckoBrowserBackend processOwner;
    private static boolean processPoisoned;
    private final GeckoBrowserState state;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private GeckoBrowserState.Binding binding;
    private GeckoSession session;
    private GeckoView view;
    private Waiting waiting;

    private final class Waiting {
        final GeckoBrowserState.Binding binding;
        final GeckoSession session;
        final GeckoBrowserState.Question question;
        final GeckoResult<AllowOrDeny> result = new GeckoResult<>();
        final Runnable timeout = () -> finish(this, false);
        Waiting(GeckoBrowserState.Binding binding, GeckoSession session, GeckoBrowserState.Question question) {
            this.binding = binding;
            this.session = session;
            this.question = question;
        }
    }

    GeckoBrowserBackend(Spaces registry, Host host) {
        state = new GeckoBrowserState(registry);
        this.host = Objects.requireNonNull(host);
    }

    private static void uiThread() {
        if (Looper.myLooper() != Looper.getMainLooper())
            throw new IllegalStateException("Gecko backend requires UI thread");
    }

    private boolean foreground() {
        try { return host.foreground(); }
        catch (RuntimeException unavailable) { return false; }
    }

    private boolean bound(GeckoBrowserState.Binding chosen, GeckoSession observed) {
        return processOwner == this && binding == chosen && session == observed &&
                state.bound(chosen, observed);
    }

    private boolean live(GeckoBrowserState.Binding chosen, GeckoSession observed) {
        return bound(chosen, observed) && foreground() && state.live(chosen, observed);
    }

    private void startup(GeckoEntryState.Startup stage) {
        try { host.onStartupStage(stage); } catch (RuntimeException ignored) { /* diagnostic only */ }
    }

    GeckoView open(Context context, Spaces.Lease lease) throws IOException {
        uiThread();
        if (context == null || processPoisoned || processOwner != null || binding != null || !foreground())
            throw new IOException("engine not available to current host");
        Context app = context.getApplicationContext();
        if (app == null || !app.getPackageName().equals(Application.getProcessName()))
            throw new IOException("single-runtime backend requires the default process");

        GeckoBrowserState.Binding chosen = state.begin(lease);
        binding = chosen;
        processOwner = this;
        try {
            startup(GeckoEntryState.Startup.RUNTIME);
            if (runtime == null) runtime = GeckoRuntime.create(app);
            startup(GeckoEntryState.Startup.SESSION);
            GeckoSessionSettings settings = new GeckoSessionSettings.Builder()
                    .contextId(chosen.contextId).usePrivateMode(false).build();
            if (!chosen.contextId.equals(settings.getContextId()))
                throw new IOException("context mismatch");
            GeckoSession created = new GeckoSession(settings);
            session = created;
            if (!state.attach(chosen, created) || !live(chosen, created))
                throw new IOException("space changed during session creation");
            install(chosen, created);
            startup(GeckoEntryState.Startup.VIEW);
            GeckoView attached = new GeckoView(context);
            view = attached;
            attached.setAutofillEnabled(false);
            attached.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            if (GeckoEntryState.contentCaptureSupported(Build.VERSION.SDK_INT))
                attached.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
            if (!live(chosen, created)) throw new IOException("space changed before session open");
            startup(GeckoEntryState.Startup.OPEN);
            created.open(runtime);
            if (!live(chosen, created)) throw new IOException("space changed before view attachment");
            startup(GeckoEntryState.Startup.ATTACH);
            attached.setSession(created);
            if (!live(chosen, created)) throw new IOException("space changed while opening");
            return attached; // no automatic URL, login, restore or account switch
        } catch (IOException | RuntimeException | LinkageError failure) {
            processPoisoned = true;
            close();
            throw failure;
        }
    }

    GeckoBrowserState.Snapshot snapshot() {
        uiThread();
        return live(binding, session) ? state.snapshot(binding, session) : null;
    }

    private void publish(GeckoBrowserState.Binding chosen, GeckoSession observed) {
        if (!live(chosen, observed)) return;
        GeckoBrowserState.Snapshot snapshot = state.snapshot(chosen, observed);
        if (snapshot == null) return;
        try { host.onState(snapshot); } catch (RuntimeException ignored) { /* no engine action */ }
    }

    boolean loadUserAddress(String input) {
        uiThread();
        GeckoBrowserState.Binding chosen = binding;
        GeckoSession current = session;
        if (!live(chosen, current) || !current.isOpen()) return false;
        cancelWaiting();
        String target = state.userAddress(chosen, current, input);
        if (target == null) return false;
        try {
            current.loadUri(target);
            publish(chosen, current);
            return true; // submitted, not a successful page load
        } catch (RuntimeException | LinkageError failure) { closeBound(chosen, current); return false; }
    }

    boolean back() { return step(false); }
    boolean forward() { return step(true); }
    private boolean step(boolean forward) {
        uiThread();
        GeckoBrowserState.Binding chosen = binding;
        GeckoSession current = session;
        if (!live(chosen, current) || !current.isOpen()) return false;
        cancelWaiting();
        if (state.userHistory(chosen, current, forward) == null) return false;
        try {
            if (forward) current.goForward(true); else current.goBack(true);
            publish(chosen, current);
            return true;
        } catch (RuntimeException | LinkageError failure) { closeBound(chosen, current); return false; }
    }

    boolean reload() {
        uiThread();
        GeckoBrowserState.Binding chosen = binding;
        GeckoSession current = session;
        if (!live(chosen, current) || !current.isOpen()) return false;
        cancelWaiting();
        if (state.userReload(chosen, current) == null) return false;
        try { current.reload(); publish(chosen, current); return true; }
        catch (RuntimeException | LinkageError failure) { closeBound(chosen, current); return false; }
    }

    void stop() {
        uiThread();
        GeckoBrowserState.Binding chosen = binding;
        GeckoSession current = session;
        if (!live(chosen, current) || !current.isOpen()) return;
        cancelWaiting();
        state.stop(chosen, current);
        try { current.stop(); publish(chosen, current); }
        catch (RuntimeException | LinkageError failure) { closeBound(chosen, current); }
    }

    private static GeckoResult<AllowOrDeny> deny() { return GeckoResult.fromValue(AllowOrDeny.DENY); }

    private GeckoResult<AllowOrDeny> askNavigation(GeckoBrowserState.Binding chosen, GeckoSession current) {
        GeckoBrowserState.Question question = state.question(chosen, current);
        if (!live(chosen, current) || question == null) {
            state.discard(question);
            return deny();
        }
        Waiting request = new Waiting(chosen, current, question);
        waiting = request;
        if (!main.postDelayed(request.timeout, 20000L)) {
            finish(request, false);
            return request.result;
        }
        try {
            host.confirmNavigation(question, answer ->
                    main.post(() -> finish(request, Boolean.TRUE.equals(answer))));
        } catch (RuntimeException failure) { finish(request, false); }
        return request.result;
    }

    private void finish(Waiting request, boolean approved) {
        uiThread();
        if (waiting != request) return; // duplicate/late answer
        waiting = null;
        main.removeCallbacks(request.timeout);
        boolean allow = false;
        try {
            allow = state.answer(request.question, request.session,
                    approved && live(request.binding, request.session));
        } catch (RuntimeException failure) { state.discard(request.question); }
        if (allow && !live(request.binding, request.session)) {
            state.cancelled(request.binding, request.session);
            allow = false;
        }
        // Never complete a navigation result with null or with an exception as the policy answer.
        try { request.result.complete(allow ? AllowOrDeny.ALLOW : AllowOrDeny.DENY); }
        catch (RuntimeException alreadyCompleted) {
            // Do not retain an authorization chain for a result the engine no longer accepts.
            closeBound(request.binding, request.session);
            return;
        }
        try { host.onNavigationEnded(request.question); } catch (RuntimeException ignored) {}
        if (allow) publish(request.binding, request.session);
    }

    private void cancelWaiting() {
        if (waiting != null) finish(waiting, false);
    }

    private void closeBound(GeckoBrowserState.Binding chosen, GeckoSession observed) {
        if (bound(chosen, observed)) close();
    }

    private void observe(GeckoBrowserState.Binding chosen, GeckoSession observed, String url, boolean start) {
        if (!bound(chosen, observed)) return;
        cancelWaiting();
        if (!live(chosen, observed)) { close(); return; }
        GeckoBrowserState.Observation outcome = start ? state.pageStart(chosen, observed, url) :
                state.location(chosen, observed, url);
        if (outcome == GeckoBrowserState.Observation.REJECT) close();
        else if (outcome == GeckoBrowserState.Observation.CURRENT) publish(chosen, observed);
    }

    private void notice(GeckoBrowserState.Binding chosen, GeckoSession observed, GeckoBrowserState.PermissionKind kind,
                        int contentPermission, String requester, String contextId, boolean privateMode,
                        String thirdPartyOrigin) {
        if (!live(chosen, observed)) return;
        GeckoBrowserState.PermissionNotice notice = state.deniedPermission(chosen, observed, kind, contentPermission,
                requester, contextId, privateMode, thirdPartyOrigin);
        if (notice == null) return;
        try { host.onPermissionDenied(notice); } catch (RuntimeException ignored) {}
    }

    // A host with delayed native UI can recheck only a currently bound denial notice.
    boolean currentPermissionNotice(GeckoBrowserState.PermissionNotice notice) {
        uiThread();
        return live(binding, session) && state.currentNotice(notice, session);
    }

    private static GeckoPermissionSnapshot.Kind kind(int permission) {
        switch (permission) {
            case GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION: return GeckoPermissionSnapshot.Kind.LOCATION;
            case GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION: return GeckoPermissionSnapshot.Kind.NOTIFICATION;
            case GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE: return GeckoPermissionSnapshot.Kind.STORAGE;
            case GeckoSession.PermissionDelegate.PERMISSION_XR: return GeckoPermissionSnapshot.Kind.XR;
            case GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE: return GeckoPermissionSnapshot.Kind.AUTOPLAY_QUIET;
            case GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE: return GeckoPermissionSnapshot.Kind.AUTOPLAY_SOUND;
            case GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS: return GeckoPermissionSnapshot.Kind.MEDIA_KEYS;
            case GeckoSession.PermissionDelegate.PERMISSION_TRACKING: return GeckoPermissionSnapshot.Kind.TRACKING;
            case GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS: return GeckoPermissionSnapshot.Kind.STORAGE_ACCESS;
            case GeckoSession.PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS: return GeckoPermissionSnapshot.Kind.LOCAL_DEVICE;
            case GeckoSession.PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS: return GeckoPermissionSnapshot.Kind.LOCAL_NETWORK;
            default: return null;
        }
    }
    private static GeckoPermissionSnapshot.Value value(int permissionValue) {
        switch (permissionValue) {
            case GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW: return GeckoPermissionSnapshot.Value.ALLOW;
            case GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY: return GeckoPermissionSnapshot.Value.DENY;
            case GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT: return GeckoPermissionSnapshot.Value.ASK;
            default: return null;
        }
    }
    private static GeckoPermissionSnapshot projectPermissions(GeckoPermissionSnapshot.Ticket ticket,
            List<GeckoSession.PermissionDelegate.ContentPermission> permissions) {
        try {
            if (permissions == null || permissions.size() > GeckoPermissionSnapshot.Kind.values().length)
                return GeckoPermissionSnapshot.failed(ticket);
            ArrayList<GeckoPermissionSnapshot.Raw> rows=new ArrayList<>();
            for (GeckoSession.PermissionDelegate.ContentPermission p : permissions) {
                if(p==null) return GeckoPermissionSnapshot.failed(ticket);
                rows.add(new GeckoPermissionSnapshot.Raw(p.uri,p.contextId,p.thirdPartyOrigin,p.privateMode,
                        kind(p.permission),value(p.value)));
            }
            return GeckoPermissionSnapshot.checked(ticket,rows);
        } catch (RuntimeException failure) { return GeckoPermissionSnapshot.failed(ticket); }
    }
    private void deliverPermissions(GeckoPermissionSnapshot snapshot, Consumer<GeckoPermissionSnapshot> sink) {
        // Always post; even an already-resolved GeckoResult must not race host ticket installation.
        if (!main.post(() -> {
            if (!live(binding,session)) { state.cancelPermissions(snapshot.ticket); return; }
            if (!state.finishPermissions(snapshot.ticket)) return;
            try { sink.accept(snapshot); } catch (RuntimeException ignored) {}
        })) state.cancelPermissions(snapshot.ticket);
    }
    GeckoPermissionSnapshot.Ticket readPermissions(Consumer<GeckoPermissionSnapshot> sink) {
        uiThread();
        if (sink==null || !live(binding,session) || runtime==null) return null;
        GeckoPermissionSnapshot.Ticket ticket=state.beginPermissions(binding,session);
        if(ticket==null) return null;
        try {
            // Pinned real API takes uri, contextId and privateBrowsing. Read one source scope only;
            // never use the runtime-wide permission enumeration or mutate the native store.
            GeckoResult<List<GeckoSession.PermissionDelegate.ContentPermission>> query=
                    runtime.getStorageController().getPermissions(ticket.uri,ticket.contextId,false);
            if(query==null) deliverPermissions(GeckoPermissionSnapshot.failed(ticket),sink);
            else query.accept(rows -> deliverPermissions(projectPermissions(ticket,rows),sink),
                    failure -> deliverPermissions(GeckoPermissionSnapshot.failed(ticket),sink));
        } catch (RuntimeException | LinkageError failure) {
            deliverPermissions(GeckoPermissionSnapshot.failed(ticket),sink);
        }
        return ticket;
    }
    void cancelPermissions(GeckoPermissionSnapshot.Ticket ticket) {
        uiThread(); state.cancelPermissions(ticket);
    }

    boolean approveDownload(GeckoDownloadGate.Offer offer) {
        uiThread();
        return live(binding, session) && state.approveDownload(binding,session,offer);
    }
    // Worker-safe local predicates; never reenter the registry under atomic publish.
    boolean authorizedDownload(GeckoDownloadGate.Offer offer) { return state.authorizedDownload(offer); }
    void cancelDownload(GeckoDownloadGate.Offer offer) { state.cancelDownload(offer); }
    Object downloadLock() { return state.downloadLock(); }

    private void install(GeckoBrowserState.Binding chosen, GeckoSession expected) {
        expected.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession observed, LoadRequest request) {
                if (!live(chosen, observed) || request == null) return deny();
                cancelWaiting();
                try {
                    GeckoBrowserState.Decision decision = state.topRequest(chosen, observed, request.uri,
                            request.target == TARGET_WINDOW_CURRENT, request.isDirectNavigation,
                            request.hasUserGesture, request.isRedirect);
                    if (decision == GeckoBrowserState.Decision.CONFIRM) return askNavigation(chosen, observed);
                    if (decision == GeckoBrowserState.Decision.ALLOW) {
                        if (live(chosen, observed)) return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                        state.cancelled(chosen, observed);
                    }
                } catch (RuntimeException failure) { /* fail closed */ }
                return deny();
            }

            @Override public GeckoResult<AllowOrDeny> onSubframeLoadRequest(GeckoSession observed, LoadRequest request) {
                boolean allowed = false;
                try {
                    allowed = request != null && live(chosen, observed) &&
                            state.subframe(chosen, observed, request.uri, request.target == TARGET_WINDOW_NEW);
                } catch (RuntimeException failure) { /* fail closed */ }
                return GeckoResult.fromValue(allowed ? AllowOrDeny.ALLOW : AllowOrDeny.DENY);
            }

            @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession observed, String uri) {
                return null; // deny popup/new tab; no automatic replacement or external intent
            }

            @Override public GeckoResult<String> onLoadError(GeckoSession observed, String uri, WebRequestError error) {
                if (live(chosen, observed)) {
                    cancelWaiting();
                    state.loadError(chosen, observed, uri);
                    publish(chosen, observed);
                    if (live(chosen, observed)) {
                        try { host.onLoadError(WebPolicy.origin(uri)); } catch (RuntimeException ignored) {}
                    }
                }
                return null; // never add certificate exceptions/override TLS
            }

            @Override public void onLocationChange(GeckoSession observed, String url,
                    List<GeckoSession.PermissionDelegate.ContentPermission> ignored, Boolean gesture) {
                observe(chosen, observed, url, false);
            }

            @Override public void onCanGoBack(GeckoSession observed, boolean available) {
                if (!live(chosen, observed)) return;
                state.hint(chosen, observed, false, available);
                publish(chosen, observed);
            }

            @Override public void onCanGoForward(GeckoSession observed, boolean available) {
                if (!live(chosen, observed)) return;
                state.hint(chosen, observed, true, available);
                publish(chosen, observed);
            }
        });

        expected.setHistoryDelegate(new GeckoSession.HistoryDelegate() {
            @Override public void onHistoryStateChange(GeckoSession observed, HistoryList history) {
                if (!live(chosen, observed)) return;
                String current = null, back = null, forward = null;
                try {
                    int index = history.getCurrentIndex();
                    if (index >= 0 && index < history.size()) {
                        current = history.get(index).getUri();
                        if (index > 0) back = history.get(index - 1).getUri();
                        if (index + 1 < history.size()) forward = history.get(index + 1).getUri();
                    }
                } catch (RuntimeException unavailable) { current = back = forward = null; }
                // No title or history persistence. Retain at most adjacent valid HTTPS targets.
                state.history(chosen, observed, current, back, forward);
                publish(chosen, observed);
            }
        });

        expected.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onPageStart(GeckoSession observed, String url) {
                observe(chosen, observed, url, true);
            }
            @Override public void onPageStop(GeckoSession observed, boolean success) {
                if (!live(chosen, observed)) return;
                cancelWaiting();
                state.pageStop(chosen, observed, success);
                publish(chosen, observed);
            }
            @Override public void onProgressChange(GeckoSession observed, int progress) {
                if (!live(chosen, observed)) return;
                state.progress(chosen, observed, progress);
                publish(chosen, observed);
            }
        });

        expected.setPermissionDelegate(new GeckoSession.PermissionDelegate() {
            @Override public void onAndroidPermissionsRequest(GeckoSession observed, String[] permissions,
                                                               Callback callback) {
                callback.reject(); // API lacks trustworthy requester URI; no OS permissions requested.
                notice(chosen, observed, GeckoBrowserState.PermissionKind.ANDROID,
                        -1, null, null, false, null);
            }

            @Override public GeckoResult<Integer> onContentPermissionRequest(GeckoSession observed,
                                                                             ContentPermission permission) {
                if (permission != null)
                    notice(chosen, observed, GeckoBrowserState.PermissionKind.CONTENT, permission.permission,
                            permission.uri, permission.contextId, permission.privateMode, permission.thirdPartyOrigin);
                // VALUE_ALLOW can update Gecko storage. Current source does not establish the
                // existing app's explicit once/remember/revoke semantics, so no grant path.
                return GeckoResult.fromValue(ContentPermission.VALUE_DENY);
            }

            @Override public void onMediaPermissionRequest(GeckoSession observed, String uri,
                    MediaSource[] video, MediaSource[] audio, MediaCallback callback) {
                callback.reject();
                notice(chosen, observed, GeckoBrowserState.PermissionKind.MEDIA, -1, uri, null, false, null);
            }
        });

        // Default prompt return values are dismissals under the pinned PromptController.
        // File selection/auth/share and credential prompts are not implemented here.
        expected.setPromptDelegate(new GeckoSession.PromptDelegate() {});
        expected.setSelectionActionDelegate(new GeckoSession.SelectionActionDelegate() {
            @Override public GeckoResult<AllowOrDeny> onShowClipboardPermissionRequest(
                    GeckoSession observed, ClipboardPermission permission) { return deny(); }
        });

        expected.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onCloseRequest(GeckoSession observed) { closeBound(chosen, observed); }
            @Override public void onCrash(GeckoSession observed) { closeBound(chosen, observed); }
            @Override public void onKill(GeckoSession observed) { closeBound(chosen, observed); }
            @Override public void onExternalResponse(GeckoSession observed, WebResponse response) {
                if (response == null) return;
                GeckoDownloadGate.Offer offer = null;
                boolean owned = false;
                try {
                    if (response.body != null && live(chosen, observed)) {
                        offer = state.download(chosen, observed, response.uri, response.isSecure,
                                response.statusCode, response.requestExternalApp, response.headers);
                        if (offer != null) owned = host.onDownload(GeckoBrowserBackend.this, offer, response.body);
                    }
                } catch (RuntimeException ignored) { /* reject, never open an external application */ }
                if (!owned) {
                    state.cancelDownload(offer);
                    try { if (response.body != null) response.body.close(); }
                    catch (IOException | RuntimeException failure) { closeBound(chosen, observed); return; }
                    if (live(chosen, observed)) {
                        try { host.onUnsupported("download"); } catch (RuntimeException ignored) {}
                    }
                }
            }
        });
    }

    // Required on actual host pause/detach/switch/destroy, before activating another registered space.
    // An unregistered host may call this; no data, profile or registry clearing.
    boolean close() {
        uiThread();
        GeckoBrowserState.Binding previous = binding;
        GeckoSession oldSession = session;
        GeckoView oldView = view;
        binding = null;
        session = null;
        view = null;
        state.close(previous); // invalidate identity/lease/document before denial callbacks or resource disposal
        cancelWaiting();
        boolean clean = true;
        try {
            if (oldView != null) {
                GeckoSession attached = oldView.getSession();
                if (attached != null && attached != oldSession) clean = false;
                else if (attached != null) oldView.releaseSession();
            }
        } catch (RuntimeException | LinkageError failure) { clean = false; }
        try {
            if (oldSession != null && oldSession.isOpen()) oldSession.close();
        } catch (RuntimeException | LinkageError failure) { clean = false; }
        finally {
            if (!clean) processPoisoned = true;
            if (processOwner == this) processOwner = null;
        }
        if (previous != null) {
            try { host.onClosed(clean); } catch (RuntimeException ignored) {}
        }
        // Shared runtime is process-lifetime; no shutdown/reinit, no profile deletion.
        return clean;
    }
}
