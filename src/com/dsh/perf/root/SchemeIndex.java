package com.dsh.perf.root;

import android.content.Context;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;

/**
 * 临时 Root 品牌/机型/方案实时索引的数据层。
 *
 * 公开源：fynks/awesome-temporary-root 的 docs/devices/&lt;brand&gt;.md（raw.githubusercontent.com）。
 * 行为：每次 fetch 都尝试通过 {@link Net#request} 拉取最新文档（仍然经过 {@link UrlPolicy}），
 * 解析成功后写本地缓存；任何失败都回退到本地缓存。不做后台常驻、不下载/执行任何 APK。
 *
 * 线程约定：
 * - fetch / fetchAll 的回调在后台工作线程执行，调用方自行切回主线程；
 * - fetchSync / fetchAllSync 是阻塞网络调用，不能在主线程直接调用；
 * - cached / cachedAll / searchCached 只读本地文件（可能伴随解析），建议后台线程调用；
 * - 不持有 Activity，只用 application context 定位 filesDir。
 */
public final class SchemeIndex {
    /** awesome-temporary-root 设备文档的 raw 地址前缀（与 SchemeBrand 保持一致）。 */
    public static final String RAW_BASE = SchemeBrand.RAW_BASE;
    /** 源站 raw 不可达时的 GitHub 内容镜像（只取公开 Markdown 文档）。 */
    public static final String MIRROR_BASE =
            "https://gcore.jsdelivr.net/gh/fynks/awesome-temporary-root@main/docs/devices/";
    /** 源站与镜像都失败时的官方 GitHub Contents API 回退（受未认证 API 频率限制）。 */
    public static final String API_CONTENTS_BASE =
            "https://api.github.com/repos/fynks/awesome-temporary-root/contents/docs/devices/";
    /** 来源仓库。 */
    public static final String SOURCE_REPO_URL = SchemeBrand.REPO_URL;

    /** 给 raw.githubusercontent.com 的文档链接换一个可从本机打开的镜像链接；不是 raw 链接则返回 null。 */
    public static String mirrorForSource(String sourceUrl) {
        if (sourceUrl == null) return null;
        String base = SchemeBrand.RAW_BASE;
        if (sourceUrl.startsWith(base)) {
            return MIRROR_BASE + sourceUrl.substring(base.length());
        }
        return null;
    }

    /** 只构入口，不代调用方联网搜索（需要由调用方自行经过 UrlPolicy / Net）。 */
    public static final String GITHUB_API_SEARCH = "https://api.github.com/search/repositories?q=";
    public static final String GITHUB_API_CODE_SEARCH = "https://api.github.com/search/code?q=";
    public static final String GITHUB_WEB_SEARCH = "https://github.com/search?q=";

    /** 单个文档（缓存文件）上限。 */
    public static final long MAX_DOC_BYTES = 512L * 1024L;
    /** 整个 scheme-index 目录的 Markdown 缓存上限。 */
    public static final long MAX_CACHE_BYTES = 4L * 1024L * 1024L;

    private static final int TIMEOUT_MS = 15000;
    private static final String DIR_NAME = "scheme-index";
    private static final String META_NAME = "meta.tsv";

    private static final Object CACHE_LOCK = new Object();
    private static final ConcurrentHashMap<String, MemEntry> MEM =
            new ConcurrentHashMap<String, MemEntry>();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4, new ThreadFactory() {
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "scheme-index");
            t.setDaemon(true);
            return t;
        }
    });

    private SchemeIndex() {}

    // ------------------------------------------------------------------ types

    /** 单个品牌加载完成回调；在后台线程调用。 */
    public interface Callback {
        void onDone(Result result);
    }

    /** 刷新全部品牌后的回调；在后台线程调用。 */
    public interface AllCallback {
        void onDone(List<Result> results);
    }

    /** 一次加载的结果（网络成功或缓存回退）。 */
    public static final class Result {
        public final String brandId;
        public final List<Scheme> schemes;
        /** 本次返回的方案来自本地缓存（cached() 或联网失败回退）。 */
        public final boolean fromCache;
        /** 本次联网成功并获得了可解析的方案（不代表写缓存一定成功）。 */
        public final boolean refreshed;
        /** 本地缓存最后更新时间（毫秒）；0 表示没有可用缓存。 */
        public final long updatedAt;
        /** 网络/解析/写缓存错误；空串表示没有错误。回退缓存时也会带上网络错误。 */
        public final String error;

        Result(String brandId, List<Scheme> schemes, boolean fromCache, boolean refreshed,
               long updatedAt, String error) {
            this.brandId = brandId == null ? "" : brandId;
            if (schemes == null || schemes.isEmpty()) {
                this.schemes = Collections.emptyList();
            } else {
                this.schemes = Collections.unmodifiableList(new ArrayList<Scheme>(schemes));
            }
            this.fromCache = fromCache;
            this.refreshed = refreshed;
            this.updatedAt = updatedAt;
            this.error = error == null ? "" : error;
        }

        /** 是否有方案可展示（不要求本次联网成功）。 */
        public boolean hasData() {
            return !schemes.isEmpty();
        }
    }

    private static final class MemEntry {
        final long stamp;
        final long length;
        final List<Scheme> schemes;

        MemEntry(long stamp, long length, List<Scheme> schemes) {
            this.stamp = stamp;
            this.length = length;
            this.schemes = schemes;
        }
    }

    // ------------------------------------------------------------ brand APIs

    /** 品牌目录（固定顺序，品牌方案在前）。 */
    public static List<SchemeBrand> brands() {
        return SchemeBrand.all();
    }

    /** 把当前设备品牌置顶（其他顺序不变）；不读取设备信息，由调用方从 Build/UI 决定传入哪个 id。 */
    public static List<SchemeBrand> brandsPinned(String brandId) {
        return SchemeBrand.withPinned(brandId);
    }

    /** 按 id 取品牌；找不到返回 null。 */
    public static SchemeBrand brand(String brandId) {
        return SchemeBrand.byId(brandId);
    }

    /**
     * 设备厂商/品牌名 + 机型名 → 品牌 id（只做别名匹配，不访问网络、不读 Build）。
     * 例如 Xiaomi/Redmi/POCO → xiaomi，Google → pixel；匹配不到返回 null，由调用方决定是否归到 other-brands。
     */
    public static String brandIdFor(String manufacturerOrBrand, String model) {
        return SchemeBrand.idFor(manufacturerOrBrand, model);
    }

    // ------------------------------------------------------------- cache APIs

    /** 缓存目录：filesDir/scheme-index。 */
    public static File cacheDir(Context context) {
        Context app = appContext(context);
        if (app == null) return null;
        try {
            File files = app.getFilesDir();
            return files == null ? null : new File(files, DIR_NAME);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 只读本地缓存，不联网。可能在主线程造成少量磁盘 IO，建议后台线程调用。
     * 没有缓存时返回空 schemes、updatedAt=0、error=""。
     */
    public static Result cached(Context context, String brandId) {
        SchemeBrand b = SchemeBrand.byId(brandId);
        if (b == null) return new Result(brandId, null, false, false, 0L, "未知品牌");
        Context app = appContext(context);
        if (app == null) return new Result(b.id, null, false, false, 0L, "Context 为空");
        return readCache(app, b);
    }

    /** 读取所有品牌的本地缓存（不联网），顺序与 brands() 一致。 */
    public static List<Result> cachedAll(Context context) {
        List<SchemeBrand> all = SchemeBrand.all();
        List<Result> out = new ArrayList<Result>(all.size());
        for (int i = 0; i < all.size(); i++) {
            out.add(cached(context, all.get(i).id));
        }
        return Collections.unmodifiableList(out);
    }

    // ------------------------------------------------------------ fetch APIs

    /**
     * 异步加载一个品牌：总是尝试联网更新，失败回退本地缓存。
     * 回调在后台线程执行；force 目前与 false 一样都会尝试联网（预留给刷新按钮/后续节流）。
     */
    public static void fetch(final Context context, final String brandId, final boolean force,
                             final Callback callback) {
        if (callback == null) return;
        final Context app = appContext(context);
        try {
            POOL.execute(new Runnable() {
                public void run() {
                    Result r;
                    try {
                        if (app == null) {
                            r = new Result(brandId, null, false, false, 0L, "Context 为空");
                        } else {
                            r = fetchSync(app, brandId, force);
                        }
                    } catch (Throwable t) {
                        r = new Result(brandId, null, false, false, 0L,
                                "加载失败：" + t.getClass().getSimpleName());
                    }
                    callback.onDone(r);
                }
            });
        } catch (RejectedExecutionException e) {
            callback.onDone(new Result(brandId, null, false, false, 0L, "后台线程不可用"));
        }
    }

    /** 一次文本请求的结果；error 为空表示成功。 */
    private static final class FetchAttempt {
        final String body;
        final String error;

        FetchAttempt(String body, String error) {
            this.body = body == null ? "" : body;
            this.error = error == null ? "" : error;
        }
    }

    private static FetchAttempt requestText(String url, String accept, int timeoutMs) {
        try {
            Net.Resp resp = Net.request("GET", url, null, null, accept, timeoutMs);
            if (resp == null) return new FetchAttempt("", "网络无响应");
            if (!resp.ok()) {
                return new FetchAttempt("", "HTTP " + resp.code
                        + (resp.error.length() == 0 ? "" : "：" + resp.error));
            }
            if (resp.body.length() == 0) return new FetchAttempt("", "返回内容为空");
            if (resp.body.getBytes(StandardCharsets.UTF_8).length > MAX_DOC_BYTES) {
                return new FetchAttempt("", "文档超过单文件缓存上限 "
                        + (MAX_DOC_BYTES / 1024L) + "KB");
            }
            return new FetchAttempt(resp.body, "");
        } catch (Throwable e) {
            return new FetchAttempt("", e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : "：" + e.getMessage()));
        }
    }

    /** GitHub Contents API 回退：返回 base64 解码后的 Markdown。 */
    private static FetchAttempt requestApiContents(SchemeBrand b) {
        String url = API_CONTENTS_BASE + b.file + "?ref=main";
        try {
            Net.Resp resp = Net.request("GET", url, null, null,
                    "application/vnd.github+json", TIMEOUT_MS);
            if (resp == null) return new FetchAttempt("", "网络无响应");
            if (!resp.ok()) {
                return new FetchAttempt("", "HTTP " + resp.code
                        + (resp.error.length() == 0 ? "" : "：" + resp.error));
            }
            if (resp.body.length() == 0) return new FetchAttempt("", "返回内容为空");
            JSONObject o = new JSONObject(resp.body);
            String enc = o.optString("encoding", "");
            String content = o.optString("content", "");
            if (!"base64".equals(enc) || content.length() == 0) {
                return new FetchAttempt("", "API 未返回 base64 内容");
            }
            byte[] raw = Base64.decode(content.replace("\n", "").replace("\r", ""),
                    Base64.DEFAULT);
            if (raw == null || raw.length == 0) return new FetchAttempt("", "API 内容解码为空");
            if (raw.length > MAX_DOC_BYTES) {
                return new FetchAttempt("", "API 文档超过单文件缓存上限 "
                        + (MAX_DOC_BYTES / 1024L) + "KB");
            }
            return new FetchAttempt(new String(raw, StandardCharsets.UTF_8), "");
        } catch (Throwable e) {
            return new FetchAttempt("", e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : "：" + e.getMessage()));
        }
    }

    private static Result cacheParsed(Context app, SchemeBrand b, String body,
                                      List<Scheme> parsed) {
        long ts = writeCache(app, b, body);
        if (ts > 0) {
            // 让紧接着的 cached()/searchCached() 免重新解析。
            File dir = cacheDir(app);
            File f = dir == null ? null : new File(dir, b.id + ".md");
            if (f != null && f.isFile()) {
                MEM.put(b.id, new MemEntry(f.lastModified(), f.length(), parsed));
            }
            return new Result(b.id, parsed, false, true, ts, "");
        }
        Result old = readCache(app, b);
        return new Result(b.id, parsed, false, true, old.updatedAt,
                "联网成功但缓存写入失败（当前显示的是刚拉取的内容）");
    }

    /** 同步加载一个品牌（阻塞网络，不能在主线程调用）。 */
    public static Result fetchSync(Context context, String brandId, boolean force) {
        SchemeBrand b = SchemeBrand.byId(brandId);
        if (b == null) return new Result(brandId, null, false, false, 0L, "未知品牌");
        Context app = appContext(context);
        if (app == null) return new Result(b.id, null, false, false, 0L, "Context 为空");
        try {
            StringBuilder failures = new StringBuilder();
            String[] names = {"源站 raw", "镜像 jsDelivr", "GitHub API"};
            FetchAttempt[] attempts = new FetchAttempt[3];
            attempts[0] = requestText(b.pageUrl, "text/plain, */*", TIMEOUT_MS);
            if (attempts[0].error.length() == 0) {
                List<Scheme> parsed = SchemeParser.parse(b.id, b.name, b.pageUrl, attempts[0].body);
                if (!parsed.isEmpty()) return cacheParsed(app, b, attempts[0].body, parsed);
                failures.append("源站 raw：未解析到方案（页面结构可能变化）");
            } else {
                failures.append("源站 raw：").append(attempts[0].error);
            }
            // 源站失败：先尝试通用 CDN 镜像（不对单个方案做执行/下载），再尝试官方 Contents API。
            attempts[1] = requestText(MIRROR_BASE + b.file, "text/plain, */*", TIMEOUT_MS);
            if (attempts[1].error.length() == 0) {
                List<Scheme> parsed = SchemeParser.parse(b.id, b.name, b.pageUrl, attempts[1].body);
                if (!parsed.isEmpty()) return cacheParsed(app, b, attempts[1].body, parsed);
                failures.append("；镜像 jsDelivr：未解析到方案（页面结构可能变化）");
            } else {
                failures.append("；镜像 jsDelivr：").append(attempts[1].error);
            }
            attempts[2] = requestApiContents(b);
            if (attempts[2].error.length() == 0) {
                List<Scheme> parsed = SchemeParser.parse(b.id, b.name, b.pageUrl, attempts[2].body);
                if (!parsed.isEmpty()) return cacheParsed(app, b, attempts[2].body, parsed);
                failures.append("；GitHub API：未解析到方案（页面结构可能变化）");
            } else {
                failures.append("；GitHub API：").append(attempts[2].error);
            }
            String netError = failures.toString();

            // 失败：回退缓存（若有）。
            Result cache = readCache(app, b);
            if (cache.hasData()) {
                return new Result(b.id, cache.schemes, true, false, cache.updatedAt, netError);
            }
            // 首次使用、断网或源站不可用时，显示随 APK 分发的快照；仍会优先尝试联网更新。
            Result seed = readSeed(app, b);
            if (seed.hasData()) {
                return new Result(b.id, seed.schemes, true, false, 0L,
                        netError + "；显示内置方案快照（离线）");
            }
            String msg = netError;
            if (cache.error.length() > 0) msg = msg + "；缓存不可用：" + cache.error;
            else msg = msg + "；无本地缓存";
            if (seed.error.length() > 0) msg = msg + "；内置快照不可用：" + seed.error;
            return new Result(b.id, null, false, false, 0L, msg);
        } catch (Exception e) {
            return new Result(b.id, null, false, false, 0L,
                    "加载失败：" + e.getClass().getSimpleName()
                            + (e.getMessage() == null ? "" : "：" + e.getMessage()));
        }
    }

    /**
     * 同步刷新全部品牌（阻塞网络，按 brands() 顺序，不能在主线程调用）。
     * 单个品牌失败不会中断其他品牌。
     */
    public static List<Result> fetchAllSync(Context context, boolean force) {
        List<SchemeBrand> all = SchemeBrand.all();
        final Context app = appContext(context);
        List<Result> out = new ArrayList<Result>(all.size());
        if (app == null) {
            for (int i = 0; i < all.size(); i++) {
                out.add(new Result(all.get(i).id, null, false, false, 0L, "Context 为空"));
            }
            return Collections.unmodifiableList(out);
        }
        // 并行拉取（最多 4 个并发），避免 13 个文档串行时失败超时被放大 13 倍。
        List<Future<Result>> futures = new ArrayList<Future<Result>>(all.size());
        for (int i = 0; i < all.size(); i++) {
            final SchemeBrand b = all.get(i);
            try {
                futures.add(POOL.submit(new Callable<Result>() {
                    public Result call() {
                        try {
                            return fetchSync(app, b.id, force);
                        } catch (Throwable e) {
                            return new Result(b.id, null, false, false, 0L,
                                    "刷新失败：" + e.getClass().getSimpleName());
                        }
                    }
                }));
            } catch (RejectedExecutionException e) {
                futures.add(null);
            }
        }
        for (int i = 0; i < all.size(); i++) {
            Future<Result> f = futures.get(i);
            Result r;
            if (f == null) {
                r = new Result(all.get(i).id, null, false, false, 0L, "后台线程不可用");
            } else {
                try {
                    r = f.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    r = new Result(all.get(i).id, null, false, false, 0L, "刷新被中断");
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    r = new Result(all.get(i).id, null, false, false, 0L,
                            "刷新失败：" + cause.getClass().getSimpleName());
                }
            }
            out.add(r);
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * 异步刷新全部品牌；4 个后台线程并发拉取，结果按 brands() 顺序回调一次。
     * 回调在后台线程执行。force 目前同样都会联网。
     */
    public static void fetchAll(final Context context, final boolean force, final AllCallback callback) {
        if (callback == null) return;
        final Context app = appContext(context);
        Thread t = new Thread(new Runnable() {
            public void run() {
                List<SchemeBrand> all = SchemeBrand.all();
                final List<Result> results = new ArrayList<Result>(all.size());
                if (app == null) {
                    for (int i = 0; i < all.size(); i++) {
                        results.add(new Result(all.get(i).id, null, false, false, 0L, "Context 为空"));
                    }
                    callback.onDone(Collections.unmodifiableList(results));
                    return;
                }
                List<Future<Result>> futures = new ArrayList<Future<Result>>(all.size());
                for (int i = 0; i < all.size(); i++) {
                    final SchemeBrand b = all.get(i);
                    try {
                        futures.add(POOL.submit(new Callable<Result>() {
                            public Result call() {
                                try {
                                    return fetchSync(app, b.id, force);
                                } catch (Throwable e) {
                                    return new Result(b.id, null, false, false, 0L,
                                            "刷新失败：" + e.getClass().getSimpleName());
                                }
                            }
                        }));
                    } catch (RejectedExecutionException e) {
                        futures.add(null);
                    }
                }
                for (int i = 0; i < all.size(); i++) {
                    Future<Result> f = futures.get(i);
                    Result r;
                    if (f == null) {
                        r = new Result(all.get(i).id, null, false, false, 0L, "后台线程不可用");
                    } else {
                        try {
                            r = f.get();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            r = new Result(all.get(i).id, null, false, false, 0L, "刷新被中断");
                        } catch (ExecutionException e) {
                            Throwable cause = e.getCause() == null ? e : e.getCause();
                            r = new Result(all.get(i).id, null, false, false, 0L,
                                    "刷新失败：" + cause.getClass().getSimpleName());
                        }
                    }
                    results.add(r);
                }
                callback.onDone(Collections.unmodifiableList(results));
            }
        }, "scheme-index-all");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------- search APIs

    /**
     * 在一组已加载方案中本地搜索。query 按空白分词，所有词都要出现（AND），
     * 匹配 brand/brandName/device/model/status/loader/buildKernel/rawText（不区分大小写），
     * 按匹配位置打分排序（机型精确 > 机型前缀 > 机型/型号 > 品牌/loader > 其他）。
     * 空 query 返回全部（原顺序）。返回列表不可修改。
     */
    public static List<Scheme> search(List<Scheme> schemes, String query) {
        if (schemes == null || schemes.isEmpty()) return Collections.emptyList();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.length() == 0) {
            List<Scheme> all = new ArrayList<Scheme>(schemes.size());
            for (int i = 0; i < schemes.size(); i++) {
                if (schemes.get(i) != null) all.add(schemes.get(i));
            }
            return Collections.unmodifiableList(all);
        }
        String[] tokens = q.split("\\s+");
        List<Hit> hits = new ArrayList<Hit>();
        for (int i = 0; i < schemes.size(); i++) {
            Scheme s = schemes.get(i);
            if (s == null) continue;
            String dev = low(s.device);
            String mod = low(s.model);
            String brand = low(s.brand);
            String brandName = low(s.brandName);
            String status = low(s.status);
            String loader = low(s.loader);
            String build = low(s.buildKernel);
            String raw = low(s.rawText);
            String section = low(s.section);
            String hay = brand + "\n" + brandName + "\n" + dev + "\n" + mod + "\n"
                    + status + "\n" + loader + "\n" + build + "\n" + raw + "\n" + section;
            boolean all = true;
            int score = 0;
            for (int t = 0; t < tokens.length; t++) {
                String token = tokens[t];
                if (token.length() == 0) continue;
                if (!hay.contains(token)) {
                    all = false;
                    break;
                }
                score += scoreToken(token, dev, mod, brand, brandName, status, loader,
                        build, raw, section);
            }
            if (all) {
                // 整串查询命中（"xiaomi 14" 精确机型）优先于只逐词命中（"Xiaomi 14T Pro"）。
                score += scorePhrase(q, dev, mod, brand, brandName, status, loader, build, raw,
                        section);
            }
            if (all) hits.add(new Hit(s, score, i));
        }
        Collections.sort(hits, new Comparator<Hit>() {
            public int compare(Hit a, Hit b) {
                if (a.score != b.score) return b.score - a.score;
                return a.order - b.order;
            }
        });
        List<Scheme> out = new ArrayList<Scheme>(hits.size());
        for (int i = 0; i < hits.size(); i++) out.add(hits.get(i).scheme);
        return Collections.unmodifiableList(out);
    }

    /** 在所有品牌的本地缓存中搜索（不联网；有磁盘 IO）。 */
    public static List<Scheme> searchCached(Context context, String query) {
        return searchCached(context, null, query);
    }

    /**
     * 在指定品牌（brandIdOrNull 为空则全部品牌）的本地缓存中搜索（不联网）。
     * 未知品牌返回空列表。
     */
    public static List<Scheme> searchCached(Context context, String brandIdOrNull, String query) {
        List<Scheme> pool = new ArrayList<Scheme>();
        if (brandIdOrNull != null && brandIdOrNull.trim().length() > 0) {
            Result r = cached(context, brandIdOrNull.trim());
            pool.addAll(r.schemes);
        } else {
            List<Result> all = cachedAll(context);
            for (int i = 0; i < all.size(); i++) pool.addAll(all.get(i).schemes);
        }
        return search(pool, query);
    }

    /** GitHub 仓库搜索 API 入口（只拼 URL，不发起请求）。 */
    public static String githubApiSearchUrl(String query) {
        return GITHUB_API_SEARCH + Net.urlEncode(query == null ? "" : query.trim());
    }

    /** GitHub 代码搜索 API 入口（需要调用方自备鉴权；本类不请求）。 */
    public static String githubCodeSearchUrl(String query) {
        return GITHUB_API_CODE_SEARCH + Net.urlEncode(query == null ? "" : query.trim());
    }

    /** GitHub 网页搜索入口（仓库）。 */
    public static String githubWebSearchUrl(String query) {
        return GITHUB_WEB_SEARCH + Net.urlEncode(query == null ? "" : query.trim())
                + "&type=repositories";
    }

    // --------------------------------------------------------------- internal

    private static final class Hit {
        final Scheme scheme;
        final int score;
        final int order;

        Hit(Scheme scheme, int score, int order) {
            this.scheme = scheme;
            this.score = score;
            this.order = order;
        }
    }

    private static int scoreToken(String token, String dev, String mod, String brand,
                                  String brandName, String status, String loader,
                                  String build, String raw, String section) {
        int score = 0;
        if (dev.equals(token)) score += 120;
        else if (dev.startsWith(token)) score += 60;
        else if (dev.contains(token)) score += 40;
        if (mod.contains(token)) score += 30;
        if (brand.contains(token)) score += 25;
        if (brandName.contains(token)) score += 20;
        if (loader.contains(token)) score += 20;
        if (status.contains(token)) score += 12;
        if (section.contains(token)) score += 8;
        if (build.contains(token)) score += 8;
        if (raw.contains(token)) score += 2;
        return score;
    }

    private static int scorePhrase(String phrase, String dev, String mod, String brand,
                                   String brandName, String status, String loader,
                                   String build, String raw, String section) {
        int score = 0;
        if (dev.equals(phrase)) score += 300;
        else if (dev.startsWith(phrase)) score += 150;
        else if (dev.contains(phrase)) score += 80;
        if (mod.equals(phrase)) score += 100;
        else if (mod.contains(phrase)) score += 30;
        if (brandName.equals(phrase)) score += 60;
        if (loader.contains(phrase)) score += 30;
        if (build.contains(phrase)) score += 10;
        return score;
    }

    private static String low(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static Context appContext(Context c) {
        if (c == null) return null;
        try {
            Context app = c.getApplicationContext();
            return app != null ? app : c;
        } catch (Exception e) {
            return c;
        }
    }

    /**
     * 只读取随 APK 分发的方案快照，不联网、不写缓存。可在后台线程调用。
     */
    public static Result seed(Context context, String brandId) {
        SchemeBrand b = SchemeBrand.byId(brandId);
        if (b == null) return new Result(brandId, null, false, false, 0L, "未知品牌");
        Context app = appContext(context);
        if (app == null) return new Result(b.id, null, false, false, 0L, "Context 为空");
        return readSeed(app, b);
    }

    private static Result readSeed(Context app, SchemeBrand b) {
        InputStream is = null;
        try {
            is = app.getAssets().open("schemes/" + b.id + ".md");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = is.read(buf)) > 0) {
                if (total >= MAX_DOC_BYTES) break;
                int room = (int) Math.min(n, MAX_DOC_BYTES - total);
                out.write(buf, 0, room);
                total += room;
                if (total >= MAX_DOC_BYTES) break;
            }
            String body = new String(out.toByteArray(), StandardCharsets.UTF_8);
            List<Scheme> parsed = SchemeParser.parse(b.id, b.name, b.pageUrl, body);
            if (parsed.isEmpty()) return new Result(b.id, null, true, false, 0L, "内置快照没有可解析的方案");
            return new Result(b.id, Collections.unmodifiableList(new ArrayList<Scheme>(parsed)),
                    true, false, 0L, "");
        } catch (Exception e) {
            return new Result(b.id, null, true, false, 0L, e.getClass().getSimpleName());
        } finally {
            if (is != null) try { is.close(); } catch (Exception ignored) {}
        }
    }

    private static Result readCache(Context app, SchemeBrand b) {
        File dir = cacheDir(app);
        if (dir == null) return new Result(b.id, null, true, false, 0L, "无法访问应用文件目录");
        File file = new File(dir, b.id + ".md");
        synchronized (CACHE_LOCK) {
            if (!file.isFile() || file.length() == 0) {
                MEM.remove(b.id);
                return new Result(b.id, null, true, false, 0L, "");
            }
            long stamp = file.lastModified();
            long length = file.length();
            Map<String, Long> meta = readMetaLocked(dir);
            Long metaTs = meta.get(b.id);
            long updatedAt = metaTs == null || metaTs.longValue() <= 0L ? stamp : metaTs.longValue();

            MemEntry mem = MEM.get(b.id);
            if (mem != null && mem.stamp == stamp && mem.length == length) {
                return new Result(b.id, mem.schemes, true, false, updatedAt, "");
            }
            String body = readUtf8(file);
            if (body == null) {
                return new Result(b.id, null, true, false, updatedAt, "读取本地缓存失败");
            }
            List<Scheme> parsed = SchemeParser.parse(b.id, b.name, b.pageUrl, body);
            if (parsed.isEmpty()) {
                return new Result(b.id, null, true, false, updatedAt, "本地缓存没有可解析的方案");
            }
            List<Scheme> safe = Collections.unmodifiableList(new ArrayList<Scheme>(parsed));
            MEM.put(b.id, new MemEntry(stamp, length, safe));
            return new Result(b.id, safe, true, false, updatedAt, "");
        }
    }

    /**
     * 原子写缓存 + meta 更新时间 + 目录容量裁剪。返回写入时间（毫秒）；失败返回 0。
     */
    private static long writeCache(Context app, SchemeBrand b, String body) {
        File dir = cacheDir(app);
        if (dir == null) return 0L;
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_DOC_BYTES) return 0L;
        synchronized (CACHE_LOCK) {
            if (!dir.isDirectory() && !dir.mkdirs()) return 0L;
            File target = new File(dir, b.id + ".md");
            File tmp = new File(dir, b.id + ".md.tmp");
            FileOutputStream out = null;
            try {
                out = new FileOutputStream(tmp);
                out.write(data);
                out.flush();
                out.close();
                out = null;
                if (!tmp.renameTo(target)) {
                    if (target.exists()) target.delete();
                    if (!tmp.renameTo(target)) {
                        tmp.delete();
                        return 0L;
                    }
                }
            } catch (Exception e) {
                if (out != null) try { out.close(); } catch (Exception ignored) {}
                tmp.delete();
                return 0L;
            }
            long now = System.currentTimeMillis();
            target.setLastModified(now);
            Map<String, Long> meta = readMetaLocked(dir);
            meta.put(b.id, Long.valueOf(now));
            pruneLocked(dir, meta, b.id);
            writeMetaLocked(dir, meta);
            MEM.remove(b.id); // 由 fetchSync 在成功路径写入新解析结果；这里先失效旧值。
            return now;
        }
    }

    private static void pruneLocked(File dir, Map<String, Long> meta, String keepBrandId) {
        File[] files = dir.listFiles();
        if (files == null) return;
        List<File> docs = new ArrayList<File>();
        long total = 0L;
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            if (!f.isFile()) continue;
            if (f.getName().endsWith(".md")) {
                docs.add(f);
                total += f.length();
            }
        }
        while (total > MAX_CACHE_BYTES) {
            File victim = null;
            for (int i = 0; i < docs.size(); i++) {
                File f = docs.get(i);
                String name = f.getName();
                String id = name.substring(0, name.length() - 3);
                if (id.equals(keepBrandId)) continue;
                if (victim == null || f.lastModified() < victim.lastModified()) victim = f;
            }
            if (victim == null) break;
            long len = victim.length();
            String name = victim.getName();
            String id = name.substring(0, name.length() - 3);
            if (!victim.delete()) break;
            total -= len;
            docs.remove(victim);
            meta.remove(id);
        }
        // 清掉已经不存在的文件的 meta 记录。
        Iterator<Map.Entry<String, Long>> it = meta.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> e = it.next();
            if (!new File(dir, e.getKey() + ".md").isFile()) it.remove();
        }
    }

    private static Map<String, Long> readMetaLocked(File dir) {
        Map<String, Long> meta = new HashMap<String, Long>();
        File f = new File(dir, META_NAME);
        if (!f.isFile()) return meta;
        String text = readUtf8(f);
        if (text == null || text.length() == 0) return meta;
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0) continue;
            String[] parts = line.split("\t");
            if (parts.length < 2) continue;
            try {
                meta.put(parts[0], Long.valueOf(Long.parseLong(parts[1].trim())));
            } catch (Exception ignored) {}
        }
        return meta;
    }

    private static void writeMetaLocked(File dir, Map<String, Long> meta) {
        StringBuilder sb = new StringBuilder();
        List<String> keys = new ArrayList<String>(meta.keySet());
        Collections.sort(keys);
        for (int i = 0; i < keys.size(); i++) {
            String k = keys.get(i);
            Long v = meta.get(k);
            if (v == null) continue;
            sb.append(k).append('\t').append(v.longValue()).append('\n');
        }
        File tmp = new File(dir, META_NAME + ".tmp");
        File target = new File(dir, META_NAME);
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.close();
            out = null;
            if (!tmp.renameTo(target)) {
                if (target.exists()) target.delete();
                if (!tmp.renameTo(target)) tmp.delete();
            }
        } catch (Exception e) {
            if (out != null) try { out.close(); } catch (Exception ignored) {}
            tmp.delete();
        }
    }

    private static String readUtf8(File f) {
        InputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            long total = 0L;
            while ((n = in.read(buf)) > 0) {
                // 防御异常大文件；文档正常只有几十 KB。
                if (total + n > 2L * 1024L * 1024L) return null;
                out.write(buf, 0, n);
                total += n;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        }
    }
}
