package com.hoatv.exam.integrity.dtos;

import com.hoatv.exam.integrity.domain.MatchingQuestion;
import java.util.List;

public record ExamImportPayload(
    String title,
    Integer durationSeconds,
    List<String> tags,
    List<ImportedQuestion> questions
) {
    public record ImportedQuestion(
        String content,
        String type,
        Double points,
        List<String> options,
        String correctAnswer,
        String imageData,
        MatchingQuestion matching
    ) {
        public ImportedQuestion(String content, String type, Double points, List<String> options,
                                String correctAnswer, String imageData) {
            this(content, type, points, options, correctAnswer, imageData, null);
        }
    }
}
