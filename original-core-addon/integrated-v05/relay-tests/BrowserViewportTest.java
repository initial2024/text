package com.omnigate.integrated;

/** Deterministic geometry and site-summary regression; not a device measurement. */
public final class BrowserViewportTest {
    private static int count;
    private static void check(boolean test, String name) {
        if (!test) throw new AssertionError(name);
        count++;
    }

    public static void main(String[] args) {
        // Heights include normal portrait, landscape and a short IME-resized window.
        for (int density : new int[]{1,2,3,4}) {
            for (int height : new int[]{0,40,120,144,180,225,320,480,600,752,800,1024,1366}) {
                int row=48*density, remaining=height*density-row;
                int content=Math.max(0,height*density-120*density);
                int expanded=BrowserViewport.panelLimit(remaining,row,320*density);
                check(expanded>=0 && expanded<=320*density,"tools bounded");
                check(content-expanded>=expanded,"web keeps at least half of usable space");
                check(expanded==Math.min(content/2,320*density),"exact split");
            }
        }
        check(BrowserViewport.panelLimit(752-48,48,320)==316,"360x800 minus 48dp insets");
        check(BrowserViewport.panelLimit(1925-123,123,819)==809,"921x2048 illustrative pixel budget");
        for (String bad : new String[]{null,"","data:text/html,hello","http://a:0","https://x:65536",
                "https://account:password@site.invalid/?q=x","https://user@site.invalid","https://host\\@third.invalid",
                "https://site.invalid\n/private","javascript:foo()","file:///secret","about:blank",
                "https://example.invalid/"+"z".repeat(8200)})
            check("网址".equals(BrowserViewport.siteLabel(bad)),"suppress non-authoritative site");
        check("https://site.invalid:9443".equals(BrowserViewport.siteLabel(
                "HTTPS://Site.invalid:9443/path?token=secret#details")),"strip private parts");
        check("http://example.invalid".equals(BrowserViewport.siteLabel(
                "http://Example.invalid/path?q=code")),"do not upgrade scheme");
        check("https://[::1]".equals(BrowserViewport.siteLabel("https://[::1]/")),"IPv6");
        System.out.println("BROWSER_VIEWPORT_JVM_CHECKS="+count);
    }
}
