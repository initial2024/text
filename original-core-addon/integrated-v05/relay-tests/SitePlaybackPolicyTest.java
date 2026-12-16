package com.omnigate.integrated;

public final class SitePlaybackPolicyTest {
    private static int passed;
    private static void check(boolean got,String label){
        if(!got)throw new AssertionError(label);
        passed++;
    }
    public static void main(String[] args){
        String a=AccountBrowserSlots.newContextId(),b=AccountBrowserSlots.newContextId();
        SitePlaybackPolicy.Kind sound=SitePlaybackPolicy.Kind.AUDIBLE,mute=SitePlaybackPolicy.Kind.MUTED;
        SitePlaybackPolicy.Scope one=SitePlaybackPolicy.Scope.of(a,"https://Example.test:443/inbox?hidden=yes#note",sound);
        SitePlaybackPolicy.Scope reopen=SitePlaybackPolicy.Scope.of(a,"https://example.test/other",sound);
        SitePlaybackPolicy.Scope other=SitePlaybackPolicy.Scope.of(b,"https://example.test",sound);
        SitePlaybackPolicy.Scope port=SitePlaybackPolicy.Scope.of(a,"https://example.test:8443",sound);
        SitePlaybackPolicy.Scope sub=SitePlaybackPolicy.Scope.of(a,"https://sub.example.test",sound);
        SitePlaybackPolicy.Scope muted=SitePlaybackPolicy.Scope.of(a,"https://example.test",mute);
        check(one.equals(reopen),"same profile and origin on reopening");
        check("https://example.test".equals(one.origin),"request path and query never stored as origin");
        check(!one.equals(other)&&!one.equals(port)&&!one.equals(sub)&&!one.equals(muted),"exact scope for readback/revoke");
        for(String u:new String[]{"http://example.test","file:///foo","data:text/plain,x",
                "about:blank","blob:https://example.test/thing","https://@example.test",
                "https://example.test:0","https://example.test:65536","https://example.test:",
                "https://example.test^attrs","//example.test","https://"})
            check(SitePlaybackPolicy.Scope.of(a,u,sound)==null,"reject unsafe scheme/authority "+u);
        check(SitePlaybackPolicy.samePrincipal(one,"https://example.test^trustedEngineAttributes")
                &&!SitePlaybackPolicy.samePrincipal(one,"https://frame.example.test")
                &&!SitePlaybackPolicy.samePrincipal(one,"data:text/plain,x"),"same principal, not third-party/opaque");
        SitePlaybackPolicy.Requests<String> req=new SitePlaybackPolicy.Requests<>();
        check(req.add(one,"initial")&&req.add(reopen,"duplicate")&&req.add(muted,"different"),"queue requests");
        check(one.equals(req.next())&&"initial".equals(req.first(one)),"one visible");
        check(req.resolve(one).equals(java.util.Arrays.asList("initial","duplicate"))
                &&muted.equals(req.next()),"coalesces only identical scope");
        check(req.cancelAll().equals(java.util.List.of("different"))&&req.next()==null,"navigate/close rejects remaining without reusing");
        check(SitePlaybackPolicy.mayRemember(true,SitePlaybackPolicy.Duration.PRIVATE_SESSION)
                &&!SitePlaybackPolicy.mayRemember(true,SitePlaybackPolicy.Duration.UNTIL_REVOKED)
                &&!SitePlaybackPolicy.mayRemember(false,SitePlaybackPolicy.Duration.PRIVATE_SESSION)
                &&!SitePlaybackPolicy.mayRemember(false,SitePlaybackPolicy.Duration.NO_DECISION)
                &&SitePlaybackPolicy.mayRemember(false,SitePlaybackPolicy.Duration.UNTIL_REVOKED),"guest never persists and cancel is neutral");
        check(GeckoDownloadResponsePolicy.displaySource("http://files.test:8080/x?private=yes")
                .equals("http://files.test:8080（未加密）"),"no fabricated TLS");
        check(GeckoDownloadResponsePolicy.displaySource("blob:https://files.test/id")
                .equals("网页临时文件 · https://files.test"),"blob origin not payload");
        check(GeckoDownloadResponsePolicy.displaySource("https://a:b@files.test/path")
                .equals("未知网页来源"),"no credential label");
        System.out.println("SITE_PLAYBACK_AND_FILE_POLICY="+passed+" checks PASS");
    }
}
