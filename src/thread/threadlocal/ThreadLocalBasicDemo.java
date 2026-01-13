package thread.threadlocal;

/**
 * ThreadLocal 基础使用示例
 * 演示 ThreadLocal 的基本用法和线程隔离特性
 */
public class ThreadLocalBasicDemo {

    // 推荐：声明为 static final
    private static final ThreadLocal<String> userThreadLocal = new ThreadLocal<>();
    
    // 使用 withInitial 提供默认值
    private static final ThreadLocal<Integer> countThreadLocal = 
            ThreadLocal.withInitial(() -> 0);

    public static void main(String[] args) throws InterruptedException {
        
        // 示例1：基本的 set 和 get
        System.out.println("=== 示例1：基本用法 ===");
        userThreadLocal.set("MainThread-User");
        System.out.println("主线程获取: " + userThreadLocal.get());
        
        // 示例2：线程隔离演示
        System.out.println("\n=== 示例2：线程隔离 ===");
        
        Thread thread1 = new Thread(() -> {
            userThreadLocal.set("Thread1-User");
            countThreadLocal.set(100);
            
            System.out.println(Thread.currentThread().getName() + 
                    " - user: " + userThreadLocal.get() + 
                    ", count: " + countThreadLocal.get());
            
            // 模拟业务处理
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            
            // 重要：使用完后清理
            userThreadLocal.remove();
            countThreadLocal.remove();
        }, "Thread-1");
        
        Thread thread2 = new Thread(() -> {
            userThreadLocal.set("Thread2-User");
            countThreadLocal.set(200);
            
            System.out.println(Thread.currentThread().getName() + 
                    " - user: " + userThreadLocal.get() + 
                    ", count: " + countThreadLocal.get());
            
            // 模拟业务处理
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            
            // 重要：使用完后清理
            userThreadLocal.remove();
            countThreadLocal.remove();
        }, "Thread-2");
        
        thread1.start();
        thread2.start();
        
        // 主线程再次获取，验证隔离性
        System.out.println("主线程获取（未被其他线程影响）: " + userThreadLocal.get());
        
        thread1.join();
        thread2.join();
        
        // 示例3：withInitial 默认值
        System.out.println("\n=== 示例3：withInitial 默认值 ===");
        Thread thread3 = new Thread(() -> {
            // 未 set，直接 get 会获取默认值
            System.out.println("未设置时的默认值: " + countThreadLocal.get());
            
            countThreadLocal.remove();
        }, "Thread-3");
        
        thread3.start();
        thread3.join();
        
        // 清理主线程的 ThreadLocal
        userThreadLocal.remove();
        countThreadLocal.remove();
        
        System.out.println("\n演示完成！");
    }
}
