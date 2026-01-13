package thread;

/**
 * A small helper to ensure ThreadLocal is always cleaned up.
 *
 * Usage:
 * try (ThreadLocalScope<String> ignored = ThreadLocalScope.set(USER, "alice")) {
 *   // do work
 * }
 */
public final class ThreadLocalScope<T> implements AutoCloseable {
    private final ThreadLocal<T> threadLocal;

    private ThreadLocalScope(ThreadLocal<T> threadLocal, T value) {
        this.threadLocal = threadLocal;
        this.threadLocal.set(value);
    }

    public static <T> ThreadLocalScope<T> set(ThreadLocal<T> threadLocal, T value) {
        return new ThreadLocalScope<>(threadLocal, value);
    }

    @Override
    public void close() {
        threadLocal.remove();
    }
}

