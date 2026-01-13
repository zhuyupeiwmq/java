package thread.threadlocal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * ================================================================================================
 * ThreadLocal 最佳实践与避免内存泄漏的方法
 * ================================================================================================
 *
 * 【最佳实践总结】
 *
 * 1. 声明为 private static final
 *    - static: 保证只有一个 ThreadLocal 实例，避免重复创建
 *    - final: 防止被重新赋值
 *    - private: 限制访问范围
 *
 * 2. 使用后必须调用 remove()
 *    - 使用 try-finally 确保 remove 被调用
 *    - 特别是在线程池环境中
 *
 * 3. 使用 ThreadLocal.withInitial() 设置初始值
 *    - 比重写 initialValue() 方法更简洁
 *    - 使用 Lambda 表达式
 *
 * 4. 考虑使用 InheritableThreadLocal
 *    - 当需要将值传递给子线程时使用
 *    - 但注意线程池场景中的问题
 *
 * 5. 使用封装类管理 ThreadLocal
 *    - 提供 set、get、clear 方法
 *    - 统一管理生命周期
 *
 * @author Best Practices
 */
public class ThreadLocalBestPractices {

    public static void main(String[] args) throws InterruptedException {
        System.out.println("=".repeat(80));
        System.out.println("ThreadLocal 最佳实践示例");
        System.out.println("=".repeat(80));
        System.out.println();

        // 最佳实践1: 标准用法
        bestPractice1_StandardUsage();

        // 最佳实践2: 使用封装类
        bestPractice2_ContextHolder();

        // 最佳实践3: withInitial 用法
        bestPractice3_WithInitial();

        // 最佳实践4: InheritableThreadLocal
        bestPractice4_Inheritable();

        // 最佳实践5: 自动清理包装器
        bestPractice5_AutoCleanup();
    }

    // =============================================================================================
    // 最佳实践1: 声明为 private static final，使用 try-finally 清理
    // =============================================================================================

    /**
     * 标准的 ThreadLocal 声明方式
     */
    private static final ThreadLocal<String> REQUEST_CONTEXT = new ThreadLocal<>();

    private static void bestPractice1_StandardUsage() throws InterruptedException {
        System.out.println("【最佳实践1: 标准用法 - static final + try-finally】");
        System.out.println("-".repeat(50));

        ExecutorService executor = Executors.newFixedThreadPool(2);

        for (int i = 0; i < 3; i++) {
            final String requestId = "REQ-" + i;
            executor.submit(() -> {
                try {
                    REQUEST_CONTEXT.set(requestId);
                    processRequest();
                } finally {
                    REQUEST_CONTEXT.remove(); // 关键！
                }
            });
        }

        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println();
    }

    private static void processRequest() {
        System.out.printf("  [%s] 处理请求: %s%n",
                Thread.currentThread().getName(), REQUEST_CONTEXT.get());
    }

    // =============================================================================================
    // 最佳实践2: 使用封装类统一管理
    // =============================================================================================

    /**
     * 封装的上下文持有类 - 推荐方式
     * 提供清晰的 API，统一管理 ThreadLocal 生命周期
     */
    static final class RequestContext {
        private static final ThreadLocal<RequestContext> HOLDER = new ThreadLocal<>();

        private String requestId;
        private String userId;
        private long startTime;

        private RequestContext() {
            this.startTime = System.currentTimeMillis();
        }

        /**
         * 创建新的上下文
         */
        public static RequestContext create(String requestId, String userId) {
            RequestContext context = new RequestContext();
            context.requestId = requestId;
            context.userId = userId;
            HOLDER.set(context);
            return context;
        }

        /**
         * 获取当前上下文
         */
        public static RequestContext current() {
            RequestContext context = HOLDER.get();
            if (context == null) {
                throw new IllegalStateException("No RequestContext found in current thread!");
            }
            return context;
        }

        /**
         * 清理当前上下文 - 必须调用！
         */
        public static void clear() {
            HOLDER.remove();
        }

        public String getRequestId() {
            return requestId;
        }

        public String getUserId() {
            return userId;
        }

        public long getElapsedTime() {
            return System.currentTimeMillis() - startTime;
        }

        @Override
        public String toString() {
            return String.format("RequestContext{requestId='%s', userId='%s', elapsed=%dms}",
                    requestId, userId, getElapsedTime());
        }
    }

    private static void bestPractice2_ContextHolder() throws InterruptedException {
        System.out.println("【最佳实践2: 使用封装类统一管理】");
        System.out.println("-".repeat(50));

        ExecutorService executor = Executors.newFixedThreadPool(2);

        for (int i = 0; i < 3; i++) {
            final int taskId = i;
            executor.submit(() -> {
                try {
                    // 创建上下文
                    RequestContext.create("REQ-" + taskId, "USER-" + taskId);

                    // 业务处理
                    simulateBusinessProcess();

                } finally {
                    // 清理上下文
                    RequestContext.clear();
                }
            });
        }

        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println();
    }

    private static void simulateBusinessProcess() {
        RequestContext ctx = RequestContext.current();
        System.out.printf("  [%s] 业务处理: %s%n",
                Thread.currentThread().getName(), ctx);
    }

    // =============================================================================================
    // 最佳实践3: 使用 ThreadLocal.withInitial()
    // =============================================================================================

    /**
     * 使用 withInitial 提供初始值
     * 比重写 initialValue() 方法更简洁
     */
    private static final ThreadLocal<StringBuilder> STRING_BUILDER =
            ThreadLocal.withInitial(StringBuilder::new);

    private static final ThreadLocal<Long> COUNTER =
            ThreadLocal.withInitial(() -> 0L);

    private static void bestPractice3_WithInitial() throws InterruptedException {
        System.out.println("【最佳实践3: 使用 ThreadLocal.withInitial()】");
        System.out.println("-".repeat(50));

        ExecutorService executor = Executors.newFixedThreadPool(2);

        for (int i = 0; i < 4; i++) {
            final int taskId = i;
            executor.submit(() -> {
                try {
                    // 获取时自动初始化
                    StringBuilder sb = STRING_BUILDER.get();
                    sb.append("Task-").append(taskId);

                    Long count = COUNTER.get();
                    COUNTER.set(count + 1);

                    System.out.printf("  [%s] StringBuilder: %s, Counter: %d%n",
                            Thread.currentThread().getName(), sb, COUNTER.get());

                } finally {
                    // 注意：使用 withInitial 时也要 remove！
                    // 否则 StringBuilder 的内容会累积
                    STRING_BUILDER.remove();
                    COUNTER.remove();
                }
            });
        }

        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println();
    }

    // =============================================================================================
    // 最佳实践4: InheritableThreadLocal（父子线程传递）
    // =============================================================================================

    /**
     * InheritableThreadLocal 可以将值传递给子线程
     * 注意：这只在创建子线程时复制，线程池中复用的线程不会更新！
     */
    private static final InheritableThreadLocal<String> INHERITABLE_CONTEXT =
            new InheritableThreadLocal<>();

    private static void bestPractice4_Inheritable() throws InterruptedException {
        System.out.println("【最佳实践4: InheritableThreadLocal - 父子线程传递】");
        System.out.println("-".repeat(50));

        try {
            INHERITABLE_CONTEXT.set("ParentValue");
            System.out.println("  父线程设置: " + INHERITABLE_CONTEXT.get());

            // 创建子线程 - 会继承父线程的值
            Thread child = new Thread(() -> {
                System.out.println("  子线程获取（继承）: " + INHERITABLE_CONTEXT.get());

                // 子线程可以修改自己的副本，不影响父线程
                INHERITABLE_CONTEXT.set("ChildValue");
                System.out.println("  子线程修改为: " + INHERITABLE_CONTEXT.get());

                INHERITABLE_CONTEXT.remove();
            });

            child.start();
            child.join();

            // 父线程的值不受影响
            System.out.println("  父线程值不变: " + INHERITABLE_CONTEXT.get());

        } finally {
            INHERITABLE_CONTEXT.remove();
        }

        System.out.println();
        System.out.println("  ⚠️ 警告: InheritableThreadLocal 在线程池中可能不符合预期！");
        System.out.println("     因为线程池复用线程，子线程不会重新继承父线程的值。");
        System.out.println("     考虑使用 TransmittableThreadLocal（阿里开源）解决此问题。");
        System.out.println();
    }

    // =============================================================================================
    // 最佳实践5: 自动清理包装器
    // =============================================================================================

    /**
     * 自动清理的 ThreadLocal 包装器
     * 实现 AutoCloseable 接口，可以使用 try-with-resources
     */
    static class AutoCleaningContext<T> implements AutoCloseable {
        private final ThreadLocal<T> threadLocal;

        public AutoCleaningContext(ThreadLocal<T> threadLocal, T value) {
            this.threadLocal = threadLocal;
            this.threadLocal.set(value);
        }

        public T get() {
            return threadLocal.get();
        }

        @Override
        public void close() {
            threadLocal.remove();
        }
    }

    private static final ThreadLocal<String> AUTO_CLEAN_TL = new ThreadLocal<>();

    private static void bestPractice5_AutoCleanup() throws InterruptedException {
        System.out.println("【最佳实践5: 自动清理包装器 - try-with-resources】");
        System.out.println("-".repeat(50));

        ExecutorService executor = Executors.newFixedThreadPool(2);

        for (int i = 0; i < 3; i++) {
            final String value = "AutoValue-" + i;
            executor.submit(() -> {
                // 使用 try-with-resources 自动清理
                try (AutoCleaningContext<String> ctx =
                             new AutoCleaningContext<>(AUTO_CLEAN_TL, value)) {
                    System.out.printf("  [%s] 使用值: %s%n",
                            Thread.currentThread().getName(), ctx.get());
                    // 离开 try 块时自动调用 close()，即 remove()
                }
            });
        }

        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println();
    }
}
