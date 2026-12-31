package org.json;
import java.util.HashMap;
/** Deliberately narrow synthetic JSON boundary. Does not parse untrusted input. */
public class JSONObject {
 private final HashMap<String,Object> m=new HashMap<>();
 public JSONObject(){}
 public JSONObject(String raw){if(!"SYNTHETIC_RESPONSE".equals(raw))throw new AssertionError("unexpected fake payload");put("choices",new JSONArray().put(new JSONObject().put("message",new JSONObject().put("content","synthetic-response"))));}
 public JSONObject put(String k,Object v){m.put(k,v);return this;}
 public boolean optBoolean(String k,boolean d){return m.get(k) instanceof Boolean?(Boolean)m.get(k):d;}
 public JSONArray optJSONArray(String k){return m.get(k) instanceof JSONArray?(JSONArray)m.get(k):null;}
 public JSONObject optJSONObject(String k){return m.get(k) instanceof JSONObject?(JSONObject)m.get(k):null;}
 public String optString(String k,String d){return m.get(k) instanceof String?(String)m.get(k):d;}
 @Override public String toString(){return "SYNTHETIC_REQUEST";}
}
