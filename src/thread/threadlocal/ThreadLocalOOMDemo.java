package thread.threadlocal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ThreadLocal OOM (OutOfMemoryError) 演示
 * 
 * ⚠️ 警告：此示例设计用于演示内存泄漏，可能导致 OOM！
 * 
 * 运行方式（限制堆内存以快速观察效果）：
 * java -Xmx50m -Xms50m thread.threadlocal.ThreadLocalOOMDemo
 * 
 * @author ThreadLocal Study
 */
public class ThreadLocalOOMDemo {

    // 内存泄漏计数器
    private static final AtomicInteger leakCount = new AtomicInteger(0);
    
    /**
     * 模拟大数据的类
     */
    static class HugeData {
        // 约 5MB 的数据
        private byte[] data = new byte[5 * 1024 * 1024];
        private int id;
        
        public HugeData(int id) {
            this.id = id;
            System.out.println("创建 HugeData #" + id + " (5MB)");
        }
        
        @Override
        protected void finalize() throws Throwable {
            System.out.println("回收 HugeData #" + id);
            super.finalize();
        }
    }

    public static void main(String[] args) {
        System.out.println("========== ThreadLocal OOM 演示 ==========\n");
        System.out.println("此示例演示 ThreadLocal 导致内存溢出的场景\n");
        
        printMemoryInfo("初始状态");
        
        // 选择运行模式
        if (args.length > 0 && "oom".equals(args[0])) {
            System.out.println("⚠️ 运行 OOM 演示模式...\n");
            runOOMDemo();
        } else {
            System.out.println("运行安全演示模式（不会 OOM）...\n");
            System.out.println("如需运行 OOM 演示，请使用参数: java ... ThreadLocalOOMDemo oom\n");
            runSafeDemo();
        }
    }

    /**
     * OOM 演示 - 会导致内存溢出
     * 
     * 场景说明：
     * 1. 使用固定线程池（核心线程不销毁）
     * 2. 每个任务创建新的 ThreadLocal 实例（错误用法！）
     * 3. 任务完成后不调用 remove()
     * 4. 结果：内存不断累积，最终 OOM
     */
    private static void runOOMDemo() {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        
        try {
            int taskCount = 0;
            while (true) {
                final int taskId = taskCount++;
                
                executor.execute(() -> {
                    // ❌ 错误：每个任务都创建新的 ThreadLocal
                    ThreadLocal<HugeData> localData = new ThreadLocal<>();
                    
                    try {
                        // 设置大对象
                        localData.set(new HugeData(taskId));
                        
                        // 模拟业务处理
                        Thread.sleep(100);
                        
                        leakCount.incrementAndGet();
                        
                        // ❌ 错误：没有调用 remove()!
                        // localData.remove();
                        
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    // localData 变量离开作用域，但 Entry.value 还是强引用
                });
                
                // 每 5 个任务打印一次内存状态
                if (taskCount % 5 == 0) {
                    Thread.sleep(500);
                    printMemoryInfo("已提交 " + taskCount + " 个任务，泄漏 " + leakCount.get() + " 个大对象");
                    
                    // 尝试触发 GC（无法回收泄漏的对象）
                    System.gc();
                }
            }
        } catch (OutOfMemoryError e) {
            System.err.println("\n💥 发生 OOM 错误！");
            System.err.println("泄漏的大对象数量: " + leakCount.get());
            System.err.println("每个对象 5MB，总泄漏约: " + (leakCount.get() * 5) + " MB");
            printMemoryInfo("OOM 时状态");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * 安全演示 - 展示内存泄漏现象但不会 OOM
     */
    private static void runSafeDemo() {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        
        System.out.println("=== 对比演示：有泄漏 vs 无泄漏 ===\n");
        
        // 第一阶段：演示泄漏
        System.out.println("【第一阶段】模拟内存泄漏（不调用 remove）...");
        
        for (int i = 0; i < 3; i++) {
            final int taskId = i;
            executor.execute(() -> {
                ThreadLocal<byte[]> localData = new ThreadLocal<>();
                
                // 存储 1MB 数据
                localData.set(new byte[1024 * 1024]);
                System.out.println("任务 " + taskId + " 设置了 1MB 数据，没有 remove");
                
                // ❌ 没有 remove!
            });
        }
        
        sleep(1000);
        printMemoryInfo("泄漏后");
        
        // 触发 GC
        System.gc();
        sleep(500);
        printMemoryInfo("GC 后（泄漏的内存无法回收）");
        
        System.out.println();
        
        // 第二阶段：正确使用
        System.out.println("【第二阶段】正确使用（调用 remove）...");
        
        ThreadLocal<byte[]> sharedLocal = new ThreadLocal<>();
        
        for (int i = 0; i < 3; i++) {
            final int taskId = i;
            executor.execute(() -> {
                try {
                    sharedLocal.set(new byte[1024 * 1024]);
                    System.out.println("任务 " + taskId + " 设置了 1MB 数据");
                } finally {
                    sharedLocal.remove();
                    System.out.println("任务 " + taskId + " 调用了 remove");
                }
            });
        }
        
        sleep(1000);
        printMemoryInfo("remove 后");
        
        // 触发 GC
        System.gc();
        sleep(500);
        printMemoryInfo("GC 后（内存被正确回收）");
        
        executor.shutdown();
        
        System.out.println("""
            
            ===== 分析结果 =====
            
            第一阶段（有泄漏）：
            - 每个任务创建新的 ThreadLocal
            - 没有调用 remove()
            - GC 后内存没有显著下降
            
            第二阶段（无泄漏）：
            - 使用共享的 ThreadLocal
            - 在 finally 中调用 remove()
            - GC 后内存被正确回收
            
            ===== 内存泄漏的根本原因 =====
            
            ThreadLocalMap.Entry 结构：
            - key: WeakReference<ThreadLocal<?>> （弱引用）
            - value: Object （强引用）
            
            当 ThreadLocal 对象没有外部强引用时：
            1. GC 会回收 ThreadLocal 对象
            2. Entry 的 key 变成 null
            3. 但 Entry 的 value 仍然是强引用
            4. 线程不结束，ThreadLocalMap 不清理
            5. value 无法被回收 = 内存泄漏！
            
            在线程池中更严重，因为：
            - 核心线程不会销毁
            - ThreadLocalMap 一直存在
            - 内存会持续累积
            """);
    }

    /**
     * 打印内存信息
     */
    private static void printMemoryInfo(String label) {
        Runtime runtime = Runtime.getRuntime();
        long total = runtime.totalMemory();
        long free = runtime.freeMemory();
        long used = total - free;
        long max = runtime.maxMemory();
        
        System.out.printf("[%s] 已用: %.1fMB, 空闲: %.1fMB, 总量: %.1fMB, 最大: %.1fMB%n",
            label,
            used / 1024.0 / 1024.0,
            free / 1024.0 / 1024.0,
            total / 1024.0 / 1024.0,
            max / 1024.0 / 1024.0);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
