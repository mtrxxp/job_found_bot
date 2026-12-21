package dev.jobbot.storage;

import java.time.Instant;

/** The few columns the statistics need (no descriptions, so the query stays light). */
public record JobRow(JobStatus status, String stage, Integer score, String source, String missing, Instant createdAt) {}
