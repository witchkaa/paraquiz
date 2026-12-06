package dev.paraquiz.adapter.in.ws;

import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs tasks one at a time, in submission order, on a shared (virtual-thread) executor.
 *
 * <p>Why: the frames of one connection are produced by several threads (its own handler, the event fan-out, the
 * pinger). Sending them through one serial queue keeps their order (an ack is never overtaken by an older state) and
 * keeps slow clients from blocking the publisher, without a platform thread per connection.
 */
final class SerialExecutor implements Executor {

    private static final System.Logger LOG = System.getLogger(SerialExecutor.class.getName());

    private final Executor delegate;
    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();

    SerialExecutor(Executor delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public void execute(Runnable task) {
        tasks.add(Objects.requireNonNull(task, "task"));
        scheduleDrain();
    }

    private void scheduleDrain() {
        if (scheduled.compareAndSet(false, true)) {
            delegate.execute(this::drain);
        }
    }

    private void drain() {
        try {
            Runnable task;
            while ((task = tasks.poll()) != null) {
                try {
                    task.run();
                } catch (RuntimeException failure) {
                    LOG.log(System.Logger.Level.WARNING, "connection task failed", failure);
                }
            }
        } finally {
            scheduled.set(false);
            if (!tasks.isEmpty()) {
                scheduleDrain();
            }
        }
    }
}
