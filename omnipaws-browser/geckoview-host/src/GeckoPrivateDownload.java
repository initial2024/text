package app.omnipaws.browser;

import java.io.*;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One process-wide staged private response. No Android or network client. The existing
 * engine supplies a stream; the host must first approve the exact current response.
 */
final class GeckoPrivateDownload {
    private static final AtomicReference<GeckoPrivateDownload> ACTIVE = new AtomicReference<>();
    private static volatile boolean poisoned;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
        Thread t=new Thread(r,"paws-gecko-download"); t.setDaemon(true); return t;
    });
    private static final ExecutorService CLOSE = Executors.newSingleThreadExecutor(r -> {
        Thread t=new Thread(r,"paws-gecko-download-close"); t.setDaemon(true); return t;
    });

    private final Object owner, cancelLock;
    private final GeckoDownloadGate.Offer offer;
    private final InputStream stream;
    private final DownloadStore store;
    private final BooleanSupplier allowed;
    private final Runnable revoke;
    private final Consumer<Boolean> complete;
    private final AtomicBoolean closeOnce = new AtomicBoolean(), closeQueued = new AtomicBoolean();
    private volatile boolean started, cancelled, workerDone, closeDone, closeClean=true;

    private GeckoPrivateDownload(Object owner, GeckoDownloadGate.Offer offer, InputStream stream,
                                 DownloadStore store, BooleanSupplier allowed, Runnable revoke,
                                 Object cancelLock, Consumer<Boolean> complete) {
        this.owner=Objects.requireNonNull(owner); this.offer=Objects.requireNonNull(offer);
        this.stream=Objects.requireNonNull(stream); this.store=Objects.requireNonNull(store);
        this.allowed=Objects.requireNonNull(allowed);this.revoke=Objects.requireNonNull(revoke);
        this.cancelLock=Objects.requireNonNull(cancelLock);this.complete=Objects.requireNonNull(complete);
    }
    static GeckoPrivateDownload claim(Object owner, GeckoDownloadGate.Offer offer, InputStream stream,
                                      DownloadStore store, BooleanSupplier allowed, Runnable revoke,
                                      Object cancelLock, Consumer<Boolean> complete) {
        if (poisoned) return null;
        GeckoPrivateDownload request=new GeckoPrivateDownload(owner,offer,stream,store,allowed,revoke,cancelLock,complete);
        if (!ACTIVE.compareAndSet(null,request)) return null;
        if (poisoned) { ACTIVE.compareAndSet(request,null); return null; }
        return request;
    }
    static GeckoPrivateDownload activeFor(Object owner) {
        GeckoPrivateDownload found=ACTIVE.get();
        return found!=null && found.owner==owner ? found : null;
    }
    private boolean authorized() {
        return !cancelled && ACTIVE.get()==this && allowed.getAsBoolean();
    }
    // Called only after the separate response ticket's explicit approval.
    synchronized boolean start() {
        if (started || !authorized()) return false;
        started=true;
        try { WORK.execute(this::copy); return true; }
        catch (RuntimeException failure) { workerDone=true; cancel(); return false; }
    }
    void cancel() {
        // Atomic publisher and ticket revocation use precisely this lock. Never hold it
        // while reading the registry, performing I/O, invoking a UI callback or waiting.
        synchronized (this) {
            synchronized (cancelLock) {
                cancelled=true;
                clearTicket();
            }
        }
        if (!closeQueued.compareAndSet(false,true)) return;
        try { CLOSE.execute(this::closeStream); }
        catch (RuntimeException failure) { poisoned=true; } // retain slot if closure cannot be scheduled
    }
    private void clearTicket() {
        try { revoke.run(); }
        catch (RuntimeException failure) { cancelled=true; poisoned=true; }
    }
    private void copy() {
        boolean saved=false;
        try {
            store.save(stream,offer.length,this::authorized,cancelLock);
            saved=true;
        } catch (IOException | RuntimeException unavailable) { /* failed, staged file discarded */ }
        finally {
            synchronized (cancelLock) { clearTicket(); }
            workerDone=true;
            closeStream();
            release();
            try { complete.accept(saved && !cancelled && closeClean); }
            catch (RuntimeException ignored) {}
        }
    }
    private void closeStream() {
        if (!closeOnce.compareAndSet(false,true)) return;
        try { stream.close(); }
        catch (IOException | RuntimeException unavailable) { closeClean=false; poisoned=true; }
        finally { closeDone=true; release(); }
    }
    private void release() {
        if (closeDone && (!started || workerDone)) ACTIVE.compareAndSet(this,null);
    }
}
