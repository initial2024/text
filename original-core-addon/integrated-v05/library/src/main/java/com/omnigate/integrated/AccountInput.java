package com.omnigate.integrated;

import android.content.Context;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import java.util.function.BooleanSupplier;

/** Protect app-owned fields, including Android's long-press clipboard menu. */
final class AccountInput extends EditText {
    private final BooleanSupplier owner;
    private boolean discarded;
    private long inputGeneration;

    static void excludeFromCapture(View view){
        if(android.os.Build.VERSION.SDK_INT>=30)
            view.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
    }

    static android.content.ClipData sensitiveClip(String label,CharSequence value){
        android.content.ClipData clip=android.content.ClipData.newPlainText(label,value);
        android.os.PersistableBundle flags=new android.os.PersistableBundle();
        flags.putBoolean("android.content.extra.IS_SENSITIVE",true);
        clip.getDescription().setExtras(flags);
        return clip;
    }

    static BooleanSupplier slotOwner(android.app.Activity a,String provider,int slot){
        try{
            String expected=AccountBrowserStore.savedContextId(a,provider,slot);
            return ()->{
                try{
                    return !a.isFinishing()&&!a.isDestroyed()&&slot>=0&&slot<AccountBrowserStore.count(a,provider)&&
                        java.util.Objects.equals(expected,AccountBrowserStore.savedContextId(a,provider,slot));
                }catch(RuntimeException invalid){return false;}
            };
        }catch(RuntimeException invalid){return ()->false;}
    }

    @Override public android.view.inputmethod.InputConnection onCreateInputConnection(EditorInfo info){
        final long generation=++inputGeneration;
        if(!current())return null;
        android.view.inputmethod.InputConnection connection=super.onCreateInputConnection(info);
        info.imeOptions|=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        if(connection==null)return null;
        // Wrap only this app-owned editor. A framework InputConnection may
        // survive a keyboard restart or be invoked after this view is retired.
        Class<?> type=android.view.inputmethod.InputConnection.class;
        return (android.view.inputmethod.InputConnection)java.lang.reflect.Proxy.newProxyInstance(
            type.getClassLoader(),new Class<?>[]{type},(proxy,method,args)->{
                String name=method.getName();
                if("hashCode".equals(name))return System.identityHashCode(proxy);
                if("equals".equals(name))return proxy==args[0];
                if("toString".equals(name))return "OmniPawsEditor";
                boolean lifecycle="getHandler".equals(name)||"closeConnection".equals(name);
                if(!lifecycle&&(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()||
                        generation!=inputGeneration||!isAttachedToWindow()||!current())){
                    if(method.getReturnType()==boolean.class)return false;
                    if(method.getReturnType()==int.class)return 0;
                    return null;
                }
                if("closeConnection".equals(name)&&generation==inputGeneration)inputGeneration++;
                try{return method.invoke(connection,args);}
                catch(java.lang.reflect.InvocationTargetException failure){throw failure.getCause();}
            });
    }

    @Override protected void onDetachedFromWindow(){
        inputGeneration++;
        super.onDetachedFromWindow();
    }

    AccountInput(Context context,BooleanSupplier owner){
        super(context);
        this.owner=owner;
        excludeFromCapture(this);
        setSaveEnabled(false);
        setFreezesText(false);
        setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        setFilterTouchesWhenObscured(true);
        setImeOptions(getImeOptions()|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    }

    boolean current(){
        try{return !discarded&&owner!=null&&owner.getAsBoolean();}
        catch(RuntimeException stale){return false;}
    }

    void discard(){
        discarded=true;
        clearFocus();
        setText("");
        setEnabled(false);
    }

    @Override public boolean onTextContextMenuItem(int action){
        if(!current()){discard();return false;}
        if(!isAttachedToWindow()||!isShown()||!hasWindowFocus())return false;
        boolean handled=super.onTextContextMenuItem(action);
        if(!current()){discard();return false;}
        return handled;
    }
}
