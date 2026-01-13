package thread.threadlocal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * InheritableThreadLocal 演示
 * 
 * InheritableThreadLocal 是 ThreadLocal 的子类，
 * 它允许子线程继承父线程的 ThreadLocal 值。
 * 
 * 注意：
 * 1. 只有在创建子线程时才会继承，之后父线程修改不会影响子线程
 * 2. 在线程池中使用 InheritableThreadLocal 需要特别小心！
 *    因为线程池的线程是复用的，子线程的值是在线程创建时继承的，
 *    而不是在任务提交时。
 */
public class InheritableThreadLocalDemo {

    // 普通 ThreadLocal - 子线程无法获取父线程的值
    private static final ThreadLocal<String> normalThreadLocal = new ThreadLocal<>();
    
    // InheritableThreadLocal - 子线程可以继承父线程的值
    private static final InheritableThreadLocal<String> inheritableThreadLocal = 
            new InheritableThreadLocal<>();

    /**
     * 演示普通 ThreadLocal vs InheritableThreadLocal
     */
    public static void demonstrateInheritance() throws InterruptedException {
        System.out.println("=== 演示：普通ThreadLocal vs InheritableThreadLocal ===\n");
        
        // 父线程设置值
        normalThreadLocal.set("父线程-普通值");
        inheritableThreadLocal.set("父线程-可继承值");
        
        System.out.println("父线程设置值：");
        System.out.println("  普通ThreadLocal: " + normalThreadLocal.get());
        System.out.println("  InheritableThreadLocal: " + inheritableThreadLocal.get());
        
        // 创建子线程
        Thread childThread = new Thread(() -> {
            System.out.println("\n子线程获取值：");
            System.out.println("  普通ThreadLocal: " + normalThreadLocal.get());  // null
            System.out.println("  InheritableThreadLocal: " + inheritableThreadLocal.get());  // 继承的值
        }, "ChildThread");
        
        childThread.start();
        childThread.join();
        
        // 清理
        normalThreadLocal.remove();
        inheritableThreadLocal.remove();
    }

    /**
     * 演示继承是在创建时发生的（不是动态的）
     */
    public static void demonstrateInheritanceImmutability() throws InterruptedException {
        System.out.println("\n=== 演示：继承发生在创建时 ===\n");
        
        inheritableThreadLocal.set("初始值");
        System.out.println("父线程初始值: " + inheritableThreadLocal.get());
        
        // 创建子线程（此时继承初始值）
        Thread childThread = new Thread(() -> {
            System.out.println("子线程获取值（创建时继承）: " + inheritableThreadLocal.get());
            
            // 子线程修改值
            inheritableThreadLocal.set("子线程修改后的值");
            System.out.println("子线程修改后: " + inheritableThreadLocal.get());
            
            inheritableThreadLocal.remove();
        }, "ChildThread");
        
        // 父线程修改值
        inheritableThreadLocal.set("父线程修改后的值");
        System.out.println("父线程修改后: " + inheritableThreadLocal.get());
        
        childThread.start();
        childThread.join();
        
        // 验证父线程值不受子线程影响
        System.out.println("父线程最终值: " + inheritableThreadLocal.get());
        
        inheritableThreadLocal.remove();
    }

    /**
     * 演示线程池中使用 InheritableThreadLocal 的问题
     */
    public static void demonstrateThreadPoolProblem() throws InterruptedException {
        System.out.println("\n=== 演示：线程池中的问题 ===\n");
        
        // 使用固定线程池
        ExecutorService executor = Executors.newFixedThreadPool(1);
        
        // 第一次设置值
        inheritableThreadLocal.set("用户A");
        System.out.println("任务1 - 父线程设置: " + inheritableThreadLocal.get());
        
        // 提交第一个任务（线程池创建新线程，继承当前值）
        executor.execute(() -> {
            System.out.println("任务1 - 线程池中获取: " + inheritableThreadLocal.get());
        });
        
        Thread.sleep(100);
        
        // 修改父线程的值
        inheritableThreadLocal.set("用户B");
        System.out.println("\n任务2 - 父线程设置: " + inheritableThreadLocal.get());
        
        // 提交第二个任务（线程被复用，不会重新继承！）
        executor.execute(() -> {
            // 问题：这里获取到的可能还是"用户A"，而不是"用户B"！
            // 因为线程是复用的，继承只在线程创建时发生
            System.out.println("任务2 - 线程池中获取（问题！）: " + inheritableThreadLocal.get());
        });
        
        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);
        
        System.out.println("\n警告：线程池中的 InheritableThreadLocal 可能获取到旧值！");
        System.out.println("原因：线程复用时不会重新继承父线程的值");
        
        inheritableThreadLocal.remove();
    }

    /**
     * 自定义 InheritableThreadLocal 的继承行为
     */
    public static void demonstrateCustomInheritance() throws InterruptedException {
        System.out.println("\n=== 演示：自定义继承行为 ===\n");
        
        // 可以重写 childValue 方法来自定义继承行为
        InheritableThreadLocal<StringBuilder> customInheritable = 
                new InheritableThreadLocal<StringBuilder>() {
                    @Override
                    protected StringBuilder childValue(StringBuilder parentValue) {
                        // 自定义：创建父值的副本，而不是共享同一个对象
                        return new StringBuilder(parentValue.toString() + "-child");
                    }
                };
        
        customInheritable.set(new StringBuilder("parent"));
        System.out.println("父线程值: " + customInheritable.get());
        
        Thread child = new Thread(() -> {
            System.out.println("子线程值（自定义继承）: " + customInheritable.get());
            customInheritable.remove();
        });
        
        child.start();
        child.join();
        
        System.out.println("父线程值（不受影响）: " + customInheritable.get());
        customInheritable.remove();
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("InheritableThreadLocal 演示");
        System.out.println("============================\n");
        
        demonstrateInheritance();
        demonstrateInheritanceImmutability();
        demonstrateThreadPoolProblem();
        demonstrateCustomInheritance();
        
        System.out.println("\n============================");
        System.out.println("演示完成！");
        System.out.println("\n使用建议：");
        System.out.println("1. 在线程池中慎用 InheritableThreadLocal");
        System.out.println("2. 考虑使用 TransmittableThreadLocal (alibaba) 解决线程池问题");
        System.out.println("3. 始终记得清理以避免内存泄漏");
    }
}
