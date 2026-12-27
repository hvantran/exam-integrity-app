package com.hoatv.exam.integrity.domain;

import java.util.List;

public record MatchingQuestion(
    List<Part> leftParts,
    List<Part> rightParts,
    List<Link> correctLinks
) {
    public record Part(String id, String text, String imageData) {}

    public record Link(String leftId, String rightId) {}
}
