package com.hoatv.exam.integrity.dtos;

import com.hoatv.exam.integrity.domain.MatchingQuestion;
import java.util.List;

/** Matching choices without the answer key. */
public record MatchingPartsDTO(
    List<MatchingQuestion.Part> leftParts,
    List<MatchingQuestion.Part> rightParts
) {
    public static MatchingPartsDTO from(MatchingQuestion matching) {
        return matching == null ? null : new MatchingPartsDTO(matching.leftParts(), matching.rightParts());
    }
}
