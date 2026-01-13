package thread;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ====================================================================
 * ThreadLocal 内存泄漏详细演示
 * ====================================================================
 * 
 * 本文件通过具体代码演示 ThreadLocal 内存泄漏的发生过程
 * 
 * 运行参数建议：
 * -Xms64m -Xmx64m -XX:+PrintGCDetails
 * 
 * 这样可以更容易观察到内存溢出
 */
public class ThreadLocalMemoryLeakDemo {
    
    // 统计创建的对象数量
    private static final AtomicInteger createCount = new AtomicInteger(0);
    private static final AtomicInteger gcCount = new AtomicInteger(0);
    
    /**
     * 大对象 - 每个实例占用约 1MB 内存
     */
    static class LargeObject {
        private final int id;
        private final byte[] payload;
        
        public LargeObject(int id) {
            this.id = id;
            this.payload = new byte[1024 * 1024]; // 1MB
            createCount.incrementAndGet();
        }
        
        public int getId() {
            return id;
        }
        
        @Override
        protected void finalize() throws Throwable {
            gcCount.incrementAndGet();
            System.out.println("  [GC] LargeObject-" + id + " 被回收 (已回收: " + gcCount.get() + ")");
            super.finalize();
        }
    }
    
    
    // ====================================================================
    // 场景1：内存泄漏场景 - 错误用法
    // ====================================================================
    
    /**
     * 错误用法：在方法内创建 ThreadLocal 并且不调用 remove
     * 
     * 问题分析：
     * 1. 每次调用 processWithLeak 都创建一个新的 ThreadLocal
     * 2. 方法结束后，ThreadLocal 引用丢失
     * 3. GC 会回收 ThreadLocal 对象（因为是弱引用的 key）
     * 4. 但是 Entry.value（LargeObject）仍然被 ThreadLocalMap 强引用
     * 5. 线程池中的线程不会销毁，所以 ThreadLocalMap 一直存在
     * 6. 结果：LargeObject 永远无法被回收，造成内存泄漏！
     */
    public static void processWithLeak(int taskId) {
        // 错误！在方法内创建 ThreadLocal
        ThreadLocal<LargeObject> local = new ThreadLocal<>();
        local.set(new LargeObject(taskId));
        
        // 模拟业务处理
        LargeObject obj = local.get();
        doSomething(obj);
        
        // 错误！没有调用 remove()
        // local.remove();
        
        // 方法结束，local 引用丢失，但 value 还在 ThreadLocalMap 中！
    }
    
    
    // ====================================================================
    // 场景2：正确用法 - 使用 static final + remove
    // ====================================================================
    
    // 正确：使用 static final
    private static final ThreadLocal<LargeObject> THREAD_LOCAL = new ThreadLocal<>();
    
    /**
     * 正确用法：static ThreadLocal + try-finally + remove
     */
    public static void processCorrectly(int taskId) {
        try {
            THREAD_LOCAL.set(new LargeObject(taskId));
            
            // 模拟业务处理
            LargeObject obj = THREAD_LOCAL.get();
            doSomething(obj);
            
        } finally {
            // 正确！在 finally 中调用 remove
            THREAD_LOCAL.remove();
        }
    }
    
    
    private static void doSomething(LargeObject obj) {
        // 模拟业务处理
        if (obj != null) {
            // 简单使用一下对象
            int id = obj.getId();
        }
    }
    
    
    // ====================================================================
    // 测试1：演示内存泄漏
    // ====================================================================
    
    /**
     * 内存泄漏测试
     * 
     * 预期结果：
     * - 创建很多 LargeObject
     * - 由于内存泄漏，GC 无法回收这些对象
     * - 最终可能导致 OutOfMemoryError
     */
    public static void testMemoryLeak() throws InterruptedException {
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║          测试1: 内存泄漏场景 (错误用法)                        ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
        System.out.println("说明: 使用 5 个线程的线程池，执行 50 个任务");
        System.out.println("每个任务创建 1MB 的 LargeObject 但不调用 remove()");
        System.out.println("预期: 由于线程复用，每个线程最多累积 10 个 LargeObject 无法回收");
        System.out.println();
        
        createCount.set(0);
        gcCount.set(0);
        
        // 使用固定大小线程池，线程会被复用
        ExecutorService executor = Executors.newFixedThreadPool(5);
        
        for (int i = 0; i < 50; i++) {
            final int taskId = i;
            executor.submit(() -> {
                processWithLeak(taskId);
            });
            
            // 稍微等待，便于观察
            if (i > 0 && i % 10 == 0) {
                Thread.sleep(100);
                System.out.println("已提交 " + i + " 个任务, 创建: " + createCount.get() + ", 回收: " + gcCount.get());
            }
        }
        
        executor.shutdown();
        executor.awaitTermination(30, TimeUnit.SECONDS);
        
        // 强制 GC
        System.out.println("\n触发 GC...");
        System.gc();
        Thread.sleep(2000);
        System.gc();
        Thread.sleep(1000);
        
        System.out.println("\n========== 结果统计 ==========");
        System.out.println("创建对象数: " + createCount.get());
        System.out.println("回收对象数: " + gcCount.get());
        System.out.println("泄漏对象数: " + (createCount.get() - gcCount.get()));
        System.out.println("泄漏内存约: " + (createCount.get() - gcCount.get()) + " MB");
        
        if (gcCount.get() < createCount.get()) {
            System.out.println("\n⚠️  警告: 存在内存泄漏!");
            System.out.println("原因: ThreadLocal 引用丢失后，Entry.key 被 GC，但 value 仍被强引用");
        }
        
        System.out.println();
    }
    
    
    // ====================================================================
    // 测试2：正确用法不会泄漏
    // ====================================================================
    
    /**
     * 正确用法测试
     * 
     * 预期结果：
     * - 创建的 LargeObject 都能被 GC 回收
     * - 不会发生内存泄漏
     */
    public static void testNoLeak() throws InterruptedException {
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║          测试2: 正确用法 (使用 remove)                         ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
        System.out.println("说明: 使用 5 个线程的线程池，执行 50 个任务");
        System.out.println("每个任务创建 1MB 的 LargeObject 并在 finally 中调用 remove()");
        System.out.println("预期: 所有 LargeObject 都能被 GC 回收");
        System.out.println();
        
        createCount.set(0);
        gcCount.set(0);
        
        ExecutorService executor = Executors.newFixedThreadPool(5);
        
        for (int i = 0; i < 50; i++) {
            final int taskId = i;
            executor.submit(() -> {
                processCorrectly(taskId);
            });
            
            if (i > 0 && i % 10 == 0) {
                Thread.sleep(100);
                System.out.println("已提交 " + i + " 个任务, 创建: " + createCount.get() + ", 回收: " + gcCount.get());
            }
        }
        
        executor.shutdown();
        executor.awaitTermination(30, TimeUnit.SECONDS);
        
        // 强制 GC
        System.out.println("\n触发 GC...");
        System.gc();
        Thread.sleep(2000);
        System.gc();
        Thread.sleep(1000);
        
        System.out.println("\n========== 结果统计 ==========");
        System.out.println("创建对象数: " + createCount.get());
        System.out.println("回收对象数: " + gcCount.get());
        System.out.println("泄漏对象数: " + (createCount.get() - gcCount.get()));
        
        if (gcCount.get() >= createCount.get() - 5) { // 允许少量延迟回收
            System.out.println("\n✓ 正确: 大部分对象已被回收，没有明显内存泄漏!");
        }
        
        System.out.println();
    }
    
    
    // ====================================================================
    // 测试3：极端场景 - 模拟 OOM
    // ====================================================================
    
    /**
     * 极端测试：尝试触发 OutOfMemoryError
     * 
     * 警告：这个测试可能导致程序崩溃！
     * 建议使用小内存运行：-Xms32m -Xmx32m
     */
    public static void testOutOfMemory() throws InterruptedException {
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║          测试3: 极端场景 - OOM 风险演示                        ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
        System.out.println("警告: 这个测试可能导致 OutOfMemoryError!");
        System.out.println("如果要运行此测试，请使用 -Xms32m -Xmx32m 参数");
        System.out.println();
        System.out.println("场景描述:");
        System.out.println("  - Web 服务器使用线程池处理请求");
        System.out.println("  - 每个请求使用 ThreadLocal 存储大对象");
        System.out.println("  - 开发者忘记调用 remove()");
        System.out.println("  - 随着请求增加，内存不断泄漏");
        System.out.println("  - 最终服务器 OOM 崩溃");
        System.out.println();
        
        // 模拟 Web 服务器的线程池
        ExecutorService webServerPool = Executors.newFixedThreadPool(10);
        
        System.out.println("开始模拟请求处理...");
        System.out.println("(如果程序卡住或崩溃，说明内存泄漏导致了 OOM)");
        System.out.println();
        
        try {
            for (int request = 0; request < 1000; request++) {
                final int requestId = request;
                
                webServerPool.submit(() -> {
                    // 错误的代码：每个请求都创建新的 ThreadLocal
                    ThreadLocal<byte[]> requestData = new ThreadLocal<>();
                    requestData.set(new byte[512 * 1024]); // 512KB per request
                    
                    // 模拟处理请求
                    processRequest(requestId);
                    
                    // 忘记 remove()!
                });
                
                if (request % 100 == 0) {
                    System.out.println("已处理 " + request + " 个请求...");
                    Thread.sleep(50);
                }
            }
        } catch (OutOfMemoryError e) {
            System.err.println("\n💥 OutOfMemoryError 发生!");
            System.err.println("原因: ThreadLocal 内存泄漏累积导致堆内存耗尽");
            System.err.println("解决方案: 在使用完 ThreadLocal 后调用 remove()");
        } finally {
            webServerPool.shutdownNow();
        }
    }
    
    private static void processRequest(int requestId) {
        // 模拟请求处理
        try {
            Thread.sleep(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    
    
    // ====================================================================
    // 内存泄漏原理图解
    // ====================================================================
    
    private static void printMemoryLeakExplanation() {
        System.out.println();
        System.out.println("╔══════════════════════════════════════════════════════════════════════╗");
        System.out.println("║                    ThreadLocal 内存泄漏原理图解                       ║");
        System.out.println("╚══════════════════════════════════════════════════════════════════════╝");
        System.out.println();
        System.out.println("正常情况下的引用关系:");
        System.out.println();
        System.out.println("    ThreadLocal tl = new ThreadLocal<>();");
        System.out.println("    tl.set(value);");
        System.out.println();
        System.out.println("    ┌─────────────┐");
        System.out.println("    │   tl 变量   │ ─────────────┐");
        System.out.println("    │  (强引用)   │              │");
        System.out.println("    └─────────────┘              ↓");
        System.out.println("                          ┌──────────────┐");
        System.out.println("                          │ ThreadLocal  │");
        System.out.println("                          │    对象      │");
        System.out.println("                          └──────────────┘");
        System.out.println("                                 ↑");
        System.out.println("                          (弱引用 key)");
        System.out.println("                                 │");
        System.out.println("    ┌──────────────────────────────────────────┐");
        System.out.println("    │              Thread 对象                  │");
        System.out.println("    │  ┌─────────────────────────────────────┐ │");
        System.out.println("    │  │         ThreadLocalMap              │ │");
        System.out.println("    │  │  ┌────────────────────────────────┐ │ │");
        System.out.println("    │  │  │   Entry (WeakRef key, value)   │ │ │");
        System.out.println("    │  │  │   key ──→ ThreadLocal          │ │ │");
        System.out.println("    │  │  │   value ──→ 实际数据 (强引用)   │ │ │");
        System.out.println("    │  │  └────────────────────────────────┘ │ │");
        System.out.println("    │  └─────────────────────────────────────┘ │");
        System.out.println("    └──────────────────────────────────────────┘");
        System.out.println();
        System.out.println("内存泄漏发生时:");
        System.out.println();
        System.out.println("    1. tl = null;  // ThreadLocal 强引用断开");
        System.out.println();
        System.out.println("    ┌─────────────┐");
        System.out.println("    │   tl 变量   │ ───→ null");
        System.out.println("    └─────────────┘");
        System.out.println();
        System.out.println("    2. GC 发生，ThreadLocal 对象被回收（因为只有弱引用）");
        System.out.println();
        System.out.println("    3. Entry 状态变化:");
        System.out.println();
        System.out.println("    ┌──────────────────────────────────────────┐");
        System.out.println("    │              Thread 对象                  │");
        System.out.println("    │  ┌─────────────────────────────────────┐ │");
        System.out.println("    │  │         ThreadLocalMap              │ │");
        System.out.println("    │  │  ┌────────────────────────────────┐ │ │");
        System.out.println("    │  │  │   Entry                        │ │ │");
        System.out.println("    │  │  │   key ──→ null (已被GC)        │ │ │");
        System.out.println("    │  │  │   value ──→ 实际数据 (仍存在!) │ │ │  ← 内存泄漏!");
        System.out.println("    │  │  └────────────────────────────────┘ │ │");
        System.out.println("    │  └─────────────────────────────────────┘ │");
        System.out.println("    └──────────────────────────────────────────┘");
        System.out.println();
        System.out.println("    4. 如果线程是线程池中的线程，线程不会销毁");
        System.out.println("       ThreadLocalMap 一直存在，value 永远无法回收！");
        System.out.println();
    }
    
    
    // ====================================================================
    // 主方法
    // ====================================================================
    
    public static void main(String[] args) throws InterruptedException {
        printMemoryLeakExplanation();
        
        System.out.println("\n按照以下顺序执行测试:\n");
        System.out.println("1. testNoLeak()     - 正确用法，不会泄漏");
        System.out.println("2. testMemoryLeak() - 错误用法，会发生泄漏");
        System.out.println("3. testOutOfMemory() - 极端场景，可能导致OOM（已注释）");
        System.out.println();
        
        // 测试正确用法
        testNoLeak();
        
        // 等待一段时间，让 GC 完成
        Thread.sleep(2000);
        
        // 测试内存泄漏
        testMemoryLeak();
        
        // 警告：下面的测试可能导致程序崩溃
        // 如果要测试，请取消注释并使用 -Xms32m -Xmx32m 参数运行
        // testOutOfMemory();
        
        System.out.println("\n╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║                      测试完成                                 ║");
        System.out.println("╠══════════════════════════════════════════════════════════════╣");
        System.out.println("║ 结论:                                                        ║");
        System.out.println("║ 1. 不调用 remove() 会导致 value 无法被 GC 回收               ║");
        System.out.println("║ 2. 线程池场景下问题更严重，因为线程会被复用                  ║");
        System.out.println("║ 3. 长期运行的服务可能因此 OOM                                ║");
        System.out.println("║                                                              ║");
        System.out.println("║ 解决方案:                                                    ║");
        System.out.println("║ 1. 使用 static final ThreadLocal                             ║");
        System.out.println("║ 2. 在 finally 块中调用 remove()                              ║");
        System.out.println("║ 3. 封装成工具类，自动管理生命周期                            ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
    }
}
