package com.nova.agent;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * v11.1: provider API keys (Gemini / OpenRouter) encrypted at rest.
 *
 * The AES-256 key lives in the Android Keystore under a fixed alias and
 * never leaves it; only ciphertext crosses into Nova's store JSON, as a
 * token "enc1:" + Base64( ivLength || iv || ciphertext+tag ). The JS
 * layer stores ONLY these tokens in settings.googleKey / settings.orKey
 * and decrypts transiently, at the moment a provider call is made.
 *
 * encrypt()/decrypt() below are the exact code the bridge runs; they
 * take the key as a parameter so the crypto path itself is exercisable
 * off-device (Robolectric / JVM) with a locally generated AES key. The
 * Keystore fetch in getOrCreateKey() is the only AndroidKeyStore-bound
 * step, and AndroidKeyStore is guaranteed present on every real device
 * at Nova's minSdk 26.
 */
public final class NovaKeyVault {
    public static final String TOKEN_PREFIX = "enc1:";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "nova_provider_keys_v1";
    private static final int GCM_TAG_BITS = 128;

    private NovaKeyVault() {}

    /** Fetch the vault key from the Android Keystore, creating it on first use. */
    public static SecretKey getOrCreateKey(Context ctx) throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE);
        ks.load(null);
        java.security.Key existing = ks.getKey(ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    /** Encrypt one secret; returns the "enc1:" token that is safe to persist. */
    public static String encrypt(SecretKey key, String plaintext) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = c.getIV();
        byte[] ct = c.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        byte[] blob = new byte[1 + iv.length + ct.length];
        blob[0] = (byte) iv.length;
        System.arraycopy(iv, 0, blob, 1, iv.length);
        System.arraycopy(ct, 0, blob, 1 + iv.length, ct.length);
        return TOKEN_PREFIX + Base64.getEncoder().encodeToString(blob);
    }

    /** Decrypt one "enc1:" token back to the secret. Throws on any tamper/mismatch. */
    public static String decrypt(SecretKey key, String token) throws Exception {
        if (token == null || !token.startsWith(TOKEN_PREFIX)) {
            throw new IllegalArgumentException("not an encrypted token");
        }
        byte[] blob = Base64.getDecoder().decode(token.substring(TOKEN_PREFIX.length()));
        if (blob.length < 2) throw new IllegalArgumentException("token too short");
        int ivLen = blob[0] & 0xff;
        if (ivLen <= 0 || blob.length <= 1 + ivLen) throw new IllegalArgumentException("token malformed");
        byte[] iv = new byte[ivLen];
        System.arraycopy(blob, 1, iv, 0, ivLen);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] pt = c.doFinal(blob, 1 + ivLen, blob.length - 1 - ivLen);
        return new String(pt, StandardCharsets.UTF_8);
    }
}
