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
 * 招生表：一行 = 一个学校的一个专业在某一年的某一个招生类型。
 * 分数、计划都在这张表上，不再拆成院校表和专业表去联。
 */
@Getter
@Setter
@Entity
@Table(
        name = "app_enrollment",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_enrollment",
                columnNames = {"school", "major", "year", "batch"}),
        indexes = {
            @Index(name = "idx_enrollment_major", columnList = "major"),
            @Index(name = "idx_enrollment_school", columnList = "school")
        })
public class Enrollment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 院校名 */
    @Column(nullable = false, length = 64)
    private String school;

    /** 本科专业名 */
    @Column(nullable = false, length = 64)
    private String major;

    @Column(nullable = false)
    private Integer year;

    /** 招生类型：普通 / 建档立卡 / 退役士兵 */
    @Column(nullable = false, length = 16)
    private String batch;

    /** 招生计划数 */
    private Integer plan;

    @Column(name = "min_score")
    private Double minScore;

    /** 平均录取分（部分院校没公布） */
    @Column(name = "avg_score")
    private Double avgScore;

    /** 最高录取分（部分院校没公布） */
    @Column(name = "max_score")
    private Double maxScore;

    /** 学费（元/年，专升本按年收） */
    private Integer tuition;

    /** 就读校区 */
    @Column(length = 128)
    private String campus;
}
