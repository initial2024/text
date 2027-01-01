package app.omnipaws.browser;

/** Pure exact focus-return ticket tests; action counter replaces real native UI. */
final class GeckoToolGateChecks {
    static int checks,actions;
    static void ok(boolean yes,String label){if(!yes)throw new AssertionError(label);checks++;}
    public static void main(String[] args){
        GeckoToolGate gate=new GeckoToolGate();Object visit=new Object(),source=new Object();
        Object wrong=new Object();Runnable action=()->actions++;
        ok(gate.stage(null,source,1,9,action)==null,"no unbound visit");
        ok(gate.stage(visit,null,1,9,action)==null,"no source");
        ok(gate.stage(visit,source,-1,9,action)==null,"uninitialized generation");
        ok(gate.stage(visit,source,1,9,null)==null,"no explicit action");
        GeckoToolGate.Ticket first=gate.stage(visit,source,1,9,action);
        ok(first!=null&&gate.current()==first,"exact pending");
        ok(gate.stage(visit,source,1,9,action)==null,"no duplicate pending");
        ok(gate.take(first,visit,source,1,9,true,true,false)==null&&gate.current()==first,"await actual focus");
        ok(actions==0,"not executed in unfocused state");
        Runnable approved=gate.take(first,visit,source,1,9,true,true,true);
        ok(approved==action&&gate.current()==null,"focus return consumes first");
        approved.run();
        ok(actions==1&&gate.take(first,visit,source,1,9,true,true,true)==null,"no replay");
        for(int n=0;n<6;n++){
            GeckoToolGate.Ticket ticket=gate.stage(visit,source,1,9,action);
            ok(ticket!=null,"new ticket "+n);
            ok(gate.take(ticket,n==0?wrong:visit,n==1?wrong:source,n==2?2:1,n==3?10:9,
                    n!=4,n!=5,true)==null&&gate.current()==null,"stale or modal "+n);
            ok(gate.take(ticket,visit,source,1,9,true,true,true)==null,"no later revival "+n);
        }
        GeckoToolGate.Ticket ticket=gate.stage(visit,source,1,9,action);
        ok(gate.take(first,visit,source,1,9,true,true,true)==null&&gate.current()==ticket,"late drain cannot clear new");
        gate.cancel(first);ok(gate.current()==ticket,"late cancellation cannot clear new");
        gate.cancel(ticket);ok(gate.current()==null,"timeout current ticket");
        ok(gate.take(ticket,visit,source,1,9,true,true,true)==null,"late focus after timeout");
        ticket=gate.stage(visit,source,1,9,action);gate.cancel();
        ok(gate.take(ticket,visit,source,1,9,true,true,true)==null&&actions==1,"cancel all on lifecycle/document change");
        System.out.println("GECKO_TOOL_HANDOFF_PASS checks="+checks+" engine=NOT_RUN network=NONE");
    }
}
