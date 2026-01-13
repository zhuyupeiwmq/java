package thread.threadlocal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * ================================================================================================
 * ThreadLocal 内存泄漏演示
 * ================================================================================================
 *
 * 【内存泄漏原因分析】
 *
 * 1. ThreadLocalMap 的 Entry 结构：
 *    - Key（ThreadLocal对象）：弱引用
 *    - Value（实际存储的对象）：强引用
 *
 * 2. 泄漏场景：
 *    当 ThreadLocal 引用被置为 null，GC 回收 ThreadLocal 对象后：
 *    - Entry 的 key 变为 null
 *    - 但 Entry 本身和 value 仍然存在（因为有强引用链）
 *
 *    引用链：Thread -> ThreadLocalMap -> Entry -> value
 *
 * 3. 特别危险的场景 - 线程池：
 *    - 线程池中的核心线程不会销毁，长期存活
 *    - 线程持有的 ThreadLocalMap 也一直存在
 *    - 如果每个任务都往 ThreadLocal 中放入大对象，且不 remove
 *    - 内存会持续增长，最终 OOM
 *
 * 【运行本示例】
 * 建议 JVM 参数：-Xms64m -Xmx64m -XX:+PrintGCDetails
 * 这样可以更快看到 OOM 效果
 *
 * @author Memory Leak Demo
 */
public class ThreadLocalMemoryLeakDemo {

    /**
     * 模拟一个大对象（约 10MB）
     */
    static class LargeObject {
        private byte[] data = new byte[10 * 1024 * 1024]; // 10MB
        private String name;

        public LargeObject(String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return "LargeObject{name='" + name + "', size=10MB}";
        }
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("=".repeat(80));
        System.out.println("ThreadLocal 内存泄漏演示");
        System.out.println("=".repeat(80));
        System.out.println();
        System.out.println("建议JVM参数: -Xms64m -Xmx64m 以更快观察到OOM");
        System.out.println();

        // 选择演示场景
        System.out.println("演示场景说明：");
        System.out.println("  1. memoryLeakDemo() - 展示内存泄漏的错误用法（会导致OOM）");
        System.out.println("  2. correctUsageDemo() - 展示正确的用法（不会泄漏）");
        System.out.println();

        // 默认运行正确用法演示，避免直接OOM
        // 如需测试内存泄漏，请取消注释 memoryLeakDemo() 并注释 correctUsageDemo()
        correctUsageDemo();
        // memoryLeakDemo();
    }

    // =============================================================================================
    // 错误用法：会导致内存泄漏的代码
    // =============================================================================================

    /**
     * 【危险】内存泄漏演示 - 不要在生产环境运行！
     *
     * 问题分析：
     * 1. 线程池中的线程被复用
     * 2. 每次任务执行都创建新的 ThreadLocal 并设置大对象
     * 3. 没有调用 remove()
     * 4. 虽然 ThreadLocal 变量是局部变量，方法结束后引用消失
     * 5. 但是 Entry 中的 value（大对象）仍然被 ThreadLocalMap 持有
     */
    public static void memoryLeakDemo() throws InterruptedException {
        System.out.println("【错误用法演示 - 会导致内存泄漏】");
        System.out.println("-".repeat(50));
        System.out.println("警告：此方法会导致 OutOfMemoryError！");
        System.out.println();

        // 使用固定大小的线程池（线程会被复用）
        ExecutorService executor = Executors.newFixedThreadPool(5);

        for (int i = 0; i < 100; i++) {
            final int taskId = i;
            executor.submit(() -> {
                // 错误用法1：在方法内部创建 ThreadLocal（每次都是新的）
                // 即使方法执行完毕，value 仍然留在 ThreadLocalMap 中
                ThreadLocal<LargeObject> threadLocal = new ThreadLocal<>();

                // 创建大对象并放入 ThreadLocal
                LargeObject obj = new LargeObject("Task-" + taskId);
                threadLocal.set(obj);

                System.out.printf("任务 %d 执行, 线程: %s, 对象: %s%n",
                        taskId, Thread.currentThread().getName(), obj.name);

                // 错误：没有调用 remove()！
                // 方法结束后，threadLocal 变量的引用消失
                // ThreadLocal 对象成为弱引用，可能被 GC
                // 但是！LargeObject 仍然被 Entry.value 强引用！
                // 因为 Thread -> ThreadLocalMap -> Entry -> value 这条链还在

                // threadLocal.remove(); // 正确做法：必须 remove！但这里故意不调用
            });

            // 稍微等待，观察内存增长
            if (i % 10 == 0) {
                Thread.sleep(100);
                printMemoryInfo();
            }
        }

        executor.shutdown();
        executor.awaitTermination(1, TimeUnit.MINUTES);

        System.out.println();
        System.out.println("如果没有发生 OOM，说明 JVM 内存足够大");
        System.out.println("请尝试使用更小的堆内存参数运行");
    }

    // =============================================================================================
    // 错误用法2：静态 ThreadLocal 不 remove
    // =============================================================================================

    // 静态 ThreadLocal，但不调用 remove
    private static final ThreadLocal<LargeObject> STATIC_THREAD_LOCAL = new ThreadLocal<>();

    /**
     * 静态 ThreadLocal 不 remove 的问题
     *
     * 即使 ThreadLocal 是静态的（不会被 GC），如果不 remove：
     * 1. 线程执行多个任务时，value 会被覆盖（这还好）
     * 2. 但线程不再使用这个 ThreadLocal 时，value 就永远留在那了
     * 3. 在大型应用中，有很多 ThreadLocal，这些 value 累积起来就很大
     */
    public static void staticThreadLocalLeakDemo() throws InterruptedException {
        System.out.println("【静态 ThreadLocal 不 remove 的问题】");
        System.out.println("-".repeat(50));

        ExecutorService executor = Executors.newFixedThreadPool(3);

        for (int i = 0; i < 10; i++) {
            final int taskId = i;
            executor.submit(() -> {
                // 设置值
                STATIC_THREAD_LOCAL.set(new LargeObject("Task-" + taskId));
                System.out.printf("任务 %d 设置了大对象%n", taskId);

                // 错误：执行完任务后没有 remove
                // 虽然下次任务会覆盖，但如果这个线程不再执行使用此 ThreadLocal 的任务
                // 这个大对象就永远留在内存中了
            });
        }

        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);

        // 此时线程池中的每个线程都持有一个 10MB 的 LargeObject
        // 3 个线程 = 30MB 内存被占用
        printMemoryInfo();
    }

    // =============================================================================================
    // 正确用法：使用 try-finally 确保 remove
    // =============================================================================================

    private static final ThreadLocal<LargeObject> SAFE_THREAD_LOCAL = new ThreadLocal<>();

    /**
     * 正确的使用方式 - 使用 try-finally 确保 remove
     */
    public static void correctUsageDemo() throws InterruptedException {
        System.out.println("【正确用法演示 - 使用 try-finally】");
        System.out.println("-".repeat(50));

        ExecutorService executor = Executors.newFixedThreadPool(5);

        for (int i = 0; i < 20; i++) {
            final int taskId = i;
            executor.submit(() -> {
                try {
                    // 设置值
                    SAFE_THREAD_LOCAL.set(new LargeObject("Task-" + taskId));
                    System.out.printf("任务 %d 执行, 线程: %s%n",
                            taskId, Thread.currentThread().getName());

                    // 模拟业务处理
                    processBusinessLogic();

                } finally {
                    // 关键：无论是否发生异常，都要 remove！
                    SAFE_THREAD_LOCAL.remove();
                    System.out.printf("任务 %d 完成, 已清理 ThreadLocal%n", taskId);
                }
            });

            if (i % 5 == 0) {
                Thread.sleep(50);
                printMemoryInfo();
            }
        }

        executor.shutdown();
        executor.awaitTermination(30, TimeUnit.SECONDS);

        System.out.println();
        System.out.println("任务全部完成，内存状态：");
        printMemoryInfo();
        System.out.println("由于正确使用了 remove()，不会发生内存泄漏");
    }

    private static void processBusinessLogic() {
        // 模拟业务逻辑
        LargeObject obj = SAFE_THREAD_LOCAL.get();
        // 使用 obj 进行一些处理...
    }

    // =============================================================================================
    // 辅助方法
    // =============================================================================================

    /**
     * 打印当前内存使用情况
     */
    private static void printMemoryInfo() {
        Runtime runtime = Runtime.getRuntime();
        long totalMemory = runtime.totalMemory() / 1024 / 1024;
        long freeMemory = runtime.freeMemory() / 1024 / 1024;
        long usedMemory = totalMemory - freeMemory;
        long maxMemory = runtime.maxMemory() / 1024 / 1024;

        System.out.printf("  内存状态: 已用=%dMB, 空闲=%dMB, 总计=%dMB, 最大=%dMB%n",
                usedMemory, freeMemory, totalMemory, maxMemory);
    }
}
