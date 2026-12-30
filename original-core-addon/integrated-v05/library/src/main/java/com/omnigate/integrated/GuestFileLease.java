package com.omnigate.integrated;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;

/** Only new, exclusively marked guest files are eligible for crash recovery.
 * No account directories, shared Gecko profiles or exported files are enumerated. */
final class GuestFileLease {
    private static final HashMap<String,FileChannel> live=new HashMap<>();
    // A cleanup reservation excludes competing workers without authorizing a session.
    private static final HashSet<String> cleaning=new HashSet<>();
    private GuestFileLease(){}
    private static File folder(Context c)throws IOException{
        File dir=new File(c.getNoBackupFilesDir(),"guest-leases-v1");
        if(!dir.mkdir()&&!dir.isDirectory())throw new IOException("guest_lease_directory");
        if(Files.isSymbolicLink(dir.toPath()))throw new IOException("guest_lease_link");
        return dir;
    }
    static synchronized String begin(Context c)throws IOException{
        String id=AccountBrowserSlots.newGuestId();
        File uploads=new File(c.getCacheDir(),"gecko_upload_stage");
        File downloads=new File(c.getNoBackupFilesDir(),"gecko_downloads");
        checkRoot(uploads);
        checkRoot(downloads);
        if(!Files.notExists(new File(uploads,id).toPath(),LinkOption.NOFOLLOW_LINKS)||
            !Files.notExists(new File(downloads,id).toPath(),LinkOption.NOFOLLOW_LINKS))
            throw new IOException("guest_directory_not_fresh");
        File f=new File(folder(c),id);
        FileChannel channel=FileChannel.open(f.toPath(),StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        try{
            if(channel.tryLock()==null)throw new IOException("guest_lease_busy");
            // A competing process could have reaped the file before tryLock.
            if(!f.isFile())throw new IOException("guest_lease_lost");
            channel.force(true);
            live.put(id,channel);
            return id;
        }catch(IOException|RuntimeException error){channel.close();throw error;}
    }
    private static synchronized FileChannel reserve(File file)throws IOException{
        String id=file.getName();
        if(!AccountBrowserSlots.isGuestId(id)||live.containsKey(id)||cleaning.contains(id)||
            !Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS)||file.length()!=0)return null;
        FileChannel channel=FileChannel.open(file.toPath(),StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        try{
            FileLock lock=channel.tryLock();
            if(lock!=null && file.isFile()){
                cleaning.add(id);
                return channel;
            }
        }catch(IOException|RuntimeException error){channel.close();throw error;}
        channel.close();
        return null;
    }
    static synchronized boolean active(String id){
        return AccountBrowserSlots.isGuestId(id)&&live.containsKey(id)&&
            !cleaning.contains(id)&&!GeckoUploadStaging.retired(id);
    }
    private static synchronized FileChannel claimFinish(String id){
        FileChannel channel=live.get(id);
        return channel!=null&&cleaning.add(id)?channel:null;
    }
    private static synchronized void release(String id,FileChannel channel){
        try{channel.close();}catch(IOException ignored){}
        finally{
            live.remove(id,channel);
            cleaning.remove(id);
        }
    }
    private static void checkRoot(File root)throws IOException{
        if(Files.isSymbolicLink(root.toPath()))throw new IOException("unsafe_guest_root");
    }
    private static void cleanFiles(Context c,String id)throws IOException{
        if(!AccountBrowserSlots.isGuestId(id))throw new IOException("not_guest");
        checkRoot(new File(c.getCacheDir(),"gecko_upload_stage"));
        checkRoot(new File(c.getNoBackupFilesDir(),"gecko_downloads"));
        GeckoUploadStaging.clearContext(c,id);
        GeckoBrowserDownloads.clearContextFiles(c,id);
        if(GeckoBrowserDownloads.hasLiveTransferForContext(id))
            throw new IOException("guest_transfer_pending");
        Files.deleteIfExists(new File(folder(c),id).toPath());
    }
    static void recover(Context c){
        try{
            File[] leases=folder(c).listFiles();
            if(leases==null)return;
            for(File lease:leases){
                try{
                    FileChannel channel=reserve(lease);
                    if(channel==null)continue;
                    try{cleanFiles(c,lease.getName());}
                    finally{release(lease.getName(),channel);}
                }catch(IOException|RuntimeException e){Log.w("OmniPawsGuest","cleanup_pending");}
            }
        }catch(IOException|RuntimeException e){Log.w("OmniPawsGuest","lease_storage_unavailable");}
    }
    static void start(Context c){
        Context app=c.getApplicationContext();
        try{new Thread(()->recover(app),"guest-file-recovery").start();}
        catch(RuntimeException failed){Log.w("OmniPawsGuest","recovery_deferred");}
    }
    static void finish(Context app,String id){
        if(!AccountBrowserSlots.isGuestId(id))return;
        FileChannel channel=claimFinish(id);
        if(channel==null)return;
        try{
            for(int i=0;i<2;i++){
                try{cleanFiles(app,id);return;}
                catch(IOException|RuntimeException failed){
                    if(i==0){
                        try{Thread.sleep(300);}
                        catch(InterruptedException e){Thread.currentThread().interrupt();return;}
                    }else Log.w("OmniPawsGuest","cleanup_pending");
                }
            }
        }finally{release(id,channel);}
    }
}
