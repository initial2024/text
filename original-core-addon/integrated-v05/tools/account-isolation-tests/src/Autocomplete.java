package org.mozilla.geckoview;
public final class Autocomplete {
 public static final class LoginEntry {}
 public static final class Address {}
 public static final class CreditCard {}
 public interface StorageDelegate {
  GeckoResult onLoginFetch(String domain);
  GeckoResult onAddressFetch();
  GeckoResult onCreditCardFetch();
 }
}
