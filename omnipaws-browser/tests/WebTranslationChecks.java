package app.omnipaws.browser;

import java.util.*;
import java.util.function.*;

public final class WebTranslationChecks {
    static int checks;
    static void ok(boolean yes, String label) {
        checks++;
        if (!yes) throw new AssertionError(label);
    }
    static final class Fixture {
        boolean owner = true, network = true, consent = false, api = true;
        int starts, cancels, handoffs;
        final WebTranslationDispatch flow = new WebTranslationDispatch();
        final List<String> display = new ArrayList<>();
        BooleanSupplier deliver;
        Consumer<String> answer;
        WebTranslationDispatch.Service service = (text, direction, eligible, cb) -> {
            starts++; deliver = eligible; answer = cb;
            return () -> { cancels++; cb.accept("late-on-cancel"); };
        };
        long go(String text, boolean direction) {
            return flow.submit(text, direction, api, () -> owner, () -> network, () -> consent, service, display::add);
        }
        void sendToProvider() { if (deliver != null && deliver.getAsBoolean()) handoffs++; }
        String last() { return display.isEmpty() ? "" : display.get(display.size()-1); }
    }
    public static void main(String[] args) {
        for (int mask=0; mask<16; mask++) {
            Fixture f=new Fixture();
            f.owner=(mask&1)!=0; f.network=(mask&2)!=0; f.consent=(mask&4)!=0; f.api=(mask&8)!=0;
            f.go("Sign in",true); ok(f.starts==0 && f.last().equals(f.owner?"内置词条 · 登录":""),"local EN "+mask);
            f.go("登录",false); ok(f.starts==0 && f.last().equals(f.owner?"内置词条 · Sign in":""),"local ZH "+mask);
            long id=f.go("SYNTHETIC!",true);
            boolean expected=mask==15;
            ok(f.starts==(expected?1:0) && f.flow.pending(id)==expected,"service gate "+mask);
            f.sendToProvider(); ok(f.handoffs==(expected?1:0),"actual handoff gate "+mask);
        }
        for (int cause=0;cause<6;cause++) {
            Fixture f=new Fixture(); f.consent=true;
            long id=f.go("synthetic text",true);
            switch(cause) {
                case 0: f.owner=false;break;
                case 1: f.network=false;break;
                case 2: f.consent=false;break;
                case 3: f.flow.invalidate();break; // input edited
                case 4: f.flow.close();break;
                default: f.go("Sign out",true);break; // newer request
            }
            int n=f.display.size(); f.sendToProvider(); f.answer.accept("stale"); f.answer.accept("duplicate");
            ok(f.handoffs==0 && !f.flow.pending(id),"revoked before callback or transfer "+cause);
            ok(n==f.display.size() && !f.display.contains("late-on-cancel"),"no stale echo "+cause);
            ok(f.cancels==1,"cancel exactly once "+cause);
        }
        Fixture f=new Fixture(); f.consent=true;
        long old=f.go("first",true); Consumer<String> oldAnswer=f.answer;
        long now=f.go("second",true);
        f.flow.timeout(old,()->true,f.display::add); oldAnswer.accept("first");
        ok(f.flow.pending(now) && !f.display.contains("first"),"old timeout or completion cannot cancel successor");
        f.sendToProvider(); f.answer.accept("second result"); f.answer.accept("dup"); f.flow.timeout(now,()->true,f.display::add);
        ok(f.handoffs==1 && f.last().equals("second result") && !f.flow.pending(now),"one delivery");
        now=f.go("clock",true); f.flow.timeout(now,()->true,f.display::add); f.answer.accept("obsolete");
        ok(f.last().equals("等待系统翻译超时") && !f.flow.pending(now),"timeout cancels");
        int before=f.cancels;
        f.service=(text,direction,live,cb)->{ cb.accept("synchronous"); return ()->f.cancels++; };
        now=f.go("sync",true); ok(f.last().equals("synchronous")&&!f.flow.pending(now)&&f.cancels==before+1,"synchronous completion");
        f.service=(text,direction,live,cb)->{ throw new IllegalStateException("unavailable"); };
        now=f.go("error",true); ok(f.last().equals("系统翻译服务不可用")&&!f.flow.pending(now),"start failure");
        f.service=(text,direction,live,cb)->{ throw new NoClassDefFoundError("missing"); };
        now=f.go("missing",true); ok(f.last().equals("系统翻译服务不可用")&&!f.flow.pending(now),"linkage failure");
        now=f.go(" ",true); ok(!f.flow.pending(now)&&f.last().contains("2000"),"blank input");
        now=f.go("a".repeat(2001),true); ok(!f.flow.pending(now)&&f.last().contains("2000"),"oversize input");
        int prior=f.display.size();
        f.flow.close(); now=f.go("Sign in",true); ok(!f.flow.pending(now)&&f.display.size()==prior,"closed cannot reopen");
        Fixture newPanel=new Fixture(); now=newPanel.go("synthetic",false);
        ok(newPanel.starts==0&&!newPanel.flow.pending(now),"new panel requires fresh consent");
        System.out.println("WEBVIEW_TRANSLATION_JVM_PASS checks="+checks+" system_model=NOT_TESTED device=NOT_TESTED");
    }
}
