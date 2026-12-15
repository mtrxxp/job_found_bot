package dev.jobbot.llm;

import java.util.List;

public record Review(int score, String reason, List<String> missing, String cvSummary) {}
