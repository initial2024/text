package app.omnipaws.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

/** Launcher does not accept deep links, credentials or a caller-selected process. */
public final class HomeActivity extends Activity {
    private Ui ui;
    private LinearLayout groups;
    private EditText search;
    private TextView count;
    private Spaces spaces;
    private LedgerPanel ledger;
    private int registered;
    private List<PlatformGroup.Display> entries = Collections.emptyList();
    private final EnumSet<PlatformGroup> expanded = EnumSet.noneOf(PlatformGroup.class);
    private boolean unknownExpanded, launching, loaded;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        spaces = ((PawsApp)getApplication()).registry();
        ledger = new LedgerPanel(ui, spaces, this::refresh);
        LinearLayout root = ui.box(false, 0);
        ui.secure(root);
        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout cards = ui.box(false, 16);
        scroll.addView(cards);
        LinearLayout brand = ui.box(true, 0);
        ImageView paw = new ImageView(this);
        paw.setImageResource(R.drawable.paw);
        brand.addView(paw, ui.dp(38), ui.dp(38));
        ui.share(brand, ui.text("OmniPaws", 20, ui.teal, true), 10);
        ui.add(cards, brand, 8);
        ui.add(cards, ui.text("平台与账号空间", 25, ui.ink, true), 16);
        ui.add(cards, ui.text("展开平台，创建独立空间。进入后才可手动打开平台官网或输入网址。", 14, ui.muted, false), 8);
        search = ui.field("搜索平台 / 账号名称");
        search.setSingleLine(true);
        search.setContentDescription("在本机筛选平台与账号名称，不搜索网络");
        ui.add(cards, search, 13);
        count = ui.text("", 13, ui.teal, true);
        ui.add(cards, count, 9);
        LinearLayout shortcuts = ui.box(true, 0);
        ui.share(shortcuts, ui.button("额度与登记", false, v -> ledger.dashboard()), 0);
        ui.share(shortcuts, ui.button("已归档", false, v -> ledger.archiveList()), 8);
        ui.add(cards, shortcuts, 8);
        groups = ui.box(false, 0);
        ui.add(cards, groups, 7);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int c, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int c) {
                if (loaded) renderGroups();
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        ui.add(cards, ui.button("扩展、工具与隐私说明", false, v -> new AlertDialog.Builder(this)
                .setTitle("进入空间后的工具")
                .setMessage("顶部账号可切换空间，旁边可添加本机邮箱备注、显示和复制。底部『工具』包含应用内小窗、系统快捷返回卡、下载空间、翻译、时区换算、网站权限、本站密码和暂停新请求。临时访客暂不支持。网页文件操作需手动确认。\n\n平台分类只是本机标签，与账号实际登录身份无关。此应用不读取旧版登录，卸载会丢失本机资料。仅打开 HTTPS 网页，使用系统网络和证书验证，未启用代理、VPN 或 API 网关。相机、麦克风和大致位置需每次确认，授权使用后离开前台会关闭该页。不同空间仍属同一应用，不能防御已被攻破的系统或应用。\n\n" + getString(R.string.extension_compatibility_note))
                .setPositiveButton("知道了", null).show()), 12);
        ui.add(cards, ui.text("空间与账号资料仅保存在本机。没有自动新建、登录、访问平台或切号。", 13, ui.muted, false), 12);
        // Do not open the keyboard on first launch; the search field is opt-in.
        root.setFocusableInTouchMode(true);
        root.requestFocus();
    }

    @Override protected void onResume() {
        super.onResume();
        launching = false;
        ledger.resume();
        refresh();
    }

    @Override protected void onPause() {
        ledger.pause();
        super.onPause();
    }

    private void refresh() {
        try {
            List<Spaces.Card> cards = spaces.cards();
            registered = cards.size();
            entries = Ledger.lobbySnapshot(cards);
            loaded = true;
            renderGroups();
        } catch (IOException | RuntimeException problem) {
            loaded = false;
            entries = Collections.emptyList();
            count.setText("登记文件不可用");
            groups.removeAllViews();
            ui.add(groups, ui.text("已停止打开空间，原数据保留。", 16, ui.ink, true), 8);
            ui.add(groups, ui.button("重新检查", true, v -> refresh()), 8);
        }
    }

    private void renderGroups() {
        groups.removeAllViews();
        String query = search.getText().toString().trim();
        count.setText(getString(R.string.platform_space_count, registered, Spaces.LIMIT));
        boolean shown = false;
        long now = System.currentTimeMillis();
        for (PlatformGroup group : PlatformGroup.values()) shown |= renderGroup(group, query, now);
        shown |= renderGroup(null, query, now);
        if (!shown) ui.add(groups, ui.text("没有匹配的本机平台或账号。", 14, ui.muted, false), 10);
    }

    private boolean renderGroup(PlatformGroup category, String query, long now) {
        List<PlatformGroup.Display> rows = new ArrayList<>();
        int total = 0;
        for (PlatformGroup.Display r : entries) if (r.group == category) {
            total++;
            if (PlatformGroup.matches(category, r.entry, query)) rows.add(r);
        }
        if (category == null && total == 0) return false;
        if (!query.isEmpty() && rows.isEmpty() && !PlatformGroup.matchesCategory(category, query)) return false;
        final boolean searching = !query.isEmpty();
        final boolean opened = searching || (category == null ? unknownExpanded : expanded.contains(category));
        LinearLayout box = ui.box(false, 8);
        box.setBackground(ui.shape(ui.surface, 14));
        if (searching) {
            ui.add(box, ui.text(PlatformGroup.label(category) + " · " + rows.size() + " / " + total, 15, ui.teal, true), 0);
        } else {
            Button toggle = ui.button((opened ? "▾ " : "▸ ") + PlatformGroup.label(category) + "   " + total,
                    false, v -> {
                        if (category == null) unknownExpanded = !opened;
                        else if (opened) expanded.remove(category); else expanded.add(category);
                        renderGroups();
                    });
            toggle.setContentDescription((opened ? "收起" : "展开") + PlatformGroup.label(category) + "，" + total + " 个本机空间");
            ui.add(box, toggle, 0);
        }
        if (opened) {
            if (category == null) ui.add(box, ui.text("分类记录不可用。仍可进入空间或手动选择分类，不会改动原身份。", 13, ui.muted, false), 6);
            Ledger.prioritizeLobbyGroup(rows, now);
            for (PlatformGroup.Display row : rows) addSpace(box, row, now);
            if (rows.isEmpty()) ui.add(box, ui.text(searching && total > 0 ? "没有匹配的账号" : "还没有空间", 13, ui.muted, false), 7);
            if (category != null && registered < Spaces.LIMIT && !searching)
                ui.add(box, ui.button("＋ 新建" + PlatformGroup.label(category) + "空间", true, v -> create(category)), 8);
        }
        ui.add(groups, box, 6);
        return true;
    }

    private void addSpace(LinearLayout group, PlatformGroup.Display row, long now) {
        Spaces.Entry entry = row.entry;
        LinearLayout card = ui.box(false, 10);
        card.setBackground(ui.shape(ui.bg, 14));
        ui.add(card, ui.text("账号 " + entry.slot + " · " + entry.name +
                (row.hasRecordedBalance(now) ? " · 手动登记有余量" : ""), 16, ui.ink, true), 0);
        LinearLayout actions = ui.box(true, 0);
        Button open = ui.button("进入", true, v -> launch(entry));
        open.setContentDescription("进入" + row.label());
        ui.share(actions, open, 0);
        Button manage = ui.button("管理…", false, v -> manage(row));
        manage.setContentDescription("管理" + row.label());
        ui.share(actions, manage, 7);
        ui.add(card, actions, 7);
        ui.add(group, card, 8);
    }

    private void create(PlatformGroup platform) {
        LinearLayout body = ui.box(false, 20);
        EditText name = ui.field("自动命名（留空）／自定义名称");
        name.setSingleLine();
        ui.add(body, name, 0);
        ui.add(body, ui.text("留空按全局可用编号自动命名，例如账号1；也可直接填写自定义名称，之后仍可改名。分类仅为本机整理。不会登录或自动联网。", 13, ui.muted, false), 8);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("新建 · " + platform.label)
                .setView(body).setNegativeButton("取消", null).setPositiveButton("创建", null).create();
        ui.protect(dialog, body);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String custom = name.getText().toString();
                if (custom.trim().isEmpty()) spaces.createDefault(platform.id);
                else spaces.create(custom, platform.id);
                expanded.add(platform);
                dialog.dismiss();
                refresh();
            } catch (IllegalArgumentException bad) {
                name.setError("请输入不重复的名称，最多 24 个字符");
            } catch (IOException | RuntimeException problem) {
                dialog.dismiss();
                ui.notice("未能确认全部资料，请核对已创建空间及分类");
                refresh();
            }
        });
    }

    private void manage(PlatformGroup.Display row) {
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(row.label())
                .setItems(new String[]{"编辑本机名称", "更改平台分类", "额度、标签与备注", "归档此空间（可恢复）"}, (d, index) -> {
                    if (index == 0) rename(row.entry);
                    else if (index == 1) categorize(row);
                    else ledger.manage(row, index == 3);
                }).setNegativeButton("取消", null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }

    private void rename(Spaces.Entry entry) {
        LinearLayout body = ui.box(false, 20);
        EditText name = ui.field("本机名称");
        name.setText(entry.name);
        name.setSingleLine();
        ui.add(body, name, 0);
        ui.add(body, ui.text("只改变显示用别名，不改变账号编号、存储路径或登录。", 13, ui.muted, false), 8);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("编辑账号 " + entry.slot)
                .setView(body).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        ui.protect(dialog, body);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                spaces.rename(entry, name.getText().toString());
                dialog.dismiss();
                refresh();
            } catch (IllegalArgumentException bad) {
                name.setError("请输入不重复的名称，最多 24 个字符");
            } catch (IOException | RuntimeException problem) {
                dialog.dismiss();
                ui.notice("未能确认写入，请重新检查");
                refresh();
            }
        });
    }

    private void categorize(PlatformGroup.Display row) {
        PlatformGroup[] options = PlatformGroup.values();
        String[] labels = new String[options.length];
        for (int i = 0; i < options.length; i++) labels[i] = options[i].label;
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("更改本机分类 · 不改变登录")
                .setItems(labels, (d, i) -> {
                    try {
                        spaces.categorize(row.entry, row.group == null ? null : row.group.id, options[i].id);
                        expanded.add(options[i]);
                        refresh();
                    } catch (IOException | RuntimeException problem) {
                        ui.notice("未能确认分类写入，请重新检查");
                        refresh();
                    }
                }).setNegativeButton("取消", null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }

    private void launch(Spaces.Entry entry) {
        if (launching) return;
        launching = true;
        Spaces.Lease lease = null;
        try {
            lease = spaces.activate(entry);
            startActivity(new Intent(this, BrowserActivity.type(entry.slot))
                    .putExtra(BrowserActivity.TICKET, lease.ticket));
        } catch (IOException | RuntimeException failure) {
            try { spaces.retire(lease); } catch (IOException | RuntimeException ignored) {}
            launching = false;
            ui.notice("无法打开此空间，已停止");
        }
    }
}
