package app.omnipaws.browser;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.widget.*;
import java.time.*;
import java.util.*;

final class ClockPanel {
    private ClockPanel() {}

    static void show(Ui ui, String spaceId) {
        SharedPreferences prefs = ui.a.getSharedPreferences("clock_" + spaceId, 0);
        ZoneId local = ZoneId.systemDefault();
        List<String> ids = new ArrayList<>(ZoneId.getAvailableZoneIds());
        Collections.sort(ids);
        if (!ids.contains(local.getId())) ids.add(0, local.getId());
        if (!ids.contains("UTC")) ids.add(0, "UTC");
        LinearLayout body = ui.box(false, 20);
        ui.add(body, ui.text("只换算显示，不改变手机、网页或系统时间。", 13, ui.muted, false), 0);
        ArrayAdapter<String> choices = new ArrayAdapter<>(ui.a, android.R.layout.simple_spinner_dropdown_item, ids);
        Spinner from = new Spinner(ui.a), to = new Spinner(ui.a);
        from.setAdapter(choices);
        to.setAdapter(choices);
        from.setSelection(ids.indexOf(local.getId()));
        String saved = prefs.getString("target", "UTC");
        to.setSelection(ids.contains(saved) ? ids.indexOf(saved) : ids.indexOf("UTC"));
        ui.add(body, ui.text("原时区", 14, ui.ink, true), 14);
        ui.add(body, from, 4);
        EditText time = ui.field("2026-12-31 12:00");
        time.setSingleLine();
        time.setText(LocalTools.INPUT.format(LocalDateTime.now(local)));
        ui.add(body, time, 8);
        ui.add(body, ui.text("目标时区", 14, ui.ink, true), 12);
        ui.add(body, to, 4);
        TextView result = ui.text("", 16, ui.teal, true);
        Runnable update = () -> {
            try {
                String target = (String)to.getSelectedItem();
                String converted = LocalTools.convert(time.getText().toString(),
                        ZoneId.of((String)from.getSelectedItem()), ZoneId.of(target));
                result.setText(converted.contains("\n") ? "夏令时回拨，有两个可能结果\n" + converted : converted);
                prefs.edit().putString("target", target).apply();
            } catch (DateTimeException bad) {
                result.setText("请按年-月-日 时:分输入，并检查夏令时跳过的时段");
            }
        };
        LinearLayout row = ui.box(true, 0);
        ui.share(row, ui.button("此刻", false, v -> {
            time.setText(LocalTools.INPUT.format(LocalDateTime.now(ZoneId.of((String)from.getSelectedItem()))));
            update.run();
        }), 0);
        ui.share(row, ui.button("换算", true, v -> update.run()), 8);
        ui.add(body, row, 12);
        ui.add(body, result, 16);
        ScrollView view = new ScrollView(ui.a);
        view.addView(body);
        new AlertDialog.Builder(ui.a).setTitle("时区换算").setView(view)
                .setPositiveButton("关闭", null).show();
        update.run();
    }
}
