package com.hoatv.exam.integrity.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hoatv.exam.integrity.domain.Exam;
import com.hoatv.exam.integrity.domain.ExamSession;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.dtos.SessionDTO;
import com.hoatv.exam.integrity.repositories.ExamRepository;
import com.hoatv.exam.integrity.repositories.SessionRepository;
import com.hoatv.exam.integrity.security.UserContext;
import com.mongodb.client.result.UpdateResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.hoatv.fwk.common.exceptions.DuplicateResourceException;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SessionServiceTest {

    @Mock
    private SessionRepository sessionRepository;

    @Mock
    private ExamRepository examRepository;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private SessionReviewService sessionReviewService;

    @Mock
    private MongoOperations mongoOperations;

    @InjectMocks
    private SessionService sessionService;

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void studentQuestionIncludesTeacherColoringSetting() {
        ExamSession session = new ExamSession();
        session.setExamId("exam-1");
        session.setStatus(ExamSession.SessionStatus.ACTIVE);
        Question question = new Question();
        question.setQuestionNumber(1);
        question.setContent("Color the image");
        question.setType(Question.QuestionType.ESSAY_SHORT);
        question.setImageData("data:image/png;base64,abc");
        question.setColoringEnabled(true);
        Exam exam = new Exam();
        exam.setQuestions(List.of(question));
        when(sessionRepository.findById("session-1")).thenReturn(Optional.of(session));
        when(examRepository.findById("exam-1")).thenReturn(Optional.of(exam));

        assertThat(new ObjectMapper().valueToTree(sessionService.getQuestion("session-1", 1))
                .path("coloringEnabled").asBoolean()).isTrue();
    }

    @Test
    void savingTextUpdatesOnlyThatAnswerWhileSessionIsActive() {
        ExamSession session = new ExamSession();
        session.setStatus(ExamSession.SessionStatus.ACTIVE);
        when(sessionRepository.findById("session-1")).thenReturn(Optional.of(session));
        org.mockito.Mockito.lenient().when(mongoOperations.updateFirst(
                any(Query.class), any(Update.class), org.mockito.ArgumentMatchers.eq(ExamSession.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        sessionService.saveAnswer("session-1", "question-1", "Blue", true, null, null);

        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongoOperations).updateFirst(query.capture(), update.capture(),
                org.mockito.ArgumentMatchers.eq(ExamSession.class));
        assertThat(query.getValue().getQueryObject())
                .containsEntry("_id", "session-1")
                .containsEntry("status", ExamSession.SessionStatus.ACTIVE);
        org.bson.Document changes = update.getValue().getUpdateObject().get("$set", org.bson.Document.class);
        assertThat(changes).containsEntry("answers.question-1.answer", "Blue");
        assertThat(changes).doesNotContainKey("answers.question-1.pictureDrawing");
        verify(sessionRepository, org.mockito.Mockito.never()).save(any(ExamSession.class));
    }

    @Test
    void rejectsAnswerWhenSessionIsSubmittedDuringSave() {
        ExamSession session = new ExamSession();
        session.setStatus(ExamSession.SessionStatus.ACTIVE);
        when(sessionRepository.findById("session-1")).thenReturn(Optional.of(session));
        org.mockito.Mockito.lenient().when(mongoOperations.updateFirst(
                any(Query.class), any(Update.class), org.mockito.ArgumentMatchers.eq(ExamSession.class)))
                .thenReturn(UpdateResult.acknowledged(0, 0L, null));

        assertThatThrownBy(() ->
                sessionService.saveAnswer("session-1", "question-1", "Blue", false, null, null))
                .isInstanceOf(InvalidArgumentException.class);
    }

    @Test
    void submissionScoresTheAnswersCommittedBeforeItsAtomicStatusChange() {
        ExamSession stale = new ExamSession();
        stale.setStatus(ExamSession.SessionStatus.ACTIVE);
        ExamSession submitted = new ExamSession();
        submitted.setStatus(ExamSession.SessionStatus.SUBMITTED);
        ExamSession.AnswerRecord answer = new ExamSession.AnswerRecord();
        answer.setAnswer("Blue");
        submitted.getAnswers().put("question-1", answer);
        when(sessionRepository.findById("session-1")).thenReturn(Optional.of(stale));
        org.mockito.Mockito.lenient().when(mongoOperations.findAndModify(any(Query.class),
                any(Update.class), any(FindAndModifyOptions.class),
                org.mockito.ArgumentMatchers.eq(ExamSession.class))).thenReturn(submitted);
        @SuppressWarnings("unchecked")
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redisTemplate.opsForSet()).thenReturn(setOps);

        sessionService.submitExam("session-1", false);

        verify(sessionReviewService).initializeScores(submitted);
        verify(sessionRepository, org.mockito.Mockito.never()).save(any(ExamSession.class));
    }

    @Test
    void studentWithGrade1CannotStartExamForGrade4() {
        Exam exam = new Exam();
        exam.setId("exam-4");
        exam.setStatus(Exam.ExamStatus.ACTIVE);
        exam.setTitle("Grade 4 Science");
        exam.setTags(List.of("science", "grade 4"));

        when(examRepository.findById("exam-4")).thenReturn(Optional.of(exam));

        UserContext.setStudent(true);
        UserContext.setStudentGrade(1);

        assertThatThrownBy(() -> sessionService.createSession("exam-4", "student1"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> {
                    ResponseStatusException rse = (ResponseStatusException) ex;
                    assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(rse.getReason()).contains("Student grade 1 cannot access exam for grade 4");
                });
    }

    @Test
    void studentWithGrade4CanStartExamForGrade4() {
        Exam exam = new Exam();
        exam.setId("exam-4");
        exam.setStatus(Exam.ExamStatus.ACTIVE);
        exam.setTitle("Grade 4 Science");
        exam.setDurationSeconds(1800);
        exam.setTags(List.of("science", "grade 4"));

        when(examRepository.findById("exam-4")).thenReturn(Optional.of(exam));
        when(sessionRepository.findFirstByStudentIdAndStatus("student1", ExamSession.SessionStatus.ACTIVE))
                .thenReturn(Optional.empty());

        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        @SuppressWarnings("unchecked")
        SetOperations<String, String> setOps = mock(SetOperations.class);

        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(redisTemplate.opsForSet()).thenReturn(setOps);

        UserContext.setStudent(true);
        UserContext.setStudentGrade(4);

        SessionDTO sessionDTO = sessionService.createSession("exam-4", "student1");
        assertThat(sessionDTO).isNotNull();
        assertThat(sessionDTO.examId()).isEqualTo("exam-4");
        verify(sessionRepository).save(any(ExamSession.class));
    }

    @Test
    void cannotStartNewExamWhenAnotherExamSessionIsActive() {
        Exam exam2 = new Exam();
        exam2.setId("exam-2");
        exam2.setStatus(Exam.ExamStatus.ACTIVE);
        exam2.setTitle("Grade 4 Math");
        exam2.setDurationSeconds(1800);
        when(examRepository.findById("exam-2")).thenReturn(Optional.of(exam2));

        ExamSession activeSession = new ExamSession();
        activeSession.setId("sess-active-1");
        activeSession.setExamId("exam-1");
        activeSession.setStudentId("student1");
        activeSession.setStatus(ExamSession.SessionStatus.ACTIVE);
        activeSession.setStartedAt(java.time.Instant.now());

        when(sessionRepository.findFirstByStudentIdAndStatus("student1", ExamSession.SessionStatus.ACTIVE))
                .thenReturn(Optional.of(activeSession));
        when(redisTemplate.getExpire("timer:sess-active-1", java.util.concurrent.TimeUnit.SECONDS))
                .thenReturn(600L);

        assertThatThrownBy(() -> sessionService.createSession("exam-2", "student1"))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessage("Student already has an active session in progress for another exam");
    }

    @Test
    void cannotStartSameExamWhenSessionIsAlreadyActive() {
        Exam exam1 = new Exam();
        exam1.setId("exam-1");
        exam1.setStatus(Exam.ExamStatus.ACTIVE);
        exam1.setTitle("Grade 4 Science");
        exam1.setDurationSeconds(1800);
        when(examRepository.findById("exam-1")).thenReturn(Optional.of(exam1));

        ExamSession activeSession = new ExamSession();
        activeSession.setId("sess-active-1");
        activeSession.setExamId("exam-1");
        activeSession.setStudentId("student1");
        activeSession.setStatus(ExamSession.SessionStatus.ACTIVE);
        activeSession.setStartedAt(java.time.Instant.now());

        when(sessionRepository.findFirstByStudentIdAndStatus("student1", ExamSession.SessionStatus.ACTIVE))
                .thenReturn(Optional.of(activeSession));
        when(redisTemplate.getExpire("timer:sess-active-1", java.util.concurrent.TimeUnit.SECONDS))
                .thenReturn(600L);

        assertThatThrownBy(() -> sessionService.createSession("exam-1", "student1"))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessage("Student already has an active session for this exam");
    }

    @Test
    void cannotStartAnUnpublishedExam() {
        Exam exam = new Exam();
        exam.setId("exam-draft");
        exam.setStatus(Exam.ExamStatus.DRAFT);
        when(examRepository.findById("exam-draft")).thenReturn(Optional.of(exam));
        org.mockito.Mockito.lenient().when(redisTemplate.opsForValue()).thenReturn(mock(ValueOperations.class));
        org.mockito.Mockito.lenient().when(redisTemplate.opsForSet()).thenReturn(mock(SetOperations.class));

        assertThatThrownBy(() -> sessionService.createSession("exam-draft", "student1"))
                .isInstanceOf(InvalidArgumentException.class);
        verify(sessionRepository, org.mockito.Mockito.never()).save(any(ExamSession.class));
    }
}

