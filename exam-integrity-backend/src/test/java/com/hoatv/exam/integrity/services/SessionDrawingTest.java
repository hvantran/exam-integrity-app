package com.hoatv.exam.integrity.services;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hoatv.exam.integrity.controllers.SessionController;
import com.hoatv.exam.integrity.domain.Exam;
import com.hoatv.exam.integrity.domain.ExamSession;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.dtos.AnswerDTO;
import com.hoatv.exam.integrity.repositories.ExamRepository;
import com.hoatv.exam.integrity.repositories.SessionRepository;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import com.mongodb.client.result.UpdateResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SessionDrawingTest {
    private final ObjectMapper mapper = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final ExamRepository exams = mock(ExamRepository.class);
    private final SessionReviewService review = mock(SessionReviewService.class);
    private final MongoOperations mongo = mock(MongoOperations.class);
    private final SessionService service = new SessionService(
            sessions, exams, mock(StringRedisTemplate.class), review, mongo);
    private final SessionController controller = new SessionController(service, review);
    private final ExamSession session = new ExamSession();
    private final Question question = new Question();

    @BeforeEach
    void setUp() {
        session.setId("session");
        session.setExamId("exam");
        session.setStatus(ExamSession.SessionStatus.ACTIVE);
        question.setId("question");
        question.setQuestionNumber(1);
        question.setContent("Color the image");
        question.setType(Question.QuestionType.ESSAY_SHORT);
        question.setImageData("image");
        question.setColoringEnabled(true);
        Exam exam = new Exam();
        exam.setQuestions(List.of(question));
        when(sessions.findById("session")).thenReturn(Optional.of(session));
        when(exams.findById("exam")).thenReturn(Optional.of(exam));
        org.mockito.Mockito.lenient().when(mongo.updateFirst(
                org.mockito.ArgumentMatchers.any(Query.class),
                org.mockito.ArgumentMatchers.any(Update.class),
                org.mockito.ArgumentMatchers.eq(ExamSession.class))).thenAnswer(invocation -> {
            var changes = (org.bson.Document) ((Update) invocation.getArgument(1))
                    .getUpdateObject().get("$set");
            var saved = session.getAnswers().computeIfAbsent("question", key -> new ExamSession.AnswerRecord());
            saved.setAnswer((String) changes.get("answers.question.answer"));
            saved.setFlaggedForReview((boolean) changes.get("answers.question.flaggedForReview"));
            if (changes.containsKey("answers.question.pictureDrawing")) {
                saved.setPictureDrawing((com.hoatv.exam.integrity.domain.PictureDrawing)
                        changes.get("answers.question.pictureDrawing"));
            }
            return UpdateResult.acknowledged(1, 1L, null);
        });
    }

    @Test
    void savesAndRestoresDrawingAlongsideTextAndFlag() throws Exception {
        save("""
                {"answer":"Blue","flaggedForReview":true,"pictureDrawing":{"strokes":[
                  {"color":"#ff0000","width":0.01,"points":[{"x":0.25,"y":0.75}]}
                ]}}
                """);
        var saved = mapper.valueToTree(service.getQuestion("session", 1)).path("savedAnswer");
        assertThat(saved.path("answer").asText()).isEqualTo("Blue");
        assertThat(saved.path("flaggedForReview").asBoolean()).isTrue();
        assertThat(saved.path("pictureDrawing").path("strokes").get(0)
                .path("points").get(0).path("x").asDouble()).isEqualTo(0.25);
    }

    @Test
    void rejectsDrawingWhenColoringIsDisabled() throws Exception {
        question.setColoringEnabled(false);
        assertThatThrownBy(() -> save("""
                {"pictureDrawing":{"strokes":[
                  {"color":"#ff0000","width":0.01,"points":[{"x":0.25,"y":0.75}]}
                ]}}
                """)).isInstanceOf(InvalidArgumentException.class);
    }

    @Test
    void rejectsDrawingWithCoordinatesOutsideThePicture() throws Exception {
        assertThatThrownBy(() -> save("""
                {"pictureDrawing":{"strokes":[
                  {"color":"#ff0000","width":0.01,"points":[{"x":1.1,"y":0.75}]}
                ]}}
                """)).isInstanceOf(InvalidArgumentException.class);
    }

    @Test
    void preservesDrawingForLegacyTextUpdatesAndClearsOnEmptyStrokes() throws Exception {
        save("""
                {"pictureDrawing":{"strokes":[
                  {"color":"#ff0000","width":0.01,"points":[{"x":0.25,"y":0.75}]}
                ]}}
                """);
        save("{\"answer\":\"updated\"}");
        assertThat(mapper.valueToTree(service.getQuestion("session", 1))
                .path("savedAnswer").path("pictureDrawing").path("strokes").size()).isEqualTo(1);
        save("{\"answer\":\"updated\",\"pictureDrawing\":{\"strokes\":[]}}");
        assertThat(mapper.valueToTree(service.getQuestion("session", 1))
                .path("savedAnswer").path("pictureDrawing").path("strokes").size()).isZero();
    }

    @Test
    void rejectsInvalidColorAndOversizedDrawing() throws Exception {
        assertThatThrownBy(() -> save("""
                {"pictureDrawing":{"strokes":[
                  {"color":"red","width":0.01,"points":[{"x":0.25,"y":0.75}]}
                ]}}
                """)).isInstanceOf(InvalidArgumentException.class);
        String points = String.join(",", java.util.Collections.nCopies(4001, "{\"x\":0.5,\"y\":0.5}"));
        assertThatThrownBy(() -> save("{\"pictureDrawing\":{\"strokes\":["
                + "{\"color\":\"#ff0000\",\"width\":0.01,\"points\":[" + points + "]}]}}"))
                .isInstanceOf(InvalidArgumentException.class);
    }

    private void save(String body) throws Exception {
        controller.saveAnswer("session", "question", mapper.readValue(body, AnswerDTO.class));
    }
}
