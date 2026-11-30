package com.pams.module.agent.stream;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/** The same cursor traverses retained events and events appended while a client is reading. */
final class AgentStreamBuffer {
    record Page(List<AgentStreamEvent> events, int lastSeq, boolean requiresSnapshot, boolean finished) {}

    private final ReentrantLock lock = new ReentrantLock();
    private final java.util.concurrent.locks.Condition changed = lock.newCondition();
    private final ArrayDeque<AgentStreamEvent> events = new ArrayDeque<>();
    private final int capacity;
    private int lastSeq;
    private boolean finished;
    private boolean evicted;

    AgentStreamBuffer(int capacity) {
        this.capacity = Math.max(1, capacity);
    }

    AgentStreamEvent append(AgentStreamEvent event, boolean terminal) {
        lock.lock();
        try {
            if (finished || evicted) return null;
            var ordered = new AgentStreamEvent(event.streamId(), ++lastSeq, event.type(), event.payload(), event.ts());
            if (events.size() == capacity) events.removeFirst();
            events.addLast(ordered);
            finished = terminal;
            changed.signalAll();
            return ordered;
        } finally {
            lock.unlock();
        }
    }

    Page read(int cursor) {
        lock.lock();
        try {
            boolean gap = evicted || cursor > lastSeq || (!events.isEmpty() && cursor < events.getFirst().seq() - 1);
            return new Page(gap ? List.of() : events.stream().filter(event -> event.seq() > cursor).toList(),
                    lastSeq, gap, finished);
        } finally {
            lock.unlock();
        }
    }

    void awaitChange(int cursor, long millis) throws InterruptedException {
        lock.lockInterruptibly();
        try {
            if (!finished && !evicted && cursor == lastSeq) changed.await(millis, TimeUnit.MILLISECONDS);
        } finally {
            lock.unlock();
        }
    }

    void finish(boolean discard) {
        lock.lock();
        try {
            finished = true;
            if (discard) {
                evicted = true;
                events.clear();
            }
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }
}
