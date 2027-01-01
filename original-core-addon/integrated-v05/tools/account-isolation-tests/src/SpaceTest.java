package com.omnigate.integrated;
import java.nio.file.*;
import android.content.Context;
import java.util.*;
import static com.omnigate.integrated.AccountBrowserStore.*;
public class SpaceTest {
 static int checks;
 static void ok(boolean b){if(!b)throw new AssertionError("check "+(checks+1));checks++;}
 static void refuse(Runnable r,String m){try{r.run();throw new AssertionError(m);}catch(IllegalStateException e){ok(m.equals(e.getMessage()));}}
 static void registry()throws Exception{
 GeckoDownloadManagerActivity view=new GeckoDownloadManagerActivity();
 String bound=contextId(view,"glm",0);
 GeckoDownloadManagerActivity.bind(view.intent,"glm",0,bound);
 view.onCreate(null);view.onResume();ok(!view.isFinishing());
 rotateContext(view,"glm",0,bound);
 view.onResume();ok(view.isFinishing());
 GeckoDownloadManagerActivity mismatch=new GeckoDownloadManagerActivity();
 GeckoDownloadManagerActivity.bind(mismatch.intent,"glm",1,contextId(mismatch,"glm",0));
 mismatch.onCreate(null);ok(mismatch.isFinishing());
 GeckoDownloadManagerActivity oldIntent=new GeckoDownloadManagerActivity();
 oldIntent.intent.putExtra(GeckoDownloadManagerActivity.EXTRA_CONTEXT,contextId(oldIntent,"glm",0));
 oldIntent.onCreate(null);ok(oldIntent.isFinishing());
 GeckoDownloadManagerActivity guestUI=new GeckoDownloadManagerActivity();
 IsolatedGeckoBrowser.guest=AccountBrowserSlots.newGuestId();
 guestUI.intent.putExtra(GeckoDownloadManagerActivity.EXTRA_CONTEXT,IsolatedGeckoBrowser.guest);
 guestUI.intent.putExtra(GeckoDownloadManagerActivity.EXTRA_GUEST,true);
 guestUI.onCreate(null);ok(!guestUI.isFinishing());
 IsolatedGeckoBrowser.guest=null;
 guestUI.onResume();ok(guestUI.isFinishing());
 Context lost=new Context();
 String preserved=contextId(lost,"glm",0);
 ok(owns(lost,"glm",0,preserved));
 ok(!owns(lost,"glm",1,preserved)&&!owns(lost,"claude",0,preserved));
 ok(!owns(lost,null,0,preserved)&&!owns(lost,"glm",0,AccountBrowserSlots.newGuestId()));
 lost.p.data.clear();
 refuse(()->contextId(lost,"glm",0),"login_context_missing_preserve_data");
 ok(lost.p.data.isEmpty()&&recoverable(lost,"glm",0)==null);
 ok(!owns(lost,"glm",0,preserved));
 Context history=new Context();
 String oldSlot=AccountBrowserSlots.newContextId();
 history.p.data.put("chatgpt.1",oldSlot);
 protectExisting(history);
 history.p.data.clear();
 refuse(()->contextId(history,"chatgpt",1),"login_context_missing_preserve_data");
 ok(history.p.data.isEmpty());
 Context extra=new Context(); create(extra,"glm");extra.p.data.clear();
 refuse(()->create(extra,"glm"),"orphaned_slot_missing_preserve_data");
 ok(extra.p.data.isEmpty());
 Context selectedGuard=new Context();
 ok(selectedForOpen(selectedGuard,"claude")==0&&selectedGuard.p.data.isEmpty());
 String left=contextId(selectedGuard,"claude",0),right=contextId(selectedGuard,"claude",1);
 select(selectedGuard,"claude",1);
 ok(selectedForOpen(selectedGuard,"claude")==1);
 ok(selectedForDisplay(selectedGuard,"claude")==1);
 for(Object invalid:new Object[]{-1,2,Integer.MAX_VALUE,"1",1L}){
  selectedGuard.p.data.put("claude.selected",invalid);
  Map<String,Object> prior=new HashMap<>(selectedGuard.p.data);
  refuse(()->selectedForOpen(selectedGuard,"claude"),"saved_selection_invalid");
  ok(selectedForDisplay(selectedGuard,"claude")==-1);
  ok(prior.equals(selectedGuard.p.data));
  ok(left.equals(savedContextId(selectedGuard,"claude",0))&&right.equals(savedContextId(selectedGuard,"claude",1)));
 }
 selectedGuard.p.data.remove("claude.selected");
 Map<String,Object> selectionMissing=new HashMap<>(selectedGuard.p.data);
 refuse(()->selectedForOpen(selectedGuard,"claude"),"saved_selection_missing");
 ok(selectedForDisplay(selectedGuard,"claude")==-1);
 ok(selectionMissing.equals(selectedGuard.p.data)&&selectedForOpen(selectedGuard,"glm")==0);
 for(Object invalid:new Object[]{-1,0,13,Integer.MAX_VALUE,"2",2L}){
  selectedGuard.p.data.put("claude.count",invalid);
  Map<String,Object> prior=new HashMap<>(selectedGuard.p.data);
  refuse(()->selectedForOpen(selectedGuard,"claude"),"invalid_slot_count");
  ok(prior.equals(selectedGuard.p.data));
 }
 Context historyOnly=new Context();
 contextId(historyOnly,"claude",0);historyOnly.p.data.clear();
 refuse(()->selectedForOpen(historyOnly,"claude"),"saved_selection_missing");
 ok(historyOnly.p.data.isEmpty());
 Context guardOnly=new Context();
 guardOnly.p.data.put("owner.v2.claude.0",AccountBrowserSlots.newContextId());
 Map<String,Object> guardBefore=new HashMap<>(guardOnly.p.data);
 refuse(()->selectedForOpen(guardOnly,"claude"),"saved_selection_missing");
 ok(guardBefore.equals(guardOnly.p.data));
 Context countOnly=new Context();
 countOnly.p.data.put("claude.count",3);
 refuse(()->selectedForOpen(countOnly,"claude"),"saved_selection_missing");
 ok(countOnly.p.data.size()==1);
 Context a=new Context();
 ok(allUsesToday(a,"glm",42).length==2&&allUsesLastHour(a,"glm",42).length==2&&a.p.data.isEmpty());
 refuse(()->recordUserFinishedTurn(a,"glm",0,42),"unopened_slot");
 Set<String> ids=new HashSet<>();
 for(String p:AccountBrowserSlots.PROVIDERS){
 ok(savedContextId(a,p,0)==null);
 for(int i=0;i<12;i++){if(i>=2)ok(create(a,p)==i);String v=contextId(a,p,i);ok(ids.add(v));select(a,p,i);ok(selected(a,p)==i&&contextId(a,p,i).equals(v));}
 refuse(()->create(a,p),"slot_capacity_reached");}
 ok(ids.size()==60);
 String x=contextId(a,"claude",0),y=contextId(a,"chatgpt",1);
 a.p.data.put("chatgpt.1",x);
 refuse(()->contextId(a,"claude",0),"duplicate_gecko_context_owner");
 refuse(()->contextId(a,"chatgpt",1),"duplicate_gecko_context_owner");
 a.p.data.put("chatgpt.1",y);
 select(a,"claude",0);a.p.data.remove("claude.0");
 refuse(()->contextId(a,"claude",0),"selected_login_context_missing_preserve_data");
 a.p.data.put("claude.0",x);
 refuse(()->rotateContext(a,"claude",0,y),"concurrent_context_change");
 setStrictNavigation(a,"claude",0,true);setTrackingProtection(a,"claude",0,false);
 rotateContext(a,"claude",0,x);
 ok(!ids.contains(contextId(a,"claude",0))&&y.equals(contextId(a,"chatgpt",1)));
 ok(!a.p.contains("strict_nav."+x)&&trackingProtection(a,"claude",0));
 String before=contextId(a,"claude",1);a.p.data.remove("claude.1");
 refuse(()->contextId(a,"claude",1),"login_context_missing_preserve_data");
 ok(!a.p.contains("claude.1"));
 ok(before.equals(recoverable(a,"claude",1)));
 Map<String,Object> snap=new HashMap<>(a.p.data);
 ok(GeckoAccountIsolationAudit.report(a,"claude",1).contains("发现存储登记异常"));
 ok(snap.equals(a.p.data));
 refuse(()->restoreRegistration(a,"claude",1,y),"account_recovery_changed");
 a.p.data.put("glm.1",before);
 refuse(()->restoreRegistration(a,"claude",1,before),"duplicate_gecko_context_owner");
 a.p.data.put("glm.1",snap.get("glm.1"));
 restoreRegistration(a,"claude",1,before);
 ok(before.equals(savedContextId(a,"claude",1)));
 refuse(()->restoreRegistration(a,"claude",1,before),"account_recovery_changed");
 a.p.data.put("claude.1",AccountBrowserSlots.newContextId());
 refuse(()->contextId(a,"claude",1),"account_owner_mismatch");
 Context c=new Context();
 c.p.data.put("glm.0",x);c.p.data.put("glm.1",y);
 c.p.data.put("glm.selected",0);c.p.data.put("glm.1.tracking_protection",false);
 Map<String,Object> prev=new HashMap<>(c.p.data);
 protectExisting(c);protectExisting(c);
 ok(c.p.data.entrySet().containsAll(prev.entrySet()) && c.p.data.size()==prev.size()+2);
 ok(!trackingProtection(c,"glm",1)&&y.equals(contextId(c,"glm",1)));
 c.p.data.remove("glm.1");
 refuse(()->contextId(c,"glm",1),"login_context_missing_preserve_data");
 restoreRegistration(c,"glm",1,y);
 ok(!trackingProtection(c,"glm",1));
 c.p.data.put("glm.11",x);
 refuse(()->contextId(c,"glm",0),"duplicate_gecko_context_owner");
 c.p.data.remove("glm.11");
 c.p.data.put("grok.count",3);
 refuse(()->contextId(c,"grok",2),"login_context_missing_preserve_data");
 c.p.data.put("grok.0",AccountBrowserSlots.newGuestId());
 refuse(()->contextId(c,"grok",0),"invalid_stored_context");
 c.p.data.put("chatgpt.0.user_budget_completed",1);
 refuse(()->contextId(c,"chatgpt",0),"login_context_missing_preserve_data");
 c.p.data.put("owner.v2.glm.2",AccountBrowserSlots.newContextId());
 refuse(()->create(c,"glm"),"account_owner_mismatch");
 ok(count(c,"glm")==2);
 Context d=new Context();
 String old=contextId(d,"glm",0),neighbor=contextId(d,"glm",1);
 for(int i=0;i<2;i++){
  setStrictNavigation(d,"glm",i,true);
  setLowMemoryOnFold(d,"glm",i,true);
  setTrackingProtection(d,"glm",i,false);
  recordUserFinishedTurn(d,"glm",i,12345);
  AccountMetadataStore.setAccountInfo(d,"glm",i,"demo","memo","tag");
  AccountMetadataStore.setQuotaMark(d,"glm",i,"mark",0,12345);
 }
 AccountMetadataStore.setEmailNote(d,"glm",0,old,"a@example.invalid");
 AccountMetadataStore.setEmailNote(d,"glm",1,neighbor,"b+tag@example.invalid");
 ok(AccountMetadataStore.emailNote(d,"glm",0,old).equals("a@example.invalid"));
 ok(AccountMetadataStore.emailNote(d,"glm",1,neighbor).equals("b+tag@example.invalid"));
 refuse(()->AccountMetadataStore.setEmailNote(d,"glm",0,neighbor,"wrong@example.invalid"),"email_note_owner_changed");
 refuse(()->AccountMetadataStore.emailNote(d,"glm",0,neighbor),"email_note_owner_changed");
 try{AccountMetadataStore.setEmailNote(d,"glm",0,old,"invalid");throw new AssertionError();}
 catch(IllegalArgumentException rejected){ok("invalid_email_note".equals(rejected.getMessage()));}
 ok(AccountMetadataStore.emailNote(d,"glm",0,old).equals("a@example.invalid"));
 seed(old);seed(neighbor);
 ok(GeckoBrowserDownloads.finishedFile(d,old,"sample")!=null);
 ok(GeckoBrowserDownloads.finishedFile(d,old,"../sample")==null);
 Files.writeString(down(old).resolve("file.partial"),"partial");
 ok(GeckoBrowserDownloads.finishedFile(d,old,"file.partial")==null);
 Path symlink=Files.createSymbolicLink(down(old).resolve("link"),down(neighbor).resolve("sample"));
 ok(GeckoBrowserDownloads.finishedFile(d,old,"link")==null);
 ok(!GeckoBrowserDownloads.delete(d,old,"link")&&present(neighbor));
 Files.delete(symlink);
 AccountStorageCleaner.closeCurrentPage("glm",0);
 ok(present(old)&&old.equals(savedContextId(d,"glm",0)));
 try{AccountStorageCleaner.clearWholeContext(d,"glm",0,neighbor,true);throw new AssertionError();}
 catch(IllegalStateException fail){ok(org.mozilla.geckoview.GeckoRuntime.erased==null&&LocalPasswordCenter.erased==null&&present(old));}
 IsolatedGeckoBrowser.healthy=false;
 try{AccountStorageCleaner.clearWholeContext(d,"glm",0,old,true);throw new AssertionError();}
 catch(IllegalStateException fail){ok(present(old)&&org.mozilla.geckoview.GeckoRuntime.erased==null&&LocalPasswordCenter.erased==null);}
 IsolatedGeckoBrowser.healthy=true;
 org.mozilla.geckoview.GeckoRuntime.available=false;
 try{AccountStorageCleaner.clearWholeContext(d,"glm",0,old,true);throw new AssertionError();}
 catch(IllegalStateException fail){ok(present(old)&&old.equals(savedContextId(d,"glm",0)));}
 org.mozilla.geckoview.GeckoRuntime.available=true;
 AccountStorageCleaner.clearWholeContext(d,"glm",0,old,false);
 ok(old.equals(org.mozilla.geckoview.GeckoRuntime.erased)&&old.equals(LocalPasswordCenter.erased));
 ok(gone(old)&&present(neighbor));
 ok(!d.p.contains("strict_nav."+old)&&!d.p.contains("low_memory_on_fold."+old));
 ok(!strictNavigation(d,"glm",0)&&!lowMemoryOnFold(d,"glm",0)&&trackingProtection(d,"glm",0));
 ok(usesToday(d,"glm",0,12345)==0&&usesToday(d,"glm",1,12345)==1);
 ok(metadata(d,0)&&metadata(d,1));
 String next=savedContextId(d,"glm",0);
 ok(!next.equals(old));
 ok(!owns(d,"glm",0,old)&&owns(d,"glm",0,next)&&owns(d,"glm",1,neighbor));
 refuse(()->AccountMetadataStore.emailNote(d,"glm",0,old),"email_note_owner_changed");
 refuse(()->AccountMetadataStore.setEmailNote(d,"glm",0,old,"stale@example.invalid"),"email_note_owner_changed");
 ok(AccountMetadataStore.emailNote(d,"glm",0,next).isEmpty());
 ok(AccountMetadataStore.emailNote(d,"glm",1,neighbor).equals("b+tag@example.invalid"));
 AccountMetadataStore.setEmailNote(d,"glm",0,next,"new@example.invalid");
 ok(AccountMetadataStore.emailNote(d,"glm",0,next).equals("new@example.invalid"));
 AccountMetadataStore.setEmailNote(d,"glm",0,next,"");
 ok(AccountMetadataStore.emailNote(d,"glm",0,next).isEmpty());
 AccountMetadataStore.setEmailNote(d,"glm",0,next,"new@example.invalid");
 try{AccountStorageCleaner.clearWholeContext(d,"glm",0,old,true);throw new AssertionError();}
 catch(IllegalStateException fail){ok(metadata(d,0)&&next.equals(savedContextId(d,"glm",0)));}
 AccountStorageCleaner.clearWholeContext(d,"glm",0,next,true);
 ok(AccountMetadataStore.note(d,"glm",0).isEmpty()&&AccountMetadataStore.name(d,"glm",0).equals("账号 1"));
 ok(AccountMetadataStore.accountTags(d,"glm",0).isEmpty()&&AccountMetadataStore.quotaLabel(d,"glm",0,12345).isEmpty());
 ok(metadata(d,1)&&!trackingProtection(d,"glm",1)&&strictNavigation(d,"glm",1)&&lowMemoryOnFold(d,"glm",1));
 ok(neighbor.equals(savedContextId(d,"glm",1))&&present(neighbor));
 ok(!next.equals(savedContextId(d,"glm",0))&&recoverable(d,"glm",0)==null);
 ok(AccountMetadataStore.emailNote(d,"glm",0,savedContextId(d,"glm",0)).isEmpty());
 ok(AccountMetadataStore.emailNote(d,"glm",1,neighbor).equals("b+tag@example.invalid"));
 }
 static boolean metadata(Context c,int i){
  return AccountMetadataStore.name(c,"glm",i).equals("demo")&&AccountMetadataStore.note(c,"glm",i).equals("memo")&&
   AccountMetadataStore.accountTags(c,"glm",i).equals("tag")&&AccountMetadataStore.quotaLabel(c,"glm",i,12345).equals("mark");
 }
 static Path root=Path.of(System.getProperty("test.root"));
 static Path mark(String id){return root.resolve("app/guest-leases-v1/"+id);}
 static Path down(String id){return root.resolve("app/gecko_downloads/"+id);}
 static Path up(String id){return root.resolve("cache/gecko_upload_stage/"+id);}
 static void seed(String id)throws Exception{
  Files.writeString(Files.createDirectories(down(id)).resolve("sample"),"download");
  Files.writeString(Files.createDirectories(up(id).resolve("batch")).resolve("sample"),"upload");
 }
 static boolean present(String id)throws Exception{
  return Files.readString(down(id).resolve("sample")).equals("download")&&Files.readString(up(id).resolve("batch/sample")).equals("upload");
 }
 static boolean gone(String id){return !Files.exists(up(id))&&!Files.exists(down(id));}
 static void live()throws Exception{
  Context c=new Context();
  String guest=GuestFileLease.begin(c),saved=AccountBrowserSlots.newContextId(),unknown=AccountBrowserSlots.newGuestId();
  ok(AccountBrowserSlots.isGuestId(guest)&&!AccountBrowserSlots.validContextId(guest));
  ok(!AccountBrowserSlots.isGuestId(saved)&&!AccountBrowserSlots.isGuestId(guest.toUpperCase(Locale.ROOT)));
  ok(GuestFileLease.active(guest)&&!GuestFileLease.active(saved)&&!GuestFileLease.active(unknown));
  seed(guest);seed(saved);seed(unknown);Files.createFile(mark(saved));
  GuestFileLease.recover(c);
  ok(present(guest)&&Files.exists(mark(guest))&&present(saved)&&present(unknown));
  GuestFileLease.finish(c,saved);ok(present(saved));
  String retired=GuestFileLease.begin(c);seed(retired);
  GeckoUploadStaging.retireGuest(c,retired);
  ok(!GuestFileLease.active(retired));
  for(int i=0;i<200&&Files.exists(mark(retired));i++)Thread.sleep(10);
  ok(gone(retired)&&!Files.exists(mark(retired)));
  Files.write(root.resolve("state"),List.of(guest,saved,unknown));
  Process proc=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
    "-Dtest.root="+root,"-cp",System.getProperty("java.class.path"),SpaceTest.class.getName(),"parallel").inheritIO().start();
  ok(proc.waitFor()==0&&present(guest)&&Files.exists(mark(guest)));
  // Exit without the usual close, leaving a marked visitor on disk.
 }
 static void restart()throws Exception{
  Context c=new Context();
  List<String> ids=Files.readAllLines(root.resolve("state"));String g=ids.get(0),s=ids.get(1),u=ids.get(2);
  ok(present(g)&&Files.exists(mark(g)));
  GuestFileLease.recover(c);GuestFileLease.recover(c);
  ok(gone(g)&&!Files.exists(mark(g)));
  ok(present(s)&&present(u)&&Files.exists(mark(s)));
  String link=AccountBrowserSlots.newGuestId();Files.createFile(mark(link));Files.createSymbolicLink(down(link),down(s));
  GuestFileLease.recover(c);ok(Files.exists(mark(link))&&Files.isSymbolicLink(down(link))&&present(s));
  Files.delete(down(link));GuestFileLease.recover(c);ok(!Files.exists(mark(link))&&present(s));
  // Simulate a crash after the upload stage was removed, with a partial download left behind.
  String partial=AccountBrowserSlots.newGuestId();Files.createFile(mark(partial));
  Files.writeString(Files.createDirectories(down(partial)).resolve("transfer.partial"),"partial");
  Path savedPartial=Files.writeString(down(s).resolve("transfer.partial"),"saved");
  GuestFileLease.recover(c);
  ok(gone(partial)&&!Files.exists(mark(partial))&&Files.readString(savedPartial).equals("saved"));
  // Recovery must never follow an unexpected child into another account.
  String unsafe=AccountBrowserSlots.newGuestId();Files.createFile(mark(unsafe));
  Path foreign=Files.createSymbolicLink(Files.createDirectories(up(unsafe)).resolve("batch"),up(s).resolve("batch"));
  GuestFileLease.recover(c);ok(present(s)&&Files.exists(mark(unsafe))&&Files.isSymbolicLink(foreign));
  Files.delete(foreign);GuestFileLease.recover(c);ok(!Files.exists(mark(unsafe))&&gone(unsafe)&&present(s));
  String bad=AccountBrowserSlots.newGuestId();seed(bad);Files.writeString(mark(bad),"invalid");
  GuestFileLease.recover(c);ok(present(bad)&&present(u)&&present(s));
 }
 public static void main(String[] args)throws Exception{
  switch(args[0]){
   case "registry":registry();break;
   case "live":live();break;
   case "parallel":GuestFileLease.recover(new Context());return;
   case "restart":restart();break;
   default:throw new AssertionError();
  }
  System.out.println("R2 "+args[0]+" PASS checks="+checks);
 }
}
