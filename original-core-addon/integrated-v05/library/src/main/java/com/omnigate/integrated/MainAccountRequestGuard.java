package com.omnigate.integrated;

import android.content.Context;

/**
 * Only a verified original MainActivity/OverlayService API owner may send.
 * The original immutable WebDriver does NOT inherit an auxiliary Gecko slot.
 * A chosen primary target blocks all other webpage-adapter model submissions
 * until exact context+provider+socket-owner proof. Claude's own API bypasses
 * this *native* browser context check, not any Claude risk/throttle circuit.
 */
final class MainAccountRequestGuard {
    private MainAccountRequestGuard(){}
    static MainAccountRoutePolicy.Decision evaluate(Context ctx,String channel){
        if("claude".equals(channel))
            return MainAccountRoutePolicy.decide(false,null,channel,false,false);
        MainAccountTargetStore.Target t=MainAccountTargetStore.active(ctx);
        if(t==null)
            return MainAccountRoutePolicy.decide(false,null,channel,false,false);
        if(!t.provider.equals(channel))
            return MainAccountRoutePolicy.decide(true,t.provider,channel,false,false);
        boolean verified=OriginalCoreBridge.verifiedActiveDriverUsesContext(
            t.provider,t.contextId);
        return MainAccountRoutePolicy.decide(true,t.provider,channel,
            OriginalCoreBridge.isExactActiveApiOwner(),verified);
    }
    /** A provider label or a new "main" activity is not proof of continuity. */
    static final class Binding {
        final int port;
        private final String channel;
        private final Context app;
        private final long revision;
        private final MainAccountTargetStore.Target target;
        private final NativeGeckoContextInspector.Endpoint endpoint;
        private final NativeGeckoContextInspector.Identity identity;
        private Binding(Context c,String channel)throws Exception{
            this.app=c.getApplicationContext();
            this.channel=channel;
            port=OriginalCoreBridge.configuredPort();
            revision=MainAccountTargetStore.revision();
            target=MainAccountTargetStore.active(app);
            endpoint=OriginalCoreBridge.verifiedEndpoint();
            identity=new NativeGeckoContextInspector.Identity(endpoint.driver,
                channel,target==null?null:target.contextId);
        }
        boolean current(){
            try{
                MainAccountTargetStore.Target now=MainAccountTargetStore.active(app);
                if(target==null?now!=null:now==null||target.slot!=now.slot||
                        !target.provider.equals(now.provider)||!target.contextId.equals(now.contextId))return false;
                return port==OriginalCoreBridge.configuredPort()&&
                    channel.equals(ProviderRiskScopes.fromModel(OriginalCoreBridge.activeProviderModel()))&&
                    evaluate(app,channel).allowed&&identity.matches(endpoint.driver)&&
                    endpoint.same(OriginalCoreBridge.verifiedEndpoint())&&
                    revision==MainAccountTargetStore.revision();
            }catch(Exception lost){return false;}
        }
        /** A read can block across a handoff. Check after each read, including
         * EOF, before the proxy can forward bytes or synthesize completion. */
        java.io.InputStream guardResponse(java.io.InputStream stream){
            return new java.io.FilterInputStream(stream){
                @Override public int read()throws java.io.IOException{
                    int value=in.read();
                    requireCurrent();
                    return value;
                }
                @Override public int read(byte[] bytes,int offset,int count)throws java.io.IOException{
                    int n=in.read(bytes,offset,count);
                    requireCurrent();
                    return n;
                }
                @Override public int read(byte[] bytes)throws java.io.IOException{
                    return read(bytes,0,bytes.length);
                }
            };
        }
        void requireCurrent()throws java.io.IOException{
            if(!current())throw new java.io.IOException("native_request_owner_changed");
        }
    }
    /** A pending picker or cached reply must not keep an Activity alive. */
    static final class Ticket {
        private final java.lang.ref.WeakReference<Object> host,server,driver,socket,session,bridge,provider;
        private final int port;
        private final String channel;
        private final long revision;
        Ticket(Binding b){
            port=b.port;
            host=new java.lang.ref.WeakReference<>(b.endpoint.host);
            server=new java.lang.ref.WeakReference<>(b.endpoint.server);
            bridge=new java.lang.ref.WeakReference<>(b.identity.bridge());
            provider=new java.lang.ref.WeakReference<>(b.identity.provider());
            driver=new java.lang.ref.WeakReference<>(b.endpoint.driver);
            socket=new java.lang.ref.WeakReference<>(b.endpoint.socket);
            session=new java.lang.ref.WeakReference<>(b.identity.session());
            channel=b.channel;
            revision=b.revision;
        }
        boolean matches(Binding b){
            return b!=null&&port==b.port&&revision==b.revision&&channel.equals(b.channel)&&
                server.get()==b.endpoint.server&&bridge.get()==b.identity.bridge()&&
                provider.get()==b.identity.provider()&&
                host.get()==b.endpoint.host&&driver.get()==b.endpoint.driver&&
                socket.get()==b.endpoint.socket&&session.get()==b.identity.session();
        }
        boolean current(){return matches(bind(channel));}
    }

    static Binding selected(){return bind(ProviderRiskScopes.fromModel(OriginalCoreBridge.activeProviderModel()));}

    /** Never store the body separately from its owner. */
    static final class ScopedText {
        final Ticket owner;
        final String text;
        ScopedText(Ticket owner,String text){this.owner=owner;this.text=text;}
        String read(Binding current,String fallback){
            return owner!=null&&owner.matches(current)?text:fallback;
        }
    }

    /** Local UI -> 8787 only. The proxy must see the initiating session,
     * even if the same model is now served by a different socket owner.
     * This correlation never replaces the installation's normal API auth. */
    static final class Handoff implements AutoCloseable {
        static final String HEADER="x-omnigate-local-request";
        private static final java.util.concurrent.ConcurrentMap<String,Ticket> pending=
            new java.util.concurrent.ConcurrentHashMap<>();
        final String token=java.util.UUID.randomUUID().toString();
        private final Ticket ticket;
        Handoff(Binding binding){
            ticket=new Ticket(binding);
            if(pending.putIfAbsent(token,ticket)!=null)throw new IllegalStateException("request_id_collision");
        }
        static boolean consume(String id,Binding binding){
            if(id==null||id.length()!=36)return false;
            Ticket expected=pending.remove(id);
            return expected!=null&&expected.matches(binding);
        }
        @Override public void close(){pending.remove(token,ticket);}
    }

    static Binding bind(String channel){
        try{
            Binding binding=new Binding(GatewayApp.applicationContext(),channel);
            return binding.current()?binding:null;
        }catch(Exception lost){return null;}
    }

    static String state(Context c){
        try{
            MainAccountTargetStore.Target target=MainAccountTargetStore.active(c);
            if(target==null)return "原版执行账号 · 未启用独立绑定（按原版登录）";
            String p=target.provider+" / 账号 "+(target.slot+1);
            MainAccountRoutePolicy.Decision d=evaluate(c,target.provider);
            if(d.allowed&&d.outcome==MainAccountRoutePolicy.Outcome.VERIFIED)
                return "主执行上下文匹配："+p+
                    "（仅证明 Gecko 存储隔离，仍需真实登录/回复验收）";
            return "主执行目标待接线："+p+" · "+d.outcome.name()+
                "；8787 禁止向旧会话发送";
        }catch(RuntimeException corrupted){
            return "主执行绑定状态异常：禁止模型发送；请检查设备资料";
        }
    }
}
