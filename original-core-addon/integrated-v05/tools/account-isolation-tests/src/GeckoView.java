package org.mozilla.geckoview;
public final class GeckoView {
 private GeckoSession session;
 public boolean reject;
 public GeckoSession getSession(){return session;}
 public GeckoSession releaseSession(){GeckoSession old=session;session=null;return old;}
 public void setSession(GeckoSession s){
  if(reject||session!=null)throw new IllegalStateException("attach rejected");
  session=s;
 }
}
