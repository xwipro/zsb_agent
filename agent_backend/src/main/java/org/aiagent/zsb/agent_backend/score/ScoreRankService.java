package org.aiagent.zsb.agent_backend.score;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.aiagent.zsb.agent_backend.score.ScoreRankDtos.ScoreRankDto;
import org.aiagent.zsb.agent_backend.score.ScoreRankDtos.TableDto;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.Yaml;

/**
 * 一分一档（成绩分段统计表）查询。
 *
 * <p>数据只有两类：该省考试院的官网入口 + 每年那条官方公告的地址，全部写死在
 * {@code resources/score-rank.yaml} 里，不爬第三方站点、不在代码里拼年份路径——
 * 考试院的公告编号（Newsdetail_4778 这类）没有规律，只能一条条核对过再录。
 * 用户定位到哪个省，就给哪个省的官方地址；官方还没发的年份直接说没有，不拿上一年的顶。
 */
@Service
public class ScoreRankService {

    /** 省份 -> 该省的一分一档入口 */
    private final Map<String, Entry> registry = new LinkedHashMap<>();

    private record Entry(String code, String authority, String homepage, String noticeHint, List<TableDto> tables) {}

    public ScoreRankService() {
        load();
    }

    @SuppressWarnings("unchecked")
    private void load() {
        try (InputStream in = new ClassPathResource("score-rank.yaml").getInputStream()) {
            Map<String, Object> root = new Yaml().load(in);
            Map<String, Object> provinces = (Map<String, Object>) root.get("provinces");
            if (provinces == null) return;
            for (Map.Entry<String, Object> e : provinces.entrySet()) {
                Map<String, Object> body = (Map<String, Object>) e.getValue();
                List<TableDto> tables = new ArrayList<>();
                Object rawTables = body.get("tables");
                if (rawTables instanceof List<?> list) {
                    for (Object item : list) {
                        Map<String, Object> t = (Map<String, Object>) item;
                        List<String> categories = new ArrayList<>();
                        if (t.get("categories") instanceof List<?> cats) {
                            for (Object c : cats) categories.add(String.valueOf(c));
                        }
                        tables.add(new TableDto(
                                asInt(t.get("year")),
                                asString(t.get("title")),
                                asString(t.get("url")),
                                asString(t.get("published")),
                                categories));
                    }
                }
                tables.sort(Comparator.comparingInt(TableDto::year).reversed());
                registry.put(e.getKey(), new Entry(
                        asString(body.get("code")),
                        asString(body.get("authority")),
                        asString(body.get("homepage")),
                        asString(body.get("noticeHint")),
                        List.copyOf(tables)));
            }
        } catch (Exception ex) {
            throw new IllegalStateException("读取 resources/score-rank.yaml 失败", ex);
        }
    }

    /** 有数据的一分一档省份（前端可用来判断要不要展示入口） */
    public List<String> provinces() {
        return List.copyOf(registry.keySet());
    }

    /** 该省的英文代号，只用于给本地缓存的 PDF 起 ASCII 文件名 */
    public String codeOf(String province) {
        String key = matchProvince(province);
        if (key == null) return "ZZ";
        String code = registry.get(key).code();
        return code == null || code.isBlank() ? "ZZ" : code.trim();
    }

    /**
     * 查一分一档入口。
     *
     * @param province 省份名（四川 / 四川省 都认，空则按 city 或不限）
     * @param city     定位到的市州，仅回显，不影响选哪家考试院
     * @param year     想看的年份，空则给最新一年；官方没发那一年就返回最新一年并在 note 里说明
     */
    public Optional<ScoreRankDto> query(String province, String city, Integer year) {
        String key = matchProvince(province);
        if (key == null) return Optional.empty();
        Entry entry = registry.get(key);
        if (entry.tables().isEmpty()) return Optional.empty();

        TableDto latest = entry.tables().get(0);
        TableDto hit = latest;
        String note = null;
        if (year != null) {
            TableDto found = entry.tables().stream()
                    .filter(t -> t.year() == year)
                    .findFirst()
                    .orElse(null);
            if (found != null) {
                hit = found;
            } else {
                note = "官方还没发布 " + year + " 年的成绩分段统计表，先给最新一年（" + latest.year()
                        + " 年）的官方地址；等考试院发文后补录。";
            }
        }
        if (note == null) {
            note = "一分一档由" + entry.authority() + "在每年成绩公布后发布，本系统收录官方公告地址，"
                    + "并把公告里的分段表整理成本地 PDF 供查看；分数段按类别分开，看自己那一类即可。";
        }

        return Optional.of(new ScoreRankDto(
                key, blankToNull(city), entry.authority(), entry.homepage(), entry.noticeHint(),
                hit.year(), hit.title(), hit.url(), hit.published(), hit.categories(),
                latest.year(), entry.tables(), note));
    }

    /** 给聊天用的纯文本 */
    public String describe(String province, Integer year) {
        Optional<ScoreRankDto> dto = query(province, null, year);
        if (dto.isEmpty()) {
            return "库里还没有「" + (province == null || province.isBlank() ? "该省" : province)
                    + "」的一分一档官方地址，只有四川收录了。";
        }
        ScoreRankDto d = dto.get();
        StringBuilder sb = new StringBuilder();
        sb.append(d.province()).append(" 一分一档（成绩分段统计表）").append(d.year()).append(" 年官方公告：")
                .append(d.url()).append('\n');
        sb.append("发布单位：").append(d.authority()).append("（").append(d.published()).append("）\n");
        sb.append("考试院官网：").append(d.homepage()).append('\n');
        if (d.categories() != null && !d.categories().isEmpty()) {
            sb.append("包含类别：").append(String.join("、", d.categories())).append('\n');
        }
        for (TableDto t : d.tables()) {
            if (t.year() != d.year()) sb.append("往年：").append(t.year()).append(" 年 ").append(t.url()).append('\n');
        }
        sb.append("说明：").append(d.note());
        return sb.toString().trim();
    }

    /** 四川 / 四川省 / 四川省成都市 都能对上 */
    private String matchProvince(String province) {
        if (province == null || province.isBlank()) {
            return registry.size() == 1 ? registry.keySet().iterator().next() : null;
        }
        String p = province.trim();
        if (registry.containsKey(p)) return p;
        for (String key : registry.keySet()) {
            String bare = key.replace("省", "").replace("市", "");
            if (p.equals(bare) || p.startsWith(bare) || bare.startsWith(p)) return key;
        }
        return null;
    }

    /** yaml 里没加引号的日期会被解析成 Date，这里统一说成 2026-04-27，别把 Date.toString 抛给前端 */
    private static String asString(Object o) {
        if (o == null) return null;
        if (o instanceof java.util.Date d) {
            return java.time.Instant.ofEpochMilli(d.getTime())
                    .atZone(java.time.ZoneId.of("Asia/Shanghai"))
                    .toLocalDate()
                    .toString();
        }
        return String.valueOf(o).trim();
    }

    private static int asInt(Object o) {
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
