package com.omnigate.integrated;
import android.content.Context;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.OkHttpClient;
import org.json.JSONObject;

/** Exercise real proxy parser, pairing, relay callbacks and forwarding in an isolated JVM. */
public final class TransportTest {
    private static int checks;
    private static final byte[] RESPONSE=new byte[16*12288+7];
    static {new Random(57).nextBytes(RESPONSE);}
    private static final AtomicInteger posts=new AtomicInteger();
    private static final AtomicBoolean leaked=new AtomicBoolean();
    private static final AtomicBoolean disconnectAfterWrite=new AtomicBoolean();
    private static void check(boolean ok,String note){if(!ok)throw new AssertionError(note);checks++;}
    private static class Http extends HttpURLConnection {
        Http(URL u){super(u);}
        public void disconnect(){}
        public void connect(){}
        public boolean usingProxy(){return false;}
        public int getResponseCode()throws IOException{
            if("POST".equals(getRequestMethod())&&disconnectAfterWrite.compareAndSet(true,false))
                throw new IOException("synthetic lost response");
            return 200;
        }
        public Map<String,List<String>> getHeaderFields(){
            return Map.of("Set-Cookie",List.of("synthetic"),"X-OmniGate-Instance-Key",List.of("synthetic"),
                "Content-Type",List.of("application/json"));
        }
        public InputStream getInputStream(){
            if("POST".equals(getRequestMethod()))return new ByteArrayInputStream(RESPONSE);
            return new ByteArrayInputStream("{\"ok\":true,\"deviceConnected\":true}".getBytes(StandardCharsets.UTF_8));
        }
        public OutputStream getOutputStream(){
            if(!"127.0.0.1".equals(url.getHost())||getInstanceFollowRedirects()||
                getRequestProperty("Cookie")!=null||getRequestProperty("x-omnigate-local-request")!=null||!"test-only".equals(getRequestProperty("X-OmniGate-Instance-Key")))
                leaked.set(true);
            return new ByteArrayOutputStream(){
                @Override public void write(byte[] bytes,int off,int len){
                    if(len!=2)leaked.set(true);
                    posts.incrementAndGet();super.write(bytes,off,len);
                }
            };
        }
    }
    private static boolean parsed(String headers,String body)throws Exception{
        Method read=SidecarProxyServer.class.getDeclaredMethod("readRequest",BufferedInputStream.class);
        read.setAccessible(true);
        String raw="POST /v1/chat/completions HTTP/1.1\r\n"+headers+"\r\n\r\n"+body;
        try{
            return read.invoke(new SidecarProxyServer(null),new BufferedInputStream(
                new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII))))!=null;
        }catch(InvocationTargetException e){
            if(e.getCause() instanceof IOException)return false;
            throw e;
        }
    }
    private static OkHttpClient.Socket next()throws Exception{
        var socket=OkHttpClient.opened.poll(6,TimeUnit.SECONDS);
        check(socket!=null,"expected socket callback");
        socket.listener.onOpen(socket,null);
        return socket;
    }
    private static JSONObject frame(OkHttpClient.Socket s)throws Exception{
        String msg=s.frames.poll(3,TimeUnit.SECONDS);
        check(msg!=null,"missing reply frame");
        return new JSONObject(msg);
    }
    // No bind/accept. Exercise the production ownership checks with an
    // inert server socket and synthetic application preferences.
    private static SidecarProxyServer listener()throws Exception{
        var server=new SidecarProxyServer(null);
        Field running=SidecarProxyServer.class.getDeclaredField("running");
        Field socket=SidecarProxyServer.class.getDeclaredField("serverSocket");
        Field owner=LocalProxyRuntime.class.getDeclaredField("proxy");
        running.setAccessible(true);socket.setAccessible(true);owner.setAccessible(true);
        socket.set(server,new ServerSocket(){@Override public boolean isBound(){return true;}});
        running.setBoolean(server,true);
        owner.set(null,server);
        return server;
    }
    private static void blocked(SidecarProxyServer owner,String url)throws Exception{
        URL target=new URL(url);
        try{LocalProxyRuntime.open(owner,target);throw new AssertionError("unexpected admission");}
        catch(IOException expected){checks++;}
    }
    public static void main(String[] args)throws Exception{
        URL.setURLStreamHandlerFactory(protocol->{
            if(!"http".equals(protocol)&&!"https".equals(protocol))return null;
            return new URLStreamHandler(){
                protected URLConnection openConnection(URL url){
                    if(!"https".equals(url.getProtocol()))throw new AssertionError("local proxy selection");
                    return new Http(url);
                }
                protected URLConnection openConnection(URL url, java.net.Proxy proxy){
                    if(proxy!=java.net.Proxy.NO_PROXY||!"127.0.0.1".equals(url.getHost()))
                        throw new AssertionError("unexpected direct connection");
                    return new Http(url);
                }
            };
        });
        Context c=new Context();
        GatewayApp.initialize(c);
        GatewayApp.setAutoStartEnabled(true);
        // This JVM has no Android Keystore. Use a synthetic marker only.
        Field local=GatewayApp.class.getDeclaredField("cachedLocalApiKey");
        local.setAccessible(true);local.set(null,"test-only");
        String key="x".repeat(28),other="y".repeat(28);
        var prefs=c.getSharedPreferences("omnigate_integrated_compat",0);
        prefs.edit().putString("custom_public_url","https://one.invalid").putBoolean("custom_public_url_verified",true)
            .putString("relay_key",key).commit();
        check(GatewayApp.relayBaseUrl().equals("https://one.invalid"),"legacy pairing readable");
        try{GatewayApp.setRelayBaseUrl("https://two.invalid");throw new AssertionError("legacy implicit key reuse");}
        catch(IllegalArgumentException expected){checks++;}
        GatewayApp.setTunnelEnabled(true);
        try{GatewayApp.saveRelayPair("https://two.invalid",key);throw new AssertionError("implicit key reuse");}
        catch(IllegalArgumentException expected){checks++;}
        var previous=new HashMap<>(prefs.data);
        prefs.failCommit=true;
        try{GatewayApp.saveRelayPair("https://two.invalid",other);throw new AssertionError("commit");}
        catch(IllegalStateException expected){checks++;}
        check(!GatewayApp.tunnelEnabled()&&GatewayApp.relayKey().equals(key)&&
            GatewayApp.relayBaseUrl().equals("https://one.invalid"),"rollback and quarantine");
        check(previous.equals(prefs.data),"failed write preserved legacy fields exactly");
        prefs.failCommit=false;
        GatewayApp.saveRelayPair("https://one.invalid",other);
        check(GatewayApp.tunnelEnabled()&&GatewayApp.relayKey().equals(other),"explicit pairing restored");
        for(String bad:List.of("http://one.invalid","https://user@one.invalid","https://one.invalid/path",
                "https://one.invalid?key=test","https://localhost.","https://127.0.0.2","https://[::1]")){
            prefs.edit().putString("relay_base_url",bad).commit();
            check(GatewayApp.relayBaseUrl().isEmpty()&&GatewayApp.relayWebSocketUrl().isEmpty(),
                "invalid persisted origin must be inert");
            check(bad.equals(prefs.getString("relay_base_url","")),"never repair settings on read");
        }
        prefs.edit().putString("relay_base_url","https://ONE.invalid/").commit();
        check("wss://one.invalid/__device".equals(GatewayApp.relayWebSocketUrl()),"normalize saved HTTPS origin");
        check(parsed("Content-Length: 2","{}"),"normal request");
        check(!parsed("Transfer-Encoding:\r\nContent-Length: 2","{}"),"empty transfer encoding");
        check(!parsed("Content-Length: +2","{}"),"signed length");
        check(!parsed("Content-Length: \"2\"","{}"),"quoted length");
        check(!parsed("Transfer-Encoding: chunked","+2\r\n{}\r\n0\r\n\r\n"),"signed chunk size");
        check(!parsed("X-OmniGate-Local-Request: 1\r\nx-omnigate-local-request: 2",""),"duplicate local ticket");
        check(parsed("Transfer-Encoding: chunked","2\r\n{}\r\n0\r\n\r\n"),"ordinary chunked request");
        check(!parsed("Content-Length: 2\r\nContent-Length: 2","{}"),"duplicate length");
        check(!parsed("Authorization: a\r\nauthorization: b",""),"duplicate identity");
        check(!parsed("Transfer-Encoding: chunked\r\nContent-Length: 0","0\r\n\r\n"),"ambiguous framing");
        check(!parsed("Content-Length: 3","{}"),"incomplete body");
        check(!parsed("Transfer-Encoding: chunked","2\r\n{}x\r\n0\r\n\r\n"),"invalid chunk terminator");
        check(!parsed("Transfer-Encoding: chunked","2\r\n{}\r\n0\r\n"),"truncated trailers");
        check(!parsed("X-Api-Key : ambiguous",""),"ambiguous credential name");
        String health="http://127.0.0.1:8787/health";
        blocked(LocalProxyRuntime.owner(),health);
        var retired=listener();
        var probe=LocalProxyRuntime.open(retired,new URL(health));
        check(!probe.getInstanceFollowRedirects()&&!probe.getUseCaches(),"local health redirects and caches disabled");
        for(String destination:List.of("http://example.invalid:8787/health","http://127.0.0.1:9999/health",
                "http://x@127.0.0.1:8787/health",health+"#fragment","https://127.0.0.1:8787/health"))
            blocked(retired,destination);
        var stale=new CloudflareRelayClient(GatewayApp.relayWebSocketUrl(),
            GatewayApp.effectivePublicUrl(),other,8787,s->{});
        try{
            stale.start();
            var ws=next();
            LocalProxyRuntime.stop();
            listener();
            blocked(retired,health);
            check(!stale.isConnected()&&!LocalProxyRuntime.owns(retired),"replacement never inherits relay");
            ws.listener.onMessage(ws,"{\"type\":\"req\",\"id\":\"old\",\"method\":\"POST\",\"path\":\"/v1/chat/completions\",\"body\":\"e30=\"}");
            ws.listener.onFailure(ws,new IOException(),null);
            check(!stale.isRunning()&&ws.frames.isEmpty()&&posts.get()==0,"no stale local post or retry");
        }finally{stale.stop();}
        CloudflareRelayClient relay=new CloudflareRelayClient(GatewayApp.relayWebSocketUrl(),
            GatewayApp.effectivePublicUrl(),other,8787,s->{});
        try{
            relay.start();
            var a=next();
            check(relay.isConnected(),"opened");
            String msg=new JSONObject().put("type","req").put("id","test-event").put("method","POST")
                .put("path","/v1/chat/completions").put("body","e30=")
                .put("headers",new JSONObject().put("Cookie","synthetic").put("X-OmniGate-Local-Request","synthetic").put("X-OmniGate-Instance-Key","synthetic")).toString();
            a.listener.onMessage(a,msg);
            var start=frame(a);
            check("resStart".equals(start.optString("type"))&&!start.toString().contains("synthetic"),"private headers");
            ByteArrayOutputStream reply=new ByteArrayOutputStream();
            int chunks=0;
            for(JSONObject part=frame(a);!"resEnd".equals(part.optString("type"));part=frame(a)){
                if(!"resChunk".equals(part.optString("type"))||++chunks>RESPONSE.length)
                    throw new AssertionError("invalid response chunk");
                reply.write(Base64.getDecoder().decode(part.getString("data")));
            }
            check(Arrays.equals(RESPONSE,reply.toByteArray()),"exact response including short tail");
            int arrays=android.util.Base64.inputArrays();
            System.out.println("SYNTHETIC_RESPONSE bytes="+reply.size()+" chunks="+chunks+" encoder_inputs="+arrays);
            check(chunks>1&&arrays==1,"reuse response input without retaining another chunk");
            check(posts.get()==1&&!leaked.get(),"single local body and no forwarded cookie");
            a.listener.onClosing(a,1001,"");
            check(!relay.isConnected(),"closing immediately stops admission");
            a.listener.onMessage(a,msg);
            a.listener.onClosed(a,1001,"");
            var b=next();
            a.listener.onFailure(a,new IOException(),null);
            check(relay.isConnected()&&a.frames.isEmpty(),"old failure ignored");
            b.listener.onMessage(b,msg);
            check(frame(b).optInt("status")==409&&posts.get()==1,"no replay on new socket");
            String uncertain=new JSONObject(msg).put("id","uncertain-delivery").toString();
            disconnectAfterWrite.set(true);
            b.listener.onMessage(b,uncertain);
            var failure=frame(b);
            check("resError".equals(failure.optString("type"))&&failure.optInt("status")==502&&posts.get()==2,
                "lost response after the second distinct POST");
            b.listener.onFailure(b,new IOException(),null);
            var last=next();
            last.listener.onMessage(last,uncertain);
            check(frame(last).optInt("status")==409&&posts.get()==2&&!leaked.get(),
                "uncertain delivery cannot be repeated after reconnect");
            last.listener.onFailure(last,new IOException(),null);
            check(!relay.isRunning()&&!relay.isConnected()&&OkHttpClient.opened.isEmpty(),"rapid opens do not renew budget");
        }finally{relay.stop();}
        for(boolean tls:new boolean[]{true,false}){
            var terminal=new CloudflareRelayClient(GatewayApp.relayWebSocketUrl(),
                GatewayApp.effectivePublicUrl(),other,8787,s->{});
            try{
                terminal.start();
                var ws=next();
                if(tls)ws.listener.onFailure(ws,new javax.net.ssl.SSLException("test"),null);
                else{
                    ws.listener.onClosing(ws,1000,"");
                    ws.listener.onFailure(ws,new IOException(),null);
                }
                check(!terminal.isRunning()&&!terminal.isConnected()&&OkHttpClient.opened.isEmpty(),
                    "terminal close and TLS failures never auto-reconnect");
            }finally{terminal.stop();}
        }
        RelayRuntime.ensureStarted();
        var granted=next();
        check(RelayRuntime.isConnected(),"explicit live relay");
        LocalProxyRuntime.stop();
        listener();
        check(RelayRuntime.ensureStarted().contains("手动")&&!RelayRuntime.isStarted()&&OkHttpClient.opened.isEmpty(),
            "ensureStarted will not transfer socket ownership or reconnect on listener replacement");
        RelayRuntime.restart();
        granted=next();
        check(RelayRuntime.isConnected(),"explicit restart binds current listener");
        GatewayApp.setTunnelEnabled(false);
        GatewayApp.setTunnelEnabled(true);
        check(!RelayRuntime.isStarted(),"disable and re-enable cannot recycle old authorization");
        granted.listener.onOpen(granted,null);
        check(!RelayRuntime.isStarted()&&!RelayRuntime.isConnected(),"revoked socket cannot revive");
        LocalProxyRuntime.stop();
        System.out.println("R5/R5.1/R5.3 TRANSPORT JVM PASS checks="+checks+" POST_WRITES="+posts.get()+" DISTINCT_POSTS=2 NETWORK=FAKE");
    }
}
