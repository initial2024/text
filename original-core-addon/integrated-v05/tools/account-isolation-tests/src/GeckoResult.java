package org.mozilla.geckoview;
public final class GeckoResult {
 public Object response;
 public static GeckoResult fromValue(Object value){GeckoResult r=new GeckoResult();r.complete(value);return r;}
 public static GeckoResult deny(){return fromValue(Boolean.FALSE);}
 public void complete(Object r){if(response!=null)throw new AssertionError("double response");response=r;}
}
