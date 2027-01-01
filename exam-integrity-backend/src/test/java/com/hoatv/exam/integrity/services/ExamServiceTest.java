package com.hoatv.exam.integrity.services;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hoatv.exam.integrity.domain.Exam;
import com.hoatv.exam.integrity.domain.ExamSession;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.domain.QuestionBankItem;
import com.hoatv.exam.integrity.dtos.CreateExamFromBankCommand;
import com.hoatv.exam.integrity.dtos.ExamDTO;
import com.hoatv.exam.integrity.dtos.ExamImportPayload;
import com.hoatv.exam.integrity.dtos.SyncExamQuestionsSummaryDTO;
import com.hoatv.exam.integrity.dtos.UpdateExamQuestionsFromBankCommand;
import com.hoatv.exam.integrity.repositories.ExamRepository;
import com.hoatv.exam.integrity.repositories.QuestionBankRepository;
import com.hoatv.exam.integrity.repositories.SessionRepository;
import com.hoatv.exam.integrity.security.UserContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;
import com.hoatv.fwk.common.exceptions.DuplicateResourceException;
import com.hoatv.fwk.common.exceptions.EntityNotFoundException;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExamServiceTest {

    @Mock
    private ExamRepository examRepository;

    @Mock(answer = org.mockito.Answers.CALLS_REAL_METHODS)
    private QuestionBankRepository questionBankRepository;

    @Mock
    private SessionRepository sessionRepository;

    @InjectMocks
    private ExamService examService;

    @Test
    void importedColoringQuestionRetainsItsSetting() throws Exception {
        ObjectMapper mapper = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        ExamImportPayload payload = mapper.readValue("""
            {"title":"Exam","durationSeconds":600,"questions":[
              {"content":"Color","type":"ESSAY_SHORT","imageData":"image","coloringEnabled":true}
            ]}
            """, ExamImportPayload.class);
        when(questionBankRepository.save(org.mockito.ArgumentMatchers.any(QuestionBankItem.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        examService.importFromJson(payload);
        ArgumentCaptor<Exam> saved = ArgumentCaptor.forClass(Exam.class);
        verify(examRepository).save(saved.capture());
        assertThat(saved.getValue().getQuestions().get(0).isColoringEnabled()).isTrue();
    }

    @Test
    void exportedColoringQuestionRetainsItsSetting() {
        Question question = new Question();
        question.setContent("Color");
        question.setType(Question.QuestionType.ESSAY_SHORT);
        question.setImageData("image");
        question.setColoringEnabled(true);
        Exam exam = new Exam();
        exam.setQuestions(List.of(question));
        when(examRepository.findById("exam")).thenReturn(java.util.Optional.of(exam));
        assertThat(new ObjectMapper().valueToTree(examService.exportToJson("exam"))
            .path("questions").get(0).path("coloringEnabled").asBoolean()).isTrue();
    }

    @Test
    void publicationChangesStudentExamListing() {
        Exam exam = new Exam();
        exam.setId("exam-1");
        exam.setTitle("Math");
        exam.setStatus(Exam.ExamStatus.DRAFT);
        when(examRepository.findById("exam-1")).thenReturn(java.util.Optional.of(exam));
        when(examRepository.save(org.mockito.ArgumentMatchers.any(Exam.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(examRepository.findByStatus(Exam.ExamStatus.ACTIVE))
            .thenAnswer(invocation -> exam.getStatus() == Exam.ExamStatus.ACTIVE ? List.of(exam) : List.of());

        assertThat(examService.listActive(null)).isEmpty();
        examService.updatePublication("exam-1", true);
        assertThat(examService.listActive(null)).extracting(ExamDTO::id).containsExactly("exam-1");
        examService.updatePublication("exam-1", false);
        assertThat(examService.listActive(null)).isEmpty();
    }

    @Test
    void publicationRejectsUnknownExam() {
        when(examRepository.findById("missing")).thenReturn(java.util.Optional.empty());
        assertThatThrownBy(() -> examService.updatePublication("missing", true))
            .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void unpublishedExamIsVisibleOnlyToStudentWithExistingSession() {
        Exam exam = new Exam();
        exam.setId("exam-1");
        exam.setStatus(Exam.ExamStatus.DRAFT);
        when(examRepository.findById("exam-1")).thenReturn(java.util.Optional.of(exam));
        UserContext.setStudent(true);
        UserContext.setUsername("student-1");
        try {
            assertThat(examService.getFullExam("exam-1")).isEmpty();

            ExamSession session = new ExamSession();
            session.setExamId("exam-1");
            when(sessionRepository.findFirstByStudentIdAndStatus("student-1", ExamSession.SessionStatus.ACTIVE))
                .thenReturn(java.util.Optional.of(session));
            assertThat(examService.getFullExam("exam-1")).isPresent();

            session.setExamId("different-exam");
            assertThat(examService.getFullExam("exam-1")).isEmpty();
        } finally {
            UserContext.clear();
        }
    }

    @Test
    void createFromBankSkipsQuestionsAlreadyUsedInOtherExams() {
        List<String> examTags = List.of("math");
        QuestionBankItem usedMcq = questionBankItem("bank-used-mcq", Question.QuestionType.MCQ);
        QuestionBankItem usedShort = questionBankItem("bank-used-short", Question.QuestionType.ESSAY_SHORT);
        QuestionBankItem usedLong = questionBankItem("bank-used-long", Question.QuestionType.ESSAY_LONG);
        QuestionBankItem availableMcq = questionBankItem("bank-available-mcq", Question.QuestionType.MCQ);
        QuestionBankItem availableShort = questionBankItem("bank-available-short", Question.QuestionType.ESSAY_SHORT);
        QuestionBankItem availableLong = questionBankItem("bank-available-long", Question.QuestionType.ESSAY_LONG);

        usedMcq.setTags(examTags);
        usedShort.setTags(examTags);
        usedLong.setTags(examTags);
        availableMcq.setTags(examTags);
        availableShort.setTags(examTags);
        availableLong.setTags(examTags);

        Exam existingExam = new Exam();
        existingExam.setId("exam-1");
        existingExam.setQuestions(List.of(
            questionFromBankItem("question-1", usedMcq.getId()),
            questionFromBankItem("question-2", usedShort.getId()),
            questionFromBankItem("question-3", usedLong.getId())
        ));

        when(examRepository.findAll()).thenReturn(List.of(existingExam));
        when(questionBankRepository.findAll()).thenReturn(List.of(
            usedMcq,
            usedShort,
            usedLong,
            availableMcq,
            availableShort,
            availableLong
        ));

        ExamDTO result = examService.createFromBank(new CreateExamFromBankCommand(
            "New exam",
            2700,
            examTags,
            null,
            null,
            1,
            1,
            1
        ));

        ArgumentCaptor<Exam> savedExamCaptor = ArgumentCaptor.forClass(Exam.class);
        verify(examRepository).save(savedExamCaptor.capture());

        Exam savedExam = savedExamCaptor.getValue();
        assertThat(savedExam.getQuestions()).hasSize(3);
        assertThat(savedExam.getQuestions())
            .extracting(Question::getBankItemId)
            .containsExactlyInAnyOrder(
                availableMcq.getId(),
                availableShort.getId(),
                availableLong.getId()
            );

        assertThat(result.questionCount()).isEqualTo(3);
        assertThat(result.title()).isEqualTo("New exam");
    }

    @Test
    void createFromBankRejectsExplicitSelectionWhenQuestionAlreadyUsed() {
        QuestionBankItem reusedItem = questionBankItem("bank-reused", Question.QuestionType.MCQ);
        reusedItem.setTags(List.of("math"));

        Exam existingExam = new Exam();
        existingExam.setId("exam-1");
        existingExam.setQuestions(List.of(questionFromBankItem("question-1", reusedItem.getId())));

        when(examRepository.findAll()).thenReturn(List.of(existingExam));
        when(questionBankRepository.findAll()).thenReturn(List.of(reusedItem));

        CreateExamFromBankCommand commandWithReusedItem = new CreateExamFromBankCommand(
            "New exam",
            2700,
            null,
            null,
            List.of(reusedItem.getId()),
            0,
            0,
            0
        );
        assertThatThrownBy(() -> examService.createFromBank(commandWithReusedItem))
            .isInstanceOf(DuplicateResourceException.class)
            .hasMessageContaining("already used in other exams");
    }

    @Test
    void createFromBankFailsWhenNoUnusedQuestionsRemainForRequestedType() {
        QuestionBankItem usedMcq = questionBankItem("bank-used-mcq", Question.QuestionType.MCQ);
        usedMcq.setTags(List.of("math"));

        Exam existingExam = new Exam();
        existingExam.setId("exam-1");
        existingExam.setQuestions(List.of(questionFromBankItem("question-1", usedMcq.getId())));

        when(examRepository.findAll()).thenReturn(List.of(existingExam));
        when(questionBankRepository.findAll()).thenReturn(List.of(usedMcq));

        CreateExamFromBankCommand commandWithNoUnusedQuestions = new CreateExamFromBankCommand(
            "New exam",
            2700,
            null,
            null,
            null,
            1,
            0,
            0
        );
        assertThatThrownBy(() -> examService.createFromBank(commandWithNoUnusedQuestions))
            .isInstanceOf(InvalidArgumentException.class)
            .hasMessageContaining("Not enough available MCQ questions");
    }

    @Test
    void importFromJsonCreatesExamWithAllSupportedQuestionTypes() {
        when(questionBankRepository.findAllByContentHash(org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(List.of());
        when(questionBankRepository.save(org.mockito.ArgumentMatchers.any(QuestionBankItem.class)))
            .thenAnswer(inv -> inv.getArgument(0));

        ExamImportPayload payload = new ExamImportPayload(
            "Imported Midterm",
            2700,
            List.of("math", "grade-5"),
            List.of(
                new ExamImportPayload.ImportedQuestion(
                    "2 + 2 = ?",
                    "MCQ",
                    null,
                    List.of("3", "4", "5", "6"),
                    "B",
                    null
                ),
                new ExamImportPayload.ImportedQuestion(
                    "Explain why 1/2 equals 2/4",
                    "ESSAY_SHORT",
                    null,
                    null,
                    null,
                    null
                ),
                new ExamImportPayload.ImportedQuestion(
                    "Solve the multi-step word problem",
                    "ESSAY_LONG",
                    null,
                    null,
                    null,
                    null
                )
            )
        );

        ExamDTO result = examService.importFromJson(payload);

        ArgumentCaptor<Exam> savedExamCaptor = ArgumentCaptor.forClass(Exam.class);
        verify(examRepository).save(savedExamCaptor.capture());

        Exam savedExam = savedExamCaptor.getValue();
        assertThat(savedExam.getTitle()).isEqualTo("Imported Midterm");
        assertThat(savedExam.getDurationSeconds()).isEqualTo(2700);
        assertThat(savedExam.getQuestions()).hasSize(3);
        assertThat(savedExam.getQuestions())
            .extracting(Question::getType)
            .containsExactly(
                Question.QuestionType.MCQ,
                Question.QuestionType.ESSAY_SHORT,
                Question.QuestionType.ESSAY_LONG
            );
        assertThat(savedExam.getQuestions())
            .extracting(Question::getPoints)
            .containsExactly(0.5, 1.0, 2.0);

        assertThat(result.title()).isEqualTo("Imported Midterm");
        assertThat(result.questionCount()).isEqualTo(3);
        assertThat(result.totalPoints()).isEqualTo(3.5);
    }

    @Test
    void importFromJsonLinksQuestionsToQuestionBank() {
        String content = "2 + 2 = ?";
        String hash = sha256(content);

        when(questionBankRepository.findAllByContentHash(hash)).thenReturn(List.of());
        when(questionBankRepository.save(org.mockito.ArgumentMatchers.any(QuestionBankItem.class)))
            .thenAnswer(inv -> inv.getArgument(0));

        ExamImportPayload payload = new ExamImportPayload(
            "Bank Link Test",
            1800,
            List.of("math"),
            List.of(new ExamImportPayload.ImportedQuestion(content, "MCQ", null, List.of("A", "B"), "A", null))
        );

        examService.importFromJson(payload);

        ArgumentCaptor<QuestionBankItem> bankCaptor = ArgumentCaptor.forClass(QuestionBankItem.class);
        verify(questionBankRepository).save(bankCaptor.capture());
        QuestionBankItem saved = bankCaptor.getValue();
        assertThat(saved.getContent()).isEqualTo(content);
        assertThat(saved.getContentHash()).isEqualTo(hash);
        assertThat(saved.getTags()).containsExactly("math");

        ArgumentCaptor<Exam> examCaptor = ArgumentCaptor.forClass(Exam.class);
        verify(examRepository).save(examCaptor.capture());
        assertThat(examCaptor.getValue().getQuestions().get(0).getBankItemId()).isNotNull();
    }

    @Test
    void importFromJsonReusesExistingBankItemWhenContentMatches() {
        String content = "Solve the equation";
        String hash = sha256(content);
        QuestionBankItem existing = questionBankItem("existing-bank-id", Question.QuestionType.ESSAY_SHORT);
        existing.setContentHash(hash);
        existing.setImageData(" ");

        when(questionBankRepository.findAllByContentHash(hash)).thenReturn(List.of(existing));

        ExamImportPayload payload = new ExamImportPayload(
            "Dedup Test",
            1800,
            List.of("algebra"),
            List.of(new ExamImportPayload.ImportedQuestion(content, "ESSAY_SHORT", null, null, null, null))
        );

        examService.importFromJson(payload);

        verify(questionBankRepository, never())
            .save(org.mockito.ArgumentMatchers.any(QuestionBankItem.class));

        ArgumentCaptor<Exam> examCaptor = ArgumentCaptor.forClass(Exam.class);
        verify(examRepository).save(examCaptor.capture());
        assertThat(examCaptor.getValue().getQuestions().get(0).getBankItemId()).isEqualTo("existing-bank-id");
    }

    @Test
    void importFromJsonCreatesBankItemWhenImageDiffers() {
        String content = "Identify the shape";
        QuestionBankItem existing = questionBankItem("existing-bank-id", Question.QuestionType.MCQ);
        existing.setContent(content);
        existing.setImageData("data:image/png;base64,AAAA");
        when(questionBankRepository.findAllByContentHash(sha256(content)))
            .thenReturn(List.of(existing));
        when(questionBankRepository.save(org.mockito.ArgumentMatchers.any(QuestionBankItem.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        ExamImportPayload payload = new ExamImportPayload(
            "Shapes", 1800, List.of(),
            List.of(new ExamImportPayload.ImportedQuestion(
                content, "MCQ", null, List.of("A", "B"), "A", "data:image/png;base64,BBBB"))
        );

        examService.importFromJson(payload);

        ArgumentCaptor<Exam> examCaptor = ArgumentCaptor.forClass(Exam.class);
        verify(examRepository).save(examCaptor.capture());
        assertThat(examCaptor.getValue().getQuestions().get(0).getBankItemId())
            .isNotEqualTo("existing-bank-id");
    }

    @Test
    void importFromJsonReusesExistingBankItemWhenImageMatches() {
        String content = "Identify the shape";
        String image = "data:image/png;base64,AAAA";
        QuestionBankItem existing = questionBankItem("matching-bank-id", Question.QuestionType.MCQ);
        existing.setContent(content);
        existing.setImageData(image);
        QuestionBankItem different = questionBankItem("different-bank-id", Question.QuestionType.MCQ);
        different.setContent(content);
        different.setImageData("data:image/png;base64,BBBB");
        when(questionBankRepository.findAllByContentHash(sha256(content)))
            .thenReturn(List.of(different, existing));
        ExamImportPayload payload = new ExamImportPayload(
            "Shapes", 1800, List.of(),
            List.of(new ExamImportPayload.ImportedQuestion(content, "MCQ", null, List.of("A", "B"), "A", image))
        );

        examService.importFromJson(payload);

        ArgumentCaptor<Exam> examCaptor = ArgumentCaptor.forClass(Exam.class);
        verify(examRepository).save(examCaptor.capture());
        assertThat(examCaptor.getValue().getQuestions().get(0).getBankItemId()).isEqualTo("matching-bank-id");
    }

    @Test
    void importFromJsonKeepsImageAndNoImageQuestionsDistinct() {
        String content = "Identify the shape";
        QuestionBankItem existing = questionBankItem("image-bank-id", Question.QuestionType.MCQ);
        existing.setContent(content);
        existing.setImageData("data:image/png;base64,AAAA");
        when(questionBankRepository.findAllByContentHash(sha256(content))).thenReturn(List.of(existing));
        when(questionBankRepository.save(org.mockito.ArgumentMatchers.any(QuestionBankItem.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        ExamImportPayload payload = new ExamImportPayload(
            "Shapes", 1800, List.of(),
            List.of(new ExamImportPayload.ImportedQuestion(content, "MCQ", null, List.of("A", "B"), "A", null))
        );

        examService.importFromJson(payload);

        ArgumentCaptor<Exam> examCaptor = ArgumentCaptor.forClass(Exam.class);
        verify(examRepository).save(examCaptor.capture());
        assertThat(examCaptor.getValue().getQuestions().get(0).getBankItemId()).isNotEqualTo("image-bank-id");
    }

    @Test
    void updateQuestionsFromBankReplacesExamQuestionSet() {
        QuestionBankItem bank1 = questionBankItem("bank-1", Question.QuestionType.MCQ);
        QuestionBankItem bank2 = questionBankItem("bank-2", Question.QuestionType.ESSAY_SHORT);
        bank1.setTags(List.of("math"));
        bank2.setTags(List.of("math"));

        Exam exam = new Exam();
        exam.setId("exam-1");
        exam.setTags(List.of("math"));
        exam.setQuestions(List.of(questionFromBankItem("old-question", "bank-old")));

        when(examRepository.findById("exam-1")).thenReturn(java.util.Optional.of(exam));
        when(examRepository.findAll()).thenReturn(List.of(exam));
        when(questionBankRepository.findAll()).thenReturn(List.of(bank1, bank2));

        ExamDTO result = examService.updateQuestionsFromBank(
            "exam-1",
            new UpdateExamQuestionsFromBankCommand(List.of("bank-1", "bank-2"))
        );

        ArgumentCaptor<Exam> savedExamCaptor = ArgumentCaptor.forClass(Exam.class);
        verify(examRepository).save(savedExamCaptor.capture());

        Exam saved = savedExamCaptor.getValue();
        assertThat(saved.getQuestions()).hasSize(2);
        assertThat(saved.getQuestions())
            .extracting(Question::getBankItemId)
            .containsExactly("bank-1", "bank-2");
        assertThat(saved.getQuestions())
            .extracting(Question::getQuestionNumber)
            .containsExactly(1, 2);

        assertThat(result.questionCount()).isEqualTo(2);
    }

    @Test
    void updateQuestionsFromBankRejectsSelectionUsedByOtherExams() {
        QuestionBankItem reused = questionBankItem("bank-reused", Question.QuestionType.MCQ);
        reused.setTags(List.of("math"));

        Exam targetExam = new Exam();
        targetExam.setId("exam-target");
        targetExam.setTags(List.of("math"));
        targetExam.setQuestions(List.of());

        Exam otherExam = new Exam();
        otherExam.setId("exam-other");
        otherExam.setQuestions(List.of(questionFromBankItem("q-1", "bank-reused")));

        when(examRepository.findById("exam-target")).thenReturn(java.util.Optional.of(targetExam));
        when(examRepository.findAll()).thenReturn(List.of(targetExam, otherExam));
        when(questionBankRepository.findAll()).thenReturn(List.of(reused));

        UpdateExamQuestionsFromBankCommand commandWithReusedQuestion = new UpdateExamQuestionsFromBankCommand(
            List.of("bank-reused")
        );
        assertThatThrownBy(() -> examService.updateQuestionsFromBank("exam-target", commandWithReusedQuestion))
            .isInstanceOf(DuplicateResourceException.class)
            .hasMessageContaining("already used in other exams");
    }

    @Test
    void getFullExamBackfillsBankItemIdFromQuestionBankHash() {
        String content = "What is 7 x 8?";
        String hash = sha256(content);

        Question question = new Question();
        question.setId("q-1");
        question.setQuestionNumber(1);
        question.setContent(content);
        question.setType(Question.QuestionType.MCQ);
        question.setPoints(0.5);
        question.setOptions(List.of("54", "56", "58", "60"));

        Exam exam = new Exam();
        exam.setId("exam-1");
        exam.setTitle("Math Quiz");
        exam.setDurationSeconds(1800);
        exam.setQuestions(List.of(question));

        QuestionBankItem bankItem = questionBankItem("bank-1", Question.QuestionType.MCQ);
        bankItem.setContentHash(hash);
        QuestionBankItem otherImage = questionBankItem("bank-2", Question.QuestionType.MCQ);
        otherImage.setContentHash(hash);
        otherImage.setImageData("data:image/png;base64,AAAA");

        when(examRepository.findById("exam-1")).thenReturn(java.util.Optional.of(exam));
        when(questionBankRepository.findAllByContentHash(hash)).thenReturn(List.of(otherImage, bankItem));

        ExamDTO full = examService.getFullExam("exam-1").orElseThrow();

        assertThat(full.questions()).hasSize(1);
        assertThat(full.questions().get(0).bankItemId()).isEqualTo("bank-1");
        verify(examRepository).save(exam);
    }

    @Test
    void syncQuestionsFromBankSuccessfullyUpdatesLinkedQuestions() {
        Question linkedQ = new Question();
        linkedQ.setId("q-1");
        linkedQ.setQuestionNumber(1);
        linkedQ.setBankItemId("bank-100");
        linkedQ.setContent("Old Content");
        linkedQ.setType(Question.QuestionType.MCQ);
        linkedQ.setPoints(1.0);
        linkedQ.setOptions(List.of("Old A", "Old B"));
        linkedQ.setCorrectAnswer("Old A");

        Question unlinkedQ = new Question();
        unlinkedQ.setId("q-2");
        unlinkedQ.setQuestionNumber(2);
        unlinkedQ.setBankItemId(null);
        unlinkedQ.setContent("Unlinked Content");
        unlinkedQ.setType(Question.QuestionType.ESSAY_SHORT);
        unlinkedQ.setPoints(2.0);

        Exam exam = new Exam();
        exam.setId("exam-1");
        exam.setTitle("Test Exam");
        exam.setQuestions(new java.util.ArrayList<>(List.of(linkedQ, unlinkedQ)));
        exam.setTotalPoints(3.0);

        QuestionBankItem updatedBankItem = questionBankItem("bank-100", Question.QuestionType.MCQ);
        updatedBankItem.setContent("New Content from Bank");
        updatedBankItem.setPoints(2.5);
        updatedBankItem.setOptions(List.of("New A", "New B", "New C"));
        updatedBankItem.setCorrectAnswer("New B");

        when(examRepository.findById("exam-1")).thenReturn(java.util.Optional.of(exam));
        when(questionBankRepository.findAllById(List.of("bank-100"))).thenReturn(List.of(updatedBankItem));

        SyncExamQuestionsSummaryDTO summary = examService.syncQuestionsFromBank("exam-1");

        assertThat(summary.examId()).isEqualTo("exam-1");
        assertThat(summary.totalQuestions()).isEqualTo(2);
        assertThat(summary.syncedCount()).isEqualTo(1);
        assertThat(summary.unlinkedCount()).isEqualTo(1);
        assertThat(summary.missingBankItemIds()).isEmpty();

        assertThat(linkedQ.getContent()).isEqualTo("New Content from Bank");
        assertThat(linkedQ.getPoints()).isEqualTo(2.5);
        assertThat(linkedQ.getOptions()).containsExactly("New A", "New B", "New C");
        assertThat(linkedQ.getCorrectAnswer()).isEqualTo("New B");
        assertThat(unlinkedQ.getContent()).isEqualTo("Unlinked Content");
        assertThat(exam.getTotalPoints()).isEqualTo(4.5);
        verify(examRepository).save(exam);
    }

    @Test
    void syncQuestionsFromBankHandlesMissingBankItem() {
        Question linkedQ = new Question();
        linkedQ.setId("q-1");
        linkedQ.setQuestionNumber(1);
        linkedQ.setBankItemId("bank-deleted");
        linkedQ.setContent("Original Content");
        linkedQ.setType(Question.QuestionType.MCQ);
        linkedQ.setPoints(1.0);

        Exam exam = new Exam();
        exam.setId("exam-2");
        exam.setTitle("Test Exam 2");
        exam.setQuestions(new java.util.ArrayList<>(List.of(linkedQ)));
        exam.setTotalPoints(1.0);

        when(examRepository.findById("exam-2")).thenReturn(java.util.Optional.of(exam));
        when(questionBankRepository.findAllById(List.of("bank-deleted"))).thenReturn(List.of());

        SyncExamQuestionsSummaryDTO summary = examService.syncQuestionsFromBank("exam-2");

        assertThat(summary.totalQuestions()).isEqualTo(1);
        assertThat(summary.syncedCount()).isZero();
        assertThat(summary.unlinkedCount()).isZero();
        assertThat(summary.missingBankItemIds()).containsExactly("bank-deleted");
        assertThat(linkedQ.getContent()).isEqualTo("Original Content");
        verify(examRepository).save(exam);
    }

    @Test
    void syncQuestionsFromBankThrowsNotFoundWhenExamMissing() {
        when(examRepository.findById("non-existent")).thenReturn(java.util.Optional.empty());

        assertThatThrownBy(() -> examService.syncQuestionsFromBank("non-existent"))
            .isInstanceOf(EntityNotFoundException.class)
            .hasMessageContaining("Exam not found");
    }


    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static QuestionBankItem questionBankItem(String id, Question.QuestionType type) {
        QuestionBankItem item = new QuestionBankItem();
        item.setId(id);
        item.setType(type);
        item.setContent("Question content for " + id);
        item.setPoints(1.0);
        item.setOptions(List.of("A", "B", "C", "D"));
        return item;
    }

    private static Question questionFromBankItem(String questionId, String bankItemId) {
        Question question = new Question();
        question.setId(questionId);
        question.setBankItemId(bankItemId);
        return question;
    }

    @Test
    void listActiveFiltersByStudentGradeFromUserContext() {
        try {
            Exam examGrade1 = new Exam();
            examGrade1.setId("exam-1");
            examGrade1.setTitle("Grade 1 Math");
            examGrade1.setStatus(Exam.ExamStatus.ACTIVE);
            examGrade1.setTags(List.of("math", "grade 1"));

            Exam examGrade4 = new Exam();
            examGrade4.setId("exam-4");
            examGrade4.setTitle("Grade 4 Math");
            examGrade4.setStatus(Exam.ExamStatus.ACTIVE);
            examGrade4.setTags(List.of("math", "grade 4"));

            when(examRepository.findByStatus(Exam.ExamStatus.ACTIVE))
                .thenReturn(List.of(examGrade1, examGrade4));

            com.hoatv.exam.integrity.security.UserContext.setStudent(true);
            com.hoatv.exam.integrity.security.UserContext.setStudentGrade(1);

            List<ExamDTO> student1Exams = examService.listActive(null);
            assertThat(student1Exams).hasSize(1);
            assertThat(student1Exams.get(0).id()).isEqualTo("exam-1");
            assertThat(student1Exams.get(0).grade()).isEqualTo(1);
        } finally {
            com.hoatv.exam.integrity.security.UserContext.clear();
        }
    }

    @Test
    void listActiveReturnsAllOrRequestedGradeForTeacher() {
        try {
            Exam examGrade1 = new Exam();
            examGrade1.setId("exam-1");
            examGrade1.setTitle("Grade 1 Math");
            examGrade1.setStatus(Exam.ExamStatus.ACTIVE);
            examGrade1.setTags(List.of("math", "grade 1"));

            Exam examGrade4 = new Exam();
            examGrade4.setId("exam-4");
            examGrade4.setTitle("Grade 4 Math");
            examGrade4.setStatus(Exam.ExamStatus.ACTIVE);
            examGrade4.setTags(List.of("math", "grade 4"));

            when(examRepository.findByStatus(Exam.ExamStatus.ACTIVE))
                .thenReturn(List.of(examGrade1, examGrade4));

            com.hoatv.exam.integrity.security.UserContext.setStudent(false);

            List<ExamDTO> allExams = examService.listActive(null, null);
            assertThat(allExams).hasSize(2);

            List<ExamDTO> grade4Exams = examService.listActive(null, 4);
            assertThat(grade4Exams).hasSize(1);
            assertThat(grade4Exams.get(0).id()).isEqualTo("exam-4");
        } finally {
            com.hoatv.exam.integrity.security.UserContext.clear();
        }
    }
}