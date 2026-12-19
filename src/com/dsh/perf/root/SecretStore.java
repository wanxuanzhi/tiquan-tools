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
 * API Key 只以 Android Keystore 中的 AES-GCM 密钥加密后保存；
 * 不落明文、不写日志、不参与备份（应用 allowBackup=false）。
 */
final class SecretStore {
    private static final String PREFS = "rootkit";
    private static final String ALIAS = "rootkit_api_key_v1";
    private static final String K_ENC = "engine_key_enc";
    private static final String K_IV = "engine_key_iv";
    private static final String K_LEGACY = "engine_key";

    private SecretStore() {}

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
                    .remove(K_LEGACY)
                    .commit();
        } catch (Exception e) {
            // 不降级为明文；清掉可能写了一半的密文和旧明文。
            clear(c, false);
        }
    }

    static synchronized String loadKey(Context c) {
        if (c == null) return "";
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String legacy = sp.getString(K_LEGACY, null);
        String enc = sp.getString(K_ENC, null);
        if (enc == null) {
            if (legacy != null && legacy.trim().length() > 0) {
                saveKey(c, legacy);
                return legacy;
            }
            return "";
        }
        String ivs = sp.getString(K_IV, null);
        if (ivs == null) {
            clear(c, true);
            return "";
        }
        try {
            byte[] ct = Base64.decode(enc, Base64.NO_WRAP);
            byte[] iv = Base64.decode(ivs, Base64.NO_WRAP);
            SecretKey sk = getExistingKey();
            if (sk == null) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, sk, new GCMParameterSpec(128, iv));
            byte[] pt = cipher.doFinal(ct);
            if (legacy != null) sp.edit().remove(K_LEGACY).commit();
            return new String(pt, StandardCharsets.UTF_8);
        } catch (Exception e) {
            clear(c, true);
            return "";
        }
    }

    static synchronized void clearKey(Context c) {
        if (c == null) return;
        clear(c, true);
    }

    private static void clear(Context c, boolean deleteAlias) {
        try {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .remove(K_ENC).remove(K_IV).remove(K_LEGACY).commit();
        } catch (Exception ignored) {}
        if (!deleteAlias) return;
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
