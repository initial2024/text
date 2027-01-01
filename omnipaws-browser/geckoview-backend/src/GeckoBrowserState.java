package app.omnipaws.browser;

import java.io.IOException;

/**
 * Pure, in-memory experimental Gecko browser policy. An engine-reported location
 * and page-stop signal are NOT a verified committed-document or permission grant.
 * No engine, Android, network, stored history or credential access.
 */
final class GeckoBrowserState {
    enum Decision { ALLOW, DENY, CONFIRM }
    enum Observation { CURRENT, IGNORE, STALE, REJECT }
    enum PermissionKind { ANDROID, CONTENT, MEDIA }

    static final class Binding {
        private final GeckoProbeOwnership.Ticket owner;
        final String contextId, spaceId;
        final int slot;
        private Object session;

        private Binding(GeckoProbeOwnership.Ticket owner) {
            this.owner = owner;
            contextId = owner.contextId;
            spaceId = owner.lease.entry.id;
            slot = owner.lease.entry.slot;
        }
    }

    static final class Question {
        private final Binding binding;
        private final long generation;
        private final String source, target;
        final int slot;
        final String fromOrigin, toOrigin;
        private Question(Binding binding, long generation, String source, String target) {
            this.binding = binding;
            this.generation = generation;
            this.source = source;
            this.target = target;
            slot = binding.slot;
            fromOrigin = WebPolicy.origin(source);
            toOrigin = WebPolicy.origin(target);
        }
    }

    static final class PermissionNotice {
        private final Binding binding;
        private final String location;
        final long generation;
        final int slot;
        final PermissionKind kind;
        final int contentPermission; // -1 for Android/media, otherwise Gecko's requested kind.
        final String topOrigin, requesterOrigin; // null requester = API did not supply one.
        final boolean canGrant = false; // Unactivated backend; never imply supported permission grants.

        private PermissionNotice(Binding binding, long generation, String location,
                                 PermissionKind kind, int contentPermission, String requesterOrigin) {
            this.binding = binding;
            this.generation = generation;
            this.location = location;
            slot = binding.slot;
            this.kind = kind;
            this.contentPermission = contentPermission;
            topOrigin = WebPolicy.origin(location);
            this.requesterOrigin = requesterOrigin;
        }
    }

    static final class Snapshot {
        final int slot;
        final long generation;
        final String location; // only top-level onLocationChange, never a submitted address
        final boolean loading, back, forward;
        final int progress;
        final GeckoLoadFeedback.Display loadDisplay;
        final Boolean lastPageStopSuccess; // advisory signal, not a verified commit for this URL
        private Snapshot(int slot, long generation, String location, boolean loading,
                         boolean back, boolean forward, int progress, Boolean lastPageStopSuccess,
                         GeckoLoadFeedback.Display loadDisplay) {
            this.slot = slot;
            this.generation = generation;
            this.location = location;
            this.loading = loading;
            this.back = back;
            this.forward = forward;
            this.progress = progress;
            this.loadDisplay = loadDisplay;
            this.lastPageStopSuccess = lastPageStopSuccess;
        }
    }

    private static final class Command {
        final String target;
        final boolean direct; // true only for an explicit user address-bar load
        Command(String target, boolean direct) { this.target = target; this.direct = direct; }
    }

    private final GeckoProbeOwnership ownership;
    private final GeckoLoadFeedback feedback = new GeckoLoadFeedback();
    private final GeckoDownloadGate downloads = new GeckoDownloadGate();
    private GeckoPermissionSnapshot.Ticket permissionQuery;
    private Binding active;
    private long generation;
    private String location, approvedTarget, historyCurrent, historyBack, historyForward;
    private Command command;
    private Question question;
    private boolean redirectChain, loading, pageStarted, backHint, forwardHint;
    private int progress;
    private Boolean lastPageStopSuccess;

    GeckoBrowserState(Spaces registry) { ownership = new GeckoProbeOwnership(registry); }

    // Exact same immutable context convention as the already-tested probe.
    synchronized Binding begin(Spaces.Lease lease) throws IOException {
        if (active != null) throw new IOException("an engine binding already exists");
        active = new Binding(ownership.begin(lease));
        return active;
    }

    synchronized boolean attach(Binding binding, Object session) {
        if (binding == null || binding != active || session == null || binding.session != null ||
                !ownership.owns(binding.owner)) return false;
        binding.session = session;
        return true;
    }

    synchronized boolean bound(Binding binding, Object session) {
        return binding != null && binding == active && session != null && binding.session == session;
    }

    // Never call under Spaces.whileActive; ownership.owns reads the registry.
    synchronized boolean live(Binding binding, Object session) {
        return bound(binding, session) && ownership.owns(binding.owner);
    }

    synchronized void close(Binding binding) {
        if (binding == null || active != binding) return;
        ownership.end(binding.owner);
        binding.session = null;
        active = null;
        downloads.invalidate();
        permissionQuery=null;
        generation++;
        location = approvedTarget = historyCurrent = historyBack = historyForward = null;
        command = null;
        question = null;
        redirectChain = loading = pageStarted = backHint = forwardHint = false;
        feedback.reset();
        progress = 0;
        lastPageStopSuccess = null;
    }

    static String https(String raw) {
        return WebPolicy.origin(raw) == null ? null : WebPolicy.address(raw);
    }

    private void invalidateDocument() {
        downloads.invalidate();
        permissionQuery=null;
        generation++;
        question = null;
    }

    private void stageCommand(String target, boolean direct) {
        feedback.submitted(target);
        invalidateDocument();
        command = new Command(target, direct);
        approvedTarget = null;
        redirectChain = false;
        pageStarted = false;
        loading = true;
        progress = 0;
        lastPageStopSuccess = null;
    }

    synchronized String userAddress(Binding binding, Object session, String input) {
        if (!live(binding, session)) return null;
        String target = WebPolicy.address(input);
        if (target == null) return null;
        stageCommand(target, true);
        return target;
    }

    private boolean hasHistory(String target) {
        return !loading && command == null && location != null && location.equals(historyCurrent) &&
                target != null;
    }

    synchronized String userHistory(Binding binding, Object session, boolean forward) {
        if (!live(binding, session)) return null;
        String target = forward ? historyForward : historyBack;
        if (!(forward ? forwardHint : backHint) || !hasHistory(target)) return null;
        stageCommand(target, false);
        return target;
    }

    synchronized String userReload(Binding binding, Object session) {
        if (!live(binding, session) || loading || location == null) return null;
        stageCommand(location, false);
        return location;
    }

    private void accept(String target, boolean userChain, boolean continuation) {
        feedback.accepted(target,continuation);
        invalidateDocument();
        approvedTarget = target;
        command = null;
        redirectChain = userChain;
        pageStarted = false;
        loading = true;
        progress = 0;
        lastPageStopSuccess = null;
    }

    // Only prior explicitly submitted addresses can authorize direct loadUri requests.
    synchronized Decision topRequest(Binding binding, Object session, String raw, boolean currentWindow,
                                     boolean direct, boolean gesture, boolean redirect) {
        if (!live(binding, session) || !currentWindow) return Decision.DENY;
        String target = https(raw);
        if (target == null) return Decision.DENY;
        question = null; // at most one outstanding native navigation confirmation
        if (command != null) {
            if (command.target.equals(target) && command.direct == direct) {
                accept(target, true, true);
                return Decision.ALLOW;
            }
            // A history/user-load command cannot authorize a different URL via a stale gesture.
            return Decision.DENY;
        }
        if (direct) return Decision.DENY;
        if (gesture && location != null) { accept(target, true, false); return Decision.ALLOW; }
        if (redirect && redirectChain && approvedTarget != null) {
            accept(target, true, true);
            return Decision.ALLOW;
        }
        if (location != null && WebPolicy.sameOrigin(location, target)) {
            // A script-initiated same-origin load does not itself authorize cross-origin redirects.
            accept(target, false, false);
            return Decision.ALLOW;
        }
        if (location == null) return Decision.DENY;
        // No automatic unsolicited cross-origin top-level navigation.
        question = new Question(binding, generation, location, target);
        return Decision.CONFIRM;
    }

    synchronized Question question(Binding binding, Object session) {
        return live(binding, session) ? question : null;
    }

    synchronized boolean answer(Question request, Object session, boolean approved) {
        if (request == null || question != request) return false;
        question = null;
        if (!approved || !live(request.binding, session) || request.generation != generation ||
                !request.source.equals(location)) return false;
        accept(request.target, true, false);
        return true;
    }

    synchronized void discard(Question request) {
        if (question == request) question = null;
    }

    // Ordinary HTTPS subframe documents may load; this is not a complete resource/network filter.
    // They neither authorize top-level navigation nor grant any permissions.
    synchronized boolean subframe(Binding binding, Object session, String raw, boolean newWindow) {
        return live(binding, session) && !newWindow && https(raw) != null &&
                (location != null || approvedTarget != null);
    }

    private Observation observe(Binding binding, Object session, String raw, boolean start) {
        if (!live(binding, session)) return Observation.STALE;
        if (raw == null || "about:blank".equals(raw)) {
            return location == null && approvedTarget == null && command == null
                    ? Observation.IGNORE : Observation.REJECT;
        }
        String target = https(raw);
        if (target == null) return Observation.REJECT;
        boolean expected = command != null && command.target.equals(target);
        boolean approved = approvedTarget != null && WebPolicy.sameOrigin(approvedTarget, target);
        boolean within = location != null && WebPolicy.sameOrigin(location, target);
        if (!expected && !approved && !within) return Observation.REJECT;
        // Some explicit history/fragment navigation events do not call NavigationDelegate first.
        // Accept only the exact previously requested command in that case.
        if (expected) accept(target, true, true);
        if (start || !target.equals(location)) invalidateDocument();
        if (start) {
            feedback.started(target);
            pageStarted = true;
            loading = true;
            progress = 0;
            lastPageStopSuccess = null;
        } else {
            String prior = location;
            location = target;
            if (!pageStarted && prior != null && WebPolicy.sameOrigin(prior, target)) {
                // Same-document history/hash updates may report a location without page-start/stop.
                // End an unstarted same-origin transition conservatively; a subsequent real start
                // may still report progress, but cannot silently inherit a new cross-origin chain.
                feedback.locationOnly();
                loading = false;
                approvedTarget = null;
                redirectChain = false;
            }
        }
        return Observation.CURRENT;
    }

    synchronized Observation pageStart(Binding binding, Object session, String raw) {
        return observe(binding, session, raw, true);
    }

    synchronized Observation location(Binding binding, Object session, String raw) {
        return observe(binding, session, raw, false);
    }

    synchronized void pageStop(Binding binding, Object session, boolean success) {
        if (!live(binding, session) || command != null) return;
        feedback.ended(success, loading && pageStarted);
        invalidateDocument();
        loading = pageStarted = false;
        redirectChain = false;
        approvedTarget = null;
        lastPageStopSuccess = success; // Gecko callback does not carry a matching URL/navigation id.
    }

    synchronized void progress(Binding binding, Object session, int value) {
        if (live(binding, session) && value >= 0 && value <= 100) {
            progress = value;
            feedback.progress(value);
        }
    }

    synchronized void stop(Binding binding, Object session) {
        if (!live(binding, session)) return;
        feedback.stopped();
        clearLoading();
    }

    synchronized void cancelled(Binding binding,Object session) {
        if(!live(binding,session))return;
        feedback.cancelled();
        clearLoading();
    }

    synchronized void loadError(Binding binding, Object session, String reported) {
        if (!live(binding, session)) return;
        feedback.error(https(reported));
        clearLoading();
    }

    private void clearLoading() {
        invalidateDocument();
        command = null;
        approvedTarget = null;
        redirectChain = loading = pageStarted = false;
        lastPageStopSuccess = null;
    }

    synchronized void history(Binding binding, Object session, String current, String back, String forward) {
        if (!live(binding, session)) return;
        historyCurrent = https(current);
        historyBack = historyCurrent == null ? null : https(back);
        historyForward = historyCurrent == null ? null : https(forward);
    }

    synchronized void hint(Binding binding, Object session, boolean forward, boolean available) {
        if (!live(binding, session)) return;
        if (forward) forwardHint = available;
        else backHint = available;
    }

    synchronized GeckoDownloadGate.Offer download(Binding binding, Object session, String uri,
                                                   boolean secure, int status, boolean external,
                                                   java.util.Map<String,String> headers) {
        return live(binding,session) ? downloads.offer(session,generation,uri,secure,status,external,headers) : null;
    }
    synchronized boolean approveDownload(Binding binding, Object session, GeckoDownloadGate.Offer offer) {
        return live(binding,session) && downloads.approve(offer,session,generation);
    }
    // These methods are local only and never acquire the Spaces registry or this state monitor.
    boolean authorizedDownload(GeckoDownloadGate.Offer offer) { return downloads.authorized(offer); }
    void cancelDownload(GeckoDownloadGate.Offer offer) { downloads.cancel(offer); }
    Object downloadLock() { return downloads; }

    synchronized Snapshot snapshot(Binding binding, Object session) {
        if (!live(binding, session)) return null;
        return new Snapshot(binding.slot, generation, location, loading,
                backHint && hasHistory(historyBack), forwardHint && hasHistory(historyForward),
                progress, lastPageStopSuccess, feedback.display());
    }

    // Notices only: no grant path until device origin/commit and Gecko permission persistence are verified.
    synchronized GeckoPermissionSnapshot.Ticket beginPermissions(Binding binding,Object session) {
        if (!live(binding,session) || location==null || loading || command!=null ||
                question!=null || permissionQuery!=null) return null;
        permissionQuery=new GeckoPermissionSnapshot.Ticket(binding,session,generation,location,binding.contextId);
        return permissionQuery;
    }
    synchronized boolean finishPermissions(GeckoPermissionSnapshot.Ticket ticket) {
        if (ticket==null || permissionQuery!=ticket) return false;
        permissionQuery=null; // one answer only, even if stale
        return ticket.binding==active && live(active,ticket.session) &&
                ticket.generation==generation && ticket.uri.equals(location) && !loading &&
                command==null && question==null;
    }
    synchronized void cancelPermissions(GeckoPermissionSnapshot.Ticket ticket) {
        if(permissionQuery==ticket) permissionQuery=null;
    }

    synchronized PermissionNotice deniedPermission(Binding binding, Object session, PermissionKind kind,
                    int contentPermission, String requester, String contextId, boolean privateMode,
                    String thirdPartyOrigin) {
        if (!live(binding, session) || kind == null || location == null || loading || command != null ||
                question != null) return null;
        if (kind == PermissionKind.CONTENT &&
                (!binding.contextId.equals(contextId) || privateMode || thirdPartyOrigin != null)) return null;
        String requesterOrigin = WebPolicy.origin(requester);
        if (kind != PermissionKind.ANDROID &&
                (requesterOrigin == null || !WebPolicy.sameOrigin(location, requester))) return null;
        // Android callback has no origin; never infer a requester from the address bar.
        if (kind == PermissionKind.ANDROID) requesterOrigin = null;
        return new PermissionNotice(binding, generation, location, kind, contentPermission, requesterOrigin);
    }

    synchronized boolean currentNotice(PermissionNotice notice, Object session) {
        return notice != null && live(notice.binding, session) && notice.generation == generation &&
                notice.location.equals(location) && !loading && command == null && question == null;
    }
}
