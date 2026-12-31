package app.omnipaws.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.*;
import java.io.IOException;
import java.util.List;

/** Launcher does not accept deep links, credentials or a caller-selected process. */
public final class HomeActivity extends Activity {
    private Ui ui;
    private LinearLayout cards;
    private Spaces spaces;
    private boolean launching;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        spaces = ((PawsApp)getApplication()).registry();
        LinearLayout root = ui.box(false, 0);
        ui.secure(root);
        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        cards = ui.box(false, 16);
        scroll.addView(cards);
    }

    @Override protected void onResume() {
        super.onResume();
        launching = false;
        render();
    }

    private void render() {
        cards.removeAllViews();
        LinearLayout brand = ui.box(true, 0);
        ImageView paw = new ImageView(this);
        paw.setImageResource(R.drawable.paw);
        brand.addView(paw, ui.dp(38), ui.dp(38));
        ui.share(brand, ui.text("OmniPaws", 20, ui.teal, true), 10);
        ui.add(cards, brand, 12);
        ui.add(cards, ui.text("选择账号", 26, ui.ink, true), 28);
        ui.add(cards, ui.text("每个账号使用独立的浏览空间。", 15, ui.muted, false), 6);
        final List<Spaces.Entry> entries;
        try { entries = spaces.list(); }
        catch (IOException | RuntimeException problem) {
            ui.add(cards, ui.text("登记文件不可用。已停止打开空间，原数据保留。", 16, ui.ink, true), 24);
            ui.add(cards, ui.button("重新检查", true, v -> render()), 16);
            return;
        }
        ui.add(cards, ui.text("本机空间   " + entries.size() + " / " + Spaces.LIMIT, 13, ui.teal, true), 26);
        for (Spaces.Entry item : entries) {
            LinearLayout card = ui.box(true, 14);
            card.setBackground(ui.shape(ui.surface, 18));
            TextView number = ui.text("账号 " + item.slot, 14, ui.teal, true);
            number.setBackground(ui.shape(ui.mint, 15));
            number.setGravity(android.view.Gravity.CENTER);
            number.setPadding(ui.dp(8), ui.dp(10), ui.dp(8), ui.dp(10));
            card.addView(number);
            ui.share(card, ui.text(item.name, 16, ui.ink, true), 10);
            Button open = ui.button("进入", false, v -> launch(item));
            open.setContentDescription("进入账号 " + item.slot + "，" + item.name);
            card.addView(open);
            ui.add(cards, card, 12);
        }
        if (entries.size() < Spaces.LIMIT) {
            ui.add(cards, ui.button("＋  新建空间", true, v -> create()), 18);
        }
        ui.add(cards, ui.text("空间仅保存在本机。请用别名，进入后可添加邮箱备注。", 13, ui.muted, false), 18);
        ui.add(cards, ui.button("隐私与网络说明", false, v -> new AlertDialog.Builder(this)
                .setTitle("浏览与隐私")
                .setMessage("此应用不读取旧版登录，卸载会丢失本机资料。仅打开 HTTPS 网页。使用系统网络和证书验证，未启用代理、VPN 或 API 网关。相机、麦克风和大致位置需每次确认。授权使用后离开前台会关闭该页。弹窗默认拒绝。\n\n文件操作需手动确认。不会自动读取剪贴板或迁移密码。系统键盘、剪贴板和文件提供器仍由系统管理。\n\n使用最新系统 WebView。不同空间仍属同一应用，不能防御已被攻破的系统或应用。")
                .setPositiveButton("知道了", null).show()), 18);
    }

    private void create() {
        LinearLayout body = ui.box(false, 20);
        EditText name = ui.field("例如：工作");
        name.setSingleLine();
        ui.add(body, name, 0);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("新建空间")
                .setView(body).setNegativeButton("取消", null).setPositiveButton("创建", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                spaces.create(name.getText().toString());
                dialog.dismiss();
                render();
            } catch (IllegalArgumentException bad) {
                name.setError("请输入不重复的名称，最多 24 个字符");
            } catch (IOException | RuntimeException problem) {
                dialog.dismiss();
                ui.notice("无法确认写入，请核对空间列表");
                render();
            }
        });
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
