package app.omnipaws.browser;

public final class ResourcePanelChecks {
    private static int checks;
    private static void ok(boolean valid) { checks++; if (!valid) throw new AssertionError("check " + checks); }
    public static void main(String[] args) {
        ok(ResourceNumbers.amount(-1).equals("未能读取"));
        ok(ResourceNumbers.amount(Long.MIN_VALUE).equals("未能读取"));
        ok(ResourceNumbers.amount(0).equals("0.00 MiB (0 B)"));
        ok(ResourceNumbers.amount(1).equals("0.00 MiB (1 B)"));
        ok(ResourceNumbers.amount(1048576).equals("1.00 MiB (0.001 GiB)"));
        ok(ResourceNumbers.amount(1073741824).equals("1024.00 MiB (1.000 GiB)"));
        ok(ResourceNumbers.total(123, 456) == 579);
        ok(ResourceNumbers.total(-1, 456) == -1);
        ok(ResourceNumbers.total(123, -1) == -1);
        ok(ResourceNumbers.total(Long.MAX_VALUE, 1) == -1);
        ok(ResourceNumbers.total(Long.MAX_VALUE, 0) == Long.MAX_VALUE);
        ok(ResourceNumbers.total(0, 0) == 0);
        String valid = ResourceNumbers.describe(2048, 1048576, 2097152, 1048576);
        ok(valid.contains("2.00 MiB (0.002 GiB)"));
        ok(valid.contains("合计（安装及代码 + 数据）：3.00 MiB"));
        ok(valid.contains("其中缓存：1.00 MiB"));
        ok(valid.contains("其他空间及部分图形内存"));
        ok(valid.contains("当前用户所有空间合计"));
        ok(ResourceNumbers.describe(0, 0, 0, 0).contains("PSS）\n未能读取"));
        ok(ResourceNumbers.describe(-1, -1, 0, 0).contains("合计（安装及代码 + 数据）：未能读取"));
        ok(ResourceNumbers.describe(1, 1, -1, 0).contains("其中缓存：未能读取"));
        ok(ResourceNumbers.describe(Integer.MAX_VALUE, 0, 0, 0).contains("2097152.00 MiB"));
        ok(ResourceNumbers.describe(1, 1, 1, 2).contains("其中缓存：未能读取"));
        ok(ResourceNumbers.describe(1, 1, 1, -1).contains("其中缓存：未能读取"));
        System.out.println("RESOURCE_PANEL_FORMAT_PASS checks="+checks+" real_android=NOT_TESTED");
    }
}
