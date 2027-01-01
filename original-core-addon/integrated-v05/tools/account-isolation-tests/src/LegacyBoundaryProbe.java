package com.omnigate.integrated;
import android.content.*;
import java.util.*;
import java.util.concurrent.*;
import static com.omnigate.integrated.AccountMetadataStore.*;
import static com.omnigate.integrated.AccountBrowserStore.*;

/** Same in-memory editor semantics as SpaceTest. No websites or account data. */
public class LegacyBoundaryProbe {
 static int tests,errors;
 static void test(String label,boolean ok){
  tests++;if(!ok)errors++;
  System.out.println(label+" "+(ok?"OK":"FAIL"));
 }
 static boolean blocked(Context c){
  try { selectedForOpen(c,"claude");return false; }
  catch(IllegalStateException expected){return true;}
 }
 static String read(Context c,String owner){return AccountMetadataStore.emailNote(c,"glm",0,owner);}
 static void write(Context c,String owner,String value){AccountMetadataStore.setEmailNote(c,"glm",0,owner,value);}
 static void failSave(Context c,String owner,String value){
  try{write(c,owner,value);throw new AssertionError("unexpected success");}
  catch(IllegalStateException expected){if(!"email_note_save_failed".equals(expected.getMessage()))throw expected;}
 }
 static boolean stale(Runnable action,String message){
  try{action.run();return false;}
  catch(IllegalStateException refused){return message.equals(refused.getMessage());}
 }
 static void delayedAndConcurrent() throws Exception {
  Context c=new Context();
  String owner=contextId(c,"glm",0),neighbor=contextId(c,"glm",1);
  String first="initial@example.invalid";
  write(c,owner,first);
  setEmailNote(c,"glm",1,neighbor,first);
  CountDownLatch ready=new CountDownLatch(2),go=new CountDownLatch(1);
  ExecutorService workers=Executors.newFixedThreadPool(2);
  try{
   List<Future<String>> results=new ArrayList<>();
   for(String candidate:new String[]{"left@example.invalid","right@example.invalid"}){
    results.add(workers.submit(()->{
     String snapshot=read(c,owner);
     ready.countDown();
     if(!go.await(5,TimeUnit.SECONDS))throw new AssertionError("start timeout");
     try{
      replaceEmailNote(c,"glm",0,owner,snapshot,candidate);
      return candidate;
     }catch(IllegalStateException refused){
      if(!"email_note_changed".equals(refused.getMessage()))throw refused;
      return null;
     }
    }));
   }
   if(!ready.await(5,TimeUnit.SECONDS))throw new AssertionError("read timeout");
   go.countDown();
   String a=results.get(0).get(5,TimeUnit.SECONDS),b=results.get(1).get(5,TimeUnit.SECONDS);
   test("one_writer_from_same_snapshot",(a==null)!=(b==null));
   String saved=a==null?b:a;
   test("only_winner_visible",read(c,owner).equals(saved));
   test("stale_copy_rejected",stale(()->confirmedEmailNote(c,"glm",0,owner,first),"email_note_changed"));
   test("stale_clear_rejected",stale(()->replaceEmailNote(c,"glm",0,owner,first,""),"email_note_changed"));
   test("reopen_allows_copy",saved.equals(confirmedEmailNote(c,"glm",0,owner,saved)));
   rotateContext(c,"glm",0,owner);
   test("retired_copy_rejected",stale(()->confirmedEmailNote(c,"glm",0,owner,saved),"email_note_owner_changed"));
   test("retired_edit_rejected",stale(()->replaceEmailNote(c,"glm",0,owner,saved,first),"email_note_owner_changed"));
   String next=savedContextId(c,"glm",0);
   test("new_owner_no_old_note",read(c,next).isEmpty());
   test("sibling_unchanged",first.equals(emailNote(c,"glm",1,neighbor)));
   replaceEmailNote(c,"glm",0,next,"",first);
   replaceEmailNote(c,"glm",0,next,first,"");
   test("fresh_explicit_clear",read(c,next).isEmpty());
  }finally{go.countDown();workers.shutdownNow();}
 }
 static void selectionHistory(){
  Context legacy=new Context();
  String id=AccountBrowserSlots.newContextId();
  legacy.p.data.put("claude.1",id);
  legacy.p.data.put("claude.selected",1);
  Map<String,Object> old=new HashMap<>(legacy.p.data);
  test("pre_guard_registry_read_only",selectedForOpen(legacy,"claude")==1&&
       selectedForDisplay(legacy,"claude")==1&&old.equals(legacy.p.data));
  legacy.p.data.put("glm.0",id);
  test("duplicate_owner_has_no_tick",blocked(legacy)&&selectedForDisplay(legacy,"claude")==-1);
  legacy.p.data.remove("glm.0");
  legacy.p.data.put("claude.1",17);
  test("wrong_type_has_no_tick",blocked(legacy)&&selectedForDisplay(legacy,"claude")==-1);
  for(String suffix:new String[]{"manual_hour_events","user_budget_utc_day","user_budget_completed"}){
   Context c=new Context();
   c.p.data.put("claude.1."+suffix,0L);
   test("preserve_trace_"+suffix,blocked(c)&&c.p.data.size()==1);
  }
  Context c=new Context();
  select(c,"glm",1);
  test("other_provider_still_fresh",selectedForOpen(c,"claude")==0&&selectedForDisplay(c,"claude")==-1);
  contextId(c,"claude",0);
  for(Object value:new Object[]{null,"0",2L,1.5f,true,Collections.singleton("bad")}){
   if(value!=null)c.p.data.put("claude.selected",value);
   Map<String,Object> before=new HashMap<>(c.p.data);
   c.p.failCommit=true;
   test("selection_rollback_"+(value==null?"absent":value.getClass().getSimpleName()),
       stale(()->select(c,"claude",0),"selection_persistence_failed")&&before.equals(c.p.data));
  }
  c.p.failCommit=false;
  select(c,"claude",0);
  test("explicit_choice_recovers",selectedForDisplay(c,"claude")==0&&"claude".equals(lastSelectedProvider(c)));
 }
 public static void main(String[] args) throws Exception {
  Context c=new Context();
  SharedPreferences m=c.getSharedPreferences("omnigate_account_labels_v1",0);
  String id=contextId(c,"glm",0);
  String prior="first@example.invalid";
  m.failCommit=true;
  failSave(c,id,prior);
  test("failed_create_not_exposed_to_copy",read(c,id).isEmpty());
  m.failCommit=false;
  write(c,id,prior);
  m.failCommit=true;
  failSave(c,id,"failed@example.invalid");
  test("failed_replace_not_exposed_to_copy",prior.equals(read(c,id)));
  m.failCommit=false;
  write(c,id,prior);
  m.failCommit=true;
  failSave(c,id,"");
  test("failed_clear_preserves_saved_value",prior.equals(read(c,id)));
  m.failCommit=false;
  write(c,id,prior);
  boolean invalid=false;
  try{write(c,id,"\n");}catch(IllegalArgumentException rejected){invalid=true;}
  test("control_character_not_a_clear",invalid&&prior.equals(read(c,id)));
  Context x=new Context();
  x.p.data.put("claude.selected",1);
  test("lost_owner_not_shown",selectedForDisplay(x,"claude")==-1);
  test("lost_owner_denied_by_selector",blocked(x));
  Context other=new Context();select(other,"claude",1);
  other.p.data.put("owner.v2.claude.1",AccountBrowserSlots.newContextId());
  test("guard_mismatch_not_shown",selectedForDisplay(other,"claude")==-1);
  Context legacy=new Context();
  legacy.p.data.put("claude.1.tracking_protection",false);
  test("old_slot_trace_never_defaults_to_first",blocked(legacy));
  Context last=new Context();last.p.data.put("last_provider","claude");
  test("only_last_provider_never_defaults_to_first",blocked(last));
  last.p.data.put("last_provider",42);
  try{test("wrong_last_provider_type_no_crash",lastSelectedProvider(last).isEmpty());}
  catch(ClassCastException wrong){test("wrong_last_provider_type_no_crash",false);}
  Context y=new Context();contextId(y,"glm",0);contextId(y,"glm",1);select(y,"glm",0);
  y.p.failCommit=true;
  try{select(y,"glm",1);throw new AssertionError();}
  catch(IllegalStateException expected){}
  test("failed_selection_not_published",selectedForDisplay(y,"glm")!=1);
  test("fresh_convenience_default",selectedForOpen(new Context(),"glm")==0);
  test("no_selection_no_tick",selectedForDisplay(c,"glm")==-1);
  test("fresh_default_not_a_selection",selectedForDisplay(new Context(),"glm")==-1);
  test("previous_selection_restored",selectedForDisplay(y,"glm")==0);
  test("malformed_provider_no_guess",blocked(last));
  for(String dangerous:new String[]{"\t"+prior,prior+"\r","x\uD800@example.invalid","x\uDB40\uDC01@example.invalid"}){
   try{write(c,id,dangerous);throw new AssertionError("control accepted");}
   catch(IllegalArgumentException rejected){test("invalid_does_not_replace",prior.equals(read(c,id)));}
  }
  selectionHistory();
  delayedAndConcurrent();
  System.out.println("PROBE checks="+tests+" failures="+errors+" synthetic=true");
  if(errors>0)throw new AssertionError("unexpected boundary result");
 }
}
