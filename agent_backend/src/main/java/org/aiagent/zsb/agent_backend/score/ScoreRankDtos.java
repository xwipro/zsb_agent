package org.aiagent.zsb.agent_backend.score;

import java.util.List;

/** 一分一档（成绩分段统计表）查询结果，字段与前端一一对应。 */
public final class ScoreRankDtos {

    private ScoreRankDtos() {}

    /** 一年的公告：官方一条公告里通常按类别分几张表，url 就是公告页（里面带 PDF 附件） */
    public record TableDto(
            int year,
            String title,
            String url,
            String published,
            List<String> categories) {}

    /**
     * province / city 是定位或用户选择落到的地方；authority / homepage 是该省考试院。
     * year 是命中的年份，url 是这年的公告地址；tables 给出库里收录的全部年份，方便前端列年份切换。
     */
    public record ScoreRankDto(
            String province,
            String city,
            String authority,
            String homepage,
            String noticeHint,
            Integer year,
            String title,
            String url,
            String published,
            List<String> categories,
            Integer latestYear,
            List<TableDto> tables,
            String note) {}
}
