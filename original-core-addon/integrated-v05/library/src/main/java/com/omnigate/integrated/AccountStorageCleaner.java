package com.omnigate.integrated;

import android.content.Context;

/**
 * Scoped data erasure only. Gecko host/base-domain deletion is explicitly
 * forbidden because it spans multiple contextIds for the same website.
 */
final class AccountStorageCleaner {
    private AccountStorageCleaner(){}
    static boolean closeCurrentPage(String provider,int slot){
        boolean closed=IsolatedGeckoBrowser.closeIfMatchesForErase(provider,slot);
        boolean overlay=ClaudeFloatingOverlay.closeIfMatchesForErase(provider,slot);
        if(!IsolatedGeckoBrowser.ownerHealthy()||!ClaudeFloatingOverlay.ownerHealthy())
            throw new IllegalStateException("gecko_session_owner_unverified");
        return overlay||closed;
    }
    static void clearWholeContext(Context c,String provider,int slot,
            String expected,boolean fullReset) throws Exception{
        synchronized(AccountBrowserStore.class){
            eraseConfirmed(c,provider,slot,expected,fullReset);
        }
    }
    private static void eraseConfirmed(Context c,String provider,int slot,
            String expected,boolean fullReset)throws Exception{
        final String oldId=AccountBrowserStore.savedContextId(c,provider,slot);
        if(!AccountBrowserSlots.validContextId(oldId)||!oldId.equals(expected))
            throw new IllegalStateException("invalid_account_context");
        // Fail closed when the original GeckoRuntime is unavailable.
        Class<?> runtimeClass=Class.forName("org.mozilla.geckoview.GeckoRuntime");
        java.lang.reflect.Method get=runtimeClass.getDeclaredMethod("getInstance");
        get.setAccessible(true);
        Object runtime=get.invoke(null);
        if(runtime==null)throw new IllegalStateException("gecko_runtime_not_initialized");
        // The open page must be closed BEFORE clearing. Other account IDs
        // remain open and keep their own cookies, indexedDB and storage.
        closeCurrentPage(provider,slot);
        if(!oldId.equals(AccountBrowserStore.savedContextId(c,provider,slot)))
            throw new IllegalStateException("concurrent_context_change");
        Object storage=runtimeClass.getMethod("getStorageController").invoke(runtime);
        storage.getClass().getMethod("clearDataForSessionContext",String.class)
            .invoke(storage,oldId);
        // User explicitly erased this space: retire its private download
        // directory too. Never touch the phone Download folder or any
        // other account context. Refuse ID rotation when erasure fails.
        GeckoBrowserDownloads.clearContextFiles(c,oldId);
        // Uploaded SAF documents were copied into a private context-scoped
        // directory for Gecko compatibility. Erase those bytes with the
        // account too; no other account or device Downloads is touched.
        GeckoUploadStaging.clearContext(c,oldId);
        // GeckoView's clearDataForSessionContext has a void API, not an
        // independently verifiable disk-erasure receipt. This is a submitted
        // per-context deletion, NOT certified secure erasure. Rotate the ID
        // so the deleted context cannot be re-opened through this slot.
        LocalPasswordCenter.erase(c,oldId);
        AccountBrowserStore.rotateContext(c,provider,slot,oldId);
        if(fullReset)AccountMetadataStore.resetSlot(c,provider,slot);
    }
}
