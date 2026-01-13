package thread.threadlocal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ThreadLocal 导致 OutOfMemoryError 的演示
 * 
 * ！！！警告：此程序故意触发 OOM，运行时请设置较小的堆内存！！！
 * 运行参数：java -Xmx50m -Xms50m thread.threadlocal.ThreadLocalOOMDemo
 * 
 * 内存泄漏原理：
 * ┌─────────────────────────────────────────────────────────────────┐
 * │                         内存引用关系                              │
 * ├─────────────────────────────────────────────────────────────────┤
 * │                                                                  │
 * │  Stack (栈)                    Heap (堆)                         │
 * │  ┌────────────┐               ┌──────────────────┐              │
 * │  │ threadLocal├──强引用────────►│ ThreadLocal 对象  │              │
 * │  └────────────┘               └────────┬─────────┘              │
 * │                                        │                        │
 * │                                        │ 弱引用 (key)            │
 * │                                        ▼                        │
 * │  ┌────────────┐               ┌──────────────────┐              │
 * │  │   Thread   ├──强引用────────►│ ThreadLocalMap   │              │
 * │  └────────────┘               └────────┬─────────┘              │
 * │                                        │                        │
 * │                                        │ 强引用                  │
 * │                                        ▼                        │
 * │                               ┌──────────────────┐              │
 * │                               │  Entry[] table   │              │
 * │                               └────────┬─────────┘              │
 * │                                        │                        │
 * │                                        │ 强引用 (value)          │
 * │                                        ▼                        │
 * │                               ┌──────────────────┐              │
 * │                               │   BigObject      │              │
 * │                               │   (5MB数据)      │ ← 无法回收！  │
 * │                               └──────────────────┘              │
 * │                                                                  │
 * └─────────────────────────────────────────────────────────────────┘
 * 
 * 当 Stack 中的 threadLocal 引用被置为 null 后：
 * - ThreadLocal 对象被 GC 回收（因为 Entry 中是弱引用）
 * - Entry 的 key 变为 null
 * - 但 Entry 的 value (BigObject) 仍然有强引用链：
 *   Thread -> ThreadLocalMap -> Entry -> value
 * - 因此 BigObject 无法被回收！
 */
public class ThreadLocalOOMDemo {

    // 记录创建的对象数量
    private static final AtomicInteger objectCount = new AtomicInteger(0);
    
    // 记录已回收的对象数量
    private static final AtomicInteger gcCount = new AtomicInteger(0);

    /**
     * 大对象，用于快速消耗内存
     */
    static class LargeObject {
        // 1MB 的数据
        private byte[] data = new byte[1024 * 1024];
        private int id;
        
        public LargeObject(int id) {
            this.id = id;
            objectCount.incrementAndGet();
            System.out.println("创建 LargeObject-" + id + " (已创建: " + objectCount.get() + " 个)");
        }
        
        @Override
        protected void finalize() throws Throwable {
            gcCount.incrementAndGet();
            System.out.println("回收 LargeObject-" + id + " (已回收: " + gcCount.get() + " 个)");
            super.finalize();
        }
    }

    /**
     * 场景1：演示在线程池中不清理 ThreadLocal 导致的 OOM
     * 
     * 这是最常见的内存泄漏场景！
     */
    public static void demonstrateThreadPoolOOM() {
        System.out.println("═══════════════════════════════════════════════════════════");
        System.out.println("场景1：线程池 + 局部 ThreadLocal + 不调用 remove()");
        System.out.println("═══════════════════════════════════════════════════════════\n");
        
        // 固定线程池，线程会被复用
        ExecutorService executor = Executors.newFixedThreadPool(5);
        
        try {
            for (int i = 0; i < 100; i++) {
                final int taskId = i;
                executor.execute(() -> {
                    // 关键点1：每次任务创建新的 ThreadLocal
                    // 这在实际项目中可能是在某个工具类或框架中不经意做的
                    ThreadLocal<LargeObject> localHolder = new ThreadLocal<>();
                    
                    // 关键点2：设置大对象
                    localHolder.set(new LargeObject(taskId));
                    
                    // 模拟业务处理
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    
                    // 关键点3：没有调用 remove()！
                    // 当 localHolder 引用离开作用域后：
                    // - ThreadLocal 对象会被 GC（因为 Entry 中是弱引用）
                    // - 但 LargeObject 无法被回收！
                    
                    // 正确做法应该是：
                    // localHolder.remove();
                });
                
                // 每隔一段时间触发 GC，观察内存情况
                if (taskId % 10 == 0) {
                    System.gc();
                    printMemoryStatus();
                }
            }
            
            executor.shutdown();
            executor.awaitTermination(30, TimeUnit.SECONDS);
            
        } catch (Exception e) {
            System.out.println("\n！！！发生异常：" + e.getMessage());
            if (e instanceof OutOfMemoryError) {
                System.out.println("内存溢出！这就是 ThreadLocal 内存泄漏的结果！");
            }
        } finally {
            executor.shutdownNow();
        }
        
        System.out.println("\n任务完成统计：");
        System.out.println("创建对象数: " + objectCount.get());
        System.out.println("已回收对象数: " + gcCount.get());
        System.out.println("泄漏对象数: " + (objectCount.get() - gcCount.get()));
    }

    /**
     * 场景2：演示正确使用不会 OOM
     */
    public static void demonstrateCorrectUsage() {
        System.out.println("\n═══════════════════════════════════════════════════════════");
        System.out.println("场景2：正确使用 - 始终调用 remove()");
        System.out.println("═══════════════════════════════════════════════════════════\n");
        
        objectCount.set(0);
        gcCount.set(0);
        
        ExecutorService executor = Executors.newFixedThreadPool(5);
        
        try {
            for (int i = 0; i < 100; i++) {
                final int taskId = i;
                executor.execute(() -> {
                    ThreadLocal<LargeObject> localHolder = new ThreadLocal<>();
                    
                    try {
                        localHolder.set(new LargeObject(taskId));
                        
                        // 模拟业务处理
                        Thread.sleep(10);
                        
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        // 关键：始终清理！
                        localHolder.remove();
                    }
                });
                
                if (taskId % 20 == 0) {
                    System.gc();
                    printMemoryStatus();
                }
            }
            
            executor.shutdown();
            executor.awaitTermination(30, TimeUnit.SECONDS);
            
        } catch (Exception e) {
            System.out.println("发生异常: " + e.getMessage());
        }
        
        // 最终 GC
        System.gc();
        try { Thread.sleep(500); } catch (InterruptedException ignored) {}
        
        System.out.println("\n任务完成统计：");
        System.out.println("创建对象数: " + objectCount.get());
        System.out.println("已回收对象数: " + gcCount.get());
        System.out.println("泄漏对象数: " + (objectCount.get() - gcCount.get()));
    }

    /**
     * 打印内存状态
     */
    private static void printMemoryStatus() {
        Runtime runtime = Runtime.getRuntime();
        long maxMemory = runtime.maxMemory() / 1024 / 1024;
        long totalMemory = runtime.totalMemory() / 1024 / 1024;
        long freeMemory = runtime.freeMemory() / 1024 / 1024;
        long usedMemory = totalMemory - freeMemory;
        
        System.out.printf("  [内存状态] 已用: %dMB / 总共: %dMB / 最大: %dMB%n", 
                usedMemory, totalMemory, maxMemory);
    }

    /**
     * 内存泄漏详细分析
     */
    public static void printDetailedAnalysis() {
        System.out.println("\n╔═══════════════════════════════════════════════════════════╗");
        System.out.println("║          ThreadLocal 内存泄漏详细分析                       ║");
        System.out.println("╠═══════════════════════════════════════════════════════════╣");
        System.out.println("║                                                           ║");
        System.out.println("║  为什么会内存泄漏？                                        ║");
        System.out.println("║  ─────────────────                                        ║");
        System.out.println("║  1. ThreadLocalMap.Entry 继承 WeakReference              ║");
        System.out.println("║     - Key (ThreadLocal) 是弱引用                          ║");
        System.out.println("║     - Value 是强引用                                      ║");
        System.out.println("║                                                           ║");
        System.out.println("║  2. 当 ThreadLocal 外部引用消失后：                        ║");
        System.out.println("║     - Key 被 GC 回收，变为 null                           ║");
        System.out.println("║     - Value 无法回收！因为：                               ║");
        System.out.println("║       Thread -> ThreadLocalMap -> Entry -> Value         ║");
        System.out.println("║                                                           ║");
        System.out.println("║  3. 特别是线程池场景：                                     ║");
        System.out.println("║     - 线程被复用，不会销毁                                 ║");
        System.out.println("║     - ThreadLocalMap 永远存在                             ║");
        System.out.println("║     - 泄漏的 Value 越来越多                               ║");
        System.out.println("║     - 最终导致 OOM！                                      ║");
        System.out.println("║                                                           ║");
        System.out.println("╠═══════════════════════════════════════════════════════════╣");
        System.out.println("║                                                           ║");
        System.out.println("║  如何避免？                                               ║");
        System.out.println("║  ─────────                                                ║");
        System.out.println("║  1. 始终在 finally 块中调用 remove()                      ║");
        System.out.println("║  2. ThreadLocal 声明为 static final                       ║");
        System.out.println("║  3. 使用完立即清理，不要等到方法结束                        ║");
        System.out.println("║  4. 使用框架提供的 ThreadLocal 管理机制                    ║");
        System.out.println("║                                                           ║");
        System.out.println("╚═══════════════════════════════════════════════════════════╝");
    }

    public static void main(String[] args) {
        System.out.println("╔═══════════════════════════════════════════════════════════╗");
        System.out.println("║     ThreadLocal 内存泄漏 / OOM 演示程序                    ║");
        System.out.println("║                                                           ║");
        System.out.println("║  建议运行参数：-Xmx50m -Xms50m                             ║");
        System.out.println("╚═══════════════════════════════════════════════════════════╝\n");
        
        printDetailedAnalysis();
        
        System.out.println("\n按任意键开始演示（场景1可能触发OOM）...\n");
        
        // 首先演示正确用法（不会OOM）
        demonstrateCorrectUsage();
        
        // 强制 GC，清理上一轮的对象
        System.gc();
        try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
        
        // 然后演示错误用法（可能OOM）
        // demonstrateThreadPoolOOM();  // 取消注释以演示OOM
        
        System.out.println("\n═══════════════════════════════════════════════════════════");
        System.out.println("演示完成！");
        System.out.println("如需演示OOM场景，请取消 main 方法中 demonstrateThreadPoolOOM() 的注释");
        System.out.println("═══════════════════════════════════════════════════════════");
    }
}
