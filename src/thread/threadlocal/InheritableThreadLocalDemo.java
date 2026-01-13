package thread.threadlocal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * InheritableThreadLocal 演示
 * 
 * InheritableThreadLocal 允许子线程继承父线程的 ThreadLocal 值
 * 
 * ⚠️ 注意：在线程池中，InheritableThreadLocal 无法正常工作
 * 因为线程池的线程是复用的，不是新创建的子线程
 * 
 * @author ThreadLocal Study
 */
public class InheritableThreadLocalDemo {

    // 普通 ThreadLocal - 子线程无法获取父线程的值
    private static final ThreadLocal<String> normalThreadLocal = new ThreadLocal<>();
    
    // InheritableThreadLocal - 子线程可以继承父线程的值
    private static final InheritableThreadLocal<String> inheritableThreadLocal = 
        new InheritableThreadLocal<>();

    public static void main(String[] args) throws InterruptedException {
        System.out.println("========== InheritableThreadLocal 演示 ==========\n");
        
        // 示例1: 普通 ThreadLocal vs InheritableThreadLocal
        compareDemo();
        
        // 示例2: 线程池中的问题
        threadPoolProblemDemo();
    }

    /**
     * 示例1: 对比普通 ThreadLocal 和 InheritableThreadLocal
     */
    private static void compareDemo() throws InterruptedException {
        System.out.println("=== 示例1: ThreadLocal vs InheritableThreadLocal ===\n");
        
        // 父线程设置值
        normalThreadLocal.set("父线程的值(普通)");
        inheritableThreadLocal.set("父线程的值(可继承)");
        
        System.out.println("[父线程] normalThreadLocal: " + normalThreadLocal.get());
        System.out.println("[父线程] inheritableThreadLocal: " + inheritableThreadLocal.get());
        
        // 创建子线程
        Thread childThread = new Thread(() -> {
            System.out.println("\n[子线程] normalThreadLocal: " + normalThreadLocal.get());
            System.out.println("[子线程] inheritableThreadLocal: " + inheritableThreadLocal.get());
            
            // 子线程修改值不影响父线程
            inheritableThreadLocal.set("子线程修改后的值");
            System.out.println("[子线程] 修改后 inheritableThreadLocal: " + inheritableThreadLocal.get());
        }, "子线程");
        
        childThread.start();
        childThread.join();
        
        // 父线程的值不受影响
        System.out.println("\n[父线程] 子线程结束后 inheritableThreadLocal: " + inheritableThreadLocal.get());
        
        // 清理
        normalThreadLocal.remove();
        inheritableThreadLocal.remove();
        
        System.out.println();
    }

    /**
     * 示例2: 线程池中 InheritableThreadLocal 的问题
     * 
     * 问题：线程池的线程是复用的，不是新创建的
     * 只有在创建线程时才会继承父线程的值
     * 线程复用时不会重新继承
     */
    private static void threadPoolProblemDemo() throws InterruptedException {
        System.out.println("=== 示例2: 线程池中的问题 ===\n");
        
        // 创建单线程的线程池，便于观察问题
        ExecutorService executor = Executors.newSingleThreadExecutor();
        
        // 第一次提交任务
        inheritableThreadLocal.set("第一次设置的值");
        System.out.println("[主线程] 第一次设置: " + inheritableThreadLocal.get());
        
        executor.submit(() -> {
            System.out.println("[线程池-任务1] 继承到的值: " + inheritableThreadLocal.get());
        }).get(); // 等待完成
        
        // 第二次提交任务（修改父线程的值）
        inheritableThreadLocal.set("第二次设置的值");
        System.out.println("\n[主线程] 第二次设置: " + inheritableThreadLocal.get());
        
        executor.submit(() -> {
            // ⚠️ 这里仍然是第一次的值！因为线程是复用的，不会重新继承
            System.out.println("[线程池-任务2] 获取到的值: " + inheritableThreadLocal.get());
            System.out.println("⚠️ 注意：值仍然是第一次设置的，不是第二次修改的！");
        }).get();
        
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
        
        // 清理
        inheritableThreadLocal.remove();
        
        System.out.println("""
            
            ===== InheritableThreadLocal 在线程池中的问题 =====
            
            问题原因：
            1. InheritableThreadLocal 只在创建子线程时复制父线程的值
            2. 线程池的线程是复用的，不是每次任务都创建新线程
            3. 所以后续任务无法获取到父线程修改后的值
            
            解决方案：
            1. 手动传递参数（最简单）
            2. 使用阿里的 TransmittableThreadLocal（推荐）
               - 在提交任务时捕获上下文
               - 在执行任务时恢复上下文
               - 任务结束后清理上下文
            
            TransmittableThreadLocal 使用示例（需要引入依赖）：
            
            ```java
            // Maven 依赖
            <dependency>
                <groupId>com.alibaba</groupId>
                <artifactId>transmittable-thread-local</artifactId>
                <version>2.14.2</version>
            </dependency>
            
            // 使用方式
            TransmittableThreadLocal<String> ttl = new TransmittableThreadLocal<>();
            ttl.set("value");
            
            // 包装线程池
            ExecutorService executor = TtlExecutors.getTtlExecutorService(
                Executors.newFixedThreadPool(10)
            );
            
            // 或者包装 Runnable
            Runnable task = TtlRunnable.get(() -> {
                System.out.println(ttl.get()); // 可以正确获取值
            });
            ```
            """);
    }
}
