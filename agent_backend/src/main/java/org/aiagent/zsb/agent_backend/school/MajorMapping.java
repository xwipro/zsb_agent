package org.aiagent.zsb.agent_backend.school;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

/**
 * 专科专业 → 可报本科专业对照（最新一版目录）。
 * 考试科目和划线类别直接挂在行上，省掉两张专业表来回联。
 */
@Getter
@Setter
@Entity
@Table(
        name = "app_mapping",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_mapping",
                columnNames = {"diploma", "bachelor"}),
        indexes = @Index(name = "idx_mapping_bachelor", columnList = "bachelor"))
public class MajorMapping {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 专科专业名 */
    @Column(nullable = false, length = 64)
    private String diploma;

    /** 专科专业代码，如 510203 */
    @Column(name = "diploma_code", length = 16)
    private String diplomaCode;

    /** 划线类别：理工农医类 / 非理工农医类 / 英语类 / 艺体类 */
    @Column(name = "exam_type", length = 24)
    private String examType;

    /** 考试科目，如「高等数学、计算机、英语」 */
    @Column(name = "exam_subjects", length = 64)
    private String examSubjects;

    /** 本科专业名 */
    @Column(nullable = false, length = 64)
    private String bachelor;
}
