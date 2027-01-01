package app.omnipaws.browser;

import android.app.AlertDialog;
import android.text.InputFilter;
import android.widget.*;
import java.io.IOException;
import java.time.*;
import java.util.*;

/** Home-only panel. No intent, web, clipboard, password or networking access. */
final class LedgerPanel {
    private final Ui ui;
    private final Spaces spaces;
    private final Runnable refresh;
    private boolean enabled, first = true;
    private AlertDialog shown;
    LedgerPanel(Ui ui, Spaces spaces, Runnable refresh) {
        this.ui = ui; this.spaces = spaces; this.refresh = refresh;
    }
    void resume() { enabled = true; }
    void pause() {
        enabled = false;
        if (shown != null) shown.dismiss();
        shown = null;
    }
    private boolean active(AlertDialog dialog) {
        return enabled && shown == dialog && dialog.isShowing() && !ui.a.isFinishing();
    }
    private interface Commit { void apply() throws IOException; }
    private AlertDialog panel(String title, LinearLayout body, String action, Commit save) {
        if (shown != null) shown.dismiss();
        ScrollView scroll = new ScrollView(ui.a);
        scroll.addView(body);
        AlertDialog.Builder builder = new AlertDialog.Builder(ui.a).setTitle(title).setView(scroll)
                .setNegativeButton(save == null ? "关闭" : "取消", null);
        if (save != null) builder.setPositiveButton(action, null);
        AlertDialog current = builder.create();
        ui.protect(current, body);
        current.setOnDismissListener(d -> { if (shown == d) shown = null; });
        shown = current;
        current.show();
        if (save != null) current.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!active(current)) return;
            try {
                save.apply();
                current.dismiss();
                refresh.run();
                ui.notice("已保存到本机");
            } catch (IllegalArgumentException bad) {
                ui.notice(bad.getMessage());
            } catch (IOException | RuntimeException stale) {
                current.dismiss();
                refresh.run();
                ui.notice("未能确认保存。请先关闭该空间网页并重新核对资料");
            }
        });
        return current;
    }
    private void text(LinearLayout body, String content) {
        ui.add(body, ui.text(content, 14, ui.ink, false), 8);
    }
    private EditText field(LinearLayout body, String name, String hint, String initial, int max) {
        text(body, name);
        EditText e = ui.field(hint);
        e.setSingleLine();
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        e.setText(initial);
        e.setContentDescription(name);
        ui.add(body, e, 4);
        return e;
    }
    private void button(LinearLayout box, String label, AlertDialog owner, Runnable open) {
        ui.add(box, ui.button(label, false, v -> { if (active(owner)) open.run(); }), 8);
    }
    private static String title(Spaces.Card c) {
        return new PlatformGroup.Display(c.entry, PlatformGroup.parse(c.group)).label();
    }
    private void failure() { ui.notice("登记资料不可用，未作修改"); }
    void manage(PlatformGroup.Display row, boolean archive) {
        if (!enabled) return;
        try {
            for (Spaces.Card c : spaces.cards()) if (c.entry.same(row.entry) && c.entry.name.equals(row.entry.name) &&
                    row.group == PlatformGroup.parse(c.group) && !c.hidden) {
                if (archive) confirm(c);
                else if (c.group == null) ui.notice("请先修复平台分类");
                else details(Ledger.read(c));
                return;
            }
            failure();
        } catch (IOException | RuntimeException e) { failure(); }
    }
    void archiveList() {
        if (!enabled) return;
        try {
            List<Spaces.Card> rows = spaces.cards();
            LinearLayout body = ui.box(false, 18);
            text(body, "归档只从列表隐藏，原编号和浏览资料保留，仍占名额。恢复后自行进入。");
            AlertDialog d = panel("已归档空间", body, null, null);
            int n = 0;
            for (Spaces.Card c : rows) if (c.hidden) {
                if (c.damaged()) text(body, title(c) + " · 登记损坏，原空间已保留，暂不能打开或恢复。");
                else button(body, "恢复 · " + title(c), d, () -> confirm(c));
                n++;
            }
            if (n == 0) text(body, "还没有归档空间。可在账号的「管理」中单独归档。");
        } catch (IOException | RuntimeException e) { failure(); }
    }
    private void confirm(Spaces.Card c) {
        LinearLayout body = ui.box(false, 18);
        text(body, title(c));
        text(body, c.hidden ? "恢复到原来的列表与编号，不会自动打开网页。" :
                "仅从主页和切换列表隐藏这一个空间，不删除账号、登录、文件或登记。仍占一个名额，可从「已归档」恢复。请先关闭该空间的网页。");
        panel(c.hidden ? "确认恢复此空间？" : "确认归档此空间？", body, c.hidden ? "恢复" : "仅归档",
                () -> spaces.archive(c, !c.hidden));
    }
    void dashboard() {
        if (!enabled) return;
        List<Ledger> books = new ArrayList<>();
        boolean incomplete = false;
        try {
            for (Spaces.Card c : spaces.cards()) if (!c.hidden && c.group != null) {
                try { books.add(Ledger.read(c)); } catch (IOException invalid) { incomplete = true; }
            } else if (c.damaged() || c.group == null) incomplete = true;
        } catch (IOException | RuntimeException bad) { failure(); return; }
        LinearLayout body = ui.box(false, 18);
        text(body, "仅手动登记，按当前分类分开显示。刷新时间到达后标为过期，不推算新额度。");
        if (incomplete) text(body, "部分登记或分类不可用。请在主页和已归档列表核对。");
        CheckBox sort = new CheckBox(ui.a);
        sort.setText("有剩余额度的优先");
        sort.setChecked(first);
        ui.add(body, sort, 6);
        LinearLayout list = ui.box(false, 0);
        ui.add(body, list, 0);
        AlertDialog d = panel("额度与登记", body, null, null);
        Runnable render = () -> {
            if (!active(d)) return;
            long now = System.currentTimeMillis();
            list.removeAllViews();
            text(list, "查询时刻 · " + LocalTools.INPUT.format(LocalDateTime.now()) + "（手机）");
            List<Ledger.Row> rows = Ledger.ordered(books, first, now);
            if (rows.isEmpty()) text(list, "暂无记录，请选择下方空间登记。");
            for (Ledger.Row r : rows)
                button(list, title(r.book.card) + "\n" + r.quota.summary(now), d, () -> details(r.book));
            text(list, "按空间查询或新增");
            for (Ledger book : books)
                button(list, title(book.card) + (book.tags.isEmpty() ? "" : "\n" + book.tags), d, () -> details(book));
        };
        sort.setOnCheckedChangeListener((v, checked) -> {
            if (active(d)) { first = checked; render.run(); }
        });
        render.run();
        if (books.isEmpty()) text(body, "请先创建空间或检查平台分类。");
        else button(body, "重新读取记录与时间", d, this::dashboard);
    }
    private void details(Ledger book) {
        LinearLayout body = ui.box(false, 18);
        text(body, "标签和备注跟随空间。额度单独绑定当前分类与服务，改变分类后切回原分类可查看。");
        if (!book.tags.isEmpty()) text(body, "标签 · " + book.tags);
        if (!book.note.isEmpty()) text(body, "备注 · " + book.note);
        AlertDialog d = panel(title(book.card), body, null, null);
        button(body, "编辑标签和备注", d, () -> profile(book));
        button(body, "＋ 登记服务额度", d, () -> edit(book, null));
        long now = System.currentTimeMillis();
        for (Ledger.Quota q : book.rows()) button(body, q.summary(now) + "\n编辑", d, () -> edit(book, q));
    }
    private void profile(Ledger book) {
        LinearLayout body = ui.box(false, 18);
        text(body, "仅本机保存。不要填入密码、验证码或密钥。");
        EditText tags = field(body, "标签 · 最多 4 个，每个 16 字", "用逗号分隔", book.tags, 67);
        EditText note = field(body, "备注", "最多 140 字", book.note, 140);
        panel(title(book.card), body, "保存", () ->
                book.profile(tags.getText().toString(), note.getText().toString()).commit(spaces));
    }
    private void edit(Ledger book, Ledger.Quota old) {
        boolean add = old == null;
        LinearLayout body = ui.box(false, 18);
        text(body, "手动登记，不查询服务。保存将以现在为记录时间。余量 0 表示耗尽，留空表示未知。");
        EditText service = field(body, "服务 / 方案", "同一分类的服务名不可重复",
                add ? "" : old.service, 24);
        service.setEnabled(add);
        EditText used = field(body, "已用", "可留空", add ? "" : old.used, 14);
        EditText left = field(body, "剩余", "可留空", add ? "" : old.left, 14);
        EditText unit = field(body, "单位", "例如 次、%、小时", add ? "次" : old.unit, 12);
        EditText label = field(body, "状态备注", "例如 等待恢复", add ? "" : old.label, 24);
        List<String> zones = new ArrayList<>(ZoneId.getAvailableZoneIds());
        if (!zones.contains("UTC")) zones.add("UTC");
        Collections.sort(zones);
        String device = ZoneId.systemDefault().getId();
        String initial = add ? device : old.zone;
        if (!zones.contains(initial)) initial = "UTC";
        text(body, "刷新时间的显示和输入时区 · 手机为 " + device);
        Spinner zone = new Spinner(ui.a);
        zone.setContentDescription("额度记录时区");
        zone.setAdapter(new ArrayAdapter<>(ui.a, android.R.layout.simple_spinner_dropdown_item, zones));
        zone.setSelection(zones.indexOf(initial));
        ui.add(body, zone, 6);
        EditText refreshAt = field(body, "刷新 · 1 至 72 小时，或年-月-日 时:分", "留空表示手动更新", "", 16);
        boolean hasTime = !add && old.refresh != 0;
        CheckBox preserve = new CheckBox(ui.a);
        if (!add && old.state(System.currentTimeMillis()) == Ledger.State.EXPIRED) {
            used.setText("");
            left.setText("");
            label.setText("");
            text(body, "旧记录已过期。请按实际情况重新登记，不会沿用旧额度。");
        }
        if (hasTime) {
            text(body, old.summary(System.currentTimeMillis()));
            preserve.setText("保留原刷新时刻（未过期时）");
            preserve.setChecked(old.refresh > System.currentTimeMillis());
            ui.add(body, preserve, 6);
            refreshAt.setEnabled(!preserve.isChecked());
            preserve.setOnCheckedChangeListener((v, checked) -> refreshAt.setEnabled(!checked));
        }
        AlertDialog d = panel(title(book.card), body, "保存", () -> {
            long now = System.currentTimeMillis();
            String id = (String)zone.getSelectedItem();
            long at = preserve.isChecked() ? old.refresh :
                    Ledger.refreshTime(refreshAt.getText().toString(), id, now);
            Ledger.Quota record = new Ledger.Quota(book.card.group, service.getText().toString(),
                    used.getText().toString(), left.getText().toString(), unit.getText().toString(),
                    label.getText().toString(), id, now, at);
            book.edit(old, record).commit(spaces);
        });
        LinearLayout presets = ui.box(true, 0);
        for (int hours : new int[]{1,3,5,12,24})
            ui.share(presets, ui.button(hours + "h", false, v -> {
                if (!active(d)) return;
                preserve.setChecked(false);
                refreshAt.setText(String.format(Locale.ROOT, "%d", hours));
            }), 2);
        ui.add(body, presets, 8);
        if (!add) button(body, "清除这项手动登记…", d, () -> {
            LinearLayout ask = ui.box(false, 18);
            text(ask, title(book.card) + "\n" + old.summary(System.currentTimeMillis()));
            text(ask, "只移除此服务的一条手动登记，无法撤销。不会更改网页、登录或其他登记。");
            panel("清除这条记录？", ask, "清除", () -> book.edit(old, null).commit(spaces));
        });
    }
}
