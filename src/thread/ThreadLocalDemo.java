package thread;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.lang.ref.WeakReference;

/**
 * Demo for ThreadLocal usage and Memory Leak scenarios.
 */
public class ThreadLocalDemo {

    // Definition: ThreadLocal provides thread-local variables.
    // Each thread accessing this variable has its own, independently initialized copy.
    private static ThreadLocal<String> userInfoThreadLocal = new ThreadLocal<>();

    // Simulation for Memory Leak
    // We use a large object to make memory usage significant
    static class LargeObject {
        private byte[] data = new byte[1024 * 1024 * 5]; // 5MB
        @Override
        public String toString() {
            return "LargeObject{size=5MB}";
        }
    }
    
    private static ThreadLocal<LargeObject> memoryLeakThreadLocal = new ThreadLocal<>();

    public static void main(String[] args) throws InterruptedException {
        System.out.println("Beginning ThreadLocal Analysis Demo...");

        // 1. Basic Usage Scenario
        demonstrateBasicUsage();

        // 2. ThreadPool Reuse Issue (Dirty Data / Memory Leak)
        demonstrateThreadPoolProblem();
        
        System.out.println("Demo finished.");
    }

    /**
     * Scenario 1: Basic Usage
     * Different threads have different values for the same ThreadLocal variable.
     */
    private static void demonstrateBasicUsage() throws InterruptedException {
        System.out.println("\n--- 1. Basic Usage ---");
        
        Thread t1 = new Thread(() -> {
            userInfoThreadLocal.set("User-A");
            System.out.println(Thread.currentThread().getName() + " value: " + userInfoThreadLocal.get());
            // Always remove to prevent leaks
            userInfoThreadLocal.remove();
        }, "Thread-A");

        Thread t2 = new Thread(() -> {
            userInfoThreadLocal.set("User-B");
            System.out.println(Thread.currentThread().getName() + " value: " + userInfoThreadLocal.get());
            userInfoThreadLocal.remove();
        }, "Thread-B");

        t1.start();
        t2.start();
        t1.join();
        t2.join();
    }

    /**
     * Scenario 2: ThreadPool & Memory Leak / Dirty Data
     * If remove() is not called, the value persists in the Thread's ThreadLocalMap.
     * Since ThreadPool threads are long-lived, the value (and memory) is held indefinitely.
     */
    private static void demonstrateThreadPoolProblem() {
        System.out.println("\n--- 2. ThreadPool Leak/Dirty Data ---");
        ExecutorService executorService = Executors.newFixedThreadPool(1);

        // Task 1: Sets data but forgets to remove
        executorService.execute(() -> {
            System.out.println(Thread.currentThread().getName() + " executing Task 1...");
            memoryLeakThreadLocal.set(new LargeObject());
            System.out.println("Task 1 set LargeObject into ThreadLocal.");
            // BAD PRACTICE: forgot memoryLeakThreadLocal.remove();
        });

        // Task 2: Reuses the same thread
        executorService.execute(() -> {
            System.out.println(Thread.currentThread().getName() + " executing Task 2...");
            LargeObject obj = memoryLeakThreadLocal.get();
            if (obj != null) {
                System.out.println("WARNING: Task 2 found stale data from previous task: " + obj);
                System.out.println("This confirms the value persisted on the thread, potentially causing memory leak.");
            } else {
                System.out.println("Task 2 found clean state.");
            }
            
            // Correct Practice: Clean up
            memoryLeakThreadLocal.remove();
            System.out.println("Task 2 performed cleanup.");
        });

        executorService.shutdown();
    }
}
