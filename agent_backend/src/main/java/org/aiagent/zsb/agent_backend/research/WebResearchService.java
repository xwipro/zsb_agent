package org.aiagent.zsb.agent_backend.research;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * 联网取料：直抓四川省教育考试院「普通高校专升本考试」栏目（38 条公告，实时），
 * 按问题关键词挑公告、抓正文，拼成给模型看的「最新官方资料」。
 * 栏目抓不到时回退 360 搜索的标题与摘要，永远不让聊天因为联网失败而中断。
 */
@Service
public class WebResearchService {

    private static final Logger log = LoggerFactory.getLogger(WebResearchService.class);
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36";
    private static final String PORTAL = "https://www.sceea.cn/Html/ExamEnrollment.html";

    private static final Pattern PANEL = Pattern.compile("data-exam=\"zhuanshengben\"");
    private static final Pattern ITEM = Pattern.compile(
            "(?s)<div class=\"consult-item\".*?</div>\\s*(?=<div class=\"consult-item\"|</div>)");
    private static final Pattern ITEM_LINK =
            Pattern.compile("(?s)<a[^>]*href=\"(/Html/\\d{6}/Newsdetail_\\d+[^\"]*)\"[^>]*>(.*?)</a>");
    private static final Pattern ITEM_DATE =
            Pattern.compile("(?s)consult-date[^>]*>\\s*([^<]{4,24})\\s*<");
    private static final Pattern RES_BLOCK = Pattern.compile("(?s)<li class=\"res-list.*?</li>");
    private static final Pattern RES_TITLE =
            Pattern.compile("(?s)<h3[^>]*>.*?<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>");
    private static final Pattern RES_CITE = Pattern.compile("(?s)class=\"res-linkinfo\"[^>]*>(.*?)</");

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private final Map<String, CacheEntry> contextCache = new ConcurrentHashMap<>();
    private final Map<String, CacheEntry> bodyCache = new ConcurrentHashMap<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "research-pool");
        t.setDaemon(true);
        return t;
    });
    private final ScheduledExecutorService warmer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "research-warm");
        t.setDaemon(true);
        return t;
    });
    private volatile List<Notice> noticeCache = List.of();
    private volatile Instant noticeAt = Instant.EPOCH;

    private record CacheEntry(String value, Instant at) {}

    public record Notice(String title, String date, String url) {}

    private record Hit(String title, String date, String url, String body) {}

    /** 给模型的上下文；任何异常都降级成「没查到」而不是抛出去 */
    public String contextFor(String question, String province, String city) {
        String key = question + "|" + province + "|" + city;
        CacheEntry cached = contextCache.get(key);
        if (cached != null && Duration.between(cached.at(), Instant.now()).toMinutes() < 20) {
            return cached.value();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("检索时间：").append(Instant.now().atZone(ZoneId.of("Asia/Shanghai")).toLocalDate())
                .append("；考生所在地：")
                .append(province == null || province.isBlank() ? "四川省" : province)
                .append(city == null || city.isBlank() ? "" : "·" + city)
                .append("\n");

        List<Notice> notices = notices();
        if (notices.isEmpty()) {
            sb.append("栏目页暂时抓不到，本轮没有官方资料。\n");
        } else {
            sb.append("\n【四川省教育考试院「普通高校专升本考试」栏目最新公告，共 ")
                    .append(notices.size()).append(" 条】\n");
            int top = Math.min(6, notices.size());
            for (int i = 0; i < top; i++) {
                Notice n = notices.get(i);
                sb.append("- ").append(n.date()).append("　").append(n.title()).append("\n");
            }

            List<Notice> picked = pickNotices(notices, question);
            // 正文并行抓，但请求线程最多等 1.5 秒：抓得回来就带上原文，抓不回来先用标题，
            // 后台线程会继续抓完并写进缓存，下一次问同主题就零等待。
            List<CompletableFuture<Map.Entry<Notice, String>>> futures = picked.stream()
                    .map(n -> CompletableFuture.supplyAsync(() -> Map.entry(n, fetchBody(n.url())), pool))
                    .toList();
            long deadline = System.currentTimeMillis() + 1500;
            for (int i = 0; i < futures.size(); i++) {
                Map.Entry<Notice, String> entry = null;
                try {
                    long left = Math.max(0, deadline - System.currentTimeMillis());
                    entry = futures.get(i).get(left, TimeUnit.MILLISECONDS);
                } catch (Exception ignore) {
                    entry = null;
                }
                Notice n = entry == null ? picked.get(i) : entry.getKey();
                String body = entry == null ? null : entry.getValue();
                if (body == null || body.isBlank()) continue;
                sb.append("\n【").append(n.title()).append("（发布 ").append(n.date()).append("）】\n")
                        .append(body, 0, Math.min(3500, body.length())).append("\n");
            }
        }

        List<Hit> backup;
        try {
            // 搜索结果只作线索，最多等 600 毫秒，超时就跳过，不拖慢首字
            backup = CompletableFuture
                    .supplyAsync(() -> soSearch(question + " 四川 专升本", 3), pool)
                    .get(600, TimeUnit.MILLISECONDS);
        } catch (Exception ignore) {
            backup = List.of();
        }
        if (!backup.isEmpty()) {
            sb.append("\n【网络搜索结果（仅标题，作线索，不作依据）】\n");
            for (Hit h : backup) sb.append("- ").append(h.title()).append("\n");
        }

        String value = sb.toString();
        contextCache.put(key, new CacheEntry(value, Instant.now()));
        return value;
    }

    /** 专升本栏目全部公告，缓存 30 分钟；过期时先用旧列表，后台再刷新 */
    public List<Notice> notices() {
        boolean fresh = Instant.now().minusSeconds(1800).isBefore(noticeAt) && !noticeCache.isEmpty();
        if (fresh) return noticeCache;
        if (!noticeCache.isEmpty()) {
            // 过期了也别让用户等：先返回旧列表，后台刷新
            pool.submit(this::refreshNotices);
            return noticeCache;
        }
        refreshNotices();
        return noticeCache;
    }

    private void refreshNotices() {
        List<Notice> list = new ArrayList<>();
        try {
            String html = get(PORTAL, 15);
            Matcher panel = PANEL.matcher(html);
            if (!panel.find()) return;
            String tail = html.substring(panel.start());
            int end = tail.indexOf("data-exam=\"feixueli\"");
            String section = end > 0 ? tail.substring(0, end) : tail;

            Matcher link = ITEM_LINK.matcher(section);
            Matcher date = ITEM_DATE.matcher(section);
            List<String> dates = new ArrayList<>();
            int expected = 0;
            while (date.find()) dates.add(date.group(1).trim());
            // 日期和条目是平行出现的，按出现顺序配对
            int dateIndex = 0;
            while (link.find() && dates.size() > dateIndex && list.size() < 40) {
                String title = strip(link.group(2));
                if (title.length() < 4) continue;
                list.add(new Notice(title, dates.get(dateIndex++), "https://www.sceea.cn" + link.group(1)));
            }
            noticeCache = list;
            noticeAt = Instant.now();
        } catch (Exception e) {
            log.warn("专升本栏目抓取失败：{}", e.getMessage());
            return;
        }
        if (!list.isEmpty()) {
            noticeCache = list;
            noticeAt = Instant.now();
        }
    }

    /** 按问题里的关键词给公告打分，取最相关的两三条 */
    private List<Notice> pickNotices(List<Notice> notices, String question) {
        String q = question == null ? "" : question;
        Map<String, Integer> weight = new LinkedHashMap<>();
        weight.put("报名", 3);
        weight.put("条件", 3);
        weight.put("科目", 2);
        weight.put("考试", 2);
        weight.put("时间", 2);
        weight.put("毕业", 2);
        weight.put("学位", 2);
        weight.put("免试", 3);
        weight.put("退役", 3);
        weight.put("建档立卡", 3);
        weight.put("成绩", 2);
        weight.put("录取", 2);
        weight.put("计划", 2);
        weight.put("征集", 1);
        weight.put("大纲", 2);

        List<Notice> scored = new ArrayList<>(notices);
        scored.sort((a, b) -> score(b, q, weight) - score(a, q, weight));
        List<Notice> picked = new ArrayList<>();
        for (Notice n : scored) {
            if (picked.size() >= 2) break;
            if (score(n, q, weight) <= 0 && !picked.isEmpty()) continue;
            picked.add(n);
        }
        if (picked.isEmpty()) {
            // 兜底：最新两条就是当年的报名通告与实施规定
            picked.addAll(notices.subList(0, Math.min(2, notices.size())));
        }
        return picked;
    }

    private int score(Notice n, String q, Map<String, Integer> weight) {
        int s = 0;
        for (Map.Entry<String, Integer> e : weight.entrySet()) {
            if (q.contains(e.getKey()) && n.title().contains(e.getKey())) s += e.getValue() * 2;
            if (n.title().contains(e.getKey())) s += 1;
        }
        if (n.title().contains("2027")) s += 2;
        return s;
    }

    private String fetchBody(String url) {
        CacheEntry cached = bodyCache.get(url);
        if (cached != null && Duration.between(cached.at(), Instant.now()).toMinutes() < 30) {
            return cached.value();
        }
        try {
            HttpResponse<String> res = fetch(url, 6);
            if (res == null) return cached == null ? null : cached.value();
            String text = extractText(res.body());
            bodyCache.put(url, new CacheEntry(text, Instant.now()));
            return text;
        } catch (Exception e) {
            return cached == null ? null : cached.value();
        }
    }

    /** 后台预热：启动就把栏目和前几条正文抓好，用户第一句提问不必等联网 */
    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        try {
            refresh();
        } catch (Exception e) {
            log.warn("预热失败：{}", e.getMessage());
        }
        warmer.scheduleWithFixedDelay(() -> {
            try {
                refresh();
            } catch (Exception e) {
                log.warn("定时刷新失败：{}", e.getMessage());
            }
        }, 15, 15, TimeUnit.MINUTES);
    }

    /** 刷新栏目与最近几条公告正文，交给后台线程跑（不与请求线程共用抓取池，避免互相等待） */
    private void refresh() {
        warmer.submit(() -> {
            for (String q : List.of("四川专升本报名时间", "四川专升本报名条件", "四川专升本考试科目", "四川专升本毕业证")) {
                try {
                    contextFor(q, "四川省", "成都市");
                } catch (Exception e) {
                    log.warn("预热抓取失败：{}", e.getMessage());
                }
            }
        });
    }

    /** 360 搜索，只取标题与来源域名（跳转链接拿不到正文，不当依据） */
    private List<Hit> soSearch(String query, int limit) {
        List<Hit> result = new ArrayList<>();
        try {
            String url = "https://www.so.com/s?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
            String html = get(url, 12);
            Matcher blocks = RES_BLOCK.matcher(html);
            while (blocks.find() && result.size() < limit) {
                String block = blocks.group();
                Matcher t = RES_TITLE.matcher(block);
                if (!t.find()) continue;
                String title = strip(t.group(2));
                if (title.isBlank() || title.contains("Loading") || title.length() < 6) continue;
                Matcher cite = RES_CITE.matcher(block);
                String host = cite.find() ? strip(cite.group(1)) : "";
                result.add(new Hit(title, "", "", host));
            }
        } catch (Exception e) {
            log.warn("搜索兜底失败：{}", e.getMessage());
        }
        return result;
    }

    private boolean isOfficial(String host) {
        if (host == null || host.isBlank()) return false;
        String h = host.toLowerCase();
        return h.endsWith("sceea.cn") || h.endsWith("gov.cn") || h.endsWith("edu.cn");
    }

    private String get(String url, int timeoutSeconds) throws Exception {
        HttpResponse<String> res = fetch(url, timeoutSeconds);
        return res == null ? "" : res.body();
    }

    private HttpResponse<String> fetch(String url, int timeoutSeconds) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("User-Agent", UA)
                    .header("Accept-Language", "zh-CN,zh;q=0.9")
                    .GET()
                    .build();
            HttpResponse<String> res = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return res.statusCode() >= 400 ? null : res;
        } catch (Exception e) {
            return null;
        }
    }

    /** 去脚本样式、去标签、压缩空白，并砍掉页面导航 */
    static String extractText(String html) {
        String text = html
                .replaceAll("(?s)<script.*?</script>", " ")
                .replaceAll("(?s)<style.*?</style>", " ")
                .replaceAll("(?s)<!--.*?-->", " ")
                .replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#183;", "·");
        text = text.replaceAll("\\s+", " ").trim();
        // 标签被替换成空格后会把汉字拆开，压缩掉汉字之间的空白
        text = text.replaceAll("(?<=[\\u4e00-\\u9fa5])\\s+(?=[\\u4e00-\\u9fa5])", "");
        text = text.replaceAll("\\s+([，。；：、）】])", "$1").replaceAll("([（【])\\s+", "$1");
        int idx = text.indexOf("日期:");
        if (idx > 0 && idx < 3000) text = text.substring(idx);
        int tail = text.indexOf("分享到：");
        if (tail > 0) text = text.substring(Math.min(text.length(), tail + 5));
        return text.trim();
    }

    private static String strip(String html) {
        return html.replaceAll("<[^>]+>", " ").replaceAll("&nbsp;", " ")
                .replace("&#183;", "·").replaceAll("\\s+", " ").trim();
    }

    /**
     * 这句话要不要联网查最新资料。
     *
     * <p>只留真正依赖当年官方公告的词：报名、考试时间节点、条件、政策变动。
     * 院校名单、分专业录取分、招生计划、考试科目这类库里能查到的，一律不联网——
     * 交给模型的查库工具，省掉 1–2 秒抓取时间，也避免联网噪声盖过库内事实。
     */
    public static boolean needsFresh(String message) {
        if (message == null) return false;
        String m = message.toLowerCase();
        String[] keys = {
            "报名", "什么时候", "考试时间", "时间", "条件", "政策", "通知", "公告", "怎么报",
            "最新", "今年", "明年", "今年度", "2026", "2027", "2028",
            "免试", "大纲", "改革", "扩招", "变动", "新增", "取消", "推迟"
        };
        for (String k : keys) if (m.contains(k)) return true;
        return false;
    }
}
