package org.mozilla.geckoview;
public final class GeckoResult {
 public Object response;
 public void complete(Object r){if(response!=null)throw new AssertionError("double response");response=r;}
}
