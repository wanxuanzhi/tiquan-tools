package com.dsh.perf.root;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 匿名成功次数：只上传由公开方案信息计算的哈希标识，不包含设备、账号或安装标识。
 * 公共计数服务为 CountAPI 的社区镜像（HTTPS，无登录）；服务不可用时只影响计数显示。
 */
final class CommunityStats {
    static final String BASE = "https://countapi.mileshilliard.com/api/v1";
    private static final String PREFIX = "dshperfroot-v1-";
    private static final int TIMEOUT_MS = 10000;
    private static final long TTL_MS = 3L * 60L * 1000L;

    interface CountCallback {
        void onCount(String key, int count);
    }

    private static final ConcurrentHashMap<String, Integer> VALUES = new ConcurrentHashMap<String, Integer>();
    private static final ConcurrentHashMap<String, Long> STAMPS = new ConcurrentHashMap<String, Long>();
    private static final ConcurrentHashMap<String, List<CountCallback>> WAITERS =
            new ConcurrentHashMap<String, List<CountCallback>>();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4, new ThreadFactory() {
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "community-stats");
            t.setDaemon(true);
            return t;
        }
    });

    private CommunityStats() {}

    /** 只根据公开方案字段生成稳定 key；不包含任何本机/用户标识。 */
    static String keyFor(Scheme s) {
        if (s == null) return PREFIX + "unknown";
        String material = nz(s.brand) + "|" + nz(s.device) + "|" + nz(s.model) + "|"
                + nz(s.buildKernel) + "|" + nz(s.loader) + "|" + nz(s.sourceUrl);
        String hash = sha256(material);
        if (hash.length() > 24) hash = hash.substring(0, 24);
        if (hash.length() == 0) hash = Integer.toHexString(material.hashCode());
        return PREFIX + hash;
    }

    /** 内存缓存的成功次数；没有缓存返回 -1。 */
    static int cachedCount(String key) {
        if (key == null) return -1;
        Long ts = STAMPS.get(key);
        if (ts == null) return -1;
        if (System.currentTimeMillis() - ts > TTL_MS) return -1;
        Integer v = VALUES.get(key);
        return v == null ? -1 : v;
    }

    /**
     * 异步读取匿名成功次数。回调在后台线程，调用方需自行回到 UI 线程。
     * 同一个 key 的并发请求会合并，避免打开一个品牌页就重复发大量请求。
     */
    static void fetchCount(final String key, final CountCallback cb) {
        if (key == null || key.length() == 0) {
            if (cb != null) cb.onCount(key, -1);
            return;
        }
        Integer cached = VALUES.get(key);
        Long ts = STAMPS.get(key);
        if (cached != null && ts != null && System.currentTimeMillis() - ts <= TTL_MS) {
            if (cb != null) cb.onCount(key, cached);
            return;
        }
        List<CountCallback> waiters = WAITERS.get(key);
        if (waiters != null) {
            synchronized (waiters) {
                if (waiters != null) waiters.add(cb);
            }
            return;
        }
        final List<CountCallback> list = new ArrayList<CountCallback>();
        list.add(cb);
        List<CountCallback> old = WAITERS.putIfAbsent(key, list);
        if (old != null) {
            synchronized (old) {
                old.add(cb);
            }
            return;
        }
        POOL.execute(new Runnable() {
            public void run() {
                int value = getSync(key);
                List<CountCallback> callbacks = WAITERS.remove(key);
                if (value >= 0) {
                    VALUES.put(key, value);
                    STAMPS.put(key, System.currentTimeMillis());
                }
                if (callbacks != null) {
                    synchronized (callbacks) {
                        for (int i = 0; i < callbacks.size(); i++) {
                            CountCallback c = callbacks.get(i);
                            if (c != null) c.onCount(key, value);
                        }
                    }
                }
            }
        });
    }

    /** 成功上报：只向公共计数服务加 1。同步方法，必须在后台线程调用。 */
    static int incrementSync(String key) {
        if (key == null || key.length() == 0) return -1;
        int v = requestValue(BASE + "/hit/" + key, false);
        if (v >= 0) {
            VALUES.put(key, v);
            STAMPS.put(key, System.currentTimeMillis());
        }
        return v;
    }

    private static int getSync(String key) {
        return requestValue(BASE + "/get/" + key, true);
    }

    private static int requestValue(String url, boolean missingAsZero) {
        try {
            Net.Resp r = Net.request("GET", url, null, null, "application/json", TIMEOUT_MS);
            if (r == null) return -1;
            if (missingAsZero && r.code == 404) return 0;
            if (!r.ok() || r.body.length() == 0) return -1;
            JSONObject o = new JSONObject(r.body);
            if (!o.has("value")) return -1;
            int v = o.optInt("value", -1);
            return v >= 0 ? v : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(b.length * 2);
            for (int i = 0; i < b.length; i++) sb.append(String.format("%02x", b[i] & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
