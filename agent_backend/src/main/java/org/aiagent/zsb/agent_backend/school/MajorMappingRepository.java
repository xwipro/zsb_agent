package org.aiagent.zsb.agent_backend.school;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MajorMappingRepository extends JpaRepository<MajorMapping, Long> {

    /** 某专科专业对应的本科专业，按划线类别、专业名排序 */
    List<MajorMapping> findByDiplomaOrderByExamTypeAscBachelorAsc(String diploma);

    /** 专科专业下拉：去重后的专业名 + 代码 + 划线类别 + 考试科目 */
    @Query("""
            select m from MajorMapping m
            where m.id in (select min(x.id) from MajorMapping x group by x.diploma)
            order by m.diplomaCode asc
            """)
    List<MajorMapping> findDistinctDiplomas();

    @Query("""
            select distinct m.diploma from MajorMapping m
            where m.diploma like concat('%', :keyword, '%')
            order by m.diploma asc
            """)
    List<String> searchDiplomas(@Param("keyword") String keyword);
}
