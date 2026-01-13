package thread.threadlocal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * ThreadLocal 最佳实践 - 如何避免内存泄漏
 * 
 * 核心原则：
 * 1. 始终在 finally 块中调用 remove()
 * 2. ThreadLocal 声明为 static final
 * 3. 使用 try-with-resources 模式封装
 * 4. 在线程池任务开始和结束时清理
 */
public class ThreadLocalBestPractice {

    /**
     * 最佳实践1：使用 static final 声明
     */
    private static final ThreadLocal<UserContext> USER_CONTEXT = new ThreadLocal<>();

    /**
     * 最佳实践2：封装的上下文持有器（推荐）
     */
    public static class UserContextHolder {
        private static final ThreadLocal<UserContext> holder = new ThreadLocal<>();

        public static void set(UserContext context) {
            holder.set(context);
        }

        public static UserContext get() {
            return holder.get();
        }

        public static void clear() {
            holder.remove();
        }

        /**
         * 最佳实践：使用回调模式确保清理
         */
        public static <T> T executeWithContext(UserContext context, 
                                               ContextCallback<T> callback) {
            try {
                holder.set(context);
                return callback.execute();
            } finally {
                holder.remove(); // 确保清理
            }
        }
    }

    @FunctionalInterface
    public interface ContextCallback<T> {
        T execute();
    }

    /**
     * 用户上下文
     */
    public static class UserContext {
        private final String userId;
        private final String username;
        private final String role;

        public UserContext(String userId, String username, String role) {
            this.userId = userId;
            this.username = username;
            this.role = role;
        }

        @Override
        public String toString() {
            return "UserContext{userId='" + userId + "', username='" + username + 
                   "', role='" + role + "'}";
        }
    }

    /**
     * 最佳实践3：AutoCloseable 封装（try-with-resources 模式）
     */
    public static class ThreadLocalScope<T> implements AutoCloseable {
        private final ThreadLocal<T> threadLocal;

        public ThreadLocalScope(ThreadLocal<T> threadLocal, T value) {
            this.threadLocal = threadLocal;
            threadLocal.set(value);
        }

        @Override
        public void close() {
            threadLocal.remove();
        }
    }

    /**
     * 演示最佳实践1：try-finally 模式
     */
    public static void demonstrateTryFinally() {
        System.out.println("=== 最佳实践1：try-finally 模式 ===\n");

        try {
            USER_CONTEXT.set(new UserContext("001", "张三", "admin"));
            System.out.println("设置用户上下文: " + USER_CONTEXT.get());
            
            // 业务逻辑
            processBusinessLogic();
            
        } finally {
            USER_CONTEXT.remove(); // 确保清理
            System.out.println("用户上下文已清理");
        }
    }

    /**
     * 演示最佳实践2：回调模式
     */
    public static void demonstrateCallbackPattern() {
        System.out.println("\n=== 最佳实践2：回调模式（推荐）===\n");

        String result = UserContextHolder.executeWithContext(
            new UserContext("002", "李四", "user"),
            () -> {
                System.out.println("在回调中获取上下文: " + UserContextHolder.get());
                return "业务处理完成";
            }
        );

        System.out.println("结果: " + result);
        System.out.println("回调结束后上下文: " + UserContextHolder.get()); // 应该是 null
    }

    /**
     * 演示最佳实践3：try-with-resources 模式
     */
    public static void demonstrateTryWithResources() {
        System.out.println("\n=== 最佳实践3：try-with-resources 模式 ===\n");

        ThreadLocal<String> sessionId = new ThreadLocal<>();

        try (ThreadLocalScope<String> scope = new ThreadLocalScope<>(sessionId, "SESSION-123")) {
            System.out.println("在 scope 内获取: " + sessionId.get());
            // 业务逻辑
        }
        // 自动清理
        System.out.println("scope 结束后: " + sessionId.get()); // 应该是 null
    }

    /**
     * 演示最佳实践4：线程池中的正确使用
     */
    public static void demonstrateThreadPoolUsage() throws InterruptedException {
        System.out.println("\n=== 最佳实践4：线程池中的正确使用 ===\n");

        ExecutorService executor = Executors.newFixedThreadPool(2);

        for (int i = 0; i < 5; i++) {
            final int taskId = i;
            executor.execute(() -> {
                // 方法1：使用 try-finally
                try {
                    USER_CONTEXT.set(new UserContext(
                        "U" + taskId, 
                        "用户" + taskId, 
                        taskId % 2 == 0 ? "admin" : "user"
                    ));
                    
                    System.out.println(Thread.currentThread().getName() + 
                        " 处理任务 " + taskId + ": " + USER_CONTEXT.get());
                    
                    // 模拟业务处理
                    Thread.sleep(50);
                    
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    USER_CONTEXT.remove(); // 关键：必须清理！
                }
            });
        }

        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);
        System.out.println("所有任务完成，ThreadLocal 已正确清理");
    }

    /**
     * 最佳实践5：封装线程池任务执行器
     */
    public static class SafeThreadPoolExecutor {
        private final ExecutorService executor;
        
        public SafeThreadPoolExecutor(int poolSize) {
            this.executor = Executors.newFixedThreadPool(poolSize);
        }
        
        /**
         * 安全地执行任务，确保 ThreadLocal 被清理
         */
        public void executeSafely(Runnable task, Runnable cleanup) {
            executor.execute(() -> {
                try {
                    task.run();
                } finally {
                    cleanup.run(); // 执行清理逻辑
                }
            });
        }
        
        public void shutdown() throws InterruptedException {
            executor.shutdown();
            executor.awaitTermination(30, TimeUnit.SECONDS);
        }
    }

    /**
     * 演示最佳实践5：封装的安全执行器
     */
    public static void demonstrateSafeExecutor() throws InterruptedException {
        System.out.println("\n=== 最佳实践5：封装的安全执行器 ===\n");

        SafeThreadPoolExecutor safeExecutor = new SafeThreadPoolExecutor(2);

        ThreadLocal<String> taskContext = new ThreadLocal<>();

        for (int i = 0; i < 3; i++) {
            final int taskId = i;
            safeExecutor.executeSafely(
                // 任务
                () -> {
                    taskContext.set("Context-" + taskId);
                    System.out.println(Thread.currentThread().getName() + 
                        " 执行任务: " + taskContext.get());
                },
                // 清理
                () -> {
                    taskContext.remove();
                    System.out.println(Thread.currentThread().getName() + " 已清理");
                }
            );
        }

        safeExecutor.shutdown();
    }

    /**
     * 业务逻辑处理方法
     */
    private static void processBusinessLogic() {
        UserContext context = USER_CONTEXT.get();
        System.out.println("处理业务逻辑，当前用户: " + context);
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("ThreadLocal 最佳实践演示");
        System.out.println("========================\n");

        // 演示各种最佳实践
        demonstrateTryFinally();
        demonstrateCallbackPattern();
        demonstrateTryWithResources();
        demonstrateThreadPoolUsage();
        demonstrateSafeExecutor();

        System.out.println("\n========================");
        System.out.println("最佳实践总结：");
        System.out.println("1. 始终在 finally 块中调用 remove()");
        System.out.println("2. ThreadLocal 声明为 static final");
        System.out.println("3. 使用回调模式封装，自动管理生命周期");
        System.out.println("4. 使用 try-with-resources 模式");
        System.out.println("5. 封装线程池执行器，确保清理逻辑执行");
        System.out.println("6. 任务开始时先清理（防止数据污染）");
    }
}
