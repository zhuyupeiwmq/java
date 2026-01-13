package thread.threadlocal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * ThreadLocal 内存泄漏演示
 * 
 * 本示例演示在线程池环境下，不正确使用 ThreadLocal 导致的内存泄漏问题
 * 
 * ⚠️ 警告：运行此示例可能导致 OOM，请谨慎执行！
 * 
 * 内存泄漏的根本原因：
 * 1. ThreadLocalMap 的 Entry 中，key 是弱引用，value 是强引用
 * 2. 当 ThreadLocal 对象被 GC 回收后，Entry 的 key 变成 null
 * 3. 但 value 仍然是强引用，无法被回收
 * 4. 在线程池环境下，线程不会销毁，导致 value 永远无法被回收
 * 
 * @author ThreadLocal Study
 */
public class ThreadLocalMemoryLeakDemo {

    // 用于模拟大对象的类
    static class LargeObject {
        // 每个对象占用约 1MB 内存
        private byte[] data = new byte[1024 * 1024];
        private String name;
        
        public LargeObject(String name) {
            this.name = name;
        }
        
        @Override
        public String toString() {
            return "LargeObject{name='" + name + "', size=1MB}";
        }
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("========== ThreadLocal 内存泄漏演示 ==========\n");
        
        // 示例1: 演示内存泄漏场景
        System.out.println("=== 示例1: 内存泄漏场景（线程池 + 不调用 remove）===");
        memoryLeakScenario();
        
        System.out.println("\n" + "=".repeat(60) + "\n");
        
        // 示例2: 正确的使用方式（对比）
        System.out.println("=== 示例2: 正确的使用方式（调用 remove）===");
        correctUsageScenario();
    }

    /**
     * 内存泄漏场景演示
     * 
     * 问题代码：在线程池中使用 ThreadLocal，但不调用 remove()
     */
    private static void memoryLeakScenario() throws InterruptedException {
        // 创建固定大小的线程池（核心线程不会销毁）
        ExecutorService executor = Executors.newFixedThreadPool(5);
        
        System.out.println("开始执行任务（每个任务创建 1MB 大对象，但不清理）...\n");
        
        // 打印初始内存状态
        printMemoryStatus("初始状态");
        
        // 执行 20 个任务，每个任务创建一个新的 ThreadLocal 并存储大对象
        for (int i = 0; i < 20; i++) {
            final int taskId = i;
            executor.execute(() -> {
                // ⚠️ 错误用法：每次任务都创建新的 ThreadLocal
                // 这是导致内存泄漏的关键！
                ThreadLocal<LargeObject> threadLocal = new ThreadLocal<>();
                
                try {
                    // 存储大对象
                    threadLocal.set(new LargeObject("Task-" + taskId));
                    
                    // 模拟业务处理
                    processTask(taskId);
                    
                    // ⚠️ 严重问题：没有调用 threadLocal.remove()!
                    // 当 threadLocal 变量离开作用域后，ThreadLocal 对象只有
                    // Entry 的弱引用指向它，GC 后 key 变成 null
                    // 但 value（LargeObject）还是强引用，无法被回收！
                    
                } catch (Exception e) {
                    e.printStackTrace();
                }
                // finally 中也没有 remove()，这是错误的！
            });
        }
        
        // 等待所有任务完成
        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);
        
        // 触发 GC
        System.gc();
        Thread.sleep(1000);
        
        // 打印 GC 后内存状态
        printMemoryStatus("所有任务完成后 + GC 后");
        
        System.out.println("""
            
            💡 分析：
            - 虽然触发了 GC，但内存没有被完全回收
            - 因为 Entry.value 仍然是强引用，指向 LargeObject
            - 在真实应用中，随着任务不断执行，内存会持续增长直到 OOM
            
            ⚠️ 问题所在：
            1. 每个任务都创建新的 ThreadLocal 实例（非 static）
            2. 任务结束后没有调用 remove()
            3. 线程池的线程不销毁，ThreadLocalMap 一直存在
            """);
    }

    /**
     * 正确的使用方式（对比）
     */
    private static void correctUsageScenario() throws InterruptedException {
        // 创建固定大小的线程池
        ExecutorService executor = Executors.newFixedThreadPool(5);
        
        // ✅ 正确用法：使用 static final ThreadLocal
        final ThreadLocal<LargeObject> threadLocal = new ThreadLocal<>();
        
        System.out.println("开始执行任务（正确使用 remove 清理）...\n");
        
        // 打印初始内存状态
        printMemoryStatus("初始状态");
        
        // 执行 20 个任务
        for (int i = 0; i < 20; i++) {
            final int taskId = i;
            executor.execute(() -> {
                try {
                    // 存储大对象
                    threadLocal.set(new LargeObject("Task-" + taskId));
                    
                    // 模拟业务处理
                    processTask(taskId);
                    
                } catch (Exception e) {
                    e.printStackTrace();
                } finally {
                    // ✅ 关键：在 finally 中调用 remove()
                    threadLocal.remove();
                }
            });
        }
        
        // 等待所有任务完成
        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);
        
        // 触发 GC
        System.gc();
        Thread.sleep(1000);
        
        // 打印 GC 后内存状态
        printMemoryStatus("所有任务完成后 + GC 后");
        
        System.out.println("""
            
            💡 分析：
            - 调用 remove() 后，Entry 被清理
            - GC 可以正常回收 LargeObject
            - 内存使用保持稳定
            
            ✅ 正确做法：
            1. 使用 static final 修饰 ThreadLocal
            2. 在 finally 块中调用 remove()
            3. 一个 ThreadLocal 对象可以被多个线程共享使用
            """);
    }

    /**
     * 模拟业务处理
     */
    private static void processTask(int taskId) {
        try {
            Thread.sleep(50); // 模拟耗时操作
            System.out.println("[" + Thread.currentThread().getName() + "] 任务 " + taskId + " 处理完成");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 打印内存使用状态
     */
    private static void printMemoryStatus(String label) {
        Runtime runtime = Runtime.getRuntime();
        long totalMemory = runtime.totalMemory();
        long freeMemory = runtime.freeMemory();
        long usedMemory = totalMemory - freeMemory;
        
        System.out.printf("[%s] 内存状态: 已用=%.2f MB, 空闲=%.2f MB, 总共=%.2f MB%n",
            label,
            usedMemory / (1024.0 * 1024.0),
            freeMemory / (1024.0 * 1024.0),
            totalMemory / (1024.0 * 1024.0));
    }
}
