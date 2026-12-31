import com.omnigate.integrated.offlinemlkit.MlKitTranslationRuntime;
import java.util.ArrayList;
import java.util.List;

/** No Android resources or models on this source-only classpath. */
public final class TranslationCheck {
    public static void main(String[] args) throws Exception {
        ClassLoader loader = TranslationCheck.class.getClassLoader();
        for (String name : new String[]{"com.google.mlkit.nl.translate.Translation",
                "com.google.mlkit.nl.translate.Translator", "com.google.mlkit.nl.translate.TranslatorOptions",
                "com.google.mlkit.common.model.DownloadConditions", "com.google.android.gms.tasks.Task"}) {
            Class.forName(name, false, loader);
        }
        for (String name : new String[]{"raw", "xml"}) {
            try {
                Class.forName("com.google.mlkit.nl.translate.R$" + name, false, loader);
                throw new AssertionError("Unexpected merged resources on raw classpath");
            } catch (ClassNotFoundException expected) {
                // Android resources are intentionally not generated in the source-only check.
            }
        }
        if (MlKitTranslationRuntime.dependenciesAvailable())
            throw new AssertionError("A missing merged R must not pass");
        var failures = new ArrayList<String>();
        MlKitTranslationRuntime.translate(null, "", "en", "zh", false,
            text -> { throw new AssertionError("unexpected translation"); }, failures::add);
        if (failures.size() != 1 || failures.get(0).isEmpty())
            throw new AssertionError("invalid-input rejection");
        var chunks = MlKitTranslationRuntime.class.getDeclaredMethod("chunks", String.class);
        chunks.setAccessible(true);
        for (String text : new String[]{"本机翻译。", "x".repeat(1500), "y".repeat(1501),
                "Synthetic text.\n中文。".repeat(300), "a".repeat(12000), "a".repeat(1499)+"🐾界"}) {
            List<?> pieces = (List<?>)chunks.invoke(null, text);
            StringBuilder joined = new StringBuilder();
            for (Object piece : pieces) {
                if (!(piece instanceof String s) || s.isEmpty() || s.length() > 1500)
                    throw new AssertionError("invalid chunk");
                if (Character.isHighSurrogate(s.charAt(s.length()-1)) || Character.isLowSurrogate(s.charAt(0)))
                    throw new AssertionError("split surrogate");
                joined.append(s);
            }
            if (!text.contentEquals(joined)) throw new AssertionError("changed text");
        }
        System.out.println("TRANSLATION_ADAPTER_JVM PASS sdk_types=5 chunks=6 invalid=1 missing_resources=2 MODEL=NOT_TESTED");
    }
}
