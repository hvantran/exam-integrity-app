package com.hoatv.exam.integrity.services;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hoatv.exam.integrity.domain.QuestionBankItem;
import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.dtos.DraftQuestionEditCommand;
import com.hoatv.exam.integrity.repositories.QuestionBankRepository;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuestionBankServiceTest {

    @Mock
    private QuestionBankRepository bankRepository;

    @InjectMocks
    private QuestionBankService questionBankService;

    private final ObjectMapper objectMapper = new ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private static final String VALID_PAYLOAD = """
            {
              "content": "Match the animals",
              "type": "MATCHING_1",
              "points": 2,
              "matching": {
                "leftParts": [
                  {"id": "l1", "text": "Cat", "imageData": null},
                  {"id": "l2", "text": "", "imageData": "data:image/png;base64,aGVsbG8="}
                ],
                "rightParts": [
                  {"id": "r1", "text": "Animal", "imageData": "data:image/png;base64,aGVsbG8="}
                ],
                "correctLinks": [
                  {"leftId": "l1", "rightId": "r1"},
                  {"leftId": "l2", "rightId": "r1"}
                ]
              }
            }
            """;

    @ParameterizedTest
    @ValueSource(strings = {"MATCHING_1", "MATCHING_2", "MATCHING_3", "MATCHING_4"})
    void createsMatchingQuestionWithSharedTargetAndImages(String type) throws Exception {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(VALID_PAYLOAD);
        payload.put("type", type);
        DraftQuestionEditCommand command = objectMapper.treeToValue(payload, DraftQuestionEditCommand.class);
        when(bankRepository.save(any(QuestionBankItem.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var result = questionBankService.addQuestion(command);

        assertThat(result.type()).isEqualTo(type);
        assertThat(objectMapper.valueToTree(result).path("matching"))
            .isEqualTo(payload.path("matching"));
    }

    @Test
    void rejectsMatchingQuestionWithoutMatchingData() throws Exception {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(VALID_PAYLOAD);
        payload.remove("matching");

        assertRejected(payload);
    }

    @Test
    void rejectsDuplicatePartIdentifiers() throws Exception {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(VALID_PAYLOAD);
        ((ObjectNode) payload.path("matching").path("leftParts").get(1)).put("id", "l1");

        assertRejected(payload);
    }

    @Test
    void rejectsLinksToMissingTargets() throws Exception {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(VALID_PAYLOAD);
        ((ObjectNode) payload.path("matching").path("correctLinks").get(0)).put("rightId", "missing");

        assertRejected(payload);
    }

    @Test
    void rejectsPartsWithoutTextOrImage() throws Exception {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(VALID_PAYLOAD);
        ObjectNode part = (ObjectNode) payload.path("matching").path("leftParts").get(0);
        part.put("text", " ");

        assertRejected(payload);
    }

    @Test
    void rejectsDuplicateLeftLinks() throws Exception {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(VALID_PAYLOAD);
        ((ObjectNode) payload.path("matching").path("correctLinks").get(1)).put("leftId", "l1");
        assertRejected(payload);
    }

    @Test
    void rejectsInvalidImageData() throws Exception {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(VALID_PAYLOAD);
        ((ObjectNode) payload.path("matching").path("leftParts").get(1))
            .put("imageData", "data:image/png;base64,not-base64!");
        assertRejected(payload);
    }

    @Test
    void savesAndReloadsEditedMatchingQuestion() throws Exception {
        DraftQuestionEditCommand command = objectMapper.readValue(VALID_PAYLOAD, DraftQuestionEditCommand.class);
        QuestionBankItem item = new QuestionBankItem();
        item.setId("q1");
        item.setType(Question.QuestionType.MCQ);
        when(bankRepository.findById("q1")).thenReturn(Optional.of(item));
        when(bankRepository.save(any(QuestionBankItem.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(bankRepository.findAllById(java.util.List.of("q1"))).thenAnswer(invocation -> java.util.List.of(item));

        var updated = questionBankService.update("q1", command);
        var reloaded = questionBankService.findByIds(java.util.List.of("q1")).get(0);
        assertThat(updated.matching()).isEqualTo(command.matching());
        assertThat(reloaded.matching()).isEqualTo(command.matching());
    }

    private void assertRejected(JsonNode payload) throws Exception {
        DraftQuestionEditCommand command = objectMapper.treeToValue(payload, DraftQuestionEditCommand.class);
        lenient().when(bankRepository.save(any(QuestionBankItem.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        assertThatThrownBy(() -> questionBankService.addQuestion(command))
            .isInstanceOf(InvalidArgumentException.class);
        verify(bankRepository, never()).save(any(QuestionBankItem.class));
    }
}
