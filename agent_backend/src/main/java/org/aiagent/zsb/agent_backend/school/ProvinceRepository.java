package org.aiagent.zsb.agent_backend.school;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProvinceRepository extends JpaRepository<Province, Long> {

    Optional<Province> findByName(String name);

    List<Province> findAllByOrderBySortOrderAsc();
}
