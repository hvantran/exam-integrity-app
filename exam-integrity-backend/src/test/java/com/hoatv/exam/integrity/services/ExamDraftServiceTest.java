package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.DraftQuestion;
import com.hoatv.exam.integrity.domain.Exam;
import com.hoatv.exam.integrity.domain.ExamDraft;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.domain.QuestionBankItem;
import com.hoatv.exam.integrity.domain.MatchingQuestion;
import com.hoatv.exam.integrity.dtos.DraftQuestionEditCommand;
import com.hoatv.exam.integrity.dtos.ExamDraftPublishCommand;
import com.hoatv.exam.integrity.repositories.ExamDraftRepository;
import com.hoatv.exam.integrity.repositories.ExamRepository;
import com.hoatv.exam.integrity.repositories.QuestionBankRepository;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExamDraftServiceTest {
    @Test
    void addAndEditRejectMatchingDataBeforeChangingDraft() {
        ExamDraftRepository drafts = mock(ExamDraftRepository.class);
        ExamDraftService service = new ExamDraftService(drafts, mock(ExamRepository.class),
            mock(QuestionBankRepository.class), "http://localhost");
        DraftQuestion question = new DraftQuestion();
        question.setId("question-1");
        question.setContent("Original");
        ExamDraft draft = new ExamDraft();
        draft.setStatus(ExamDraft.DraftStatus.UNDER_REVIEW);
        draft.setQuestions(new java.util.ArrayList<>(List.of(question)));
        when(drafts.findById("draft-1")).thenReturn(Optional.of(draft));
        MatchingQuestion matching = new MatchingQuestion(List.of(), List.of(), List.of());
        DraftQuestionEditCommand command = new DraftQuestionEditCommand(
            "Changed", "MATCHING_1", 1, null, null, null, null, null, null, matching);

        assertThatThrownBy(() -> service.addQuestion("draft-1", command, null))
            .isInstanceOf(InvalidArgumentException.class);
        assertThatThrownBy(() -> service.editQuestion("draft-1", "question-1", command))
            .isInstanceOf(InvalidArgumentException.class);
        org.assertj.core.api.Assertions.assertThat(question.getContent()).isEqualTo("Original");
        org.assertj.core.api.Assertions.assertThat(draft.getQuestions()).hasSize(1);
        verify(drafts, never()).save(any(ExamDraft.class));
    }

    @Test
    void publishRejectsMatchingQuestions() {
        ExamDraftRepository drafts = mock(ExamDraftRepository.class);
        ExamRepository exams = mock(ExamRepository.class);
        QuestionBankRepository bank = mock(QuestionBankRepository.class);
        ExamDraftService service = new ExamDraftService(drafts, exams, bank, "http://localhost");
        DraftQuestion question = new DraftQuestion();
        question.setId("question-1");
        question.setContent("Match");
        question.setType(Question.QuestionType.MATCHING_1);
        ExamDraft draft = new ExamDraft();
        draft.setStatus(ExamDraft.DraftStatus.UNDER_REVIEW);
        draft.setQuestions(List.of(question));
        when(drafts.findById("draft-1")).thenReturn(Optional.of(draft));
        lenient().when(bank.save(any(QuestionBankItem.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThatThrownBy(() -> service.publishDraft(
            "draft-1", new ExamDraftPublishCommand("Exam", 1800, List.of(), null)))
            .isInstanceOf(InvalidArgumentException.class)
            .hasMessageContaining("Matching questions");
        verify(exams, never()).save(any(Exam.class));
    }
}
