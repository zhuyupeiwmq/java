package thread.threadlocal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * ThreadLocal 内存泄漏演示
 * 
 * 内存泄漏产生的核心原因：
 * 1. ThreadLocalMap 的 Entry 继承了 WeakReference<ThreadLocal<?>>
 *    - Key (ThreadLocal对象) 是弱引用
 *    - Value 是强引用
 * 
 * 2. 当 ThreadLocal 外部引用被置为 null 时：
 *    - Key (ThreadLocal) 会被 GC 回收
 *    - Value 无法被回收（因为 Thread -> ThreadLocalMap -> Entry -> value 是强引用链）
 * 
 * 3. 特别是在线程池中，线程是复用的，ThreadLocalMap 会一直存在
 *    导致 value 永远无法被回收
 */
public class ThreadLocalMemoryLeakDemo {

    /**
     * 模拟大对象，用于演示内存泄漏
     */
    static class BigObject {
        // 5MB 的数据
        private byte[] data = new byte[5 * 1024 * 1024];
        private String name;
        
        public BigObject(String name) {
            this.name = name;
            System.out.println("BigObject 创建: " + name);
        }
        
        @Override
        protected void finalize() throws Throwable {
            System.out.println("BigObject 被回收: " + name);
            super.finalize();
        }
    }

    /**
     * 演示1：在线程池中不调用 remove() 导致的内存泄漏
     */
    public static void demonstrateMemoryLeak() throws InterruptedException {
        System.out.println("=== 演示1：线程池中的内存泄漏 ===\n");
        
        // 固定大小的线程池，线程会被复用
        ExecutorService executor = Executors.newFixedThreadPool(2);
        
        for (int i = 0; i < 10; i++) {
            final int taskId = i;
            executor.execute(() -> {
                // 每个任务创建一个新的 ThreadLocal（模拟实际场景中的错误用法）
                ThreadLocal<BigObject> localBigObject = new ThreadLocal<>();
                
                try {
                    // 设置大对象
                    localBigObject.set(new BigObject("Task-" + taskId));
                    
                    // 模拟业务处理
                    Thread.sleep(100);
                    
                    // 错误：没有调用 remove()
                    // 当 localBigObject 引用离开作用域后，ThreadLocal 对象会被 GC
                    // 但 BigObject 无法被回收！
                    
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                // 注意：这里没有调用 localBigObject.remove()
                // 这会导致内存泄漏！
            });
        }
        
        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);
        
        System.out.println("\n任务执行完毕，触发 GC...");
        System.gc();
        Thread.sleep(1000);
        
        // 打印内存使用情况
        printMemoryUsage();
        
        System.out.println("\n注意：BigObject 的 finalize 方法可能没有被调用，说明没有被回收！");
    }

    /**
     * 演示2：静态 ThreadLocal 不清理的危险
     */
    private static ThreadLocal<BigObject> staticThreadLocal = new ThreadLocal<>();
    
    public static void demonstrateStaticThreadLocalLeak() throws InterruptedException {
        System.out.println("\n=== 演示2：静态 ThreadLocal 不清理的危险 ===\n");
        
        ExecutorService executor = Executors.newFixedThreadPool(2);
        
        for (int i = 0; i < 5; i++) {
            final int taskId = i;
            executor.execute(() -> {
                // 设置大对象，但不清理
                staticThreadLocal.set(new BigObject("Static-Task-" + taskId));
                
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                
                // 错误：没有清理！
                // 下一个使用同一线程的任务会看到这个数据（数据污染）
                // 且内存永远不会被回收
            });
        }
        
        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);
        
        System.gc();
        Thread.sleep(1000);
        
        printMemoryUsage();
    }

    /**
     * 演示3：数据污染问题（线程池复用导致的）
     */
    private static ThreadLocal<String> userIdThreadLocal = new ThreadLocal<>();
    
    public static void demonstrateDataPollution() throws InterruptedException {
        System.out.println("\n=== 演示3：数据污染问题 ===\n");
        
        // 单线程池，确保线程复用
        ExecutorService executor = Executors.newFixedThreadPool(1);
        
        // 第一个任务设置用户ID
        executor.execute(() -> {
            userIdThreadLocal.set("User-Admin");
            System.out.println("任务1 设置用户: " + userIdThreadLocal.get());
            // 错误：忘记清理
        });
        
        Thread.sleep(100);
        
        // 第二个任务没有设置用户ID，但仍然能获取到
        executor.execute(() -> {
            // 没有设置，却能获取到上一个任务的数据！这是严重的安全问题！
            String userId = userIdThreadLocal.get();
            System.out.println("任务2 获取到的用户（未设置）: " + userId);
            
            if (userId != null) {
                System.out.println("警告：发生了数据污染！任务2获取到了任务1的数据！");
            }
        });
        
        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);
    }

    /**
     * 打印当前内存使用情况
     */
    private static void printMemoryUsage() {
        Runtime runtime = Runtime.getRuntime();
        long totalMemory = runtime.totalMemory();
        long freeMemory = runtime.freeMemory();
        long usedMemory = totalMemory - freeMemory;
        
        System.out.println("\n--- 内存使用情况 ---");
        System.out.println("总内存: " + (totalMemory / 1024 / 1024) + " MB");
        System.out.println("已用内存: " + (usedMemory / 1024 / 1024) + " MB");
        System.out.println("空闲内存: " + (freeMemory / 1024 / 1024) + " MB");
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("ThreadLocal 内存泄漏演示");
        System.out.println("========================\n");
        
        // 演示内存泄漏
        demonstrateMemoryLeak();
        
        // 演示静态 ThreadLocal 泄漏
        demonstrateStaticThreadLocalLeak();
        
        // 演示数据污染
        demonstrateDataPollution();
        
        System.out.println("\n========================");
        System.out.println("演示结束");
        System.out.println("\n内存泄漏总结：");
        System.out.println("1. 线程池中的线程是复用的，ThreadLocalMap 会一直存在");
        System.out.println("2. ThreadLocal 被回收后，Entry 的 value 仍然存在");
        System.out.println("3. 这些无法被回收的 value 会一直占用内存");
        System.out.println("4. 随着时间推移，内存占用会越来越多，最终导致 OOM");
    }
}
