package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.ExamSession;
import com.hoatv.exam.integrity.events.ProctorAlertEvent;
import com.hoatv.exam.integrity.repositories.SessionRepository;
import com.hoatv.fwk.common.exceptions.AppException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

/**
 * Accumulates risk score from proctor alert events.
 * Sessions with riskScore >= 70 are flagged for teacher review.
 */
@Service
public class ProctorScoringService {

    private static final Logger logger = LoggerFactory.getLogger(ProctorScoringService.class);
    private static final int FLAG_THRESHOLD = 70;

    private static final java.util.Map<String, Integer> RISK_WEIGHTS = java.util.Map.of(
        "TAB_BLUR",       5,
        "TAB_FOCUS",      0,
        "COPY_PASTE",     15,
        "CONTEXT_MENU",   5,
        "FULLSCREEN_EXIT", 20,
        "MULTIPLE_FACES", 30
    );

    private final SessionRepository sessionRepository;
    private final MongoOperations mongoOperations;

    public ProctorScoringService(SessionRepository sessionRepository, MongoOperations mongoOperations) {
        this.sessionRepository = sessionRepository;
        this.mongoOperations = mongoOperations;
    }

    @KafkaListener(topics = "proctor.alert", groupId = "proctor-scoring")
    public void handleProctorAlert(ProctorAlertEvent event) {
        for (int attempt = 0; attempt < 10; attempt++) {
            ExamSession session = sessionRepository.findById(event.sessionId()).orElse(null);
            if (session == null) {
                return;
            }
            int delta = RISK_WEIGHTS.getOrDefault(event.eventType(), event.riskDelta());
            int newRisk = Math.min(100, session.getRiskScore() + delta);
            boolean shouldFlag = newRisk >= FLAG_THRESHOLD
                    && session.getStatus() == ExamSession.SessionStatus.ACTIVE;
            Criteria risk = session.getRiskScore() == 0
                ? Criteria.where("riskScore").in(0, null)
                : Criteria.where("riskScore").is(session.getRiskScore());
            Query unchanged = Query.query(Criteria.where("_id").is(event.sessionId())
                .and("status").is(session.getStatus())).addCriteria(risk);
            Update update = new Update().set("riskScore", newRisk);
            if (shouldFlag) {
                update.set("status", ExamSession.SessionStatus.FLAGGED);
            }
            if (mongoOperations.updateFirst(unchanged, update, ExamSession.class).getMatchedCount() != 0) {
                if (shouldFlag) {
                    logger.warn("Session {} flagged — riskScore={}", event.sessionId(), newRisk);
                }
                return;
            }
        }
        throw new AppException("Could not update proctor score after concurrent changes");
    }
}
