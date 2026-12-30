package org.aiagent.zsb.agent_backend.school;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

/** 招生院校：只有校名和办学性质两项，别的字段数据源里没有就不占列。 */
@Getter
@Setter
@Entity
@Table(name = "app_school", uniqueConstraints = @UniqueConstraint(name = "uk_school_name", columnNames = "name"))
public class School {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String name;

    /** 公办 / 民办 */
    @Column(name = "school_type", nullable = false, length = 8)
    private String type;

    /**
     * 软科/校友会 2025 榜单名次，口径见 {@link #rankScope}。未上榜为 null。
     * 用来判断"这所学校在全国同类里是什么段位"，不参与分数计算。
     */
    private Integer rank;

    /** 名次口径：全国 / 民办 / 职教 */
    @Column(name = "rank_scope", length = 8)
    private String rankScope;

    /** 学校官网首页（教务处/招生章程/招生计划都在上面，报志愿前自己核对一遍） */
    @Column(length = 128)
    private String website;
}
