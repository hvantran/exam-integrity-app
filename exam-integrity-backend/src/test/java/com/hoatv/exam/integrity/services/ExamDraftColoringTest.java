package com.hoatv.exam.integrity.services;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hoatv.exam.integrity.domain.DraftQuestion;
import com.hoatv.exam.integrity.domain.Exam;
import com.hoatv.exam.integrity.domain.ExamDraft;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.domain.QuestionBankItem;
import com.hoatv.exam.integrity.dtos.DraftQuestionEditCommand;
import com.hoatv.exam.integrity.dtos.ExamDraftPublishCommand;
import com.hoatv.exam.integrity.repositories.ExamDraftRepository;
import com.hoatv.exam.integrity.repositories.ExamRepository;
import com.hoatv.exam.integrity.repositories.QuestionBankRepository;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

class ExamDraftColoringTest {
    private final ObjectMapper mapper = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private final ExamDraftRepository drafts = mock(ExamDraftRepository.class);
    private final ExamRepository exams = mock(ExamRepository.class);
    private final QuestionBankRepository bank = mock(QuestionBankRepository.class);
    private final ExamDraftService service = new ExamDraftService(
            drafts, exams, bank, "");
    private final DraftQuestion question = new DraftQuestion();

    @BeforeEach
    void setUp() {
        question.setId("question-1");
        question.setContent("Color the picture");
        question.setType(Question.QuestionType.ESSAY_SHORT);
        question.setImageData("data:image/png;base64,abc");
        ExamDraft draft = new ExamDraft();
        draft.setId("draft-1");
        draft.setStatus(ExamDraft.DraftStatus.UNDER_REVIEW);
        draft.setQuestions(new ArrayList<>(List.of(question)));
        when(drafts.findById("draft-1")).thenReturn(Optional.of(draft));
    }

    @Test
    void teacherCanEnableColoringOnAnEssayPicture() throws Exception {
        service.editQuestion("draft-1", "question-1", command("{\"coloringEnabled\":true}"));

        assertThat(mapper.valueToTree(service.getDraftFull("draft-1"))
                .path("questions").get(0).path("coloringEnabled").asBoolean()).isTrue();
    }

    @Test
    void rejectsColoringForMultipleChoice() throws Exception {
        question.setType(Question.QuestionType.MCQ);

        assertThatThrownBy(() ->
                service.editQuestion("draft-1", "question-1", command("{\"coloringEnabled\":true}")))
                .isInstanceOf(InvalidArgumentException.class);
    }

    @Test
    void rejectsColoringWithoutAnImage() throws Exception {
        question.setImageData(null);
        assertThatThrownBy(() ->
                service.editQuestion("draft-1", "question-1", command("{\"coloringEnabled\":true}")))
                .isInstanceOf(InvalidArgumentException.class);
    }

    @Test
    void newlyAddedQuestionCanEnableColoring() throws Exception {
        var result = service.addQuestion("draft-1", command("""
                {"content":"Draw","type":"ESSAY_SHORT",
                 "imageData":"data:image/png;base64,abc","coloringEnabled":true}
                """), null);

        assertThat(mapper.valueToTree(result).path("coloringEnabled").asBoolean()).isTrue();
    }

    @Test
    void publishedQuestionRetainsColoring() throws Exception {
        service.editQuestion("draft-1", "question-1", command("{\"coloringEnabled\":true}"));
        when(bank.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        service.publishDraft("draft-1", new ExamDraftPublishCommand("Exam", 600, List.of(), null));

        ArgumentCaptor<Exam> saved = ArgumentCaptor.forClass(Exam.class);
        verify(exams, atLeastOnce()).save(saved.capture());
        assertThat(mapper.valueToTree(saved.getValue().getQuestions().get(0))
                .path("coloringEnabled").asBoolean()).isTrue();
    }

    @Test
    void publishedQuestionCopiesColoringToQuestionBank() throws Exception {
        service.editQuestion("draft-1", "question-1", command("{\"coloringEnabled\":true}"));
        when(bank.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        service.publishDraft("draft-1", new ExamDraftPublishCommand("Exam", 600, List.of(), null));

        ArgumentCaptor<QuestionBankItem> saved = ArgumentCaptor.forClass(QuestionBankItem.class);
        verify(bank).save(saved.capture());
        saved.getValue().setAddedAt(null);
        assertThat(mapper.valueToTree(saved.getValue()).path("coloringEnabled").asBoolean()).isTrue();
    }

    @Test
    void removingImageDisablesColoring() throws Exception {
        service.editQuestion("draft-1", "question-1", command("{\"coloringEnabled\":true}"));
        assertThat(mapper.valueToTree(service.getDraftFull("draft-1"))
                .path("questions").get(0).path("coloringEnabled").asBoolean()).isTrue();
        service.editQuestion("draft-1", "question-1", command("{\"imageData\":\"\"}"));

        assertThat(mapper.valueToTree(service.getDraftFull("draft-1"))
                .path("questions").get(0).path("coloringEnabled").asBoolean()).isFalse();
    }

    private DraftQuestionEditCommand command(String json) throws Exception {
        return mapper.readValue(json, DraftQuestionEditCommand.class);
    }
}
