package com.omnigate.integrated;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Gecko file-prompt bridge for the MANUALLY opened auxiliary session only.
 * No cookies, background account activation, script injection or model API.
 *
 * An Android system picker supplies content:// URIs to this app first; after
 * explicit confirmation only verified private copies reach the Gecko file input.
 * Browser content may later upload the files when the user submits the form.
 */
final class GeckoBrowserTransfers {
    static final String TOKEN="omnigate.browser.transfer.token";
    static final String MULTIPLE="omnigate.browser.transfer.multiple";
    static final String MIMES="omnigate.browser.transfer.mimes";
    private static final String TAG="OmniGateWebFiles";
    private static final Object LOCK=new Object();
    private static Pending pending;
    private static final java.util.Set<Object> blockedSessions=
        java.util.Collections.newSetFromMap(new java.util.WeakHashMap<Object,Boolean>());
    private GeckoBrowserTransfers(){}
    static void blockSessionFileUploads(Object session){
        synchronized(LOCK){blockedSessions.add(session);}
    }
    private static boolean uploadEnabled(Object session){
        synchronized(LOCK){return !blockedSessions.contains(session);}
    }

    private static final class Pending {
        final Object session, prompt, result;
        final BooleanSupplier ownerCurrent;
        final String contextId;
        final String token=UUID.randomUUID().toString();
        boolean multiple;
        final AtomicBoolean settled=new AtomicBoolean();
        Pending(Object s,Object p,Object r,String id,BooleanSupplier gate){
            session=s;prompt=p;result=r;contextId=id;ownerCurrent=gate;
        }
    }
    /**
     * Installs only one file-prompt method. Returning null for other prompt
     * callbacks explicitly delegates to Gecko's built-in behavior.
     */
    static void attachFilePrompt(Context context,Object ownedSession,
            String contextId,BooleanSupplier ownerCurrent){
        attachFilePrompt(context,ownedSession,contextId,ownerCurrent,null);
    }
    static void attachFilePrompt(Context context,Object ownedSession,
            String contextId,BooleanSupplier ownerCurrent,
            java.util.function.Consumer<Object> localSaveOffer){
        if(!AccountBrowserSlots.validSessionId(contextId))
            throw new IllegalArgumentException("upload_context_invalid");
        try {
            Class<?> promptDelegate=Class.forName(
                "org.mozilla.geckoview.GeckoSession$PromptDelegate");
            Object proxy=Proxy.newProxyInstance(promptDelegate.getClassLoader(),
                new Class<?>[]{promptDelegate},(o,m,args)->{
                    if("hashCode".equals(m.getName()))return System.identityHashCode(o);
                    if("equals".equals(m.getName()))return args!=null&&args.length>0&&o==args[0];
                    if("toString".equals(m.getName()))return "OmniGateFilePrompt";
                    // Never expose the original GeckoRuntime's possibly
                    // shared autofill credential/address/card store to a
                    // different auxiliary account context. Manual form entry
                    // still works; only cross-profile autofill is suppressed.
                    String callback=m.getName();
                    if("onLoginSave".equals(callback)){
                        // Never confirm into the shared runtime storage delegate.
                        // An optional full-page owner can offer its own local
                        // user-confirmed save; guests and overlays remain denied.
                        if(args!=null&&args.length>=2&&args[0]==ownedSession&&
                            localSaveOffer!=null&&ownerCurrent.getAsBoolean()&&
                            GeckoWindowScope.transfer(ownedSession,contextId,o,"getPromptDelegate").getAsBoolean()){
                            try{localSaveOffer.accept(args[1]);}
                            catch(RuntimeException rejected){/* fail closed */}
                        }
                        return args!=null&&args.length>=2?immediateDismiss(args[1]):null;
                    }
                    if("onLoginSelect".equals(callback)||
                       "onAddressSave".equals(callback)||
                       "onAddressSelect".equals(callback)||
                       "onCreditCardSave".equals(callback)||
                       "onCreditCardSelect".equals(callback)||
                       "onRequestCertificate".equals(callback)){
                        return args!=null&&args.length>=2
                            ?immediateDismiss(args[1]):null;
                    }
                    if("onFolderUploadPrompt".equals(m.getName())){
                        // Folder selection could expose an unbounded recursive
                        // tree and bypass the 8-file / 128 MiB file-input
                        // cap; do not fall back to Gecko's default picker.
                        return args!=null&&args.length>=2
                            ?immediateDismiss(args[1]):null;
                    }
                    if(!"onFilePrompt".equals(m.getName())||args==null||args.length<2)
                        return null;
                    Object s=args[0],p=args[1];
                    if(s!=ownedSession)return immediateDismiss(p);
                    BooleanSupplier page=GeckoWindowScope.transfer(s,contextId,o,"getPromptDelegate");
                    BooleanSupplier allowed=()->page.getAsBoolean()&&ownerCurrent.getAsBoolean()&&uploadEnabled(s);
                    if(!allowed.getAsBoolean())return immediateDismiss(p);
                    return launchPicker(context,s,p,contextId,allowed);
                });
            ownedSession.getClass().getMethod("setPromptDelegate",promptDelegate)
                .invoke(ownedSession,proxy);
            Object actual=ownedSession.getClass().getMethod("getPromptDelegate")
                .invoke(ownedSession);
            if(actual!=proxy)
                throw new IllegalStateException("gecko_prompt_delegate_owner_mismatch");
        } catch(Throwable unsupported) {
            Log.w(TAG,"file_and_autofill_gate_unavailable",unsupported);
            // If a sensitive prompt hook is missing, the original runtime
            // could offer credentials or file inputs from a different slot.
            // Abort this auxiliary session instead of a silent fallback.
            throw new IllegalStateException(
                "gecko_file_and_autofill_gate_unavailable",unsupported);
        }
    }
    private static Object newGeckoResult()throws Exception {
        return Class.forName("org.mozilla.geckoview.GeckoResult")
            .getConstructor().newInstance();
    }
    private static Object responseDismiss(Object prompt)throws Exception {
        return prompt.getClass().getMethod("dismiss").invoke(prompt);
    }
    private static void completeResult(Object result,Object response)throws Exception {
        result.getClass().getMethod("complete",Object.class).invoke(result,response);
    }
    private static Object immediateDismiss(Object p){
        try{
            Object r=newGeckoResult();
            completeResult(r,responseDismiss(p));
            return r;
        }catch(Throwable e){return null;}
    }
    private static Object launchPicker(Context context,Object session,Object prompt,
            String contextId,BooleanSupplier ownerCurrent) {
        Object r;
        try{r=newGeckoResult();}catch(Exception e){return null;}
        Pending item=new Pending(session,prompt,r,contextId,ownerCurrent);
        Pending former;
        synchronized(LOCK){former=pending;pending=item;}
        settle(former,null,context,false);
        try{
            Class<?> type=Class.forName(
                "org.mozilla.geckoview.GeckoSession$PromptDelegate$FilePrompt$Type");
            int requested=((Number)prompt.getClass().getField("type").get(prompt)).intValue();
            int multi=type.getField("MULTIPLE").getInt(null);
            int folder=type.getField("FOLDER").getInt(null);
            int single=type.getField("SINGLE").getInt(null);
            if(requested==folder||(requested!=single&&requested!=multi)) {
                settle(item,null,context,false);
                return r; // Folder recursion is not safe to emulate as files.
            }
            Intent i=new Intent(context,GeckoFilePickerActivity.class);
            i.putExtra(TOKEN,item.token);
            item.multiple=requested==multi;
            i.putExtra(MULTIPLE,item.multiple);
            Object mime=prompt.getClass().getField("mimeTypes").get(prompt);
            if(mime instanceof String[])i.putExtra(MIMES,(String[])mime);
            if(!(context instanceof Activity))i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        }catch(Throwable unavailable){
            Log.w(TAG,"file_picker_start_failed",unavailable);
            settle(item,null,context,false);
        }
        return r;
    }
    static boolean permits(String token,int count){
        synchronized(LOCK){
            return pending!=null&&pending.token.equals(token)&&!pending.settled.get()&&
                count>=1&&count<=(pending.multiple?8:1);
        }
    }
    static boolean isPending(String token){return pendingContextId(token)!=null;}
    // Worker-side check only consults pending state, never a window or the
    // registry. Cancellation can therefore interrupt a copy under the disk lock.
    static boolean copying(String token,String id){
        synchronized(LOCK){
            return pending!=null&&pending.token.equals(token)&&pending.contextId.equals(id)&&
                !pending.settled.get()&&!blockedSessions.contains(pending.session);
        }
    }
    static String pendingContextId(String token){
        Pending item;
        synchronized(LOCK){item=pending;}
        if(item==null||!item.token.equals(token)||item.settled.get()||
            !item.ownerCurrent.getAsBoolean())return null;
        return copying(token,item.contextId)?item.contextId:null;
    }
    /** Called exclusively from user-visible Android picker after confirmation. */
    /**
     * Observed native handoff status, NOT website upload completion.
     * Never report success when navigation changed, Gecko prompt expired,
     * or the GeckoResult could not be completed.
     */
    static String finish(String token,Context c,Uri[] selected){
        Pending target;
        synchronized(LOCK){
            target=pending!=null&&pending.token.equals(token)?pending:null;
        }
        if(target==null)return "FILE_PROMPT_EXPIRED";
        if(selected!=null&&selected.length>0){
            if(!permits(token,selected.length))return settle(target,null,c,false);
            // Gecko's FilePrompt must receive only a verified app-private
            // file:// batch, never an unresolvable SAF content:// URI.
            for(Uri uri:selected){
                if(uri==null||!"file".equals(uri.getScheme())){
                    settle(target,null,c,false);
                    return "FILE_STAGE_REQUIRED";
                }
            }
        }
        return settle(target,selected,c,selected!=null&&selected.length>0);
    }
    static void cancelSession(Context c,Object ownedSession){
        if(ownedSession==null)return;
        Pending target;
        synchronized(LOCK){target=pending!=null&&pending.session==ownedSession?pending:null;}
        if(target!=null)settle(target,null,c,false);
    }
    private static String settle(Pending p,Uri[] uris,Context c,boolean confirmed){
        if(p==null)return "FILE_PROMPT_MISSING";
        if(!p.settled.compareAndSet(false,true))return "FILE_PROMPT_ALREADY_SETTLED";
        synchronized(LOCK){if(pending==p)pending=null;}
        boolean sameSession=false;
        try{sameSession=p.ownerCurrent.getAsBoolean();}
        catch(RuntimeException failed){sameSession=false;}
        try{
            Object response;
            if(confirmed&&uris!=null&&uris.length>0&&sameSession){
                // Browser receives only app-private, staged file URIs;
                // the original selected content:// provider URIs are never
                // sent into Gecko or stored across account contexts.
                GeckoUploadStaging.verifyHandoff(c,p.contextId,uris);
                if(!p.ownerCurrent.getAsBoolean())throw new SecurityException("stale_file_prompt");
                Class<?> promptClass=p.prompt.getClass();
                if(uris.length==1){
                    response=promptClass.getMethod("confirm",Context.class,Uri.class)
                        .invoke(p.prompt,c.getApplicationContext(),uris[0]);
                }else{
                    response=promptClass.getMethod("confirm",Context.class,Uri[].class)
                        .invoke(p.prompt,c.getApplicationContext(),(Object)uris);
                }
            }else response=responseDismiss(p.prompt);
            completeResult(p.result,response);
            if(confirmed&&sameSession){
                Log.i(TAG,"file_prompt_response_accepted_by_gecko_no_upload_claim");
                return "GECKO_FILE_INPUT_CONFIRMED";
            }
            return confirmed?"SESSION_CHANGED_BEFORE_FILE_HANDOFF":"FILE_SELECTION_CANCELLED";
        }catch(Throwable failure){
            // Never log the URL, filenames, selected URI or cookies.
            Log.w(TAG,"gecko_file_confirm_failed_"+failure.getClass().getSimpleName());
            try{completeResult(p.result,responseDismiss(p.prompt));}
            catch(Throwable ignored){}
            return "GECKO_CONFIRM_FAILED_"+failure.getClass().getSimpleName();
        }
    }

}
