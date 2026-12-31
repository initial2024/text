package app.omnipaws.browser;

import android.annotation.TargetApi;
import android.app.Activity;
import android.os.CancellationSignal;
import android.view.translation.*;
import java.util.Collections;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

/** This class is loaded only on API 31+. Never requests model downloads. */
@TargetApi(31)
final class DeviceTranslation implements Runnable {
    private static final java.util.concurrent.Semaphore discovery = new java.util.concurrent.Semaphore(1);
    private final CancellationSignal cancellation = new CancellationSignal();
    private Translator translator;
    private Consumer<String> receiver;
    private volatile String source;

    private void finish(String result) {
        Consumer<String> deliver = receiver;
        run();
        if (deliver != null) deliver.accept(result);
    }

    static Runnable start(Activity activity, String text, boolean toChinese, Consumer<String> callback) {
        return start(activity, text, toChinese, () -> true, callback);
    }

    static Runnable start(Activity activity, String text, boolean toChinese, BooleanSupplier stillAllowed,
                          Consumer<String> callback) {
        DeviceTranslation job = new DeviceTranslation();
        job.receiver = callback;
        job.source = text;
        Executor main = activity.getMainExecutor();
        TranslationManager manager = activity.getSystemService(TranslationManager.class);
        if (!discovery.tryAcquire()) {
            main.execute(() -> job.finish("正在检查本机模型，请稍后再试"));
            return job;
        }
        new Thread(() -> {
            try {
                if (manager != null) {
                    for (TranslationCapability c : manager.getOnDeviceTranslationCapabilities(
                            TranslationSpec.DATA_FORMAT_TEXT, TranslationSpec.DATA_FORMAT_TEXT)) {
                        if (c.getState() != TranslationCapability.STATE_ON_DEVICE ||
                                !c.getSourceSpec().getLocale().getLanguage().equals(toChinese ? "en" : "zh") ||
                                !c.getTargetSpec().getLocale().getLanguage().equals(toChinese ? "zh" : "en")) continue;
                        if (job.cancellation.isCanceled()) return;
                        TranslationContext context = new TranslationContext.Builder(
                                c.getSourceSpec(), c.getTargetSpec()).build();
                        manager.createOnDeviceTranslator(context, main, service -> {
                            job.translator = service;
                            if (job.cancellation.isCanceled()) { job.run(); return; }
                            try {
                                // Android posts this callback to the main executor. Check the actual handoff,
                                // not just the earlier asynchronous capability query.
                                if (!stillAllowed.getAsBoolean()) { job.finish("系统翻译已取消"); return; }
                                TranslationRequest request = new TranslationRequest.Builder()
                                        .setTranslationRequestValues(Collections.singletonList(
                                                TranslationRequestValue.forText(job.source))).build();
                                service.translate(request, job.cancellation, main, response -> {
                                    if (job.cancellation.isCanceled() || !response.isFinalResponse()) return;
                                    TranslationResponseValue value = response.getTranslationResponseValues().get(0);
                                    boolean ok = response.getTranslationStatus() == TranslationResponse.TRANSLATION_STATUS_SUCCESS &&
                                            value != null && value.getStatusCode() == TranslationResponseValue.STATUS_SUCCESS &&
                                            value.getText() != null && value.getText().length() > 0;
                                    job.finish(ok ? value.getText().toString() : "本机模型未能翻译");
                                });
                            } catch (RuntimeException unavailable) {
                                job.finish("系统翻译服务不可用");
                            }
                        });
                        return;
                    }
                }
            } catch (RuntimeException unavailable) { /* Fail locally. */ }
            finally { discovery.release(); }
            main.execute(() -> {
                if (!job.cancellation.isCanceled()) job.finish("未检测到已安装的中英离线模型。可试用内置词条，例如 Sign in。");
            });
        }, "paws-translation").start();
        return job;
    }

    @Override public void run() {
        source = null;
        receiver = null;
        if (!cancellation.isCanceled()) cancellation.cancel();
        if (translator != null) {
            Translator old = translator;
            translator = null;
            try { old.destroy(); } catch (RuntimeException unavailable) { /* Already disconnected. */ }
        }
    }
}
