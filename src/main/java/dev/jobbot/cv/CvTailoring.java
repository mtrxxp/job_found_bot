package dev.jobbot.cv;

import java.util.List;

/**
 * Model answer: the summary, the skills and a cover letter for a vacancy. Used as written; the user checks the CV. The
 * experience bullets are not part of it: they always come from the master resume.
 */
public record CvTailoring(String summary, List<String> keySkills, List<String> addedSkills, String coverLetter) {}
