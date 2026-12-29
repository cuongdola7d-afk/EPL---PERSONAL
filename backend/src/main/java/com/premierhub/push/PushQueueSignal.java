package com.premierhub.push;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-memory "there are new deliveries" flag between the code that queues deliveries and {@link PushSender}, so the
 * sender does not have to ask the database every two seconds. Raised only after the queuing transaction commits:
 * a rolled-back event raises nothing, and the sender never looks before the rows are visible.
 */
@Component
class PushQueueSignal {
    private final AtomicBoolean pending = new AtomicBoolean(false);

    /** Raises the flag after the current transaction commits, or at once when there is no transaction. */
    void raiseAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    raise();
                }
            });
        } else {
            raise();
        }
    }

    void raise() {
        pending.set(true);
    }

    /** Clears the flag and says whether it was set. Called before the sender reads the queue, never after. */
    boolean take() {
        return pending.getAndSet(false);
    }

    boolean pending() {
        return pending.get();
    }
}
