package com.hoatv.exam.integrity.dtos;

import java.util.List;

/** Per-question data for the exam session UI (one question at a time). */
public record QuestionSummaryDTO(
    String id,
    String bankItemId,
    int questionNumber,
    String content,
    String stem,
    String type,
    double points,
    List<String> options,
    List<QuestionPartDTO> questionParts,
    boolean truncated,
    String imageData,
    boolean coloringEnabled,
    AnswerDTO savedAnswer
) {}
