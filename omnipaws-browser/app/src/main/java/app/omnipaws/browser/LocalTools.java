package app.omnipaws.browser;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;

final class LocalTools {
    static final DateTimeFormatter INPUT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter OUTPUT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm  XXX", Locale.ROOT);
    private LocalTools() {}

    static boolean currentDialog(Object active, Object candidate, boolean showing, boolean foreground) {
        return active != null && active == candidate && showing && foreground;
    }

    static String convert(String input, ZoneId source, ZoneId target) {
        LocalDateTime local = LocalDateTime.parse(input.trim(), INPUT);
        List<ZoneOffset> offsets = source.getRules().getValidOffsets(local);
        if (offsets.isEmpty()) throw new DateTimeException("skipped time");
        StringBuilder result = new StringBuilder();
        for (ZoneOffset offset : offsets) {
            if (result.length() > 0) result.append('\n');
            result.append(offset).append("  →  ")
                    .append(OUTPUT.format(local.atOffset(offset).atZoneSameInstant(target)));
        }
        return result.toString();
    }

    // Exact, locally authored browser vocabulary. No model or internet required.
    private static final String[][] TERMS = {
        {"Sign in", "登录"}, {"Sign out", "退出登录"}, {"Create account", "创建账号"},
        {"Email address", "电子邮箱"}, {"Password", "密码"}, {"Forgot password", "忘记密码"},
        {"Verification code", "验证码"}, {"Continue", "继续"}, {"Cancel", "取消"},
        {"Save", "保存"}, {"Delete", "删除"}, {"Share", "分享"}, {"Search", "搜索"},
        {"Download", "下载"}, {"Upload", "上传"}, {"Choose file", "选择文件"},
        {"Try again", "重试"}, {"Access denied", "访问被拒绝"}, {"Page not found", "未找到页面"},
        {"Privacy policy", "隐私政策"}, {"Terms of service", "服务条款"}, {"Settings", "设置"},
        {"Allow", "允许"}, {"Block", "阻止"}, {"Next", "下一步"}, {"Back", "返回"},
        {"Welcome", "欢迎"}, {"Hello", "你好"}, {"Thank you", "谢谢"}, {"Help", "帮助"}
    };

    static String lookup(String text, boolean toChinese) {
        for (String[] row : TERMS) {
            if (row[toChinese ? 0 : 1].equalsIgnoreCase(text.trim())) return row[toChinese ? 1 : 0];
        }
        return null;
    }
}
