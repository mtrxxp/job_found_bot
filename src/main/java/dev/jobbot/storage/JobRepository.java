package dev.jobbot.storage;

import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JobRepository extends JpaRepository<JobEntity, Long> {

    boolean existsByUrl(String url);

    boolean existsByDedupeKey(String dedupeKey);

    List<JobEntity> findByDedupeKeyIsNull();

    List<JobEntity> findByStatus(JobStatus status);

    @Query("select new dev.jobbot.storage.JobRow(j.status, j.stage, j.score, j.source, j.missing, j.createdAt) from JobEntity j")
    List<JobRow> statsRows();
}
