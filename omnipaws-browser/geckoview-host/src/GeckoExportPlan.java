package app.omnipaws.browser;

import java.util.Objects;

/** Process-local one-shot picker handoff. No browser lease or persisted URI grant crosses the picker; only an in-memory
 * exact private-file identity and one transient result survive in this Activity instance.
 */
final class GeckoExportPlan {
    static final int FIRST_CODE=0x4100, LIMIT_CODE=0x7fff;
    enum Phase { PICKER, RETURNED, WRITING }
    static final class Ticket {
        final Spaces.Entry entry;
        final DownloadStore.Item file;
        final int code;
        final ExportOutcome outcome=new ExportOutcome();
        private volatile Object destination;
        private Ticket(Spaces.Entry entry,DownloadStore.Item file,int code) {
            this.entry=Objects.requireNonNull(entry);this.file=Objects.requireNonNull(file);this.code=code;
        }
        Object destination(){return destination;}
    }
    private volatile Ticket active;
    private volatile Phase phase;
    static int nextCode(int stored) {
        if(stored<FIRST_CODE || stored>=LIMIT_CODE) throw new IllegalArgumentException("export codes exhausted or invalid");
        return stored+1;
    }
    synchronized Ticket begin(Spaces.Entry entry,DownloadStore.Item file,int code) {
        if(active!=null || code<FIRST_CODE || code>=LIMIT_CODE || entry==null || file==null) return null;
        active=new Ticket(entry,file,code);phase=Phase.PICKER;return active;
    }
    Ticket current(){return active;}
    boolean waiting(){return active!=null && phase==Phase.PICKER;}
    boolean returned(Ticket t){return t!=null && active==t && phase==Phase.RETURNED;}
    boolean writing(Ticket t){return t!=null && active==t && phase==Phase.WRITING && !t.outcome.cancelled();}
    synchronized Ticket waitingCode(int code){return waiting() && active.code==code?active:null;}
    synchronized void launched(Ticket t){if(t!=null && active==t) t.outcome.pickerLaunched();}
    synchronized boolean select(Ticket t,Object destination){
        if(t==null || active!=t || phase!=Phase.PICKER || destination==null) return false;
        t.destination=destination;phase=Phase.RETURNED;return true;
    }
    synchronized boolean approve(Ticket t,Object destination){
        if(!returned(t) || t.destination!=destination || destination==null) return false;
        phase=Phase.WRITING;return true;
    }
    synchronized String cancel(Ticket t){
        if(t==null || active!=t) return null;
        // Invalidate before UI/disk work; old callbacks cannot act on a successor.
        active=null;phase=null;t.destination=null;return t.outcome.cancel();
    }
    synchronized String finish(Ticket t,boolean saved){
        if(t==null || active!=t || phase!=Phase.WRITING) return null;
        active=null;phase=null;t.destination=null;return t.outcome.finish(saved);
    }
}
