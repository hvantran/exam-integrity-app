package com.hoatv.exam.integrity.services;

import com.hoatv.exam.integrity.domain.ExamSession;
import com.hoatv.exam.integrity.events.ProctorAlertEvent;
import com.hoatv.exam.integrity.repositories.SessionRepository;
import com.mongodb.client.result.UpdateResult;
import java.time.Instant;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ProctorScoringServiceTest {
    @Test
    void proctorEventDoesNotOverwriteAnswersOrReopenSubmittedSession() {
        SessionRepository repository = mock(SessionRepository.class);
        MongoOperations mongo = mock(MongoOperations.class);
        ExamSession active = new ExamSession();
        active.setStatus(ExamSession.SessionStatus.ACTIVE);
        active.setRiskScore(60);
        when(repository.findById("session")).thenReturn(Optional.of(active));
        lenient().when(mongo.updateFirst(any(Query.class), any(Update.class), eq(ExamSession.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        new ProctorScoringService(repository, mongo).handleProctorAlert(
                new ProctorAlertEvent("session", "student", "COPY_PASTE", 0, Instant.now()));

        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongo).updateFirst(query.capture(), update.capture(), eq(ExamSession.class));
        assertThat(query.getValue().getQueryObject())
                .containsEntry("riskScore", 60)
                .containsEntry("status", ExamSession.SessionStatus.ACTIVE);
        Document changes = update.getValue().getUpdateObject().get("$set", Document.class);
        assertThat(changes).containsEntry("riskScore", 75)
                .containsEntry("status", ExamSession.SessionStatus.FLAGGED);
        assertThat(changes).doesNotContainKey("answers");
        verify(repository, never()).save(any(ExamSession.class));
    }

    @Test
    void retriesAfterSubmissionWithoutChangingSubmittedStatus() {
        SessionRepository repository = mock(SessionRepository.class);
        MongoOperations mongo = mock(MongoOperations.class);
        ExamSession active = new ExamSession();
        active.setStatus(ExamSession.SessionStatus.ACTIVE);
        active.setRiskScore(60);
        ExamSession submitted = new ExamSession();
        submitted.setStatus(ExamSession.SessionStatus.SUBMITTED);
        submitted.setRiskScore(60);
        when(repository.findById("session")).thenReturn(Optional.of(active), Optional.of(submitted));
        when(mongo.updateFirst(any(Query.class), any(Update.class), eq(ExamSession.class)))
                .thenReturn(UpdateResult.acknowledged(0, 0L, null),
                        UpdateResult.acknowledged(1, 1L, null));

        new ProctorScoringService(repository, mongo).handleProctorAlert(
                new ProctorAlertEvent("session", "student", "COPY_PASTE", 0, Instant.now()));

        ArgumentCaptor<Update> updates = ArgumentCaptor.forClass(Update.class);
        verify(mongo, times(2)).updateFirst(any(Query.class), updates.capture(), eq(ExamSession.class));
        Document last = updates.getAllValues().get(1).getUpdateObject().get("$set", Document.class);
        assertThat(last).containsEntry("riskScore", 75).doesNotContainKey("status");
    }

    @Test
    void acceptsLegacySessionWithoutStoredRiskScore() {
        SessionRepository repository = mock(SessionRepository.class);
        MongoOperations mongo = mock(MongoOperations.class);
        ExamSession session = new ExamSession();
        session.setStatus(ExamSession.SessionStatus.ACTIVE);
        when(repository.findById("session")).thenReturn(Optional.of(session));
        when(mongo.updateFirst(any(Query.class), any(Update.class), eq(ExamSession.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        new ProctorScoringService(repository, mongo).handleProctorAlert(
                new ProctorAlertEvent("session", "student", "TAB_BLUR", 0, Instant.now()));

        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        verify(mongo).updateFirst(query.capture(), any(Update.class), eq(ExamSession.class));
        assertThat(query.getValue().getQueryObject().get("riskScore"))
                .isInstanceOfSatisfying(Document.class,
                        value -> assertThat(value.getList("$in", Object.class)).containsExactly(0, null));
    }
}
