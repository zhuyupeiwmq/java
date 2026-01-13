package thread.threadlocal;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * ================================================================================================
 * ThreadLocal 常见使用场景示例
 * ================================================================================================
 *
 * 主要使用场景：
 * 1. 线程安全的日期格式化（SimpleDateFormat 非线程安全）
 * 2. 数据库连接管理
 * 3. 用户会话信息传递
 * 4. 事务管理
 * 5. 日志追踪 ID
 *
 * @author ThreadLocal Usage Example
 */
public class ThreadLocalUsageExample {

    public static void main(String[] args) throws InterruptedException {
        System.out.println("=".repeat(80));
        System.out.println("ThreadLocal 使用场景示例");
        System.out.println("=".repeat(80));
        System.out.println();

        // 场景1: 线程安全的日期格式化
        scenario1_DateFormat();

        // 场景2: 用户上下文传递
        scenario2_UserContext();

        // 场景3: 请求追踪 ID
        scenario3_TraceId();
    }

    // =============================================================================================
    // 场景1：线程安全的日期格式化
    // SimpleDateFormat 是非线程安全的，使用 ThreadLocal 为每个线程提供独立副本
    // =============================================================================================

    /**
     * 使用 ThreadLocal 保证 SimpleDateFormat 线程安全
     * 注意：这里声明为 static final，是最佳实践
     */
    private static final ThreadLocal<SimpleDateFormat> DATE_FORMAT_THREAD_LOCAL =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd HH:mm:ss"));

    private static void scenario1_DateFormat() throws InterruptedException {
        System.out.println("【场景1: 线程安全的日期格式化】");
        System.out.println("-".repeat(50));

        ExecutorService executor = Executors.newFixedThreadPool(3);

        for (int i = 0; i < 5; i++) {
            final int taskId = i;
            executor.submit(() -> {
                try {
                    // 每个线程获取自己的 SimpleDateFormat 副本
                    SimpleDateFormat sdf = DATE_FORMAT_THREAD_LOCAL.get();
                    String formatted = sdf.format(new Date());
                    System.out.printf("  线程[%s] 任务%d: %s%n",
                            Thread.currentThread().getName(), taskId, formatted);
                } finally {
                    // 重要：在线程池中使用必须 remove，防止内存泄漏
                    DATE_FORMAT_THREAD_LOCAL.remove();
                }
            });
        }

        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println();
    }

    // =============================================================================================
    // 场景2：用户上下文传递
    // 在 Web 应用中，将用户信息从 Controller 传递到 Service、DAO 层
    // =============================================================================================

    /**
     * 用户上下文持有类
     */
    static class UserContext {
        private static final ThreadLocal<User> USER_HOLDER = new ThreadLocal<>();

        public static void setUser(User user) {
            USER_HOLDER.set(user);
        }

        public static User getUser() {
            return USER_HOLDER.get();
        }

        public static void clear() {
            USER_HOLDER.remove();
        }
    }

    /**
     * 用户实体类
     */
    static class User {
        private final Long id;
        private final String name;

        public User(Long id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String toString() {
            return "User{id=" + id + ", name='" + name + "'}";
        }
    }

    private static void scenario2_UserContext() throws InterruptedException {
        System.out.println("【场景2: 用户上下文传递】");
        System.out.println("-".repeat(50));

        // 模拟多个用户请求
        Thread user1Thread = new Thread(() -> {
            try {
                // 模拟在 Filter/Interceptor 中设置用户信息
                UserContext.setUser(new User(1L, "张三"));

                // 模拟在 Service 层获取用户信息（无需显式传参）
                simulateServiceCall();
            } finally {
                UserContext.clear();
            }
        }, "Request-Thread-1");

        Thread user2Thread = new Thread(() -> {
            try {
                UserContext.setUser(new User(2L, "李四"));
                simulateServiceCall();
            } finally {
                UserContext.clear();
            }
        }, "Request-Thread-2");

        user1Thread.start();
        user2Thread.start();

        user1Thread.join();
        user2Thread.join();

        System.out.println();
    }

    private static void simulateServiceCall() {
        // 在任何层级都可以获取当前用户，无需参数传递
        User user = UserContext.getUser();
        System.out.printf("  [%s] Service层获取用户: %s%n",
                Thread.currentThread().getName(), user);

        // 调用 DAO 层
        simulateDaoCall();
    }

    private static void simulateDaoCall() {
        User user = UserContext.getUser();
        System.out.printf("  [%s] DAO层获取用户: %s%n",
                Thread.currentThread().getName(), user);
    }

    // =============================================================================================
    // 场景3：请求追踪 ID（分布式链路追踪）
    // =============================================================================================

    /**
     * 追踪 ID 上下文
     */
    static class TraceContext {
        private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<>();

        public static void setTraceId(String traceId) {
            TRACE_ID.set(traceId);
        }

        public static String getTraceId() {
            return TRACE_ID.get();
        }

        public static void clear() {
            TRACE_ID.remove();
        }
    }

    private static void scenario3_TraceId() throws InterruptedException {
        System.out.println("【场景3: 请求追踪 ID】");
        System.out.println("-".repeat(50));

        ExecutorService executor = Executors.newFixedThreadPool(2);

        for (int i = 0; i < 3; i++) {
            final String traceId = "TRACE-" + System.currentTimeMillis() + "-" + i;

            executor.submit(() -> {
                try {
                    // 请求入口设置 TraceId
                    TraceContext.setTraceId(traceId);
                    processRequest();
                } finally {
                    TraceContext.clear();
                }
            });

            Thread.sleep(10); // 确保 traceId 不同
        }

        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println();
    }

    private static void processRequest() {
        String traceId = TraceContext.getTraceId();
        System.out.printf("  [%s] 处理请求, TraceId: %s%n",
                Thread.currentThread().getName(), traceId);

        // 调用下游服务
        callDownstreamService();
    }

    private static void callDownstreamService() {
        String traceId = TraceContext.getTraceId();
        System.out.printf("  [%s] 调用下游服务, TraceId: %s%n",
                Thread.currentThread().getName(), traceId);
    }
}
