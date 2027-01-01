package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.Exam;
import com.hoatv.exam.integrity.domain.ExamSession;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.domain.Rubric;
import com.hoatv.exam.integrity.domain.Score;
import com.hoatv.exam.integrity.dtos.ReviewDashboardDTO;
import com.hoatv.exam.integrity.dtos.ScoreDTO;
import com.hoatv.exam.integrity.dtos.SessionResultSummaryDTO;
import com.hoatv.exam.integrity.dtos.TeacherScoreUpdateDTO;
import com.hoatv.exam.integrity.repositories.ExamRepository;
import com.hoatv.exam.integrity.repositories.ScoreRepository;
import com.hoatv.exam.integrity.repositories.SessionRepository;
import org.springframework.stereotype.Service;
import com.hoatv.fwk.common.exceptions.EntityNotFoundException;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;

import java.util.EnumSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

@Service
public class SessionReviewService {

    private static final EnumSet<Score.ScoreStatus> TEACHER_PENDING_STATUSES = EnumSet.of(
        Score.ScoreStatus.SELF_GRADE_REQUIRED,
        Score.ScoreStatus.PENDING_ESSAY
    );

    private final ScoreRepository scoreRepository;
    private final SessionRepository sessionRepository;
    private final ExamRepository examRepository;
    private final UserProfileService userProfileService;

    public SessionReviewService(ScoreRepository scoreRepository,
                                SessionRepository sessionRepository,
                                ExamRepository examRepository,
                                UserProfileService userProfileService) {
        this.scoreRepository = scoreRepository;
        this.sessionRepository = sessionRepository;
        this.examRepository = examRepository;
        this.userProfileService = userProfileService;
    }

    public void initializeScores(ExamSession session) {
        if (!scoreRepository.findBySessionId(session.getId()).isEmpty()) {
            return;
        }

        Exam exam = examRepository.findById(session.getExamId())
            .orElseThrow(() -> new EntityNotFoundException("Exam not found: " + session.getExamId()));

        List<Score> scores = exam.getQuestions().stream()
            .map(question -> createInitialScore(session, question))
            .toList();

        scoreRepository.saveAll(scores);
        recordSessionScoreToProfile(session);
    }

    public Optional<ReviewDashboardDTO> getReviewDashboard(String sessionId) {
        ExamSession session = sessionRepository.findById(sessionId).orElse(null);
        if (session == null) {
            return Optional.empty();
        }

        List<Score> scores = scoreRepository.findBySessionId(sessionId).stream()
            .sorted(Comparator.comparingInt(Score::getQuestionNumber))
            .toList();
        if (scores.isEmpty()) {
            return Optional.empty();
        }

        Set<String> questionIds = scores.stream()
            .map(Score::getQuestionId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());

        Map<String, Question> questionMap = loadQuestionMap(session.getExamId(), questionIds);
        Map<String, Map<String, String>> optionLookupByQuestionId = buildOptionLookupByQuestionId(questionMap);
        double totalEarned = scores.stream().mapToDouble(Score::getEarnedPoints).sum();
        double totalMax = scores.stream().mapToDouble(Score::getMaxPoints).sum();
        double finalScore10 = totalMax > 0 ? roundToOneDecimal((totalEarned / totalMax) * 10.0) : 0.0;

        List<Integer> missedNumbers = scores.stream()
            .filter(score -> score.getStatus() == Score.ScoreStatus.INCORRECT
                || score.getStatus() == Score.ScoreStatus.INCOMPLETE_QUESTION
                || score.getStatus() == Score.ScoreStatus.MULTIPLE_ANSWERS_FLAG)
            .map(Score::getQuestionNumber)
            .toList();

        List<ScoreDTO> scoreDTOs = scores.stream()
            .map(score -> toScoreDTO(
                score,
                questionMap.get(score.getQuestionId()),
                optionLookupByQuestionId.get(score.getQuestionId()),
                session.getAnswers().get(score.getQuestionId())
            ))
            .toList();

        return Optional.of(new ReviewDashboardDTO(
            sessionId,
            totalEarned,
            totalMax,
            finalScore10,
            missedNumbers,
            scoreDTOs
        ));
    }

    public List<SessionResultSummaryDTO> getStudentResults(String studentId) {
        return sessionRepository.findByStudentId(studentId).stream()
            .filter(session -> session.getStatus() != ExamSession.SessionStatus.ACTIVE)
            .sorted(Comparator.comparing(ExamSession::getSubmittedAt, Comparator.nullsLast(Comparator.reverseOrder())))
            .map(this::toSummary)
            .toList();
    }

    public List<SessionResultSummaryDTO> getTeacherScoringQueue() {
        Map<String, Long> pendingEssayCounts = scoreRepository.findByStatusIn(TEACHER_PENDING_STATUSES).stream()
            .collect(Collectors.groupingBy(Score::getSessionId, Collectors.counting()));

        return pendingEssayCounts.keySet().stream()
            .map(sessionRepository::findById)
            .flatMap(Optional::stream)
            .sorted(Comparator.comparing(ExamSession::getSubmittedAt, Comparator.nullsLast(Comparator.naturalOrder())))
            .map(this::toSummary)
            .toList();
    }

    public ReviewDashboardDTO gradeEssay(String sessionId, String questionId, TeacherScoreUpdateDTO updateDTO) {
        Score score = scoreRepository.findBySessionIdAndQuestionId(sessionId, questionId)
            .orElseThrow(() -> new EntityNotFoundException("Score not found for question: " + questionId));

        if (Question.QuestionType.MCQ.name().equals(score.getQuestionType())) {
            throw new InvalidArgumentException("MCQ questions are auto-graded and cannot be teacher-scored");
        }

        double earnedPoints = updateDTO.earnedPoints();
        if (earnedPoints > score.getMaxPoints()) {
            throw new InvalidArgumentException(
                "Essay score cannot exceed configured question points"
            );
        }

        score.setEarnedPoints(earnedPoints);
        score.setStatus(resolveManualStatus(earnedPoints, score.getMaxPoints()));
        if (updateDTO.explanation() != null) {
            score.setExplanation(updateDTO.explanation().trim());
        }
        scoreRepository.save(score);

        ExamSession session = sessionRepository.findById(sessionId).orElse(null);
        if (session != null) {
            recordSessionScoreToProfile(session);
        }

        return getReviewDashboard(sessionId)
            .orElseThrow(() -> new EntityNotFoundException("Review dashboard not found for session: " + sessionId));
    }

    public ReviewDashboardDTO markAllIncorrect(String sessionId) {
        ExamSession session = sessionRepository.findById(sessionId)
            .orElseThrow(() -> new EntityNotFoundException("Session not found: " + sessionId));

        List<Score> scores = scoreRepository.findBySessionId(sessionId);
        if (scores.isEmpty()) {
            throw new EntityNotFoundException("Scores not found for session: " + sessionId);
        }

        for (Score score : scores) {
            score.setEarnedPoints(0.0);
            score.setStatus(Score.ScoreStatus.INCORRECT);
        }
        scoreRepository.saveAll(scores);

        recordSessionScoreToProfile(session);

        return getReviewDashboard(sessionId)
            .orElseThrow(() -> new EntityNotFoundException("Review dashboard not found for session: " + sessionId));
    }

    private Score createInitialScore(ExamSession session, Question question) {
        String studentAnswer = Optional.ofNullable(session.getAnswers().get(question.getId()))
            .map(ExamSession.AnswerRecord::getAnswer)
            .orElse("");

        Score score = baseScore(session.getId(), question, studentAnswer);
        if (question.getType() == Question.QuestionType.MCQ) {
            return scoreMcq(score, question, studentAnswer);
        }

        score.setEarnedPoints(0);
        score.setStatus(Score.ScoreStatus.SELF_GRADE_REQUIRED);
        return score;
    }

    private Score baseScore(String sessionId, Question question, String studentAnswer) {
        Score score = new Score();
        score.setId(UUID.randomUUID().toString());
        score.setSessionId(sessionId);
        score.setQuestionId(question.getId());
        score.setQuestionNumber(question.getQuestionNumber());
        score.setQuestionType(question.getType() != null ? question.getType().name() : Question.QuestionType.MCQ.name());
        score.setStudentAnswer(studentAnswer);
        score.setMaxPoints(question.getPoints());
        score.setCorrectAnswer(resolveReferenceAnswer(question));
        return score;
    }

    private Score scoreMcq(Score score, Question question, String studentAnswer) {
        if (studentAnswer != null && studentAnswer.contains(",")) {
            score.setStatus(Score.ScoreStatus.MULTIPLE_ANSWERS_FLAG);
            score.setEarnedPoints(0);
            return score;
        }

        if (question.isTruncated()) {
            score.setStatus(Score.ScoreStatus.INCOMPLETE_QUESTION);
            score.setEarnedPoints(0);
            return score;
        }

        if (studentAnswer == null || studentAnswer.isBlank()) {
            score.setStatus(Score.ScoreStatus.INCORRECT);
            score.setEarnedPoints(0);
            return score;
        }

        boolean correct = question.getCorrectAnswer() != null
            && studentAnswer.trim().equalsIgnoreCase(question.getCorrectAnswer().trim());

        score.setStatus(correct ? Score.ScoreStatus.CORRECT : Score.ScoreStatus.INCORRECT);
        score.setEarnedPoints(correct ? question.getPoints() : 0);
        score.setExplanation(correct ? "" : "Review the reference answer for the expected choice.");
        return score;
    }

    private Map<String, Question> loadQuestionMap(String examId, Set<String> requestedQuestionIds) {
        Exam exam = examRepository.findById(examId)
            .orElseThrow(() -> new EntityNotFoundException("Exam not found: " + examId));

        Map<String, Question> questionMap = new HashMap<>();
        for (Question question : exam.getQuestions()) {
            if (requestedQuestionIds.contains(question.getId())) {
                questionMap.put(question.getId(), question);
            }
        }
        return questionMap;
    }

    private Map<String, Map<String, String>> buildOptionLookupByQuestionId(Map<String, Question> questionMap) {
        Map<String, Map<String, String>> optionLookupByQuestionId = new HashMap<>();
        for (Map.Entry<String, Question> entry : questionMap.entrySet()) {
            Question question = entry.getValue();
            if (question != null && question.getOptions() != null && !question.getOptions().isEmpty()) {
                optionLookupByQuestionId.put(entry.getKey(), buildOptionLookup(question.getOptions()));
            }
        }
        return optionLookupByQuestionId;
    }

    private Map<String, String> buildOptionLookup(List<String> options) {
        Map<String, String> optionLookup = new HashMap<>();
        for (int i = 0; i < options.size(); i++) {
            String option = options.get(i);
            if (option == null || option.isBlank()) {
                continue;
            }

            String label = String.valueOf((char) ('A' + i));
            optionLookup.put(label, toDisplayOption(label, option));
        }
        return optionLookup;
    }

    private static final Pattern OPTION_PREFIX_PATTERN = Pattern.compile("^[A-Ha-h][./、)\\-:]\\s*");

    private String toDisplayOption(String label, String rawOption) {
        String normalizedOptionText = OPTION_PREFIX_PATTERN.matcher(rawOption.trim()).replaceFirst("");
        return label + ". " + normalizedOptionText;
    }

    private ScoreDTO toScoreDTO(Score score, Question question, Map<String, String> optionLookup,
                                ExamSession.AnswerRecord answer) {
        String questionText = question != null ? question.getContent() : null;
        
        String studentAnswerDisplay = score.getStudentAnswer();
        String correctAnswerDisplay = score.getCorrectAnswer();
        
        // For MCQ questions, resolve answers to full option text
        if (question != null
            && Question.QuestionType.MCQ.name().equals(score.getQuestionType())
            && optionLookup != null
            && !optionLookup.isEmpty()) {
            studentAnswerDisplay = resolveSingleLabelToOption(score.getStudentAnswer(), optionLookup);
            correctAnswerDisplay = resolveSingleLabelToOption(score.getCorrectAnswer(), optionLookup);
        }
        
        return new ScoreDTO(
            score.getQuestionId(),
            score.getQuestionNumber(),
            score.getEarnedPoints(),
            score.getMaxPoints(),
            score.getStatus() != null ? score.getStatus().name() : Score.ScoreStatus.INCORRECT.name(),
            score.getQuestionType(),
            questionText,
            studentAnswerDisplay,
            correctAnswerDisplay,
            score.getExplanation(),
            score.getScoreBreakdownJson(),
            question != null && question.isColoringEnabled() ? question.getImageData() : null,
            answer != null ? PictureDrawingMapper.toDto(answer.getPictureDrawing()) : null
        );
    }

    /**
     * Matches a single label (A, B, C, etc.) to its option text.
     * Example: input="B", options=["A. Bangkok", "B. Paris", ...] → "B. Paris"
     */
    private String resolveSingleLabelToOption(String label, Map<String, String> optionLookup) {
        if (label == null || label.isBlank() || optionLookup == null || optionLookup.isEmpty()) {
            return label;
        }

        String upperLabel = label.trim().toUpperCase();

        if (upperLabel.contains(",")) {
            return java.util.Arrays.stream(upperLabel.split(","))
                .map(String::trim)
                .filter(part -> !part.isBlank())
                .map(part -> optionLookup.getOrDefault(part, part))
                .collect(Collectors.joining(", "));
        }

        return optionLookup.getOrDefault(upperLabel, label);
    }

    private SessionResultSummaryDTO toSummary(ExamSession session) {
        Exam exam = examRepository.findById(session.getExamId()).orElse(null);
        List<Score> scores = scoreRepository.findBySessionId(session.getId());
        double totalEarned = scores.stream().mapToDouble(Score::getEarnedPoints).sum();
        double totalMax = scores.stream().mapToDouble(Score::getMaxPoints).sum();
        int pendingEssayCount = (int) scores.stream()
            .filter(score -> score.getStatus() == Score.ScoreStatus.SELF_GRADE_REQUIRED
                || score.getStatus() == Score.ScoreStatus.PENDING_ESSAY)
            .count();
        double finalScore10 = totalMax > 0 ? roundToOneDecimal((totalEarned / totalMax) * 10.0) : 0.0;
        int answeredQuestionsCount = countAnsweredQuestions(session);
        int starsEarned = userProfileService.calculateStarsEarned(finalScore10, answeredQuestionsCount);

        return new SessionResultSummaryDTO(
            session.getId(),
            session.getExamId(),
            exam != null ? exam.getTitle() : session.getExamId(),
            session.getStudentId(),
            session.getStatus() != null ? session.getStatus().name() : ExamSession.SessionStatus.SUBMITTED.name(),
            session.getSubmittedAt(),
            totalEarned,
            totalMax,
            finalScore10,
            pendingEssayCount,
            starsEarned
        );
    }

    public void recordSessionScoreToProfile(ExamSession session) {
        if (session == null || session.getStudentId() == null) {
            return;
        }
        List<Score> scores = scoreRepository.findBySessionId(session.getId());
        double totalEarned = scores.stream().mapToDouble(Score::getEarnedPoints).sum();
        double totalMax = scores.stream().mapToDouble(Score::getMaxPoints).sum();
        double finalScore10 = totalMax > 0 ? roundToOneDecimal((totalEarned / totalMax) * 10.0) : 0.0;
        int answeredQuestionsCount = countAnsweredQuestions(session);
        userProfileService.recordSessionCompletion(session.getStudentId(), session.getId(), finalScore10, answeredQuestionsCount);
    }

    private int countAnsweredQuestions(ExamSession session) {
        if (session == null || session.getAnswers() == null) {
            return 0;
        }
        return (int) session.getAnswers().values().stream()
            .filter(this::isAnswered)
            .count();
    }

    private boolean isAnswered(ExamSession.AnswerRecord record) {
        if (record == null) {
            return false;
        }
        if (record.getAnswer() != null && !record.getAnswer().trim().isEmpty()) {
            return true;
        }
        if (record.getPictureDrawing() != null && !record.getPictureDrawing().strokes().isEmpty()) {
            return true;
        }
        if (record.getAnswerParts() != null && !record.getAnswerParts().isEmpty()) {
            return record.getAnswerParts().stream()
                .anyMatch(part -> part != null && part.getAnswer() != null && !part.getAnswer().trim().isEmpty());
        }
        return false;
    }

    private String resolveReferenceAnswer(Question question) {
        if (question.getCorrectAnswer() != null && !question.getCorrectAnswer().isBlank()) {
            return question.getCorrectAnswer();
        }

        Rubric rubric = question.getRubric();
        if (rubric == null) {
            return null;
        }
        if (rubric.getModelAnswer() != null && !rubric.getModelAnswer().isBlank()) {
            return rubric.getModelAnswer();
        }
        if (rubric.getFinalAnswer() != null && !rubric.getFinalAnswer().isBlank()) {
            return rubric.getFinalAnswer();
        }
        if (rubric.getExpectedSteps() != null && !rubric.getExpectedSteps().isEmpty()) {
            return String.join("; ", rubric.getExpectedSteps());
        }
        return null;
    }

    private Score.ScoreStatus resolveManualStatus(double earnedPoints, double maxPoints) {
        if (earnedPoints <= 0) {
            return Score.ScoreStatus.INCORRECT;
        }
        if (earnedPoints >= maxPoints) {
            return Score.ScoreStatus.CORRECT;
        }
        return Score.ScoreStatus.PARTIAL;
    }

    private double roundToOneDecimal(double value) {
        return Math.round(value * 10.0) / 10.0;
    }
}