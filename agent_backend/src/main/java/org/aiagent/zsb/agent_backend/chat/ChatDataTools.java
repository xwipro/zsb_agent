package org.aiagent.zsb.agent_backend.chat;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.aiagent.zsb.agent_backend.school.Enrollment;
import org.aiagent.zsb.agent_backend.school.EnrollmentRepository;
import org.aiagent.zsb.agent_backend.school.MajorMapping;
import org.aiagent.zsb.agent_backend.school.MajorMappingRepository;
import org.aiagent.zsb.agent_backend.school.Province;
import org.aiagent.zsb.agent_backend.school.ProvinceRepository;
import org.aiagent.zsb.agent_backend.school.School;
import org.aiagent.zsb.agent_backend.school.SchoolRepository;
import org.aiagent.zsb.agent_backend.score.ScoreRankService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 给大模型查库用的只读工具。
 *
 * <p>分工原则：院校、专业、录取分一律从三张业务表取，取不到就明确说没有；
 * 工具只回事实，不写建议，分档与说法由模型按系统提示词的口径自己整合。
 * 所有方法都限制返回行数，避免把整库灌进上下文。
 */
@Component
@Transactional(readOnly = true)
public class ChatDataTools {

    /** 单次工具调用最多回这么多行，超出提示模型缩小范围 */
    private static final int MAX_ROWS = 40;

    private final ProvinceRepository provinces;
    private final SchoolRepository schools;
    private final EnrollmentRepository enrollments;
    private final MajorMappingRepository mappings;
    private final ScoreRankService scoreRank;

    public ChatDataTools(
            ProvinceRepository provinces,
            SchoolRepository schools,
            EnrollmentRepository enrollments,
            MajorMappingRepository mappings,
            ScoreRankService scoreRank) {
        this.provinces = provinces;
        this.schools = schools;
        this.enrollments = enrollments;
        this.mappings = mappings;
        this.scoreRank = scoreRank;
    }

    @Tool("列出示例库已收录的省份，以及每个省的专科专业数、本科专业数、院校数、招生记录条数。用户没说省份或问“有哪些省份”时先调它。")
    public String listProvinces() {
        List<Province> all = provinces.findAllByOrderBySortOrderAsc();
        if (all.isEmpty()) return "库里暂无省份数据。";
        StringBuilder sb = new StringBuilder("库里收录的省份：\n");
        for (Province p : all) {
            long schoolCount = schools.count();
            Integer latest = enrollments.maxYear();
            sb.append("- ").append(p.getName())
                    .append("（简称 ").append(p.getShortName()).append("）")
                    .append("：专科专业 ").append(mappings.findDistinctDiplomas().size())
                    .append(" 个，本科专业 ").append(mappings.count())
                    .append(" 条对照，院校 ").append(schoolCount)
                    .append(" 所，招生记录 ").append(enrollments.count())
                    .append(" 条");
            if (latest != null) sb.append("（最新 ").append(latest).append(" 年）");
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    @Tool("按关键字查专科专业，返回专业名、专业大类、划线类别、考试科目。用户报了自己的专科专业时用它确认库里的标准专业名。")
    public String findDiplomaMajor(
            @P("报考省份名，例如 四川、四川省") String province,
            @P("专科专业名或关键字，例如 计算机应用技术、计算机；留空则列出部分专科专业") String keyword) {
        Province p = province(province);
        if (p == null) return "库里没有该省份的数据，只能回答已收录省份。";

        String k = keyword == null ? "" : keyword.trim();
        List<MajorMapping> all = mappings.findDistinctDiplomas();
        List<MajorMapping> hit = new ArrayList<>();
        for (MajorMapping m : all) {
            if (k.isEmpty() || m.getDiploma().contains(k)) hit.add(m);
        }
        if (hit.isEmpty()) {
            return "库里" + p.getName() + "没有匹配「" + k + "」的专科专业，共收录 " + all.size()
                    + " 个专科专业，正式名称可能在库里对不上。";
        }
        StringBuilder sb = new StringBuilder(p.getName() + "专科专业（命中 " + hit.size() + " 个）：\n");
        int n = 0;
        for (MajorMapping m : hit) {
            if (n++ >= MAX_ROWS) {
                sb.append("……已截断，请给出更精确的关键字\n");
                break;
            }
            sb.append("- ").append(m.getDiploma());
            if (m.getDiplomaCode() != null) sb.append(" | 代码 ").append(m.getDiplomaCode());
            if (m.getExamType() != null) sb.append(" | ").append(m.getExamType());
            if (m.getExamSubjects() != null) sb.append(" | 考 ").append(m.getExamSubjects());
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    @Tool("查某专科专业对口能报考的本科专业，按划线类别分组，并给出该专科专业的考试科目。")
    public String bachelorMajorsOf(
            @P("报考省份名，例如 四川") String province,
            @P("库里的专科专业标准名，例如 计算机应用技术") String diplomaMajor) {
        Province p = province(province);
        if (p == null) return "库里没有该省份的数据，只能回答已收录省份。";
        String name = diplomaMajor == null ? "" : diplomaMajor.trim();
        if (name.isEmpty()) return "需要给出专科专业名。";

        List<MajorMapping> rows = mappings.findByDiplomaOrderByExamTypeAscBachelorAsc(name);
        if (rows.isEmpty()) {
            String fuzzy = mappings.searchDiplomas(name).stream().findFirst().orElse(null);
            if (fuzzy != null) {
                rows = mappings.findByDiplomaOrderByExamTypeAscBachelorAsc(fuzzy);
                name = fuzzy;
            }
        }
        if (rows.isEmpty()) {
            return "库里" + p.getName() + "没有「" + name + "」的对口本科专业对照表。";
        }

        Map<String, List<String>> grouped = new LinkedHashMap<>();
        for (MajorMapping m : rows) {
            String cat = m.getExamType() == null || m.getExamType().isBlank() ? "未分类" : m.getExamType();
            grouped.computeIfAbsent(cat, x -> new ArrayList<>()).add(m.getBachelor());
        }
        String subjects = rows.get(0).getExamSubjects();
        StringBuilder sb = new StringBuilder(p.getName() + " · " + name + " 对口本科专业（共 " + rows.size() + " 条）");
        if (subjects != null && !subjects.isBlank()) sb.append("，考试科目 ").append(subjects);
        sb.append("：\n");
        for (Map.Entry<String, List<String>> e : grouped.entrySet()) {
            sb.append("- ").append(e.getKey()).append("：").append(String.join("、", e.getValue())).append('\n');
        }
        return sb.toString().trim();
    }

    @Tool("查某本科专业的院校招生情况：院校、公办民办、最低分、招生计划数、招生类型、年份。用户问“哪些学校招这个专业”“多少分能上”时用它，不要凭记忆报分数。")
    public String schoolScores(
            @P("报考省份名，例如 四川") String province,
            @P("本科专业名或关键字，例如 计算机科学与技术、计算机；留空则不筛专业") String majorKeyword,
            @P("考生类型：普通、建档立卡、退役士兵；不确定填 普通") String candidateType) {
        Province p = province(province);
        if (p == null) return "库里没有该省份的数据，只能回答已收录省份。";

        String k = majorKeyword == null ? "" : majorKeyword.trim();
        String batch = batch(candidateType);
        List<Enrollment> scores = enrollments.searchByMajorKeyword(k, batch);
        String usedBatch = batch;
        if (scores.isEmpty() && !"普通".equals(batch)) {
            scores = enrollments.searchByMajorKeyword(k, "普通");
            usedBatch = "普通（该省暂无" + batch + "批数据，已回退普通批）";
        }
        if (scores.isEmpty()) {
            return "库里" + p.getName() + (k.isEmpty() ? "" : " · " + k) + "在 " + batch + " 批次还没有招生数据。";
        }

        Map<String, String> types = new LinkedHashMap<>();
        for (School s : schools.findAllByOrderByNameAsc()) types.put(s.getName(), s.getType());

        StringBuilder sb = new StringBuilder(p.getName() + " · " + (k.isEmpty() ? "全部本科专业" : k) + " · " + usedBatch
                + "（共 " + scores.size() + " 条，按最低分升序）：\n");
        int n = 0;
        for (Enrollment e : scores) {
            if (n++ >= MAX_ROWS) {
                sb.append("……已截断，请把专业名说得更具体\n");
                break;
            }
            sb.append("- ").append(e.getSchool());
            String type = types.get(e.getSchool());
            if (type != null) sb.append(" | ").append(type);
            sb.append(" | ").append(e.getMajor());
            if (e.getMinScore() != null) sb.append(" | 最低 ").append(Math.round(e.getMinScore()));
            if (e.getPlan() != null) sb.append(" | 计划 ").append(e.getPlan()).append(" 人");
            sb.append(" | ").append(e.getBatch()).append(" | ").append(e.getYear()).append(" 年\n");
        }
        return sb.toString().trim();
    }

    @Tool("查某所院校的办学性质、学校官网、以及在库里的全部对口专业与录取分。用于回答“这所学校有哪些专业”“这所学校多少分”“XX学校官网是什么”。")
    public String schoolDetail(@P("院校全名，例如 西南科技大学") String schoolName) {
        String name = schoolName == null ? "" : schoolName.trim();
        if (name.isEmpty()) return "需要给出院校名。";
        Optional<School> found = schools.findByName(name);
        if (found.isEmpty()) {
            School fuzzy = schools.findAllByOrderByNameAsc().stream()
                    .filter(s -> s.getName().contains(name) || name.contains(s.getName()))
                    .findFirst()
                    .orElse(null);
            if (fuzzy == null) return "库里没有「" + name + "」这所院校，只有已收录院校才有录取分。";
            found = Optional.of(fuzzy);
        }
        School s = found.get();
        List<Enrollment> rows = enrollments.findBySchoolOrderByYearDescMinScoreAsc(s.getName());
        StringBuilder sb = new StringBuilder(s.getName());
        if (s.getType() != null) sb.append("（").append(s.getType()).append("）");
        if (s.getWebsite() != null && !s.getWebsite().isBlank()) {
            sb.append("，官网 ").append(s.getWebsite());
        }
        if (rows.isEmpty()) return sb.append("。库里暂无这所院校的分专业招生数据。").toString();

        sb.append("，共 ").append(rows.size()).append(" 条：\n");
        int n = 0;
        for (Enrollment e : rows) {
            if (n++ >= MAX_ROWS) {
                sb.append("……已截断\n");
                break;
            }
            sb.append("- ").append(e.getMajor());
            if (e.getMinScore() != null) sb.append(" | 最低 ").append(Math.round(e.getMinScore()));
            if (e.getPlan() != null) sb.append(" | 计划 ").append(e.getPlan()).append(" 人");
            sb.append(" | ").append(e.getBatch()).append(" | ").append(e.getYear()).append(" 年\n");
        }
        return sb.toString().trim();
    }

    @Tool("查某专科专业对口本科专业的招生院校数量与最低分区间，用于回答“这个专业有多少学校招”“大概多少分”。")
    public String majorOverview(
            @P("报考省份名，例如 四川") String province,
            @P("专科专业标准名，例如 计算机应用技术") String diplomaMajor,
            @P("考生类型：普通、建档立卡、退役士兵；不确定填 普通") String candidateType) {
        Province p = province(province);
        if (p == null) return "库里没有该省份的数据，只能回答已收录省份。";
        String name = diplomaMajor == null ? "" : diplomaMajor.trim();
        if (name.isEmpty()) return "需要给出专科专业名。";

        Set<String> bachelors = new LinkedHashSet<>();
        for (MajorMapping m : mappings.findByDiplomaOrderByExamTypeAscBachelorAsc(name)) {
            bachelors.add(m.getBachelor());
        }
        if (bachelors.isEmpty()) return "库里没有「" + name + "」的对口本科专业。";

        String batch = batch(candidateType);
        List<Enrollment> rows = enrollments.findByMajorsAndBatch(bachelors, batch);
        if (rows.isEmpty() && !"普通".equals(batch)) {
            rows = enrollments.findByMajorsAndBatch(bachelors, "普通");
        }
        if (rows.isEmpty()) return "「" + name + "」对口 " + bachelors.size() + " 个本科专业，库里还没有这些专业的招生数据。";

        Set<String> schoolNames = new LinkedHashSet<>();
        Map<Integer, int[]> byYear = new LinkedHashMap<>();
        for (Enrollment e : rows) {
            schoolNames.add(e.getSchool());
            if (e.getMinScore() == null) continue;
            int[] stat = byYear.computeIfAbsent(e.getYear(), k -> new int[] {Integer.MAX_VALUE, 0, 0});
            stat[0] = Math.min(stat[0], (int) Math.round(e.getMinScore()));
            stat[1] = Math.max(stat[1], (int) Math.round(e.getMinScore()));
            stat[2]++;
        }
        StringBuilder sb = new StringBuilder(p.getName() + " · " + name + "：对口本科 " + bachelors.size()
                + " 个，招生院校 " + schoolNames.size() + " 所，记录 " + rows.size() + " 条\n");
        for (Map.Entry<Integer, int[]> e : byYear.entrySet()) {
            sb.append("- ").append(e.getKey()).append(" 年：有分专业最低分 ").append(e.getValue()[2])
                    .append(" 条，区间 ").append(e.getValue()[0]).append('-').append(e.getValue()[1]).append(" 分\n");
        }
        return sb.toString().trim();
    }

    @Tool("查某省统招专升本的一分一档（又叫一分一段、成绩分段统计表）官方发布地址：返回考试院官网、那一年公告的链接、包含哪些分数类别、库里收录了哪些年份。用户问“一分一档在哪看”“我排多少名”“成绩分段表”时用它；链接只能来自这里，不要自己拼或给第三方网站。")
    public String scoreRankTable(
            @P("省份，例如 四川、四川省") String province,
            @P("年份，例如 2026；用户没说年份就留空，返回最新一年") String year) {
        Integer y = null;
        if (year != null && !year.isBlank()) {
            String digits = year.replaceAll("[^0-9]", "");
            if (!digits.isEmpty()) y = Integer.valueOf(digits);
        }
        return scoreRank.describe(province, y);
    }

    private Province province(String name) {
        if (name == null || name.isBlank()) return null;
        String n = name.trim();
        return provinces.findAllByOrderBySortOrderAsc().stream()
                .filter(p -> p.getName().equals(n) || p.getShortName().equals(n)
                        || p.getName().startsWith(n) || n.startsWith(p.getShortName()))
                .findFirst()
                .orElse(null);
    }

    private String batch(String candidateType) {
        if (candidateType == null) return "普通";
        return switch (candidateType.trim()) {
            case "建档立卡" -> "建档立卡";
            case "退役士兵" -> "退役士兵";
            default -> "普通";
        };
    }
}
