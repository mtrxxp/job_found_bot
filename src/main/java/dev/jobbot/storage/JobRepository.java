package dev.jobbot.storage;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JobRepository extends JpaRepository<JobEntity, Long> {

    boolean existsByUrl(String url);

    boolean existsByDedupeKey(String dedupeKey);

    List<JobEntity> findByDedupeKeyIsNull();

    List<JobEntity> findByStatus(JobStatus status);
}
