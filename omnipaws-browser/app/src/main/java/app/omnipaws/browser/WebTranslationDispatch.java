package app.omnipaws.browser;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Per-dialog, UI-thread translation session. No saved consent and no retained input text. */
final class WebTranslationDispatch {
    interface Service {
        Runnable start(String text, boolean toChinese, BooleanSupplier stillAllowed, Consumer<String> answer);
    }
    private long generation;
    private boolean pending, closed;
    private Runnable cancel;

    private static boolean allowed(BooleanSupplier predicate) {
        try { return predicate.getAsBoolean(); }
        catch (RuntimeException unavailable) { return false; }
    }
    private static void stop(Runnable handle) {
        if (handle != null) try { handle.run(); } catch (RuntimeException ignored) {}
    }
    void invalidate() {
        generation++;
        pending = false;
        Runnable previous = cancel;
        cancel = null;
        stop(previous);
    }
    void close() { closed = true; invalidate(); }
    boolean pending(long id) { return pending && generation == id; }
    private void complete(long id, BooleanSupplier authorized, Consumer<String> display, String value) {
        if (!pending(id)) return;
        invalidate(); // Reentrant callbacks from the cancel handle must lose ownership first.
        if (!closed && allowed(authorized)) display.accept(value);
    }
    void timeout(long id, BooleanSupplier authorized, Consumer<String> display) {
        complete(id, authorized, display, "等待系统翻译超时");
    }

    long submit(String raw, boolean toChinese, boolean supported, BooleanSupplier owner,
                BooleanSupplier networkAllowed, BooleanSupplier consent, Service service, Consumer<String> display) {
        invalidate();
        final long id = generation;
        if (closed || !allowed(owner)) return id;
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty() || text.length() > 2000) { display.accept("请输入 1 到 2000 个字符"); return id; }
        String local = LocalTools.lookup(text, toChinese);
        if (local != null) { display.accept("内置词条 · " + local); return id; }
        if (!supported) { display.accept("此系统仅支持内置词条"); return id; }
        if (!allowed(networkAllowed)) { display.accept("当前空间已暂停新请求，仅使用内置词条"); return id; }
        if (!allowed(consent)) { display.accept("未命中内置词条。若要交给系统翻译，请先勾选上方选项"); return id; }
        BooleanSupplier authorized = () -> allowed(owner) && allowed(networkAllowed) && allowed(consent);
        pending = true;
        BooleanSupplier handoff = () -> pending(id) && !closed && allowed(authorized);
        display.accept("正在检查已安装的系统模型…");
        if (!allowed(handoff)) { if (pending(id)) invalidate(); return id; }
        try {
            Runnable handle = service.start(text, toChinese, handoff,
                    answer -> complete(id, authorized, display, answer));
            if (allowed(handoff)) cancel = handle;
            else {
                if (pending(id)) invalidate();
                stop(handle);
            }
        } catch (RuntimeException | LinkageError unavailable) {
            complete(id, authorized, display, "系统翻译服务不可用");
        }
        return id;
    }
}
