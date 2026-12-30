package com.omnigate.integrated;

/** Zero-trust policy; model name and isolated-browser selection never prove a main login. */
final class MainAccountRoutePolicy {
    enum Outcome { LEGACY_UNBOUND, VERIFIED, PROVIDER_MISMATCH,
        OWNER_UNVERIFIED, CONTEXT_UNVERIFIED }
    static final class Decision {
        final boolean allowed;
        final Outcome outcome;
        Decision(boolean allowed,Outcome outcome){
            this.allowed=allowed;this.outcome=outcome;
        }
    }
    private MainAccountRoutePolicy(){}
    static boolean validRoute(String method,String path,int bytes){
        if("GET".equals(method))return bytes==0&&path!=null&&path.startsWith("/v1/");
        return "POST".equals(method)&&bytes>0&&("/v1/chat/completions".equals(path)||
            "/v1/responses".equals(path)||"/v1/completions".equals(path));
    }
    static boolean privateHeader(String name){
        return "x-omnigate-local-request".equals(name)||"cookie".equals(name)||"cookie2".equals(name)||"set-cookie".equals(name)||
            "set-cookie2".equals(name)||"authorization".equals(name)||"proxy-authorization".equals(name)||
            "x-api-key".equals(name)||"x-dsh-gateway-token".equals(name)||
            "x-omnigate-public-relay".equals(name)||"x-omnigate-instance-key".equals(name);
    }
    static boolean singletonHeader(String name){
        return "x-omnigate-local-request".equals(name)||"content-length".equals(name)||"transfer-encoding".equals(name)||
            "authorization".equals(name)||"x-api-key".equals(name)||"x-dsh-gateway-token".equals(name)||
            "x-omnigate-public-relay".equals(name)||"x-omnigate-instance-key".equals(name);
    }
    static Decision decide(boolean armed,String desiredProvider,String nativeProvider,
            boolean exactMainOwner,boolean exactGeckoContext){
        if(!armed)return new Decision(true,Outcome.LEGACY_UNBOUND);
        if(desiredProvider==null||!desiredProvider.equals(nativeProvider))
            return new Decision(false,Outcome.PROVIDER_MISMATCH);
        if(!exactMainOwner)return new Decision(false,Outcome.OWNER_UNVERIFIED);
        if(!exactGeckoContext)return new Decision(false,Outcome.CONTEXT_UNVERIFIED);
        return new Decision(true,Outcome.VERIFIED);
    }
}
