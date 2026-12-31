package app.omnipaws.browser;

import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.IOException;
import java.security.*;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

final class VaultKey {
    private static final String STORE = "AndroidKeyStore";

    static SecretKey forSpace(String id, boolean create)
            throws GeneralSecurityException, IOException {
        return resolve(id, create, true);
    }

    // Non-authenticated at-rest key for manually entered email notes only. Never used by VaultRecord.
    static SecretKey forNote(String id, boolean create) throws GeneralSecurityException, IOException {
        return resolve(id, create, false);
    }

    @SuppressWarnings("deprecation")
    private static synchronized SecretKey resolve(String id, boolean create, boolean biometric)
            throws GeneralSecurityException, IOException {
        if (!id.matches("[a-f0-9]{32}")) throw new IOException();
        String alias = (biometric ? "app.omnipaws.browser.vault.v1." : "app.omnipaws.browser.note.v1.") + id;
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        if (store.containsAlias(alias)) {
            Key key = store.getKey(alias, null);
            if (key instanceof SecretKey) return (SecretKey)key;
            throw new KeyStoreException();
        }
        if (!create) throw new KeyStoreException();
        KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true);
        if (biometric) {
            spec.setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true);
            if (Build.VERSION.SDK_INT >= 30)
                spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG);
            else spec.setUserAuthenticationValidityDurationSeconds(-1);
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        generator.init(spec.build());
        return generator.generateKey();
    }
}
