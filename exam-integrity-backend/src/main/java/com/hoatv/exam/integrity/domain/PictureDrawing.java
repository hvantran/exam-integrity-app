package com.hoatv.exam.integrity.domain;

import java.util.List;

public record PictureDrawing(List<Stroke> strokes) {
    public record Stroke(String color, double width, List<Point> points) {}
    public record Point(double x, double y) {}
}
