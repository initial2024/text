package app.omnipaws.browser;

import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.os.Looper;
import android.view.View;
import java.io.IOException;
import java.util.List;
import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebRequestError;
import org.mozilla.geckoview.WebResponse;

/**
 * Optional source-only API probe. No Activity, manifest, Gradle source set or entry point.
 * Not a production browser. Never run from the existing eight WebView space processes.
 * All engine entry points are UI-thread confined. No real website or account loads.
 */
final class GeckoCompileProbe {
    private static GeckoRuntime runtime;
    private static GeckoCompileProbe processOwner;
    private static boolean processPoisoned;

    private final GeckoProbeOwnership ownership;
    private GeckoProbeOwnership.Ticket ticket;
    private GeckoSession session;
    private GeckoView view;
    private boolean requested;

    GeckoCompileProbe(Spaces registry) {
        ownership = new GeckoProbeOwnership(registry);
    }

    private static void uiThread() {
        if (Looper.myLooper() != Looper.getMainLooper())
            throw new IllegalStateException("Gecko probe requires UI thread");
    }

    // Future synthetic harness only, not wired to any current Activity.
    GeckoView open(Context context, Spaces.Lease lease) throws IOException {
        uiThread();
        if (context == null || processPoisoned || processOwner != null || session != null)
            throw new IOException("probe already active or unavailable");
        Context app = context.getApplicationContext();
        // The compile-probe design has one runtime and one owner in the default process.
        // Do not instantiate GeckoRuntime in each :spaceN process.
        if (app == null || !app.getPackageName().equals(Application.getProcessName()))
            throw new IOException("unexpected process for single-runtime probe");

        GeckoProbeOwnership.Ticket chosen = ownership.begin(lease);
        ticket = chosen;
        processOwner = this;
        requested = false;
        try {
            if (runtime == null) runtime = GeckoRuntime.create(app);
            if (!ownership.owns(chosen)) throw new IOException("space changed before open");

            GeckoSessionSettings settings = new GeckoSessionSettings.Builder()
                    .contextId(chosen.contextId).usePrivateMode(false).build();
            if (!chosen.contextId.equals(settings.getContextId()))
                throw new IOException("unexpected probe session context");
            GeckoSession created = new GeckoSession(settings);
            session = created;
            installDelegates(chosen, created);

            GeckoView createdView = new GeckoView(context);
            view = createdView;
            createdView.setAutofillEnabled(false);
            createdView.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            if (Build.VERSION.SDK_INT >= 29)
                createdView.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
            if (!ownership.owns(chosen)) throw new IOException("space changed before engine attachment");
            created.open(runtime);
            if (!bound(chosen, created, created) || !ownership.owns(chosen))
                throw new IOException("space changed before view attachment");
            createdView.setSession(created);
            if (!bound(chosen, created, created) || !ownership.owns(chosen))
                throw new IOException("space changed while opening");
            return createdView; // No implicit page load.
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            processPoisoned = true; // No blind runtime reinitialization after a partial open.
            close();
            throw unavailable;
        }
    }

    private boolean bound(GeckoProbeOwnership.Ticket chosen, GeckoSession expected, GeckoSession observed) {
        return processOwner == this && ticket == chosen && session == expected &&
                expected != null && expected == observed;
    }

    private boolean live(GeckoProbeOwnership.Ticket chosen, GeckoSession expected, GeckoSession observed) {
        return bound(chosen, expected, observed) && ownership.owns(chosen);
    }

    // No call to this method is performed by either compile check or JVM tests.
    boolean loadFixture(String uri) {
        uiThread();
        GeckoSession current = session;
        GeckoProbeOwnership.Ticket chosen = ticket;
        String target = WebPolicy.address(uri);
        if (current == null || !current.isOpen() ||
                !live(chosen, current, current) || !GeckoProbeOwnership.fixture(target)) return false;
        requested = true;
        current.loadUri(target);
        return true; // means submitted, never that a page successfully loaded.
    }

    private void stopBound(GeckoProbeOwnership.Ticket chosen, GeckoSession expected, GeckoSession observed) {
        if (bound(chosen, expected, observed)) close(); // Old callbacks cannot close another session.
    }

    private void observeLocation(GeckoProbeOwnership.Ticket chosen, GeckoSession expected,
                                 GeckoSession observed, String url) {
        if (!bound(chosen, expected, observed)) return;
        if (!ownership.owns(chosen)) { close(); return; }
        // An initial internal blank location may be reported before any explicit load.
        // This does not authorize requesting about: URLs via loadFixture or NavigationDelegate.
        if (!requested && (url == null || "about:blank".equals(url))) return;
        if (!GeckoProbeOwnership.fixture(url)) close();
    }

    private void installDelegates(GeckoProbeOwnership.Ticket chosen, GeckoSession expected) {
        expected.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession observed, LoadRequest request) {
                boolean allow = bound(chosen, expected, observed) && requested && request != null &&
                        ownership.allowTopLevel(chosen, expected, observed,
                                request.target == TARGET_WINDOW_CURRENT, request.uri);
                // A null result would allow a navigation, so deny explicitly.
                return GeckoResult.fromValue(allow ? AllowOrDeny.ALLOW : AllowOrDeny.DENY);
            }

            @Override public GeckoResult<AllowOrDeny> onSubframeLoadRequest(GeckoSession observed,
                                                                            LoadRequest request) {
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }

            @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession observed, String uri) {
                return null; // Pinned Mozilla API: refuses new windows.
            }

            @Override public GeckoResult<String> onLoadError(GeckoSession observed, String uri,
                                                               WebRequestError error) {
                return null; // Halt. No certificate exception, external intent or automatic retry.
            }

            @Override public void onLocationChange(GeckoSession observed, String url,
                    List<GeckoSession.PermissionDelegate.ContentPermission> ignored, Boolean gesture) {
                observeLocation(chosen, expected, observed, url);
            }
        });
        expected.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onPageStart(GeckoSession observed, String url) {
                observeLocation(chosen, expected, observed, url);
            }
        });
        expected.setPermissionDelegate(new GeckoSession.PermissionDelegate() {
            @Override public void onAndroidPermissionsRequest(GeckoSession observed, String[] permissions,
                                                               Callback callback) {
                callback.reject();
            }

            @Override public GeckoResult<Integer> onContentPermissionRequest(GeckoSession observed,
                                                                             ContentPermission permission) {
                // Do not use the default PROMPT result or notifyShown; this probe displays no prompt.
                return GeckoResult.fromValue(ContentPermission.VALUE_DENY);
            }

            @Override public void onMediaPermissionRequest(GeckoSession observed, String uri,
                    MediaSource[] video, MediaSource[] audio, MediaCallback callback) {
                callback.reject();
            }
        });

        // Pinned PromptController treats default null responses as dismissals.
        // No file picker, HTTP-auth dialog, popup, credential save/selection or share UI.
        expected.setPromptDelegate(new GeckoSession.PromptDelegate() {});
        // Prevent automatic use of GeckoView's default selection-action delegate in this probe.
        expected.setSelectionActionDelegate(new GeckoSession.SelectionActionDelegate() {
            @Override public GeckoResult<AllowOrDeny> onShowClipboardPermissionRequest(
                    GeckoSession observed, ClipboardPermission permission) {
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }
        });
        expected.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onCloseRequest(GeckoSession observed) {
                stopBound(chosen, expected, observed);
            }

            @Override public void onCrash(GeckoSession observed) {
                stopBound(chosen, expected, observed);
            }

            @Override public void onKill(GeckoSession observed) {
                stopBound(chosen, expected, observed);
            }

            @Override public void onExternalResponse(GeckoSession observed, WebResponse response) {
                // Reject download integration: do not read or store the body, close it even if stale.
                try { if (response.body != null) response.body.close(); }
                catch (IOException | RuntimeException unavailable) { stopBound(chosen, expected, observed); }
            }
        });
    }

    // The future host must call this on pause/detach/switch/destroy. It is not wired yet.
    boolean close() {
        uiThread();
        GeckoProbeOwnership.Ticket previous = ticket;
        GeckoSession oldSession = session;
        GeckoView oldView = view;
        ticket = null;
        session = null;
        view = null;
        requested = false;
        ownership.end(previous); // Invalidate callbacks before releasing engine resources.

        boolean clean = true;
        try {
            if (oldView != null) {
                GeckoSession attached = oldView.getSession();
                if (attached != null && attached != oldSession) clean = false;
                else if (attached != null) oldView.releaseSession();
            }
        } catch (RuntimeException | LinkageError unavailable) {
            clean = false;
        }
        try {
            if (oldSession != null && oldSession.isOpen()) oldSession.close();
        } catch (RuntimeException | LinkageError unavailable) {
            clean = false;
        } finally {
            if (!clean) processPoisoned = true;
            if (processOwner == this) processOwner = null;
        }
        // Do not call shutdown on this shared runtime, and never clear browser storage here.
        return clean;
    }
}
