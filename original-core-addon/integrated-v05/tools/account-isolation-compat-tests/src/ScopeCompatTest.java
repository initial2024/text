package com.omnigate.integrated;
import org.mozilla.geckoview.GeckoSession;
public final class ScopeCompatTest {
 public static final class Provider { public String getModel(){return "glm-web";} }
 public static final class Bridge { final Provider provider; final GeckoSession session=new GeckoSession(); Bridge(Provider p){provider=p;session.getSettings().mode=false;} }
 public static final class Driver { final Provider provider=new Provider();final Bridge bridge=new Bridge(provider); }
 static int pass,fail;
 static void check(boolean ok,String what){if(ok){pass++;System.out.println("PASS "+what);}else{fail++;System.out.println("FAIL "+what);}}
 static MainAccountRequestGuard.Binding binding(){var b=MainAccountRequestGuard.bind("glm");if(b==null)throw new AssertionError("synthetic host not bound");return b;}
 static void switchDriver(){OriginalCoreBridge.driver=new Driver();OriginalCoreBridge.socket=new Object();}
 static void waitDone()throws Exception{
  long end=System.nanoTime()+5_000_000_000L;
  while(OverlayTextClient.isSending()&&System.nanoTime()<end)Thread.sleep(5);
  if(OverlayTextClient.isSending())throw new AssertionError("synthetic send did not complete");
 }
 public static void main(String[] args)throws Exception{
  var stale=new MainAccountRequestGuard.Ticket(binding());
  switchDriver();
  String rejected=OverlayTextClient.send("synthetic-stale-editor",stale);
  check(rejected.contains("未提交")&&LocalProxyRuntime.opens==0,"stale_editor_never_opens_connection");
  check(LocalProxyRuntime.starts==0,"stale_editor_never_starts_listener");
  LocalProxyRuntime.listening=false;
  var current=new MainAccountRequestGuard.Ticket(binding());
  LocalProxyRuntime.onStart=ScopeCompatTest::switchDriver;
  int opens=LocalProxyRuntime.opens;
  OverlayTextClient.send("synthetic-handoff-during-start",current);
  waitDone();
  check(LocalProxyRuntime.opens==opens,"handoff_during_start_never_opens_connection");
  LocalProxyRuntime.onStart=null;LocalProxyRuntime.listening=true;
  current=new MainAccountRequestGuard.Ticket(binding());
  OverlayTextClient.send("synthetic-current-editor",current);
  waitDone();
  check(OverlayTextClient.lastSuccess()&&OverlayTextClient.lastHttp()==200,"current_text_success");
  check(OverlayTextClient.lastModel().equals("glm-web"),"current_model_visible");
  check(OverlayTextClient.status().contains("HTTP 200"),"current_status_visible");
  check(OverlayTextClient.response().equals("synthetic-response"),"current_response_visible");
  LocalProxyRuntime.listening=false;LocalProxyRuntime.startAllowed=false;
  OverlayTextClient.send("synthetic-failure",current);
  check(!OverlayTextClient.lastSuccess()&&OverlayTextClient.lastHttp()==0,"current_start_failure_invalidates_text_success");
  LocalProxyRuntime.startAllowed=true;LocalProxyRuntime.listening=true;
  OverlayTextClient.send("synthetic-current-editor",current);waitDone();
  check(OverlayTextClient.lastSuccess(),"current_owner_can_recover_after_failure");
  var picked=binding();
  String token=OverlayAttachmentDraft.beginPick(picked);
  check(OverlayAttachmentDraft.select(token,new byte[]{1},"synthetic.txt","text/plain"),"owned_attachment_selected");
  var sub=OverlayAttachmentDraft.snapshot(picked);
  check(sub!=null&&sub.publish("synthetic-attachment","synthetic-evidence"),"owned_attachment_published");
  check(OverlayAttachmentDraft.replyStoredChars()==20&&OverlayAttachmentDraft.replySourceChars()==20,"owned_attachment_sizes");
  check(OverlayTextClient.response().equals("synthetic-attachment"),"owned_attachment_text_visible");
  check(OverlayTextClient.status().contains("20 / 20"),"owned_attachment_status_visible");
  String next=OverlayAttachmentDraft.beginPick(picked);
  check(OverlayAttachmentDraft.select(next,new byte[]{2},"new.txt","text/plain"),"same_owner_new_selection");
  check(OverlayTextClient.response().isEmpty(),"old_text_attachment_pointer_does_not_read_new_selection");
  sub=OverlayAttachmentDraft.snapshot(picked);
  check(sub.publish("synthetic-attachment","synthetic-evidence"),"new_selection_publish");
  switchDriver();
  check(OverlayTextClient.response().isEmpty()&&!OverlayTextClient.lastSuccess(),"new_owner_cannot_read_old_text");
  check(!OverlayTextClient.status().contains("synthetic-evidence")&&!OverlayTextClient.status().contains("20 / 20"),"new_owner_cannot_read_old_status_metadata");
  check(OverlayTextClient.lastModel().isEmpty()&&OverlayTextClient.lastHttp()==0,"new_owner_cannot_read_old_model_http");
  check(OverlayAttachmentDraft.reply().isEmpty(),"new_owner_cannot_read_old_attachment");
  check(OverlayAttachmentDraft.replyStoredChars()==0&&OverlayAttachmentDraft.replySourceChars()==0&&!OverlayAttachmentDraft.replyTruncated(),"new_owner_cannot_read_old_attachment_sizes");
  check(!sub.publish("late","late"),"late_attachment_rejects_handoff");
  OverlayAttachmentDraft.clear();
  check(OverlayAttachmentDraft.replyStoredChars()==0&&OverlayTextClient.response().isEmpty(),"clear_invalidates_copy");
  System.out.println("SYNTHETIC_COMPAT_SCOPE pass="+pass+" fail="+fail+" actual_production_scope_logic=true real_network=false android=false");
  if(fail>0)System.exit(1);
 }
}
