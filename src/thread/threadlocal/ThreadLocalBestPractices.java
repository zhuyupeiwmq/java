package thread.threadlocal;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * ThreadLocal 最佳实践示例
 * 
 * 本示例演示 ThreadLocal 的正确使用方式，避免内存泄漏
 * 
 * @author ThreadLocal Study
 */
public class ThreadLocalBestPractices {

    public static void main(String[] args) throws InterruptedException {
        System.out.println("========== ThreadLocal 最佳实践示例 ==========\n");
        
        // 示例1: SimpleDateFormat 线程安全问题解决
        dateFormatDemo();
        
        // 示例2: 用户上下文传递
        userContextDemo();
        
        // 示例3: 自动清理包装器
        autoCleanerDemo();
        
        // 示例4: 线程池中的正确使用模式
        threadPoolPatternDemo();
    }

    // ==================== 示例1: SimpleDateFormat ====================
    
    /**
     * 使用 ThreadLocal 解决 SimpleDateFormat 线程安全问题
     */
    private static final ThreadLocal<SimpleDateFormat> DATE_FORMAT = 
        ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd HH:mm:ss"));
    
    private static void dateFormatDemo() throws InterruptedException {
        System.out.println("=== 示例1: SimpleDateFormat 线程安全 ===");
        
        ExecutorService executor = Executors.newFixedThreadPool(5);
        
        for (int i = 0; i < 10; i++) {
            executor.execute(() -> {
                try {
                    // 每个线程使用自己的 SimpleDateFormat 实例
                    String formatted = DATE_FORMAT.get().format(new Date());
                    System.out.println("[" + Thread.currentThread().getName() + "] " + formatted);
                } finally {
                    // 可选：如果频繁使用，可以不 remove（节省创建开销）
                    // 如果使用频率低，建议 remove
                    // DATE_FORMAT.remove();
                }
            });
        }
        
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println();
    }

    // ==================== 示例2: 用户上下文 ====================
    
    /**
     * 用户信息类
     */
    static class User {
        private Long id;
        private String name;
        private String role;
        
        public User(Long id, String name, String role) {
            this.id = id;
            this.name = name;
            this.role = role;
        }
        
        @Override
        public String toString() {
            return "User{id=" + id + ", name='" + name + "', role='" + role + "'}";
        }
    }
    
    /**
     * 用户上下文管理器 - 最佳实践
     * 
     * 特点：
     * 1. static final 修饰
     * 2. 提供完整的 set/get/remove 方法
     * 3. 私有构造器，防止实例化
     */
    static class UserContext {
        private static final ThreadLocal<User> USER_HOLDER = new ThreadLocal<>();
        
        private UserContext() {
            // 私有构造器
        }
        
        public static void setUser(User user) {
            USER_HOLDER.set(user);
        }
        
        public static User getUser() {
            return USER_HOLDER.get();
        }
        
        public static void clear() {
            USER_HOLDER.remove();
        }
        
        // 提供执行器方法，确保自动清理
        public static <T> T executeWithUser(User user, java.util.function.Supplier<T> task) {
            try {
                setUser(user);
                return task.get();
            } finally {
                clear();
            }
        }
        
        public static void runWithUser(User user, Runnable task) {
            try {
                setUser(user);
                task.run();
            } finally {
                clear();
            }
        }
    }
    
    private static void userContextDemo() throws InterruptedException {
        System.out.println("=== 示例2: 用户上下文传递 ===");
        
        ExecutorService executor = Executors.newFixedThreadPool(3);
        
        for (int i = 0; i < 5; i++) {
            final int userId = i;
            executor.execute(() -> {
                // ✅ 使用执行器方法，确保自动清理
                UserContext.runWithUser(
                    new User((long) userId, "用户" + userId, "USER"),
                    () -> {
                        // 模拟服务调用链
                        serviceA();
                        serviceB();
                        serviceC();
                    }
                );
            });
        }
        
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println();
    }
    
    private static void serviceA() {
        User user = UserContext.getUser();
        System.out.println("[ServiceA] " + Thread.currentThread().getName() + " - 当前用户: " + user);
    }
    
    private static void serviceB() {
        User user = UserContext.getUser();
        System.out.println("[ServiceB] " + Thread.currentThread().getName() + " - 当前用户: " + user);
    }
    
    private static void serviceC() {
        User user = UserContext.getUser();
        System.out.println("[ServiceC] " + Thread.currentThread().getName() + " - 当前用户: " + user);
    }

    // ==================== 示例3: 自动清理包装器 ====================
    
    /**
     * ThreadLocal 自动清理包装器
     * 
     * 实现 AutoCloseable 接口，支持 try-with-resources 语法
     */
    static class ThreadLocalCleaner implements AutoCloseable {
        private final List<ThreadLocal<?>> threadLocals = new ArrayList<>();
        
        /**
         * 设置 ThreadLocal 值，并注册到清理列表
         */
        public <T> T set(ThreadLocal<T> threadLocal, T value) {
            threadLocal.set(value);
            threadLocals.add(threadLocal);
            return value;
        }
        
        /**
         * 清理所有注册的 ThreadLocal
         */
        @Override
        public void close() {
            for (ThreadLocal<?> tl : threadLocals) {
                tl.remove();
            }
            threadLocals.clear();
        }
    }
    
    // 多个 ThreadLocal
    private static final ThreadLocal<String> REQUEST_ID = new ThreadLocal<>();
    private static final ThreadLocal<Long> START_TIME = new ThreadLocal<>();
    private static final ThreadLocal<String> CLIENT_IP = new ThreadLocal<>();
    
    private static void autoCleanerDemo() throws InterruptedException {
        System.out.println("=== 示例3: 自动清理包装器（try-with-resources）===");
        
        ExecutorService executor = Executors.newFixedThreadPool(3);
        
        for (int i = 0; i < 5; i++) {
            final int requestNum = i;
            executor.execute(() -> {
                // ✅ 使用 try-with-resources，自动清理所有 ThreadLocal
                try (ThreadLocalCleaner cleaner = new ThreadLocalCleaner()) {
                    cleaner.set(REQUEST_ID, "REQ-" + requestNum);
                    cleaner.set(START_TIME, System.currentTimeMillis());
                    cleaner.set(CLIENT_IP, "192.168.1." + requestNum);
                    
                    // 业务逻辑
                    processRequest();
                    
                } // 自动调用 cleaner.close()，清理所有 ThreadLocal
            });
        }
        
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println();
    }
    
    private static void processRequest() {
        System.out.printf("[%s] 请求ID=%s, 客户端IP=%s, 开始时间=%d%n",
            Thread.currentThread().getName(),
            REQUEST_ID.get(),
            CLIENT_IP.get(),
            START_TIME.get());
    }

    // ==================== 示例4: 线程池正确使用模式 ====================
    
    /**
     * 线程池任务包装器
     * 
     * 确保 ThreadLocal 在任务结束后被清理
     */
    static class ThreadLocalAwareRunnable implements Runnable {
        private final Runnable delegate;
        private final List<ThreadLocal<?>> threadLocalsToClean;
        
        public ThreadLocalAwareRunnable(Runnable delegate, ThreadLocal<?>... threadLocals) {
            this.delegate = delegate;
            this.threadLocalsToClean = List.of(threadLocals);
        }
        
        @Override
        public void run() {
            try {
                delegate.run();
            } finally {
                // 清理所有指定的 ThreadLocal
                for (ThreadLocal<?> tl : threadLocalsToClean) {
                    tl.remove();
                }
            }
        }
    }
    
    private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<>();
    
    private static void threadPoolPatternDemo() throws InterruptedException {
        System.out.println("=== 示例4: 线程池正确使用模式 ===");
        
        ExecutorService executor = Executors.newFixedThreadPool(3);
        
        for (int i = 0; i < 5; i++) {
            final int taskNum = i;
            
            // 方式1: 使用包装器
            Runnable task = new ThreadLocalAwareRunnable(() -> {
                TRACE_ID.set("TRACE-" + taskNum);
                System.out.println("[" + Thread.currentThread().getName() + "] TraceId=" + TRACE_ID.get());
            }, TRACE_ID);
            
            executor.execute(task);
        }
        
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        
        System.out.println();
        
        // 方式2: 使用 Lambda + try-finally（推荐）
        System.out.println("使用 Lambda + try-finally 方式：");
        
        ExecutorService executor2 = Executors.newFixedThreadPool(3);
        
        for (int i = 0; i < 5; i++) {
            final int taskNum = i;
            executor2.execute(() -> {
                try {
                    TRACE_ID.set("TRACE-" + taskNum);
                    System.out.println("[" + Thread.currentThread().getName() + "] TraceId=" + TRACE_ID.get());
                } finally {
                    TRACE_ID.remove();
                }
            });
        }
        
        executor2.shutdown();
        executor2.awaitTermination(5, TimeUnit.SECONDS);
        
        System.out.println("\n===== 最佳实践总结 =====");
        System.out.println("""
            
            ✅ ThreadLocal 使用要点：
            
            1. 【声明方式】使用 static final 修饰 ThreadLocal
               - 避免每次使用都创建新实例
               - 降低内存泄漏风险
            
            2. 【清理时机】在 finally 块中调用 remove()
               - 确保任何情况下都能清理
               - 特别是在线程池环境中
            
            3. 【封装上下文】使用 Context 类封装 ThreadLocal
               - 提供统一的 set/get/clear 方法
               - 考虑提供 executeWithXxx 方法自动清理
            
            4. 【自动清理】使用 try-with-resources
               - 实现 AutoCloseable 接口
               - 利用 Java 语法确保清理
            
            5. 【线程池使用】包装 Runnable/Callable
               - 在包装器中确保清理
               - 或使用 try-finally 模式
            
            ⚠️ 避免的用法：
            
            1. 不要在局部方法中创建 ThreadLocal
            2. 不要忘记调用 remove()
            3. 不要在线程池中使用而不清理
            4. 不要存储大对象且长时间不清理
            """);
    }
}
