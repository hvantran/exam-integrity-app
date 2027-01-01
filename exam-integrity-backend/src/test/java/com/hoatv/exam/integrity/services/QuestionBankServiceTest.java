package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.QuestionBankItem;
import com.hoatv.exam.integrity.dtos.DraftQuestionEditCommand;
import com.hoatv.exam.integrity.repositories.QuestionBankRepository;
import com.hoatv.fwk.common.exceptions.DuplicateResourceException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuestionBankServiceTest {
    @Mock(answer = Answers.CALLS_REAL_METHODS)
    private QuestionBankRepository bankRepository;

    @InjectMocks
    private QuestionBankService service;

    @Test
    void addQuestionAllowsSameTextWithDifferentImage() {
        QuestionBankItem existing = new QuestionBankItem();
        existing.setImageData("image-a");
        when(bankRepository.findAllByContentHash(anyString())).thenReturn(List.of(existing));
        when(bankRepository.save(any(QuestionBankItem.class))).thenAnswer(invocation -> invocation.getArgument(0));
        DraftQuestionEditCommand command = new DraftQuestionEditCommand(
            "Identify the shape", "MCQ", 1, List.of("A", "B"), "A", null, null, null, "image-b", null);

        assertThat(service.addQuestion(command).imageData()).isEqualTo("image-b");
    }

    @Test
    void addQuestionRejectsMatchingTextAndImage() {
        QuestionBankItem existing = new QuestionBankItem();
        existing.setImageData("image-a");
        when(bankRepository.findAllByContentHash(anyString())).thenReturn(List.of(existing));
        DraftQuestionEditCommand command = new DraftQuestionEditCommand(
            "Identify the shape", "MCQ", 1, List.of("A", "B"), "A", null, null, null, "image-a", null);

        assertThatThrownBy(() -> service.addQuestion(command)).isInstanceOf(DuplicateResourceException.class);
    }
}
