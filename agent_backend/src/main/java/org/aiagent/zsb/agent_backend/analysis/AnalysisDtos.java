package org.aiagent.zsb.agent_backend.analysis;

import java.util.List;
import java.util.Map;

/** 院校分析的响应结构，字段与前端 Analysis 类型一一对应。 */
public final class AnalysisDtos {

    private AnalysisDtos() {}

    /** 一个专业某一年的计划与分数；同一专业最多回两年，前端按年份并排展示 */
    public record SchoolMajorStatDto(
            int year, Integer plan, Double minScore, Double avgScore, Double maxScore,
            Integer tuition, String campus) {}

    /** 该校里与你专科专业对口、且有招生数据的本科专业 */
    public record SchoolMajorDto(
            String name,
            String category,
            List<SchoolMajorStatDto> stats) {}

    /**
     * line = 该校对口专业里最新一年已公布的最低录取分；一个都没公布就是 null（前端只显示 -，不做推算）。
     * campus 只在这些对口专业同属一个校区时下发；website 是学校官网，前端点开自己核对招生章程。
     */
    public record SchoolDto(
            String name,
            Integer line,
            String type,
            String campus,
            String website,
            String reason,
            List<SchoolMajorDto> majors) {}

    public record TierDto(String level, List<SchoolDto> schools) {}

    /** 本专科对照目录里可报考的本科专业，按划线类别分组 */
    public record BachelorOptionDto(String code, String name) {}

    public record BachelorGroupDto(
            String cutCategory, String examSubjects, List<BachelorOptionDto> bachelor) {}

    public record AnalysisDto(
            String province,
            String major,
            String candidateType,
            int total,
            int full,
            double rate,
            int scaled,
            List<TierDto> tiers,
            Map<String, Integer> counts,
            List<String> advice,
            List<BachelorGroupDto> bachelorMajors,
            int bachelorTotal) {}

    public record SubjectScore(String name, Double score, Double full) {}

    public record AnalysisRequest(
            String province,
            String major,
            String candidateType,
            List<SubjectScore> subjects) {}
}
