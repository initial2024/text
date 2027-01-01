package app.omnipaws.browser;

import java.io.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Local manual observations. No website, credential, scheduled request or account selection. */
final class Ledger {
    private static final Set<String> ZONES = ZoneId.getAvailableZoneIds();
    private static final DateTimeFormatter DISPLAY =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm XXX", Locale.ROOT);
    enum State {
        AVAILABLE("有剩余"), UNKNOWN("余量未知"), EXPIRED("记录已过期"), EMPTY("已耗尽");
        final String label;
        State(String label) { this.label = label; }
    }
    static final class Quota {
        final String group, service, used, left, unit, label, zone;
        final long recorded, refresh;
        Quota(String group, String service, String used, String left, String unit, String label,
              String zone, long recorded, long refresh) {
            if (!Spaces.validCategory(group) || recorded <= 0 ||
                    (refresh != 0 && (refresh <= recorded || refresh-recorded > 72 * 3600000L)))
                throw new IllegalArgumentException("刷新时间须在记录后 72 小时内");
            if (!ZONES.contains(zone) && !"UTC".equals(zone))
                throw new IllegalArgumentException("请选择有效时区");
            this.group = group;
            this.service = text(service, 24);
            this.unit = text(unit, 12);
            this.label = text(label, 24);
            this.used = amount(used);
            this.left = amount(left);
            if (this.service.isEmpty() || this.unit.isEmpty())
                throw new IllegalArgumentException("请填写服务与单位");
            if (this.used.isEmpty() && this.left.isEmpty() && this.label.isEmpty())
                throw new IllegalArgumentException("请填写用量、余量或状态");
            this.zone = zone;
            this.recorded = recorded;
            this.refresh = refresh;
        }
        private static String amount(String raw) {
            String value = text(raw, 14);
            if (value.isEmpty()) return "";
            if (!value.matches("[0-9]{1,9}(\\.[0-9]{1,4})?"))
                throw new IllegalArgumentException("额度请用非负数，最多 9 位整数、4 位小数");
            return new java.math.BigDecimal(value).stripTrailingZeros().toPlainString();
        }
        State state(long now) {
            if (now < recorded) return State.UNKNOWN;
            if (refresh != 0 && now >= refresh) return State.EXPIRED;
            if (left.isEmpty()) return State.UNKNOWN;
            return left.equals("0") ? State.EMPTY : State.AVAILABLE;
        }
        private String at(long millis) {
            return DISPLAY.format(Instant.ofEpochMilli(millis).atZone(ZoneId.of(zone)));
        }
        String summary(long now) {
            String remaining = left.isEmpty() ? "未知" : left;
            String when = refresh == 0 ? "未设，手动更新" : at(refresh);
            if (refresh > now && now >= recorded) when += "（约 " + ((refresh-now+59999)/60000) + " 分钟后）";
            return service + " · " + state(now).label + (label.isEmpty() ? "" : " · " + label) +
                    "\n登记时已用 " + (used.isEmpty() ? "未知" : used) + "，剩余 " + remaining + " " + unit +
                    "\n记录 " + at(recorded) + "\n刷新 " + when + "\n" + zone;
        }
    }

    static long refreshTime(String raw, String zone, long now) {
        String s = raw.trim();
        if (s.isEmpty()) return 0;
        if (s.matches("[0-9]{1,2}")) {
            int hours = Integer.parseInt(s);
            if (hours < 1 || hours > 72) throw new IllegalArgumentException("请输入 1 至 72 小时");
            return Math.addExact(now, hours * 3600000L);
        }
        try {
            LocalDateTime input = LocalDateTime.parse(s, LocalTools.INPUT);
            List<ZoneOffset> offsets = ZoneId.of(zone).getRules().getValidOffsets(input);
            if (offsets.size() != 1)
                throw new IllegalArgumentException("当地时间不存在或有两个对应时刻，请换用 UTC 或输入小时数");
            return input.toInstant(offsets.get(0)).toEpochMilli();
        } catch (DateTimeException invalid) {
            throw new IllegalArgumentException("请填小时数，或年-月-日 时:分");
        }
    }

    private static String text(String value, int max) {
        if (value == null || value.length() > max || value.codePoints().anyMatch(c ->
                Character.isISOControl(c) || Character.getType(c) == Character.FORMAT ||
                Character.getType(c) == Character.SURROGATE || c == 0x2028 || c == 0x2029))
            throw new IllegalArgumentException("请检查长度及特殊字符");
        return value.trim();
    }

    final Spaces.Card card;
    final String tags, note;
    private final List<Quota> all;
    private Ledger(Spaces.Card card, String tags, String note, List<Quota> all) {
        this.card = card;
        this.tags = text(tags, 67);
        this.note = text(note, 140);
        Set<String> seen = new HashSet<>();
        if (!this.tags.isEmpty()) for (String tag : this.tags.split("[,，]", -1)) {
            String clean = text(tag.trim(), 16);
            if (clean.isEmpty() || !seen.add(clean.toLowerCase(Locale.ROOT)) || seen.size() > 4)
                throw new IllegalArgumentException("最多 4 个不重复的标签，每个 16 字");
        }
        if (all.size() > 24) throw new IllegalArgumentException("每个空间最多 24 项，请编辑已有服务");
        for (int i=0; i<all.size(); i++) for (int j=0; j<i; j++) {
            Quota a = all.get(i), b = all.get(j);
            if (a.group.equals(b.group) && a.service.equalsIgnoreCase(b.service))
                throw new IllegalArgumentException("服务已登记，请编辑原记录");
        }
        this.all = Collections.unmodifiableList(all);
    }

    static Ledger read(Spaces.Card card) throws IOException {
        byte[] bytes = card.contents();
        List<Quota> all = new ArrayList<>();
        if (bytes.length == 0) return new Ledger(card, "", "", all);
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != 0x4c454401 || !in.readUTF().equals(card.entry.id))
                throw new IOException("wrong ledger");
            String tags = in.readUTF(), note = in.readUTF();
            int n = in.readUnsignedByte();
            if (n > 24) throw new IOException("too many records");
            for (int i=0; i<n; i++) all.add(new Quota(in.readUTF(), in.readUTF(), in.readUTF(),
                    in.readUTF(), in.readUTF(), in.readUTF(), in.readUTF(), in.readLong(), in.readLong()));
            if (in.read() != -1) throw new IOException("trailing data");
            return new Ledger(card, tags, note, all);
        } catch (IllegalArgumentException invalid) { throw new IOException("invalid ledger", invalid); }
    }
    List<Quota> rows() {
        List<Quota> values = new ArrayList<>();
        for (Quota q : all) if (q.group.equals(card.group)) values.add(q);
        return values;
    }
    Ledger profile(String tags, String note) {
        return new Ledger(card, tags, note, all);
    }
    Ledger edit(Quota old, Quota value) {
        List<Quota> rows = new ArrayList<>(all);
        if ((value == null && old == null) ||
                (old != null && (!old.group.equals(card.group) || !rows.contains(old))) ||
                (value != null && (!value.group.equals(card.group) ||
                        (old != null && !value.service.equals(old.service)))))
            throw new IllegalArgumentException("服务或空间已更改");
        if (old == null) rows.add(value);
        else if (value == null) rows.remove(old);
        else rows.set(rows.indexOf(old), value);
        return new Ledger(card, tags, note, rows);
    }
    void commit(Spaces registry) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(0x4c454401);
            out.writeUTF(card.entry.id);
            out.writeUTF(tags);
            out.writeUTF(note);
            out.writeByte(all.size());
            for (Quota q : all) {
                for (String s : new String[]{q.group,q.service,q.used,q.left,q.unit,q.label,q.zone})
                    out.writeUTF(s);
                out.writeLong(q.recorded);
                out.writeLong(q.refresh);
            }
        }
        registry.saveCard(card, bytes.toByteArray());
    }

    // Called once per registry refresh; searching/expanding the lobby never does disk I/O.
    static List<PlatformGroup.Display> lobbySnapshot(List<Spaces.Card> cards) {
        List<PlatformGroup.Display> result = new ArrayList<>();
        for (Spaces.Card c : cards) {
            if (c.hidden) continue;
            long[] windows = new long[0];
            if (c.group != null) try {
                List<Quota> rows = read(c).rows();
                windows = new long[rows.size() * 2];
                int i = 0;
                for (Quota q : rows) if (q.state(q.recorded) == State.AVAILABLE) {
                    windows[i++] = q.recorded;
                    windows[i++] = q.refresh;
                }
                windows = Arrays.copyOf(windows, i);
            } catch (IOException invalidLedger) {
                // A malformed optional payload is never proof of available quota.
            }
            result.add(new PlatformGroup.Display(c.entry, PlatformGroup.parse(c.group), windows));
        }
        return Collections.unmodifiableList(result);
    }
    // The caller already filtered one platform and search query. Stable sort by status only.
    static void prioritizeLobbyGroup(List<PlatformGroup.Display> rows, long now) {
        rows.sort(Comparator.comparingInt(row -> row.hasRecordedBalance(now) ? 0 : 1));
    }

    static final class Row {
        final Ledger book;
        final Quota quota;
        Row(Ledger book, Quota quota) { this.book = book; this.quota = quota; }
    }
    static List<Row> ordered(List<Ledger> books, boolean availableFirst, long now) {
        List<Row> rows = new ArrayList<>();
        for (Ledger book : books) for (Quota q : book.rows()) rows.add(new Row(book,q));
        // Stable partition into states. Magnitudes and units never affect order.
        if (availableFirst) rows.sort(Comparator.comparingInt(r -> r.quota.state(now).ordinal()));
        return rows;
    }
}
