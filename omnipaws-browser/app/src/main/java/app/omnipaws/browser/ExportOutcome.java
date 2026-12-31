package app.omnipaws.browser;

/** Feedback for one confirmed export; a generic warning is emitted at most once. */
final class ExportOutcome {
    private boolean launched, cancelled, reported;
    synchronized void pickerLaunched() { launched = true; }
    synchronized boolean cancelled() { return cancelled; }

    synchronized String cancel() {
        cancelled = true;
        if (!launched || reported) return null;
        reported = true;
        return "保存已取消，系统选择的文件可能为空或不完整";
    }

    synchronized String finish(boolean saved) {
        if (cancelled || reported) return null;
        reported = true;
        return saved ? "已保存文件" : "保存中断，目标文件可能为空或不完整";
    }
}
