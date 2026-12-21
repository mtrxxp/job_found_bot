package dev.jobbot.storage;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "jobs")
public class JobEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 1000)
    private String url;

    @Column(nullable = false, length = 500)
    private String title;

    private String company;

    private String source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private JobStatus status = JobStatus.NEW;

    private Instant createdAt = Instant.now();

    private Instant sentAt;

    @Column(length = 600)
    private String dedupeKey;

    @Column(length = 20000)
    private String description;

    private Integer score;

    @Column(length = 2000)
    private String reason;

    @Column(length = 2000)
    private String missing;

    @Column(length = 2000)
    private String cvSummary;

    /** The salary range from the posting, as written (best effort), null when none was found. */
    @Column(length = 120)
    private String salary;

    /** What the user did with the sent vacancy (a {@link Stage} name), null while undecided. */
    @Column(length = 20)
    private String stage;

    protected JobEntity() {}

    public JobEntity(String url, String title, String company, String source, String description) {
        this.description = description == null ? null
                : description.substring(0, Math.min(description.length(), 20000));
        this.url = url;
        this.title = title;
        this.company = company;
        this.source = source;
        refreshDedupeKey();
    }

    public void refreshDedupeKey() {
        this.dedupeKey = DedupeKey.of(company, title);
    }

    public String getDedupeKey() { return dedupeKey; }

    public void markSent() {
        this.status = JobStatus.SENT;
        this.sentAt = Instant.now();
    }

    public void applyReview(int score, String reason, String missing, String cvSummary) {
        this.score = score;
        this.reason = reason;
        this.missing = missing;
        this.cvSummary = cvSummary;
    }

    public void reject() {
        this.status = JobStatus.REJECTED;
    }

    public String getSalary() { return salary; }

    public void setSalary(String salary) {
        this.salary = salary == null ? null : salary.substring(0, Math.min(salary.length(), 120));
    }

    public Stage getStage() {
        return stage == null ? null : Stage.valueOf(stage);
    }

    public void setStage(Stage stage) {
        this.stage = stage == null ? null : stage.name();
    }

    public String getDescription() { return description; }
    public Integer getScore() { return score; }
    public String getReason() { return reason; }
    public String getMissing() { return missing; }
    public void setCvSummary(String cvSummary) { this.cvSummary = cvSummary; }
    public String getCvSummary() { return cvSummary; }
    public Long getId() { return id; }
    public String getUrl() { return url; }
    public String getTitle() { return title; }
    public String getCompany() { return company; }
    public String getSource() { return source; }
    public JobStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getSentAt() { return sentAt; }
}
