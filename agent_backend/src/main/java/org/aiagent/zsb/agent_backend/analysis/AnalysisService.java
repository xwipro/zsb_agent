package org.aiagent.zsb.agent_backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.AnalysisDto;
import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.AnalysisRequest;
import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.BachelorGroupDto;
import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.BachelorOptionDto;
import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.SchoolDto;
import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.SchoolMajorDto;
import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.SchoolMajorStatDto;
import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.SubjectScore;
import org.aiagent.zsb.agent_backend.analysis.AnalysisDtos.TierDto;
import org.aiagent.zsb.agent_backend.school.Enrollment;
import org.aiagent.zsb.agent_backend.school.EnrollmentRepository;
import org.aiagent.zsb.agent_backend.school.MajorMapping;
import org.aiagent.zsb.agent_backend.school.MajorMappingRepository;
import org.aiagent.zsb.agent_backend.school.Province;
import org.aiagent.zsb.agent_backend.school.ProvinceRepository;
import org.aiagent.zsb.agent_backend.school.School;
import org.aiagent.zsb.agent_backend.school.SchoolRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 折算 450 分制后，按「专科专业可报的本科专业」在这些院校的真实录取分分档。
 * 现在只有三张业务表：院校表、招生表、专科→本科对照表，全部按名字直接查，不再多表联 id。
 */
@Service
public class AnalysisService {

    private static final int REF_FULL = 450;
    /** 每所院校卡片最多展示的对口本科专业数 */
    private static final int MAX_MAJORS_PER_SCHOOL = 5;
    /** 每张卡片最多回看几年（2026 + 2025） */
    private static final int MAX_YEARS = 2;
    private static final List<String> LEVELS = List.of("冲刺", "稳妥", "保底");

    private final ProvinceRepository provinces;
    private final SchoolRepository schools;
    private final MajorMappingRepository mappings;
    private final EnrollmentRepository enrollments;
    private final AnalysisPlanner planner;
    /** 基准年：0 = 自动取最新；写死某年后只用这年及更早的数据 */
    private final int baseYear;

    public AnalysisService(
            ProvinceRepository provinces,
            SchoolRepository schools,
            MajorMappingRepository mappings,
            EnrollmentRepository enrollments,
            AnalysisPlanner planner,
            @Value("${app.analysis.base-year:0}") int baseYear) {
        this.provinces = provinces;
        this.schools = schools;
        this.mappings = mappings;
        this.enrollments = enrollments;
        this.planner = planner;
        this.baseYear = baseYear;
    }

    public AnalysisDto analyze(AnalysisRequest req) {
        if (req.province() == null || req.province().isBlank()) {
            throw new IllegalArgumentException("请先选择报考省份");
        }
        Province province = provinces.findAllByOrderBySortOrderAsc().stream()
                .filter(p -> p.getName().equals(req.province()) || p.getShortName().equals(req.province()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("示例库暂时没有该省份的数据"));

        List<SubjectScore> subjects = req.subjects() == null ? List.of() : req.subjects();
        double total = 0;
        double full = 0;
        for (SubjectScore s : subjects) {
            if (s == null || s.score() == null || s.full() == null || s.full() <= 0) continue;
            total += s.score();
            full += s.full();
        }
        double rate = full > 0 ? total / full : 0;
        int scaled = (int) Math.round(rate * REF_FULL);

        String candidateType = req.candidateType() == null || req.candidateType().isBlank()
                ? "普通" : req.candidateType();
        String batch = switch (candidateType) {
            case "建档立卡" -> "建档立卡";
            case "退役士兵" -> "退役士兵";
            default -> "普通";
        };

        String diplomaMajor = req.major() == null ? "" : req.major().trim();

        // 1. 专科专业 → 对照表 → 本科专业（按划线类别分组，供前端展示）
        List<BachelorGroupDto> bachelorGroups = new ArrayList<>();
        Set<String> bachelorNames = new LinkedHashSet<>();
        Map<String, String> categoryOf = new LinkedHashMap<>();
        if (!diplomaMajor.isBlank()) {
            List<MajorMapping> rows = mappings.findByDiplomaOrderByExamTypeAscBachelorAsc(diplomaMajor);
            Map<String, List<BachelorOptionDto>> grouped = new LinkedHashMap<>();
            for (MajorMapping m : rows) {
                if (!bachelorNames.add(m.getBachelor())) continue;
                String cut = m.getExamType() == null || m.getExamType().isBlank() ? "未分类" : m.getExamType();
                categoryOf.put(m.getBachelor(), cut);
                grouped.computeIfAbsent(cut, k -> new ArrayList<>())
                        .add(new BachelorOptionDto(m.getDiplomaCode(), m.getBachelor()));
            }
            String examSubjects = rows.isEmpty() ? null : rows.get(0).getExamSubjects();
            for (Map.Entry<String, List<BachelorOptionDto>> e : grouped.entrySet()) {
                bachelorGroups.add(new BachelorGroupDto(e.getKey(), examSubjects, e.getValue()));
            }
        }

        // 2. 招生表：这些本科专业 × 该类型的全部院校、全部年份
        List<Enrollment> rows = List.of();
        if (!bachelorNames.isEmpty()) {
            rows = enrollments.findByMajorsAndBatch(bachelorNames, batch);
            if (rows.isEmpty() && !"普通".equals(batch)) {
                rows = enrollments.findByMajorsAndBatch(bachelorNames, "普通");
            }
        }
        if (baseYear > 0) {
            rows = rows.stream().filter(r -> r.getYear() <= baseYear).toList();
        }

        Map<String, School> schoolByName = new LinkedHashMap<>();
        for (School s : schools.findAllByOrderByNameAsc()) schoolByName.put(s.getName(), s);

        // 2.5 归拢到院校：每个专业把最近两年并成 stats；院校线取最新一年已公布的最低分，没公布就留空
        // 没公布分数的院校也进候选池，交给模型综合最高分、最低分、计划量、办学层次判断难度，不再自己推分数线
        Map<String, List<Enrollment>> bySchool = new LinkedHashMap<>();
        for (Enrollment e : rows) {
            bySchool.computeIfAbsent(e.getSchool(), k -> new ArrayList<>()).add(e);
        }

        Map<String, List<SchoolMajorDto>> majorsBySchool = new LinkedHashMap<>();
        Map<String, Integer> lineBySchool = new LinkedHashMap<>();
        Map<String, Double> avgBySchool = new LinkedHashMap<>();
        for (Map.Entry<String, List<Enrollment>> e : bySchool.entrySet()) {
            Map<String, List<Enrollment>> byMajor = new LinkedHashMap<>();
            for (Enrollment row : e.getValue()) {
                byMajor.computeIfAbsent(row.getMajor(), k -> new ArrayList<>()).add(row);
            }
            List<SchoolMajorDto> majorDtos = new ArrayList<>();
            Integer schoolLine = null;
            Double schoolAvg = null;
            for (Map.Entry<String, List<Enrollment>> m : byMajor.entrySet()) {
                List<Enrollment> list = m.getValue();
                list.sort((a, b) -> b.getYear() - a.getYear());
                List<SchoolMajorStatDto> stats = new ArrayList<>();
                for (int i = 0; i < list.size() && i < MAX_YEARS; i++) {
                    Enrollment r = list.get(i);
                    Double score = r.getMinScore() != null && r.getMinScore() > 0 ? r.getMinScore() : null;
                    Double avg = r.getAvgScore() != null && r.getAvgScore() > 0 ? r.getAvgScore() : null;
                    Double maxScore = r.getMaxScore() != null && r.getMaxScore() > 0 ? r.getMaxScore() : null;
                    stats.add(new SchoolMajorStatDto(
                            r.getYear(), r.getPlan(), score, avg, maxScore, r.getTuition(), r.getCampus()));
                }
                majorDtos.add(new SchoolMajorDto(m.getKey(), categoryOf.get(m.getKey()), stats));
                Integer line = effectiveLine(stats);
                if (line != null) schoolLine = schoolLine == null ? line : Math.min(schoolLine, line);
                Double avg = latestAvg(stats);
                if (avg != null) schoolAvg = schoolAvg == null ? avg : Math.max(schoolAvg, avg);
            }
            if (majorDtos.isEmpty()) continue;
            majorDtos.sort((a, b) -> {
                Integer x = effectiveLine(a.stats());
                Integer y = effectiveLine(b.stats());
                return Integer.compare(x == null ? Integer.MAX_VALUE : x, y == null ? Integer.MAX_VALUE : y);
            });
            majorsBySchool.put(e.getKey(), majorDtos);
            lineBySchool.put(e.getKey(), schoolLine);
            avgBySchool.put(e.getKey(), schoolAvg);
        }

        List<Ranked> ranking = new ArrayList<>();
        for (Map.Entry<String, Integer> e : lineBySchool.entrySet()) {
            ranking.add(new Ranked(schoolOf(e.getKey(), schoolByName), e.getValue(), avgBySchool.get(e.getKey())));
        }
        // 有分数的按分数降序；一个分数都没公布的排最后，交给模型按计划和办学层次判断
        ranking.sort((a, b) -> {
            if (a.line() == null && b.line() == null) return 0;
            if (a.line() == null) return 1;
            if (b.line() == null) return -1;
            return b.line() - a.line();
        });

        Map<String, Ranked> byName = new LinkedHashMap<>();
        for (Ranked r : ranking) byName.put(r.school().getName(), r);

        Integer latestYear = baseYear > 0 ? baseYear : enrollments.maxYear();

        Optional<AnalysisPlanner.Plan> plan = planner.plan(
                province.getName(), diplomaMajor, candidateType, scaled,
                toCandidates(ranking, majorsBySchool));

        // 1) 先按模型给的档内顺序排，模型没提到的院校按分数从高到低接在后面（一所都不丢）
        List<String> ordered = new ArrayList<>();
        Map<String, String> aiTier = new LinkedHashMap<>();
        Map<String, String> aiReason = new LinkedHashMap<>();
        if (plan.isPresent()) {
            for (AnalysisPlanner.TierPlan tierPlan : plan.get().tiers()) {
                for (AnalysisPlanner.SchoolPlan sp : tierPlan.schools()) {
                    if (!byName.containsKey(sp.name()) || aiTier.containsKey(sp.name())) continue;
                    aiTier.put(sp.name(), tierPlan.level());
                    aiReason.put(sp.name(), sp.reason());
                    ordered.add(sp.name());
                }
            }
        }
        for (Ranked r : ranking) {
            if (!aiTier.containsKey(r.school().getName())) ordered.add(r.school().getName());
        }

        // 2) 分数硬约束：模型可以更谨慎，但不能把平均分远高于考生的院校说成稳妥
        Map<String, List<SchoolDto>> tiered = new LinkedHashMap<>();
        for (String level : LEVELS) tiered.put(level, new ArrayList<>());
        for (String name : ordered) {
            Ranked r = byName.get(name);
            tiered.get(guardTier(aiTier.get(name), r, scaled))
                    .add(toDto(r.school(), r.line(), majorsBySchool, aiReason.getOrDefault(name, "")));
        }
        List<TierDto> tiers = LEVELS.stream()
                .map(level -> new TierDto(level, tiered.get(level)))
                .toList();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (TierDto t : tiers) counts.put(t.level(), t.schools().size());

        List<String> advice = plan.map(p -> sanitizeAdvice(new ArrayList<>(p.advice()))).orElseGet(ArrayList::new);
        if (advice.isEmpty()) {
            advice = buildAdvice(scaled, candidateType, batch, diplomaMajor,
                    tiers, counts, ranking.size(), bachelorNames.size(), latestYear);
        } else {
            boolean ordersMentioned = advice.stream().anyMatch(a ->
                    (a.contains("顺序") || a.contains("排序") || a.contains("梯度") || a.contains("从高到低"))
                            && (a.contains("冲刺") || a.contains("冲稳保")));
            if (!ordersMentioned) {
                advice.add("志愿顺序按「冲刺 → 稳妥 → 保底」从上往下排，冲刺别超过两个，保底至少留一个。");
            }
            advice.add(dataCoverageHint(batch, latestYear));
        }

        return new AnalysisDto(
                province.getName(), diplomaMajor, candidateType,
                (int) Math.round(total), (int) Math.round(full),
                Math.round(rate * 10000) / 10000.0, scaled,
                tiers, counts, advice, bachelorGroups, bachelorNames.size());
    }

    private record Ranked(School school, Integer line, Double avg) {}

    /** 院校表里有就带上性质、榜单名次、官网这些元信息；没有也别让院校消失 */
    private School schoolOf(String name, Map<String, School> byName) {
        School s = byName.get(name);
        if (s != null) return s;
        School fallback = new School();
        fallback.setName(name);
        fallback.setType("公办");
        return fallback;
    }

    /**
     * 模型档位 vs 分数规则的合成：规则判冲刺就一定冲刺（不能把录不上的说成稳妥），
     * 其余情况尊重模型的综合判断（它会看排名、计划量、分数区间）。
     */
    private String guardTier(String aiLevel, Ranked r, int scaled) {
        String rule = scoreTier(r, scaled);
        if (rule == null) return guardNoScore(aiLevel, r.school());
        if ("冲刺".equals(rule)) return "冲刺";
        if (aiLevel != null) return aiLevel;
        return rule;
    }

    /**
     * 只用分数得到的档位：锚点优先取平均分（最低分常是捡漏个例，平均分才代表正常录取水平），
     * 没平均分退到最低分；一个分都没有返回 null，交回模型按排名和计划判断。
     */
    private String scoreTier(Ranked r, int scaled) {
        Integer line = r.line();
        if (line != null && line > scaled + 25) return "冲刺";
        Double avg = r.avg();
        Double anchor = avg != null ? avg : (line == null ? null : line.doubleValue());
        if (anchor == null) return null;
        double diff = anchor - scaled;
        if (diff > 12) return "冲刺";
        if (diff > -30) return "稳妥";
        return "保底";
    }

    /**
     * 没公布分数也没关系，但不能"计划少就冲刺"：攀枝花学院建档立卡 2 个名额、一个分都没公布，
     * 一上来就塞冲刺档会误导人。只有全国榜前 280 / 民办榜前 20 的强校才允许无分进冲刺，其余压到稳妥。
     */
    private String guardNoScore(String aiLevel, School school) {
        String level = aiLevel == null ? "稳妥" : aiLevel;
        if (!"冲刺".equals(level)) return level;
        Integer rank = school.getRank();
        String scope = school.getRankScope();
        boolean strong = rank != null && ("全国".equals(scope) ? rank <= 280 : rank <= 20);
        return strong ? "冲刺" : "稳妥";
    }

    /** 专业的参考分：取最近一个已经公布分数年份的最低分；全是空就是 null */
    private Integer effectiveLine(List<SchoolMajorStatDto> stats) {
        for (SchoolMajorStatDto st : stats) {
            if (st.minScore() != null && st.minScore() > 0) return (int) Math.round(st.minScore());
        }
        return null;
    }

    /** 专业的平均分：取最近一个已公布的平均分 */
    private Double latestAvg(List<SchoolMajorStatDto> stats) {
        for (SchoolMajorStatDto st : stats) {
            if (st.avgScore() != null && st.avgScore() > 0) return st.avgScore();
        }
        return null;
    }

    private List<String> buildAdvice(
            int scaled, String candidateType, String batch, String diplomaMajor,
            List<TierDto> tiers, Map<String, Integer> counts,
            int matchedSchools, int bachelorCount, Integer latestYear) {
        List<String> advice = new ArrayList<>();
        if (bachelorCount == 0) {
            advice.add("对照目录里没找到「" + (diplomaMajor.isBlank() ? "该专科专业" : diplomaMajor)
                    + "」，先确认专业名称是否为国标名称，再重新分析。");
            return advice;
        }
        if (matchedSchools == 0) {
            advice.add("「" + diplomaMajor + "」可报 " + bachelorCount
                    + " 个本科专业，但这些专业在四川各院校还没有公布分数，暂无法分档。");
            advice.add(dataCoverageHint(batch, latestYear));
            return advice;
        }

        String batchLabel = "普通".equals(batch) ? "普通考生批" : batch + "批";
        long unknownCount = tiers.stream()
                .flatMap(t -> t.schools().stream())
                .filter(s -> s.line() == null)
                .count();
        advice.add("按 " + batchLabel + " 的分数：共 " + matchedSchools + " 所院校招你「" + diplomaMajor
                + "」可报的 " + bachelorCount + " 个本科专业，梯队是综合最低分、最高分、招生计划和院校层次排的"
                + (unknownCount > 0 ? "（其中 " + unknownCount + " 所还没公布最低分，只按计划和层次估位置）" : "") + "。");

        if (counts.getOrDefault("冲刺", 0) > 0 && tiers.get(0).schools().get(0).line() != null) {
            SchoolDto hard = tiers.get(0).schools().get(0);
            advice.add(hard.name() + " 比你折算分高 " + (hard.line() - scaled)
                    + " 分，放志愿表最前面冲一冲，记得勾选服从专业调剂。");
        }
        if (counts.getOrDefault("稳妥", 0) > 0 && !tiers.get(1).schools().isEmpty()
                && tiers.get(1).schools().get(0).line() != null) {
            SchoolDto steady = tiers.get(1).schools().get(0);
            int gap = scaled - steady.line();
            advice.add(steady.name() + (gap >= 0 ? " 与你的分只差 " + gap + " 分" : " 比你略高 " + (-gap) + " 分")
                    + "，稳妥档里优先填它，专业选择余地也最大。");
        } else {
            advice.add("稳妥档暂时是空的：你的分数卡在冲刺和保底之间，尽量把保底院校提到第 2、3 志愿，别让志愿表断档。");
        }
        if (counts.getOrDefault("保底", 0) > 0 && !tiers.get(2).schools().isEmpty()
                && tiers.get(2).schools().get(0).line() != null) {
            SchoolDto safe = tiers.get(2).schools().get(0);
            advice.add(safe.name() + " 比你低 " + (scaled - safe.line())
                    + " 分，兜底足够，放在志愿表最后一位。");
        }
        if ("退役士兵".equals(candidateType)) {
            advice.add("退役士兵走单列计划、单独划线，退役批次分数与普通批不可直接比较，报名前先看本省退役士兵招生办法。");
        } else if ("建档立卡".equals(candidateType)) {
            advice.add("建档立卡是单列专项计划，专项线与普通批分开，别漏填专项批次。");
        }
        if (counts.getOrDefault("冲刺", 0) == 0) {
            advice.add("已收录院校里没有比你分更高的对口专业，第一个志愿可以直接从稳妥档起步，把冲刺名额匀给保底。");
        } else {
            advice.add("志愿表按「冲 " + counts.getOrDefault("冲刺", 0) + " / 稳 "
                    + counts.getOrDefault("稳妥", 0) + " / 保 " + counts.getOrDefault("保底", 0)
                    + "」铺开，冲刺别超过两个，保底至少留一个。");
        }
        advice.add(dataCoverageHint(batch, latestYear));
        return advice;
    }

    /** 模型偶尔写出「稳妥放冲刺前面」这种反了的顺序，志愿表从高到低是硬常识，直接丢掉这类句子 */
    private List<String> sanitizeAdvice(List<String> advice) {
        List<String> kept = new ArrayList<>();
        for (String a : advice) {
            if (a == null || a.isBlank()) continue;
            boolean wrongOrder = (a.contains("稳妥") && a.contains("冲刺")
                    && (a.contains("之前") || a.contains("前面") || a.contains("先于") || a.contains("先填")))
                    || (a.contains("保底") && (a.contains("第一志愿") || a.contains("提到最前")));
            if (wrongOrder) continue;
            kept.add(a);
        }
        return kept;
    }

    private String dataCoverageHint(String batch, Integer latestYear) {
        String yearText = latestYear == null ? "" : "（" + latestYear + " 年计划 + 近两年分数）";
        return "数据范围" + yearText + "为已收录分专业招生的院校（"
                + ("普通".equals(batch) ? "普通考生批" : batch + "批")
                + "）；最低分没公布的专业一律留空显示 -，不推算。";
    }

    /** 交给模型判断难度的候选院校：性质、榜单名次、校区、各专业最近一年的计划、最低分、平均分、最高分、学费 */
    private List<AnalysisPlanner.Candidate> toCandidates(
            List<Ranked> list, Map<String, List<SchoolMajorDto>> majorsBySchool) {
        List<AnalysisPlanner.Candidate> candidates = new ArrayList<>();
        for (Ranked item : list) {
            School school = item.school();
            List<AnalysisPlanner.Row> rows = new ArrayList<>();
            for (SchoolMajorDto m : majorsBySchool.getOrDefault(school.getName(), List.of())) {
                if (rows.size() >= MAX_MAJORS_PER_SCHOOL) break;
                SchoolMajorStatDto latest = m.stats().isEmpty() ? null : m.stats().get(0);
                if (latest == null) continue;
                rows.add(new AnalysisPlanner.Row(m.name(), latest.plan(),
                        latest.minScore(), latest.avgScore(), latest.maxScore(), latest.tuition()));
            }
            if (rows.isEmpty()) continue;
            candidates.add(new AnalysisPlanner.Candidate(
                    school.getName(), school.getType(),
                    campusOf(majorsBySchool.getOrDefault(school.getName(), List.of())
                            .stream().flatMap(m -> m.stats().stream()).toList()),
                    school.getRank(), school.getRankScope(),
                    item.line(), item.avg(), rows));
        }
        return candidates;
    }

    private List<SchoolDto> toDtos(List<Ranked> list, Map<String, List<SchoolMajorDto>> majorsBySchool) {
        return list.stream().map(r -> toDto(r.school(), r.line(), majorsBySchool, "")).toList();
    }

    private SchoolDto toDto(
            School s, Integer line, Map<String, List<SchoolMajorDto>> majorsBySchool, String reason) {
        List<SchoolMajorDto> majors = new ArrayList<>();
        Set<String> campuses = new LinkedHashSet<>();
        for (SchoolMajorDto m : majorsBySchool.getOrDefault(s.getName(), List.of())) {
            if (majors.size() >= MAX_MAJORS_PER_SCHOOL) break;
            majors.add(m);
            String campus = campusOf(m.stats());
            if (campus != null) campuses.add(campus);
        }
        // 这些专业都在同一个校区才把校区挂到校名后面，多个校区就让专业行自己带
        String campus = campuses.size() == 1 ? campuses.iterator().next() : null;
        return new SchoolDto(s.getName(), line, s.getType(), campus, s.getWebsite(), reason, majors);
    }

    /** 专业行展示的校区：取最近一年填了校区的那条 */
    private String campusOf(List<SchoolMajorStatDto> stats) {
        Set<String> distinct = new LinkedHashSet<>();
        for (SchoolMajorStatDto st : stats) {
            if (st.campus() != null && !st.campus().isBlank()) distinct.add(st.campus());
        }
        return distinct.size() == 1 ? distinct.iterator().next() : null;
    }
}
