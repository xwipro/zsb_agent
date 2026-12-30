package org.aiagent.zsb.agent_backend.school;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 院校查询：只有校名和办学性质，分数全在招生表里算。 */
public interface SchoolRepository extends JpaRepository<School, Long> {

    List<School> findAllByOrderByNameAsc();

    List<School> findByTypeOrderByNameAsc(String type);

    Optional<School> findByName(String name);

    long countByType(String type);
}
