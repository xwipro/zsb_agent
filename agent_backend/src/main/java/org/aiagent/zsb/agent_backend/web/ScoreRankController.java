package org.aiagent.zsb.agent_backend.web;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.aiagent.zsb.agent_backend.location.LocationService;
import org.aiagent.zsb.agent_backend.score.NoticePdfService;
import org.aiagent.zsb.agent_backend.score.ScoreRankDtos.ScoreRankDto;
import org.aiagent.zsb.agent_backend.score.ScoreRankService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 一分一档（成绩分段统计表）查询入口。
 *
 * <p>定位优先：前端传经纬度就按经纬度判省份；也可以直接传 province。
 * 返回官方公告地址（页面里带 PDF 附件），前端拿 url 自己决定是给链接还是内嵌预览。
 */
@RestController
@RequestMapping("/api")
public class ScoreRankController {

    private final ScoreRankService scoreRank;
    private final NoticePdfService noticePdf;
    private final LocationService location;

    public ScoreRankController(ScoreRankService scoreRank, NoticePdfService noticePdf, LocationService location) {
        this.scoreRank = scoreRank;
        this.noticePdf = noticePdf;
        this.location = location;
    }

    @GetMapping("/score-rank")
    public Map<String, Object> scoreRank(
            @RequestParam(required = false) String province,
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng) {

        String resolvedProvince = province;
        String city = null;
        if ((resolvedProvince == null || resolvedProvince.isBlank()) && lat != null && lng != null) {
            Map<String, Object> loc = location.resolve(lat, lng);
            resolvedProvince = String.valueOf(loc.getOrDefault("province", ""));
            city = String.valueOf(loc.getOrDefault("city", ""));
        }

        Optional<ScoreRankDto> dto = scoreRank.query(resolvedProvince, city, year);
        if (dto.isPresent()) return toMap(dto.get());

        // 没收录也要给前端的结构保持稳定，好让它显示「暂未收录」而不是报错
        Map<String, Object> empty = new LinkedHashMap<>();
        empty.put("province", resolvedProvince == null ? "" : resolvedProvince);
        empty.put("city", city);
        empty.put("authority", null);
        empty.put("homepage", null);
        empty.put("noticeHint", null);
        empty.put("year", null);
        empty.put("title", null);
        empty.put("url", null);
        empty.put("published", null);
        empty.put("categories", java.util.List.of());
        empty.put("latestYear", null);
        empty.put("tables", java.util.List.of());
        empty.put("pdfUrl", null);
        empty.put("note", "库里还没有「" + (resolvedProvince == null || resolvedProvince.isBlank() ? "该省" : resolvedProvince)
                + "」的一分一档官方地址，目前只收录了四川。");
        return empty;
    }

    /**
     * 把这一年的公告内容整理成前端能直接用的东西。
     *
     * <p>四川这种「公告正文贴一堆分段表截图」的情况，返回 {@code sections}
     * （按公告类别分好的段：理工农医类 / 非理工农医类 / 英语类 / 艺体类 / 退役大学生士兵，
     * 每段里是同源 jpg 列表），前端按段显示、按段切换；同一批图顺手拼成一份 PDF，
     * 地址在 {@code url}，带类别页，只给「导出 PDF」按钮用。
     * 生成失败也回 200，{@code note} 写原因，前端显示「暂时取不到」。同一份只做一次，已生成就直接给。
     */
    @GetMapping("/score-rank/pdf")
    public Map<String, Object> pdf(
            @RequestParam(required = false) String province,
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng) {

        String resolvedProvince = province;
        if ((resolvedProvince == null || resolvedProvince.isBlank()) && lat != null && lng != null) {
            resolvedProvince = String.valueOf(location.resolve(lat, lng).getOrDefault("province", ""));
        }

        Optional<NoticePdfService.PdfInfo> info = noticePdf.ensure(resolvedProvince, year);
        Map<String, Object> body = new LinkedHashMap<>();
        if (info.isEmpty()) {
            body.put("province", resolvedProvince == null ? "" : resolvedProvince);
            body.put("year", year);
            body.put("title", null);
            body.put("noticeUrl", null);
            body.put("url", null);
            body.put("pages", 0);
            body.put("bytes", 0);
            body.put("sections", java.util.List.of());
            body.put("note", "目前只收录了四川的一分一档，其他省份还没有官方地址。");
            return body;
        }
        NoticePdfService.PdfInfo p = info.get();
        body.put("province", p.province());
        body.put("year", p.year());
        body.put("title", p.title());
        body.put("noticeUrl", p.noticeUrl());
        body.put("url", p.url());
        body.put("pages", p.pages());
        body.put("bytes", p.bytes());
        body.put("sections", p.sections());
        body.put("note", p.note());
        return body;
    }

    private Map<String, Object> toMap(ScoreRankDto d) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("province", d.province());
        body.put("city", d.city());
        body.put("authority", d.authority());
        body.put("homepage", d.homepage());
        body.put("noticeHint", d.noticeHint());
        body.put("year", d.year());
        body.put("title", d.title());
        body.put("url", d.url());
        body.put("published", d.published());
        body.put("categories", d.categories());
        body.put("latestYear", d.latestYear());
        body.put("tables", d.tables());
        // 老前端不认这个字段也没关系；生成过就直接给地址，没生成过前端再调 /score-rank/pdf
        body.put("pdfUrl", noticePdf.builtUrl(d.province(), d.year()));
        body.put("note", d.note());
        return body;
    }
}
