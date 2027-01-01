package app.omnipaws.browser;

import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.WindowManager;
import android.view.Gravity;
import android.widget.*;
import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Local-only native lobby. Uses the same audited data models as the separate WebView app,
 * but only receives this independent Gecko application's Spaces directory and explicit entry callback.
 * No webpage addresses, auto-login, credential access, or network operations.
 */
final class GeckoLobby {
    private final Ui ui;
    private final Spaces spaces;
    private final GeckoHomePage homes;
    private final GeckoLobbyGate gate;
    private final BooleanSupplier mayBrowse;
    private final Consumer<Spaces.Entry> enter;
    private final LedgerPanel ledger;
    private final EnumSet<PlatformGroup> expanded = EnumSet.noneOf(PlatformGroup.class);
    private final EditText search;
    private final TextView count;
    private final LinearLayout groups;
    private boolean unknownExpanded, loaded;
    private int registered;
    private List<PlatformGroup.Display> entries = Collections.emptyList();
    private AlertDialog shown;
    private EditText draft;

    GeckoLobby(Ui ui, Spaces spaces, LinearLayout cards, GeckoHomePage homes, BooleanSupplier ready,
               BooleanSupplier mayBrowse, Consumer<Spaces.Entry> enter) {
        this.ui = ui; this.spaces = spaces; this.enter = enter; this.homes=homes;
        this.gate = new GeckoLobbyGate(ready);
        this.mayBrowse = mayBrowse;
        ledger = new LedgerPanel(ui, spaces, this::refresh);
        search = ui.field("搜索平台 / 账号名称");
        search.setSingleLine(true);
        search.setContentDescription("仅筛选本机分类和账号别名");
        ui.add(cards, search, 12);
        count = ui.text("", 13, ui.teal, true);
        ui.add(cards, count, 8);
        LinearLayout shortcuts = ui.box(true, 0);
        ui.share(shortcuts, ui.button("额度与登记", false, v -> { if (action()) ledger.dashboard(); }), 0);
        ui.share(shortcuts, ui.button("已归档", false, v -> { if (action()) ledger.archiveList(); }), 8);
        ui.add(cards, shortcuts, 8);
        ui.add(cards, ui.button("刷新本机登记", false, v -> { if (action()) refresh(); }), 6);
        groups = ui.box(false, 0);
        ui.add(cards, groups, 6);
        ui.add(cards, ui.text("分类和额度仅为手工本机记录。显示、排序在打开大厅、搜索或刷新时重新计算。不会登录、查询服务或自动切换账号。", 13, ui.muted, false), 10);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int c, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int c) {
                if (loaded && gate.canAct()) renderGroups();
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        ledger.resume();
        refresh();
    }
    // A successful explicit route choice changes only presentation. Preserve search and open groups.
    void connectionChanged() {
        if (loaded && gate.canAct()) renderGroups();
    }
    private boolean action() { return gate.canAct() && ui.a.hasWindowFocus(); }
    private boolean rowAction(Object presentation) {
        return action() && loaded && gate.ownsRows(presentation);
    }
    void close() {
        gate.close(); // revoke old row/dialog callbacks first
        ledger.pause(); // existing panel disables commits before dismiss
        closeDialog(shown);
        loaded = false;
        entries = Collections.emptyList();
        search.getText().clear();
    }
    private void refresh() {
        if (!gate.live()) return;
        gate.invalidateRows();
        try {
            List<Spaces.Card> list = spaces.cards();
            registered = list.size();
            entries = Ledger.lobbySnapshot(list);
            loaded = true;
            renderGroups();
        } catch (IOException | RuntimeException failure) {
            loaded = false; entries = Collections.emptyList();
            count.setText("登记资料不可用");
            groups.removeAllViews();
            ui.add(groups, ui.text("已停止显示可进入的空间，原资料保留。", 16, ui.ink, true), 8);
        }
    }
    private void renderGroups() {
        if (!gate.canAct() || !loaded) return;
        Object presentation = gate.publishRows();
        if (presentation == null) return;
        groups.removeAllViews();
        String query = search.getText().toString().trim();
        count.setText("登记空间 " + registered + " / " + Spaces.LIMIT + "（含归档）");
        boolean shownGroup = false;
        long now = System.currentTimeMillis();
        for (PlatformGroup group : PlatformGroup.values()) shownGroup |= addGroup(group, query, now, presentation);
        shownGroup |= addGroup(null, query, now, presentation);
        if (!shownGroup) ui.add(groups, ui.text("没有匹配的本机平台或账号。", 14, ui.muted, false), 10);
    }
    private boolean addGroup(PlatformGroup category, String query, long now, Object presentation) {
        List<PlatformGroup.Display> rows = new ArrayList<>();
        int total = 0;
        for (PlatformGroup.Display row : entries) if (row.group == category) {
            total++;
            if (PlatformGroup.matches(category, row.entry, query)) rows.add(row);
        }
        boolean searching = !query.isEmpty();
        if (category == null && total == 0) return false;
        if (searching && rows.isEmpty() && !PlatformGroup.matchesCategory(category, query)) return false;
        boolean opened = searching || (category == null ? unknownExpanded : expanded.contains(category));
        LinearLayout box = ui.box(false, 8);
        box.setBackground(ui.shape(ui.surface, 14));
        if (searching) ui.add(box, ui.text(PlatformGroup.label(category) + " · " + rows.size() + " / " + total, 15, ui.teal, true), 0);
        else {
            Button toggle = ui.button((opened ? "▾ " : "▸ ") + PlatformGroup.label(category) + "   " + total, false, v -> {
                if (!rowAction(presentation)) return;
                if (category == null) unknownExpanded = !opened;
                else if (opened) expanded.remove(category); else expanded.add(category);
                renderGroups();
            });
            toggle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            toggle.setPadding(ui.dp(12),ui.dp(6),ui.dp(12),ui.dp(6));
            ui.add(box, toggle, 0);
        }
        if (opened) {
            if (category == null) ui.add(box, ui.text("分类记录不可用；可手动修复分类，不改变原身份。", 13, ui.muted, false), 6);
            if (GeckoHomePage.fixed(category)!=null && !searching) {
                boolean enabled=homes.enabled(category);
                ui.add(box,ui.button("进入时打开平台官网："+(enabled?"开启":"关闭"),false,v -> {
                    if(rowAction(presentation)) askHomePreference(category,enabled);
                }),6);
            }
            Ledger.prioritizeLobbyGroup(rows, now);
            for (PlatformGroup.Display row : rows) addSpace(box, row, now, presentation);
            if (rows.isEmpty()) ui.add(box, ui.text("没有匹配的本机空间", 13, ui.muted, false), 7);
            if (category != null && registered < Spaces.LIMIT && !searching)
                ui.add(box, ui.button("＋ 新建" + PlatformGroup.label(category) + "空间", true, v -> { if (rowAction(presentation)) create(category); }), 8);
        }
        ui.add(groups, box, 6); return true;
    }
    private void addSpace(LinearLayout group, PlatformGroup.Display row, long now, Object presentation) {
        LinearLayout card = ui.box(false, 10);
        card.setBackground(ui.shape(ui.bg, 14));
        ui.add(card, ui.text("账号 " + row.entry.slot + " · " + row.entry.name +
                (row.hasRecordedBalance(now) ? " · 手动登记有余量" : ""), 16, ui.ink, true), 0);
        LinearLayout actions = ui.box(true, 0);
        Button open = ui.button(GeckoEntryState.button(mayBrowse.getAsBoolean()), true, v -> {
            GeckoEntryState.Choice choice = GeckoEntryState.row(loaded && gate.ownsRows(presentation),
                    ui.a.hasWindowFocus(), mayBrowse.getAsBoolean());
            if (choice == GeckoEntryState.Choice.ENTER || choice == GeckoEntryState.Choice.CONFIRM)
                enter.accept(row.entry); // host still checks the actual route permit
            else ui.notice(choice.message);
        });
        open.setContentDescription(GeckoEntryState.button(mayBrowse.getAsBoolean()) + row.label());
        ui.share(actions, open, 0);
        ui.share(actions, ui.button("管理…", false, v -> { if (rowAction(presentation)) manage(row); }), 7);
        ui.add(card, actions, 6); ui.add(group, card, 8);
    }
    private boolean dialog(AlertDialog d, LinearLayout body) {
        if (!gate.open(d)) return false;
        shown = d;
        if (body != null) ui.protect(d, body);
        else if (d.getWindow() != null) d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.setOnDismissListener(v -> closeDialog(d));
        d.show();
        return true;
    }
    private void closeDialog(AlertDialog d) {
        if (d == null || shown != d) return;
        gate.dismiss(d); shown = null;
        if (draft != null) draft.getText().clear();
        draft = null;
        d.setOnDismissListener(null); d.dismiss();
    }
    private boolean owns(AlertDialog d) { return shown == d && d != null && d.isShowing() && gate.owns(d); }
    private void form(PlatformGroup group, Spaces.Entry entry, boolean transferred) {
        if (!loaded || !gate.canAct() || (!transferred && !ui.a.hasWindowFocus())) return;
        LinearLayout body = ui.box(false, 18);
        EditText field = ui.field(entry == null ? "留空自动命名 / 自定义别名" : "本机别名");
        field.setSingleLine(true);
        if (entry != null) field.setText(entry.name);
        ui.add(body, field, 0);
        ui.add(body, ui.text(entry == null ? "留空按全局可用编号命名；新空间不自动进入网页。" :
                "只更改本机显示名称，不更改账号编号、存储路径或登录。", 13, ui.muted, false), 8);
        AlertDialog d = new AlertDialog.Builder(ui.a).setTitle(entry == null ? "新建 · " + group.label : "编辑账号 " + entry.slot)
                .setView(body).setNegativeButton("取消", null).setPositiveButton(entry == null ? "创建" : "保存", null).create();
        if (!dialog(d, body)) return;
        draft = field;
        Button yes = d.getButton(AlertDialog.BUTTON_POSITIVE);
        yes.setFilterTouchesWhenObscured(true);
        yes.setOnClickListener(v -> {
            if (!owns(d)) return;
            try {
                String name = field.getText().toString();
                if (entry != null) spaces.rename(entry, name);
                else {
                    if (name.trim().isEmpty()) spaces.createDefault(group.id); else spaces.create(name, group.id);
                    expanded.add(group);
                }
                closeDialog(d); refresh();
            } catch (IllegalArgumentException bad) { field.setError("请输入不重复的名称，最多24字符"); }
            catch (IOException | RuntimeException failure) {
                closeDialog(d); ui.notice("未能确认保存，请重新检查本机登记"); refresh();
            }
        });
    }
    private void askHomePreference(PlatformGroup group,boolean old) {
        if(!action() || GeckoHomePage.fixed(group)==null) return;
        if(homes.enabled(group)!=old){refresh();return;}
        AlertDialog d=new AlertDialog.Builder(ui.a)
                .setTitle((old?"关闭":"开启")+" · "+group.label+" 进入时打开官网")
                .setMessage(old ? "之后进入该分类的空间时不自动前往官网。仍可在空间中手动打开。" :
                        "之后仅在你手动进入此分类的空间、明确允许普通连接并且浏览器已就绪后，打开该平台原固定 HTTPS 官网一次。不登录、不自动切换、不另行选择网址。其它分类不改变。")
                .setNegativeButton("取消",null).setPositiveButton(old?"确认关闭":"确认开启",null).create();
        if(!dialog(d,null))return;
        Button yes=d.getButton(AlertDialog.BUTTON_POSITIVE);yes.setFilterTouchesWhenObscured(true);
        yes.setOnClickListener(v -> {
            if(!owns(d))return;
            boolean saved=homes.set(group,old,!old);
            closeDialog(d);
            ui.notice(saved?"已保存此分类的首页偏好":"未能确认保存，当前不自动打开官网");
            refresh();
        });
    }

    private void create(PlatformGroup group) { form(group, null, false); }
    private void manage(PlatformGroup.Display row) {
        if (!loaded || !action()) return;
        AlertDialog d = new AlertDialog.Builder(ui.a).setTitle(row.label())
                .setItems(new String[]{"编辑本机名称", "更改平台分类", "额度、标签与备注", "归档此空间（可恢复）"}, (view, pos) -> {
                    AlertDialog previous = (AlertDialog)view;
                    if (!owns(previous)) return;
                    closeDialog(previous);
                    // This explicit click is already owned by the prior dialog. Complete the
                    // handoff synchronously; do not wait for a stale posted callback or require
                    // Android to deliver the underlying window-focus event first.
                    if (!gate.canAct() || !loaded) return;
                    if (pos == 0) form(row.group, row.entry, true);
                    else if (pos == 1) categorize(row);
                    else if (pos == 2 || pos == 3) ledger.manage(row, pos == 3);
                }).setNegativeButton("取消", null).create();
        dialog(d, null);
    }
    private void categorize(PlatformGroup.Display row) {
        if (!loaded || !gate.canAct()) return;
        PlatformGroup[] options = PlatformGroup.values();
        String[] labels = new String[options.length];
        for (int i = 0; i < options.length; i++) labels[i] = options[i].label;
        AlertDialog d = new AlertDialog.Builder(ui.a).setTitle("更改本机分类 · 不改变登录").setItems(labels, (view, i) -> {
            AlertDialog current = (AlertDialog)view;
            if (!owns(current)) return;
            try {
                spaces.categorize(row.entry, row.group == null ? null : row.group.id, options[i].id);
                expanded.add(options[i]);
            } catch (IOException | RuntimeException failure) { ui.notice("未能确认分类写入，请重新检查"); }
            closeDialog(current); refresh();
        }).setNegativeButton("取消", null).create();
        dialog(d, null);
    }
}
