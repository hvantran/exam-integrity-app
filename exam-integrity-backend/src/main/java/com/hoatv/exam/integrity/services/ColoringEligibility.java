package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;

final class ColoringEligibility {
    private ColoringEligibility() {}

    static boolean resolve(Question.QuestionType type, String image, boolean current, Boolean requested) {
        boolean eligible = (type == Question.QuestionType.ESSAY_SHORT
                || type == Question.QuestionType.ESSAY_LONG)
                && image != null && !image.isBlank();
        if (Boolean.TRUE.equals(requested) && !eligible) {
            throw new InvalidArgumentException("Coloring requires a written question with an image");
        }
        return eligible && (requested != null ? requested : current);
    }
}
