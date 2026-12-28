package com.observability.service;

import com.observability.dto.OtlpLogPayload;
import com.observability.model.LogEntity;
import com.observability.repository.LogRepository;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Arrays;
import java.util.Objects;

/**
 * Optional transaction-local receiver. No production registration or wire option.
 * Only an already authenticated, serialized writer transaction may supply a store.
 * A skipped parser row cannot advance another record's identity.
 */
abstract class LogReceiptBatch implements TransactionSynchronization {
    enum Result { NEW, LEGACY, REPLAY, CONFLICT }

    static LogReceiptBatch current() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) return null;
        LogReceiptBatch found = null;
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            if (sync instanceof LogReceiptBatch batch) {
                if (found != null) throw new IllegalStateException("Multiple receipt stores");
                found = batch;
            }
        }
        return found;
    }

    record Identity(String id, long sequence, byte[] content) {}

    abstract Identity identify(OtlpLogPayload.LogRecord record, LogEntity entity);
    abstract byte[] previous(String id);
    abstract void append(Identity identity, long logId);
    abstract void observed(Result result);
    abstract void abort();

    final Result store(OtlpLogPayload.LogRecord record, LogEntity entity, LogRepository logs) {
        try {
            Identity identity = identify(record, entity);
            Result result;
            if (identity == null) {
                logs.save(entity);
                result = Result.LEGACY;
            } else {
                byte[] known = previous(identity.id());
                if (known == null) {
                    LogEntity saved = logs.save(entity);
                    append(identity, Objects.requireNonNull(saved.getId()));
                    result = Result.NEW;
                } else {
                    result = Arrays.equals(known, identity.content()) ? Result.REPLAY : Result.CONFLICT;
                }
            }
            observed(result);
            return result;
        } catch (RuntimeException failure) {
            // The parser handles individual failures. A partial receipt pair must still roll back.
            abort();
            throw failure;
        }
    }
}
