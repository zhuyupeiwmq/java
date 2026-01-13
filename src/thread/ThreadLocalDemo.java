package thread;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ThreadLocal usage and memory leak demonstration.
 */
public class ThreadLocalDemo {

    // 1. Correct Usage
    private static ThreadLocal<String> userContext = new ThreadLocal<>();

    // 2. Simulation for Memory Leak
    // We use a large object to make memory visible (conceptually)
    static class LargeObject {
        private byte[] data = new byte[1024 * 1024 * 5]; // 5MB
    }
    
    private static ThreadLocal<LargeObject> leakThreadLocal = new ThreadLocal<>();

    public static void main(String[] args) throws InterruptedException {
        System.out.println("=== 1. Correct Usage Demo ===");
        correctUsage();

        System.out.println("\n=== 2. Memory Leak Risk Demo ===");
        memoryLeakSimulation();
    }

    private static void correctUsage() {
        // Simulating a web request handling
        try {
            userContext.set("User-123");
            System.out.println("Thread: " + Thread.currentThread().getName() + " set context to: " + userContext.get());
            
            // Do some business logic...
            processBusiness();
            
        } finally {
            // CRITICAL: Always remove the value in finally block
            userContext.remove();
            System.out.println("Thread: " + Thread.currentThread().getName() + " removed context. Current value: " + userContext.get());
        }
    }

    private static void processBusiness() {
        System.out.println("Processing business logic for: " + userContext.get());
    }

    private static void memoryLeakSimulation() throws InterruptedException {
        // Using a fixed thread pool to simulate thread reuse
        ExecutorService executor = Executors.newFixedThreadPool(1);

        executor.execute(() -> {
            System.out.println("Task 1 execution...");
            leakThreadLocal.set(new LargeObject());
            System.out.println("Task 1: LargeObject set in ThreadLocal.");
            
            // BAD PRACTICE: MISSING leakThreadLocal.remove();
            // The thread returns to the pool, but it still holds the reference to LargeObject in its ThreadLocalMap
        });
        
        // Wait for Task 1 to finish
        Thread.sleep(100); 

        executor.execute(() -> {
            System.out.println("Task 2 execution (same thread reused)...");
            // Even though this is a new task, the thread might still hold the old value if we accessed it
            // Or worse, the memory for LargeObject from Task 1 is still occupied until this thread dies or map is overwritten.
            
            LargeObject oldObj = leakThreadLocal.get();
            if (oldObj != null) {
                System.out.println("WARNING: Task 2 found data from previous task! This indicates a memory leak (or data contamination).");
            } else {
                 System.out.println("Task 2 found no data (key might have been reclaimed or slot reused/cleaned by chance, but value could still be leaking internally in map).");
            }
        });

        executor.shutdown();
    }
}
