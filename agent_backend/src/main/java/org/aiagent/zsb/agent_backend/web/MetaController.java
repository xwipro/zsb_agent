package org.aiagent.zsb.agent_backend.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.aiagent.zsb.agent_backend.school.MajorMapping;
import org.aiagent.zsb.agent_backend.school.MajorMappingRepository;
import org.aiagent.zsb.agent_backend.school.Province;
import org.aiagent.zsb.agent_backend.school.ProvinceRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 表单要用的省份、考试科目、专科专业，全部从省份表和对照表取，前端不硬编码。
 */
@RestController
@RequestMapping("/api")
public class MetaController {

    /** 专科专业国标代码前两位 → 专业大类 */
    private static final Map<String, String> GROUPS = Map.ofEntries(
            Map.entry("41", "农林牧渔大类"), Map.entry("42", "资源环境与安全大类"),
            Map.entry("43", "能源动力与材料大类"), Map.entry("44", "土木建筑大类"),
            Map.entry("45", "水利大类"), Map.entry("46", "装备制造大类"),
            Map.entry("47", "生物与化工大类"), Map.entry("48", "轻工纺织大类"),
            Map.entry("49", "食品药品与粮食大类"), Map.entry("50", "交通运输大类"),
            Map.entry("51", "电子信息大类"), Map.entry("52", "医药卫生大类"),
            Map.entry("53", "财经商贸大类"), Map.entry("54", "旅游大类"),
            Map.entry("55", "文化艺术大类"), Map.entry("56", "新闻传播大类"),
            Map.entry("57", "教育与体育大类"), Map.entry("58", "公安与司法大类"),
            Map.entry("59", "公共管理与服务大类"));

    private final ProvinceRepository provinces;
    private final MajorMappingRepository mappings;
    private final int subjectFullScore;

    public MetaController(
            ProvinceRepository provinces,
            MajorMappingRepository mappings,
            @Value("${app.exam.subject-full-score:150}") int subjectFullScore) {
        this.provinces = provinces;
        this.mappings = mappings;
        this.subjectFullScore = subjectFullScore;
    }

    /** 省份列表：只给名字，科目等选定专业后再单独取 */
    @GetMapping("/provinces")
    public List<Map<String, Object>> provinces() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Province p : provinces.findAllByOrderBySortOrderAsc()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", p.getName());
            item.put("short", p.getShortName());
            result.add(item);
        }
        return result;
    }

    /** 选定专业后返回它对应的科类和考试科目：理工考高等数学，文史考大学语文 */
    @GetMapping("/subjects")
    public Map<String, Object> subjects(@RequestParam String major) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<MajorMapping> rows = mappings.findByDiplomaOrderByExamTypeAscBachelorAsc(major.trim());
        if (rows.isEmpty()) {
            result.put("category", "");
            result.put("subjects", List.of());
            return result;
        }
        result.put("category", historyCategory(rows.get(0).getExamType()));
        result.put("subjects", subjectList(rows.get(0).getExamSubjects()));
        return result;
    }

    /** "大学英语、高等数学、计算机基础" → [{name, full}] */
    private List<Map<String, Object>> subjectList(String examSubjects) {
        List<Map<String, Object>> subjectList = new ArrayList<>();
        if (examSubjects == null || examSubjects.isBlank()) return subjectList;
        for (String name : examSubjects.split("[、,，]")) {
            String subject = name.trim();
            if (subject.isEmpty()) continue;
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("name", subject);
            one.put("full", String.valueOf(subjectFullScore));
            subjectList.add(one);
        }
        return subjectList;
    }

    /** 最新一版目录里的专科专业，按专业大类分组，带理工 / 文史标志 */
    @GetMapping("/majors")
    public List<Map<String, Object>> majors(@RequestParam(required = false) String province) {
        if (province == null || findProvince(province) == null) return List.of();

        Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
        for (MajorMapping m : mappings.findDistinctDiplomas()) {
            String group = groupOf(m.getDiplomaCode());
            Map<String, Object> g = groups.computeIfAbsent(group, k -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("group", k);
                item.put("category", historyCategory(m.getExamType()));
                item.put("majors", new ArrayList<String>());
                return item;
            });
            @SuppressWarnings("unchecked")
            List<String> items = (List<String>) g.get("majors");
            items.add(m.getDiploma());
        }
        return new ArrayList<>(groups.values());
    }

    /** 专科专业 → 可报本科专业，按划线类别分组 */
    @GetMapping("/majors/bachelor")
    public Map<String, Object> bachelorMajors(
            @RequestParam String major,
            @RequestParam(required = false) String province) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("major", major);
        if (findProvince(province == null || province.isBlank() ? "四川省" : province) == null) {
            result.put("total", 0);
            result.put("groups", List.of());
            return result;
        }

        List<MajorMapping> rows = mappings.findByDiplomaOrderByExamTypeAscBachelorAsc(major.trim());
        String examSubjects = rows.isEmpty() ? null : rows.get(0).getExamSubjects();

        Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
        for (MajorMapping m : rows) {
            String cut = m.getExamType() == null || m.getExamType().isBlank() ? "未分类" : m.getExamType();
            Map<String, Object> g = groups.computeIfAbsent(cut, k -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("cutCategory", k);
                item.put("examSubjects", examSubjects);
                item.put("bachelor", new ArrayList<Map<String, Object>>());
                return item;
            });
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> items = (List<Map<String, Object>>) g.get("bachelor");
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("code", m.getDiplomaCode());
            one.put("name", m.getBachelor());
            items.add(one);
        }

        result.put("total", rows.size());
        result.put("groups", new ArrayList<>(groups.values()));
        return result;
    }

    /** 划线类别 → 考试科目口径的「理工 / 文史」（「非理工农医类」含「理工」二字，先判「非」） */
    static String historyCategory(String examType) {
        if (examType == null || examType.isBlank()) return "理工";
        if (examType.startsWith("非理工")) return "文史";
        return examType.contains("理工") ? "理工" : "文史";
    }

    static String groupOf(String diplomaCode) {
        if (diplomaCode == null || diplomaCode.length() < 2) return "其他";
        return GROUPS.getOrDefault(diplomaCode.substring(0, 2), "其他");
    }

    private Province findProvince(String name) {
        return provinces.findAllByOrderBySortOrderAsc().stream()
                .filter(p -> p.getName().equals(name) || p.getShortName().equals(name))
                .findFirst()
                .orElse(null);
    }
}
