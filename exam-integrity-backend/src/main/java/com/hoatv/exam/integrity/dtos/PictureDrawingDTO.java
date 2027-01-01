package com.hoatv.exam.integrity.dtos;

import java.util.List;

public record PictureDrawingDTO(List<Stroke> strokes) {
    public record Stroke(String color, Double width, List<Point> points) {}
    public record Point(Double x, Double y) {}
}
