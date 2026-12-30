package com.omnigate.integrated;
import java.util.HashSet;

/**
 * A response id is reserved until its original native HTTP stream exits.
 * It deliberately spans WebSocket reconnect generations. No body, tool
 * output, auth token or prompt content is retained.
 */
final class RelayActiveRequestIds {
    private final HashSet<String> active=new HashSet<>();
    // Until release an ID occupies an active slot. Completed requests must
    // not evict its replay protection while this POST is still in flight.
    private final HashSet<String> dispatched=new HashSet<>();
    // Keep a short, bounded tombstone once delivery becomes uncertain.
    // No payloads or response data, and no automatic resubmission.
    private final java.util.LinkedHashMap<String,Long> recent=new java.util.LinkedHashMap<>();
    private static final long HOLD_NANOS=120_000_000_000L;
    synchronized void submitted(String id) {
        if(!active.contains(id))throw new IllegalStateException("relay_id_not_reserved");
        dispatched.add(id);
    }
    synchronized boolean reserve(String id) {
        if(id==null||id.trim().isEmpty()||id.length()>256)return false;
        if(active.contains(id))return false;
        Long prior=recent.get(id);
        if(prior!=null&&System.nanoTime()-prior<HOLD_NANOS)return false;
        recent.remove(id);
        // A bounded set: the separate RelayRequestLimiter caps active
        // native requests at six; this guard prevents same-id replays.
        return active.add(id);
    }
    synchronized void release(String id) {
        if(id==null||!active.remove(id)||!dispatched.remove(id))return;
        recent.put(id,System.nanoTime());
        if(recent.size()>512)recent.remove(recent.keySet().iterator().next());
    }
    synchronized int count(){return active.size();}
}
