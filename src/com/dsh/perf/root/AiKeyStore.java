package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 可选 AI 增强专用的 API Key 存储，独立于原有“联网模型诊断”的 Keystore 别名和
 * prefs；这样两个页面先后编辑时不会互相覆盖。仍只保存 AES-GCM 密文，不落明文。
 */
final class AiKeyStore {
    private static final String PREFS = "ai_settings";
    private static final String ALIAS = "rootkit_ai_key_v1";
    private static final String K_ENC = "ai_key_enc";
    private static final String K_IV = "ai_key_iv";

    private AiKeyStore() {}

    static synchronized void saveKey(Context c, String key) {
        if (c == null) return;
        if (key == null || key.trim().length() == 0) {
            clearKey(c);
            return;
        }
        try {
            SecretKey sk = getOrCreateKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, sk);
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(key.getBytes(StandardCharsets.UTF_8));
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(K_ENC, Base64.encodeToString(ct, Base64.NO_WRAP))
                    .putString(K_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                    .commit();
        } catch (Exception e) {
            clearKey(c);
        }
    }

    static synchronized String loadKey(Context c) {
        if (c == null) return "";
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String enc = sp.getString(K_ENC, null);
        String ivs = sp.getString(K_IV, null);
        if (enc == null || ivs == null) return "";
        try {
            byte[] ct = Base64.decode(enc, Base64.NO_WRAP);
            byte[] iv = Base64.decode(ivs, Base64.NO_WRAP);
            SecretKey sk = getExistingKey();
            if (sk == null) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, sk, new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            clearKey(c);
            return "";
        }
    }

    static synchronized void clearKey(Context c) {
        if (c == null) return;
        try {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .remove(K_ENC).remove(K_IV).commit();
        } catch (Exception ignored) {}
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS);
        } catch (Exception ignored) {}
    }

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            KeyStore.Entry e = ks.getEntry(ALIAS, null);
            if (e instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) e).getSecretKey();
            }
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    private static SecretKey getExistingKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) return null;
        KeyStore.Entry e = ks.getEntry(ALIAS, null);
        if (!(e instanceof KeyStore.SecretKeyEntry)) return null;
        return ((KeyStore.SecretKeyEntry) e).getSecretKey();
    }
}
