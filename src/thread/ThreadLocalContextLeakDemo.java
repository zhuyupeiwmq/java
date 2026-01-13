package thread;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Demonstrates "dirty data" when using ThreadLocal with thread pools.
 *
 * In a thread pool, the same worker thread executes multiple tasks.
 * If a task sets ThreadLocal but forgets to remove it, later tasks on the same
 * thread may observe stale values.
 */
public class ThreadLocalContextLeakDemo {

    private static final ThreadLocal<String> USER_ID = new ThreadLocal<>();

    public static void main(String[] args) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1); // force reuse of one thread

        Future<?> f1 = pool.submit(() -> {
            // Simulate request A
            USER_ID.set("alice");
            System.out.println("request A set USER_ID=alice");
            // BUG: forget to remove()
        });
        f1.get();

        Future<?> f2 = pool.submit(() -> {
            // Simulate request B on the same worker thread
            String seen = USER_ID.get();
            System.out.println("request B sees USER_ID=" + seen + " (should be null)");
        });
        f2.get();

        Future<?> f3 = pool.submit(() -> {
            // Correct pattern: remove in finally (or use ThreadLocalScope)
            try (ThreadLocalScope<String> ignored = ThreadLocalScope.set(USER_ID, "bob")) {
                System.out.println("request C set USER_ID=bob");
            }
            System.out.println("request C after close sees USER_ID=" + USER_ID.get() + " (should be null)");
        });
        f3.get();

        pool.shutdown();
    }
}

