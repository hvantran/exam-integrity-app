package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.DraftQuestion;
import com.hoatv.exam.integrity.domain.Exam;
import com.hoatv.exam.integrity.domain.ExamDraft;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.domain.QuestionBankItem;
import com.hoatv.exam.integrity.dtos.ExamDraftPublishCommand;
import com.hoatv.exam.integrity.repositories.ExamDraftRepository;
import com.hoatv.exam.integrity.repositories.ExamRepository;
import com.hoatv.exam.integrity.repositories.QuestionBankRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExamDraftServiceTest {
    @Test
    void publishDraftLinksQuestionWithMatchingImage() {
        ExamDraftRepository drafts = mock(ExamDraftRepository.class);
        ExamRepository exams = mock(ExamRepository.class);
        QuestionBankRepository bank = mock(QuestionBankRepository.class, Answers.CALLS_REAL_METHODS);
        ExamDraftService service = new ExamDraftService(drafts, exams, bank, "http://localhost");
        DraftQuestion question = new DraftQuestion();
        question.setContent("Identify the shape");
        question.setType(Question.QuestionType.MCQ);
        question.setImageData("image-b");
        ExamDraft draft = new ExamDraft();
        draft.setStatus(ExamDraft.DraftStatus.PENDING_REVIEW);
        draft.setQuestions(List.of(question));
        when(drafts.findById("draft-1")).thenReturn(Optional.of(draft));

        QuestionBankItem different = new QuestionBankItem();
        different.setId("different");
        different.setImageData("image-a");
        QuestionBankItem matching = new QuestionBankItem();
        matching.setId("matching");
        matching.setImageData("image-b");
        when(bank.findAllByContentHash(anyString())).thenReturn(List.of(different, matching));

        service.publishDraft("draft-1", new ExamDraftPublishCommand("Shapes", 1800, List.of(), null));

        ArgumentCaptor<Exam> savedExam = ArgumentCaptor.forClass(Exam.class);
        verify(exams, atLeastOnce()).save(savedExam.capture());
        assertThat(savedExam.getValue().getQuestions().get(0).getBankItemId()).isEqualTo("matching");
    }
}
