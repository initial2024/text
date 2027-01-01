package app.omnipaws.browser;

/** UI-thread exact once-only handoff from an owned tools dialog to an existing native tool.
 * A dialog can dismiss before the Activity regains focus; never bypass the old focus/lease checks.
 */
final class GeckoToolGate {
    static final class Ticket {
        final Object visit,source;
        final long generation,epoch;
        private final Runnable action;
        private Ticket(Object visit,Object source,long generation,long epoch,Runnable action){
            this.visit=visit;this.source=source;this.generation=generation;this.epoch=epoch;this.action=action;
        }
    }
    private Ticket pending;
    Ticket stage(Object visit,Object source,long generation,long epoch,Runnable action){
        if(pending!=null || visit==null || source==null || generation<0 || action==null)return null;
        pending=new Ticket(visit,source,generation,epoch,action);return pending;
    }
    Ticket current(){return pending;}
    Runnable take(Ticket ticket,Object visit,Object source,long generation,long epoch,
                  boolean currentVisit,boolean noModal,boolean focused){
        if(ticket==null || ticket!=pending)return null;
        if(!currentVisit || !noModal || ticket.visit!=visit || ticket.source!=source ||
                ticket.generation!=generation || ticket.epoch!=epoch){pending=null;return null;}
        if(!focused)return null;
        pending=null;return ticket.action;
    }
    void cancel(Ticket ticket){if(ticket==pending)pending=null;}
    void cancel(){pending=null;}
}
