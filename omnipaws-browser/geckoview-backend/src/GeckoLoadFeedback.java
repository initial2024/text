package app.omnipaws.browser;

import java.util.Objects;

/** Display-only advisory evidence from real session callbacks. Gecko's progress/stop callbacks
 * carry no navigation ID. Once a load is overlapped or stopped in the same session, never
 * turn an unqualified callback into a precise percent or a success for the next navigation.
 * The existing navigation/lease policy remains authoritative, not this presentation state.
 */
final class GeckoLoadFeedback {
    enum Phase { IDLE, WAITING, LOADING, COMPLETE, FAILED, STOPPED, UNKNOWN }
    static final class Display {
        final Phase phase;
        final Integer percent; // only actual applicable onProgressChange; null means not confirmed
        private Display(Phase phase,Integer percent){this.phase=phase;this.percent=percent;}
        boolean busy(){return phase==Phase.WAITING || phase==Phase.LOADING;}
        String text(){
            switch(phase){
                case WAITING:return "等待引擎开始加载…";
                case LOADING:return percent==null?"引擎正在加载（进度未确认）…":"引擎报告加载 "+percent+"%";
                case COMPLETE:return "引擎报告加载完成";
                case FAILED:return "引擎报告加载失败";
                case STOPPED:return "已手动停止";
                case UNKNOWN:return "引擎加载结果未确认";
                default:return "等待手动输入或操作";
            }
        }
    }
    private Phase phase=Phase.IDLE;
    private String target;
    private Integer percent;
    private boolean ambiguous; // sticky for one live session after overlap, explicit stop or unmatched start
    void reset(){phase=Phase.IDLE;target=null;percent=null;ambiguous=false;}
    private boolean active(){return phase==Phase.WAITING || phase==Phase.LOADING;}
    void submitted(String url){
        if(active())ambiguous=true;
        target=url;percent=null;phase=Phase.WAITING;
    }
    void accepted(String url,boolean continuation){
        if(active() && (!continuation || phase==Phase.LOADING))ambiguous=true;
        target=url;percent=null;phase=Phase.WAITING;
    }
    void started(String url){
        if(phase==Phase.STOPPED)return; // old/unmediated start cannot undo an explicit stop
        if(phase!=Phase.WAITING || !Objects.equals(target,url))ambiguous=true;
        target=url;percent=null;phase=Phase.LOADING;
    }
    void progress(int value){
        if(phase==Phase.LOADING && !ambiguous && value>=0 && value<=100)percent=value;
    }
    void ended(boolean success,boolean hadStart){
        if(!active())return; // late stop after explicit stop/idle cannot overwrite it
        boolean known=phase==Phase.LOADING && hadStart && !ambiguous;
        if(!known)ambiguous=true;
        phase=known?(success?Phase.COMPLETE:Phase.FAILED):Phase.UNKNOWN;
        percent=null;target=null;
    }
    void stopped(){
        ambiguous=true; // no navigation ID to exclude delayed callbacks from the stopped load
        phase=Phase.STOPPED;percent=null;target=null;
    }
    void cancelled(){
        ambiguous=true;
        if(phase!=Phase.STOPPED){ phase=Phase.UNKNOWN;percent=null;target=null; }
    }
    void error(String reported){
        if(!active())return;
        boolean known=!ambiguous && target!=null && target.equals(reported);
        phase=known?Phase.FAILED:Phase.UNKNOWN;
        if(!known)ambiguous=true;
        percent=null;target=null;
    }
    void locationOnly(){
        if(phase==Phase.STOPPED)return;
        if(active())ambiguous=true;
        phase=Phase.UNKNOWN;percent=null;target=null;
    }
    Display display(){return new Display(phase,phase==Phase.LOADING?percent:null);}
}
