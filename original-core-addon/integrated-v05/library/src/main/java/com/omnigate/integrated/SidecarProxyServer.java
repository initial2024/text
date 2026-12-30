package com.omnigate.integrated;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SidecarProxyServer {
    public static final int LISTEN_PORT = 8787;
    public static final int UPSTREAM_PORT = 1601; // fallback only; live port from Prefs
    public static final int MAX_BODY_BYTES = 64 * 1024 * 1024;
    public static final String PROBE_VALUE = "omnigate-sidecar-8787-v1";

    public interface StatusListener {
        void onStatus(String status);
    }

    private final ExecutorService pool = Executors.newCachedThreadPool();
    // One in-flight user-initiated model turn per upstream path, not a
    // fabricated provider rate limit. Model HTTP POST auto retry remains zero.
    private static final UpstreamRiskCircuit NATIVE_CHAT_RISK =
        new UpstreamRiskCircuit("native",1,SidecarProxyServer::logRiskEvent,
            new AndroidRiskStateStore("native"));
    private static final UpstreamRiskCircuit CLAUDE_CHAT_RISK =
        new UpstreamRiskCircuit("claude",1,SidecarProxyServer::logRiskEvent,
            new AndroidRiskStateStore("claude"));

    private static final UpstreamRiskCircuit DEEPSEEK_RISK =
        new UpstreamRiskCircuit("deepseek",1,SidecarProxyServer::logRiskEvent,
            new AndroidRiskStateStore("deepseek"));
    private static final UpstreamRiskCircuit CHATGPT_RISK =
        new UpstreamRiskCircuit("chatgpt",1,SidecarProxyServer::logRiskEvent,
            new AndroidRiskStateStore("chatgpt"));
    private static final UpstreamRiskCircuit GROK_RISK =
        new UpstreamRiskCircuit("grok",1,SidecarProxyServer::logRiskEvent,
            new AndroidRiskStateStore("grok"));
    private static final UpstreamRiskCircuit GLM_RISK =
        new UpstreamRiskCircuit("glm",1,SidecarProxyServer::logRiskEvent,
            new AndroidRiskStateStore("glm"));
    private static UpstreamRiskCircuit riskForProvider(String channel){
        switch(channel){
            case "deepseek":return DEEPSEEK_RISK;
            case "chatgpt":return CHATGPT_RISK;
            case "grok":return GROK_RISK;
            case "glm":return GLM_RISK;
            default:throw new IllegalArgumentException("unsupported provider");
        }
    }
    public static UpstreamRiskCircuit.Decision riskPermissionForProvider(
            String channel,long now){
        return riskForProvider(channel).permission(now);
    }
    /**
     * Only known provider/native official signals can allow an auxiliary
     * browser switch under a voluntary budget. No change to original WebDriver.
     * Unknown or unreadable risk state MUST fail closed.
     */
    public static boolean voluntaryBrowserSwitchPermitted(String channel){
        try{
            if(!ProviderRiskScopes.validChannel(channel) ||
                "native".equals(channel)||"claude".equals(channel)||
                "relay".equals(channel))return false;
            long now=System.currentTimeMillis();
            return NATIVE_CHAT_RISK.permission(now).allowed &&
                riskForProvider(channel).permission(now).allowed;
        }catch(RuntimeException invalid){return false;}
    }
    public static String redactedRiskStatus(){
        long now=System.currentTimeMillis();
        try{
            UpstreamRiskCircuit.Decision nativeState=NATIVE_CHAT_RISK.permission(now);
            UpstreamRiskCircuit.Decision claudeState=CLAUDE_CHAT_RISK.permission(now);
            return "网页模型全局："+nativeState.code+
                "；DeepSeek："+DEEPSEEK_RISK.permission(now).code+
                "；ChatGPT："+CHATGPT_RISK.permission(now).code+
                "；Grok："+GROK_RISK.permission(now).code+
                "；GLM："+GLM_RISK.permission(now).code+
                "；Claude API："+claudeState.code;
        }catch(RuntimeException notReady){return "风险状态暂不可读取";}
    }
    public static void reviewRiskAfterExplicitConfirmation(boolean claude){
        reviewRiskAfterExplicitConfirmation(claude?"claude":"native");
    }
    public static void reviewRiskAfterExplicitConfirmation(String channel){
        final long now=System.currentTimeMillis();
        if("native".equals(channel))NATIVE_CHAT_RISK.clearAfterExplicitUserReview(now);
        else if("claude".equals(channel))CLAUDE_CHAT_RISK.clearAfterExplicitUserReview(now);
        else riskForProvider(channel).clearAfterExplicitUserReview(now);
    }

    private void writeRiskDenied(
            BufferedOutputStream out,UpstreamRiskCircuit.Decision denied)
            throws IOException,org.json.JSONException {
        writeJson(out,denied.status,new JSONObject().put("error",
            new JSONObject().put("type","omnigate_request_circuit")
                .put("code",denied.code)
                .put("retry_after_seconds",denied.retryAfterSeconds)));
    }
    private static void logRiskEvent(String channel,String code,int http,long until){
        // Only fixed code/channel/status/time; never user prompts, domains,
        // account identifiers, tokens, response bodies or exception messages.
        android.util.Log.i("OmniGateRisk",
            "channel="+channel+" event="+code+" http="+http+" until_ms="+until);
    }

    // One foreground native chat at a time can be safely correlated to a
    // verified DeepSeek editor. A competing request keeps the old proxy path.
    private static final java.util.concurrent.atomic.AtomicBoolean LIVE_DEEPSEEK_BUSY =
        new java.util.concurrent.atomic.AtomicBoolean(false);
    // The experimental DOM listener must not override a native streaming
    // response. Native SSE is now forwarded from the actual InputStream,
    // without a full-response Future / ByteArrayOutputStream replay.
    private static final java.util.concurrent.atomic.AtomicLong NEXT_TRACE =
        new java.util.concurrent.atomic.AtomicLong();
    private static final ThreadLocal<ProxyTrace> CURRENT_TRACE=new ThreadLocal<>();
    private static final ThreadLocal<TrackedOutput> CURRENT_OUTPUT=new ThreadLocal<>();
    private static volatile ProxyTrace LAST_TRACE;
    // Tracks the existing native single-flight owner; never stores prompts.
    private static volatile ProxyTrace ACTIVE_NATIVE_TRACE;

    /** Debug metadata only: no prompts, file names, tokens or response text. */
    private static final class ProxyTrace {
        final long id=NEXT_TRACE.incrementAndGet();
        final long started=android.os.SystemClock.elapsedRealtime();
        volatile String stage="request_received", upstreamKind="unknown",
            responseMode="not_sent", error="none";
        volatile int upstreamCode=-1, downstreamCode=-1;
        volatile boolean clientStream;
        volatile int earlyLiveDeltaFrames=0;
        volatile long firstEarlyLiveDeltaMs=-1;
        volatile long nativeSseFirstReadMs=-1;
        volatile long nativeSseFirstWriteMs=-1;
        volatile long nativeSseEofMs=-1;
        volatile int nativeSseReadChunks=0;
        volatile int nativeSseWrittenChunks=0;
        volatile long nativeSseBytesRead=0;
        // Only aggregate counts/times. Never expose SSE data, prompts or text.
        volatile int nativeSseDataEvents=0;
        volatile int nativeSseContentEvents=0;
        volatile int nativeSseToolCallEvents=0;
        volatile long nativeSseFirstContentMs=-1;
        volatile long nativeSseLastContentMs=-1;
        volatile long nativeSseDoneMs=-1;
        volatile int nativeSseControlEvents=0;
        volatile int nativeSseUnparsedEvents=0;
        volatile String admissionRejection="none";
        volatile String nativeEmptyRecovery="not_applicable";
        volatile int nativeRecoveredContentFrames=0;
        volatile long nativeFirstRecoveredContentMs=-1;
        JSONObject snapshot() throws org.json.JSONException {
            return new JSONObject().put("id",id).put("stage",stage)
                .put("upstreamKind",upstreamKind)
                .put("responseMode",responseMode).put("error",error)
                .put("upstreamHttp",upstreamCode).put("downstreamHttp",downstreamCode)
                .put("admissionRejection",admissionRejection)
                .put("clientRequestedStream",clientStream)
                .put("earlyLiveDeltaFrames",earlyLiveDeltaFrames)
                .put("firstEarlyLiveDeltaMs",firstEarlyLiveDeltaMs)
                .put("nativeSseFirstReadMs",nativeSseFirstReadMs)
                .put("nativeSseFirstWriteMs",nativeSseFirstWriteMs)
                .put("nativeSseEofMs",nativeSseEofMs)
                .put("nativeSseReadChunks",nativeSseReadChunks)
                .put("nativeSseWrittenChunks",nativeSseWrittenChunks)
                .put("nativeSseBytesRead",nativeSseBytesRead)
                .put("nativeSseDataEvents",nativeSseDataEvents)
                .put("nativeSseContentEvents",nativeSseContentEvents)
                .put("nativeSseToolCallEvents",nativeSseToolCallEvents)
                .put("nativeSseFirstContentMs",nativeSseFirstContentMs)
                .put("nativeSseLastContentMs",nativeSseLastContentMs)
                .put("nativeSseDoneMs",nativeSseDoneMs)
                .put("nativeSseControlEvents",nativeSseControlEvents)
                .put("nativeSseUnparsedEvents",nativeSseUnparsedEvents)
                .put("nativeEmptyRecovery",nativeEmptyRecovery)
                .put("nativeRecoveredContentFrames",nativeRecoveredContentFrames)
                .put("nativeFirstRecoveredContentMs",nativeFirstRecoveredContentMs)
                .put("ageMs",Math.max(0,
                    android.os.SystemClock.elapsedRealtime()-started));
        }
    }
    private static final class TrackedOutput extends BufferedOutputStream {
        private long logicalBytes;
        TrackedOutput(OutputStream raw){super(raw);}
        @Override public synchronized void write(int b)throws IOException{
            super.write(b);logicalBytes++;
        }
        @Override public synchronized void write(byte[] b,int off,int len)throws IOException{
            super.write(b,off,len);logicalBytes+=len;
        }
        boolean started(){return logicalBytes>0;}
    }
    private static void traceStage(String stage){
        ProxyTrace t=CURRENT_TRACE.get();if(t!=null)t.stage=stage;
    }
    private static void traceDownstream(int code,String mode){
        ProxyTrace t=CURRENT_TRACE.get();
        if(t!=null){t.downstreamCode=code;t.responseMode=mode;t.stage="response_started";}
    }
    private static JSONObject lastProxyTrace() throws org.json.JSONException {
        ProxyTrace t=LAST_TRACE;
        return t==null?new JSONObject().put("stage","none"):t.snapshot();
    }

    private final StatusListener listener;
    private volatile boolean running;
    private volatile ServerSocket serverSocket;

    public SidecarProxyServer(StatusListener listener) {
        this.listener = listener;
    }

    public synchronized boolean start() {
        if (isListening()) return true;

        try {
            ServerSocket socket = new ServerSocket();
            socket.setReuseAddress(true);
            socket.bind(
                    new InetSocketAddress(
                            InetAddress.getByName("127.0.0.1"),
                            LISTEN_PORT),
                    24);
            serverSocket = socket;
            running = true;

            Thread accept = new Thread(this::acceptLoop, "omnigate-sidecar-http");
            accept.setDaemon(true);
            accept.start();

            status("8787 已监听 · 上游 127.0.0.1:1601");
            return true;
        } catch (IOException e) {
            running = false;
            closeServerSocket();
            status("8787 启动失败 · " + shortError(e));
            return false;
        }
    }

    public synchronized boolean isListening() {
        return running
                && serverSocket != null
                && serverSocket.isBound()
                && !serverSocket.isClosed();
    }

    public synchronized void shutdown() {
        running = false;
        closeServerSocket();
        pool.shutdownNow();
    }

    private void closeServerSocket() {
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
        serverSocket = null;
    }

    private void acceptLoop() {
        try {
            while (running) {
                ServerSocket listening = serverSocket;
                if (listening == null || listening.isClosed()) break;

                Socket socket = listening.accept();
                socket.setSoTimeout(30_000);
                pool.execute(() -> handle(socket));
            }
        } catch (IOException e) {
            if (running) status("8787 accept 异常 · " + shortError(e));
        } finally {
            synchronized (this) {
                running = false;
                closeServerSocket();
            }
        }
    }

    private void handle(Socket socket) {
        UpstreamRiskCircuit activeRisk=null;
        String localHourChannel=null;
        boolean riskAdmitted=false;
        boolean globalNativeAdmitted=false;
        try (Socket client = socket;
             BufferedInputStream in = new BufferedInputStream(client.getInputStream());
             TrackedOutput out = new TrackedOutput(client.getOutputStream())) {

            CURRENT_OUTPUT.set(out);
            Request request = readRequest(in);
            if (request == null) return;
            if("POST".equals(request.method) &&
                "/v1/chat/completions".equals(request.path)){
                ProxyTrace trace=new ProxyTrace();
                trace.clientStream=isStreamingChatRequest(request);
                LAST_TRACE=trace;
                CURRENT_TRACE.set(trace);
            }

            if ("GET".equals(request.method) &&
                ("/health".equals(request.path)||
                 "/__sidecar_health".equals(request.path)) &&
                !hasExactLocalKey(request)){
                writeJson(out,401,new JSONObject()
                    .put("error","local_instance_auth_required")
                    .put("message","Use this installation's separate Android Keystore local API key"));
                return;
            }
            if ("GET".equals(request.method)
                    && ("/health".equals(request.path)
                    || "/__sidecar_health".equals(request.path))) {
                JSONObject observedOwner=OriginalCoreBridge.diagnoseVisibleHostSocket();
                JSONObject verifiedOwner=OriginalCoreBridge.diagnoseActiveNativeOwner();
                JSONObject overlayOwner=verifiedOwner.optJSONObject("overlayOwner");
                JSONObject ownerContinuity=
                    OriginalCoreBridge.inspectOwnerContinuity(observedOwner);
                writeJson(out, 200, new JSONObject()
                        .put("ok", true)
                        .put("service", "OmniGate Sidecar")
                        .put("listen", "127.0.0.1:8787")
                        .put("upstream", "127.0.0.1:" + OriginalCoreBridge.configuredPort())
                        .put("upstreamReachable", isUpstreamReachable())
                        .put("originalOwnerAlive", OriginalCoreBridge.originalHostAlive())
                        .put("lastAttachmentClientShape", AttachmentApiBridge.lastAttachmentShape())
                        .put("lastAttachmentClientPhase", AttachmentApiBridge.lastAttachmentPhase())
                        .put("lastProxyRequest",lastProxyTrace())
                        .put("nativeConcurrencyInFlight",NATIVE_CHAT_RISK.inFlight())
                        .put("nativeConcurrencyOwnerRequestId",
                            ACTIVE_NATIVE_TRACE==null?-1:ACTIVE_NATIVE_TRACE.id)
                        .put("nativeConcurrencyOwnerStage",
                            ACTIVE_NATIVE_TRACE==null?"none":ACTIVE_NATIVE_TRACE.stage)
                        .put("nativeConcurrencyOwnerAgeMs",
                            ACTIVE_NATIVE_TRACE==null?-1:
                            Math.max(0,android.os.SystemClock.elapsedRealtime()-
                                ACTIVE_NATIVE_TRACE.started))
                        .put("originalServerRunning", OriginalCoreBridge.nativeOwnerRunning())
                        .put("originalLifecycle", OriginalCoreBridge.nativeLifecycleState())
                        .put("observedRuntimeRoute",
                            verifiedOwner.optString("route", "unknown"))
                        .put("verifiedNativeOwner",
                            verifiedOwner.optString("ownerKind", "unknown"))
                        .put("originalSocketOwner",
                            observedOwner.optString("socketOwner", "unknown"))
                        .put("originalOverlayActive",
                            observedOwner.opt("originalOverlayServiceActive"))
                        .put("originalOverlaySocketOwnerVerified",
                            overlayOwner != null && overlayOwner.optBoolean("verified", false))
                        .put("originalOverlaySocketOwnerReason",
                            overlayOwner == null ? "not_inspected" :
                            overlayOwner.optString("reason", "unknown"))
                        .put("originalOverlayCapturedInstance",
                            overlayOwner != null && overlayOwner.optBoolean("capturedInstance",false))
                        .put("originalOwnerHandoffStatus",
                            OriginalCoreBridge.handoffStatus())
                        .put("ownerContinuity",ownerContinuity)
                        .put("originalApiStartStatusHistorical",true)
                        .put("originalSocketBindScope",
                            observedOwner.optString("bindAddressScope", "unknown"))
                        .put("originalWebDriverIdentity",
                            observedOwner.optString("webDriverIdentity", "unknown"))
                        .put("portConflict", OriginalCoreBridge.isPortConflicted())
                        .put("originalApiStartStatus", OriginalCoreBridge.lastStartStatus())
                        .put("autoStartEnabled", GatewayApp.autoStartEnabled())
                        .put("backgroundKeepAliveEnabled",
                            GatewayApp.backgroundKeepAliveEnabled())
                        .put("autoStartStatus",AutoStartRuntime.status())
                        .put("sidecarForegroundServiceRunning",
                            SidecarService.isServiceAlive())
                        .put("publicRelay", GatewayApp.tunnelEnabled())
                        .put("publicRelayClientStarted", RelayRuntime.isStarted())
                        .put("publicRelayWebSocketConnected", RelayRuntime.isConnected())
                        .put("publicRelayStatus", GatewayApp.tunnelStatus()));
                return;
            }

            if ("GET".equals(request.method)
                    && "/__tunnel_probe".equals(request.path)) {
                writeJson(out, 200, new JSONObject()
                        .put("probe", PROBE_VALUE)
                        .put("upstreamReachable", isUpstreamReachable()));
                return;
            }

            if (!request.path.startsWith("/v1/")) {
                writeJson(out, 404, new JSONObject()
                        .put("error", "not_found")
                        .put("message", "OmniGate Sidecar only proxies /v1/* to the frozen original core."));
                return;
            }

            boolean publicRequest =
                    "1".equals(cleanHeader(request.headers.get("x-omnigate-public-relay")));

            if (publicRequest) {
                if (!GatewayApp.tunnelEnabled()||!exactPublicKey(request)||
                    !GatewayApp.localApiKeyMatches(cleanHeader(
                        request.headers.get("x-omnigate-instance-key")))) {
                    writeJson(out, 401, new JSONObject()
                            .put("error", "unauthorized")
                            .put("message", "Invalid OmniGate public API key")
                            .put("authMode", "public-exact"));
                    return;
                }
            } else if (!hasExactLocalKey(request)) {
                writeJson(out, 401, new JSONObject()
                        .put("error", "unauthorized")
                        .put("message", "This Android installation requires its unique local API key")
                        .put("authMode", "localhost-keystore-exact"));
                return;
            }

            // Do not let the URL implementation normalize a different route
            // into a model POST after the exact-path authorization checks.
            if(!MainAccountRoutePolicy.validRoute(request.method,request.path,request.body.length)){
                writeJson(out,400,new JSONObject().put("error","invalid_native_request_route"));
                return;
            }

            // Background naming metadata must not occupy the only native
            // model slot and starve the user's real chat (seen on DeepSeek).
            // The classifier checks SYSTEM/DEVELOPER instructions only.
            // No synthesized title and no automatic model resend.
            if("POST".equals(request.method) &&
                "/v1/chat/completions".equals(request.path) &&
                TitleCompat.isBackgroundTitleRequest(request.body)){
                traceAdmissionRejection("background_auto_title_skipped");
                writeJson(out,422,new JSONObject().put("error",new JSONObject()
                    .put("type","omnigate_background_title")
                    .put("code","browser_background_title_disabled")
                    .put("message","Automatic chat-title generation is not forwarded "+
                        "to a webpage session; primary chat is unaffected.")));
                return;
            }

            // Only a real model-submission request consumes an upstream slot.
            // Health/probe and invalid local authentication do not touch the
            // platform risk counter. Claude and original browser are isolated.
            if("POST".equals(request.method) &&
                ("/v1/chat/completions".equals(request.path) ||
                 "/v1/responses".equals(request.path) ||
                 "/v1/completions".equals(request.path))){
                boolean claude="/v1/chat/completions".equals(request.path)
                    && ClaudeDirectAdapter.isClaude(request.body);
                long riskNow=System.currentTimeMillis();
                if(!claude){
                    // Preserve any pre-migration 'native' global cooldown and
                    // global single-flight bound. Never let a provider switch
                    // bypass a historical platform restriction.
                    UpstreamRiskCircuit.Decision legacy=NATIVE_CHAT_RISK.enter(riskNow);
                    if(!legacy.allowed){
                        traceAdmissionRejection("native_"+legacy.code);
                        writeRiskDenied(out,legacy);return;
                    }
                    globalNativeAdmitted=true;
                    ACTIVE_NATIVE_TRACE=CURRENT_TRACE.get();
                    // Parse only the documented model key, not the prompt
                    // contents. Unknown model or provider selection fail closed.
                    String requestedModel="";
                    try {
                        requestedModel=new JSONObject(new String(request.body,
                            StandardCharsets.UTF_8)).optString("model","");
                    }catch(org.json.JSONException badModel){}
                    ProviderRiskScopes.Selection selection=
                        ProviderRiskScopes.select(
                            OriginalCoreBridge.activeProviderModel(),requestedModel);
                    if(!selection.allowed){
                        writeJson(out,409,new JSONObject().put("error",
                            new JSONObject().put("type","omnigate_provider_guard")
                                .put("code",selection.reason)));
                        return;
                    }
                    activeRisk=riskForProvider(selection.channel);
                    localHourChannel=selection.channel;
                }else {
                    activeRisk=CLAUDE_CHAT_RISK;
                    localHourChannel="claude";
                }
                UpstreamRiskCircuit.Decision admit=activeRisk.enter(riskNow);
                if(!admit.allowed){
                    traceAdmissionRejection("provider_"+admit.code);
                    status("上游请求已熔断 · "+admit.code+" · 未提交原模型");
                    writeRiskDenied(out,admit);
                    return;
                }
                riskAdmitted=true;
            }

            String handoff=request.headers.get(MainAccountRequestGuard.Handoff.HEADER);
            if(handoff!=null&&(publicRequest||!globalNativeAdmitted||
                    !"/v1/chat/completions".equals(request.path))){
                writeJson(out,403,new JSONObject().put("error","invalid_local_request_origin"));
                return;
            }

            // Independently routed official Claude API. It does NOT impersonate
            // claude.ai or share the original Gecko driver. Never expose the
            // caller's Anthropic credential through the public relay path.
            if("POST".equals(request.method) &&
               "/v1/chat/completions".equals(request.path) &&
               ClaudeDirectAdapter.isClaude(request.body)) {
                if(publicRequest){
                    writeJson(out,403,new JSONObject()
                        .put("error","claude_public_relay_disabled")
                        .put("message","Claude API calls are local-only"));
                    return;
                }
                if(!admitLocalHourlySubmission(out,localHourChannel))return;
                ClaudeDirectAdapter.Result answer=ClaudeDirectAdapter.invoke(
                    request.body,cleanHeader(request.headers.get("authorization")),
                    activeRisk);
                boolean stream=false;
                try{stream=new JSONObject(new String(request.body,
                    StandardCharsets.UTF_8)).optBoolean("stream",false);}
                catch(Exception ignored){}
                if(stream && answer.status==200)
                    writeVerifiedAttachmentSse(out,answer.json);
                else writeJson(out,answer.status,answer.json);
                return;
            }

            if (OriginalCoreBridge.isPortConflicted()) {
                writeJson(out, 409, new JSONObject()
                    .put("error", "native_proxy_port_conflict")
                    .put("message", "Native API is configured to the same port 8787 as the proxy")
                    .put("nativePort", OriginalCoreBridge.configuredPort())
                    .put("proxyPort", LISTEN_PORT)
                    .put("hint", "Tap Repair conflict and start native API in OmniGate Settings"));
                return;
            }
            if (!isUpstreamReachable()) {
                traceAdmissionRejection("native_api_not_listening");
                writeJson(out, 503, new JSONObject()
                    .put("error", "native_api_unavailable")
                    .put("message", "Original AI Gateway native API is not listening")
                    .put("expectedPort", OriginalCoreBridge.configuredPort())
                    .put("hint", "Open OmniGate API settings and explicitly start native API"));
                return;
            }

            // Both the visible MainActivity and the original overlay can
            // legitimately own their own API and WebDriver. The overlay is
            // accepted ONLY if Android's captured exact Service instance
            // holds the live loopback socket and the same driver as ApiServer.
            // Static isRunning or TCP connectivity is NEVER enough.
            MainAccountRequestGuard.Binding binding=null;
            if (riskAdmitted) {
                JSONObject currentOwner=OriginalCoreBridge.diagnoseActiveNativeOwner();
                if (!currentOwner.optBoolean("verified", false)
                        && !OriginalCoreBridge.originalOverlayActive()) {
                    // Preserve the previous narrow, verified same-MainActivity
                    // reference recovery; never recover an overlay by guessing.
                    String recovered=OriginalCoreBridge
                        .recoverTrackedMainServerReference();
                    if(recovered.startsWith("PASS"))
                        currentOwner=OriginalCoreBridge.diagnoseActiveNativeOwner();
                }
                if(!currentOwner.optBoolean("verified", false)){
                    JSONObject overlay=currentOwner.optJSONObject("overlayOwner");
                    JSONObject main=OriginalCoreBridge.diagnoseVisibleHostSocket();
                    writeJson(out,409,new JSONObject()
                        .put("error","original_runtime_owner_mismatch")
                        .put("message","Neither the original main nor overlay runtime "+
                            "has a verified live API socket with the same WebDriver; "+
                            "request not sent")
                        .put("observedRuntimeRoute",
                            currentOwner.optString("route", "unknown"))
                        .put("originalSocketOwner",
                            main.optString("socketOwner","unknown"))
                        .put("originalWebDriverIdentity",
                            main.optString("webDriverIdentity","unknown"))
                        .put("originalOverlayServiceActive",
                            OriginalCoreBridge.originalOverlayActive())
                        .put("originalOverlaySocketOwnerVerified",
                            overlay != null && overlay.optBoolean("verified", false))
                        .put("originalOverlayOwnerReason",
                            overlay == null ? "not_inspected" :
                            overlay.optString("reason","unknown"))
                        .put("hint","Keep the generating browser alive. "+
                            "Inspect /health; never force handoff or blindly "+
                            "route to an unknown listener."));
                    return;
                }
                binding=MainAccountRequestGuard.bind(localHourChannel);
                if(binding==null||handoff!=null&&!MainAccountRequestGuard.Handoff.consume(handoff,binding)){
                    traceAdmissionRejection("native_identity_unverified");
                    writeJson(out,409,new JSONObject().put("error","native_identity_unverified"));
                    return;
                }
            }

            // Only validated in-band image/document content enters the
            // attachment bridge. Other requests remain on the frozen core.
            if ("POST".equals(request.method)
                    && "/v1/chat/completions".equals(request.path)) {
                AttachmentApiBridge.Prepared prepared;
                try {
                    prepared=AttachmentApiBridge.prepare(request.body);
                } catch(IllegalArgumentException invalid) {
                    writeJson(out,422,new JSONObject()
                        .put("error",new JSONObject()
                            .put("type","invalid_request_error")
                            .put("code",invalid.getMessage())
                            .put("message","Unsupported or oversized inline attachment request")));
                    AttachmentApiBridge.noteFailure("parse_rejected");
                    status("附件解析拒绝 · 未发送文本回退");
                    return;
                } catch(Exception malformed) {
                    AttachmentApiBridge.noteFailure("malformed_attachment_envelope");
                    writeJson(out,422,new JSONObject()
                        .put("error",new JSONObject()
                            .put("type","invalid_request_error")
                            .put("code","malformed_attachment_envelope")));
                    return;
                }
                if(prepared!=null) {
                    // Older media must not block a newly supported attachment
                    // upload. Redact only historical binaries; preserve the
                    // actual current-turn attachment and explicit provenance.
                    try {
                        byte[] filtered=AttachmentApiBridge.sanitizeHistoricalMedia(
                            prepared.requestBody);
                        if(filtered!=null)
                            prepared=new AttachmentApiBridge.Prepared(filtered,
                                prepared.requestId,prepared.model,
                                prepared.clientRequestedStream);
                    }catch(IllegalArgumentException unsafeHistory){
                        AttachmentApiBridge.noteFailure("historical_media_ambiguous");
                        writeJson(out,422,new JSONObject()
                            .put("error",new JSONObject()
                                .put("type","invalid_request_error")
                                .put("code","historical_media_ambiguous")
                                .put("message","Prior attachment data contains mixed "+
                                    "unrecognized content. No current media or text was "+
                                    "sent; retry with a fresh text-only context.")));
                        return;
                    }
                    if(!admitLocalHourlySubmission(out,localHourChannel))return;
                    AttachmentApiBridge.Result result=
                        AttachmentApiBridge.execute(prepared,binding);
                    if(result.http==200 && prepared.clientRequestedStream) {
                        writeVerifiedAttachmentSse(out,result.body);
                    } else {
                        writeJson(out,result.http,result.body);
                    }
                    return;
                }
                if(AttachmentApiBridge.hasAttachmentSignal(request.body)){
                    AttachmentApiBridge.noteFailure("unsupported_client_attachment_schema");
                    writeJson(out,422,new JSONObject()
                        .put("error",new JSONObject()
                            .put("type","invalid_request_error")
                            .put("code","unsupported_client_attachment_schema")
                            .put("message","Image/file is present in request but does not match a "+
                                "supported inline format. Nothing was sent to the website.")));
                    return;
                }
            }
            if("POST".equals(request.method) &&
                "/v1/responses".equals(request.path) &&
                AttachmentApiBridge.hasAttachmentSignal(request.body)){
                AttachmentApiBridge.noteFailure("responses_attachment_not_supported");
                writeJson(out,422,new JSONObject()
                    .put("error",new JSONObject()
                        .put("type","invalid_request_error")
                        .put("code","responses_attachment_not_supported")
                        .put("message","Multimodal Responses API payloads require a "+
                            "separate adapter. No text-only fallback was sent.")));
                return;
            }

            // Old attachments are not fresh upload attempts. A client may
            // send old media again as history while asking a completely
            // independent text question. Remove only opaque historical media,
            // mark it unavailable, and continue the current text task.
            // Current unsupported media has already been rejected above.
            if("POST".equals(request.method) &&
                    "/v1/chat/completions".equals(request.path)){
                try {
                    byte[] textSafe=AttachmentApiBridge.sanitizeHistoricalMedia(
                        request.body);
                    if(textSafe!=null)
                        request=new Request(request.method,request.path,
                            request.version,request.headers,textSafe);
                }catch(IllegalArgumentException unsafeHistory){
                    AttachmentApiBridge.noteFailure("historical_media_ambiguous");
                    writeJson(out,422,new JSONObject()
                        .put("error",new JSONObject()
                            .put("type","invalid_request_error")
                            .put("code","historical_media_ambiguous")
                            .put("message","Unsupported mixed prior attachment "+
                                "content; this text request was not dispatched.")));
                    return;
                }catch(Exception malformedHistory){
                    AttachmentApiBridge.noteFailure("historical_media_parse_failed");
                    writeJson(out,422,new JSONObject()
                        .put("error",new JSONObject()
                            .put("type","invalid_request_error")
                            .put("code","historical_media_parse_failed")));
                    return;
                }
            }

            // Keep ordinary requests unchanged. Minis' known non-streaming
            // auto-title system instruction is translated into ONE explicit
            // user message, so the webpage can really submit it. No fake
            // title is generated locally and no automatic retry is allowed.
            boolean titleRequest=false;
            if("POST".equals(request.method) &&
                    "/v1/chat/completions".equals(request.path)){
                try{
                    TitleCompat.Prepared title=TitleCompat.prepare(request.body);
                    if(title!=null){
                        request=new Request(request.method,request.path,
                            request.version,request.headers,title.body);
                        titleRequest=true;
                    }
                }catch(org.json.JSONException invalid){
                    writeJson(out,422,new JSONObject()
                        .put("error","title_request_rejected")
                        .put("message",invalid.getMessage()));
                    return;
                }
            }
            if(riskAdmitted && !admitLocalHourlySubmission(out,localHourChannel))return;
            proxyToFrozenCore(request, out, titleRequest, activeRisk,binding);
        } catch (Throwable e) {
            ProxyTrace trace=CURRENT_TRACE.get();
            if(trace!=null){
                trace.error=e.getClass().getSimpleName();
                trace.stage="transport_exception";
            }
            status("Sidecar 请求异常 · " + e.getClass().getSimpleName());
            // Previously an exception before the first HTTP header could
            // silently close the socket, producing DSH [0] no reply.
            // Never write a second response if bytes have already started.
            try{
                TrackedOutput active=CURRENT_OUTPUT.get();
                if(active!=null && !active.started()){
                    writeJson(active,502,new JSONObject().put("error",
                        new JSONObject().put("type","omnigate_transport_error")
                            .put("code","native_response_transport_failed")
                            .put("cause",e.getClass().getSimpleName())));
                }
            }catch(Throwable ignored){}
        } finally {
            if(riskAdmitted && activeRisk!=null)activeRisk.exit();
            if(globalNativeAdmitted){
                NATIVE_CHAT_RISK.exit();
                if(ACTIVE_NATIVE_TRACE==CURRENT_TRACE.get())
                    ACTIVE_NATIVE_TRACE=null;
            }
            ProxyTrace trace=CURRENT_TRACE.get();
            if(trace!=null && "response_started".equals(trace.stage))
                trace.stage="response_returned";
            CURRENT_TRACE.remove();
            CURRENT_OUTPUT.remove();
        }
    }

    /**
     * No platform claims: local per-hour count is reserved immediately before
     * outbound submission, after authentication/model/owner/media validation.
     * Inexact Token totals are never fabricated for webpage-backed adapters.
     */
    /** Constant-only reject reason: intentionally excludes user text and secrets. */
    private static void traceAdmissionRejection(String code){
        ProxyTrace current=CURRENT_TRACE.get();
        if(current!=null)current.admissionRejection=code;
    }

    private boolean admitLocalHourlySubmission(
            BufferedOutputStream out,String channel)
            throws IOException,org.json.JSONException {
        // These are separate failure domains. A broken account binding
        // is NEVER a local budget failure and must NEVER be auto-retried.
        final MainAccountRoutePolicy.Decision route;
        try {
            route=MainAccountRequestGuard.evaluate(
                GatewayApp.applicationContext(),channel);
        }catch(RuntimeException invalidBinding){
            traceAdmissionRejection("main_target_validation_unavailable");
            writeJson(out,409,new JSONObject().put("error",new JSONObject()
                .put("type","omnigate_main_account_guard")
                .put("code","main_target_validation_unavailable")
                .put("detail","TARGET_STATE_UNAVAILABLE")
                .put("message","Local primary-account binding cannot be verified; "+
                    "request not submitted. Check selected account and native owner.")));
            return false;
        }
        if(!route.allowed){
            traceAdmissionRejection("main_account_"+route.outcome.name());
            JSONObject owner=OriginalCoreBridge.diagnoseActiveNativeOwner();
            writeJson(out,409,new JSONObject().put("error",new JSONObject()
                .put("type","omnigate_main_account_guard")
                .put("code","main_execution_context_not_bound")
                .put("detail",route.outcome.name())
                .put("owner_route",owner.optString("route","unknown"))
                .put("handoff_status",OriginalCoreBridge.handoffStatus())
                .put("message","Chosen isolated browser profile is not the verified "+
                    "native 8787 execution session; nothing was submitted")));
            return false;
        }
        try {
            LocalHourlyApiQuota.Decision decision=LocalHourlyApiQuota.admit(
                GatewayApp.applicationContext(),channel,System.currentTimeMillis());
            if(decision.allowed)return true;
            traceAdmissionRejection("local_hour_request_limit");
            writeJson(out,429,new JSONObject().put("error",new JSONObject()
                .put("type","omnigate_local_hour_budget")
                .put("code",decision.code)
                .put("message","User-configured local rolling-hour request cap; "+
                    "does not reset an official provider hold")
                .put("retry_after_seconds",decision.retrySeconds)));
            return false;
        }catch(RuntimeException unavailable){
            traceAdmissionRejection("local_hour_budget_storage_unavailable");
            writeJson(out,503,new JSONObject().put("error",new JSONObject()
                .put("type","omnigate_local_hour_budget")
                .put("code","local_hour_budget_unavailable")
                .put("message","Local budget storage unavailable; request not submitted")));
            return false;
        }
    }

    private void proxyToFrozenCore(Request request, BufferedOutputStream clientOut,
            boolean titleRequest,UpstreamRiskCircuit activeRisk,MainAccountRequestGuard.Binding binding)
            throws IOException, org.json.JSONException {
        HttpURLConnection upstream = null;
        InputStream upstreamBody = null;
        // Read-only snapshot BEFORE posting to 1604. Never post twice.
        NativeEmptyAnchor currentAnswerAnchor=captureNativeEmptyAnchor(request,binding);
        try {
            if (OriginalCoreBridge.isPortConflicted())
                throw new IOException("native_proxy_port_conflict: 8787 -> 8787 prohibited");
            // Even a bodyless model-list request carries an upstream key.
            // A responding TCP port alone cannot authorize its disclosure.
            int port=binding==null?OriginalCoreBridge.configuredPort():binding.port;
            NativeGeckoContextInspector.Endpoint reader=null;
            if(binding==null){
                try{reader=OriginalCoreBridge.verifiedEndpoint();}
                catch(Exception missing){throw new IOException("native_reader_unverified");}
                if(port!=OriginalCoreBridge.configuredPort())throw new IOException("native_reader_port_changed");
            }
            URL url = new URL(
                    "http://127.0.0.1:" + port
                            + request.path);
            upstream = (HttpURLConnection) url.openConnection(java.net.Proxy.NO_PROXY);
            upstream.setRequestMethod(request.method);
            upstream.setConnectTimeout(10_000);

            // Deliberately no response/read timeout. The original provider page owns
            // generation completion. Sidecar must not cut a long/thinking answer short.
            upstream.setReadTimeout(0);
            upstream.setInstanceFollowRedirects(false);
            upstream.setUseCaches(false);

            for (Map.Entry<String, String> entry : request.headers.entrySet()) {
                String name = entry.getKey();
                String lower = name.toLowerCase(Locale.ROOT);
                if (isHopByHop(lower)||MainAccountRoutePolicy.privateHeader(lower)
                        || "host".equals(lower)
                        || "content-length".equals(lower)
                        || "authorization".equals(lower)
                        || "x-api-key".equals(lower)
                        || "x-dsh-gateway-token".equals(lower)
                        || "x-omnigate-public-relay".equals(lower)
                        || "x-omnigate-instance-key".equals(lower)) {
                    continue;
                }
                upstream.setRequestProperty(name, entry.getValue());
            }

            String upstreamKey = GatewayApp.upstreamApiKey();
            if (upstreamKey.isEmpty()) upstreamKey = OriginalCoreBridge.originalApiKey();
            if (!upstreamKey.isEmpty()) {
                upstream.setRequestProperty(
                        "Authorization",
                        "Bearer " + upstreamKey);
            }

            // Do not silently mutate stream:true to stream:false. The v0.10.7
            // experimental path did so, changing how the frozen native API
            // handles requests and causing an avoidable compatibility risk.
            // Keep the exact original request for the frozen 1604 owner.
            byte[] nativeBody=request.body;
            if (nativeBody.length > 0) {
                upstream.setDoOutput(true);
                upstream.setFixedLengthStreamingMode(nativeBody.length);
                if(binding==null||!binding.current()){
                    writeJson(clientOut,409,new JSONObject().put("error","native_owner_changed_before_submission"));
                    return;
                }
                try (OutputStream bodyOut = upstream.getOutputStream()) {
                    binding.requireCurrent();
                    bodyOut.write(nativeBody);
                    bodyOut.flush();
                }
            }
            traceStage("waiting_native_response_headers");
            int statusCode = upstream.getResponseCode();
            if(reader!=null){
                try{
                    if(!reader.same(OriginalCoreBridge.verifiedEndpoint())||port!=OriginalCoreBridge.configuredPort())
                        throw new IOException("native_reader_changed");
                }catch(Exception lost){throw new IOException("native_reader_unverified");}
            }
            if(binding!=null&&!binding.current()){
                writeJson(clientOut,502,new JSONObject().put("error","native_owner_changed_delivery_unknown_do_not_retry"));
                return;
            }
            if(activeRisk!=null){
                activeRisk.observe(statusCode,
                    upstream.getHeaderField("Retry-After"),
                    upstream.getHeaderField("cf-mitigated"),null,
                    upstream.getHeaderField("x-ratelimit-remaining-requests"),
                    upstream.getHeaderField("x-ratelimit-reset-requests"),
                    System.currentTimeMillis());
                activeRisk.observeTokenBudget(
                    upstream.getHeaderField("x-ratelimit-remaining-tokens"),
                    upstream.getHeaderField("x-ratelimit-reset-tokens"),
                    System.currentTimeMillis());
                // OpenAI-compatible API headroom only if ALL three supplied
                // fields describe one response's actual enforced limits.
                activeRisk.observeOfficialHeadroom(
                    upstream.getHeaderField("x-ratelimit-remaining-requests"),
                    upstream.getHeaderField("x-ratelimit-limit-requests"),
                    upstream.getHeaderField("x-ratelimit-reset-requests"),
                    false,System.currentTimeMillis());
                activeRisk.observeOfficialHeadroom(
                    upstream.getHeaderField("x-ratelimit-remaining-tokens"),
                    upstream.getHeaderField("x-ratelimit-limit-tokens"),
                    upstream.getHeaderField("x-ratelimit-reset-tokens"),
                    true,System.currentTimeMillis());
            }
            ProxyTrace trace=CURRENT_TRACE.get();
            if(trace!=null)trace.upstreamCode=statusCode;
            Map<String, String> responseHeaders = new LinkedHashMap<>();
            for (Map.Entry<String, java.util.List<String>> e
                    : upstream.getHeaderFields().entrySet()) {
                if (e.getKey() == null
                        || e.getValue() == null
                        || e.getValue().isEmpty()) {
                    continue;
                }
                String lower = e.getKey().toLowerCase(Locale.ROOT);
                if (isHopByHop(lower)||MainAccountRoutePolicy.privateHeader(lower)
                        || "content-length".equals(lower)) {
                    continue;
                }
                responseHeaders.put(e.getKey(), e.getValue().get(0));
            }

            upstreamBody = statusCode >= 400
                    ? upstream.getErrorStream()
                    : upstream.getInputStream();
            if(binding!=null&&upstreamBody!=null)upstreamBody=binding.guardResponse(upstreamBody);
            if(trace!=null){
                trace.upstreamKind=isPlainSseResponse(responseHeaders)?
                    "sse":isJsonResponse(responseHeaders)?"json":"other";
                trace.stage="upstream_headers_received";
            }

            // Native DeepSeek SSE must be transferred as bytes become
            // available. Do not run a prefix filter that buffers multiple
            // events, and do not replay the final result after EOF.
            if(upstreamBody!=null && statusCode==200 &&
                "POST".equals(request.method) &&
                "/v1/chat/completions".equals(request.path) &&
                isStreamingChatRequest(request) &&
                isDeepSeekNativeChatRequest(request) &&
                isPlainSseResponse(responseHeaders)){
                responseHeaders.put("X-OmniGate-Stream-Mode","native-sse-direct");
                proxyDirectNativeSse(upstreamBody,clientOut,responseHeaders,
                    currentAnswerAnchor);
                return;
            }

            // The original native core may return a completed JSON object
            // even when the OpenAI-compatible client asked for stream:true.
            // Passing that JSON to an SSE parser yields a UI-level "no reply".
            // Convert only a VERIFIED completed JSON message, including any
            // tool calls, into well-formed Chat Completions SSE events.
            if (upstreamBody != null && statusCode == 200 &&
                "POST".equals(request.method) &&
                "/v1/chat/completions".equals(request.path) &&
                isStreamingChatRequest(request) &&
                isJsonResponse(responseHeaders)) {
                proxyCompletedJsonAsSse(upstreamBody, clientOut);
                return;
            }

            // Streaming replies can have an artificial "ChatGPT 说：" label
            // split across SSE delta frames. Remove ONLY that leading label.
            // Never change reasoning, tool calls, later content or stream timing
            // after the first speaker prefix has been decided.
            if (upstreamBody != null && statusCode == 200 &&
                "POST".equals(request.method) &&
                "/v1/chat/completions".equals(request.path) &&
                isStreamingChatRequest(request) &&
                isPlainSseResponse(responseHeaders)) {
                proxyNormalizedSseReply(upstreamBody, clientOut, statusCode,
                    responseHeaders);
                return;
            }

            // The normalized JSON branch owns the complete downstream response,
            // including exactly one HTTP status/header block. Previously a
            // chunked 200 head was written here first and the JSON branch wrote
            // a second head into the body, corrupting non-streaming replies.
            // Keep the original upstream draining even if the client disconnects.
            if (upstreamBody != null && statusCode == 200 &&
                "POST".equals(request.method) &&
                "/v1/chat/completions".equals(request.path) &&
                isNonStreamingChatRequest(request) &&
                isJsonResponse(responseHeaders)) {
                proxyNormalizedJsonReply(upstreamBody, clientOut, statusCode,
                        responseHeaders, titleRequest);
                return;
            }

            boolean downstreamOpen = true;
            try {
                writeChunkedResponseHead(clientOut, statusCode, responseHeaders);
            } catch (IOException downstreamClosed) {
                // A disconnected Minis/DSH client must never cancel provider work.
                downstreamOpen = false;
                status("客户端已断开 · 原版网页回答继续后台完成");
            }

            if (upstreamBody == null) {
                if (downstreamOpen) {
                    try {
                        writeFinalChunk(clientOut);
                    } catch (IOException ignored) {
                    }
                }
                return;
            }

            byte[] buffer = new byte[16 * 1024];
            int n;
            while ((n = upstreamBody.read(buffer)) >= 0) {
                if (n == 0) continue;

                if (downstreamOpen) {
                    try {
                        writeChunk(clientOut, buffer, n);
                    } catch (IOException downstreamClosed) {
                        downstreamOpen = false;
                        status("客户端已断开 · 原 1601 回答继续后台完成");
                    }
                }
                // If downstream is gone, intentionally continue reading/discarding
                // until upstream EOF. This protects the original app from an avoidable
                // client_disconnected cancellation cascade.
            }

            if (downstreamOpen) {
                try {
                    writeFinalChunk(clientOut);
                } catch (IOException ignored) {
                }
            }
        } finally {
            if (upstreamBody != null) {
                try {
                    upstreamBody.close();
                } catch (IOException ignored) {
                }
            }
            if (upstream != null) {
                upstream.disconnect();
            }
        }
    }

    public static boolean isUpstreamReachable() {
        // Reject loopback self-proxy even though 127.0.0.1:8787 is listening.
        return OriginalCoreBridge.isListening();
    }

    private boolean hasExactLocalKey(Request request) {
        String auth=cleanHeader(request.headers.get("authorization"));
        String token="";
        int space=auth.indexOf(' ');
        if(space>0 && "bearer".equalsIgnoreCase(auth.substring(0,space).trim()))
            token=cleanHeader(auth.substring(space+1));
        // Do not accept arbitrary nonempty keys, Basic auth, or the
        // potentially cloned/public Relay API key for localhost.
        return GatewayApp.localApiKeyMatches(token)
            || GatewayApp.localApiKeyMatches(
                cleanHeader(request.headers.get("x-api-key")))
            || GatewayApp.localApiKeyMatches(
                cleanHeader(request.headers.get("x-dsh-gateway-token")));
    }

    private boolean exactPublicKey(Request request) {
        String expected = GatewayApp.apiKey();
        if (expected.isEmpty()) return false;

        String auth = cleanHeader(request.headers.get("authorization"));
        if (expected.equals(auth)) return true;

        int space = auth.indexOf(' ');
        if (space > 0
                && "bearer".equalsIgnoreCase(auth.substring(0, space).trim())
                && expected.equals(cleanHeader(auth.substring(space + 1)))) {
            return true;
        }

        return expected.equals(cleanHeader(request.headers.get("x-api-key")))
                || expected.equals(
                        cleanHeader(request.headers.get("x-dsh-gateway-token")));
    }

    private Request readRequest(BufferedInputStream in) throws IOException {
        String requestLine = readLine(in, 16 * 1024);
        if (requestLine == null || requestLine.trim().isEmpty()) return null;

        String[] first = requestLine.split(" ", 3);
        if (first.length < 2) {
            throw new IOException("invalid HTTP request line");
        }

        String method = first[0].trim().toUpperCase(Locale.ROOT);
        String path = first[1].trim();
        String version = first.length >= 3 ? first[2].trim() : "HTTP/1.1";

        Map<String, String> headers = new LinkedHashMap<>();
        int headerBytes = requestLine.length();

        while (true) {
            String line = readLine(in, 32 * 1024);
            if (line == null) throw new EOFException("unexpected EOF in headers");
            headerBytes += line.length();
            if (headerBytes > 96 * 1024) {
                throw new IOException("headers too large");
            }
            if (line.isEmpty()) break;

            int colon = line.indexOf(':');
            if (colon<=0||line.charAt(0)==' '||line.charAt(0)=='\t'||
                    !line.substring(0,colon).matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+"))
                throw new IOException("invalid HTTP header");
            String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            if(headers.containsKey(name)&&MainAccountRoutePolicy.singletonHeader(name))
                throw new IOException("ambiguous_request_header");
            headers.put(name, value);
        }

        byte[] body = new byte[0];
        String transferEncoding=headers.get("transfer-encoding");
        if(transferEncoding!=null)transferEncoding=transferEncoding.toLowerCase(Locale.ROOT);
        if(transferEncoding!=null&&(!"chunked".equals(transferEncoding)||
                headers.containsKey("content-length")))throw new IOException("ambiguous_request_framing");
        if ("chunked".equals(transferEncoding)) {
            body = readChunkedBody(in);
        } else {
            int contentLength = parseContentLength(headers.get("content-length"));
            if (contentLength > MAX_BODY_BYTES) {
                throw new IOException("request body exceeds 64 MiB");
            }
            if (contentLength > 0) {
                body = readExact(in, contentLength);
            }
        }

        return new Request(method, path, version, headers, body);
    }

    private byte[] readChunkedBody(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        while (true) {
            String sizeLine = readLine(in, 1024);
            if (sizeLine == null) throw new EOFException("chunk size EOF");
            int semi = sizeLine.indexOf(';');
            String sizeHex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();

            int size;
            if(!sizeHex.matches("[0-9a-fA-F]+"))throw new IOException("invalid chunk size");
            try {
                size = Integer.parseInt(sizeHex, 16);
            } catch (NumberFormatException e) {
                throw new IOException("invalid chunk size", e);
            }

            if (size == 0) {
                while (true) {
                    String trailer = readLine(in, 32 * 1024);
                    if(trailer==null)throw new EOFException("incomplete chunked body");
                    if(trailer.isEmpty())break;
                }
                break;
            }

            if (size < 0 || size > MAX_BODY_BYTES-out.size()) {
                throw new IOException("chunked request body exceeds 64 MiB");
            }

            out.write(readExact(in, size));
            String after = readLine(in, 4);
            if (after==null||!after.isEmpty())throw new IOException("invalid chunk terminator");
        }

        return out.toByteArray();
    }

    private byte[] readExact(InputStream in, int length) throws IOException {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int n = in.read(data, offset, length - offset);
            if (n < 0) throw new EOFException("unexpected body EOF");
            offset += n;
        }
        return data;
    }

    private String readLine(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int previous = -1;

        while (out.size() <= maxBytes) {
            int b = in.read();
            if (b < 0) {
                if (out.size() == 0) return null;
                throw new EOFException("incomplete HTTP line");
            }

            if (previous == '\r' && b == '\n') {
                byte[] raw = out.toByteArray();
                int len = raw.length > 0 && raw[raw.length - 1] == '\r'
                        ? raw.length - 1
                        : raw.length;
                return new String(raw, 0, len, StandardCharsets.ISO_8859_1);
            }

            if(b=='\n'||previous=='\r'||b==0)throw new IOException("invalid HTTP line break");
            out.write(b);
            previous = b;
        }

        if (out.size() > maxBytes) {
            throw new IOException("HTTP line too large");
        }

        return new String(out.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private int parseContentLength(String value) throws IOException {
        if(value==null)return 0;
        String v=value.trim();
        if(!v.matches("[0-9]+"))throw new IOException("invalid content-length");
        try {
            long length = Long.parseLong(v);
            if (length < 0 || length > Integer.MAX_VALUE) {
                throw new IOException("invalid content-length");
            }
            return (int) length;
        } catch (NumberFormatException e) {
            throw new IOException("invalid content-length", e);
        }
    }

    private static boolean isStreamingChatRequest(Request request) {
        if(request.body==null || request.body.length>512*1024)return false;
        try {
            return new JSONObject(new String(request.body,
                StandardCharsets.UTF_8)).optBoolean("stream",false);
        } catch (Exception ignored) { return false; }
    }
    /** DeepSeek only. The original response already contains real SSE.
     * Any buffering or reassembly here destroys its transport timing.
     * This never changes the original generation lifecycle.
     */
    private static boolean isDeepSeekNativeChatRequest(Request request){
        try{
            JSONObject body=new JSONObject(new String(request.body,
                StandardCharsets.UTF_8));
            String model=body.optString("model","");
            return "deepseek-chat".equals(model) ||
                "deepseek-reasoner".equals(model) ||
                model.startsWith("deepseek-chat-");
        }catch(Exception ignored){return false;}
    }
    /** Passive, bounded SSE delta timing probe. Observes the bytes BEFORE they
     * are forwarded but never mutates, buffers transport, or logs content.
     * A line can span native socket reads; no unbounded accumulation.
     */
    private static final class NativeSseContentProbe {
        private final ByteArrayOutputStream line=new ByteArrayOutputStream();
        private boolean oversizeLine=false;
        private final ProxyTrace tr;
        // Transport decisions must never depend on optional ThreadLocal
        // diagnostics. Loss of telemetry cannot convert live SSE into an
        // EOF-only response or bypass the empty-response recovery guard.
        private final SseMeaningfulGate signal=new SseMeaningfulGate();
        NativeSseContentProbe(ProxyTrace trace){this.tr=trace;}
        boolean hasMeaningfulDelta(){return signal.isReady();}
        void observe(byte[] bytes,int count){
            if(bytes==null)return;
            for(int i=0;i<count;i++){
                int ch=bytes[i]&255;
                if(ch==10){
                    if(!oversizeLine)consume(line.toByteArray());
                    else if(tr!=null)tr.nativeSseUnparsedEvents++;
                    line.reset();oversizeLine=false;
                }else if(!oversizeLine){
                    if(line.size()<32*1024)line.write(ch);
                    else{oversizeLine=true;line.reset();}
                }
            }
        }
        private void consume(byte[] raw){
            if(raw.length<5)return;
            String data=new String(raw,StandardCharsets.UTF_8).trim();
            if(!data.startsWith("data:"))return;
            if(tr!=null)tr.nativeSseDataEvents++;
            data=data.substring(5).trim();
            long at=tr==null?-1:Math.max(0,
                android.os.SystemClock.elapsedRealtime()-tr.started);
            if("[DONE]".equals(data)){
                if(tr!=null)tr.nativeSseDoneMs=at;
                return;
            }
            if(data.isEmpty()){
                if(tr!=null)tr.nativeSseControlEvents++;
                return;
            }
            try{
                JSONObject event=new JSONObject(data);
                JSONArray choices=event.optJSONArray("choices");
                JSONObject choice=choices==null?null:choices.optJSONObject(0);
                JSONObject delta=choice==null?null:choice.optJSONObject("delta");
                // A role, heartbeat, reasoning delta, usage or metadata is
                // not visible answer content.
                Object content=delta==null?null:delta.opt("content");
                boolean hasText=(content instanceof String &&
                    !((String)content).isEmpty()) ||
                    (content instanceof JSONArray &&
                    ((JSONArray)content).length()>0);
                boolean toolCall=delta!=null &&
                    ((delta.optJSONArray("tool_calls")!=null &&
                      delta.optJSONArray("tool_calls").length()>0) ||
                     delta.optJSONObject("function_call")!=null);
                // A finish_reason alone does not prove any real tool_call delta.
                // If the native stream terminates with "tool_calls" but no
                // tool payload, retain the verified-empty-response guard.
                boolean hasTool=toolCall;
                signal.observe(hasText,hasTool);
                if(tr!=null){
                    if(hasTool)tr.nativeSseToolCallEvents++;
                    if(hasText){
                        tr.nativeSseContentEvents++;
                        if(tr.nativeSseFirstContentMs<0)
                            tr.nativeSseFirstContentMs=at;
                        tr.nativeSseLastContentMs=at;
                    }else{
                        tr.nativeSseControlEvents++;
                    }
                }
            }catch(Exception unparsable){
                // No payload or schema is included in diagnostics.
                if(tr!=null)tr.nativeSseUnparsedEvents++;
            }
        }
    }

    /** Only the currently verified native listener and the existing web page
     * may supply a late answer. This is an observation, never a second POST.
     */
    private static final class NativeEmptyAnchor {
        final int sequence;
        final String ownerKind, baselineAnswer, model;
        final MainAccountRequestGuard.Binding binding;
        NativeEmptyAnchor(int seq,String owner,String baseline,String modelName,MainAccountRequestGuard.Binding binding){
            this.binding=binding;
            sequence=seq;ownerKind=owner;baselineAnswer=baseline;model=modelName;
        }
    }
    private static NativeEmptyAnchor captureNativeEmptyAnchor(Request request,MainAccountRequestGuard.Binding binding){
        if(!"POST".equals(request.method) ||
           !"/v1/chat/completions".equals(request.path) ||
           !isStreamingChatRequest(request) ||
           !isDeepSeekNativeChatRequest(request) ||
           AttachmentApiBridge.hasAttachmentSignal(request.body))return null;
        try{
            JSONObject data=new JSONObject(new String(request.body,
                StandardCharsets.UTF_8));
            // Tools definitions may be present in DSH system capabilities
            // even for an ordinary user text turn. The *response* must be
            // checked for tool calls rather than banning those requests.
            JSONArray messages=data.optJSONArray("messages");
            JSONObject last=messages==null||messages.length()==0?
                null:messages.optJSONObject(messages.length()-1);
            if(last==null||!"user".equals(last.optString("role","")) ||
               !(last.opt("content") instanceof String))return null;
            JSONObject owner=OriginalCoreBridge.diagnoseActiveNativeOwner();
            if(!owner.optBoolean("verified",false))return null;
            String ownerKind=owner.optString("ownerKind","");
            if(!"main".equals(ownerKind)&&!"overlay".equals(ownerKind))
                return null;
            JSONObject page=OriginalCoreBridge.diagnoseVerifiedApiPage();
            JSONObject state=OriginalCoreBridge.inspectVerifiedApiAnswer();
            if(!"deepseek".equalsIgnoreCase(page.optString("provider","")) ||
               page.optBoolean("generationRaw",true) ||
               state.optBoolean("generating",true) ||
               page.optBoolean("autoRolloverActive",false))return null;
            int previousSeq=page.optInt("lastSubmissionSequence",-1);
            if(previousSeq<0||binding==null||!binding.current())return null;
            return new NativeEmptyAnchor(previousSeq,ownerKind,
                state.optString("answer",""),data.optString("model","deepseek-chat"),binding);
        }catch(Throwable unavailable){return null;}
    }

    private void sendNativeRecoveredText(BufferedOutputStream output,
            NativeEmptyAnchor anchor,String increment,boolean first)
            throws IOException,org.json.JSONException {
        JSONObject delta=new JSONObject();
        if(first)delta.put("role","assistant");
        delta.put("content",increment);
        JSONObject chunk=new JSONObject()
            .put("id","chatcmpl-omnigate-verified-native-recovery")
            .put("object","chat.completion.chunk")
            .put("created",System.currentTimeMillis()/1000)
            .put("model",anchor.model)
            .put("choices",new JSONArray().put(new JSONObject()
                .put("index",0).put("delta",delta)
                .put("finish_reason",JSONObject.NULL)));
        writeStaticSseData(output,chunk.toString());
    }
    // Identical SSE framing to writeSseData, but callable from the static
    // helper. No content is recorded in logs or /health.
    private void writeStaticSseData(BufferedOutputStream output,String data)
            throws IOException {
        byte[] bytes=("data: "+data+"\n\n").getBytes(StandardCharsets.UTF_8);
        writeChunk(output,bytes,bytes.length);
    }
    private void writeNativeRecoveryError(BufferedOutputStream output,
            String code)throws IOException,org.json.JSONException{
        writeStaticSseData(output,new JSONObject().put("error",
            new JSONObject().put("type","omnigate_native_empty_reply")
                .put("code",code)).toString());
    }

    /**
     * The frozen ApiServer sometimes emits only role/stop/[DONE] at ~10 s
     * despite the verified DeepSeek page continuing to generate. Preserve
     * the DSH SSE connection and recover ONLY the exact next confirmed turn.
     * Bound recovery at five minutes, never click send/Stop, never rotate ports.
     * No fabricated answer and no successful [DONE] if correlation fails.
     */
    private void recoverNativeEmptyAnswer(BufferedOutputStream output,
            NativeEmptyAnchor anchor,ProxyTrace tr)
            throws IOException,org.json.JSONException {
        if(anchor==null){
            // Distinguish a stale/mismatched private page bridge from a real
            // model reply correlation failure. This path NEVER clicks Send,
            // retries a model request, or fabricates a successful answer.
            String code="cannot_correlate_current_turn";
            try{
                JSONObject page=OriginalCoreBridge.diagnoseVerifiedApiPage();
                if(!page.has("lastSubmissionSequence") ||
                   !page.has("deepseekSubmissionStatus")){
                    code="bridge_submission_contract_missing";
                }else if(!"submitted_confirmed".equals(
                    page.optString("deepseekSubmissionStatus",""))){
                    code="native_send_not_confirmed";
                }
            }catch(Throwable ignored){}
            if(tr!=null)tr.nativeEmptyRecovery="no_verified_pre_submit_anchor:"+code;
            writeNativeRecoveryError(output,code);
            return;
        }
        long deadline=android.os.SystemClock.elapsedRealtime()+300000;
        long lastHeartbeat=android.os.SystemClock.elapsedRealtime();
        String delivered="",previous="";
        long stableSince=0;
        int stablePolls=0;
        boolean emitted=false;
        if(tr!=null)tr.nativeEmptyRecovery="waiting_for_verified_web_answer";
        while(android.os.SystemClock.elapsedRealtime()<deadline){
            try{
                JSONObject owner=OriginalCoreBridge.diagnoseActiveNativeOwner();
                if(!owner.optBoolean("verified",false) ||
                   !anchor.ownerKind.equals(owner.optString("ownerKind",""))||!anchor.binding.current()){
                    if(tr!=null)tr.nativeEmptyRecovery="owner_changed";
                    writeNativeRecoveryError(output,"verified_owner_changed");
                    return;
                }
                JSONObject page=OriginalCoreBridge.diagnoseVerifiedApiPage();
                if(!"deepseek".equalsIgnoreCase(page.optString("provider","")) ||
                   page.optBoolean("autoRolloverActive",false) ||
                   page.optInt("lastSubmissionSequence",-1)>anchor.sequence+1){
                    if(tr!=null)tr.nativeEmptyRecovery="session_changed";
                    writeNativeRecoveryError(output,"conversation_changed");
                    return;
                }
                boolean matched=page.optInt("lastSubmissionSequence",-1)==anchor.sequence+1
                    && "submitted_confirmed".equals(
                        page.optString("deepseekSubmissionStatus",""))
                    && page.optBoolean("assistantReplyChangedSinceSend",false);
                if(matched){
                    JSONObject state=OriginalCoreBridge.inspectVerifiedApiAnswer();
                    if(!anchor.binding.current()||OriginalCoreBridge.diagnoseVerifiedApiPage()
                            .optInt("lastSubmissionSequence",-1)!=anchor.sequence+1){
                        writeNativeRecoveryError(output,"verified_session_changed");
                        return;
                    }
                    String text=TitleCompat.stripSpeakerPrefix(
                        state.optString("answer",""));
                    int reportedLen=page.optInt("assistantReplyChars",-1);
                    if(!text.trim().isEmpty() &&
                       !text.equals(TitleCompat.stripSpeakerPrefix(anchor.baselineAnswer)) &&
                       reportedLen==state.optString("answer","").length()){
                        if(!text.equals(previous)){
                            previous=text;stableSince=android.os.SystemClock.elapsedRealtime();
                            stablePolls=1;
                        }else stablePolls++;
                        boolean stillGenerating=page.optBoolean("generationRaw",true) ||
                            state.optBoolean("generating",true) ||
                            page.optLong("generationLeaseRemainingMs",0)>0;
                        int stableChars=stillGenerating?
                            Math.max(0,text.length()-12):text.length();
                        if(stableChars>0 && stableChars<text.length() &&
                           Character.isHighSurrogate(text.charAt(stableChars-1)))
                            stableChars--;
                        String ready=text.substring(0,stableChars);
                        if(!ready.startsWith(delivered)){
                            if(tr!=null)tr.nativeEmptyRecovery="answer_prefix_mutated";
                            writeNativeRecoveryError(output,"answer_changed_after_delivery");
                            return;
                        }
                        // A stable prefix may be sent while still generating;
                        // the entire tail requires observed natural completion.
                        if(ready.length()>delivered.length() &&
                           (stablePolls>=2 || !stillGenerating)){
                            sendNativeRecoveredText(output,anchor,
                                ready.substring(delivered.length()),!emitted);
                            emitted=true;delivered=ready;
                            if(tr!=null){
                                tr.nativeRecoveredContentFrames++;
                                if(tr.nativeFirstRecoveredContentMs<0)
                                    tr.nativeFirstRecoveredContentMs=Math.max(0,
                                      android.os.SystemClock.elapsedRealtime()-tr.started);
                                tr.nativeEmptyRecovery="verified_content_streaming";
                            }
                        }
                        if(!stillGenerating && stablePolls>=3 &&
                           android.os.SystemClock.elapsedRealtime()-stableSince>=900 &&
                           delivered.equals(text)){
                            JSONObject finish=new JSONObject()
                                .put("id","chatcmpl-omnigate-verified-native-recovery")
                                .put("object","chat.completion.chunk")
                                .put("created",System.currentTimeMillis()/1000)
                                .put("model",anchor.model)
                                .put("choices",new JSONArray().put(new JSONObject()
                                    .put("index",0).put("delta",new JSONObject())
                                    .put("finish_reason","stop")));
                            writeStaticSseData(output,finish.toString());
                            writeStaticSseData(output,"[DONE]");
                            if(tr!=null)tr.nativeEmptyRecovery="verified_completed";
                            return;
                        }
                    }
                }
            }catch(IOException closed){
                if(tr!=null)tr.nativeEmptyRecovery="client_disconnected_original_untouched";
                return;
            }catch(Throwable transientFailure){
                if(tr!=null)tr.nativeEmptyRecovery="waiting_for_web_state";
            }
            long now=android.os.SystemClock.elapsedRealtime();
            if(now-lastHeartbeat>=4000){
                try{
                    byte[] heartbeat=": omnigate-awaiting-verified-answer\n\n"
                        .getBytes(StandardCharsets.UTF_8);
                    writeChunk(output,heartbeat,heartbeat.length);
                }catch(IOException closed){
                    if(tr!=null)tr.nativeEmptyRecovery="client_disconnected_original_untouched";
                    return;
                }
                lastHeartbeat=now;
            }
            android.os.SystemClock.sleep(500);
        }
        if(tr!=null)tr.nativeEmptyRecovery="verified_reply_deadline_exceeded";
        writeNativeRecoveryError(output,"verified_reply_not_observed_before_deadline");
    }

    /** Only complete and unambiguously nonterminal SSE frames are safe
     * to release before a verified assistant text or real tool-call delta. */
    private static boolean isSafeNativeSsePrelude(
            byte[] bytes,int offset,int length) {
        try{
            java.nio.charset.CharsetDecoder decoder=StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
            String raw=decoder.decode(java.nio.ByteBuffer.wrap(
                bytes,offset,length)).toString();
            String[] lines=raw.split("\\r?\\n",-1);
            String data=null;boolean comment=false;
            for(String line:lines){
                if(line.isEmpty())continue;
                if(line.startsWith(":")){comment=true;continue;}
                if(line.startsWith("data:")){
                    if(data!=null)return false;
                    data=line.substring(5).trim();
                    continue;
                }
                return false;
            }
            if(data==null)return comment;
            if(data.isEmpty() || "[DONE]".equals(data))return false;
            JSONObject event=new JSONObject(data);
            if(event.has("error"))return false;
            JSONArray choices=event.optJSONArray("choices");
            if(choices==null || choices.length()==0)return false;
            for(int i=0;i<choices.length();i++){
                JSONObject choice=choices.optJSONObject(i);
                if(choice==null || choice.optJSONObject("message")!=null)return false;
                Object finish=choice.opt("finish_reason");
                if(finish!=null && finish!=JSONObject.NULL &&
                    !"".equals(String.valueOf(finish)))return false;
                JSONObject delta=choice.optJSONObject("delta");
                if(delta==null)return false;
                Object content=delta.opt("content");
                if(content!=null && content!=JSONObject.NULL &&
                    (!(content instanceof String) || !((String)content).isEmpty()))
                    return false;
                Object tools=delta.opt("tool_calls");
                if(tools!=null && tools!=JSONObject.NULL &&
                    (!(tools instanceof JSONArray) || ((JSONArray)tools).length()>0))
                    return false;
                Object fn=delta.opt("function_call");
                if(fn!=null && fn!=JSONObject.NULL)return false;
            }
            return true;
        }catch(Exception unverified){return false;}
    }

    private void proxyDirectNativeSse(InputStream upstream,
            BufferedOutputStream downstream,Map<String,String> headers,
            NativeEmptyAnchor anchor)
            throws IOException,org.json.JSONException {
        ProxyTrace tr=CURRENT_TRACE.get();
        NativeSseContentProbe probe=new NativeSseContentProbe(tr);
        byte[] buffer=new byte[8192];
        ByteArrayOutputStream awaitingFirstContent=new ByteArrayOutputStream();
        SsePrecontentBound precontent=new SsePrecontentBound();
        boolean downstreamOpen=true,rawForwarding=false;
        boolean headersSent=false;
        // Before first meaningful delta, hold the native stop/[DONE] frames.
        // The original API can terminate empty after ~10 s while the actual
        // verified browser is still generating. This must NOT signal success.
        int n;
        while((n=upstream.read(buffer))!=-1){
            if(n<=0)continue;
            if(tr!=null){
                if(tr.nativeSseFirstReadMs<0)
                    tr.nativeSseFirstReadMs=Math.max(0,
                        android.os.SystemClock.elapsedRealtime()-tr.started);
                tr.nativeSseReadChunks++;
                tr.nativeSseBytesRead+=n;
            }
            probe.observe(buffer,n);
            if(!headersSent){
                try{writeChunkedResponseHead(downstream,200,headers);}
                catch(IOException closed){downstreamOpen=false;}
                headersSent=true;
                // SSE comments are protocol keepalives, not model tokens.
                byte[] keepalive=": omnigate-native-sse-started\n\n"
                    .getBytes(StandardCharsets.UTF_8);
                try{writeChunk(downstream,keepalive,keepalive.length);}
                catch(IOException closed){downstreamOpen=false;}
            }
            if(rawForwarding){
                if(downstreamOpen)try{
                    writeChunk(downstream,buffer,n);
                    if(tr!=null)tr.nativeSseWrittenChunks++;
                }catch(IOException closed){downstreamOpen=false;}
                continue;
            }
            // Release only complete, verified nonterminal SSE frames when
            // long reasoning exceeds the 64KiB pre-answer memory bound.
            // Never release original finish/[DONE] or unknown frame content
            // without a real assistant text/tool delta.
            boolean readBuffered=false;
            if(!probe.hasMeaningfulDelta() &&
                (long)awaitingFirstContent.size()+n>
                    SsePrecontentBound.MAX_PRECONTENT_BYTES){
                byte[] previous=awaitingFirstContent.toByteArray();
                byte[] combined=new byte[previous.length+n];
                System.arraycopy(previous,0,combined,0,previous.length);
                System.arraycopy(buffer,0,combined,previous.length,n);
                int safeBytes=SseSafePreludeFrames.safePrefixLength(combined,
                    SidecarProxyServer::isSafeNativeSsePrelude);
                if(safeBytes>0){
                    if(downstreamOpen)try{
                        writeChunk(downstream,combined,safeBytes);
                        if(tr!=null)tr.nativeSseWrittenChunks++;
                    }catch(IOException closed){downstreamOpen=false;}
                    awaitingFirstContent.reset();
                    awaitingFirstContent.write(combined,safeBytes,
                        combined.length-safeBytes);
                    precontent.replaceBufferedAfterVerifiedDrain(
                        awaitingFirstContent.size());
                    readBuffered=true;
                }
            }
            SsePrecontentBound.Decision decision=precontent.observe(
                readBuffered?0:n,probe.hasMeaningfulDelta());
            if(decision==SsePrecontentBound.Decision.FAIL_CLOSED_DRAIN){
                if(tr!=null)tr.nativeEmptyRecovery=
                    "unverified_oversize_sse_frame_original_draining";
                awaitingFirstContent.reset();
                if(downstreamOpen)try{
                    writeNativeRecoveryError(downstream,
                        "unverified_sse_frame_exceeds_limit");
                }catch(IOException downstreamClosed){downstreamOpen=false;}
                // Drain original provider to natural EOF without replay/Stop.
                continue;
            }
            if(decision==SsePrecontentBound.Decision.DRAIN)continue;
            if(!readBuffered)awaitingFirstContent.write(buffer,0,n);
            if(decision==SsePrecontentBound.Decision.START_FORWARD){
                rawForwarding=true;
                if(downstreamOpen)try{
                    byte[] pending=awaitingFirstContent.toByteArray();
                    writeChunk(downstream,pending,pending.length);
                    if(tr!=null){
                        tr.nativeSseWrittenChunks++;
                        tr.nativeSseFirstWriteMs=Math.max(0,
                            android.os.SystemClock.elapsedRealtime()-tr.started);
                    }
                }catch(IOException downstreamClosed){downstreamOpen=false;}
                awaitingFirstContent.reset();
            }
            // Neither disconnect nor UI minimization cancels original model.
        }
        if(tr!=null){
            tr.nativeSseEofMs=Math.max(0,
                android.os.SystemClock.elapsedRealtime()-tr.started);
            tr.stage="native_sse_eof";
        }
        if(!headersSent){
            writeJson(downstream,502,new JSONObject().put("error",
                new JSONObject().put("type","omnigate_native_stream_error")
                    .put("code","native_sse_no_events")));
            return;
        }
        if(precontent.failed()){
            if(downstreamOpen)try{writeFinalChunk(downstream);}
            catch(IOException ignored){}
            return;
        }
        if(!rawForwarding && !probe.hasMeaningfulDelta()){
            if(downstreamOpen){
                // Intentionally discard the native EMPTY finish/[DONE].
                // Keep the same client stream alive while the original
                // WebDriver finishes the already-submitted request.
                if(tr!=null)tr.stage="native_empty_stream_waiting_page_reply";
                try{recoverNativeEmptyAnswer(downstream,anchor,tr);}
                catch(IOException clientClosed){downstreamOpen=false;}
            }else if(tr!=null){
                tr.nativeEmptyRecovery="client_disconnected_original_untouched";
            }
        }else if(!rawForwarding){
            // No body-content observation and no tracer. This is not a
            // verified empty answer; preserve legacy transport behavior.
            if(downstreamOpen){
                byte[] pending=awaitingFirstContent.toByteArray();
                if(pending.length>0)writeChunk(downstream,pending,pending.length);
            }
        }
        if(downstreamOpen)try{writeFinalChunk(downstream);}
        catch(IOException ignored){}
    }
    private static boolean isPlainSseResponse(Map<String,String> headers) {
        boolean sse=false;
        for(Map.Entry<String,String> entry:headers.entrySet()){
            if("content-type".equalsIgnoreCase(entry.getKey()))
                sse=entry.getValue().toLowerCase(Locale.ROOT)
                    .contains("text/event-stream");
            if("content-encoding".equalsIgnoreCase(entry.getKey()) &&
                !"identity".equalsIgnoreCase(entry.getValue()))return false;
        }
        return sse;
    }

    /** Stream SSE in event order. Hold at most the first 32 events/64 KiB
     * solely while deciding whether the first text delta is an artificial
     * speaker label. Once decided, all remaining bytes pass unchanged.
     * Client disappearance is NOT a signal to stop the original model.
     */
    private void proxyNormalizedSseReply(InputStream upstream,
            BufferedOutputStream clientOut,int statusCode,
            Map<String,String> headers) throws IOException {
        boolean clientOpen=true;
        try { writeChunkedResponseHead(clientOut,statusCode,headers); }
        catch(IOException closed){clientOpen=false;}
        SseSpeakerPrefixFilter filter=new SseSpeakerPrefixFilter();
        ByteArrayOutputStream frame=new ByteArrayOutputStream();
        byte[] buf=new byte[8192];
        int n;
        boolean previousNewline=false;
        boolean passthrough=false;
        while((n=upstream.read(buf))!=-1){
            if(n==0)continue;
            if(!clientOpen)continue; // drain provider to natural EOF
            if(passthrough){
                try{writeChunk(clientOut,buf,n);}
                catch(IOException closed){clientOpen=false;}
                continue;
            }
            for(int i=0;i<n;i++){
                int ch=buf[i]&0xff;
                frame.write(ch);
                if(ch=='\n'){
                    if(previousNewline){
                        byte[] event=frame.toByteArray();
                        frame.reset();
                        previousNewline=false;
                        for(byte[] ready:filter.accept(event)){
                            if(!clientOpen)break;
                            try{writeChunk(clientOut,ready,ready.length);}
                            catch(IOException closed){clientOpen=false;}
                        }
                        if(filter.resolved()){
                            passthrough=true;
                            if(clientOpen && i+1<n)
                                try{writeChunk(clientOut,
                                    java.util.Arrays.copyOfRange(buf,i+1,n),n-i-1);}
                                catch(IOException closed){clientOpen=false;}
                            break;
                        }
                    }else previousNewline=true;
                }else if(ch!='\r')previousNewline=false;
                if(frame.size()>64*1024){
                    for(byte[] ready:filter.finish()){
                        if(clientOpen)try{writeChunk(clientOut,ready,ready.length);}
                        catch(IOException closed){clientOpen=false;}
                    }
                    if(clientOpen){
                        byte[] raw=frame.toByteArray();
                        try{writeChunk(clientOut,raw,raw.length);}
                        catch(IOException closed){clientOpen=false;}
                    }
                    frame.reset();
                    passthrough=true;
                    if(clientOpen && i+1<n)
                        try{writeChunk(clientOut,
                            java.util.Arrays.copyOfRange(buf,i+1,n),n-i-1);}
                        catch(IOException closed){clientOpen=false;}
                    break;
                }
            }
        }
        if(!passthrough && clientOpen){
            for(byte[] ready:filter.finish())
                try{writeChunk(clientOut,ready,ready.length);}
                catch(IOException closed){clientOpen=false;break;}
            if(clientOpen && frame.size()>0){
                byte[] tail=frame.toByteArray();
                try{writeChunk(clientOut,tail,tail.length);}
                catch(IOException closed){clientOpen=false;}
            }
        }
        if(clientOpen)try{writeFinalChunk(clientOut);}
        catch(IOException ignored){}
    }

    /**
     * A non-streaming original response must not be sent as raw JSON to
     * a stream:true Minis/DSH client. Read the real upstream response first;
     * never invent text, a tool call, or a premature [DONE].
     * Limit retained content and drain oversize responses to EOF.
     */
    private void proxyCompletedJsonAsSse(InputStream upstream,
            BufferedOutputStream downstream)
            throws IOException, org.json.JSONException {
        ByteArrayOutputStream captured=new ByteArrayOutputStream();
        byte[] buf=new byte[8192];int n;boolean oversized=false;
        while((n=upstream.read(buf))!=-1){
            if(n<=0)continue;
            if(captured.size()+n>2*1024*1024)oversized=true;
            if(!oversized)captured.write(buf,0,n);
        }
        if(oversized){
            writeJson(downstream,502,new JSONObject()
                .put("error",new JSONObject().put("type","omnigate_upstream_error")
                    .put("code","original_json_reply_exceeds_safe_limit")));
            return;
        }
        JSONObject completed;
        try {
            completed=new JSONObject(new String(captured.toByteArray(),
                StandardCharsets.UTF_8));
        }catch(Exception malformed){
            writeJson(downstream,502,new JSONObject()
                .put("error",new JSONObject().put("type","omnigate_upstream_error")
                    .put("code","original_json_reply_invalid")));
            return;
        }
        JSONArray choices=completed.optJSONArray("choices");
        JSONObject choice=choices==null?null:choices.optJSONObject(0);
        JSONObject message=choice==null?null:choice.optJSONObject("message");
        Object content=message==null?null:message.opt("content");
        JSONArray calls=message==null?null:message.optJSONArray("tool_calls");
        if((!(content instanceof String) ||
            ((String)content).trim().isEmpty()) &&
            (calls==null||calls.length()==0)){
            writeJson(downstream,502,new JSONObject()
                .put("error",new JSONObject().put("type","omnigate_upstream_error")
                    .put("code","original_json_no_assistant_content")
                    .put("message","The original API returned no assistant text or tool calls.")));
            return;
        }
        String id=completed.optString("id","chatcmpl-omnigate-completed");
        String model=completed.optString("model","chatgpt-web");
        long created=completed.optLong("created",System.currentTimeMillis()/1000L);
        String reason=choice.optString("finish_reason","stop");
        if(!("stop".equals(reason)||"length".equals(reason)||
            "tool_calls".equals(reason)))reason="stop";
        Map<String,String> headers=new LinkedHashMap<>();
        headers.put("Content-Type","text/event-stream; charset=utf-8");
        headers.put("Cache-Control","no-cache");
        headers.put("X-OmniGate-Stream-Mode","completed-original-json-adapted");
        writeChunkedResponseHead(downstream,200,headers);

        JSONObject firstDelta=new JSONObject().put("role","assistant");
        if(content instanceof String && !((String)content).isEmpty()){
            firstDelta.put("content",TitleCompat.stripSpeakerPrefix((String)content));
        }
        if(calls!=null && calls.length()>0) {
            // OpenAI permits tool_calls deltas with function names/arguments.
            // They are copied verbatim; never synthesize a tool invocation.
            firstDelta.put("tool_calls",calls);
        }
        JSONObject first=new JSONObject()
            .put("id",id).put("object","chat.completion.chunk")
            .put("created",created).put("model",model)
            .put("choices",new JSONArray().put(new JSONObject()
                .put("index",0).put("delta",firstDelta)
                .put("finish_reason",JSONObject.NULL)));
        writeSseData(downstream,first.toString());
        JSONObject finalChunk=new JSONObject()
            .put("id",id).put("object","chat.completion.chunk")
            .put("created",created).put("model",model)
            .put("choices",new JSONArray().put(new JSONObject()
                .put("index",0).put("delta",new JSONObject())
                .put("finish_reason",reason)));
        writeSseData(downstream,finalChunk.toString());
        writeSseData(downstream,"[DONE]");
        writeFinalChunk(downstream);
    }


    private static final class LiveDeepSeekAnchor {
        final int submittedBefore;
        final String oldAnswer;
        final String host;
        LiveDeepSeekAnchor(int seq,String old,String h){
            submittedBefore=seq;oldAnswer=old;host=h;
        }
    }
    /** Never use the speculative DOM stream for attachment requests,
     * tool-calls, other providers, non-stream clients or an active generation.
     * The original native response route remains the default.
     */
    private static LiveDeepSeekAnchor maybeCaptureLiveDeepSeek(Request req){
        if(!"POST".equals(req.method) ||
            !"/v1/chat/completions".equals(req.path) ||
            !isStreamingChatRequest(req) ||
            req.body.length>256*1024 || req.body.length<5 ||
            !LIVE_DEEPSEEK_BUSY.compareAndSet(false,true))return null;
        try {
            JSONObject root=new JSONObject(new String(req.body,StandardCharsets.UTF_8));
            if(root.has("functions")||
               root.has("attachments")||root.has("files")||root.has("images") ||
               AttachmentApiBridge.hasAttachmentSignal(req.body) ||
               !"deepseek-chat".equals(root.optString("model",""))) {
                LIVE_DEEPSEEK_BUSY.set(false);return null;
            }
            JSONArray messages=root.optJSONArray("messages");
            JSONObject last=messages==null||messages.length()==0?null:
                messages.optJSONObject(messages.length()-1);
            if(last==null||!"user".equals(last.optString("role","")) ||
               !(last.opt("content") instanceof String)){
                LIVE_DEEPSEEK_BUSY.set(false);return null;
            }
            JSONObject route=OriginalCoreBridge.diagnoseActiveNativeOwner();
            if(!route.optBoolean("verified",false) ||
               !("main".equals(route.optString("ownerKind","")) ||
                 "overlay".equals(route.optString("ownerKind","")))){
                LIVE_DEEPSEEK_BUSY.set(false);return null;
            }
            JSONObject page=OriginalCoreBridge.diagnoseVerifiedApiPage();
            JSONObject state=OriginalCoreBridge.inspectVerifiedApiAnswer();
            if(!"deepseek".equalsIgnoreCase(page.optString("provider","")) ||
               state.optBoolean("generating",true) ||
               page.optBoolean("generationRaw",true) ||
               page.optBoolean("autoRolloverActive",false) ||
               page.optInt("lastSubmissionSequence",-1)<0) {
                LIVE_DEEPSEEK_BUSY.set(false);return null;
            }
            return new LiveDeepSeekAnchor(
                page.optInt("lastSubmissionSequence",0),
                state.optString("answer",""),
                route.optString("ownerKind",""));
        }catch(Throwable unavailable){
            LIVE_DEEPSEEK_BUSY.set(false);return null;
        }
    }

    private static final class LiveOriginalResult {
        int httpCode=-1;
        String mime="";
        byte[] payload=new byte[0];
        boolean oversized;
    }

    /**
     * Native ApiServer may return its JSON only after Gecko finishes a
     * generation. Poll the original verified WebDriver in the SAME session
     * while the native request continues in a separate worker. Publish only
     * newly confirmed, append-only DeepSeek answer characters, never thought
     * blocks, fabricated tokens or previous-session text.
     *
     * If no safe progress is observable, deliver the original completed JSON
     * through the known-good JSON -> SSE adapter. This path does not change
     * non-stream requests or the upstream model's lifecycle.
     */
    private void relayVerifiedDeepSeekLive(HttpURLConnection upstream,
            BufferedOutputStream downstream,LiveDeepSeekAnchor anchor)
            throws IOException,org.json.JSONException {
        final java.util.concurrent.Future<LiveOriginalResult> nativeReply=pool.submit(()->{
            LiveOriginalResult result=new LiveOriginalResult();
            result.httpCode=upstream.getResponseCode();
            String ct=upstream.getContentType();
            result.mime=ct==null?"":ct.toLowerCase(Locale.ROOT);
            try(InputStream input=result.httpCode>=400?
                    upstream.getErrorStream():upstream.getInputStream()){
                if(input==null)return result;
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                byte[] block=new byte[8192];int n;
                while((n=input.read(block))!=-1){
                    if(n<=0)continue;
                    if(bytes.size()+n>2*1024*1024)result.oversized=true;
                    if(!result.oversized)bytes.write(block,0,n);
                }
                result.payload=bytes.toByteArray();
            }
            return result;
        });

        boolean sentHeader=false,clientOpen=true,sessionMismatch=false;
        String delivered="";
        int iterations=0;
        // The native worker always drains to EOF, even after the DSH client
        // disappears. No request abort, port rotation, or Stop click.
        while(!nativeReply.isDone()){
            if(++iterations<3600 && !sessionMismatch){
                try{
                    JSONObject route=OriginalCoreBridge.diagnoseActiveNativeOwner();
                    JSONObject page=OriginalCoreBridge.diagnoseVerifiedApiPage();
                    if(!route.optBoolean("verified",false) ||
                       !anchor.host.equals(route.optString("ownerKind","")) ||
                       !"deepseek".equalsIgnoreCase(page.optString("provider","")) ||
                       page.optInt("lastSubmissionSequence",-1)!=anchor.submittedBefore+1){
                        if(page.optInt("lastSubmissionSequence",-1)>
                            anchor.submittedBefore+1 || !route.optBoolean("verified",false))
                            sessionMismatch=true;
                    } else if("submitted_confirmed".equals(
                                page.optString("deepseekSubmissionStatus","")) &&
                              page.optBoolean("assistantReplyChangedSinceSend",false)){
                        String next=OriginalCoreBridge.inspectVerifiedApiAnswer()
                            .optString("answer","");
                        if(!next.equals(anchor.oldAnswer)){
                            next=TitleCompat.stripSpeakerPrefix(next);
                            // Hold a small mutable tail to avoid streaming
                            // transient markdown/word reflow as settled text.
                            int stable=Math.max(0,next.length()-12);
                            if(stable>0&&stable<next.length() &&
                                Character.isHighSurrogate(next.charAt(stable-1)))
                                stable--;
                            String prefix=next.substring(0,stable);
                            if(!prefix.startsWith(delivered)){
                                if(!delivered.isEmpty())sessionMismatch=true;
                            }else if(prefix.length()>delivered.length()){
                                if(!sentHeader){
                                    Map<String,String> headers=new LinkedHashMap<>();
                                    headers.put("Content-Type","text/event-stream; charset=utf-8");
                                    headers.put("Cache-Control","no-cache");
                                    headers.put("X-OmniGate-Stream-Mode",
                                        "verified-live-deepseek-page");
                                    writeChunkedResponseHead(downstream,200,headers);
                                    sentHeader=true;
                                    traceStage("verified_live_tokens");
                                }
                                JSONObject delta=new JSONObject()
                                    .put("id","chatcmpl-omnigate-live")
                                    .put("object","chat.completion.chunk")
                                    .put("created",System.currentTimeMillis()/1000L)
                                    .put("model","deepseek-chat")
                                    .put("choices",new JSONArray().put(new JSONObject()
                                        .put("index",0)
                                        .put("delta",new JSONObject()
                                            .put("role","assistant")
                                            .put("content",prefix.substring(
                                                delivered.length())))
                                        .put("finish_reason",JSONObject.NULL)));
                                if(clientOpen)try{
                                    writeSseData(downstream,delta.toString());
                                    ProxyTrace tr=CURRENT_TRACE.get();
                                    if(tr!=null){
                                        tr.earlyLiveDeltaFrames++;
                                        if(tr.firstEarlyLiveDeltaMs<0)
                                            tr.firstEarlyLiveDeltaMs=Math.max(0,
                                                android.os.SystemClock.elapsedRealtime()
                                                -tr.started);
                                    }
                                }catch(IOException closed){clientOpen=false;}
                                delivered=prefix;
                            }
                        }
                    }
                }catch(Throwable ignored){
                    // A temporarily inaccessible native cached state is NOT
                    // evidence of completion, cancellation or a new session.
                }
            }
            try{Thread.sleep(180);}
            catch(InterruptedException interrupted){
                Thread.currentThread().interrupt();
                // Do not interrupt/cancel the native worker. Wait for EOF.
                while(!nativeReply.isDone())
                    try{Thread.sleep(300);}catch(InterruptedException ignored){}
            }
        }
        LiveOriginalResult result;
        try { result=nativeReply.get(); }
        catch(Exception error){
            if(!sentHeader){
                writeJson(downstream,502,new JSONObject().put("error",
                    new JSONObject().put("type","omnigate_native_stream_error")
                        .put("code","native_stream_transport_failed")));
            }else if(clientOpen)
                sendLiveSseError(downstream,"native_stream_transport_failed");
            return;
        }
        ProxyTrace trace=CURRENT_TRACE.get();
        if(trace!=null){
            trace.upstreamCode=result.httpCode;
            trace.upstreamKind=result.mime.contains("json")?"json":
                result.mime.contains("event-stream")?"sse":"other";
        }
        if(result.httpCode==200 && !result.oversized &&
            result.mime.contains("text/event-stream") && !sentHeader){
            // A native owner that can stream is more authoritative than our
            // speculative DOM observations. Preserve the complete original
            // event sequence instead of claiming its response is invalid.
            Map<String,String> sseHeaders=new LinkedHashMap<>();
            sseHeaders.put("Content-Type","text/event-stream; charset=utf-8");
            sseHeaders.put("Cache-Control","no-cache");
            traceStage("native_sse_replay_fallback");
            proxyNormalizedSseReply(new java.io.ByteArrayInputStream(
                result.payload),downstream,200,sseHeaders);
            return;
        }
        if(result.httpCode!=200 || result.oversized ||
            !result.mime.contains("json")){
            if(!sentHeader){
                if(result.httpCode!=200)writeJson(downstream,
                    result.httpCode>=400?result.httpCode:502,new JSONObject()
                        .put("error",new JSONObject()
                            .put("type","omnigate_native_upstream_error")
                            .put("code","native_http_"+result.httpCode)));
                else writeJson(downstream,502,new JSONObject()
                    .put("error",new JSONObject()
                        .put("type","omnigate_native_upstream_error")
                        .put("code",result.oversized?
                            "native_stream_response_too_large":
                            "native_stream_response_incompatible")));
            }else if(clientOpen)
                sendLiveSseError(downstream,"native_stream_response_incompatible");
            return;
        }
        JSONObject completed;
        try{completed=new JSONObject(new String(result.payload,
            StandardCharsets.UTF_8));}
        catch(Exception malformed){
            if(!sentHeader)writeJson(downstream,502,new JSONObject()
                .put("error","native_completed_json_invalid"));
            else if(clientOpen)sendLiveSseError(downstream,
                "native_completed_json_invalid");
            return;
        }
        JSONArray choices=completed.optJSONArray("choices");
        JSONObject choice=choices==null?null:choices.optJSONObject(0);
        JSONObject message=choice==null?null:choice.optJSONObject("message");
        String finalText=message==null?"":message.optString("content","");
        JSONArray finalTools=message==null?null:message.optJSONArray("tool_calls");
        finalText=TitleCompat.stripSpeakerPrefix(finalText);
        // The native request is authoritative. A WebDriver correlation miss
        // alone must NEVER turn a valid, completed original answer into a
        // synthetic HTTP 409 before any downstream bytes were sent. That
        // regressed already-working Minis/DSH replies in the first live build.
        if(sessionMismatch || !finalText.startsWith(delivered) ||
            (finalText.trim().isEmpty() &&
             (finalTools==null || finalTools.length()==0))){
            if(!sentHeader){
                traceStage("live_correlation_unverified_using_native_result");
                // The existing parser itself refuses an empty completed
                // assistant message; it will not hallucinate a response.
                proxyCompletedJsonAsSse(
                    new java.io.ByteArrayInputStream(result.payload),downstream);
            }else if(clientOpen){
                sendLiveSseError(downstream,
                    "live_stream_correlation_or_final_mismatch");
            }
            return;
        }
        if(!sentHeader){
            // No verified early chunks: preserve the working completion
            // decoder and do not invent a first-token latency.
            traceStage("native_completed_json_fallback_not_live");
            proxyCompletedJsonAsSse(
                new java.io.ByteArrayInputStream(result.payload),downstream);
            return;
        }
        if(!clientOpen)return;
        try{
            if(finalText.length()>delivered.length() ||
               (finalTools!=null && finalTools.length()>0)){
                JSONObject deltaBody=new JSONObject();
                if(finalText.length()>delivered.length())
                    deltaBody.put("content",finalText.substring(delivered.length()));
                if(finalTools!=null && finalTools.length()>0)
                    deltaBody.put("tool_calls",finalTools);
                JSONObject delta=new JSONObject()
                    .put("id","chatcmpl-omnigate-live")
                    .put("object","chat.completion.chunk")
                    .put("created",System.currentTimeMillis()/1000L)
                    .put("model","deepseek-chat")
                    .put("choices",new JSONArray().put(new JSONObject()
                        .put("index",0).put("delta",deltaBody)
                        .put("finish_reason",JSONObject.NULL)));
                writeSseData(downstream,delta.toString());
            }
            String reason=choice.optString("finish_reason","stop");
            if(finalTools!=null && finalTools.length()>0)
                reason="tool_calls";
            else if(!"length".equals(reason))reason="stop";
            JSONObject last=new JSONObject()
                .put("id","chatcmpl-omnigate-live")
                .put("object","chat.completion.chunk")
                .put("created",System.currentTimeMillis()/1000L)
                .put("model","deepseek-chat")
                .put("choices",new JSONArray().put(new JSONObject()
                    .put("index",0).put("delta",new JSONObject())
                    .put("finish_reason",reason)));
            writeSseData(downstream,last.toString());
            writeSseData(downstream,"[DONE]");
            writeFinalChunk(downstream);
        }catch(IOException disconnected){
            // Original native result is already complete; no hidden retry.
        }
    }
    private void sendLiveSseError(BufferedOutputStream out,String code)
        throws IOException,org.json.JSONException{
        writeSseData(out,new JSONObject().put("error",
            new JSONObject().put("type","omnigate_stream_error")
                .put("code",code)).toString());
        writeFinalChunk(out); // Intentionally NOT [DONE] or finish_reason=stop.
    }

    private static boolean isNonStreamingChatRequest(Request request){
        if(request.body==null || request.body.length>512*1024)return false;
        try{
            return !new JSONObject(new String(request.body,
                StandardCharsets.UTF_8)).optBoolean("stream",false);
        }catch(Exception ignored){return false;}
    }
    private static boolean isJsonResponse(Map<String,String> headers){
        for(Map.Entry<String,String> entry:headers.entrySet())
            if("content-type".equalsIgnoreCase(entry.getKey()))
                return entry.getValue().toLowerCase(Locale.ROOT).contains("json");
        return false;
    }

    /** No buffering or mutation of SSE. On JSON overflow / invalid JSON,
     * stream captured bytes unmodified and keep draining the original.
     * A downstream disconnect must never cancel in-flight model generation.
     */
    private boolean proxyNormalizedJsonReply(InputStream upstream,
            BufferedOutputStream clientOut,int statusCode,
            Map<String,String> headers,boolean title) throws IOException {
        ByteArrayOutputStream captured=new ByteArrayOutputStream();
        byte[] buffer=new byte[8192];
        int n;
        while((n=upstream.read(buffer))!=-1){
            if(n==0)continue;
            if(captured.size()+n>1024*1024){
                boolean open=true;
                try{
                    writeChunkedResponseHead(clientOut,statusCode,headers);
                    byte[] initial=captured.toByteArray();
                    if(initial.length>0)writeChunk(clientOut,initial,initial.length);
                    writeChunk(clientOut,buffer,n);
                }catch(IOException closed){open=false;}
                while((n=upstream.read(buffer))!=-1)if(open && n>0){
                    try{writeChunk(clientOut,buffer,n);}
                    catch(IOException e){open=false;}
                }
                if(open)try{writeFinalChunk(clientOut);}
                catch(IOException ignored){}
                return true;
            }
            captured.write(buffer,0,n);
        }
        byte[] raw=captured.toByteArray();
        try{
            JSONObject json=new JSONObject(new String(raw,StandardCharsets.UTF_8));
            JSONArray choices=json.optJSONArray("choices");
            JSONObject choice=choices==null?null:choices.optJSONObject(0);
            JSONObject msg=choice==null?null:choice.optJSONObject("message");
            if(msg!=null && msg.opt("content") instanceof String){
                String original=msg.optString("content","");
                if(original.startsWith("AUTO_ROLLOVER_FAILED:")){
                    String failure=original.substring("AUTO_ROLLOVER_FAILED:".length());
                    int newline=failure.indexOf((char)10);
                    if(newline>=0)failure=failure.substring(0,newline);
                    String code=failure.trim().replaceAll("[^a-zA-Z0-9_-]","");
                    if(code.length()>100)code=code.substring(0,100);
                    if(code.isEmpty())code="continuation_unconfirmed";
                    writeJson(clientOut,409,new JSONObject()
                        .put("error",new JSONObject()
                            .put("type","omnigate_continuation_error")
                            .put("code",code)
                            .put("message","The original provider reached a chat limit, "+
                                "but continuation was not fully verified; "+
                                "do not automatically retry this request"))
                        .put("omnigate",new JSONObject()
                            .put("auto_rollover","blocked_no_retry")
                            .put("possible_provider_submission",true)));
                    return true;
                }
                String clean=title?TitleCompat.normalizeTitle(original)
                    :TitleCompat.stripSpeakerPrefix(original);
                if(!clean.equals(original)){
                    msg.put("content",clean);
                    if(title)json.put("omnigate",new JSONObject()
                        .put("delivery","original_native_http_200")
                        .put("auto_title_adapted",true));
                    writeJson(clientOut,statusCode,json);
                    return true;
                }
            }
        }catch(Exception ignored){
            // Cannot confidently parse; retain the exact original bytes.
        }
        boolean open=true;
        try{
            writeChunkedResponseHead(clientOut,statusCode,headers);
            if(raw.length>0)writeChunk(clientOut,raw,raw.length);
            writeFinalChunk(clientOut);
        }catch(IOException disconnected){open=false;}
        return true;
    }

    private void writeJson(
            BufferedOutputStream out,
            int status,
            JSONObject body) throws IOException {
        traceDownstream(status,"json");
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);

        String head = "HTTP/1.1 "
                + status
                + " "
                + reason(status)
                + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: "
                + bytes.length
                + "\r\n"
                + "Connection: close\r\n\r\n";

        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(bytes);
        out.flush();
    }

    /** This is a protocol adapter, NOT live token generation. The original
     * web provider must return a verified completed answer before ANY SSE
     * chunk or [DONE] is sent. No fake progress or premature stop markers.
     */
    private void writeVerifiedAttachmentSse(BufferedOutputStream out,
            JSONObject verified) throws IOException {
        try {
            JSONArray choices=verified.optJSONArray("choices");
            JSONObject choice=choices==null?null:choices.optJSONObject(0);
            JSONObject message=choice==null?null:choice.optJSONObject("message");
            String content=message==null?"":message.optString("content","");
            if(content.isEmpty()){
                writeJson(out,502,new JSONObject()
                    .put("error","verified_attachment_reply_missing"));
                return;
            }
            String id=verified.optString("id","chatcmpl-omnigate-attachment");
            String model=verified.optString("model","chatgpt-web");
            long created=verified.optLong("created",System.currentTimeMillis()/1000L);
            Map<String,String> headers=new LinkedHashMap<>();
            headers.put("Content-Type","text/event-stream; charset=utf-8");
            headers.put("Cache-Control","no-cache");
            headers.put("X-OmniGate-Stream-Mode","complete-response-after-verification");
            writeChunkedResponseHead(out,200,headers);
            JSONObject first=new JSONObject()
                .put("id",id).put("object","chat.completion.chunk")
                .put("created",created).put("model",model)
                .put("choices",new JSONArray().put(new JSONObject()
                    .put("index",0)
                    .put("delta",new JSONObject().put("role","assistant")
                        .put("content",content))
                    .put("finish_reason",JSONObject.NULL)));
            writeSseData(out,first.toString());
            JSONObject last=new JSONObject()
                .put("id",id).put("object","chat.completion.chunk")
                .put("created",created).put("model",model)
                .put("choices",new JSONArray().put(new JSONObject()
                    .put("index",0).put("delta",new JSONObject())
                    .put("finish_reason","stop")));
            writeSseData(out,last.toString());
            writeSseData(out,"[DONE]");
            writeFinalChunk(out);
        }catch(org.json.JSONException ex){
            // No HTTP status may have been sent before validation above.
            throw new IOException("attachment_sse_encoding_failed",ex);
        }
    }

    private void writeSseData(BufferedOutputStream out,String data)
            throws IOException {
        byte[] raw=("data: "+data+"\n\n").getBytes(StandardCharsets.UTF_8);
        writeChunk(out,raw,raw.length);
    }

    private void writeChunkedResponseHead(
            BufferedOutputStream out,
            int status,
            Map<String, String> headers) throws IOException {
        boolean sse=isPlainSseResponse(headers);
        traceDownstream(status,sse?"sse":"chunked");
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ")
                .append(status)
                .append(' ')
                .append(reason(status))
                .append("\r\n");

        boolean contentTypeSeen = false;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            String lower = e.getKey().toLowerCase(Locale.ROOT);
            if (isHopByHop(lower)
                    || "content-length".equals(lower)) {
                continue;
            }
            if ("content-type".equals(lower)) contentTypeSeen = true;
            head.append(e.getKey())
                    .append(": ")
                    .append(e.getValue())
                    .append("\r\n");
        }

        if (!contentTypeSeen) {
            head.append("Content-Type: application/octet-stream\r\n");
        }
        head.append("Transfer-Encoding: chunked\r\n");
        head.append("Connection: close\r\n\r\n");

        out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private void writeChunk(
            BufferedOutputStream out,
            byte[] data,
            int length) throws IOException {
        out.write(Integer.toHexString(length)
                .getBytes(StandardCharsets.US_ASCII));
        out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        out.write(data, 0, length);
        out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private void writeFinalChunk(BufferedOutputStream out) throws IOException {
        out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static boolean isHopByHop(String lower) {
        return "connection".equals(lower)
                || "keep-alive".equals(lower)
                || "proxy-authenticate".equals(lower)
                || "proxy-authorization".equals(lower)
                || "te".equals(lower)
                || "trailer".equals(lower)
                || "transfer-encoding".equals(lower)
                || "upgrade".equals(lower);
    }

    private static String cleanHeader(String value) {
        if (value == null) return "";
        String v = value.trim();
        if (v.length() >= 2
                && ((v.startsWith("\"") && v.endsWith("\""))
                || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length() - 1).trim();
        }
        return v;
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 201: return "Created";
            case 202: return "Accepted";
            case 204: return "No Content";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 408: return "Request Timeout";
            case 409: return "Conflict";
            case 422: return "Unprocessable Entity";
            case 413: return "Payload Too Large";
            case 429: return "Too Many Requests";
            case 500: return "Internal Server Error";
            case 502: return "Bad Gateway";
            case 503: return "Service Unavailable";
            case 504: return "Gateway Timeout";
            default: return "HTTP";
        }
    }

    private static String shortError(Throwable e) {
        if (e == null) return "unknown";
        String message = e.getMessage();
        String value = e.getClass().getSimpleName()
                + (message == null || message.trim().isEmpty()
                ? ""
                : "：" + message.trim());
        return value.length() > 180
                ? value.substring(0, 180) + "…"
                : value;
    }

    private void status(String value) {
        if (listener != null) listener.onStatus(value);
    }

    private static final class Request {
        final String method;
        final String path;
        final String version;
        final Map<String, String> headers;
        final byte[] body;

        Request(
                String method,
                String path,
                String version,
                Map<String, String> headers,
                byte[] body) {
            this.method = method;
            this.path = path;
            this.version = version;
            this.headers = headers;
            this.body = body;
        }
    }
}
