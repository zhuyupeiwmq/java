package thread;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Demonstrates OOM risk: thread pool + large ThreadLocal values + no remove().
 *
 * Suggested run:
 *   javac -d out src/thread/*.java
 *   java -Xmx256m -Dthreads=40 -Dmb=10 -Dremove=false thread.ThreadLocalLeakDemo
 *
 * Then compare with:
 *   java -Xmx256m -Dthreads=40 -Dmb=10 -Dremove=true thread.ThreadLocalLeakDemo
 */
public class ThreadLocalLeakDemo {

    /**
     * NOTE: using a static ThreadLocal here is enough to show OOM risk when values are large
     * and threads are long-lived. The key point is: without remove(), values stay reachable
     * via Thread -> ThreadLocalMap -> value.
     */
    private static final ThreadLocal<byte[]> TL = new ThreadLocal<>();

    public static void main(String[] args) throws Exception {
        int threads = Integer.parseInt(System.getProperty("threads", "32"));
        int mb = Integer.parseInt(System.getProperty("mb", "10"));
        boolean remove = Boolean.parseBoolean(System.getProperty("remove", "false"));
        long holdMs = Long.parseLong(System.getProperty("holdMs", "600000")); // 10 minutes

        System.out.println("threads=" + threads + ", mb=" + mb + ", remove=" + remove + ", holdMs=" + holdMs);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            pool.execute(() -> {
                try {
                    TL.set(new byte[mb * 1024 * 1024]);
                    if (remove) {
                        TL.remove();
                    }
                    ready.countDown();
                    Thread.sleep(holdMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        ready.await();
        System.out.println("All workers allocated ThreadLocal values. Holding for holdMs, then shutting down.");
        pool.shutdown();
        // Ensure the process exits once tasks complete (holdMs controls how long values stay reachable).
        pool.awaitTermination(holdMs + 5000, TimeUnit.MILLISECONDS);
    }
}

