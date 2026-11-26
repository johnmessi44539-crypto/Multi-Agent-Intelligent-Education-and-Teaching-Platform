package com.echomind.education;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

final class EducationTextSimilarity {
    private EducationTextSimilarity() {}

    static Set<String> characterNgrams(String text) {
        int[] characters = text.strip().toLowerCase(Locale.ROOT).codePoints().toArray();
        var grams = new HashSet<String>();
        for (int offset = 0; offset < characters.length; offset++) {
            int available = Math.min(3, characters.length - offset);
            for (int length = 1; length <= available; length++) {
                grams.add(new String(characters, offset, length));
            }
        }
        return grams;
    }

    static double jaccard(Set<String> left, Set<String> right) {
        long common = left.stream().filter(right::contains).count();
        return common == 0 ? 0 : (double) common / (left.size() + right.size() - common);
    }
}
