package com.omnigate.integrated;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;
import static com.omnigate.integrated.AccountBrowserStore.*;
import static com.omnigate.integrated.LocalContextLedger.*;

/** Pure local tests. Every input, provider, download and profile is synthetic. */
public final class ScopeTest {
 static int checks;
 static void ok(boolean condition,String note){
  if(!condition)throw new AssertionError(note);
  checks++;
 }
 interface Attempt {void run()throws Exception;}
 static void denied(Attempt a,String note)throws Exception{
  try{a.run();throw new AssertionError(note);}
  catch(IOException|IllegalStateException|IllegalArgumentException e){checks++;}
 }
 static class Host extends Context {
  Intent latest;
  public void startActivity(Intent i){latest=i;}
  public InputStream openInputStream(Uri uri){return new ByteArrayInputStream(new byte[64000]);}
 }
 static final String P="glm";
 static void consent()throws Exception{
  Host c=new Host();
  ok(!enabled(c,P,0)&&window(c,P,0)==0&&used(c,P,0)==0,"unopened defaults");
  denied(()->open(c,P,0),"cannot open stats on blank slot");
  ok(c.p.data.isEmpty(),"no implicit slot initialization");
  String a=contextId(c,P,0),b=contextId(c,P,1);
  String other=contextId(c,"grok",0);
  var form=open(c,P,0);
  var oldForm=open(c,P,0);
  String sample="synthetic text for estimate only";
  var prefs=c.getSharedPreferences("omnigate_user_owned_context_notes_v1",0);
  denied(()->save(c,form,true,false,true,8192,sample,true),"no silent provider grant");
  denied(()->save(c,form,true,true,true,170,sample,true),"invalid window");
  ok(prefs.data.isEmpty(),"failed form has no partial writes");
  var first=save(c,form,true,true,true,8192,sample,true);
  ok(!prefs.data.containsValue(sample),"manual text never persisted");
  ok(used(c,P,0)==LocalContextEstimator.estimate(sample)&&used(c,P,1)==0,"single target");
  denied(()->save(c,oldForm,false,false,false,0,null,false),"stale settings");
  ok(contributions(c,P).size()==1,"stale dialog cannot revoke newer selection");
  var group=contributions(c,P);
  ok(current(c,P,group)&&!current(c,"grok",group),"wrong provider rejected");
  Host work=new Host();work.p.data.putAll(c.p.data);
  denied(()->first.check(work),"same ID in other Android profile");
  save(c,open(c,P,1),true,true,true,0,"second",true);
  ok(!current(c,P,group)&&contributions(c,P).size()==2,"changed consent invalidates preview");
  var both=contributions(c,P);
  c.p.data.put("grok.0",a);
  denied(()->contributions(c,P),"cross-provider duplicate");
  ok(!current(c,P,both),"untrusted source refused");
  c.p.data.put("grok.0",other);
  c.p.data.remove("glm.1");
  setProviderAggregationEnabled(c,P,false);
  setProviderAggregationEnabled(c,P,true);
  restoreRegistration(c,P,1,b);
  ok(contributions(c,P).isEmpty(),"revocation includes missing and later restored slots");
  ok(!current(c,P,both),"no consent revival");
  var rejoin=save(c,open(c,P,1),true,true,true,0,null,false);
  rejoin.checkSummary(c);
  var reviewed=contributions(c,P);
  ok(reviewed.size()==1&&reviewed.get(0).slot==1,"only newly consenting source");
  long prior=used(c,P,0);
  rotateContext(c,P,1,b);
  ok(!current(c,P,reviewed)&&used(c,P,1)==0&&!enabled(c,P,1),"replacement isolated");
  denied(()->rejoin.checkSummary(c),"old summary cannot be decrypted by replacement");
  denied(()->save(c,rejoin,true,true,true,8192,sample,false),"stale consent cannot write replacement");
  ok(prior==used(c,P,0)&&other.equals(savedContextId(c,"grok",0)),"neighbor intact");
  Host failure=new Host();
  contextId(failure,P,0);
  var disk=failure.getSharedPreferences("omnigate_user_owned_context_notes_v1",0);
  disk.failCommit=true;
  var failedForm=open(failure,P,0);
  denied(()->save(failure,failedForm,true,true,true,8192,"hello",true),"failed commit reported");
  ok(!providerAggregationEnabled(failure,P)&&contributions(failure,P).isEmpty(),"in-memory grant on failed commit denied");
  disk.failCommit=false;
  Host reopened=new Host();
  reopened.p.data.putAll(failure.p.data);
  reopened.getSharedPreferences("omnigate_user_owned_context_notes_v1",0).data.putAll(disk.data);
  setProviderAggregationEnabled(reopened,P,true);
  ok(contributions(reopened,P).isEmpty(),"persisted memory image cannot revive failed grant");
  denied(()->failedForm.check(failure),"failed form expired");
  contextId(failure,P,1);
  save(failure,open(failure,P,1),true,true,true,8192,"other",true);
  ok(!participates(failure,P,0)&&participates(failure,P,1),"another slot cannot resurrect failed grant");
  save(failure,open(failure,P,0),true,true,true,8192,"hello",true);
  ok(participates(failure,P,0),"explicit retry restores confirmed consent");
  Host legacy=new Host();
  String lid=contextId(legacy,P,0);
  var old=legacy.getSharedPreferences("omnigate_user_owned_context_notes_v1",0);
  old.edit().putBoolean("provider.glm.aggregate",true).putBoolean("context."+lid+".enabled",true)
    .putBoolean("context."+lid+".include_provider",true).putLong("context."+lid+".estimated",125).commit();
  ok(combinedEstimate(legacy,P)==125,"old valid consents preserved");
  setProviderAggregationEnabled(legacy,P,false);
  setProviderAggregationEnabled(legacy,P,true);
  ok(combinedEstimate(legacy,P)==0&&used(legacy,P,0)==125,"legacy opt-out sticky, counts kept");
 }
 static void concurrentForms()throws Exception{
  var pool=Executors.newFixedThreadPool(2);
  try{
   for(int round=0;round<50;round++){
    Host c=new Host();contextId(c,P,0);
    var one=open(c,P,0);var two=open(c,P,0);
    CyclicBarrier start=new CyclicBarrier(2);
    Callable<Boolean> add=()->{start.await();try{save(c,one,true,true,true,8192,"hello",true);return true;}catch(IllegalStateException e){return false;}};
    Callable<Boolean> remove=()->{start.await();try{save(c,two,false,false,false,0,null,false);return true;}catch(IllegalStateException e){return false;}};
    var a=pool.submit(add);var b=pool.submit(remove);
    boolean positive=a.get(3,TimeUnit.SECONDS);
    ok(positive!=b.get(3,TimeUnit.SECONDS),"exactly one commit");
    ok(positive==participates(c,P,0)&&positive==enabled(c,P,0)&&positive==(window(c,P,0)==8192)
       &&positive==(used(c,P,0)>0)&&positive==providerAggregationEnabled(c,P),"no split settings");
   }
  }finally{pool.shutdownNow();}
 }
 static GeckoUploadStaging.Batch stage(Host h,String id)throws Exception{
  return GeckoUploadStaging.stage(h,id,new Uri[]{Uri.parse("content://local/input")},new String[]{"sample.txt"},()->true);
 }
 static GeckoResult prompt(GeckoSession session){
  return session.getPromptDelegate().onFilePrompt(session,new GeckoSession.PromptDelegate.FilePrompt());
 }
 static String token(Host c){return c.latest.getStringExtra(GeckoBrowserTransfers.TOKEN);}
 static void handoff()throws Exception{
  Host c=new Host();
  String a=contextId(c,P,0),b=contextId(c,P,1);
  var session=new GeckoSession();
  var source=new org.mozilla.geckoview.GeckoView();
  var target=new org.mozilla.geckoview.GeckoView();
  var settings=session.getSettings();
  settings.id=a;
  source.setSession(session);
  denied(()->GeckoLiveWindowHandoff.move(source,target,session,a),"unknown mode rejected");
  settings.mode=true;
  denied(()->GeckoLiveWindowHandoff.move(source,target,session,a),"private mode rejected");
  settings.mode=false;
  denied(()->GeckoLiveWindowHandoff.move(source,target,session,b),"neighbor rejected");
  ok(source.getSession()==session&&target.getSession()==null,"bad requests never detach");
  target.reject=true;
  denied(()->GeckoLiveWindowHandoff.move(source,target,session,a),"attach failed");
  ok(source.getSession()==session&&target.getSession()==null,"restored original");
  target.reject=false;
  GeckoLiveWindowHandoff.move(source,target,session,a);
  ok(source.getSession()==null&&target.getSession()==session,"exact session transferred");
  GeckoLiveWindowHandoff.move(target,source,session,a);
  ok(source.getSession()==session&&target.getSession()==null,"returned intact");
  rotateContext(c,P,0,a);
  denied(()->GeckoLiveWindowHandoff.verify(session,savedContextId(c,P,0)),"new slot cannot claim open page");
 }
 static GeckoWindowScope attachWindow(GeckoSession session,BrowserSessionOwner owner,String id){
  session.getSettings().id=id;
  session.getSettings().mode=false;
  var view=new org.mozilla.geckoview.GeckoView();
  view.setSession(session);
  var runtime=new org.mozilla.geckoview.GeckoRuntime();
  if(!GeckoEmptyLoginStorage.install(runtime))throw new AssertionError("empty storage");
  var scope=new GeckoWindowScope(owner,session,view,runtime);
  scope.activate();
  return scope;
 }
 static void transfers()throws Exception{
  Host c=new Host();
  String a=contextId(c,P,0),b=contextId(c,P,1);
  var session=new GeckoSession();
  var gate=new BrowserSessionOwner(c,P,0,a,false,()->true);
  denied(()->new BrowserSessionOwner(c,P,1,a,false,()->true),"foreign slot");
  denied(()->new BrowserSessionOwner(c,P,-1,a,true,()->true),"ordinary ID in guest");
  String g=GuestFileLease.begin(c);
  var guest=new BrowserSessionOwner(c,P,-1,g,true,()->true);
  ok(guest.getAsBoolean(),"guest opened");
  GuestFileLease.finish(c,g);
  ok(!guest.getAsBoolean(),"guest ended");
  attachWindow(session,gate,a);
  GeckoBrowserTransfers.attachFilePrompt(c,session,a,gate);
  var batch=stage(c,a);var sibling=stage(c,b);var second=stage(c,a);
  var good=prompt(session);
  String live=token(c);
  ok(GeckoBrowserTransfers.copying(live,a)&&!GeckoBrowserTransfers.copying(live,b),"copy bound to prompt and ID");
  ok("GECKO_FILE_INPUT_CONFIRMED".equals(GeckoBrowserTransfers.finish(live,c,batch.uris))
        &&"confirmed".equals(good.response),"valid batch handed off");
  ok(!GeckoBrowserTransfers.isPending(live),"one-shot prompt");
  var bad=prompt(session);
  GeckoBrowserTransfers.finish(token(c),c,sibling.uris);
  ok("dismissed".equals(bad.response),"other account upload blocked");
  denied(()->GeckoUploadStaging.verifyHandoff(c,a,new Uri[]{batch.uris[0],second.uris[0]}),"two batches");
  denied(()->GeckoUploadStaging.verifyHandoff(c,a,new Uri[]{batch.uris[0],batch.uris[0]}),"duplicate");
  Path link=batch.dir.toPath().resolve("jump");
  Files.createSymbolicLink(link,Path.of(sibling.uris[0].getPath()));
  denied(()->GeckoUploadStaging.verifyHandoff(c,a,new Uri[]{Uri.fromFile(link.toFile())}),"link to neighbor");
  Files.delete(link);
  var previous=prompt(session);
  String old=token(c);
  var next=prompt(session);
  ok("dismissed".equals(previous.response)&&!GeckoBrowserTransfers.copying(old,a),"new picker invalidates old");
  GeckoBrowserTransfers.cancelSession(c,session);
  ok("dismissed".equals(next.response),"navigation cancels pending upload");
  int[] calls={0};
  File parent=batch.dir.getParentFile();
  int before=Objects.requireNonNull(parent.list()).length;
  denied(()->GeckoUploadStaging.stage(c,a,new Uri[]{Uri.parse("content://local/test")},new String[]{"cancelled"},()->++calls[0]<4),"mid-stream cancel");
  ok(Objects.requireNonNull(parent.list()).length==before,"no cancelled copy left");
  var raw=prompt(session);
  String rawToken=token(c);
  ok("FILE_STAGE_REQUIRED".equals(GeckoBrowserTransfers.finish(rawToken,c,new Uri[]{Uri.parse("content://local/raw")}))&&
     "dismissed".equals(raw.response)&&!GeckoBrowserTransfers.isPending(rawToken),"raw input cancelled");
  var stale=prompt(session);
  String staleUpload=token(c);
  GeckoBrowserDownloads.attach(c,session,a,gate);
  var response=new Response();
  session.getContentDelegate().onExternalResponse(session,response);
  String download=c.latest.getStringExtra(GeckoBrowserDownloads.EXTRA_TOKEN);
  ok(GeckoBrowserDownloads.pendingInfo(download)!=null,"download approval visible");
  rotateContext(c,P,0,a);
  ok(!gate.getAsBoolean()&&!GeckoBrowserTransfers.isPending(staleUpload),"old session invalid");
  ok("SESSION_CHANGED_BEFORE_FILE_HANDOFF".equals(GeckoBrowserTransfers.finish(staleUpload,c,batch.uris)),"late reply rejected");
  ok("dismissed".equals(stale.response),"stale picker dismissed");
  ok(GeckoBrowserDownloads.pendingInfo(download)==null&&response.closed&&!GeckoBrowserDownloads.accept(c,download),"stale approval rejected");
  ok(Files.isRegularFile(Path.of(sibling.uris[0].getPath()))&&owns(c,P,1,b),"neighbor file intact");
 }
 static void stream(boolean rotate)throws Exception{
  Host c=new Host();
  String id=contextId(c,P,0),other=contextId(c,P,1);
  var session=new GeckoSession();
  var gate=new BrowserSessionOwner(c,P,0,id,false,()->true);
  attachWindow(session,gate,id);
  GeckoBrowserDownloads.attach(c,session,id,gate);
  File dir=GeckoBrowserDownloads.directory(c,id);
  byte[] sample=new byte[16385];
  Arrays.fill(sample,(byte)7);
  var response=new Response();
  CompletableFuture<Thread> worker=new CompletableFuture<>();
  response.body=new ByteArrayInputStream(sample){
   public int read(byte[] data,int off,int len){
    worker.complete(Thread.currentThread());
    int n=super.read(data,off,len);
    if(n==-1&&rotate)rotateContext(c,P,0,id); // last byte read, before rename
    return n;
   }
   public void close(){response.closed=true;}
  };
  session.getContentDelegate().onExternalResponse(session,response);
  String token=c.latest.getStringExtra(GeckoBrowserDownloads.EXTRA_TOKEN);
  ok(GeckoBrowserDownloads.accept(c,token),"download accepted");
  Thread thread=worker.get(4,TimeUnit.SECONDS);
  thread.join(4000);
  ok(!thread.isAlive()&&response.closed,"stream closed");
  ok(!GeckoBrowserDownloads.accept(c,token),"cannot replay confirmation");
  File[] files=Objects.requireNonNull(dir.listFiles());
  if(rotate){
   ok(!gate.getAsBoolean()&&files.length==0,"reassigned during copy, no partial or published file");
   ok(!GeckoBrowserDownloads.directory(c,savedContextId(c,P,0)).exists(),"replacement untouched");
  }else{
   ok(files.length==1&&!files[0].getName().endsWith(".partial"),"published once");
   ok(Arrays.equals(sample,Files.readAllBytes(files[0].toPath())),"bytes intact");
  }
  ok(owns(c,P,1,other)&&!GeckoBrowserDownloads.directory(c,other).exists(),"neighbor untouched");
 }
 public static final class Response {
  public boolean closed;
  public String uri="https://sample.test/file.txt";
  public int statusCode=200;
  public InputStream body=new ByteArrayInputStream(new byte[]{1,2,3}){
   public void close(){closed=true;}
  };
 }
 public static void main(String[] args)throws Exception{
  consent();
  System.out.println("R3 consent checks="+checks);
  int before=checks;
  concurrentForms();
  System.out.println("R3 race rounds=50 checks="+(checks-before));
  before=checks;
  handoff();
  System.out.println("R3 handoff checks="+(checks-before));
  before=checks;
  transfers();
  stream(false);
  stream(true);
  System.out.println("R3 transfer checks="+(checks-before));
  System.out.println("R3 ALL PASS checks="+checks);
 }
}
