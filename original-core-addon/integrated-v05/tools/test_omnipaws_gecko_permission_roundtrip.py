#!/usr/bin/env python3
"""Run the real permission delegate and dialog handlers against a fake Gecko API.
No Android/Gecko runtime, website, profile, credential or device is accessed.
"""
from pathlib import Path
import subprocess
import tempfile

SRC = Path(__file__).resolve().parents[1] / "library/src/main/java/com/omnigate/integrated"
FAKES = {
    'android.content.Context': 'public class Context {}',
    'android.app.Activity': '''
public class Activity extends android.content.Context {
    public boolean isFinishing(){return false;}
    public boolean isDestroyed(){return false;}
    public void runOnUiThread(Runnable r){r.run();}
}''',
    'android.os.Looper': '''
public class Looper {
    static final Looper ui = new Looper();
    public static Looper getMainLooper(){return ui;}
    public static Looper myLooper(){return ui;}
}''',
    'android.os.Handler': '''
public class Handler {
    public Handler(Looper l){}
    public void post(Runnable r){r.run();}
    public static Runnable delayed;
    public void postDelayed(Runnable r, long m){delayed=r;}
    public void removeCallbacks(Runnable r){if(delayed==r)delayed=null;}
}''',
    'android.widget.Toast': '''
public class Toast {
    public static String text;
    public static final int LENGTH_LONG=1;
    public static Toast makeText(android.app.Activity a,String t,int m){text=t;return new Toast();}
    public void show(){}
}''',
    'android.app.AlertDialog': '''
public class AlertDialog {
    public interface Click {void onClick(AlertDialog d,int which);}
    public interface Cancel {void onCancel(AlertDialog d);}
    public static AlertDialog latest;
    public static int count;
    public String title="",message="";
    public String[] labels;
    public Click positive,negative,neutral,items;
    public Cancel cancel;
    public boolean isShowing(){return this==latest;}
    public void dismiss(){if(isShowing()) latest=null;}
    public static class Builder {
        private final AlertDialog d=new AlertDialog();
        public Builder(Activity a){}
        public Builder setTitle(String s){d.title=s;return this;}
        public Builder setMessage(String s){d.message=s;return this;}
        public Builder setItems(String[] s,Click c){d.labels=s;d.items=c;return this;}
        public Builder setPositiveButton(String s,Click c){d.positive=c;return this;}
        public Builder setNegativeButton(String s,Click c){d.negative=c;return this;}
        public Builder setNeutralButton(String s,Click c){d.neutral=c;return this;}
        public Builder setOnCancelListener(Cancel c){d.cancel=c;return this;}
        public AlertDialog show(){count++; latest=d; return d;}
    }
}''',
    'android.util.Log': 'public class Log { public static int w(String tag,String msg,Throwable t){return 0;} }',
    'org.mozilla.geckoview.GeckoResult': '''
public class GeckoResult<T> {
    public interface Consumer<T> {void accept(T obj);}
    public T value;
    public boolean done,error,defer;
    public static Runnable release;
    public Runnable after;
    public void complete(T result){
        if(done) throw new AssertionError("completed twice");
        done=true; value=result;
        if(after!=null)after.run();
    }
    public GeckoResult<Void> accept(Consumer<T> ok,Consumer<Throwable> fail){
        if(defer) release=()->ok.accept(value);
        else if(error) fail.accept(new Exception("failed"));
        else ok.accept(value);
        return null;
    }
}''',
    'org.mozilla.geckoview.GeckoSession': '''
public class GeckoSession {
    private PermissionDelegate delegate;
    public void setPermissionDelegate(PermissionDelegate d){delegate=d;}
    public PermissionDelegate getPermissionDelegate(){return delegate;}
    public static class Callback {
        public boolean rejected;
        public void reject(){rejected=true;}
    }
    public interface PermissionDelegate {
        int PERMISSION_AUTOPLAY_AUDIBLE=4,PERMISSION_AUTOPLAY_INAUDIBLE=5;
        class ContentPermission {
            public static final int VALUE_ALLOW=1,VALUE_DENY=2,VALUE_PROMPT=3;
            public int permission,value;
            public String contextId,uri,thirdPartyOrigin;
            public boolean privateMode,shown;
            public void notifyShown(){shown=true;}
            public ContentPermission(String id,String url,int kind,int decision){
                contextId=id;uri=url;permission=kind;value=decision;
            }
        }
        GeckoResult<Integer> onContentPermissionRequest(GeckoSession s,ContentPermission p);
        void onAndroidPermissionsRequest(GeckoSession s,String[] requested, Callback callback);
        void onMediaPermissionRequest(GeckoSession s,String uri,Object[] video,Object[] audio,Callback callback);
    }
}''',
    'org.mozilla.geckoview.GeckoRuntime': '''
public class GeckoRuntime {
    private static final GeckoRuntime instance=new GeckoRuntime();
    static GeckoRuntime getInstance(){return instance;}
    public static final StorageController storage=new StorageController();
    public StorageController getStorageController(){return storage;}
}''',
    'org.mozilla.geckoview.StorageController': '''
import java.util.*;
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission;
public class StorageController {
    public final List<ContentPermission> records=new ArrayList<>();
    public String id,url;
    public int reads,writes;
    public boolean error,defer,ignoreClear;
    public GeckoResult<List<ContentPermission>> getPermissions(String uri,String profile,boolean privateMode){
        if(privateMode || profile==null)throw new AssertionError("unscoped query");
        reads++;id=profile;url=uri;
        return getAllPermissions(); // intentionally overbroad: production must still filter
    }
    public GeckoResult<List<ContentPermission>> getPermissions(String uri,boolean privateMode){
        throw new AssertionError("default context query");
    }
    public GeckoResult<List<ContentPermission>> getPermissions(String uri){
        throw new AssertionError("default context query");
    }
    public GeckoResult<List<ContentPermission>> getAllPermissions(){
        GeckoResult<List<ContentPermission>> r=new GeckoResult<>();
        r.error=error;r.defer=defer;r.complete(new ArrayList<>(records));return r;
    }
    public void setPermission(ContentPermission p,int v){
        if(v!=3||p.privateMode)throw new AssertionError("unexpected mutation");
        writes++;if(!ignoreClear)p.value=v;
    }
}''',
    'com.omnigate.integrated.AccountBrowserStore': '''
import android.app.Activity;
class AccountBrowserStore {
    static String owner;
    static boolean owns(Activity a,String p,int i,String id){
        return id!=null&&id.equals(owner)&&"chatgpt".equals(p)&&i==0;
    }
    static String savedContextId(Activity a,String p,int i){return owner;}
    static String contextId(Activity a,String p,int i){return owner;}
    static int count(Activity a,String p){return 2;}
}''',
    'com.omnigate.integrated.AccountStorageCleaner': '''
class AccountStorageCleaner {
    static boolean allowReset;
    static int closes;
    static boolean closeCurrentPage(String p,int i){
        if(!allowReset)throw new AssertionError("cannot close on site revoke");
        closes++;return true;
    }
}''',
    'com.omnigate.integrated.Test': '''
import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Toast;
import org.mozilla.geckoview.*;
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission;
import static android.app.AlertDialog.*;
import static org.mozilla.geckoview.GeckoRuntime.storage;
public final class Test {
    static final String A=AccountBrowserSlots.newContextId(),B=AccountBrowserSlots.newContextId();
    static final String u="https://example.test";
    static final Activity host=new Activity();
    static GeckoSession session;
    static boolean live=true;
    static int checks;
    static void verify(boolean v,String why){
        if(!v) throw new AssertionError(why);checks++;
    }
    static void open(String id,String url,boolean guest){
        if(session!=null)GeckoPlaybackPermissions.close(session);
        session=new GeckoSession();
        GeckoScopedPermissionGate.install(host,session,id,guest,()->live);
        GeckoPlaybackPermissions.pageChanged(session,url);
        GeckoPlaybackPermissions.pageCommitted(session,url);
    }
    static ContentPermission p(String id,String url,int kind){return new ContentPermission(id,url,kind,3);}
    static GeckoResult<Integer> request(ContentPermission p){
        return session.getPermissionDelegate().onContentPermissionRequest(session,p);
    }
    static void revoke(){
        GeckoPlaybackPermissions.showSitePermissions(host,"chatgpt",0);
        verify(latest.labels.length==2,"list excludes foreign profile and principal");
        int n=latest.labels[0].contains("有声")?0:1;
        latest.items.onClick(latest,n);
        latest.positive.onClick(latest,0);
        latest=null; // platform dismisses confirmation
    }
    public static void main(String[] args){
        AccountBrowserStore.owner=A;
        open(A,u+"/1",false);
        ContentPermission first=p(A,u+"/1",4);
        GeckoResult<Integer> initial=request(first),dup=request(p(A,u,4));
        verify(!initial.done && !dup.done && first.shown && count==1,"single dialog");
        latest.positive.onClick(latest,0);
        verify(initial.value==1 && dup.value==1,"explicit allow");
        // Gecko persists the decision in its own permission manager.
        ContentPermission saved=new ContentPermission(A,u+"/1",4,initial.value);
        storage.records.add(saved);
        GeckoPlaybackPermissions.pageChanged(session,u+"/refresh");
        GeckoResult<Integer> refreshed=request(p(A,u+":443/refresh",4));
        verify(refreshed.done && refreshed.value==1 && count==1,"allow reappeared on refresh");
        verify(storage.reads==2 && u.equals(storage.url) && A.equals(storage.id),"origin+profile+mode query");
        open(A,u,false);
        verify(request(p(A,u,4)).value==1 && count==1,"reopened same space");
        GeckoResult<Integer> otherKind=request(p(A,u,5));
        verify(!otherKind.done && latest.title.contains("静音"),"muted independent from audible");
        latest.neutral.onClick(latest,0);
        ContentPermission muted=new ContentPermission(A,u,5,otherKind.value);
        storage.records.add(muted);
        verify(request(p(A,u,5)).value==2 && count==2,"remember denial");
        open(B,u,false);
        GeckoResult<Integer> other=request(p(B,u,4));
        verify(!other.done,"other profile prompts");
        latest.negative.onClick(latest,0);
        verify(other.value==3,"no decision");
        open(A,u+":8443",false);
        GeckoResult<Integer> port=request(p(A,u+":8443",4));
        verify(!port.done,"different port prompts");
        GeckoPlaybackPermissions.pageChanged(session,u);
        verify(port.value==3,"navigating cancels pending permission");
        verify(request(p(B,u,4)).value==2,"wrong requester");
        verify(request(p(A,u,99)).value==2,"other content denied");
        ContentPermission frame=p(A,u,4);frame.thirdPartyOrigin="https://third.test";
        verify(request(frame).value==2,"third party denied");
        GeckoSession.Callback osCallback=new GeckoSession.Callback(),media=new GeckoSession.Callback();
        session.getPermissionDelegate().onAndroidPermissionsRequest(session,new String[]{"camera"},osCallback);
        session.getPermissionDelegate().onMediaPermissionRequest(session,u,null,null,media);
        verify(osCallback.rejected && media.rejected,"no system or hardware grant");
        ContentPermission foreign=new ContentPermission(B,u,4,1);
        ContentPermission cross=new ContentPermission(A,u,4,2);cross.thirdPartyOrigin="https://third.test";
        ContentPermission privateGrant=new ContentPermission(A,u,4,2);privateGrant.privateMode=true;
        storage.records.add(foreign);storage.records.add(cross);storage.records.add(privateGrant);
        verify(request(p(A,u,4)).value==1,"cross-principal and private records ignored");
        storage.ignoreClear=true;revoke();
        verify(Toast.text.contains("暂未确认") && saved.value==1,"silent failed revoke does not claim success");
        // Suspend the read of an existing grant and revoke before it returns.
        storage.defer=true;
        GeckoResult<Integer> stale=request(p(A,u,4));
        Runnable late=GeckoResult.release;
        storage.defer=false;
        GeckoPlaybackPermissions.showSitePermissions(host,"chatgpt",0);
        int selected=latest.labels[0].contains("有声")?0:1;
        latest.items.onClick(latest,selected);
        storage.defer=true;
        latest.positive.onClick(latest,0);
        Runnable clear=GeckoResult.release;
        verify(stale.done&&stale.value==3,"revoke cancels in-flight permission immediately");
        late.run();
        verify(stale.value==3&&request(p(A,u,4)).value==3,"late allow cannot cross revocation");
        storage.defer=false;
        verify(request(p(A,u,5)).value==2,"sibling permission unaffected during revoke");
        storage.ignoreClear=false;
        clear.run();
        latest=null;
        verify(Toast.text.contains("已撤销") && storage.writes==2 && saved.value==3 &&
                muted.value==2 && foreign.value==1 && cross.value==2 && privateGrant.value==2,"exact targeted reset");
        verify(!request(p(A,u,4)).done,"prompt after revoke");
        latest.negative.onClick(latest,0);
        String guestId=AccountBrowserSlots.newGuestId();open(guestId,u,true);
        int priorReads=storage.reads;
        ContentPermission g=p(guestId,u,5);g.privateMode=true;
        verify(!request(g).done && storage.reads==priorReads,"guest does not read normal records");
        open(A,u,false);
        storage.error=true;
        verify(!request(p(A,u,5)).done && latest.message.contains("无法核对"),"no auto-allow on read error");
        latest.negative.onClick(latest,0);storage.error=false;
        storage.defer=true;saved.value=1;
        GeckoResult<Integer> waiting=request(p(A,u,4));
        live=false;GeckoResult.release.run();
        verify(waiting.value==3,"owner lost during in-flight lookup");
        live=true;
        waiting=request(p(A,u,4));
        var previous=session.getPermissionDelegate();
        session.setPermissionDelegate(null);
        GeckoResult.release.run();
        verify(waiting.value==3,"cached allow cannot cross delegate change");
        verify(previous.onContentPermissionRequest(session,p(A,u,4)).value==2,"obsolete delegate rejected");
        session.setPermissionDelegate(previous);
        waiting=request(p(A,u,4));
        GeckoScopedPermissionGate.install(host,session,A,false,()->live);
        verify(waiting.done&&waiting.value==3,"replacement cancels pending request");
        GeckoResult.release.run();
        GeckoPlaybackPermissions.pageChanged(session,u);
        waiting=request(p(A,u,4));
        GeckoPlaybackPermissions.pageChanged(session,"https://other.test");
        GeckoResult.release.run();
        verify(waiting.value==3 && latest==null,"late callback cannot grant after navigation");
        GeckoPlaybackPermissions.pageChanged(session,u);
        waiting=request(p(A,u,4));
        android.os.Handler.delayed.run();GeckoResult.release.run();
        verify(!waiting.done && latest.message.contains("无法核对"),"slow reply cannot grant behind dialog");
        GeckoPlaybackPermissions.close(session);
        verify(waiting.value==3,"close cancels request");
        latest=null;
        AccountBrowserStore.owner=null;
        GeckoScopedPermissionGate.offerReset(host,"chatgpt",0);
        verify(latest==null,"no permission dialog on unopened slot");
        AccountStorageCleaner.allowReset=true;
        AccountBrowserStore.owner=A;
        int prior=storage.writes;
        GeckoScopedPermissionGate.offerReset(host,"chatgpt",0);
        AccountBrowserStore.owner=B;
        latest.positive.onClick(latest,0);
        verify(AccountStorageCleaner.closes==0&&storage.writes==prior,"stale consent did not close replacement");
        AccountBrowserStore.owner=A;
        storage.defer=true;
        GeckoScopedPermissionGate.offerReset(host,"chatgpt",0);
        latest.positive.onClick(latest,0);
        AccountBrowserStore.owner=B;
        GeckoResult.release.run();
        verify(AccountStorageCleaner.closes==1&&storage.writes==prior,"stale async permission list discarded");
        AccountBrowserStore.owner=A;
        storage.defer=false;
        GeckoScopedPermissionGate.offerReset(host,"chatgpt",0);
        latest.positive.onClick(latest,0);
        verify(saved.value==3&&muted.value==3&&cross.value==3,"reset current regular records");
        verify(foreign.value==1&&privateGrant.value==2,"foreign and private grants unchanged");
        verify(storage.writes==prior+3,"only matching grants mutated");
        open(A,u,false);
        GeckoResult<Integer> one=request(p(A,u,4)),two=request(p(A,u,4));
        one.after=()->GeckoPlaybackPermissions.pageChanged(session,u+"/next");
        latest.positive.onClick(latest,0);
        verify(one.value==1&&two.value==3,"same-origin navigation during duplicate completion");
        one=request(p(A,u,4));two=request(p(A,u,4));
        one.after=()->session.setPermissionDelegate(null);
        latest.positive.onClick(latest,0);
        verify(one.value==1&&two.value==3,"delegate replaced during duplicate completion");
        open(A,u,false);
        one=request(p(A,u,4));two=request(p(A,u,4));
        one.after=()->{
            saved.value=1;
            muted.value=2;
            revoke();
        };
        latest.positive.onClick(latest,0);
        verify(one.value==1&&two.value==3&&saved.value==3&&muted.value==2,
            "completed revocation prevents the rest of a duplicate batch from granting");
        verify(foreign.value==1&&privateGrant.value==2,"reentrant revoke leaves neighboring grants intact");
        System.out.println("GECKO_PERMISSION_ROUNDTRIP_FAKE_API_PASS="+checks);
    }
}'''
}
with tempfile.TemporaryDirectory() as out:
    files = [str(SRC / (name + '.java')) for name in (
        'AccountBrowserSlots', 'SitePlaybackPolicy', 'GeckoPlaybackPermissions', 'GeckoScopedPermissionGate')]
    for name, body in FAKES.items():
        path=Path(out) / (name.replace('.', '/')+'.java')
        path.parent.mkdir(parents=True,exist_ok=True)
        path.write_text('package '+name.rpartition('.')[0]+';\n'+body+'\n',encoding='utf-8')
        files.append(str(path))
    subprocess.run(['javac','-encoding','UTF-8','-d',out,*files], check=True)
    subprocess.run(['java','-cp',out,'com.omnigate.integrated.Test'],check=True)
