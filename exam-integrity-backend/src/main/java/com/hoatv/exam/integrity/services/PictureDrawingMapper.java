package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.PictureDrawing;
import com.hoatv.exam.integrity.dtos.PictureDrawingDTO;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;
import java.util.ArrayList;
import java.util.List;

final class PictureDrawingMapper {
    private static final int MAX_STROKES = 200;
    private static final int MAX_POINTS = 4000;

    private PictureDrawingMapper() {}

    static PictureDrawing toDomain(PictureDrawingDTO input) {
        if (input.strokes() == null || input.strokes().size() > MAX_STROKES) {
            throw new InvalidArgumentException("Invalid drawing strokes");
        }
        int pointCount = 0;
        List<PictureDrawing.Stroke> strokes = new ArrayList<>();
        for (PictureDrawingDTO.Stroke stroke : input.strokes()) {
            if (stroke == null || stroke.color() == null || !stroke.color().matches("#[0-9a-fA-F]{6}")
                    || stroke.width() == null || !Double.isFinite(stroke.width())
                    || stroke.width() <= 0 || stroke.width() > 0.1
                    || stroke.points() == null || stroke.points().isEmpty()) {
                throw new InvalidArgumentException("Invalid drawing stroke");
            }
            pointCount += stroke.points().size();
            if (pointCount > MAX_POINTS) {
                throw new InvalidArgumentException("Drawing has too many points");
            }
            List<PictureDrawing.Point> points = new ArrayList<>();
            for (PictureDrawingDTO.Point point : stroke.points()) {
                if (point == null || !isCoordinate(point.x()) || !isCoordinate(point.y())) {
                    throw new InvalidArgumentException("Invalid drawing coordinate");
                }
                points.add(new PictureDrawing.Point(point.x(), point.y()));
            }
            strokes.add(new PictureDrawing.Stroke(stroke.color(), stroke.width(), List.copyOf(points)));
        }
        return new PictureDrawing(List.copyOf(strokes));
    }

    static PictureDrawingDTO toDto(PictureDrawing drawing) {
        if (drawing == null) {
            return null;
        }
        return new PictureDrawingDTO(drawing.strokes().stream()
                .map(stroke -> new PictureDrawingDTO.Stroke(stroke.color(), stroke.width(),
                        stroke.points().stream()
                                .map(point -> new PictureDrawingDTO.Point(point.x(), point.y()))
                                .toList()))
                .toList());
    }

    private static boolean isCoordinate(Double value) {
        return value != null && Double.isFinite(value) && value >= 0 && value <= 1;
    }
}
