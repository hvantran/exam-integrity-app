package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.Exam;
import com.hoatv.exam.integrity.domain.ExamSession;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.domain.PictureDrawing;
import com.hoatv.exam.integrity.dtos.AnswerDTO;
import com.hoatv.exam.integrity.dtos.AnswerPartDTO;
import com.hoatv.exam.integrity.dtos.PictureDrawingDTO;
import com.hoatv.exam.integrity.dtos.QuestionSummaryDTO;
import com.hoatv.exam.integrity.dtos.SessionDTO;
import com.hoatv.exam.integrity.repositories.ExamRepository;
import com.hoatv.exam.integrity.repositories.SessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import com.hoatv.fwk.common.exceptions.DuplicateResourceException;
import com.hoatv.fwk.common.exceptions.EntityNotFoundException;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Creates and manages exam sessions.
 * Timer truth lives in Redis (key: timer:{sessionId}).
 * MongoDB stores the canonical session record.
 */
@Service
public class SessionService {

    private static final Logger logger = LoggerFactory.getLogger(SessionService.class);
    private static final String ACTIVE_SESSIONS_KEY = "active_sessions";
    private static final String TIMER_KEY_PREFIX = "timer:";
    private static final String LOG_INJECTION_REGEX = "[\r\n]";

    private final SessionRepository sessionRepository;
    private final ExamRepository examRepository;
    private final StringRedisTemplate redisTemplate;
    private final SessionReviewService sessionReviewService;
    private final MongoOperations mongoOperations;

    public SessionService(SessionRepository sessionRepository,
                          ExamRepository examRepository,
                          StringRedisTemplate redisTemplate,
                          SessionReviewService sessionReviewService,
                          MongoOperations mongoOperations) {
        this.sessionRepository = sessionRepository;
        this.examRepository    = examRepository;
        this.redisTemplate     = redisTemplate;
        this.sessionReviewService = sessionReviewService;
        this.mongoOperations = mongoOperations;
    }

    // BE-11: createSession
    public SessionDTO createSession(String examId, String studentId) {
        Exam exam = examRepository.findById(examId)
            .orElseThrow(() -> new EntityNotFoundException("Exam not found: " + examId));

        if (exam.getStatus() != Exam.ExamStatus.ACTIVE) {
            throw new InvalidArgumentException("Exam is not published");
        }

        if (com.hoatv.exam.integrity.security.UserContext.isStudent()) {
            Integer studentGrade = com.hoatv.exam.integrity.security.UserContext.getStudentGrade();
            if (studentGrade != null) {
                Integer examGrade = exam.getGrade();
                if (examGrade == null) {
                    examGrade = ExamGradeExtractor.extractGradeFromTags(exam.getTags());
                }
                if (examGrade != null && !studentGrade.equals(examGrade)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        String.format("Student grade %d cannot access exam for grade %d", studentGrade, examGrade));
                }
            }
        }

        validateNoActiveSession(studentId, examId, exam);

        ExamSession session = new ExamSession();
        session.setId(UUID.randomUUID().toString());
        session.setExamId(examId);
        session.setStudentId(studentId);
        session.setStatus(ExamSession.SessionStatus.ACTIVE);
        session.setStartedAt(Instant.now());
        sessionRepository.save(session);

        int duration = exam.getDurationSeconds();
        redisTemplate.opsForValue().set(
            TIMER_KEY_PREFIX + session.getId(),
            String.valueOf(duration),
            duration, TimeUnit.SECONDS
        );
        redisTemplate.opsForSet().add(ACTIVE_SESSIONS_KEY, session.getId());

        String safeSessionId = session.getId() != null ? session.getId().replaceAll(LOG_INJECTION_REGEX, "_") : "";
        String safeStudentId = studentId != null ? studentId.replaceAll(LOG_INJECTION_REGEX, "_") : "";
        String safeExamId = examId != null ? examId.replaceAll(LOG_INJECTION_REGEX, "_") : "";
        logger.info("Session {} created for student {} on exam {}", safeSessionId, safeStudentId, safeExamId);
        return toDTO(session, duration);
    }

    // BE-12: getSession
    public Optional<SessionDTO> findSession(String sessionId) {
        return sessionRepository.findById(sessionId)
            .map(s -> toDTO(s, (int) getRemainingSeconds(sessionId)));
    }

    // BE-13: getTimer (REST fallback)
    public long getRemainingSeconds(String sessionId) {
        Long ttl = redisTemplate.getExpire(TIMER_KEY_PREFIX + sessionId, TimeUnit.SECONDS);
        return ttl != null && ttl > 0 ? ttl : 0;
    }

    // BE-14: getQuestion
    public QuestionSummaryDTO getQuestion(String sessionId, int questionNumber) {
        ExamSession session = findSessionOrThrow(sessionId);
        if (session.getStatus() != ExamSession.SessionStatus.ACTIVE) {
            throw new InvalidArgumentException(
                "Session is " + session.getStatus() + ", not ACTIVE");
        }
        Exam exam = examRepository.findById(session.getExamId())
            .orElseThrow(() -> new EntityNotFoundException("Exam not found"));

        List<Question> questionList = exam.getQuestions();
        return questionList.stream()
            .filter(q -> q.getQuestionNumber() == questionNumber)
            .findFirst()
            // Fallback: treat questionNumber as 1-based list index if no match by field
            .or(() -> (questionNumber >= 1 && questionNumber <= questionList.size())
                ? Optional.of(questionList.get(questionNumber - 1))
                : Optional.empty())
            .map(question -> toQuestionSummary(question, session))
            .orElseThrow(() -> new EntityNotFoundException(
                "Question " + questionNumber + " not found"));
    }

    // BE-15: saveAnswer
    public void saveAnswer(String sessionId, String questionId, String answer, boolean flaggedForReview,
                           List<AnswerPartDTO> answerParts, PictureDrawingDTO drawing) {
        ExamSession session = findSessionOrThrow(sessionId);
        if (session.getStatus() != ExamSession.SessionStatus.ACTIVE) {
            throw new InvalidArgumentException("Session is not ACTIVE");
        }
        if (questionId == null || questionId.isBlank()
                || questionId.contains(".") || questionId.startsWith("$")) {
            throw new InvalidArgumentException("Invalid question id");
        }
        PictureDrawing pictureDrawing = null;
        if (drawing != null) {
            Exam exam = examRepository.findById(session.getExamId())
                .orElseThrow(() -> new EntityNotFoundException("Exam not found"));
            Question question = exam.getQuestions().stream()
                .filter(item -> questionId.equals(item.getId()))
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Question not found"));
            if (!question.isColoringEnabled()
                    || (question.getType() != Question.QuestionType.ESSAY_SHORT
                        && question.getType() != Question.QuestionType.ESSAY_LONG)
                    || question.getImageData() == null || question.getImageData().isBlank()) {
                throw new InvalidArgumentException("Coloring is not enabled for this question");
            }
            pictureDrawing = PictureDrawingMapper.toDomain(drawing);
        }
        String path = "answers." + questionId;
        Update update = new Update()
            .set(path + ".answer", normalizeAnswer(answer, answerParts))
            .set(path + ".answerParts", toAnswerPartRecords(answerParts))
            .set(path + ".flaggedForReview", flaggedForReview)
            .set(path + ".savedAt", Instant.now());
        if (drawing != null) {
            update.set(path + ".pictureDrawing", pictureDrawing);
        }
        Query activeSession = Query.query(Criteria.where("_id").is(sessionId)
            .and("status").is(ExamSession.SessionStatus.ACTIVE));
        if (mongoOperations.updateFirst(activeSession, update, ExamSession.class).getMatchedCount() == 0) {
            throw new InvalidArgumentException("Session is not ACTIVE");
        }
    }

    // BE-16: submitExam
    public void submitExam(String sessionId, boolean forceSubmit) {
        ExamSession session = findSessionOrThrow(sessionId);
        if (session.getStatus() == ExamSession.SessionStatus.SUBMITTED
         || session.getStatus() == ExamSession.SessionStatus.FORCE_SUBMITTED) {
            // Clean up Redis even when already submitted to evict stale active_sessions entries
            redisTemplate.opsForSet().remove(ACTIVE_SESSIONS_KEY, sessionId);
            throw new DuplicateResourceException("Already submitted");
        }
        Query unsubmittedSession = Query.query(Criteria.where("_id").is(sessionId)
            .and("status").nin(ExamSession.SessionStatus.SUBMITTED, ExamSession.SessionStatus.FORCE_SUBMITTED));
        Update submit = new Update()
            .set("status", forceSubmit ? ExamSession.SessionStatus.FORCE_SUBMITTED
                                       : ExamSession.SessionStatus.SUBMITTED)
            .set("submittedAt", Instant.now());
        session = mongoOperations.findAndModify(unsubmittedSession, submit,
            FindAndModifyOptions.options().returnNew(true), ExamSession.class);
        if (session == null) {
            redisTemplate.opsForSet().remove(ACTIVE_SESSIONS_KEY, sessionId);
            throw new DuplicateResourceException("Already submitted");
        }

        redisTemplate.delete(TIMER_KEY_PREFIX + sessionId);
        redisTemplate.opsForSet().remove(ACTIVE_SESSIONS_KEY, sessionId);

        sessionReviewService.initializeScores(session);
        String safeSessionId = sessionId != null ? sessionId.replaceAll(LOG_INJECTION_REGEX, "_") : "";
        logger.info("Session {} submitted (force={})", safeSessionId, forceSubmit);
    }

    public Set<String> getActiveSessionIds() {
        Set<String> members = redisTemplate.opsForSet().members(ACTIVE_SESSIONS_KEY);
        return members != null ? members : Set.of();
    }

    public ExamSession findSessionOrThrow(String sessionId) {
        return sessionRepository.findById(sessionId)
            .orElseThrow(() -> new EntityNotFoundException("Session not found: " + sessionId));
    }

    private SessionDTO toDTO(ExamSession s, long remainingSeconds) {
        return new SessionDTO(s.getId(), s.getExamId(), s.getStudentId(),
            s.getStatus() != null ? s.getStatus().name() : "ACTIVE",
            s.getStartedAt(), remainingSeconds);
    }

    private QuestionSummaryDTO toQuestionSummary(Question question, ExamSession session) {
        QuestionStructureParser.ParsedQuestionContent parsedContent =
            question.getType() == Question.QuestionType.MCQ
                ? QuestionStructureParser.ParsedQuestionContent.empty()
                : QuestionStructureParser.parse(question.getContent());

        ExamSession.AnswerRecord saved = session.getAnswers().get(question.getId());
        AnswerDTO savedAnswer = saved == null ? null : new AnswerDTO(
            question.getId(), saved.getAnswer(), saved.isFlaggedForReview(),
            saved.getAnswerParts() == null ? List.of() : saved.getAnswerParts().stream()
                .map(part -> new AnswerPartDTO(part.getKey(), part.getAnswer())).toList(),
            PictureDrawingMapper.toDto(saved.getPictureDrawing()));
        return new QuestionSummaryDTO(
            question.getId(),
            question.getBankItemId(),
            question.getQuestionNumber(),
            question.getContent(),
            parsedContent.stem(),
            question.getType() != null ? question.getType().name() : "MCQ",
            question.getPoints(),
            question.getOptions(),
            parsedContent.parts(),
            question.isTruncated(),
            question.getImageData(),
            question.isColoringEnabled(),
            savedAnswer
        );
    }

    private String normalizeAnswer(String answer, List<AnswerPartDTO> answerParts) {
        if (answer != null && !answer.isBlank()) {
            return answer;
        }
        if (answerParts == null || answerParts.isEmpty()) {
            return answer;
        }
        return answerParts.stream()
            .filter(part -> part != null && part.answer() != null && !part.answer().isBlank())
            .map(part -> part.key() + ") " + part.answer().trim())
            .collect(Collectors.joining("\n\n"));
    }

    private List<ExamSession.AnswerPartRecord> toAnswerPartRecords(List<AnswerPartDTO> answerParts) {
        if (answerParts == null || answerParts.isEmpty()) {
            return List.of();
        }
        return answerParts.stream()
            .filter(Objects::nonNull)
            .map(part -> {
                ExamSession.AnswerPartRecord partRecord = new ExamSession.AnswerPartRecord();
                partRecord.setKey(part.key());
                partRecord.setAnswer(part.answer());
                return partRecord;
            })
            .toList();
    }

    private void validateNoActiveSession(String studentId, String examId, Exam exam) {
        sessionRepository.findFirstByStudentIdAndStatus(studentId, ExamSession.SessionStatus.ACTIVE)
            .ifPresent(activeSession -> {
                long remaining = getRemainingSeconds(activeSession.getId());
                boolean expired = remaining <= 0;
                if (activeSession.getStartedAt() != null) {
                    Exam prevExam = examId.equals(activeSession.getExamId())
                        ? exam
                        : examRepository.findById(activeSession.getExamId()).orElse(null);
                    if (prevExam != null && prevExam.getDurationSeconds() > 0) {
                        long elapsed = Duration.between(activeSession.getStartedAt(), Instant.now()).getSeconds();
                        expired = expired && elapsed >= prevExam.getDurationSeconds();
                    }
                }
                if (expired) {
                    try {
                        submitExam(activeSession.getId(), true);
                    } catch (Exception e) {
                        logger.warn("Auto-submitting expired session {} failed: {}", activeSession.getId(), e.getMessage());
                    }
                } else {
                    if (examId.equals(activeSession.getExamId())) {
                        throw new DuplicateResourceException("Student already has an active session for this exam");
                    }
                    throw new DuplicateResourceException("Student already has an active session in progress for another exam");
                }
            });
    }
}
