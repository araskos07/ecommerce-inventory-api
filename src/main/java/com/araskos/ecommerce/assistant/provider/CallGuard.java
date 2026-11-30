package com.araskos.ecommerce.assistant.provider;

/**
 * Lets another thread stop a running model call: when the person closes the panel, or when the answer takes
 * longer than allowed. The transport registers how to abort the open connection; {@link #cancel()} runs it.
 */
public final class CallGuard {

    private volatile boolean cancelled;
    private volatile Runnable abort = () -> {
    };

    public void onCancel(Runnable abort) {
        this.abort = abort;
        if (cancelled) {
            abort.run();
        }
    }

    public void cancel() {
        cancelled = true;
        try {
            abort.run();
        } catch (RuntimeException ignored) {
            // the connection may already be closed
        }
    }

    public boolean cancelled() {
        return cancelled;
    }

    /** Throws when the call was cancelled, so a stream reader stops at the next line. */
    public void check() {
        if (cancelled) {
            throw new ProviderException(0, "The answer was stopped", false);
        }
    }
}
