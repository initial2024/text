package app.omnipaws.browser;

import android.annotation.TargetApi;
import android.app.Activity;
import android.os.CancellationSignal;
import android.view.translation.*;
import java.util.Collections;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** This class is loaded only on API 31+. Never requests model downloads. */
@TargetApi(31)
final class DeviceTranslation implements Runnable {
    private final CancellationSignal cancellation = new CancellationSignal();
    private Translator translator;

    static Runnable start(Activity activity, String text, boolean toChinese, Consumer<String> callback) {
        DeviceTranslation job = new DeviceTranslation();
        Executor main = activity.getMainExecutor();
        TranslationManager manager = activity.getSystemService(TranslationManager.class);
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
                                TranslationRequest request = new TranslationRequest.Builder()
                                        .setTranslationRequestValues(Collections.singletonList(
                                                TranslationRequestValue.forText(text))).build();
                                service.translate(request, job.cancellation, main, response -> {
                                    if (job.cancellation.isCanceled() || !response.isFinalResponse()) return;
                                    TranslationResponseValue value = response.getTranslationResponseValues().get(0);
                                    boolean ok = response.getTranslationStatus() == TranslationResponse.TRANSLATION_STATUS_SUCCESS &&
                                            value != null && value.getStatusCode() == TranslationResponseValue.STATUS_SUCCESS &&
                                            value.getText() != null && value.getText().length() > 0;
                                    callback.accept(ok ? value.getText().toString() : "本机模型未能翻译");
                                    job.run();
                                });
                            } catch (RuntimeException unavailable) {
                                callback.accept("系统翻译服务不可用");
                                job.run();
                            }
                        });
                        return;
                    }
                }
            } catch (RuntimeException unavailable) { /* Fail locally. */ }
            main.execute(() -> {
                if (!job.cancellation.isCanceled()) callback.accept("未检测到已安装的中英离线模型。可试用内置词条，例如 Sign in。");
            });
        }, "paws-translation").start();
        return job;
    }

    @Override public void run() {
        cancellation.cancel();
        if (translator != null) {
            translator.destroy();
            translator = null;
        }
    }
}
