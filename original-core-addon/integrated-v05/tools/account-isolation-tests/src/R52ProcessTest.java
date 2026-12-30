package com.omnigate.integrated;

import android.content.Context;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.concurrent.*;
import org.mozilla.geckoview.GeckoSession;
import static com.omnigate.integrated.SpaceTest.*;

/** Real JVM processes, OS locks and anonymous pipes. Fake Android and Gecko.
 * No Android IPC or Gecko profile is opened. Only the runner's synthetic root. */
public final class R52ProcessTest {
    private static int checks;
    private static void check(boolean ok,String label){
        if(!ok)throw new AssertionError(label);
        checks++;
    }

    private static String prompt(ScopeTest.Host host){
        String id=AccountBrowserStore.contextId(host,"glm",0);
        var session=new GeckoSession();
        var owner=new BrowserSessionOwner(host,"glm",0,id,false,()->true);
        ScopeTest.attachWindow(session,owner,id);
        GeckoBrowserTransfers.attachFilePrompt(host,session,id,owner);
        ScopeTest.prompt(session);
        String token=ScopeTest.token(host);
        check(GeckoBrowserTransfers.isPending(token),"positive picker control");
        return token;
    }

    // The parent alone controls stdin. Never log synthetic IDs or picker tokens.
    private static void child(String mode)throws Exception{
        var input=new BufferedReader(new InputStreamReader(System.in));
        if(mode.equals("owner")){
            var host=new ScopeTest.Host();
            String guest=GuestFileLease.begin(host);
            seed(guest);
            System.out.println(guest);
            System.out.println(prompt(host));
            if("close".equals(input.readLine()))GuestFileLease.finish(host,guest);
        }else if(mode.equals("recover")){
            String id=input.readLine();
            if(!AccountBrowserSlots.isGuestId(id))throw new AssertionError();
            // Pause at the first cache access after the actual lease was acquired.
            GuestFileLease.recover(new Context(){
                boolean first=true;
                @Override public File getCacheDir(){
                    if(first){
                        first=false;
                        boolean owner=false;
                        try{owner=new BrowserSessionOwner(this,"glm",-1,id,true,()->true).getAsBoolean();}
                        catch(IllegalStateException denied){/* expected */}
                        System.out.println(GuestFileLease.active(id)||owner?"owner":"reserved");
                        try{
                            if(!"resume".equals(input.readLine()))throw new AssertionError();
                        }catch(IOException e){throw new AssertionError(e);}
                    }
                    return super.getCacheDir();
                }
            });
        }else throw new AssertionError();
    }

    private static final class Peer implements AutoCloseable {
        final Process p;
        final BufferedReader reader;
        final PrintWriter writer;
        Peer(String action)throws IOException{
            p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-Dtest.root="+root,"-cp",System.getProperty("java.class.path"),
                R52ProcessTest.class.getName(),action).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            reader=p.inputReader();
            writer=new PrintWriter(p.outputWriter(),true);
        }
        String receive()throws Exception{
            FutureTask<String> line=new FutureTask<>(reader::readLine);
            Thread thread=new Thread(line,"test-pipe");
            thread.setDaemon(true);
            thread.start();
            String result=line.get(10,TimeUnit.SECONDS);
            if(result==null)throw new AssertionError("early peer EOF");
            return result;
        }
        void finish(String command)throws Exception{
            writer.println(command);
            check(p.waitFor(10,TimeUnit.SECONDS)&&p.exitValue()==0,"orderly peer exit");
        }
        void crash()throws Exception{
            p.destroyForcibly();
            check(p.waitFor(10,TimeUnit.SECONDS)&&p.exitValue()!=0,"peer death observed");
        }
        @Override public void close()throws Exception{
            if(p.isAlive())crash();
            writer.close();
            reader.close();
        }
    }

    // Only a peer's marker may be opened here. On POSIX closing another FD
    // for our own locked file can release process-scoped locks.
    private static boolean available(String id)throws IOException{
        try(var fd=FileChannel.open(mark(id),StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                var lock=fd.tryLock()){return lock!=null;}
    }

    private static void expired(String stale,String current,ScopeTest.Host host){
        check(!GeckoBrowserTransfers.isPending(stale)&&!GeckoBrowserTransfers.permits(stale,1),
            "cross-process token not admitted");
        check("FILE_PROMPT_EXPIRED".equals(GeckoBrowserTransfers.finish(stale,host,null)),
            "stale pipe message");
        check(GeckoBrowserTransfers.isPending(current),"local request intact");
    }

    private static void duplicateClose(Context host)throws Exception{
        String id=GuestFileLease.begin(host);
        seed(id);
        var copying=new CountDownLatch(1);
        var resume=new CountDownLatch(1);
        var worker=Executors.newSingleThreadExecutor();
        try{
            var first=worker.submit(()->GuestFileLease.finish(new Context(){
                @Override public File getCacheDir(){
                    copying.countDown();
                    try{
                        if(!resume.await(5,TimeUnit.SECONDS))throw new AssertionError("close timeout");
                    }catch(InterruptedException interrupted){
                        Thread.currentThread().interrupt();
                        throw new AssertionError(interrupted);
                    }
                    return super.getCacheDir();
                }
            },id));
            check(copying.await(5,TimeUnit.SECONDS),"close entered disk phase");
            check(!GuestFileLease.active(id),"closing lease is no longer a session");
            GuestFileLease.finish(host,id);
            GuestFileLease.recover(host);
            check(present(id)&&Files.exists(mark(id)),"duplicate close and recovery cannot write");
            resume.countDown();
            first.get(5,TimeUnit.SECONDS);
            check(gone(id)&&!Files.exists(mark(id)),"first close completed");
        }finally{
            resume.countDown();
            worker.shutdownNow();
        }
    }

    private static void run()throws Exception{
        var host=new ScopeTest.Host();
        String neighbor=GuestFileLease.begin(host),ordinary=AccountBrowserSlots.newContextId();
        seed(neighbor);
        seed(ordinary);
        String current=prompt(host);
        boolean unauthorized=false,recoveryOwner=false;
        // Same UID, same disk. The actual application lock is advisory.
        try(var owner=new Peer("owner")){
            String id=owner.receive(),token=owner.receive();
            check(AccountBrowserSlots.isGuestId(id)&&!GuestFileLease.active(id),"foreign guest");
            check(!available(id)&&present(id),"foreign lock held, same UID still reads");
            expired(token,current,host);
            GuestFileLease.finish(host,id); // injected stale helper call, not an exported IPC API
            unauthorized=!Files.exists(mark(id))||gone(id);
            owner.finish("close");
            check(gone(id)&&!Files.exists(mark(id)),"owner close");
        }
        for(int i=0;i<4;i++){
            String id,token;
            try(var owner=new Peer("owner")){
                id=owner.receive();
                token=owner.receive();
                check(!available(id),"exclusive peer lock");
                GuestFileLease.recover(host);
                check(present(id)&&Files.exists(mark(id)),"parallel recovery skipped active peer");
                owner.crash();
            }
            check(available(id)&&present(id),"OS released lock without removing data");
            expired(token,current,host);
            try(var recovery=new Peer("recover")){
                recovery.writer.println(id);
                String state=recovery.receive();
                check(state.equals("reserved")||state.equals("owner"),"recovery handshake");
                recoveryOwner|=state.equals("owner");
                check(!available(id),"exclusive recovery reservation");
                GuestFileLease.recover(host);
                check(present(id),"second recovery skipped reserved data");
                if(i%2==0){
                    recovery.crash();
                    check(available(id)&&present(id),"recovery crash before writes");
                    GuestFileLease.recover(host);
                }else recovery.finish("resume");
            }
            check(gone(id)&&!Files.exists(mark(id)),"recovery finished");
            GuestFileLease.recover(host);
            check(GuestFileLease.active(neighbor)&&present(neighbor)&&present(ordinary),
                "idempotent recovery preserves both neighbors");
        }
        GeckoBrowserTransfers.finish(current,host,null);
        check(!GeckoBrowserTransfers.isPending(current),"local request closed");
        GuestFileLease.finish(host,neighbor);
        check(gone(neighbor)&&present(ordinary),"local guest only");
        System.out.println("R5.2 nonowner_cleanup="+unauthorized+" recovery_as_owner="+recoveryOwner);
        check(!unauthorized,"finish must require a locally owned lease");
        check(!recoveryOwner,"disk recovery must never grant session ownership");
        duplicateClose(host);
        System.out.println("R5.2 JVM PROCESS PASS checks="+checks+
            " peer_processes=9 owner_crashes=4 recovery_crashes=2 ANDROID_IPC=NOT_TESTED");
    }

    public static void main(String[] args)throws Exception{
        if(args.length==0){
            // The top-level runner only operates in a newly allocated subdirectory.
            Path lab=Files.createTempDirectory(Path.of(System.getProperty("test.root")),"lease-");
            System.setProperty("test.root",lab.toString());
            run();
        }else child(args[0]);
    }
}
