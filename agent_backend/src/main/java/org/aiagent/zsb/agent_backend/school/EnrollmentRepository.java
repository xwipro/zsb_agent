package org.aiagent.zsb.agent_backend.school;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EnrollmentRepository extends JpaRepository<Enrollment, Long> {

    /** 某个招生类型下，这些本科专业的全部院校数据（两年一起回，前端按年份并排） */
    @Query("""
            select e from Enrollment e
            where e.major in :majors and e.batch = :batch
            order by e.year desc, e.minScore asc
            """)
    List<Enrollment> findByMajorsAndBatch(
            @Param("majors") Collection<String> majors, @Param("batch") String batch);

    /** 按专业名模糊查，问答工具用 */
    @Query("""
            select e from Enrollment e
            where e.major like concat('%', :keyword, '%') and e.batch = :batch
            order by e.minScore asc
            """)
    List<Enrollment> searchByMajorKeyword(
            @Param("keyword") String keyword, @Param("batch") String batch);

    List<Enrollment> findBySchoolOrderByYearDescMinScoreAsc(String school);

    @Query("select max(e.year) from Enrollment e")
    Integer maxYear();
}
