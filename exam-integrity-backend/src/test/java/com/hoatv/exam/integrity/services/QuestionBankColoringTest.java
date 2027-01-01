package com.hoatv.exam.integrity.services;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.domain.QuestionBankItem;
import com.hoatv.exam.integrity.dtos.DraftQuestionEditCommand;
import com.hoatv.exam.integrity.repositories.QuestionBankRepository;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class QuestionBankColoringTest {
    private final ObjectMapper mapper = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private final QuestionBankRepository repository = mock(QuestionBankRepository.class);
    private final QuestionBankService service = new QuestionBankService(repository);

    @BeforeEach
    void setUp() {
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createsColoringEnabledEssayWithImage() throws Exception {
        var result = service.addQuestion(command("""
                {"content":"Color the picture","type":"ESSAY_SHORT",
                 "imageData":"data:image/png;base64,abc","coloringEnabled":true}
                """));
        assertThat(result.coloringEnabled()).isTrue();
    }

    @Test
    void rejectsColoringWithoutImage() throws Exception {
        assertThatThrownBy(() -> service.addQuestion(command("""
                {"content":"Color the picture","type":"ESSAY_SHORT","coloringEnabled":true}
                """))).isInstanceOf(InvalidArgumentException.class);
    }

    @Test
    void removingImageDisablesBankColoring() throws Exception {
        QuestionBankItem item = new QuestionBankItem();
        item.setId("question-1");
        item.setContent("Color the picture");
        item.setType(Question.QuestionType.ESSAY_SHORT);
        item.setImageData("data:image/png;base64,abc");
        item.setColoringEnabled(true);
        when(repository.findById("question-1")).thenReturn(Optional.of(item));
        var result = service.update("question-1", command("{\"imageData\":\"\"}"));
        assertThat(result.coloringEnabled()).isFalse();
    }

    private DraftQuestionEditCommand command(String json) throws Exception {
        return mapper.readValue(json, DraftQuestionEditCommand.class);
    }
}
