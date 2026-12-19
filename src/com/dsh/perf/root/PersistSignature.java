package com.dsh.perf.root;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Locale;

/**
 * v0.31 持久化路线签名校验（仅契约）。
 *
 * <p>签名算法固定为 {@code SHA256withECDSA}（NIST P-256）。被签名的消息是
 * “去掉 signature 字段后的 canonical JSON 的 SHA-256 十六进制字符串”的
 * UTF-8 字节，不包含换行。公钥 DER 固定在 APK 代码里，绝不读取路线文件
 * 自带的公钥/证书；keyId 不在白名单内时直接拒绝。</p>
 *
 * <p>本类只做验签，不持有、不生成私钥。私钥由发布者保存在 APK 之外。</p>
 */
final class PersistSignature {
    static final String ALG = "SHA256withECDSA";
    /** 与 /root/.dsh/keys/persist-route-ec.pub.der 的 SHA-256 前 16 位拼接。 */
    static final String KEY_ID = "p256-031af9cefa39c3e5";
    /** X.509 SubjectPublicKeyInfo（DER）的十六进制；P-256 公钥，共 91 字节。 */
    static final String PUBLIC_KEY_DER_HEX =
            "3059301306072a8648ce3d020106082a8648ce3d0301070342000411941a923cbcd1bc"
                    + "8c19a2d5100332c4737d8d481bf342a7a03d48933669f36fd94b56a40652e95aaf"
                    + "8fc50ac4f442df23547c87f704d9a9da8970d7d9ce1cf5";

    private PersistSignature() {}

    static boolean isKnownKeyId(String keyId) {
        return KEY_ID.equals(keyId);
    }

    /**
     * @param keyId 路线 signature.keyId
     * @param canonicalSha256Hex canonical(去 signature) 的 SHA-256 小写十六进制
     * @param sigDerHex 十六进制 DER 编码的 ECDSA 签名
     */
    static boolean verify(String keyId, String canonicalSha256Hex, String sigDerHex) {
        if (!isKnownKeyId(keyId)) return false;
        if (canonicalSha256Hex == null || !isLowerHex(canonicalSha256Hex, 64)) return false;
        byte[] sig = hexToBytes(sigDerHex);
        if (sig == null || sig.length == 0) return false;
        try {
            byte[] pub = hexToBytes(PUBLIC_KEY_DER_HEX);
            if (pub == null) return false;
            PublicKey key = KeyFactory.getInstance("EC")
                    .generatePublic(new X509EncodedKeySpec(pub));
            Signature verifier = Signature.getInstance(ALG);
            verifier.initVerify(key);
            verifier.update(canonicalSha256Hex.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(sig);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isLowerHex(String s, int length) {
        if (s == null || s.length() != length) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    /** 解析十六进制（大小写皆可）；奇数位、非 hex 或过长返回 null。 */
    static byte[] hexToBytes(String hex) {
        if (hex == null) return null;
        String s = hex.trim();
        if (s.length() == 0 || (s.length() & 1) != 0 || s.length() > 4096) return null;
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(s.charAt(i * 2), 16);
            int lo = Character.digit(s.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    static String bytesToHex(byte[] data) {
        if (data == null) return "";
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        return sb.toString();
    }
}
