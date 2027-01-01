package app.omnipaws.browser;

import java.io.IOException;
import java.util.*;

/** A local presentation category and optional manual HTTPS homepage; never an account credential. */
enum PlatformGroup {
    DEEPSEEK("deepseek", "DeepSeek", "https://chat.deepseek.com/"),
    GLM("glm", "GLM / 智谱清言", "https://chatglm.cn/"),
    CHATGPT("chatgpt", "ChatGPT", "https://chatgpt.com/"),
    GROK("grok", "Grok", "https://grok.com/"),
    CLAUDE("claude", "Claude", "https://claude.ai/"),
    GENERAL("general", "通用 / 自定义", null);

    final String id, label, home;
    PlatformGroup(String id, String label, String home) {
        this.id = id;
        this.label = label;
        this.home = home;
    }
    static PlatformGroup parse(String id) {
        for (PlatformGroup p : values()) if (p.id.equals(id)) return p;
        return null;
    }
    static String label(PlatformGroup group) {
        return group == null ? "分类未确认" : group.label;
    }
    private static String filter(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
    static boolean matchesCategory(PlatformGroup group, String query) {
        String q = filter(query);
        return filter(label(group)).contains(q) ||
                (group != null && group.id.contains(q));
    }
    static boolean matches(PlatformGroup group, Spaces.Entry entry, String query) {
        String q = filter(query);
        return matchesCategory(group, q) || filter(entry.name).contains(q) ||
                ("账号 " + entry.slot).contains(q) || ("账号" + entry.slot).contains(q);
    }

    static final class Display {
        final Spaces.Entry entry;
        // null means damaged or unreadable category, not an unclassified space.
        final PlatformGroup group;
        // Only timestamp pairs from locally recorded positive balances. Never retain notes or units here.
        private final long[] positiveWindows;
        Display(Spaces.Entry entry, PlatformGroup group) { this(entry, group, new long[0]); }
        Display(Spaces.Entry entry, PlatformGroup group, long[] positive) {
            this.entry = entry; this.group = group; positiveWindows = positive.clone();
        }
        boolean hasRecordedBalance(long now) {
            for (int i = 0; i < positiveWindows.length; i += 2) {
                long from = positiveWindows[i], until = positiveWindows[i + 1];
                if (now >= from && (until == 0 || now < until)) return true;
            }
            return false;
        }
        String label() { return PlatformGroup.label(group) + " · 账号 " + entry.slot + " · " + entry.name; }
    }

    static List<Display> displays(Spaces registry) throws IOException {
        List<Display> rows = new ArrayList<>();
        for (Map.Entry<Spaces.Entry, String> value : registry.categories().entrySet())
            rows.add(new Display(value.getKey(), parse(value.getValue())));
        return Collections.unmodifiableList(rows);
    }
}
