package thread;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ThreadLocal 内存溢出演示
 * <p>
 * 模拟场景：
 * 线程池中的线程是复用的。如果 ThreadLocal 没有被清理（remove），
 * 那么 ThreadLocalMap 中的 Entry 的 Key（ThreadLocal实例）虽然是弱引用，可能会被 GC 回收，
 * 但是 Value 是强引用，只有当 Thread 结束时才会被释放。
 * 在线程池场景下，Thread 生命周期很长，导致 Value 无法回收，从而造成内存泄漏。
 */
public class ThreadLocalOOMDemo {

    // 创建一个 ThreadLocal，模拟存储大数据
    private static final ThreadLocal<byte[]> localVariable = new ThreadLocal<>();

    // 模拟一个 5MB 的大对象
    private static final int OBJECT_SIZE = 1024 * 1024 * 5;

    public static void main(String[] args) {
        // 创建一个固定大小的线程池，模拟长期存活的线程
        ExecutorService executorService = Executors.newFixedThreadPool(1);

        for (int i = 0; i < 500; i++) {
            executorService.execute(() -> {
                // 1. 设置 ThreadLocal 变量
                localVariable.set(new byte[OBJECT_SIZE]);
                System.out.println("Current thread: " + Thread.currentThread().getName() + " set variable.");

                // 模拟业务逻辑
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    e.printStackTrace();
                }

                // 2. ！！！关键点！！！
                // 如果这里不调用 remove()，在线程复用的情况下，
                // 上一个任务设置的 ThreadLocalMap 中的 Entry 可能不会被正确清理（Key为null，Value还在）
                // 虽然 ThreadLocal 在 set/get 时会尝试清理 key 为 null 的 Entry，
                // 但如果后续不再调用 set/get/remove，这些 value 就会一直驻留在 Thread 对象的 ThreadLocalMap 中。
                
                // 正确的做法是：
                // localVariable.remove(); 
            });
        }
        
        executorService.shutdown();
    }
}
