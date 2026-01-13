package thread.threadlocal;

/**
 * ThreadLocal 基本使用示例
 * 
 * 演示 ThreadLocal 的基本用法，展示每个线程都有自己独立的变量副本
 * 
 * @author ThreadLocal Study
 */
public class ThreadLocalBasicDemo {

    // 推荐使用 static final 修饰 ThreadLocal
    private static final ThreadLocal<String> userThreadLocal = new ThreadLocal<>();
    
    // 使用 withInitial 设置默认值
    private static final ThreadLocal<Integer> counterThreadLocal = 
        ThreadLocal.withInitial(() -> 0);
    
    // 自定义初始值的方式（继承方式）
    private static final ThreadLocal<StringBuilder> bufferThreadLocal = 
        new ThreadLocal<StringBuilder>() {
            @Override
            protected StringBuilder initialValue() {
                return new StringBuilder("Initial-");
            }
        };

    public static void main(String[] args) throws InterruptedException {
        System.out.println("========== ThreadLocal 基本使用示例 ==========\n");
        
        // 示例1: 基本的 set/get/remove
        basicUsageDemo();
        
        // 示例2: 多线程隔离性演示
        threadIsolationDemo();
        
        // 示例3: 初始值演示
        initialValueDemo();
    }

    /**
     * 示例1: 基本的 set/get/remove 操作
     */
    private static void basicUsageDemo() {
        System.out.println("=== 示例1: 基本操作 ===");
        
        // 设置值
        userThreadLocal.set("张三");
        System.out.println("设置后: " + userThreadLocal.get());
        
        // 更新值
        userThreadLocal.set("李四");
        System.out.println("更新后: " + userThreadLocal.get());
        
        // 移除值
        userThreadLocal.remove();
        System.out.println("移除后: " + userThreadLocal.get()); // null
        
        System.out.println();
    }

    /**
     * 示例2: 多线程隔离性演示
     * 每个线程都有自己独立的变量副本，互不影响
     */
    private static void threadIsolationDemo() throws InterruptedException {
        System.out.println("=== 示例2: 线程隔离性 ===");
        
        // 主线程设置值
        userThreadLocal.set("主线程用户");
        counterThreadLocal.set(100);
        
        // 创建线程1
        Thread thread1 = new Thread(() -> {
            try {
                userThreadLocal.set("线程1用户");
                counterThreadLocal.set(1);
                
                System.out.println(Thread.currentThread().getName() + 
                    " - user: " + userThreadLocal.get() + 
                    ", counter: " + counterThreadLocal.get());
                
                Thread.sleep(100);
                
                // 再次获取，值不变
                System.out.println(Thread.currentThread().getName() + 
                    " - (sleep后) user: " + userThreadLocal.get() + 
                    ", counter: " + counterThreadLocal.get());
            } catch (InterruptedException e) {
                e.printStackTrace();
            } finally {
                // 清理
                userThreadLocal.remove();
                counterThreadLocal.remove();
            }
        }, "Thread-1");

        // 创建线程2
        Thread thread2 = new Thread(() -> {
            try {
                userThreadLocal.set("线程2用户");
                counterThreadLocal.set(2);
                
                System.out.println(Thread.currentThread().getName() + 
                    " - user: " + userThreadLocal.get() + 
                    ", counter: " + counterThreadLocal.get());
                
                Thread.sleep(50);
                
                // 修改值
                counterThreadLocal.set(counterThreadLocal.get() + 10);
                System.out.println(Thread.currentThread().getName() + 
                    " - (修改后) counter: " + counterThreadLocal.get());
            } catch (InterruptedException e) {
                e.printStackTrace();
            } finally {
                // 清理
                userThreadLocal.remove();
                counterThreadLocal.remove();
            }
        }, "Thread-2");

        thread1.start();
        thread2.start();
        
        // 主线程也输出自己的值
        System.out.println(Thread.currentThread().getName() + 
            " - user: " + userThreadLocal.get() + 
            ", counter: " + counterThreadLocal.get());
        
        thread1.join();
        thread2.join();
        
        // 主线程的值不受影响
        System.out.println(Thread.currentThread().getName() + 
            " - (子线程结束后) user: " + userThreadLocal.get() + 
            ", counter: " + counterThreadLocal.get());
        
        // 清理主线程
        userThreadLocal.remove();
        counterThreadLocal.remove();
        
        System.out.println();
    }

    /**
     * 示例3: 初始值演示
     */
    private static void initialValueDemo() {
        System.out.println("=== 示例3: 初始值 ===");
        
        // 没有初始值的 ThreadLocal
        System.out.println("userThreadLocal 默认值: " + userThreadLocal.get()); // null
        
        // 使用 withInitial 设置初始值
        System.out.println("counterThreadLocal 初始值: " + counterThreadLocal.get()); // 0
        
        // 使用继承方式设置初始值
        System.out.println("bufferThreadLocal 初始值: " + bufferThreadLocal.get()); // Initial-
        
        // 修改初始值对象
        bufferThreadLocal.get().append("Hello");
        System.out.println("bufferThreadLocal 修改后: " + bufferThreadLocal.get()); // Initial-Hello
        
        // 清理
        counterThreadLocal.remove();
        bufferThreadLocal.remove();
        
        // remove 后再次 get，会重新调用 initialValue()
        System.out.println("bufferThreadLocal remove后重新get: " + bufferThreadLocal.get()); // Initial-
        
        // 清理
        bufferThreadLocal.remove();
        
        System.out.println();
    }
}
