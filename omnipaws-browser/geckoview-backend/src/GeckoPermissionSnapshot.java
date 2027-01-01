package app.omnipaws.browser;

import java.util.*;

/** Read-only projection of content permissions reportedly stored by the pinned Gecko runtime.
 * Never grants/revokes rights, infers requester from address UI, or returns cross-context data.
 */
final class GeckoPermissionSnapshot {
    enum Kind {
        LOCATION("网页定位"), NOTIFICATION("通知"), STORAGE("持久化存储"), XR("XR"),
        AUTOPLAY_QUIET("无声自动播放"), AUTOPLAY_SOUND("有声自动播放"), MEDIA_KEYS("媒体密钥系统"),
        TRACKING("跟踪保护相关"), STORAGE_ACCESS("存储访问"),
        LOCAL_DEVICE("本机设备访问"), LOCAL_NETWORK("本地网络访问");
        final String label;
        Kind(String label){this.label=label;}
    }
    enum Value {
        ASK("询问"), DENY("拒绝"), ALLOW("允许（引擎报告）");
        final String label;
        Value(String label){this.label=label;}
    }
    static final class Ticket {
        final Object binding,session;
        final long generation;
        final String uri,origin,contextId;
        Ticket(Object binding,Object session,long generation,String uri,String contextId) {
            this.binding=Objects.requireNonNull(binding);this.session=Objects.requireNonNull(session);
            this.generation=generation;this.uri=uri;this.origin=WebPolicy.origin(uri);this.contextId=contextId;
            if (origin==null || contextId==null || contextId.isEmpty() || generation<0)
                throw new IllegalArgumentException("invalid permission query scope");
        }
    }
    static final class Raw {
        final String uri,contextId,thirdPartyOrigin;
        final boolean privateMode;
        final Kind kind;
        final Value value;
        Raw(String uri,String contextId,String thirdPartyOrigin,boolean privateMode,Kind kind,Value value) {
            this.uri=uri;this.contextId=contextId;this.thirdPartyOrigin=thirdPartyOrigin;
            this.privateMode=privateMode;this.kind=kind;this.value=value;
        }
    }
    static final class Entry {
        final Kind kind;
        final Value value;
        private Entry(Kind kind,Value value){this.kind=kind;this.value=value;}
    }
    final Ticket ticket;
    final List<Entry> entries; // null means failed or any record's scope could not be verified
    private GeckoPermissionSnapshot(Ticket ticket,List<Entry> entries) {
        this.ticket=ticket;this.entries=entries;
    }
    static GeckoPermissionSnapshot failed(Ticket ticket){return new GeckoPermissionSnapshot(ticket,null);}
    static GeckoPermissionSnapshot checked(Ticket ticket,List<Raw> rows) {
        if(ticket==null || rows==null || rows.size()>Kind.values().length) return failed(ticket);
        EnumSet<Kind> seen=EnumSet.noneOf(Kind.class);
        List<Entry> out=new ArrayList<>();
        for(Raw row:rows) {
            if(row==null || row.privateMode || row.thirdPartyOrigin!=null ||
                    !ticket.contextId.equals(row.contextId) ||
                    !ticket.origin.equals(WebPolicy.origin(row.uri)) ||
                    row.kind==null || row.value==null || !seen.add(row.kind))
                return failed(ticket); // reject whole snapshot, do not hide a possible boundary failure
            out.add(new Entry(row.kind,row.value));
        }
        out.sort(Comparator.comparing(e -> e.kind));
        return new GeckoPermissionSnapshot(ticket,Collections.unmodifiableList(out));
    }
}
