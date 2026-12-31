package app.omnipaws.browser;

import java.util.concurrent.*;
import java.util.*;

public final class BrowserFlowChecks {
    private static int checks;
    private static final String A = "https://a.invalid/start?local=SYNTHETIC",
            B = "https://b.invalid/redirect", C = "https://c.invalid/draft";
    private static void ok(boolean value, String label) {
        checks++;
        if (!value) throw new AssertionError(label);
    }

    private static void addresses() {
        AddressBarState s = new AddressBarState();
        ok("".equals(s.replacement()) && !s.holding() && s.committedOrigin()==null, "initial blank");
        s.submit(A);
        ok(A.equals(s.replacement()) && s.committedOrigin()==null, "explicit go is provisional");
        s.observe(A,true);
        ok(A.equals(s.replacement()) && "https://a.invalid".equals(s.committedOrigin()),"actual commit");
        // Test the same model used by the Android TextWatcher and all engine callbacks.
        s.focus(true); s.edited(); String field=C;
        for (String url : new String[]{B, A, B+"/next", B+"/next#part"}) {
            s.unconfirmed(); s.observe(url,false);
            if (s.replacement()!=null) field=s.replacement();
            ok(field.equals(C)&&s.committedOrigin()==null,"redirect does not overwrite draft");
            s.observe(url,true);
            if (s.replacement()!=null) field=s.replacement();
            ok(field.equals(C)&&s.holding() && WebPolicy.origin(url).equals(s.committedOrigin()),"commit preserves draft, not origin");
        }
        s.focus(false);
        ok(s.holding() && s.replacement()==null,"dirty draft persists when tapping another control");
        s.discard();
        ok((B+"/next#part").equals(s.replacement())&&!s.holding(),"explicit discard restores latest observed URL");
        s.focus(true); s.observe(A,true);
        ok(s.replacement()==null && "https://a.invalid".equals(s.committedOrigin()),"focus before typing protects selection");
        s.focus(false);
        ok(A.equals(s.replacement()),"unmodified focus releases update");
        s.focus(true); s.edited(); s.submit(C);
        ok(C.equals(s.replacement())&&!s.holding()&&s.committedOrigin()==null,"manual submit clears draft and treats URL as provisional");
        s.observe("javascript:synthetic",true);
        ok(C.equals(s.replacement())&&s.committedOrigin()==null,"reject malformed engine address");
        s.observe(B,true); s.unconfirmed();
        ok(B.equals(s.replacement())&&s.committedOrigin()==null,"navigation invalidation clears actual origin");
        AddressBarState separate = new AddressBarState();
        ok(separate.committedOrigin()==null&&separate.replacement().isEmpty(),"space/rotation new identity starts blank");
        try { separate.submit("http://a.invalid"); throw new AssertionError("invalid submit"); }
        catch(IllegalArgumentException expected) { ok(separate.replacement().isEmpty(),"invalid input cannot replace location"); }
    }

    private static void exports() throws Exception {
        ExportOutcome notLaunched=new ExportOutcome();
        ok(notLaunched.cancel()==null && notLaunched.cancelled(),"no target no misleading warning");
        ok(notLaunched.finish(false)==null && notLaunched.finish(true)==null,"cancel never succeeds later");
        ExportOutcome selected=new ExportOutcome(); selected.pickerLaunched();
        String warning=selected.cancel();
        ok(warning!=null&&warning.contains("不完整")&&selected.cancelled(),"warn possible partial file on canceled picker or export");
        ok(selected.finish(true)==null&&selected.cancel()==null&&selected.finish(false)==null,"exactly one cancel warning");
        ExportOutcome success=new ExportOutcome();success.pickerLaunched();
        ok("已保存文件".equals(success.finish(true))&&success.cancel()==null,"success is single terminal report");
        ExportOutcome failure=new ExportOutcome();failure.pickerLaunched();
        ok(failure.finish(false).contains("不完整")&&failure.finish(true)==null&&failure.cancel()==null,"failure terminal and warns");
        // Concurrent synthetic lifecycle races: destination exists, exactly one result even if cancellation
        // happens while a worker posts completion. No real document or provider is accessed.
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            for(int i=0;i<160;i++) {
                ExportOutcome out=new ExportOutcome();out.pickerLaunched();
                CountDownLatch ready=new CountDownLatch(1);
                Future<String> x=pool.submit(()->{ready.await();return out.cancel();});
                Future<String> y=pool.submit(()->{ready.await();return out.finish(false);});
                ready.countDown();
                String a=x.get(2,TimeUnit.SECONDS), b=y.get(2,TimeUnit.SECONDS);
                ok((a==null)^(b==null),"one terminal message in cancellation/failure race");
                ok((a==null?b:a).contains("不完整")&&out.cancel()==null&&out.finish(true)==null,
                    "possible incomplete warning never suppressed or repeated");
            }
        } finally { pool.shutdownNow(); }
    }

    public static void main(String[] args) throws Exception {
        addresses(); exports();
        System.out.println("WEBVIEW_FLOW_JVM_PASS checks="+checks+" export_races=160 engine=NOT_TESTED device=NOT_TESTED");
    }
}
