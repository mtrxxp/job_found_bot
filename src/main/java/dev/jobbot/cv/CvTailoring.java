package dev.jobbot.cv;

import java.util.List;

/** Model answer: what to change in the CV for a vacancy. Used as written; the user checks the CV. */
public record CvTailoring(String summary, List<String> keySkills, List<String> addedSkills,
                          List<ExperienceBullets> experience) {

    public record ExperienceBullets(List<String> bullets) {}
}
