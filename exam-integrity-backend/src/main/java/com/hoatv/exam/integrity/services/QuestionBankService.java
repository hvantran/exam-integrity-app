package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.Question;
import com.hoatv.exam.integrity.domain.QuestionBankItem;
import com.hoatv.exam.integrity.domain.MatchingQuestion;
import com.hoatv.exam.integrity.dtos.DraftQuestionDTO;
import com.hoatv.exam.integrity.dtos.DraftQuestionEditCommand;
import com.hoatv.exam.integrity.dtos.RubricDTO;
import com.hoatv.exam.integrity.repositories.QuestionBankRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import com.hoatv.fwk.common.exceptions.DuplicateResourceException;
import com.hoatv.fwk.common.exceptions.EntityNotFoundException;
import com.hoatv.fwk.common.exceptions.InvalidArgumentException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class QuestionBankService {

    private final QuestionBankRepository bankRepository;

    public QuestionBankService(QuestionBankRepository bankRepository) {
        this.bankRepository = bankRepository;
    }

    public Page<DraftQuestionDTO> search(String q, String type, List<String> tags, int page, int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "type"));
        Question.QuestionType qType = parseQuestionType(type);
        boolean hasText = q != null && !q.isBlank();
        boolean hasTags = tags != null && !tags.isEmpty();
        String escapedText = hasText ? Pattern.quote(q.trim()) : q;

        Page<QuestionBankItem> results = executeSearch(escapedText, qType, tags, hasText, hasTags, pageable);
        return results.map(this::toDTO);
    }

    private Page<QuestionBankItem> executeSearch(String escapedText, Question.QuestionType qType, List<String> tags,
                                                 boolean hasText, boolean hasTags, Pageable pageable) {
        if (hasText && qType != null && hasTags) {
            return bankRepository.searchByTextTypeAndTags(escapedText, qType, tags, pageable);
        }
        if (hasText && qType != null) {
            return bankRepository.searchByTextAndType(escapedText, qType, pageable);
        }
        if (hasText && hasTags) {
            return bankRepository.searchByTextAndTags(escapedText, tags, pageable);
        }
        if (hasText) {
            return bankRepository.searchByText(escapedText, pageable);
        }
        if (qType != null && hasTags) {
            return bankRepository.findByTypeAndTagsIn(qType, tags, pageable);
        }
        if (qType != null) {
            return bankRepository.findByType(qType, pageable);
        }
        if (hasTags) {
            return bankRepository.findByTagsIn(tags, pageable);
        }
        return bankRepository.findAll(pageable);
    }

    private Question.QuestionType parseQuestionType(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        try {
            return Question.QuestionType.valueOf(type.toUpperCase());
        } catch (IllegalArgumentException ignored) {
            // Ignore invalid question type and treat as unfiltered
            return null;
        }
    }

    public List<DraftQuestionDTO> findByIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return bankRepository.findAllById(ids).stream().map(this::toDTO).toList();
    }

    public void deleteAll() {
        bankRepository.deleteAll();
    }

    public List<String> listTags() {
        return bankRepository.findAll().stream()
            .flatMap(item -> {
                List<String> merged = new ArrayList<>();
                if (item.getTags() != null) {
                    merged.addAll(item.getTags());
                }
                if (item.getRubric() != null && item.getRubric().getKeywords() != null) {
                    merged.addAll(item.getRubric().getKeywords());
                }
                return merged.stream();
            })
            .map(String::trim)
            .filter(tag -> !tag.isBlank())
            .distinct()
            .sorted(Comparator.naturalOrder())
            .toList();
    }

    public DraftQuestionDTO addQuestion(DraftQuestionEditCommand cmd) {
        if (cmd.content() == null || cmd.content().isBlank()) {
            throw new InvalidArgumentException("Question content is required");
        }
        Question.QuestionType type = resolveMutationType(cmd.type(), Question.QuestionType.MCQ);
        validateMatching(type, cmd.matching());
        String hash = sha256(cmd.content());
        bankRepository.findByContentHash(hash).ifPresent(existing -> {
            throw new DuplicateResourceException("A question with identical content already exists in the bank");
        });
        QuestionBankItem item = new QuestionBankItem();
        item.setId(UUID.randomUUID().toString());
        item.setContentHash(hash);
        item.setContent(cmd.content());
        item.setType(type);
        item.setPoints(cmd.points() > 0 ? cmd.points() : 1.0);
        item.setOptions(cmd.options() != null ? cmd.options() : List.of());
        item.setCorrectAnswer(cmd.correctAnswer());
        item.setMatching(cmd.matching());
        if (cmd.rubric() != null) {
            com.hoatv.exam.integrity.domain.Rubric rubric = new com.hoatv.exam.integrity.domain.Rubric();
            rubric.setKeywords(cmd.rubric().keywords());
            rubric.setExpectedSteps(cmd.rubric().expectedSteps());
            rubric.setFinalAnswer(cmd.rubric().finalAnswer());
            rubric.setModelAnswer(cmd.rubric().modelAnswer());
            item.setRubric(rubric);
        }
        item.setTags(extractKeywords(cmd));
        item.setAddedAt(Instant.now());
        item.setImageData(cmd.imageData());
        return toDTO(bankRepository.save(item));
    }

    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return UUID.randomUUID().toString();
        }
    }

    public DraftQuestionDTO update(String id, DraftQuestionEditCommand cmd) {
        QuestionBankItem item = bankRepository.findById(id)
            .orElseThrow(() -> new EntityNotFoundException("Question not found: " + id));
        Question.QuestionType type = resolveMutationType(cmd.type(), item.getType());
        MatchingQuestion matching = type != null && type.isMatching()
            ? (cmd.matching() != null ? cmd.matching() : item.getMatching())
            : cmd.matching();
        validateMatching(type, matching);
        if (cmd.content() != null) item.setContent(cmd.content());
        if (type != null) item.setType(type);
        item.setMatching(matching);
        if (cmd.points() > 0) item.setPoints(cmd.points());
        if (cmd.options() != null) item.setOptions(cmd.options());
        if (cmd.correctAnswer() != null) item.setCorrectAnswer(cmd.correctAnswer());
        if (cmd.imageData() != null) item.setImageData(cmd.imageData());
        if (cmd.rubric() != null) {
            com.hoatv.exam.integrity.domain.Rubric rubric = item.getRubric();
            if (rubric == null) {
                rubric = new com.hoatv.exam.integrity.domain.Rubric();
            }
            rubric.setKeywords(cmd.rubric().keywords());
            rubric.setExpectedSteps(cmd.rubric().expectedSteps());
            rubric.setFinalAnswer(cmd.rubric().finalAnswer());
            rubric.setModelAnswer(cmd.rubric().modelAnswer());
            rubric.setFormatChecks(cmd.rubric().formatChecks());
            item.setRubric(rubric);
            item.setTags(extractKeywords(cmd));
        }
        return toDTO(bankRepository.save(item));
    }

    private Question.QuestionType resolveMutationType(String rawType, Question.QuestionType fallback) {
        if (rawType == null || rawType.isBlank()) {
            return fallback;
        }
        String normalized = rawType.trim().toUpperCase(Locale.ROOT);
        try {
            return Question.QuestionType.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            if (normalized.startsWith("MATCHING")) {
                throw new InvalidArgumentException("Unsupported matching question type: " + rawType);
            }
            return fallback;
        }
    }

    private void validateMatching(Question.QuestionType type, MatchingQuestion matching) {
        if (type == null || !type.isMatching()) {
            if (matching != null) {
                throw new InvalidArgumentException("Matching data requires a matching question type");
            }
            return;
        }
        if (matching == null || matching.leftParts() == null || matching.rightParts() == null
            || matching.correctLinks() == null || matching.leftParts().isEmpty()
            || matching.rightParts().isEmpty()) {
            throw new InvalidArgumentException("Matching questions require parts and correct links");
        }

        Set<String> allIds = new HashSet<>();
        Set<String> leftIds = validateParts(matching.leftParts(), allIds);
        Set<String> rightIds = validateParts(matching.rightParts(), allIds);
        Set<String> linkedLeftIds = new HashSet<>();
        for (MatchingQuestion.Link link : matching.correctLinks()) {
            if (link == null || !leftIds.contains(link.leftId()) || !rightIds.contains(link.rightId())
                || !linkedLeftIds.add(link.leftId())) {
                throw new InvalidArgumentException("Invalid matching link");
            }
        }
        if (!linkedLeftIds.equals(leftIds)) {
            throw new InvalidArgumentException("Each left part must have one correct target");
        }
    }

    private Set<String> validateParts(List<MatchingQuestion.Part> parts, Set<String> allIds) {
        Set<String> ids = new HashSet<>();
        for (MatchingQuestion.Part part : parts) {
            if (part == null || part.id() == null || part.id().isBlank() || !allIds.add(part.id())) {
                throw new InvalidArgumentException("Matching part IDs must be unique and nonblank");
            }
            boolean hasText = part.text() != null && !part.text().isBlank();
            boolean hasImage = part.imageData() != null && !part.imageData().isBlank();
            if (!hasText && !hasImage) {
                throw new InvalidArgumentException("Matching parts require text or an image");
            }
            if (hasImage) {
                validateImageData(part.imageData());
            }
            ids.add(part.id());
        }
        return ids;
    }

    private void validateImageData(String imageData) {
        int separator = imageData.indexOf(',');
        if (separator < 0 || !imageData.substring(0, separator)
            .matches("data:image/[A-Za-z0-9.+-]+;base64") || separator == imageData.length() - 1) {
            throw new InvalidArgumentException("Matching image must be a Base64 image Data URI");
        }
        try {
            Base64.getDecoder().decode(imageData.substring(separator + 1));
        } catch (IllegalArgumentException ex) {
            throw new InvalidArgumentException("Matching image must be a Base64 image Data URI");
        }
    }

    private List<String> extractKeywords(DraftQuestionEditCommand cmd) {
        if (cmd.rubric() == null || cmd.rubric().keywords() == null) {
            return List.of();
        }
        return cmd.rubric().keywords().stream()
            .map(String::trim)
            .filter(keyword -> !keyword.isBlank())
            .distinct()
            .toList();
    }

    private DraftQuestionDTO toDTO(QuestionBankItem item) {
        QuestionStructureParser.ParsedQuestionContent parsed = QuestionStructureParser.parse(item.getContent());
        RubricDTO rubric = item.getRubric() == null ? null : new RubricDTO(
            item.getRubric().getKeywords(), item.getRubric().getExpectedSteps(),
            item.getRubric().getFinalAnswer(), item.getRubric().getModelAnswer(),
            item.getRubric().getFormatChecks()
        );
        return new DraftQuestionDTO(
            item.getId(),
            0,
            item.getContent(),
            null,
            parsed.stem(),
            item.getType() != null ? item.getType().name() : null,
            item.getPoints(),
            item.getOptions(),
            parsed.parts(),
            item.getCorrectAnswer(),
            rubric,
            false,
            item.getImageData(),
            null,
            1.0,
            null,
            List.of(),
            "APPROVED",
            item.getMatching()
        );
    }
}
