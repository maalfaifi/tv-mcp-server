package app.androidtv.mcpserver.android;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import app.androidtv.mcpserver.core.relay.RelayStore;

/**
 * Wraps the relay device secret with an AES-256-GCM key that never leaves the Android Keystore. Stored form: the
 * 12-byte IV, then ciphertext and tag. If the key is lost, unwrapping fails and the TV counts as not paired.
 */
final class KeystoreCipher implements RelayStore.Cipher {
    private static final String STORE = "AndroidKeyStore";
    private static final String ALIAS = "tvmcp-relay";
    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    @Override
    public byte[] wrap(byte[] plain) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance(TRANSFORM);
        c.init(Cipher.ENCRYPT_MODE, key()); // the Keystore picks a fresh IV
        byte[] iv = c.getIV();
        byte[] body = c.doFinal(plain);
        byte[] out = new byte[iv.length + body.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(body, 0, out, iv.length, body.length);
        return out;
    }

    @Override
    public byte[] unwrap(byte[] wrapped) throws GeneralSecurityException {
        if (wrapped.length < IV_BYTES + TAG_BITS / 8) throw new GeneralSecurityException("wrapped secret too short");
        Cipher c = Cipher.getInstance(TRANSFORM);
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, wrapped, 0, IV_BYTES));
        return c.doFinal(wrapped, IV_BYTES, wrapped.length - IV_BYTES);
    }

    private static synchronized SecretKey key() throws GeneralSecurityException {
        KeyStore ks = KeyStore.getInstance(STORE);
        try {
            ks.load(null);
        } catch (IOException e) {
            throw new GeneralSecurityException("cannot open the Android Keystore", e);
        }
        Key k = ks.getKey(ALIAS, null);
        if (k instanceof SecretKey) return (SecretKey) k;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }
}
