package app.omnipaws.browser;

import java.util.Locale;

/** Pure formatting; all inputs are non-identifying OS aggregate counts. */
final class ResourceNumbers {
    static String amount(long bytes) {
        if (bytes < 0) return "未能读取";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.2f MiB (%d B)", bytes / 1048576.0, bytes);
        return String.format(Locale.ROOT, "%.2f MiB (%.3f GiB)", bytes / 1048576.0, bytes / 1073741824.0);
    }

    static long total(long app, long data) {
        if (app < 0 || data < 0 || Long.MAX_VALUE - app < data) return -1;
        return app + data;
    }

    static String describe(int pssKiB, long app, long data, long cache) {
        return "当前账号空间进程 RAM（估算 PSS）\n" +
                amount(pssKiB > 0 ? pssKiB * 1024L : -1L) +
                "\n不含独立渲染进程、其他空间及部分图形内存，不代表整应用 RAM。\n\n" +
                "本应用所在存储卷 · 当前用户所有空间合计\n" +
                "安装及代码：" + amount(app) + "\n数据：" + amount(data) +
                "\n其中缓存：" + amount(cache >= 0 && data >= cache ? cache : -1) +
                "\n合计（安装及代码 + 数据）：" + amount(total(app, data)) +
                "\n缓存已包含在数据中；不重复相加。不一定包含其他存储卷、导出文件。\n" +
                "系统返回值可能有延迟。只按需读取，不清理、不保存、不上传。";
    }

    private ResourceNumbers() {}
}
