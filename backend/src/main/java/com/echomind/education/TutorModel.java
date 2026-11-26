package com.echomind.education;

@FunctionalInterface
interface TutorModel {
    String answer(String system, String question, double temperature, int maxTokens);
}
