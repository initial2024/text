package com.omnigate.integrated;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Minimal ordinary-text E2E gate: no attachment envelope, upload, or injection hacks.
 * A successful /health or socket connection alone is never shown as an AI reply.
 * In-memory draft/last result only. No Stop/cancel on panel close or tab changes.
 */
public final class OverlayTextClient {
    private static final AtomicBoolean SENDING = new AtomicBoolean(false);
    private static final String DEFAULT_DRAFT="你好，请只回复：文本接口测试成功。";
    private static volatile MainAccountRequestGuard.ScopedText draft;
    private static final String DEFAULT_STATUS="未发送。先在当前模型网页确认文字对话可用。";
    private static volatile MainAccountRequestGuard.ScopedText status;
    private static volatile MainAccountRequestGuard.ScopedText response;
    // Publish model, HTTP and success together with the exact initiating owner.
    // Attachment UI updates status/response but not this text receipt.
    private static final class Receipt {
        final MainAccountRequestGuard.Ticket owner;
        final String model;
        final int http;
        final boolean success;
        Receipt(MainAccountRequestGuard.Ticket owner,String model,int http,boolean success){
            this.owner=owner;this.model=model;this.http=http;this.success=success;
        }
    }
    private static volatile Receipt receipt;
    private static volatile int revision = 0;
    private OverlayTextClient() {}

    public static boolean isSending() { return SENDING.get(); }
    static String draft(MainAccountRequestGuard.Binding binding) {
        var saved=draft;
        return saved!=null&&binding!=null&&binding.current()&&saved==draft
            ?saved.read(binding,DEFAULT_DRAFT):DEFAULT_DRAFT;
    }
    public static String status() {
        var saved=status;
        return saved!=null&&saved.owner!=null&&saved.owner.current()&&status==saved
            ?saved.text:DEFAULT_STATUS;
    }
    public static String response() {
        var saved=response;
        if(saved==null||saved.owner==null||!saved.owner.current()||response!=saved)return "";
        if(saved.text.isEmpty())return OverlayAttachmentDraft.replyFor(saved.owner);
        return saved.text;
    }
    private static Receipt currentReceipt(){
        var saved=receipt;
        return saved!=null&&saved.owner.current()&&receipt==saved?saved:null;
    }
    public static String lastModel() { var r=currentReceipt();return r==null?"":r.model; }
    public static int lastHttp() { var r=currentReceipt();return r==null?0:r.http; }
    public static boolean lastSuccess() { var r=currentReceipt();return r!=null&&r.success; }
    public static int revision() { return revision; }

    /** Display a verified attachment result using the existing scrollable
     * text reply and Copy action. Never mark it as a successful text E2E
     * check, and never turn an upstream HTTP 502 into HTTP 200.
     */
    static void presentAttachmentReply(String answer,String evidence,MainAccountRequestGuard.Ticket owner) {
        if(owner==null||answer==null || answer.trim().isEmpty())return;
        // AttachmentDraft owns the exact verified copy text; do not store a
        // shorter secondary 8k preview as the source for "Copy".
        // Delegate to the draft so Clear also invalidates the text tab's copy.
        var info=OverlayAttachmentDraft.metadataFor(owner);
        synchronized(OverlayTextClient.class){
            response=new MainAccountRequestGuard.ScopedText(owner,"");
            status=new MainAccountRequestGuard.ScopedText(owner,"附件回复（"+evidence+"）；已接收 "+
                info.stored+" / "+info.source+" 字符"+
                (info.truncated?" [已截断]":" [未截断]")+
                "。复制完整回复不代表纯文本 HTTP 200。");
            revision++;
        }
    }

    // Only an attachment uses a non-null, empty response as a pointer.
    // Keep a newer plain text answer and the independent HTTP receipt.
    // Never acquire the draft lock or query native ownership under this lock.
    static synchronized void forgetAttachmentReply(MainAccountRequestGuard.Ticket owner){
        if(response==null||response.owner!=owner||!response.text.isEmpty())return;
        response=null;
        status=null;
        revision++;
    }

    static void setDraft(String input,MainAccountRequestGuard.Ticket editor) {
        var previous=draft;
        if(input==null||editor==null||!editor.current())return;
        synchronized(OverlayTextClient.class){
            if(previous!=draft)return;
            draft=new MainAccountRequestGuard.ScopedText(editor,input.substring(0,Math.min(input.length(),3000)));
        }
    }
    private static void report(MainAccountRequestGuard.Ticket owner,String model,
            String state,String body,int http,boolean ok) {
        if(owner==null||!owner.current())return;
        synchronized(OverlayTextClient.class){
            status=new MainAccountRequestGuard.ScopedText(owner,state);
            response=body.isEmpty()?null:new MainAccountRequestGuard.ScopedText(owner,body);
            receipt=new Receipt(owner,model,http,ok);
            revision++;
        }
    }
    private static String reject(MainAccountRequestGuard.Ticket editor,String model,String message){
        // Preserve a genuine current owner's failed receipt; an obsolete
        // editor must never overwrite another owner's result.
        report(editor,model,message,"",0,false);
        SENDING.set(false);
        return message;
    }

    static String send(String input,MainAccountRequestGuard.Ticket editor) {
        final String prompt=input==null?"":input;
        if (prompt.trim().isEmpty()) return "请输入非空文字；本次未发送";
        if (prompt.length() > 3000) return "单次测试最多 3000 字";
        if (!SENDING.compareAndSet(false, true)) return "已有文字请求正在等待，未重复发送";

        if (!OriginalCoreBridge.originalHostAlive()) {
            return reject(editor,"","原模型网页宿主不存在；未发送");
        }
        // A working webpage does not automatically mean the original ApiServer is listening.
        if (!OriginalCoreBridge.diagnoseActiveNativeOwner()
                .optBoolean("verified", false)
                || !OriginalCoreBridge.isListening()) {
            return reject(editor,"","原核心 API 的主界面或悬浮窗所有权尚未验证；请检查 /health。不会停止正在生成的网页会话。");
        }
        if (OriginalCoreBridge.isPortConflicted()) {
            return reject(editor,"","原核心与本地代理同用 8787，禁止自循环请求");
        }
        String model = OriginalCoreBridge.activeProviderModel();
        if (model == null || model.trim().isEmpty()) {
            return reject(editor,"","无法读取原模型提供商，请先在原网页选定模型；未发送");
        }
        // A stale editor cannot start the local listener even if a different
        // original host happens to be active and verified.
        final MainAccountRequestGuard.Binding binding=MainAccountRequestGuard.bind(ProviderRiskScopes.fromModel(model));
        if(editor==null||!editor.matches(binding)||!binding.current())
            return reject(editor,model,"当前原版会话归属不明，文字未提交");
        if (!LocalProxyRuntime.isListening() && !LocalProxyRuntime.start())
            return reject(editor,model,"本地 8787 启动失败，请检查端口是否被占用；未发送");
        final var localOwner=LocalProxyRuntime.owner();
        if(localOwner==null||!binding.current()||!editor.current())
            return reject(editor,model,"当前原版会话归属已变化，文字未提交");
        setDraft(prompt,editor);
        report(editor,model,"请求已发起：" + model + "。正在等待真实文本回复，不主动截停。",
            "", 0, false);
        new Thread(() -> {
            HttpURLConnection connection = null;
            try(var handoff=new MainAccountRequestGuard.Handoff(binding)) {
                // The frozen original ApiServer.extractPrompt() formats each
                // user message as "用户：" + content. A narrow private bridge
                // recognizes this marker ONLY for this single-user plain text
                // path and removes both label and marker before website input.
                // Do not strip role tags from history, tools or other clients.
                final String markedPrompt = "<<<OMNIGATE_PLAIN_TEXT_V1>>>" + prompt;
                JSONObject payload = new JSONObject()
                    .put("model", model)
                    .put("stream", false)
                    .put("messages", new JSONArray().put(new JSONObject()
                        .put("role", "user").put("content", markedPrompt)));
                byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
                connection = LocalProxyRuntime.open(localOwner,new URL(
                    "http://127.0.0.1:8787/v1/chat/completions"));
                connection.setRequestMethod("POST");
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty(MainAccountRequestGuard.Handoff.HEADER,handoff.token);
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(0);
                connection.setRequestProperty("Authorization", GatewayApp.localApiHeader());
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                binding.requireCurrent();
                LocalProxyRuntime.requireOwner(localOwner);
                try (OutputStream out = connection.getOutputStream()) {
                    binding.requireCurrent();
                    LocalProxyRuntime.requireOwner(localOwner);
                    out.write(body);
                }

                int code = connection.getResponseCode();
                InputStream upstreamBody = code >= 400
                    ? connection.getErrorStream() : connection.getInputStream();
                ByteArrayOutputStream raw = new ByteArrayOutputStream();
                boolean oversized = false;
                if (upstreamBody != null) {
                    try (InputStream in = upstreamBody) {
                        byte[] buf = new byte[4096];
                        int n;
                        while ((n=in.read(buf))!=-1) {
                            if (raw.size() + n <= 2 * 1024 * 1024)
                                raw.write(buf, 0, n);
                            else oversized = true;
                            // Always drain the original reply, even if too large
                            // to retain. Never report a silently clipped answer.
                        }
                    }
                }
                binding.requireCurrent();
                LocalProxyRuntime.requireOwner(localOwner);
                String rawText = new String(raw.toByteArray(), StandardCharsets.UTF_8);
                if (oversized) {
                    report(editor,model,"上游响应超过 2 MiB，已完整读取但未缓存；"+
                        "不能把截断片段冒充完整模型回复", "", code, false);
                } else if (code != 200) {
                    String detail = rawText.length() > 350
                        ? rawText.substring(0,350) : rawText;
                    report(editor,model,"HTTP " + code + "：未收到有效模型回复。" +
                        (code==502 ? " 原网页可能未登录、未准备就绪或没有产生回执。" : ""),
                        detail, code, false);
                } else {
                    JSONObject json = new JSONObject(rawText);
                    JSONArray choices = json.optJSONArray("choices");
                    String answer = "";
                    if (choices != null && choices.length() > 0) {
                        JSONObject choice=choices.optJSONObject(0);
                        JSONObject msg=choice==null ? null : choice.optJSONObject("message");
                        if (msg!=null) answer=msg.optString("content","");
                    }
                    if (answer == null || answer.trim().isEmpty()) {
                        report(editor,model,"HTTP 200，但没有可用的文本内容；不计为通过",
                            rawText.substring(0,Math.min(350,rawText.length())),code,false);
                    } else {
                        report(editor,model,"HTTP 200 · 已读取完整上游 JSON 文本（" + model +
                            "，"+answer.length()+" 字符；最终生成完成度仍以原版回执为准）",
                            answer, code, true);
                    }
                }
            } catch (Exception ex) {
                report(editor,model,"文字请求未确认，未自动重试：" + ex.getClass().getSimpleName(),"",0,false);
            } finally {
                if (connection!=null) connection.disconnect();
                SENDING.set(false);
                revision++;
            }
        },"omnigate-text-e2e").start();
        return status();
    }
}
