package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.ExamSession;
import com.hoatv.exam.integrity.domain.Exam;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.dtos.PictureDrawingDTO;
import com.hoatv.exam.integrity.repositories.ExamRepository;
import com.hoatv.exam.integrity.repositories.SessionRepository;
import com.mongodb.client.MongoClients;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "EXAM_MONGO_INTEGRATION_TEST", matches = "true")
class SessionMongoConcurrencyTest {
    @Test
    void simultaneousAnswersAndLegacyTextUpdatePreserveAllDrawings() throws Exception {
        String database = "exam_coloring_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var client = MongoClients.create("mongodb://localhost:27017")) {
            MongoTemplate mongo = new MongoTemplate(client, database);
            try {
                ExamSession session = new ExamSession();
                session.setId("session");
                session.setExamId("exam");
                session.setStatus(ExamSession.SessionStatus.ACTIVE);
                mongo.insert(session);
                SessionRepository sessions = mock(SessionRepository.class);
                CountDownLatch reads = new CountDownLatch(3);
                when(sessions.findById(anyString())).thenAnswer(invocation -> {
                    ExamSession snapshot = mongo.findById(invocation.getArgument(0), ExamSession.class);
                    reads.countDown();
                    if (!reads.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent read timed out");
                    return Optional.ofNullable(snapshot);
                });
                Question question = new Question();
                question.setId("one");
                question.setType(Question.QuestionType.ESSAY_SHORT);
                question.setImageData("image");
                question.setColoringEnabled(true);
                Exam exam = new Exam();
                exam.setQuestions(List.of(question));
                ExamRepository exams = mock(ExamRepository.class);
                when(exams.findById("exam")).thenReturn(Optional.of(exam));
                StringRedisTemplate redis = mock(StringRedisTemplate.class);
                @SuppressWarnings("unchecked")
                SetOperations<String, String> setOps = mock(SetOperations.class);
                when(redis.opsForSet()).thenReturn(setOps);
                SessionReviewService review = mock(SessionReviewService.class);
                SessionService service = new SessionService(sessions, exams, redis, review, mongo);
                PictureDrawingDTO drawing = new PictureDrawingDTO(List.of(new PictureDrawingDTO.Stroke(
                        "#ff0000", 0.01, List.of(new PictureDrawingDTO.Point(0.5, 0.5)))));
                try (var workers = Executors.newFixedThreadPool(3)) {
                    var first = workers.submit(() -> service.saveAnswer("session", "one", "first", false, null, drawing));
                    var second = workers.submit(() -> service.saveAnswer("session", "two", "second", true, null, null));
                    var legacy = workers.submit(() -> service.saveAnswer("session", "one", "updated", false, null, null));
                    first.get(10, TimeUnit.SECONDS);
                    second.get(10, TimeUnit.SECONDS);
                    legacy.get(10, TimeUnit.SECONDS);
                }
                ExamSession saved = mongo.findById("session", ExamSession.class);
                assertThat(saved).isNotNull();
                assertThat(saved.getAnswers()).hasSize(2);
                assertThat(saved.getAnswers().get("one").getAnswer()).isIn("first", "updated");
                assertThat(saved.getAnswers().get("one").getPictureDrawing().strokes()).hasSize(1);
                assertThat(saved.getAnswers().get("two").getAnswer()).isEqualTo("second");
                assertThat(saved.getAnswers().get("two").isFlaggedForReview()).isTrue();
                service.submitExam("session", true);
                ExamSession submitted = mongo.findById("session", ExamSession.class);
                assertThat(submitted).isNotNull();
                assertThat(submitted.getStatus()).isEqualTo(ExamSession.SessionStatus.FORCE_SUBMITTED);
                assertThat(submitted.getAnswers().get("one").getPictureDrawing().strokes()).hasSize(1);
                assertThatThrownBy(() -> service.saveAnswer("session", "one", "late", false, null, null))
                        .isInstanceOf(com.hoatv.fwk.common.exceptions.InvalidArgumentException.class);
                var scored = org.mockito.ArgumentCaptor.forClass(ExamSession.class);
                verify(review).initializeScores(scored.capture());
                assertThat(scored.getValue().getAnswers().get("one").getPictureDrawing().strokes()).hasSize(1);
            } finally {
                mongo.getDb().drop();
            }
        }
    }
}
